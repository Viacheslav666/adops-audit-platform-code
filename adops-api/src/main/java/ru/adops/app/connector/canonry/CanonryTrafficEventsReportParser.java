package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;

/** Owner-held masked Canonry reported crawler event observations only; no capture, acquisition, authenticity or population coverage assertion. */
public final class CanonryTrafficEventsReportParser {
    public static final String SCHEMA="canonry-traffic-events-owner-file-v1",ADAPTER_REVISION="canonry-traffic-events-offline-v1",
        SOURCE_KIND="CANONRY_TRAFFIC_EVENTS_OWNER",SOURCE_VERSION="owner-upload-v1",NORMALIZER_REVISION="canonry-v7.200.0-traffic-events-v1",
        BINDING_REVISION="canonry-traffic-events-binding-v1",SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",CATALOG="2026-12-23-v1";
    public static final int MIN_FILE_BYTES=774,MAX_FILE_BYTES=131072,MIN_BASE64_CHARS=1032,MAX_BASE64_CHARS=174764,MAX_NATIVE_BYTES=8388608;
    public static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String INVALID="INVALID_CANONRY_TRAFFIC_EVENTS_REPORT",FORMAT="INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT",SCOPE="INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE",LIMIT="CANONRY_TRAFFIC_EVENTS_FILE_LIMIT";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8)
        .maxStringLength(128).maxNameLength(64).maxNumberLength(12).maxTokenCount(8000).maxDocumentLength(MAX_FILE_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES).disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    // Stored typed receipts have a few more wrapper fields than the raw file; no raw bytes are accepted by this mapper.
    private static final ObjectMapper MODEL=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final String[] FILE_KEYS={"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","sourceIdSha256","windowStart","windowEnd","counts","rows"},RECEIPT_KEYS={"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","sourceIdSha256","windowStart","windowEnd","counts","rows"},COUNT_KEYS={"nativeEventRowsCount","retainedCount","omittedUnknownBotCount","omittedUnknownVerificationCount","omittedClaimedUnverifiedCount","omittedNoneligibleCount","omittedUnsupportedPathCount","omittedIncompleteManifestCount","omittedLimitCount"},ROW_KEYS={"ordinal","tsHour","botId","verificationStatus","pathSha256","pathClass","status","hits","verificationUnattributedHits","manifestUsages"};
    private CanonryTrafficEventsReportParser(){}
    public static final class Problem extends IllegalArgumentException{
        private final String code;private final Integer ordinal;
        private Problem(String code,Integer ordinal){super(code,null);this.code=code;this.ordinal=ordinal;}
        public String code(){return code;}public Integer ordinal(){return ordinal;}
        @Override public String toString(){return code;}
    }
    private static Problem problem(String code,Integer ordinal){return new Problem(code,ordinal);}
    private static Problem invalid(){return problem(INVALID,null);}
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOrigin){
        public Binding{
            if(workspaceId==null||projectId==null||configVersionId==null||!CATALOG.equals(catalogVersionId)||expectedOrigin==null||
                !expectedOrigin.equals(CanonryTrafficEventsReportParser.expectedOrigin(expectedOrigin)))throw problem(SCOPE,null);
        }
        @Override public String toString(){return "CanonryTrafficEventsBinding[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"nativeEventRowsCount","retainedCount","omittedUnknownBotCount","omittedUnknownVerificationCount","omittedClaimedUnverifiedCount","omittedNoneligibleCount","omittedUnsupportedPathCount","omittedIncompleteManifestCount","omittedLimitCount"})
    public record Counts(int nativeEventRowsCount,int retainedCount,int omittedUnknownBotCount,int omittedUnknownVerificationCount,int omittedClaimedUnverifiedCount,int omittedNoneligibleCount,int omittedUnsupportedPathCount,int omittedIncompleteManifestCount,int omittedLimitCount){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"manifestSha256","hits"})
    public record ManifestUsage(String manifestSha256,int hits){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"ordinal","tsHour","botId","verificationStatus","pathSha256","pathClass","status","hits","verificationUnattributedHits","manifestUsages"})
    public record Row(int ordinal,String tsHour,String botId,String verificationStatus,String pathSha256,String pathClass,int status,int hits,int verificationUnattributedHits,List<ManifestUsage> manifestUsages){
        public Row{manifestUsages=List.copyOf(manifestUsages);}
    }
    private record HourlyKey(String tsHour,String botId,String verificationStatus,String pathSha256,int status){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","sourceIdSha256","windowStart","windowEnd","counts","rows"})
    public record FileData(String schema,String adapterRevision,String nativeFileSha256,int nativeFileBytes,String nativeRelease,String expectedOriginSha256,String sourceIdSha256,String windowStart,String windowEnd,Counts counts,List<Row> rows){public FileData{rows=List.copyOf(rows);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","sourceIdSha256","windowStart","windowEnd","counts","rows"})
    public record Receipt(UUID receiptId,UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOriginSha256,String source,String sourceVersion,String normalizerRevision,String bindingRevision,String sourceTrust,boolean authorizesMetricPass,boolean populationCoverageKnown,String parsedAt,String fileSha256,int fileBytes,String bindingSha256,String declarationSha256,String normalizedSha256,String nativeRelease,String nativeFileSha256,int nativeFileBytes,String adapterRevision,String sourceIdSha256,String windowStart,String windowEnd,Counts counts,List<Row> rows){public Receipt{rows=List.copyOf(rows);}}
    public static String expectedOrigin(String configuredSiteUrl){
        try{return BrowserComparisonReportParser.expectedOrigin(configuredSiteUrl);}catch(RuntimeException e){throw problem(SCOPE,null);}
    }
    public static String timestamp(Instant at){
        try{if(at==null||at.getNano()%1000!=0||at.isBefore(Instant.EPOCH)||at.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z")))throw invalid();return MICRO.format(at);}catch(RuntimeException e){throw invalid();}
    }
    private static Instant micro(String raw){try{var at=Instant.parse(raw);if(!timestamp(at).equals(raw))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    public static byte[] decodeFile(String value){
        if(value==null)throw problem(FORMAT,null);int n=value.length();if(n>MAX_BASE64_CHARS)throw problem(LIMIT,null);
        if(n<MIN_BASE64_CHARS||n%4!=0)throw problem(FORMAT,null);
        int padding=value.endsWith("==")?2:value.endsWith("=")?1:0,data=n-padding;
        for(int i=0;i<data;i++)if(sextet(value.charAt(i))<0)throw problem(FORMAT,null);
        if(data==0||padding!=0&&(sextet(value.charAt(data-1))&(padding==2?15:3))!=0)throw problem(FORMAT,null);
        if(n/4*3-padding>MAX_FILE_BYTES)throw problem(LIMIT,null);
        if(n/4*3-padding<MIN_FILE_BYTES)throw problem(FORMAT,null);
        try{return Base64.getDecoder().decode(value);}catch(IllegalArgumentException e){throw problem(FORMAT,null);}
    }
    private static int sextet(char c){return c>='A'&&c<='Z'?c-'A':c>='a'&&c<='z'?c-'a'+26:c>='0'&&c<='9'?c-'0'+52:c=='+'?62:c=='/'?63:-1;}
    public static Receipt parse(Binding b,UUID receiptId,Instant parsedAt,byte[] raw){
        if(b==null||receiptId==null)throw problem(SCOPE,null);
        if(raw==null||raw.length<MIN_FILE_BYTES)throw problem(FORMAT,null);if(raw.length>MAX_FILE_BYTES)throw problem(LIMIT,null);
        for(byte v:raw)if(v<33||v>126||v=='\\')throw problem(FORMAT,null);
        try{
            var node=JSON.readTree(raw);var f=file(node);
            if(!Arrays.equals(raw,MODEL.writeValueAsBytes(f)))throw problem(FORMAT,null);
            String origin=shaUtf8(b.expectedOrigin());if(!origin.equals(f.expectedOriginSha256()))throw problem(SCOPE,null);
            return build(receiptId,b.workspaceId(),b.projectId(),b.configVersionId(),b.catalogVersionId(),timestamp(parsedAt),sha(raw),raw.length,f);
        }catch(Problem e){throw e;}catch(Exception e){throw problem(FORMAT,null);}
    }
    private static Instant nativeTime(String value){
        Instant at=micro(value);if(at.getNano()!=0||at.getEpochSecond()%3600!=0)throw invalid();return at;
    }
    private static FileData file(JsonNode n){
        shape(n,FILE_KEYS);
        String schema=literal(n,"schema",SCHEMA),adapter=literal(n,"adapterRevision",ADAPTER_REVISION),release=literal(n,"nativeRelease","v7.200.0");
        String nativeSha=hash(n,"nativeFileSha256",false,true),origin=hash(n,"expectedOriginSha256",false,true),sourceIdSha=hash(n,"sourceIdSha256",false,true);
        int nativeBytes=integer(n,"nativeFileBytes",1,MAX_NATIVE_BYTES);
        String windowStart=text(n,"windowStart",27),windowEnd=text(n,"windowEnd",27);
        Instant start=nativeTime(windowStart),end=nativeTime(windowEnd);
        if(!end.isAfter(start)||Duration.between(start,end).getSeconds()>604800)throw invalid();
        var c=n.get("counts");shape(c,COUNT_KEYS);
        int total=integer(c,"nativeEventRowsCount",0,2000),retained=integer(c,"retainedCount",0,100),
            unknownBot=integer(c,"omittedUnknownBotCount",0,2000),unknownVerification=integer(c,"omittedUnknownVerificationCount",0,2000),
            claimed=integer(c,"omittedClaimedUnverifiedCount",0,2000),noneligible=integer(c,"omittedNoneligibleCount",0,2000),
            unsupported=integer(c,"omittedUnsupportedPathCount",0,2000),incomplete=integer(c,"omittedIncompleteManifestCount",0,2000),
            limit=integer(c,"omittedLimitCount",0,2000);
        var rows=array(n,"rows",100);
        if(total!=retained+unknownBot+unknownVerification+claimed+noneligible+unsupported+incomplete+limit||
            rows.size()!=retained||limit>0&&retained!=100)throw invalid();
        var out=new ArrayList<Row>();int previous=0;Instant previousHour=null;
        var seen=new HashSet<HourlyKey>();
        for(var item:rows){
            Integer ordinal=null;try{
                shape(item,ROW_KEYS);
                ordinal=integer(item,"ordinal",1,total);
                if(ordinal<=previous)throw invalid();previous=ordinal;
                String at=text(item,"tsHour",27);Instant t=nativeTime(at);
                if(t.isBefore(start)||!t.isBefore(end)||previousHour!=null&&t.isAfter(previousHour))throw invalid();
                previousHour=t;
                String bot=one(item,"botId","openai-gptbot","openai-searchbot","anthropic-claudebot","claude-searchbot","perplexity-bot","parallel-shapbot"),
                    verification=literal(item,"verificationStatus","verified"),path=hash(item,"pathSha256",false,true),
                    pathClass=one(item,"pathClass","content","sitemap","robots","asset","other");
                int status=integer(item,"status",100,599),hits=integer(item,"hits",1,1_000_000_000);
                int unattributed=integer(item,"verificationUnattributedHits",0,0);
                if(!seen.add(new HourlyKey(at,bot,verification,path,status)))throw invalid();
                var usages=array(item,"manifestUsages",8);if(usages.size()==0)throw invalid();
                var manifests=new ArrayList<ManifestUsage>();var manifestIds=new HashSet<String>();long sum=0;
                for(JsonNode usage:usages){
                    shape(usage,"manifestSha256","hits");String manifest=hash(usage,"manifestSha256",false,true);
                    int usageHits=integer(usage,"hits",1,1_000_000_000);
                    if(!manifestIds.add(manifest))throw invalid();
                    sum+=usageHits;manifests.add(new ManifestUsage(manifest,usageHits));
                }
                if(sum!=hits)throw invalid();
                out.add(new Row(ordinal,at,bot,verification,path,pathClass,status,hits,unattributed,manifests));
            }catch(RuntimeException e){throw problem(INVALID,ordinal);}
        }
        if(limit>0&&previous>total-limit)throw invalid();
        return new FileData(schema,adapter,nativeSha,nativeBytes,release,origin,sourceIdSha,windowStart,windowEnd,
            new Counts(total,retained,unknownBot,unknownVerification,claimed,noneligible,unsupported,incomplete,limit),out);
    }
    private static Receipt build(UUID receiptId,UUID ws,UUID p,UUID cfg,String catalog,String parsed,String fileSha,int fileBytes,FileData f){
        String binding=digest(BINDING_REVISION,ws.toString(),p.toString(),cfg.toString(),catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,ADAPTER_REVISION);
        String declaration=digest("canonry-traffic-events-declaration-v1","1","1","1","1",f.nativeRelease(),f.nativeFileSha256(),Integer.toString(f.nativeFileBytes()),ADAPTER_REVISION,f.sourceIdSha256(),f.windowStart(),f.windowEnd());
        var r=new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,null,
            f.nativeRelease(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.sourceIdSha256(),f.windowStart(),f.windowEnd(),f.counts(),f.rows());
        return new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,normalizedHash(r),
            f.nativeRelease(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.sourceIdSha256(),f.windowStart(),f.windowEnd(),f.counts(),f.rows());
    }
    public static Receipt decodeReceipt(JsonNode raw){
        try{
            shape(raw,RECEIPT_KEYS);var file=MODEL.createObjectNode();file.put("schema",SCHEMA);
            for(String key:FILE_KEYS)if(!"schema".equals(key))file.set(key,raw.get(key));
            var f=file(file);byte[] canonical=MODEL.writeValueAsBytes(f);
            if(canonical.length>MAX_FILE_BYTES)throw invalid();JSON.readTree(canonical);
            String catalog=literal(raw,"catalogVersionId",CATALOG),parsed=text(raw,"parsedAt",27);micro(parsed);
            String fileHash=hash(raw,"fileSha256",false,true);int fileBytes=integer(raw,"fileBytes",MIN_FILE_BYTES,MAX_FILE_BYTES);
            if(!sha(canonical).equals(fileHash)||canonical.length!=fileBytes)throw invalid();
            var expected=build(uuid(raw,"receiptId"),uuid(raw,"workspaceId"),uuid(raw,"projectId"),uuid(raw,"configVersionId"),catalog,parsed,fileHash,fileBytes,f);
            // Compare the entire independently rebuilt typed receipt, not a caller-declared digest.
            if(!MODEL.readTree(MODEL.writeValueAsBytes(expected)).equals(MODEL.readTree(MODEL.writeValueAsBytes(raw))))throw invalid();
            return expected;
        }catch(Exception e){throw problem("INVALID_STORED_CANONRY_TRAFFIC_EVENTS_SOURCE",null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=MODEL.valueToTree(r);n.remove("rows");return n;}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){
        return digest("canonry-traffic-events-preview-v1",r.workspaceId().toString(),r.projectId().toString(),r.configVersionId().toString(),r.catalogVersionId(),actor,r.receiptId().toString(),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());
    }
    public static String confirmHash(UUID w,UUID p,String actor,String key,UUID previewId,String previewHash){
        return digest("canonry-traffic-events-confirm-v1",w.toString(),p.toString(),actor,key,previewId.toString(),previewHash,"1");
    }
    public static String digest(String... fields){var md=md();for(var field:fields)token(md,field);return HexFormat.of().formatHex(md.digest());}
    private static String normalizedHash(Receipt r){
        var md=md();token(md,"canonry-traffic-events-receipt-v1");JsonNode n=MODEL.valueToTree(r);
        for(String key:RECEIPT_KEYS)if(!"normalizedSha256".equals(key))feed(md,n.get(key));return HexFormat.of().formatHex(md.digest());
    }
    private static void feed(MessageDigest md,JsonNode n){
        if(n==null||n.isNull()){token(md,null);return;}
        if(n.isArray()){token(md,Integer.toString(n.size()));for(var row:n)feed(md,row);}
        else if(n.isObject()){token(md,"1");n.elements().forEachRemaining(x->feed(md,x));}
        else if(n.isBoolean())token(md,n.booleanValue()?"1":"0");
        else if(n.isIntegralNumber())token(md,n.asText());
        else if(n.isTextual())token(md,n.textValue());else throw invalid();
    }
    private static void token(MessageDigest md,String value){if(value==null){md.update((byte)'N');return;}byte[] b=value.getBytes(StandardCharsets.UTF_8);md.update(("V"+b.length+":").getBytes(StandardCharsets.US_ASCII));md.update(b);}
    private static MessageDigest md(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException();}}
    public static String shaUtf8(String s){return sha(s.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] b){return HexFormat.of().formatHex(md().digest(b));}
    private static void shape(JsonNode n,String... keys){if(n==null||!n.isObject()||n.size()!=keys.length||Arrays.stream(keys).anyMatch(k->!n.has(k)))throw invalid();}
    private static JsonNode array(JsonNode n,String k,int max){var x=n.get(k);if(x==null||!x.isArray()||x.size()>max)throw invalid();return x;}
    private static String text(JsonNode n,String k,int max){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty()||v.textValue().length()>max)throw invalid();return v.textValue();}
    private static String nullableText(JsonNode n,String k,int max){var v=n.get(k);if(v==null)throw invalid();return v.isNull()?null:text(n,k,max);}
    private static String one(JsonNode n,String k,String... values){String v=text(n,k,64);if(!Arrays.asList(values).contains(v))throw invalid();return v;}
    private static String literal(JsonNode n,String k,String expected){if(!expected.equals(text(n,k,128)))throw invalid();return expected;}
    private static String hash(JsonNode n,String k,boolean nullable,boolean nonempty){var v=nullable?nullableText(n,k,64):text(n,k,64);if(v!=null&&(!v.matches("[0-9a-f]{64}")||nonempty&&EMPTY_SHA.equals(v)))throw invalid();return v;}
    private static int integer(JsonNode n,String k,int min,int max){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw invalid();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();}
    private static UUID uuid(JsonNode n,String k){String s=text(n,k,36);UUID v=UUID.fromString(s);if(!v.toString().equals(s))throw invalid();return v;}
}
