package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Internal fixture metadata only. Not a blob store, scanner, verdict writer or public API. */
@Repository
class EvidenceRepository {
    static final long MAX_ARTIFACT_BYTES=4L*1024*1024;
    private static final Pattern SHA=Pattern.compile("[0-9a-f]{64}");
    private static final Pattern REVISION=Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");

    enum Source { FIXTURE_HTTP, FIXTURE_TLS }
    enum ArtifactType { JSON, TEXT, HTML, XML, BINARY, X509 }

    record Draft(UUID probeId, UUID evidenceId, Source source, Instant observedAt, Instant fetchedAt,
                 String scopeSha256, String argsSha256, String observationSha256, String normalizerRevision,
                 String artifactSha256, ArtifactType artifactType, long artifactBytes) {
        Draft {
            Objects.requireNonNull(probeId); Objects.requireNonNull(evidenceId);
            Objects.requireNonNull(source); Objects.requireNonNull(artifactType);
            // PostgreSQL timestamp precision is microseconds. Canonicalize before replay comparison.
            observedAt=Objects.requireNonNull(observedAt).truncatedTo(ChronoUnit.MICROS);
            fetchedAt=Objects.requireNonNull(fetchedAt).truncatedTo(ChronoUnit.MICROS);
            if(observedAt.isAfter(fetchedAt)||observedAt.isBefore(Instant.EPOCH)||fetchedAt.isAfter(Instant.parse("9999-12-31T23:59:59Z")))
                throw new IllegalArgumentException("Invalid fixture evidence times");
            for(String s:new String[]{scopeSha256,argsSha256,observationSha256,artifactSha256})
                if(s==null||!SHA.matcher(s).matches()) throw new IllegalArgumentException("Invalid fixture evidence digest");
            if(normalizerRevision==null||!REVISION.matcher(normalizerRevision).matches())
                throw new IllegalArgumentException("Invalid normalizer revision");
            if(artifactBytes<0||artifactBytes>MAX_ARTIFACT_BYTES)
                throw new IllegalArgumentException("Invalid artifact byte length");
        }
    }

    record Binding(UUID workspaceId, UUID projectId, UUID runId, UUID jobId, long attempt,
                   String ruleId, UUID planId, UUID configId, String catalogVersion, String planHash) {}
    record Stored(Binding binding, Draft draft, Instant recordedAt) {}

    static final class FenceRejected extends IllegalStateException {
        FenceRejected() { super("Fixture evidence requires a current claimed attempt"); }
    }
    static final class ReplayConflict extends IllegalStateException {
        ReplayConflict() { super("Fixture evidence identifier already has different immutable metadata"); }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    EvidenceRepository(JdbcTemplate db,PlatformTransactionManager manager) {
        this.db=db; this.tx=new TransactionTemplate(manager); this.tx.setTimeout(5);
    }

