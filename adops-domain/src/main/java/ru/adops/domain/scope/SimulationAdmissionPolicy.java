package ru.adops.domain.scope;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/**
 * S2b simulation-only request shape, deterministic payload digest and fixed quota precheck.
 * Deliberately unrelated to any production HTTP/DNS admission-gate interface. Decisions are
 * NOT capabilities/tokens. Repository alone establishes current bindings, locks, replay,
 * proof/fence/cancel status, DNS intent use, walk/hop progression and persists consumption.
 */
public final class SimulationAdmissionPolicy {
    private SimulationAdmissionPolicy(){}
    public static final String QUOTA_REVISION="s2a-fixed-v1";
    public static final String SIMULATION_REVISION="simulation-admission-v1";
    public static final int MAX_DNS_QUERIES=10;
    public static final int MAX_REQUESTS=10;
    public static final long MAX_RESERVED_BODY_BYTES=1_048_576L;
    public static final int MAX_RESERVED_HEADER_BYTES=32_768;
    public static final int MAX_REDIRECTS=3;
    public static final int MAX_CONCURRENCY=1;
    public static final long TOTAL_TIMEOUT_MS=30_000L;

    public enum Phase { SIMULATED_DNS, SIMULATED_DIAL }
    public enum Decision {
        ACCEPTED, INVALID_REQUEST, OUT_OF_SCOPE, SESSION_STALE, FENCE_REJECTED,
        PROOF_STALE, QUOTA_EXCEEDED, CONCURRENCY_LIMIT, DEADLINE_EXCEEDED,
        DNS_INTENT_REQUIRED, IDEMPOTENCY_CONFLICT
    }

