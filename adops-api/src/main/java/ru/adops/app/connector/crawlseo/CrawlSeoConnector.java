package ru.adops.app.connector.crawlseo;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.domain.scope.ScopeValidator;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Read-existing CrawlSEO v0.4.0 API adapter. Server-only infrastructure, NOT an enabled worker. */
public final class CrawlSeoConnector {
    public static final String VERSION = "v0.4.0";
    public static final String REVISION = "crawlseo-issues-v1";
    public static final int MAX_BYTES = 1_048_576;
    public static final int MAX_ISSUES = 500;
    public static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16)
                    .maxStringLength(8192).maxNameLength(128).maxNumberLength(32)
                    .maxDocumentLength(MAX_BYTES).maxTokenCount(20_000).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Immutable admin-maintained tenant/project/site binding, never a request DTO. No credentials in this record. */
    public record Binding(UUID workspaceId, UUID projectId, UUID connectorId, URI origin,
                          String credentialRef, String sourceVersion, String siteId, String expectedDomain) {
        public Binding {
            Objects.requireNonNull(workspaceId); Objects.requireNonNull(projectId); Objects.requireNonNull(connectorId);
            validateOrigin(origin); identifier(credentialRef); identifier(siteId);
            if (!VERSION.equals(sourceVersion)) throw new IllegalArgumentException("Unsupported source version");
            if (!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))
                throw new IllegalArgumentException("Noncanonical bound site domain");
        }
        @Override public String toString() { return "CrawlSeoBinding[connectorId=" + connectorId + "]"; }
    }

    /** Trusted server job, immutable IDs and exact pre-authorized connector binding. */
    public record Request(UUID workspaceId, UUID projectId, UUID connectorId, UUID runId, String crawlId, int limit) {
        public Request {
            Objects.requireNonNull(workspaceId); Objects.requireNonNull(projectId); Objects.requireNonNull(connectorId);
            Objects.requireNonNull(runId); identifier(crawlId);
            if ("latest".equalsIgnoreCase(crawlId) || limit < 1 || limit > MAX_ISSUES)
                throw new IllegalArgumentException("Explicit crawl ID and bounded limit required");
        }
    }

    /** A single GET of this immutable exact URI, credential resolved only by trusted transport. */
    public record Get(UUID workspaceId, UUID projectId, UUID connectorId, URI uri, String credentialRef, Duration timeout, int maxBytes) {
        @Override public String toString() { return "CrawlSeoGet[redacted]"; }
    }

    /** Transport must independently enforce fixed admin destination, TLS/auth, no redirects/proxy/cookies,
     * request-wide deadline and bounded streaming before allocating body. No concrete network bean here. */
    @FunctionalInterface public interface ReadOnlyTransport { Reply get(Get request); }
    public record Reply(int status, String mediaType, String contentEncoding, byte[] body) {
        public Reply {
            if (body == null || body.length > MAX_BYTES) throw new Failure(Reason.BODY_LIMIT);
            body = body.clone();
        }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "CrawlSeoReply[status=" + status + "]"; }
    }

    public enum Reason { SCOPE_MISMATCH, SOURCE_UNAVAILABLE, AUTH_DENIED, NOT_FOUND, RATE_LIMITED,
        REDIRECT_DENIED, HTTP_ERROR, BODY_LIMIT, INVALID_RESPONSE, CRAWL_NOT_COMPLETED, DEADLINE_EXCEEDED }
    public static final class Failure extends RuntimeException {
        private final Reason reason;
        public Failure(Reason reason) { super(reason.name(), null, false, false); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    public enum Severity { CRITICAL, WARNING, INFO }
    public enum IssueType { BROKEN_LINK, REDIRECT, MISSING_TITLE, MISSING_DESCRIPTION, DUPLICATE_TITLE,
        DUPLICATE_DESCRIPTION, MISSING_H1, MULTIPLE_H1, MISSING_ALT, MISSING_CANONICAL,
        MISSING_ROBOTS, MISSING_SITEMAP, MISSING_SCHEMA, SLOW_PAGE, MIXED_CONTENT, LARGE_PAGE,
        LLMS_TXT_INVALID, LLMS_TXT_INCOMPLETE, LLMS_FULL_DUPLICATE }
    public enum Coverage { COMPLETE_VISIBLE_ISSUE_LIST, PARTIAL_LIMIT, PARTIAL_INCONSISTENT_COUNTS }
    /** URL is retained only as hash; never used as link or target. Message/details/error/GSC fields discarded. */
    public record Issue(Severity severity, IssueType type, String urlSha256, boolean sameDomain) {}
    public record NoindexWarning(long noindexPages, long fetchedPages) {}
    public record Receipt(UUID workspaceId, UUID projectId, UUID connectorId, UUID runId, String sourceVersion,
                          String revision, String siteId, String crawlId, URI sourceUri, Instant fetchedAt, Instant crawlStartedAt,
                          Instant crawlFinishedAt, long pagesFound, long providerIssuesFound, Integer healthScore,
                          long visibleTotal, Map<Severity,Long> bySeverity, long noindexPages,
                          NoindexWarning noindexWarning, int requestedLimit, Coverage coverage, List<Issue> issues,
                          String rawResponseSha256, int rawResponseBytes) {
        public Receipt { bySeverity = Map.copyOf(bySeverity); issues = List.copyOf(issues); }
        /** Upstream summaries are historical site-wide, not per-target evidence or validated local checks. */
        public boolean authorizesMetricPass() { return false; }
    }

    private final Binding binding;
    private final ReadOnlyTransport transport;
    private final Clock clock;
    public CrawlSeoConnector(Binding binding, ReadOnlyTransport transport, Clock clock) {
        this.binding = Objects.requireNonNull(binding);
        this.transport = Objects.requireNonNull(transport);
        this.clock = Objects.requireNonNull(clock);
    }

    public Receipt importExisting(Request request) {
        Objects.requireNonNull(request);
        if (!binding.workspaceId().equals(request.workspaceId()) || !binding.projectId().equals(request.projectId())
                || !binding.connectorId().equals(request.connectorId())) throw new Failure(Reason.SCOPE_MISMATCH);
        URI uri = binding.origin().resolve("/api/v1/sites/" + binding.siteId() + "/crawls/" + request.crawlId()
                + "/issues?limit=" + request.limit());
        long start = System.nanoTime();
        Reply reply;
        try { reply = transport.get(new Get(binding.workspaceId(), binding.projectId(), binding.connectorId(), uri, binding.credentialRef(), TIMEOUT, MAX_BYTES)); }
        catch (Failure e) { throw e; }
        catch (RuntimeException e) { throw new Failure(Reason.SOURCE_UNAVAILABLE); }
        if (System.nanoTime() - start >= TIMEOUT.toNanos()) throw new Failure(Reason.DEADLINE_EXCEEDED);
        if (reply == null) throw new Failure(Reason.SOURCE_UNAVAILABLE);
        switch (reply.status()) {
            case 200 -> {}
            case 401,403 -> throw new Failure(Reason.AUTH_DENIED);
            case 404 -> throw new Failure(Reason.NOT_FOUND);
            case 429 -> throw new Failure(Reason.RATE_LIMITED);
            default -> throw new Failure(reply.status() >= 300 && reply.status() < 400 ? Reason.REDIRECT_DENIED : Reason.HTTP_ERROR);
        }
        if (reply.mediaType() == null || !reply.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")
                || (reply.contentEncoding() != null && !"identity".equalsIgnoreCase(reply.contentEncoding())))
            throw new Failure(Reason.INVALID_RESPONSE);
        byte[] raw = reply.body();
        try {
            Receipt receipt = parse(JSON.readTree(raw), request, uri, raw);
            if (System.nanoTime() - start >= TIMEOUT.toNanos()) throw new Failure(Reason.DEADLINE_EXCEEDED);
            return receipt;
        } catch (Failure e) { throw e; }
        catch (Exception e) { throw new Failure(Reason.INVALID_RESPONSE); }
    }

    private Receipt parse(JsonNode r, Request request, URI uri, byte[] raw) {
        JsonNode site = object(r,"site"), crawl = object(r,"crawl");
        if (!binding.siteId().equals(str(site,"id",128)) || !binding.expectedDomain().equals(str(site,"domain",253))
                || !request.crawlId().equals(str(crawl,"id",128))) throw new Failure(Reason.SCOPE_MISMATCH);
        if (!"COMPLETED".equals(str(crawl,"status",16))) throw new Failure(Reason.CRAWL_NOT_COMPLETED);
        Instant fetched = clock.instant(), started = Instant.parse(str(crawl,"startedAt",64)),
                finished = Instant.parse(str(crawl,"finishedAt",64));
        if (finished.isBefore(started) || finished.isAfter(fetched)) invalid();
        long pages = count(crawl,"pagesFound"), upstreamIssues = count(crawl,"issuesFound"), total = count(r,"total");
        JsonNode scoreNode = field(crawl,"healthScore");
        Integer score = scoreNode.isNull() ? null : (int) count(crawl,"healthScore");
        if (score != null && score > 100) invalid();
        long noindex = count(r,"noindexPages");
        JsonNode warning = field(r,"noindexWarning");
        NoindexWarning noindexWarning = null;
        if (!warning.isNull()) {
            long n = count(warning,"noindexPages"), f = count(warning,"fetchedPages");
            if (f == 0 || n > f || n > noindex || n * 5 < f * 4) invalid();
            noindexWarning = new NoindexWarning(n,f);
        }
        JsonNode severities = object(r,"bySeverity");
        Map<Severity,Long> counters = new EnumMap<>(Severity.class), listed = new EnumMap<>(Severity.class);
        for (Severity s : Severity.values()) { counters.put(s,count(severities,s.name())); listed.put(s,0L); }
        if (counters.values().stream().mapToLong(Long::longValue).sum() != total) invalid();
        JsonNode rows = field(r,"issues");
        if (!rows.isArray() || rows.size() > request.limit() || rows.size() > total) invalid();
        List<Issue> issues = new ArrayList<>();
        for (JsonNode row : rows) {
            Severity severity = Severity.valueOf(str(row,"severity",16));
            IssueType type = IssueType.valueOf(str(row,"type",64));
            String rawUrl = str(row,"url",8192);
            str(row,"message",8192); // verify field exists, intentionally discard upstream content
            boolean same = sameDomain(rawUrl, binding.expectedDomain());
            issues.add(new Issue(severity,type,sha(rawUrl.getBytes(StandardCharsets.UTF_8)),same));
            listed.put(severity,listed.get(severity)+1);
        }
        boolean consistent = true;
        for (Severity s : Severity.values()) if (listed.get(s) > counters.get(s)) consistent = false;
        Coverage coverage = !consistent || issues.size() != Math.min(total,request.limit())
                ? Coverage.PARTIAL_INCONSISTENT_COUNTS
                : total > issues.size() ? Coverage.PARTIAL_LIMIT : Coverage.COMPLETE_VISIBLE_ISSUE_LIST;
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,
                REVISION,binding.siteId(),request.crawlId(),uri,fetched,started,finished,pages,upstreamIssues,score,total,
                counters,noindex,noindexWarning,request.limit(),coverage,issues,sha(raw),raw.length);
    }

    private static boolean sameDomain(String url, String domain) {
        try {
            URI uri = URI.create(url);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && domain.equals(uri.getHost())
                    && uri.getRawUserInfo() == null && (uri.getPort() == -1 || ("https".equals(uri.getScheme()) && uri.getPort()==443)
                    || ("http".equals(uri.getScheme()) && uri.getPort()==80));
        } catch (RuntimeException e) { return false; }
    }
    private static JsonNode field(JsonNode n,String key) {
        if (n == null || !n.isObject() || !n.has(key)) invalid(); return n.get(key);
    }
    private static JsonNode object(JsonNode n,String key) { JsonNode v=field(n,key); if (!v.isObject()) invalid(); return v; }
    private static String str(JsonNode n,String key,int max) {
        JsonNode v=field(n,key); if (!v.isTextual() || v.textValue().length()>max) invalid(); return v.textValue();
    }
    private static long count(JsonNode n,String key) {
        JsonNode v=field(n,key); if (!v.isIntegralNumber() || !v.canConvertToInt() || v.intValue()<0) invalid(); return v.intValue();
    }
    private static void invalid() { throw new Failure(Reason.INVALID_RESPONSE); }
    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
    private static void identifier(String value) {
        if (value==null || !value.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid identifier");
    }
    private static void validateOrigin(URI uri) {
        if (uri==null || !"https".equals(uri.getScheme()) || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null
                || uri.getRawFragment()!=null || !("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()))
                || uri.getHost()==null || !uri.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")
                || uri.getHost().length()>253 || uri.getPort()==0 || uri.getPort()>65535
                || !uri.getRawAuthority().equals(uri.getHost()+(uri.getPort()==-1?"":":"+uri.getPort())))
            throw new IllegalArgumentException("Invalid admin HTTPS origin");
    }
}
