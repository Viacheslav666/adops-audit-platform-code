package ru.adops.domain.http;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable fixture input/output contract. This package never performs acquisition or authorizes URLs.
 * The future transport must independently enforce verified project scope, DNS/IP/egress policy and bounds.
 */
public final class HttpEvidenceModel {
    private HttpEvidenceModel() {}

    public enum Rule { M_01, M_02, M_03, M_04, M_08, M_10 }
    public enum ProbeKind { REDIRECT, CANONICAL, MISSING, TLS }
    public enum Completion { COMPLETE, TRANSPORT_ERROR, POLICY_BLOCKED, LIMIT_REACHED }
    public enum Verdict { PASS, FAIL, PARTIAL, NO_DATA, NOT_APPLICABLE }

    /** Server-created immutable identity of the complete frozen plan (including all policy fields). */
    public record PlanBinding(String tenantId,String projectId,String runId,String planHash) {
        public PlanBinding {
            required(tenantId,"tenantId");required(projectId,"projectId");required(runId,"runId");
            if(planHash==null || !planHash.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid plan hash");
        }
    }
    /** Trusted server-created provenance. Never deserialize from an untrusted browser request. */
    public record EvidenceBinding(PlanBinding plan,String sourceId,String artifactId) {
        public EvidenceBinding {
            Objects.requireNonNull(plan,"plan");required(sourceId,"sourceId");required(artifactId,"artifactId");
        }
    }

    /** Explicit URL pair from frozen policy, never inferred from live headers. */
    public record Probe(String id, ProbeKind kind, URI request, URI expectedCanonical) {
        public Probe {
            required(id,"probe id"); Objects.requireNonNull(kind,"kind"); validateUri(request);
            if(kind==ProbeKind.REDIRECT) validateUri(expectedCanonical);
            else if(expectedCanonical!=null) throw new IllegalArgumentException("Only a redirect has a destination");
        }
    }

    /**
     * scopeComplete is explicit profile completeness, not a claim of transport authorization.
     * If absent policy/scope, do not produce a verdict by guessing targets.
     * 308 policy is optional only for M03/M04 and frozen by profileRevision.
     */
    public record Plan(Rule rule, String configRevision, String profileRevision,
                       String evaluatorRevision, Instant notBefore, Instant asOf,
                       boolean scopeComplete, boolean allowLegacy308,
                       boolean canonryRequired, String notApplicableReason, List<Probe> probes,
                       PlanBinding binding, boolean policyDefined, List<URI> expectedMirrorOrigins) {
        public Plan {
            Objects.requireNonNull(rule,"rule");required(configRevision,"configRevision");
            required(profileRevision,"profileRevision");required(evaluatorRevision,"evaluatorRevision");
            Objects.requireNonNull(notBefore,"notBefore");Objects.requireNonNull(asOf,"asOf");
            if(notBefore.isAfter(asOf)) throw new IllegalArgumentException("Invalid evidence interval");
            Objects.requireNonNull(binding,"binding");
            expectedMirrorOrigins=List.copyOf(expectedMirrorOrigins);
            if(rule!=Rule.M_01 && !expectedMirrorOrigins.isEmpty()) throw new IllegalArgumentException("Mirror inventory only applies to M01");
            for(URI origin:expectedMirrorOrigins) {
                validateUri(origin);
                if(!path(origin).equals("/") || origin.getRawQuery()!=null) throw new IllegalArgumentException("Mirror origin expected");
            }
            for(int i=0;i<expectedMirrorOrigins.size();i++)
                for(int j=0;j<i;j++)
                    if(sameOrigin(expectedMirrorOrigins.get(i),expectedMirrorOrigins.get(j))) throw new IllegalArgumentException("Duplicate mirror origin");
            if(!policyDefined && scopeComplete) throw new IllegalArgumentException("Complete scope requires policy");
            probes=List.copyOf(probes);
            if(probes.size()>10_000) throw new IllegalArgumentException("Too many fixture probes");
            if(probes.stream().map(Probe::id).distinct().count()!=probes.size()) throw new IllegalArgumentException("Duplicate planned probe ID");
            if(allowLegacy308 && rule!=Rule.M_03 && rule!=Rule.M_04) throw new IllegalArgumentException("Legacy 308 policy not applicable");
            if(canonryRequired && rule!=Rule.M_02) throw new IllegalArgumentException("Canonry gate only applies to M02");
            if(notApplicableReason!=null && (!policyDefined || !scopeComplete || rule!=Rule.M_04 || !probes.isEmpty() || notApplicableReason.isBlank()))
                throw new IllegalArgumentException("N/A requires explicit legacy policy and no pending probes");
            for(Probe p:probes) validateProbe(rule,p);
        }
    }

