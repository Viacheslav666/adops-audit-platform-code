package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParser.*;
import ru.adops.app.connector.serp.SerpAdvancedReportParserTest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.SerpAdvancedStoredEvaluator.*;

/** All fixtures are local synthetic V045 masked bytes, not provider acquisitions. */
class SerpAdvancedStoredEvaluatorTest {
    private static final ObjectMapper J=new ObjectMapper();
    private static final UUID WS=SerpAdvancedReportParserTest.WS,PROJECT=SerpAdvancedReportParserTest.PROJECT,CONFIG=SerpAdvancedReportParserTest.CONFIG,
        PREVIEW=SerpAdvancedReportParserTest.RECEIPT_ID,IMPORT=new UUID(0,5);
    private static final Instant PARSED=SerpAdvancedReportParserTest.PARSED,PREVIEW_AT=PARSED.plusSeconds(5),IMPORTED=PREVIEW_AT.plusSeconds(60),PLAN=Instant.parse("2026-01-31T00:00:00Z");
    private static final String ORIGIN="https://example.com",ORIGIN_HASH=SerpAdvancedReportParser.shaUtf8(ORIGIN),HOST_HASH=SerpAdvancedReportParser.shaUtf8("example.com"),A="a".repeat(64),B="b".repeat(64);
    private static final SerpAdvancedReportParser.Binding BINDING=new SerpAdvancedReportParser.Binding(WS,PROJECT,CONFIG,SerpAdvancedReportParser.CATALOG,ORIGIN);
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(SerpAdvancedReportParserTest.fixtureBytes());}
    private static Context context(Instant planAt,int maxAge){return new Context(WS,PROJECT,CONFIG,SerpAdvancedReportParser.CATALOG,IMPORT,planAt,maxAge,ORIGIN_HASH,HOST_HASH);}
    private static Receipt receipt(ObjectNode raw)throws Exception{return SerpAdvancedReportParser.parse(BINDING,PREVIEW,PARSED,J.writeValueAsBytes(raw));}
    private static String stamp(Instant at){return SerpAdvancedReportParser.timestamp(at);}
    private static ObjectNode envelope(Receipt r,Context c){
        ObjectNode env=J.createObjectNode();ObjectNode s=env.putObject("source");
        s.put("source",SOURCE);s.put("importId",c.importId().toString());s.put("configVersionId",c.configVersionId().toString());
        s.put("sourceVersion",r.sourceVersion());s.put("normalizerRevision",r.normalizerRevision());s.put("bindingRevision",r.bindingRevision());
        s.put("normalizedSha256",r.normalizedSha256());s.put("importedAt",stamp(IMPORTED));s.put("observationAt",stamp(Instant.parse(r.observedAt())));s.put("ageBasis",AGE_BASIS);
        s.put("freshness",Instant.parse(r.observedAt()).isBefore(c.threshold())?"STALE":"FRESH");s.put("sourceTrust",r.sourceTrust());s.put("declaredProjectHostSha256",HOST_HASH);
        s.set("receipt",SerpAdvancedReportParser.summary(r));env.set("receipt",J.valueToTree(r));
        ObjectNode proof=env.putObject("proof");proof.put("previewId",r.receiptId().toString());proof.put("previewCreatedAt",stamp(PREVIEW_AT));proof.put("previewExpiresAt",stamp(PREVIEW_AT.plusSeconds(900)));
        String hash=SerpAdvancedReportParser.previewHash(r,"owner-é",PREVIEW_AT,PREVIEW_AT.plusSeconds(900));
        proof.put("previewHash",hash);proof.put("importCreatedAt",stamp(IMPORTED));proof.put("requestSha256",SerpAdvancedReportParser.confirmHash(WS,PROJECT,"owner-é","fixture-key-12345678",PREVIEW,hash));
        return env;
    }
    private static Verified verified(ObjectNode raw,Context c)throws Exception{return SerpAdvancedStoredReceiptDecoder.decode(c,envelope(receipt(raw),c));}
    private static Verified verified(ObjectNode raw)throws Exception{return verified(raw,context(PLAN,90));}
    private static List<Integer> ordinals(Outcome o){return o.evidence().stream().map(Ref::ordinal).toList();}
    private static UUID eid(int ordinal){return new UUID(0,ordinal);}
    private static Set<String> fields(JsonNode n){var result=new HashSet<String>();n.fieldNames().forEachRemaining(result::add);return result;}
    private static void noData(Outcome o,String reason){
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertTrue(o.evidence().isEmpty());assertTrue(o.groups().isEmpty());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
    }
    private static ObjectNode item(ObjectNode root,int index){return (ObjectNode)root.get("items").get(index);}
    private static ObjectNode usableUrl(String host){ObjectNode u=J.createObjectNode();u.put("state","USABLE").put("urlSha256",A).put("hostSha256",host);return u;}
    private static ObjectNode unavailableUrl(){ObjectNode u=J.createObjectNode();u.put("state","UNAVAILABLE").putNull("urlSha256").putNull("hostSha256");return u;}
    @Test void denseIndexAllRowsAndThreeExactTypedPaths()throws Exception{
        var raw=fixture();var v=verified(raw);assertEquals(14,J.valueToTree(v.snapshot()).size());assertEquals(37,v.snapshot().receipt().size());assertFalse(v.snapshot().receipt().has("items"));
        assertEquals(v.snapshot(),SerpAdvancedStoredReceiptDecoder.snapshot(J.valueToTree(v.snapshot())));
        assertEquals(List.of("BLOCK","BLOCK","BLOCK","QUESTION","BLOCK","REFERENCE","REFERENCE","REFERENCE"),v.rows().stream().map(row->J.valueToTree(row).get("rowKind").textValue()).toList());
        for(int ordinal=1;ordinal<=8;ordinal++){var r=evidence(v,ordinal);assertEquals(ordinal,r.flatOrdinal());assertEquals(r,parseRow(J.valueToTree(r)));}
        var block=(BlockRow)evidence(v,5);assertEquals("AI_OVERVIEW",block.block().type());assertEquals(new AioSummary(true,"UNAVAILABLE","ARRAY_RETAINED",1,1,"ARRAY_RETAINED",1,0),block.block().detailsSummary());
        noData(evaluate("N-44",v),NO_WITNESS); // Organic rank1 and unsafe snippet are not positive.
        item(raw,1).set("url",usableUrl(HOST_HASH));v=verified(raw);
        var featured=evaluate("N-44",v);assertEquals(List.of(2),ordinals(featured));assertEquals(List.of(N44_REASON),featured.reasonCodes());assertEquals(List.of(new FeaturedGroup(3,2,v.receipt().observedAt(),true)),featured.groups());
        var paa=evaluate("N-45",v);assertEquals(List.of(3,4),ordinals(paa));assertEquals(List.of(new QuestionGroup(4,2,3,4,v.receipt().observedAt(),2,1,1)),paa.groups());
        var aio=evaluate("N-46",v);assertEquals(List.of(5,6,7,8),ordinals(aio));assertEquals(3,aio.groups().size());assertEquals(4,aio.matchedEvidenceCount());assertEquals(0,aio.omittedEvidenceCount());
        assertEquals(List.of(new ReferenceGroup(5,"TOP_LEVEL",null,1,5,6,v.receipt().observedAt(),true),new ReferenceGroup(5,"DIRECT_ELEMENT",2,1,5,7,v.receipt().observedAt(),true),new ReferenceGroup(5,"DIRECT_ELEMENT",2,3,5,8,v.receipt().observedAt(),true)),aio.groups());
        for(String rule:SUPPORTED){
            var o=evaluate(rule,v);assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
            var projected=projectGroups(o,SerpAdvancedStoredEvaluatorTest::eid);ArrayNode persisted=J.valueToTree(projected);assertEquals(projected,parsePublicGroups(persisted,rule));
            assertEquals("N-44".equals(rule)?5:9,persisted.get(0).size());var extra=persisted.deepCopy();((ObjectNode)extra.get(0)).put("extra",1);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(extra,rule));
        }
        var thirdParty=fixture();item(thirdParty,1).set("url",usableUrl(B));var g=(FeaturedGroup)evaluate("N-44",verified(thirdParty)).groups().getFirst();assertFalse(g.declaredProjectHostHashMatch());
    }
    @Test void questionOnlyAndReferenceLocationsUnusableAndListedOnly()throws Exception{
        var raw=fixture();var q=(ObjectNode)item(raw,2).get("details").get("questions").get(0);q.put("expandedState","NOT_AVAILABLE");q.putArray("answers");q.put("otherExpandedCount",0);
        var aio=(ObjectNode)item(raw,3).get("details");((ObjectNode)aio.get("references").get(0)).set("url",unavailableUrl());
        var refs=aio.get("elements").get(0).get("references");((ObjectNode)refs.get(0)).set("url",unavailableUrl());((ObjectNode)refs.get(1)).set("url",usableUrl(B));
        var v=verified(raw);assertEquals(List.of(3,4),ordinals(evaluate("N-45",v)));assertEquals(List.of(new QuestionGroup(4,2,3,4,v.receipt().observedAt(),0,0,0)),evaluate("N-45",v).groups());
        var result=evaluate("N-46",v);assertEquals(List.of(5,8),ordinals(result));assertEquals(List.of(new ReferenceGroup(5,"DIRECT_ELEMENT",2,3,5,8,v.receipt().observedAt(),false)),result.groups());
        assertEquals("UNAVAILABLE",((ReferenceRow)evidence(v,6)).reference().url().state());assertEquals("UNAVAILABLE",((ReferenceRow)evidence(v,7)).reference().url().state());
        ((ObjectNode)refs.get(1)).set("url",unavailableUrl());noData(evaluate("N-46",verified(raw)),NO_WITNESS);
        raw.put("nativeItemsState","NOT_AVAILABLE").put("nativeItemsCount",0);raw.putArray("items");v=verified(raw);
        for(String rule:SUPPORTED)noData(evaluate(rule,v),NO_WITNESS);
        assertTrue(v.rows().isEmpty());assertTrue(v.receipt().typeSummary().stream().allMatch(TypeSummary::listed));
    }
    private static ObjectNode manyPaa(int... counts)throws Exception{
        var raw=fixture();var base=item(raw,2).deepCopy();var q0=((ObjectNode)base.get("details").get("questions").get(0)).deepCopy();
        q0.put("expandedState","NOT_AVAILABLE");q0.putArray("answers");q0.put("otherExpandedCount",0);var items=raw.putArray("items");raw.put("nativeItemsCount",counts.length);
        for(int i=0;i<counts.length;i++){var b=base.deepCopy();b.put("itemOrdinal",i+1);var d=(ObjectNode)b.get("details");d.put("otherChildCount",0);var questions=d.putArray("questions");
            for(int j=1;j<=counts[i];j++){var q=q0.deepCopy();q.put("questionOrdinal",j);questions.add(q);}items.add(b);}
        return raw;
    }
    @Test void wholePrefixExactNinetyNineOrOneHundredAndLargeMatchedCount()throws Exception{
        var stop=evaluate("N-45",verified(manyPaa(30,30,30,5,1)));assertEquals(99,stop.evidence().size());assertEquals(95,stop.groups().size());assertEquals(101,stop.matchedEvidenceCount());assertEquals(2,stop.omittedEvidenceCount());
        var fill=evaluate("N-45",verified(manyPaa(30,30,30,6,1)));assertEquals(100,fill.evidence().size());assertEquals(96,fill.groups().size());assertEquals(102,fill.matchedEvidenceCount());assertEquals(2,fill.omittedEvidenceCount());
        int[] counts=new int[90];Arrays.fill(counts,30);var huge=manyPaa(counts);assertTrue(J.writeValueAsBytes(huge).length<=SerpAdvancedReportParser.MAX_FILE_BYTES);
        var v=verified(huge);var o=evaluate("N-45",v);assertEquals(2790,v.rows().size());assertEquals(2790,o.matchedEvidenceCount());assertEquals(100,o.evidence().size());assertEquals(2690,o.omittedEvidenceCount());assertEquals(96,o.groups().size());
        // Equal question SHA is a repeated retained occurrence by original ordinal, not one deduplicated question.
        assertEquals(1,((QuestionRow)evidence(v,2)).question().questionOrdinal());assertEquals(30,((QuestionRow)evidence(v,31)).question().questionOrdinal());assertEquals(2,((BlockRow)evidence(v,32)).itemOrdinal());
    }
    private static ObjectNode manyAio(int... counts)throws Exception{
        var raw=fixture();var base=item(raw,3).deepCopy();var e0=((ObjectNode)base.get("details").get("elements").get(0)).deepCopy();
        var ref0=((ObjectNode)base.get("details").get("references").get(0)).deepCopy();
        var items=raw.putArray("items");raw.put("nativeItemsCount",counts.length);
        for(int i=0;i<counts.length;i++){var b=base.deepCopy();b.put("itemOrdinal",i+1);var d=(ObjectNode)b.get("details");d.put("otherElementCount",0).put("otherReferenceCount",0);
            var top=d.putArray("references");int n=counts[i],t=Math.min(n,50);for(int j=1;j<=t;j++){var r=ref0.deepCopy();r.put("referenceOrdinal",j);top.add(r);}n-=t;
            var elements=d.putArray("elements");int e=0;while(n>0){var el=e0.deepCopy();el.put("elementOrdinal",++e).put("otherReferenceCount",0);var refs=el.putArray("references");int k=Math.min(n,50);for(int j=1;j<=k;j++){var r=ref0.deepCopy();r.put("referenceOrdinal",j);refs.add(r);}n-=k;elements.add(el);}items.add(b);}
        return raw;
    }
    @Test void aioAtomicPrefixAndCapAcrossParentBoundary()throws Exception{
        var a=evaluate("N-46",verified(manyAio(98,1)));assertEquals(99,a.evidence().size());assertEquals(98,a.groups().size());assertEquals(101,a.matchedEvidenceCount());assertEquals(2,a.omittedEvidenceCount());
        var b=evaluate("N-46",verified(manyAio(99,1)));assertEquals(100,b.evidence().size());assertEquals(99,b.groups().size());assertEquals(102,b.matchedEvidenceCount());assertEquals(2,b.omittedEvidenceCount());
        assertEquals(50,((ReferenceGroup)b.groups().get(49)).referenceOrdinal());assertEquals("TOP_LEVEL",((ReferenceGroup)b.groups().get(49)).referenceLocation());
        assertEquals(1,((ReferenceGroup)b.groups().get(50)).referenceOrdinal());assertEquals("DIRECT_ELEMENT",((ReferenceGroup)b.groups().get(50)).referenceLocation());
    }
    @Test void sourceIdentityDatesAndExplicitNoSourceBeforePositive()throws Exception{
        var c=context(PLAN,90);var r=receipt(fixture());var env=envelope(r,c);var v=SerpAdvancedStoredReceiptDecoder.decode(c,env);
        var detached=v.snapshot().receipt();((ObjectNode)detached).put("querySha256",A);assertEquals(r.querySha256(),v.snapshot().receipt().get("querySha256").textValue());
        for(String rule:SUPPORTED){noData(evaluate(rule,null),SOURCE_MISSING);noData(evaluate(rule,verified(fixture(),context(PLAN.plusNanos(1000),90))),SOURCE_MISSING);}
        var wrong=env.deepCopy();((ObjectNode)wrong.get("source")).put("declaredProjectHostSha256",A);assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,wrong));
        var stale=env.deepCopy();((ObjectNode)stale.get("source")).put("freshness","STALE");assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,stale));
        var bad=env.deepCopy();((ObjectNode)bad.get("proof")).put("previewExpiresAt",stamp(PREVIEW_AT.plusSeconds(901)));assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,bad));
        var forged=env.deepCopy();((ObjectNode)forged.get("source").get("receipt").get("counts")).put("retainedItems",3);assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,forged));
        var badBinding=env.deepCopy();((ObjectNode)badBinding.get("receipt")).put("querySha256",A);assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,badBinding));
        var raw=fixture();raw.put("observedAt","2026-01-02T00:00:01Z");assertEquals("PARTIAL",evaluate("N-45",verified(raw)).verdict()); // parsedAt need not follow observation if preview does.
        raw.put("observedAt","2026-01-02T00:00:06Z");assertThrows(IllegalArgumentException.class,()->verified(raw));
    }
    @Test void exactRowAndGroupDiscriminators()throws Exception{
        var v=verified(fixture());ObjectNode row=J.valueToTree(evidence(v,6));row.putNull("elementOrdinal");row.put("elementTextState","EMPTY");assertThrows(IllegalArgumentException.class,()->parseRow(row));
        var q=evaluate("N-45",v);ArrayNode groups=J.valueToTree(projectGroups(q,SerpAdvancedStoredEvaluatorTest::eid));
        var bad=groups.deepCopy();((ObjectNode)bad.get(0)).put("declaredProjectHostMatchedAnswerCount",2);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(bad,"N-45"));
        assertThrows(IllegalArgumentException.class,()->parsePublicGroups(groups,"N-46"));assertThrows(IllegalArgumentException.class,()->projectGroups(q,n->eid(1)));
    }

    @Test void v15DirectOrganicObservationsPreserveOriginalPositionsAndDuplicateUrlOccurrences()throws Exception{
        var raw=fixture();var first=item(raw,0);
        first.put("rankGroup",2).put("rankAbsolute",7).put("page",2).put("position","RIGHT");
        item(raw,1).set("url",usableUrl(HOST_HASH)); // Own-host feature is never an organic position.
        var items=(ArrayNode)raw.get("items");var duplicate=first.deepCopy();
        duplicate.put("itemOrdinal",6).put("rankGroup",9).put("rankAbsolute",17).put("page",3).put("position","LEFT");
        items.add(duplicate);
        var wrong=first.deepCopy();wrong.put("itemOrdinal",7);wrong.set("url",usableUrl(SerpAdvancedReportParser.shaUtf8("www.example.com")));items.add(wrong);
        var third=first.deepCopy();third.put("itemOrdinal",8);third.set("url",usableUrl(B));items.add(third);
        var unsafe=first.deepCopy();unsafe.put("itemOrdinal",9);unsafe.set("url",unavailableUrl().put("state","UNSAFE_OR_UNSUPPORTED"));items.add(unsafe);
        var unavailable=first.deepCopy();unavailable.put("itemOrdinal",10);unavailable.set("url",unavailableUrl());items.add(unavailable);
        raw.put("nativeItemsCount",10);
        var v=verified(raw);var o=evaluateV15("S-12",v);
        assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of(S12_REASON),o.reasonCodes());assertEquals(List.of("COMPETITOR_SET_AND_RANK_HISTORY","FIXED_CORE_AND_COMPARABLE_DEPTH","INDEPENDENT_QUERY_MARKET_VERIFICATION","MONITORING_CADENCE"),o.missingSources());
        assertEquals(List.of(1,9),ordinals(o));assertEquals(2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.groups().isEmpty());
        var a=(BlockRow)evidence(v,1);var b=(BlockRow)evidence(v,9);
        assertEquals(1,a.itemOrdinal());assertEquals(6,b.itemOrdinal());assertEquals(a.block().url().urlSha256(),b.block().url().urlSha256());
        assertEquals(2,a.block().rankGroup());assertEquals(7,a.block().rankAbsolute());assertEquals(2,a.block().page());assertEquals("RIGHT",a.block().position());
        assertEquals(9,b.block().rankGroup());assertEquals(17,b.block().rankAbsolute());assertEquals(3,b.block().page());assertEquals("LEFT",b.block().position());
        assertNull(a.block().detailsSummary());assertEquals(a,parseRow(J.valueToTree(a)));
        assertThrows(IllegalArgumentException.class,()->evaluate("S-12",v));
        assertThrows(IllegalArgumentException.class,()->parsePublicGroups(J.createArrayNode(),"S-12"));
        for(String rule:SUPPORTED)assertEquals(evaluate(rule,v),evaluateV15(rule,v));
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",o.reasonCodes(),o.missingSources(),List.of(o.evidence().getLast(),o.evidence().getFirst()),2,0,List.of()));
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",o.reasonCodes(),o.missingSources(),List.of(o.evidence().getFirst(),o.evidence().getFirst()),2,0,List.of()));
    }
    @Test void v15MissingStaleCorrectionAndNoOrganicPrecedence()throws Exception{
        var raw=fixture();raw.put("spellState","CORRECTION_REPORTED").put("correctionType","SHOWING_RESULTS_FOR").put("correctedQuerySha256",A);
        var missing=evaluateV15("S-12",null);noData(missing,S12_FRESH);assertTrue(missing.missingSources().contains("FRESH_COMPATIBLE_SERP_REPORT"));
        var stale=evaluateV15("S-12",verified(raw,context(PLAN.plusNanos(1000),90)));assertEquals(missing,stale);
        var corrected=evaluateV15("S-12",verified(raw));noData(corrected,S12_CORRECTED);assertEquals(List.of("COMPETITOR_SET_AND_RANK_HISTORY","FIXED_CORE_AND_COMPARABLE_DEPTH","INDEPENDENT_QUERY_MARKET_VERIFICATION","MONITORING_CADENCE","UNCORRECTED_REPORTED_QUERY_CONTEXT"),corrected.missingSources());
        raw.put("spellState","NONE_REPORTED").putNull("correctionType").putNull("correctedQuerySha256");
        var c=context(PLAN,90);assertEquals("PARTIAL",evaluateV15("S-12",verified(raw,c)).verdict()); // Inclusive 30-day observation cutoff.
        assertEquals(missing,evaluateV15("S-12",verified(raw,context(PLAN,29))));
        item(raw,0).set("url",usableUrl(B));item(raw,1).set("url",usableUrl(HOST_HASH));
        var none=evaluateV15("S-12",verified(raw));noData(none,S12_NO_POSITION);
        assertEquals(List.of("COMPETITOR_SET_AND_RANK_HISTORY","FIXED_CORE_AND_COMPARABLE_DEPTH","INDEPENDENT_QUERY_MARKET_VERIFICATION","MONITORING_CADENCE","RETAINED_DECLARED_PROJECT_ORGANIC_POSITION"),none.missingSources());
        raw.put("nativeItemsState","NOT_AVAILABLE").put("nativeItemsCount",0);raw.putArray("items");assertEquals(none,evaluateV15("S-12",verified(raw)));
        var forged=envelope(receipt(fixture()),c);((ObjectNode)forged.get("source")).put("declaredProjectHostSha256",A);
        assertThrows(IllegalArgumentException.class,()->SerpAdvancedStoredReceiptDecoder.decode(c,forged));
    }
    @Test void v15AllHundredOriginalOrganicRowsWithoutTruncation()throws Exception{
        var raw=fixture();var template=item(raw,0).deepCopy();var items=raw.putArray("items");raw.put("nativeItemsCount",100);
        for(int i=1;i<=100;i++){var copy=template.deepCopy();copy.put("itemOrdinal",i);items.add(copy);}
        var o=evaluateV15("S-12",verified(raw));assertEquals(java.util.stream.IntStream.rangeClosed(1,100).boxed().toList(),ordinals(o));assertEquals(100,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertTrue(o.groups().isEmpty());
    }
}
