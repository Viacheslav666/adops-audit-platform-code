package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.time.*;
import java.util.*;
import static ru.adops.app.Ga4AiReferralUploadBody.*;
import static ru.adops.app.Ga4AiReferralImportRepository.*;
import static ru.adops.app.Ga4AiReferralProblem.Code.*;

/** Owner declaration of an existing normalized CSV. No source acquisition or network calls. */
@Service
final class Ga4AiReferralImportService {
    private static final long MAX_SAFE_INTEGER=9_007_199_254_740_991L;
    private final OwnershipAccess access;private final Ga4AiReferralImportRepository repo;
    private final JdbcTemplate db;private final TransactionTemplate readTx;private final Clock clock;
    @Autowired
    Ga4AiReferralImportService(OwnershipAccess access,Ga4AiReferralImportRepository repo,JdbcTemplate db,PlatformTransactionManager tx){
        this(access,repo,db,tx,Clock.systemUTC());
    }
    Ga4AiReferralImportService(OwnershipAccess access,Ga4AiReferralImportRepository repo,JdbcTemplate db,PlatformTransactionManager tx,Clock clock){
        this.access=access;this.repo=repo;this.db=db;this.clock=Objects.requireNonNull(clock);
        readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private record ProjectConfig(UUID id,String origin,String catalog){}
    private ProjectConfig current(UUID ws,UUID p,String actor){
        return readTx.execute(t->{
            access.authorize(ws,p,actor,true);
            var configs=db.query("""
                SELECT c.id,c.payload->>'siteUrl' FROM s1_project p JOIN s1_config c
                ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id
                WHERE p.workspace_id=? AND p.id=?
                """,(r,n)->{
                    String origin=null;
                    try{
                        URI site=URI.create(r.getString(2));
                        // Same existing canonical origin policy as the V021 landing receipt.
                        origin=ScopeValidator.canonicalUrl(site.getScheme()+"://"+site.getRawAuthority()+"/",site.getHost());
                    }catch(RuntimeException ignored){}
                    return new ProjectConfig(r.getObject(1,UUID.class),origin,CatalogSnapshot.BASELINE);
                },ws,p);
            if(configs.size()!=1||configs.getFirst().origin()==null||
                !Integer.valueOf(1).equals(db.queryForObject("SELECT count(*)::int FROM catalog_version WHERE version=?",Integer.class,CatalogSnapshot.BASELINE)))
                throw stale();
            return configs.getFirst();
        });
    }
    Preview preview(UUID ws,UUID p,String actor,HttpServletRequest request){
        // Authentication and CSRF are checked by Spring Security; actual membership/OWNER and
        // current configuration/catalog are scoped and checked before any read of the upload stream.
        ProjectConfig cfg=current(ws,p,actor);
        ObjectNode input=(ObjectNode)read(request,MAX_REQUEST_BYTES);
        byte[] raw=null;
        try{
            exact(input,INVALID_GA4_AI_REFERRAL_REQUEST,
                "configVersionId","catalogVersionId","propertyId","propertyTimezone","declaredOrigin",
                "currentStartDate","currentEndDate","priorStartDate","priorEndDate","declaredExportedAt",
                "sourceSelection","thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount",
                "confirmSingleWebHostname","confirmSamePropertySessionScopeAndFilters",
                "confirmLandingPathWithoutQueryAndNoSensitiveData","confirmExistingExportNoJoinedRows","fileBase64");
            UUID expected=uuid(input,"configVersionId",INVALID_GA4_AI_REFERRAL_REQUEST);
            String catalog=text(input,"catalogVersionId",64,INVALID_GA4_AI_REFERRAL_REQUEST);
            if(!CatalogSnapshot.BASELINE.equals(catalog))throw invalid();
            if(!cfg.id().equals(expected)||!cfg.catalog().equals(catalog))throw stale();
            var metadata=new Ga4AiReferralCsvParser.Metadata(
                text(input,"propertyId",20,INVALID_GA4_AI_REFERRAL_REQUEST),
                text(input,"propertyTimezone",128,INVALID_GA4_AI_REFERRAL_REQUEST),
                text(input,"declaredOrigin",4096,INVALID_GA4_AI_REFERRAL_REQUEST),
                date(input,"currentStartDate"),date(input,"currentEndDate"),
                date(input,"priorStartDate"),date(input,"priorEndDate"),instant(input,"declaredExportedAt"),
                token(input,"sourceSelection",Ga4AiReferralCsvParser.SourceSelection.class),
                token(input,"thresholding",Ga4AiReferralCsvParser.QualityDeclaration.class),
                token(input,"sampling",Ga4AiReferralCsvParser.QualityDeclaration.class),
                token(input,"dataLossFromOtherRow",Ga4AiReferralCsvParser.QualityDeclaration.class),
                nullableCount(input,"declaredProviderRowCount"),
                bool(input,"confirmSingleWebHostname",INVALID_GA4_AI_REFERRAL_REQUEST),
                bool(input,"confirmSamePropertySessionScopeAndFilters",INVALID_GA4_AI_REFERRAL_REQUEST),
                bool(input,"confirmLandingPathWithoutQueryAndNoSensitiveData",INVALID_GA4_AI_REFERRAL_REQUEST),
                bool(input,"confirmExistingExportNoJoinedRows",INVALID_GA4_AI_REFERRAL_REQUEST));
            var parser=new Ga4AiReferralCsvParser(new Ga4AiReferralCsvParser.Binding(ws,p,expected,catalog,cfg.origin()),clock);
            parser.validateMetadata(metadata);
            // Metadata and exact origin/scope are validated before Base64 decoding. Detach raw JSON
            // values promptly; immutable Java strings remain only ephemeral for this request.
            JsonNode encoded=input.remove("fileBase64");if(encoded==null||!encoded.isTextual())throw invalid();
            input.removeAll();
            raw=decodeFile(encoded.textValue());
            var receipt=parser.parse(UUID.randomUUID(),metadata,raw);
            Arrays.fill(raw,(byte)0);raw=null;
            // Repository repeats current membership/config/catalog and digest checks under project lock.
            return repo.preview(ws,p,actor,expected,cfg.origin(),receipt);
        }finally{
            input.removeAll();
            if(raw!=null)Arrays.fill(raw,(byte)0);
        }
    }
    Import confirm(UUID ws,UUID p,String actor,String key,HttpServletRequest request){
        // No current config gate here: repository honors exact same-actor replay before config/time checks.
        readTx.executeWithoutResult(t->access.authorize(ws,p,actor,true));
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw new Ga4AiReferralProblem(INVALID_IDEMPOTENCY_KEY);
        ObjectNode input=(ObjectNode)read(request,MAX_CONFIRM_BYTES);
        try{
            exact(input,INVALID_GA4_AI_REFERRAL_CONFIRMATION,"previewId","previewHash","confirmOwnerUpload");
            String hash=text(input,"previewHash",64,INVALID_GA4_AI_REFERRAL_CONFIRMATION);
            if(!hash.matches("[a-f0-9]{64}")||!bool(input,"confirmOwnerUpload",INVALID_GA4_AI_REFERRAL_CONFIRMATION))
                throw new Ga4AiReferralProblem(INVALID_GA4_AI_REFERRAL_CONFIRMATION);
            return repo.confirm(ws,p,actor,uuid(input,"previewId",INVALID_GA4_AI_REFERRAL_CONFIRMATION),hash,key);
        }finally{input.removeAll();}
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID preview){return repo.getPreview(ws,p,actor,preview);}
    Import get(UUID ws,UUID p,String actor,UUID id){return repo.getImport(ws,p,actor,id);}
    ScopeModels.Items<ImportSummary> history(UUID ws,UUID p,String actor){
        History h=repo.listImports(ws,p,actor);
        if(h.total()!=h.items().size()||h.total()>100)throw Ga4AiReferralProblem.unavailable();
        return new ScopeModels.Items<>(List.copyOf(h.items()),h.total());
    }
    private static Ga4AiReferralProblem stale(){return new Ga4AiReferralProblem(GA4_AI_REFERRAL_PREVIEW_STALE);}
    private static void exact(JsonNode n,Ga4AiReferralProblem.Code code,String... fields){
        if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::has))throw new Ga4AiReferralProblem(code);
    }
    private static String text(JsonNode n,String key,int max,Ga4AiReferralProblem.Code code){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw new Ga4AiReferralProblem(code);
        return v.textValue();
    }
    private static boolean bool(JsonNode n,String key,Ga4AiReferralProblem.Code code){
        JsonNode v=n.get(key);if(v==null||!v.isBoolean())throw new Ga4AiReferralProblem(code);return v.booleanValue();
    }
    private static UUID uuid(JsonNode n,String key,Ga4AiReferralProblem.Code code){
        String s=text(n,key,36,code);try{UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw new Ga4AiReferralProblem(code);}
    }
    private static LocalDate date(JsonNode n,String key){
        String s=text(n,key,10,INVALID_GA4_AI_REFERRAL_REQUEST);
        try{if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw invalid();return LocalDate.parse(s);}
        catch(DateTimeException e){throw invalid();}
    }
    private static Instant instant(JsonNode n,String key){
        String s=text(n,key,27,INVALID_GA4_AI_REFERRAL_REQUEST);
        try{
            if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,6})?Z"))throw invalid();
            // LocalDateTime has strict calendar/clock validation, unlike Instant's leap-second coercion.
            return LocalDateTime.parse(s.substring(0,s.length()-1)).toInstant(ZoneOffset.UTC);
        }catch(DateTimeException e){throw invalid();}
    }
    private static Long nullableCount(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null)throw invalid();if(v.isNull())return null;
        if(!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<0||v.longValue()>MAX_SAFE_INTEGER)throw invalid();
        return v.longValue();
    }
    private static <T extends Enum<T>> T token(JsonNode n,String key,Class<T> cls){
        try{return Enum.valueOf(cls,text(n,key,40,INVALID_GA4_AI_REFERRAL_REQUEST));}catch(IllegalArgumentException ex){throw invalid();}
    }
}
