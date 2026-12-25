package ru.adops.app;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.http.HttpStatus;
import java.time.Instant;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/** Staging pilot fail-closed authorization, independently rechecks current scoped OWNER before intent/dial. */
@Component
final class PilotAuthorization {
    enum Feature{SCOPE_SETUP,DNS_PROOF,LIVE_HTTP,CRAWLSEO,CANONRY,CANONRY_GRAPH,OPENSEO,ELMO}
    record Project(UUID workspaceId,UUID projectId){}
    static final String SCOPE_DIGEST=sha("scope-setup-v1");
    private final AdopsRuntimeMode mode;private final JdbcTemplate db;private final TransactionTemplate tx;private final ObjectProvider<StagingReadiness> readiness;
    PilotAuthorization(AdopsRuntimeMode mode,JdbcTemplate db,PlatformTransactionManager manager,ObjectProvider<StagingReadiness> readiness){
        this.mode=mode;this.db=db;this.readiness=readiness;tx=new TransactionTemplate(manager);tx.setTimeout(3); // live consent validator takes short row locks; never held over I/O.
    }
    boolean pilot(){return mode.pilot();}
    boolean permits(UUID ws,UUID p,String actor,Feature f,String digest,Instant now){
        if(!mode.staging())return true; // existing dev/test pilot rules unchanged
        if(!staticMatch(ws,p,actor,f,digest,now)||!verified())return false;
        try{return scoped(ws,()->owner(ws,p,actor));}catch(RuntimeException denied){return false;}
    }
    void require(UUID ws,UUID p,String actor,Feature f,String digest,Instant now){if(!permits(ws,p,actor,f,digest,now))throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"PILOT_POLICY_DENIED","Staging pilot authorization denied");}
    boolean featureAllowed(UUID ws,UUID p,Feature f,String digest){
        if(!mode.staging())return true;
        if(!mode.pilot()||digest==null||!mode.policy().unexpired(Instant.now())||!mode.policy().stillSame()||!verified())return false;
        var e=mode.policy().entry(ws,p).orElse(null);if(e==null||!digest.equals(e.features().get(f)))return false;
        return e.ownerPrincipals().stream().anyMatch(a->permits(ws,p,a,f,digest,Instant.now()));
    }
    String blocker(){return mode.pilot()&&!mode.policy().unexpired(Instant.now())?"PILOT_POLICY_EXPIRED":"PILOT_POLICY_DENIED";}
    List<Project> projects(Feature f,String digest){if(!mode.pilot()||digest==null||!mode.policy().unexpired(Instant.now())||!mode.policy().stillSame()||!verified())return List.of();return mode.policy().entries().stream()
        .filter(e->digest.equals(e.features().get(f))).map(e->new Project(e.workspaceId(),e.projectId())).toList();}
    /** Exact active import/run identity, immutable creator and current owner. Used before reserving and at physical dial. */
    boolean permitsBound(UUID ws,UUID p,UUID id,Feature feature,String digest){
        if(!mode.staging())return true;
        if(!mode.pilot()||digest==null||!verified())return false;Instant now=Instant.now();
        try{return scoped(ws,()->{
            String sql=switch(feature){
                case CRAWLSEO -> "SELECT created_by FROM s3_crawlseo_import";
                case CANONRY -> "SELECT created_by FROM s3_canonry_import";
                case CANONRY_GRAPH -> "SELECT created_by FROM s3_canonry_graph_import";
                case OPENSEO -> "SELECT created_by FROM s3_openseo_import";
                case ELMO -> "SELECT created_by FROM s3_elmo_import";
                case LIVE_HTTP -> "SELECT created_by FROM s2_live_run";
                default -> throw new IllegalArgumentException("Invalid bound pilot feature");
            };
            List<String> actors;
            if(feature==Feature.LIVE_HTTP)actors=db.queryForList(sql+" r WHERE workspace_id=? AND project_id=? AND id=? AND status='RUNNING' AND s2d_consent_is_current(workspace_id,project_id,consent_id) AND EXISTS(SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(r.workspace_id,r.project_id,r.id) AND j.status='RUNNING' AND j.lease_until>clock_timestamp())",String.class,ws,p,id);
            else if(feature==Feature.CANONRY_GRAPH)actors=db.queryForList(sql+" g WHERE workspace_id=? AND project_id=? AND id=? AND status='RUNNING' AND binding_sha256=? AND lease_until>clock_timestamp() AND EXISTS(SELECT 1 FROM s1_project p WHERE (p.workspace_id,p.id,p.current_config_id)=(g.workspace_id,g.project_id,g.config_version_id))",String.class,ws,p,id,digest);
            else actors=db.queryForList(sql+" WHERE workspace_id=? AND project_id=? AND id=? AND status='RUNNING' AND binding_sha256=? AND lease_until>clock_timestamp()",String.class,ws,p,id,digest);
            return actors.size()==1&&staticMatch(ws,p,actors.getFirst(),feature,digest,now)&&owner(ws,p,actors.getFirst());
        });}catch(RuntimeException denied){return false;}
    }
    void requireBound(UUID ws,UUID p,UUID id,Feature f,String digest){if(!permitsBound(ws,p,id,f,digest))throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"PILOT_POLICY_DENIED","Staging pilot authorization denied");}
    void requireProofAttempt(UUID ws,UUID p,UUID claim,UUID attempt,String actor,String digest){
        if(!mode.staging())return;
        if(!staticMatch(ws,p,actor,Feature.DNS_PROOF,digest,Instant.now())||!verified())throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"PILOT_POLICY_DENIED","Staging pilot authorization denied");
        boolean ok=false;
        try{ok=scoped(ws,()->owner(ws,p,actor)&&Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM s2_txt_verification_attempt a JOIN s2_domain_claim c ON (a.workspace_id,a.project_id,a.claim_id)=(c.workspace_id,c.project_id,c.id)
            WHERE a.workspace_id=? AND a.project_id=? AND a.claim_id=? AND a.id=? AND a.requested_by=? AND a.source='CONTROLLED_DNS_TXT'
             AND a.deadline_at>clock_timestamp() AND c.expires_at>clock_timestamp()
             AND NOT EXISTS(SELECT 1 FROM s2_domain_revocation r WHERE (r.workspace_id,r.project_id,r.claim_id)=(a.workspace_id,a.project_id,a.claim_id))
             AND NOT EXISTS(SELECT 1 FROM s2_txt_verification_result r WHERE (r.workspace_id,r.project_id,r.claim_id,r.attempt_id)=(a.workspace_id,a.project_id,a.claim_id,a.id)))
            """,Boolean.class,ws,p,claim,attempt,actor)));}catch(RuntimeException rejected){ok=false;}
        if(!ok)throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"PILOT_POLICY_DENIED","Staging pilot authorization denied");
    }
    private boolean staticMatch(UUID ws,UUID p,String actor,Feature f,String digest,Instant now){return mode.pilot()&&mode.allows(ws)&&actor!=null&&digest!=null&&mode.policy().matches(ws,p,actor,f,digest,now)&&mode.policy().unexpired(Instant.now())&&mode.policy().stillSame();}
    private boolean verified(){try{var r=readiness.getIfAvailable();if(r==null)return false;r.requireVerified();return true;}catch(RuntimeException denied){return false;}}
    private boolean owner(UUID ws,UUID p,String actor){return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM s1_member m JOIN s1_project p ON p.workspace_id=m.workspace_id WHERE m.workspace_id=? AND p.id=? AND m.principal=? AND m.role='OWNER')",Boolean.class,ws,p,actor));}
    private <T>T scoped(UUID ws,Supplier<T> operation){
        if(TransactionSynchronizationManager.isActualTransactionActive()){
            if(!ws.toString().equals(db.queryForObject("SELECT current_setting('adops.workspace_id',true)",String.class)))throw new IllegalStateException("Incorrect tenant scope");
            return operation.get();
        }
        return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});
    }
    static String sha(String text){return FixtureRegistry.sha(text.getBytes(StandardCharsets.UTF_8));}
    static String secret(org.springframework.core.env.Environment env,String prefix,boolean pilot){
        if(!pilot)return env.getProperty(prefix+"_API_KEY","");
        if(env.containsProperty(prefix+"_API_KEY"))throw new IllegalStateException("Pilot credentials must be file-backed");
        byte[] bytes=PilotPolicy.readOnlyFile(env.getProperty(prefix+"_API_KEY_FILE",""),1026);
        try{
            String s=new String(bytes,StandardCharsets.US_ASCII);if(s.endsWith("\r\n"))s=s.substring(0,s.length()-2);else if(s.endsWith("\n"))s=s.substring(0,s.length()-1);
            if(s.isEmpty()||s.length()>1024||s.chars().anyMatch(c->c<33||c>126))throw new IllegalStateException("Invalid pilot credential file");
            return s;
        }finally{Arrays.fill(bytes,(byte)0);}
    }
}
