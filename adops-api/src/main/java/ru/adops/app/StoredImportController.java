package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.StoredImportService.*;
import static ru.adops.app.StoredImportRepository.*;

@RestController
@RequestMapping("/api/v1/projects/{id}")
class StoredImportController {
    private static final String W="X-Workspace-Id";
    private final StoredImportService service;
    StoredImportController(StoredImportService service){this.service=service;}
    private static UUID ws(String raw){
        if(raw==null||raw.isBlank())throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try{UUID u=UUID.fromString(raw);if(!u.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    private static final int MAX_PLAN_BODY=131072;
    private static final ObjectMapper STRICT_PLAN=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxNameLength(128).maxStringLength(8192)
            .maxNumberLength(16).maxDocumentLength(MAX_PLAN_BODY).maxTokenCount(16000).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    @PostMapping(value="/stored-import-plans",consumes={"application/json","application/*+json"}) @ResponseStatus(HttpStatus.CREATED)
    PlanView createRaw(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        return create(w,id,auth,readPlan(request));
    }
    static JsonNode readPlan(HttpServletRequest request){
        if(request.getContentLengthLong()>MAX_PLAN_BODY)throw invalidPlan();
        try{return parsePlan(request.getInputStream().readNBytes(MAX_PLAN_BODY+1));}
        catch(IOException invalid){throw invalidPlan();}
    }
    PlanView create(String w,UUID id,Authentication auth,JsonNode body){return service.create(ws(w),id,auth.getName(),body);}
    static JsonNode parsePlan(byte[] raw){
        try{
            if(raw==null||raw.length==0||raw.length>MAX_PLAN_BODY)throw invalidPlan();
            String text=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(text.startsWith("\uFEFF"))throw invalidPlan();
            JsonNode n=STRICT_PLAN.readTree(text);if(n==null||!n.isObject())throw invalidPlan();return n;
        }catch(IOException invalid){throw invalidPlan();}finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    private static PlanOnlyProblem invalidPlan(){return PlanOnlyProblem.bad("INVALID_REQUEST","Select exact stored completed import identifiers, config/catalog, and bounded rule inputs");}
    @GetMapping("/stored-import-plans/{planId}")
    PlanView plan(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID planId,Authentication auth){
        return service.getPlan(ws(w),id,auth.getName(),planId);}
    @PostMapping("/stored-import-runs") @ResponseStatus(HttpStatus.CREATED)
    RunView launch(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@RequestHeader(name="Idempotency-Key",required=false) String key,
        @RequestBody JsonNode body,Authentication auth){return service.launch(ws(w),id,auth.getName(),key,body);}
    @GetMapping("/stored-import-runs")
    ScopeModels.Items<RunView> history(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){
        return service.history(ws(w),id,auth.getName());}
    @GetMapping("/stored-import-runs/{runId}")
    RunView run(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID runId,Authentication auth){
        return service.get(ws(w),id,auth.getName(),runId);}
    @GetMapping("/stored-import-runs/{runId}/rules")
    ScopeModels.Items<RuleView> rules(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID runId,Authentication auth){
        return service.rules(ws(w),id,auth.getName(),runId);}
    @GetMapping("/stored-import-runs/{runId}/evidence")
    ScopeModels.Items<EvidenceView> evidence(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID runId,Authentication auth){
        return service.evidence(ws(w),id,auth.getName(),runId);}
}
