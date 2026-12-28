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


    @Test void lastmodIndependentExactWarningAndOldGroupGate()throws Exception{
        var v=decode(fixture(),context(FRESH,30));var positive=evaluateLastmod(LASTMOD_RULE,v);
        assertEquals("PARTIAL",positive.verdict());assertEquals(List.of(LASTMOD_POSITIVE),positive.reasonCodes());
        assertEquals(List.of("ACTUAL_SITEMAP_ENTRY_VERIFICATION","CMS_CONTENT_CHANGE_HISTORY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","LASTMOD_DATE_ACCURACY","REPRESENTATIVE_SITEMAP_COVERAGE"),positive.missingSources());
        assertEquals(List.of(new Ref(KIND,24)),positive.evidence());assertEquals(1,positive.matchedEvidenceCount());assertEquals(0,positive.omittedEvidenceCount());assertFalse(positive.authorizesMetricPass());assertTrue(positive.lastmod());
        assertEquals(lastmodEvidence(v,24),evidence(v,24));assertEquals(new ElmoAuditManifestReportParser.Check(24,"sitemap-lastmod","read","warn"),lastmodEvidence(v,24));assertThrows(IllegalArgumentException.class,()->lastmodEvidence(v,23));
        assertEquals(39,evaluate(RULE,v).evidence().size());assertFalse(evaluate(RULE,v).lastmod());
        for(String group:List.of("reach","understand")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus","not_checked");
            var partial=decode(modified(n,PARSED),context(FRESH,30));assertFalse(eligible(partial));assertEquals("NO_DATA",evaluate(RULE,partial).verdict());assertThrows(IllegalArgumentException.class,()->evidence(partial,24));
            assertEquals(positive,evaluateLastmod(LASTMOD_RULE,partial));assertEquals("warn",lastmodEvidence(partial,24).reportedStatus());
        }
        for(String status:List.of("pass","fail","not_checked","info")){
            var n=masked();((ObjectNode)n.get("checks").get(23)).put("reportedStatus",status);
            var nonwarn=decode(modified(n,PARSED),context(FRESH,30));var o=evaluateLastmod(LASTMOD_RULE,nonwarn);
            assertEquals("NO_DATA",o.verdict());assertEquals(List.of(LASTMOD_NO_WITNESS),o.reasonCodes());assertTrue(o.missingSources().contains("RETAINED_REPORTED_SITEMAP_LASTMOD_WARNING"));assertTrue(o.evidence().isEmpty());assertThrows(IllegalArgumentException.class,()->lastmodEvidence(nonwarn,24));
            assertEquals("NO_DATA",evaluateLastmod(LASTMOD_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).verdict());
            assertEquals(List.of(SOURCE_MISSING),evaluateLastmod(LASTMOD_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
        var stale=decode(fixture(),context(FRESH.plusNanos(1000),30));assertEquals(evaluateLastmod(LASTMOD_RULE,null),evaluateLastmod(LASTMOD_RULE,stale));
        assertTrue(evaluateLastmod(LASTMOD_RULE,null).lastmod());assertThrows(IllegalArgumentException.class,()->evaluateLastmod(RULE,v));assertThrows(IllegalArgumentException.class,()->evaluate(LASTMOD_RULE,v));
        assertEquals("PARTIAL",evaluateLastmod(LASTMOD_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L),5))).verdict());
        var past=decode(fixture(),context(ANCHOR.plusSeconds(5*86400L).plusNanos(1000),5));assertEquals("NO_DATA",evaluateLastmod(LASTMOD_RULE,past).verdict());
        assertEquals("ElmoAuditManifestStoredContext[redacted]",v.context().toString());
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",positive.reasonCodes(),positive.missingSources(),List.of(new Ref(KIND,23)),1,0));
    }
    @Test void freshnessIndependentExactWarningAndOldGroupGate()throws Exception{
        var v=decode(fixture(),context(FRESH,30));var positive=evaluateFreshness(FRESHNESS_RULE,v);
        assertEquals("PARTIAL",positive.verdict());assertEquals(List.of(FRESHNESS_POSITIVE),positive.reasonCodes());
        assertEquals(List.of("ACTUAL_CONTENT_FACT_VALIDITY","ACTUAL_PAGE_DATE_VERIFICATION","GSC_PAGE_TRAFFIC_PRIORITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_CONTENT_VALIDITY_REGISTRY","REPRESENTATIVE_CONTENT_COVERAGE"),positive.missingSources());
        assertEquals(List.of(new Ref(KIND,31)),positive.evidence());assertEquals(1,positive.matchedEvidenceCount());assertEquals(0,positive.omittedEvidenceCount());assertFalse(positive.authorizesMetricPass());assertTrue(positive.freshness());
        assertEquals(freshnessEvidence(v,31),evidence(v,31));assertEquals(new ElmoAuditManifestReportParser.Check(31,"content-freshness","understand","warn"),freshnessEvidence(v,31));assertThrows(IllegalArgumentException.class,()->freshnessEvidence(v,30));
        assertEquals(39,evaluate(RULE,v).evidence().size());assertEquals(24,lastmodEvidence(v,24).ordinal());assertFalse(evaluate(RULE,v).freshness());
        for(String group:List.of("reach","read")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus","not_checked");
            var partial=decode(modified(n,PARSED),context(FRESH,30));assertFalse(eligible(partial));assertEquals("NO_DATA",evaluate(RULE,partial).verdict());assertThrows(IllegalArgumentException.class,()->evidence(partial,31));
            assertEquals(positive,evaluateFreshness(FRESHNESS_RULE,partial));assertEquals("warn",freshnessEvidence(partial,31).reportedStatus());
        }
        for(String status:List.of("pass","fail","not_checked","info")){
            var n=masked();((ObjectNode)n.get("checks").get(30)).put("reportedStatus",status);
            var nonwarn=decode(modified(n,PARSED),context(FRESH,30));var o=evaluateFreshness(FRESHNESS_RULE,nonwarn);
            assertEquals("NO_DATA",o.verdict());assertEquals(List.of(FRESHNESS_NO_WITNESS),o.reasonCodes());assertTrue(o.missingSources().contains("RETAINED_REPORTED_CONTENT_FRESHNESS_WARNING"));assertTrue(o.evidence().isEmpty());assertThrows(IllegalArgumentException.class,()->freshnessEvidence(nonwarn,31));
            assertEquals("NO_DATA",evaluateFreshness(FRESHNESS_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).verdict());
            assertEquals(List.of(SOURCE_MISSING),evaluateFreshness(FRESHNESS_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-not_checked.audit-manifest.masked.json")){
            assertNotNull(in);byte[] unavailable=in.readAllBytes();assertEquals("0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(unavailable)));
            var vUn=decode(modified((ObjectNode)JSON.readTree(unavailable),PARSED),context(FRESH,30));assertEquals("not_checked",vUn.rows().get(30).reportedStatus());assertEquals("NO_DATA",evaluateFreshness(FRESHNESS_RULE,vUn).verdict());assertEquals("PARTIAL",evaluateLastmod(LASTMOD_RULE,vUn).verdict());
        }
        var stale=decode(fixture(),context(FRESH.plusNanos(1000),30));assertEquals(evaluateFreshness(FRESHNESS_RULE,null),evaluateFreshness(FRESHNESS_RULE,stale));
        assertTrue(evaluateFreshness(FRESHNESS_RULE,null).freshness());assertThrows(IllegalArgumentException.class,()->evaluateFreshness(RULE,v));assertThrows(IllegalArgumentException.class,()->evaluate(FRESHNESS_RULE,v));
        assertEquals("PARTIAL",evaluateFreshness(FRESHNESS_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L),5))).verdict());
        var past=decode(fixture(),context(ANCHOR.plusSeconds(5*86400L).plusNanos(1000),5));assertEquals("NO_DATA",evaluateFreshness(FRESHNESS_RULE,past).verdict());
        assertEquals("ElmoAuditManifestStoredContext[redacted]",v.context().toString());
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",positive.reasonCodes(),positive.missingSources(),List.of(new Ref(KIND,30)),1,0));
    }
    @Test void sameasIndependentExactIssueAndOldGroupGate()throws Exception{
        var v=decode(fixture(),context(FRESH,30));var positive=evaluateSameas(SAMEAS_RULE,v);
        assertEquals("PARTIAL",positive.verdict());assertEquals(List.of(SAMEAS_POSITIVE),positive.reasonCodes());
        assertEquals(List.of("ACTUAL_VISIBLE_SOCIAL_LINK_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_SOCIAL_PROFILE_REGISTRY","PROFILE_OWNERSHIP_CONFIRMATION","PROFILE_STATUS_VERIFICATION","REPRESENTATIVE_MARKET_LANGUAGE_COVERAGE","SOCIAL_PROFILE_URL_CONCORDANCE"),positive.missingSources());
        assertEquals(List.of(new Ref(KIND,28)),positive.evidence());assertEquals(1,positive.matchedEvidenceCount());assertEquals(0,positive.omittedEvidenceCount());assertFalse(positive.authorizesMetricPass());assertTrue(positive.sameas());
        assertEquals(sameasEvidence(v,28),evidence(v,28));assertEquals(new ElmoAuditManifestReportParser.Check(28,"json-ld-sameas","understand","fail"),sameasEvidence(v,28));assertThrows(IllegalArgumentException.class,()->sameasEvidence(v,27));
        assertEquals(39,evaluate(RULE,v).evidence().size());assertEquals(24,lastmodEvidence(v,24).ordinal());assertFalse(evaluate(RULE,v).sameas());
        for(String group:List.of("reach","read")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus","not_checked");
            var partial=decode(modified(n,PARSED),context(FRESH,30));assertFalse(eligible(partial));assertEquals("NO_DATA",evaluate(RULE,partial).verdict());assertThrows(IllegalArgumentException.class,()->evidence(partial,28));
            assertEquals(positive,evaluateSameas(SAMEAS_RULE,partial));assertEquals("fail",sameasEvidence(partial,28).reportedStatus());
        }
        var warn=masked();((ObjectNode)warn.get("checks").get(27)).put("reportedStatus","warn");
        assertEquals(positive,evaluateSameas(SAMEAS_RULE,decode(modified(warn,PARSED),context(FRESH,30))));
        var bad=masked();((ObjectNode)bad.get("checks").get(27)).put("reportedStatus","WARN");
        assertThrows(IllegalArgumentException.class,()->decode(modified(bad,PARSED),context(FRESH,30)));
        for(String status:List.of("pass","not_checked","info")){
            var n=masked();((ObjectNode)n.get("checks").get(27)).put("reportedStatus",status);
            var nonwarn=decode(modified(n,PARSED),context(FRESH,30));var o=evaluateSameas(SAMEAS_RULE,nonwarn);
            assertEquals("NO_DATA",o.verdict());assertEquals(List.of(SAMEAS_NO_WITNESS),o.reasonCodes());assertTrue(o.missingSources().contains("RETAINED_REPORTED_JSON_LD_SAMEAS_ISSUE"));assertTrue(o.evidence().isEmpty());assertThrows(IllegalArgumentException.class,()->sameasEvidence(nonwarn,28));
            assertEquals("NO_DATA",evaluateSameas(SAMEAS_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).verdict());
            assertEquals(List.of(SOURCE_MISSING),evaluateSameas(SAMEAS_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-not_checked.audit-manifest.masked.json")){
            assertNotNull(in);byte[] unavailable=in.readAllBytes();assertEquals("0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(unavailable)));
            var vUn=decode(modified((ObjectNode)JSON.readTree(unavailable),PARSED),context(FRESH,30));assertEquals("not_checked",vUn.rows().get(27).reportedStatus());assertEquals("NO_DATA",evaluateSameas(SAMEAS_RULE,vUn).verdict());assertEquals("PARTIAL",evaluateLastmod(LASTMOD_RULE,vUn).verdict());
        }
        var stale=decode(fixture(),context(FRESH.plusNanos(1000),30));assertEquals(evaluateSameas(SAMEAS_RULE,null),evaluateSameas(SAMEAS_RULE,stale));
        assertTrue(evaluateSameas(SAMEAS_RULE,null).sameas());assertThrows(IllegalArgumentException.class,()->evaluateSameas(RULE,v));assertThrows(IllegalArgumentException.class,()->evaluate(SAMEAS_RULE,v));
        assertEquals("PARTIAL",evaluateSameas(SAMEAS_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L),5))).verdict());
        var past=decode(fixture(),context(ANCHOR.plusSeconds(5*86400L).plusNanos(1000),5));assertEquals("NO_DATA",evaluateSameas(SAMEAS_RULE,past).verdict());
        assertEquals("ElmoAuditManifestStoredContext[redacted]",v.context().toString());
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",positive.reasonCodes(),positive.missingSources(),List.of(new Ref(KIND,27)),1,0));
    }

    @Test void reachabilityRetainsEvaluatedLabelOnlyAndIndependentOfInventory()throws Exception{
        var v=decode(fixture(),context(FRESH,90));var positive=evaluateReachability(REACHABILITY_RULE,v);
        assertEquals("PARTIAL",positive.verdict());assertEquals("COMPLETED",positive.status());assertFalse(positive.complete());assertFalse(positive.authorizesMetricPass());
        assertEquals(List.of(REACHABILITY_POSITIVE),positive.reasonCodes());assertEquals(List.of("ACTUAL_AI_BOT_UA_RESPONSE_DETAILS","CURRENT_SITE_RESPONSE_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","PROBE_SCOPE_AND_COVERAGE_VERIFICATION","VERIFIED_REAL_BOT_AVAILABILITY"),positive.missingSources());
        assertEquals(List.of(new Ref(KIND,6)),positive.evidence());assertEquals(1,positive.matchedEvidenceCount());assertEquals(0,positive.omittedEvidenceCount());assertTrue(positive.reachability());
        assertEquals(new ElmoAuditManifestReportParser.Check(6,"bot-reachability","reach","pass"),reachabilityEvidence(v,6));assertEquals(evidence(v,6),reachabilityEvidence(v,6));
        for(int ordinal:List.of(5,24,28,31))assertThrows(IllegalArgumentException.class,()->reachabilityEvidence(v,ordinal));
        for(String status:List.of("warn","fail")){
            var n=masked();((ObjectNode)n.get("checks").get(5)).put("reportedStatus",status);
            var evaluated=decode(modified(n,PARSED),context(FRESH,30));assertEquals(positive,evaluateReachability(REACHABILITY_RULE,evaluated));assertEquals(status,reachabilityEvidence(evaluated,6).reportedStatus());
        }
        for(String status:List.of("not_checked","info")){
            var n=masked();((ObjectNode)n.get("checks").get(5)).put("reportedStatus",status);
            var un=decode(modified(n,PARSED),context(FRESH,30));var no=evaluateReachability(REACHABILITY_RULE,un);
            assertEquals("NO_DATA",no.verdict());assertEquals(List.of(REACHABILITY_NO_WITNESS),no.reasonCodes());assertTrue(no.missingSources().contains("RETAINED_REPORTED_BOT_REACHABILITY_STATUS"));assertTrue(no.evidence().isEmpty());assertEquals(0,no.matchedEvidenceCount());assertEquals(0,no.omittedEvidenceCount());
            assertEquals(39,evaluate(RULE,un).matchedEvidenceCount());assertThrows(IllegalArgumentException.class,()->reachabilityEvidence(un,6));assertEquals(List.of(SOURCE_MISSING),evaluateReachability(REACHABILITY_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
        var bad=masked();((ObjectNode)bad.get("checks").get(5)).put("reportedStatus","PASS");assertThrows(IllegalArgumentException.class,()->decode(modified(bad,PARSED),context(FRESH,30)));
        for(String group:List.of("reach","read","understand")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus","not_checked");
            var partial=decode(modified(n,PARSED),context(FRESH,30));assertFalse(eligible(partial));assertEquals("NO_DATA",evaluate(RULE,partial).verdict());
            if(group.equals("reach"))assertEquals("NO_DATA",evaluateReachability(REACHABILITY_RULE,partial).verdict());else assertEquals(positive,evaluateReachability(REACHABILITY_RULE,partial));
        }
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-not_checked.audit-manifest.masked.json")){
            assertNotNull(in);byte[] unavailable=in.readAllBytes();assertEquals("0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(unavailable)));
            var vUn=decode(modified((ObjectNode)JSON.readTree(unavailable),PARSED),context(FRESH,30));assertEquals("pass",vUn.rows().get(5).reportedStatus());assertEquals(positive,evaluateReachability(REACHABILITY_RULE,vUn));assertEquals("NO_DATA",evaluate(RULE,vUn).verdict());
        }
        assertEquals(evaluateReachability(REACHABILITY_RULE,null),evaluateReachability(REACHABILITY_RULE,decode(fixture(),context(FRESH.plusNanos(1000),30))));
        assertTrue(evaluateReachability(REACHABILITY_RULE,null).reachability());assertThrows(IllegalArgumentException.class,()->evaluateReachability(RULE,v));assertThrows(IllegalArgumentException.class,()->evaluate(REACHABILITY_RULE,v));
        assertEquals(positive,evaluateReachability(REACHABILITY_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L),5))));
        assertEquals("NO_DATA",evaluateReachability(REACHABILITY_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L).plusNanos(1000),5))).verdict());
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",positive.reasonCodes(),positive.missingSources(),List.of(new Ref(KIND,24)),1,0));
    }
    @Test void pricingRetainsEvaluatedLabelOnlyAndIndependentOfInventory()throws Exception{
        var v=decode(fixture(),context(FRESH,90));var positive=evaluatePricing(PRICING_RULE,v);
        assertEquals("PARTIAL",positive.verdict());assertEquals("COMPLETED",positive.status());assertFalse(positive.complete());assertFalse(positive.authorizesMetricPass());
        assertEquals(List.of(PRICING_POSITIVE),positive.reasonCodes());assertEquals(List.of("ACTUAL_VISIBLE_PRICE_AND_TERMS","APPROVED_BUSINESS_REFERENCE","CONTACT_GUARANTEE_RETURN_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","MARKET_CURRENCY_OFFER_CONCORDANCE","PRICING_LINK_AND_DESTINATION_VERIFICATION","REPRESENTATIVE_PAGE_COVERAGE"),positive.missingSources());
        assertEquals(List.of(new Ref(KIND,35)),positive.evidence());assertEquals(1,positive.matchedEvidenceCount());assertEquals(0,positive.omittedEvidenceCount());assertTrue(positive.pricing());
        assertEquals(new ElmoAuditManifestReportParser.Check(35,"pricing","understand","info"),pricingEvidence(v,35));assertEquals(evidence(v,35),pricingEvidence(v,35));
        for(int ordinal:List.of(34,36,6,24,28,31))assertThrows(IllegalArgumentException.class,()->pricingEvidence(v,ordinal));
        for(String status:List.of("warn","pass")){
            var n=masked();((ObjectNode)n.get("checks").get(34)).put("reportedStatus",status);
            var evaluated=decode(modified(n,PARSED),context(FRESH,30));assertEquals(positive,evaluatePricing(PRICING_RULE,evaluated));assertEquals(status,pricingEvidence(evaluated,35).reportedStatus());
        }
        for(String status:List.of("not_checked","fail")){
            var n=masked();((ObjectNode)n.get("checks").get(34)).put("reportedStatus",status);
            var un=decode(modified(n,PARSED),context(FRESH,30));var no=evaluatePricing(PRICING_RULE,un);
            assertEquals("NO_DATA",no.verdict());assertEquals(List.of(PRICING_NO_WITNESS),no.reasonCodes());assertTrue(no.missingSources().contains("RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS"));assertTrue(no.evidence().isEmpty());assertEquals(0,no.matchedEvidenceCount());assertEquals(0,no.omittedEvidenceCount());
            assertEquals(39,evaluate(RULE,un).matchedEvidenceCount());assertThrows(IllegalArgumentException.class,()->pricingEvidence(un,35));assertEquals(List.of(SOURCE_MISSING),evaluatePricing(PRICING_RULE,decode(modified(n,PARSED),context(FRESH.plusNanos(1000),30))).reasonCodes());
        }
        var infoOnly=masked();for(var r:infoOnly.get("checks"))if("understand".equals(r.get("group").asText())&&r.get("ordinal").asInt()!=35)((ObjectNode)r).put("reportedStatus","not_checked");
        var infoOnlySource=decode(modified(infoOnly,PARSED),context(FRESH,30));assertFalse(eligible(infoOnlySource));assertEquals("NO_DATA",evaluate(RULE,infoOnlySource).verdict());assertEquals(positive,evaluatePricing(PRICING_RULE,infoOnlySource));
        var bad=masked();((ObjectNode)bad.get("checks").get(34)).put("reportedStatus","PASS");assertThrows(IllegalArgumentException.class,()->decode(modified(bad,PARSED),context(FRESH,30)));
        for(String group:List.of("reach","read","understand")){
            var n=masked();for(var row:n.get("checks"))if(group.equals(row.get("group").asText()))((ObjectNode)row).put("reportedStatus","not_checked");
            var partial=decode(modified(n,PARSED),context(FRESH,30));assertFalse(eligible(partial));assertEquals("NO_DATA",evaluate(RULE,partial).verdict());
            if(group.equals("understand"))assertEquals("NO_DATA",evaluatePricing(PRICING_RULE,partial).verdict());else assertEquals(positive,evaluatePricing(PRICING_RULE,partial));
        }
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-not_checked.audit-manifest.masked.json")){
            assertNotNull(in);byte[] unavailable=in.readAllBytes();assertEquals("0b41eed59bb74d6236e84dd87252a1d7cd03d31623472200eb084d90e09c0758",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(unavailable)));
            var vUn=decode(modified((ObjectNode)JSON.readTree(unavailable),PARSED),context(FRESH,30));assertEquals("not_checked",vUn.rows().get(34).reportedStatus());assertEquals("NO_DATA",evaluatePricing(PRICING_RULE,vUn).verdict());assertEquals("NO_DATA",evaluate(RULE,vUn).verdict());
        }
        assertEquals(evaluatePricing(PRICING_RULE,null),evaluatePricing(PRICING_RULE,decode(fixture(),context(FRESH.plusNanos(1000),30))));
        assertTrue(evaluatePricing(PRICING_RULE,null).pricing());assertThrows(IllegalArgumentException.class,()->evaluatePricing(RULE,v));assertThrows(IllegalArgumentException.class,()->evaluate(PRICING_RULE,v));
        assertEquals(positive,evaluatePricing(PRICING_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L),5))));
        assertEquals("NO_DATA",evaluatePricing(PRICING_RULE,decode(fixture(),context(ANCHOR.plusSeconds(5*86400L).plusNanos(1000),5))).verdict());
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",positive.reasonCodes(),positive.missingSources(),List.of(new Ref(KIND,24)),1,0));
    }
}
