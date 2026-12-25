package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import static ru.adops.app.GscReadService.bad;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
final class GscReadController {
    private static final String WORKSPACE="X-Workspace-Id";
    private static final int MAX_BYTES=16384;
    private static final Set<String> PREVIEW_FIELDS=Set.of("configVersionId","scopeVersionId","scopeSha256","grantId","grantGeneration","propertySha256",
        "grantBindingRevision","readBindingRevision","inspectionTargetOrdinals","includeSitemapList","sitemapDetailTargetOrdinals");
    private static final ObjectMapper STRICT=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(5).maxNameLength(128).maxStringLength(128)
            .maxNumberLength(10).maxDocumentLength(MAX_BYTES).maxTokenCount(256).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final GscReadService service;
    GscReadController(GscReadService service){this.service=service;}
    @GetMapping("/gsc-read-capability")
    ResponseEntity<GscReadService.Capability> capability(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        noQuery(request);return response(HttpStatus.OK,service.capability(uuid(workspace),projectId,auth));
    }
    @PostMapping(value="/gsc-read-plans",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> preview(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireOwner(ws,projectId,auth);
        return response(HttpStatus.OK,service.preview(ws,projectId,auth,selection(parse(request,MAX_BYTES,PREVIEW_FIELDS))));
    }
    @PostMapping(value="/gsc-read-jobs",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> register(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireOwner(ws,projectId,auth);
        var body=parse(request,1024,Set.of("planId","planSha256","confirmReadExistingFixture"));
        if(!bool(body,"confirmReadExistingFixture"))throw bad();
        List<String> keys=Collections.list(request.getHeaders("Idempotency-Key"));if(keys.size()!=1||!keys.getFirst().matches("[A-Za-z0-9._:-]{16,128}"))throw bad();
        return response(HttpStatus.ACCEPTED,service.register(ws,projectId,auth,uuid(str(body,"planId")),sha(str(body,"planSha256")),keys.getFirst()));
    }
    @GetMapping("/gsc-read-jobs")
    ResponseEntity<JsonNode> history(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,Authentication auth,HttpServletRequest request){
        noQuery(request);return response(HttpStatus.OK,service.history(uuid(workspace),projectId,auth));
    }
    @GetMapping("/gsc-read-jobs/{id}")
    ResponseEntity<JsonNode> detail(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,@PathVariable UUID id,
        Authentication auth,HttpServletRequest request){
        noQuery(request);return response(HttpStatus.OK,service.detail(uuid(workspace),projectId,id,auth));
    }
    @PostMapping(value="/gsc-read-jobs/{id}/cancel",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<JsonNode> cancel(@RequestHeader(name=WORKSPACE,required=false) String workspace,@PathVariable UUID projectId,@PathVariable UUID id,
        Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireOwner(ws,projectId,auth);
        if(!bool(parse(request,1024,Set.of("confirmCancel")),"confirmCancel"))throw bad();
        return response(HttpStatus.OK,service.cancel(ws,projectId,id,auth));
    }
    static GscReadService.Selection selection(JsonNode n){
        if(!n.path("grantGeneration").isIntegralNumber()||!n.path("grantGeneration").canConvertToLong())throw bad();
        long generation=n.path("grantGeneration").longValue();if(generation<1||generation>1000)throw bad();
        List<Integer> inspection=ordinals(n,"inspectionTargetOrdinals",20),sitemaps=ordinals(n,"sitemapDetailTargetOrdinals",5);
        boolean list=bool(n,"includeSitemapList");if(inspection.isEmpty()&&!list&&sitemaps.isEmpty())throw bad();
        return new GscReadService.Selection(uuid(str(n,"configVersionId")),uuid(str(n,"scopeVersionId")),sha(str(n,"scopeSha256")),uuid(str(n,"grantId")),
            generation,sha(str(n,"propertySha256")),sha(str(n,"grantBindingRevision")),sha(str(n,"readBindingRevision")),inspection,list,sitemaps);
    }
    private static List<Integer> ordinals(JsonNode n,String key,int max){
        JsonNode rows=n.path(key);if(!rows.isArray()||rows.size()>max)throw bad();
        var out=new ArrayList<Integer>();
        for(JsonNode row:rows){if(!row.isIntegralNumber()||!row.canConvertToInt()||row.intValue()<1||row.intValue()>100)throw bad();out.add(row.intValue());}
        if(new HashSet<>(out).size()!=out.size())throw bad();return List.copyOf(out);
    }
    private static JsonNode parse(HttpServletRequest request,int cap,Set<String> fields){
        noQuery(request);if(request.getContentLengthLong()>cap)throw bad();
        byte[] raw=null;
        try{
            raw=request.getInputStream().readNBytes(cap+1);if(raw.length==0||raw.length>cap)throw bad();
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(utf8.startsWith("\uFEFF"))throw bad();
            var n=STRICT.readTree(utf8);if(n==null||!n.isObject()||n.size()!=fields.size())throw bad();
            var actual=new HashSet<String>();n.fieldNames().forEachRemaining(actual::add);
            if(!actual.equals(fields))throw bad();return n;
        }catch(IOException invalid){throw bad();}
        finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    private static String str(JsonNode n,String k){if(!n.path(k).isTextual())throw bad();return n.path(k).textValue();}
    private static boolean bool(JsonNode n,String k){if(!n.path(k).isBoolean())throw bad();return n.path(k).booleanValue();}
    private static UUID uuid(String s){try{UUID x=UUID.fromString(s);if(!x.toString().equals(s))throw bad();return x;}catch(RuntimeException invalid){throw bad();}}
    private static String sha(String x){if(!GscReadFixtureGate.sha(x))throw bad();return x;}
    private static void noQuery(HttpServletRequest request){if(request.getQueryString()!=null)throw bad();}
    private static <T> ResponseEntity<T> response(HttpStatus status,T body){
        return ResponseEntity.status(status).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(body);
    }
}
