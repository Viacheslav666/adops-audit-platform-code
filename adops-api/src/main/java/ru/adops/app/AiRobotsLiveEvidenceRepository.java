package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Typed AI declaration facts only, from exact committed first-hop DIAL. Never stores raw bytes or provider paths/headers. */
@Repository
class AiRobotsLiveEvidenceRepository {
    record AiRobotsEvidence(UUID id,UUID walkId,UUID dialIntentId,int rootOrdinal,int hopIndex,String targetSha256,
                           String bodySha256,int bodyBytes,int status,boolean tlsVerified,boolean bodyComplete,
                           String artifactSha256,int artifactBytes,Instant observedAt,Instant recordedAt,String normalizerRevision,
                           String policySha256,String ownerDecisionVersion,Instant ownerDeclaredAt,String ownerPolicyTrust,
                           boolean authorizesMetricPass,JsonNode facts){}
    private record Prior(UUID id,boolean same){}
    private static final String COLUMNS="id,walk_id,dial_intent_id,root_ordinal,hop_index,target_sha256,body_sha256,body_bytes,http_status,tls_verified,body_complete,artifact_sha256,artifact_bytes,observed_at,recorded_at,normalizer_revision,policy_sha256,owner_decision_version,owner_declared_at,owner_policy_trust,authorizes_metric_pass,normalized_payload::text";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;private final LivePilotGate gate;
    AiRobotsLiveEvidenceRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this(db,json,manager,null);}
    @Autowired AiRobotsLiveEvidenceRepository(JdbcTemplate db,ObjectMapper mapper,PlatformTransactionManager manager,LivePilotGate gate){
        this.db=db;this.json=mapper.copy().setSerializationInclusion(JsonInclude.Include.ALWAYS);this.tx=new TransactionTemplate(manager);tx.setTimeout(5);this.gate=gate;
    }
    /** Call under exact V6 claim before policy restoration/normalization, not from caller-provided wall clock. */
    Instant frozenPreviewCreatedAt(LiveAuditRepository.Claim c){
        valid(c);return in(c.workspaceId(),true,()->{
            fence(c);
            return Objects.requireNonNull(db.queryForObject("SELECT created_at FROM s2_live_preview WHERE workspace_id=? AND project_id=? AND id=? AND preview_sha256=? AND quota_revision='live-http-audit-v6'",OffsetDateTime.class,c.workspaceId(),c.projectId(),c.previewId(),c.previewSha256())).toInstant();
        });
    }
    UUID append(LiveAuditRepository.Claim c,UUID dialId,AiRobotsDeclarationEvidence.Result facts){
        valid(c);
        if(dialId==null||facts==null||facts.bodyState()==null||facts.cells().isEmpty()||facts.cells().size()>32||facts.pairs().size()>8)throw problem(400,"INVALID_AI_ROBOTS_EVIDENCE");
        // Worker normalization boundary: omit assessments entirely; PostgreSQL derives aggregate decisions from exact typed cells/pairs.
        var payload=json.createObjectNode().put("bodyState",facts.bodyState().name());
        payload.set("cells",json.valueToTree(facts.cells()));payload.set("pairs",json.valueToTree(facts.pairs()));
        String encoded=payload.toString();if(encoded.getBytes(StandardCharsets.UTF_8).length>65536)throw problem(400,"AI_ROBOTS_EVIDENCE_LIMIT");
        try{return in(c.workspaceId(),true,()->{
            fence(c);
            var prior=db.query("SELECT id,normalized_payload=?::jsonb AS same FROM s2_live_v6_ai_robots_evidence WHERE workspace_id=? AND project_id=? AND run_id=? AND dial_intent_id=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getBoolean(2)),encoded,c.workspaceId(),c.projectId(),c.runId(),dialId);
            if(!prior.isEmpty()){if(!prior.getFirst().same())throw problem(409,"AI_ROBOTS_EVIDENCE_CONFLICT");return prior.getFirst().id();}
            UUID id=UUID.randomUUID();
            if(db.update("INSERT INTO s2_live_v6_ai_robots_evidence(workspace_id,project_id,run_id,walk_id,dial_intent_id,id,normalized_payload) SELECT workspace_id,project_id,run_id,walk_id,id,?,?::jsonb FROM s2_live_v2_intent WHERE workspace_id=? AND project_id=? AND run_id=? AND id=? AND phase='DIAL'",id,encoded,c.workspaceId(),c.projectId(),c.runId(),dialId)!=1)throw problem(409,"AI_ROBOTS_EVIDENCE_DIAL_MISSING");
            return id;
        });}catch(DataAccessException e){throw problem(409,"AI_ROBOTS_EVIDENCE_BLOCKED");}
    }
    List<AiRobotsEvidence> evidence(UUID ws,UUID p,UUID run,String actor){return in(ws,false,()->{
        member(ws,p,actor);
        return db.query("SELECT "+COLUMNS+" FROM s2_live_v6_ai_robots_evidence WHERE workspace_id=? AND project_id=? AND run_id=? ORDER BY root_ordinal,hop_index,id",this::map,ws,p,run);
    });}
    private AiRobotsEvidence map(ResultSet r,int n)throws SQLException{
        try{return new AiRobotsEvidence(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getInt(4),r.getInt(5),r.getString(6),r.getString(7),r.getInt(8),r.getInt(9),r.getBoolean(10),r.getBoolean(11),r.getString(12),r.getInt(13),LiveRunRepository.time(r,14),LiveRunRepository.time(r,15),r.getString(16),r.getString(17),r.getString(18),LiveRunRepository.time(r,19),r.getString(20),r.getBoolean(21),json.readTree(r.getString(22)));}
        catch(Exception ex){throw problem(500,"INVALID_STORED_AI_ROBOTS_EVIDENCE");}
    }
    private static void valid(LiveAuditRepository.Claim c){if(c==null||!"live-http-audit-v6".equals(c.quotaRevision()))throw problem(400,"INVALID_AI_ROBOTS_CLAIM");}
    private void fence(LiveAuditRepository.Claim c){
        LiveV6Fence.enableForClaim(db,gate,c);
        db.queryForObject("SELECT s2e_claim(?,?,?)",Object.class,c.workspaceId(),c.projectId(),c.runId());
        if(count("SELECT count(*)::int FROM s2_live_run r JOIN s2_live_preview v ON (r.workspace_id,r.project_id,r.preview_id)=(v.workspace_id,v.project_id,v.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=? AND r.consent_id=? AND r.consent_sha256=? AND r.preview_id=? AND r.preview_sha256=? AND r.scope_sha256=? AND v.scope_version_id=? AND v.config_id=? AND v.catalog_version=? AND v.quota_revision='live-http-audit-v6'",c.workspaceId(),c.projectId(),c.runId(),c.consentId(),c.consentSha256(),c.previewId(),c.previewSha256(),c.scopeSha256(),c.scopeVersionId(),c.configVersionId(),c.catalogVersion())!=1)throw problem(409,"AI_ROBOTS_EVIDENCE_CLAIM_MISMATCH");
    }
    private void member(UUID ws,UUID p,String actor){if(db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor).isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,"PROJECT_NOT_FOUND");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,boolean live,Supplier<T> operation){
        Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("AI robots evidence owns transaction");
        return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);
            if(live)db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);return operation.get();}));
    }
    private static LiveAuditRepository.Problem problem(int status,String code){return new LiveAuditRepository.Problem(status,code);}
}
