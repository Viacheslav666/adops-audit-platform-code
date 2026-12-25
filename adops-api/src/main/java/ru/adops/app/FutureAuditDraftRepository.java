package ru.adops.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.CatalogSnapshot;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Immutable preparation snapshots only; cannot approve or dispatch an audit. */
@Repository
class FutureAuditDraftRepository {
    record Draft(UUID id,UUID workspaceId,UUID projectId,int version,UUID scopeVersionId,String scopeSha256,
                 UUID configVersionId,String catalogVersion,String createdBy,Instant createdAt,Instant expiresAt,
                 String mode,List<String> selectedRuleIds,String policyRevision,String draftSha256){
        Draft{selectedRuleIds=List.copyOf(selectedRuleIds);}boolean productionEligible(){return false;}
        String quotaPolicyRevision(){return "s2a-fixed-v1";}String canonicalPolicyRevision(){return "scope-url-v1";}
        int maxRequests(){return 10;}int maxDnsQueries(){return 10;}int maxBodyBytes(){return 1048576;}int maxHeaderBytes(){return 32768;}int maxRedirects(){return 3;}int maxConcurrency(){return 1;}int totalTimeoutMs(){return 30000;}long costMinor(){return 0;}String currency(){return "USD";}
    }
    record Revocation(UUID draftId,String revokedBy,Instant revokedAt){}
    record DraftState(Draft draft,String status,Revocation revocation){}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String COLUMNS="id,workspace_id,project_id,version,scope_version_id,scope_sha256,config_id,catalog_version,created_by,created_at,expires_at,mode,selected_rule_ids::text,policy_revision,draft_sha256";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    FutureAuditDraftRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this.db=db;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    Draft create(UUID ws,UUID p,String actor,UUID scope,UUID config,List<String> requested){
        if(scope==null||config==null||requested==null||requested.isEmpty()||requested.size()>184||requested.stream().anyMatch(x->x==null||!x.matches("[A-Za-z0-9._:-]{1,64}"))||new HashSet<>(requested).size()!=requested.size())throw problem(400,"INVALID_DRAFT");
        var rules=requested.stream().sorted().toList();
        return in(ws,()->{
            ownerLock(ws,p,actor);
            if(count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=? AND current_config_id=?",ws,p,config)==0)throw problem(409,"CONFIG_STALE");
            record S(UUID id,String digest){}
            var latest=db.query("SELECT id,scope_sha256 FROM s2_scope_version WHERE workspace_id=? AND project_id=? ORDER BY version DESC LIMIT 1",(r,n)->new S(r.getObject(1,UUID.class),r.getString(2)),ws,p);
            if(latest.isEmpty()||!latest.getFirst().id().equals(scope))throw problem(409,"SCOPE_STALE");
            if(count("""
                SELECT count(*)::int FROM s2_scope_version s CROSS JOIN LATERAL jsonb_array_elements(s.targets) t
                JOIN s2_domain_claim c ON (c.workspace_id,c.project_id,c.id)=(s.workspace_id,s.project_id,(t->>'claimId')::uuid)
                WHERE s.workspace_id=? AND s.project_id=? AND s.id=? AND (c.expires_at<=clock_timestamp() OR EXISTS(
                SELECT 1 FROM s2_domain_revocation r WHERE (r.workspace_id,r.project_id,r.claim_id)=(c.workspace_id,c.project_id,c.id)))
                """,ws,p,scope)>0)throw problem(409,"SCOPE_CLAIM_INACTIVE");
            var known=db.queryForList("SELECT rule_id FROM catalog_rule WHERE version=?",String.class,CatalogSnapshot.BASELINE);
            if(!known.containsAll(rules))throw problem(400,"INVALID_RULES");
            int next=count("SELECT coalesce(max(version),0)+1 FROM s2_future_audit_draft WHERE workspace_id=? AND project_id=?",ws,p);
            if(next>1000)throw problem(409,"DRAFT_LIMIT");
            UUID id=UUID.randomUUID();return Objects.requireNonNull(db.queryForObject("""
               INSERT INTO s2_future_audit_draft(workspace_id,project_id,id,version,scope_version_id,scope_sha256,config_id,catalog_version,created_by,expires_at,selected_rule_ids,draft_sha256)
               VALUES(?,?,?,?,?,?,?,?,?,clock_timestamp()+interval '24 hours',?::jsonb,?) RETURNING
               """+COLUMNS,this::draft,ws,p,id,next,scope,latest.getFirst().digest(),config,CatalogSnapshot.BASELINE,actor,encode(rules),"0".repeat(64)));
        });
    }
    List<DraftState> list(UUID ws,UUID p,String actor){return in(ws,()->{member(ws,p,actor,false);return db.query("SELECT "+COLUMNS+" FROM s2_future_audit_draft WHERE workspace_id=? AND project_id=? ORDER BY version DESC",this::draft,ws,p).stream().map(this::state).toList();});}
    DraftState revoke(UUID ws,UUID p,UUID id,String actor){return in(ws,()->{ownerLock(ws,p,actor);var rows=db.query("SELECT "+COLUMNS+" FROM s2_future_audit_draft WHERE workspace_id=? AND project_id=? AND id=?",this::draft,ws,p,id);if(rows.isEmpty())throw problem(404,"DRAFT_NOT_FOUND");db.update("INSERT INTO s2_future_audit_revocation(workspace_id,project_id,draft_id,revoked_by) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",ws,p,id,actor);return state(rows.getFirst());});}
    private DraftState state(Draft d){var rev=db.query("SELECT draft_id,revoked_by,revoked_at FROM s2_future_audit_revocation WHERE workspace_id=? AND project_id=? AND draft_id=?",(r,n)->new Revocation(r.getObject(1,UUID.class),r.getString(2),time(r,3)),d.workspaceId(),d.projectId(),d.id()).stream().findFirst().orElse(null);return new DraftState(d,rev!=null?"REVOKED":d.expiresAt().isAfter(db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant())?"PREPARED":"EXPIRED",rev);}
    private Draft draft(ResultSet r,int row)throws SQLException{return new Draft(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getInt(4),r.getObject(5,UUID.class),r.getString(6),r.getObject(7,UUID.class),r.getString(8),r.getString(9),time(r,10),time(r,11),r.getString(12),decode(r.getString(13)),r.getString(14),r.getString(15));}
    private List<String> decode(String source){try{return json.readValue(source,new TypeReference<List<String>>(){});}catch(Exception e){throw new IllegalStateException("Stored rule selection invalid",e);}}
    private String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalStateException("Rule selection encoding failed",e);}}
    private void ownerLock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Draft repository owns short transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);return operation.get();}));}
    private static Instant time(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
