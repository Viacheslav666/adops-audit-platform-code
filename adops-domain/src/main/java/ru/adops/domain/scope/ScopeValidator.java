package ru.adops.domain.scope;

import ru.adops.domain.http.transport.ApprovedTargets;
import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * S2a network-free claim/target syntax and inventory validation.
 * Does not verify ownership, authorization, project membership, proof or DNS reachability.
 * It cannot construct an enabled transport or a production-eligible scope.
 */
public final class ScopeValidator {
    private ScopeValidator(){}
    public static final String CANONICAL_REVISION="scope-url-v1";
    public static final int MAX_TARGETS=100;
    public static final String OWNERSHIP_TXT_PREFIX="_adops-verify.";
    /** 253 presentation octets, excluding a terminal root dot; reserve the challenge label. */
    public static final int MAX_CLAIM_HOST_LENGTH=253-OWNERSHIP_TXT_PREFIX.length();
    public static final int MAX_URL_LENGTH=8192;

    private static final Set<String> ADDITIONAL_PRIVATE_SUFFIXES=Set.of(
        ".home",".corp",".localdomain",".intranet",".private");
    private static final Comparator<CanonicalTarget> ORDER=Comparator
        .comparing(CanonicalTarget::url).thenComparing(t->t.claimId().toString());

    /** Claim identity+hostname must be resolved from trusted project-scoped DB rows by caller. */
    public record TargetInput(UUID claimId,String claimHostname,String url){}
    public record CanonicalTarget(UUID claimId,String host,String url){
        public CanonicalTarget {
            if(claimId==null||host==null||url==null)throw bad("Target fields required");
            if(!host.equals(canonicalClaimHost(host))||!url.equals(canonicalUrl(url,host)))
                throw bad("Canonical target required");
        }
        /** Standard-port canonical origin, not permission for other paths on this origin. */
        public String origin(){
            return URI.create(url).getScheme()+"://"+host;
        }
    }

    /**
     * scopeSha256 is the deterministic target inventory precursor ONLY.
     * Stored scope snapshot hash additionally binds workspace/project, proof IDs, limits and policy revisions.
     */
    public record CanonicalScope(List<CanonicalTarget> targets,String scopeSha256){
        public CanonicalScope {
            if(targets==null||scopeSha256==null)throw bad("Scope fields required");
            targets=List.copyOf(targets);
            validateInventory(targets);
            if(!targets.equals(targets.stream().sorted(ORDER).toList())||!scopeSha256.equals(digest(targets)))
                throw bad("Invalid canonical scope digest/order");
        }
        public boolean productionEligible(){return false;}
    }

    /**
     * Exact ASCII DNS FQDN; lowercases ASCII, never trims, strips or infers suffix/alias.
     * A-labels (xn--) must survive conservative JDK IDN round-trip.
     * Length is at most 239 ASCII octets, reserving 14 octets for _adops-verify.
     * No supplied Unicode-to-ASCII conversion: ambiguous/unsupported IDNA forms fail closed.
     */
    public static String canonicalClaimHost(String raw){
        if(raw==null||raw.length()<3||raw.length()>MAX_CLAIM_HOST_LENGTH||!raw.matches("[A-Za-z0-9.-]+"))
            throw bad("Invalid hostname syntax");
        String host=raw.toLowerCase(Locale.ROOT);
        if(ADDITIONAL_PRIVATE_SUFFIXES.stream().anyMatch(host::endsWith))throw bad("Private hostname suffix");
        // Use the same DNS host and authority syntax policy as the existing transport guard.
        URI probe=ApprovedTargets.canonical(URI.create("https://"+host+"/"));
        if(!host.equals(probe.getHost()))throw bad("Exact host required");
        for(String label:host.split("\\.",-1)){
            if(label.startsWith("xn--")){
                String unicode=IDN.toUnicode(label,IDN.USE_STD3_ASCII_RULES);
                if(unicode.equalsIgnoreCase(label)||!IDN.toASCII(unicode,IDN.USE_STD3_ASCII_RULES)
                    .toLowerCase(Locale.ROOT).equals(label))throw bad("Unsupported IDNA A-label");
            }
        }
        return host;
    }

    /** Normalize one exact path/origin under the claimed canonical host. No queries in scope-url-v1. */
    public static String canonicalUrl(String raw,String claimHostname){
        if(raw==null||raw.isEmpty()||raw.length()>MAX_URL_LENGTH||raw.chars().anyMatch(c->c<33||c>126))
            throw bad("Invalid target URL syntax");
        String host=canonicalClaimHost(claimHostname);
        URI supplied=URI.create(raw);
        // Reject including bare '?' or '#', never silently strip strings that might contain credentials.
        if(supplied.getRawQuery()!=null||supplied.getRawFragment()!=null)throw bad("Query/fragment forbidden in scope-url-v1");
        URI canonical=ApprovedTargets.canonical(supplied);
        if(!host.equals(canonical.getHost()))throw bad("Target host differs from exact claim");
        return canonical.toASCIIString();
    }

    public static CanonicalScope canonicalTargets(List<TargetInput> inputs){
        if(inputs==null||inputs.isEmpty()||inputs.size()>MAX_TARGETS)throw bad("Target inventory must contain 1..100 entries");
        var canonical=new ArrayList<CanonicalTarget>(inputs.size());
        for(TargetInput input:inputs){
            if(input==null||input.claimId()==null)throw bad("Claim and target required");
            String host=canonicalClaimHost(input.claimHostname());
            canonical.add(new CanonicalTarget(input.claimId(),host,canonicalUrl(input.url(),host)));
        }
        validateInventory(canonical);
        canonical.sort(ORDER);
        return new CanonicalScope(canonical,digest(canonical));
    }

    private static void validateInventory(List<CanonicalTarget> targets){
        if(targets.isEmpty()||targets.size()>MAX_TARGETS)throw bad("Target inventory must contain 1..100 entries");
        var urls=new HashSet<String>();
        var claimHosts=new HashMap<UUID,String>();
        var hostClaims=new HashMap<String,UUID>();
        for(CanonicalTarget target:targets){
            if(target==null)throw bad("Target required");
            if(!urls.add(target.url()))throw bad("Duplicate canonical URL");
            String previousHost=claimHosts.putIfAbsent(target.claimId(),target.host());
            if(previousHost!=null&&!previousHost.equals(target.host()))throw bad("Claim cannot cover multiple hosts");
            UUID previousClaim=hostClaims.putIfAbsent(target.host(),target.claimId());
            if(previousClaim!=null&&!previousClaim.equals(target.claimId()))throw bad("Ambiguous claims for same host");
        }
    }
    private static String digest(List<CanonicalTarget> sorted){
        try{
            var hash=MessageDigest.getInstance("SHA-256");
            hash.update((CANONICAL_REVISION+"\n").getBytes(StandardCharsets.UTF_8));
            // UUID fixed canonical representation; URL ASCII without tab/newline, unambiguous delimiters.
            for(CanonicalTarget t:sorted)hash.update((t.claimId()+"\t"+t.url()+"\n").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash.digest());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }
    private static IllegalArgumentException bad(String reason){return new IllegalArgumentException(reason);}
}
