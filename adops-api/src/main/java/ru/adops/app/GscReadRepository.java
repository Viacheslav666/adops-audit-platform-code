package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.gsc.GscOAuthSafety.Envelope;
import ru.adops.app.GscReadModels.*;

import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

/** Short invoker-only transactions. HTTP, decryption, raw provider bodies and refresh access tokens have no place here. */
@Repository
class GscReadRepository {
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code){super(code,null,false,false);this.status=status;this.code=code;}
        int status(){return status;}String code(){return code;}
    }
    interface Worker {
        void verify(WorkerBinding binding);
        Optional<Claim> claim(WorkerBinding binding,String exactAdminProperty);
        void reap(WorkerBinding binding);
        boolean active(Claim claim);
        Intent reserve(Claim claim,int position,String endpoint,String requestSha256);
        RefreshSecret secret(Claim claim,Intent intent);
        void preDial(Claim claim,Intent intent);
        void completeRefresh(Claim claim,Intent intent,RefreshCompletion completion);
        void completeRead(Claim claim,Intent intent,ReadCompletion completion);
        void finish(Claim claim,JsonNode pureReceipt);
        void fail(Claim claim,String status,String reason);
    }
    private static final Set<String> GOOD=Set.of("VALID","VALID_ROTATED","VALID_UNCHANGED");
    private static final String CATALOG="2026-12-23-v1";
    private final JdbcTemplate db;private final TransactionTemplate tx;private final ObjectMapper json=new ObjectMapper();
    GscReadRepository(JdbcTemplate db,PlatformTransactionManager tm){this.db=db;tx=new TransactionTemplate(tm);tx.setTimeout(10);}
    static Worker worker(JdbcTemplate db,PlatformTransactionManager tm){return new WorkerImpl(new GscReadRepository(db,tm));}
    Current current(UUID ws,UUID p,String actor,boolean owner){
        return in(ws,()->{authorize(ws,p,actor,owner);lock(ws,p,actor,owner);return currentLocked(ws,p);});
    }
    private Current currentLocked(UUID ws,UUID p){
        UUID cfg=db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);
        String domain=cfg==null?null:db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
        var scopes=db.query("SELECT id,scope_sha256 FROM s2_scope_version WHERE workspace_id=? AND project_id=? ORDER BY version DESC LIMIT 1",(r,n)->new Scope(r.getObject(1,UUID.class),r.getString(2)),ws,p);
        Grant g=latestGrant(ws,p);
        if(scopes.isEmpty())return new Current(cfg,null,null,domain,List.of(),false,g);
        Scope scope=scopes.getFirst();
        boolean ok=Boolean.TRUE.equals(db.queryForObject("SELECT s3j_current_scope(?,?,?,?)",Boolean.class,ws,p,cfg,scope.id));
        return new Current(cfg,scope.id,scope.sha,domain,urls(ws,p,scope.id),ok,g);
    }
    private record Scope(UUID id,String sha){}
    private List<String> urls(UUID ws,UUID p,UUID scope){
        return db.queryForList("""
            SELECT x->>'url' FROM s2_scope_version s CROSS JOIN jsonb_array_elements(s.targets) x
             WHERE s.workspace_id=? AND s.project_id=? AND s.id=? ORDER BY (x->>'url') COLLATE "C"
             """,String.class,ws,p,scope);
    }
    private Grant latestGrant(UUID ws,UUID p){
        return db.query("""
            SELECT g.*,s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at) effective_expiry
              FROM s3_gsc_grant g WHERE g.workspace_id=? AND g.project_id=? ORDER BY g.generation DESC LIMIT 1
            """,(r,n)->grant(r),ws,p).stream().findFirst().map(g->{
                String status=g.status();
                if(!Set.of("REVOKED","EXPIRED").contains(status)&&Boolean.TRUE.equals(db.queryForObject("SELECT ?::timestamptz<=clock_timestamp()",Boolean.class,stamp(g.effectiveExpiresAt()))))status="EXPIRED";
                else if("ACTIVE".equals(status)&&(!isOwner(ws,g.owner())||!Boolean.TRUE.equals(db.queryForObject("SELECT s3j_current_scope(?,?,?,?)",Boolean.class,ws,p,g.configVersionId(),g.scopeVersionId()))))
                    status="BLOCKED_STALE";
                return new Grant(g.id(),g.generation(),g.owner(),g.configVersionId(),g.scopeVersionId(),g.propertySha256(),g.descriptorSha256(),g.permissionLevel(),g.verifiedAt(),g.effectiveExpiresAt(),status);
            }).orElse(null);
    }
    JsonNode preview(String actor,FrozenPlan f,String exactAdminProperty){
        UUID ws=f.workspaceId(),p=f.projectId(),id=UUID.randomUUID();
        return in(ws,()->{
            authorize(ws,p,actor,true);lock(ws,p,actor,true);
            if(!f.grant().owner().equals(actor))throw problem(409,"GSC_READ_GRANT_STALE");
            context(f,actor);set("adops.gsc_read_admin_property",exactAdminProperty);
            if(count("SELECT count(*)::int FROM s3_gsc_read_plan WHERE workspace_id=? AND project_id=? AND created_at>=clock_timestamp()-interval '1 hour'",ws,p)>=20)throw problem(429,"GSC_READ_PLAN_RATE_LIMIT");
            if(count("SELECT count(*)::int FROM s3_gsc_read_plan WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw problem(409,"GSC_READ_PLAN_LIMIT");
            db.update("""
                INSERT INTO s3_gsc_read_plan(workspace_id,project_id,id,owner_principal,config_version_id,scope_version_id,scope_sha256,catalog_version_id,grant_id,generation,permission_level,
                  grant_descriptor_sha256,read_descriptor_sha256,client_sha256,property_sha256,property_type,inventory_sha256,selection_sha256,
                  inspection_targets,sitemap_targets,include_list,requests,grant_expires_at,plan_sha256)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::jsonb,?,?)
                """,ws,p,id,actor,f.configVersionId(),f.scopeVersionId(),f.scopeSha256(),CATALOG,f.grant().id(),f.grant().generation(),f.grant().permissionLevel(),
                f.grant().descriptorSha256(),f.readBindingRevision(),f.clientIdSha256(),f.grant().propertySha256(),f.propertyType(),f.approvedInventorySha256(),f.selectionSha256(),
                f.inspectionTargets().toString(),f.sitemapDetailTargets().toString(),f.includeSitemapList(),f.requests().toString(),stamp(f.grant().effectiveExpiresAt()),"0".repeat(64));
            return planProjection(ws,p,id);
        });
    }
    JsonNode register(UUID ws,UUID p,String actor,UUID planId,String planSha,String idemKey,String exactReadDescriptor,String exactGrantDescriptor){
        return in(ws,()->{
            authorize(ws,p,actor,true);lock(ws,p,actor,true);
            var prior=db.query("SELECT id,plan_id,plan_sha256,owner_principal FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=? AND idempotency_key=?",
                (r,n)->new Replay(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4)),ws,p,idemKey);
            if(!prior.isEmpty()){
                Replay r=prior.getFirst();
                if(!r.planId.equals(planId)||!r.planSha.equals(planSha)||!r.owner.equals(actor))throw problem(409,"GSC_READ_IDEMPOTENCY_CONFLICT");
                return summary(ws,p,r.id);
            }
            if(exactReadDescriptor==null||exactGrantDescriptor==null)throw problem(409,"GSC_READ_FIXTURE_UNAVAILABLE");
            context(ws,p,actor,exactReadDescriptor,exactGrantDescriptor);
            set("adops.gsc_read_confirm","on");
            if(count("SELECT count(*)::int FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=? AND status IN ('QUEUED','RUNNING')",ws,p)>0)throw problem(409,"GSC_READ_JOB_ACTIVE");
            if(count("SELECT count(*)::int FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=? AND created_at>=clock_timestamp()-interval '1 hour'",ws,p)>=10)throw problem(429,"GSC_READ_JOB_RATE_LIMIT");
            if(count("SELECT count(*)::int FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw problem(409,"GSC_READ_JOB_LIMIT");
            if(count("SELECT count(*)::int FROM s3_gsc_read_plan WHERE workspace_id=? AND project_id=? AND id=? AND owner_principal=? AND plan_sha256=? AND expires_at>clock_timestamp() AND s3j_read_plan_current(s3_gsc_read_plan)",ws,p,planId,actor,planSha)!=1)throw problem(409,"GSC_READ_PLAN_STALE");
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO s3_gsc_read_job(workspace_id,project_id,id,plan_id,plan_sha256,owner_principal,idempotency_key,status) VALUES(?,?,?,?,?,?,?,'QUEUED')",ws,p,id,planId,planSha,actor,idemKey);
            return summary(ws,p,id);
        });
    }
    private record Replay(UUID id,UUID planId,String planSha,String owner){}
    JsonNode history(UUID ws,UUID p,String actor){
        return in(ws,()->{authorize(ws,p,actor,false);var out=json.createObjectNode();var items=out.putArray("items");
            for(UUID id:db.queryForList("SELECT id FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id DESC LIMIT 100",UUID.class,ws,p))items.add(summary(ws,p,id));
            out.put("total",count("SELECT count(*)::int FROM s3_gsc_read_job WHERE workspace_id=? AND project_id=?",ws,p));return out;});
    }
    JsonNode detail(UUID ws,UUID p,String actor,UUID id){
        return in(ws,()->{authorize(ws,p,actor,false);var out=json.createObjectNode();JsonNode j=summary(ws,p,id);out.set("job",j);
            var result=db.queryForList("SELECT result::text FROM s3_gsc_read_result WHERE workspace_id=? AND project_id=? AND job_id=?",String.class,ws,p,id);
            out.set("result",result.isEmpty()?json.getNodeFactory().nullNode():parse(result.getFirst()));var a=out.putArray("attempts");
            db.query("""
                SELECT i.position,i.endpoint,i.request_sha256,i.reserved_at,d.dispatched_at,c.completed_at,c.http_status,c.body_sha256,c.body_bytes,c.fetched_at,c.outcome
                FROM s3_gsc_read_intent i LEFT JOIN s3_gsc_read_dispatch d ON (d.workspace_id,d.project_id,d.job_id,d.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
                LEFT JOIN s3_gsc_read_completion c ON (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
                WHERE (i.workspace_id,i.project_id,i.job_id)=(?,?,?) ORDER BY i.position
                """,r->{var row=json.createObjectNode();row.put("position",r.getInt(1));row.put("endpoint",r.getString(2));row.put("requestSha256",r.getString(3));putInstant(row,"reservedAt",instant(r,4));putInstant(row,"dispatchedAt",instant(r,5));putInstant(row,"completedAt",instant(r,6));putInt(row,"status",(Integer)r.getObject(7));putText(row,"rawResponseSha256",r.getString(8));putInt(row,"rawResponseBytes",(Integer)r.getObject(9));putInstant(row,"fetchedAt",instant(r,10));String reason=r.getString(11);
                    if(reason!=null&&GOOD.contains(reason))reason=null;putText(row,"reason",reason);a.add(row);},ws,p,id);
            return out;});
    }
    JsonNode cancel(UUID ws,UUID p,String actor,UUID id){
        return in(ws,()->{authorize(ws,p,actor,true);lock(ws,p,actor,true);JsonNode before=summary(ws,p,id);
            if(!Set.of("QUEUED","RUNNING").contains(before.get("status").asText()))return before;
            set("adops.gsc_oauth_actor",actor);set("adops.gsc_read_cancel","on");set("adops.gsc_read_job_id",id.toString());
            db.update("UPDATE s3_gsc_read_job SET status='CANCELLED',reason='USER_CANCELLED' WHERE workspace_id=? AND project_id=? AND id=? AND status IN ('QUEUED','RUNNING')",ws,p,id);
            return summary(ws,p,id);
        });
    }
    private JsonNode planProjection(UUID ws,UUID p,UUID id){
        return db.query("""
            SELECT * FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(?,?,?)
            """,(r,n)->{ObjectNode o=fixture();
                o.put("planId",id.toString());o.put("planSha256",r.getString("plan_sha256"));putInstant(o,"createdAt",instant(r,"created_at"));putInstant(o,"expiresAt",instant(r,"expires_at"));
                putUuid(o,"grantId",uuid(r,"grant_id"));o.put("generation",r.getLong("generation"));o.put("propertySha256",r.getString("property_sha256"));
                putUuid(o,"configVersionId",uuid(r,"config_version_id"));putUuid(o,"scopeVersionId",uuid(r,"scope_version_id"));o.put("scopeSha256",r.getString("scope_sha256"));
                o.put("grantBindingRevision",r.getString("grant_descriptor_sha256"));o.put("readBindingRevision",r.getString("read_descriptor_sha256"));
                o.put("approvedInventorySha256",r.getString("inventory_sha256"));o.put("selectionSha256",r.getString("selection_sha256"));
                o.set("inspectionTargets",parse(r.getString("inspection_targets")));o.set("sitemapDetailTargets",parse(r.getString("sitemap_targets")));o.put("includeSitemapList",r.getBoolean("include_list"));int size=parse(r.getString("requests")).size();
                o.put("expectedReadCount",size);o.put("expectedRefreshCount",1);o.put("expectedMaxPhysicalCalls",size+1);o.set("caps",caps());return o;
            },ws,p,id).stream().findFirst().orElseThrow(()->problem(404,"GSC_READ_PLAN_NOT_FOUND"));
    }
    private JsonNode summary(UUID ws,UUID p,UUID id){
        return db.query("""
            SELECT j.*,jsonb_array_length(pl.requests) expected,
             (SELECT count(*) FROM s3_gsc_read_intent i WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position=0) rr,
             (SELECT count(*) FROM s3_gsc_read_intent i WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position>0) ir,
             (SELECT count(*) FROM s3_gsc_read_intent i JOIN s3_gsc_read_dispatch d ON (d.workspace_id,d.project_id,d.job_id,d.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id) WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position=0) rd,
             (SELECT count(*) FROM s3_gsc_read_intent i JOIN s3_gsc_read_dispatch d ON (d.workspace_id,d.project_id,d.job_id,d.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id) WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position>0) idc,
             (SELECT count(*) FROM s3_gsc_read_intent i JOIN s3_gsc_read_completion c ON (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id) WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position=0) rc,
             (SELECT count(*) FROM s3_gsc_read_intent i JOIN s3_gsc_read_completion c ON (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id) WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position>0) ic
            FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
            WHERE (j.workspace_id,j.project_id,j.id)=(?,?,?)
            """,(r,n)->{ObjectNode o=fixture();putUuid(o,"jobId",id);putUuid(o,"planId",uuid(r,"plan_id"));o.put("planSha256",r.getString("plan_sha256"));o.put("status",r.getString("status"));putText(o,"reason",r.getString("reason"));putInstant(o,"createdAt",instant(r,"created_at"));putInstant(o,"startedAt",instant(r,"started_at"));putInstant(o,"finishedAt",instant(r,"finished_at"));o.put("expectedReadCount",r.getInt("expected"));
            o.put("refreshReservedCount",r.getInt("rr"));o.put("refreshDispatchCount",r.getInt("rd"));o.put("refreshCompletionCount",r.getInt("rc"));
            o.put("readReservedCount",r.getInt("ir"));o.put("readDispatchCount",r.getInt("idc"));o.put("readCompletionCount",r.getInt("ic"));
            boolean finished=instant(r,"finished_at")!=null;o.put("readUnknownCount",finished?r.getInt("idc")-r.getInt("ic"):0);o.put("refreshUnknownCount",finished?r.getInt("rd")-r.getInt("rc"):0);return o;
            },ws,p,id).stream().findFirst().orElseThrow(()->problem(404,"GSC_READ_JOB_NOT_FOUND"));
    }
    private ObjectNode fixture(){return json.createObjectNode().put("sourceTrust","FIXTURE_ONLY").put("productionEligible",false).put("authorizesMetricPass",false);}
    static JsonNode caps(){
        return new ObjectMapper().createObjectNode().put("maxApprovedTargets",100).put("maxInspectionTargets",20).put("maxSitemapDetails",5).put("maxLogicalReads",28)
            .put("maxRefreshCalls",1).put("maxPhysicalCalls",29).put("maxTotalBytes",4194304).put("maxReadBytes",1048576).put("maxRefreshBytes",16384)
            .put("maxRunSeconds",120).put("maxCallSeconds",10).put("inspectionReservationsPerPropertyClientUtcDay",100).put("maxJobsPerHour",10).put("maxJobHistory",1000).put("planTtlSeconds",900);
    }
    private static Grant grant(ResultSet r)throws SQLException{
        return new Grant(uuid(r,"id"),r.getLong("generation"),r.getString("owner_principal"),uuid(r,"config_version_id"),uuid(r,"scope_version_id"),
            r.getString("property_sha256"),r.getString("descriptor_sha256"),r.getString("permission_level"),instant(r,"verified_at"),instant(r,"effective_expiry"),r.getString("status"));
    }
    private void context(FrozenPlan f,String actor){context(f.workspaceId(),f.projectId(),actor,f.readBindingRevision(),f.grant().descriptorSha256());}
    private void context(UUID ws,UUID p,String actor,String read,String grant){
        set("adops.gsc_read_fixture_enabled","on");set("adops.gsc_read_descriptor_sha256",read);set("adops.gsc_oauth_descriptor_sha256",grant);
        set("adops.gsc_oauth_actor",actor);
    }
    private void authorize(UUID ws,UUID p,String actor,boolean owner){
        var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");
        if(owner&&!"OWNER".equals(roles.getFirst()))throw problem(403,"OWNER_REQUIRED");
    }
    private boolean isOwner(UUID ws,String actor){return count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=? AND role='OWNER'",ws,actor)==1;}
    private void lock(UUID ws,UUID p,String actor,boolean owner){db.queryForObject("SELECT s2_lock_project(?,?,?,?)::text",String.class,ws,p,actor,owner);}
    private void set(String key,String value){db.queryForObject("SELECT set_config(?,?,true)",String.class,key,value==null?"":value);}
    private <T>T in(UUID ws,Supplier<T> operation){
        if(ws==null||TransactionSynchronizationManager.isActualTransactionActive())throw problem(500,"INTERNAL_ERROR");
        try{return tx.execute(t->{db.execute("SET LOCAL TIME ZONE 'UTC'");set("adops.workspace_id",ws.toString());return operation.get();});}
        catch(DataAccessException e){String m=e.getMostSpecificCause().getMessage();if(m!=null&&m.contains("S3j QUOTA_LIMIT"))throw problem(429,"QUOTA_LIMIT");throw problem(409,"INTERNAL_ERROR");}
    }
    private int count(String sql,Object... args){return db.queryForObject(sql,Integer.class,args);}
    private static Problem problem(int status,String code){return new Problem(status,code);}
    private JsonNode parse(String v){try{return json.readTree(v);}catch(Exception e){throw problem(500,"INTERNAL_ERROR");}}
    private static UUID uuid(ResultSet r,String key)throws SQLException{return r.getObject(key,UUID.class);}
    private static Instant instant(ResultSet r,String key)throws SQLException{var x=r.getObject(key,OffsetDateTime.class);return x==null?null:x.toInstant();}
    private static Instant instant(ResultSet r,int i)throws SQLException{var x=r.getObject(i,OffsetDateTime.class);return x==null?null:x.toInstant();}
    private static OffsetDateTime stamp(Instant at){return at==null?null:OffsetDateTime.ofInstant(at.truncatedTo(ChronoUnit.MICROS),ZoneOffset.UTC);}
    private static void putInstant(ObjectNode o,String key,Instant x){if(x==null)o.putNull(key);else o.put(key,x.toString());}
    private static void putUuid(ObjectNode o,String key,UUID x){if(x==null)o.putNull(key);else o.put(key,x.toString());}
    private static void putText(ObjectNode o,String key,String x){if(x==null)o.putNull(key);else o.put(key,x);}
    private static void putInt(ObjectNode o,String key,Integer x){if(x==null)o.putNull(key);else o.put(key,x);}
    private static final class WorkerImpl implements Worker {
        private final GscReadRepository r;private final JdbcTemplate db;
        WorkerImpl(GscReadRepository r){this.r=r;this.db=r.db;}
        @Override public void verify(WorkerBinding b){r.in(b.workspaceId(),()->{bind(b);verifyLocked(b);return null;});}
        private void bind(WorkerBinding b){r.context(b.workspaceId(),b.projectId(),null,b.readBindingRevision(),b.grantBindingRevision());}
        private void verifyLocked(WorkerBinding b){
            if(!Boolean.TRUE.equals(db.queryForObject("SELECT s3j_read_worker_gate(?,?,?,?,?,?)",Boolean.class,b.workspaceId(),b.projectId(),b.grantBindingRevision(),b.readBindingRevision(),b.propertySha256(),b.clientIdSha256())))throw problem(503,"READ_DESCRIPTOR_STALE");
            if(!Boolean.TRUE.equals(db.queryForObject("""
                SELECT current_database()='adops_staging'
                AND NOT has_database_privilege(current_user,current_database(),'CREATE,TEMP')
                AND NOT has_schema_privilege(current_user,'public','CREATE')
                AND NOT has_table_privilege(current_user,'s3_gsc_grant_attempt','SELECT')
                AND NOT has_any_column_privilege(current_user,'s3_gsc_grant_attempt','SELECT,INSERT,UPDATE,REFERENCES')
                AND (SELECT pg_get_userbyid(datdba)='adops_owner' FROM pg_database WHERE datname=current_database())
                AND (SELECT pg_get_userbyid(nspowner)='adops_owner' FROM pg_namespace WHERE nspname='public')
                AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f') AND pg_get_userbyid(c.relowner)<>'adops_owner')
                AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p','v','m','f') AND
                  (has_table_privilege(current_user,c.oid,'UPDATE,TRUNCATE,REFERENCES,TRIGGER') OR (c.relname<>'s3_gsc_grant_secret' AND has_table_privilege(current_user,c.oid,'DELETE'))
                    OR (c.relname NOT IN ('s1_project','s1_config','s1_member','s2_domain_claim','s2_domain_proof','s2_domain_revocation','s2_scope_version','flyway_schema_history','s3_gsc_fixture_worker_binding','s3_gsc_grant','s3_gsc_grant_secret','s3_gsc_grant_event','s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_event','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result','s3_gsc_fixture_inspection_quota_slot') AND has_any_column_privilege(current_user,c.oid,'SELECT'))
                    OR (c.relname NOT IN ('s3_gsc_grant_nonce','s3_gsc_grant_event','s3_gsc_read_event','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result','s3_gsc_fixture_inspection_quota_slot') AND has_any_column_privilege(current_user,c.oid,'INSERT'))))
                AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind='S' AND has_sequence_privilege(current_user,c.oid,'USAGE,SELECT,UPDATE'))
                AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges cp WHERE grantee=current_user AND table_schema='public'
                   AND (is_grantable='YES' OR privilege_type='REFERENCES' OR (privilege_type='UPDATE' AND NOT(
                     table_name='s1_project' AND column_name='current_config_id' OR table_name='s2_domain_claim' AND column_name='id'
                     OR table_name='s3_gsc_grant' AND column_name='status'
                     OR table_name='s3_gsc_grant_secret' AND column_name IN ('nonce','ciphertext','secret_version','refresh_valid_until')
                     OR table_name='s3_gsc_read_job' AND column_name IN ('status','reason')))))
                AND NOT EXISTS(SELECT 1 FROM information_schema.role_table_grants WHERE grantee=current_user AND is_grantable='YES')
                AND NOT EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public'
                  AND has_function_privilege(current_user,p.oid,'EXECUTE') AND (p.prosecdef OR pg_get_userbyid(p.proowner)<>'adops_owner' OR p.proname NOT IN ('s3j_read_is_worker','s3j_read_pair','s3j_read_worker_gate','s3j_read_sha','s3j_read_records','s3j_read_encode','s3j_read_shape','s3j_read_hash','s3j_read_effective_expiry','s3j_read_version','s3j_read_plan_current','s3j_read_request','s3j_read_validate_plan','s3j_read_plan_guard','s3j_read_reason','s3j_read_active','s3j_read_context_job','s3j_read_context_lease','s3j_read_refresh_uncertain','s3j_read_permission_bad','s3j_read_reauth_causal','s3j_read_job_guard','s3j_read_event_guard','s3j_read_job_event','s3j_read_quota_key','s3j_read_quota_context','s3j_read_quota_reservation','s3j_read_quota_guard','s3j_read_intent_guard','s3j_read_intent_quota','s3j_read_dispatch_guard','s3j_read_completion_guard','s3j_read_refresh_access','s3j_read_cleanup_access','s3j_read_rotating','s3j_read_rotation_commit','s3j_read_nullable_hash','s3j_read_nullable_bool','s3j_read_bounded_int','s3j_read_time','s3j_read_decimal','s3j_read_enum','s3j_read_canonical_ref','s3j_read_url_list','s3j_read_inspection','s3j_read_sitemap','s3j_read_list','s3j_read_result_guard','s3j_read_result_commit','s3j_read_worker_lock_only','s2_lock_project','s2_require_current_fixture_scope','s2_immutable','s3j_current_scope','s3j_grant_guard','s3j_secret_guard','s3j_nonce_guard','s3j_nonce_register','s3j_event_guard','s3j_status_event')))
                AND has_column_privilege(current_user,'s3_gsc_grant_secret','ciphertext','SELECT')
                AND NOT has_table_privilege(current_user,'s3_gsc_grant_secret','INSERT,TRUNCATE,REFERENCES,TRIGGER')
                AND NOT has_table_privilege(current_user,'s3_gsc_fixture_worker_binding','INSERT,UPDATE,DELETE,TRUNCATE')
                AND NOT has_table_privilege(current_user,'s3_gsc_fixture_inspection_quota_slot','UPDATE,DELETE,TRUNCATE')
                AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relname IN ('s3_gsc_fixture_worker_binding','s3_gsc_grant_secret','s3_gsc_fixture_inspection_quota_slot','s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result','s3_gsc_read_event') AND (NOT c.relrowsecurity OR NOT c.relforcerowsecurity OR pg_get_userbyid(c.relowner)<>'adops_owner'))
                AND (SELECT array_agg(CAST(version AS int) ORDER BY CAST(version AS int)) FROM flyway_schema_history WHERE success AND version IS NOT NULL)=ARRAY[1,2,3,4,5,6,7,8,9,10,11,12,13,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,65,66,67,68,69]
                """,Boolean.class)))throw problem(503,"READ_DESCRIPTOR_STALE");
        }
        private WorkerBinding binding(Claim c){FrozenPlan f=c.plan();return new WorkerBinding(c.workspaceId(),c.projectId(),f.readBindingRevision(),f.grant().descriptorSha256(),f.grant().propertySha256(),f.clientIdSha256());}
        private void context(Claim c){bind(binding(c));r.set("adops.gsc_oauth_actor",c.plan().grant().owner());r.set("adops.gsc_read_job_id",c.jobId().toString());r.set("adops.gsc_read_lease_id",c.leaseId().toString());}
        private boolean activeLocked(Claim c){return Boolean.TRUE.equals(db.queryForObject("SELECT s3j_read_active(?,?,?,?)",Boolean.class,c.workspaceId(),c.projectId(),c.jobId(),c.leaseId()));}
        private <T>T with(Claim c,Supplier<T> operation){
            return r.in(c.workspaceId(),()->{context(c);r.lock(c.workspaceId(),c.projectId(),c.plan().grant().owner(),false);if(!activeLocked(c))throw problem(409,"GRANT_STALE");return operation.get();});
        }
        @Override public Optional<Claim> claim(WorkerBinding b,String exactAdminProperty){
            return r.in(b.workspaceId(),()->{
                bind(b);verifyLocked(b);r.lock(b.workspaceId(),b.projectId(),null,false);r.set("adops.gsc_read_admin_property",exactAdminProperty);
                var jobs=db.queryForList("""
                    SELECT j.id FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
                    WHERE j.workspace_id=? AND j.project_id=? AND j.status='QUEUED' AND j.queue_until>clock_timestamp() AND s3j_read_plan_current(pl)
                    AND s3j_read_validate_plan(pl,?) ORDER BY j.created_at,j.id LIMIT 1
                    """,UUID.class,b.workspaceId(),b.projectId(),exactAdminProperty);
                if(jobs.isEmpty())return Optional.empty();UUID id=jobs.getFirst();
                if(db.update("UPDATE s3_gsc_read_job SET status='RUNNING' WHERE workspace_id=? AND project_id=? AND id=? AND status='QUEUED'",b.workspaceId(),b.projectId(),id)!=1)return Optional.empty();
                return Optional.of(loadClaim(b.workspaceId(),b.projectId(),id));
            });
        }
        private Claim loadClaim(UUID ws,UUID p,UUID id){
            record J(UUID planId,UUID leaseId,Instant start,Instant deadline,long secretVersion){}
            J j=db.queryForObject("SELECT plan_id,lease_id,started_at,lease_until,secret_version FROM s3_gsc_read_job WHERE (workspace_id,project_id,id)=(?,?,?)",(x,n)->new J(uuid(x,"plan_id"),uuid(x,"lease_id"),instant(x,"started_at"),instant(x,"lease_until"),x.getLong("secret_version")),ws,p,id);
            FrozenPlan pl=db.queryForObject("""
                SELECT pl.*,g.verified_at,g.status,s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at) AS live_grant_expiry FROM s3_gsc_read_plan pl JOIN s3_gsc_grant g ON (g.workspace_id,g.project_id,g.id)=(pl.workspace_id,pl.project_id,pl.grant_id)
                WHERE (pl.workspace_id,pl.project_id,pl.id)=(?,?,?)
                """,(x,n)->{Grant grant=new Grant(uuid(x,"grant_id"),x.getLong("generation"),x.getString("owner_principal"),uuid(x,"config_version_id"),uuid(x,"scope_version_id"),x.getString("property_sha256"),
                    x.getString("grant_descriptor_sha256"),x.getString("permission_level"),instant(x,"verified_at"),instant(x,"live_grant_expiry"),x.getString("status"));
                    return new FrozenPlan(ws,p,uuid(x,"config_version_id"),uuid(x,"scope_version_id"),x.getString("scope_sha256"),grant,x.getString("property_type"),x.getString("read_descriptor_sha256"),x.getString("client_sha256"),x.getString("inventory_sha256"),x.getString("selection_sha256"),r.parse(x.getString("inspection_targets")),r.parse(x.getString("sitemap_targets")),x.getBoolean("include_list"),r.parse(x.getString("requests")));
                },ws,p,j.planId);
            return new Claim(ws,p,id,j.leaseId,j.start,j.deadline,pl,r.urls(ws,p,pl.scopeVersionId()),null,j.secretVersion);
        }
        @Override public void reap(WorkerBinding b){
            r.in(b.workspaceId(),()->{
                bind(b);verifyLocked(b);r.lock(b.workspaceId(),b.projectId(),null,false);
                record Stale(UUID id,UUID lease,String owner,UUID grantId,String status,String reason,String grantReason){}
                var list=db.query("""
                    SELECT j.id,j.lease_id,j.owner_principal,pl.grant_id,j.status,
                     CASE WHEN NOT EXISTS(SELECT 1 FROM s1_member m WHERE m.workspace_id=j.workspace_id AND m.principal=j.owner_principal AND m.role='OWNER') THEN 'OWNER_STALE'
                          WHEN g.status<>'ACTIVE' THEN CASE g.status WHEN 'REVOKED' THEN 'GRANT_REVOKED' WHEN 'EXPIRED' THEN 'GRANT_EXPIRED' WHEN 'REAUTH_REQUIRED' THEN 'GRANT_REAUTH_REQUIRED' ELSE 'GRANT_STALE' END
                          WHEN s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at)<=clock_timestamp() THEN 'GRANT_EXPIRED'
                          WHEN NOT s3j_current_scope(pl.workspace_id,pl.project_id,pl.config_version_id,pl.scope_version_id) THEN 'GRANT_STALE'
                          WHEN pl.grant_descriptor_sha256<>? THEN 'GRANT_STALE'
                          WHEN pl.read_descriptor_sha256<>? THEN 'READ_DESCRIPTOR_STALE'
                          WHEN j.status='QUEUED' THEN 'QUEUE_EXPIRED' ELSE 'LEASE_EXPIRED_BEFORE_DISPATCH' END reason,
                     CASE WHEN g.status='ACTIVE' AND s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at)<=clock_timestamp() THEN 'EXPIRED'
                       WHEN g.status='ACTIVE' AND (NOT EXISTS(SELECT 1 FROM s1_member m WHERE m.workspace_id=j.workspace_id AND m.principal=j.owner_principal AND m.role='OWNER')
                        OR NOT s3j_current_scope(pl.workspace_id,pl.project_id,pl.config_version_id,pl.scope_version_id) OR pl.grant_descriptor_sha256<>?) THEN 'BLOCKED_STALE' ELSE NULL END grant_reason
                    FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
                     JOIN s3_gsc_grant g ON (g.workspace_id,g.project_id,g.id)=(pl.workspace_id,pl.project_id,pl.grant_id)
                    WHERE (j.workspace_id,j.project_id)=(?,?) AND j.status IN ('QUEUED','RUNNING') AND (s3j_read_plan_current(pl) IS NOT TRUE OR
                    (j.status='QUEUED' AND j.queue_until<=clock_timestamp()) OR (j.status='RUNNING' AND j.lease_until<=clock_timestamp()))
                    """,(x,n)->new Stale(uuid(x,"id"),uuid(x,"lease_id"),x.getString("owner_principal"),uuid(x,"grant_id"),x.getString("status"),x.getString("reason"),x.getString("grant_reason")),
                    b.grantBindingRevision(),b.readBindingRevision(),b.grantBindingRevision(),b.workspaceId(),b.projectId());
                for(Stale s:list){
                    r.set("adops.gsc_oauth_actor",s.owner);r.set("adops.gsc_read_job_id",s.id.toString());r.set("adops.gsc_read_lease_id",s.lease==null?"":s.lease.toString());
                    db.update("UPDATE s3_gsc_read_job SET status='FAILED',reason=? WHERE (workspace_id,project_id,id)=(?,?,?) AND status IN ('QUEUED','RUNNING')",s.reason,b.workspaceId(),b.projectId(),s.id);
                    if(s.grantReason!=null)db.update("UPDATE s3_gsc_grant SET status=? WHERE (workspace_id,project_id,id)=(?,?,?) AND status='ACTIVE'",s.grantReason,b.workspaceId(),b.projectId(),s.grantId);
                }
                return null;
            });
        }
        @Override public boolean active(Claim c){
            try{return r.in(c.workspaceId(),()->{context(c);r.lock(c.workspaceId(),c.projectId(),null,false);return activeLocked(c);});}
            catch(Problem e){return false;}
        }
        @Override public Intent reserve(Claim c,int position,String endpoint,String requestSha256){
            UUID id=UUID.randomUUID();
            return with(c,()->{db.update("""
                INSERT INTO s3_gsc_read_intent(workspace_id,project_id,job_id,id,position,endpoint,request_sha256,lease_id,secret_version)
                VALUES(?,?,?,?,?,?,?,?,?)
                """,c.workspaceId(),c.projectId(),c.jobId(),id,position,endpoint,requestSha256,c.leaseId(),c.secretVersion());
                return new Intent(id,position);});
        }
        @Override public RefreshSecret secret(Claim c,Intent i){
            if(i.position()!=0)throw problem(409,"REFRESH_CRYPTO_REJECTED");
            return with(c,()->db.query("""
                SELECT x.key_id,x.secret_version,x.secret_revision,x.nonce,x.ciphertext
                FROM s3_gsc_grant_secret x JOIN s3_gsc_read_intent i ON (i.workspace_id,i.project_id)=(x.workspace_id,x.project_id)
                WHERE (x.workspace_id,x.project_id,x.grant_id)=(?,?,?) AND (i.job_id,i.id,i.position,i.lease_id)=(?,?,0,?) AND x.secret_version=i.secret_version
                """,(x,n)->new RefreshSecret(x.getString(1),x.getLong(2),new Envelope(x.getString(3),x.getBytes(4),x.getBytes(5))),c.workspaceId(),c.projectId(),c.plan().grant().id(),c.jobId(),i.id(),c.leaseId()).stream().findFirst().orElseThrow(()->problem(409,"REFRESH_CRYPTO_REJECTED")));
        }
        @Override public void preDial(Claim c,Intent i){
            with(c,()->{db.update("INSERT INTO s3_gsc_read_dispatch(workspace_id,project_id,job_id,intent_id) VALUES(?,?,?,?)",c.workspaceId(),c.projectId(),c.jobId(),i.id());return null;});
        }
        @Override public void completeRefresh(Claim c,Intent i,RefreshCompletion a){
            if(i.position()!=0)throw problem(409,"REFRESH_INVALID_RESPONSE");
            with(c,()->{
                Instant expiry=a.refreshValidUntil();
                if("VALID_ROTATED".equals(a.outcome())){
                    if(a.rotated()==null||!"gsc-aes256-gcm-v1".equals(a.rotated().revision())||a.afterVersion()==null||a.beforeVersion()==null)throw problem(409,"REFRESH_INVALID_RESPONSE");
                    if(expiry==null||expiry.isAfter(c.plan().grant().effectiveExpiresAt()))expiry=c.plan().grant().effectiveExpiresAt();
                    // A shorter past rotation cannot be extended by a new response.
                    Instant current=db.queryForObject("SELECT refresh_valid_until FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(?,?,?)",(x,n)->instant(x,1),c.workspaceId(),c.projectId(),c.plan().grant().id());
                    if(current!=null&&expiry.isAfter(current))expiry=current;
                    if(db.update("UPDATE s3_gsc_grant_secret SET nonce=?,ciphertext=?,secret_version=?,refresh_valid_until=? WHERE (workspace_id,project_id,grant_id)=(?,?,?) AND secret_version=?",
                        a.rotated().nonce(),a.rotated().ciphertext(),a.afterVersion(),stamp(expiry),c.workspaceId(),c.projectId(),c.plan().grant().id(),a.beforeVersion())!=1)throw problem(409,"REFRESH_CRYPTO_REJECTED");
                }else if(a.rotated()!=null||expiry!=null)throw problem(409,"REFRESH_INVALID_RESPONSE");
                db.update("""
                    INSERT INTO s3_gsc_read_completion(workspace_id,project_id,job_id,intent_id,outcome,http_status,body_bytes,fetched_at,before_version,after_version,refresh_valid_until)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?)
                    """,c.workspaceId(),c.projectId(),c.jobId(),i.id(),a.outcome(),a.status(),a.responseBytes(),stamp(a.fetchedAt()),a.beforeVersion(),a.afterVersion(),stamp(expiry));
                return null;
            });
        }
        @Override public void completeRead(Claim c,Intent i,ReadCompletion a){
            if(i.position()==0)throw problem(409,"INVALID_RESPONSE");
            with(c,()->{db.update("""
                INSERT INTO s3_gsc_read_completion(workspace_id,project_id,job_id,intent_id,outcome,http_status,body_bytes,body_sha256,fetched_at,property_permission)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,c.workspaceId(),c.projectId(),c.jobId(),i.id(),a.outcome(),a.status(),a.bytes(),a.responseSha256(),stamp(a.fetchedAt()),a.propertyPermission());return null;});
        }
        @Override public void finish(Claim c,JsonNode receipt){
            with(c,()->{
                db.update("INSERT INTO s3_gsc_read_result(workspace_id,project_id,job_id,receipt) VALUES(?,?,?,?::jsonb)",c.workspaceId(),c.projectId(),c.jobId(),receipt.toString());
                if(db.update("UPDATE s3_gsc_read_job SET status='COMPLETED',reason=NULL WHERE (workspace_id,project_id,id,lease_id)=(?,?,?,?) AND status='RUNNING'",c.workspaceId(),c.projectId(),c.jobId(),c.leaseId())!=1)throw problem(409,"GRANT_STALE");
                return null;
            });
        }
        @Override public void fail(Claim c,String status,String reason){
            if(!Set.of("FAILED","UNKNOWN_OUTCOME","CANCELLED").contains(status))throw problem(409,"INTERNAL_ERROR");
            r.in(c.workspaceId(),()->{context(c);r.lock(c.workspaceId(),c.projectId(),null,false);
                db.update("UPDATE s3_gsc_read_job SET status=?,reason=? WHERE (workspace_id,project_id,id,lease_id)=(?,?,?,?) AND status='RUNNING'",status,reason,c.workspaceId(),c.projectId(),c.jobId(),c.leaseId());return null;});
        }
    }
}
