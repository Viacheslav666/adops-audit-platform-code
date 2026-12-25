package ru.adops.app;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.adops.app.connector.canonry.CanonryGraphConnector;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.StreamReadConstraints;
import jakarta.servlet.http.HttpServletRequest;
import static ru.adops.app.CanonryGraphModels.*;

@Service
class CanonryGraphService {
    private final OwnershipAccess access;private final CanonryGraphGate gate;private final CanonryGraphImportRepository repo;
    private final TransactionTemplate readTx;private final JdbcTemplate db;
    CanonryGraphService(OwnershipAccess access,CanonryGraphGate gate,CanonryGraphImportRepository repo,PlatformTransactionManager tx,JdbcTemplate db){
        this.access=access;this.gate=gate;this.repo=repo;this.db=db;readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private record ProjectConfig(UUID id,String domain){}
    private ProjectConfig config(UUID ws,UUID p,String actor,boolean owner){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Canonry requires short transactions");
        return readTx.execute(t->{access.authorize(ws,p,actor,owner);
            var configs=db.query("SELECT c.id,c.payload->>'siteUrl' FROM s1_project p JOIN s1_config c ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id WHERE p.workspace_id=? AND p.id=?",
                (r,n)->{String d=null;try{d=ScopeValidator.canonicalClaimHost(URI.create(r.getString(2)).getHost());}catch(RuntimeException ignored){}return new ProjectConfig(r.getObject(1,UUID.class),d);},ws,p);
            return configs.isEmpty()?new ProjectConfig(null,null):configs.getFirst();
        });
    }
    Connection connection(UUID ws,UUID p,String actor){
        var config=config(ws,p,actor,false);var ready=gate.maskedBinding(ws,p).orElse(null);var b=ready==null?null:ready.binding();var blockers=new ArrayList<>(gate.blockers(ws,p,actor));
        if(b!=null&&!b.expectedDomain().equals(config.domain()))blockers.add("CANONRY_GRAPH_CONFIG_DOMAIN_MISMATCH");
        if(b!=null&&!b.configVersionId().equals(config.id()))blockers.add("CANONRY_GRAPH_CONFIG_VERSION_MISMATCH");
        return new Connection(blockers.isEmpty(),b==null?null:b.connectorId(),CanonryGraphConnector.VERSION,b==null?null:b.providerProjectId(),b==null?null:b.providerProjectName(),b==null?null:b.expectedDomain(),b==null?null:b.providerSiteKey(),config.id(),ready==null?null:ready.bindingSha256(),List.copyOf(blockers));
    }
    Import create(UUID ws,UUID p,String actor,String key,HttpServletRequest request){
        var config=config(ws,p,actor,true);
        return create(ws,p,actor,key,config,read(request));
    }
    private Import create(UUID ws,UUID p,String actor,String key,ProjectConfig config,JsonNode raw){
        Create body=parse(raw);
        if(!body.confirmReadExisting()||body.providerRunId().equalsIgnoreCase("latest")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}")||
            !id(body.providerRunId())||!id(body.providerProjectId())||!id(body.providerProjectName())||!body.bindingRevision().matches("[a-f0-9]{64}"))throw invalid();
        try{
            if(!ScopeValidator.canonicalClaimHost(body.expectedDomain()).equals(body.expectedDomain())||!ScopeValidator.canonicalClaimHost(body.providerSiteKey()).equals(body.providerSiteKey())||
                !(body.expectedDomain().startsWith("www.")?body.expectedDomain().substring(4):body.expectedDomain()).equals(body.providerSiteKey()))throw new IllegalArgumentException();
        }catch(RuntimeException malformed){throw invalid();}
        var old=repo.replay(ws,p,actor,body.connectorId(),body.providerRunId(),key,body.configVersionId(),body.providerProjectId(),body.providerProjectName(),body.expectedDomain(),body.providerSiteKey(),body.bindingRevision());
        if(old.isPresent())return get(ws,p,old.get().id(),actor);
        gate.requireActor(ws,p,actor);
        var ready=gate.ready(ws,p).orElseThrow(()->new PlanOnlyProblem(HttpStatus.SERVICE_UNAVAILABLE,"CANONRY_GRAPH_UNAVAILABLE","Canonry graph connection unavailable"));
        var b=ready.binding();
        if(!b.connectorId().equals(body.connectorId())||!b.expectedDomain().equals(config.domain())||!Objects.equals(config.id(),body.configVersionId())||
            !b.configVersionId().equals(config.id())||!b.expectedDomain().equals(body.expectedDomain())||!b.providerProjectId().equals(body.providerProjectId())||
            !b.providerProjectName().equals(body.providerProjectName())||!b.providerSiteKey().equals(body.providerSiteKey())||!ready.bindingSha256().equals(body.bindingRevision()))
            throw PlanOnlyProblem.conflict("IMPORT_PREVIEW_STALE","Refresh and review the current Canonry graph connection");
        var run=repo.create(b,ready.bindingSha256(),actor,body.providerRunId(),key,body.configVersionId(),body.providerProjectId(),body.providerProjectName(),body.expectedDomain(),body.providerSiteKey(),body.bindingRevision());
        return get(ws,p,run.id(),actor);
    }
    private static final int REQUEST_LIMIT=4096;
    private static final ObjectMapper REQUEST_JSON=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(1024).maxDocumentLength(REQUEST_LIMIT).maxNumberLength(32).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static JsonNode read(HttpServletRequest request){
        String contentType=request.getContentType();
        if(contentType==null||!contentType.matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?"))throw invalid();
        if(request.getContentLengthLong()>REQUEST_LIMIT)throw tooLarge();
        byte[] raw=null;
        try{
            raw=request.getInputStream().readNBytes(REQUEST_LIMIT+1);if(raw.length>REQUEST_LIMIT)throw tooLarge();
            return REQUEST_JSON.readTree(raw);
        }catch(PlanOnlyProblem e){throw e;}catch(Exception invalid){throw invalid();}
        finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    private static PlanOnlyProblem tooLarge(){return new PlanOnlyProblem(HttpStatus.PAYLOAD_TOO_LARGE,"CANONRY_GRAPH_REQUEST_TOO_LARGE","Graph import request exceeds bounded metadata size");}
    private static Create parse(JsonNode r){
        String[] keys={"connectorId","providerRunId","confirmReadExisting","configVersionId","providerProjectId","providerProjectName","expectedDomain","providerSiteKey","bindingRevision"};
        if(r==null||!r.isObject()||r.size()!=keys.length||!Arrays.stream(keys).allMatch(r::hasNonNull)||!r.get("confirmReadExisting").isBoolean())throw invalid();
        return new Create(uuid(r,"connectorId"),text(r,"providerRunId",128),r.get("confirmReadExisting").booleanValue(),uuid(r,"configVersionId"),
            text(r,"providerProjectId",128),text(r,"providerProjectName",128),text(r,"expectedDomain",239),text(r,"providerSiteKey",239),text(r,"bindingRevision",64));
    }
    private static String text(JsonNode r,String field,int max){var x=r.get(field);if(x==null||!x.isTextual()||x.asText().isBlank()||x.asText().length()>max)throw invalid();return x.asText();}
    private static UUID uuid(JsonNode r,String field){try{String raw=text(r,field,36);UUID id=UUID.fromString(raw);if(!id.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException ex){throw invalid();}}
    private static PlanOnlyProblem invalid(){return PlanOnlyProblem.bad("INVALID_IMPORT_REQUEST","Confirm reading an exact existing graph run and connection revision");}
    private static boolean id(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,128}");}
    ScopeModels.Items<Import> list(UUID ws,UUID p,String actor){
        var history=repo.listWithTotal(ws,p,actor);return new ScopeModels.Items<>(history.items().stream().map(CanonryGraphService::view).toList(),history.total());
    }
    Import get(UUID ws,UUID p,UUID id,String actor){return view(repo.get(ws,p,id,actor).orElseThrow(PlanOnlyProblem::missing));}
    Import cancel(UUID ws,UUID p,UUID id,String actor){repo.cancel(ws,p,id,actor);return get(ws,p,id,actor);}
    private static Import view(CanonryGraphImportRepository.Snapshot snapshot){
        var r=snapshot.run();var s=snapshot.result();
        var raw=s==null?null:s.receipt();
        Receipt receipt=raw==null?null:new Receipt(raw.providerConfigRevision(),raw.runStatus(),raw.fetchedAt(),raw.observedAt(),raw.observationBasis(),raw.crawl(),raw.pagesCoverage(),raw.pages(),raw.edgesCoverage(),raw.templateDetection(),raw.edges(),raw.sources(),raw.revision(),s.normalizedSha256());
        return new Import(r.id(),r.projectId(),r.connectorId(),r.configVersionId(),r.providerProjectId(),r.providerProjectName(),r.expectedDomain(),r.providerSiteKey(),r.providerRunId(),r.sourceVersion(),r.bindingSha256(),r.status(),r.createdAt(),r.startedAt(),r.finishedAt(),r.reason(),false,receipt);
    }
}
