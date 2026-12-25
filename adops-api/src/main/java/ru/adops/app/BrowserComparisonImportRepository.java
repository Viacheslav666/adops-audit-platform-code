package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParser.Receipt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Scoped immutable storage and proof; all URL preimages are discarded by the parser before persistence. */
@Repository
class BrowserComparisonImportRepository {
    static final String CATALOG="2026-12-23-v1";
    private static final String ZERO_HASH="0".repeat(64), STALE="BROWSER_COMPARISON_PREVIEW_STALE";
    private static final String INVALID_RECEIPT="INVALID_BROWSER_COMPARISON_RECEIPT",UNAVAILABLE="BROWSER_COMPARISON_SERVICE_UNAVAILABLE";
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        String createdAt,String expiresAt,Receipt receipt){
        @Override public String toString(){return "BrowserComparisonPreview[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Import(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        String createdAt,String status,Receipt receipt){
        @Override public String toString(){return "BrowserComparisonImport[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ImportSummary(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        String createdAt,String status,JsonNode receipt){
        @Override public String toString(){return "BrowserComparisonImportSummary[redacted]";}
    }
    record History(List<ImportSummary> items,int total){
        History{items=List.copyOf(items);if(total!=items.size()||total>100)throw badStored();}
    }
    record ProjectConfig(UUID id,String origin,Instant parsedAt){
        @Override public String toString(){return "BrowserComparisonProjectConfig[redacted]";}
    }
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code){super(code,null,false,false);this.status=status;this.code=code;}
        int status(){return status;}String code(){return code;}
    }
    private record Prior(UUID id,UUID previewId,String hash,String requestSha){}
    private record Envelope(UUID workspace,UUID project,UUID config,String catalog,UUID previewId,String previewHash,String actor,Instant previewCreated,Instant expiry,String site){}
    // Read historical immutable configuration, not the current configuration. Full independently
    // validated DB proof plus Java receipt decoder; list projects the same verified detail minus groups.
    private static final String SITE="(SELECT c.payload->>'siteUrl' FROM s1_config c WHERE (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.project_id,p.config_version_id))";
    private static final String PREVIEW="p.id,p.preview_hash,p.project_id,p.config_version_id,p.catalog_version,p.created_at,p.expires_at,p.receipt::text,p.workspace_id,p.created_by,"+SITE+",s3n_browser_comparison_preview_proof(p)";
    private static final String IMPORT="r.id,r.preview_id,r.preview_hash,r.project_id,p.config_version_id,p.catalog_version,r.created_at,r.status,p.receipt::text,r.workspace_id,p.created_by,p.created_at,p.expires_at,r.created_by,r.request_sha256,"+SITE+",s3n_browser_comparison_import_proof(p,r),r.idem_key";
    private static final String JOIN=" FROM s3n_browser_comparison_import r JOIN s3n_browser_comparison_preview p ON (r.workspace_id,r.project_id,r.preview_id)=(p.workspace_id,p.project_id,p.id) ";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    BrowserComparisonImportRepository(JdbcTemplate db,ObjectMapper mapper,PlatformTransactionManager manager){
        this.db=db;this.json=mapper.copy().findAndRegisterModules().setSerializationInclusion(JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }

    ProjectConfig currentForPreview(UUID ws,UUID p,String actor){return in(ws,()->{
        member(ws,p,actor,true);
        UUID id=current(ws,p);
        if(id==null||count("SELECT count(*)::int FROM catalog_version WHERE version=?",CATALOG)!=1)throw problem(409,"BROWSER_COMPARISON_SCOPE_UNAVAILABLE");
        return new ProjectConfig(id,origin(ws,p,id),now());
    });}
    void authorizeOwner(UUID ws,UUID p,String actor){in(ws,()->{member(ws,p,actor,true);return null;});}

    Preview preview(UUID ws,UUID p,String actor,UUID expectedConfig,String expectedOrigin,Receipt receipt){
        String payload;
        try{
            if(receipt==null||expectedConfig==null||expectedOrigin==null||receipt.receiptId()==null||!Objects.equals(ws,receipt.workspaceId())
              ||!Objects.equals(p,receipt.projectId())||!expectedConfig.equals(receipt.configVersionId())||!CATALOG.equals(receipt.catalogVersionId())
              ||!sha(expectedOrigin).equals(receipt.expectedOriginSha256()))throw badStored();
            payload=json.writeValueAsString(receipt);
            BrowserComparisonReportParser.decodeReceipt(json.readTree(payload));
        }catch(Exception e){throw badStored();}
        return in(ws,()->{
            lock(ws,p,actor);
            if(!expectedConfig.equals(current(ws,p)))throw problem(409,STALE);
            if(!expectedOrigin.equals(origin(ws,p,expectedConfig)))throw problem(409,STALE);
            try{
                db.update("INSERT INTO s3n_browser_comparison_preview(workspace_id,project_id,id,config_version_id,catalog_version,created_by,receipt,preview_hash,raw_file_sha256,declaration_sha256,run_sha256,expires_at) VALUES(?,?,?,?,?,?,?::jsonb,?,?,?,?,clock_timestamp())",
                    ws,p,receipt.receiptId(),expectedConfig,receipt.catalogVersionId(),actor,payload,ZERO_HASH,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256());
            }catch(DataAccessException e){throw mapped(e);}
            return findPreview(ws,p,actor,receipt.receiptId());
        });
    }
    Import confirm(UUID ws,UUID p,String actor,UUID previewId,String previewHash,String key){
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_IDEMPOTENCY_KEY");
        if(previewId==null||previewHash==null||!previewHash.matches("[0-9a-f]{64}"))throw problem(400,"INVALID_BROWSER_COMPARISON_CONFIRMATION");
        return in(ws,()->{
            lock(ws,p,actor);
            String requestSha=BrowserComparisonReportParser.confirmHash(ws,p,actor,key,previewId,previewHash);
            var prior=db.query("SELECT id,preview_id,preview_hash,request_sha256 FROM s3n_browser_comparison_import WHERE workspace_id=? AND project_id=? AND created_by=? AND idem_key=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4)),ws,p,actor,key);
            if(!prior.isEmpty()){
                Prior r=prior.getFirst();
                // Re-read and prove the authoritative committed row before any conflict/replay decision.
                Import committed=findImport(ws,p,r.id());
                if(!previewId.equals(r.previewId())||!previewHash.equals(r.hash())||!requestSha.equals(r.requestSha()))throw problem(409,"IDEMPOTENCY_CONFLICT");
                return committed;
            }
            Preview preview=findPreview(ws,p,actor,previewId);
            if(!preview.previewHash().equals(previewHash))throw problem(409,"BROWSER_COMPARISON_PREVIEW_MISMATCH");
            if(count("SELECT count(*)::int FROM s3n_browser_comparison_import WHERE workspace_id=? AND project_id=? AND preview_id=?",ws,p,previewId)>0)throw problem(409,"BROWSER_COMPARISON_PREVIEW_ALREADY_CONFIRMED");
            if(!Instant.parse(preview.expiresAt()).isAfter(now())||!preview.configVersionId().equals(current(ws,p)))throw problem(409,STALE);
            origin(ws,p,preview.configVersionId()); // current scope must remain canonical
            UUID id=UUID.randomUUID();
            if(id.equals(previewId))throw badStored();
            try{
                db.update("INSERT INTO s3n_browser_comparison_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by,idem_key,request_sha256,confirm_existing_report) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,true)",
                    ws,p,id,previewId,preview.configVersionId(),preview.catalogVersionId(),preview.receipt().rawFileSha256(),preview.receipt().declarationSha256(),preview.receipt().runSha256(),previewHash,actor,key,requestSha);
            }catch(DataAccessException e){throw mapped(e);}
            return findImport(ws,p,id);
        });
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,true);return findPreview(ws,p,actor,id);});}
    Import getImport(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);return findImport(ws,p,id);});}
    History listImports(UUID ws,UUID p,String actor){return in(ws,()->{
        member(ws,p,actor,false);
        // Lifetime cap is enforced by SQL; 101 signals corrupted storage, not truncated valid history.
        var items=db.query("SELECT "+IMPORT+JOIN+"WHERE r.workspace_id=? AND r.project_id=? ORDER BY r.created_at DESC,r.id LIMIT 101",
            (r,n)->{
                Import i=mapImport(r,n);
                return new ImportSummary(i.importId(),i.previewId(),i.previewHash(),i.projectId(),i.configVersionId(),i.catalogVersionId(),i.createdAt(),i.status(),BrowserComparisonReportParser.summary(i.receipt()));
            },ws,p);
        return new History(items,items.size());
    });}

    private Preview findPreview(UUID ws,UUID p,String actor,UUID id){
        var rows=db.query("SELECT "+PREVIEW+" FROM s3n_browser_comparison_preview p WHERE p.workspace_id=? AND p.project_id=? AND p.created_by=? AND p.id=?",this::mapPreview,ws,p,actor,id);
        if(rows.isEmpty())throw problem(404,"BROWSER_COMPARISON_PREVIEW_NOT_FOUND");if(rows.size()!=1)throw badStored();return rows.getFirst();
    }
    private Import findImport(UUID ws,UUID p,UUID id){
        var rows=db.query("SELECT "+IMPORT+JOIN+"WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",this::mapImport,ws,p,id);
        if(rows.isEmpty())throw problem(404,"BROWSER_COMPARISON_IMPORT_NOT_FOUND");if(rows.size()!=1)throw badStored();return rows.getFirst();
    }
    private Preview mapPreview(ResultSet r,int n)throws SQLException{
        if(!r.getBoolean(12))throw badStored();
        Envelope e=new Envelope(r.getObject(9,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getObject(1,UUID.class),r.getString(2),r.getString(10),instant(r,6),instant(r,7),r.getString(11));
        Receipt receipt=read(r.getString(8));validateDetail(e,receipt);
        return new Preview(e.previewId(),e.previewHash(),e.project(),e.config(),e.catalog(),timestamp(e.previewCreated()),timestamp(e.expiry()),receipt);
    }
    private Import mapImport(ResultSet r,int n)throws SQLException{
        if(!r.getBoolean(17))throw badStored();
        Envelope e=new Envelope(r.getObject(10,UUID.class),r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getString(6),r.getObject(2,UUID.class),r.getString(3),r.getString(11),instant(r,12),instant(r,13),r.getString(16));
        Instant created=instant(r,7);UUID id=r.getObject(1,UUID.class);
        if(id==null||id.equals(e.previewId())||!"COMMITTED".equals(r.getString(8))||!Objects.equals(e.actor(),r.getString(14))
         ||created.isBefore(e.previewCreated())||!created.isBefore(e.expiry())
         ||!BrowserComparisonReportParser.confirmHash(e.workspace(),e.project(),e.actor(),r.getString(18),e.previewId(),e.previewHash()).equals(r.getString(15)))throw badStored();
        Receipt receipt=read(r.getString(9));validateDetail(e,receipt);
        return new Import(id,e.previewId(),e.previewHash(),e.project(),e.config(),e.catalog(),timestamp(created),"COMMITTED",receipt);
    }
    private static void validateDetail(Envelope e,Receipt receipt){
        try{
            if(!e.workspace().equals(receipt.workspaceId())||!e.project().equals(receipt.projectId())||!e.config().equals(receipt.configVersionId())
              ||!e.catalog().equals(receipt.catalogVersionId())||!CATALOG.equals(e.catalog())||!e.previewId().equals(receipt.receiptId())
              ||!sha(BrowserComparisonReportParser.expectedOrigin(e.site())).equals(receipt.expectedOriginSha256())
              ||Instant.parse(receipt.parsedAt()).isAfter(e.previewCreated())||Instant.parse(receipt.capturedEndAt()).isAfter(e.previewCreated())||!Duration.ofMinutes(15).equals(Duration.between(e.previewCreated(),e.expiry()))
              ||!BrowserComparisonReportParser.previewHash(receipt,e.actor(),e.previewCreated(),e.expiry()).equals(e.previewHash()))throw badStored();
        }catch(RuntimeException ex){throw badStored();}
    }
    private void lock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){
        var roles=actor==null?List.<String>of():db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(roles.size()!=1||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,"PROJECT_NOT_FOUND");
        if(owner&&!"OWNER".equals(roles.getFirst()))throw problem(403,"WORKSPACE_ACCESS_DENIED");
    }
    private UUID current(UUID ws,UUID p){return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);}
    private String origin(UUID ws,UUID p,UUID config){
        String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,config);
        try{return BrowserComparisonReportParser.expectedOrigin(site);}
        catch(RuntimeException e){throw problem(409,"BROWSER_COMPARISON_SCOPE_UNAVAILABLE");}
    }
    private <T>T in(UUID ws,Supplier<T> operation){
        Objects.requireNonNull(ws);
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Browser comparison requires its own transaction");
        try{return tx.execute(s->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
        catch(DataAccessException e){throw mapped(e);}
    }
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private static Instant instant(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private static String timestamp(Instant value){return BrowserComparisonReportParser.timestamp(value);}
    private Receipt read(String value){try{return BrowserComparisonReportParser.decodeReceipt(json.readTree(value));}catch(Exception e){throw badStored();}}
    private static String sha(String text){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw badStored();}
    }
    private static String sqlState(DataAccessException e){return e.getMostSpecificCause() instanceof SQLException sql?sql.getSQLState():"";}
    private static Problem mapped(DataAccessException e){
        return switch(Objects.toString(sqlState(e),"")){
            case "P0410"->problem(409,STALE);
            case "P0411"->problem(409,"BROWSER_COMPARISON_PREVIEW_LIMIT");
            case "P0412"->problem(429,"BROWSER_COMPARISON_PREVIEW_RATE_LIMIT");
            case "P0413"->problem(409,"BROWSER_COMPARISON_IMPORT_LIMIT");
            case "P0414"->problem(409,"BROWSER_COMPARISON_PREVIEW_ALREADY_CONFIRMED");
            case "P0415"->problem(409,"BROWSER_COMPARISON_FILE_ALREADY_IMPORTED");
            case "P0416"->problem(409,"BROWSER_COMPARISON_RUN_ALREADY_IMPORTED");
            case "P0417"->problem(409,"BROWSER_COMPARISON_PREVIEW_MISMATCH");
            case "P0418"->problem(409,"BROWSER_COMPARISON_SCOPE_UNAVAILABLE");
            case "P0419"->problem(400,"BROWSER_COMPARISON_INVALID_TIMESTAMP");
            case "XX000","23502","23503","23505","23514","22000","22P02"->badStored();
            default->problem(503,UNAVAILABLE);
        };
    }
    private static Problem problem(int status,String code){return new Problem(status,code);}
    private static Problem badStored(){return problem(500,INVALID_RECEIPT);}
}
