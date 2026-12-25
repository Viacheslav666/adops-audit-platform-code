package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.CanonryTrafficEventsStoredEvaluator.*;

class CanonryTrafficEventsStoredEvaluatorTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID W=CanonryTrafficEventsReportParserTest.WORKSPACE,P=CanonryTrafficEventsReportParserTest.PROJECT,C=CanonryTrafficEventsReportParserTest.CONFIG,I=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant ANCHOR=Instant.parse("2026-01-02T10:00:00Z"),PARSED=CanonryTrafficEventsReportParserTest.PARSED,PREVIEW=PARSED.plusSeconds(1),IMPORTED=PREVIEW.plusSeconds(1),FRESH=ANCHOR.plusSeconds(30*86400L);
    private static final String ORIGIN=CanonryTrafficEventsReportParser.shaUtf8("https://example.com");
    private static final List<String> BASE=List.of("ACTUAL_CRAWLER_IDENTITY","COMPLETE_TRAFFIC_COVERAGE","INDEPENDENT_MANIFEST_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_TIME_WINDOW");
    private static Context context(Instant planAt,int maxAge){return new Context(W,P,C,CanonryTrafficEventsReportParser.CATALOG,I,planAt,maxAge,ORIGIN);}
    private static String stamp(Instant at){return CanonryTrafficEventsReportParser.timestamp(at);}
    private static ObjectNode envelope(CanonryTrafficEventsReportParser.Receipt receipt,Context c,Instant preview,Instant imported){
        String freshness=Instant.parse(receipt.windowStart()).isBefore(c.threshold())?"STALE":"FRESH";
        var snapshot=new Snapshot(SOURCE,I,C,receipt.sourceVersion(),receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),stamp(imported),receipt.windowStart(),AGE_BASIS,freshness,receipt.sourceTrust(),false,false,CanonryTrafficEventsReportParser.summary(receipt));
        String hash=CanonryTrafficEventsReportParser.previewHash(receipt,"fixture-owner",preview,preview.plusSeconds(900));
        var proof=new Proof(receipt.receiptId(),stamp(preview),stamp(preview.plusSeconds(900)),hash,stamp(imported),CanonryTrafficEventsReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",receipt.receiptId(),hash));
        var node=JSON.createObjectNode();node.set("source",JSON.valueToTree(snapshot));node.set("receipt",JSON.valueToTree(receipt));node.set("proof",JSON.valueToTree(proof));return node;
    }
    private static Verified decode(CanonryTrafficEventsReportParser.Receipt r,Context c){return CanonryTrafficEventsStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,IMPORTED));}
    private static CanonryTrafficEventsReportParser.Receipt fixture(){return CanonryTrafficEventsReportParserTest.fixedReceipt();}
    private static CanonryTrafficEventsReportParser.Receipt modified(ObjectNode n,Instant parsed)throws Exception{
        return CanonryTrafficEventsReportParser.parse(CanonryTrafficEventsReportParserTest.BINDING,CanonryTrafficEventsReportParserTest.RECEIPT,parsed,JSON.writeValueAsBytes(n));
    }
    private static ObjectNode masked()throws Exception{return (ObjectNode)JSON.readTree(CanonryTrafficEventsReportParserTest.fixtureBytes());}
    @Test void sealedPinnedFixtureRelativePositiveExactOriginalOrdinalsAndNoPass(){
        var v=decode(fixture(),context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),o.reasonCodes());assertEquals(BASE,o.missingSources());
        assertEquals(List.of(new Ref(KIND,2)),o.evidence());assertEquals(1,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(200,evidence(v,2).status());assertEquals(5,evidence(v,2).hits());assertEquals(2,evidence(v,2).manifestUsages().size());
        assertEquals(evidence(v,2),parseRow(JSON.valueToTree(evidence(v,2))));
        assertThrows(IllegalArgumentException.class,()->evidence(v,1));assertThrows(IllegalArgumentException.class,()->evidence(v,3));
        assertEquals(15,JSON.valueToTree(v.snapshot()).size());assertEquals(27,v.snapshot().receiptSummary().size());
        assertFalse(v.snapshot().receiptSummary().has("rows"));assertEquals(1,v.receipt().counts().omittedClaimedUnverifiedCount());assertEquals(1,v.receipt().counts().omittedIncompleteManifestCount());
        assertThrows(IllegalArgumentException.class,()->evaluate("X-90000",v));
    }
    @Test void exactBoundaryAndConservativeWindowDespiteFreshLaterRows()throws Exception{
        var r=fixture();
        assertEquals("PARTIAL",evaluate(RULE,decode(r,context(FRESH,30))).verdict());
        var stale=decode(r,context(FRESH.plusNanos(1000),90));
        var n=masked();n.put("windowStart","2026-01-02T09:00:00.000000Z");var earlier=modified(n,PARSED);
        var laterFresh=decode(earlier,context(FRESH.minusSeconds(3600).plusNanos(1000),30));
        assertTrue(Instant.parse(earlier.rows().getFirst().tsHour()).isAfter(laterFresh.context().threshold()));
        assertTrue(Instant.parse(earlier.windowEnd()).isAfter(laterFresh.context().threshold()));
        var o=evaluate(RULE,stale);assertEquals("NO_DATA",o.verdict());assertEquals(List.of(SOURCE_MISSING),o.reasonCodes());
        assertEquals(o,evaluate(RULE,laterFresh));assertEquals(List.of("ACTUAL_CRAWLER_IDENTITY","COMPLETE_TRAFFIC_COVERAGE","FRESH_COMPATIBLE_IMPORT","INDEPENDENT_MANIFEST_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_TIME_WINDOW"),o.missingSources());
        assertTrue(o.evidence().isEmpty());assertEquals(0,o.matchedEvidenceCount());
        assertThrows(IllegalArgumentException.class,()->evidence(stale,2));assertThrows(IllegalArgumentException.class,()->evidence(laterFresh,2));
        var old=decode(r,context(Instant.parse("2026-12-25T00:00:00Z"),90));assertEquals("STALE",old.snapshot().freshness());
        assertEquals(o,evaluate(RULE,old));assertEquals(o,evaluate(RULE,null));
    }
    @Test void freshEmptyWithOmittedCountsIsNotNegative()throws Exception{
        var n=masked();n.putArray("rows");var c=(ObjectNode)n.get("counts");c.put("retainedCount",0);c.put("omittedIncompleteManifestCount",2);
        var v=decode(modified(n,PARSED),context(FRESH,30));var o=evaluate(RULE,v);
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(NO_WITNESS),o.reasonCodes());
        assertEquals(List.of("ACTUAL_CRAWLER_IDENTITY","COMPLETE_TRAFFIC_COVERAGE","INDEPENDENT_MANIFEST_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_TIME_WINDOW","RETAINED_POSITIVE_CANONRY_TRAFFIC_EVENT"),o.missingSources());
        assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.evidence().isEmpty());
        assertEquals(2,v.receipt().counts().omittedIncompleteManifestCount());assertFalse(o.authorizesMetricPass());
    }
    @Test void all100DistinctOriginalOccurrencesEvenRepeatedPathHash()throws Exception{
        var n=masked();ObjectNode base=(ObjectNode)n.get("rows").get(0).deepCopy();var rows=n.putArray("rows");
        for(int i=1;i<=100;i++){var row=base.deepCopy();row.put("ordinal",i);row.put("status",99+i);rows.add(row);}
        var c=(ObjectNode)n.get("counts");c.fieldNames().forEachRemaining(k->c.put(k,0));c.put("nativeEventRowsCount",101);c.put("retainedCount",100);c.put("omittedLimitCount",1);
        var v=decode(modified(n,PARSED),context(FRESH,30));var o=evaluate(RULE,v);
        assertEquals(java.util.stream.IntStream.rangeClosed(1,100).boxed().toList(),o.evidence().stream().map(Ref::ordinal).toList());
        assertEquals(100,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertEquals(1,v.receipt().counts().omittedLimitCount());
        assertEquals(evidence(v,1).pathSha256(),evidence(v,100).pathSha256());assertThrows(IllegalArgumentException.class,()->evidence(v,101));
    }
    @Test void independentNativeAndParsedChronologyAndFutureCutoff()throws Exception{
        var earlier=modified(masked(),ANCHOR.minusSeconds(1));
        assertEquals("PARTIAL",evaluate(RULE,decode(earlier,context(FRESH,30))).verdict());
        var c=context(FRESH,30);var r=fixture();
        // Window end is later than this preview, even though its import is later.
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR,ANCHOR.plusSeconds(3))));
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,envelope(r,c,PARSED.minusNanos(1000),IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,PREVIEW.plusSeconds(900))));
        var laterWindow=masked();laterWindow.put("windowEnd","2026-01-02T12:00:00.000000Z");
        var rf=modified(laterWindow,ANCHOR.minusSeconds(1));
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,envelope(rf,c,ANCHOR.plusSeconds(3601),ANCHOR.plusSeconds(3602))));
    }
    @Test void forgedSnapshotReceiptProofAndTypedEvidenceFailClosed(){
        var c=context(FRESH,30);var r=fixture();
        List<java.util.function.Consumer<ObjectNode>> attacks=List.of(
            n->((ObjectNode)n.get("source")).put("freshness","STALE"),
            n->((ObjectNode)n.get("source")).put("observationAt","2026-01-02T10:00:00.000001Z"),
            n->((ObjectNode)n.get("source")).put("populationCoverageKnown",true),
            n->((ObjectNode)n.get("source")).put("importId",r.receiptId().toString()),
            n->((ObjectNode)n.get("source")).put("normalizedSha256","a".repeat(64)),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("extra",true),
            n->((ObjectNode)n.get("source").get("receiptSummary").get("counts")).put("retainedCount",2),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("status",0),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("ordinal",1),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("tsHour","2026-01-02T11:00:00.000000Z"),
            n->((ObjectNode)n.get("proof")).put("previewId",I.toString()),
            n->((ObjectNode)n.get("proof")).put("previewExpiresAt",stamp(PREVIEW.plusSeconds(901))),
            n->((ObjectNode)n.get("proof")).put("previewHash","bad"),
            n->n.put("unexpected",true));
        for(var attack:attacks){var n=envelope(r,c,PREVIEW,IMPORTED);attack.accept(n);assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,n));}
        var wrong=new Context(W,P,C,CanonryTrafficEventsReportParser.CATALOG,I,FRESH,30,"a".repeat(64));
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(wrong,envelope(r,c,PREVIEW,IMPORTED)));
        var v=decode(r,c);var a=(ObjectNode)JSON.valueToTree(evidence(v,2));a.put("tsHour","2026-01-02T10:00:00.000001Z");
        assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("tsHour","2026-01-02T10:00:00.000000Z");a.put("ordinal",2001);assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("ordinal",2);a.put("status",0);assertThrows(IllegalArgumentException.class,()->parseRow(a));
    }
    @Test void rehashedDuplicateOrAscendingRetainedAndManifestOverflowFailClosed()throws Exception{
        var c=context(FRESH,30);var receipt=fixture();
        var duplicate=masked();var row=(ObjectNode)duplicate.get("rows").get(0).deepCopy();row.put("ordinal",3);
        ((com.fasterxml.jackson.databind.node.ArrayNode)duplicate.get("rows")).add(row);
        var counts=(ObjectNode)duplicate.get("counts");counts.put("retainedCount",2).put("omittedIncompleteManifestCount",0);
        rejectRehashed(c,receipt,duplicate);
        var asc=duplicate.deepCopy();asc.put("windowEnd","2026-01-02T12:00:00.000000Z");
        ((ObjectNode)asc.get("rows").get(1)).put("tsHour","2026-01-02T11:00:00.000000Z");rejectRehashed(c,receipt,asc);
        var overflow=masked();var positive=(ObjectNode)overflow.get("rows").get(0);
        positive.put("hits",705032705);var usages=positive.putArray("manifestUsages");
        for(int i=1;i<=5;i++)usages.addObject().put("manifestSha256",CanonryTrafficEventsReportParser.shaUtf8("synthetic-"+i)).put("hits",1_000_000_000);
        usages.addObject().put("manifestSha256",CanonryTrafficEventsReportParser.shaUtf8("synthetic-tail")).put("hits",1);
        rejectRehashed(c,receipt,overflow);assertThrows(IllegalArgumentException.class,()->parseRow(positive));
        var validRow=(ObjectNode)JSON.valueToTree(evidence(decode(receipt,c),2));
        var duplicateUsage=(ObjectNode)validRow.get("manifestUsages").get(1);duplicateUsage.put("manifestSha256",validRow.get("manifestUsages").get(0).get("manifestSha256").asText());
        assertThrows(IllegalArgumentException.class,()->parseRow(validRow));
    }
    private static void rejectRehashed(Context c,CanonryTrafficEventsReportParser.Receipt original,ObjectNode file)throws Exception{
        // Rehash all receipt commitments and the scoped SQL proof projection; no stale-hash rejection shortcut.
        ObjectNode full=CanonryTrafficEventsReportParserTest.rehashedReceipt(file);
        var n=envelope(original,c,PREVIEW,IMPORTED);n.set("receipt",full);
        var source=(ObjectNode)n.get("source");String normalized=full.get("normalizedSha256").asText();source.put("normalizedSha256",normalized);
        var summary=full.deepCopy();summary.remove("rows");source.set("receiptSummary",summary);
        String previewHash=CanonryTrafficEventsReportParser.digest("canonry-traffic-events-preview-v1",W.toString(),P.toString(),C.toString(),CanonryTrafficEventsReportParser.CATALOG,"fixture-owner",original.receiptId().toString(),stamp(PREVIEW),stamp(PREVIEW.plusSeconds(900)),normalized);
        ((ObjectNode)n.get("proof")).put("previewHash",previewHash).put("requestSha256",CanonryTrafficEventsReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",original.receiptId(),previewHash));
        assertThrows(IllegalArgumentException.class,()->CanonryTrafficEventsStoredReceiptDecoder.decode(c,n));
    }

}
