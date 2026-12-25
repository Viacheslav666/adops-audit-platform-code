package ru.adops.app;

import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import static ru.adops.app.PlanOnlyModels.Fixture;
import static ru.adops.app.FixtureResultRepository.Outcome;

/** Internal offline worker; no acquisition classes, clients or external URLs invoked. */
@Component
final class FixtureWorker {
    private final FixtureRegistry registry;
    private final FixtureResultRepository results;
    private final EvidenceRepository evidence;
    private final PlanOnlyQueue queue;
    FixtureWorker(FixtureRegistry registry,FixtureResultRepository results,EvidenceRepository evidence,PlanOnlyQueue queue){
        this.registry=registry;this.results=results;this.evidence=evidence;this.queue=queue;
    }
    void process(PlanOnlyQueue.Claim claim){
        FixtureResultRepository.Context context;
        try{context=results.describe(claim);}catch(FixtureResultRepository.FenceRejected ignored){return;}
        if(context.executionMode().equals(PlanOnlyService.MODE)){queue.skipUnsupported(claim);return;}
        if(!context.executionMode().equals(PlanOnlyService.FIXTURE_MODE))throw new IllegalStateException("Unknown execution mode");
        if(!registry.enabled(claim.workspaceId())||!registry.matches(new Fixture(context.fixtureId(),context.fixtureRevision(),context.fixtureSha256(),context.fixtureLabel()))){
            results.finish(claim,error("FIXTURE_DISABLED_OR_CHANGED"));return;
        }
        var c=registry.caseData(context.ruleId());
        if(c==null){
            results.finish(claim,new Outcome("SKIPPED","NO_DATA",false,List.of("FIXTURE_RULE_UNSUPPORTED"),List.of(),List.of()));
            return;
        }
        String idNamespace=context.workspaceId()+":"+context.jobId()+":"+context.attempt()+":"+context.fixtureSha256();
        UUID probeId=UUID.nameUUIDFromBytes((idNamespace+":rule-input").getBytes(StandardCharsets.UTF_8));
        UUID evidenceId=UUID.nameUUIDFromBytes((idNamespace+":evidence").getBytes(StandardCharsets.UTF_8));
        var b=new PlanBinding(context.workspaceId().toString(),context.projectId().toString(),context.runId().toString(),context.planHash());
        FixtureEvaluator.Evaluation evaluation;
        byte[] bytes;
        try{
            bytes=registry.artifact(c);
            evaluation=new FixtureEvaluator(registry).evaluate(context.ruleId(),b,evidenceId,c);
        }catch(IllegalArgumentException|IllegalStateException ex){
            results.finish(claim,error("FIXTURE_INPUT_INVALID"));return;
        }
        // Persist pinned resource rule input as aggregate artifact metadata (not a fabricated measurement).
        // The entire immutable case is reproducible from fixture ID, revision, digest and rule ID.
        String artifactHash=FixtureRegistry.sha(bytes);
        String scopeHash=FixtureRegistry.sha((context.planHash()+":"+context.fixtureSha256()+":"+context.ruleId()).getBytes(StandardCharsets.UTF_8));
        String argsHash=FixtureRegistry.sha((context.fixtureSha256()+":"+context.ruleId()).getBytes(StandardCharsets.UTF_8));
        var draft=new EvidenceRepository.Draft(probeId,evidenceId,context.ruleId().equals("M-10")?EvidenceRepository.Source.FIXTURE_TLS:EvidenceRepository.Source.FIXTURE_HTTP,
            registry.observed(),registry.observed(),scopeHash,argsHash,artifactHash,FixtureRegistry.NORMALIZER_REVISION,artifactHash,EvidenceRepository.ArtifactType.JSON,bytes.length);
        try{
            evidence.append(claim,draft);
        }catch(EvidenceRepository.FenceRejected ignored){return;}
        // Any DB error propagates, so reclaim is fenced and never fabricates a terminal result.
        var reasons=evaluation.reasons().isEmpty()?List.of("FIXTURE_NO_DATA"):evaluation.reasons();
        results.finish(claim,new Outcome("COMPLETED",evaluation.verdict().name(),evaluation.complete(),reasons,evaluation.missingSources(),List.of(evidenceId)));
    }
    private static Outcome error(String detail){return new Outcome("ERROR","NO_DATA",false,List.of("FIXTURE_EVALUATION_ERROR",detail),List.of(),List.of());}
}
