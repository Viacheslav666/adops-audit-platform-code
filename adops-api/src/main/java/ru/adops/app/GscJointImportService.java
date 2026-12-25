package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.time.*;
import java.util.*;
import static ru.adops.app.GscJointUploadBody.*;
import static ru.adops.app.GscJointImportRepository.*;

/** Existing authenticated owner-upload flow; no connector, provider, OAuth credential or network access. */
@Service
final class GscJointImportService {
    private final OwnershipAccess access;private final GscJointImportRepository repo;
    private final JdbcTemplate db;private final TransactionTemplate readTx;private final Clock clock;
    @Autowired
    GscJointImportService(OwnershipAccess access,GscJointImportRepository repo,JdbcTemplate db,PlatformTransactionManager tx){
        this(access,repo,db,tx,Clock.systemUTC());
    }
    GscJointImportService(OwnershipAccess access,GscJointImportRepository repo,JdbcTemplate db,PlatformTransactionManager tx,Clock clock){
        this.access=access;this.repo=repo;this.db=db;this.clock=Objects.requireNonNull(clock);
        readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private record ProjectConfig(UUID id,String domain,String catalog){}
    private ProjectConfig current(UUID ws,UUID p,String actor){
        return readTx.execute(t->{
            access.authorize(ws,p,actor,true);
            var configs=db.query("""
                SELECT c.id,c.payload->>'siteUrl' FROM s1_project p JOIN s1_config c
                ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id
                WHERE p.workspace_id=? AND p.id=?
                """,(r,n)->{
                    String d=null;try{d=ScopeValidator.canonicalClaimHost(URI.create(r.getString(2)).getHost());}
                    catch(RuntimeException ignored){}
                    return new ProjectConfig(r.getObject(1,UUID.class),d,CatalogSnapshot.BASELINE);
                },ws,p);
            if(configs.size()!=1||configs.getFirst().domain()==null||
                !Integer.valueOf(1).equals(db.queryForObject("SELECT count(*)::int FROM catalog_version WHERE version=?",Integer.class,CatalogSnapshot.BASELINE)))
                throw stale();
            return configs.getFirst();
        });
    }
    Preview preview(UUID ws,UUID p,String actor,HttpServletRequest request){
        // Authentication and CSRF are checked by Spring Security before the controller; actual current tenant OWNER
        // and config/catalog are checked here before any read of the servlet upload stream.
        ProjectConfig cfg=current(ws,p,actor);
        JsonNode input=read(request,MAX_REQUEST_BYTES);
        exact(input,"configVersionId","propertyType","siteProperty","expectedDomain","dateStart","dateEnd","searchType","scope",
            "dataStateDeclared","country","device","sourceTimeZone","grain","confirmOnlyDeclaredFilters","fileBase64");
        UUID expected=uuid(input,"configVersionId");
        String domain=text(input,"expectedDomain",ScopeValidator.MAX_CLAIM_HOST_LENGTH);
        if(!cfg.id().equals(expected)||!cfg.domain().equals(domain))throw stale();
        var metadata=new GscQueryPageDayCsvParser.Metadata(token(input,"propertyType",GscQueryPageDayCsvParser.PropertyKind.class),
            text(input,"siteProperty",GscQueryPageDayCsvParser.MAX_URL_BYTES),date(input,"dateStart"),date(input,"dateEnd"),
            text(input,"sourceTimeZone",64),text(input,"searchType",16),text(input,"scope",16),text(input,"dataStateDeclared",16),
            text(input,"country",3),token(input,"device",GscQueryPageDayCsvParser.Device.class),text(input,"grain",64),
            bool(input,"confirmOnlyDeclaredFilters"));
        if(!metadata.confirmOnlyDeclaredFilters())throw invalid();
        // Detach the raw Base64 value from the JSON object promptly. The immutable Java String remains ephemeral.
        byte[] raw=decode((ObjectNode)input);
        GscQueryPageDayCsvParser.Receipt receipt;
        try{
            var binding=new GscQueryPageDayCsvParser.Binding(ws,p,expected,cfg.catalog(),cfg.domain());
            receipt=new GscQueryPageDayCsvParser(binding,clock).parse(metadata,raw);
        }finally{Arrays.fill(raw,(byte)0);}
        // Repository repeats current membership/config/catalog under its own locked transaction.
        return repo.preview(ws,p,actor,expected,cfg.domain(),receipt);
    }
    private static byte[] decode(ObjectNode input){
        JsonNode encoded=input.remove("fileBase64");if(encoded==null||!encoded.isTextual())throw invalid();
        return GscQueryPageDayCsvParser.decodeFile(encoded.textValue());
    }
    Import confirm(UUID ws,UUID p,String actor,String key,HttpServletRequest request){
        // No current config/catalog gate here: repository must honor exact historic same-actor replay first.
        readTx.executeWithoutResult(t->access.authorize(ws,p,actor,true));
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))
            throw PlanOnlyProblem.bad("INVALID_IDEMPOTENCY_KEY","Idempotency-Key must be 16–128 ASCII characters");
        JsonNode input=read(request,MAX_CONFIRM_BYTES);
        exact(input,"previewId","previewHash","confirmOwnerUpload");
        String hash=text(input,"previewHash",64);
        if(!hash.matches("[a-f0-9]{64}")||!bool(input,"confirmOwnerUpload"))throw invalid();
        return repo.confirm(ws,p,actor,uuid(input,"previewId"),hash,key);
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID preview){return repo.getPreview(ws,p,actor,preview);}
    Import get(UUID ws,UUID p,String actor,UUID id){return repo.getImport(ws,p,actor,id);}
    ScopeModels.Items<ImportSummary> history(UUID ws,UUID p,String actor){
        History h=repo.listImports(ws,p,actor);return new ScopeModels.Items<>(h.items(),h.total());
    }
    private static PlanOnlyProblem stale(){return PlanOnlyProblem.conflict("GSC_JOINT_PREVIEW_STALE","Review the current project configuration");}
    private static void exact(JsonNode n,String... fields){
        if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::has))throw invalid();
    }
    private static String text(JsonNode n,String key,int max){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw invalid();
        return v.textValue();
    }
    private static boolean bool(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();
    }
    private static UUID uuid(JsonNode n,String key){
        String s=text(n,key,36);try{UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw invalid();}
    }
    private static LocalDate date(JsonNode n,String key){
        String s=text(n,key,10);try{if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw invalid();return LocalDate.parse(s);}
        catch(DateTimeException e){throw invalid();}
    }
    private static <T extends Enum<T>> T token(JsonNode n,String key,Class<T> cls){
        try{return Enum.valueOf(cls,text(n,key,40));}catch(IllegalArgumentException e){throw invalid();}
    }
}
