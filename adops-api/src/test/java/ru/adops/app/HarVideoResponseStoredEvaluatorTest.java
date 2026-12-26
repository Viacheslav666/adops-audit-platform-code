package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.har.HarVideoResponseReportParser;
import ru.adops.app.connector.har.HarVideoResponseReportParserTest;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.HarVideoResponseStoredEvaluator.*;

class HarVideoResponseStoredEvaluatorTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID W=HarVideoResponseReportParserTest.WORKSPACE,P=HarVideoResponseReportParserTest.PROJECT,C=HarVideoResponseReportParserTest.CONFIG,I=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant ANCHOR=Instant.parse("2026-01-01T00:00:00Z"),PARSED=HarVideoResponseReportParserTest.PARSED,PREVIEW=PARSED.plusSeconds(1),IMPORTED=PREVIEW.plusSeconds(1),FRESH=ANCHOR.plusSeconds(30*86400L);
    private static final String ORIGIN=HarVideoResponseReportParser.shaUtf8("https://example.com");
    private static final List<String> BASE=List.of("ACTUAL_BOT_ACCESS","ACTUAL_DOM_LINKS","ACTUAL_VIDEO_PLAYBACK","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_ASSET_COVERAGE","VERIFIED_WIRE_HTTP_AND_MIME");
    private static Context context(Instant planAt,int maxAge){return new Context(W,P,C,HarVideoResponseReportParser.CATALOG,I,planAt,maxAge,ORIGIN);}
    private static String stamp(Instant at){return HarVideoResponseReportParser.timestamp(at);}
    private static ObjectNode envelope(HarVideoResponseReportParser.Receipt receipt,Context c,Instant preview,Instant imported){
        Instant doc=Instant.parse(receipt.documentStartedAt()),page=Instant.parse(receipt.pageStartedAt());String anchor=stamp(doc.isBefore(page)?doc:page);
        String freshness=Instant.parse(anchor).isBefore(c.threshold())?"STALE":"FRESH";
        var snapshot=new Snapshot(SOURCE,I,C,receipt.sourceVersion(),receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),stamp(imported),anchor,AGE_BASIS,freshness,receipt.sourceTrust(),false,false,HarVideoResponseReportParser.summary(receipt));
        String hash=HarVideoResponseReportParser.previewHash(receipt,"fixture-owner",preview,preview.plusSeconds(900));
        var proof=new Proof(receipt.receiptId(),stamp(preview),stamp(preview.plusSeconds(900)),hash,stamp(imported),HarVideoResponseReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",receipt.receiptId(),hash));
        var node=JSON.createObjectNode();node.set("source",JSON.valueToTree(snapshot));node.set("receipt",JSON.valueToTree(receipt));node.set("proof",JSON.valueToTree(proof));return node;
    }
    private static Verified decode(HarVideoResponseReportParser.Receipt r,Context c){return HarVideoResponseStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,IMPORTED));}
    private static HarVideoResponseReportParser.Receipt fixture(){return HarVideoResponseReportParserTest.fixedReceipt();}
    private static HarVideoResponseReportParser.Receipt modified(ObjectNode n,Instant parsed)throws Exception{
        return HarVideoResponseReportParser.parse(HarVideoResponseReportParserTest.BINDING,HarVideoResponseReportParserTest.RECEIPT,parsed,JSON.writeValueAsBytes(n));
    }
    private static ObjectNode masked()throws Exception{return (ObjectNode)JSON.readTree(HarVideoResponseReportParserTest.fixtureBytes());}
    @Test void sealedPinnedFixtureRelativePositiveExactOriginalOrdinalsAndNoPass(){
        var v=decode(fixture(),context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),o.reasonCodes());assertEquals(BASE,o.missingSources());
        assertEquals(List.of(new Ref(KIND,3),new Ref(KIND,4),new Ref(KIND,5),new Ref(KIND,6)),o.evidence());assertEquals(4,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(404,evidence(v,3).reportedStatus());assertEquals(410,evidence(v,4).reportedStatus());
        assertEquals(evidence(v,3),parseRow(JSON.valueToTree(evidence(v,3))));
        assertThrows(IllegalArgumentException.class,()->evidence(v,1));assertThrows(IllegalArgumentException.class,()->evidence(v,2));
        assertEquals(15,JSON.valueToTree(v.snapshot()).size());assertEquals(31,v.snapshot().receiptSummary().size());
        assertFalse(v.snapshot().receiptSummary().has("rows"));assertEquals(7,v.receipt().counts().omittedUnknownCount());
        assertThrows(IllegalArgumentException.class,()->evaluate("X-90000",v));
    }
    @Test void exactBoundaryAndConservativeAnchorDespiteFreshLaterRows(){
        var r=fixture();
        assertEquals("PARTIAL",evaluate(RULE,decode(r,context(FRESH,30))).verdict());
        var stale=decode(r,context(FRESH.plusNanos(1000),30));
        assertTrue(Instant.parse(r.rows().get(0).startedAt()).isAfter(stale.context().threshold()));
        var o=evaluate(RULE,stale);assertEquals("NO_DATA",o.verdict());assertEquals(List.of(SOURCE_MISSING),o.reasonCodes());
        assertTrue(o.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));assertTrue(o.evidence().isEmpty());assertEquals(0,o.matchedEvidenceCount());
        assertThrows(IllegalArgumentException.class,()->evidence(stale,3));
        var old=decode(r,context(Instant.parse("2026-12-25T00:00:00Z"),90));assertEquals("STALE",old.snapshot().freshness());
        assertEquals(o,evaluate(RULE,old));assertEquals(o,evaluate(RULE,null));
    }
    @Test void earlierPageAnchorAndShorterAge()throws Exception{
        var n=masked();n.put("pageStartedAt","2025-12-31T23:59:59.999000Z");var r=modified(n,PARSED);
        var cutoff=Instant.parse(r.pageStartedAt()).plusSeconds(5*86400L);
        var fresh=decode(r,context(cutoff,5));assertEquals(r.pageStartedAt(),fresh.snapshot().observationAt());assertEquals("PARTIAL",evaluate(RULE,fresh).verdict());
        assertEquals("NO_DATA",evaluate(RULE,decode(r,context(cutoff.plusNanos(1000),5))).verdict());
    }
    @Test void freshEmptyWithOmittedCountsIsNotNegative()throws Exception{
        var n=(ObjectNode)JSON.readTree(getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-video-ordinary-writer-output.masked.json"));
        var r=modified(n,PARSED);var v=decode(r,context(FRESH,30));var o=evaluate(RULE,v);
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(NO_WITNESS),o.reasonCodes());
        assertTrue(o.missingSources().contains("RETAINED_REPORTED_VIDEO_RESPONSE"));assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.evidence().isEmpty());
        assertEquals(1,v.receipt().counts().omittedNoneligibleCount());assertFalse(o.authorizesMetricPass());
    }
    @Test void all100OriginalOccurrencesEvenRepeatedHashAndTrailingAnchor()throws Exception{
        var n=masked();ObjectNode base=(ObjectNode)n.get("rows").get(0).deepCopy();var rows=n.putArray("rows");
        for(int i=1;i<=100;i++){var row=base.deepCopy();row.put("ordinal",i);rows.add(row);}
        n.put("documentOrdinal",102);var c=(ObjectNode)n.get("counts");c.put("nativeEntriesCount",102);c.put("retainedCount",100);c.put("omittedUnknownCount",0);c.put("omittedUnsupportedCount",0);c.put("omittedNoneligibleCount",0);c.put("omittedUnselectedCount",0);c.put("omittedLimitCount",1);
        var v=decode(modified(n,PARSED),context(FRESH,30));var o=evaluate(RULE,v);
        assertEquals(java.util.stream.IntStream.rangeClosed(1,100).boxed().toList(),o.evidence().stream().map(Ref::ordinal).toList());
        assertEquals(100,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertEquals(1,v.receipt().counts().omittedLimitCount());
        assertEquals(evidence(v,1).resourceUrlSha256(),evidence(v,100).resourceUrlSha256());assertThrows(IllegalArgumentException.class,()->evidence(v,102));
    }
    @Test void independentNativeAndParsedChronologyAndFutureCutoff()throws Exception{
        var earlier=modified(masked(),ANCHOR.minusSeconds(1));
        assertEquals("PARTIAL",evaluate(RULE,decode(earlier,context(FRESH,30))).verdict());
        var c=context(FRESH,30);var r=fixture();
        // Page and row are later than this preview, even though its import is later.
        assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR,ANCHOR.plusSeconds(3))));
        assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(c,envelope(r,c,PARSED.minusNanos(1000),IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,PREVIEW.plusSeconds(900))));
        var rowFuture=masked();((ObjectNode)rowFuture.get("rows").get(3)).put("startedAt","2026-01-01T01:00:00.000000Z");
        var rf=modified(rowFuture,ANCHOR.minusSeconds(1));
        assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(c,envelope(rf,c,ANCHOR.plusSeconds(2),ANCHOR.plusSeconds(3))));
    }
    @Test void forgedSnapshotReceiptProofAndTypedEvidenceFailClosed(){
        var c=context(FRESH,30);var r=fixture();
        List<java.util.function.Consumer<ObjectNode>> attacks=List.of(
            n->((ObjectNode)n.get("source")).put("freshness","STALE"),
            n->((ObjectNode)n.get("source")).put("observationAt","2026-01-01T00:00:00.000001Z"),
            n->((ObjectNode)n.get("source")).put("populationCoverageKnown",true),
            n->((ObjectNode)n.get("source")).put("importId",r.receiptId().toString()),
            n->((ObjectNode)n.get("source")).put("normalizedSha256","a".repeat(64)),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("extra",true),
            n->((ObjectNode)n.get("source").get("receiptSummary").get("counts")).put("retainedCount",1),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedStatus",403),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("ordinal",1),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("startedAt","2026-01-01T01:00:00.001000Z"),
            n->((ObjectNode)n.get("proof")).put("previewId",I.toString()),
            n->((ObjectNode)n.get("proof")).put("previewExpiresAt",stamp(PREVIEW.plusSeconds(901))),
            n->((ObjectNode)n.get("proof")).put("previewHash","bad"),
            n->n.put("unexpected",true));
        for(var attack:attacks){var n=envelope(r,c,PREVIEW,IMPORTED);attack.accept(n);assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(c,n));}
        var wrong=new Context(W,P,C,HarVideoResponseReportParser.CATALOG,I,FRESH,30,"a".repeat(64));
        assertThrows(IllegalArgumentException.class,()->HarVideoResponseStoredReceiptDecoder.decode(wrong,envelope(r,c,PREVIEW,IMPORTED)));
        var v=decode(r,c);var a=(ObjectNode)JSON.valueToTree(evidence(v,3));a.put("startedAt","2026-01-01T00:00:00.010001Z");
        assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("startedAt","2026-01-01T00:00:00.010000Z");a.put("ordinal",2001);assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("ordinal",3);a.put("reportedStatus",405);assertThrows(IllegalArgumentException.class,()->parseRow(a));
    }
}
