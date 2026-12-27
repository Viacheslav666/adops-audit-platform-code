package ru.adops.app.connector.elmo;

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

/** Owner-held masked Elmo reported audit status manifest only; no capture, acquisition, authenticity or population coverage assertion. */
public final class ElmoAuditManifestReportParser {
    public static final String SCHEMA="elmo-audit-manifest-owner-file-v1",ADAPTER_REVISION="elmo-audit-manifest-offline-v1",
        SOURCE_KIND="ELMO_AUDIT_MANIFEST_OWNER",SOURCE_VERSION="owner-upload-v1",NORMALIZER_REVISION="elmo-v0.8.2-audit-manifest-v1",
        BINDING_REVISION="elmo-audit-manifest-binding-v1",SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",CATALOG="2026-12-23-v1";
    public static final int MIN_FILE_BYTES=3818,MAX_FILE_BYTES=65536,MIN_BASE64_CHARS=5092,MAX_BASE64_CHARS=87384,MAX_NATIVE_BYTES=8388608;
    public static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String INVALID="INVALID_ELMO_AUDIT_MANIFEST_REPORT",FORMAT="INVALID_ELMO_AUDIT_MANIFEST_FORMAT",SCOPE="INVALID_ELMO_AUDIT_MANIFEST_SCOPE",LIMIT="ELMO_AUDIT_MANIFEST_FILE_LIMIT";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(6)
        .maxStringLength(128).maxNameLength(64).maxNumberLength(12).maxTokenCount(4000).maxDocumentLength(MAX_FILE_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES).disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    // Stored typed receipts have a few more wrapper fields than the raw file; no raw bytes are accepted by this mapper.
    private static final ObjectMapper MODEL=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final String[] FILE_KEYS={"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks"},RECEIPT_KEYS={"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks"},ROW_KEYS={"ordinal","pageUrlSha256"};
    private ElmoAuditManifestReportParser(){}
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
                !expectedOrigin.equals(ElmoAuditManifestReportParser.expectedOrigin(expectedOrigin)))throw problem(SCOPE,null);
        }
        @Override public String toString(){return "ElmoAuditManifestBinding[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"ordinal","pageUrlSha256"})
    public record Row(int ordinal,String pageUrlSha256){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"ordinal","checkId","group","reportedStatus"})
    public record Check(int ordinal,String checkId,String group,String reportedStatus){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeRelease","expectedOriginSha256","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks"})
    public record FileData(String schema,String adapterRevision,String nativeFileSha256,int nativeFileBytes,String nativeRelease,String expectedOriginSha256,String auditedAt,int reportedRequestUsed,int reportedRequestLimit,boolean reportedBudgetExhausted,int sampledPageCount,List<Row> pages,List<Check> checks){public FileData{pages=List.copyOf(pages);checks=List.copyOf(checks);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks"})
    public record Receipt(UUID receiptId,UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOriginSha256,String source,String sourceVersion,String normalizerRevision,String bindingRevision,String sourceTrust,boolean authorizesMetricPass,boolean populationCoverageKnown,String parsedAt,String fileSha256,int fileBytes,String bindingSha256,String declarationSha256,String normalizedSha256,String nativeRelease,String nativeFileSha256,int nativeFileBytes,String adapterRevision,String auditedAt,int reportedRequestUsed,int reportedRequestLimit,boolean reportedBudgetExhausted,int sampledPageCount,List<Row> pages,List<Check> checks){public Receipt{pages=List.copyOf(pages);checks=List.copyOf(checks);}}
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
            verifyOrigin(f.expectedOriginSha256(),f.pages(),b.expectedOrigin());
            return build(receiptId,b.workspaceId(),b.projectId(),b.configVersionId(),b.catalogVersionId(),timestamp(parsedAt),sha(raw),raw.length,f);
        }catch(Problem e){throw e;}catch(Exception e){throw problem(FORMAT,null);}
    }
    private static Instant nativeTime(String value){
        Instant at=micro(value);if(at.getNano()%1_000_000!=0)throw invalid();return at;
    }
    private static List<Row> pageRows(JsonNode n,String key,int count,int sampled,List<Row> inventory){
        var input=array(n,key,100);if(input.size()!=count)throw invalid();
        var out=new ArrayList<Row>();var hashes=new HashSet<String>();int prior=0;
        for(var item:input){
            Integer ordinal=null;try{
                shape(item,ROW_KEYS);ordinal=integer(item,"ordinal",1,sampled);
                String page=hash(item,"pageUrlSha256",false,true);
                if(ordinal<=prior||!hashes.add(page))throw invalid();
                if(inventory==null){if(ordinal!=prior+1)throw invalid();}
                else if(!inventory.get(ordinal-1).pageUrlSha256().equals(page))throw invalid();
                prior=ordinal;out.add(new Row(ordinal,page));
            }catch(RuntimeException e){throw problem(INVALID,ordinal);}
        }
        return List.copyOf(out);
    }
    private static final List<String> CHECK_IDS=List.of("robots-valid","robots-ai-search","robots-ai-user","robots-ai-training","content-signals","bot-reachability","noindex","snippet-directives","content-public","redirect-hygiene","not-found","content-no-js","page-token-budget","markdown-accept","markdown-suffix","markdown-alternate","markdown-bot-ua","markdown-quality","llms-txt","llms-txt-links","llms-full-txt","llms-txt-sections","sitemap","sitemap-lastmod","link-headers","agent-view","json-ld-organization","json-ld-sameas","schema-breadth","metadata","content-freshness","citable-passages","authorship","trust-pages","pricing","document-structure","accessible-controls","hidden-instructions","schema-feeds");
    private static List<Check> checks(JsonNode n){
        var input=array(n,"checks",39);if(input.size()!=39)throw invalid();
        var out=new ArrayList<Check>();int expected=1;
        for(var item:input){
            Integer ordinal=null;try{
                shape(item,"ordinal","checkId","group","reportedStatus");
                ordinal=integer(item,"ordinal",1,39);
                if(ordinal!=expected)throw invalid();
                String id=literal(item,"checkId",CHECK_IDS.get(expected-1)),group=literal(item,"group",expected<=11?"reach":expected<=26?"read":"understand");
                String status=one(item,"reportedStatus","pass","warn","fail","not_checked","info");
                out.add(new Check(expected,id,group,status));expected++;
            }catch(RuntimeException e){throw problem(INVALID,ordinal);}
        }
        return List.copyOf(out);
    }
    private static FileData file(JsonNode n){
        shape(n,FILE_KEYS);
        String schema=literal(n,"schema",SCHEMA),adapter=literal(n,"adapterRevision",ADAPTER_REVISION),release=literal(n,"nativeRelease","v0.8.2");
        String nativeSha=hash(n,"nativeFileSha256",false,true),origin=hash(n,"expectedOriginSha256",false,true);
        int nativeBytes=integer(n,"nativeFileBytes",1,MAX_NATIVE_BYTES);
        String audited=text(n,"auditedAt",27);nativeTime(audited);
        int limit=integer(n,"reportedRequestLimit",1,1_000_000),used=integer(n,"reportedRequestUsed",0,limit);
        boolean budget=bool(n,"reportedBudgetExhausted");if(budget)throw invalid();
        int sampled=integer(n,"sampledPageCount",1,100);
        var pages=pageRows(n,"pages",sampled,sampled,null);
        return new FileData(schema,adapter,nativeSha,nativeBytes,release,origin,audited,used,limit,false,sampled,pages,checks(n));
    }
    /** Current or frozen configuration origin preimage is supplied by the scoped repository, never by the client. */
    public static void verifyOrigin(Receipt r,String expected){if(r==null)throw problem(SCOPE,null);verifyOrigin(r.expectedOriginSha256(),r.pages(),expected);}
    private static void verifyOrigin(String digest,List<Row> pages,String expected){
        if(expected==null||!expected.equals(expectedOrigin(expected))||!shaUtf8(expected).equals(digest)||pages.isEmpty()||!shaUtf8(expected+"/").equals(pages.getFirst().pageUrlSha256()))throw problem(SCOPE,null);
    }
    private static Receipt build(UUID receiptId,UUID ws,UUID p,UUID cfg,String catalog,String parsed,String fileSha,int fileBytes,FileData f){
        String binding=digest(BINDING_REVISION,ws.toString(),p.toString(),cfg.toString(),catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,ADAPTER_REVISION);
        String declaration=digest("elmo-audit-manifest-declaration-v1","1","1","1","1",f.nativeRelease(),f.nativeFileSha256(),Integer.toString(f.nativeFileBytes()),ADAPTER_REVISION,f.auditedAt(),Integer.toString(f.reportedRequestUsed()),Integer.toString(f.reportedRequestLimit()),f.reportedBudgetExhausted()?"1":"0",Integer.toString(f.sampledPageCount()));
        var r=new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,null,f.nativeRelease(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.auditedAt(),f.reportedRequestUsed(),f.reportedRequestLimit(),f.reportedBudgetExhausted(),f.sampledPageCount(),f.pages(),f.checks());
        return new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,normalizedHash(r),f.nativeRelease(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.auditedAt(),f.reportedRequestUsed(),f.reportedRequestLimit(),f.reportedBudgetExhausted(),f.sampledPageCount(),f.pages(),f.checks());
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
        }catch(Exception e){throw problem("INVALID_STORED_ELMO_AUDIT_MANIFEST_SOURCE",null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=MODEL.valueToTree(r);n.remove("pages");n.remove("checks");return n;}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){
        return digest("elmo-audit-manifest-preview-v1",r.workspaceId().toString(),r.projectId().toString(),r.configVersionId().toString(),r.catalogVersionId(),actor,r.receiptId().toString(),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());
    }
    public static String confirmHash(UUID w,UUID p,String actor,String key,UUID previewId,String previewHash){
        return digest("elmo-audit-manifest-confirm-v1",w.toString(),p.toString(),actor,key,previewId.toString(),previewHash,"1");
    }
    public static String digest(String... fields){var md=md();for(var field:fields)token(md,field);return HexFormat.of().formatHex(md.digest());}
    private static String normalizedHash(Receipt r){
        var md=md();token(md,"elmo-audit-manifest-receipt-v1");JsonNode n=MODEL.valueToTree(r);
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
