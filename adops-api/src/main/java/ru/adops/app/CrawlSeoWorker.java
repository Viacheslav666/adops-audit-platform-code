package ru.adops.app;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector;

@Component
class CrawlSeoWorker {
    private final CrawlSeoGate gate;private final CrawlSeoImportRepository repo;
    CrawlSeoWorker(CrawlSeoGate gate,CrawlSeoImportRepository repo){this.gate=gate;this.repo=repo;}
    @Scheduled(fixedDelayString="${ADOPS_CRAWLSEO_WORKER_DELAY_MS:1000}")
    public void tick(){gate.workerBinding().ifPresent(this::execute);}
    // Internal only; tests use synthetic connector/local TLS lab, runtime obtains concrete gate binding.
    void execute(CrawlSeoGate.Ready ready){
        var b=ready.binding();var hash=ready.bindingSha256();
        var claim=repo.claim(b,hash).orElse(null);if(claim==null)return;
        try{
            gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);
            var intent=repo.reserveRead(claim,b,hash);
            if(!intent.allowed()||!intent.newlyIssued()||intent.intentId()==null){repo.fail(claim,"INTERNAL_ERROR");return;}
            gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash);
            var connector=gate.controlledStage()?ready.withHook(()->gate.requireBound(claim.workspaceId(),claim.projectId(),claim.importId(),hash)):ready.connector();
            var receipt=connector.importExisting(new CrawlSeoConnector.Request(claim.workspaceId(),claim.projectId(),claim.connectorId(),claim.importId(),claim.crawlId(),500));
            if(!repo.complete(claim,intent.intentId(),b,hash,receipt))repo.fail(claim,"INTERNAL_ERROR");
        }catch(CrawlSeoConnector.Failure denied){repo.fail(claim,denied.reason().name());}
        catch(RuntimeException denied){repo.fail(claim,"INTERNAL_ERROR");}
    }
}
