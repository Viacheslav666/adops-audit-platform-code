package ru.adops.app;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.scope.SimulationAdmissionPolicy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static ru.adops.domain.scope.SimulationAdmissionPolicy.*;

/** Durable simulation only. This class has no network capability or GuardedHttpWalk adapter. */
@Repository
class SimulatedAdmissionRepository {
    record Session(UUID workspaceId,UUID projectId,UUID runId,UUID id,UUID scopeVersionId,String scopeSha256,
                   Instant openedAt,String simulationMode) {}
    record Decision(boolean allowed,String reason,UUID intentId) {}
    private record Replay(UUID id,String digest,UUID jobId,long attempt,Request request) {}
    private static final String SESSION_COLUMNS="workspace_id,project_id,run_id,id,scope_version_id,scope_sha256,opened_at,simulation_mode";
    private final JdbcTemplate db;private final TransactionTemplate tx;
    SimulatedAdmissionRepository(JdbcTemplate db,PlatformTransactionManager manager) {
        this.db=db;this.tx=new TransactionTemplate(manager);this.tx.setTimeout(5);
    }
    Session open(PlanOnlyQueue.Claim claim,UUID scopeVersionId) {
        Objects.requireNonNull(scopeVersionId);
        try {
            return in(claim,()->{
                var projectIds=db.queryForList("SELECT project_id FROM s1_run WHERE workspace_id=? AND id=?",
                        UUID.class,claim.workspaceId(),claim.runId());
                if(projectIds.isEmpty())throw new IllegalStateException("SESSION_STALE");
                UUID project=projectIds.getFirst();
                // project→run→job locks; one session/run across all job attempts.
                db.query("SELECT s2_lock_fixture_claim(?,?,?,?,?)",rs->{},claim.workspaceId(),project,claim.runId(),claim.jobId(),claim.attempt());
                var scopeHashes=db.queryForList("SELECT scope_sha256 FROM s2_scope_version WHERE workspace_id=? AND project_id=? AND id=?",
                        String.class,claim.workspaceId(),project,scopeVersionId);
                if(scopeHashes.isEmpty())throw new IllegalStateException("SESSION_STALE");
                String hash=scopeHashes.getFirst();
                var existing=db.query("SELECT "+SESSION_COLUMNS+" FROM s2_sim_session WHERE workspace_id=? AND run_id=?",
                        this::session,claim.workspaceId(),claim.runId());
                if(!existing.isEmpty()) {
                    Session s=existing.getFirst();
                    if(!s.scopeVersionId().equals(scopeVersionId)||!s.scopeSha256().equals(hash))throw new IllegalStateException("SESSION_STALE");
                    return active(claim,s.id());
                }
                return Objects.requireNonNull(db.queryForObject("""
                    INSERT INTO s2_sim_session(workspace_id,project_id,run_id,id,scope_version_id,scope_sha256,opened_job_id,opened_attempt)
                      VALUES(?,?,?,?,?,?,?,?) RETURNING
                    """+SESSION_COLUMNS,this::session,claim.workspaceId(),project,claim.runId(),UUID.randomUUID(),scopeVersionId,hash,
                        claim.jobId(),claim.attempt()));
            });
        }catch(DataAccessException ex) {
            var reason=known(ex);
            if(reason!=null)throw new IllegalStateException(reason.name());
            throw ex;
        }
    }

