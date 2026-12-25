package ru.adops.app.connector.lighthouse;

import com.fasterxml.jackson.core.*;
import ru.adops.domain.scope.ScopeValidator;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.regex.Pattern;

/** Pure, bounded normalization of an already saved owner-declared native Lighthouse 12.8.2 LHR.
 * No acquisition, renderer, provider, credentials, raw report persistence or proof of authenticity. */
public final class LighthouseNativeReportParser {
    public static final String REVISION="lighthouse-native-report-v1", SOURCE_VERSION="12.8.2", SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED";
    public static final int MAX_FILE_BYTES=4_194_304,MAX_BASE64_CHARS=5_592_408,MAX_REQUEST_BYTES=6_291_456,
        MAX_REPORTED_ITEMS=500,MAX_RETAINED_ITEMS=100,MAX_RESOURCE_URL=2048,MAX_REPORTED_BYTES=1_000_000_000;
    private static final Instant EARLIEST=Instant.parse("1970-01-01T00:00:00Z"),LATEST=Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final Pattern TIME=Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,6})?Z");
    private static final Pattern CONTROL_ENCODING=Pattern.compile("%(?:[01][0-9a-f]|7f)",Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_ENCODING=Pattern.compile("%(?:2e|2f|5c)",Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter DIGEST_TIME=new DateTimeFormatterBuilder().appendInstant(6).toFormatter(Locale.ROOT);
    private static final JsonFactory JSON=JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxTokenCount(500_000)
            .maxNameLength(256).maxNumberLength(64).maxStringLength(MAX_FILE_BYTES).maxDocumentLength(MAX_FILE_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES).disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    public enum DeclaredOrigin { NATIVE_LOCAL,OPENSEO_NATIVE_EXPORT,PSI_NATIVE_LHR_EXPORT }
    public enum AuditKind {
        JS_UNUSED("unused-javascript"),CSS_UNUSED("unused-css-rules"),IMAGE_RESPONSIVE("uses-responsive-images");
        private final String key;AuditKind(String key){this.key=key;}
        static AuditKind of(String key){for(AuditKind kind:values())if(kind.key.equals(key))return kind;return null;}
    }
    public enum State { MISSING,UNAVAILABLE,MEASURED }
    public enum Reason { INVALID_METADATA,FILE_LIMIT,INVALID_ENCODING,INVALID_REPORT,UNSUPPORTED_VERSION,UNSUPPORTED_MODE,
        INVALID_SCOPE,INVALID_TIME,UNSUPPORTED_PROFILE,REPORT_LIMIT }
    public static final class Failure extends RuntimeException {
        private final Reason reason;
        private Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}
        public Reason reason(){return reason;}
    }
    /** Server-resolved tenant/project/config/catalog scope. No caller-supplied workspace in upload JSON. */
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedDomain){
        public Binding{
            if(workspaceId==null||projectId==null||configVersionId==null||catalogVersionId==null||catalogVersionId.isBlank()||
                catalogVersionId.length()>128||!canonicalHost(expectedDomain))throw fail(Reason.INVALID_METADATA);
        }
    }
    public record Metadata(DeclaredOrigin declaredOrigin,boolean confirmExistingOwnerReport){}
    public record ConfiguredViewport(int width,int height,int dprMilli){
        public ConfiguredViewport{
            if(width<1||width>10_000||height<1||height>10_000||dprMilli<1||dprMilli>10_000)throw fail(Reason.UNSUPPORTED_PROFILE);
        }
    }
    public record Item(int ordinal,String resourceUrlSha256,int totalBytes,int wastedBytes){
        public Item{
            if(ordinal<1||ordinal>MAX_REPORTED_ITEMS||!validHash(resourceUrlSha256)||totalBytes<1||totalBytes>MAX_REPORTED_BYTES||
                wastedBytes<1||wastedBytes>totalBytes)throw fail(Reason.INVALID_REPORT);
        }
        @Override public String toString(){return "LighthouseResource[redacted]";}
    }
    public record AuditSummary(AuditKind auditKind,State state,Integer reportedItemCount,Integer retainedItemCount,Integer omittedZeroCount,
                               Integer omittedUnsupportedCount,Integer omittedLimitCount,List<Item> items){
        public AuditSummary{
            if(auditKind==null||state==null||items==null)throw fail(Reason.INVALID_REPORT);
            items=List.copyOf(items);
            if(state!=State.MEASURED){
                if(reportedItemCount!=null||retainedItemCount!=null||omittedZeroCount!=null||omittedUnsupportedCount!=null||
                    omittedLimitCount!=null||!items.isEmpty())throw fail(Reason.INVALID_REPORT);
            }else{
                if(!bounded(reportedItemCount,MAX_REPORTED_ITEMS)||!bounded(retainedItemCount,MAX_RETAINED_ITEMS)||
                    !bounded(omittedZeroCount,MAX_REPORTED_ITEMS)||!bounded(omittedUnsupportedCount,MAX_REPORTED_ITEMS)||
                    !bounded(omittedLimitCount,MAX_REPORTED_ITEMS)||retainedItemCount!=items.size()||
                    reportedItemCount!=retainedItemCount+omittedZeroCount+omittedUnsupportedCount+omittedLimitCount||
                    omittedLimitCount>0&&retainedItemCount!=MAX_RETAINED_ITEMS)throw fail(Reason.INVALID_REPORT);
                int prior=0;for(Item item:items){if(item==null||item.ordinal()<=prior||item.ordinal()>reportedItemCount-omittedLimitCount)throw fail(Reason.INVALID_REPORT);prior=item.ordinal();}
            }
        }
        @Override public String toString(){return "LighthouseAudit[redacted]";}
    }
    public record Receipt(String normalizerRevision,String sourceVersion,String sourceTrust,UUID workspaceId,UUID projectId,UUID configVersionId,
        String catalogVersionId,String expectedDomain,DeclaredOrigin declaredOrigin,String pageUrlSha256,Instant observedAt,String rawFileSha256,
        int rawFileBytes,String formFactor,ConfiguredViewport configuredViewport,boolean populationCoverageKnown,boolean authorizesMetricPass,
        List<AuditSummary> audits,String normalizedSha256){
        public Receipt{
            if(!REVISION.equals(normalizerRevision)||!SOURCE_VERSION.equals(sourceVersion)||!SOURCE_TRUST.equals(sourceTrust)||
                workspaceId==null||projectId==null||configVersionId==null||catalogVersionId==null||catalogVersionId.isBlank()||catalogVersionId.length()>128||
                !canonicalHost(expectedDomain)||declaredOrigin==null||!validHash(pageUrlSha256)||observedAt==null||observedAt.isBefore(EARLIEST)||
                observedAt.isAfter(LATEST)||observedAt.getNano()%1000!=0||!validHash(rawFileSha256)||rawFileBytes<1||rawFileBytes>MAX_FILE_BYTES||
                !("mobile".equals(formFactor)||"desktop".equals(formFactor))||configuredViewport==null||populationCoverageKnown||authorizesMetricPass||
                audits==null||audits.size()!=AuditKind.values().length||normalizedSha256!=null&&!validHash(normalizedSha256))throw fail(Reason.INVALID_REPORT);
            audits=List.copyOf(audits);
            for(int i=0;i<audits.size();i++)if(audits.get(i).auditKind()!=AuditKind.values()[i])throw fail(Reason.INVALID_REPORT);
        }
        @Override public String toString(){return "LighthouseNativeReceipt[redacted]";}
    }
    private final Binding binding;private final Clock clock;
    public LighthouseNativeReportParser(Binding binding,Clock clock){
        this.binding=Objects.requireNonNull(binding);this.clock=Objects.requireNonNull(clock);
    }

    /** Canonical padded RFC4648; precheck decoded size before allocation. Caller owns/wipes output. */
    public static byte[] decodeFile(String encoded){
        if(encoded==null||encoded.isEmpty()||encoded.length()>MAX_BASE64_CHARS)throw fail(Reason.FILE_LIMIT);
        if(encoded.length()%4!=0)throw fail(Reason.INVALID_ENCODING);
        int padding=encoded.endsWith("==")?2:encoded.endsWith("=")?1:0;
        long bytes=(long)encoded.length()/4*3-padding;
        if(bytes>MAX_FILE_BYTES)throw fail(Reason.FILE_LIMIT);
        if(bytes<1)throw fail(Reason.INVALID_ENCODING);
        for(int i=0;i<encoded.length()-padding;i++){
            char c=encoded.charAt(i);
            if(!(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='+'||c=='/'))throw fail(Reason.INVALID_ENCODING);
        }
        byte[] raw;try{raw=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException ex){throw fail(Reason.INVALID_ENCODING);}
        if(raw.length!=bytes||!encoded.equals(Base64.getEncoder().encodeToString(raw))){Arrays.fill(raw,(byte)0);throw fail(Reason.INVALID_ENCODING);}
        return raw;
    }
    public Receipt parse(Metadata metadata,byte[] raw){
        if(metadata==null||metadata.declaredOrigin()==null||!metadata.confirmExistingOwnerReport())throw fail(Reason.INVALID_METADATA);
        if(raw==null||raw.length==0||raw.length>MAX_FILE_BYTES)throw fail(Reason.FILE_LIMIT);
        if(raw.length>=3&&(raw[0]&255)==0xef&&(raw[1]&255)==0xbb&&(raw[2]&255)==0xbf)throw fail(Reason.INVALID_ENCODING);
        String rawSha=sha(raw);char[] chars=new char[raw.length];
        try{
            CharBuffer buffer=CharBuffer.wrap(chars);
            CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            if(!decoder.decode(ByteBuffer.wrap(raw),buffer,true).isUnderflow()||!decoder.flush(buffer).isUnderflow())throw fail(Reason.INVALID_ENCODING);
            // First structural pass rejects other native versions/modes before interpreting version-specific fields.
            // Both passes are bounded and validate ignored subtrees; no generic report tree is retained.
            preflight(chars,buffer.position());
            Native nativeReport;
            try(JsonParser parser=JSON.createParser(chars,0,buffer.position())){
                if(next(parser)!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
                nativeReport=readRoot(parser);
                if(next(parser)!=null)throw fail(Reason.INVALID_REPORT);
            }
            if(!SOURCE_VERSION.equals(nativeReport.version))throw fail(Reason.UNSUPPORTED_VERSION);
            if(!"navigation".equals(nativeReport.mode))throw fail(Reason.UNSUPPORTED_MODE);
            if(!nativeReport.runWarningsSeen||nativeReport.runWarningsNonempty||nativeReport.runtimeInvalid)throw fail(Reason.INVALID_REPORT);
            String page=page(nativeReport.requested);
            if(!page.equals(page(nativeReport.main))||!page.equals(page(nativeReport.display))||
                nativeReport.finalSeen&&!page.equals(page(nativeReport.finalUrl)))throw fail(Reason.INVALID_SCOPE);
            Instant observed=observed(nativeReport.fetchTime);
            Settings settings=nativeReport.settings;
            if(settings==null||settings.viewport==null)throw fail(Reason.UNSUPPORTED_PROFILE);
            var audits=new ArrayList<AuditSummary>(3);
            if(nativeReport.audits==null)throw fail(Reason.INVALID_REPORT);
            for(AuditKind kind:AuditKind.values())audits.add(nativeReport.audits.getOrDefault(kind,unavailable(kind,State.MISSING)));
            String pageSha=sha(page.getBytes(StandardCharsets.UTF_8));
            Receipt preliminary=receipt(metadata,pageSha,observed,rawSha,raw.length,settings,audits,null);
            return receipt(metadata,pageSha,observed,rawSha,raw.length,settings,audits,normalizedSha(preliminary));
        }catch(Failure e){throw e;}
        catch(com.fasterxml.jackson.core.exc.StreamConstraintsException e){throw fail(Reason.REPORT_LIMIT);}
        catch(Exception e){throw fail(Reason.INVALID_REPORT);}
        finally{Arrays.fill(chars,'\0');}
    }
    private Receipt receipt(Metadata metadata,String page,Instant observed,String rawSha,int rawBytes,Settings settings,List<AuditSummary> audits,String digest){
        return new Receipt(REVISION,SOURCE_VERSION,SOURCE_TRUST,binding.workspaceId(),binding.projectId(),binding.configVersionId(),binding.catalogVersionId(),
            binding.expectedDomain(),metadata.declaredOrigin(),page,observed,rawSha,rawBytes,settings.formFactor,settings.viewport,false,false,audits,digest);
    }
    private static void preflight(char[] chars,int length)throws java.io.IOException{
        String version=null,mode=null;
        try(JsonParser p=JSON.createParser(chars,0,length)){
            if(next(p)!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
            for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
                String name=field(p,t);JsonToken value=next(p);
                if("lighthouseVersion".equals(name))version=text(p,value,64);
                else if("gatherMode".equals(name))mode=text(p,value,64);
                else skip(p,value);
            }
            if(next(p)!=null)throw fail(Reason.INVALID_REPORT);
        }
        if(!SOURCE_VERSION.equals(version))throw fail(Reason.UNSUPPORTED_VERSION);
        if(!"navigation".equals(mode))throw fail(Reason.UNSUPPORTED_MODE);
    }
    private static final class Native {
        String version,mode,requested,main,display,finalUrl,fetchTime;boolean finalSeen,runWarningsSeen,runWarningsNonempty,runtimeInvalid;
        Settings settings;EnumMap<AuditKind,AuditSummary> audits;
    }
    private static Native readRoot(JsonParser p)throws java.io.IOException{
        var out=new Native();
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken value=next(p);
            switch(name){
                case "lighthouseVersion"->out.version=text(p,value,64);
                case "gatherMode"->out.mode=text(p,value,64);
                case "requestedUrl"->out.requested=text(p,value,ScopeValidator.MAX_URL_LENGTH);
                case "mainDocumentUrl"->out.main=text(p,value,ScopeValidator.MAX_URL_LENGTH);
                case "finalDisplayedUrl"->out.display=text(p,value,ScopeValidator.MAX_URL_LENGTH);
                case "finalUrl"->{out.finalSeen=true;out.finalUrl=text(p,value,ScopeValidator.MAX_URL_LENGTH);}
                case "fetchTime"->out.fetchTime=text(p,value,64);
                case "runWarnings"->{out.runWarningsSeen=true;out.runWarningsNonempty=warnings(p,value);}
                case "runtimeError"->{out.runtimeInvalid=value!=JsonToken.VALUE_NULL;skip(p,value);}
                case "configSettings"->out.settings=settings(p,value);
                case "audits"->out.audits=audits(p,value);
                default->skip(p,value);
            }
        }
        return out;
    }
    private record Settings(String formFactor,ConfiguredViewport viewport){}
    private record Screen(Boolean disabled,Boolean mobile,Integer width,Integer height,Integer dprMilli){}
    private static Settings settings(JsonParser p,JsonToken value)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.UNSUPPORTED_PROFILE);
        String factor=null;Screen screen=null;
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken v=next(p);
            if("formFactor".equals(name))factor=text(p,v,16);
            else if("screenEmulation".equals(name))screen=screen(p,v);
            else skip(p,v);
        }
        if(!("mobile".equals(factor)||"desktop".equals(factor))||screen==null||!Boolean.FALSE.equals(screen.disabled)||
            screen.mobile==null||screen.mobile!="mobile".equals(factor)||screen.width==null||screen.height==null||screen.dprMilli==null)
            throw fail(Reason.UNSUPPORTED_PROFILE);
        return new Settings(factor,new ConfiguredViewport(screen.width,screen.height,screen.dprMilli));
    }
    private static Screen screen(JsonParser p,JsonToken value)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.UNSUPPORTED_PROFILE);
        Boolean disabled=null,mobile=null;Integer width=null,height=null,dpr=null;
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken v=next(p);
            switch(name){
                case "disabled"->disabled=bool(v);
                case "mobile"->mobile=bool(v);
                case "width"->width=integer(p,v,10_000);
                case "height"->height=integer(p,v,10_000);
                case "deviceScaleFactor"->{
                    BigDecimal n=number(p,v);
                    if(n.signum()<=0||n.compareTo(BigDecimal.TEN)>0||n.stripTrailingZeros().scale()>3)throw fail(Reason.UNSUPPORTED_PROFILE);
                    dpr=n.scaleByPowerOfTen(3).intValueExact();
                }
                default->skip(p,v);
            }
        }
        return new Screen(disabled,mobile,width,height,dpr);
    }
    private static EnumMap<AuditKind,AuditSummary> audits(JsonParser p,JsonToken value)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
        var out=new EnumMap<AuditKind,AuditSummary>(AuditKind.class);
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String key=field(p,t);JsonToken v=next(p);AuditKind kind=AuditKind.of(key);
            if(kind==null)skip(p,v);else out.put(kind,audit(p,v,kind));
        }
        return out;
    }
    private static AuditSummary audit(JsonParser p,JsonToken value,AuditKind kind)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
        String id=null,mode=null;boolean scoreSeen=false,errorSeen=false,warn=false;BigDecimal score=null;AuditSummary detail=null;
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken v=next(p);
            switch(name){
                case "id"->id=text(p,v,128);
                case "scoreDisplayMode"->mode=text(p,v,64);
                case "score"->{scoreSeen=true;if(v!=JsonToken.VALUE_NULL)score=number(p,v);}
                case "warnings"->warn=warnings(p,v);
                case "errorMessage"->{errorSeen=true;if(v!=JsonToken.VALUE_NULL&&v!=JsonToken.VALUE_STRING)throw fail(Reason.INVALID_REPORT);}
                case "details"->{if(v!=JsonToken.VALUE_NULL)detail=details(p,v,kind);}
                default->skip(p,v);
            }
        }
        if(!kind.key.equals(id)||mode==null||!scoreSeen)throw fail(Reason.INVALID_REPORT);
        if("metricSavings".equals(mode)){
            // Validate every computed detail/row before warning-related downgrade.
            if(score==null||score.signum()<0||score.compareTo(BigDecimal.ONE)>0||errorSeen||detail==null)throw fail(Reason.INVALID_REPORT);
            return warn?unavailable(kind,State.UNAVAILABLE):detail;
        }
        if(!Set.of("error","notApplicable","manual").contains(mode)||score!=null||detail!=null)throw fail(Reason.INVALID_REPORT);
        return unavailable(kind,State.UNAVAILABLE);
    }
    private static AuditSummary details(JsonParser p,JsonToken value,AuditKind kind)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
        String type=null;AuditSummary summary=null;
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken v=next(p);
            if("type".equals(name))type=text(p,v,64);
            else if("items".equals(name))summary=items(p,v,kind);
            else skip(p,v);
        }
        if(!"opportunity".equals(type)||summary==null)throw fail(Reason.INVALID_REPORT);
        return summary;
    }
    private record NativeItem(String url,Integer total,Integer wasted){}
    private static NativeItem item(JsonParser p,JsonToken value)throws java.io.IOException{
        if(value!=JsonToken.START_OBJECT)throw fail(Reason.INVALID_REPORT);
        String url=null;boolean urlSeen=false;Integer total=null,wasted=null;
        for(JsonToken t=next(p);t!=JsonToken.END_OBJECT;t=next(p)){
            String name=field(p,t);JsonToken v=next(p);
            switch(name){
                case "url"->{
                    urlSeen=true;if(v!=JsonToken.VALUE_STRING)throw fail(Reason.INVALID_REPORT);
                    // A long or non-literal URL is unsupported, not an accepted hashed value.
                    if(p.getTextLength()<=MAX_RESOURCE_URL)url=p.getText();
                }
                case "totalBytes"->total=integer(p,v,MAX_REPORTED_BYTES);
                case "wastedBytes"->wasted=integer(p,v,MAX_REPORTED_BYTES);
                default->skip(p,v);
            }
        }
        if(!urlSeen||total==null||wasted==null||wasted>total)throw fail(Reason.INVALID_REPORT);
        return new NativeItem(url,total,wasted);
    }
    private static AuditSummary items(JsonParser p,JsonToken value,AuditKind kind)throws java.io.IOException{
        if(value!=JsonToken.START_ARRAY)throw fail(Reason.INVALID_REPORT);
        int reported=0,zeros=0,unsupported=0,limited=0;var retained=new ArrayList<Item>();
        for(JsonToken v=next(p);v!=JsonToken.END_ARRAY;v=next(p)){
            if(++reported>MAX_REPORTED_ITEMS)throw fail(Reason.REPORT_LIMIT);
            NativeItem item=item(p,v);
            if(!resource(item.url)){unsupported++;continue;}
            if(item.wasted==0){zeros++;continue;}
            if(retained.size()>=MAX_RETAINED_ITEMS){limited++;continue;}
            retained.add(new Item(reported,sha(item.url.getBytes(StandardCharsets.UTF_8)),item.total,item.wasted));
        }
        return new AuditSummary(kind,State.MEASURED,reported,retained.size(),zeros,unsupported,limited,retained);
    }
    private static AuditSummary unavailable(AuditKind kind,State state){return new AuditSummary(kind,state,null,null,null,null,null,List.of());}
    private static boolean warnings(JsonParser p,JsonToken value)throws java.io.IOException{
        if(value!=JsonToken.START_ARRAY)throw fail(Reason.INVALID_REPORT);boolean nonempty=false;
        for(JsonToken t=next(p);t!=JsonToken.END_ARRAY;t=next(p)){
            if(t!=JsonToken.VALUE_STRING)throw fail(Reason.INVALID_REPORT);nonempty=true;
        }
        return nonempty;
    }

    /** All tokens, including ignored nested native structures, get structural and decoded Unicode validation. */
    private static JsonToken next(JsonParser p)throws java.io.IOException{
        JsonToken t=p.nextToken();
        if(t==JsonToken.FIELD_NAME||t==JsonToken.VALUE_STRING){
            char[] chars=p.getTextCharacters();int offset=p.getTextOffset(),end=offset+p.getTextLength();
            for(int i=offset;i<end;i++){
                char c=chars[i];
                if(Character.isHighSurrogate(c)){if(++i>=end||!Character.isLowSurrogate(chars[i]))throw fail(Reason.INVALID_ENCODING);}
                else if(Character.isLowSurrogate(c))throw fail(Reason.INVALID_ENCODING);
            }
        }
        return t;
    }
    private static void skip(JsonParser p,JsonToken current)throws java.io.IOException{
        if(current==null||current==JsonToken.FIELD_NAME||current==JsonToken.END_OBJECT||current==JsonToken.END_ARRAY)throw fail(Reason.INVALID_REPORT);
        if(current==JsonToken.START_OBJECT||current==JsonToken.START_ARRAY){
            int depth=1;while(depth>0){
                JsonToken t=next(p);if(t==null)throw fail(Reason.INVALID_REPORT);
                if(t==JsonToken.START_OBJECT||t==JsonToken.START_ARRAY)depth++;
                else if(t==JsonToken.END_OBJECT||t==JsonToken.END_ARRAY)depth--;
            }
        }
    }
    private static String field(JsonParser p,JsonToken token)throws java.io.IOException{
        if(token!=JsonToken.FIELD_NAME)throw fail(Reason.INVALID_REPORT);return p.currentName();
    }
    private static String text(JsonParser p,JsonToken token,int max)throws java.io.IOException{
        if(token!=JsonToken.VALUE_STRING||p.getTextLength()>max)throw fail(Reason.INVALID_REPORT);return p.getText();
    }
    private static boolean bool(JsonToken token){
        if(token==JsonToken.VALUE_TRUE)return true;if(token==JsonToken.VALUE_FALSE)return false;throw fail(Reason.INVALID_REPORT);
    }
    private static BigDecimal number(JsonParser p,JsonToken token)throws java.io.IOException{
        if(token!=JsonToken.VALUE_NUMBER_INT&&token!=JsonToken.VALUE_NUMBER_FLOAT)throw fail(Reason.INVALID_REPORT);
        return p.getDecimalValue();
    }
    private static int integer(JsonParser p,JsonToken token,int max)throws java.io.IOException{
        BigDecimal n=number(p,token);
        if(n.signum()<0||n.compareTo(BigDecimal.valueOf(max))>0||n.stripTrailingZeros().scale()>0)throw fail(Reason.INVALID_REPORT);
        return n.intValueExact();
    }
    private Instant observed(String raw){
        if(raw==null||!TIME.matcher(raw).matches())throw fail(Reason.INVALID_TIME);
        try{
            Instant at=LocalDateTime.parse(raw.substring(0,raw.length()-1)).toInstant(ZoneOffset.UTC);
            if(at.isBefore(EARLIEST)||at.isAfter(clock.instant()))throw fail(Reason.INVALID_TIME);return at;
        }catch(DateTimeException e){throw fail(Reason.INVALID_TIME);}
    }
    private String page(String raw){
        if(!asciiUrl(raw,ScopeValidator.MAX_URL_LENGTH)||PAGE_ENCODING.matcher(raw).find()||CONTROL_ENCODING.matcher(raw).find())throw fail(Reason.INVALID_SCOPE);
        try{
            URI u=URI.create(raw);
            if(!"https".equals(u.getScheme())||!binding.expectedDomain().equals(u.getHost())||!binding.expectedDomain().equals(u.getRawAuthority())||
                u.getPort()!=-1||u.getRawUserInfo()!=null||u.getRawFragment()!=null)throw fail(Reason.INVALID_SCOPE);
            String path=u.getRawPath();
            if(path==null||path.isEmpty()||!u.normalize().getRawPath().equals(path)||path.contains("\\")||
                Arrays.stream(path.split("/",-1)).anyMatch(s->s.equals(".")||s.equals("..")))throw fail(Reason.INVALID_SCOPE);
            return raw;
        }catch(Failure e){throw e;}catch(RuntimeException e){throw fail(Reason.INVALID_SCOPE);}
    }
    private static boolean resource(String raw){
        if(!asciiUrl(raw,MAX_RESOURCE_URL)||CONTROL_ENCODING.matcher(raw).find())return false;
        try{
            URI u=URI.create(raw);String scheme=u.getScheme(),host=u.getHost(),authority=u.getRawAuthority();int port=u.getPort();
            if(scheme==null||!("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))||host==null||authority==null||
                u.getRawUserInfo()!=null||u.getRawFragment()!=null)return false;
            return port==-1?authority.equals(host):port>=1&&port<=65535&&authority.startsWith(host+":")&&authority.substring(host.length()+1).matches("[0-9]+");
        }catch(RuntimeException ex){return false;}
    }
    private static boolean asciiUrl(String raw,int max){return raw!=null&&!raw.isEmpty()&&raw.length()<=max&&raw.chars().allMatch(c->c>=33&&c<=126);}
    private static boolean canonicalHost(String host){
        try{return host!=null&&host.equals(ScopeValidator.canonicalClaimHost(host));}catch(RuntimeException e){return false;}
    }
    private static boolean validHash(String h){return h!=null&&h.matches("[0-9a-f]{64}");}
    private static boolean bounded(Integer n,int max){return n!=null&&n>=0&&n<=max;}

    /** Exact primitive token digest. Immutable receipt lifecycle IDs are deliberately not part of this sequence. */
    public static String normalizedSha(Receipt r){
        MessageDigest d=digest();
        for(Object value:new Object[]{r.normalizerRevision(),r.sourceVersion(),r.sourceTrust(),r.workspaceId(),r.projectId(),r.configVersionId(),
            r.catalogVersionId(),r.expectedDomain(),r.declaredOrigin(),r.pageUrlSha256(),DIGEST_TIME.format(r.observedAt()),r.rawFileSha256(),r.rawFileBytes(),
            r.formFactor(),r.configuredViewport().width(),r.configuredViewport().height(),r.configuredViewport().dprMilli(),r.populationCoverageKnown(),
            r.authorizesMetricPass(),r.audits().size()})token(d,value);
        for(AuditSummary audit:r.audits()){
            for(Object value:new Object[]{audit.auditKind(),audit.state(),audit.reportedItemCount(),audit.retainedItemCount(),audit.omittedZeroCount(),
                audit.omittedUnsupportedCount(),audit.omittedLimitCount(),audit.items().size()})token(d,value);
            for(Item item:audit.items())for(Object value:new Object[]{item.ordinal(),item.resourceUrlSha256(),item.totalBytes(),item.wastedBytes()})token(d,value);
        }
        return HexFormat.of().formatHex(d.digest());
    }
    private static void token(MessageDigest d,Object value){
        if(value==null){d.update(new byte[]{'N',';'});return;}
        byte[] bytes=value.toString().getBytes(StandardCharsets.UTF_8);
        d.update(("V"+bytes.length+":").getBytes(StandardCharsets.US_ASCII));d.update(bytes);d.update((byte)';');
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static String sha(byte[] bytes){return HexFormat.of().formatHex(digest().digest(bytes));}
    private static Failure fail(Reason reason){return new Failure(reason);}
}
