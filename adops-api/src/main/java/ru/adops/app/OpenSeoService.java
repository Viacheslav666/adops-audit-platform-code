package ru.adops.app;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.adops.app.connector.openseo.OpenSeoConnector;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.util.*;
import static ru.adops.app.OpenSeoModels.*;

@Service
class OpenSeoService {
    private final OwnershipAccess access;private final OpenSeoGate gate;private final OpenSeoImportRepository repo;
    private final TransactionTemplate readTx;private final JdbcTemplate db;
    OpenSeoService(OwnershipAccess access,OpenSeoGate gate,OpenSeoImportRepository repo,PlatformTransactionManager tx,JdbcTemplate db){
        this.access=access;this.gate=gate;this.repo=repo;this.db=db;readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private record ProjectConfig(UUID id,String domain){}
    private ProjectConfig config(UUID ws,UUID p,String actor,boolean owner){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("OpenSeo requires short transactions");
        return readTx.execute(t->{access.authorize(ws,p,actor,owner);
            var configs=db.query("SELECT c.id,c.payload->>'siteUrl' FROM s1_project p JOIN s1_config c ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id WHERE p.workspace_id=? AND p.id=?",
                (r,n)->{String d=null;try{d=ScopeValidator.canonicalClaimHost(URI.create(r.getString(2)).getHost());}catch(RuntimeException ignored){}return new ProjectConfig(r.getObject(1,UUID.class),d);},ws,p);
            return configs.isEmpty()?new ProjectConfig(null,null):configs.getFirst();
        });
    }
    Connection connection(UUID ws,UUID p,String actor){
        var config=config(ws,p,actor,false);var ready=gate.maskedBinding(ws,p).orElse(null);var b=ready==null?null:ready.binding();var blockers=new ArrayList<>(gate.blockers(ws,p,actor));
        if(b!=null&&!b.expectedDomain().equals(config.domain()))blockers.add("OPENSEO_CONFIG_DOMAIN_MISMATCH");
        return new Connection(blockers.isEmpty(),b==null?null:b.connectorId(),OpenSeoConnector.VERSION,b==null?null:b.providerProjectId(),b==null?null:b.expectedDomain(),config.id(),ready==null?null:ready.bindingSha256(),List.copyOf(blockers));
    }
    Import create(UUID ws,UUID p,String actor,String key,Create body){
        var config=config(ws,p,actor,true);
        if(body==null||body.connectorId()==null||!Boolean.TRUE.equals(body.confirmReadExisting())||body.providerAuditId()==null||!body.providerAuditId().matches("[A-Za-z0-9_-]{1,128}")||body.providerAuditId().equalsIgnoreCase("latest")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}")||body.configVersionId()==null||
                !id(body.providerProjectId())||body.expectedDomain()==null||body.expectedDomain().length()>239||body.bindingRevision()==null||!body.bindingRevision().matches("[a-f0-9]{64}"))
            throw PlanOnlyProblem.bad("INVALID_IMPORT_REQUEST","Confirm reading an exact existing provider run and connection revision");
        try{if(!ScopeValidator.canonicalClaimHost(body.expectedDomain()).equals(body.expectedDomain()))throw new IllegalArgumentException();}catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_IMPORT_REQUEST","Invalid expected provider domain");}
        var old=repo.replay(ws,p,actor,body.connectorId(),body.providerAuditId(),key,body.configVersionId(),body.providerProjectId(),body.expectedDomain(),body.bindingRevision());
        if(old.isPresent())return get(ws,p,old.get().id(),actor);
        gate.requireActor(ws,p,actor);
        var ready=gate.ready(ws,p).orElseThrow(()->new PlanOnlyProblem(HttpStatus.SERVICE_UNAVAILABLE,"OPENSEO_UNAVAILABLE","OpenSeo connection unavailable"));
        var b=ready.binding();
        if(!b.connectorId().equals(body.connectorId())||!b.expectedDomain().equals(config.domain())||!Objects.equals(config.id(),body.configVersionId())||
                !b.expectedDomain().equals(body.expectedDomain())||!b.providerProjectId().equals(body.providerProjectId())||!ready.bindingSha256().equals(body.bindingRevision()))
            throw PlanOnlyProblem.conflict("IMPORT_PREVIEW_STALE","Refresh and review the current OpenSeo connection");
        var run=repo.create(b,ready.bindingSha256(),actor,body.providerAuditId(),key,body.configVersionId(),body.providerProjectId(),body.expectedDomain(),body.bindingRevision());
        return get(ws,p,run.id(),actor);
    }
    private static boolean id(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,128}");}
    ScopeModels.Items<Import> list(UUID ws,UUID p,String actor){
        var history=repo.listWithTotal(ws,p,actor);return new ScopeModels.Items<>(history.items().stream().map(OpenSeoService::view).toList(),history.total());
    }
    Import get(UUID ws,UUID p,UUID id,String actor){return view(repo.get(ws,p,id,actor).orElseThrow(PlanOnlyProblem::missing));}
    Import cancel(UUID ws,UUID p,UUID id,String actor){repo.cancel(ws,p,id,actor);return get(ws,p,id,actor);}
    private static Import view(OpenSeoImportRepository.Snapshot snapshot){
        var r=snapshot.run();var s=snapshot.result();
        var raw=s==null?null:s.receipt();
        Receipt receipt=raw==null?null:new Receipt(raw.metadata(),raw.auditCoverage(),raw.crawlStopTypes(),raw.pagesCoverage(),raw.pages(),raw.issuesCoverage(),raw.summary(),raw.issues(),raw.sources(),raw.revision());
        return new Import(r.id(),r.projectId(),r.connectorId(),r.configVersionId(),r.providerProjectId(),r.expectedDomain(),r.providerAuditId(),r.sourceVersion(),r.bindingSha256(),r.status(),r.createdAt(),r.startedAt(),r.finishedAt(),r.reason(),false,receipt);
    }
}
