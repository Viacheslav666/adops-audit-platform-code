package ru.adops.domain.scope;

import static ru.adops.domain.scope.OwnershipVerificationPolicy.*;

/**
 * Future server-owned controlled TXT resolver contract; no implementation/default/system DNS
 * supplied in S2c. A test fixture can implement it only in an explicit internal test path.
 * Public service must not invoke fixture sources, and controlled source is not enabled.
 */
public interface TrustedDnsTxtResolver {
    Source source();
    String resolverId();
    String resolverRevision();
    default ResolverIdentity identity(){return new ResolverIdentity(source(),resolverId(),resolverRevision());}

    /**
     * Resolve only the exact absolute TXT question, without search-domain expansion, alias/fallback
     * or system DNS. Implement trusted response/question validation, observed timestamp, raw
     * packet digest, trace and completeness/truncation/alias indicators, all TXT RR chunks, and
     * enforce supplied timeout and byte caps before allocating. Never receive challenge secret or
     * digest. No implementation here; rejecting/unavailable must be recorded conservatively.
     */
    TxtReceipt resolve(TxtQuestion question,int timeoutMs,int maxBytes);

    final class Unavailable extends RuntimeException {
        public Unavailable(){super("TXT resolver unavailable");}
    }
}
