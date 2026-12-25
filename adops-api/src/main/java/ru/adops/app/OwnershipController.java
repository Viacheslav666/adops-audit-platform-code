package ru.adops.app;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.OwnershipModels.*;
import static ru.adops.app.ScopeModels.Items;

@RestController
@RequestMapping("/api/v1/projects/{id}")
class OwnershipController {
    private static final String W="X-Workspace-Id";
    private final OwnershipService service;
    OwnershipController(OwnershipService service){this.service=service;}
    private static UUID ws(String raw){
        if(raw==null||raw.isBlank())throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try{UUID u=UUID.fromString(raw);if(!u.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    @PostMapping("/domain-claims/{claimId}/verify")
    AttemptView verify(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID claimId,
                       @RequestHeader(name="Idempotency-Key",required=false) String key,
                       @RequestBody(required=false) EmptyRequest body,Authentication auth){return service.verify(ws(w),id,claimId,auth.getName(),key);}
    @GetMapping("/domain-claims/{claimId}/verification-attempts")
    Items<AttemptView> attempts(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID claimId,Authentication auth){
        return service.attempts(ws(w),id,claimId,auth.getName());
    }
    @GetMapping("/audit-drafts")
    Items<DraftView> drafts(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.drafts(ws(w),id,auth.getName());}
    @PostMapping("/audit-drafts") @ResponseStatus(HttpStatus.CREATED)
    DraftView create(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@RequestBody CreateDraft body,Authentication auth){return service.createDraft(ws(w),id,auth.getName(),body);}
    @PostMapping("/audit-drafts/{draftId}/revoke")
    DraftView revoke(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID draftId,
                     @RequestBody(required=false) EmptyRequest body,Authentication auth){return service.revokeDraft(ws(w),id,draftId,auth.getName());}
}