    /** Immutable identity read from trusted persisted session + active claim, not client JSON. */
    public record SessionBinding(UUID workspaceId,UUID projectId,UUID scopeId,String scopeSha256,
                                 UUID sessionId,UUID runId,UUID jobId,long attempt) {
        public SessionBinding {
            if(workspaceId==null||projectId==null||scopeId==null||sessionId==null||runId==null||
                jobId==null||attempt<1||scopeSha256==null||!scopeSha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid simulation binding");
        }
    }

    /**
     * Simulation intent only. DNS carries no byte reservations or DNS parent intent. DIAL
     * names the prior authorized DNS intent; server persistence verifies exact same binding,
     * target/walk/hop and single use. hopIndex 0..3, including initial hop 0;
     * this does not assert an observed HTTP redirect, response or Location.
     */
    public record Request(String intentKey,Phase phase,String targetUrl,UUID walkId,int hopIndex,
                          UUID dnsIntentId,long reservedBodyBytes,int reservedHeaderBytes){}

    /** Durable cumulative counters from one session/run, across attempts; never supplied by caller. */
    public record Counters(int dnsQueries,int requests,long reservedBodyBytes,int openDials){}

    /**
     * Repository-owned current context after authorization and atomic locking.
     * elapsedMs is derived from DB session clock; persisted absolute deadline remains authoritative.
     * exactTargets must be the frozen canonical target inventory, not candidate URLs supplied by caller.
     * dnsIntentMatchesAndUnused includes exact walk/hop/target/session/job/attempt match and
     * required prior simulation chain checks; no new DNS/DIAL is actually performed here.
     */
    public record Context(Set<String> exactTargets,Counters counters,long elapsedMs,boolean sessionActive,
                          boolean fenceAccepted,boolean proofCurrent,boolean dnsIntentMatchesAndUnused) {
        public Context {
            if(exactTargets!=null){
                if(exactTargets.size()>ScopeValidator.MAX_TARGETS)throw new IllegalArgumentException("Invalid frozen inventory");
                exactTargets=Set.copyOf(exactTargets);
            }
        }
    }

    /** Validate without silently normalizing URL, deciding scope or admitting anything live. */
    public static Decision validate(Request request){
        if(request==null||request.intentKey()==null||!request.intentKey().matches("[A-Za-z0-9._:-]{16,128}")||
            request.phase()==null||request.targetUrl()==null||request.walkId()==null||
            request.hopIndex()<0||request.hopIndex()>MAX_REDIRECTS||
            request.reservedBodyBytes()<0||request.reservedBodyBytes()>MAX_RESERVED_BODY_BYTES||
            request.reservedHeaderBytes()<0||request.reservedHeaderBytes()>MAX_RESERVED_HEADER_BYTES)
            return Decision.INVALID_REQUEST;
        if(request.phase()==Phase.SIMULATED_DNS){
            if(request.dnsIntentId()!=null||request.reservedBodyBytes()!=0||request.reservedHeaderBytes()!=0)
                return Decision.INVALID_REQUEST;
        }else if(request.dnsIntentId()==null)return Decision.DNS_INTENT_REQUIRED;
        if(!isCanonicalUrl(request.targetUrl()))return Decision.INVALID_REQUEST;
        return Decision.ACCEPTED;
    }

    private static boolean isCanonicalUrl(String target){
        if(target==null||target.length()>ScopeValidator.MAX_URL_LENGTH)return false;
        try{
            URI uri=URI.create(target);
            return target.equals(ScopeValidator.canonicalUrl(target,uri.getHost()));
        }catch(IllegalArgumentException ex){return false;}
    }

    /**
     * Pure precheck for NEW intent only. Identical replay must be handled under persistent
     * idempotency before consuming quota again; no accepted token or actual dispatch results.
     * No refund on closure/ambiguity: cumulative counters remain repository-owned.
     */
    public static Decision evaluate(Request request,Context current){
        Decision shape=validate(request);if(shape!=Decision.ACCEPTED)return shape;
        if(current==null||current.exactTargets()==null||current.exactTargets().isEmpty()||
            current.counters()==null||current.elapsedMs()<0)return Decision.INVALID_REQUEST;
        if(!current.exactTargets().contains(request.targetUrl()))return Decision.OUT_OF_SCOPE;
        if(!current.sessionActive())return Decision.SESSION_STALE;
        if(!current.fenceAccepted())return Decision.FENCE_REJECTED;
        if(!current.proofCurrent())return Decision.PROOF_STALE;
        if(current.elapsedMs()>=TOTAL_TIMEOUT_MS)return Decision.DEADLINE_EXCEEDED;
        Counters c=current.counters();
        if(c.dnsQueries()<0||c.requests()<0||c.reservedBodyBytes()<0||c.openDials()<0||
            c.openDials()>c.requests()||c.requests()>c.dnsQueries())return Decision.INVALID_REQUEST;
        if(c.dnsQueries()>MAX_DNS_QUERIES||c.requests()>MAX_REQUESTS||c.reservedBodyBytes()>MAX_RESERVED_BODY_BYTES)
            return Decision.QUOTA_EXCEEDED;
        if(c.openDials()>MAX_CONCURRENCY)return Decision.CONCURRENCY_LIMIT;
        if(request.phase()==Phase.SIMULATED_DNS)
            return c.dnsQueries()>=MAX_DNS_QUERIES?Decision.QUOTA_EXCEEDED:Decision.ACCEPTED;
        if(c.requests()>=MAX_REQUESTS||request.reservedBodyBytes()>MAX_RESERVED_BODY_BYTES-c.reservedBodyBytes())
            return Decision.QUOTA_EXCEEDED;
        if(!current.dnsIntentMatchesAndUnused()||c.requests()>=c.dnsQueries())return Decision.DNS_INTENT_REQUIRED;
        if(c.openDials()>=MAX_CONCURRENCY)return Decision.CONCURRENCY_LIMIT;
        return Decision.ACCEPTED;
    }

    /**
     * SHA-256 of exact simulation payload, all binding fields, revision and key. LF-delimited
     * UTF-8 fields are unambiguous: UUIDs, fixed hex, enum/integer, restricted intent key and
     * validated canonical URL contain no LF; missing dnsIntentId is explicit "null".
     * Repository compares this digest under unique scoped key; it is not a signed token.
     */
    public static String payloadSha256(SessionBinding binding,Request request){
        if(binding==null||validate(request)!=Decision.ACCEPTED)throw new IllegalArgumentException("Invalid simulation payload");
        String payload=String.join("\n",SIMULATION_REVISION,QUOTA_REVISION,ScopeValidator.CANONICAL_REVISION,
            binding.workspaceId().toString(),binding.projectId().toString(),binding.scopeId().toString(),
            binding.scopeSha256(),binding.sessionId().toString(),binding.runId().toString(),binding.jobId().toString(),
            Long.toString(binding.attempt()),request.intentKey(),request.phase().name(),request.targetUrl(),
            request.walkId().toString(),Integer.toString(request.hopIndex()),
            request.dnsIntentId()==null?"null":request.dnsIntentId().toString(),
            Long.toString(request.reservedBodyBytes()),Integer.toString(request.reservedHeaderBytes()))+"\n";
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }

    /** Pure comparison only; original immutable replay record and activity/fence must come from repository. */
    public static Decision compareReplay(String existingSha256,String requestedSha256){
        if(existingSha256==null||requestedSha256==null||!existingSha256.matches("[0-9a-f]{64}")||
            !requestedSha256.matches("[0-9a-f]{64}"))return Decision.INVALID_REQUEST;
        return MessageDigest.isEqual(existingSha256.getBytes(StandardCharsets.US_ASCII),
            requestedSha256.getBytes(StandardCharsets.US_ASCII))?Decision.ACCEPTED:Decision.IDEMPOTENCY_CONFLICT;
    }
}
