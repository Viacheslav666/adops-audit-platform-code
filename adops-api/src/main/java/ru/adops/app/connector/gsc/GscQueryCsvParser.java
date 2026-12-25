package ru.adops.app.connector.gsc;

import ru.adops.domain.scope.ScopeValidator;
import java.math.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.*;

/** Pure bounded parser of an OWNER-supplied, unauthenticated Search Console Queries CSV export. No file/network I/O. */
public final class GscQueryCsvParser {
    public static final String REVISION="gsc-query-csv-v1";
    public static final int MAX_FILE_BYTES=1_048_576,MAX_ROWS=1000,MAX_DAYS=90,MAX_CELL=8192,MAX_HEADER=128;
    private static final long MAX_INTEGER=9_007_199_254_740_991L;
    
    public enum SourceTrust{OWNER_UPLOADED_UNVERIFIED}
    public enum Delimiter{COMMA(','),SEMICOLON(';');final char c;Delimiter(char c){this.c=c;}}
    public enum Decimal{DOT,COMMA}
    public enum CtrFormat{PERCENT_SUFFIX,FRACTION}
    public enum Metric{CLICKS,IMPRESSIONS,CTR,POSITION}
    public enum Coverage{OWNER_EXPORTED_TOP_ROWS_UNKNOWN}
    public enum CsvLocale{EN,RU,OTHER}
    public enum Reason{INVALID_METADATA,INVALID_ENCODING,FILE_LIMIT,ROW_LIMIT,INVALID_CSV,INVALID_HEADER,INVALID_MAPPING,INVALID_QUERY,DUPLICATE_QUERY,INVALID_NUMBER,INCONSISTENT_METRICS}
    public static final class Failure extends RuntimeException{private final Reason reason;private final Integer row;
        Failure(Reason reason,Integer row){super(reason.name()+(row==null?"":" (row "+row+")"),null,false,false);this.reason=reason;this.row=row;}
        public Reason reason(){return reason;}public Integer row(){return row;}}
    /** Immutable local config from trusted owner-authorized service, not self-asserted project identity. */
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String expectedDomain){
        public Binding{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(configVersionId);if(!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid domain");}
    }
    /** Explicit semantic column indexes, 0-based. No guessed localized header or decimal format. */
    public record Mapping(int query,int clicks,int impressions,int ctr,Integer position){}
    public record Metadata(String siteProperty,LocalDate startDate,LocalDate endDate,SearchType searchType,Scope scope,Boolean ownerDeclaredFinal,
                           String countryEquals,Device deviceEquals,boolean confirmOnlyDeclaredFilters,CsvLocale locale,Delimiter delimiter,Decimal decimal,CtrFormat ctrFormat,Mapping mapping){
        public Metadata{Objects.requireNonNull(startDate);Objects.requireNonNull(endDate);Objects.requireNonNull(searchType);Objects.requireNonNull(scope);Objects.requireNonNull(locale);Objects.requireNonNull(delimiter);Objects.requireNonNull(decimal);Objects.requireNonNull(ctrFormat);Objects.requireNonNull(mapping);}
        @Override public String toString(){return "GscQueryCsvMetadata[redacted]";}
    }
    public record Row(int ordinal,String querySha256,Long clicks,Long impressions,BigDecimal ctr,BigDecimal position,boolean n07Candidate,List<Metric> zeroEncoded){
        public Row{zeroEncoded=List.copyOf(zeroEncoded);if(n07Candidate&&(impressions==null||impressions<=0||position==null||position.compareTo(BigDecimal.valueOf(4))<0||position.compareTo(BigDecimal.valueOf(20))>0))throw new IllegalArgumentException("Invalid candidate");}
    }
    /** Metadata is an owner's declaration, not provider-verified. No raw property URL/query/header text. */
    public record DeclaredMetadata(PropertyKind propertyKind,String sitePropertySha256,LocalDate startDate,LocalDate endDate,String timezone,SearchType searchType,Scope scope,Boolean ownerDeclaredFinal,
                                   String countryEquals,Device deviceEquals,boolean confirmOnlyDeclaredFilters,CsvLocale locale,Delimiter delimiter,Decimal decimal,CtrFormat ctrFormat,Mapping mapping){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID configVersionId,UUID importId,String revision,SourceTrust sourceTrust,DeclaredMetadata declared,
                          String rawFileSha256,int rawFileBytes,String normalizedSha256,Instant parsedAt,Coverage coverage,int returnedRows,List<Row> rows,
                          boolean populationCoverageKnown,boolean authorizesMetricPass){
        public Receipt{rows=List.copyOf(rows);if(populationCoverageKnown||authorizesMetricPass||sourceTrust!=SourceTrust.OWNER_UPLOADED_UNVERIFIED)throw new IllegalArgumentException("Unverified CSV cannot authorize claims");}
    }
    private final Binding binding;private final Clock clock;
    public GscQueryCsvParser(Binding binding,Clock clock){this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);}
    public Receipt parse(UUID importId,Metadata metadata,byte[] bytes){
        Objects.requireNonNull(importId);Objects.requireNonNull(metadata);Instant now=clock.instant();PropertyKind kind=validate(metadata,now);
        if(bytes==null||bytes.length==0||bytes.length>MAX_FILE_BYTES)fail(Reason.FILE_LIMIT,null);
        // Input ownership remains caller's; no bytes retained or emitted beyond SHA and count.
        String rawSha=sha(bytes);String text=decode(bytes);
        List<List<String>> records=parseRecords(text,metadata.delimiter().c);int columns=positionAvailable(metadata)?5:4;
        if(records.isEmpty())fail(Reason.INVALID_HEADER,1);
        var header=records.getFirst();if(header.size()!=columns)fail(Reason.INVALID_HEADER,1);
        Set<String> names=new HashSet<>();for(String h:header)if(h.codePoints().allMatch(GscQueryCsvParser::leadingSpaceOrControl)||h.length()>MAX_HEADER||formula(h)||!names.add(h))fail(Reason.INVALID_HEADER,1);
        validateMapping(metadata.mapping(),columns);
        var rows=new ArrayList<Row>();Set<String> seen=new HashSet<>();
        for(int i=1;i<records.size();i++){
            int line=i+1;var fields=records.get(i);if(fields.size()!=columns)fail(Reason.INVALID_CSV,line);
            String query=fields.get(metadata.mapping().query());validateQuery(query,line);String queryHash=sha(query.getBytes(StandardCharsets.UTF_8));if(!seen.add(queryHash))fail(Reason.DUPLICATE_QUERY,line);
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
            boolean candidate=metadata.searchType()==SearchType.WEB&&impressions!=null&&position!=null&&position.compareTo(BigDecimal.valueOf(4))>=0&&position.compareTo(BigDecimal.valueOf(20))<=0;
            rows.add(new Row(i,queryHash,clicks,impressions,ctrValue,position,candidate,zero));
        }
        var declared=new DeclaredMetadata(kind,sha(metadata.siteProperty().getBytes(StandardCharsets.UTF_8)),metadata.startDate(),metadata.endDate(),PACIFIC.getId(),metadata.searchType(),metadata.scope(),metadata.ownerDeclaredFinal(),metadata.countryEquals(),metadata.deviceEquals(),metadata.confirmOnlyDeclaredFilters(),metadata.locale(),metadata.delimiter(),metadata.decimal(),metadata.ctrFormat(),metadata.mapping());
        Coverage coverage=Coverage.OWNER_EXPORTED_TOP_ROWS_UNKNOWN;
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.configVersionId(),importId,REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,declared,rawSha,bytes.length,normalizedSha(binding,declared,rawSha,rows),now,coverage,rows.size(),rows,false,false);
    }
    private PropertyKind validate(Metadata m,Instant now){
        LocalDate today=LocalDate.ofInstant(now,PACIFIC);
        if(!m.confirmOnlyDeclaredFilters()||m.siteProperty()==null||m.siteProperty().length()>4096||m.endDate().isBefore(m.startDate())||ChronoUnit.DAYS.between(m.startDate(),m.endDate())>=MAX_DAYS||m.endDate().isAfter(today)||m.startDate().isBefore(today.minusMonths(16))||
           m.countryEquals()!=null&&!m.countryEquals().matches("[A-Z]{3}"))fail(Reason.INVALID_METADATA,null);
        if(m.scope()!=Scope.OVERALL||!(m.searchType()==SearchType.WEB||m.searchType()==SearchType.IMAGE||m.searchType()==SearchType.VIDEO||m.searchType()==SearchType.NEWS))fail(Reason.INVALID_METADATA,null);
        PropertyKind kind;try{
            if(m.siteProperty().equals("sc-domain:"+binding.expectedDomain()))kind=PropertyKind.DOMAIN;
            else{if(!m.siteProperty().endsWith("/")||!m.siteProperty().equals(ScopeValidator.canonicalUrl(m.siteProperty(),binding.expectedDomain())))fail(Reason.INVALID_METADATA,null);kind=PropertyKind.URL_PREFIX;}
        }catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.INVALID_METADATA,null);return null;}
        return kind;
    }
    private static boolean positionAvailable(Metadata m){return true;}
    private static void validateMapping(Mapping m,int columns){
        List<Integer> indexes=new ArrayList<>(List.of(m.query(),m.clicks(),m.impressions(),m.ctr()));
        if(columns==5){if(m.position()==null)fail(Reason.INVALID_MAPPING,1);indexes.add(m.position());}else if(m.position()!=null)fail(Reason.INVALID_MAPPING,1);
        if(indexes.size()!=columns||new HashSet<>(indexes).size()!=columns||indexes.stream().anyMatch(x->x<0||x>=columns))fail(Reason.INVALID_MAPPING,1);
    }
    /** Exact raw UTF-8 search query; never retained, normalized, interpreted or executed. */
    private static void validateQuery(String raw,int row){
        if(raw==null||raw.isEmpty()||raw.length()>MAX_CELL||raw.codePoints().allMatch(GscQueryCsvParser::leadingSpaceOrControl)||formula(raw))fail(Reason.INVALID_QUERY,row);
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
        int first=s.codePoints().dropWhile(GscQueryCsvParser::leadingSpaceOrControl).findFirst().orElse(-1);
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
            for(Object v:new Object[]{REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,b.workspaceId(),b.projectId(),b.configVersionId(),b.expectedDomain(),file,m.propertyKind(),m.sitePropertySha256(),m.startDate(),m.endDate(),m.timezone(),m.searchType(),m.scope(),m.ownerDeclaredFinal(),m.countryEquals(),m.deviceEquals(),m.confirmOnlyDeclaredFilters(),m.locale(),m.delimiter(),m.decimal(),m.ctrFormat(),m.mapping().query(),m.mapping().clicks(),m.mapping().impressions(),m.mapping().ctr(),m.mapping().position(),rows.size()})update(d,v);
            for(Row r:rows){for(Object v:new Object[]{r.ordinal(),r.querySha256(),r.clicks(),r.impressions(),r.ctr(),r.position(),r.n07Candidate(),r.zeroEncoded().size()})update(d,v);for(Metric v:r.zeroEncoded())update(d,v);}
            return HexFormat.of().formatHex(d.digest());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static void update(MessageDigest d,Object value){if(value==null){d.update(ByteBuffer.allocate(4).putInt(-1).array());return;}byte[] raw=(value instanceof BigDecimal n?n.toPlainString():value.toString()).getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(raw.length).array());d.update(raw);}
    private static String sha(byte[] v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void fail(Reason r,Integer row){throw new Failure(r,row);}
}
