package ru.adops.app.connector.har;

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

/** Owner-held masked HAR owner-declared selected-video response diagnostics only. No capture, authenticity, playback, wire MIME or current-status assertion. */
public final class HarVideoResponseReportParser {
    public static final String SCHEMA="har-video-response-owner-file-v1",ADAPTER_REVISION="har-video-response-offline-v1",
        SOURCE_KIND="HAR_VIDEO_RESPONSE_OWNER",SOURCE_VERSION="owner-upload-v1",NORMALIZER_REVISION="devtools-har-1.2-video-response-v1",
        BINDING_REVISION="har-video-response-binding-v1",SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",CATALOG="2026-12-23-v1";
    public static final int MIN_FILE_BYTES=1045,MAX_FILE_BYTES=65536,MIN_BASE64_CHARS=1396,MAX_BASE64_CHARS=87384,MAX_NATIVE_BYTES=8388608;
    public static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String INVALID="INVALID_HAR_VIDEO_RESPONSE_REPORT",FORMAT="INVALID_HAR_VIDEO_RESPONSE_FORMAT",SCOPE="INVALID_HAR_VIDEO_RESPONSE_SCOPE",LIMIT="HAR_VIDEO_RESPONSE_FILE_LIMIT";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(6)
        .maxStringLength(128).maxNameLength(64).maxNumberLength(12).maxTokenCount(4000).maxDocumentLength(MAX_FILE_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES).disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    // Stored typed receipts have a few more wrapper fields than the raw file; no raw bytes are accepted by this mapper.
    private static final ObjectMapper MODEL=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final String[] FILE_KEYS={"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeHarVersion","creatorProduct","expectedOriginSha256","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","approvedMedia","counts","rows"},RECEIPT_KEYS={"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeHarVersion","nativeFileSha256","nativeFileBytes","adapterRevision","creatorProduct","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","approvedMedia","counts","rows"};
    private HarVideoResponseReportParser(){}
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
                !expectedOrigin.equals(HarVideoResponseReportParser.expectedOrigin(expectedOrigin)))throw problem(SCOPE,null);
        }
        @Override public String toString(){return "HarVideoResponseBinding[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"nativeEntriesCount","approvedMediaCount","retainedCount","omittedUnknownCount","omittedUnsupportedCount","omittedUnselectedCount","omittedNoneligibleCount","omittedLimitCount"})
    public record Counts(int nativeEntriesCount,int approvedMediaCount,int retainedCount,int omittedUnknownCount,int omittedUnsupportedCount,int omittedUnselectedCount,int omittedNoneligibleCount,int omittedLimitCount){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"resourceUrlSha256","declaredExpectedMime"})
    public record ApprovedMedia(String resourceUrlSha256,String declaredExpectedMime){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"ordinal","resourceUrlSha256","startedAt","reportedStatus","declaredExpectedMime","reportedMime","candidateKind"})
    public record Row(int ordinal,String resourceUrlSha256,String startedAt,int reportedStatus,String declaredExpectedMime,String reportedMime,String candidateKind){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeHarVersion","creatorProduct","expectedOriginSha256","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","approvedMedia","counts","rows"})
    public record FileData(String schema,String adapterRevision,String nativeFileSha256,int nativeFileBytes,String nativeHarVersion,String creatorProduct,String expectedOriginSha256,String pageUrlSha256,String pageStartedAt,int documentOrdinal,String documentStartedAt,String approvedInventoryFileSha256,int approvedInventoryFileBytes,List<ApprovedMedia> approvedMedia,Counts counts,List<Row> rows){public FileData{approvedMedia=List.copyOf(approvedMedia);rows=List.copyOf(rows);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeHarVersion","nativeFileSha256","nativeFileBytes","adapterRevision","creatorProduct","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","approvedMedia","counts","rows"})
    public record Receipt(UUID receiptId,UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOriginSha256,String source,String sourceVersion,String normalizerRevision,String bindingRevision,String sourceTrust,boolean authorizesMetricPass,boolean populationCoverageKnown,String parsedAt,String fileSha256,int fileBytes,String bindingSha256,String declarationSha256,String normalizedSha256,String nativeHarVersion,String nativeFileSha256,int nativeFileBytes,String adapterRevision,String creatorProduct,String pageUrlSha256,String pageStartedAt,int documentOrdinal,String documentStartedAt,String approvedInventoryFileSha256,int approvedInventoryFileBytes,List<ApprovedMedia> approvedMedia,Counts counts,List<Row> rows){public Receipt{approvedMedia=List.copyOf(approvedMedia);rows=List.copyOf(rows);}}
    public static String expectedOrigin(String configuredSiteUrl){
        try{return BrowserComparisonReportParser.expectedOrigin(configuredSiteUrl);}catch(RuntimeException e){throw problem(SCOPE,null);}
    }
    /** Scoped configuration origin only, never rederive the declared page or resource URL hashes. */
    public static void verifyOrigin(Receipt r,String expected){if(r==null||expected==null||!expected.equals(expectedOrigin(expected))||!shaUtf8(expected).equals(r.expectedOriginSha256()))throw problem(SCOPE,null);}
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
        Instant at=micro(value);if(at.getNano()%1_000_000!=0)throw invalid();return at;
    }
    private static String expectedMime(JsonNode n){return one(n,"declaredExpectedMime","video/mp4","video/webm","video/ogg");}
    private static FileData file(JsonNode n){
        shape(n,FILE_KEYS);
        String schema=literal(n,"schema",SCHEMA),adapter=literal(n,"adapterRevision",ADAPTER_REVISION),version=literal(n,"nativeHarVersion","1.2"),creator=literal(n,"creatorProduct","WEBINSPECTOR_WEBKIT_537_36");
        String nativeSha=hash(n,"nativeFileSha256",false,true),origin=hash(n,"expectedOriginSha256",false,true),page=hash(n,"pageUrlSha256",false,true);
        int nativeBytes=integer(n,"nativeFileBytes",1,MAX_NATIVE_BYTES);
        String manifestSha=hash(n,"approvedInventoryFileSha256",false,true);int manifestBytes=integer(n,"approvedInventoryFileBytes",1,65536);
        String pageAt=text(n,"pageStartedAt",27),documentAt=text(n,"documentStartedAt",27);
        Instant anchor=nativeTime(documentAt),start=nativeTime(pageAt);
        if(start.isBefore(anchor.minusSeconds(3600))||start.isAfter(anchor.plusSeconds(3600)))throw invalid();
        var c=n.get("counts");shape(c,"nativeEntriesCount","approvedMediaCount","retainedCount","omittedUnknownCount","omittedUnsupportedCount","omittedUnselectedCount","omittedNoneligibleCount","omittedLimitCount");
        int total=integer(c,"nativeEntriesCount",1,2000),approvedCount=integer(c,"approvedMediaCount",1,100),retained=integer(c,"retainedCount",0,100),unknown=integer(c,"omittedUnknownCount",0,2000),unsupported=integer(c,"omittedUnsupportedCount",0,2000),unselected=integer(c,"omittedUnselectedCount",0,2000),noneligible=integer(c,"omittedNoneligibleCount",0,2000),limit=integer(c,"omittedLimitCount",0,2000);
        int documentOrdinal=integer(n,"documentOrdinal",1,total);
        var inventory=array(n,"approvedMedia",100);if(inventory.size()!=approvedCount)throw invalid();
        var media=new ArrayList<ApprovedMedia>();var approved=new HashMap<String,String>();String prior=null;
        for(var item:inventory){
            shape(item,"resourceUrlSha256","declaredExpectedMime");
            String sha=hash(item,"resourceUrlSha256",false,true),expected=expectedMime(item);
            if(prior!=null&&prior.compareTo(sha)>=0)throw invalid();
            prior=sha;approved.put(sha,expected);media.add(new ApprovedMedia(sha,expected));
        }
        var rows=array(n,"rows",100);
        if(total!=1+retained+unknown+unsupported+unselected+noneligible+limit||rows.size()!=retained||limit>0&&retained!=100)throw invalid();
        var out=new ArrayList<Row>();int previous=0;
        for(var item:rows){
            Integer ordinal=null;try{
                shape(item,"ordinal","resourceUrlSha256","startedAt","reportedStatus","declaredExpectedMime","reportedMime","candidateKind");
                ordinal=integer(item,"ordinal",1,total);
                if(ordinal<=previous||ordinal==documentOrdinal)throw invalid();previous=ordinal;
                String at=text(item,"startedAt",27);Instant t=nativeTime(at);
                if(t.isBefore(anchor)||t.isAfter(anchor.plusSeconds(3600)))throw invalid();
                int status=integer(item,"reportedStatus",200,410);
                String resource=hash(item,"resourceUrlSha256",false,true),expected=expectedMime(item),reported=one(item,"reportedMime","video/mp4","video/webm","video/ogg","text/html","application/json","UNRETAINED"),
                    kind=one(item,"candidateKind","REPORTED_HTTP_NOT_FOUND","REPORTED_NONVIDEO_MIME_HTTP200");
                if(!expected.equals(approved.get(resource)))throw invalid();
                if("REPORTED_HTTP_NOT_FOUND".equals(kind)?status!=404&&status!=410:status!=200||!("text/html".equals(reported)||"application/json".equals(reported)))throw invalid();
                out.add(new Row(ordinal,resource,at,status,expected,reported,kind));
            }catch(RuntimeException e){throw problem(INVALID,ordinal);}
        }
        if(limit>0&&previous>total-limit-(documentOrdinal>previous?1:0))throw invalid();
        return new FileData(schema,adapter,nativeSha,nativeBytes,version,creator,origin,page,pageAt,documentOrdinal,documentAt,manifestSha,manifestBytes,media,new Counts(total,approvedCount,retained,unknown,unsupported,unselected,noneligible,limit),out);
    }
    private static Receipt build(UUID receiptId,UUID ws,UUID p,UUID cfg,String catalog,String parsed,String fileSha,int fileBytes,FileData f){
        String binding=digest(BINDING_REVISION,ws.toString(),p.toString(),cfg.toString(),catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,ADAPTER_REVISION);
        String declaration=digest("har-video-response-declaration-v1","1","1","1","1",f.nativeHarVersion(),f.nativeFileSha256(),Integer.toString(f.nativeFileBytes()),ADAPTER_REVISION,f.creatorProduct(),f.pageUrlSha256(),f.pageStartedAt(),Integer.toString(f.documentOrdinal()),f.documentStartedAt(),f.approvedInventoryFileSha256(),Integer.toString(f.approvedInventoryFileBytes()));
        var r=new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,null,
            f.nativeHarVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.creatorProduct(),f.pageUrlSha256(),f.pageStartedAt(),f.documentOrdinal(),f.documentStartedAt(),f.approvedInventoryFileSha256(),f.approvedInventoryFileBytes(),f.approvedMedia(),f.counts(),f.rows());
        return new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,normalizedHash(r),
            f.nativeHarVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.creatorProduct(),f.pageUrlSha256(),f.pageStartedAt(),f.documentOrdinal(),f.documentStartedAt(),f.approvedInventoryFileSha256(),f.approvedInventoryFileBytes(),f.approvedMedia(),f.counts(),f.rows());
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
        }catch(Exception e){throw problem("INVALID_STORED_HAR_VIDEO_RESPONSE_SOURCE",null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=MODEL.valueToTree(r);n.remove("approvedMedia");n.remove("rows");return n;}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){
        return digest("har-video-response-preview-v1",r.workspaceId().toString(),r.projectId().toString(),r.configVersionId().toString(),r.catalogVersionId(),actor,r.receiptId().toString(),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());
    }
    public static String confirmHash(UUID w,UUID p,String actor,String key,UUID previewId,String previewHash){
        return digest("har-video-response-confirm-v1",w.toString(),p.toString(),actor,key,previewId.toString(),previewHash,"1");
    }
    public static String digest(String... fields){var md=md();for(var field:fields)token(md,field);return HexFormat.of().formatHex(md.digest());}
    private static String normalizedHash(Receipt r){
        var md=md();token(md,"har-video-response-receipt-v1");JsonNode n=MODEL.valueToTree(r);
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
