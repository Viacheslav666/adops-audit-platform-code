package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import ru.adops.app.connector.ga4.Ga4LandingCsvParser;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static ru.adops.app.Ga4LandingImportModels.*;
import static ru.adops.app.GscUploadBody.*;

@Service
final class Ga4LandingImportService {
    private final OwnershipAccess access;private final Ga4LandingImportRepository repo;private final JdbcTemplate db;private final TransactionTemplate readTx;
    Ga4LandingImportService(OwnershipAccess access,Ga4LandingImportRepository repo,JdbcTemplate db,PlatformTransactionManager tx){
        this.access=access;this.repo=repo;this.db=db;readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private record ProjectConfig(UUID id,String origin){}
    private ProjectConfig current(UUID ws,UUID p,String actor){
        return readTx.execute(t->{access.authorize(ws,p,actor,true);
            var configs=db.query("SELECT c.id,c.payload->>'siteUrl' FROM s1_project p JOIN s1_config c ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id WHERE p.workspace_id=? AND p.id=?",
                (r,n)->{String d=null;try{URI u=URI.create(r.getString(2));d=ScopeValidator.canonicalUrl(u.getScheme()+"://"+u.getRawAuthority()+"/",u.getHost());}catch(RuntimeException ignored){}return new ProjectConfig(r.getObject(1,UUID.class),d);},ws,p);
            if(configs.size()!=1||configs.getFirst().origin()==null)throw PlanOnlyProblem.conflict("GA4_LANDING_PREVIEW_STALE","Current project origin is unavailable");
            return configs.getFirst();
        });
    }
    Preview preview(UUID ws,UUID p,String actor,HttpServletRequest request){
        // Authentication and tenant owner check before bounded decoding / CPU processing; DB create repeats under project lock.
        var cfg=current(ws,p,actor);
        JsonNode input=read(request,MAX_REQUEST_BYTES);
        exact(input,"configVersionId","propertyId","propertyTimezone","declaredOrigin","startDate","endDate","sessionSource","sessionMedium",
            "confirmSingleWebHostname","confirmOnlyDeclaredFilters","thresholding","sampling","locale","delimiter","columnMap","fileBase64");
        UUID expected=uuid(input,"configVersionId");if(!expected.equals(cfg.id()))throw PlanOnlyProblem.conflict("GA4_LANDING_PREVIEW_STALE","Review the current project configuration");
        var map=input.get("columnMap");exact(map,"landingPage","sessions","engagedSessions");
        var metadata=new Ga4LandingCsvParser.Metadata(text(input,"propertyId",20),text(input,"propertyTimezone",128),text(input,"declaredOrigin",4096),
            date(input,"startDate"),date(input,"endDate"),text(input,"sessionSource",16),text(input,"sessionMedium",16),bool(input,"confirmSingleWebHostname"),bool(input,"confirmOnlyDeclaredFilters"),
            token(input,"thresholding",Ga4LandingCsvParser.QualityDeclaration.class),token(input,"sampling",Ga4LandingCsvParser.QualityDeclaration.class),
            token(input,"locale",Ga4LandingCsvParser.CsvLocale.class),token(input,"delimiter",Ga4LandingCsvParser.Delimiter.class),
            new Ga4LandingCsvParser.Mapping(index(map,"landingPage"),index(map,"sessions"),index(map,"engagedSessions")));
        var encoded=input.get("fileBase64");if(!encoded.isTextual())throw invalid();byte[] raw=decodeFile(encoded.textValue());
        try{
            var binding=new Ga4LandingCsvParser.Binding(ws,p,expected,cfg.origin());
            var receipt=new Ga4LandingCsvParser(binding,Clock.systemUTC()).parse(UUID.randomUUID(),metadata,raw);
            return view(repo.preview(ws,p,actor,expected,cfg.origin(),receipt));
        }finally{Arrays.fill(raw,(byte)0);}
    }
    Import confirm(UUID ws,UUID project,String actor,String key,HttpServletRequest request){
        readTx.executeWithoutResult(t->access.authorize(ws,project,actor,true));
        var input=read(request,4096);exact(input,"previewId","previewHash","confirmOwnerUpload");
        String hash=text(input,"previewHash",64);if(!hash.matches("[a-f0-9]{64}")||!bool(input,"confirmOwnerUpload"))throw invalid();
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw PlanOnlyProblem.bad("INVALID_IDEMPOTENCY_KEY","Idempotency-Key must be 16–128 ASCII characters");
        return view(repo.confirm(ws,project,actor,uuid(input,"previewId"),hash,key));
    }
    Preview getPreview(UUID ws,UUID project,String actor,UUID id){return view(repo.getPreview(ws,project,actor,id));}
    Import get(UUID ws,UUID project,String actor,UUID id){return view(repo.getImport(ws,project,actor,id));}
    ScopeModels.Items<Import> history(UUID ws,UUID project,String actor){
        var h=repo.listImports(ws,project,actor);return new ScopeModels.Items<>(h.items().stream().map(Ga4LandingImportService::view).toList(),h.total());
    }
    private static Preview view(Ga4LandingImportRepository.Preview p){return new Preview(p.previewId(),p.previewHash(),p.projectId(),p.configVersionId(),p.createdAt(),p.expiresAt(),
        toView(p.result(),p.expectedOrigin()));}
    private static Import view(Ga4LandingImportRepository.Import r){return new Import(r.importId(),r.previewId(),r.projectId(),r.configVersionId(),r.createdAt(),r.status(),
        toView(r.result(),r.expectedOrigin()));}
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::has))throw invalid();}
    private static String text(JsonNode n,String key,int max){var s=n.get(key);if(!s.isTextual()||s.textValue().isBlank()||s.textValue().length()>max)throw invalid();return s.textValue();}
    private static boolean bool(JsonNode n,String key){var j=n.get(key);if(!j.isBoolean())throw invalid();return j.booleanValue();}
    private static int index(JsonNode n,String key){var j=n.get(key);if(!j.isIntegralNumber()||!j.canConvertToInt()||j.intValue()<0||j.intValue()>2)throw invalid();return j.intValue();}
    private static LocalDate date(JsonNode n,String key){String s=text(n,key,10);try{if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw invalid();return LocalDate.parse(s);}catch(DateTimeException e){throw invalid();}}
    private static UUID uuid(JsonNode n,String key){String s=text(n,key,36);try{UUID u=UUID.fromString(s);if(!u.toString().equalsIgnoreCase(s))throw new IllegalArgumentException();return u;}catch(IllegalArgumentException ex){throw invalid();}}
    private static <T extends Enum<T>> T token(JsonNode n,String key,Class<T> cls){try{return Enum.valueOf(cls,text(n,key,40));}catch(IllegalArgumentException e){throw invalid();}}
}
