package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.scope.OwnershipVerificationPolicy;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import ru.adops.app.TxtVerificationRepository.Attempt;
import ru.adops.app.TxtVerificationRepository.Result;
import ru.adops.app.TxtVerificationRepository.AttemptState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Internal controlled receipt writer. Caller must hold server-configured concrete adapter; no public receipt input. */
@Repository
class ControlledTxtVerificationRepository {
    record Proof(UUID attemptId,UUID claimId,String resolverId,String resolverRevision,String traceId,String receiptSha256,Instant observedAt,Instant validUntil){}
    static final class Problem extends RuntimeException {private final int status;private final String code;
        Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String ATTEMPT="a.workspace_id,a.project_id,a.claim_id,a.id,a.requested_by,a.source,a.intent_key,a.question,a.challenge_sha256,a.requested_at,a.deadline_at,c.host,c.created_at,c.expires_at";
    private static final String RESULT="workspace_id,project_id,claim_id,attempt_id,decision,receipt_source,resolver_id,resolver_revision,trace_id,observed_at,rcode,complete,truncated,alias_encountered,response_sha256,response_bytes::bigint,recorded_at,policy_revision";
    private final JdbcTemplate db;private final TransactionTemplate tx;
    ControlledTxtVerificationRepository(JdbcTemplate db,PlatformTransactionManager manager){this.db=db;tx=new TransactionTemplate(manager);tx.setTimeout(5);}

