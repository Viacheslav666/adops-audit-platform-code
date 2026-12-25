package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.dao.DataAccessException;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.Receipt;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Redacted owner-uploaded pinned Lighthouse report persistence. No transport/provider access. */
@Repository
class LighthouseReportImportRepository {
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,Instant expiresAt,Receipt receipt){@Override public String toString(){return "LighthouseReportPreview[redacted]";}}
    record Import(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,String status,Receipt receipt){@Override public String toString(){return "LighthouseReportImport[redacted]";}}
    record ImportSummary(UUID importId,UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,String status,JsonNode receipt){@Override public String toString(){return "LighthouseReportImportSummary[redacted]";}}
    record History(List<ImportSummary> items,int total){History{items=List.copyOf(items);}}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String PREVIEW="id,preview_hash,project_id,config_version_id,created_at,expires_at,receipt::text";
    private static final String IMPORT="r.id,r.preview_id,r.preview_hash,r.project_id,p.config_version_id,r.created_at,p.receipt::text";
    private static final String SUMMARY="r.id,r.preview_id,r.preview_hash,r.project_id,p.config_version_id,r.created_at,(p.receipt||jsonb_build_object('audits',(SELECT jsonb_agg(a.value-'items' ORDER BY a.ord) FROM jsonb_array_elements(p.receipt->'audits') WITH ORDINALITY a(value,ord))))::text";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    LighthouseReportImportRepository(JdbcTemplate db,ObjectMapper mapper,PlatformTransactionManager manager){
        this.db=db;this.json=mapper.copy().findAndRegisterModules().setSerializationInclusion(JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }

    Preview preview(UUID ws,UUID p,String actor,UUID expectedConfig,String expectedDomain,Receipt receipt){
        if(expectedConfig==null||expectedDomain==null||receipt==null||!ws.equals(receipt.workspaceId())||!p.equals(receipt.projectId())||!expectedConfig.equals(receipt.configVersionId())||!expectedDomain.equals(receipt.expectedDomain())||!LighthouseNativeReportParser.normalizedSha(receipt).equals(receipt.normalizedSha256()))throw problem(400,"INVALID_LIGHTHOUSE_RECEIPT");
        return in(ws,()->{
            lock(ws,p,actor);
            if(!expectedConfig.equals(current(ws,p))||!expectedDomain.equals(domain(ws,p,expectedConfig)))throw problem(409,"LIGHTHOUSE_PREVIEW_STALE");
            if(count("SELECT count(*)::int FROM s3_lighthouse_report_preview WHERE workspace_id=? AND project_id=?",ws,p)>=100)throw problem(409,"LIGHTHOUSE_PREVIEW_LIMIT");
            if(count("SELECT count(*)::int FROM s3_lighthouse_report_preview WHERE workspace_id=? AND project_id=? AND created_at>clock_timestamp()-interval '1 hour'",ws,p)>=10)throw problem(429,"LIGHTHOUSE_PREVIEW_RATE_LIMIT");
            try{return db.queryForObject("INSERT INTO s3_lighthouse_report_preview(workspace_id,project_id,id,config_version_id,catalog_version,created_by,expected_domain,receipt,preview_hash,raw_file_sha256,confirm_existing_owner_report,expires_at) VALUES(?,?,?,?,?,?,?,?::jsonb,?,?,true,clock_timestamp()) RETURNING "+PREVIEW,this::mapPreview,ws,p,UUID.randomUUID(),expectedConfig,receipt.catalogVersionId(),actor,expectedDomain,write(receipt),receipt.normalizedSha256(),receipt.rawFileSha256());}
            catch(org.springframework.dao.DataAccessException e){
                Throwable cause=e.getMostSpecificCause();
                if(cause instanceof SQLException sql && ("P0001".equals(sql.getSQLState())||sql.getSQLState()!=null&&(sql.getSQLState().startsWith("22")||sql.getSQLState().startsWith("23"))))throw problem(400,"INVALID_LIGHTHOUSE_RECEIPT");
                throw e;
            }
        });
    }
    Import confirm(UUID ws,UUID p,String actor,UUID previewId,String previewHash,String key){
        if(previewId==null||previewHash==null||!previewHash.matches("[0-9a-f]{64}")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_LIGHTHOUSE_CONFIRMATION");
        return in(ws,()->{
            lock(ws,p,actor);
            var prior=db.query("SELECT id,preview_id,preview_hash FROM s3_lighthouse_report_import WHERE workspace_id=? AND project_id=? AND created_by=? AND idem_key=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3)),ws,p,actor,key);
            if(!prior.isEmpty()){Prior r=prior.getFirst();if(!previewId.equals(r.previewId())||!previewHash.equals(r.hash()))throw problem(409,"IDEMPOTENCY_CONFLICT");return findImport(ws,p,r.id());}
            Preview preview=findPreview(ws,p,actor,previewId);
            if(!preview.previewHash().equals(previewHash))throw problem(409,"LIGHTHOUSE_PREVIEW_MISMATCH");
            if(!preview.expiresAt().isAfter(now())||!preview.configVersionId().equals(current(ws,p)))throw problem(409,"LIGHTHOUSE_PREVIEW_STALE");
            if(count("SELECT count(*)::int FROM s3_lighthouse_report_import WHERE workspace_id=? AND project_id=? AND preview_id=?",ws,p,previewId)>0)throw problem(409,"LIGHTHOUSE_PREVIEW_ALREADY_CONFIRMED");
            if(count("SELECT count(*)::int FROM s3_lighthouse_report_import WHERE workspace_id=? AND project_id=? AND config_version_id=? AND raw_file_sha256=?",ws,p,preview.configVersionId(),preview.receipt().rawFileSha256())>0)throw problem(409,"LIGHTHOUSE_FILE_ALREADY_IMPORTED");
            UUID id=UUID.randomUUID();
            try{db.update("INSERT INTO s3_lighthouse_report_import(workspace_id,project_id,id,preview_id,preview_hash,created_by,idem_key,request_sha256,config_version_id,raw_file_sha256,confirm_owner_upload) VALUES(?,?,?,?,?,?,?,?,?,?,true)",ws,p,id,previewId,previewHash,actor,key,"0".repeat(64),preview.configVersionId(),preview.receipt().rawFileSha256());}
            catch(DataAccessException e){if(e.getMostSpecificCause() instanceof SQLException sql&&"P0001".equals(sql.getSQLState()))throw problem(409,"LIGHTHOUSE_PREVIEW_STALE");throw e;}
            return findImport(ws,p,id);
        });
    }
    private record Prior(UUID id,UUID previewId,String hash){}
    Preview getPreview(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,true);return findPreview(ws,p,actor,id);});}
    Import getImport(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);return findImport(ws,p,id);});}
    History listImports(UUID ws,UUID p,String actor){return in(ws,()->{
        member(ws,p,actor,false);
        int total=count("SELECT count(*)::int FROM s3_lighthouse_report_import WHERE workspace_id=? AND project_id=?",ws,p);
        var items=db.query("SELECT "+SUMMARY+" FROM s3_lighthouse_report_import r JOIN s3_lighthouse_report_preview p ON (r.workspace_id,r.project_id,r.preview_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? ORDER BY r.created_at DESC,r.id LIMIT 100",this::mapSummary,ws,p);
        return new History(items,total);
    });}
    private Preview findPreview(UUID ws,UUID p,String actor,UUID id){var rows=db.query("SELECT "+PREVIEW+" FROM s3_lighthouse_report_preview WHERE workspace_id=? AND project_id=? AND created_by=? AND id=?",this::mapPreview,ws,p,actor,id);if(rows.isEmpty())throw problem(404,"LIGHTHOUSE_PREVIEW_NOT_FOUND");return rows.getFirst();}
    private Import findImport(UUID ws,UUID p,UUID id){var rows=db.query("SELECT "+IMPORT+" FROM s3_lighthouse_report_import r JOIN s3_lighthouse_report_preview p ON (r.workspace_id,r.project_id,r.preview_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",this::mapImport,ws,p,id);if(rows.isEmpty())throw problem(404,"LIGHTHOUSE_IMPORT_NOT_FOUND");return rows.getFirst();}
    private Preview mapPreview(ResultSet r,int n)throws SQLException{return new Preview(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getObject(4,UUID.class),instant(r,5),instant(r,6),read(r.getString(7)));}
    private Import mapImport(ResultSet r,int n)throws SQLException{return new Import(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getObject(4,UUID.class),r.getObject(5,UUID.class),instant(r,6),"COMMITTED",read(r.getString(7)));}
    private ImportSummary mapSummary(ResultSet r,int n)throws SQLException{return new ImportSummary(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getObject(4,UUID.class),r.getObject(5,UUID.class),instant(r,6),"COMMITTED",readSummary(r.getString(7)));}
    private JsonNode readSummary(String value){try{return json.readTree(value);}catch(Exception e){throw problem(500,"INVALID_STORED_LIGHTHOUSE_RECEIPT");}}
    private void lock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){
        var roles=actor==null?List.<String>of():db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,"PROJECT_NOT_FOUND");
        if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"WORKSPACE_ACCESS_DENIED");
    }
    private UUID current(UUID ws,UUID p){return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);}
    private String domain(UUID ws,UUID p,UUID config){return db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,config);}
    private <T>T in(UUID ws,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("GSC import needs its own transaction");return tx.execute(s->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private static Instant instant(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private String write(Receipt receipt){try{return json.writeValueAsString(receipt);}catch(Exception e){throw problem(400,"INVALID_LIGHTHOUSE_RECEIPT");}}
    private Receipt read(String value){try{return json.readValue(value,Receipt.class);}catch(Exception e){throw problem(500,"INVALID_STORED_LIGHTHOUSE_RECEIPT");}}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
