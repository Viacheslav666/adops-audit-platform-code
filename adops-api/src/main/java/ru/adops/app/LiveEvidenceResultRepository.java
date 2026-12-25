package ru.adops.app;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static ru.adops.app.LiveRunRepository.Claim;

/** Stores only server-normalized HTTP observations; body bytes never reach this repository. */
@Repository
class LiveEvidenceResultRepository {
    record Observation(int status,boolean completeBody,boolean tlsVerified,int bodyBytes,String responseSha256,Instant observedAt){}
    record Evidence(UUID id,UUID jobId,String ruleId,String source,String targetUrl,String scopeSha256,int httpStatus,boolean completeBody,boolean tlsVerified,int bodyBytes,String responseBodySha256,String artifactSha256,Instant observedAt,Instant recordedAt,int artifactBytes,String normalizerRevision){}
    private record Terminal(String status,String verdict,String reason,boolean complete){}
    private final JdbcTemplate db;private final TransactionTemplate tx;
    LiveEvidenceResultRepository(JdbcTemplate db,PlatformTransactionManager manager){this.db=db;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    boolean finish(Claim c,UUID dialId,Observation o,String failureReason){
        if(c==null||o!=null&&(dialId==null||o.status()<100||o.status()>599||o.bodyBytes()<0||o.bodyBytes()>1048576||o.responseSha256()==null||!o.responseSha256().matches("[0-9a-f]{64}")||o.observedAt()==null))return false;
        if(o==null&&(failureReason==null||!failureReason.matches("[A-Z0-9_]{1,64}")||List.of("LEASE_EXPIRED","CONSENT_STALE","CANCELLED","LIVE_RULE_UNSUPPORTED").contains(failureReason)))return false;
        try{return in(c.workspaceId(),true,()->{
            db.queryForObject("SELECT s2d_claim(?,?,?,?,?)",Object.class,c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt());
            if(count("SELECT count(*)::int FROM s2_live_run WHERE workspace_id=? AND project_id=? AND id=? AND consent_id=? AND consent_sha256=? AND preview_id=? AND preview_sha256=? AND scope_sha256=?",c.workspaceId(),c.projectId(),c.runId(),c.consentId(),c.consentSha256(),c.previewId(),c.previewSha256(),c.scopeSha256())!=1)return false;
            UUID evidence=null;
            if(o!=null){
                byte[] normalized=db.queryForObject("SELECT s2d_live_artifact_bytes(?,?,?,?,?)",byte[].class,o.status(),o.completeBody(),o.tlsVerified(),o.bodyBytes(),o.responseSha256());
                String sha=db.queryForObject("SELECT encode(sha256(?::bytea),'hex')",String.class,normalized);
                if(count("SELECT count(*)::int FROM s2_live_artifact WHERE workspace_id=? AND project_id=? AND sha256=?",c.workspaceId(),c.projectId(),sha)==0)db.update("INSERT INTO s2_live_artifact(workspace_id,project_id,sha256,artifact_bytes,byte_count,content_type) VALUES(?,?,?,?,?,'application/json')",c.workspaceId(),c.projectId(),sha,normalized,normalized.length);
                evidence=UUID.randomUUID();db.update("""
                    INSERT INTO s2_live_evidence(workspace_id,project_id,run_id,job_id,attempt,id,intent_id,rule_id,source,target_url,scope_sha256,args_sha256,observed_at,normalizer_revision,http_status,complete_body,tls_verified,body_bytes,raw_response_sha256,artifact_sha256)
                    VALUES(?,?,?,?,?,?,?,'M-08','HTTP',?,?,?,?,'http-live-m08-v1',?,?,?,?,?,?)
                    """,c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt(),evidence,dialId,c.targetUrl(),c.scopeSha256(),"0".repeat(64),o.observedAt().atOffset(ZoneOffset.UTC),o.status(),o.completeBody(),o.tlsVerified(),o.bodyBytes(),o.responseSha256(),sha);
            }
            Terminal result=db.queryForObject("""
                INSERT INTO s2_live_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason,evidence_id)
                VALUES(?,?,?,?,?,?,'NO_DATA',false,?,?) RETURNING status,verdict,reason,complete
                """,(r,n)->new Terminal(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4)),c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt(),o==null?"ERROR":"COMPLETED",o==null?failureReason:"HTTP_RESPONSE_UNAVAILABLE",evidence);
            db.update("UPDATE s2_live_job SET status=?,verdict=?,reason=? WHERE workspace_id=? AND id=?",result.status(),result.verdict(),result.reason(),c.workspaceId(),c.jobId());
            boolean complete=result.complete()&&count("SELECT count(*)::int FROM s2_live_job WHERE workspace_id=? AND run_id=? AND (status<>'COMPLETED' OR verdict NOT IN ('PASS','FAIL'))",c.workspaceId(),c.runId())==0;
            db.update("UPDATE s2_live_run SET status=? WHERE workspace_id=? AND id=?",complete?"COMPLETED":"COMPLETED_PARTIAL",c.workspaceId(),c.runId());return true;
        });}catch(DataAccessException e){return false;}
    }
    List<Evidence> evidence(UUID ws,UUID p,UUID run,String actor){return in(ws,false,()->{
        if(count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=?",ws,actor)!=1||count("SELECT count(*)::int FROM s2_live_run WHERE workspace_id=? AND project_id=? AND id=?",ws,p,run)!=1)return List.of();
        return db.query("SELECT e.id,e.job_id,e.rule_id,e.source,e.target_url,e.scope_sha256,e.http_status,e.complete_body,e.tls_verified,e.body_bytes,e.raw_response_sha256,e.artifact_sha256,e.observed_at,e.recorded_at,b.byte_count,e.normalizer_revision FROM s2_live_evidence e JOIN s2_live_artifact b ON (b.workspace_id,b.project_id,b.sha256)=(e.workspace_id,e.project_id,e.artifact_sha256) WHERE e.workspace_id=? AND e.project_id=? AND e.run_id=? ORDER BY e.recorded_at,e.id",(r,n)->new Evidence(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getInt(7),r.getBoolean(8),r.getBoolean(9),r.getInt(10),r.getString(11),r.getString(12),LiveRunRepository.time(r,13),LiveRunRepository.time(r,14),r.getInt(15),r.getString(16)),ws,p,run);
    });}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,boolean live,Supplier<T> operation){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Live evidence owns transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());if(live)db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);return operation.get();}));}
}
