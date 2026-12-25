package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;

class StoredImportEvaluatorTest {
    private static final UUID PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID();
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final ObjectMapper J=new ObjectMapper();
    private static final String A="a".repeat(64),B="b".repeat(64);
    private static SourceData source(String name,String freshness,ObjectNode receipt){
        String[] v=switch(name){
            case "OPENSEO" -> new String[]{"v0.1.37","openseo-stored-audit-v1","AUDIT_COMPLETED"};
            case "CRAWLSEO" -> new String[]{"v0.4.0","crawlseo-issues-v1","CRAWL_FINISHED"};
            case "CANONRY" -> new String[]{"v7.200.0","canonry-readiness-v1","CANONRY_SCORE"};
            default -> new String[]{"v0.8.2","elmo-run-v2-relative-sha","ELMO_RUN"};};
        UUID id=UUID.randomUUID();receipt.put("projectId",PROJECT.toString()).put("sourceVersion",v[0]);
        receipt.put(name.equals("CRAWLSEO")?"importId":"runId",id.toString()).put(name.equals("CRAWLSEO")?"normalizerRevision":"revision",v[1]);
        return new SourceData(new SourceSnapshot(name,id,CONFIG,v[0],v[1],A,B,NOW,"UNKNOWN".equals(freshness)?null:NOW.minusSeconds("STALE".equals(freshness)?10000000:60),v[2],freshness),receipt);
    }
    private static ObjectNode open(){
        var x=J.createObjectNode();x.putObject("metadata").put("status","COMPLETED");x.putArray("pages");x.putArray("issues");x.putArray("crawlStopTypes");
        x.putObject("pagesCoverage").put("state","COMPLETE_RETAINED");x.putObject("issuesCoverage").put("state","COMPLETE_RETAINED");return x;
    }
    private static ObjectNode crawl(){var x=J.createObjectNode();x.putArray("issues");x.put("coverage","COMPLETE_VISIBLE_ISSUE_LIST");return x;}
    private static ObjectNode canon(){
        var x=J.createObjectNode().put("runStatus","COMPLETED");x.putArray("pages");x.putObject("score").put("hasData",true);
        x.putObject("crawl").put("hasCrawlData",true).put("complete",true);x.putObject("pageCoverage").put("state","COMPLETE_RETAINED");x.putObject("issueListCoverage").put("state","COMPLETE_RETAINED");return x;
    }
    private static ObjectNode elmo(){var x=J.createObjectNode();x.putObject("observation");return x;}
    private static ObjectNode page(ObjectNode receipt,String url,boolean same,int code,String fetch,long h1){
        return receipt.withArray("pages").addObject().put("urlSha256",url).put("sameDomain",same).put("statusCode",code).put("fetchClass",fetch)
            .put("indexable",true).put("h1Count",h1).put("imagesMissingAlt",0).put("missingTitle",false).put("hasTitle",true).put("hasMetaDescription",true);
    }
    private static void issue(ObjectNode receipt,String provider,String url,boolean same,String type){
        receipt.withArray("issues").addObject().put("urlSha256",url).put("sameDomain",same).put(provider.equals("CRAWLSEO")?"type":"issueType",type);
    }
    private static Map<String,Outcome> evaluate(List<String> rules,List<String> important,SourceData... data){
        var sources=List.of(data);
        var plan=new Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",A,NOW,NOW.plusSeconds(900),rules,sources.stream().map(SourceData::source).toList(),30,important,
            rules.stream().filter(StoredImportEvaluator.SUPPORTED::contains).toList(),rules.stream().filter(x->!StoredImportEvaluator.SUPPORTED.contains(x)).toList());
        var result=new LinkedHashMap<String,Outcome>();
        new StoredImportEvaluator().evaluate(plan,sources).forEach(o->{assertFalse(o.complete());assertNotEquals("PASS",o.verdict());assertEquals(o.matchedEvidenceCount(),o.evidence().size()+o.omittedEvidenceCount());result.put(o.ruleId(),o);});
        return result;
    }
    @Test void literalRedirectChainKnownFailButRedirectStatusOnlyPartialAnd304NotRedirect(){
        var o=open();page(o,A,true,304,"OK",1);
        var result=evaluate(List.of("M-05"),List.of(),source("OPENSEO","FRESH",o)).get("M-05");
        assertEquals("NO_KNOWN_FAILURE_IN_RETAINED_SAMPLE",result.reasonCodes().getFirst());
        page(o,A,true,301,"OK",1);issue(o,"OPENSEO",A,false,"redirect-chain");
        result=evaluate(List.of("M-05"),List.of(),source("OPENSEO","FRESH",o)).get("M-05");
        assertEquals("PARTIAL",result.verdict());assertEquals("REDIRECT_OBSERVED_NO_REFERRER",result.reasonCodes().getFirst());
        issue(o,"OPENSEO",B,true,"redirect-loop");
        result=evaluate(List.of("M-05"),List.of(),source("OPENSEO","FRESH",o)).get("M-05");
        assertEquals("FAIL",result.verdict());assertEquals("REDIRECT_CHAIN_OR_LOOP",result.reasonCodes().getFirst());assertEquals("ISSUE",result.evidence().getFirst().kind());
    }
    @Test void httpErrorOnlyKnownImportantSameDomainPageFails(){
        var o=open();page(o,A,false,404,"ERROR",0);page(o,B,true,429,"RATE_LIMITED",0);
        var c=crawl();issue(c,"CRAWLSEO",A,true,"BROKEN_LINK");
        var result=evaluate(List.of("M-06"),List.of(A),source("OPENSEO","FRESH",o),source("CRAWLSEO","FRESH",c)).get("M-06");
        assertEquals("PARTIAL",result.verdict());
        var canon=canon();canon.withArray("pages").addObject().put("sameDomain",true).put("httpStatus",503).put("urlSha256",A);
        result=evaluate(List.of("M-06"),List.of(A),source("OPENSEO","FRESH",o),source("CANONRY","FRESH",canon)).get("M-06");
        assertEquals("FAIL",result.verdict());assertEquals("IMPORTANT_URL_HTTP_ERROR",result.reasonCodes().getFirst());assertEquals("CANONRY",result.evidence().getFirst().source());
    }
    @Test void h1RequiresLoadedPageAndSameHashMatchingIssuePairAndKeepsWitnessWhenCapped(){
        var o=open();page(o,A,true,200,"BLOCKED",0);issue(o,"OPENSEO",A,true,"missing-h1");page(o,B,true,200,"OK",0);
        var result=evaluate(List.of("M-33"),List.of(),source("OPENSEO","FRESH",o)).get("M-33");
        assertEquals("PARTIAL",result.verdict());
        for(int i=1;i<=110;i++){String sha=String.format("%064x",i);page(o,sha,true,200,"OK",0);issue(o,"OPENSEO",sha,true,"missing-h1");}
        result=evaluate(List.of("M-33"),List.of(),source("OPENSEO","FRESH",o)).get("M-33");
        assertEquals("FAIL",result.verdict());assertEquals(100,result.evidence().size());assertEquals(220,result.matchedEvidenceCount());assertEquals(120,result.omittedEvidenceCount());
        assertTrue(result.evidence().stream().anyMatch(x->x.kind().equals("PAGE")&&x.ordinal()==3));
        assertTrue(result.evidence().stream().anyMatch(x->x.kind().equals("ISSUE")&&x.ordinal()==2));
    }
    @Test void titleDescriptionAltRemainPartialAndUnsupportedSkipped(){
        var o=open();page(o,A,true,200,"OK",1).put("hasTitle",false).put("hasMetaDescription",false).put("imagesMissingAlt",5);
        var c=crawl();issue(c,"CRAWLSEO",A,true,"DUPLICATE_TITLE");issue(c,"CRAWLSEO",B,true,"MISSING_DESCRIPTION");
        var r=evaluate(List.of("M-34","M-35","M-41","M-08"),List.of(),source("OPENSEO","FRESH",o),source("CRAWLSEO","FRESH",c));
        for(var id:List.of("M-34","M-35","M-41"))assertEquals("PARTIAL",r.get(id).verdict());
        assertEquals("SKIPPED",r.get("M-08").status());assertEquals("NO_DATA",r.get("M-08").verdict());assertTrue(r.get("M-08").evidence().isEmpty());
    }
    @Test void freshnessAndCoverageIndependentAndElmoNotCrawl(){
        var o=open();o.withArray("crawlStopTypes").add("crawl-page-limit");issue(o,"OPENSEO",A,true,"redirect-chain");
        var r=evaluate(List.of("A-16","M-05"),List.of(),source("OPENSEO","STALE",o));
        assertEquals(List.of("SOURCE_STALE","SOURCE_COVERAGE_LIMIT"),r.get("A-16").reasonCodes());
        assertEquals("NO_DATA",r.get("M-05").verdict());assertTrue(r.get("M-05").evidence().isEmpty());
        r=evaluate(List.of("A-16"),List.of(),source("OPENSEO","UNKNOWN",o));
        assertEquals(List.of("SOURCE_COVERAGE_LIMIT"),r.get("A-16").reasonCodes());
        r=evaluate(List.of("A-16","N-47","M-V2"),List.of(),source("ELMO","FRESH",elmo()));
        assertEquals("NO_DATA",r.get("A-16").verdict());assertEquals("PARTIAL",r.get("N-47").verdict());assertEquals("PARTIAL",r.get("M-V2").verdict());
        assertEquals("OBSERVATION",r.get("N-47").evidence().getFirst().kind());
        r=evaluate(List.of("A-16"),List.of(),source("CRAWLSEO","UNKNOWN",crawl()));
        assertEquals("PARTIAL",r.get("A-16").verdict());assertEquals(List.of("SOURCE_COMPLETENESS_UNPROVEN"),r.get("A-16").reasonCodes());
    }
    @Test void canonryIncompleteFailsButOnlyRetainedDataPartialAndMalformedNeverPasses(){
        var c=canon();((ObjectNode)c.get("crawl")).put("complete",false);
        var r=evaluate(List.of("M-77"),List.of(),source("CANONRY","FRESH",c));assertEquals("FAIL",r.get("M-77").verdict());
        ((ObjectNode)c.get("crawl")).put("complete",true);
        r=evaluate(List.of("M-77"),List.of(),source("CANONRY","FRESH",c));assertEquals("PARTIAL",r.get("M-77").verdict());
        var malformed=open();page(malformed,A,true,200,"OK",0).remove("sameDomain");
        assertThrows(IllegalArgumentException.class,()->evaluate(List.of("M-33"),List.of(),source("OPENSEO","FRESH",malformed)));
    }
}
