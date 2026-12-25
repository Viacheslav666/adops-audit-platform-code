package ru.adops.app.connector.serp;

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

/** Owner-held masked SERP source only. No acquisition, provider authentication, ranking or coverage assertion. */
public final class SerpAdvancedReportParser {
    public static final String SCHEMA="serp-advanced-owner-file-v1",ADAPTER_REVISION="serp-advanced-offline-v1",
        SOURCE_KIND="SERP_ADVANCED_OWNER",SOURCE_VERSION="owner-upload-v1",NORMALIZER_REVISION="dataforseo-google-organic-task-get-advanced-v1",
        BINDING_REVISION="serp-advanced-binding-v1",SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",CATALOG="2026-12-23-v1";
    public static final int MAX_FILE_BYTES=524288,MAX_BASE64_CHARS=699052,MAX_NATIVE_BYTES=16777216;
    public static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String INVALID="INVALID_SERP_REPORT",FORMAT="INVALID_SERP_FORMAT",SCOPE="INVALID_SERP_SCOPE",LIMIT="SERP_FILE_LIMIT";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12)
        .maxStringLength(256).maxNameLength(64).maxNumberLength(12).maxTokenCount(50000).maxDocumentLength(MAX_FILE_BYTES).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    // Stored typed receipts have a few more wrapper fields than the raw file; no raw bytes are accepted by this mapper.
    private static final ObjectMapper MODEL=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final List<String> TYPES=List.of("ORGANIC","FEATURED_SNIPPET","PEOPLE_ALSO_ASK","AI_OVERVIEW");
    private static final String[] FILE_KEYS={"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeApiVersion","expectedOriginSha256","querySha256","searchDomainSha256","locationCode","languageCode","device","os","observedAt","spellState","correctionType","correctedQuerySha256","nativeItemsState","nativeItemsCount","typeSummary","items"},RECEIPT_KEYS={"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeApiVersion","nativeFileSha256","nativeFileBytes","adapterRevision","querySha256","searchDomainSha256","locationCode","languageCode","device","os","observedAt","spellState","correctionType","correctedQuerySha256","nativeItemsState","nativeItemsCount","typeSummary","items","counts"};
    private SerpAdvancedReportParser(){}
    public static final class Problem extends IllegalArgumentException{
        private final String code;private final Integer itemOrdinal;
        private Problem(String code,Integer ordinal){super(code,null);this.code=code;this.itemOrdinal=ordinal;}
        public String code(){return code;}public Integer itemOrdinal(){return itemOrdinal;}
        @Override public String toString(){return code;}
    }
    private static Problem problem(String code,Integer ordinal){return new Problem(code,ordinal);}
    private static Problem invalid(){return problem(INVALID,null);}
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOrigin){
        public Binding{
            if(workspaceId==null||projectId==null||configVersionId==null||!CATALOG.equals(catalogVersionId)||expectedOrigin==null||
                !expectedOrigin.equals(SerpAdvancedReportParser.expectedOrigin(expectedOrigin)))throw problem(SCOPE,null);
        }
        @Override public String toString(){return "SerpBinding[redacted]";}
    }
    public sealed interface Details permits PaaDetails,AioDetails{}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"state","urlSha256","hostSha256"})
    public record Url(String state,String urlSha256,String hostSha256){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"type","listed"})
    public record TypeSummary(String type,boolean listed){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"answerOrdinal","url","textState"})
    public record Answer(int answerOrdinal,Url url,String textState){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"questionOrdinal","questionSha256","expandedState","answers","otherExpandedCount"})
    public record Question(int questionOrdinal,String questionSha256,String expandedState,List<Answer> answers,int otherExpandedCount){public Question{answers=List.copyOf(answers);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"referenceOrdinal","url"})
    public record Reference(int referenceOrdinal,Url url){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"elementOrdinal","textState","referencesState","references","otherReferenceCount"})
    public record Element(int elementOrdinal,String textState,String referencesState,List<Reference> references,int otherReferenceCount){public Element{references=List.copyOf(references);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"questionsState","questions","otherChildCount"})
    public record PaaDetails(String questionsState,List<Question> questions,int otherChildCount) implements Details{public PaaDetails{questions=List.copyOf(questions);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"asynchronous","markdownState","elementsState","elements","otherElementCount","referencesState","references","otherReferenceCount"})
    public record AioDetails(boolean asynchronous,String markdownState,String elementsState,List<Element> elements,int otherElementCount,String referencesState,List<Reference> references,int otherReferenceCount) implements Details{public AioDetails{elements=List.copyOf(elements);references=List.copyOf(references);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"itemOrdinal","type","rankGroup","rankAbsolute","page","position","url","details"})
    public record Item(int itemOrdinal,String type,int rankGroup,int rankAbsolute,int page,String position,Url url,Details details){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"retainedItems","otherTopItems","organicItems","featuredSnippetItems","paaItems","aioItems","paaQuestions","paaAnswers","aioElements","aioReferences","usableUrls","unavailableUrls","unsupportedUrls"})
    public record Counts(int retainedItems,int otherTopItems,int organicItems,int featuredSnippetItems,int paaItems,int aioItems,int paaQuestions,int paaAnswers,int aioElements,int aioReferences,int usableUrls,int unavailableUrls,int unsupportedUrls){}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"schema","adapterRevision","nativeFileSha256","nativeFileBytes","nativeApiVersion","expectedOriginSha256","querySha256","searchDomainSha256","locationCode","languageCode","device","os","observedAt","spellState","correctionType","correctedQuerySha256","nativeItemsState","nativeItemsCount","typeSummary","items"})
    public record FileData(String schema,String adapterRevision,String nativeFileSha256,int nativeFileBytes,String nativeApiVersion,String expectedOriginSha256,String querySha256,String searchDomainSha256,int locationCode,String languageCode,String device,String os,String observedAt,String spellState,String correctionType,String correctedQuerySha256,String nativeItemsState,int nativeItemsCount,List<TypeSummary> typeSummary,List<Item> items){public FileData{typeSummary=List.copyOf(typeSummary);items=List.copyOf(items);}}
    @JsonInclude(JsonInclude.Include.ALWAYS) @JsonPropertyOrder({"receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeApiVersion","nativeFileSha256","nativeFileBytes","adapterRevision","querySha256","searchDomainSha256","locationCode","languageCode","device","os","observedAt","spellState","correctionType","correctedQuerySha256","nativeItemsState","nativeItemsCount","typeSummary","items","counts"})
    public record Receipt(UUID receiptId,UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOriginSha256,String source,String sourceVersion,String normalizerRevision,String bindingRevision,String sourceTrust,boolean authorizesMetricPass,boolean populationCoverageKnown,String parsedAt,String fileSha256,int fileBytes,String bindingSha256,String declarationSha256,String normalizedSha256,String nativeApiVersion,String nativeFileSha256,int nativeFileBytes,String adapterRevision,String querySha256,String searchDomainSha256,int locationCode,String languageCode,String device,String os,String observedAt,String spellState,String correctionType,String correctedQuerySha256,String nativeItemsState,int nativeItemsCount,List<TypeSummary> typeSummary,List<Item> items,Counts counts){public Receipt{typeSummary=List.copyOf(typeSummary);items=List.copyOf(items);}}

    public static String expectedOrigin(String configuredSiteUrl){
        try{return BrowserComparisonReportParser.expectedOrigin(configuredSiteUrl);}catch(RuntimeException e){throw problem(SCOPE,null);}
    }
    public static String timestamp(Instant at){
        try{if(at==null||at.getNano()%1000!=0||at.isBefore(Instant.EPOCH)||at.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z")))throw invalid();return MICRO.format(at);}catch(RuntimeException e){throw invalid();}
    }
    private static Instant micro(String raw){try{var at=Instant.parse(raw);if(!timestamp(at).equals(raw))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    private static String seconds(String raw){try{var at=Instant.parse(raw);if(at.getNano()!=0||at.isBefore(Instant.EPOCH)||at.isAfter(Instant.parse("9999-12-31T23:59:59Z"))||!at.toString().equals(raw))throw invalid();return raw;}catch(RuntimeException e){throw invalid();}}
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
        String schema=literal(n,"schema",SCHEMA),adapter=literal(n,"adapterRevision",ADAPTER_REVISION),
            nativeSha=hash(n,"nativeFileSha256",false,true),version=text(n,"nativeApiVersion",32),origin=hash(n,"expectedOriginSha256",false,true),
            query=hash(n,"querySha256",false,true),domain=hash(n,"searchDomainSha256",false,true),language=text(n,"languageCode",22);
        if(!version.matches("[0-9]+(?:\\.[0-9]+){1,3}")||!language.matches("[a-z]{2,3}(?:-[a-z0-9]{2,8}){0,2}"))throw invalid();
        int nativeBytes=integer(n,"nativeFileBytes",1,MAX_NATIVE_BYTES),location=integer(n,"locationCode",1,Integer.MAX_VALUE);
        String device=one(n,"device","DESKTOP","MOBILE"),os=one(n,"os","WINDOWS","MACOS","ANDROID","IOS");
        if("DESKTOP".equals(device)!=Set.of("WINDOWS","MACOS").contains(os))throw invalid();
        String observed=seconds(text(n,"observedAt",20)),spell=one(n,"spellState","NONE_REPORTED","CORRECTION_REPORTED"),
            correction=nullableText(n,"correctionType",32),corrected=hash(n,"correctedQuerySha256",true,true);
        if("NONE_REPORTED".equals(spell)?correction!=null||corrected!=null:correction==null||corrected==null||!Set.of("DID_YOU_MEAN","SHOWING_RESULTS_FOR","NO_RESULTS_FOUND_FOR","INCLUDING_RESULTS_FOR").contains(correction))throw invalid();
        String nativeState=listState(n,"nativeItemsState");int count=integer(n,"nativeItemsCount",0,500);var summaries=new ArrayList<TypeSummary>();var types=array(n,"typeSummary",4);
        if(types.size()!=4)throw invalid();
        for(int i=0;i<4;i++){var row=types.get(i);shape(row,"type","listed");summaries.add(new TypeSummary(literal(row,"type",TYPES.get(i)),bool(row,"listed")));}
        var rows=array(n,"items",100);var items=new ArrayList<Item>();int previous=0;
        if("NOT_AVAILABLE".equals(nativeState)&&(count!=0||!rows.isEmpty())||rows.size()>count)throw invalid();
        for(var row:rows){
            Integer ordinal=null;try{
                shape(row,"itemOrdinal","type","rankGroup","rankAbsolute","page","position","url","details");ordinal=integer(row,"itemOrdinal",1,count);
                if(ordinal<=previous)throw invalid();previous=ordinal;
                String type=one(row,"type",TYPES.toArray(String[]::new));if(!summaries.get(TYPES.indexOf(type)).listed())throw invalid();
                Url url=null;Details details=null;
                switch(type){
                    case "ORGANIC","FEATURED_SNIPPET" -> {url=url(row.get("url"));if(!row.get("details").isNull())throw invalid();}
                    case "PEOPLE_ALSO_ASK" -> {if(!row.get("url").isNull())throw invalid();details=paa(row.get("details"));}
                    case "AI_OVERVIEW" -> {if(!row.get("url").isNull())throw invalid();details=aio(row.get("details"));}
                    default -> throw invalid();
                }
                items.add(new Item(ordinal,type,integer(row,"rankGroup",1,1000),integer(row,"rankAbsolute",1,1000),integer(row,"page",1,100),one(row,"position","LEFT","RIGHT"),url,details));
            }catch(RuntimeException e){throw problem(INVALID,ordinal);}
        }
        return new FileData(schema,adapter,nativeSha,nativeBytes,version,origin,query,domain,location,language,device,os,observed,spell,correction,corrected,nativeState,count,summaries,items);
    }
    private static Url url(JsonNode n){
        shape(n,"state","urlSha256","hostSha256");
        String state=one(n,"state","USABLE","UNAVAILABLE","UNSAFE_OR_UNSUPPORTED"),u=hash(n,"urlSha256",true,true),h=hash(n,"hostSha256",true,true);
        if("USABLE".equals(state)?u==null||h==null:u!=null||h!=null)throw invalid();return new Url(state,u,h);
    }
    private static PaaDetails paa(JsonNode n){
        shape(n,"questionsState","questions","otherChildCount");String state=listState(n,"questionsState");var rows=array(n,"questions",30);
        int other=integer(n,"otherChildCount",0,30),total=total(state,rows.size(),other,30);var questions=new ArrayList<Question>();int prev=0;
        for(var q:rows){
            shape(q,"questionOrdinal","questionSha256","expandedState","answers","otherExpandedCount");int ordinal=integer(q,"questionOrdinal",1,total);if(ordinal<=prev)throw invalid();prev=ordinal;
            String expanded=listState(q,"expandedState");var children=array(q,"answers",20);int omitted=integer(q,"otherExpandedCount",0,20),childTotal=total(expanded,children.size(),omitted,20),last=0;
            var answers=new ArrayList<Answer>();
            for(var a:children){shape(a,"answerOrdinal","url","textState");int i=integer(a,"answerOrdinal",1,childTotal);if(i<=last)throw invalid();last=i;answers.add(new Answer(i,url(a.get("url")),textState(a,"textState")));}
            questions.add(new Question(ordinal,hash(q,"questionSha256",false,true),expanded,answers,omitted));
        }
        return new PaaDetails(state,questions,other);
    }
    private static AioDetails aio(JsonNode n){
        shape(n,"asynchronous","markdownState","elementsState","elements","otherElementCount","referencesState","references","otherReferenceCount");String state=listState(n,"elementsState"),refs=listState(n,"referencesState");
        var rows=array(n,"elements",30);int other=integer(n,"otherElementCount",0,30),total=total(state,rows.size(),other,30),prev=0;
        var elements=new ArrayList<Element>();
        for(var e:rows){shape(e,"elementOrdinal","textState","referencesState","references","otherReferenceCount");int ordinal=integer(e,"elementOrdinal",1,total);if(ordinal<=prev)throw invalid();prev=ordinal;
            String refState=listState(e,"referencesState");int count=integer(e,"otherReferenceCount",0,50);
            elements.add(new Element(ordinal,textState(e,"textState"),refState,references(e.get("references"),refState,count),count));}
        int otherRefs=integer(n,"otherReferenceCount",0,50);
        return new AioDetails(bool(n,"asynchronous"),textState(n,"markdownState"),state,elements,other,refs,references(n.get("references"),refs,otherRefs),otherRefs);
    }
    private static List<Reference> references(JsonNode rows,String state,int other){
        if(rows==null||!rows.isArray()||rows.size()>50)throw invalid();int total=total(state,rows.size(),other,50),prev=0;var out=new ArrayList<Reference>();
        for(var r:rows){shape(r,"referenceOrdinal","url");int ordinal=integer(r,"referenceOrdinal",1,total);if(ordinal<=prev)throw invalid();prev=ordinal;out.add(new Reference(ordinal,url(r.get("url"))));}
        return List.copyOf(out);
    }
    private static int total(String state,int retained,int other,int max){int n=retained+other;if(n>max||"NOT_AVAILABLE".equals(state)&&n!=0)throw invalid();return n;}
    private static String listState(JsonNode n,String k){return one(n,k,"NOT_AVAILABLE","ARRAY_RETAINED");}
    private static String textState(JsonNode n,String k){return one(n,k,"UNAVAILABLE","EMPTY","NONEMPTY");}
    private static Counts counts(FileData f){
        int[] c=new int[13];c[0]=f.items().size();c[1]=f.nativeItemsCount()-c[0];
        for(var item:f.items()){
            c[2+TYPES.indexOf(item.type())]++;
            if(item.url()!=null)countUrl(c,item.url());
            if(item.details() instanceof PaaDetails p){c[6]+=p.questions().size();for(var q:p.questions()){c[7]+=q.answers().size();for(var a:q.answers())countUrl(c,a.url());}}
            else if(item.details() instanceof AioDetails a){c[8]+=a.elements().size();countRefs(c,a.references());for(var e:a.elements())countRefs(c,e.references());}
        }
        return new Counts(c[0],c[1],c[2],c[3],c[4],c[5],c[6],c[7],c[8],c[9],c[10],c[11],c[12]);
    }
    private static void countRefs(int[] c,List<Reference> refs){c[9]+=refs.size();for(var r:refs)countUrl(c,r.url());}
    private static void countUrl(int[] c,Url u){c[switch(u.state()){case "USABLE"->10;case "UNAVAILABLE"->11;case "UNSAFE_OR_UNSUPPORTED"->12;default->throw invalid();}]++;}
    private static Receipt build(UUID receiptId,UUID ws,UUID p,UUID cfg,String catalog,String parsed,String fileSha,int fileBytes,FileData f){
        String binding=digest("serp-advanced-binding-v1",ws.toString(),p.toString(),cfg.toString(),catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,ADAPTER_REVISION);
        String declaration=digest("serp-advanced-declaration-v1","1","1","1","1",f.nativeApiVersion(),f.nativeFileSha256(),Integer.toString(f.nativeFileBytes()),ADAPTER_REVISION,
            f.querySha256(),f.searchDomainSha256(),Integer.toString(f.locationCode()),f.languageCode(),f.device(),f.os(),f.observedAt(),f.spellState(),f.correctionType(),f.correctedQuerySha256(),f.nativeItemsState(),Integer.toString(f.nativeItemsCount()));
        var count=counts(f);
        var r=new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,null,
            f.nativeApiVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.querySha256(),f.searchDomainSha256(),f.locationCode(),f.languageCode(),f.device(),f.os(),f.observedAt(),f.spellState(),f.correctionType(),f.correctedQuerySha256(),f.nativeItemsState(),f.nativeItemsCount(),f.typeSummary(),f.items(),count);
        String normalized=normalizedHash(r);
        return new Receipt(receiptId,ws,p,cfg,catalog,f.expectedOriginSha256(),SOURCE_KIND,SOURCE_VERSION,NORMALIZER_REVISION,BINDING_REVISION,SOURCE_TRUST,false,false,parsed,fileSha,fileBytes,binding,declaration,normalized,
            f.nativeApiVersion(),f.nativeFileSha256(),f.nativeFileBytes(),ADAPTER_REVISION,f.querySha256(),f.searchDomainSha256(),f.locationCode(),f.languageCode(),f.device(),f.os(),f.observedAt(),f.spellState(),f.correctionType(),f.correctedQuerySha256(),f.nativeItemsState(),f.nativeItemsCount(),f.typeSummary(),f.items(),count);
    }
    public static Receipt decodeReceipt(JsonNode raw){
        try{
            shape(raw,RECEIPT_KEYS);var file=MODEL.createObjectNode();file.put("schema",SCHEMA);
            for(String key:FILE_KEYS)if(!"schema".equals(key))file.set(key,raw.get(key));
            var f=file(file);byte[] canonical=MODEL.writeValueAsBytes(f);
            if(canonical.length>MAX_FILE_BYTES)throw invalid();JSON.readTree(canonical);
            String catalog=literal(raw,"catalogVersionId",CATALOG),parsed=text(raw,"parsedAt",27);micro(parsed);
            var expected=build(uuid(raw,"receiptId"),uuid(raw,"workspaceId"),uuid(raw,"projectId"),uuid(raw,"configVersionId"),catalog,parsed,hash(raw,"fileSha256",false,true),integer(raw,"fileBytes",1,MAX_FILE_BYTES),f);
            if(!MODEL.valueToTree(expected).equals(raw))throw invalid();
            // The SQL-authoritative digest and shape are checked, not the native preimage or source authenticity.
            return expected;
        }catch(Exception e){throw problem("INVALID_STORED_SERP_SOURCE",null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=MODEL.valueToTree(r);n.remove("items");return n;}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){
        return digest("serp-advanced-preview-v1",r.workspaceId().toString(),r.projectId().toString(),r.configVersionId().toString(),r.catalogVersionId(),actor,r.receiptId().toString(),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());
    }
    public static String confirmHash(UUID w,UUID p,String actor,String key,UUID previewId,String previewHash){
        return digest("serp-advanced-confirm-v1",w.toString(),p.toString(),actor,key,previewId.toString(),previewHash,"1");
    }
    public static String digest(String... fields){var md=md();for(var field:fields)token(md,field);return HexFormat.of().formatHex(md.digest());}
    private static String normalizedHash(Receipt r){
        var md=md();token(md,"serp-advanced-receipt-v1");JsonNode n=MODEL.valueToTree(r);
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
