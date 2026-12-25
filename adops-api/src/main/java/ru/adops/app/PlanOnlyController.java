package ru.adops.app;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.UUID;
import static ru.adops.app.PlanOnlyModels.*;

@RestController
@RequestMapping("/api/v1")
class PlanOnlyController {
    private static final String W="X-Workspace-Id";
    private final PlanOnlyService service;
    PlanOnlyController(PlanOnlyService service) { this.service=service; }
    private UUID ws(String raw) {
        if(raw==null || raw.isBlank()) throw PlanOnlyProblem.bad("WORKSPACE_REQUIRED","X-Workspace-Id header required");
        try {
            UUID id=UUID.fromString(raw);
            if(!id.toString().equalsIgnoreCase(raw)) throw new IllegalArgumentException();
            return id;
        }catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_WORKSPACE","Invalid workspace identifier");}
    }
    @GetMapping("/workspaces")
    Items<Workspace> workspaces(Authentication auth) {return service.workspaces(auth.getName());}
    @GetMapping("/fixtures")
    Items<FixtureSummary> fixtures(@RequestHeader(name=W,required=false) String w,Authentication auth){return service.fixtures(ws(w),auth.getName());}
    @GetMapping("/projects")
    Items<Project> projects(@RequestHeader(name=W,required=false) String w,Authentication auth) {return service.projects(ws(w),auth.getName());}
    @PostMapping("/projects") @ResponseStatus(HttpStatus.CREATED)
    Project create(@RequestHeader(name=W,required=false) String w,Authentication auth,@RequestBody CreateProject body) {return service.createProject(ws(w),auth.getName(),body);}
    @GetMapping("/projects/{id}")
    Project project(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id) {return service.getProject(ws(w),auth.getName(),id);}
    @PostMapping("/projects/{id}/config-versions") @ResponseStatus(HttpStatus.CREATED)
    Project config(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id,@RequestBody ChangeConfig body) {return service.changeConfig(ws(w),auth.getName(),id,body);}
    @PostMapping("/projects/{id}/run-plans")
    Plan plan(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id,@RequestBody CreatePlan body) {return service.plan(ws(w),auth.getName(),id,body);}
    @PostMapping("/projects/{id}/runs") @ResponseStatus(HttpStatus.ACCEPTED)
    Run launch(@RequestHeader(name=W,required=false) String w,@RequestHeader(name="Idempotency-Key",required=false) String key,
            Authentication auth,@PathVariable UUID id,@RequestBody Launch body) {return service.launch(ws(w),auth.getName(),id,key,body);}
    @GetMapping("/projects/{id}/runs")
    Items<Run> runs(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id) {return service.runs(ws(w),auth.getName(),id);}
    @GetMapping("/projects/{id}/runs/{runId}")
    Run run(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id,@PathVariable UUID runId) {return service.getRun(ws(w),auth.getName(),id,runId);}
    @GetMapping("/projects/{id}/runs/{runId}/rules")
    Items<RuleState> rules(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id,@PathVariable UUID runId) {return service.rules(ws(w),auth.getName(),id,runId);}
    @GetMapping("/projects/{id}/runs/{runId}/evidence")
    Items<EvidenceState> evidence(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID id,@PathVariable UUID runId) {return service.evidence(ws(w),auth.getName(),id,runId);}
    @PostMapping("/runs/{runId}/cancel")
    Run cancel(@RequestHeader(name=W,required=false) String w,Authentication auth,@PathVariable UUID runId) {return service.cancel(ws(w),auth.getName(),runId);}
}