    /** Headers are observed exactly as supplied; no redirect is followed by the evaluator. */
    public record Hop(URI url, int status, List<String> locations, boolean headersComplete) {
        public Hop {
            validateUri(url);
            if(status<200 || status>599) throw new IllegalArgumentException("HTTP final hop status required");
            locations=List.copyOf(locations);
        }
    }
    /** Optional M03 evidence, with independently bound source scope and freshness. */
    public record CanonicalEvidence(URI canonicalPage, Instant canonicalObservedAt, List<URI> canonicalUrls,
                                    URI sitemapCanonical, URI sitemapVariant, Instant sitemapObservedAt,
                                    Boolean sitemapHasCanonical, Boolean sitemapHasVariant,
                                    boolean sitemapComplete, String evidenceId, boolean canonicalComplete, EvidenceBinding binding) {
        public CanonicalEvidence {
            Objects.requireNonNull(binding,"binding");
            if(canonicalComplete && canonicalUrls==null) throw new IllegalArgumentException("Complete canonical extraction requires observations");
            if(canonicalUrls!=null) {
                validateUri(canonicalPage);
                Objects.requireNonNull(canonicalObservedAt,"canonicalObservedAt");
                canonicalUrls=List.copyOf(canonicalUrls);
                canonicalUrls.forEach(HttpEvidenceModel::validateUri);
            }
            if(sitemapHasCanonical!=null || sitemapHasVariant!=null || sitemapComplete) {
                validateUri(sitemapCanonical);validateUri(sitemapVariant);
                Objects.requireNonNull(sitemapObservedAt,"sitemapObservedAt");
            }
            required(evidenceId,"canonical/sitemap evidenceId");
        }
    }

    public sealed interface Observation permits HttpObservation,TlsObservation {
        String probeId();
        URI requested();
        Instant observedAt();
        String evidenceId();
        EvidenceBinding binding();
    }
    public record HttpObservation(String probeId, URI requested, Instant observedAt, String evidenceId,
                                  Completion completion, List<Hop> hops,
                                  CanonicalEvidence canonicalEvidence, EvidenceBinding binding) implements Observation {
        public HttpObservation {
            required(probeId,"probeId"); validateUri(requested); Objects.requireNonNull(binding,"binding");
            Objects.requireNonNull(observedAt,"observedAt");required(evidenceId,"evidenceId");
            Objects.requireNonNull(completion,"completion");hops=List.copyOf(hops);
            if(hops.size()>10) throw new IllegalArgumentException("Fixture hop cap exceeded");
        }
    }

    /** Trust/hostname flags must come from verified TLS provider evidence; null is unknown. */
    public record TlsObservation(String probeId, URI requested, Instant observedAt, String evidenceId,
                                 Boolean handshakeSucceeded, Boolean chainTrusted, Boolean hostnameMatches,
                                 Instant notBefore, Instant notAfter, EvidenceBinding binding) implements Observation {
        public TlsObservation {
            required(probeId,"probeId"); validateUri(requested); Objects.requireNonNull(binding,"binding");
            Objects.requireNonNull(observedAt,"observedAt");required(evidenceId,"evidenceId");
            if(notBefore!=null && notAfter!=null && notBefore.isAfter(notAfter))
                throw new IllegalArgumentException("Invalid fixture certificate validity interval");
        }
    }

