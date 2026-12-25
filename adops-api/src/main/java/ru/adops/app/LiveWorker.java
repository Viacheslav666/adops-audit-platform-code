package ru.adops.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.adops.domain.http.transport.*;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Controlled M08 pilot: one exact GET, no redirects, no retry after committed intent. */
@Component
final class LiveWorker {
    private static final Logger log=LoggerFactory.getLogger(LiveWorker.class);
    private final LivePilotGate gate;private final ScopeSetupGate setup;private final LiveRunRepository runs;
    private final LiveAdmissionRepository admission;private final LiveEvidenceResultRepository results;
    private final String username;private final String role;
    LiveWorker(LivePilotGate gate,ScopeSetupGate setup,LiveRunRepository runs,LiveAdmissionRepository admission,LiveEvidenceResultRepository results,
        @Value("${ADOPS_DEV_USERNAME:}") String username,@Value("${ADOPS_DEV_ROLE:OWNER}") String role){
        this.gate=gate;this.setup=setup;this.runs=runs;this.admission=admission;this.results=results;this.username=username;this.role=role;
    }
    private final java.util.concurrent.atomic.AtomicInteger pilotCursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_WORKER_DELAY_MS:200}")
    public void tick(){
        if(gate.controlledStage()){
            var pairs=gate.liveProjects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(pilotCursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{runs.claim(ws,p).ifPresent(c->{
                java.util.function.BooleanSupplier available=()->gate.boundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Pilot authorization denied");gate.requireBound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging live pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }

        if(username.isBlank()||!role.equals("OWNER"))return;
        UUID ws=PlanOnlyService.workspaceFor(username);
        if(!gate.liveAvailable(ws)||!setup.enabled(ws))return;
        try{runs.claim(ws).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),()->gate.liveAvailable(ws)&&setup.enabled(ws)));}
        catch(RuntimeException e){log.warn("Live pilot queue unavailable ({})",e.getClass().getSimpleName());}
    }
    /** Package-private test seam: only production tick supplies concrete configured adapters.
     * Test harness may supply in-memory fake resolver/connector to exercise durable intent flow;
     * no controller, config flag or user input can select those adapters. */
    void process(LiveRunRepository.Claim claim,Resolver resolver,PinnedConnector connector,java.util.function.BooleanSupplier available){
        if(!"M-08".equals(claim.ruleId())){results.finish(claim,null,null,"UNSUPPORTED_LIVE_CLAIM");return;}
        URI target=ApprovedTargets.canonical(URI.create(claim.targetUrl()));
        var identity=new ApprovedTargets.PlanIdentity(claim.workspaceId().toString(),claim.projectId().toString(),claim.runId().toString(),claim.previewSha256());
        var binding=new PlanBinding(identity.tenantId(),identity.projectId(),identity.runId(),identity.planHash());
        var approved=new ApprovedTargets(identity,Set.of(target),new ApprovedTargets.Limits(1,0,64,1_048_576,32_768,64,10_000,10_000,10_000,30_000));
        var state=new IntentState();
        String keyPrefix=claim.jobId()+":"+claim.attempt();
        // One DNS phase reserves exactly two physical wire queries before the first A/AAAA.
        AdmissionGate durable=(id,uri,phase,remaining)->{
            if(!available.getAsBoolean()||remaining<=0||!identity.equals(id)||!target.equals(uri))return false;
            if(phase==Phase.DIAL&&(state.dns==null||!state.dnsCompleted))return false;
            var decision=admission.reserve(claim,phase.name(),target.toString(),keyPrefix+":"+phase.name(),phase==Phase.DIAL?state.dns:null,phase==Phase.DIAL?1_048_576:0);
            if(!decision.allowed()||!decision.newlyIssued()||decision.intentId()==null)return false;
            if(phase==Phase.DNS)state.dns=decision.intentId();else state.dial=decision.intentId();
            return true;
        };
        Resolver fencedDns=(name,timeout,cap)->{
            if(state.dns==null||!available.getAsBoolean())throw new Unavailable();
            try{
                var addresses=resolver.resolveAll(name,timeout,cap);
                // Successful controlled address lookup completes A+AAAA. Failure actual counts unknown; reservation never refunded.
                String addressDigest=digestStrings(addresses.stream().map(a->HexFormat.of().formatHex(a.bytes())).toList());
                state.dnsCompleted=admission.complete(claim,state.dns,"COMPLETE",2,0,addressDigest);
                if(!state.dnsCompleted)throw new Unavailable();return addresses;
            }catch(Unavailable e){
                if(!state.dnsCompleted)admission.complete(claim,state.dns,"UNAVAILABLE",0,0,null);
                throw e;
            }
        };
        PinnedConnector fencedHttp=request->{
            if(state.dial==null||!state.dnsCompleted||!available.getAsBoolean())throw new Unavailable();
            try{
                Exchange ex=connector.get(request);
                state.observedAt=Instant.now(); // receipt observed before durable completion timestamp
                String bodyDigest=FixtureRegistry.sha(ex.body());
                state.dialCompleted=admission.complete(claim,state.dial,"COMPLETE",0,ex.bodySize(),bodyDigest);
                if(!state.dialCompleted)throw new Unavailable();return ex;
            }catch(Unavailable e){
                if(!state.dialCompleted)admission.complete(claim,state.dial,"UNAVAILABLE",0,0,null);
                throw e;
            }
        };
        Instant started=Instant.now();var acquired=new GuardedHttpWalk(fencedDns,fencedHttp,durable).get(approved,target);Instant observed=state.observedAt!=null?state.observedAt:Instant.now();
        UUID evidenceId=UUID.nameUUIDFromBytes((keyPrefix+":http-status").getBytes(StandardCharsets.UTF_8));
        var evaluated=new LiveM08Evaluator().evaluate(binding,target,evidenceId,started,observed,acquired);
        if(!evaluated.observationAccepted()||!state.dialCompleted||acquired.hops().size()!=1){
            results.finish(claim,state.dial,null,evaluated.reasonCodes().getFirst());return;
        }
        Hop hop=acquired.hops().getFirst();String bodyDigest=FixtureRegistry.sha(hop.body());
        results.finish(claim,state.dial,new LiveEvidenceResultRepository.Observation(hop.status(),hop.completeBody(),hop.tlsVerified(),hop.body().length,bodyDigest,observed),null);
    }
    private static String digestStrings(List<String> strings){return FixtureRegistry.sha(String.join("\n",strings).getBytes(StandardCharsets.UTF_8));}
    private static final class IntentState {UUID dns,dial;boolean dnsCompleted,dialCompleted;Instant observedAt;}
}
