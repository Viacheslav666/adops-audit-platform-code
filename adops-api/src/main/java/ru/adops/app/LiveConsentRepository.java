package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.math.BigDecimal;

/** Server-derived immutable preview and one-use consent. No external operation or dispatch. */
@Repository
class LiveConsentRepository {
    record ProofBinding(UUID claimId,UUID attemptId,Instant validUntil,String receiptSha256){}
    record RulePolicy(String ruleId,List<String> targetUrls,String evaluatorRevision,List<String> requiredSources,boolean expectedMissing){RulePolicy{targetUrls=List.copyOf(targetUrls);requiredSources=List.copyOf(requiredSources);}}
    record Preview(UUID id,UUID workspaceId,UUID projectId,UUID draftId,String draftSha256,UUID scopeVersionId,String scopeSha256,UUID configVersionId,String catalogVersion,List<ProofBinding> proofBindings,List<RulePolicy> rulePolicy,String missingUrl,boolean expectedMissing,String quotaRevision,String previewSha256,String owner,Instant createdAt,Instant expiresAt){
        Preview{proofBindings=List.copyOf(proofBindings);rulePolicy=List.copyOf(rulePolicy);}
        int maxHttp(){return 32;}int maxDnsWire(){return 64;}int maxBodyBytes(){return 4194304;}int maxExchangeBytes(){return 1048576;}int maxHeaderBytes(){return 32768;}int maxRedirects(){return 3;}int maxConcurrency(){return 1;}int totalTimeoutMs(){return 120000;}int walkTimeoutMs(){return 30000;}int expectedHttp(){return 1;}int expectedDnsWire(){return 2;}long costMinor(){return 0;}String currency(){return "USD";}boolean followRedirects(){return false;}
    }
    record Consent(UUID id,UUID workspaceId,UUID projectId,UUID previewId,String previewSha256,String approvedBy,Instant approvedAt,Instant expiresAt,String consentSha256){}
    record Revocation(UUID consentId,String revokedBy,Instant revokedAt){}
    record ConsentState(Consent consent,String status,Revocation revocation){}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    static final String PREVIEW_COLUMNS="id,workspace_id,project_id,draft_id,draft_sha256,scope_version_id,scope_sha256,config_id,catalog_version,proof_bindings::text,rule_policy::text,missing_url,expected_missing,quota_revision,preview_sha256,owner,created_at,expires_at";
    static final String CONSENT_COLUMNS="id,workspace_id,project_id,preview_id,preview_sha256,approved_by,approved_at,expires_at,consent_sha256";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    LiveConsentRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this.db=db;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    Preview preview(UUID ws,UUID p,String actor,UUID draftId,String missingUrl,boolean confirmKnownMissing){
        if(draftId==null||missingUrl==null||missingUrl.length()>4096||!confirmKnownMissing)throw problem(400,"M08_MISSING_ASSERTION_REQUIRED");
        return in(ws,()->{
            ownerLock(ws,p,actor);
            if(count("SELECT count(*)::int FROM s2_future_audit_draft WHERE workspace_id=? AND project_id=? AND id=?",ws,p,draftId)!=1)throw problem(404,"DRAFT_NOT_FOUND");
            try{return Objects.requireNonNull(db.queryForObject("""
                INSERT INTO s2_live_preview(workspace_id,project_id,id,draft_id,draft_sha256,scope_version_id,scope_sha256,config_id,catalog_version,proof_bindings,rule_policy,missing_url,expected_missing,preview_sha256,owner,expires_at)
                SELECT workspace_id,project_id,?,id,draft_sha256,scope_version_id,scope_sha256,config_id,catalog_version,'[]','[]',?,true,?, ?,clock_timestamp()+interval '5 minutes'
                FROM s2_future_audit_draft WHERE workspace_id=? AND project_id=? AND id=? RETURNING
                """+PREVIEW_COLUMNS,this::mapPreview,UUID.randomUUID(),missingUrl,"0".repeat(64),actor,ws,p,draftId));}
            catch(DataAccessException e){throw translate(e,"PREVIEW_BLOCKED");}
        });
    }
    Consent approve(UUID ws,UUID p,String actor,UUID previewId,String previewHash){
        if(previewId==null||previewHash==null||!previewHash.matches("[0-9a-f]{64}"))throw problem(400,"INVALID_PREVIEW_HASH");
        return in(ws,()->{
            ownerLock(ws,p,actor);Preview v=getPreviewCurrentRecord(ws,p,previewId);
            if(!v.previewSha256().equals(previewHash)||!v.owner().equals(actor))throw problem(409,"PREVIEW_HASH_MISMATCH");
            var old=db.query("SELECT "+CONSENT_COLUMNS+" FROM s2_live_consent WHERE workspace_id=? AND project_id=? AND preview_id=?",this::mapConsent,ws,p,previewId);
            if(!old.isEmpty())return old.getFirst();
            try{return Objects.requireNonNull(db.queryForObject("""
                INSERT INTO s2_live_consent(workspace_id,project_id,id,preview_id,preview_sha256,approved_by,expires_at,consent_sha256)
                VALUES(?,?,?,?,?,?,clock_timestamp()+interval '30 minutes',?) RETURNING
                """+CONSENT_COLUMNS,this::mapConsent,ws,p,UUID.randomUUID(),previewId,previewHash,actor,"0".repeat(64)));}
            catch(DataAccessException e){throw translate(e,"CONSENT_BLOCKED");}
        });
    }
    ConsentState revoke(UUID ws,UUID p,String actor,UUID consentId){return in(ws,()->{ownerLock(ws,p,actor);Consent c=getConsentRecord(ws,p,consentId);db.update("INSERT INTO s2_live_consent_revocation(workspace_id,project_id,consent_id,revoked_by) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",ws,p,consentId,actor);return state(c);});}
    Optional<Preview> getPreview(UUID ws,UUID p,UUID id,String actor){return in(ws,()->{member(ws,p,actor,false);return db.query("SELECT "+PREVIEW_COLUMNS+" FROM s2_live_preview WHERE workspace_id=? AND project_id=? AND id=?",this::mapPreview,ws,p,id).stream().findFirst();});}
    List<ConsentState> listConsents(UUID ws,UUID p,String actor){return in(ws,()->{member(ws,p,actor,false);return db.query("SELECT "+CONSENT_COLUMNS+" FROM s2_live_consent WHERE workspace_id=? AND project_id=? ORDER BY approved_at DESC,id",this::mapConsent,ws,p).stream().map(this::state).toList();});}
    Consent validateCurrent(UUID ws,UUID p,UUID id){return in(ws,()->{db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);try{return Objects.requireNonNull(db.queryForObject("SELECT "+CONSENT_COLUMNS+" FROM s2d_current_consent(?,?,?)",this::mapConsent,ws,p,id));}catch(DataAccessException e){throw translate(e,"CONSENT_BLOCKED");}});}
    private ConsentState state(Consent c){var r=db.query("SELECT consent_id,revoked_by,revoked_at FROM s2_live_consent_revocation WHERE workspace_id=? AND project_id=? AND consent_id=?",(x,n)->new Revocation(x.getObject(1,UUID.class),x.getString(2),time(x,3)),c.workspaceId(),c.projectId(),c.id()).stream().findFirst().orElse(null);return new ConsentState(c,r!=null?"REVOKED":c.expiresAt().isAfter(db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant())?"APPROVED":"EXPIRED",r);}
    private Preview getPreviewCurrentRecord(UUID ws,UUID p,UUID id){var rows=db.query("SELECT "+PREVIEW_COLUMNS+" FROM s2_live_preview WHERE workspace_id=? AND project_id=? AND id=?",this::mapPreview,ws,p,id);if(rows.isEmpty())throw problem(404,"PREVIEW_NOT_FOUND");return rows.getFirst();}
    private Consent getConsentRecord(UUID ws,UUID p,UUID id){var rows=db.query("SELECT "+CONSENT_COLUMNS+" FROM s2_live_consent WHERE workspace_id=? AND project_id=? AND id=?",this::mapConsent,ws,p,id);if(rows.isEmpty())throw problem(404,"CONSENT_NOT_FOUND");return rows.getFirst();}
    Preview mapPreview(ResultSet r,int n)throws SQLException{return new Preview(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getObject(6,UUID.class),r.getString(7),r.getObject(8,UUID.class),r.getString(9),proofs(r.getString(10)),policy(r.getString(11)),r.getString(12),r.getBoolean(13),r.getString(14),r.getString(15),r.getString(16),time(r,17),time(r,18));}
    Consent mapConsent(ResultSet r,int n)throws SQLException{return new Consent(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getString(6),time(r,7),time(r,8),r.getString(9));}
    private List<ProofBinding> proofs(String data){try{var out=new ArrayList<ProofBinding>();for(JsonNode j:json.readTree(data)){BigDecimal epoch=j.get("validUntil").decimalValue();long sec=epoch.longValue();long nano=epoch.subtract(BigDecimal.valueOf(sec)).movePointRight(9).longValue();out.add(new ProofBinding(UUID.fromString(j.get("claimId").asText()),UUID.fromString(j.get("attemptId").asText()),Instant.ofEpochSecond(sec,nano),j.get("receiptSha256").asText()));}return out;}catch(Exception e){throw new IllegalStateException("Stored proof bindings invalid",e);}}
    private List<RulePolicy> policy(String data){try{var out=new ArrayList<RulePolicy>();for(JsonNode j:json.readTree(data)){var urls=new ArrayList<String>();j.get("targetUrls").forEach(v->urls.add(v.asText()));var sources=new ArrayList<String>();j.get("requiredSources").forEach(v->sources.add(v.asText()));out.add(new RulePolicy(j.get("ruleId").asText(),urls,j.get("evaluatorRevision").asText(),sources,j.path("expectedMissing").asBoolean()||j.path("policy").path("confirmKnownMissing").asBoolean()));}return out;}catch(Exception e){throw new IllegalStateException("Stored rule policy invalid",e);}}
    private void ownerLock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Consent repository owns short transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);return operation.get();}));}
    private static Instant time(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private static Problem problem(int status,String code){return new Problem(status,code);}
    private static Problem translate(DataAccessException ex,String fallback){String s=Objects.toString(ex.getMostSpecificCause().getMessage(),"");if(s.contains("controlled ownership required"))return problem(409,"CONTROLLED_PROOF_REQUIRED");if(s.contains("target outside exact scope"))return problem(400,"TARGET_OUT_OF_SCOPE");if(s.contains("M-08 explicit"))return problem(400,"M08_MISSING_ASSERTION_REQUIRED");if(s.contains("stale")||s.contains("revoked"))return problem(409,fallback);return problem(409,fallback);}
}
