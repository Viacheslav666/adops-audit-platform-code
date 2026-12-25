package ru.adops.app;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.Ga4LandingImportModels.*;

@RestController
@RequestMapping("/api/v1/projects/{id}")
class Ga4LandingImportController {
    private static final String W="X-Workspace-Id";
    private final Ga4LandingImportService service;
    Ga4LandingImportController(Ga4LandingImportService service){this.service=service;}
    private static UUID ws(String raw){
        if(raw==null||raw.isBlank())throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try{UUID u=UUID.fromString(raw);if(!u.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    // Read the servlet stream only after owner authorization. No automatic unbounded @RequestBody conversion.
    @PostMapping("/ga4-landing-import-previews") @ResponseStatus(HttpStatus.CREATED)
    Preview preview(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        return service.preview(ws(w),id,auth.getName(),request);}
    @GetMapping("/ga4-landing-import-previews/{previewId}")
    Preview getPreview(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID previewId,Authentication auth){
        return service.getPreview(ws(w),id,auth.getName(),previewId);}
    @PostMapping("/ga4-landing-imports") @ResponseStatus(HttpStatus.CREATED)
    Import confirm(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@RequestHeader(name="Idempotency-Key",required=false) String key,
        Authentication auth,HttpServletRequest request){return service.confirm(ws(w),id,auth.getName(),key,request);}
    @GetMapping("/ga4-landing-imports")
    ScopeModels.Items<Import> history(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){
        return service.history(ws(w),id,auth.getName());}
    @GetMapping("/ga4-landing-imports/{importId}")
    Import get(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID importId,Authentication auth){
        return service.get(ws(w),id,auth.getName(),importId);}
}
