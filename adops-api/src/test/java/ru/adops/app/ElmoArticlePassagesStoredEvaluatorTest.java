package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParserTest;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.ElmoArticlePassagesStoredEvaluator.*;

class ElmoArticlePassagesStoredEvaluatorTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID W=ElmoArticlePassagesReportParserTest.WORKSPACE,P=ElmoArticlePassagesReportParserTest.PROJECT,C=ElmoArticlePassagesReportParserTest.CONFIG,I=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant ANCHOR=Instant.parse("2026-01-02T11:00:00Z"),PARSED=ElmoArticlePassagesReportParserTest.PARSED,PREVIEW=PARSED.plusSeconds(1),IMPORTED=PREVIEW.plusSeconds(1),FRESH=ANCHOR.plusSeconds(30*86400L);
    private static final String ORIGIN="https://example.com";
    private static final List<String> BASE=List.of("ACTUAL_ANSWER_CONTENT","EDITORIAL_ACCEPTANCE","EXPECTED_QUESTION_INTENT","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_EDITORIAL_COVERAGE","REQUIRED_FACTS_AND_CONDITIONS");
    private static Context context(Instant planAt,int maxAge){return new Context(W,P,C,ElmoArticlePassagesReportParser.CATALOG,I,planAt,maxAge,ORIGIN);}
    private static String stamp(Instant at){return ElmoArticlePassagesReportParser.timestamp(at);}
    private static ObjectNode envelope(ElmoArticlePassagesReportParser.Receipt receipt,Context c,Instant preview,Instant imported){
        String freshness=Instant.parse(receipt.auditedAt()).isBefore(c.threshold())?"STALE":"FRESH";
        var snapshot=new Snapshot(SOURCE,I,C,receipt.sourceVersion(),receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),stamp(imported),receipt.auditedAt(),AGE_BASIS,freshness,receipt.sourceTrust(),false,false,ElmoArticlePassagesReportParser.summary(receipt));
        String hash=ElmoArticlePassagesReportParser.previewHash(receipt,"fixture-owner",preview,preview.plusSeconds(900));
        var proof=new Proof(receipt.receiptId(),stamp(preview),stamp(preview.plusSeconds(900)),hash,stamp(imported),ElmoArticlePassagesReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",receipt.receiptId(),hash));
        var node=JSON.createObjectNode();node.set("source",JSON.valueToTree(snapshot));node.set("receipt",JSON.valueToTree(receipt));node.set("proof",JSON.valueToTree(proof));return node;
    }
    private static Verified decode(ElmoArticlePassagesReportParser.Receipt r,Context c){return ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,IMPORTED));}
    private static ElmoArticlePassagesReportParser.Receipt fixture(){return ElmoArticlePassagesReportParserTest.fixedReceipt();}
    private static ElmoArticlePassagesReportParser.Receipt modified(ObjectNode n,Instant parsed)throws Exception{
        return ElmoArticlePassagesReportParser.parse(ElmoArticlePassagesReportParserTest.BINDING,ElmoArticlePassagesReportParserTest.RECEIPT,parsed,JSON.writeValueAsBytes(n));
    }
    private static ObjectNode masked()throws Exception{return (ObjectNode)JSON.readTree(ElmoArticlePassagesReportParserTest.fixtureBytes());}
    @Test void sealedPinnedFixtureRelativePositiveExactOriginalOrdinalsAndNoPass(){
        var v=decode(fixture(),context(FRESH,90));var o=evaluate(RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),o.reasonCodes());assertEquals(BASE,o.missingSources());
        assertEquals(List.of(new Ref(KIND,2),new Ref(KIND,4)),o.evidence());assertEquals(2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(v.receipt().pages().get(1),evidence(v,2));assertEquals(v.receipt().pages().get(3),evidence(v,4));
        assertEquals(evidence(v,2),parseRow(JSON.valueToTree(evidence(v,2))));
        assertThrows(IllegalArgumentException.class,()->evidence(v,1));assertThrows(IllegalArgumentException.class,()->evidence(v,3));
        assertEquals(15,JSON.valueToTree(v.snapshot()).size());assertEquals(29,v.snapshot().receiptSummary().size());
        assertFalse(v.snapshot().receiptSummary().has("pages"));assertFalse(v.snapshot().receiptSummary().has("rows"));assertEquals(4,v.receipt().sampledPageCount());assertEquals(2,v.receipt().affectedPageCount());
        assertEquals(AGE_BASIS,v.snapshot().ageBasis());assertEquals(v.receipt().auditedAt(),v.snapshot().observationAt());
        assertThrows(IllegalArgumentException.class,()->evaluate("X-90000",v));
    }
    @Test void exactBoundaryThirtyDayCeilingAndReportCompletionOnly(){
        var r=fixture();
        assertEquals("PARTIAL",evaluate(RULE,decode(r,context(FRESH,30))).verdict());
        var stale=decode(r,context(FRESH.plusNanos(1000),90));
        assertTrue(PARSED.isAfter(stale.context().threshold()));assertTrue(IMPORTED.isAfter(stale.context().threshold()));
        var o=evaluate(RULE,stale);assertEquals("NO_DATA",o.verdict());assertEquals(List.of(SOURCE_MISSING),o.reasonCodes());
        assertEquals(List.of("ACTUAL_ANSWER_CONTENT","EDITORIAL_ACCEPTANCE","EXPECTED_QUESTION_INTENT","FRESH_COMPATIBLE_IMPORT","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_EDITORIAL_COVERAGE","REQUIRED_FACTS_AND_CONDITIONS"),o.missingSources());
        assertTrue(o.evidence().isEmpty());assertEquals(0,o.matchedEvidenceCount());assertThrows(IllegalArgumentException.class,()->evidence(stale,2));
        var old=decode(r,context(Instant.parse("2026-12-25T00:00:00Z"),90));assertEquals("STALE",old.snapshot().freshness());
        assertEquals(o,evaluate(RULE,old));assertEquals(o,evaluate(RULE,null));assertEquals("STALE",decode(r,context(FRESH,29)).snapshot().freshness());
    }
    @Test void allActualSealedVariantsNoNegativeOrActualSeverity()throws Exception{
        for(String status:List.of("warn","fail","pass","not_checked")){
            byte[] masked;try(var stream=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-article-passages-"+status+".masked.json")){assertNotNull(stream);masked=stream.readAllBytes();}
            var r=ElmoArticlePassagesReportParser.parse(ElmoArticlePassagesReportParserTest.BINDING,ElmoArticlePassagesReportParserTest.RECEIPT,PARSED,masked);
            var v=decode(r,context(FRESH,30));var o=evaluate(RULE,v);assertEquals(status,r.reportedCheckStatus());assertFalse(o.authorizesMetricPass());
            if(status.equals("warn")||status.equals("fail")){assertEquals("PARTIAL",o.verdict());assertEquals(status.equals("warn")?List.of(new Ref(KIND,2),new Ref(KIND,4)):List.of(new Ref(KIND,1),new Ref(KIND,2),new Ref(KIND,4)),o.evidence());assertEquals(status.equals("warn")?2:3,o.matchedEvidenceCount());}
            else {assertEquals("NO_DATA",o.verdict());assertEquals(List.of(NO_WITNESS),o.reasonCodes());assertEquals(List.of("ACTUAL_ANSWER_CONTENT","EDITORIAL_ACCEPTANCE","EXPECTED_QUESTION_INTENT","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_EDITORIAL_COVERAGE","REQUIRED_FACTS_AND_CONDITIONS","RETAINED_REPORTED_WEAK_PAGE_REFERENCE"),o.missingSources());
                assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.evidence().isEmpty());assertThrows(IllegalArgumentException.class,()->evidence(v,2));}
        }
    }
    @Test void dense100AndSparseOriginalSubset()throws Exception{
        var n=masked();n.put("sampledPageCount",100).put("affectedPageCount",100);var pages=n.putArray("pages");var rows=n.putArray("rows");
        for(int i=1;i<=100;i++){var row=JSON.createObjectNode().put("ordinal",i).put("pageUrlSha256",ElmoArticlePassagesReportParser.shaUtf8(i==1?ORIGIN+"/":ORIGIN+"/synthetic-"+i));pages.add(row);rows.add(row);}
        var v=decode(modified(n,PARSED),context(FRESH,30));var o=evaluate(RULE,v);
        assertEquals(java.util.stream.IntStream.rangeClosed(1,100).boxed().toList(),o.evidence().stream().map(Ref::ordinal).toList());
        assertEquals(100,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertThrows(IllegalArgumentException.class,()->evidence(v,101));
        var sparse=n.deepCopy();sparse.put("affectedPageCount",2);sparse.putArray("rows").add(pages.get(1)).add(pages.get(99));
        var sv=decode(modified(sparse,PARSED),context(FRESH,30));assertEquals(List.of(new Ref(KIND,2),new Ref(KIND,100)),evaluate(RULE,sv).evidence());assertThrows(IllegalArgumentException.class,()->evidence(sv,3));
    }
    @Test void independentNativeAndParsedChronologyAndFutureCutoff()throws Exception{
        var earlier=modified(masked(),ANCHOR.minusSeconds(1));assertEquals("PARTIAL",evaluate(RULE,decode(earlier,context(FRESH,30))).verdict());
        var c=context(FRESH,30);var r=fixture();
        assertEquals("PARTIAL",evaluate(RULE,ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR,ANCHOR))).verdict());
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(earlier,c,ANCHOR.minusNanos(1000),ANCHOR.plusSeconds(3))));
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(r,c,PARSED.minusNanos(1000),IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(r,c,PREVIEW,PREVIEW.plusSeconds(900))));
        var later=masked();later.put("auditedAt","2026-01-03T11:00:00.000000Z");var rf=modified(later,ANCHOR.minusSeconds(1));
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,envelope(rf,c,PREVIEW,IMPORTED)));
        for(String invalid:List.of("2026-01-02T11:00:00.000001Z","2026-01-02T24:00:00.000000Z","2026-02-29T11:00:00.000000Z","2026-01-02T11:00:60.000000Z"))assertThrows(IllegalArgumentException.class,()->nativeTime(invalid));
    }
    @Test void forgedSnapshotReceiptProofAndTypedEvidenceFailClosed(){
        var c=context(FRESH,30);var r=fixture();
        List<java.util.function.Consumer<ObjectNode>> attacks=List.of(
            n->((ObjectNode)n.get("source")).put("freshness","STALE"),
            n->((ObjectNode)n.get("source")).put("observationAt","2026-01-02T11:00:00.000001Z"),
            n->((ObjectNode)n.get("source")).put("ageBasis","SOURCE_OBSERVED_AT"),
            n->((ObjectNode)n.get("source")).put("populationCoverageKnown",true),
            n->((ObjectNode)n.get("source")).put("importId",r.receiptId().toString()),
            n->((ObjectNode)n.get("source")).put("normalizedSha256","a".repeat(64)),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("extra",true),
            n->((ObjectNode)n.get("source").get("receiptSummary")).put("affectedPageCount",1),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("pageUrlSha256","a".repeat(64)),
            n->((ObjectNode)n.get("receipt").get("rows").get(0)).put("ordinal",1),
            n->((ObjectNode)n.get("receipt")).remove("pages"),
            n->((ObjectNode)n.get("proof")).put("previewId",I.toString()),
            n->((ObjectNode)n.get("proof")).put("previewExpiresAt",stamp(PREVIEW.plusSeconds(901))),
            n->((ObjectNode)n.get("proof")).put("previewHash","bad"),
            n->n.put("unexpected",true));
        for(var attack:attacks){var n=envelope(r,c,PREVIEW,IMPORTED);attack.accept(n);assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,n));}
        var wrong=new Context(W,P,C,ElmoArticlePassagesReportParser.CATALOG,I,FRESH,30,"https://example.org");
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(wrong,envelope(r,c,PREVIEW,IMPORTED)));
        assertThrows(IllegalArgumentException.class,()->new Context(W,P,C,ElmoArticlePassagesReportParser.CATALOG,I,FRESH,30,null));
        assertFalse(c.toString().contains("example.com"));
        var v=decode(r,c);var a=(ObjectNode)JSON.valueToTree(evidence(v,2));a.put("ordinal",101);assertThrows(IllegalArgumentException.class,()->parseRow(a));
        a.put("ordinal",2).put("pageUrlSha256",ElmoArticlePassagesReportParser.EMPTY_SHA);assertThrows(IllegalArgumentException.class,()->parseRow(a));
    }
    @Test void allRehashedRootDuplicateAndAffectedSubsetFailClosed()throws Exception{
        var c=context(FRESH,30);var receipt=fixture();
        var root=masked();((ObjectNode)root.get("pages").get(0)).put("pageUrlSha256","a".repeat(64));rejectRehashed(c,receipt,root);
        var duplicate=masked();((ObjectNode)duplicate.get("pages").get(2)).put("pageUrlSha256",duplicate.get("pages").get(1).get("pageUrlSha256").asText());rejectRehashed(c,receipt,duplicate);
        var gap=masked();((ObjectNode)gap.get("pages").get(1)).put("ordinal",3);rejectRehashed(c,receipt,gap);
        var mismatch=masked();((ObjectNode)mismatch.get("rows").get(0)).put("pageUrlSha256","a".repeat(64));rejectRehashed(c,receipt,mismatch);
        var reordered=masked();var rows=reordered.putArray("rows");rows.add(masked().get("rows").get(1)).add(masked().get("rows").get(0));rejectRehashed(c,receipt,reordered);
    }
    private static void rejectRehashed(Context c,ElmoArticlePassagesReportParser.Receipt original,ObjectNode file)throws Exception{
        // Rehash all receipt commitments and the scoped SQL proof projection; no stale-hash rejection shortcut.
        ObjectNode full=ElmoArticlePassagesReportParserTest.rehashedReceipt(file);
        var n=envelope(original,c,PREVIEW,IMPORTED);n.set("receipt",full);
        var source=(ObjectNode)n.get("source");String normalized=full.get("normalizedSha256").asText();source.put("normalizedSha256",normalized);
        var summary=full.deepCopy();summary.remove("pages");summary.remove("rows");source.set("receiptSummary",summary);
        String previewHash=ElmoArticlePassagesReportParser.digest("elmo-article-passages-preview-v1",W.toString(),P.toString(),C.toString(),ElmoArticlePassagesReportParser.CATALOG,"fixture-owner",original.receiptId().toString(),stamp(PREVIEW),stamp(PREVIEW.plusSeconds(900)),normalized);
        ((ObjectNode)n.get("proof")).put("previewHash",previewHash).put("requestSha256",ElmoArticlePassagesReportParser.confirmHash(W,P,"fixture-owner","fixture-key-12345678",original.receiptId(),previewHash));
        assertThrows(IllegalArgumentException.class,()->ElmoArticlePassagesStoredReceiptDecoder.decode(c,n));
    }

}