    Attempt reserve(UUID ws,UUID p,UUID c,String actor,String key,ResolverIdentity identity){
        requireControlled(identity);String source=identity.source().name();
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_INTENT_KEY");
        return in(ws,()->{
            workspaceLock(ws);ownerLock(ws,p,actor);ClaimData claim=claim(ws,p,c,true);
            var old=attempts(ws,p,c," AND a.intent_key=?",key,true);
            if(!old.isEmpty()){
                Attempt a=old.getFirst();if(!a.source().equals(source)||!a.question().equals("_adops-verify."+claim.host()+".")||!a.requestedBy().equals(actor)||!identityMatches(a,identity))throw problem(409,"IDEMPOTENCY_CONFLICT");
                return a; // no fresh query for a replay, even after expiry/revocation
            }
            if(claim.revoked())throw problem(409,"CLAIM_REVOKED");
            Instant now=now();if(!claim.expiresAt().isAfter(now))throw problem(409,"CLAIM_EXPIRED");
            if(count("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=? AND source='CONTROLLED_DNS_TXT' AND requested_at>clock_timestamp()-interval '1 hour'",ws)>=10)throw problem(429,"VERIFICATION_RATE_LIMIT");
            if(count("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw problem(409,"VERIFICATION_LIMIT");
            if(count("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=? AND project_id=? AND claim_id=? AND requested_at>clock_timestamp()-interval '60 seconds'",ws,p,c)>0||count("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=? AND project_id=? AND requested_at>clock_timestamp()-interval '1 hour'",ws,p)>=10)throw problem(429,"VERIFICATION_RATE_LIMIT");
            UUID id=UUID.randomUUID();db.update("""
                INSERT INTO s2_txt_verification_attempt(workspace_id,project_id,claim_id,id,requested_by,source,intent_key,question,challenge_sha256,deadline_at,reserved_resolver_id,reserved_resolver_revision)
                VALUES(?,?,?,?,?,?,?,?,?,clock_timestamp()+interval '30 seconds',?,?)
                """,ws,p,c,id,actor,source,key,"_adops-verify."+claim.host()+".",claim.hash(),identity.resolverId(),identity.resolverRevision());
            return attempts(ws,p,c," AND a.id=?",id,false).getFirst();
        });
    }
    Result finalize(Attempt supplied,TxtReceipt receipt,Decision requested,ResolverIdentity identity){
        requireControlled(identity);Objects.requireNonNull(supplied);Objects.requireNonNull(requested);
        return in(supplied.workspaceId(),()->{
            UUID ws=supplied.workspaceId(),p=supplied.projectId(),c=supplied.claimId();
            ownerLock(ws,p,supplied.requestedBy());
            var aRows=attempts(ws,p,c," AND a.id=?",supplied.id(),false);
            if(aRows.isEmpty())throw problem(404,"ATTEMPT_NOT_FOUND");
            Attempt a=aRows.getFirst();
            if(!sameAttempt(a,supplied)||!a.source().equals("CONTROLLED_DNS_TXT")||!identityMatches(a,identity))throw problem(409,"ATTEMPT_BINDING_MISMATCH");
            ClaimData claim=claim(ws,p,c,true);
            var persisted=result(ws,p,c,a.id());if(persisted.isPresent())return persisted.get();
            Instant at=now();Decision d;TxtReceipt accepted=null;
            if(claim.revoked())d=Decision.REVOKED;
            else if(!a.deadlineAt().isAfter(at)||!claim.expiresAt().isAfter(at))d=Decision.STALE;
            else if(receipt==null){d=requested==Decision.TRANSIENT?Decision.TRANSIENT:Decision.INVALID_RECEIPT;}
            else if(!metadataBound(a,receipt,at)||!OwnershipVerificationPolicy.matchesIdentity(receipt,identity))d=Decision.INVALID_RECEIPT;
            else {
                Decision calculated=OwnershipVerificationPolicy.evaluate(a.snapshot(false),receipt,at);
                if(calculated!=requested||calculated==Decision.MATCHED_FIXTURE){d=Decision.INVALID_RECEIPT;}
                else {d=calculated;accepted=receipt;}
            }
            db.update("""
              INSERT INTO s2_txt_verification_result(workspace_id,project_id,claim_id,attempt_id,decision,receipt_source,
                resolver_id,resolver_revision,trace_id,observed_at,rcode,complete,truncated,alias_encountered,response_sha256,response_bytes)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
              """,ws,p,c,a.id(),d.name(),a.source(),accepted==null?null:accepted.resolverId(),accepted==null?null:accepted.resolverRevision(),accepted==null?null:accepted.traceId(),accepted==null?null:utc(accepted.observedAt()),accepted==null?null:accepted.rcode(),accepted==null?null:accepted.complete(),accepted==null?null:accepted.truncated(),accepted==null?null:accepted.aliasEncountered(),accepted==null?null:accepted.responseSha256(),accepted==null?null:(int)accepted.responseBytes());
            if(d==Decision.MATCHED_CONTROLLED){
                // The DB independently derives every proof field from the matching current receipt.
                db.update("""
                    INSERT INTO s2_controlled_txt_proof(workspace_id,project_id,claim_id,attempt_id,source,resolver_id,resolver_revision,trace_id,receipt_sha256,observed_at,valid_until)
                    VALUES(?,?,?,?,'CONTROLLED_DNS_TXT','','','',?,clock_timestamp(),clock_timestamp()+interval '1 minute')
                    """,ws,p,c,a.id(),"0".repeat(64));
            }
            return result(ws,p,c,a.id()).orElseThrow();
        });
    }
    /** Recover an already reserved controlled attempt without resolver capability or new I/O. */
    Optional<Result> recoverExpired(UUID ws,UUID p,UUID claimId,String actor,String intentKey){
        if(intentKey==null||!intentKey.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_INTENT_KEY");
        return in(ws,()->{
            ownerLock(ws,p,actor);ClaimData claim=claim(ws,p,claimId,true);
            var rows=attempts(ws,p,claimId," AND a.intent_key=?",intentKey,true);if(rows.isEmpty())return Optional.empty();Attempt a=rows.getFirst();
            if(!a.source().equals("CONTROLLED_DNS_TXT")||!a.requestedBy().equals(actor))throw problem(409,"IDEMPOTENCY_CONFLICT");
            var persisted=result(ws,p,claimId,a.id());if(persisted.isPresent())return persisted;
            Instant at=now();Decision d=claim.revoked()?Decision.REVOKED:(!a.deadlineAt().isAfter(at)||!claim.expiresAt().isAfter(at))?Decision.STALE:null;if(d==null)return Optional.empty();
            db.update("INSERT INTO s2_txt_verification_result(workspace_id,project_id,claim_id,attempt_id,decision,receipt_source) VALUES(?,?,?,?,?,'CONTROLLED_DNS_TXT')",ws,p,claimId,a.id(),d.name());
            return result(ws,p,claimId,a.id());
        });
    }
    Optional<Proof> controlledProof(UUID ws,UUID p,UUID c,String actor){return in(ws,()->{
        member(ws,p,actor,false);ClaimData claim=claim(ws,p,c,false);
        if(claim.revoked()||!claim.expiresAt().isAfter(now()))return Optional.empty();
        return db.query("SELECT attempt_id,claim_id,resolver_id,resolver_revision,trace_id,receipt_sha256,observed_at,valid_until FROM s2_controlled_txt_proof WHERE workspace_id=? AND project_id=? AND claim_id=? AND valid_until>clock_timestamp() AND observed_at<=clock_timestamp() ORDER BY observed_at DESC,attempt_id LIMIT 1",(r,n)->new Proof(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),r.getString(5),r.getString(6),time(r,7),time(r,8)),ws,p,c).stream().findFirst();});}
    private static void requireControlled(ResolverIdentity i){if(i==null||i.source()!=Source.CONTROLLED_DNS_TXT)throw problem(403,"REAL_PROOF_DISABLED");}
    private boolean identityMatches(Attempt a,ResolverIdentity i){return count("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=? AND project_id=? AND claim_id=? AND id=? AND source='CONTROLLED_DNS_TXT' AND reserved_resolver_id=? AND reserved_resolver_revision=?",a.workspaceId(),a.projectId(),a.claimId(),a.id(),i.resolverId(),i.resolverRevision())==1;}
    private void workspaceLock(UUID ws){if(db.queryForList("SELECT workspace_id FROM s1_workspace WHERE workspace_id=? FOR UPDATE",UUID.class,ws).isEmpty())throw problem(404,"PROJECT_NOT_FOUND");}
    private boolean metadataBound(Attempt a,TxtReceipt r,Instant at){return Objects.equals(a.workspaceId(),r.workspaceId())&&Objects.equals(a.projectId(),r.projectId())&&Objects.equals(a.claimId(),r.claimId())&&Objects.equals(a.id(),r.attemptId())&&Objects.equals(a.question(),r.absoluteQuestion())&&r.source()==Source.CONTROLLED_DNS_TXT&&r.observedAt()!=null&&!r.observedAt().isBefore(a.requestedAt())&&!r.observedAt().isAfter(a.deadlineAt())&&!r.observedAt().isAfter(at)&&safe(r.resolverId(),64)&&safe(r.resolverRevision(),64)&&safe(r.traceId(),128)&&r.responseSha256()!=null&&r.responseSha256().matches("[0-9a-f]{64}")&&r.responseBytes()>=0&&r.responseBytes()<=65536&&r.rcode()>=0&&r.rcode()<=65535;}
    private static boolean safe(String s,int max){return s!=null&&s.length()<=max&&s.matches("[A-Za-z0-9._:-]+");}
    private static boolean sameAttempt(Attempt a,Attempt b){return a.equals(new Attempt(b.workspaceId(),b.projectId(),b.claimId(),b.id(),b.requestedBy(),b.source(),b.intentKey(),b.question(),b.challengeSha256(),b.requestedAt(),b.deadlineAt(),b.hostname(),b.claimCreatedAt(),b.claimExpiresAt(),false));}
    private record ClaimData(String host,String hash,Instant expiresAt,boolean revoked){}
    private ClaimData claim(UUID ws,UUID p,UUID c,boolean lock){var rows=db.query("SELECT c.host,c.challenge_hash,c.expires_at,EXISTS(SELECT 1 FROM s2_domain_revocation r WHERE (r.workspace_id,r.project_id,r.claim_id)=(c.workspace_id,c.project_id,c.id)) FROM s2_domain_claim c WHERE workspace_id=? AND project_id=? AND id=?"+(lock?" FOR UPDATE":""),(r,n)->new ClaimData(r.getString(1),r.getString(2),time(r,3),r.getBoolean(4)),ws,p,c);if(rows.isEmpty())throw problem(404,"CLAIM_NOT_FOUND");return rows.getFirst();}
    private List<Attempt> attempts(UUID ws,UUID p,UUID c,String filter,Object value,boolean replayed){return db.query("SELECT "+ATTEMPT+" FROM s2_txt_verification_attempt a JOIN s2_domain_claim c ON (c.workspace_id,c.project_id,c.id)=(a.workspace_id,a.project_id,a.claim_id) WHERE a.workspace_id=? AND a.project_id=? AND a.claim_id=?"+filter,(r,n)->attempt(r,replayed),ws,p,c,value);}
    private Optional<Result> result(UUID ws,UUID p,UUID c,UUID id){return db.query("SELECT "+RESULT+" FROM s2_txt_verification_result WHERE workspace_id=? AND project_id=? AND claim_id=? AND attempt_id=?",(r,n)->new Result(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),Decision.valueOf(r.getString(5)),r.getString(6),r.getString(7),r.getString(8),r.getString(9),time(r,10),r.getObject(11,Integer.class),r.getObject(12,Boolean.class),r.getObject(13,Boolean.class),r.getObject(14,Boolean.class),r.getString(15),r.getObject(16,Long.class),time(r,17),r.getString(18)),ws,p,c,id).stream().findFirst();}
    private static Attempt attempt(ResultSet r,boolean replayed)throws SQLException{return new Attempt(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getString(6),r.getString(7),r.getString(8),r.getString(9),time(r,10),time(r,11),r.getString(12),time(r,13),time(r,14),replayed);}
    private void ownerLock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private <T>T in(UUID ws,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("TXT repository owns short transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);db.queryForObject("SELECT set_config('adops.controlled_dns_enabled','on',true)",String.class);return operation.get();}));}
    private static Instant time(ResultSet r,int i)throws SQLException{var t=r.getObject(i,OffsetDateTime.class);return t==null?null:t.toInstant();}
    private static OffsetDateTime utc(Instant i){return i.atOffset(ZoneOffset.UTC);}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
