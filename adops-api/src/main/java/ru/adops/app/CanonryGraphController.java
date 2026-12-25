package ru.adops.app;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.CanonryGraphModels.*;

@RestController
@RequestMapping("/api/v1/projects/{id}")
class CanonryGraphController {
    private static final String W="X-Workspace-Id";
    private final CanonryGraphService service;
    CanonryGraphController(CanonryGraphService service){this.service=service;}
    private static UUID ws(String raw){
        if(raw==null||raw.isBlank())throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try{UUID u=UUID.fromString(raw);if(!u.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    @GetMapping("/canonry-graph-connection")
    Connection connection(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.connection(ws(w),id,auth.getName());}
    @PostMapping("/canonry-graph-imports") @ResponseStatus(HttpStatus.ACCEPTED)
    Import create(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@RequestHeader(name="Idempotency-Key",required=false) String key,jakarta.servlet.http.HttpServletRequest body,Authentication auth){return service.create(ws(w),id,auth.getName(),key,body);}
    @GetMapping("/canonry-graph-imports")
    ScopeModels.Items<Import> list(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,Authentication auth){return service.list(ws(w),id,auth.getName());}
    @GetMapping("/canonry-graph-imports/{importId}")
    Import get(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID importId,Authentication auth){return service.get(ws(w),id,importId,auth.getName());}
    @PostMapping("/canonry-graph-imports/{importId}/cancel")
    Import cancel(@RequestHeader(name=W,required=false) String w,@PathVariable UUID id,@PathVariable UUID importId,Authentication auth,@RequestBody(required=false) OwnershipModels.EmptyRequest body){return service.cancel(ws(w),id,importId,auth.getName());}
}
