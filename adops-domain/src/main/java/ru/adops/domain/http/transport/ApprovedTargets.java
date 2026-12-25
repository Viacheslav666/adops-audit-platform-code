package ru.adops.domain.http.transport;

import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Frozen, exact URL scope. Construct server-side only after authorization and ownership checks. */
public record ApprovedTargets(PlanIdentity identity, Set<URI> targets, Limits limits) {
    private static final Pattern DNS_LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern COMPONENT = Pattern.compile("[A-Za-z0-9_~.!$&'()*+,=:@/?-]*");
    public ApprovedTargets {
        Objects.requireNonNull(identity); Objects.requireNonNull(limits);
        if (targets == null || targets.isEmpty() || targets.size() > 10_000) throw new IllegalArgumentException("Invalid scope size");
        var normalized = new LinkedHashSet<URI>();
        targets.forEach(u -> normalized.add(canonical(u)));
        targets = Set.copyOf(normalized);
    }
    public boolean permits(URI uri) { return targets.contains(canonical(uri)); }

    /** Opaque frozen-plan identity, not proof of authorization on its own. */
    public record PlanIdentity(String tenantId, String projectId, String runId, String planHash) {
        public PlanIdentity {
            if (!safeId(tenantId) || !safeId(projectId) || !safeId(runId) ||
                planHash == null || !planHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid plan identity");
        }
        private static boolean safeId(String s) { return s != null && s.matches("[A-Za-z0-9._:-]{1,128}"); }
    }

    /** Limits for one acquisition walk; a durable run-level admission/cancel budget remains mandatory. */
    public record Limits(int maxRequests, int maxRedirects, int maxDnsAnswers, int maxBodyBytes,
                         int maxHeaderBytes, int maxHeaderValues, int dnsTimeoutMs, int connectTimeoutMs,
                         int readTimeoutMs, int totalTimeoutMs) {
        public Limits {
            if (maxRequests < 1 || maxRequests > 10 || maxRedirects < 0 || maxRedirects >= maxRequests ||
                maxDnsAnswers < 1 || maxDnsAnswers > 64 || maxBodyBytes < 0 || maxBodyBytes > 8_388_608 ||
                maxHeaderBytes < 1 || maxHeaderBytes > 65_536 || maxHeaderValues < 1 || maxHeaderValues > 128 ||
                dnsTimeoutMs < 1 || dnsTimeoutMs > 10_000 || connectTimeoutMs < 1 || connectTimeoutMs > 10_000 ||
                readTimeoutMs < 1 || readTimeoutMs > 10_000 || totalTimeoutMs < 1 || totalTimeoutMs > 30_000)
                throw new IllegalArgumentException("Invalid transport limits");
        }
    }

    /** Conservative normalization: ASCII DNS names only and no percent escapes/dot segments. */
    public static URI canonical(URI uri) {
        Objects.requireNonNull(uri);
        if (uri.isOpaque() || uri.getRawFragment() != null || uri.getRawUserInfo() != null ||
            uri.getScheme() == null || uri.getHost() == null || uri.getRawAuthority() == null)
            throw new IllegalArgumentException("URL structure forbidden");
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) throw new IllegalArgumentException("Scheme forbidden");
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        validateDnsName(host);
        int expectedPort = scheme.equals("https") ? 443 : 80;
        if (uri.getPort() != -1 && uri.getPort() != expectedPort) throw new IllegalArgumentException("Port forbidden");
        String authority = uri.getRawAuthority();
        if (!authority.equalsIgnoreCase(host) && !authority.equalsIgnoreCase(host + ":" + expectedPort))
            throw new IllegalArgumentException("Authority not canonical");
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        validatePath(path);
        String query = uri.getRawQuery();
        if (query != null && (!COMPONENT.matcher(query).matches() || query.length() > 2048))
            throw new IllegalArgumentException("Query syntax forbidden");
        return URI.create(scheme + "://" + host + path + (query == null ? "" : "?" + query));
    }

    static void validateDnsName(String host) {
        if (host.length() > 253 || host.indexOf('.') < 0 || host.endsWith(".") ||
            host.equals("home.arpa") || host.endsWith(".home.arpa") || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") ||
            host.endsWith(".test") || host.endsWith(".invalid") || host.endsWith(".example") ||
            host.endsWith(".onion") || host.endsWith(".arpa"))
            throw new IllegalArgumentException("Non-public DNS name");
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (!DNS_LABEL.matcher(label).matches() || label.matches("0x[0-9a-f]+"))
                throw new IllegalArgumentException("DNS label forbidden");
        }
        String top = labels[labels.length - 1];
        if (!top.matches("[a-z][a-z0-9-]*") || top.length() < 2)
            throw new IllegalArgumentException("Numeric/IP host forbidden");
    }

    private static void validatePath(String path) {
        if (path.length() > 2048 || !path.startsWith("/") || path.contains("//") ||
            !COMPONENT.matcher(path).matches() || path.indexOf('?') >= 0)
            throw new IllegalArgumentException("Path syntax forbidden");
        for (String segment : path.split("/", -1))
            if (segment.equals(".") || segment.equals("..")) throw new IllegalArgumentException("Dot segments forbidden");
    }

    public static URI resolveRedirect(URI current, String location) {
        if (location == null || location.isBlank() || location.length() > 4096 ||
            location.indexOf('%') >= 0 || location.indexOf('\\') >= 0 ||
            location.chars().anyMatch(c -> c < 33 || c > 126))
            throw new IllegalArgumentException("Location syntax forbidden");
        URI ref = URI.create(location);
        if (ref.getRawFragment() != null || ref.getRawUserInfo() != null || ref.isOpaque())
            throw new IllegalArgumentException("Location structure forbidden");
        String p = ref.getRawPath();
        // Reject dot segments BEFORE resolution, which otherwise removes them.
        if (p != null && !p.isEmpty()) validatePath(p.startsWith("/") ? p : "/" + p);
        URI base = canonical(current);
        if (location.startsWith("?"))
            return canonical(URI.create(base.getScheme() + "://" + base.getHost() + base.getRawPath() + location));
        return canonical(base.resolve(ref));
    }
}
