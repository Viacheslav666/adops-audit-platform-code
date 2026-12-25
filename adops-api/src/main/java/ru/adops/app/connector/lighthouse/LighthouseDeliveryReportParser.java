package ru.adops.app.connector.lighthouse;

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

/** Owner-held masked Lighthouse delivery diagnostics source only. No acquisition, actual header or coverage assertion. */
public final class LighthouseDeliveryReportParser {
    public static final String SCHEMA="lighthouse-delivery-owner-file-v1",ADAPTER_REVISION="lighthouse-delivery-offline-v1",
        SOURCE_KIND="LIGHTHOUSE_DELIVERY_OWNER",SOURCE_VERSION="owner-upload-v1",NORMALIZER_REVISION="lighthouse-12.8.2-delivery-diagnostics-v1",
        BINDING_REVISION="lighthouse-delivery-binding-v1",SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",CATALOG="2026-12-23-v1";
    public static final int MAX_FILE_BYTES=131072,MAX_BASE64_CHARS=174764,MAX_NATIVE_BYTES=4194304;
    public static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String INVALID="INVALID_LIGHTHOUSE_DELIVERY_REPORT",FORMAT="INVALID_LIGHTHOUSE_DELIVERY_FORMAT",SCOPE="INVALID_LIGHTHOUSE_DELIVERY_SCOPE",LIMIT="LIGHTHOUSE_DELIVERY_FILE_LIMIT";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8)
        .maxStringLength(128).maxNameLength(64).maxNumberLength(12).maxTokenCount(8000).maxDocumentLength(MAX_FILE_BYTES).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    // Stored typed receipts have a few more wrapper fields than the raw file; no raw bytes are accepted by this mapper.
    private static final ObjectMapper MODEL=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final List<String> TYPES=List.of("TEXT_COMPRESSION","CACHE_TTL");
    private static final String[] FILE_KEYS={"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeVersion","expectedOriginSha256","pageUrlSha256","observedAt","formFactor","configuredViewport","audits"},RECEIPT_KEYS={"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeVersion","nativeFileSha256","nativeFileBytes","adapterRevision","pageUrlSha256","observedAt","formFactor","configuredViewport","audits"};
    private LighthouseDeliveryReportParser(){}
    public static final class Problem extends IllegalArgumentException{
        private final String code,auditKind;private final Integer ordinal;
        private Problem(String code,String auditKind,Integer ordinal){super(code,null);this.code=code;this.auditKind=auditKind;this.ordinal=ordinal;}
        public String code(){return code;}public String auditKind(){return auditKind;}public Integer ordinal(){return ordinal;}
        @Override public String toString(){return code;}
    }
    private static Problem problem(String code,Integer ordinal){return new Problem(code,null,ordinal);}
    private static Problem invalid(){return problem(INVALID,null);}
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOrigin){
        public Binding{
            if(workspaceId==null||projectId==null||configVersionId==null||!CATALOG.equals(catalogVersionId)||expectedOrigin==null||
                !expectedOrigin.equals(LighthouseDeliveryReportParser.expectedOrigin(expectedOrigin)))throw problem(SCOPE,null);
        }
        @Override public String toString(){return "LighthouseDeliveryBinding[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"width","height","dprMilli"})
    public record Viewport(int width,int height,int dprMilli){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"ordinal","resourceUrlSha256","totalBytes","wastedBytes","cacheLifetimeMs"})
    public record Item(int ordinal,String resourceUrlSha256,int totalBytes,int wastedBytes,Long cacheLifetimeMs){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount","items"})
    public record Audit(String auditKind,String state,Integer reportedItemCount,Integer retainedItemCount,Integer omittedZeroCount,Integer omittedUnsupportedCount,Integer omittedLimitCount,List<Item> items){public Audit{items=List.copyOf(items);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeVersion","expectedOriginSha256","pageUrlSha256","observedAt","formFactor","configuredViewport","audits"})
    public record FileData(String schema,String adapterRevision,String nativeFileSha256,int nativeFileBytes,String nativeVersion,String expectedOriginSha256,String pageUrlSha256,String observedAt,String formFactor,Viewport configuredViewport,List<Audit> audits){public FileData{audits=List.copyOf(audits);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeVersion","nativeFileSha256","nativeFileBytes","adapterRevision","pageUrlSha256","observedAt","formFactor","configuredViewport","audits"})
    public record Receipt(UUID receiptId,UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOriginSha256,String source,String sourceVersion,String normalizerRevision,String bindingRevision,String sourceTrust,boolean authorizesMetricPass,boolean populationCoverageKnown,String parsedAt,String fileSha256,int fileBytes,String bindingSha256,String declarationSha256,String normalizedSha256,String nativeVersion,String nativeFileSha256,int nativeFileBytes,String adapterRevision,String pageUrlSha256,String observedAt,String formFactor,Viewport configuredViewport,List<Audit> audits){public Receipt{audits=List.copyOf(audits);}}
    public static String expectedOrigin(String configuredSiteUrl){
        try{return BrowserComparisonReportParser.expectedOrigin(configuredSiteUrl);}catch(RuntimeException e){throw problem(SCOPE,null);}
    }
    public static String timestamp(Instant at){
        try{if(at==null||at.getNano()%1000!=0||at.isBefore(Instant.EPOCH)||at.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z")))throw invalid();return MICRO.format(at);}catch(RuntimeException e){throw invalid();}
    }
    private static Instant micro(String raw){try{var at=Instant.parse(raw);if(!timestamp(at).equals(raw))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    public static byte[] decodeFile(String value){
        if(value==null)throw problem(FORMAT,null);int n=value.length();if(n>MAX_BASE64_CHARS)throw problem(LIMIT,null);
        if(n==0||n%4!=0)throw problem(FORMAT,null);
        int padding=value.endsWith("==")?2:value.endsWith("=")?1:0,data=n-padding;
        for(int i=0;i<data;i++)if(sextet(value.charAt(i))<0)throw problem(FORMAT,null);
        if(data==0||padding!=0&&(sextet(value.charAt(data-1))&(padding==2?15:3))!=0)throw problem(FORMAT,null);
        if(n/4*3-padding>MAX_FILE_BYTES)throw problem(LIMIT,null);
        try{return Base64.getDecoder().decode(value);}catch(IllegalArgumentException e){throw problem(FORMAT,null);}
    }
    private static int sextet(char c){return c>='A'&&c<='Z'?c-'A':c>='a'&&c<='z'?c-'a'+26:c>='0'&&c<='9'?c-'0'+52:c=='+'?62:c=='/'?63:-1;}
    public static Receipt parse(Binding b,UUID receiptId,Instant parsedAt,byte[] raw){
        if(b==null||receiptId==null)throw problem(SCOPE,null);
        if(raw==null||raw.length==0)throw problem(FORMAT,null);if(raw.length>MAX_FILE_BYTES)throw problem(LIMIT,null);
        for(byte v:raw)if(v<33||v>126||v=='\\')throw problem(FORMAT,null);
        try{
            var node=JSON.readTree(raw);var f=file(node);
            if(!Arrays.equals(raw,MODEL.writeValueAsBytes(f)))throw problem(FORMAT,null);
            String origin=shaUtf8(b.expectedOrigin());if(!origin.equals(f.expectedOriginSha256()))throw problem(SCOPE,null);
            return build(receiptId,b.workspaceId(),b.projectId(),b.configVersionId(),b.catalogVersionId(),timestamp(parsedAt),sha(raw),raw.length,f);
        }catch(Problem e){throw e;}catch(Exception e){throw problem(FORMAT,null);}
    }
    private static FileData file(JsonNode n){
        shape(n,FILE_KEYS);
        String schema=literal(n,"schema",SCHEMA),adapter=literal(n,"adapterRevision",ADAPTER_REVISION),version=literal(n,"nativeVersion","12.8.2");
        String nativeSha=hash(n,"nativeFileSha256",false,true),origin=hash(n,"expectedOriginSha256",false,true),page=hash(n,"pageUrlSha256",false,true);
        int nativeBytes=integer(n,"nativeFileBytes",1,MAX_NATIVE_BYTES);
        String observed=text(n,"observedAt",27);micro(observed);
        String form=one(n,"formFactor","DESKTOP","MOBILE");
        var v=n.get("configuredViewport");shape(v,"width","height","dprMilli");
        var viewport=new Viewport(integer(v,"width",1,10000),integer(v,"height",1,10000),integer(v,"dprMilli",1,10000));
        var rows=array(n,"audits",2);if(rows.size()!=2)throw invalid();
        var audits=new ArrayList<Audit>();for(int i=0;i<2;i++)audits.add(audit(rows.get(i),TYPES.get(i)));
        return new FileData(schema,adapter,nativeSha,nativeBytes,version,origin,page,observed,form,viewport,audits);
    }
    private static Audit audit(JsonNode n,String kind){
        try {
            shape(n,"auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount","items");
            literal(n,"auditKind",kind);String state=one(n,"state","MISSING","UNAVAILABLE","MEASURED");
            var rows=array(n,"items",100);
            if(!"MEASURED".equals(state)){
                for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))if(!n.get(k).isNull())throw invalid();
                if(!rows.isEmpty())throw invalid();return new Audit(kind,state,null,null,null,null,null,List.of());
            }
            int reported=integer(n,"reportedItemCount",0,500),retained=integer(n,"retainedItemCount",0,100),zero=integer(n,"omittedZeroCount",0,500),unsupported=integer(n,"omittedUnsupportedCount",0,500),limit=integer(n,"omittedLimitCount",0,500);
            if(reported!=retained+zero+unsupported+limit||retained!=rows.size()||limit>0&&retained!=100)throw invalid();
            var items=new ArrayList<Item>();int previous=0;
            for(var row:rows){
                Integer ordinal=null;try{
                    shape(row,"ordinal","resourceUrlSha256","totalBytes","wastedBytes","cacheLifetimeMs");
                    ordinal=integer(row,"ordinal",1,500);if(ordinal<=previous||ordinal>reported-limit)throw invalid();previous=ordinal;
                    int total=integer(row,"totalBytes",1,1000000000),wasted=integer(row,"wastedBytes",1,total);
                    Long ttl=null;if("CACHE_TTL".equals(kind)){var x=row.get("cacheLifetimeMs");if(!x.isIntegralNumber()||!x.canConvertToLong()||x.longValue()<0||x.longValue()>315360000000L)throw invalid();ttl=x.longValue();}
                    else if(!row.get("cacheLifetimeMs").isNull())throw invalid();
                    items.add(new Item(ordinal,hash(row,"resourceUrlSha256",false,true),total,wasted,ttl));
                }catch(RuntimeException e){throw new Problem(INVALID,kind,ordinal);}
            }
            return new Audit(kind,state,reported,retained,zero,unsupported,limit,items);
        }catch(Problem e){if(e.auditKind()!=null)throw e;throw new Problem(INVALID,kind,null);}
    }
    private static Receipt build(UUID receiptId,UUID ws,UUID p,UUID cfg,String catalog,String parsed,String fileSha,int fileBytes,FileData f){
        String binding=digest(BINDING_REVISION,ws.toString(),p.toString(),cfg.toString(),catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,ADAPTER_REVISION);
        var md=md();for(String x:new String[]{"lighthouse-delivery-declaration-v1","1","1","1","1",f.nativeVersion(),f.nativeFileSha256(),Integer.toString(f.nativeFileBytes()),ADAPTER_REVISION,f.pageUrlSha256(),f.observedAt(),f.formFactor()})token(md,x);
        feed(md,MODEL.valueToTree(f.configuredViewport()));String declaration=HexFormat.of().formatHex(md.digest());
        var r=new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,null,
            f.nativeVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.pageUrlSha256(),f.observedAt(),f.formFactor(),f.configuredViewport(),f.audits());
        String normalized=normalizedHash(r);
        return new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,normalized,
            f.nativeVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.pageUrlSha256(),f.observedAt(),f.formFactor(),f.configuredViewport(),f.audits());
    }
    public static Receipt decodeReceipt(JsonNode raw){
        try{
            shape(raw,RECEIPT_KEYS);var file=MODEL.createObjectNode();file.put("schema",SCHEMA);
            for(String key:FILE_KEYS)if(!"schema".equals(key))file.set(key,raw.get(key));
            var f=file(file);byte[] canonical=MODEL.writeValueAsBytes(f);
            if(canonical.length>MAX_FILE_BYTES)throw invalid();JSON.readTree(canonical);
            String catalog=literal(raw,"catalogVersionId",CATALOG),parsed=text(raw,"parsedAt",27);micro(parsed);
            String fileHash=hash(raw,"fileSha256",false,true);int fileBytes=integer(raw,"fileBytes",1,MAX_FILE_BYTES);
            if(!sha(canonical).equals(fileHash)||canonical.length!=fileBytes)throw invalid();
            var expected=build(uuid(raw,"receiptId"),uuid(raw,"workspaceId"),uuid(raw,"projectId"),uuid(raw,"configVersionId"),catalog,parsed,fileHash,fileBytes,f);
            // Reparse both trees after typed canonical serialization so small TTL longs and JSON int nodes compare identically.
            if(!MODEL.readTree(MODEL.writeValueAsBytes(expected)).equals(MODEL.readTree(MODEL.writeValueAsBytes(raw))))throw invalid();
            return expected;
        }catch(Exception e){throw problem("INVALID_STORED_LIGHTHOUSE_DELIVERY_SOURCE",null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=MODEL.valueToTree(r);for(var audit:n.get("audits"))((ObjectNode)audit).remove("items");return n;}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){
        return digest("lighthouse-delivery-preview-v1",r.workspaceId().toString(),r.projectId().toString(),r.configVersionId().toString(),r.catalogVersionId(),actor,r.receiptId().toString(),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());
    }
    public static String confirmHash(UUID w,UUID p,String actor,String key,UUID previewId,String previewHash){
        return digest("lighthouse-delivery-confirm-v1",w.toString(),p.toString(),actor,key,previewId.toString(),previewHash,"1");
    }
    public static String digest(String... fields){var md=md();for(var field:fields)token(md,field);return HexFormat.of().formatHex(md.digest());}
    private static String normalizedHash(Receipt r){
        var md=md();token(md,"lighthouse-delivery-receipt-v1");JsonNode n=MODEL.valueToTree(r);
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
