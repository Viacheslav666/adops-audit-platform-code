package ru.adops.app;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import ru.adops.domain.CatalogSnapshot;
import java.util.Map;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

@RestController
class CatalogController {
    private final CatalogStore store;
    private final AdopsRuntimeMode mode;private final PlanOnlyService projects;
    CatalogController(CatalogStore store,AdopsRuntimeMode mode,PlanOnlyService projects) { this.store=store;this.mode=mode;this.projects=projects; }
    @GetMapping("/api/v1/catalog/versions/current/rules")
    CatalogSnapshot rules() { return store.readCurrent(); }
    // Build capability, not a workspace authorization, completed rule, or audit result.
    record LiveHttpPaths(String revision,List<String> ruleIds,boolean requiresExplicitEnablement){}
    record StoredImportPaths(String revision,List<String> ruleIds,boolean requiresStoredEvidence){}
    record EvaluationPaths(String catalogVersionId,int totalRules,List<String> supportedEvaluationPaths,
                           int supportedEvaluationPathCount,LiveHttpPaths liveHttp,StoredImportPaths storedImport,
                           boolean fullRuleCompletionAssumed){}
    @GetMapping("/api/v1/catalog/versions/current/evaluation-paths")
    EvaluationPaths evaluationPaths() {
        return evaluationPaths(store.readCurrent(),LiveV5Policy.SUPPORTED,StoredImportRepository.SUPPORTED_V5.stream().sorted().toList());
    }
    static EvaluationPaths evaluationPaths(CatalogSnapshot catalog,List<String> liveRuleIds,List<String> storedRuleIds) {
        var catalogIds=catalog.rules().stream().map(r->r.id()).collect(Collectors.toSet());
        var live=liveRuleIds.stream().distinct().sorted().toList();
        var stored=storedRuleIds.stream().distinct().sorted().toList();
        var union=new TreeSet<String>(live);union.addAll(stored);
        // Reject drift rather than advertising a code path outside the immutable catalog.
        if(!catalogIds.containsAll(union))throw new IllegalStateException("Evaluation paths outside current catalog");
        return new EvaluationPaths(catalog.version(),catalog.rules().size(),List.copyOf(union),union.size(),
            new LiveHttpPaths(LiveV5Policy.REVISION,live,true),
            new StoredImportPaths(StoredImportEvaluator.REVISION_V5,stored,true),false);
    }
    // V2 is a separate capability projection; historical v1 clients keep their strict shape and counts.
    static final String EVALUATION_PATHS_V2="evaluation-paths-v2";
    record StoredGeoSamplePaths(String revision,List<String> ruleIds,boolean requiresStoredEvidence,boolean authorizesMetricPass){}
    record EvaluationPathsV2(String contractRevision,String catalogVersionId,int totalRules,List<String> supportedEvaluationPaths,
                             int supportedEvaluationPathCount,LiveHttpPaths liveHttp,StoredImportPaths storedImport,
                             StoredGeoSamplePaths storedGeoSample,boolean fullRuleCompletionAssumed){}
    @GetMapping("/api/v1/catalog/versions/current/evaluation-paths/v2")
    EvaluationPathsV2 evaluationPathsV2() {
        return evaluationPathsV2(store.readCurrent(),LiveV6Policy.SUPPORTED,StoredImportRepository.SUPPORTED_V25.stream().sorted().toList());
    }
    static EvaluationPathsV2 evaluationPathsV2(CatalogSnapshot catalog,List<String> liveRuleIds,List<String> storedRuleIds) {
        var v1=evaluationPaths(catalog,liveRuleIds,storedRuleIds);
        var geo=List.of("M-V1",ElmoGeoModelComparison.RULE);
        if(!catalog.rules().stream().map(r->r.id()).collect(Collectors.toSet()).containsAll(geo))
            throw new IllegalStateException("GEO evaluation paths outside current catalog");
        var union=new TreeSet<String>(v1.supportedEvaluationPaths());union.addAll(geo);
        return new EvaluationPathsV2(EVALUATION_PATHS_V2,v1.catalogVersionId(),v1.totalRules(),List.copyOf(union),union.size(),
            new LiveHttpPaths(LiveV6Policy.REVISION,v1.liveHttp().ruleIds(),true),new StoredImportPaths(StoredImportEvaluator.REVISION_V25,v1.storedImport().ruleIds(),true),new StoredGeoSamplePaths(ElmoGeoModelComparison.CAPABILITY_REVISION,geo,true,false),false);
    }
    @GetMapping("/api/v1/me")
    Map<String,Object> me(Authentication auth) {
        if(mode.staging())return Map.of("username",auth.getName(),"roles",projects.workspaces(auth.getName()).items().stream().map(PlanOnlyModels.Workspace::role).distinct().sorted().toList());
        return Map.of("username",auth.getName(),
                "roles",auth.getAuthorities().stream().map(a->a.getAuthority().replaceFirst("^ROLE_","")).distinct().sorted().toList());
    }
    @GetMapping("/api/v1/csrf")
    Map<String,String> csrf(CsrfToken token) {
        return Map.of("headerName",token.getHeaderName(),"parameterName",token.getParameterName(),"token",token.getToken());
    }
}

