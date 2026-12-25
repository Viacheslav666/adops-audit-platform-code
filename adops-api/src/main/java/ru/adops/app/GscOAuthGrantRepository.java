package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import ru.adops.app.connector.gsc.GscOAuthSafety.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

/** Grant-only fixture persistence. No provider dispatch or grant-secret read method. */
@Repository
class GscOAuthGrantRepository {
    record Current(UUID configVersionId,UUID scopeVersionId,String scopeSha256,String expectedDomain,List<String> scopeUrls,boolean eligible){Current{scopeUrls=List.copyOf(scopeUrls);}}
    record Attempt(Pending pending,String status,String keyId,Envelope encryptedVerifier){
        @Override public String toString(){return "Attempt[REDACTED]";}
    }
    record Grant(UUID id,Binding binding,String owner,String permissionLevel,Instant verifiedAt,Instant expiresAt,String status,boolean fixtureOnly){}
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code){super(code,null,false,false);this.status=status;this.code=code;}
        int status(){return status;}String code(){return code;}
    }
    private static final Set<String> TERMINAL_REASON=Set.of("DENIED","INVALID_INPUT","INVALID_STATE","INVALID_TOKEN_RESPONSE","MISSING_REFRESH","SCOPE_DENIED","TOKEN_EXPIRED","CRYPTO_REJECTED","PROPERTY_DENIED","PROPERTY_MISMATCH","SOURCE_UNAVAILABLE","CONFIG_STALE","SCOPE_STALE","DESCRIPTOR_STALE","OWNER_REVOKED","SESSION_STALE","CANCELLED","INTERNAL_ERROR","EXPIRED");
    private static final Set<String> PERMISSIONS=Set.of("SITE_OWNER","SITE_FULL_USER","SITE_RESTRICTED_USER");
    private final JdbcTemplate db;private final TransactionTemplate tx;
    GscOAuthGrantRepository(JdbcTemplate db,PlatformTransactionManager manager){this.db=db;tx=new TransactionTemplate(manager);tx.setTimeout(10);}
    Current current(UUID ws,UUID p,String actor,boolean owner){
        return in(ws,()->{authorize(ws,p,actor,owner);lock(ws,p,actor,owner);return currentLocked(ws,p);});
    }
    private Current currentLocked(UUID ws,UUID p){
        UUID cfg=db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);
        String domain=cfg==null?null:db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
        var scopes=db.query("SELECT id,scope_sha256 FROM s2_scope_version WHERE workspace_id=? AND project_id=? ORDER BY version DESC LIMIT 1",(r,n)->new Scope(r.getObject(1,UUID.class),r.getString(2)),ws,p);
        if(scopes.isEmpty())return new Current(cfg,null,null,domain,List.of(),false);
        var scope=scopes.getFirst();
        List<String> urls=db.queryForList("SELECT j->>'url' FROM s2_scope_version s CROSS JOIN jsonb_array_elements(s.targets) j WHERE s.workspace_id=? AND s.project_id=? AND s.id=? ORDER BY (j->>'url') COLLATE \"C\"",String.class,ws,p,scope.id());
        boolean ok=Boolean.TRUE.equals(db.queryForObject("SELECT s3j_current_scope(?,?,?,?)",Boolean.class,ws,p,cfg,scope.id()));
        return new Current(cfg,scope.id(),scope.sha(),domain,urls,ok);
    }
    private record Scope(UUID id,String sha){}
    Optional<Grant> status(UUID ws,UUID p,String actor){return status(ws,p,actor,null);}
    Optional<Grant> status(UUID ws,UUID p,String actor,String currentDescriptor){
        if(currentDescriptor!=null&&!sha(currentDescriptor))throw problem(400,"INVALID_GSC_BINDING");
        return in(ws,()->{
            authorize(ws,p,actor,false);lock(ws,p,actor,false);
            var prior=db.query("SELECT id,workspace_id,project_id,config_version_id,scope_version_id,property_sha256,descriptor_sha256,owner_principal,permission_level,verified_at,s3j_read_effective_expiry(workspace_id,project_id,id,expires_at),status FROM s3_gsc_grant WHERE workspace_id=? AND project_id=? ORDER BY generation DESC LIMIT 1",this::grant,ws,p).stream().findFirst();
            return prior.map(g->{
                String status=g.status();if(!Set.of("REVOKED","EXPIRED").contains(status)&&!Boolean.TRUE.equals(db.queryForObject("SELECT ?::timestamptz>clock_timestamp()",Boolean.class,stamp(g.expiresAt()))))status="EXPIRED";
                else if("ACTIVE".equals(status)&&(!isOwner(ws,g.owner())||!Boolean.TRUE.equals(db.queryForObject("SELECT s3j_current_scope(?,?,?,?)",Boolean.class,ws,p,g.binding().configVersionId(),g.binding().scopeVersionId()))||(currentDescriptor!=null&&!currentDescriptor.equals(g.binding().descriptorSha256()))))status="BLOCKED_STALE";
                return new Grant(g.id(),g.binding(),g.owner(),g.permissionLevel(),g.verifiedAt(),g.expiresAt(),status,true);
            });
        });
    }
    Pending issue(Pending pending,String keyId,Envelope verifier){
        Objects.requireNonNull(pending);requireEnvelope(keyId,verifier);
        Pending exact=new Pending(pending.binding(),pending.stateSha256(),pending.createdAt().truncatedTo(ChronoUnit.MICROS),pending.expiresAt().truncatedTo(ChronoUnit.MICROS));
        var b=exact.binding().binding();String actor=exact.binding().ownerPrincipal();
        try{return in(b.workspaceId(),()->{
            authorize(b.workspaceId(),b.projectId(),actor,true);lock(b.workspaceId(),b.projectId(),actor,true);context(exact);expire(b.workspaceId(),b.projectId());invalidateStale(b.workspaceId(),b.projectId(),b.descriptorSha256());
            if(!bindingCurrent(exact))throw problem(409,"GSC_BINDING_STALE");
            if(count("SELECT count(*)::int FROM s3_gsc_grant_attempt WHERE workspace_id=? AND project_id=? AND status IN ('PENDING','EXCHANGING')",b.workspaceId(),b.projectId())>0)throw problem(409,"GSC_ATTEMPT_ACTIVE");
            if(count("SELECT count(*)::int FROM s3_gsc_grant_attempt WHERE workspace_id=? AND project_id=? AND created_at>=clock_timestamp()-interval '1 hour'",b.workspaceId(),b.projectId())>=3)throw problem(429,"GSC_ATTEMPT_RATE_LIMIT");
            if(count("SELECT count(*)::int FROM s3_gsc_grant_attempt WHERE workspace_id=? AND project_id=?",b.workspaceId(),b.projectId())>=1000)throw problem(409,"GSC_ATTEMPT_LIMIT");
            db.update("""
                INSERT INTO s3_gsc_grant_attempt(workspace_id,project_id,id,owner_principal,config_version_id,scope_version_id,property_sha256,descriptor_sha256,session_binding_sha256,state_sha256,created_at,expires_at,status,key_id,nonce,ciphertext,secret_revision,secret_version)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?,?,?,1)
                """,b.workspaceId(),b.projectId(),b.id(),actor,b.configVersionId(),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256(),exact.binding().sessionBindingSha256(),exact.stateSha256(),stamp(exact.createdAt()),stamp(exact.expiresAt()),keyId,verifier.nonce(),verifier.ciphertext(),verifier.revision());
            return exact;
        });}catch(org.springframework.dao.DataIntegrityViolationException e){throw problem(409,"GSC_ATTEMPT_CONFLICT");}
    }
    Optional<Attempt> lookup(UUID ws,UUID p,UUID attemptId,String actor){
        return in(ws,()->{authorize(ws,p,actor,true);lock(ws,p,actor,true);set("adops.gsc_oauth_actor",actor);expire(ws,p);return attempt(ws,p,attemptId).filter(x->"PENDING".equals(x.status())&&actor.equals(x.pending().binding().ownerPrincipal()));});
    }
    Optional<Attempt> reserve(Pending pending,String keyId){
        var b=pending.binding().binding();String actor=pending.binding().ownerPrincipal();
        return in(b.workspaceId(),()->{
            authorize(b.workspaceId(),b.projectId(),actor,true);lock(b.workspaceId(),b.projectId(),actor,true);context(pending);expire(b.workspaceId(),b.projectId());
            var old=attempt(b.workspaceId(),b.projectId(),b.id());
            if(old.isEmpty()||!same(pending,old.get().pending())||!"PENDING".equals(old.get().status())||!Objects.equals(keyId,old.get().keyId())||!bindingCurrent(pending))return Optional.empty();
            int changed=db.update("UPDATE s3_gsc_grant_attempt SET status='EXCHANGING' WHERE workspace_id=? AND project_id=? AND id=? AND status='PENDING' AND state_sha256=? AND session_binding_sha256=? AND expires_at>clock_timestamp()",b.workspaceId(),b.projectId(),b.id(),pending.stateSha256(),pending.binding().sessionBindingSha256());
            return changed==1?attempt(b.workspaceId(),b.projectId(),b.id()):Optional.empty();
        });
    }
    boolean currentExchange(Pending pending){
        var b=pending.binding().binding();String actor=pending.binding().ownerPrincipal();
        return in(b.workspaceId(),()->{
            if(!isOwner(b.workspaceId(),actor))return false;
            lock(b.workspaceId(),b.projectId(),actor,true);context(pending);expire(b.workspaceId(),b.projectId());
            return exchanging(pending)&&bindingCurrent(pending);
        });
    }
    boolean finish(Pending pending,UUID grantId,String permission,Instant verifiedAt,Instant expiresAt,String keyId,Envelope refresh){
        requireEnvelope(keyId,refresh);
        if(grantId==null||!PERMISSIONS.contains(permission)||verifiedAt==null||expiresAt==null||!expiresAt.isAfter(verifiedAt)||expiresAt.isAfter(verifiedAt.plus(Duration.ofDays(30))))throw problem(400,"INVALID_GSC_GRANT");
        var b=pending.binding().binding();String actor=pending.binding().ownerPrincipal();
        try{return in(b.workspaceId(),()->{
            if(!isOwner(b.workspaceId(),actor))return false;
            lock(b.workspaceId(),b.projectId(),actor,true);context(pending);expire(b.workspaceId(),b.projectId());
            if(!exchanging(pending)||!bindingCurrent(pending))return false;
            // Deliberate new consent replaces the old local grant only on atomic successful finish.
            db.update("UPDATE s3_gsc_grant SET status='REVOKED' WHERE workspace_id=? AND project_id=? AND status='ACTIVE'",b.workspaceId(),b.projectId());
            db.update("""
                INSERT INTO s3_gsc_grant(workspace_id,project_id,id,attempt_id,owner_principal,config_version_id,scope_version_id,property_sha256,descriptor_sha256,generation,permission_level,verified_at,expires_at,status)
                VALUES(?,?,?,?,?,?,?,?,?,1,?,?,?,'ACTIVE')
                """,b.workspaceId(),b.projectId(),grantId,b.id(),actor,b.configVersionId(),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256(),permission,stamp(verifiedAt),stamp(expiresAt));
            db.update("INSERT INTO s3_gsc_grant_secret(workspace_id,project_id,grant_id,key_id,nonce,ciphertext,secret_revision,secret_version) VALUES(?,?,?,?,?,?,?,1)",b.workspaceId(),b.projectId(),grantId,keyId,refresh.nonce(),refresh.ciphertext(),refresh.revision());
            if(db.update("UPDATE s3_gsc_grant_attempt SET status='CONSUMED' WHERE workspace_id=? AND project_id=? AND id=? AND status='EXCHANGING'",b.workspaceId(),b.projectId(),b.id())!=1)throw problem(409,"GSC_ATTEMPT_STALE");
            return true;
        });}catch(org.springframework.dao.DataIntegrityViolationException e){throw problem(409,"GSC_GRANT_CONFLICT");}
    }
    boolean fail(Pending pending,String terminalStatus,String reason){
        if(!Set.of("FAILED","CANCELLED","EXPIRED").contains(terminalStatus)||!TERMINAL_REASON.contains(reason))throw problem(400,"INVALID_GSC_FAILURE");
        var b=pending.binding().binding();String actor=pending.binding().ownerPrincipal();
        return in(b.workspaceId(),()->{
            lock(b.workspaceId(),b.projectId(),actor,false);context(pending);
            var prior=attempt(b.workspaceId(),b.projectId(),b.id());
            if(prior.isEmpty()||!same(pending,prior.get().pending())||!Set.of("PENDING","EXCHANGING").contains(prior.get().status()))return false;
            if(!Boolean.TRUE.equals(db.queryForObject("SELECT ?::timestamptz>clock_timestamp()",Boolean.class,stamp(pending.expiresAt())))){
                return db.update("UPDATE s3_gsc_grant_attempt SET status='EXPIRED',reason='EXPIRED' WHERE workspace_id=? AND project_id=? AND id=? AND status IN ('PENDING','EXCHANGING')",b.workspaceId(),b.projectId(),b.id())==1;
            }
            if("EXPIRED".equals(terminalStatus))return false;
            return db.update("UPDATE s3_gsc_grant_attempt SET status=?,reason=? WHERE workspace_id=? AND project_id=? AND id=? AND status IN ('PENDING','EXCHANGING')",terminalStatus,reason,b.workspaceId(),b.projectId(),b.id())==1;
        });
    }
    boolean disconnect(UUID ws,UUID p,String actor,UUID grantId){
        return in(ws,()->{
            authorize(ws,p,actor,true);lock(ws,p,actor,true);set("adops.gsc_oauth_actor",actor);expire(ws,p);
            var rows=db.queryForList("SELECT status FROM s3_gsc_grant WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,grantId);
            if(rows.isEmpty())return false;
            boolean latest=Boolean.TRUE.equals(db.queryForObject("SELECT id=? FROM s3_gsc_grant WHERE workspace_id=? AND project_id=? ORDER BY generation DESC LIMIT 1",Boolean.class,grantId,ws,p));
            if(latest){
                set("adops.gsc_oauth_disconnect","on");
                db.update("UPDATE s3_gsc_grant_attempt SET status='CANCELLED',reason='CANCELLED' WHERE workspace_id=? AND project_id=? AND status IN ('PENDING','EXCHANGING')",ws,p);
            }
            if(Set.of("REVOKED","EXPIRED").contains(rows.getFirst()))return true;
            return db.update("UPDATE s3_gsc_grant SET status='REVOKED' WHERE workspace_id=? AND project_id=? AND id=? AND status IN ('ACTIVE','BLOCKED_STALE','REAUTH_REQUIRED')",ws,p,grantId)==1;
        });
    }
    private void invalidateStale(UUID ws,UUID p,String descriptor){
        db.update("UPDATE s3_gsc_grant g SET status='BLOCKED_STALE' WHERE g.workspace_id=? AND g.project_id=? AND g.status='ACTIVE' AND (NOT EXISTS(SELECT 1 FROM s1_member m WHERE m.workspace_id=g.workspace_id AND m.principal=g.owner_principal AND m.role='OWNER') OR NOT s3j_current_scope(g.workspace_id,g.project_id,g.config_version_id,g.scope_version_id) OR g.descriptor_sha256<>?)",ws,p,descriptor);
    }
    private void expire(UUID ws,UUID p){
        db.update("UPDATE s3_gsc_grant_attempt SET status='EXPIRED',reason='EXPIRED' WHERE workspace_id=? AND project_id=? AND status IN ('PENDING','EXCHANGING') AND expires_at<=clock_timestamp()",ws,p);
        db.update("UPDATE s3_gsc_grant SET status='EXPIRED' WHERE workspace_id=? AND project_id=? AND status IN ('ACTIVE','BLOCKED_STALE','REAUTH_REQUIRED') AND s3j_read_effective_expiry(workspace_id,project_id,id,expires_at)<=clock_timestamp()",ws,p);
    }
    private boolean exchanging(Pending p){var b=p.binding().binding();return attempt(b.workspaceId(),b.projectId(),b.id()).filter(a->"EXCHANGING".equals(a.status())&&same(p,a.pending())).isPresent();}
    private boolean bindingCurrent(Pending p){
        var b=p.binding().binding();
        return isOwner(b.workspaceId(),p.binding().ownerPrincipal())&&Boolean.TRUE.equals(db.queryForObject("SELECT s3j_current_scope(?,?,?,?)",Boolean.class,b.workspaceId(),b.projectId(),b.configVersionId(),b.scopeVersionId()));
    }
    private Optional<Attempt> attempt(UUID ws,UUID p,UUID id){
        return db.query("SELECT id,workspace_id,project_id,config_version_id,scope_version_id,property_sha256,descriptor_sha256,owner_principal,session_binding_sha256,state_sha256,created_at,expires_at,status,key_id,nonce,ciphertext,secret_revision FROM s3_gsc_grant_attempt WHERE workspace_id=? AND project_id=? AND id=?",this::attemptRow,ws,p,id).stream().findFirst();
    }
    private Attempt attemptRow(ResultSet r,int ignored)throws SQLException{
        Binding b=binding(r);Pending p=new Pending(new StateBinding(b,r.getString(8),r.getString(9)),r.getString(10),instant(r,11),instant(r,12));
        String status=r.getString(13),keyId=r.getString(14);Envelope e=keyId==null?null:new Envelope(r.getString(17),r.getBytes(15),r.getBytes(16));
        return new Attempt(p,status,keyId,e);
    }
    private Grant grant(ResultSet r,int ignored)throws SQLException{
        Binding b=binding(r);return new Grant(b.id(),b,r.getString(8),r.getString(9),instant(r,10),instant(r,11),r.getString(12),true);
    }
    private static Binding binding(ResultSet r)throws SQLException{return new Binding(r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(1,UUID.class),r.getObject(4,UUID.class),r.getObject(5,UUID.class),r.getString(6),r.getString(7));}
    private static Instant instant(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private static OffsetDateTime stamp(Instant at){return OffsetDateTime.ofInstant(at.truncatedTo(ChronoUnit.MICROS),ZoneOffset.UTC);}
    private static boolean same(Pending a,Pending b){return a.binding().equals(b.binding())&&a.stateSha256().equals(b.stateSha256())&&a.createdAt().truncatedTo(ChronoUnit.MICROS).equals(b.createdAt())&&a.expiresAt().truncatedTo(ChronoUnit.MICROS).equals(b.expiresAt());}
    private void context(Pending p){
        set("adops.gsc_oauth_fixture_enabled","on");set("adops.gsc_oauth_descriptor_sha256",p.binding().binding().descriptorSha256());set("adops.gsc_oauth_property_sha256",p.binding().binding().propertySha256());set("adops.gsc_oauth_session_sha256",p.binding().sessionBindingSha256());set("adops.gsc_oauth_actor",p.binding().ownerPrincipal());
    }
    private void set(String key,String value){db.queryForObject("SELECT set_config(?,?,true)",String.class,key,value);}
    private void lock(UUID ws,UUID p,String actor,boolean owner){db.queryForObject("SELECT s2_lock_project(?,?,?,?)::text",String.class,ws,p,actor,owner);}
    private boolean isOwner(UUID ws,String actor){return count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=? AND role='OWNER'",ws,actor)==1;}
    private void authorize(UUID ws,UUID p,String actor,boolean owner){
        var role=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(role.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");
        if(owner&&!role.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");
    }
    private int count(String sql,Object...args){return db.queryForObject(sql,Integer.class,args);}
    private static boolean sha(String x){return x!=null&&x.matches("[0-9a-f]{64}");}
    private static void requireEnvelope(String key,Envelope e){if(key==null||!key.matches("[A-Za-z0-9._:-]{1,128}")||e==null||!GscOAuthSafety.REVISION.equals(e.revision()))throw problem(400,"INVALID_GSC_SECRET_ENVELOPE");}
    private <T>T in(UUID ws,Supplier<T> action){if(ws==null||TransactionSynchronizationManager.isActualTransactionActive())throw problem(500,"INVALID_GSC_TRANSACTION");return tx.execute(status->{set("adops.workspace_id",ws.toString());return action.get();});}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
