package ru.adops.domain.scope;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure S2c DNS TXT observation verification contract. No resolver, socket, network,
 * proof promotion or production eligibility. The receipt is trusted server adapter input,
 * never an HTTP request DTO; the adapter must establish exact question, raw packet digest
 * and completeness. Repository independently binds current claim/attempt and DB deadline.
 */
public final class OwnershipVerificationPolicy {
    private OwnershipVerificationPolicy(){}
    public static final String REVISION="txt-ownership-v1";
    public static final Duration FRESHNESS=Duration.ofMinutes(5);
    public static final int MAX_TIMEOUT_MS=30_000;
    public static final int MAX_RESPONSE_BYTES=65_536;
    public static final int MAX_TXT_RECORDS=64;
    public static final int MAX_CHUNKS_PER_RECORD=64;
    public static final int MAX_CHUNK_BYTES=255;
    private static final int CHALLENGE_BYTES=43;

    /** CONTROLLED_DNS_TXT is reserved for a future reviewed adapter; no implementation here. */
    public enum Source { FIXTURE_ONLY, CONTROLLED_DNS_TXT }
    public enum Decision {
        MATCHED_FIXTURE, MATCHED_CONTROLLED, NO_MATCH, AMBIGUOUS, INCOMPLETE,
        NXDOMAIN, TRANSIENT, STALE, REVOKED, INVALID_RECEIPT;
        /** Even a hypothetical controlled match is an observation, never runtime permission. */
        public boolean productionEligible(){return false;}
    }

    /** Immutable DB snapshot of current exact challenge identity; not public input. */
    public record ClaimSnapshot(UUID workspaceId,UUID projectId,UUID claimId,UUID attemptId,
                                String hostname,String challengeSha256,Instant createdAt,Instant expiresAt,boolean revoked){}

    /** Fixed TXT question, absolute canonical lower-case name with terminal root dot. No challenge material. */
    public record TxtQuestion(UUID workspaceId,UUID projectId,UUID claimId,UUID attemptId,String absoluteQuestion){
        public TxtQuestion {
            if(!ids(workspaceId,projectId,claimId,attemptId)||!validQuestion(absoluteQuestion))
                throw new IllegalArgumentException("Invalid exact TXT question");
        }
        public String recordType(){return "TXT";}
    }

    /** Trusted server-configured resolver descriptor, independently checked against receipt. */
    public record ResolverIdentity(Source source,String resolverId,String resolverRevision){
        public ResolverIdentity{
            if(source==null||!token(resolverId)||!token(resolverRevision))
                throw new IllegalArgumentException("Invalid resolver descriptor");
        }
    }

    /**
     * One TXT RR, ordered raw DNS character-string bytes. No quote stripping,
     * text decoding, trimming or joining across RRs. Deep defensive copy.
     */
    public record TxtRecord(String absoluteOwner,List<byte[]> chunks){
        public TxtRecord{
            if(!ownerSyntax(absoluteOwner)||chunks==null||chunks.isEmpty()||chunks.size()>MAX_CHUNKS_PER_RECORD)
                throw new IllegalArgumentException("Invalid TXT record shape");
            var owned=new ArrayList<byte[]>(chunks.size());
            for(byte[] chunk:chunks){
                if(chunk==null||chunk.length>MAX_CHUNK_BYTES)throw new IllegalArgumentException("Invalid TXT chunk shape");
                owned.add(chunk.clone());
            }
            chunks=List.copyOf(owned);
        }
        @Override public List<byte[]> chunks(){return chunks.stream().map(byte[]::clone).toList();}
        private int sizeBytes(){return chunks.stream().mapToInt(b->b.length).sum();}
    }

    /**
     * Server receipt envelope, observation only. The raw-response digest/count are trusted
     * metadata from the adapter over the actual raw response; this pure policy does not possess
     * or parse that wire packet. Records/chunks must never be logged or persisted in V008.
     * aliasEncountered includes any unresolved/unexpected CNAME/alias path for this question.
     */
    public record TxtReceipt(UUID workspaceId,UUID projectId,UUID claimId,UUID attemptId,
                             String absoluteQuestion,Source source,String resolverId,String resolverRevision,String traceId,
                             Instant observedAt,int rcode,boolean complete,boolean truncated,boolean aliasEncountered,
                             List<TxtRecord> records,String responseSha256,long responseBytes){
        public TxtReceipt{
            if(records==null||records.size()>MAX_TXT_RECORDS)
                throw new IllegalArgumentException("Invalid TXT record count");
            long total=0;
            for(TxtRecord record:records){
                if(record==null)throw new IllegalArgumentException("Invalid TXT record");
                total+=record.sizeBytes();
                if(total>MAX_RESPONSE_BYTES)throw new IllegalArgumentException("TXT receipt over byte cap");
            }
            records=List.copyOf(records);
        }
    }