    /** Known defect is independent of evidence completeness. No network errors masquerade as failures. */
    public record ProbeResult(String probeId,Verdict verdict,boolean complete,List<String> reasonCodes,List<String> evidenceIds) {
        public ProbeResult { reasonCodes=List.copyOf(reasonCodes);evidenceIds=List.copyOf(evidenceIds); }
    }
    public record Result(Rule rule,String configRevision,String profileRevision,String evaluatorRevision,
                         Verdict verdict, boolean complete, int planned,int completeProbes, String applicabilityReason,
                         List<String> reasonCodes,List<ProbeResult> probes, PlanBinding binding) {
        public Result { reasonCodes=List.copyOf(reasonCodes);probes=List.copyOf(probes); }
    }

    static void validateUri(URI u) {
        Objects.requireNonNull(u,"URI");
        if(!u.isAbsolute() || u.isOpaque() || u.getHost()==null ||
           !("http".equalsIgnoreCase(u.getScheme()) || "https".equalsIgnoreCase(u.getScheme())) ||
           u.getRawUserInfo()!=null || u.getRawFragment()!=null || u.toString().contains("\\"))
            throw new IllegalArgumentException("Expected unambiguous HTTP(S) URI");
        // This is a comparison-only validation, NOT an SSRF/public-host gate.
    }
    static void required(String v,String name) {
        if(v==null || v.isBlank()) throw new IllegalArgumentException("Missing "+name);
    }
    private static void validateProbe(Rule rule,Probe p) {
        boolean ok = switch(rule) {
            case M_01 -> (p.kind()==ProbeKind.REDIRECT && samePathAndQuery(p.request(),p.expectedCanonical()) &&
                https(p.expectedCanonical()) && !sameUrl(p.request(),p.expectedCanonical())) ||
                (p.kind()==ProbeKind.CANONICAL && https(p.request()));
            case M_02 -> p.kind()==ProbeKind.REDIRECT && "http".equalsIgnoreCase(p.request().getScheme()) &&
                https(p.expectedCanonical()) && p.request().getHost().equalsIgnoreCase(p.expectedCanonical().getHost()) &&
                samePathAndQuery(p.request(),p.expectedCanonical());
            case M_03 -> p.kind()==ProbeKind.REDIRECT && sameOrigin(p.request(),p.expectedCanonical()) &&
                Objects.equals(p.request().getRawQuery(),p.expectedCanonical().getRawQuery()) &&
                !path(p.request()).equals("/") && !path(p.expectedCanonical()).equals("/") &&
                (path(p.request()).equals(path(p.expectedCanonical())+"/") || path(p.expectedCanonical()).equals(path(p.request())+"/"));
            case M_04 -> p.kind()==ProbeKind.REDIRECT && sameOrigin(p.request(),p.expectedCanonical()) &&
                Objects.equals(p.request().getRawQuery(),p.expectedCanonical().getRawQuery()) &&
                path(p.request()).endsWith("/index.php") &&
                path(p.request()).substring(0,path(p.request()).length()-"index.php".length()).equals(path(p.expectedCanonical()));
            case M_08 -> p.kind()==ProbeKind.MISSING;
            case M_10 -> p.kind()==ProbeKind.TLS && https(p.request()) && path(p.request()).equals("/") && p.request().getRawQuery()==null;
        };
        if(!ok) throw new IllegalArgumentException("Probe does not match explicit rule policy: "+rule+" "+p.id());
    }
    private static boolean https(URI u){return "https".equalsIgnoreCase(u.getScheme());}
    static String path(URI u){return u.getRawPath()==null || u.getRawPath().isEmpty()?"/":u.getRawPath();}
    private static int port(URI u){return u.getPort()!=-1?u.getPort():(https(u)?443:80);}
    static boolean sameOrigin(URI a,URI b){
        return a.getScheme().equalsIgnoreCase(b.getScheme()) && a.getHost().equalsIgnoreCase(b.getHost()) && port(a)==port(b);
    }
    static boolean samePathAndQuery(URI a,URI b){return path(a).equals(path(b)) && Objects.equals(a.getRawQuery(),b.getRawQuery());}
    static boolean sameUrl(URI a,URI b){return sameOrigin(a,b)&&samePathAndQuery(a,b);}
}
