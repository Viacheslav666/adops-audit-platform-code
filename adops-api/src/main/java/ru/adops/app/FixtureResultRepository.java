package ru.adops.app;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Internal fixture-only result finalization. No HTTP, source acquisition or public routes. */
@Repository
class FixtureResultRepository {
    private static final Pattern REASON=Pattern.compile("[A-Z0-9_]{1,50}");
    private static final Pattern SOURCE=Pattern.compile("[A-Z0-9_.-]{1,64}");

    record Context(UUID workspaceId, UUID projectId, UUID runId, UUID jobId, long attempt, String ruleId,
                   UUID planId, UUID configId, String catalogVersion, String planHash, String executionMode,
                   String fixtureId, String fixtureRevision, String fixtureSha256, String fixtureLabel) {}

    record Outcome(String status,String verdict,boolean complete,List<String> reasonCodes,
                   List<String> missingSources,List<UUID> evidenceIds) {
        Outcome {
            Objects.requireNonNull(status);Objects.requireNonNull(verdict);
            reasonCodes=codes(reasonCodes,1,REASON);
            missingSources=codes(missingSources,0,SOURCE);
            evidenceIds=List.copyOf(evidenceIds);
            if(evidenceIds.size()>256||Set.copyOf(evidenceIds).size()!=evidenceIds.size())
                throw new IllegalArgumentException("Invalid fixture evidence IDs");
            if(complete&&!missingSources.isEmpty()) throw new IllegalArgumentException("Complete fixture has missing sources");
            boolean valid=switch(status) {
                case "SKIPPED" -> verdict.equals("NO_DATA")&&!complete&&reasonCodes.getFirst().equals("FIXTURE_RULE_UNSUPPORTED");
                case "ERROR" -> verdict.equals("NO_DATA")&&!complete&&reasonCodes.getFirst().equals("FIXTURE_EVALUATION_ERROR");
                case "COMPLETED" -> verdict.equals("FAIL")||(verdict.equals("PASS")&&complete)
                        ||((verdict.equals("PARTIAL")||verdict.equals("NO_DATA"))&&!complete);
                default -> false;
            };
            if(!valid) throw new IllegalArgumentException("Invalid synthetic outcome state");
            if(Set.of("PASS","FAIL","PARTIAL").contains(verdict)&&evidenceIds.isEmpty())
                throw new IllegalArgumentException("Informative synthetic verdict requires evidence");
        }
        private static List<String> codes(List<String> codes,int min,Pattern pattern) {
            codes=List.copyOf(codes);
            if(codes.size()<min||codes.size()>32||Set.copyOf(codes).size()!=codes.size()
                    ||codes.stream().anyMatch(x->!pattern.matcher(x).matches()))
                throw new IllegalArgumentException("Invalid fixture reason/source codes");
            return codes;
        }
    }

    static final class FenceRejected extends IllegalStateException {
        FenceRejected() { super("Fixture result requires current claimed attempt"); }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    FixtureResultRepository(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper json) {
        this.db=db;this.tx=new TransactionTemplate(manager);this.tx.setTimeout(5);this.json=json;
    }

    /** Snapshot trusted context for local evaluation. It may become stale afterwards. */
    Context describe(PlanOnlyQueue.Claim claim) {
        checked(claim);return inTransaction(()->lockContext(claim));
    }

    /**
     * Atomically publish one winning fixture result + its fixture evidence links,
     * job status/event, and terminal parent if no jobs remain. Stale/terminal
     * claim (including exact replay) returns false; no mutation or duplicate.
     */
    boolean finish(PlanOnlyQueue.Claim claim,Outcome outcome) {
        checked(claim);Objects.requireNonNull(outcome);
        try {
            return inTransaction(()->finishInTransaction(claim,outcome));
        } catch(FenceRejected ex) { return false; }
    }