    Stored append(PlanOnlyQueue.Claim claim,Draft draft) {
        Objects.requireNonNull(claim);Objects.requireNonNull(draft);
        Objects.requireNonNull(claim.workspaceId()); Objects.requireNonNull(claim.runId()); Objects.requireNonNull(claim.jobId());
        if(claim.attempt()<1) throw new FenceRejected();
        // This method owns a short DB transaction; callers cannot smuggle an unrelated tenant context
        // or hold a parent lock in an outer transaction. No network/adapter work occurs here.
        if(TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Fixture evidence append requires its own transaction boundary");
        return Objects.requireNonNull(tx.execute(status->appendInTransaction(claim,draft)));
    }

    private Stored appendInTransaction(PlanOnlyQueue.Claim c,Draft d) {
        db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,c.workspaceId().toString());
        db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);
        // Run first, then job, matching the queue/cancel lock order; gate status again inside the
        // trigger. Always reject stale/terminal claims, even on an exact replay.
        var runs=db.queryForList("""
            SELECT status FROM s1_run WHERE workspace_id=? AND id=? FOR UPDATE
            """,String.class,c.workspaceId(),c.runId());
        if(runs.isEmpty()||!"RUNNING".equals(runs.getFirst())) throw new FenceRejected();
        var rows=db.query("""
            SELECT r.project_id,r.plan_id,r.config_id,r.catalog_version,p.plan_hash,j.rule_id
              FROM s1_run r JOIN s1_plan p ON (p.workspace_id,p.project_id,p.id)=(r.workspace_id,r.project_id,r.plan_id)
              JOIN s1_job j ON (j.workspace_id,j.project_id,j.run_id)=(r.workspace_id,r.project_id,r.id)
             WHERE r.workspace_id=? AND r.id=? AND j.id=? AND j.attempt=? AND j.status='RUNNING'
               AND EXISTS (SELECT 1 FROM s1_job_attempt a WHERE a.workspace_id=j.workspace_id
                            AND a.job_id=j.id AND a.attempt=j.attempt AND a.event='CLAIMED')
             FOR UPDATE OF j
            """,(r,n)->new Binding(c.workspaceId(),r.getObject(1,UUID.class),c.runId(),c.jobId(),c.attempt(),
                    r.getString(6),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5)),
                c.workspaceId(),c.runId(),c.jobId(),c.attempt());
        if(rows.isEmpty()||!Boolean.TRUE.equals(db.queryForObject("""
                SELECT lease_until>clock_timestamp() FROM s1_job WHERE workspace_id=? AND id=?
                """,Boolean.class,c.workspaceId(),c.jobId()))) throw new FenceRejected();
        Binding b=rows.getFirst();
        db.update("""
            INSERT INTO s1_evidence(workspace_id,project_id,run_id,job_id,attempt,rule_id,plan_id,config_id,catalog_version,plan_hash,
                probe_id,evidence_id,source,observed_at,fetched_at,scope_sha256,args_sha256,observation_sha256,normalizer_revision,
                artifact_sha256,artifact_type,artifact_bytes)
              VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
              ON CONFLICT(workspace_id,evidence_id) DO NOTHING
            """,b.workspaceId(),b.projectId(),b.runId(),b.jobId(),b.attempt(),b.ruleId(),b.planId(),b.configId(),b.catalogVersion(),b.planHash(),
                d.probeId(),d.evidenceId(),d.source().name(),utc(d.observedAt()),utc(d.fetchedAt()),d.scopeSha256(),d.argsSha256(),
                d.observationSha256(),d.normalizerRevision(),d.artifactSha256(),d.artifactType().name(),d.artifactBytes());
        // A conflict must not silently suppress a changed payload (or a reused identifier from another job).
        Stored result=db.queryForObject("""
            SELECT workspace_id,project_id,run_id,job_id,attempt,rule_id,plan_id,config_id,catalog_version,plan_hash,
                probe_id,evidence_id,source,observed_at,fetched_at,scope_sha256,args_sha256,observation_sha256,normalizer_revision,
                artifact_sha256,artifact_type,artifact_bytes,recorded_at FROM s1_evidence WHERE workspace_id=? AND evidence_id=?
            """,(r,n)->new Stored(
                new Binding(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),
                    r.getLong(5),r.getString(6),r.getObject(7,UUID.class),r.getObject(8,UUID.class),r.getString(9),r.getString(10)),
                new Draft(r.getObject(11,UUID.class),r.getObject(12,UUID.class),Source.valueOf(r.getString(13)),
                    r.getObject(14,OffsetDateTime.class).toInstant(),r.getObject(15,OffsetDateTime.class).toInstant(),
                    r.getString(16),r.getString(17),r.getString(18),r.getString(19),r.getString(20),
                    ArtifactType.valueOf(r.getString(21)),r.getLong(22)),r.getObject(23,OffsetDateTime.class).toInstant()),
                c.workspaceId(),d.evidenceId());
        if(result==null||!b.equals(result.binding())||!d.equals(result.draft())) throw new ReplayConflict();
        return result;
    }

    private static OffsetDateTime utc(Instant time) { return time.atOffset(ZoneOffset.UTC); }
}
