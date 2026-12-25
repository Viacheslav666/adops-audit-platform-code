package ru.adops.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.adops.domain.scope.ScopeValidator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Internal S2a setup persistence only; no DNS client, provider, or dispatch. */
@Repository
class DomainScopeRepository {
    static final String CANONICAL_POLICY_REVISION="scope-url-v1", QUOTA_POLICY_REVISION="s2a-fixed-v1";
    private static final SecureRandom RANDOM=new SecureRandom();

    record Claim(UUID workspaceId,UUID projectId,UUID id,String host,String method,String challengeValue,
                 String createdBy,Instant createdAt,Instant expiresAt) {}
    record Proof(UUID id,UUID claimId,String source,Instant observedAt,Instant validUntil,String evidenceSha256) {}
    record Revocation(UUID claimId,String revokedBy,Instant revokedAt) {}
    record ClaimState(Claim claim,Proof proof,Revocation revocation) {}
    record Target(String url,UUID claimId,UUID proofId) {}
    record Scope(UUID workspaceId,UUID projectId,UUID id,int version,String createdBy,Instant createdAt,
                 String canonicalPolicyRevision,String scopeSha256,String quotaPolicyRevision,
                 int maxRequests,int maxDnsQueries,int maxBodyBytes,int maxHeaderBytes,int maxRedirects,
                 int maxConcurrency,int totalTimeoutMs,List<Target> targets) {
        Scope {targets=List.copyOf(targets);}
    }
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code) {super(code);this.status=status;this.code=code;}
        int status(){return status;} String code(){return code;}
    }

    private final JdbcTemplate db;private final ObjectMapper json;
    DomainScopeRepository(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}

    Claim createClaim(UUID ws,UUID project,String principal,String normalizedHost) {
        lockedOwner(ws,project,principal);
        String host;
        try {host=ScopeValidator.canonicalClaimHost(normalizedHost);}
        catch(IllegalArgumentException ex){throw bad("INVALID_DOMAIN");}
        if(count("SELECT count(*)::int FROM s2_domain_claim WHERE workspace_id=? AND project_id=?",ws,project)>=100)
            throw conflict("DOMAIN_LIMIT");
        byte[] raw=new byte[32];RANDOM.nextBytes(raw);
        String challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String hash=sha(challenge);
        return Objects.requireNonNull(db.queryForObject("""
            INSERT INTO s2_domain_claim(workspace_id,project_id,id,host,challenge_hash,challenge_value,created_by,expires_at)
              VALUES(?,?,?,?,?,?,?,clock_timestamp()+interval '24 hours')
              RETURNING workspace_id,project_id,id,host,method,challenge_value,created_by,created_at,expires_at
            """,this::claim,ws,project,UUID.randomUUID(),host,hash,challenge,principal));
    }

    List<ClaimState> claims(UUID ws,UUID project) {
        scopedProject(ws,project,false);
        return db.query("""
            SELECT c.workspace_id,c.project_id,c.id,c.host,c.method,c.challenge_value,c.created_by,c.created_at,c.expires_at,
                   p.id,p.claim_id,p.source,p.observed_at,p.valid_until,p.evidence_sha256,
                   r.claim_id,r.revoked_by,r.revoked_at
              FROM s2_domain_claim c LEFT JOIN LATERAL (
                SELECT id,claim_id,source,observed_at,valid_until,evidence_sha256 FROM s2_domain_proof
                WHERE workspace_id=c.workspace_id AND project_id=c.project_id AND claim_id=c.id
                ORDER BY observed_at DESC,id DESC LIMIT 1
              ) p ON true LEFT JOIN s2_domain_revocation r ON (r.workspace_id,r.project_id,r.claim_id)=(c.workspace_id,c.project_id,c.id)
              WHERE c.workspace_id=? AND c.project_id=? ORDER BY c.created_at DESC,c.id DESC
            """,(r,n)->new ClaimState(claim(r,n),r.getObject(10,UUID.class)==null?null:
                new Proof(r.getObject(10,UUID.class),r.getObject(11,UUID.class),r.getString(12),time(r,13),time(r,14),r.getString(15)),
                r.getObject(16,UUID.class)==null?null:new Revocation(r.getObject(16,UUID.class),r.getString(17),time(r,18))),ws,project);
    }

    Revocation revoke(UUID ws,UUID project,UUID claimId,String principal) {
        lockedOwner(ws,project,principal);lockedClaim(ws,project,claimId);
        db.update("""
            INSERT INTO s2_domain_revocation(workspace_id,project_id,claim_id,revoked_by)
             VALUES(?,?,?,?) ON CONFLICT(workspace_id,project_id,claim_id) DO NOTHING
            """,ws,project,claimId,principal);
        return Objects.requireNonNull(db.queryForObject("""
            SELECT claim_id,revoked_by,revoked_at FROM s2_domain_revocation WHERE workspace_id=? AND project_id=? AND claim_id=?
            """,(r,n)->new Revocation(r.getObject(1,UUID.class),r.getString(2),time(r,3)),ws,project,claimId));
    }

    /** Test-only trusted fixture writer; no public route can call it, source fixed. */
    Proof recordFixtureProof(UUID ws,UUID project,UUID claimId,String evidenceSha256) {
        scopedProject(ws,project,true);
        if(evidenceSha256==null||!evidenceSha256.matches("[0-9a-f]{64}"))throw bad("INVALID_SCOPE");
        Claim c=lockedClaim(ws,project,claimId);requireActive(c);
        if(count("SELECT count(*)::int FROM s2_domain_proof WHERE workspace_id=? AND project_id=? AND claim_id=?",ws,project,claimId)>=100)
            throw conflict("PROOF_LIMIT");
        return Objects.requireNonNull(db.queryForObject("""
            INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256)
              VALUES(?,?,?,?,?,?) RETURNING id,claim_id,source,observed_at,valid_until,evidence_sha256
            """,this::proof,ws,project,claimId,UUID.randomUUID(),utc(c.expiresAt()),evidenceSha256));
    }

    Scope createScope(UUID ws,UUID project,String principal,List<Target> requested) {
        lockedOwner(ws,project,principal);
        if(requested==null||requested.isEmpty()||requested.size()>ScopeValidator.MAX_TARGETS)throw bad("INVALID_SCOPE");
        var byClaim=new HashMap<UUID,Claim>();
        var candidates=new ArrayList<ScopeValidator.TargetInput>();
        for(Target t:requested) {
            if(t==null||t.claimId()==null||t.proofId()!=null)throw bad("INVALID_SCOPE");
            Claim c=byClaim.computeIfAbsent(t.claimId(),id->lockedClaim(ws,project,id));
            requireActive(c);
            candidates.add(new ScopeValidator.TargetInput(c.id(),c.host(),t.url()));
        }
        ScopeValidator.CanonicalScope normalized;
        try {normalized=ScopeValidator.canonicalTargets(candidates);}
        catch(IllegalArgumentException ex){throw bad("INVALID_SCOPE");}
        var proofByClaim=new HashMap<UUID,UUID>();var frozen=new ArrayList<Target>();
        for(var t:normalized.targets()) {
            UUID id=t.claimId();
            if(!proofByClaim.containsKey(id)) {
                var ids=db.queryForList("""
                    SELECT id FROM s2_domain_proof WHERE workspace_id=? AND project_id=? AND claim_id=?
                    AND source='FIXTURE_ONLY' AND observed_at<=clock_timestamp() AND valid_until>clock_timestamp()
                    ORDER BY observed_at DESC,id DESC LIMIT 1
                    """,UUID.class,ws,project,id);
                proofByClaim.put(id,ids.isEmpty()?null:ids.getFirst());
            }
            frozen.add(new Target(t.url(),id,proofByClaim.get(id)));
        }
        String contents=encode(frozen);
        int next=count("SELECT coalesce(max(version),0)+1 FROM s2_scope_version WHERE workspace_id=? AND project_id=?",ws,project);
        if(next>1000)throw conflict("SCOPE_LIMIT");
        String digest=db.queryForObject("SELECT s2_scope_digest(?,?,?::jsonb)",String.class,ws,project,contents);
        return Objects.requireNonNull(db.queryForObject("""
            INSERT INTO s2_scope_version(workspace_id,project_id,id,version,created_by,targets,scope_sha256)
              VALUES(?,?,?,?,?,?::jsonb,?) RETURNING
            """+SCOPE_COLUMNS,this::scope,ws,project,UUID.randomUUID(),next,principal,contents,digest));
    }
    List<Scope> scopes(UUID ws,UUID project) {
        scopedProject(ws,project,false);
        return db.query("SELECT "+SCOPE_COLUMNS+" FROM s2_scope_version WHERE workspace_id=? AND project_id=? ORDER BY version DESC",
                this::scope,ws,project);
    }
    Optional<Scope> getScope(UUID ws,UUID project,UUID scopeId) {
        scopedProject(ws,project,false);
        var rows=db.query("SELECT "+SCOPE_COLUMNS+" FROM s2_scope_version WHERE workspace_id=? AND project_id=? AND id=?",
                this::scope,ws,project,scopeId);
        return rows.stream().findFirst();
    }

    private static final String SCOPE_COLUMNS="""
        workspace_id,project_id,id,version,created_by,created_at,canonical_policy_revision,scope_sha256,quota_policy_revision,
        max_requests,max_dns_queries,max_body_bytes,max_header_bytes,max_redirects,max_concurrency,total_timeout_ms,targets::text
        """;
    private static final String CLAIM_COLUMNS="workspace_id,project_id,id,host,method,challenge_value,created_by,created_at,expires_at";
    private Scope scope(ResultSet r,int row)throws SQLException {
        return new Scope(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getInt(4),r.getString(5),
                time(r,6),r.getString(7),r.getString(8),r.getString(9),r.getInt(10),r.getInt(11),r.getInt(12),r.getInt(13),r.getInt(14),
                r.getInt(15),r.getInt(16),decode(r.getString(17)));
    }
    private Claim claim(ResultSet r,int row)throws SQLException {
        return new Claim(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5),
                r.getString(6),r.getString(7),time(r,8),time(r,9));
    }
    private Proof proof(ResultSet r,int row)throws SQLException {
        return new Proof(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),time(r,4),time(r,5),r.getString(6));
    }
    private Claim lockedClaim(UUID ws,UUID project,UUID id) {
        var rows=db.query("SELECT "+CLAIM_COLUMNS+" FROM s2_domain_claim WHERE workspace_id=? AND project_id=? AND id=? FOR UPDATE",
                this::claim,ws,project,id);
        if(rows.isEmpty())throw missing("DOMAIN_NOT_FOUND");
        return rows.getFirst();
    }
    private void requireActive(Claim c) {
        if(count("SELECT count(*)::int FROM s2_domain_revocation WHERE workspace_id=? AND project_id=? AND claim_id=?",
                c.workspaceId(),c.projectId(),c.id())>0)throw conflict("DOMAIN_REVOKED");
        if(!Boolean.TRUE.equals(db.queryForObject("SELECT ?::timestamptz>clock_timestamp()",Boolean.class,utc(c.expiresAt()))))
            throw conflict("DOMAIN_EXPIRED");
    }
    private void lockedOwner(UUID ws,UUID project,String principal) {
        scopedProject(ws,project,true);
        if(count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=? AND role='OWNER'",ws,principal)!=1)
            throw new Problem(403,"FORBIDDEN");
    }
    private void scopedProject(UUID ws,UUID project,boolean lock) {
        Objects.requireNonNull(ws);Objects.requireNonNull(project);
        // Caller is the service's transactional authorization boundary. No hidden or nested tenant switching.
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("S2a repository requires authorized transaction");
        String current=db.queryForObject("SELECT current_setting('adops.workspace_id', true)",String.class);
        if(!ws.toString().equals(current))throw missing("PROJECT_NOT_FOUND");
        var found=db.queryForList("SELECT id FROM s1_project WHERE workspace_id=? AND id=?"+(lock?" FOR UPDATE":""),UUID.class,ws,project);
        if(found.isEmpty())throw missing("PROJECT_NOT_FOUND");
    }
    private int count(String sql,Object... args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private String encode(List<Target> targets) {
        // Mandatory explicit null proofId, independent of global mapper null-inclusion preferences.
        var arr=json.createArrayNode();
        for(Target t:targets) {
            var n=arr.addObject().put("url",t.url()).put("claimId",t.claimId().toString());
            if(t.proofId()==null)n.putNull("proofId");else n.put("proofId",t.proofId().toString());
        }
        return arr.toString();
    }
    private List<Target> decode(String value) {
        try{return List.copyOf(json.readValue(value,new TypeReference<List<Target>>(){}));}
        catch(Exception ex){throw new IllegalStateException("Stored S2a target snapshot invalid",ex);}
    }
    private static Instant time(ResultSet r,int index)throws SQLException{return r.getObject(index,OffsetDateTime.class).toInstant();}
    private static OffsetDateTime utc(Instant at){return at.atOffset(ZoneOffset.UTC);}
    private static String sha(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception ex){throw new IllegalStateException("SHA-256 unavailable",ex);}
    }
    private static Problem bad(String code){return new Problem(400,code);}
    private static Problem missing(String code){return new Problem(404,code);}
    private static Problem conflict(String code){return new Problem(409,code);}
}