    private static void checked(PlanOnlyQueue.Claim c) {
        Objects.requireNonNull(c);Objects.requireNonNull(c.workspaceId());Objects.requireNonNull(c.runId());
        Objects.requireNonNull(c.jobId());
        if(c.attempt()<1) throw new IllegalArgumentException("Invalid attempt");
    }
    private <T> T inTransaction(Supplier<T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Fixture repository requires its own transaction boundary");
        return Objects.requireNonNull(tx.execute(t->operation.get()));
    }
    private Context lockContext(PlanOnlyQueue.Claim c) {
        db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,c.workspaceId().toString());
        db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);
        // Same order as cancellation, V004 and queue: run then job.
        var runs=db.queryForList("SELECT status FROM s1_run WHERE workspace_id=? AND id=? FOR UPDATE",
                String.class,c.workspaceId(),c.runId());
        if(runs.isEmpty()||!"RUNNING".equals(runs.getFirst())) throw new FenceRejected();
        var rows=db.query("""
            SELECT r.project_id,r.plan_id,r.config_id,r.catalog_version,p.plan_hash,j.rule_id,
              r.execution_mode,r.fixture_id,r.fixture_revision,r.fixture_sha256,r.fixture_label
              FROM s1_run r JOIN s1_plan p ON (p.workspace_id,p.project_id,p.id)=(r.workspace_id,r.project_id,r.plan_id)
              JOIN s1_job j ON (j.workspace_id,j.project_id,j.run_id)=(r.workspace_id,r.project_id,r.id)
             WHERE r.workspace_id=? AND r.id=? AND j.id=? AND j.attempt=? AND j.status='RUNNING'
               AND EXISTS(SELECT 1 FROM s1_job_attempt a WHERE a.workspace_id=j.workspace_id AND a.job_id=j.id
                  AND a.attempt=j.attempt AND a.event='CLAIMED')
             FOR UPDATE OF j
            """,(r,n)->new Context(c.workspaceId(),r.getObject(1,UUID.class),c.runId(),c.jobId(),c.attempt(),
                    r.getString(6),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5),
                    r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11)),
                c.workspaceId(),c.runId(),c.jobId(),c.attempt());
        if(rows.isEmpty()||!Boolean.TRUE.equals(db.queryForObject("""
            SELECT lease_until>clock_timestamp() FROM s1_job WHERE workspace_id=? AND id=?
            """,Boolean.class,c.workspaceId(),c.jobId()))) throw new FenceRejected();
        return rows.getFirst();
    }
    private boolean finishInTransaction(PlanOnlyQueue.Claim c,Outcome o) {
        Context b=lockContext(c);
        if(!"FIXTURE_ONLY".equals(b.executionMode())) throw new IllegalArgumentException("PLAN_ONLY cannot publish fixture outcomes");
        db.update("""
            INSERT INTO s1_fixture_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason_codes,missing_sources)
              VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb)
            """,b.workspaceId(),b.projectId(),b.runId(),b.jobId(),b.attempt(),o.status(),o.verdict(),o.complete(),
                encode(o.reasonCodes()),encode(o.missingSources()));
        for(UUID evidenceId:o.evidenceIds())
            db.update("INSERT INTO s1_fixture_result_evidence(workspace_id,job_id,evidence_id) VALUES(?,?,?)",
                    b.workspaceId(),b.jobId(),evidenceId);
        int updated=db.update("""
            UPDATE s1_job SET status=?,verdict=?,reason=?,lease_until=NULL
            WHERE workspace_id=? AND run_id=? AND id=? AND status='RUNNING' AND attempt=? AND lease_until>clock_timestamp()
            """,o.status(),o.verdict(),o.reasonCodes().getFirst(),b.workspaceId(),b.runId(),b.jobId(),b.attempt());
        if(updated!=1) throw new FenceRejected(); // rolls back result and links
        db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,?,?)",
                b.workspaceId(),b.jobId(),b.attempt(),o.status());
        db.update("""
            UPDATE s1_run r SET status=CASE WHEN NOT EXISTS(
                SELECT 1 FROM s1_job j LEFT JOIN s1_fixture_result f ON (f.workspace_id,f.job_id)=(j.workspace_id,j.id)
                WHERE j.workspace_id=r.workspace_id AND j.run_id=r.id AND
                  (f.job_id IS NULL OR NOT f.complete OR f.verdict NOT IN ('PASS','FAIL')))
              THEN 'COMPLETED' ELSE 'COMPLETED_PARTIAL' END
            WHERE r.workspace_id=? AND r.id=? AND r.execution_mode='FIXTURE_ONLY' AND r.status='RUNNING'
              AND NOT EXISTS(SELECT 1 FROM s1_job j WHERE j.workspace_id=r.workspace_id AND j.run_id=r.id
                AND j.status IN ('QUEUED','RUNNING'))
            """,b.workspaceId(),b.runId());
        return true;
    }
    private String encode(List<String> list) {
        try { return json.writeValueAsString(list); }
        catch(JsonProcessingException ex) { throw new IllegalStateException("Fixture result encoding failed",ex); }
    }
}
