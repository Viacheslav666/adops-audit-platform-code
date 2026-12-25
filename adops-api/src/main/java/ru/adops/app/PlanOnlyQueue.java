package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class PlanOnlyQueue {
    private final JdbcTemplate db;
    public PlanOnlyQueue(JdbcTemplate db) { this.db=db; }
    public record Claim(UUID workspaceId,UUID runId,UUID jobId,long attempt) {}

    private void tenant(UUID ws) { db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString()); }

    @Transactional
    public Optional<Claim> claim(UUID ws) {return claimInternal(ws,false);}
    @Transactional public Optional<Claim> claimPlanOnly(UUID ws){return claimInternal(ws,true);}
    private Optional<Claim> claimInternal(UUID ws,boolean planOnly) {
        tenant(ws);
        // Lock order: run then its job rows. One run per transaction; independent runs scale safely.
        var runs=db.queryForList("""
            SELECT r.id FROM s1_run r
             WHERE r.workspace_id=? AND r.status IN ('QUEUED','RUNNING') AND (NOT ? OR r.execution_mode='PLAN_ONLY')
              AND EXISTS(SELECT 1 FROM s1_job j WHERE j.workspace_id=r.workspace_id AND j.run_id=r.id
                AND (j.status='QUEUED' OR (j.status='RUNNING' AND j.lease_until<=now())))
             ORDER BY r.created_at,r.id LIMIT 1 FOR UPDATE SKIP LOCKED
            """,UUID.class,ws,planOnly);
        if(runs.isEmpty()) return Optional.empty();
        UUID runId=runs.getFirst();
        var rows=db.query("""
              SELECT id,attempt FROM s1_job
              WHERE workspace_id=? AND run_id=? AND
                (status='QUEUED' OR (status='RUNNING' AND lease_until<=now()))
              ORDER BY ordinal LIMIT 1 FOR UPDATE SKIP LOCKED
              """,(r,n)->new Claim(ws,runId,r.getObject(1,UUID.class),r.getLong(2)+1),ws,runId);
        if(rows.isEmpty()) return Optional.empty();
        Claim c=rows.getFirst();
        db.update("UPDATE s1_run SET status='RUNNING' WHERE workspace_id=? AND id=? AND status='QUEUED'",ws,runId);
        db.update("UPDATE s1_job SET status='RUNNING',attempt=?,lease_until=now()+interval '30 seconds' WHERE workspace_id=? AND id=?",c.attempt(),ws,c.jobId());
        db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,?,'CLAIMED')",ws,c.jobId(),c.attempt());
        return Optional.of(c);
    }

    @Transactional
    public boolean skipUnsupported(Claim c) {
        tenant(c.workspaceId());
        var runStatus=db.queryForList("SELECT status FROM s1_run WHERE workspace_id=? AND id=? FOR UPDATE",String.class,c.workspaceId(),c.runId());
        if(runStatus.isEmpty() || !runStatus.getFirst().equals("RUNNING")) return false;
        int updated=db.update("""
             UPDATE s1_job SET status='SKIPPED',verdict='NO_DATA',reason='AUDIT_EXECUTION_NOT_IMPLEMENTED',lease_until=NULL
             WHERE workspace_id=? AND run_id=? AND id=? AND status='RUNNING' AND attempt=? AND lease_until>now()
             """,c.workspaceId(),c.runId(),c.jobId(),c.attempt());
        if(updated!=1) return false;
        db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,?,'SKIPPED')",c.workspaceId(),c.jobId(),c.attempt());
        db.update("""
             UPDATE s1_run SET status='COMPLETED_PARTIAL' WHERE workspace_id=? AND id=? AND status='RUNNING'
               AND NOT EXISTS(SELECT 1 FROM s1_job WHERE workspace_id=? AND run_id=? AND status IN ('QUEUED','RUNNING'))
             """,c.workspaceId(),c.runId(),c.workspaceId(),c.runId());
        return true;
    }
}

