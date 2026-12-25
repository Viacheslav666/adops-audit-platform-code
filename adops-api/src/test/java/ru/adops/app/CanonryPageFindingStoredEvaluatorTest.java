package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.time.*;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.CanonryPageFindingStoredEvaluator.*;

/** Synthetic local retained records only. No provider/site requests. */
class CanonryPageFindingStoredEvaluatorTest {
    private static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CFG=new UUID(0,3),IMPORT=new UUID(0,4),CONNECTOR=new UUID(0,5);
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),DOMAIN="audit.example.com";
    private static final Instant PLAN=Instant.parse("2026-02-01T00:00:00Z"),OBS=PLAN.minusSeconds(30*86400L),START=PLAN.minusSeconds(60),END=START.plusSeconds(5);
    private static final ObjectMapper J=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static final String[] AGENT={"agent-skill-exposure.schema-action.partial","agent-skill-exposure.forms.partial","agent-skill-exposure.forms.weak"};
    private static final String[] AUTHOR={"eeat-signals.author.missing","eeat-signals.author.no-credentials","eeat-signals.author-meta.missing","eeat-signals.trust-links.missing"};
    private static final String DIRECT="content-extractability.direct-answer.none";
    private static String h(int n){return String.format("%064x",n);}
    private static Page page(int n,String url,boolean same,String fetch,Integer http,String audit){return new Page(h(n),url,same,fetch,http,"indexable",audit,85.0,true,"healthy",null,false);}
    private static Page page(int n){return page(n,h(1000+n),true,"html",200,"success");}
    private static Issue issue(String code,List<String> examples){
        var type=code.endsWith(".weak")||code.endsWith(".missing")?FindingType.MISSING:FindingType.INFO;
        return new Issue(stableId(code),true,code,IssueSource.PAGE_FINDING,null,code.substring(0,code.indexOf('.')),type,type==FindingType.MISSING?Disposition.ACTIONABLE:Disposition.INFORMATIONAL,examples.size(),examples,false);
    }
    private static Receipt receipt(List<Page> pages,List<Issue> issues,Instant observed,String engine){
        var src=new ArrayList<SourceEvidence>();int i=0;
        for(var endpoint:List.of(Endpoint.PROJECT,Endpoint.SCORE,Endpoint.CRAWL,Endpoint.PAGES,Endpoint.ISSUES,Endpoint.PROJECT_RECHECK))
            src.add(new SourceEvidence(endpoint,A,B,200,START.plusMillis(++i*100)));
        var score=new Score(true,85.0,observed==null?OBS:observed,10,10,0,0,true);
        var crawl=new Crawl(true,true,"complete",true,"2.0",engine,10,10,10,4,(long)pages.size());
        var ic=new IssueCoverage(IssueState.AVAILABLE,EvidenceState.AVAILABLE,EvidenceState.AVAILABLE,10,10,0,0,C,observed);
        if(observed==null)ic=new IssueCoverage(IssueState.PARTIAL,EvidenceState.PARTIAL,EvidenceState.UNAVAILABLE,10,8,2,0,null,null);
        return new Receipt(WS,PROJECT,CONNECTOR,IMPORT,"v7.200.0","canonry-readiness-v1","provider-1","fixture","run-1",RunStatus.COMPLETED,END,score,crawl,
            new ListCoverage(CoverageState.COMPLETE_RETAINED,(long)pages.size(),pages.size()),pages,new ListCoverage(CoverageState.COMPLETE_RETAINED,(long)issues.size(),issues.size()),ic,issues,src);
    }
    private static ObjectNode envelope(Receipt r,Instant observation,String basis,String freshness){
        var env=J.createObjectNode();var s=env.putObject("source");s.put("source",SOURCE).put("importId",IMPORT.toString()).put("configVersionId",CFG.toString()).put("sourceVersion","v7.200.0").put("normalizerRevision","canonry-readiness-v1").put("bindingRevision",A).put("normalizedSha256",B)
            .put("importedAt",MICRO.format(END.plusSeconds(2))).put("ageBasis",basis).put("freshness",freshness);
        if(observation==null)s.putNull("observationAt");else s.put("observationAt",MICRO.format(observation));
        env.set("receipt",J.valueToTree(r));var p=env.putObject("proof");
        p.put("connectorId",CONNECTOR.toString()).put("providerProjectId","provider-1").put("providerProjectName","fixture").put("providerRunId","run-1").put("expectedDomain",DOMAIN)
            .put("bindingSha256",A).put("requestSha256",C).put("createdAt",MICRO.format(START.minusSeconds(1))).put("startedAt",MICRO.format(START)).put("recordedAt",MICRO.format(END.plusSeconds(1))).put("finishedAt",MICRO.format(END.plusSeconds(2))).put("attempt",1);
        return env;
    }
    private static Context context(int days){return new Context(WS,PROJECT,CFG,IMPORT,PLAN,days,DOMAIN);}
    private static Verified verified(Receipt r){return CanonryPageFindingStoredReceiptDecoder.decode(context(90),envelope(r,OBS,"CANONRY_SCORE","FRESH"));}
    private static void noData(Outcome o,String reason){assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertTrue(o.evidence().isEmpty());assertTrue(o.groups().isEmpty());assertEquals(0,o.matchedEvidenceCount());assertFalse(o.authorizesMetricPass());assertFalse(o.complete());}
    private static UUID eid(Ref r){return new UUID(0,r.ordinal()+("ISSUE".equals(r.kind())?0:1000));}
    @Test void literalLabelsAndSharedIssuePagePairs(){
        var pages=List.of(page(1),page(2));var issues=new ArrayList<Issue>();
        for(String code:AGENT)issues.add(issue(code,List.of(h(1001),h(1002))));
        for(String code:AUTHOR)issues.add(issue(code,List.of(h(1001),h(1002))));
        issues.add(issue(DIRECT,List.of(h(1001),h(1002))));
        var v=verified(receipt(pages,issues,OBS,"8.2.0"));
        for(String rule:SUPPORTED){
            var o=evaluate(rule,v);assertEquals("PARTIAL",o.verdict());assertEquals("COMPLETED",o.status());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
            int n=rule.equals("M-76")?3:rule.equals("F-12")?4:1;assertEquals(n*2,o.groups().size());assertEquals(n+2,o.evidence().size());assertEquals(n+2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
            var projected=projectGroups(o,CanonryPageFindingStoredEvaluatorTest::eid);JsonNode group=J.valueToTree(projected.getFirst());assertEquals(11,group.size());assertEquals(KIND,group.get("kind").textValue());assertEquals(OBS.toString(),group.get("observedAt").textValue());
            assertEquals(projected,parsePublicGroups(J.valueToTree(projected),rule));
            var bad=J.<JsonNode>valueToTree(projected);((ObjectNode)bad.get(0)).put("extra",1);assertThrows(IllegalArgumentException.class,()->parsePublicGroups(bad,rule));
        }
    }
    @Test void exactStableHashAndMalformedKnownLabelBeforeStale(){
        // Independent expected SHA256("page-issue:"+SHA256(compact ASCII JSON tuple)).
        assertEquals("d7a83618177d2a20adaf0fd9f0c74514f538c7a46c2028bced1ca75ce6120301",stableId(AGENT[0]));
        var rows=List.of(issue(AGENT[0],List.of(h(1001))));
        var r=receipt(List.of(page(1)),rows,OBS,"8.2.0");var original=envelope(r,OBS,"CANONRY_SCORE","FRESH");
        for(String field:List.of("idSha256","factorId","findingType","disposition","stableIdentity","severity","examplesTruncated")){
            var env=original.deepCopy();var node=(ObjectNode)env.get("receipt").get("issues").get(0);
            switch(field){case "idSha256"->node.put(field,A);case "factorId"->node.put(field,"eeat-signals");case "findingType"->node.put(field,"MISSING");case "disposition"->node.put(field,"ADVISORY");case "severity"->node.put(field,"WARNING");case "stableIdentity"->node.put(field,false);case "examplesTruncated"->node.put(field,true);}
            assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(90),env));
        }
        var stale=envelope(receipt(List.of(page(1)),rows,OBS.minusSeconds(1),"8.2.0"),OBS.minusSeconds(1),"CANONRY_SCORE","STALE");
        ((ObjectNode)stale.get("receipt").get("issues").get(0)).put("stableIdentity",false);
        assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(30),stale));
        var cross=original.deepCopy();((ObjectNode)cross.get("receipt").get("issues").get(0)).put("source","CROSS_PAGE");noData(evaluate("M-76",CanonryPageFindingStoredReceiptDecoder.decode(context(90),cross)),NO_WITNESS);
    }
    @Test void onlyUniqueScopedSuccessfulHttp200Pages(){
        var pages=List.of(page(1),page(2,h(1002),false,"html",200,"success"),page(3,h(1003),true,"html",200,"audited"),
            page(4,h(1004),true,"fetched",200,"success"),page(5,h(1005),true,"html",404,"success"),page(6,h(1006),true,"html",200,"success"),page(7,h(1006),false,"html",200,"success"));
        var issues=List.of(issue(AGENT[0],List.of(h(1001),h(1002),h(1003))),issue(AGENT[1],List.of(h(1004),h(1005),h(1006))),issue(AGENT[2],List.of(h(1001),h(1001),h(9999))));
        var o=evaluate("M-76",verified(receipt(pages,issues,OBS,"8.2.0")));
        assertEquals(List.of(new Ref("ISSUE",1),new Ref("PAGE",1)),o.evidence());assertEquals(1,o.groups().size());assertEquals(1,o.groups().getFirst().exampleOrdinal());
    }
    @Test void exactNanosecondThresholdAndHistoricalEngineNoData(){
        var pages=List.of(page(1));var issues=List.of(issue(DIRECT,List.of(h(1001))));
        var before=receipt(pages,issues,OBS.minusNanos(1),"8.2.0");
        var v=CanonryPageFindingStoredReceiptDecoder.decode(context(90),envelope(before,OBS,"CANONRY_SCORE","FRESH"));noData(evaluate("N-43",v),SOURCE_MISSING);
        assertEquals("PARTIAL",evaluate("N-43",verified(receipt(pages,issues,OBS,"8.2.0"))).verdict());
        noData(evaluate("N-43",verified(receipt(pages,issues,OBS,"8.0.0"))),SOURCE_MISSING);
        noData(evaluate("N-43",verified(receipt(pages,issues,null,"8.2.0"))),SOURCE_MISSING);
        noData(evaluate("N-43",null),SOURCE_MISSING);
        var wrong=envelope(receipt(pages,issues,OBS,"8.2.0"),OBS,"CANONRY_SCORE","FRESH");
        ((ObjectNode)wrong.get("receipt").get("issueCoverage")).put("observedAt",START.plusMillis(500).plusNanos(1).toString());
        assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(90),wrong));
    }
    @Test void exactCapsAllMatchesAndAuthorityShape(){
        var pages=new ArrayList<Page>();for(int i=1;i<=24;i++)pages.add(page(i));
        var rows=new ArrayList<Issue>();var codes=new ArrayList<String>();codes.addAll(List.of(AGENT));codes.addAll(List.of(AUTHOR));codes.add(DIRECT);
        for(int i=0;i<codes.size();i++)rows.add(issue(codes.get(i),List.of(h(1001+i*3),h(1002+i*3),h(1003+i*3))));
        var r=receipt(pages,rows,OBS,"8.2.0");var v=verified(r);
        for(String rule:SUPPORTED){var o=evaluate(rule,v);int pairs=rule.equals("M-76")?9:rule.equals("F-12")?12:3;assertEquals(pairs,o.groups().size());assertEquals(pairs+pairs/3,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());}
        var raw=envelope(r,OBS,"CANONRY_SCORE","FRESH");var extra=raw.deepCopy();((ObjectNode)extra.get("proof")).put("extra",true);
        assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(90),extra));
        var wrong=raw.deepCopy();((ObjectNode)wrong.get("receipt")).put("runId",UUID.randomUUID().toString());
        assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(90),wrong));
        var time=raw.deepCopy();((ObjectNode)time.get("source")).put("observationAt",MICRO.format(OBS.plusNanos(1000)));
        assertThrows(IllegalArgumentException.class,()->CanonryPageFindingStoredReceiptDecoder.decode(context(90),time));
    }
}
