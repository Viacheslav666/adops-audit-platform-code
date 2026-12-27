package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParser;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParserTest;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.ElmoAuditManifestStoredEvaluator.*;

class ElmoAuditManifestStoredEvaluatorTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID W=ElmoAuditManifestReportParserTest.WORKSPACE,P=ElmoAuditManifestReportParserTest.PROJECT,C=ElmoAuditManifestReportParserTest.CONFIG,I=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant ANCHOR=Instant.parse("2026-01-02T11:00:00Z"),PARSED=ElmoAuditManifestReportParserTest.PARSED,PREVIEW=PARSED.plusSeconds(1),IMPORTED=PREVIEW.plusSeconds(1),FRESH=ANCHOR.plusSeconds(30*86400L);
    private static final String ORIGIN="https://example.com";
    private static final List<String> BASE=List.of("ACTUAL_AUDIT_EXECUTION","CROSS_TOOL_CONCORDANCE","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_AUDIT_COVERAGE");
    private static Context context(Instant planAt,int maxAge){return new Context(W,P,C,ElmoAuditManifestReportParser.CATALOG,I,planAt,maxAge,ORIGIN);}
    private static String stamp(Instant at){return ElmoAuditManifestReportParser.timestamp(at);}
    private static ObjectNode envelope(ElmoAuditManifestReportParser.Receipt receipt,Context c,Instant preview,Instant imported){
        String anchor=receipt.auditedAt();
        String freshness=Instant.parse(anchor).isBefore(c.threshold())?"STALE":"FRESH";
        var snapshot=new Snapshot(SOURCE,I,C,receipt.sourceVersion(),receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),stamp(imported),anchor,AGE_BASIS,freshness,receipt.sourceTrust(),false,false,ElmoAuditManifestReportParser.summary(receipt));
        String hash=ElmoAuditManifestReportParser.previewHash(receipt,"fixture-owner",preview,preview.plusSeconds(900));
        var proof=new Proof(receipt.receiptId(),stamp(preview),stamp(preview.plusSeconds(900)),hash,stamp(imported),ElmoAuditManifestReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",receipt.receiptId(),hash));
        var node=JSON.createObjectNode();node.set("source",JSON.valueToTree(snapshot));node.set("receipt",JSON.valueToTree(receipt));node.set("proof",JSON.valueToTree(proof));return node;
    }
    private static Verified decode(ElmoAuditManifestReportParser.Receipt r,Context c){return ElmoAuditManifestStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,IMPORTED));}
    private static ElmoAuditManifestReportParser.Receipt fixture(){return ElmoAuditManifestReportParserTest.fixedReceipt();}
    private static ElmoAuditManifestReportParser.Receipt modified(ObjectNode n,Instant parsed)throws Exception{
        return ElmoAuditManifestReportParser.parse(ElmoAuditManifestReportParserTest.BINDING,ElmoAuditManifestReportParserTest.RECEIPT,parsed,JSON.writeValueAsBytes(n));
    }
    private static ObjectNode masked()throws Exception{return (ObjectNode)JSON.readTree(ElmoAuditManifestReportParserTest.fixtureBytes());}
    @Test void sealedPinnedFixtureRelativePositiveExact39OriginalStatusesAndNoPass(){
        var v=decode(fixture(),context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),o.reasonCodes());assertEquals(BASE,o.missingSources());
        assertEquals(java.util.stream.IntStream.rangeClosed(1,39).mapToObj(i->new Ref(KIND,i)).toList(),o.evidence());
        assertEquals(39,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertTrue(v.rows().stream().anyMatch(r->r.reportedStatus().equals("info")));assertTrue(v.rows().stream().anyMatch(r->r.reportedStatus().equals("not_checked")));
        for(int i=1;i<=39;i++){assertEquals(v.receipt().checks().get(i-1),evidence(v,i));assertEquals(evidence(v,i),parseRow(JSON.valueToTree(evidence(v,i))));}
        assertThrows(IllegalArgumentException.class,()->evidence(v,0));assertThrows(IllegalArgumentException.class,()->evidence(v,40));
        assertEquals(15,JSON.valueToTree(v.snapshot()).size());assertEquals(28,v.snapshot().receiptSummary().size());
        assertFalse(v.snapshot().receiptSummary().has("checks"));assertFalse(v.snapshot().receiptSummary().has("pages"));
        assertThrows(IllegalArgumentException.class,()->evaluate("X-90000",v));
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
    @Test void everyIndividualInsufficientGroupHasZeroEvidenceEvenFresh()throws Exception{
        for(String group:List.of("reach","read","understand")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus",row.get("ordinal").asInt()%2==0?"info":"not_checked");
            var v=decode(modified(n,PARSED),context(FRESH,30));var o=evaluate(RULE,v);assertEquals("FRESH",v.snapshot().freshness());assertFalse(eligible(v));
            assertEquals("NO_DATA",o.verdict());assertEquals(List.of(NO_WITNESS),o.reasonCodes());assertTrue(o.missingSources().contains("REPORTED_EVALUATED_STATUS_EACH_GROUP"));
            assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.evidence().isEmpty());assertFalse(o.authorizesMetricPass());
            assertThrows(IllegalArgumentException.class,()->evidence(v,1));assertThrows(IllegalArgumentException.class,()->evidence(v,39));
            assertEquals(List.of(SOURCE_MISSING),evaluate(RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
    }
    @Test void exactlyOneReportedQualifyingStatusPerGroupStillAll39()throws Exception{
        var n=masked();for(var row:n.get("checks"))((ObjectNode)row).put("reportedStatus","not_checked");
        ((ObjectNode)n.get("checks").get(0)).put("reportedStatus","pass");((ObjectNode)n.get("checks").get(11)).put("reportedStatus","warn");((ObjectNode)n.get("checks").get(26)).put("reportedStatus","fail");
        ((ObjectNode)n.get("checks").get(38)).put("reportedStatus","info");
        var v=decode(modified(n,PARSED),context(FRESH,30));assertTrue(eligible(v));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals(39,o.matchedEvidenceCount());assertEquals("info",evidence(v,39).reportedStatus());assertEquals("not_checked",evidence(v,2).reportedStatus());
    }
    @Test void independentNativeAndParsedChronologyAndFutureCutoff()throws Exception{
        var earlier=modified(masked(),ANCHOR.minusSeconds(1));
        assertEquals("PARTIAL",evaluate(RULE,decode(earlier,context(FRESH,30))).verdict());
        var c=context(FRESH,30);var r=fixture();
        assertThrows(IllegalArgumentException.class,()->ElmoAuditManifestStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR.minusNanos(1000),ANCHOR.plusSeconds(3))));
        assertThrows(IllegalArgumentException.class,()->ElmoAuditManifestStoredReceiptDecoder.decode(c,envelope(r,c,PARSED.minusNanos(1000),IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->ElmoAuditManifestStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,PREVIEW.plusSeconds(900))));
    }
    @Test void forgedSnapshotReceiptProofAndTypedEvidenceFailClosed()throws Exception{
        var c=context(FRESH,30);var r=fixture();
        List<java.util.function.Consumer<ObjectNode>> attacks=List.of(
            n->((ObjectNode)n.get("source")).put("freshness","STALE"),
            n->((ObjectNode)n.get("source")).put("observationAt","2026-01-02T11:00:00.000001Z"),
            n->((ObjectNode)n.get("source")).put("populationCoverageKnown",true),
            n->((ObjectNode)n.get("source")).put("importId",r.receiptId().toString()),
            n->((ObjectNode)n.get("source")).put("normalizedSha256","a".repeat(64)),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("extra",true),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("reportedRequestUsed",1),
            n->((ObjectNode)n.get("receipt").get("checks").get(0)).put("reportedStatus","PASS"),
            n->((ObjectNode)n.get("receipt").get("checks").get(0)).put("ordinal",2),
            n->((ObjectNode)n.get("receipt").get("checks").get(0)).put("group","read"),
            n->((ObjectNode)n.get("receipt").get("checks").get(0)).put("checkId","unknown-check"),
            n->((ObjectNode)n.get("proof")).put("previewId",I.toString()),
            n->((ObjectNode)n.get("proof")).put("previewExpiresAt",stamp(PREVIEW.plusSeconds(901))),
            n->((ObjectNode)n.get("proof")).put("previewHash","bad"),n->n.put("unexpected",true));
        for(var attack:attacks){var n=envelope(r,c,PREVIEW,IMPORTED);attack.accept(n);assertThrows(IllegalArgumentException.class,()->ElmoAuditManifestStoredReceiptDecoder.decode(c,n));}
        var wrong=new Context(W,P,C,ElmoAuditManifestReportParser.CATALOG,I,FRESH,30,"https://other.example.com");
        assertThrows(IllegalArgumentException.class,()->ElmoAuditManifestStoredReceiptDecoder.decode(wrong,envelope(r,c,PREVIEW,IMPORTED)));
        var root=masked();((ObjectNode)root.get("pages").get(0)).put("pageUrlSha256","a".repeat(64));
        var forged=ElmoAuditManifestReportParser.decodeReceipt(ElmoAuditManifestReportParserTest.rehashedReceipt(root));
        assertThrows(IllegalArgumentException.class,()->decode(forged,c));assertThrows(IllegalArgumentException.class,()->decode(forged,context(FRESH.plusNanos(1000),30)));
        var v=decode(r,c);var a=(ObjectNode)JSON.valueToTree(evidence(v,1));a.put("group","read");assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("group","reach").put("ordinal",40);assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("ordinal",1).put("reportedStatus","PASS");assertThrows(IllegalArgumentException.class,()->parseRow(a));
    }

}
