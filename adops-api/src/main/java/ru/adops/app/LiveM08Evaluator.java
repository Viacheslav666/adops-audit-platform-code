package ru.adops.app;

import ru.adops.domain.http.FixtureHttpEvaluator;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.http.transport.GuardedHttpWalk;
import java.net.URI;
import java.time.Instant;
import java.util.*;

/** Maps a guarded, exact-target, observed HTTP status to the existing deterministic M08 predicate.
 * Raw HTML, headers and Location values are deliberately not persisted. */
final class LiveM08Evaluator {
    static final String EVALUATOR="http-live-m08-v1";
    record Outcome(String verdict,boolean complete,List<String> reasonCodes,boolean observationAccepted){}
    Outcome evaluate(PlanBinding binding,URI target,UUID evidenceId,Instant started,Instant finished,GuardedHttpWalk.Result acquired){
        if(!binding.tenantId().equals(acquired.identity().tenantId())||!binding.projectId().equals(acquired.identity().projectId())||
            !binding.runId().equals(acquired.identity().runId())||!binding.planHash().equals(acquired.identity().planHash())||finished.isBefore(started))
            return noData("HTTP_OBSERVATION_BINDING_MISMATCH");
        if(acquired.hops().isEmpty())return noData(acquired.end().name());
        if(acquired.hops().size()!=1)return noData("UNEXPECTED_MULTIPLE_HTTP_HOPS");
        var hop=acquired.hops().getFirst();if(!target.equals(hop.request()))return noData("HTTP_OBSERVATION_SCOPE_MISMATCH");
        // M08 is an explicit known-missing single URL. A redirect is itself a defect; no need to follow it.
        boolean deliberateStop=acquired.requests()==1&&hop.status()>=300&&hop.status()<400&&List.of(GuardedHttpWalk.End.REDIRECT_LIMIT,GuardedHttpWalk.End.OUT_OF_SCOPE,GuardedHttpWalk.End.REDIRECT_INVALID,GuardedHttpWalk.End.REDIRECT_LOOP).contains(acquired.end());
        Completion completion=(acquired.end()==GuardedHttpWalk.End.COMPLETE||deliberateStop)&&hop.completeBody()?Completion.COMPLETE:
            acquired.end()==GuardedHttpWalk.End.ADMISSION_DENIED?Completion.POLICY_BLOCKED:
            acquired.end()==GuardedHttpWalk.End.BODY_LIMIT||acquired.end()==GuardedHttpWalk.End.DEADLINE?Completion.LIMIT_REACHED:Completion.TRANSPORT_ERROR;
        var probe=new Probe("missing-url",ProbeKind.MISSING,target,null);
        var plan=new Plan(Rule.M_08,"live-config-frozen","live-m08-v1",FixtureHttpEvaluator.REVISION,started,finished,true,false,false,null,List.of(probe),binding,true,List.of());
        // Status-only response artifact explicitly normalized, not a purported raw body or header hash.
        var evidence=new EvidenceBinding(binding,"HTTP",evidenceId.toString());
        var observation=new HttpObservation(probe.id(),target,finished,evidenceId.toString(),completion,
            List.of(new Hop(target,hop.status(),List.of(),true)),null,evidence);
        var result=new FixtureHttpEvaluator().evaluate(plan,List.of(observation));
        var reasons=new LinkedHashSet<>(result.reasonCodes());result.probes().forEach(p->reasons.addAll(p.reasonCodes()));
        if(acquired.end()!=GuardedHttpWalk.End.COMPLETE)reasons.add(acquired.end().name());
        return new Outcome(result.verdict().name(),result.complete(),List.copyOf(reasons),true);
    }
    private static Outcome noData(String reason){return new Outcome("NO_DATA",false,List.of(reason),false);}
}
