package ru.adops.app;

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

/** Separate bounded LIVE_HTTP_ONLY queue. One claim, no automatic network retries. */
@Repository
class LiveRunRepository {
    record Run(UUID id,UUID workspaceId,UUID projectId,UUID consentId,String consentSha256,UUID previewId,String previewSha256,String scopeSha256,String mode,String status,int selected,Instant createdAt,Instant startedAt,Instant finishedAt){}
    record Job(UUID id,String ruleId,int ordinal,String targetUrl,String evaluatorRevision,String status,long attempt,String verdict,String reason,Boolean complete,UUID evidenceId){}
    record RunSnapshot(Run run,List<Job> jobs){RunSnapshot{jobs=List.copyOf(jobs);}}
    record Claim(UUID workspaceId,UUID projectId,UUID runId,UUID jobId,long attempt,UUID consentId,String consentSha256,UUID previewId,String previewSha256,String scopeSha256,String ruleId,String targetUrl,Instant leaseUntil){}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String RUN="id,workspace_id,project_id,consent_id,consent_sha256,preview_id,preview_sha256,scope_sha256,mode,status,selected,created_at,started_at,finished_at";
    private final JdbcTemplate db;private final TransactionTemplate tx;private final LivePilotGate gate;
    LiveRunRepository(JdbcTemplate db,PlatformTransactionManager manager){this(db,manager,null);}
    @org.springframework.beans.factory.annotation.Autowired LiveRunRepository(JdbcTemplate db,PlatformTransactionManager manager,LivePilotGate gate){this.db=db;this.gate=gate;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    Run launch(UUID ws,UUID p,String actor,UUID consentId,String hash,String key){
        if(consentId==null||hash==null||!hash.matches("[0-9a-f]{64}")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_LAUNCH");
        return in(ws,true,()->{
            ownerLock(ws,p,actor);
            var existing=db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND project_id=? AND idem_key=?",this::run,ws,p,key);
            if(!existing.isEmpty()){Run r=existing.getFirst();if(!r.consentId().equals(consentId)||!r.consentSha256().equals(hash))throw problem(409,"IDEMPOTENCY_CONFLICT");return r;}
            if(count("SELECT count(*)::int FROM s2_live_run WHERE workspace_id=? AND project_id=? AND consent_id=?",ws,p,consentId)>0)throw problem(409,"CONSENT_ALREADY_USED");
            var revisions=db.queryForList("SELECT v.quota_revision FROM s2_live_consent c JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(c.workspace_id,c.project_id,c.preview_id) WHERE c.workspace_id=? AND c.project_id=? AND c.id=?",String.class,ws,p,consentId);
            if(revisions.contains(LiveV6Policy.REVISION)){try{LiveV6Fence.enableForLaunch(db,gate,ws,p,actor);}catch(IllegalArgumentException denied){throw problem(409,"LIVE_CONSENT_BLOCKED");}}
            try{return Objects.requireNonNull(db.queryForObject("""
                INSERT INTO s2_live_run(workspace_id,project_id,id,consent_id,consent_sha256,preview_id,preview_sha256,scope_sha256,created_by,idem_key,body_sha256,status,selected)
                SELECT c.workspace_id,c.project_id,?,c.id,?,c.preview_id,c.preview_sha256,v.scope_sha256,?,?,?,'QUEUED',1
                FROM s2_live_consent c JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(c.workspace_id,c.project_id,c.preview_id)
                WHERE (c.workspace_id,c.project_id,c.id)=(?,?,?) RETURNING
                """+RUN,this::run,UUID.randomUUID(),hash,actor,key,"0".repeat(64),ws,p,consentId));}
            catch(DataAccessException e){throw problem(409,"LIVE_CONSENT_BLOCKED");}
        });
    }
    Optional<Claim> claim(UUID ws){return claim(ws,null);}
    Optional<Claim> claim(UUID ws,UUID project){return in(ws,true,()->{
        // Reap at most one stale run per poll; never retry a dispatched attempt.
        var candidates=db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND (?::uuid IS NULL OR project_id=?::uuid) AND status IN ('QUEUED','RUNNING') AND EXISTS(SELECT 1 FROM s2_live_preview v WHERE (v.workspace_id,v.project_id,v.id)=(s2_live_run.workspace_id,s2_live_run.project_id,s2_live_run.preview_id) AND v.quota_revision='live-http-pilot-v1') ORDER BY created_at,id LIMIT 32",this::run,ws,project,project);
        for(Run candidate:candidates){
            UUID p=candidate.projectId();db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);
            Run r=locked(ws,p,candidate.id());if(r==null||!List.of("QUEUED","RUNNING").contains(r.status()))continue;
            var current=Boolean.TRUE.equals(db.queryForObject("SELECT s2d_consent_is_current(?,?,?)",Boolean.class,ws,p,r.consentId()));
            if(!current){terminalWithoutObservation(r,"CONSENT_STALE",false);return Optional.empty();}
            if(r.status().equals("RUNNING")){
                if(count("SELECT count(*)::int FROM s2_live_job WHERE workspace_id=? AND run_id=? AND status='RUNNING' AND lease_until<=clock_timestamp()",ws,r.id())>0){terminalWithoutObservation(r,"LEASE_EXPIRED",false);return Optional.empty();}
                continue;
            }
            db.update("UPDATE s2_live_run SET status='RUNNING' WHERE workspace_id=? AND id=?",ws,r.id());
            var rows=db.query("UPDATE s2_live_job SET status='RUNNING' WHERE workspace_id=? AND run_id=? AND status='QUEUED' RETURNING id,attempt,rule_id,target_url,lease_until",(x,n)->new Claim(ws,p,r.id(),x.getObject(1,UUID.class),x.getLong(2),r.consentId(),r.consentSha256(),r.previewId(),r.previewSha256(),r.scopeSha256(),x.getString(3),x.getString(4),time(x,5)),ws,r.id());
            if(rows.size()!=1)throw new IllegalStateException("Expected exactly one pilot job");return Optional.of(rows.getFirst());
        }
        return Optional.empty();
    });}
    Run cancel(UUID ws,UUID p,UUID id,String actor){return in(ws,false,()->{ownerLock(ws,p,actor);db.queryForObject("SELECT set_config('adops.live_actor',?,true)",String.class,actor);Run r=locked(ws,p,id);if(r==null)throw problem(404,"RUN_NOT_FOUND");if(!List.of("QUEUED","RUNNING").contains(r.status()))return r;terminalWithoutObservation(r,"CANCELLED",true);return Objects.requireNonNull(locked(ws,p,id));});}
    Optional<Run> get(UUID ws,UUID p,UUID id,String actor){return in(ws,false,()->{member(ws,p,actor,false);return db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND project_id=? AND id=?",this::run,ws,p,id).stream().findFirst();});}
    List<Run> list(UUID ws,UUID p,String actor){return in(ws,false,()->{member(ws,p,actor,false);return db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id",this::run,ws,p);});}
    List<Job> jobs(UUID ws,UUID p,UUID id,String actor){return in(ws,false,()->{member(ws,p,actor,false);return readJobs(ws,p,id);});}
    Optional<RunSnapshot> snapshot(UUID ws,UUID p,UUID id,String actor){return in(ws,false,()->{member(ws,p,actor,false);db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);Run r=locked(ws,p,id);return r==null?Optional.empty():Optional.of(new RunSnapshot(r,readJobs(ws,p,id)));});}
    Optional<Run> replay(UUID ws,UUID p,String actor,UUID consentId,String hash,String key){if(consentId==null||hash==null||key==null)return Optional.empty();return in(ws,false,()->{member(ws,p,actor,true);var rows=db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND project_id=? AND idem_key=?",this::run,ws,p,key);if(rows.isEmpty())return Optional.empty();Run r=rows.getFirst();if(!r.consentId().equals(consentId)||!r.consentSha256().equals(hash))throw problem(409,"IDEMPOTENCY_CONFLICT");return Optional.of(r);});}
    private List<Job> readJobs(UUID ws,UUID p,UUID id){return db.query("SELECT j.id,j.rule_id,j.ordinal,j.target_url,j.evaluator_revision,j.status,j.attempt,j.verdict,j.reason,r.complete,r.evidence_id FROM s2_live_job j LEFT JOIN s2_live_result r ON (r.workspace_id,r.job_id)=(j.workspace_id,j.id) WHERE j.workspace_id=? AND j.project_id=? AND j.run_id=? ORDER BY j.ordinal",(x,n)->new Job(x.getObject(1,UUID.class),x.getString(2),x.getInt(3),x.getString(4),x.getString(5),x.getString(6),x.getLong(7),x.getString(8),x.getString(9),x.getObject(10,Boolean.class),x.getObject(11,UUID.class)),ws,p,id);}
    private void terminalWithoutObservation(Run r,String reason,boolean cancel){String status=cancel?"CANCELLED":"ERROR";
        db.update("""
          INSERT INTO s2_live_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason)
          SELECT workspace_id,project_id,run_id,id,attempt,?,'NO_DATA',false,? FROM s2_live_job WHERE workspace_id=? AND run_id=? AND status IN ('QUEUED','RUNNING')
          """,status,reason,r.workspaceId(),r.id());
        db.update("UPDATE s2_live_job SET status=?,verdict='NO_DATA',reason=? WHERE workspace_id=? AND run_id=? AND status IN ('QUEUED','RUNNING')",status,reason,r.workspaceId(),r.id());
        db.update("UPDATE s2_live_run SET status=? WHERE workspace_id=? AND id=?",cancel?"CANCELLED":"COMPLETED_PARTIAL",r.workspaceId(),r.id());
    }
    private Run locked(UUID ws,UUID p,UUID id){return db.query("SELECT "+RUN+" FROM s2_live_run WHERE workspace_id=? AND project_id=? AND id=? FOR UPDATE",this::run,ws,p,id).stream().findFirst().orElse(null);}
    private Run run(ResultSet r,int n)throws SQLException{return new Run(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getObject(6,UUID.class),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getInt(11),time(r,12),time(r,13),time(r,14));}
    private void ownerLock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,boolean live,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Live queue owns short transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);if(live)db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);return operation.get();}));}
    static Instant time(ResultSet r,int i)throws SQLException{var t=r.getObject(i,OffsetDateTime.class);return t==null?null:t.toInstant();}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
