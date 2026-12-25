package ru.adops.domain.http.transport;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Acquisition guard for approved read-only GET walks.
 * The only constructor receiving a resolver/connector is dependency injection. This module has
 * NO real socket adapter, system DNS, proxy, cookies, automatic redirects or application wiring.
 * Implementations are trusted infrastructure, not request payloads. Without reviewed adapter,
 * {@link #disabled()} fails closed before any resolution. See transport contract.
 */
public final class GuardedHttpWalk {
    public enum End {
        COMPLETE, ADAPTER_DISABLED, ADMISSION_DENIED, OUT_OF_SCOPE, URL_INVALID, DNS_REJECTED, DNS_UNAVAILABLE,
        CONNECTOR_UNAVAILABLE, PEER_MISMATCH, TLS_UNVERIFIED, RESPONSE_REJECTED,
        BODY_LIMIT, DEADLINE, REDIRECT_LIMIT, REDIRECT_INVALID, REDIRECT_LOOP
    }

    /** Resolver must use an administrator-controlled resolver for all A and AAAA answers.
     * Raw byte representation must not coerce mapped/transition addresses. Enforce timeout,
     * response/answer limit before buffering; no search-domain expansion or hidden fallback.
     */
    @FunctionalInterface public interface Resolver {
        List<PublicAddress> resolveAll(String absoluteDnsName, int timeoutMs, int maxAnswers) throws Unavailable;
    }

    /**
     * Trusted adapter capability, not a generic URL-fetch method. Honor only the numeric pin,
     * no DNS resolution during dial, no proxy/autoredirect. Verify actual connected peer BEFORE
     * TLS handshake or any HTTP bytes. Verify TLS hostname/chain/trust on original DNS identity
     * before HTTP bytes. Enforce deadlines and response limits while
     * streaming BEFORE allocation. No compression, cookies or credentials; only fixed GET.
     */
    @FunctionalInterface public interface PinnedConnector {
        Exchange get(PinnedGet request) throws Unavailable;
    }

    /** Integration must implement current authorization, lease/cancel and durable budget/intent
     * checks for every phase within the remaining monotonic walk budget. Implement bounded DB and
     * lock timeouts; the synchronous guard cannot forcibly interrupt an arbitrary callback.
     * This module has no permissive built-in admission implementation.
     */
    public enum Phase { DNS, DIAL }
    @FunctionalInterface public interface AdmissionGate {
        boolean authorize(ApprovedTargets.PlanIdentity identity, URI exactTarget, Phase phase, int remainingBudgetMs);
    }

    /** Safe error type; never propagate internal messages/credentials from an adapter. */
    public static final class Unavailable extends Exception {
        public Unavailable() { super("Acquisition unavailable"); }
    }

    public record PinnedGet(URI url, PublicAddress pin, String hostHeader, String tlsServerName,
                            int port, int connectTimeoutMs, int readTimeoutMs, int totalRemainingMs,
                            int maxBodyBytes, int maxHeaderBytes, int maxHeaderValues) {
        public PinnedGet {
            Objects.requireNonNull(url); Objects.requireNonNull(pin); Objects.requireNonNull(hostHeader);
        }
        public String method() { return "GET"; }
        public List<Header> requestHeaders() {
            return List.of(new Header("Host", hostHeader), new Header("Accept-Encoding", "identity"),
                new Header("Connection", "close"), new Header("User-Agent", "AdOps-Guarded-HTTP/1"));
        }
    }

    public record Header(String name, String value) {
        public Header { Objects.requireNonNull(name); Objects.requireNonNull(value); }
    }

    /**
     * A trusted connector receipt. completeBody implies framing completed without truncation.
     * For HTTPS verifiedTlsName is the exact identity used in chain + hostname validation,
     * and tlsVerified indicates successful handshake with normal trust validation.
     * Connector must independently enforce limits before constructing this receipt.
     */
    public record Exchange(PublicAddress actualPeer, String verifiedTlsName, boolean tlsVerified,
                           int status, List<Header> headers, byte[] body, boolean completeBody) {
        public Exchange {
            Objects.requireNonNull(actualPeer);
            headers = List.copyOf(headers);
            body = body.clone();
        }
        @Override public byte[] body() { return body.clone(); }
        public int bodySize() { return body.length; }
    }

    /** Hop retains only evaluator-relevant response headers, not cookies/auth headers.
     * Response body/Location remain untrusted and must be redacted before durable storage.
     */
    public record Hop(URI request, PublicAddress pin, int status, List<Header> headers, byte[] body,
                      boolean tlsVerified, boolean completeBody) {
        public Hop { headers=List.copyOf(headers); body=body.clone(); }
        @Override public byte[] body() { return body.clone(); }
        public List<String> values(String name) {
            return headers.stream().filter(h -> h.name().equalsIgnoreCase(name)).map(Header::value).toList();
        }
    }
    public record Result(ApprovedTargets.PlanIdentity identity, End end, List<Hop> hops,
                         int resolutions, int requests) {
        public Result { hops = List.copyOf(hops); }
    }

    private static final Set<String> RETAIN = Set.of("location", "content-type", "content-length",
        "content-encoding", "x-robots-tag", "cache-control", "expires", "last-modified", "etag", "retry-after");
    private static final Pattern NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private final Resolver resolver;
    private final PinnedConnector connector;
    private final AdmissionGate gate;
    private final LongSupplier ticker;
    private final boolean enabled;

    public GuardedHttpWalk(Resolver resolver, PinnedConnector connector, AdmissionGate gate) {
        this(Objects.requireNonNull(resolver), Objects.requireNonNull(connector), Objects.requireNonNull(gate), System::nanoTime, true);
    }
    GuardedHttpWalk(Resolver resolver, PinnedConnector connector, AdmissionGate gate, LongSupplier ticker, boolean enabled) {
        this.resolver = resolver; this.connector = connector; this.gate = gate;
        this.ticker = Objects.requireNonNull(ticker); this.enabled = enabled;
    }
    public static GuardedHttpWalk disabled() {
        return new GuardedHttpWalk(null, null, null, System::nanoTime, false);
    }

    public Result get(ApprovedTargets approved, URI input) {
        Objects.requireNonNull(approved);
        var hops = new ArrayList<Hop>(); var seen = new HashSet<URI>();
        int resolutions = 0, requests = 0, bodyRemaining = approved.limits().maxBodyBytes();
        URI current;
        try { current = ApprovedTargets.canonical(input); }
        catch (RuntimeException e) { return result(approved, End.URL_INVALID, hops, resolutions, requests); }
        if (!approved.permits(current)) return result(approved, End.OUT_OF_SCOPE, hops, resolutions, requests);
        if (!enabled) return result(approved, End.ADAPTER_DISABLED, hops, resolutions, requests);
        long started = ticker.getAsLong();
        var limits = approved.limits();
        int redirects=0;
        for (;;) {
            if (!approved.permits(current)) return result(approved, End.OUT_OF_SCOPE, hops, resolutions, requests);
            if (!seen.add(current)) return result(approved, End.REDIRECT_LOOP, hops, resolutions, requests);
            if (requests >= limits.maxRequests()) return result(approved, End.REDIRECT_LIMIT, hops, resolutions, requests);
            int remaining = remaining(started, limits.totalTimeoutMs());
            if (remaining <= 0) return result(approved, End.DEADLINE, hops, resolutions, requests);

            if (!admitted(approved, current, Phase.DNS, remaining))
                return result(approved, End.ADMISSION_DENIED, hops, resolutions, requests);
            remaining = remaining(started, limits.totalTimeoutMs());
            if (remaining <= 0) return result(approved, End.DEADLINE, hops, resolutions, requests);

            PublicAddress pin;
            try {
                resolutions++;
                // Absolute name disables search domains; logical HTTP host remains unchanged.
                var all = resolver.resolveAll(current.getHost() + ".", Math.min(remaining, limits.dnsTimeoutMs()), limits.maxDnsAnswers());
                if (remaining(started, limits.totalTimeoutMs()) <= 0)
                    return result(approved, End.DEADLINE, hops, resolutions, requests);
                if (all == null || all.size() > limits.maxDnsAnswers())
                    return result(approved, End.DNS_REJECTED, hops, resolutions, requests);
                pin = PublicAddress.choose(new ArrayList<>(all), limits.maxDnsAnswers());
            } catch (Unavailable e) { return result(approved, End.DNS_UNAVAILABLE, hops, resolutions, requests); }
              catch (RuntimeException e) { return result(approved, End.DNS_REJECTED, hops, resolutions, requests); }

            remaining = remaining(started, limits.totalTimeoutMs());
            if (remaining <= 0) return result(approved, End.DEADLINE, hops, resolutions, requests);
            if (!admitted(approved, current, Phase.DIAL, remaining))
                return result(approved, End.ADMISSION_DENIED, hops, resolutions, requests);
            remaining=remaining(started, limits.totalTimeoutMs());
            if (remaining <= 0) return result(approved, End.DEADLINE, hops, resolutions, requests);
            boolean https=current.getScheme().equals("https");
            var request = new PinnedGet(current, pin, current.getHost(), https ? current.getHost() : null,
                https ? 443 : 80, Math.min(remaining, limits.connectTimeoutMs()),
                Math.min(remaining, limits.readTimeoutMs()), remaining, bodyRemaining,
                limits.maxHeaderBytes(), limits.maxHeaderValues());
            Exchange exchange;
            try { requests++; exchange = connector.get(request); }
            catch (Unavailable | RuntimeException e) { return result(approved, End.CONNECTOR_UNAVAILABLE, hops, resolutions, requests); }
            if (remaining(started, limits.totalTimeoutMs()) <= 0)
                return result(approved, End.DEADLINE, hops, resolutions, requests);
            if (exchange == null) return result(approved, End.CONNECTOR_UNAVAILABLE, hops, resolutions, requests);
            if (!pin.equals(exchange.actualPeer())) return result(approved, End.PEER_MISMATCH, hops, resolutions, requests);
            if (https && (!exchange.tlsVerified() || !current.getHost().equals(exchange.verifiedTlsName())))
                return result(approved, End.TLS_UNVERIFIED, hops, resolutions, requests);
            if (!https && (exchange.tlsVerified() || exchange.verifiedTlsName()!=null))
                return result(approved, End.RESPONSE_REJECTED, hops, resolutions, requests);
            if (exchange.bodySize() > bodyRemaining)
                return result(approved, End.BODY_LIMIT, hops, resolutions, requests);
            if (!responseValid(exchange, exchange.bodySize(), limits))
                return result(approved, End.RESPONSE_REJECTED, hops, resolutions, requests);
            byte[] body=exchange.body();
            bodyRemaining -= body.length;
            var safeHeaders = exchange.headers().stream()
                .filter(h -> RETAIN.contains(h.name().toLowerCase(Locale.ROOT))).toList();
            var hop = new Hop(current, pin, exchange.status(), safeHeaders, body, https, exchange.completeBody());
            hops.add(hop);
            if (!exchange.completeBody()) return result(approved, End.BODY_LIMIT, hops, resolutions, requests);
            if (!isRedirect(hop.status())) return result(approved, End.COMPLETE, hops, resolutions, requests);
            List<String> locations = hop.values("location");
            if (locations.size() != 1) return result(approved, End.REDIRECT_INVALID, hops, resolutions, requests);
            URI next;
            try { next = ApprovedTargets.resolveRedirect(current, locations.getFirst()); }
            catch (RuntimeException e) { return result(approved, End.REDIRECT_INVALID, hops, resolutions, requests); }
            // Scope/loop/limit checked BEFORE invoking the resolver, even on an allowed host.
            if (!approved.permits(next)) return result(approved, End.OUT_OF_SCOPE, hops, resolutions, requests);
            if (seen.contains(next)) return result(approved, End.REDIRECT_LOOP, hops, resolutions, requests);
            if (redirects >= limits.maxRedirects()) return result(approved, End.REDIRECT_LIMIT, hops, resolutions, requests);
            redirects++; current=next;
        }
    }
    private boolean admitted(ApprovedTargets scope, URI target, Phase phase, int remainingBudgetMs) {
        try { return gate.authorize(scope.identity(), target, phase, remainingBudgetMs); }
        catch (RuntimeException e) { return false; }
    }
    private int remaining(long start, int allowedMs) {
        long elapsed = ticker.getAsLong() - start;
        if (elapsed < 0 || elapsed >= TimeUnit.MILLISECONDS.toNanos(allowedMs)) return 0;
        return (int)Math.max(1, allowedMs-TimeUnit.NANOSECONDS.toMillis(elapsed));
    }
    private static Result result(ApprovedTargets scope, End end, List<Hop> hops, int resolutions, int requests) {
        return new Result(scope.identity(), end, hops, resolutions, requests);
    }
    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }
    private static boolean responseValid(Exchange ex, int length, ApprovedTargets.Limits limits) {
        if (ex.status() < 200 || ex.status() > 599 || ex.headers().size() > limits.maxHeaderValues()) return false;
        long bytes=0;
        for (Header h:ex.headers()) {
            bytes += (long)h.name().length() + h.value().length() + 4;
            if (bytes > limits.maxHeaderBytes() || !NAME.matcher(h.name()).matches() ||
                h.value().chars().anyMatch(c->(c<32 && c!=9)||c>126)) return false;
        }
        var ce = values(ex, "content-encoding"); var cl = values(ex,"content-length");
        var te = values(ex,"transfer-encoding");
        if (ce.size()>1 || (!ce.isEmpty()&&!ce.getFirst().trim().equalsIgnoreCase("identity"))) return false;
        if (te.size()>1 || (!te.isEmpty() && (!te.getFirst().trim().equalsIgnoreCase("chunked") || !cl.isEmpty()))) return false;
        if (cl.size()>1) return false;
        if (ex.status()==204 && (!cl.isEmpty() || !te.isEmpty())) return false;
        if ((ex.status()==204 || ex.status()==304) && length!=0) return false;
        if (!cl.isEmpty()) {
            String n=cl.getFirst().trim();
            if (!n.matches("[0-9]{1,19}")) return false;
            try {
                long count=Long.parseLong(n);
                if (ex.status()!=304 && (count<length || (ex.completeBody() && count!=length))) return false;
            } catch (NumberFormatException e) { return false; }
        }
        return true;
    }
    private static List<String> values(Exchange ex,String name) {
        return ex.headers().stream().filter(h->h.name().equalsIgnoreCase(name)).map(Header::value).toList();
    }
}
