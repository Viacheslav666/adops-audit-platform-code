package ru.adops.app.connector.ga4;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/** Inert, owner-declared GA4 referral table. No network, provider authentication or raw row retention. */
public final class Ga4AiReferralCsvParser {
    public static final String REVISION="ga4-ai-referral-csv-v1";
    public static final String BINDING_REVISION="ga4-ai-referral-owner-v1";
    public static final String HOST_LIST_REVISION="ai-hosts-exact-v1";
    public static final String CATALOG_VERSION="2026-12-23-v1";
    public static final String HEADER="date,sessionSource,sessionMedium,landingPage,sessions";
    public static final int MAX_FILE_BYTES=1_048_576, MAX_ROWS=1000, MAX_PATH_BYTES=2048;
    public static final long MAX_INTEGER=9_007_199_254_740_991L;
    public static final Set<String> HOSTS=Set.of("chatgpt.com","chat.openai.com","claude.ai","perplexity.ai","gemini.google.com","copilot.microsoft.com");
    private static final Instant MIN_INSTANT=Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT=Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final LocalDate MIN_DATE=LocalDate.of(1970,1,1), MAX_DATE=LocalDate.of(9999,12,30);
    private static final DateTimeFormatter UTC_MICROS=new DateTimeFormatterBuilder().appendInstant(6).toFormatter(Locale.ROOT);
    private static final String INSTANT_PATTERN="uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'";
    private static final Pattern ENCODED_UNSAFE=Pattern.compile("%(?:2f|5c|2e|25|3f|23|0[0-9a-f]|1[0-9a-f]|7f)",Pattern.CASE_INSENSITIVE);
    private static final Pattern LABEL=Pattern.compile("[A-Za-z0-9._ -]+");
    private static final Pattern NUMBER=Pattern.compile("0|[1-9][0-9]{0,15}");
    private static final Set<String> SPECIAL_LABELS=Set.of("(direct)","(none)","(not set)","(other)");
    public enum SourceTrust { OWNER_UPLOADED_UNVERIFIED }
    public enum Coverage { OWNER_EXPORTED_ROWS_UNKNOWN }
    public enum SourceSelection { OWNER_EXPORTED_ALL_AVAILABLE_ROWS, OWNER_SELECTED_ROWS }
    public enum QualityDeclaration { YES, NO, UNKNOWN }
    public enum Classification { KNOWN_REFERRAL_PATH, KNOWN_REFERRAL_NO_PATH, KNOWN_NON_REFERRAL, UNRECOGNIZED_SOURCE }
    public enum LandingKind { PATH, NOT_SET, OTHER, UNAVAILABLE }
    public enum SessionsState { POSITIVE, EXPLICIT_ZERO, UNAVAILABLE, NOT_RETAINED }
    public enum Reason { INVALID_METADATA, INVALID_ENCODING, FILE_LIMIT, ROW_LIMIT, INVALID_CSV, INVALID_HEADER, INVALID_ROW, INVALID_DATE, INVALID_SOURCE, INVALID_MEDIUM, INVALID_PATH, INVALID_SESSIONS, DUPLICATE_ROW }
    public static final class Failure extends RuntimeException {
        private final Reason reason; private final Integer row;
        Failure(Reason reason,Integer row) {
            super("GA4_AI_REFERRAL_"+reason.name()+(row==null?"":" (row "+row+")"),null,false,false);
            this.reason=reason; this.row=row;
        }
        public Reason reason(){return reason;}
        public Integer row(){return row;}
    }
    /** Origin comes from the immutable project config, not from an unverified declaration. */
    public record Binding(UUID workspaceId, UUID projectId, UUID configVersionId, String catalogVersionId, String expectedOrigin) {
        public Binding {
            if(workspaceId==null||projectId==null||configVersionId==null||!CATALOG_VERSION.equals(catalogVersionId)||!validOrigin(expectedOrigin))
                throw new IllegalArgumentException("Invalid GA4 AI referral binding");
        }
        @Override public String toString(){return "Ga4AiReferralBinding[redacted]";}
    }
    public record Metadata(String propertyId, String propertyTimezone, String declaredOrigin,
                           LocalDate currentStartDate, LocalDate currentEndDate, LocalDate priorStartDate, LocalDate priorEndDate,
                           Instant declaredExportedAt, SourceSelection sourceSelection,
                           QualityDeclaration thresholding, QualityDeclaration sampling, QualityDeclaration dataLossFromOtherRow,
                           Long declaredProviderRowCount, boolean confirmSingleWebHostname, boolean confirmSamePropertySessionScopeAndFilters,
                           boolean confirmLandingPathWithoutQueryAndNoSensitiveData, boolean confirmExistingExportNoJoinedRows) {
        @Override public String toString(){return "Ga4AiReferralMetadata[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Row(int ordinal, LocalDate date, Classification classification, String sourceHost, LandingKind landingKind,
                      String landingPathSha256, SessionsState sessionsState, Long reportedSessions) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Receipt(UUID workspaceId, UUID projectId, UUID configVersionId, String catalogVersionId, UUID receiptId,
                          SourceTrust sourceTrust, String normalizerRevision, String bindingRevision, String hostListRevision,
                          String expectedOriginSha256, String propertyIdSha256, String propertyTimezone,
                          LocalDate currentStartDate, LocalDate currentEndDate, LocalDate priorStartDate, LocalDate priorEndDate,
                          @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=INSTANT_PATTERN,timezone="UTC") Instant declaredExportedAt,
                          @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=INSTANT_PATTERN,timezone="UTC") Instant currentEndExclusiveAt,
                          SourceSelection sourceSelection, QualityDeclaration thresholding, QualityDeclaration sampling, QualityDeclaration dataLossFromOtherRow,
                          Long declaredProviderRowCount, boolean confirmSingleWebHostname, boolean confirmSamePropertySessionScopeAndFilters,
                          boolean confirmLandingPathWithoutQueryAndNoSensitiveData, boolean confirmExistingExportNoJoinedRows,
                          @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=INSTANT_PATTERN,timezone="UTC") Instant parsedAt,
                          String rawFileSha256, int rawFileBytes, String declarationSha256, String normalizedSha256,
                          int returnedRows, int knownReferralPathRows, int knownReferralNoPathRows, int knownNonReferralRows, int unrecognizedSourceRows,
                          Coverage coverage, boolean populationCoverageKnown, boolean authorizesMetricPass, List<Row> rows) {
        public Receipt { rows=List.copyOf(rows); }
    }

    private record DuplicateKey(LocalDate date,String sourceKey,String medium,String landing) {
        @Override public String toString(){return "DuplicateKey[redacted]";}
    }
    private final Binding binding;
    private final Clock clock;
    public Ga4AiReferralCsvParser(Binding binding,Clock clock){
        this.binding=Objects.requireNonNull(binding); this.clock=Objects.requireNonNull(clock);
    }

    public Receipt parse(UUID receiptId,Metadata m,byte[] bytes){
        Objects.requireNonNull(receiptId);
        Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant endExclusive=validateMetadata(m,now);
        if(bytes==null||bytes.length==0||bytes.length>MAX_FILE_BYTES)throw fail(Reason.FILE_LIMIT,null);
        String rawSha=sha256(bytes);
        String csv=decode(bytes);
        List<Row> rows=parseRows(csv,m);
        int returned=rows.size();
        Long declared=m.declaredProviderRowCount();
        if(declared!=null && (declared<returned || m.sourceSelection()==SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS && declared!=returned))
            throw fail(Reason.INVALID_METADATA,null);
        int path=0,noPath=0,nonReferral=0,unrecognized=0;
        for(Row row:rows) switch(row.classification()){
            case KNOWN_REFERRAL_PATH -> path++;
            case KNOWN_REFERRAL_NO_PATH -> noPath++;
            case KNOWN_NON_REFERRAL -> nonReferral++;
            case UNRECOGNIZED_SOURCE -> unrecognized++;
        }
        String originSha=sha256(binding.expectedOrigin().getBytes(StandardCharsets.UTF_8));
        String propertySha=sha256(m.propertyId().getBytes(StandardCharsets.UTF_8));
        String declarationSha=digestTokens(REVISION,BINDING_REVISION,HOST_LIST_REVISION,SourceTrust.OWNER_UPLOADED_UNVERIFIED,
            binding.workspaceId(),binding.projectId(),binding.configVersionId(),binding.catalogVersionId(),originSha,propertySha,
            m.propertyTimezone(),m.currentStartDate(),m.currentEndDate(),m.priorStartDate(),m.priorEndDate(),m.declaredExportedAt(),endExclusive,
            m.sourceSelection(),m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),declared,
            m.confirmSingleWebHostname(),m.confirmSamePropertySessionScopeAndFilters(),
            m.confirmLandingPathWithoutQueryAndNoSensitiveData(),m.confirmExistingExportNoJoinedRows());
        String normalizedSha=normalizedDigest(declarationSha,receiptId,now,rawSha,bytes.length,Coverage.OWNER_EXPORTED_ROWS_UNKNOWN,false,false,
            returned,path,noPath,nonReferral,unrecognized,rows);
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.configVersionId(),binding.catalogVersionId(),receiptId,
            SourceTrust.OWNER_UPLOADED_UNVERIFIED,REVISION,BINDING_REVISION,HOST_LIST_REVISION,originSha,propertySha,m.propertyTimezone(),
            m.currentStartDate(),m.currentEndDate(),m.priorStartDate(),m.priorEndDate(),m.declaredExportedAt(),endExclusive,
            m.sourceSelection(),m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),declared,
            m.confirmSingleWebHostname(),m.confirmSamePropertySessionScopeAndFilters(),
            m.confirmLandingPathWithoutQueryAndNoSensitiveData(),m.confirmExistingExportNoJoinedRows(),now,rawSha,bytes.length,declarationSha,
            normalizedSha,returned,path,noPath,nonReferral,unrecognized,Coverage.OWNER_EXPORTED_ROWS_UNKNOWN,false,false,rows);
    }

    public static boolean validOrigin(String raw){
        try {
            if(raw==null||raw.length()>4096)return false;
            URI u=URI.create(raw);
            return "/".equals(u.getRawPath()) && u.getRawQuery()==null && u.getRawFragment()==null
                && raw.equals(ScopeValidator.canonicalUrl(raw,u.getHost()));
        }catch(RuntimeException invalid){return false;}
    }
    /** Metadata-only validation before allocating decoded CSV. It is rechecked at parse time. */
    public Instant validateMetadata(Metadata m){return validateMetadata(m,clock.instant().truncatedTo(ChronoUnit.MICROS));}
    /** Validate before decoding CSV. PostgreSQL independently checks its timezone conversion. */
    private Instant validateMetadata(Metadata m,Instant now){
        if(m==null||!validInstant(now)||!validInstant(m.declaredExportedAt())||m.declaredExportedAt().isAfter(now)
            ||m.propertyId()==null||!m.propertyId().matches("[1-9][0-9]{0,19}")
            ||m.propertyTimezone()==null||m.propertyTimezone().length()>128||!ZoneId.getAvailableZoneIds().contains(m.propertyTimezone())
            ||!binding.expectedOrigin().equals(m.declaredOrigin())||m.currentStartDate()==null||m.currentEndDate()==null||m.priorStartDate()==null||m.priorEndDate()==null
            ||m.sourceSelection()==null||m.thresholding()==null||m.sampling()==null||m.dataLossFromOtherRow()==null
            ||(m.declaredProviderRowCount()!=null&&(m.declaredProviderRowCount()<0||m.declaredProviderRowCount()>MAX_INTEGER))
            ||!m.confirmSingleWebHostname()||!m.confirmSamePropertySessionScopeAndFilters()
            ||!m.confirmLandingPathWithoutQueryAndNoSensitiveData()||!m.confirmExistingExportNoJoinedRows())
            throw fail(Reason.INVALID_METADATA,null);
        try {
            if(m.priorStartDate().isBefore(MIN_DATE)||m.currentEndDate().isAfter(MAX_DATE)
                ||ChronoUnit.DAYS.between(m.priorStartDate(),m.priorEndDate())!=27
                ||ChronoUnit.DAYS.between(m.currentStartDate(),m.currentEndDate())!=27
                ||!m.priorEndDate().plusDays(1).equals(m.currentStartDate()))
                throw fail(Reason.INVALID_METADATA,null);
            ZoneId zone=ZoneId.of(m.propertyTimezone());
            LocalDate exportedDay=LocalDate.ofInstant(m.declaredExportedAt(),zone);
            if(ChronoUnit.DAYS.between(m.currentEndDate(),exportedDay)<3)throw fail(Reason.INVALID_METADATA,null);
            Instant end=m.currentEndDate().plusDays(1).atStartOfDay(zone).toInstant();
            if(!validInstant(end))throw fail(Reason.INVALID_METADATA,null);
            return end;
        }catch(DateTimeException|ArithmeticException invalid){throw fail(Reason.INVALID_METADATA,null);}
    }
    private static boolean validInstant(Instant x){
        return x!=null && !x.isBefore(MIN_INSTANT)&&!x.isAfter(MAX_INSTANT)&&x.getNano()%1000==0;
    }

    private static String decode(byte[] bytes){
        try {
            String s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if(s.startsWith("\uFEFF"))s=s.substring(1);
            if(s.codePoints().anyMatch(c->(Character.isISOControl(c)&&c!='\r'&&c!='\n')||Character.getType(c)==Character.FORMAT
                ||Character.getType(c)==Character.SURROGATE))throw fail(Reason.INVALID_ENCODING,null);
            return s;
        }catch(CharacterCodingException invalid){throw fail(Reason.INVALID_ENCODING,null);}
    }
    /** Row-by-row validation with a bounded transient raw tuple set; no raw tuple survives parse. */
    private static List<Row> parseRows(String csv,Metadata m){
        int headerEnd=HEADER.length();
        if(!csv.startsWith(HEADER))throw fail(Reason.INVALID_HEADER,0);
        if(csv.length()==headerEnd)return List.of();
        int at;
        if(csv.startsWith("\r\n",headerEnd))at=headerEnd+2;
        else if(csv.startsWith("\n",headerEnd))at=headerEnd+1;
        else throw fail(Reason.INVALID_HEADER,0);
        var rows=new ArrayList<Row>();
        var seen=new HashSet<DuplicateKey>();
        while(at<csv.length()){
            int ordinal=rows.size()+1;
            if(ordinal>MAX_ROWS)throw fail(Reason.ROW_LIMIT,ordinal);
            int next=at;
            while(next<csv.length()&&csv.charAt(next)!='\r'&&csv.charAt(next)!='\n')next++;
            String line=csv.substring(at,next);
            if(next<csv.length()&&csv.charAt(next)=='\r'&&(next+1>=csv.length()||csv.charAt(next+1)!='\n'))
                throw fail(Reason.INVALID_CSV,ordinal);
            if(line.isEmpty())throw fail(Reason.INVALID_ROW,ordinal);
            rows.add(normalizeRow(ordinal,splitLine(line,ordinal),m,seen));
            at=next;
            if(at<csv.length())at+=csv.charAt(at)=='\r'?2:1;
        }
        return List.copyOf(rows);
    }
    private static List<String> splitLine(String line,int ordinal){
        var fields=new ArrayList<String>(5);
        var field=new StringBuilder();
        boolean quoted=false,closed=false,atStart=true;
        for(int i=0;i<line.length();i++){
            char ch=line.charAt(i);
            if(quoted){
                if(ch=='"'){if(i+1<line.length()&&line.charAt(i+1)=='"'){field.append('"');i++;}else{quoted=false;closed=true;}}
                else field.append(ch);
            }else if(ch==','){
                if(fields.size()>=4)throw fail(Reason.INVALID_ROW,ordinal);
                fields.add(field.toString());field.setLength(0);closed=false;atStart=true;
            }else if(ch=='"'&&atStart&&!closed){quoted=true;atStart=false;}
            else {if(closed||ch=='"')throw fail(Reason.INVALID_CSV,ordinal);field.append(ch);atStart=false;}
        }
        if(quoted)throw fail(Reason.INVALID_CSV,ordinal);
        fields.add(field.toString());
        if(fields.size()!=5)throw fail(Reason.INVALID_ROW,ordinal);
        return fields;
    }
    private static Row normalizeRow(int ordinal,List<String> fields,Metadata m,Set<DuplicateKey> seen){
        LocalDate date=date(fields.get(0),m,ordinal);
        String source=label(fields.get(1),253,Reason.INVALID_SOURCE,ordinal);
        String medium=label(fields.get(2),128,Reason.INVALID_MEDIUM,ordinal);
        String rawPath=fields.get(3);
        LandingKind kind=landing(rawPath,ordinal);
        Long sessions=sessions(fields.get(4),ordinal);
        String lower=source.toLowerCase(Locale.ROOT);
        String host=HOSTS.contains(lower)?lower:null;
        if(!seen.add(new DuplicateKey(date,host!=null?host:source,medium,rawPath)))throw fail(Reason.DUPLICATE_ROW,ordinal);
        if(host==null)return new Row(ordinal,date,Classification.UNRECOGNIZED_SOURCE,null,null,null,SessionsState.NOT_RETAINED,null);
        if(!"referral".equals(medium))return new Row(ordinal,date,Classification.KNOWN_NON_REFERRAL,host,null,null,SessionsState.NOT_RETAINED,null);
        if(kind!=LandingKind.PATH)return new Row(ordinal,date,Classification.KNOWN_REFERRAL_NO_PATH,host,kind,null,SessionsState.NOT_RETAINED,null);
        SessionsState state=sessions==null?SessionsState.UNAVAILABLE:sessions==0?SessionsState.EXPLICIT_ZERO:SessionsState.POSITIVE;
        return new Row(ordinal,date,Classification.KNOWN_REFERRAL_PATH,host,kind,sha256(rawPath.getBytes(StandardCharsets.UTF_8)),state,sessions);
    }
    private static LocalDate date(String raw,Metadata m,int ordinal){
        if(!raw.matches("[0-9]{8}"))throw fail(Reason.INVALID_DATE,ordinal);
        try {
            LocalDate d=LocalDate.parse(raw,DateTimeFormatter.BASIC_ISO_DATE);
            if(d.isBefore(m.priorStartDate())||d.isAfter(m.currentEndDate()))throw fail(Reason.INVALID_DATE,ordinal);
            return d;
        }catch(DateTimeException invalid){throw fail(Reason.INVALID_DATE,ordinal);}
    }
    private static String label(String s,int max,Reason reason,int ordinal){
        if(s.isEmpty()||SPECIAL_LABELS.contains(s))return s;
        if(s.length()>max||s.startsWith(" ")||s.endsWith(" ")||s.startsWith("-")||!LABEL.matcher(s).matches())
            throw fail(reason,ordinal);
        return s;
    }
    private static boolean unsafePathChar(int c){
        return Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c)
            ||Character.getType(c)==Character.FORMAT||Character.getType(c)==Character.SURROGATE;
    }
    private static LandingKind landing(String raw,int ordinal){
        if(raw.isEmpty())return LandingKind.UNAVAILABLE;
        if("(not set)".equals(raw))return LandingKind.NOT_SET;
        if("(other)".equals(raw))return LandingKind.OTHER;
        if(raw.getBytes(StandardCharsets.UTF_8).length>MAX_PATH_BYTES||!raw.startsWith("/")||raw.startsWith("//")
            ||raw.indexOf('\\')>=0||raw.codePoints().anyMatch(Ga4AiReferralCsvParser::unsafePathChar)
            ||ENCODED_UNSAFE.matcher(raw).find())throw fail(Reason.INVALID_PATH,ordinal);
        try {
            URI u=URI.create(raw); String path=u.getRawPath();
            if(u.isAbsolute()||u.getRawAuthority()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||path==null
                ||!path.startsWith("/")||!path.equals(raw)||!u.normalize().getRawPath().equals(path)||path.contains("//")
                ||Arrays.stream(path.split("/",-1)).anyMatch(x->x.equals(".")||x.equals(".."))
                ||!validPercentUtf8(path))throw fail(Reason.INVALID_PATH,ordinal);
            return LandingKind.PATH;
        }catch(IllegalArgumentException invalid){throw fail(Reason.INVALID_PATH,ordinal);}
    }
    /** Reject malformed percent UTF-8 and encoded control/format/whitespace; keep raw spelling for the hash. */
    private static boolean validPercentUtf8(String raw){
        for(int i=0;i<raw.length();){
            if(raw.charAt(i)!='%'){i++;continue;}
            var bytes=new java.io.ByteArrayOutputStream();
            while(i<raw.length()&&raw.charAt(i)=='%'){
                if(i+2>=raw.length())return false;
                int a=Character.digit(raw.charAt(i+1),16),b=Character.digit(raw.charAt(i+2),16);
                if(a<0||b<0)return false;bytes.write(a*16+b);i+=3;
            }
            try{
                String decoded=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
                if(decoded.codePoints().anyMatch(Ga4AiReferralCsvParser::unsafePathChar))return false;
            }catch(CharacterCodingException invalid){return false;}
        }
        return true;
    }
    private static Long sessions(String raw,int ordinal){
        if(raw.isEmpty()||"~".equals(raw)||"-".equals(raw))return null;
        if(!NUMBER.matcher(raw).matches())throw fail(Reason.INVALID_SESSIONS,ordinal);
        long value=Long.parseLong(raw);
        if(value>MAX_INTEGER)throw fail(Reason.INVALID_SESSIONS,ordinal);
        return value;
    }

    public static String canonicalInstant(Instant x){
        if(!validInstant(x))throw new IllegalArgumentException("Invalid canonical instant");
        return UTC_MICROS.format(x);
    }
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public static String sha256(byte[] bytes){return HexFormat.of().formatHex(digest().digest(bytes));}
    private static void token(MessageDigest d,Object value){
        if(value==null){d.update(ByteBuffer.allocate(4).putInt(-1).array());return;}
        String s=value instanceof Instant instant?canonicalInstant(instant):value.toString();
        byte[] raw=s.getBytes(StandardCharsets.UTF_8);
        d.update(ByteBuffer.allocate(4).putInt(raw.length).array());d.update(raw);
    }
    public static String digestTokens(Object... tokens){
        MessageDigest d=digest();for(Object value:tokens)token(d,value);return HexFormat.of().formatHex(d.digest());
    }
    public static String declarationSha256(Receipt r){
        return digestTokens(r.normalizerRevision(),r.bindingRevision(),r.hostListRevision(),r.sourceTrust(),r.workspaceId(),r.projectId(),
            r.configVersionId(),r.catalogVersionId(),r.expectedOriginSha256(),r.propertyIdSha256(),r.propertyTimezone(),
            r.currentStartDate(),r.currentEndDate(),r.priorStartDate(),r.priorEndDate(),r.declaredExportedAt(),r.currentEndExclusiveAt(),
            r.sourceSelection(),r.thresholding(),r.sampling(),r.dataLossFromOtherRow(),r.declaredProviderRowCount(),
            r.confirmSingleWebHostname(),r.confirmSamePropertySessionScopeAndFilters(),r.confirmLandingPathWithoutQueryAndNoSensitiveData(),r.confirmExistingExportNoJoinedRows());
    }
    private static String normalizedDigest(String declarationSha256,UUID receiptId,Instant parsedAt,String rawFileSha256,int rawFileBytes,
                                           Coverage coverage,boolean populationCoverageKnown,boolean authorizesMetricPass,int returnedRows,
                                           int knownReferralPathRows,int knownReferralNoPathRows,int knownNonReferralRows,int unrecognizedSourceRows,List<Row> rows){
        MessageDigest d=digest();
        for(Object value:new Object[]{declarationSha256,receiptId,parsedAt,rawFileSha256,rawFileBytes,coverage,populationCoverageKnown,
                authorizesMetricPass,returnedRows,knownReferralPathRows,knownReferralNoPathRows,knownNonReferralRows,unrecognizedSourceRows})token(d,value);
        for(Row r:rows)for(Object value:new Object[]{r.ordinal(),r.date(),r.classification(),r.sourceHost(),r.landingKind(),r.landingPathSha256(),r.sessionsState(),r.reportedSessions()})token(d,value);
        return HexFormat.of().formatHex(d.digest());
    }
    public static String normalizedSha256(Receipt r){
        return normalizedDigest(r.declarationSha256(),r.receiptId(),r.parsedAt(),r.rawFileSha256(),r.rawFileBytes(),r.coverage(),
            r.populationCoverageKnown(),r.authorizesMetricPass(),r.returnedRows(),r.knownReferralPathRows(),r.knownReferralNoPathRows(),
            r.knownNonReferralRows(),r.unrecognizedSourceRows(),r.rows());
    }
    private static Failure fail(Reason r,Integer row){return new Failure(r,row);}
}