    Decision admit(PlanOnlyQueue.Claim claim,UUID sessionId,Request request) {
        var shape=SimulationAdmissionPolicy.validate(request);
        if(shape!=SimulationAdmissionPolicy.Decision.ACCEPTED)return deny(shape);
        if(sessionId==null)return deny(SimulationAdmissionPolicy.Decision.INVALID_REQUEST);
        try {
            return in(claim,()->{
                // Stale scope, proof, deadline and fence precede even exact key replay.
                Session s=active(claim,sessionId);
                var binding=new SessionBinding(claim.workspaceId(),s.projectId(),s.scopeVersionId(),s.scopeSha256(),sessionId,
                        claim.runId(),claim.jobId(),claim.attempt());
                String digest=SimulationAdmissionPolicy.payloadSha256(binding,request);
                var prev=db.query("""
                    SELECT id,payload_sha256,job_id,attempt,intent_key,phase,target_url,walk_id,hop_index,dns_intent_id,
                        reserved_body_bytes,reserved_header_bytes FROM s2_sim_intent
                      WHERE workspace_id=? AND session_id=? AND intent_key=?
                    """,(r,n)->new Replay(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getLong(4),
                        new Request(r.getString(5),Phase.valueOf(r.getString(6)),r.getString(7),r.getObject(8,UUID.class),r.getInt(9),
                            r.getObject(10,UUID.class),r.getLong(11),r.getInt(12))),claim.workspaceId(),sessionId,request.intentKey());
                if(!prev.isEmpty()){
                    Replay old=prev.getFirst();
                    if(!old.jobId().equals(claim.jobId())||old.attempt()!=claim.attempt()||!old.request().equals(request))
                        return deny(SimulationAdmissionPolicy.Decision.IDEMPOTENCY_CONFLICT);
                    var cmp=SimulationAdmissionPolicy.compareReplay(old.digest(),digest);
                    return cmp==SimulationAdmissionPolicy.Decision.ACCEPTED?yes(old.id()):deny(cmp);
                }
                var targets=Set.copyOf(db.queryForList("""
                    SELECT t->>'url' FROM s2_scope_version s CROSS JOIN LATERAL jsonb_array_elements(s.targets) t
                    WHERE s.workspace_id=? AND s.project_id=? AND s.id=?
                    """,String.class,s.workspaceId(),s.projectId(),s.scopeVersionId()));
                if(!targets.contains(request.targetUrl()))return deny(SimulationAdmissionPolicy.Decision.OUT_OF_SCOPE);
                // One DNS and one DIAL phase per exact walk/hop/claim. Redirects require completed
                // preceding simulated DIAL, not an actual response; abort cannot enable next hop.
                if(request.hopIndex()>0&&count("""
                    SELECT count(*)::int FROM s2_sim_intent i JOIN s2_sim_completion c
                      ON(c.workspace_id,c.session_id,c.intent_id)=(i.workspace_id,i.session_id,i.id)
                    WHERE i.workspace_id=? AND i.session_id=? AND i.job_id=? AND i.attempt=? AND i.walk_id=? AND i.hop_index=?
                      AND i.phase='SIMULATED_DIAL' AND c.outcome='SIMULATED_COMPLETE'
                    """,claim.workspaceId(),sessionId,claim.jobId(),claim.attempt(),request.walkId(),request.hopIndex()-1)==0)
                    return deny(SimulationAdmissionPolicy.Decision.DNS_INTENT_REQUIRED);
                boolean matching=request.phase()==Phase.SIMULATED_DNS||matchingDns(claim,sessionId,request);
                Counters counters=Objects.requireNonNull(db.queryForObject("""
                    SELECT count(*) FILTER(WHERE i.phase='SIMULATED_DNS')::int,count(*) FILTER(WHERE i.phase='SIMULATED_DIAL')::int,
                       coalesce(sum(i.reserved_body_bytes),0),count(*) FILTER(WHERE i.phase='SIMULATED_DIAL' AND c.intent_id IS NULL)::int
                    FROM s2_sim_intent i LEFT JOIN s2_sim_completion c
                      ON(c.workspace_id,c.session_id,c.intent_id)=(i.workspace_id,i.session_id,i.id)
                    WHERE i.workspace_id=? AND i.session_id=?
                    """,(r,n)->new Counters(r.getInt(1),r.getInt(2),r.getLong(3),r.getInt(4)),claim.workspaceId(),sessionId));
                long elapsed=Objects.requireNonNull(db.queryForObject("""
                    SELECT floor(extract(epoch FROM (clock_timestamp()-opened_at))*1000)::bigint FROM s2_sim_session
                    WHERE workspace_id=? AND id=?
                    """,Long.class,claim.workspaceId(),sessionId));
                var decision=SimulationAdmissionPolicy.evaluate(request,new Context(targets,counters,elapsed,true,true,true,matching));
                if(decision!=SimulationAdmissionPolicy.Decision.ACCEPTED)return deny(decision);
                if(count("""
                    SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND job_id=? AND attempt=?
                     AND walk_id=? AND hop_index=? AND phase=?
                    """,claim.workspaceId(),sessionId,claim.jobId(),claim.attempt(),request.walkId(),request.hopIndex(),request.phase().name())>0)
                    return deny(SimulationAdmissionPolicy.Decision.IDEMPOTENCY_CONFLICT);
                UUID id=UUID.randomUUID();
                db.update("""
                    INSERT INTO s2_sim_intent(workspace_id,project_id,run_id,session_id,job_id,attempt,id,intent_key,payload_sha256,
                      phase,target_url,walk_id,hop_index,dns_intent_id,reserved_body_bytes,reserved_header_bytes)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,claim.workspaceId(),s.projectId(),claim.runId(),sessionId,claim.jobId(),claim.attempt(),id,
                    request.intentKey(),digest,request.phase().name(),request.targetUrl(),request.walkId(),request.hopIndex(),
                    request.dnsIntentId(),request.reservedBodyBytes(),request.reservedHeaderBytes());
                return yes(id);
            });
        }catch(DataAccessException ex){
            var reason=known(ex);
            if(reason!=null)return deny(reason);
            throw ex;
        }
    }
    private boolean matchingDns(PlanOnlyQueue.Claim c,UUID session,Request r) {
        return count("""
            SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND id=? AND phase='SIMULATED_DNS'
              AND job_id=? AND attempt=? AND target_url=? AND walk_id=? AND hop_index=?
            """,c.workspaceId(),session,r.dnsIntentId(),c.jobId(),c.attempt(),r.targetUrl(),r.walkId(),r.hopIndex())==1
            && count("SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND dns_intent_id=?",
                c.workspaceId(),session,r.dnsIntentId())==0;
    }
    boolean complete(PlanOnlyQueue.Claim claim,UUID sessionId,UUID intentId,String outcome) {
        if(sessionId==null||intentId==null||!("SIMULATED_COMPLETE".equals(outcome)||"SIMULATED_ABORTED".equals(outcome)))return false;
        try {
            return in(claim,()->{
                active(claim,sessionId);
                if(count("""
                    SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND id=? AND run_id=?
                      AND job_id=? AND attempt=? AND phase='SIMULATED_DIAL'
                    """,claim.workspaceId(),sessionId,intentId,claim.runId(),claim.jobId(),claim.attempt())!=1)return false;
                var prev=db.queryForList("SELECT outcome FROM s2_sim_completion WHERE workspace_id=? AND session_id=? AND intent_id=?",
                        String.class,claim.workspaceId(),sessionId,intentId);
                if(!prev.isEmpty())return outcome.equals(prev.getFirst());
                db.update("INSERT INTO s2_sim_completion(workspace_id,session_id,intent_id,outcome) VALUES(?,?,?,?)",
                        claim.workspaceId(),sessionId,intentId,outcome);
                return true;
            });
        }catch(DataAccessException ex){if(known(ex)!=null)return false;throw ex;}
    }
    private Session active(PlanOnlyQueue.Claim c,UUID sid) {
        return Objects.requireNonNull(db.queryForObject("SELECT "+SESSION_COLUMNS+" FROM s2_check_sim_session(?,?,?,?,?)",
                this::session,c.workspaceId(),sid,c.runId(),c.jobId(),c.attempt()));
    }
    private Session session(ResultSet r,int row)throws SQLException{
        return new Session(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),
                r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getString(6),
                r.getObject(7,OffsetDateTime.class).toInstant(),r.getString(8));
    }
    private int count(String sql,Object... args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private static Decision yes(UUID id){return new Decision(true,SimulationAdmissionPolicy.Decision.ACCEPTED.name(),id);}
    private static Decision deny(SimulationAdmissionPolicy.Decision reason){return new Decision(false,reason.name(),null);}
    private static SimulationAdmissionPolicy.Decision known(DataAccessException ex) {
        String message=ex.getMostSpecificCause().getMessage();
        if(message==null)return null;
        if(message.contains("S2b requires active fixture run")||message.contains("S2b stale fixture attempt"))
            return SimulationAdmissionPolicy.Decision.FENCE_REJECTED;
        for(var reason:SimulationAdmissionPolicy.Decision.values())
            if(message.contains("S2b "+reason.name()))return reason;
        return null;
    }
    private <T> T in(PlanOnlyQueue.Claim c,Supplier<T> operation) {
        Objects.requireNonNull(c);Objects.requireNonNull(c.workspaceId());Objects.requireNonNull(c.runId());Objects.requireNonNull(c.jobId());
        if(c.attempt()<1)throw new IllegalArgumentException("Invalid fixture attempt");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Simulated admission owns transaction boundary");
        return Objects.requireNonNull(tx.execute(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,c.workspaceId().toString());
            db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);
            return operation.get();
        }));
    }
}
