package ru.adops.app;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.*;
import ru.adops.app.connector.openseo.OpenSeoConnector;
import ru.adops.app.connector.openseo.OpenSeoConnector.*;
import java.time.*;
import java.security.GeneralSecurityException;
import java.nio.charset.StandardCharsets;

@Component
class OpenSeoWorker {
    private static final Logger log=LoggerFactory.getLogger(OpenSeoWorker.class);
    private final OpenSeoGate gate;private final OpenSeoImportRepository repo;
    OpenSeoWorker(OpenSeoGate gate,OpenSeoImportRepository repo){this.gate=gate;this.repo=repo;}
    @Scheduled(fixedDelayString="${ADOPS_OPENSEO_WORKER_DELAY_MS:1000}")
    public void tick(){
        try{gate.workerBinding().ifPresent(ready->{var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElse(null);
            if(claim!=null)try{execute(claim,ready,ready.newTransport(claim.providerAuditId(),()->gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),ready.bindingSha256())));}
            catch(GeneralSecurityException|RuntimeException unavailable){repo.fail(claim,"SOURCE_UNAVAILABLE");}
        });}catch(RuntimeException unavailable){log.warn("OpenSeo queue unavailable ({})",unavailable.getClass().getSimpleName());}
    }
    /** Internal local-lab seam; production tick always constructs a concrete single-import pinned transport. */
    void execute(OpenSeoImportRepository.Claim claim,OpenSeoGate.Ready ready,ReadOnlyMcpTransport delegate){
        var b=ready.binding();var hash=ready.bindingSha256();
        ReadOnlyMcpTransport durable=request->{
            long start=System.nanoTime();gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);var intent=repo.reserveRead(claim,b,hash,request);
            String expected=FixtureRegistry.sha(request.requestBytes());
            if(!intent.allowed()||!intent.newlyIssued()||intent.intentId()==null||!expected.equals(intent.requestSha256()))throw new Failure(Reason.SOURCE_UNAVAILABLE);
            boolean settled=false;
            try{
                long remain=request.timeout().toNanos()-(System.nanoTime()-start);
                if(remain<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
                // Admission/DB elapsed time consumes the same caller deadline, never enlarges network budget.
                Call bounded=new Call(request.workspaceId(),request.projectId(),request.connectorId(),request.endpoint(),request.credentialRef(),request.phase(),request.tool(),request.providerProjectId(),request.providerAuditId(),request.ordinal(),request.page(),request.limit(),Duration.ofNanos(remain),request.maxBytes(),request.requestBytes());
                gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);
                var reply=delegate.call(bounded);
                Instant observed=reply==null?null:reply.fetchedAt(); // immediately after physical transport returns, before persistence and parser.
                if(reply==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);
                byte[] body=reply.rawJsonRpc();if(body.length>request.maxBytes())throw new Failure(Reason.BODY_LIMIT);
                if(reply.httpStatus()==200&&body.length>0){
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
            var connector=new OpenSeoConnector(b,durable,Clock.systemUTC());
            var receipt=connector.importCompletedExisting(new Request(claim.workspaceId(),claim.projectId(),claim.connectorId(),claim.importId(),claim.providerAuditId()));
            if(!repo.finish(claim,b,hash,receipt))repo.fail(claim,"INTERNAL_ERROR");
        }catch(Failure denied){repo.fail(claim,denied.reason().name());}
        catch(RuntimeException denied){repo.fail(claim,"INTERNAL_ERROR");}
        finally{if(delegate instanceof ru.adops.app.connector.openseo.OpenSeoPinnedTransport concrete)concrete.close();}
    }
}
