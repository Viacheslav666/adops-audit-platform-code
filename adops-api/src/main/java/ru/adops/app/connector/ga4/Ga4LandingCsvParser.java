package ru.adops.app.connector.ga4;

import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.math.BigDecimal;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Narrow owner-declared GA4 session landing-page table; no file/API/network or raw path retention. */
public final class Ga4LandingCsvParser {
    public static final String REVISION="ga4-landing-csv-v1";
    public static final int MAX_FILE_BYTES=1_048_576,MAX_ROWS=1000,MAX_DAYS=90,MAX_CELL=8192,MAX_HEADER=128;
    private static final long MAX_INTEGER=9_007_199_254_740_991L;
    public enum SourceTrust{OWNER_UPLOADED_UNVERIFIED}
    public enum Coverage{OWNER_EXPORTED_ROWS_UNKNOWN}
    public enum CsvLocale{EN,RU,OTHER}
    public enum Delimiter{COMMA(','),SEMICOLON(';');final char c;Delimiter(char c){this.c=c;}}
    public enum QualityDeclaration{APPLIED,NOT_APPLIED,UNKNOWN}
    public enum Metric{SESSIONS,ENGAGED_SESSIONS}
    public enum LandingKind{PATH,NOT_SET,OTHER}
    public enum Reason{INVALID_METADATA,INVALID_ENCODING,FILE_LIMIT,ROW_LIMIT,INVALID_CSV,INVALID_HEADER,INVALID_MAPPING,INVALID_PATH,DUPLICATE_LANDING,INVALID_NUMBER,INCONSISTENT_METRICS}
    public static final class Failure extends RuntimeException{private final Reason reason;private final Integer row;
        Failure(Reason reason,Integer row){super(reason.name()+(row==null?"":" (row "+row+")"),null,false,false);this.reason=reason;this.row=row;}
        public Reason reason(){return reason;}public Integer row(){return row;}}
    /** Local immutable project origin, not user-provided report authority. */
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String expectedOrigin){
        public Binding{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(configVersionId);if(!validOrigin(expectedOrigin))throw new IllegalArgumentException("Invalid configured origin");}
    }
    public record Mapping(int landingPage,int sessions,int engagedSessions){}
    public record Metadata(String propertyId,String propertyTimezone,String declaredOrigin,LocalDate startDate,LocalDate endDate,
                           String sessionSource,String sessionMedium,boolean confirmSingleWebHostname,boolean confirmOnlyDeclaredFilters,
                           QualityDeclaration thresholding,QualityDeclaration sampling,CsvLocale locale,Delimiter delimiter,Mapping mapping){
        public Metadata{Objects.requireNonNull(startDate);Objects.requireNonNull(endDate);Objects.requireNonNull(thresholding);Objects.requireNonNull(sampling);Objects.requireNonNull(locale);Objects.requireNonNull(delimiter);Objects.requireNonNull(mapping);}
        @Override public String toString(){return "Ga4LandingCsvMetadata[redacted]";}
    }
    public record DeclaredMetadata(String propertyIdSha256,String propertyTimezone,String originSha256,LocalDate startDate,LocalDate endDate,
                                   String sessionSource,String sessionMedium,boolean confirmSingleWebHostname,boolean confirmOnlyDeclaredFilters,
                                   QualityDeclaration thresholding,QualityDeclaration sampling,CsvLocale locale,Delimiter delimiter,Mapping mapping){}
    public record Row(int ordinal,LandingKind landingKind,String landingPathSha256,Long sessions,Long engagedSessions,List<Metric> zeroEncoded){
        public Row{zeroEncoded=List.copyOf(zeroEncoded);if(landingKind==null||(landingKind==LandingKind.PATH)!=(landingPathSha256!=null))throw new IllegalArgumentException("Invalid landing kind");}
    }
    public record Receipt(UUID workspaceId,UUID projectId,UUID configVersionId,UUID importId,String revision,SourceTrust sourceTrust,DeclaredMetadata declared,
                          String rawFileSha256,int rawFileBytes,String normalizedSha256,Instant parsedAt,Coverage coverage,int returnedRows,List<Row> rows,
                          boolean populationCoverageKnown,boolean authorizesMetricPass){
        public Receipt{rows=List.copyOf(rows);if(populationCoverageKnown||authorizesMetricPass||sourceTrust!=SourceTrust.OWNER_UPLOADED_UNVERIFIED)throw new IllegalArgumentException("Unverified CSV cannot authorize claims");}
    }
    private final Binding binding;private final Clock clock;
    public Ga4LandingCsvParser(Binding binding,Clock clock){this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);}
    public Receipt parse(UUID importId,Metadata m,byte[] bytes){
        Objects.requireNonNull(importId);Objects.requireNonNull(m);Instant now=clock.instant();validate(m,now);
        if(bytes==null||bytes.length==0||bytes.length>MAX_FILE_BYTES)fail(Reason.FILE_LIMIT,null);
        String rawSha=sha(bytes);var records=parseRecords(decode(bytes),m.delimiter().c);
        if(records.isEmpty()||records.getFirst().size()!=3)fail(Reason.INVALID_HEADER,1);
        Set<String> names=new HashSet<>();for(String h:records.getFirst())if(h.codePoints().allMatch(Ga4LandingCsvParser::leadingSpaceOrControl)||h.length()>MAX_HEADER||formula(h)||!names.add(h))fail(Reason.INVALID_HEADER,1);
        validateMapping(m.mapping());Set<String> seen=new HashSet<>();var rows=new ArrayList<Row>();
        for(int i=1;i<records.size();i++){
            int line=i+1;var fields=records.get(i);if(fields.size()!=3)fail(Reason.INVALID_CSV,line);
            String raw=fields.get(m.mapping().landingPage());LandingKind kind=landing(raw,line);
            String pathHash=kind==LandingKind.PATH?sha(raw.getBytes(StandardCharsets.UTF_8)):null;
            if(!seen.add(kind.name()+":"+pathHash))fail(Reason.DUPLICATE_LANDING,line);
            var zero=new ArrayList<Metric>();Long sessions=count(fields.get(m.mapping().sessions()),Metric.SESSIONS,zero,line);
            Long engaged=count(fields.get(m.mapping().engagedSessions()),Metric.ENGAGED_SESSIONS,zero,line);
            if(engaged!=null&&(sessions!=null&&engaged>sessions||zero.contains(Metric.SESSIONS)))fail(Reason.INCONSISTENT_METRICS,line);
            rows.add(new Row(i,kind,pathHash,sessions,engaged,zero));
        }
        var declared=new DeclaredMetadata(sha(m.propertyId().getBytes(StandardCharsets.UTF_8)),m.propertyTimezone(),sha(m.declaredOrigin().getBytes(StandardCharsets.UTF_8)),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),m.confirmSingleWebHostname(),m.confirmOnlyDeclaredFilters(),m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping());
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.configVersionId(),importId,REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,declared,rawSha,bytes.length,normalizedSha(binding,declared,rawSha,rows),now,Coverage.OWNER_EXPORTED_ROWS_UNKNOWN,rows.size(),rows,false,false);
    }
    private static boolean validOrigin(String raw){try{
        URI u=URI.create(raw);return "/".equals(u.getRawPath())&&raw.equals(ScopeValidator.canonicalUrl(raw,u.getHost()));
    }catch(RuntimeException invalid){return false;}}
    private void validate(Metadata m,Instant now){
        if(m.propertyId()==null||!m.propertyId().matches("[1-9][0-9]{0,19}")||m.propertyTimezone()==null||m.propertyTimezone().length()>128||
           !ZoneId.getAvailableZoneIds().contains(m.propertyTimezone())||!m.confirmSingleWebHostname()||!m.confirmOnlyDeclaredFilters()||
           !"google".equals(m.sessionSource())||!"organic".equals(m.sessionMedium())||!binding.expectedOrigin().equals(m.declaredOrigin()))fail(Reason.INVALID_METADATA,null);
        LocalDate today=LocalDate.ofInstant(now,ZoneId.of(m.propertyTimezone()));
        if(m.endDate().isBefore(m.startDate())||ChronoUnit.DAYS.between(m.startDate(),m.endDate())>=MAX_DAYS||!m.endDate().isBefore(today))fail(Reason.INVALID_METADATA,null);
    }
    private static void validateMapping(Mapping m){
        var indexes=List.of(m.landingPage(),m.sessions(),m.engagedSessions());
        if(new HashSet<>(indexes).size()!=3||indexes.stream().anyMatch(x->x<0||x>=3))fail(Reason.INVALID_MAPPING,1);
    }
    private static LandingKind landing(String raw,int row){
        if("(not set)".equals(raw))return LandingKind.NOT_SET;
        if("(other)".equals(raw))return LandingKind.OTHER;
        if(raw==null||raw.isEmpty()||raw.length()>MAX_CELL||formula(raw)||!raw.startsWith("/")||raw.startsWith("//")||raw.codePoints().anyMatch(Ga4LandingCsvParser::leadingSpaceOrControl))fail(Reason.INVALID_PATH,row);
        try{
            URI u=URI.create(raw);String path=u.getRawPath();
            if(u.isAbsolute()||u.getRawAuthority()!=null||u.getRawFragment()!=null||path==null||!path.startsWith("/")||
                !u.normalize().getRawPath().equals(path)||path.contains("//")||Arrays.stream(path.split("/",-1)).anyMatch(x->x.equals(".")||x.equals(".."))||path.contains("\\")||path.toLowerCase(Locale.ROOT).matches(".*%(?:2f|5c|2e|25|0[0-9a-f]|1[0-9a-f]|7f).*"))fail(Reason.INVALID_PATH,row);
            return LandingKind.PATH;
        }catch(Failure e){throw e;}catch(RuntimeException invalid){fail(Reason.INVALID_PATH,row);return null;}
    }
    private static Long count(String raw,Metric metric,List<Metric> zero,int row){
        if(unavailable(raw))return null;if(formula(raw)||!raw.matches("[0-9]{1,16}"))fail(Reason.INVALID_NUMBER,row);
        try{long n=Long.parseLong(raw);if(n>MAX_INTEGER)fail(Reason.INVALID_NUMBER,row);if(n==0){zero.add(metric);return null;}return n;}catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.INVALID_NUMBER,row);return null;}
    }
    private static boolean unavailable(String s){return "".equals(s)||"~".equals(s)||"-".equals(s);}
    private static boolean leadingSpaceOrControl(int c){
        return Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c)||Character.getType(c)==Character.FORMAT;
    }
    /** Inspect leading space/control only for formula detection; never normalize the input. */
    private static boolean formula(String s){
        int first=s.codePoints().dropWhile(Ga4LandingCsvParser::leadingSpaceOrControl).findFirst().orElse(-1);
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
    private static void append(List<String> row,StringBuilder field,int line){if(row.size()>=3)fail(Reason.INVALID_CSV,line);row.add(field.toString());field.setLength(0);}
    private static void record(List<List<String>> records,List<String> row){if(records.size()>=MAX_ROWS+1)fail(Reason.ROW_LIMIT,records.size()+1);records.add(List.copyOf(row));}
    private static String normalizedSha(Binding b,DeclaredMetadata m,String file,List<Row> rows){
        try{MessageDigest d=MessageDigest.getInstance("SHA-256");
            for(Object v:new Object[]{REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,b.workspaceId(),b.projectId(),b.configVersionId(),b.expectedOrigin(),file,m.propertyIdSha256(),m.propertyTimezone(),m.originSha256(),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),m.confirmSingleWebHostname(),m.confirmOnlyDeclaredFilters(),m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping().landingPage(),m.mapping().sessions(),m.mapping().engagedSessions(),rows.size()})update(d,v);
            for(Row r:rows){for(Object v:new Object[]{r.ordinal(),r.landingKind(),r.landingPathSha256(),r.sessions(),r.engagedSessions(),r.zeroEncoded().size()})update(d,v);for(Metric v:r.zeroEncoded())update(d,v);}
            return HexFormat.of().formatHex(d.digest());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static void update(MessageDigest d,Object value){if(value==null){d.update(ByteBuffer.allocate(4).putInt(-1).array());return;}byte[] raw=(value instanceof BigDecimal n?n.toPlainString():value.toString()).getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(raw.length).array());d.update(raw);}
    private static String sha(byte[] v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void fail(Reason r,Integer row){throw new Failure(r,row);}
}
