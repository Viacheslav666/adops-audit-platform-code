package ru.adops.domain.scope;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.scope.OwnershipVerificationPolicy.*;

class OwnershipVerificationPolicyTest {
    private static UUID id(int n){return new UUID(0,n);}
    private static final UUID WS=id(1), PROJECT=id(2), CLAIM=id(3), ATTEMPT=id(4);
    private static final String HOST="example.com", QUESTION="_adops-verify.example.com.";
    private static final String TOKEN="aB0123456789_-abcdefghijklmnopqrstuvwxyzABC";
    private static final Instant NOW=Instant.parse("2026-01-02T03:04:05Z"), CREATED=NOW.minusSeconds(600), EXPIRES=NOW.plusSeconds(600);
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ascii(s)));}
        catch(Exception e){throw new AssertionError(e);}}
    private static ClaimSnapshot claim(boolean revoked){return new ClaimSnapshot(WS,PROJECT,CLAIM,ATTEMPT,HOST,hash(TOKEN),CREATED,EXPIRES,revoked);}
    private static TxtRecord rr(String owner,String... chunks){return new TxtRecord(owner,Arrays.stream(chunks).map(OwnershipVerificationPolicyTest::ascii).toList());}
    private static TxtReceipt receipt(Source source,Instant seen,int rcode,boolean complete,boolean truncated,boolean alias,List<TxtRecord> rr){
        return new TxtReceipt(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,source,"fixture-resolver","revision-1","trace-1",
            seen,rcode,complete,truncated,alias,rr,"b".repeat(64),512);
    }
    private static TxtReceipt good(TxtRecord... records){return receipt(Source.FIXTURE_ONLY,NOW,0,true,false,false,List.of(records));}
    private static void is(Decision expected,TxtReceipt receipt){assertEquals(expected,evaluate(claim(false),receipt,NOW));}
    private static TxtReceipt envelope(UUID ws,UUID project,UUID claim,UUID attempt,String question,Source source,String resolver,
                                       String revision,String trace,String digest,long bytes){
        return new TxtReceipt(ws,project,claim,attempt,question,source,resolver,revision,trace,NOW,0,true,false,false,
            List.of(rr(QUESTION,TOKEN)),digest,bytes);
    }

    @Test void exactAbsoluteTxtQuestionAndNoChallengeMaterial(){
        assertEquals(43,TOKEN.length());assertEquals(QUESTION,absoluteQuestion(HOST));
        var q=question(claim(false));
        assertEquals(new TxtQuestion(WS,PROJECT,CLAIM,ATTEMPT,QUESTION),q);
        assertEquals("TXT",q.recordType());assertFalse(q.toString().contains(TOKEN));assertFalse(q.toString().contains(hash(TOKEN)));
        assertThrows(IllegalArgumentException.class,()->new TxtQuestion(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.Example.com."));
        assertThrows(IllegalArgumentException.class,()->new TxtQuestion(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.example.com"));
        assertThrows(IllegalArgumentException.class,()->new TxtQuestion(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.example.com.."));
        assertThrows(IllegalArgumentException.class,()->absoluteQuestion("127.0.0.1"));
        assertThrows(IllegalArgumentException.class,()->absoluteQuestion("*.example.com"));
        String max="a".repeat(63)+"."+"b".repeat(63)+"."+"c".repeat(63)+"."+"d".repeat(43)+".com";
        assertEquals(239,max.length());assertEquals(254,absoluteQuestion(max).length());
    }
    @Test void joinsChunksWithinOneExactOwnerRecordOnly(){
        var split=rr(QUESTION,TOKEN.substring(0,12),"",TOKEN.substring(12,30),TOKEN.substring(30));
        is(Decision.MATCHED_FIXTURE,good(rr(QUESTION,"unrelated record"),split,rr("_other.example.com.",TOKEN)));
        is(Decision.NO_MATCH,good(rr(QUESTION,TOKEN.substring(0,12)),rr(QUESTION,TOKEN.substring(12))));
        is(Decision.NO_MATCH,good(rr("_adops-verify.www.example.com.",TOKEN)));
        is(Decision.NO_MATCH,good(rr("_adops-verify.Example.com.",TOKEN)));
        is(Decision.NO_MATCH,good(rr(QUESTION,"\""+TOKEN+"\"")));
        is(Decision.NO_MATCH,good(rr(QUESTION,TOKEN+" ")));
        is(Decision.NO_MATCH,good(rr(QUESTION,TOKEN.toUpperCase(java.util.Locale.ROOT))));
        is(Decision.NO_MATCH,good(rr(QUESTION,"prefix"+TOKEN)));
        is(Decision.NO_MATCH,good());
    }
    @Test void duplicateMatchingRecordsAreAmbiguousEvenWithOtherNonmatches(){
        is(Decision.AMBIGUOUS,good(rr(QUESTION,TOKEN),rr(QUESTION,TOKEN.substring(0,20),TOKEN.substring(20)),rr(QUESTION,"other")));
    }
    @Test void incompleteTruncatedAliasAndDnsRcodesNeverMatch(){
        var records=List.of(rr(QUESTION,TOKEN));
        is(Decision.INCOMPLETE,receipt(Source.FIXTURE_ONLY,NOW,0,false,false,false,records));
        is(Decision.INCOMPLETE,receipt(Source.FIXTURE_ONLY,NOW,0,true,true,false,records));
        is(Decision.INCOMPLETE,receipt(Source.FIXTURE_ONLY,NOW,0,true,false,true,records));
        is(Decision.INCOMPLETE,receipt(Source.FIXTURE_ONLY,NOW,3,false,false,false,List.of()));
        is(Decision.NXDOMAIN,receipt(Source.FIXTURE_ONLY,NOW,3,true,false,false,List.of()));
        for(int rcode:List.of(1,2,4,5,16))is(Decision.TRANSIENT,receipt(Source.FIXTURE_ONLY,NOW,rcode,true,false,false,records));
        is(Decision.INVALID_RECEIPT,receipt(Source.FIXTURE_ONLY,NOW,-1,true,false,false,records));
        is(Decision.INVALID_RECEIPT,receipt(Source.FIXTURE_ONLY,NOW,4096,true,false,false,records));
    }
    @Test void observationFreshnessClaimTimeAndRevocation(){
        var match=List.of(rr(QUESTION,TOKEN));
        is(Decision.MATCHED_FIXTURE,receipt(Source.FIXTURE_ONLY,NOW.minusSeconds(300),0,true,false,false,match));
        is(Decision.STALE,receipt(Source.FIXTURE_ONLY,NOW.minusSeconds(301),0,true,false,false,match));
        is(Decision.STALE,receipt(Source.FIXTURE_ONLY,CREATED.minusNanos(1),0,true,false,false,match));
        is(Decision.STALE,receipt(Source.FIXTURE_ONLY,NOW.plusNanos(1),0,true,false,false,match));
        assertEquals(Decision.STALE,evaluate(claim(false),good(rr(QUESTION,TOKEN)),EXPIRES));
        assertEquals(Decision.REVOKED,evaluate(claim(true),good(rr(QUESTION,TOKEN)),NOW));
        var malformed=new ClaimSnapshot(WS,PROJECT,CLAIM,ATTEMPT,HOST,hash(TOKEN),EXPIRES,CREATED,false);
        assertEquals(Decision.INVALID_RECEIPT,evaluate(malformed,good(rr(QUESTION,TOKEN)),NOW));
    }
    @Test void exactWorkspaceProjectClaimAttemptAndQuestionBinding(){
        String d="b".repeat(64);
        for(TxtReceipt invalid:List.of(
            envelope(id(11),PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,id(12),CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,PROJECT,id(13),ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,id(14),QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.www.example.com.",Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.Example.com.",Source.FIXTURE_ONLY,"r","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,"_adops-verify.example.com",Source.FIXTURE_ONLY,"r","v","t",d,128))){
            is(Decision.INVALID_RECEIPT,invalid);assertFalse(matchesQuestion(invalid,question(claim(false))));
        }
        assertTrue(matchesQuestion(good(rr(QUESTION,TOKEN)),question(claim(false))));
    }
    @Test void invalidReceiptMetadataAndClaimDigestFailClosed(){
        String d="b".repeat(64);
        for(TxtReceipt invalid:List.of(
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,null,"r","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"resolver\nunsafe","v","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","","t",d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t".repeat(129),d,128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t","bad",128),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,-1),
            envelope(WS,PROJECT,CLAIM,ATTEMPT,QUESTION,Source.FIXTURE_ONLY,"r","v","t",d,MAX_RESPONSE_BYTES+1L))){
            is(Decision.INVALID_RECEIPT,invalid);
        }
        assertEquals(Decision.INVALID_RECEIPT,evaluate(new ClaimSnapshot(WS,PROJECT,CLAIM,ATTEMPT,HOST,"bad",CREATED,EXPIRES,false),
            good(rr(QUESTION,TOKEN)),NOW));
        assertEquals(Decision.INVALID_RECEIPT,evaluate(claim(false),null,NOW));
    }
    @Test void rawChunkCopiesAndCapsBeforeUse(){
        byte[] raw=ascii(TOKEN);var mutable=new ArrayList<byte[]>();mutable.add(raw);
        var record=new TxtRecord(QUESTION,mutable);raw[0]='Z';mutable.clear();
        record.chunks().getFirst()[0]='Z';
        var all=new ArrayList<TxtRecord>();all.add(record);var receipt=receipt(Source.FIXTURE_ONLY,NOW,0,true,false,false,all);
        all.clear();assertThrows(UnsupportedOperationException.class,()->receipt.records().clear());
        is(Decision.MATCHED_FIXTURE,receipt);
        assertThrows(IllegalArgumentException.class,()->new TxtRecord(QUESTION,List.of(new byte[256])));
        assertThrows(IllegalArgumentException.class,()->new TxtRecord(QUESTION,java.util.Collections.nCopies(65,new byte[1])));
        assertThrows(IllegalArgumentException.class,()->new TxtRecord(QUESTION,List.of()));
        assertThrows(IllegalArgumentException.class,()->new TxtRecord("relative",List.of(ascii(TOKEN))));
        assertThrows(IllegalArgumentException.class,()->receipt(Source.FIXTURE_ONLY,NOW,0,true,false,false,
            java.util.Collections.nCopies(65,record)));
        var huge=new TxtRecord(QUESTION,java.util.Collections.nCopies(64,new byte[255]));
        assertThrows(IllegalArgumentException.class,()->receipt(Source.FIXTURE_ONLY,NOW,0,true,false,false,
            java.util.Collections.nCopies(5,huge)));
    }
    @Test void hypotheticalControlledSemanticsStillNeverProductionEligible(){
        var observed=receipt(Source.CONTROLLED_DNS_TXT,NOW,0,true,false,false,List.of(rr(QUESTION,TOKEN)));
        is(Decision.MATCHED_CONTROLLED,observed);
        for(Decision decision:Decision.values())assertFalse(decision.productionEligible());
        assertTrue(matchesIdentity(observed,new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"fixture-resolver","revision-1")));
        assertFalse(matchesIdentity(observed,new ResolverIdentity(Source.FIXTURE_ONLY,"fixture-resolver","revision-1")));
        assertFalse(matchesIdentity(observed,new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"different","revision-1")));
        assertFalse(matchesIdentity(observed,new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"fixture-resolver","revision-2")));
    }
    @Test void fixtureSeamReceivesExactQuestionAndBoundsOnly(){
        var seen=new ArrayList<TxtQuestion>();
        TrustedDnsTxtResolver resolver=new TrustedDnsTxtResolver(){
            public Source source(){return Source.FIXTURE_ONLY;}
            public String resolverId(){return "fixture-resolver";}
            public String resolverRevision(){return "revision-1";}
            public TxtReceipt resolve(TxtQuestion question,int timeoutMs,int maxBytes){
                seen.add(question);assertEquals(30000,timeoutMs);assertEquals(65536,maxBytes);
                return good(rr(question.absoluteQuestion(),TOKEN));
            }
        };
        var q=question(claim(false));var receipt=resolver.resolve(q,MAX_TIMEOUT_MS,MAX_RESPONSE_BYTES);
        assertEquals(List.of(q),seen);assertTrue(matchesIdentity(receipt,resolver.identity()));assertTrue(matchesQuestion(receipt,q));
        is(Decision.MATCHED_FIXTURE,receipt);assertFalse(evaluate(claim(false),receipt,NOW).productionEligible());
    }
}
