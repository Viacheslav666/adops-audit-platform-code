package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.time.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static ru.adops.app.ElmoGeoSampleService.bad;
import static ru.adops.app.ElmoLocalGeoSample.*;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
final class ElmoGeoSampleController {
    private static final String WORKSPACE="X-Workspace-Id";
    private static final int CAP=16_384;
    private static final ObjectMapper STRICT=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxNameLength(96).maxStringLength(128)
            .maxNumberLength(4).maxDocumentLength(CAP).maxTokenCount(1024).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final ElmoGeoSampleService service;
    ElmoGeoSampleController(ElmoGeoSampleService service){this.service=service;}

    @GetMapping("/geo-sample-candidates")
    ResponseEntity<JsonNode> candidates(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);var query=request.getParameterMap();
        if(!Set.of("afterId","limit").containsAll(query.keySet())||query.values().stream().anyMatch(x->x==null||x.length!=1))throw bad();
        UUID after=query.containsKey("afterId")?uuid(query.get("afterId")[0]):null;
        String raw=query.containsKey("limit")?query.get("limit")[0]:"50";
        if(raw==null||!raw.matches("[1-9][0-9]{0,2}"))throw bad();int limit=Integer.parseInt(raw);if(limit>100)throw bad();
        return reply(service.candidates(ws,projectId,auth,after,limit));
    }
    @PostMapping(value="/geo-sample-plans",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> preview(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireOwner(ws,projectId,auth);
        return reply(service.preview(ws,projectId,auth,selection(parse(request,CAP))));
    }
    @GetMapping("/geo-sample-plans/{planId}")
    ResponseEntity<JsonNode> plan(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,@PathVariable UUID planId,
        Authentication auth,HttpServletRequest request){
        noQuery(request);return reply(service.plan(uuid(workspace),projectId,auth,planId));
    }
    @PostMapping(value="/geo-samples",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> register(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireOwner(ws,projectId,auth);
        var body=parse(request,1024);fields(body,"planId","planSha256","confirmStoredGeoSample");
        if(!bool(body,"confirmStoredGeoSample"))throw bad();
        List<String> keys=Collections.list(request.getHeaders("Idempotency-Key"));if(keys.size()!=1||!keys.getFirst().matches("[A-Za-z0-9._:-]{16,128}"))throw bad();
        return reply(service.register(ws,projectId,auth,uuid(str(body,"planId")),sha(str(body,"planSha256")),keys.getFirst()));
    }
    @GetMapping("/geo-samples")
    ResponseEntity<JsonNode> history(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        noQuery(request);return reply(service.history(uuid(workspace),projectId,auth));
    }
    @GetMapping("/geo-samples/{sampleId}")
    ResponseEntity<JsonNode> detail(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,@PathVariable UUID sampleId,
        Authentication auth,HttpServletRequest request){
        noQuery(request);return reply(service.detail(uuid(workspace),projectId,auth,sampleId));
    }

    static GeoSampleModels.Selection selection(JsonNode n){
        try{return selectionValidated(n);}catch(IllegalArgumentException ex){throw bad();}
    }
    private static GeoSampleModels.Selection selectionValidated(JsonNode n){
        fields(n,"configVersionId","connectorId","bindingRevision","windowStart","windowEnd","declarations","cells");
        JsonNode d=n.path("declarations");fields(d,"expectedPromptId","declaredPromptTextSha256","declaredLanguage","declaredBrandDictionarySha256");
        var dec=new Declarations(uuid(str(d,"expectedPromptId")),optionalSha(d,"declaredPromptTextSha256"),optStr(d,"declaredLanguage"),optionalSha(d,"declaredBrandDictionarySha256"));
        JsonNode rows=n.path("cells");if(!rows.isArray()||rows.isEmpty()||rows.size()>MAX_CELLS)throw bad();
        var cells=new ArrayList<CellPlan>();
        for(JsonNode row:rows){
            fields(row,"key","expectedCount","selectedImportIds");JsonNode k=row.path("key");fields(k,"model","provider","country","webSearchEnabled");
            var key=new CellKey(str(k,"model"),str(k,"provider"),optStr(k,"country"),bool(k,"webSearchEnabled"));
            JsonNode count=row.path("expectedCount"),ids=row.path("selectedImportIds");
            if(!count.isIntegralNumber()||!count.canConvertToInt()||count.intValue()<1||count.intValue()>MAX_EXPECTED_PER_CELL||
                !ids.isArray()||ids.size()>count.intValue())throw bad();
            var selected=new ArrayList<UUID>();for(JsonNode id:ids){if(!id.isTextual())throw bad();selected.add(uuid(id.textValue()));}
            cells.add(new CellPlan(key,count.intValue(),selected));
        }
        try{return new GeoSampleModels.Selection(uuid(str(n,"configVersionId")),uuid(str(n,"connectorId")),sha(str(n,"bindingRevision")),
            timestamp(str(n,"windowStart")),timestamp(str(n,"windowEnd")),dec,cells);}catch(IllegalArgumentException ex){throw bad();}
    }
    private static JsonNode parse(HttpServletRequest request,int cap){
        noQuery(request);if(request.getContentLengthLong()>cap)throw bad();
        byte[] raw=null;
        try{
            raw=request.getInputStream().readNBytes(cap+1);if(raw.length==0||raw.length>cap)throw bad();
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(utf8.startsWith("\uFEFF"))throw bad();
            var n=STRICT.readTree(utf8);if(n==null||!n.isObject())throw bad();return n;
        }catch(IOException invalid){throw bad();}
        finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    private static void fields(JsonNode n,String... names){
        if(!n.isObject()||n.size()!=names.length)throw bad();
        var actual=new HashSet<String>();n.fieldNames().forEachRemaining(actual::add);
        if(!actual.equals(Set.of(names)))throw bad();
    }
    private static String str(JsonNode n,String key){if(!n.path(key).isTextual())throw bad();return n.path(key).textValue();}
    private static String optStr(JsonNode n,String key){return n.path(key).isNull()?null:str(n,key);}
    private static String optionalSha(JsonNode n,String key){String x=optStr(n,key);return x==null?null:sha(x);}
    private static boolean bool(JsonNode n,String key){if(!n.path(key).isBoolean())throw bad();return n.path(key).booleanValue();}
    private static UUID uuid(String s){try{UUID x=UUID.fromString(s);if(!x.toString().equals(s))throw bad();return x;}catch(RuntimeException invalid){throw bad();}}
    private static String sha(String x){if(!GeoSampleModels.sha(x))throw bad();return x;}
    private static Instant timestamp(String x){
        if(!x.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\\.[0-9]{1,6})?Z")||x.startsWith("0000"))throw bad();
        try{return Instant.parse(x);}catch(DateTimeException invalid){throw bad();}
    }
    private static void noQuery(HttpServletRequest r){if(r.getQueryString()!=null)throw bad();}
    private static <T> ResponseEntity<T> reply(T body){
        return ResponseEntity.ok().header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(body);
    }
}
