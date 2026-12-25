package ru.adops.app;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.*;
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.app.connector.elmo.ElmoConnector.*;
import java.time.*;
import java.security.GeneralSecurityException;
import java.nio.charset.StandardCharsets;

@Component
class ElmoWorker {
    private static final Logger log=LoggerFactory.getLogger(ElmoWorker.class);
    private final ElmoGate gate;private final ElmoImportRepository repo;
    ElmoWorker(ElmoGate gate,ElmoImportRepository repo){this.gate=gate;this.repo=repo;}
    @Scheduled(fixedDelayString="${ADOPS_ELMO_WORKER_DELAY_MS:1000}")
    public void tick(){
        try{gate.workerBinding().ifPresent(ready->{var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElse(null);
            if(claim!=null)try{execute(claim,ready,ready.newTransport(claim.importId(),claim.providerRunId(),()->gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),ready.bindingSha256())));}
            catch(GeneralSecurityException|RuntimeException unavailable){repo.fail(claim,"SOURCE_UNAVAILABLE");}
        });}catch(RuntimeException unavailable){log.warn("Elmo queue unavailable ({})",unavailable.getClass().getSimpleName());}
    }
    /** Internal local-lab seam; production tick always constructs a concrete single-import pinned transport. */
    void execute(ElmoImportRepository.Claim claim,ElmoGate.Ready ready,ReadOnlyTransport delegate){
        var b=ready.binding();var hash=ready.bindingSha256();
        ReadOnlyTransport durable=request->{
            long start=System.nanoTime();gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);var intent=repo.reserveRead(claim,b,hash,request);
            String expected=ElmoConnector.requestSha256(request.uri());
            if(!intent.allowed()||!intent.newlyIssued()||intent.intentId()==null||!expected.equals(intent.requestSha256()))throw new Failure(Reason.SOURCE_UNAVAILABLE);
            boolean settled=false;
            try{
                long remain=request.timeout().toNanos()-(System.nanoTime()-start);
                if(remain<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
                // Admission/DB elapsed time consumes the same caller deadline, never enlarges network budget.
                Get bounded=new Get(request.workspaceId(),request.projectId(),request.connectorId(),request.uri(),request.credentialRef(),request.endpoint(),Duration.ofNanos(remain),request.maxBytes());
                gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);
                var reply=delegate.get(bounded);
                Instant observed=reply==null?null:reply.fetchedAt(); // immediately after physical transport returns, before persistence and parser.
                if(reply==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);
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
            var connector=new ElmoConnector(b,durable,Clock.systemUTC());
            var receipt=connector.importExisting(new Request(claim.workspaceId(),claim.projectId(),claim.connectorId(),claim.importId(),claim.providerRunId()));
            if(!repo.finish(claim,b,hash,receipt))repo.fail(claim,"INTERNAL_ERROR");
        }catch(Failure denied){repo.fail(claim,denied.reason().name());}
        catch(RuntimeException denied){repo.fail(claim,"INTERNAL_ERROR");}
        finally{if(delegate instanceof ru.adops.app.connector.elmo.ElmoPinnedTransport concrete)concrete.close();}
    }
}
