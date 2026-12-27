package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParserTest;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.CanonryAgentJourneyStoredEvaluator.*;

class CanonryAgentJourneyStoredEvaluatorTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID W=CanonryAgentJourneyReportParserTest.WORKSPACE,P=CanonryAgentJourneyReportParserTest.PROJECT,C=CanonryAgentJourneyReportParserTest.CONFIG,I=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant ANCHOR=Instant.parse("2026-01-02T10:00:00Z"),PARSED=CanonryAgentJourneyReportParserTest.PARSED,PREVIEW=PARSED.plusSeconds(1),IMPORTED=PREVIEW.plusSeconds(1),FRESH=ANCHOR.plusSeconds(30*86400L);
    private static final String ORIGIN="https://example.com";
    private static final List<String> BASE=List.of("ACTUAL_AGENT_AUTHENTICATION","ACTUAL_HTTP_RESPONSE_VERIFICATION","ACTUAL_TASK_SESSION_CONTINUITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_SEQUENCE_COVERAGE");
    private static Context context(Instant planAt,int maxAge){return new Context(W,P,C,CanonryAgentJourneyReportParser.CATALOG,I,planAt,maxAge,ORIGIN);}
    private static String stamp(Instant at){return CanonryAgentJourneyReportParser.timestamp(at);}
    private static ObjectNode envelope(CanonryAgentJourneyReportParser.Receipt receipt,Context c,Instant preview,Instant imported){
        String anchor=receipt.windowStart();
        String freshness=Instant.parse(anchor).isBefore(c.threshold())?"STALE":"FRESH";
        var snapshot=new Snapshot(SOURCE,I,C,receipt.sourceVersion(),receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),stamp(imported),anchor,AGE_BASIS,freshness,receipt.sourceTrust(),false,false,CanonryAgentJourneyReportParser.summary(receipt));
        String hash=CanonryAgentJourneyReportParser.previewHash(receipt,"fixture-owner",preview,preview.plusSeconds(900));
        var proof=new Proof(receipt.receiptId(),stamp(preview),stamp(preview.plusSeconds(900)),hash,stamp(imported),CanonryAgentJourneyReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",receipt.receiptId(),hash));
        var node=JSON.createObjectNode();node.set("source",JSON.valueToTree(snapshot));node.set("receipt",JSON.valueToTree(receipt));node.set("proof",JSON.valueToTree(proof));return node;
    }
    private static Verified decode(CanonryAgentJourneyReportParser.Receipt r,Context c){return CanonryAgentJourneyStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,IMPORTED));}
    private static CanonryAgentJourneyReportParser.Receipt fixture(){return CanonryAgentJourneyReportParserTest.fixedReceipt();}
    private static CanonryAgentJourneyReportParser.Receipt modified(ObjectNode n,Instant parsed)throws Exception{
        return CanonryAgentJourneyReportParser.parse(CanonryAgentJourneyReportParserTest.BINDING,CanonryAgentJourneyReportParserTest.RECEIPT,parsed,JSON.writeValueAsBytes(n));
    }
    private static ObjectNode masked()throws Exception{return (ObjectNode)JSON.readTree(CanonryAgentJourneyReportParserTest.fixtureBytes());}
    @Test void sealedPinnedFixtureRelativePositiveExactOriginalRowsAndFirstError(){
        var v=decode(fixture(),context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),o.reasonCodes());assertEquals(BASE,o.missingSources());
        assertEquals(java.util.stream.IntStream.rangeClosed(1,4).mapToObj(i->new Ref(KIND,i)).toList(),o.evidence());
        assertEquals(4,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(2,firstErrorOrdinal(v));assertEquals(404,evidence(v,2).reportedStatus());assertEquals(500,evidence(v,4).reportedStatus());
        assertEquals(evidence(v,1).pathSha256(),evidence(v,3).pathSha256());
        for(int i=1;i<=4;i++){assertEquals(v.receipt().rows().get(i-1),evidence(v,i));assertEquals(evidence(v,i),parseRow(JSON.valueToTree(evidence(v,i))));}
        assertThrows(IllegalArgumentException.class,()->evidence(v,0));assertThrows(IllegalArgumentException.class,()->evidence(v,5));
        assertEquals(15,JSON.valueToTree(v.snapshot()).size());assertEquals(34,v.snapshot().receiptSummary().size());
        assertFalse(v.snapshot().receiptSummary().has("rows"));assertEquals("CanonryAgentJourneyStoredContext[redacted]",v.context().toString());assertThrows(IllegalArgumentException.class,()->evaluate("X-90000",v));
    }
    @Test void exactBoundaryAndStaleOrAbsent(){
        var r=fixture();
        assertEquals("PARTIAL",evaluate(RULE,decode(r,context(FRESH,30))).verdict());
        var stale=decode(r,context(FRESH.plusNanos(1000),30));var o=evaluate(RULE,stale);
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(SOURCE_MISSING),o.reasonCodes());assertTrue(o.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));
        assertTrue(o.evidence().isEmpty());assertEquals(0,o.matchedEvidenceCount());assertThrows(IllegalArgumentException.class,()->evidence(stale,1));
        var old=decode(r,context(Instant.parse("2026-12-25T00:00:00Z"),90));assertEquals("STALE",old.snapshot().freshness());
        assertEquals(o,evaluate(RULE,old));assertEquals(o,evaluate(RULE,null));
        Instant shortCutoff=ANCHOR.plusSeconds(5*86400L);
        assertEquals("PARTIAL",evaluate(RULE,decode(r,context(shortCutoff,5))).verdict());
        assertEquals("NO_DATA",evaluate(RULE,decode(r,context(shortCutoff.plusNanos(1000),5))).verdict());
    }
    private static CanonryAgentJourneyReportParser.Receipt variant(String name)throws Exception{
        try(var in=CanonryAgentJourneyStoredEvaluatorTest.class.getResourceAsStream("/canonry-v7.200.0/synthetic-agent-journey-"+name+".masked.json")){
            assertNotNull(in);return CanonryAgentJourneyReportParser.parse(CanonryAgentJourneyReportParserTest.BINDING,CanonryAgentJourneyReportParserTest.RECEIPT,PARSED,in.readAllBytes());
        }
    }
    private static void noWitness(Verified v,String reason,String missing){
        var o=evaluate(RULE,v);assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertTrue(o.missingSources().contains(missing));
        assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.evidence().isEmpty());assertFalse(o.authorizesMetricPass());
        assertThrows(IllegalArgumentException.class,()->evidence(v,1));assertThrows(IllegalArgumentException.class,()->firstErrorOrdinal(v));
    }
    @Test void ordinaryMixedAndIndividualDisqualifiers()throws Exception{
        var c=context(FRESH,30);
        noWitness(decode(variant("ordinary"),c),NO_ERROR,"RETAINED_REPORTED_HTTP_ERROR");
        noWitness(decode(variant("mixed"),c),NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
        for(String name:List.of("ordinary","mixed"))assertEquals(List.of(SOURCE_MISSING),evaluate(RULE,decode(variant(name),context(FRESH.plusNanos(1000),30))).reasonCodes());
        var n=masked();((ObjectNode)n.get("rows").get(1)).putNull("verificationManifestSha256");
        noWitness(decode(modified(n,PARSED),c),NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
        n=masked();((ObjectNode)n.get("rows").get(0)).putArray("reportedTrustReasons").add("scanner-path").add("ip-in-published-list").add("documented-user-agent");
        noWitness(decode(modified(n,PARSED),c),NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
        n=masked();((ObjectNode)n.get("rows").get(0)).put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","likely_real").putArray("reportedTrustReasons").add("no-ip").add("documented-user-agent");
        noWitness(decode(modified(n,PARSED),c),NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
    }
    @Test void countAndHttpErrorBounds()throws Exception{
        var c=context(FRESH,30);var n=masked();var rows=(com.fasterxml.jackson.databind.node.ArrayNode)n.get("rows");
        rows.remove(3);rows.remove(2);rows.remove(1);n.put("reportedEventCount",1).put("reportedErrorCount",1).put("reportedEndedAt",rows.get(0).get("observedAt").asText());((ObjectNode)rows.get(0)).put("reportedStatus",400);
        noWitness(decode(modified(n,PARSED),c),NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
        n=masked();((ObjectNode)n.get("rows").get(1)).put("reportedStatus",400);((ObjectNode)n.get("rows").get(3)).put("reportedStatus",599);
        var v=decode(modified(n,PARSED),c);assertEquals(2,firstErrorOrdinal(v));assertEquals(400,evidence(v,2).reportedStatus());assertEquals(599,evidence(v,4).reportedStatus());
        ((ObjectNode)n.get("rows").get(1)).put("reportedStatus",399);n.put("reportedErrorCount",1);assertEquals(4,firstErrorOrdinal(decode(modified(n,PARSED),c)));
        ((ObjectNode)n.get("rows").get(3)).put("reportedStatus",600);var bad=n;assertThrows(RuntimeException.class,()->modified(bad,PARSED));
    }
    @Test void all100OrderedRowsAndConservativeWindowStartNotFirstEvent()throws Exception{
        var n=masked();var template=((ObjectNode)n.get("rows").get(0)).deepCopy();var rows=n.putArray("rows");
        Instant first=ANCHOR.plusSeconds(60);n.put("reportedStartedAt",stamp(first)).put("reportedEndedAt",stamp(first.plusSeconds(99))).put("reportedEventCount",100).put("reportedErrorCount",2);
        for(int ordinal=1;ordinal<=100;ordinal++){
            var row=template.deepCopy();row.put("ordinal",ordinal).put("observedAt",stamp(first.plusSeconds(ordinal-1))).put("reportedStatus",ordinal==37?400:ordinal==100?599:200);rows.add(row);
        }
        var receipt=modified(n,PARSED);var v=decode(receipt,context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals(100,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertEquals(37,firstErrorOrdinal(v));
        assertEquals(java.util.stream.IntStream.rangeClosed(1,100).mapToObj(i->new Ref(KIND,i)).toList(),o.evidence());
        assertEquals(599,evidence(v,100).reportedStatus());
        var stale=decode(receipt,context(FRESH.plusNanos(1000),30));assertEquals(List.of(SOURCE_MISSING),evaluate(RULE,stale).reasonCodes());
        assertThrows(IllegalArgumentException.class,()->evidence(stale,37));
    }
    @Test void independentNativeAndParsedChronologyAndFutureCutoff()throws Exception{
        var earlier=modified(masked(),ANCHOR.minusSeconds(1));
        assertEquals("PARTIAL",evaluate(RULE,decode(earlier,context(FRESH,30))).verdict());
        var c=context(FRESH,30);var r=fixture();
        assertThrows(IllegalArgumentException.class,()->CanonryAgentJourneyStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR.minusNanos(1000),ANCHOR.plusSeconds(3))));
        assertThrows(IllegalArgumentException.class,()->CanonryAgentJourneyStoredReceiptDecoder.decode(c,envelope(r,c,PARSED.minusNanos(1000),IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->CanonryAgentJourneyStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,PREVIEW.plusSeconds(900))));
    }
    @Test void forgedSnapshotReceiptProofAndTypedEvidenceFailClosed()throws Exception{
        var c=context(FRESH,30);var r=fixture();
        List<java.util.function.Consumer<ObjectNode>> attacks=List.of(
            n->((ObjectNode)n.get("source")).put("freshness","STALE"),
            n->((ObjectNode)n.get("source")).put("observationAt","2026-01-02T10:00:00.000001Z"),
            n->((ObjectNode)n.get("source")).put("populationCoverageKnown",true),
            n->((ObjectNode)n.get("source")).put("importId",r.receiptId().toString()),
            n->((ObjectNode)n.get("source")).put("normalizedSha256","a".repeat(64)),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("extra",true),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("reportedErrorCount",1),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedStatus",600),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("ordinal",2),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedMethod","POST"),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedTrust","unknown"),
            n->((ObjectNode)n.get("proof")).put("previewId",I.toString()),
            n->((ObjectNode)n.get("proof")).put("previewExpiresAt",stamp(PREVIEW.plusSeconds(901))),
            n->((ObjectNode)n.get("proof")).put("previewHash","bad"),n->n.put("unexpected",true));
        for(var attack:attacks){var n=envelope(r,c,PREVIEW,IMPORTED);attack.accept(n);assertThrows(IllegalArgumentException.class,()->CanonryAgentJourneyStoredReceiptDecoder.decode(c,n));}
        var wrong=new Context(W,P,C,CanonryAgentJourneyReportParser.CATALOG,I,FRESH,30,"https://other.example.com");
        assertThrows(IllegalArgumentException.class,()->CanonryAgentJourneyStoredReceiptDecoder.decode(wrong,envelope(r,c,PREVIEW,IMPORTED)));
        var v=decode(r,c);var a=(ObjectNode)JSON.valueToTree(evidence(v,1));a.put("reportedMethod","POST");assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("reportedMethod","GET").put("ordinal",101);assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("ordinal",1).putNull("verificationManifestSha256");assertThrows(IllegalArgumentException.class,()->parseRow(a));
    }
}
