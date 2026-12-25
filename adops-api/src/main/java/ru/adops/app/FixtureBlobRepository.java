package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Internal synthetic fixture bytes only. No user upload, download, or external object store. */
@Repository
class FixtureBlobRepository {
    static final int MAX_BYTES=1_048_576;
    static final long PROJECT_QUOTA=16_777_216L;
    record StoredBlob(String sha256,int byteCount,String source) {}
    private record Metadata(UUID project,String sha256,String type,long byteCount) {}
    private record Blob(byte[] bytes,String type,int byteCount,String source) {}

    private final JdbcTemplate db;private final TransactionTemplate tx;
    FixtureBlobRepository(JdbcTemplate db,PlatformTransactionManager manager) {
        this.db=db;this.tx=new TransactionTemplate(manager);this.tx.setTimeout(5);
    }
    StoredBlob store(PlanOnlyQueue.Claim claim,UUID evidenceId,byte[] input) {
        Objects.requireNonNull(input);
        if(input.length>MAX_BYTES)throw new IllegalArgumentException("Synthetic fixture artifact exceeds byte cap");
        byte[] bytes=input.clone();String digest=sha(bytes);
        return in(claim,()->{
            Metadata m=metadata(claim,evidenceId);
            if(!m.sha256().equals(digest)||m.byteCount()!=bytes.length)
                throw new IllegalArgumentException("Synthetic bytes do not match bound evidence");
            Blob previous=findBlob(claim.workspaceId(),m);
            if(previous==null) {
                Long total=db.queryForObject("SELECT coalesce(sum(byte_count),0) FROM s2_fixture_blob WHERE workspace_id=? AND project_id=?",
                        Long.class,claim.workspaceId(),m.project());
                if(total==null||total+bytes.length>PROJECT_QUOTA)throw new IllegalStateException("Synthetic fixture project byte quota");
                db.update("""
                    INSERT INTO s2_fixture_blob(workspace_id,project_id,artifact_sha256,artifact_bytes,byte_count,artifact_type)
                    VALUES(?,?,?,?,?,?)
                    """,claim.workspaceId(),m.project(),digest,bytes,bytes.length,m.type());
            }else if(!previous.type().equals(m.type())||previous.byteCount()!=bytes.length||!Arrays.equals(previous.bytes(),bytes)) {
                throw new IllegalStateException("Synthetic fixture digest replay mismatch");
            }
            var ref=db.queryForList("""
                SELECT artifact_sha256 FROM s2_fixture_blob_ref WHERE workspace_id=? AND project_id=? AND evidence_id=?
                AND run_id=? AND job_id=? AND attempt=?
                """,String.class,claim.workspaceId(),m.project(),evidenceId,claim.runId(),claim.jobId(),claim.attempt());
            if(ref.isEmpty())db.update("""
                INSERT INTO s2_fixture_blob_ref(workspace_id,project_id,run_id,job_id,attempt,evidence_id,artifact_sha256)
                VALUES(?,?,?,?,?,?,?)
                """,claim.workspaceId(),m.project(),claim.runId(),claim.jobId(),claim.attempt(),evidenceId,digest);
            else if(!digest.equals(ref.getFirst()))throw new IllegalStateException("Synthetic fixture reference replay mismatch");
            return new StoredBlob(digest,bytes.length,"FIXTURE_ONLY");
        });
    }
    byte[] readVerified(PlanOnlyQueue.Claim claim,UUID evidenceId) {
        return in(claim,()->{
            Metadata m=metadata(claim,evidenceId);
            var rows=db.query("""
                SELECT b.artifact_bytes,b.artifact_type,b.byte_count,b.source FROM s2_fixture_blob_ref r
                  JOIN s2_fixture_blob b ON (b.workspace_id,b.project_id,b.artifact_sha256)=(r.workspace_id,r.project_id,r.artifact_sha256)
                WHERE r.workspace_id=? AND r.project_id=? AND r.run_id=? AND r.job_id=? AND r.attempt=? AND r.evidence_id=?
                AND r.artifact_sha256=?
                """,(r,n)->new Blob(r.getBytes(1),r.getString(2),r.getInt(3),r.getString(4)),claim.workspaceId(),m.project(),
                    claim.runId(),claim.jobId(),claim.attempt(),evidenceId,m.sha256());
            if(rows.isEmpty())throw new IllegalStateException("Synthetic fixture reference missing");
            Blob b=rows.getFirst();
            if(!b.source().equals("FIXTURE_ONLY")||!b.type().equals(m.type())||b.byteCount()!=m.byteCount()||
                    b.bytes().length!=m.byteCount()||b.bytes().length>MAX_BYTES||!sha(b.bytes()).equals(m.sha256()))
                throw new IllegalStateException("Synthetic fixture artifact integrity mismatch");
            return b.bytes().clone();
        });
    }
    private Metadata metadata(PlanOnlyQueue.Claim c,UUID evidenceId) {
        Objects.requireNonNull(evidenceId);
        var rows=db.query("""
            SELECT project_id,artifact_sha256,artifact_type,artifact_bytes FROM s1_evidence
            WHERE workspace_id=? AND evidence_id=? AND run_id=? AND job_id=? AND attempt=? AND capture_mode='FIXTURE_ONLY'
            """,(r,n)->new Metadata(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getLong(4)),
                c.workspaceId(),evidenceId,c.runId(),c.jobId(),c.attempt());
        if(rows.isEmpty())throw new IllegalStateException("Scoped synthetic evidence missing");
        Metadata m=rows.getFirst();
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>)connection->{
            try(var s=connection.prepareStatement("SELECT s2_lock_fixture_claim(?,?,?,?,?)")){
                s.setObject(1,c.workspaceId());s.setObject(2,m.project());s.setObject(3,c.runId());s.setObject(4,c.jobId());s.setLong(5,c.attempt());s.execute();
            }return null;
        });
        return m;
    }
    private Blob findBlob(UUID ws,Metadata m) {
        var rows=db.query("""
            SELECT artifact_bytes,artifact_type,byte_count,source FROM s2_fixture_blob
            WHERE workspace_id=? AND project_id=? AND artifact_sha256=?
            """,(r,n)->new Blob(r.getBytes(1),r.getString(2),r.getInt(3),r.getString(4)),ws,m.project(),m.sha256());
        return rows.isEmpty()?null:rows.getFirst();
    }
    private <T> T in(PlanOnlyQueue.Claim c,Supplier<T> operation) {
        Objects.requireNonNull(c);Objects.requireNonNull(c.workspaceId());Objects.requireNonNull(c.runId());Objects.requireNonNull(c.jobId());
        if(c.attempt()<1)throw new IllegalArgumentException("Invalid fixture attempt");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Synthetic artifact repository owns transaction");
        return Objects.requireNonNull(tx.execute(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,c.workspaceId().toString());
            db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);
            return operation.get();
        }));
    }
    private static String sha(byte[] b) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(Exception ex){throw new IllegalStateException("SHA-256 not available",ex);}
    }
}
