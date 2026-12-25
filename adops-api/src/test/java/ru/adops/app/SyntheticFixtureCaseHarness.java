package ru.adops.app;

import java.nio.charset.StandardCharsets;
import java.util.*;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import static ru.adops.app.PlanOnlyModels.Fixture;

/**
 * Test-source-only, no Spring bean or public route. Reconstructs ONLY the pinned bundled
 * synthetic case for an active FIXTURE_ONLY claim; never accepts arbitrary artifact bytes.
 * This is not a transport, is never injected into the normal worker, and cannot activate LIVE.
 */
final class SyntheticFixtureCaseHarness {
    private final FixtureRegistry registry;
    private final FixtureResultRepository results;
    private final EvidenceRepository evidence;
    SyntheticFixtureCaseHarness(FixtureRegistry registry,FixtureResultRepository results,EvidenceRepository evidence){
        this.registry=registry;this.results=results;this.evidence=evidence;
    }
    record BoundCase(PlanOnlyQueue.Claim claim,FixtureResultRepository.Context context,
                     EvidenceRepository.Stored metadata,FixtureEvaluator.Evaluation evaluation,byte[] canonicalCase){
        BoundCase{canonicalCase=canonicalCase.clone();}
        @Override public byte[] canonicalCase(){return canonicalCase.clone();}
    }
    BoundCase bind(PlanOnlyQueue.Claim claim){
        var context=results.describe(claim);
        if(!context.executionMode().equals(PlanOnlyService.FIXTURE_MODE)||!registry.enabled(context.workspaceId())||
            !registry.matches(new Fixture(context.fixtureId(),context.fixtureRevision(),context.fixtureSha256(),context.fixtureLabel())))
            throw new IllegalStateException("Pinned synthetic fixture claim required");
        var data=registry.caseData(context.ruleId());
        if(data==null)throw new IllegalArgumentException("Unsupported synthetic fixture rule");
        var namespace=context.workspaceId()+":"+context.jobId()+":"+context.attempt()+":"+context.fixtureSha256();
        UUID probeId=uuid(namespace+":rule-input"),evidenceId=uuid(namespace+":evidence");
        var binding=new PlanBinding(context.workspaceId().toString(),context.projectId().toString(),context.runId().toString(),context.planHash());
        byte[] bytes=registry.artifact(data);String digest=FixtureRegistry.sha(bytes);
        var evaluation=new FixtureEvaluator(registry).evaluate(context.ruleId(),binding,evidenceId,data);
        String scopeHash=hash(context.planHash()+":"+context.fixtureSha256()+":"+context.ruleId());
        String argsHash=hash(context.fixtureSha256()+":"+context.ruleId());
        var draft=new EvidenceRepository.Draft(probeId,evidenceId,context.ruleId().equals("M-10")?EvidenceRepository.Source.FIXTURE_TLS:EvidenceRepository.Source.FIXTURE_HTTP,
            registry.observed(),registry.observed(),scopeHash,argsHash,digest,FixtureRegistry.NORMALIZER_REVISION,digest,EvidenceRepository.ArtifactType.JSON,bytes.length);
        var stored=evidence.append(claim,draft);
        var b=stored.binding();
        if(!draft.equals(stored.draft())||!b.workspaceId().equals(context.workspaceId())||
           !b.projectId().equals(context.projectId())||!b.runId().equals(context.runId())||
           !b.jobId().equals(context.jobId())||b.attempt()!=context.attempt()||
           !b.planId().equals(context.planId())||!b.configId().equals(context.configId())||
           !b.catalogVersion().equals(context.catalogVersion())||!b.planHash().equals(context.planHash())||
           !b.ruleId().equals(context.ruleId()))throw new IllegalStateException("Fixture artifact binding mismatch");
        return new BoundCase(claim,context,stored,evaluation,bytes);
    }
    boolean finish(BoundCase c){
        var r=c.evaluation();
        return results.finish(c.claim(),new FixtureResultRepository.Outcome("COMPLETED",r.verdict().name(),r.complete(),
            r.reasons().isEmpty()?List.of("FIXTURE_NO_DATA"):r.reasons(),r.missingSources(),List.of(c.metadata().draft().evidenceId())));
    }
    private static UUID uuid(String s){return UUID.nameUUIDFromBytes(s.getBytes(StandardCharsets.UTF_8));}
    private static String hash(String s){return FixtureRegistry.sha(s.getBytes(StandardCharsets.UTF_8));}
}
