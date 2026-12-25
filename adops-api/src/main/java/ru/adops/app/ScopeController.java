package ru.adops.app;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.ScopeModels.*;

@RestController
@RequestMapping("/api/v1/projects/{id}")
class ScopeController {
    private static final String W="X-Workspace-Id";
    private final ScopeService service;
    ScopeController(ScopeService service){this.service=service;}
    private static UUID ws(String raw){
        if(raw==null||raw.isBlank())throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try{UUID u=UUID.fromString(raw);if(!u.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    @GetMapping("/domain-claims")
    Items<Claim> claims(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.claims(ws(w),id,auth.getName());}
    @PostMapping("/domain-claims") @ResponseStatus(HttpStatus.CREATED)
    Claim createClaim(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth,@RequestBody CreateClaim body){return service.createClaim(ws(w),id,auth.getName(),body);}
    @PostMapping("/domain-claims/{claimId}/revoke")
    Claim revoke(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID claimId,Authentication auth){return service.revoke(ws(w),id,auth.getName(),claimId);}
    @GetMapping("/scope-versions")
    Items<Scope> scopes(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.scopes(ws(w),id,auth.getName());}
    @PostMapping("/scope-versions") @ResponseStatus(HttpStatus.CREATED)
    Scope scope(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth,@RequestBody CreateScope body){return service.createScope(ws(w),id,auth.getName(),body);}
    @GetMapping("/live-readiness")
    Readiness readiness(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.readiness(ws(w),id,auth.getName());}
}
