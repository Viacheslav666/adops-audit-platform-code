package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.audit.StaticStructureEvidence;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Internal v5 normalized structure facts bound to a committed first-hop DIAL, never raw response data. */
@Repository
class StaticStructureLiveEvidenceRepository {
    record StructureEvidence(UUID id,UUID walkId,UUID dialIntentId,int rootOrdinal,int hopIndex,String targetUrl,String bodySha256,int bodyBytes,int status,boolean tlsVerified,boolean bodyComplete,String artifactSha256,int artifactBytes,Instant observedAt,Instant recordedAt,String normalizerRevision,StaticStructureEvidence.Result facts){}
    private static final String COLUMNS="e.id,e.walk_id,e.dial_intent_id,e.root_ordinal,e.hop_index,i.target_url,e.body_sha256,e.body_bytes,e.http_status,e.tls_verified,e.body_complete,e.artifact_sha256,e.artifact_bytes,e.observed_at,e.recorded_at,e.normalizer_revision,e.normalized_payload::text";
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;private final LivePilotGate gate;
    StaticStructureLiveEvidenceRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this(db,json,manager,null);}
    @org.springframework.beans.factory.annotation.Autowired StaticStructureLiveEvidenceRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager,LivePilotGate gate){this.db=db;this.json=json;this.gate=gate;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    UUID append(LiveAuditRepository.Claim c,UUID dialIntentId,StaticStructureEvidence.Result facts){
        if(c==null||dialIntentId==null||facts==null||!Set.of("live-http-audit-v5",LiveV6Policy.REVISION).contains(c.quotaRevision())||!"static-structure-evidence-v1".equals(facts.revision())||facts.parentMetricPassAuthorized())throw problem(400,"INVALID_STRUCTURE_EVIDENCE");
        String payload=encode(facts);if(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65536)throw problem(400,"STRUCTURE_EVIDENCE_LIMIT");
        try{return in(c.workspaceId(),true,()->{
            fence(c);
            var prior=db.query("SELECT id,normalized_payload=?::jsonb AS same FROM s2_live_v5_structure_evidence WHERE workspace_id=? AND project_id=? AND run_id=? AND dial_intent_id=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getBoolean(2)),payload,c.workspaceId(),c.projectId(),c.runId(),dialIntentId);
            if(!prior.isEmpty()){if(!prior.getFirst().same())throw problem(409,"STRUCTURE_EVIDENCE_CONFLICT");return prior.getFirst().id();}
            UUID id=UUID.randomUUID();
            if(db.update("INSERT INTO s2_live_v5_structure_evidence(workspace_id,project_id,run_id,walk_id,dial_intent_id,id,normalized_payload) SELECT workspace_id,project_id,run_id,walk_id,id,?,?::jsonb FROM s2_live_v2_intent WHERE workspace_id=? AND project_id=? AND run_id=? AND id=? AND phase='DIAL'",id,payload,c.workspaceId(),c.projectId(),c.runId(),dialIntentId)!=1)throw problem(409,"STRUCTURE_EVIDENCE_DIAL_MISSING");
            return id;
        });}catch(DataAccessException e){throw problem(409,"STRUCTURE_EVIDENCE_BLOCKED");}
    }
    List<StructureEvidence> evidence(UUID ws,UUID p,UUID run,String actor){return in(ws,false,()->{
        member(ws,p,actor);
        return db.query("SELECT "+COLUMNS+" FROM s2_live_v5_structure_evidence e JOIN s2_live_v2_intent i ON (i.workspace_id,i.project_id,i.run_id,i.id)=(e.workspace_id,e.project_id,e.run_id,e.dial_intent_id) WHERE e.workspace_id=? AND e.project_id=? AND e.run_id=? ORDER BY e.root_ordinal,e.hop_index,e.id",this::map,ws,p,run);
    });}
    private StructureEvidence map(ResultSet r,int n)throws SQLException{
        return new StructureEvidence(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getInt(4),r.getInt(5),r.getString(6),r.getString(7),r.getInt(8),r.getInt(9),r.getBoolean(10),r.getBoolean(11),r.getString(12),r.getInt(13),LiveRunRepository.time(r,14),LiveRunRepository.time(r,15),r.getString(16),decode(r.getString(17)));
    }
    private record Prior(UUID id,boolean same){}
    private void fence(LiveAuditRepository.Claim c){
        LiveV6Fence.enableForClaim(db,gate,c);
        db.queryForObject("SELECT s2e_claim(?,?,?)",Object.class,c.workspaceId(),c.projectId(),c.runId());
        if(count("SELECT count(*)::int FROM s2_live_run r JOIN s2_live_preview v ON (r.workspace_id,r.project_id,r.preview_id)=(v.workspace_id,v.project_id,v.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=? AND r.consent_id=? AND r.consent_sha256=? AND r.preview_id=? AND r.preview_sha256=? AND r.scope_sha256=? AND v.config_id=? AND v.catalog_version=? AND v.quota_revision='live-http-audit-v5'",c.workspaceId(),c.projectId(),c.runId(),c.consentId(),c.consentSha256(),c.previewId(),c.previewSha256(),c.scopeSha256(),c.configVersionId(),c.catalogVersion())!=1)throw problem(409,"STRUCTURE_EVIDENCE_CLAIM_MISMATCH");
    }
    private void member(UUID ws,UUID p,String actor){if(db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor).isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,"PROJECT_NOT_FOUND");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(UUID ws,boolean live,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Static evidence persistence owns transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);if(live)db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);return operation.get();}));}
    private String encode(StaticStructureEvidence.Result o){try{return json.writeValueAsString(o);}catch(Exception e){throw problem(400,"INVALID_STRUCTURE_EVIDENCE");}}
    private StaticStructureEvidence.Result decode(String s){try{return json.readValue(s,StaticStructureEvidence.Result.class);}catch(Exception e){throw problem(500,"INVALID_STORED_STRUCTURE_EVIDENCE");}}
    private static LiveAuditRepository.Problem problem(int status,String code){return new LiveAuditRepository.Problem(status,code);}
}
