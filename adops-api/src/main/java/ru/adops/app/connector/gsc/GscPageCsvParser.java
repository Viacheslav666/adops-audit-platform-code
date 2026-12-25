package ru.adops.app.connector.gsc;

import ru.adops.domain.scope.ScopeValidator;
import java.math.*;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.*;

/** Pure bounded parser of an OWNER-supplied, unauthenticated Search Console Pages CSV export. No file/network I/O. */
public final class GscPageCsvParser {
    public static final String REVISION="gsc-page-csv-v1";
    public static final int MAX_FILE_BYTES=1_048_576,MAX_ROWS=1000,MAX_DAYS=90,MAX_CELL=8192,MAX_HEADER=128;
    private static final long MAX_INTEGER=9_007_199_254_740_991L;
    private static final LocalDate AI_START=LocalDate.of(2026,5,18);
    public enum SourceTrust{OWNER_UPLOADED_UNVERIFIED}
    public enum Delimiter{COMMA(','),SEMICOLON(';');final char c;Delimiter(char c){this.c=c;}}
    public enum Decimal{DOT,COMMA}
    public enum CtrFormat{PERCENT_SUFFIX,FRACTION}
    public enum Metric{CLICKS,IMPRESSIONS,CTR,POSITION}
    public enum Coverage{OWNER_EXPORTED_TOP_ROWS_UNKNOWN}
    public enum CsvLocale{EN,RU,OTHER}
    public enum Reason{INVALID_METADATA,INVALID_ENCODING,FILE_LIMIT,ROW_LIMIT,INVALID_CSV,INVALID_HEADER,INVALID_MAPPING,INVALID_URL,SCOPE_MISMATCH,DUPLICATE_URL,INVALID_NUMBER,INCONSISTENT_METRICS}
    public static final class Failure extends RuntimeException{private final Reason reason;private final Integer row;
        Failure(Reason reason,Integer row){super(reason.name()+(row==null?"":" (row "+row+")"),null,false,false);this.reason=reason;this.row=row;}
        public Reason reason(){return reason;}public Integer row(){return row;}}
    /** Immutable local config from trusted owner-authorized service, not self-asserted project identity. */
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String expectedDomain){
        public Binding{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(configVersionId);if(!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid domain");}
    }
    /** Explicit semantic column indexes, 0-based. No guessed localized header or decimal format. */
    public record Mapping(int page,int clicks,int impressions,int ctr,Integer position){}
    public record Metadata(String siteProperty,LocalDate startDate,LocalDate endDate,SearchType searchType,Scope scope,Boolean ownerDeclaredFinal,
                           String countryEquals,Device deviceEquals,String pageEquals,boolean confirmOnlyDeclaredFilters,CsvLocale locale,Delimiter delimiter,Decimal decimal,CtrFormat ctrFormat,Mapping mapping){
        public Metadata{Objects.requireNonNull(startDate);Objects.requireNonNull(endDate);Objects.requireNonNull(searchType);Objects.requireNonNull(scope);Objects.requireNonNull(locale);Objects.requireNonNull(delimiter);Objects.requireNonNull(decimal);Objects.requireNonNull(ctrFormat);Objects.requireNonNull(mapping);}
        @Override public String toString(){return "GscCsvMetadata[redacted]";}
    }
    public record Row(int ordinal,String urlSha256,Long clicks,Long impressions,BigDecimal ctr,BigDecimal position,List<Metric> zeroEncoded){
        public Row{zeroEncoded=List.copyOf(zeroEncoded);}
    }
    /** Metadata is an owner's declaration, not provider-verified. No raw property URL/page filter/header text. */
    public record DeclaredMetadata(PropertyKind propertyKind,String sitePropertySha256,LocalDate startDate,LocalDate endDate,String timezone,SearchType searchType,Scope scope,Boolean ownerDeclaredFinal,
                                   String countryEquals,Device deviceEquals,String pageEqualsSha256,boolean confirmOnlyDeclaredFilters,CsvLocale locale,Delimiter delimiter,Decimal decimal,CtrFormat ctrFormat,Mapping mapping){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID configVersionId,UUID importId,String revision,SourceTrust sourceTrust,DeclaredMetadata declared,
                          String rawFileSha256,int rawFileBytes,String normalizedSha256,Instant parsedAt,Coverage coverage,int returnedRows,List<Row> rows,
                          boolean populationCoverageKnown,boolean authorizesMetricPass){
        public Receipt{rows=List.copyOf(rows);if(populationCoverageKnown||authorizesMetricPass||sourceTrust!=SourceTrust.OWNER_UPLOADED_UNVERIFIED)throw new IllegalArgumentException("Unverified CSV cannot authorize claims");}
    }
    private final Binding binding;private final Clock clock;
    public GscPageCsvParser(Binding binding,Clock clock){this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);}
    public Receipt parse(UUID importId,Metadata metadata,byte[] bytes){
        Objects.requireNonNull(importId);Objects.requireNonNull(metadata);Instant now=clock.instant();PropertyKind kind=validate(metadata,now);
        if(bytes==null||bytes.length==0||bytes.length>MAX_FILE_BYTES)fail(Reason.FILE_LIMIT,null);
        // Input ownership remains caller's; no bytes retained or emitted beyond SHA and count.
        String rawSha=sha(bytes);String text=decode(bytes);
        List<List<String>> records=parseRecords(text,metadata.delimiter().c);int columns=positionAvailable(metadata)?5:4;
        if(records.isEmpty())fail(Reason.INVALID_HEADER,1);
        var header=records.getFirst();if(header.size()!=columns)fail(Reason.INVALID_HEADER,1);
        Set<String> names=new HashSet<>();for(String h:header)if(h.codePoints().allMatch(GscPageCsvParser::leadingSpaceOrControl)||h.length()>MAX_HEADER||formula(h)||!names.add(h))fail(Reason.INVALID_HEADER,1);
        validateMapping(metadata.mapping(),columns);
        var rows=new ArrayList<Row>();Set<String> seen=new HashSet<>();
        for(int i=1;i<records.size();i++){
            int line=i+1;var fields=records.get(i);if(fields.size()!=columns)fail(Reason.INVALID_CSV,line);
            String url=fields.get(metadata.mapping().page());validateUrl(url,metadata,kind,line);String urlHash=sha(url.getBytes(StandardCharsets.UTF_8));if(!seen.add(urlHash))fail(Reason.DUPLICATE_URL,line);
            var zero=new ArrayList<Metric>();
            Long clicks=count(fields.get(metadata.mapping().clicks()),Metric.CLICKS,zero,line);
            Long impressions=count(fields.get(metadata.mapping().impressions()),Metric.IMPRESSIONS,zero,line);
            DecimalValue ctr=decimal(fields.get(metadata.mapping().ctr()),Metric.CTR,zero,metadata,line);
            DecimalValue pos=metadata.mapping().position()==null?null:decimal(fields.get(metadata.mapping().position()),Metric.POSITION,zero,metadata,line);
            BigDecimal ctrValue=ctr==null?null:ctr.value();BigDecimal position=pos==null?null:pos.value();
            if(clicks!=null&&impressions!=null&&clicks>impressions||clicks!=null&&zero.contains(Metric.IMPRESSIONS))fail(Reason.INCONSISTENT_METRICS,line);
            if(ctrValue!=null&&(ctrValue.compareTo(BigDecimal.ONE)>0||zero.contains(Metric.CLICKS)||zero.contains(Metric.IMPRESSIONS)))fail(Reason.INCONSISTENT_METRICS,line);
            // Compare positive reported CTR with exact ratio using half a displayed least-significant unit
            // (exports round percentages/decimals). Unknown or encoded-zero fields cannot prove consistency.
            if(clicks!=null&&impressions!=null&&ctrValue!=null){
                BigDecimal ratio=BigDecimal.valueOf(clicks).divide(BigDecimal.valueOf(impressions),24,RoundingMode.HALF_EVEN);
                if(ratio.subtract(ctrValue).abs().compareTo(ctr.quantum().divide(BigDecimal.valueOf(2)))>0)fail(Reason.INCONSISTENT_METRICS,line);
            }
            if(position!=null&&(position.compareTo(BigDecimal.ONE)<0||position.compareTo(BigDecimal.valueOf(1_000_000))>0))fail(Reason.INCONSISTENT_METRICS,line);
            rows.add(new Row(i,urlHash,clicks,impressions,ctrValue,position,zero));
        }
        var declared=new DeclaredMetadata(kind,sha(metadata.siteProperty().getBytes(StandardCharsets.UTF_8)),metadata.startDate(),metadata.endDate(),PACIFIC.getId(),metadata.searchType(),metadata.scope(),metadata.ownerDeclaredFinal(),metadata.countryEquals(),metadata.deviceEquals(),metadata.pageEquals()==null?null:sha(metadata.pageEquals().getBytes(StandardCharsets.UTF_8)),metadata.confirmOnlyDeclaredFilters(),metadata.locale(),metadata.delimiter(),metadata.decimal(),metadata.ctrFormat(),metadata.mapping());
        Coverage coverage=Coverage.OWNER_EXPORTED_TOP_ROWS_UNKNOWN;
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.configVersionId(),importId,REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,declared,rawSha,bytes.length,normalizedSha(binding,declared,rawSha,rows),now,coverage,rows.size(),rows,false,false);
    }
    private PropertyKind validate(Metadata m,Instant now){
        LocalDate today=LocalDate.ofInstant(now,PACIFIC);
        if(!m.confirmOnlyDeclaredFilters()||m.siteProperty()==null||m.siteProperty().length()>4096||m.endDate().isBefore(m.startDate())||ChronoUnit.DAYS.between(m.startDate(),m.endDate())>=MAX_DAYS||m.endDate().isAfter(today)||m.startDate().isBefore(today.minusMonths(16))||
           m.countryEquals()!=null&&!m.countryEquals().matches("[A-Z]{3}"))fail(Reason.INVALID_METADATA,null);
        if(m.scope()==Scope.GENERATIVE_AI&&(!(m.searchType()==SearchType.WEB||m.searchType()==SearchType.WEB_MULTIMODAL||m.searchType()==SearchType.DISCOVER)||m.startDate().isBefore(AI_START)))fail(Reason.INVALID_METADATA,null);
        PropertyKind kind;try{
            if(m.siteProperty().equals("sc-domain:"+binding.expectedDomain()))kind=PropertyKind.DOMAIN;
            else{if(!m.siteProperty().endsWith("/")||!m.siteProperty().equals(ScopeValidator.canonicalUrl(m.siteProperty(),binding.expectedDomain())))fail(Reason.INVALID_METADATA,null);kind=PropertyKind.URL_PREFIX;}
        }catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.INVALID_METADATA,null);return null;}
        if(m.pageEquals()!=null)validateUrl(m.pageEquals(),m,kind,null);
        return kind;
    }
    private static boolean positionAvailable(Metadata m){return m.scope()!=Scope.GENERATIVE_AI&&m.searchType()!=SearchType.DISCOVER&&m.searchType()!=SearchType.GOOGLE_NEWS;}
    private static void validateMapping(Mapping m,int columns){
        List<Integer> indexes=new ArrayList<>(List.of(m.page(),m.clicks(),m.impressions(),m.ctr()));
        if(columns==5){if(m.position()==null)fail(Reason.INVALID_MAPPING,1);indexes.add(m.position());}else if(m.position()!=null)fail(Reason.INVALID_MAPPING,1);
        if(indexes.size()!=columns||new HashSet<>(indexes).size()!=columns||indexes.stream().anyMatch(x->x<0||x>=columns))fail(Reason.INVALID_MAPPING,1);
    }
    private void validateUrl(String raw,Metadata m,PropertyKind kind,Integer row){
        if(raw==null||raw.isEmpty()||raw.length()>MAX_CELL||formula(raw)||raw.chars().anyMatch(c->Character.isISOControl(c)||Character.isWhitespace(c)))fail(Reason.INVALID_URL,row);
        try{
            URI u=URI.create(raw);if(u.getRawUserInfo()!=null||u.getHost()==null||u.getRawFragment()!=null||!("https".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==443)||"http".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==80)))fail(Reason.INVALID_URL,row);
            if(!binding.expectedDomain().equals(u.getHost()))fail(Reason.SCOPE_MISMATCH,row);
            String path=u.getRawPath();if(path==null||path.isEmpty()||!u.normalize().getRawPath().equals(path)||path.contains("\\")||path.toLowerCase(Locale.ROOT).matches(".*%(?:2f|5c|2e).*"))fail(Reason.INVALID_URL,row);
            if(kind==PropertyKind.URL_PREFIX){
                URI p=URI.create(m.siteProperty());if(!p.getScheme().equals(u.getScheme())||!path.startsWith(p.getRawPath())||p.getPort()!=u.getPort())fail(Reason.SCOPE_MISMATCH,row);
            }
            if(m.pageEquals()!=null&&!m.pageEquals().equals(raw))fail(Reason.SCOPE_MISMATCH,row);
        }catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.INVALID_URL,row);}
    }
    private static Long count(String raw,Metric metric,List<Metric> zero,int row){
        if(unavailable(raw))return null;if(formula(raw)||!raw.matches("[0-9]{1,16}"))fail(Reason.INVALID_NUMBER,row);
        try{long n=Long.parseLong(raw);if(n>MAX_INTEGER)fail(Reason.INVALID_NUMBER,row);if(n==0){zero.add(metric);return null;}return n;}catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.INVALID_NUMBER,row);return null;}
    }
    private record DecimalValue(BigDecimal value,BigDecimal quantum){}
    private static DecimalValue decimal(String raw,Metric metric,List<Metric> zero,Metadata m,int row){
        if(unavailable(raw))return null;if(formula(raw))fail(Reason.INVALID_NUMBER,row);
        boolean percent=metric==Metric.CTR&&m.ctrFormat()==CtrFormat.PERCENT_SUFFIX;
        if(percent){if(!raw.endsWith("%"))fail(Reason.INVALID_NUMBER,row);raw=raw.substring(0,raw.length()-1);}
        char sep=m.decimal()==Decimal.COMMA?',':'.';String pattern=sep==','?"[0-9]{1,12}(?:,[0-9]{1,8})?":"[0-9]{1,12}(?:\\.[0-9]{1,8})?";
        if(!raw.matches(pattern))fail(Reason.INVALID_NUMBER,row);
        try{var n=new BigDecimal(raw.replace(',','.'));BigDecimal quantum=BigDecimal.ONE.scaleByPowerOfTen(-n.scale());if(percent){n=n.movePointLeft(2);quantum=quantum.movePointLeft(2);}
            if(n.signum()==0){zero.add(metric);return null;}return new DecimalValue(n.stripTrailingZeros(),quantum);
        }catch(RuntimeException e){fail(Reason.INVALID_NUMBER,row);return null;}
    }
    private static boolean unavailable(String s){return "".equals(s)||"~".equals(s)||"-".equals(s);}
    private static boolean leadingSpaceOrControl(int c){
        return Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c)||Character.getType(c)==Character.FORMAT;
    }
    /** Inspect leading space/control only for formula detection; never normalize the input. */
    private static boolean formula(String s){
        int first=s.codePoints().dropWhile(GscPageCsvParser::leadingSpaceOrControl).findFirst().orElse(-1);
        return first>=0&&"=+@-".indexOf(first)>=0;
    }
    private static String decode(byte[] bytes){
        try{
            String s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if(s.startsWith("\uFEFF"))s=s.substring(1);if(s.isEmpty()||s.indexOf('\uFEFF')>=0||s.chars().anyMatch(c->Character.isISOControl(c)&&c!='\r'&&c!='\n'))fail(Reason.INVALID_ENCODING,null);return s;
        }catch(CharacterCodingException e){fail(Reason.INVALID_ENCODING,null);return null;}
    }
    /** Strict single-line field grammar, doubled quotes within quoted fields, LF or CRLF. Embedded newlines not accepted. */
    private static List<List<String>> parseRecords(String text,char delimiter){
        var records=new ArrayList<List<String>>();var row=new ArrayList<String>();var field=new StringBuilder();
        boolean quoted=false,closed=false,atStart=true,endedLine=false;
        for(int i=0;i<text.length();i++){
            char ch=text.charAt(i);endedLine=false;
            if(quoted){
                if(ch=='\r'||ch=='\n')fail(Reason.INVALID_CSV,records.size()+1);
                if(ch=='"'){if(i+1<text.length()&&text.charAt(i+1)=='"'){field.append('"');i++;}else{quoted=false;closed=true;}}
                else field.append(ch);
            }else if(ch==delimiter){append(row,field,records.size()+1);closed=false;atStart=true;}
            else if(ch=='\n'||ch=='\r'){
                if(ch=='\r'){if(i+1>=text.length()||text.charAt(i+1)!='\n')fail(Reason.INVALID_CSV,records.size()+1);i++;}
                append(row,field,records.size()+1);record(records,row);row=new ArrayList<>();closed=false;atStart=true;endedLine=true;
            }else if(ch=='"'&&atStart&&!closed){quoted=true;atStart=false;}
            else{if(closed||ch=='"')fail(Reason.INVALID_CSV,records.size()+1);field.append(ch);atStart=false;}
            if(field.length()>MAX_CELL)fail(Reason.INVALID_CSV,records.size()+1);
        }
        if(quoted)fail(Reason.INVALID_CSV,records.size()+1);
        if(!endedLine){append(row,field,records.size()+1);record(records,row);}
        return records;
    }
    private static void append(List<String> row,StringBuilder field,int line){if(row.size()>=5)fail(Reason.INVALID_CSV,line);row.add(field.toString());field.setLength(0);}
    private static void record(List<List<String>> records,List<String> row){if(records.size()>=MAX_ROWS+1)fail(Reason.ROW_LIMIT,records.size()+1);records.add(List.copyOf(row));}
    /** Canonical normalized digest, length-prefixed UTF-8 fields, exact metadata/raw-file binding. */
    private static String normalizedSha(Binding b,DeclaredMetadata m,String file,List<Row> rows){
        try{MessageDigest d=MessageDigest.getInstance("SHA-256");
            for(Object v:new Object[]{REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,b.workspaceId(),b.projectId(),b.configVersionId(),b.expectedDomain(),file,m.propertyKind(),m.sitePropertySha256(),m.startDate(),m.endDate(),m.timezone(),m.searchType(),m.scope(),m.ownerDeclaredFinal(),m.countryEquals(),m.deviceEquals(),m.pageEqualsSha256(),m.confirmOnlyDeclaredFilters(),m.locale(),m.delimiter(),m.decimal(),m.ctrFormat(),m.mapping().page(),m.mapping().clicks(),m.mapping().impressions(),m.mapping().ctr(),m.mapping().position(),rows.size()})update(d,v);
            for(Row r:rows){for(Object v:new Object[]{r.ordinal(),r.urlSha256(),r.clicks(),r.impressions(),r.ctr(),r.position(),r.zeroEncoded().size()})update(d,v);for(Metric v:r.zeroEncoded())update(d,v);}
            return HexFormat.of().formatHex(d.digest());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static void update(MessageDigest d,Object value){if(value==null){d.update(ByteBuffer.allocate(4).putInt(-1).array());return;}byte[] raw=(value instanceof BigDecimal n?n.toPlainString():value.toString()).getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(raw.length).array());d.update(raw);}
    private static String sha(byte[] v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void fail(Reason r,Integer row){throw new Failure(r,row);}
}