    public static String absoluteQuestion(String hostname){
        String canonical=ScopeValidator.canonicalClaimHost(hostname);
        return ScopeValidator.OWNERSHIP_TXT_PREFIX+canonical+".";
    }
    public static TxtQuestion question(ClaimSnapshot claim){
        if(!validClaim(claim))throw new IllegalArgumentException("Invalid claim snapshot");
        return new TxtQuestion(claim.workspaceId(),claim.projectId(),claim.claimId(),claim.attemptId(),absoluteQuestion(claim.hostname()));
    }
    public static boolean matchesQuestion(TxtReceipt receipt,TxtQuestion question){
        return receipt!=null&&question!=null&&Objects.equals(receipt.workspaceId(),question.workspaceId())&&
            Objects.equals(receipt.projectId(),question.projectId())&&Objects.equals(receipt.claimId(),question.claimId())&&
            Objects.equals(receipt.attemptId(),question.attemptId())&&Objects.equals(receipt.absoluteQuestion(),question.absoluteQuestion());
    }
    public static boolean matchesIdentity(TxtReceipt receipt,ResolverIdentity identity){
        return receipt!=null&&identity!=null&&receipt.source()==identity.source()&&
            Objects.equals(receipt.resolverId(),identity.resolverId())&&Objects.equals(receipt.resolverRevision(),identity.resolverRevision());
    }

    /** Exact one matching TXT RR under a valid current claim; never joins chunks across records. */
    public static Decision evaluate(ClaimSnapshot claim,TxtReceipt receipt,Instant now){
        if(now==null||!validClaim(claim)||!validReceipt(receipt)||!matchesQuestion(receipt,question(claim)))
            return Decision.INVALID_RECEIPT;
        if(claim.revoked())return Decision.REVOKED;
        Instant seen=receipt.observedAt();
        if(now.isBefore(claim.createdAt())||!now.isBefore(claim.expiresAt())||
            seen.isBefore(claim.createdAt())||!seen.isBefore(claim.expiresAt())||
            seen.isAfter(now)||Duration.between(seen,now).compareTo(FRESHNESS)>0)return Decision.STALE;
        if(!receipt.complete()||receipt.truncated()||receipt.aliasEncountered())return Decision.INCOMPLETE;
        if(receipt.rcode()==3)return Decision.NXDOMAIN;
        if(receipt.rcode()!=0)return Decision.TRANSIENT;
        byte[] expected=HexFormat.of().parseHex(claim.challengeSha256());
        int matches=0;
        for(TxtRecord rr:receipt.records()){
            if(!rr.absoluteOwner().equals(receipt.absoluteQuestion()))continue; // unrelated owner never matches
            if(rr.sizeBytes()!=CHALLENGE_BYTES)continue;
            byte[] candidate=new byte[CHALLENGE_BYTES];int offset=0;
            // Each record yields one candidate only; the fixed size bounds copying.
            for(byte[] chunk:rr.chunks){
                System.arraycopy(chunk,0,candidate,offset,chunk.length);offset+=chunk.length;
            }
            if(base64urlAscii(candidate)&&MessageDigest.isEqual(expected,sha256(candidate)))matches++;
            // Do not return early after one match; duplicates are conservatively ambiguous.
        }
        if(matches==0)return Decision.NO_MATCH;
        if(matches>1)return Decision.AMBIGUOUS;
        return receipt.source()==Source.FIXTURE_ONLY?Decision.MATCHED_FIXTURE:Decision.MATCHED_CONTROLLED;
    }

    private static boolean base64urlAscii(byte[] value){
        for(byte b:value){
            int c=b&0xff;
            if(!(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'||c=='-'))return false;
        }
        return true;
    }
    private static byte[] sha256(byte[] input){
        try{return MessageDigest.getInstance("SHA-256").digest(input);}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }

    private static boolean validClaim(ClaimSnapshot c){
        if(c==null||!ids(c.workspaceId(),c.projectId(),c.claimId(),c.attemptId())||c.hostname()==null||
            !digest(c.challengeSha256())||c.createdAt()==null||c.expiresAt()==null||
            !c.createdAt().isBefore(c.expiresAt()))return false;
        try{return c.hostname().equals(ScopeValidator.canonicalClaimHost(c.hostname()));}
        catch(IllegalArgumentException ex){return false;}
    }
    private static boolean validReceipt(TxtReceipt r){
        return r!=null&&ids(r.workspaceId(),r.projectId(),r.claimId(),r.attemptId())&&validQuestion(r.absoluteQuestion())&&
            r.source()!=null&&token(r.resolverId())&&token(r.resolverRevision())&&token(r.traceId())&&
            r.observedAt()!=null&&r.rcode()>=0&&r.rcode()<=4095&&digest(r.responseSha256())&&
            r.responseBytes()>=0&&r.responseBytes()<=MAX_RESPONSE_BYTES;
    }
    private static boolean validQuestion(String value){
        String prefix=ScopeValidator.OWNERSHIP_TXT_PREFIX;
        if(value==null||!value.startsWith(prefix)||!value.endsWith(".")||
            value.length()<=prefix.length()+1||value.length()>254)return false;
        String host=value.substring(prefix.length(),value.length()-1);
        try{return value.equals(absoluteQuestion(host));}
        catch(IllegalArgumentException ex){return false;}
    }
    private static boolean ownerSyntax(String owner){
        if(owner==null||owner.length()>254||!owner.endsWith("."))return false;
        // Exact challenge name is canonical; unrelated owners can contain DNS service labels.
        // Accept an ordinary absolute ASCII name or root solely to skip it, never normalize/match it.
        if(owner.equals("."))return true;
        String[] labels=owner.substring(0,owner.length()-1).split("\\.",-1);
        for(String label:labels)if(label.length()<1||label.length()>63||!label.matches("[A-Za-z0-9_-]+"))return false;
        return true;
    }
    private static boolean ids(UUID... values){for(UUID value:values)if(value==null)return false;return true;}
    private static boolean digest(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static boolean token(String s){return s!=null&&s.matches("[A-Za-z0-9._:-]{1,128}");}
}
