package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonFormat;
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
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.Receipt;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Redacted immutable owner-upload storage; never acquires data from GA4 or any site. */
@Repository
class Ga4AiReferralImportRepository {
    private static final String CATALOG="2026-12-23-v1",TIME_PATTERN="uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'",ZERO_HASH="0".repeat(64);
    private static final String NOT_FOUND="GA4_AI_REFERRAL_NOT_FOUND",STALE="GA4_AI_REFERRAL_PREVIEW_STALE";
    private static final String INVALID_RECEIPT="INVALID_GA4_AI_REFERRAL_RECEIPT",UNAVAILABLE="GA4_AI_REFERRAL_SERVICE_UNAVAILABLE";
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_PATTERN,timezone="UTC") Instant createdAt,
        @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_PATTERN,timezone="UTC") Instant expiresAt,Receipt receipt){
        @Override public String toString(){return "Ga4AiReferralPreview[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Import(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_PATTERN,timezone="UTC") Instant createdAt,String status,Receipt receipt){
        @Override public String toString(){return "Ga4AiReferralImport[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ImportSummary(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,String catalogVersionId,
        @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_PATTERN,timezone="UTC") Instant createdAt,String status,JsonNode receipt){
        @Override public String toString(){return "Ga4AiReferralImportSummary[redacted]";}
    }
    record History(List<ImportSummary> items,int total){
        History{items=List.copyOf(items);if(total!=items.size()||total>100)throw badStored();}
    }
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code){super(code);this.status=status;this.code=code;}
        int status(){return status;}String code(){return code;}
    }
    private record Prior(UUID id,UUID previewId,String hash,String requestSha){}
    private record Envelope(UUID workspace,UUID project,UUID config,String catalog,UUID previewId,String previewHash,String actor,Instant previewCreated,Instant expiry,String expectedOrigin){}
    private static final String ORIGIN="(SELECT substring(c.payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' FROM s1_config c WHERE (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.project_id,p.config_version_id))";
    // Full proofs are independently revalidated in SQL on reads, including summaries. No raw fields or actor leave the repository.
    private static final String PREVIEW="p.id,p.preview_hash,p.project_id,p.config_version_id,p.catalog_version,p.created_at,p.expires_at,p.receipt::text,p.workspace_id,p.created_by,"+ORIGIN+",s3m_ai_referral_preview_proof(p)";
    private static final String IMPORT_PREFIX="r.id,r.preview_id,r.preview_hash,r.project_id,p.config_version_id,p.catalog_version,r.created_at,r.status,";
    private static final String IMPORT_SUFFIX=",r.workspace_id,p.created_by,p.created_at,p.expires_at,r.created_by,r.request_sha256,"+ORIGIN+",s3m_ai_referral_import_proof(p,r)";
    private static final String IMPORT=IMPORT_PREFIX+"p.receipt::text"+IMPORT_SUFFIX;
    private static final String SUMMARY=IMPORT_PREFIX+"(p.receipt-'rows')::text"+IMPORT_SUFFIX;
    private static final String JOIN=" FROM s3_ga4_ai_referral_import r JOIN s3_ga4_ai_referral_preview p ON (r.workspace_id,r.project_id,r.preview_id)=(p.workspace_id,p.project_id,p.id) ";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    Ga4AiReferralImportRepository(JdbcTemplate db,ObjectMapper mapper,PlatformTransactionManager manager){
        this.db=db;this.json=mapper.copy().findAndRegisterModules().setSerializationInclusion(JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }

    Preview preview(UUID ws,UUID p,String actor,UUID expectedConfig,String expectedOrigin,Receipt receipt){
        if(receipt==null||expectedConfig==null||expectedOrigin==null||receipt.receiptId()==null||!Objects.equals(ws,receipt.workspaceId())
         ||!Objects.equals(p,receipt.projectId())||!expectedConfig.equals(receipt.configVersionId())||!CATALOG.equals(receipt.catalogVersionId()))throw problem(400,INVALID_RECEIPT);
        String payload;
        try{
            if(!sha(expectedOrigin).equals(receipt.expectedOriginSha256())||!validDigests(receipt))throw problem(400,INVALID_RECEIPT);
            payload=json.writeValueAsString(receipt);
            if(payload.getBytes(StandardCharsets.UTF_8).length>1048576)throw problem(400,INVALID_RECEIPT);
        }catch(Exception e){throw problem(400,INVALID_RECEIPT);}
        return in(ws,()->{
            lock(ws,p,actor);
            if(!expectedConfig.equals(current(ws,p))||!expectedOrigin.equals(origin(ws,p,expectedConfig)))throw problem(409,STALE);
            if(count("SELECT count(*)::int FROM s3_ga4_ai_referral_preview WHERE workspace_id=? AND project_id=?",ws,p)>=100)throw problem(409,"GA4_AI_REFERRAL_PREVIEW_LIMIT");
            if(count("SELECT count(*)::int FROM s3_ga4_ai_referral_preview WHERE workspace_id=? AND project_id=? AND created_at>clock_timestamp()-interval '1 hour'",ws,p)>=10)throw problem(429,"GA4_AI_REFERRAL_PREVIEW_RATE_LIMIT");
            try{
                db.update("INSERT INTO s3_ga4_ai_referral_preview(workspace_id,project_id,id,config_version_id,catalog_version,created_by,receipt,preview_hash,raw_file_sha256,declaration_sha256,expires_at) VALUES(?,?,?,?,?,?,?::jsonb,?,?,?,clock_timestamp())",
                    ws,p,receipt.receiptId(),expectedConfig,receipt.catalogVersionId(),actor,payload,ZERO_HASH,receipt.rawFileSha256(),receipt.declarationSha256());
            }catch(DataAccessException e){
                String code=sqlState(e);
                if("P0381".equals(code))throw problem(409,STALE);
                if("P0382".equals(code))throw problem(409,"GA4_AI_REFERRAL_PREVIEW_LIMIT");
                if("P0383".equals(code))throw problem(429,"GA4_AI_REFERRAL_PREVIEW_RATE_LIMIT");
                if("P0001".equals(code)||code!=null&&code.startsWith("22"))throw problem(400,INVALID_RECEIPT);
                throw badStored();
            }
            return findPreview(ws,p,actor,receipt.receiptId());
        });
    }
    Import confirm(UUID ws,UUID p,String actor,UUID previewId,String previewHash,String key){
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_IDEMPOTENCY_KEY");
        if(previewId==null||previewHash==null||!previewHash.matches("[0-9a-f]{64}"))throw problem(400,"INVALID_GA4_AI_REFERRAL_CONFIRMATION");
        return in(ws,()->{
            lock(ws,p,actor);
            String requestSha=requestDigest(ws,p,actor,previewId,previewHash);
            var prior=db.query("SELECT id,preview_id,preview_hash,request_sha256 FROM s3_ga4_ai_referral_import WHERE workspace_id=? AND project_id=? AND created_by=? AND idem_key=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4)),ws,p,actor,key);
            if(!prior.isEmpty()){
                Prior r=prior.getFirst();
                if(!previewId.equals(r.previewId())||!previewHash.equals(r.hash())||!requestSha.equals(r.requestSha()))throw problem(409,"IDEMPOTENCY_CONFLICT");
                return findImport(ws,p,r.id()); // exact replay before time/config checks
            }
            Preview preview=findPreview(ws,p,actor,previewId);
            if(!preview.previewHash().equals(previewHash))throw problem(409,"GA4_AI_REFERRAL_PREVIEW_MISMATCH");
            if(count("SELECT count(*)::int FROM s3_ga4_ai_referral_import WHERE workspace_id=? AND project_id=? AND preview_id=?",ws,p,previewId)>0)throw problem(409,"GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED");
            if(!preview.expiresAt().isAfter(now())||!preview.configVersionId().equals(current(ws,p)))throw problem(409,STALE);
            if(count("SELECT count(*)::int FROM s3_ga4_ai_referral_import WHERE workspace_id=? AND project_id=? AND config_version_id=? AND catalog_version=? AND raw_file_sha256=? AND declaration_sha256=?",ws,p,preview.configVersionId(),preview.catalogVersionId(),preview.receipt().rawFileSha256(),preview.receipt().declarationSha256())>0)throw problem(409,"GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED");
            UUID id=UUID.randomUUID();
            try{
                db.update("INSERT INTO s3_ga4_ai_referral_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by,idem_key,request_sha256,confirm_owner_upload) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,true)",
                    ws,p,id,previewId,preview.configVersionId(),preview.catalogVersionId(),preview.receipt().rawFileSha256(),preview.receipt().declarationSha256(),previewHash,actor,key,requestSha);
            }catch(DataAccessException e){
                if("P0384".equals(sqlState(e)))throw problem(409,STALE);
                throw badStored();
            }
            return findImport(ws,p,id);
        });
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,true);return findPreview(ws,p,actor,id);});}
    Import getImport(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);return findImport(ws,p,id);});}
    History listImports(UUID ws,UUID p,String actor){return in(ws,()->{
        member(ws,p,actor,false);
        // The lifetime preview cap also caps committed imports; a single ordered snapshot avoids count/read races.
        var items=db.query("SELECT "+SUMMARY+JOIN+"WHERE r.workspace_id=? AND r.project_id=? ORDER BY r.created_at DESC,r.id LIMIT 101",this::mapSummary,ws,p);
        return new History(items,items.size());
    });}

    private Preview findPreview(UUID ws,UUID p,String actor,UUID id){
        var rows=db.query("SELECT "+PREVIEW+" FROM s3_ga4_ai_referral_preview p WHERE p.workspace_id=? AND p.project_id=? AND p.created_by=? AND p.id=?",this::mapPreview,ws,p,actor,id);
        if(rows.isEmpty())throw problem(404,NOT_FOUND);return rows.getFirst();
    }
    private Import findImport(UUID ws,UUID p,UUID id){
        var rows=db.query("SELECT "+IMPORT+JOIN+"WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",this::mapImport,ws,p,id);
        if(rows.isEmpty())throw problem(404,NOT_FOUND);return rows.getFirst();
    }
    private Preview mapPreview(ResultSet r,int n)throws SQLException{
        if(!r.getBoolean(12))throw badStored();
        Envelope e=new Envelope(r.getObject(9,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getObject(1,UUID.class),r.getString(2),r.getString(10),instant(r,6),instant(r,7),r.getString(11));
        Receipt receipt=read(r.getString(8));validateDetail(e,receipt);
        return new Preview(e.previewId(),e.previewHash(),e.project(),e.config(),e.catalog(),e.previewCreated(),e.expiry(),receipt);
    }
    private Envelope importEnvelope(ResultSet r)throws SQLException{
        if(!r.getBoolean(17))throw badStored();
        Envelope e=new Envelope(r.getObject(10,UUID.class),r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getString(6),r.getObject(2,UUID.class),r.getString(3),r.getString(11),instant(r,12),instant(r,13),r.getString(16));
        Instant created=instant(r,7);UUID id=r.getObject(1,UUID.class);
        if(id==null||id.equals(e.previewId())||!"COMMITTED".equals(r.getString(8))||!Objects.equals(e.actor(),r.getString(14))
         ||created.isBefore(e.previewCreated())||!created.isBefore(e.expiry())
         ||!requestDigest(e.workspace(),e.project(),e.actor(),e.previewId(),e.previewHash()).equals(r.getString(15)))throw badStored();
        return e;
    }
    private Import mapImport(ResultSet r,int n)throws SQLException{
        Envelope e=importEnvelope(r);Receipt receipt=read(r.getString(9));validateDetail(e,receipt);
        return new Import(r.getObject(1,UUID.class),e.previewId(),e.previewHash(),e.project(),e.config(),e.catalog(),instant(r,7),"COMMITTED",receipt);
    }
    private ImportSummary mapSummary(ResultSet r,int n)throws SQLException{
        Envelope e=importEnvelope(r);
        JsonNode node;
        try{node=json.readTree(r.getString(9));}catch(Exception ex){throw badStored();}
        // Summaries deliberately omit rows, so not an independently usable source. SQL proof still verifies the full receipt.
        if(node==null||!node.isObject()||node.size()!=40||node.has("rows")
          ||!e.workspace().toString().equals(node.path("workspaceId").asText())||!e.project().toString().equals(node.path("projectId").asText())
          ||!e.config().toString().equals(node.path("configVersionId").asText())||!e.catalog().equals(node.path("catalogVersionId").asText())
          ||!e.previewId().toString().equals(node.path("receiptId").asText())||!sha(e.expectedOrigin()).equals(node.path("expectedOriginSha256").asText()))throw badStored();
        try{validateEnvelope(e,Instant.parse(node.path("parsedAt").asText()),node.path("declarationSha256").asText(),node.path("normalizedSha256").asText());}
        catch(RuntimeException ex){throw badStored();}
        return new ImportSummary(r.getObject(1,UUID.class),e.previewId(),e.previewHash(),e.project(),e.config(),e.catalog(),instant(r,7),"COMMITTED",node);
    }
    private static void validateDetail(Envelope e,Receipt receipt){
        try{
            if(!e.workspace().equals(receipt.workspaceId())||!e.project().equals(receipt.projectId())||!e.config().equals(receipt.configVersionId())
              ||!e.catalog().equals(receipt.catalogVersionId())||!e.previewId().equals(receipt.receiptId())||!sha(e.expectedOrigin()).equals(receipt.expectedOriginSha256())
              ||!validDigests(receipt))throw badStored();
            validateEnvelope(e,receipt.parsedAt(),receipt.declarationSha256(),receipt.normalizedSha256());
        }catch(RuntimeException ex){throw badStored();}
    }
    private static void validateEnvelope(Envelope e,Instant parsed,String declaration,String normalized){
        if(!CATALOG.equals(e.catalog())||parsed.isAfter(e.previewCreated())||!Duration.ofMinutes(15).equals(Duration.between(e.previewCreated(),e.expiry()))
          ||!declaration.matches("[0-9a-f]{64}")||!normalized.matches("[0-9a-f]{64}")
          ||!Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-preview-hash-v1",e.workspace(),e.project(),e.config(),e.catalog(),e.previewId(),e.actor(),
                e.previewCreated(),e.expiry(),declaration,normalized).equals(e.previewHash()))throw badStored();
    }
    private static boolean validDigests(Receipt receipt){
        return Ga4AiReferralCsvParser.declarationSha256(receipt).equals(receipt.declarationSha256())&&Ga4AiReferralCsvParser.normalizedSha256(receipt).equals(receipt.normalizedSha256());
    }
    private static String requestDigest(UUID ws,UUID p,String actor,UUID id,String hash){
        return Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-confirm-hash-v1",ws,p,actor,id,hash,true);
    }
    private void lock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){
        var roles=actor==null?List.<String>of():db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,NOT_FOUND);
        if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"WORKSPACE_ACCESS_DENIED");
    }
    private UUID current(UUID ws,UUID p){return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);}
    private String origin(UUID ws,UUID p,UUID config){return db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,config);}
    private <T>T in(UUID ws,Supplier<T> operation){
        Objects.requireNonNull(ws);
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("GA4 AI referral import requires its own transaction");
        try{return tx.execute(s->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
        catch(DataAccessException e){throw badStored();}
    }
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private static Instant instant(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private Receipt read(String value){try{return json.readValue(value,Receipt.class);}catch(Exception e){throw badStored();}}
    private static String sha(String text){return Ga4AiReferralCsvParser.sha256(text.getBytes(StandardCharsets.UTF_8));}
    private static String sqlState(DataAccessException e){return e.getMostSpecificCause() instanceof SQLException sql?sql.getSQLState():null;}
    private static Problem problem(int status,String code){return new Problem(status,code);}
    private static Problem badStored(){return problem(503,UNAVAILABLE);}
}
