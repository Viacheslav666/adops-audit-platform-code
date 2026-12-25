package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParser.Receipt;
import ru.adops.app.connector.browser.BrowserComparisonReportParserTest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.BrowserComparisonStoredEvaluator.*;

/** All fixtures are local synthetic typed V041 data, not captured sites. */
class BrowserComparisonStoredEvaluatorTest {
    private static final ObjectMapper J=new ObjectMapper();
    private static final UUID WS=BrowserComparisonReportParserTest.WS,PROJECT=BrowserComparisonReportParserTest.PROJECT,
        CONFIG=BrowserComparisonReportParserTest.CONFIG,PREVIEW=BrowserComparisonReportParserTest.RECEIPT_ID,
        IMPORT=UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final String CAT=BrowserComparisonReportParser.CATALOG;
    private static final Instant PARSED=BrowserComparisonReportParserTest.PARSED,IMPORTED=PARSED.plusSeconds(60),
        PLAN=Instant.parse("2026-01-31T00:00:00Z");
    private static final String A="a".repeat(64),B="b".repeat(64),EMPTY=BrowserComparisonReportParser.EMPTY_SHA,
        ORIGIN_HASH=BrowserComparisonReportParser.shaUtf8("https://audit.example.com");
    private static final BrowserComparisonReportParser.Binding BINDING=new BrowserComparisonReportParser.Binding(WS,PROJECT,CONFIG,CAT,"https://audit.example.com");
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(BrowserComparisonReportParserTest.fixtureBytes());}
    private static ObjectNode group(ObjectNode raw){return (ObjectNode)raw.get("groups").get(0);}
    private static ObjectNode profile(ObjectNode raw,int ordinal){return (ObjectNode)group(raw).get("profiles").get(ordinal-1);}
    private static Context context(Instant planAt,int maxAge){return new Context(WS,PROJECT,CONFIG,CAT,IMPORT,planAt,maxAge,ORIGIN_HASH);}
    private static String stamp(Instant at){return BrowserComparisonReportParser.timestamp(at);}
    private static Receipt receipt(ObjectNode raw)throws Exception{return BrowserComparisonReportParser.parse(BINDING,PREVIEW,PARSED,J.writeValueAsBytes(raw));}
    private static ObjectNode envelope(Receipt r,Context c){
        ObjectNode env=J.createObjectNode();ObjectNode s=env.putObject("source");
        s.put("source",SOURCE);s.put("importId",c.importId().toString());s.put("configVersionId",c.configVersionId().toString());
        s.put("sourceVersion",SOURCE_VERSION);s.put("normalizerRevision",r.normalizerRevision());s.put("bindingRevision",r.bindingRevision());
        s.put("normalizedSha256",r.normalizedSha256());s.put("importedAt",stamp(IMPORTED));s.put("observationAt",r.capturedEndAt());s.put("ageBasis",AGE_BASIS);
        s.put("freshness",Instant.parse(r.capturedEndAt()).isBefore(c.threshold())?"STALE":"FRESH");s.put("sourceTrust",r.sourceTrust());
        s.set("receipt",BrowserComparisonReportParser.summary(r));env.set("receipt",J.valueToTree(r));
        ObjectNode proof=env.putObject("proof");proof.put("previewId",r.receiptId().toString());proof.put("previewCreatedAt",stamp(PARSED));proof.put("previewExpiresAt",stamp(PARSED.plusSeconds(900)));
        String hash=BrowserComparisonReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900));
        proof.put("previewHash",hash);proof.put("importCreatedAt",stamp(IMPORTED));
        proof.put("requestSha256",BrowserComparisonReportParser.confirmHash(WS,PROJECT,"owner-é","test-key-12345678",PREVIEW,hash));
        return env;
    }
    private static Verified verified(ObjectNode raw,Context c)throws Exception{return BrowserComparisonStoredReceiptDecoder.decode(c,envelope(receipt(raw),c));}
    private static Verified verified(ObjectNode raw)throws Exception{return verified(raw,context(PLAN,90));}
    private static List<Integer> ordinals(Outcome o){return o.evidence().stream().map(Ref::ordinal).toList();}
    private static UUID eid(int ordinal){return new UUID(0,ordinal);}
    private static Set<String> fields(JsonNode n){var result=new HashSet<String>();n.fieldNames().forEachRemaining(result::add);return result;}
    private static void noData(Outcome o,String reason){
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertTrue(o.evidence().isEmpty());assertTrue(o.groups().isEmpty());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
    }
    @Test void literalThreePositivePathsAndExactPublicGroups()throws Exception{
        var v=verified(fixture());assertEquals("FRESH",v.snapshot().freshness());assertEquals(v.snapshot(),BrowserComparisonStoredReceiptDecoder.snapshot(J.valueToTree(v.snapshot())));
        assertEquals(13,J.valueToTree(v.snapshot()).size());assertEquals(48,v.snapshot().receipt().size());assertFalse(v.snapshot().receipt().has("groups"));
        var m18=evaluate("M-18",v);assertEquals("PARTIAL",m18.verdict());assertEquals("COMPLETED",m18.status());assertFalse(m18.complete());
        assertEquals(List.of(M18_REASON),m18.reasonCodes());assertEquals(List.of(2),ordinals(m18));
        assertEquals(List.of(new MobileOverflow(1,2,360,365,5)),m18.groups());assertEquals(1,m18.matchedEvidenceCount());
        var m19=evaluate("M-19",v);assertEquals(List.of(M19_REASON),m19.reasonCodes());assertEquals(List.of(1,2),ordinals(m19));
        assertEquals(List.of(new DesktopMobileSignalMismatch(1,1,2,List.of("TITLE"))),m19.groups());
        var m25=evaluate("M-25",v);assertEquals(List.of(M25_REASON),m25.reasonCodes());assertEquals(List.of(1,4),ordinals(m25));
        assertEquals(List.of(new JsToggleMainTextGap(1,4,1)),m25.groups());assertFalse(m25.authorizesMetricPass());
        JsonNode mobile=J.valueToTree(projectGroups(m18,BrowserComparisonStoredEvaluatorTest::eid).getFirst());
        assertEquals(Set.of("kind","groupOrdinal","profileOrdinal","evidenceId","clientWidthCssPx","scrollWidthCssPx","deltaCssPx"),fields(mobile));
        assertEquals("MOBILE_OVERFLOW",mobile.get("kind").textValue());assertEquals(eid(2).toString(),mobile.get("evidenceId").textValue());
        JsonNode mismatch=J.valueToTree(projectGroups(m19,BrowserComparisonStoredEvaluatorTest::eid).getFirst());
        assertEquals(Set.of("kind","groupOrdinal","desktopProfileOrdinal","mobileProfileOrdinal","desktopEvidenceId","mobileEvidenceId","differingFields"),fields(mismatch));
        JsonNode js=J.valueToTree(projectGroups(m25,BrowserComparisonStoredEvaluatorTest::eid).getFirst());
        assertEquals(Set.of("kind","groupOrdinal","jsOffProfileOrdinal","jsOnProfileOrdinal","jsOffEvidenceId","jsOnEvidenceId"),fields(js));
        assertEquals(eid(4).toString(),js.get("jsOffEvidenceId").textValue());assertEquals(eid(1).toString(),js.get("jsOnEvidenceId").textValue());
        var expected=projectGroups(m19,BrowserComparisonStoredEvaluatorTest::eid);ArrayNode persisted=J.valueToTree(expected);
        assertEquals(expected,parsePublicGroups(persisted));((ObjectNode)persisted.get(0)).put("extra",true);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(persisted));
        JsonNode row=J.valueToTree(evidence(v,2));assertEquals(Set.of("groupOrdinal","pageUrlSha256","mainSelectorSha256","pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible","profile"),fields(row));
        assertEquals(2,row.get("profile").get("profileOrdinal").intValue());assertFalse(row.toString().contains("audit.example.com"));
        assertThrows(IllegalArgumentException.class,()->projectGroups(m19,ordinal->eid(1)));
    }
    @Test void actualWidthsNotViewportAndInclusiveTwoPixelBoundary()throws Exception{
        var raw=fixture();profile(raw,1).put("documentScrollWidthCssPx",2000); // desktop never a mobile witness
        profile(raw,2).put("documentScrollWidthCssPx",361);
        profile(raw,3).put("documentClientWidthCssPx",375);profile(raw,3).put("documentScrollWidthCssPx",377);
        var o=evaluate("M-18",verified(raw));assertEquals(List.of(new MobileOverflow(1,3,375,377,2)),o.groups());
        profile(raw,3).putNull("documentClientWidthCssPx");profile(raw,3).putNull("documentScrollWidthCssPx");
        noData(evaluate("M-18",verified(raw)),NO_WITNESS);
    }
    @Test void publicOverflowGroupRejectsIntegerWrapAndBothWidthBounds()throws Exception{
        var outcome=evaluate("M-18",verified(fixture()));ArrayNode row=J.valueToTree(projectGroups(outcome,BrowserComparisonStoredEvaluatorTest::eid));
        var group=(ObjectNode)row.get(0);group.put("clientWidthCssPx",1);group.put("scrollWidthCssPx",Integer.MIN_VALUE);group.put("deltaCssPx",Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,()->parsePublicGroups(row));
        assertThrows(IllegalArgumentException.class,()->new MobileOverflow(1,2,10000001,10000000,2));
        assertThrows(IllegalArgumentException.class,()->new MobileOverflow(1,2,1,0,2));
    }
    @Test void fieldMismatchRequiresTwoMeasuredSignalsAndExactHashes()throws Exception{
        var raw=fixture();var mobile=profile(raw,2);var desk=profile(raw,1);
        ((ObjectNode)mobile.get("canonical")).put("state","ABSENT").putNull("hrefSha256");mobile.put("h1Count",0);
        ((ObjectNode)mobile.get("mainText")).put("state","MEASURED_EMPTY").put("codePointCount",0).put("sha256",EMPTY);
        var v=verified(raw);assertEquals(List.of(new DesktopMobileSignalMismatch(1,1,2,List.of("CANONICAL","H1_COUNT","MAIN_TEXT","TITLE"))),evaluate("M-19",v).groups());
        ((ObjectNode)mobile.get("canonical")).put("state","MULTIPLE").putNull("hrefSha256");mobile.putNull("h1Count");
        ((ObjectNode)mobile.get("mainText")).put("state","MEASURED_NONEMPTY").put("codePointCount",11).put("sha256",desk.get("mainText").get("sha256").textValue());
        ((ObjectNode)mobile.get("title")).put("state","NOT_MEASURED").putNull("codePointCount").putNull("sha256");
        noData(evaluate("M-19",verified(raw)),NO_WITNESS);
        // Declared metadata unavailable: even different measured fields do not make a comparable pair.
        raw.putNull("releaseSha256");((ObjectNode)mobile.get("title")).put("state","MEASURED_NONEMPTY").put("codePointCount",1).put("sha256",B);
        noData(evaluate("M-19",verified(raw)),NO_WITNESS);
    }
    @Test void jsPairRequiresLiteralMeasuredEmptyAndMatchingUa()throws Exception{
        var raw=fixture();var off=profile(raw,4);off.put("userAgentSha256",B);
        noData(evaluate("M-25",verified(raw)),NO_WITNESS);
        off.put("userAgentSha256",profile(raw,1).get("userAgentSha256").textValue());
        ((ObjectNode)off.get("mainText")).put("state","NOT_MEASURED").putNull("codePointCount").putNull("sha256");
        noData(evaluate("M-25",verified(raw)),NO_WITNESS);
        ((ObjectNode)off.get("mainText")).put("state","MEASURED_NONEMPTY").put("codePointCount",1).put("sha256",B);
        noData(evaluate("M-25",verified(raw)),NO_WITNESS);
        off.put("state","BLOCKED");for(String key:List.of("finalUrl","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))off.putNull(key);
        noData(evaluate("M-25",verified(raw)),NO_WITNESS);
    }
    @Test void perWitnessFreshnessElapsedThirtyDayCapAndFailureEnd()throws Exception{
        var raw=fixture();var exactly=verified(raw,context(PLAN,90));assertEquals("PARTIAL",evaluate("M-25",exactly).verdict());
        var expired=verified(raw,context(PLAN.plusNanos(1000),90));assertEquals("STALE",expired.snapshot().freshness());noData(evaluate("M-25",expired),SOURCE_MISSING);
        noData(evaluate("M-18",null),SOURCE_MISSING);
        // Latest failed observation makes metadata fresh but cannot refresh earlier contributing captures.
        var late=profile(raw,3);late.put("state","TIMEOUT");late.put("capturedAt","2026-01-01T00:01:00Z");
        for(String key:List.of("finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))late.putNull(key);
        raw.put("capturedEndAt","2026-01-01T00:01:00Z");
        var freshReport=verified(raw,context(PLAN.plusNanos(1000),90));assertEquals("FRESH",freshReport.snapshot().freshness());
        for(String rule:SUPPORTED)noData(evaluate(rule,freshReport),NO_WITNESS);
        assertThrows(IllegalArgumentException.class,()->evidence(freshReport,1));
        assertThrows(IllegalArgumentException.class,()->evidence(freshReport,3));
    }
    private static ObjectNode many(int doubleGroups,int singleGroups)throws Exception{
        var root=fixture();var base=group(root).deepCopy();var rows=root.putArray("groups");
        for(int i=1;i<=doubleGroups+singleGroups;i++){
            ObjectNode g=base.deepCopy();String url="https://audit.example.com/page-"+i;g.put("targetUrl",url);
            for(JsonNode p:g.get("profiles"))((ObjectNode)p).put("finalUrl",url);
            ObjectNode mobile390=(ObjectNode)g.get("profiles").get(2);mobile390.put("documentScrollWidthCssPx",395);
            if(i<=doubleGroups)((ObjectNode)mobile390.get("title")).put("sha256",B);
            rows.add(g);
        }
        return root;
    }
    @Test void allMatchCountsAndAtomicPrefixStopAtNinetyNine()throws Exception{
        var v=verified(many(50,0));var o=evaluate("M-19",v);
        assertEquals(150,o.matchedEvidenceCount());assertEquals(99,o.evidence().size());assertEquals(51,o.omittedEvidenceCount());assertEquals(66,o.groups().size());
        assertEquals(33,o.groups().getLast().groupOrdinal());assertEquals(131,o.evidence().getLast().ordinal());
        var a=evaluate("M-18",v);var b=evaluate("M-25",v);assertEquals(100,a.evidence().size());assertEquals(100,b.evidence().size());assertEquals(0,a.omittedEvidenceCount());assertEquals(0,b.omittedEvidenceCount());
        var union=new HashSet<Ref>();union.addAll(a.evidence());union.addAll(o.evidence());union.addAll(b.evidence());assertEquals(200,union.size());
        var one=evaluate("M-19",verified(many(0,50)));assertEquals(100,one.matchedEvidenceCount());assertEquals(100,one.evidence().size());assertEquals(50,one.groups().size());assertEquals(0,one.omittedEvidenceCount());
    }
    @Test void reusedDesktopConsumesOnlyOneRemainingSlot()throws Exception{
        var raw=many(50,0);
        // 31 double groups = 93 refs, two single groups => 97. Group 34 first pair =>99;
        // its second pair reuses desktop and adds one => exactly100. Stop before group35.
        var rows=raw.get("groups");
        for(int index:List.of(31,32)){var g=(ObjectNode)rows.get(index);var title=(ObjectNode)g.get("profiles").get(2).get("title");title.put("sha256",g.get("profiles").get(0).get("title").get("sha256").textValue());}
        var o=evaluate("M-19",verified(raw));assertEquals(100,o.evidence().size());assertEquals(34,o.groups().getLast().groupOrdinal());assertEquals(148,o.matchedEvidenceCount());assertEquals(48,o.omittedEvidenceCount());
    }
    @Test void exactProofAndProjectionIntegrityBeforeAnyOutcome()throws Exception{
        var c=context(PLAN,90);var r=receipt(fixture());var env=envelope(r,c);
        var verified=BrowserComparisonStoredReceiptDecoder.decode(c,env);var detached=verified.snapshot().receipt();((ObjectNode)detached).put("runSha256",EMPTY);
        assertEquals(r.runSha256(),verified.snapshot().receipt().get("runSha256").textValue());
        var keys=env.deepCopy();((ObjectNode)keys.get("proof")).put("actor","secret");assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,keys));
        var wrongHash=env.deepCopy();((ObjectNode)wrongHash.get("source")).put("normalizedSha256",A);assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,wrongHash));
        var wrongExpiry=env.deepCopy();((ObjectNode)wrongExpiry.get("proof")).put("previewExpiresAt",stamp(PARSED.plusSeconds(901)));assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,wrongExpiry));
        var wrongImport=env.deepCopy();((ObjectNode)wrongImport.get("proof")).put("importCreatedAt",stamp(PARSED.plusSeconds(61)));assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,wrongImport));
        var stale=env.deepCopy();((ObjectNode)stale.get("source")).put("freshness","STALE");assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,stale));
        var wrongCount=env.deepCopy();((ObjectNode)wrongCount.get("source").get("receipt")).put("mobileWidthMeasuredProfiles",1);assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,wrongCount));
        var wrongOrigin=new Context(WS,PROJECT,CONFIG,CAT,IMPORT,PLAN,90,A);assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(wrongOrigin,env));
        var wrongWorkspace=new Context(UUID.randomUUID(),PROJECT,CONFIG,CAT,IMPORT,PLAN,90,ORIGIN_HASH);assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(wrongWorkspace,env));
        var wrongId=new Context(WS,PROJECT,CONFIG,CAT,UUID.randomUUID(),PLAN,90,ORIGIN_HASH);assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(wrongId,env));
        var wrongTime=env.deepCopy();((ObjectNode)wrongTime.get("proof")).put("previewCreatedAt","2026-01-02T00:00:00Z");assertThrows(IllegalArgumentException.class,()->BrowserComparisonStoredReceiptDecoder.decode(c,wrongTime));
    }

    private static ObjectNode groupAt(ObjectNode root,int n){return (ObjectNode)root.get("groups").get(n-1);}
    private static ObjectNode desktopAt(ObjectNode root,int n){return (ObjectNode)groupAt(root,n).get("profiles").get(0);}
    private static void captures(ObjectNode root,long... micros){
        Instant base=Instant.parse("2026-01-01T00:00:00Z");
        for(int i=0;i<micros.length;i++)for(var p:groupAt(root,i+1).get("profiles"))((ObjectNode)p).put("capturedAt",stamp(base.plusNanos(micros[i]*1000)));
        root.put("capturedStartAt",stamp(base.plusNanos(Arrays.stream(micros).min().orElseThrow()*1000)));
        root.put("capturedEndAt",stamp(base.plusNanos(Arrays.stream(micros).max().orElseThrow()*1000)));
    }
    private static Outcome m23(ObjectNode raw)throws Exception{return evaluateV12("M-23",verified(raw));}
    @Test void crossPageExactPositiveAndPublicGroupShape()throws Exception{
        var v=verified(many(2,0));var o=evaluateV12("M-23",v);
        assertEquals("PARTIAL",o.verdict());assertEquals(List.of(M23_REASON),o.reasonCodes());assertEquals(List.of(1,5),ordinals(o));
        assertEquals(2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertFalse(o.authorizesMetricPass());assertFalse(o.complete());
        assertEquals(List.of("CANONICAL_INTENT_REVIEW","COMPLETE_TEMPLATE_LANGUAGE_INVENTORY","NEAR_DUPLICATE_SIMILARITY","VERIFIED_BROWSER_CAPTURE","VERIFIED_CONTENT_EXTRACTION","VERIFIED_RELEASE_CONTEXT"),o.missingSources());
        assertEquals(1,o.groups().size());var g=(CrossPageMainTextEqual)o.groups().getFirst();assertEquals(1,g.leftGroupOrdinal());assertEquals(2,g.rightGroupOrdinal());
        var projected=projectGroups(o,BrowserComparisonStoredEvaluatorTest::eid);ArrayNode persisted=J.valueToTree(projected);
        assertEquals(Set.of("kind","leftGroupOrdinal","rightGroupOrdinal","leftProfileOrdinal","rightProfileOrdinal","leftEvidenceId","rightEvidenceId","codePointCount"),fields(persisted.get(0)));
        assertEquals(projected,parsePublicGroups(persisted));
        for(String bad:List.of("leftGroupOrdinal","rightGroupOrdinal","leftProfileOrdinal","rightProfileOrdinal","codePointCount")){
            ArrayNode malformed=persisted.deepCopy();((ObjectNode)malformed.get(0)).put(bad,0);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(malformed));
        }
        var same=persisted.deepCopy();((ObjectNode)same.get(0)).put("rightEvidenceId",eid(1).toString());assertThrows(IllegalArgumentException.class,()->parsePublicGroups(same));
        var extra=persisted.deepCopy();((ObjectNode)extra.get(0)).put("groupOrdinal",1);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(extra));
        var string=persisted.deepCopy();((ObjectNode)string.get(0)).put("codePointCount","1");assertThrows(IllegalArgumentException.class,()->parsePublicGroups(string));
        assertThrows(IllegalArgumentException.class,()->evaluate("M-23",v));
        for(String prior:SUPPORTED)assertEquals(evaluate(prior,v),evaluateV12(prior,v));
    }
    @Test void crossPageEligibilityIsDesktopAndExactContextOnly()throws Exception{
        for(String key:List.of("browserVersion","releaseSha256","locale","region","contextSha256")){
            var raw=many(2,0);raw.putNull(key);noData(m23(raw),NO_WITNESS);
        }
        for(String key:List.of("mainSelectorSha256","userAgentSha256","sha256","codePointCount")){
            var raw=many(2,0);var p=desktopAt(raw,2);var t=(ObjectNode)p.get("mainText");
            switch(key){
                case "mainSelectorSha256" -> groupAt(raw,2).put(key,B);
                case "userAgentSha256" -> p.put(key,B);
                case "sha256" -> t.put(key,B);
                case "codePointCount" -> t.put(key,t.get(key).intValue()+1);
            }
            noData(m23(raw),NO_WITNESS);
        }
        for(String state:List.of("MEASURED_EMPTY","NOT_MEASURED")){
            var raw=many(2,0);var t=(ObjectNode)desktopAt(raw,2).get("mainText");t.put("state",state);
            if("MEASURED_EMPTY".equals(state))t.put("codePointCount",0).put("sha256",EMPTY);else t.putNull("codePointCount").putNull("sha256");
            noData(m23(raw),NO_WITNESS);
        }
        for(String state:List.of("NOT_CAPTURED","TIMEOUT")){
            var raw=many(2,0);var p=desktopAt(raw,2);p.put("state",state);
            for(String key:List.of("finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))p.putNull(key);
            if("NOT_CAPTURED".equals(state))p.putNull("capturedAt");noData(m23(raw),NO_WITNESS);
        }
        for(String state:List.of("NONEMPTY","EMPTY")){
            var raw=many(2,0);((ObjectNode)desktopAt(raw,2).get("mainText")).put("state",state);
            assertThrows(IllegalArgumentException.class,()->m23(raw));
        }
        var invalid=many(2,0);((ObjectNode)desktopAt(invalid,2).get("mainText")).put("sha256",EMPTY);assertThrows(IllegalArgumentException.class,()->m23(invalid));
        assertThrows(IllegalArgumentException.class,()->new Context(WS,PROJECT,CONFIG,CAT,IMPORT,PLAN,90,EMPTY));
    }
    @Test void temporalAdjacencyAfterEligibilityExactMicrosecondBoundaries()throws Exception{
        var raw=many(3,0);captures(raw,1200000000L,0L,600000000L);var o=m23(raw);
        assertEquals(List.of(1,5,9),ordinals(o));
        assertEquals(List.of(List.of(1,9),List.of(5,9)),o.groups().stream().map(WitnessGroup::ordinals).toList());
        // Equal time ties preserve ordinal; 600 seconds + 1 microsecond splits classes.
        captures(raw,0L,0L,600000001L);assertEquals(List.of(1,5),ordinals(m23(raw)));
        captures(raw,0L,600000000L,1200000000L);
        assertEquals(List.of(List.of(1,5),List.of(5,9)),m23(raw).groups().stream().map(WitnessGroup::ordinals).toList());
        // Exclude the middle record *before* adjacency, retaining the compatible end pair.
        captures(raw,0L,100000000L,600000000L);
        ((ObjectNode)desktopAt(raw,2).get("mainText")).put("state","NOT_MEASURED").putNull("sha256").putNull("codePointCount");
        assertEquals(List.of(List.of(1,9)),m23(raw).groups().stream().map(WitnessGroup::ordinals).toList());
        var atCutoff=many(2,0);assertEquals("PARTIAL",m23(atCutoff).verdict());
        var expired=verified(atCutoff,context(PLAN.plusNanos(1000),90));noData(evaluateV12("M-23",expired),SOURCE_MISSING);
        noData(evaluateV12("M-23",null),SOURCE_MISSING);
        captures(atCutoff,0L,1L);
        var fresh=verified(atCutoff,context(PLAN.plusNanos(1000),90));assertEquals("FRESH",fresh.snapshot().freshness());noData(evaluateV12("M-23",fresh),NO_WITNESS);
    }
    @Test void distinctFingerprintClassesAndFailedRootEndDoNotInventWitnesses()throws Exception{
        var raw=many(5,0);
        for(int ordinal:List.of(2,4))((ObjectNode)desktopAt(raw,ordinal).get("mainText")).put("sha256",B);
        ((ObjectNode)desktopAt(raw,5).get("mainText")).put("sha256",A);
        captures(raw,0L,3000000L,600000000L,603000000L,400000000L);
        var o=m23(raw);
        assertEquals(List.of(List.of(1,9),List.of(5,13)),o.groups().stream().map(WitnessGroup::ordinals).toList());
        assertEquals(List.of(1,5,9,13),ordinals(o));
        var failed=many(2,0);var late=(ObjectNode)groupAt(failed,2).get("profiles").get(2);
        late.put("state","TIMEOUT").put("capturedAt","2026-01-01T00:01:00Z");
        for(String key:List.of("finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))late.putNull(key);
        failed.put("capturedEndAt","2026-01-01T00:01:00Z");
        var fresh=verified(failed,context(PLAN.plusNanos(1000),90));
        assertEquals("FRESH",fresh.snapshot().freshness());noData(evaluateV12("M-23",fresh),NO_WITNESS);
    }
    @Test void fiftyDistinctProfilesAllCoveredAndNoTruncation()throws Exception{
        var v=verified(many(50,0));var o=evaluateV12("M-23",v);
        assertEquals(49,o.groups().size());assertEquals(50,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(java.util.stream.IntStream.range(0,50).map(i->i*4+1).boxed().toList(),ordinals(o));
        for(int i=0;i<49;i++)assertEquals(List.of(i*4+1,(i+1)*4+1),o.groups().get(i).ordinals());
        var union=new HashSet<>(o.evidence());union.addAll(evaluateV12("M-19",v).evidence());union.addAll(evaluateV12("M-25",v).evidence());union.addAll(evaluateV12("M-18",v).evidence());assertEquals(200,union.size());
    }
}
