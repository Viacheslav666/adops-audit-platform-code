package ru.adops.app;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.*;
import ru.adops.app.connector.canonry.CanonryGraphConnector;
import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import java.time.*;
import java.security.GeneralSecurityException;
import java.nio.charset.StandardCharsets;

@Component
class CanonryGraphWorker {
    private static final Logger log=LoggerFactory.getLogger(CanonryGraphWorker.class);
    private final CanonryGraphGate gate;private final CanonryGraphImportRepository repo;
    CanonryGraphWorker(CanonryGraphGate gate,CanonryGraphImportRepository repo){this.gate=gate;this.repo=repo;}
    @Scheduled(fixedDelayString="${ADOPS_CANONRY_GRAPH_WORKER_DELAY_MS:1000}")
    public void tick(){
        try{gate.workerBinding().ifPresent(ready->{var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElse(null);
            if(claim!=null)try(var transport=ready.newTransport(claim.providerRunId(),()->requireCurrent(claim,ready))){execute(claim,ready,transport);}
            catch(GeneralSecurityException|RuntimeException unavailable){repo.fail(claim,"SOURCE_UNAVAILABLE");}
        });}catch(RuntimeException unavailable){log.warn("Canonry queue unavailable ({})",unavailable.getClass().getSimpleName());}
    }
    private void requireCurrent(CanonryGraphImportRepository.Claim claim,CanonryGraphGate.Ready ready){
        if(!repo.current(claim,ready.binding(),ready.bindingSha256()))throw new Failure(Reason.SOURCE_UNAVAILABLE);
        gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),ready.bindingSha256());
    }
    /** Internal local-lab seam; production tick always constructs a concrete single-import pinned transport. */
    void execute(CanonryGraphImportRepository.Claim claim,CanonryGraphGate.Ready ready,ReadOnlyTransport delegate){
        var b=ready.binding();var hash=ready.bindingSha256();
        ReadOnlyTransport durable=request->{
            long start=System.nanoTime();requireCurrent(claim,ready);var intent=repo.reserveRead(claim,b,hash,request);
            String expected=FixtureRegistry.sha(request.uri().toASCIIString().getBytes(StandardCharsets.UTF_8));
            if(!intent.allowed()||!intent.newlyIssued()||intent.intentId()==null||!expected.equals(intent.requestSha256()))throw new Failure(Reason.SOURCE_UNAVAILABLE);
            boolean settled=false;
            try{
                requireCurrent(claim,ready);
                long remain=request.timeout().toNanos()-(System.nanoTime()-start);
                if(remain<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
                // Admission/DB elapsed time consumes the same caller deadline, never enlarges network budget.
                Get bounded=new Get(request.workspaceId(),request.projectId(),request.connectorId(),request.uri(),request.credentialRef(),request.endpoint(),Duration.ofNanos(remain),request.maxBytes());
                var reply=delegate.get(bounded);
                if(reply==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);
                Instant observed=reply.fetchedAt(); // exact microsecond transport stamp also carried by SourceEvidence.
                byte[] body=reply.body();if(body.length>request.maxBytes())throw new Failure(Reason.BODY_LIMIT);
                if(reply.status()==200&&body.length>0){
                    settled=repo.completeRead(claim,intent.intentId(),b,hash,"COMPLETE",FixtureRegistry.sha(body),body.length,observed);
                }else {
                    // Unsafe/non-success receipt does not become source evidence; charge full admitted cap conservatively.
                    settled=repo.completeRead(claim,intent.intentId(),b,hash,"UNAVAILABLE",null,0,null);
                }
                if(!settled)throw new Failure(Reason.SOURCE_UNAVAILABLE);
                return reply;
            }catch(RuntimeException unavailable){
                if(!settled)repo.completeRead(claim,intent.intentId(),b,hash,"UNKNOWN",null,0,null);
                if(unavailable instanceof Failure f)throw f;
                throw new Failure(Reason.SOURCE_UNAVAILABLE);
            }
        };
        try{
            var connector=new CanonryGraphConnector(b,durable,Clock.systemUTC());
            var receipt=connector.importExisting(new Request(claim.workspaceId(),claim.projectId(),claim.connectorId(),claim.importId(),claim.providerRunId()));
            if(!repo.finish(claim,b,hash,receipt))repo.fail(claim,"INTERNAL_ERROR");
        }catch(Failure denied){repo.fail(claim,denied.reason().name());}
        catch(RuntimeException denied){repo.fail(claim,"INTERNAL_ERROR");}
    }
}
