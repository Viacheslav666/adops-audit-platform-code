package ru.adops.app.connector.gsc;

import ru.adops.domain.scope.ScopeValidator;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Network-free parser for a separately declared joint owner CSV. No raw fields in the receipt. */
public final class GscQueryPageDayCsvParser {
    public static final String REVISION="gsc-query-page-day-csv-v1", SOURCE_VERSION="owner-upload-v1",
        SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED", COVERAGE="OWNER_EXPORTED_TOP_ROWS_UNKNOWN",
        CSV_FORMAT_REVISION="gsc-query-page-day-fixed-nine-v1", GRAIN="QUERY_PAGE_DAY_COUNTRY_DEVICE";
    public static final ZoneId PACIFIC=ZoneId.of("America/Los_Angeles");
    public static final int MAX_REQUEST_BYTES=1_572_864, MAX_BASE64_CHARS=1_398_104, MAX_FILE_BYTES=1_048_576,
        MAX_ROWS=1000, MAX_QUERY_BYTES=2048, MAX_URL_BYTES=4096, DAYS=56;
    public static final long MAX_INTEGER=9_007_199_254_740_991L;
    private static final List<String> HEADER=List.of("date","query","page","country","device","clicks","impressions","ctr","position");
    private static final int[] FIELD_BYTES={10,MAX_QUERY_BYTES,MAX_URL_BYTES,3,7,16,16,18,18};
    private static final Pattern COUNT=Pattern.compile("0|[1-9][0-9]{0,15}");
    private static final Pattern DECIMAL=Pattern.compile("(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,8})?");
    private static final Pattern DATE=Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern PATH_ENCODING=Pattern.compile("%(?:2f|5c|2e)",Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL_ENCODING=Pattern.compile("%(?:[01][0-9a-f]|7f)",Pattern.CASE_INSENSITIVE);
    private static final Set<String> ISO3=Arrays.stream(Locale.getISOCountries())
        .map(c->new Locale.Builder().setRegion(c).build().getISO3Country()).collect(Collectors.toUnmodifiableSet());

    public enum PropertyKind { DOMAIN, URL_PREFIX }
    public enum Device { DESKTOP, MOBILE, TABLET }
    public enum Metric { CLICKS, IMPRESSIONS, CTR, POSITION }
    public enum Reason { INVALID_METADATA, INVALID_ENCODING, FILE_LIMIT, ROW_LIMIT, INVALID_CSV, INVALID_HEADER,
        INVALID_DATE, INVALID_QUERY, INVALID_URL, SCOPE_MISMATCH, MARKET_MISMATCH, DUPLICATE_ROW, INVALID_NUMBER, INCONSISTENT_METRICS }
    public static final class Failure extends RuntimeException {
        private final Reason reason; private final Integer row;
        private Failure(Reason reason,Integer row) {
            super(reason.name()+(row==null?"":" (row "+row+")"),null,false,false);
            this.reason=reason;this.row=row;
        }
        public Reason reason(){return reason;} public Integer row(){return row;}
    }
    /** Server-resolved tenant/config/catalog identity, never taken from an unverified upload. */
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedDomain){
        public Binding {
            if(workspaceId==null||projectId==null||configVersionId==null||catalogVersionId==null||
                catalogVersionId.isBlank()||catalogVersionId.length()>128||!canonicalHost(expectedDomain))throw fail(Reason.INVALID_METADATA,null);
        }
    }
    /** Literal declaration is ephemeral; never serialize or log it. */
    public record Metadata(PropertyKind propertyKind,String siteProperty,LocalDate dateStart,LocalDate dateEnd,
        String sourceTimeZone,String searchType,String scope,String dataStateDeclared,String country,Device device,
        String grain,boolean confirmOnlyDeclaredFilters){
        @Override public String toString(){return "GscJointCsvMetadata[redacted]";}
    }
    public record Row(int ordinal,LocalDate date,String querySha256,String urlSha256,String country,Device device,
        Long clicks,Long impressions,BigDecimal ctr,BigDecimal position,List<Metric> zeroEncoded){
        public Row{zeroEncoded=List.copyOf(zeroEncoded);}
        @Override public String toString(){return "GscJointCsvRow[redacted]";}
    }
    /** Only hashes, bounded numerical context and explicit owner declarations. No preview/lifecycle IDs in digest. */
    public record Receipt(String revision,String sourceVersion,String sourceTrust,UUID workspaceId,UUID projectId,
        UUID configVersionId,String catalogVersionId,String expectedDomain,PropertyKind propertyKind,String sitePropertySha256,
        LocalDate dateStart,LocalDate dateEnd,String sourceTimeZone,String searchType,String scope,String dataStateDeclared,
        String country,Device device,String grain,boolean confirmOnlyDeclaredFilters,String csvFormatRevision,
        boolean reportedCtrConsistencyVerified,String coverage,boolean populationCoverageKnown,boolean authorizesMetricPass,
        String rawFileSha256,int rawFileBytes,int rowCount,int retainedRowCount,List<Row> rows,String normalizedSha256){
        public Receipt{
            rows=List.copyOf(rows);
            if(!REVISION.equals(revision)||!SOURCE_VERSION.equals(sourceVersion)||!SOURCE_TRUST.equals(sourceTrust)||
               !COVERAGE.equals(coverage)||!CSV_FORMAT_REVISION.equals(csvFormatRevision)||reportedCtrConsistencyVerified||
               populationCoverageKnown||authorizesMetricPass||rowCount!=retainedRowCount||rows.size()!=retainedRowCount||
               retainedRowCount>MAX_ROWS)throw fail(Reason.INVALID_METADATA,null);
        }
        @Override public String toString(){return "GscJointCsvReceipt[redacted]";}
        public Instant observationAt(){return dateEnd.plusDays(1).atStartOfDay(PACIFIC).toInstant();}
    }
    private final Binding binding;private final Clock clock;
    public GscQueryPageDayCsvParser(Binding binding,Clock clock){
        this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);
    }

    /** Canonical padded Base64 (with padding iff needed). Caller owns/wipes output after parse. */
    public static byte[] decodeFile(String encoded){
        if(encoded==null||encoded.isEmpty()||encoded.length()>MAX_BASE64_CHARS)throw fail(Reason.FILE_LIMIT,null);
        if(encoded.length()%4!=0)throw fail(Reason.INVALID_ENCODING,null);
        int padding=encoded.endsWith("==")?2:encoded.endsWith("=")?1:0;
        if((long)encoded.length()/4*3-padding>MAX_FILE_BYTES)throw fail(Reason.FILE_LIMIT,null);
        for(int i=0;i<encoded.length()-padding;i++){
            char c=encoded.charAt(i);
            if(!(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='+'||c=='/'))throw fail(Reason.INVALID_ENCODING,null);
        }
        byte[] raw;try{raw=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException ex){throw fail(Reason.INVALID_ENCODING,null);}
        if(!Base64.getEncoder().encodeToString(raw).equals(encoded)){
            Arrays.fill(raw,(byte)0);throw fail(Reason.INVALID_ENCODING,null);
        }
        return raw;
    }

    public Receipt parse(Metadata m,byte[] raw){
        validate(m);
        if(raw==null||raw.length==0||raw.length>MAX_FILE_BYTES)throw fail(Reason.FILE_LIMIT,null);
        if(raw.length>=3&&(raw[0]&255)==0xef&&(raw[1]&255)==0xbb&&(raw[2]&255)==0xbf)throw fail(Reason.INVALID_ENCODING,null);
        String rawSha=sha(raw);
        var rows=new ArrayList<Row>();var keys=new HashSet<RowKey>();
        var reader=new Csv(raw);
        List<String> header=reader.next(0);
        if(!HEADER.equals(header))throw fail(Reason.INVALID_HEADER,null);
        while(reader.hasNext()){
            int ordinal=rows.size()+1;if(ordinal>MAX_ROWS)throw fail(Reason.ROW_LIMIT,ordinal);
            List<String> f=reader.next(ordinal);
            LocalDate date=parseDate(f.get(0),ordinal);
            if(date.isBefore(m.dateStart())||date.isAfter(m.dateEnd()))throw fail(Reason.INVALID_DATE,ordinal);
            String query=f.get(1);
            if(query.isEmpty()||query.codePoints().allMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c)))throw fail(Reason.INVALID_QUERY,ordinal);
            String qSha=sha(query.getBytes(StandardCharsets.UTF_8));
            validateUrl(f.get(2),m,ordinal);
            String uSha=sha(f.get(2).getBytes(StandardCharsets.UTF_8));
            if(!m.country().equals(f.get(3))||!m.device().name().equals(f.get(4)))throw fail(Reason.MARKET_MISMATCH,ordinal);
            if(!keys.add(new RowKey(date,qSha,uSha)))throw fail(Reason.DUPLICATE_ROW,ordinal);
            var zero=new ArrayList<Metric>();
            Long clicks=count(f.get(5),Metric.CLICKS,zero,ordinal), impressions=count(f.get(6),Metric.IMPRESSIONS,zero,ordinal);
            BigDecimal ctr=decimal(f.get(7),Metric.CTR,zero,ordinal), position=decimal(f.get(8),Metric.POSITION,zero,ordinal);
            Long knownClicks=clicks,knownImpressions=impressions;
            if(zero.contains(Metric.CLICKS))knownClicks=0L;
            if(zero.contains(Metric.IMPRESSIONS))knownImpressions=0L;
            if(knownClicks!=null&&knownImpressions!=null&&knownClicks>knownImpressions||
                ctr!=null&&(Long.valueOf(0).equals(knownClicks)||Long.valueOf(0).equals(knownImpressions)))throw fail(Reason.INCONSISTENT_METRICS,ordinal);
            rows.add(new Row(ordinal,date,qSha,uSha,m.country(),m.device(),clicks,impressions,ctr,position,zero));
        }
        String propertySha=sha(m.siteProperty().getBytes(StandardCharsets.UTF_8));
        Receipt preliminary=receipt(m,propertySha,rawSha,raw.length,rows,null);
        return receipt(m,propertySha,rawSha,raw.length,rows,normalizedSha(preliminary));
    }
    private Receipt receipt(Metadata m,String propertySha,String rawSha,int rawBytes,List<Row> rows,String digest){
        return new Receipt(REVISION,SOURCE_VERSION,SOURCE_TRUST,binding.workspaceId(),binding.projectId(),binding.configVersionId(),
            binding.catalogVersionId(),binding.expectedDomain(),m.propertyKind(),propertySha,m.dateStart(),m.dateEnd(),PACIFIC.getId(),
            m.searchType(),m.scope(),m.dataStateDeclared(),m.country(),m.device(),m.grain(),m.confirmOnlyDeclaredFilters(),
            CSV_FORMAT_REVISION,false,COVERAGE,false,false,rawSha,rawBytes,rows.size(),rows.size(),rows,digest);
    }
    private record RowKey(LocalDate date,String querySha256,String urlSha256){}

    private static boolean canonicalHost(String host){
        try{return host!=null&&host.equals(ScopeValidator.canonicalClaimHost(host));}catch(RuntimeException e){return false;}
    }
    private void validate(Metadata m){
        LocalDate today=LocalDate.ofInstant(clock.instant(),PACIFIC);
        if(m==null||m.propertyKind()==null||m.siteProperty()==null||m.siteProperty().length()>MAX_URL_BYTES||
            m.dateStart()==null||m.dateEnd()==null||m.dateStart().getYear()<1||m.dateEnd().getYear()>9999||
            ChronoUnit.DAYS.between(m.dateStart(),m.dateEnd())!=DAYS-1||m.dateEnd().isAfter(today.minusDays(1))||
            m.dateStart().isBefore(today.minusMonths(16))||!PACIFIC.getId().equals(m.sourceTimeZone())||
            !"WEB".equals(m.searchType())||!"OVERALL".equals(m.scope())||!"FINAL".equals(m.dataStateDeclared())||
            m.country()==null||!ISO3.contains(m.country())||m.device()==null||!GRAIN.equals(m.grain())||
            !m.confirmOnlyDeclaredFilters())throw fail(Reason.INVALID_METADATA,null);
        if(m.propertyKind()==PropertyKind.DOMAIN){
            if(!m.siteProperty().equals("sc-domain:"+binding.expectedDomain()))throw fail(Reason.INVALID_METADATA,null);
        }else{
            try{
                if(!m.siteProperty().endsWith("/")||!m.siteProperty().equals(ScopeValidator.canonicalUrl(m.siteProperty(),binding.expectedDomain()))||
                    CONTROL_ENCODING.matcher(m.siteProperty()).find())throw fail(Reason.INVALID_METADATA,null);
                validateUrl(m.siteProperty(),m,null);
            }catch(RuntimeException e){throw fail(Reason.INVALID_METADATA,null);}
        }
    }
    private static LocalDate parseDate(String raw,int row){
        if(!DATE.matcher(raw).matches())throw fail(Reason.INVALID_DATE,row);
        try{LocalDate d=LocalDate.parse(raw);if(d.getYear()<1)throw fail(Reason.INVALID_DATE,row);return d;}
        catch(DateTimeException e){throw fail(Reason.INVALID_DATE,row);}
    }
    /** For future owner policy inventory: same exact literal and scope, no canonical rewriting. */
    public String hashLocalUrl(Metadata m,String literal){
        validate(m);validateUrl(literal,m,null);return sha(literal.getBytes(StandardCharsets.UTF_8));
    }
    private void validateUrl(String raw,Metadata m,Integer row){
        if(raw==null||raw.isEmpty()||raw.length()>MAX_URL_BYTES||
            raw.codePoints().anyMatch(c->Character.isISOControl(c)||Character.isWhitespace(c)||Character.isSpaceChar(c)||
                c>=Character.MIN_SURROGATE&&c<=Character.MAX_SURROGATE)||
            raw.getBytes(StandardCharsets.UTF_8).length>MAX_URL_BYTES||CONTROL_ENCODING.matcher(raw).find())throw fail(Reason.INVALID_URL,row);
        try{
            URI u=URI.create(raw);
            String scheme=u.getScheme(),host=u.getHost(),authority=u.getRawAuthority();int port=u.getPort();
            if(u.getRawUserInfo()!=null||host==null||u.getRawFragment()!=null||
                !("https".equals(scheme)&&(port==-1||port==443)||"http".equals(scheme)&&(port==-1||port==80))||
                !(port==-1?host.equals(authority):authority!=null&&authority.startsWith(host+":")&&authority.substring(host.length()+1).matches("[0-9]+")))
                throw fail(Reason.INVALID_URL,row);
            if(!binding.expectedDomain().equals(host))throw fail(Reason.SCOPE_MISMATCH,row);
            String path=u.getRawPath();
            if(path==null||path.isEmpty()||!u.normalize().getRawPath().equals(path)||path.contains("\\")||PATH_ENCODING.matcher(path).find()||
                Arrays.stream(path.split("/",-1)).anyMatch(segment->segment.equals(".")||segment.equals("..")))
                throw fail(Reason.INVALID_URL,row);
            if(m.propertyKind()==PropertyKind.URL_PREFIX){
                URI p=URI.create(m.siteProperty());
                if(!p.getScheme().equals(scheme)||p.getPort()!=port||!path.startsWith(p.getRawPath()))throw fail(Reason.SCOPE_MISMATCH,row);
            }
        }catch(Failure e){throw e;}catch(RuntimeException e){throw fail(Reason.INVALID_URL,row);}
    }
    private static Long count(String raw,Metric metric,List<Metric> zero,int row){
        if(raw.isEmpty())return null;
        if(!COUNT.matcher(raw).matches())throw fail(Reason.INVALID_NUMBER,row);
        long value=Long.parseLong(raw);
        if(value>MAX_INTEGER)throw fail(Reason.INVALID_NUMBER,row);
        if(value==0){zero.add(metric);return null;}return value;
    }
    private static BigDecimal decimal(String raw,Metric metric,List<Metric> zero,int row){
        if(raw.isEmpty())return null;
        if(!DECIMAL.matcher(raw).matches())throw fail(Reason.INVALID_NUMBER,row);
        BigDecimal value=new BigDecimal(raw);
        if(value.signum()==0){zero.add(metric);return null;}
        if(metric==Metric.CTR&&value.compareTo(BigDecimal.ONE)>0||
            metric==Metric.POSITION&&(value.compareTo(BigDecimal.ONE)<0||value.compareTo(BigDecimal.valueOf(1_000_000))>0))
            throw fail(Reason.INVALID_NUMBER,row);
        return value.stripTrailingZeros();
    }

    /** Byte-oriented grammar: bounded field buffer before conversion/allocation; one record retained at a time. */
    private static final class Csv{
        final byte[] raw;int cursor;final byte[] field=new byte[MAX_URL_BYTES];
        Csv(byte[] raw){this.raw=raw;}
        boolean hasNext(){return cursor<raw.length;}
        List<String> next(int ordinal){
            Integer row=ordinal==0?null:ordinal;
            var cells=new ArrayList<String>(9);
            try{
                for(int column=0;column<9;column++){
                    int limit=ordinal==0?16:FIELD_BYTES[column];
                    int length=0;boolean quoted=hasNext()&&raw[cursor]=='"';
                    if(quoted){
                        cursor++;boolean closed=false;
                        while(hasNext()){
                            byte b=raw[cursor++];
                            if(b=='\r'||b=='\n')throw fail(Reason.INVALID_CSV,row);
                            if(b=='"'){
                                if(hasNext()&&raw[cursor]=='"')cursor++;
                                else{closed=true;break;}
                            }
                            if(length>=limit)throw fail(Reason.INVALID_CSV,row);field[length++]=b;
                        }
                        if(!closed)throw fail(Reason.INVALID_CSV,row);
                    }else{
                        while(hasNext()&&raw[cursor]!=','&&raw[cursor]!='\r'&&raw[cursor]!='\n'){
                            byte b=raw[cursor++];if(b=='"'||length>=limit)throw fail(Reason.INVALID_CSV,row);
                            field[length++]=b;
                        }
                    }
                    String value;
                    try{
                        value=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(field,0,length)).toString();
                    }catch(CharacterCodingException e){throw fail(Reason.INVALID_ENCODING,row);}
                    if(value.codePoints().anyMatch(Character::isISOControl))throw fail(Reason.INVALID_ENCODING,row);
                    cells.add(value);
                    if(column<8){
                        if(!hasNext()||raw[cursor++]!=',')throw fail(Reason.INVALID_CSV,row);
                    }else if(hasNext()){
                        byte e=raw[cursor++];
                        if(e=='\r'){if(!hasNext()||raw[cursor++]!='\n')throw fail(Reason.INVALID_CSV,row);}
                        else if(e!='\n')throw fail(Reason.INVALID_CSV,row);
                    }
                }
                return cells;
            }finally{Arrays.fill(field,(byte)0);}
        }
    }

    /** Preview and committed receipt have identical digest; caller must independently verify typed persisted shape. */
    public static String normalizedSha(Receipt r){
        MessageDigest d=digest();
        for(Object value:new Object[]{r.revision(),r.sourceVersion(),r.sourceTrust(),r.workspaceId(),r.projectId(),r.configVersionId(),
            r.catalogVersionId(),r.expectedDomain(),r.propertyKind(),r.sitePropertySha256(),r.dateStart(),r.dateEnd(),r.sourceTimeZone(),
            r.searchType(),r.scope(),r.dataStateDeclared(),r.country(),r.device(),r.grain(),r.confirmOnlyDeclaredFilters(),r.csvFormatRevision(),
            r.reportedCtrConsistencyVerified(),r.coverage(),r.populationCoverageKnown(),r.authorizesMetricPass(),
            r.rawFileSha256(),r.rawFileBytes(),r.retainedRowCount()})update(d,value);
        for(Row row:r.rows()){
            for(Object value:new Object[]{row.ordinal(),row.date(),row.querySha256(),row.urlSha256(),row.country(),row.device(),
                row.clicks(),row.impressions(),row.ctr(),row.position(),row.zeroEncoded().size()})update(d,value);
            for(Metric metric:row.zeroEncoded())update(d,metric);
        }
        return HexFormat.of().formatHex(d.digest());
    }
    private static void update(MessageDigest d,Object value){
        if(value==null){d.update(ByteBuffer.allocate(4).putInt(-1).array());return;}
        byte[] data=(value instanceof BigDecimal n?n.stripTrailingZeros().toPlainString():value.toString()).getBytes(StandardCharsets.UTF_8);
        d.update(ByteBuffer.allocate(4).putInt(data.length).array());d.update(data);
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static String sha(byte[] bytes){return HexFormat.of().formatHex(digest().digest(bytes));}
    private static Failure fail(Reason reason,Integer row){return new Failure(reason,row);}
}
