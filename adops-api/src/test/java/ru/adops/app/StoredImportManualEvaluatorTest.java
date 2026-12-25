package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;

class StoredImportManualEvaluatorTest {
    private static final UUID PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID();
    private static final String A="a".repeat(64),B="b".repeat(64);
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final ObjectMapper J=new ObjectMapper();
    private static SourceData manual(String freshness,String type,String scope){
        UUID importId=UUID.randomUUID();var r=J.createObjectNode().put("projectId",PROJECT.toString()).put("configVersionId",CONFIG.toString()).put("importId",UUID.randomUUID().toString())
            .put("revision","gsc-page-csv-v1").put("sourceTrust","OWNER_UPLOADED_UNVERIFIED").put("normalizedSha256",A).put("populationCoverageKnown",false).put("authorizesMetricPass",false);
        var m=r.putObject("declared");m.put("sitePropertySha256",B).put("searchType",type).put("scope",scope).put("startDate","2026-12-01").put("endDate","2026-12-21").put("ownerDeclaredFinal",false).put("timezone","America/Los_Angeles");
        r.putArray("rows");r.put("returnedRows",0);
        return new SourceData(new SourceSnapshot("GSC_PAGE_CSV",importId,CONFIG,"owner-upload-v1","gsc-page-csv-v1",B,A,NOW,"UNKNOWN".equals(freshness)?null:NOW.minusSeconds(600),
            "UNKNOWN".equals(freshness)?"UNKNOWN":"OWNER_DECLARED_REPORT_END",freshness,"OWNER_UPLOADED_UNVERIFIED",B,"example.com",type,scope,LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-21"),false),r);
    }
    private static void row(SourceData source,String sha,Long clicks,Long impressions,Integer pos){
        var r=(ObjectNode)source.receipt();var a=r.withArray("rows");var row=a.addObject().put("ordinal",a.size()).put("urlSha256",sha);
        if(clicks==null)row.putNull("clicks");else row.put("clicks",clicks);if(impressions==null)row.putNull("impressions");else row.put("impressions",impressions);if(pos==null)row.putNull("position");else row.put("position",pos);
        row.putArray("zeroEncoded");r.put("returnedRows",a.size());
    }
    private static SourceData open(String freshness){
        UUID importId=UUID.randomUUID();var r=J.createObjectNode().put("projectId",PROJECT.toString()).put("runId",importId.toString()).put("sourceVersion","v0.1.37").put("revision","openseo-stored-audit-v1");
        r.putObject("metadata").put("status","COMPLETED");r.putArray("pages");r.putArray("issues");r.putArray("crawlStopTypes");r.putObject("pagesCoverage").put("state","COMPLETE_RETAINED");r.putObject("issuesCoverage").put("state","COMPLETE_RETAINED");
        return new SourceData(new SourceSnapshot("OPENSEO",importId,CONFIG,"v0.1.37","openseo-stored-audit-v1",A,B,NOW,NOW.minusSeconds(60),"AUDIT_COMPLETED",freshness),r);
    }
    private static void issue(SourceData src,String sha,String kind){((ObjectNode)src.receipt()).withArray("issues").addObject().put("urlSha256",sha).put("sameDomain",true).put("issueType",kind);}
    private static void errorPage(SourceData src,String sha){((ObjectNode)src.receipt()).withArray("pages").addObject().put("urlSha256",sha).put("sameDomain",true).put("statusCode",404).put("fetchClass","ERROR")
        .put("indexable",false).put("h1Count",0).put("imagesMissingAlt",0).put("missingTitle",true).putNull("hasTitle").putNull("hasMetaDescription");}
    private static Map<String,Outcome> evaluate(List<String> rules,List<String> important,SourceData... data){
        var sources=List.of(data);var plan=new Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",A,NOW,NOW.plusSeconds(900),rules,sources.stream().map(SourceData::source).toList(),30,important,
            rules.stream().filter(StoredImportRepository.SUPPORTED::contains).toList(),rules.stream().filter(x->!StoredImportRepository.SUPPORTED.contains(x)).toList(),"stored-import-evaluator-v2");
        var result=new LinkedHashMap<String,Outcome>();new StoredImportEvaluator().evaluate(plan,sources).forEach(o->{assertFalse(o.complete());assertNotEquals("PASS",o.verdict());assertEquals(o.matchedEvidenceCount(),o.evidence().size()+o.omittedEvidenceCount());result.put(o.ruleId(),o);});return result;
    }
    @Test void ownerReportOnlyPartialOpportunityLandingAndAge(){
        var m=manual("FRESH","WEB","OVERALL");row(m,A,5L,100L,4);row(m,B,null,null,null);
        var r=evaluate(List.of("M-X7","M-06","A-16","M-34","N-07"),List.of(),m);
        assertEquals("OWNER_DECLARED_PAGE_OPPORTUNITY",r.get("M-X7").reasonCodes().getFirst());assertEquals("PARTIAL",r.get("M-X7").verdict());
        assertEquals("OWNER_DECLARED_HISTORICAL_LANDING",r.get("M-06").reasonCodes().getFirst());assertEquals("PARTIAL",r.get("M-06").verdict());assertEquals(r.get("M-X7").evidence(),r.get("M-06").evidence());
        assertEquals("OWNER_DECLARED_REPORT_FRESH",r.get("A-16").reasonCodes().getFirst());assertEquals("SUMMARY",r.get("A-16").evidence().getFirst().kind());
        assertEquals("NO_DATA",r.get("M-34").verdict());assertEquals("SKIPPED",r.get("N-07").status());
    }
    @Test void encodedZeroOrNoEligibleRowsDoesNotProveAbsence(){
        var m=manual("FRESH","WEB","OVERALL");row(m,A,null,null,null);row(m,B,null,99L,20);
        var r=evaluate(List.of("M-X7","M-06"),List.of(),m);
        assertEquals("PARTIAL",r.get("M-X7").verdict());assertEquals("OWNER_DECLARED_SAMPLE_ONLY",r.get("M-X7").reasonCodes().getFirst());assertEquals("SUMMARY",r.get("M-X7").evidence().getFirst().kind());
        assertEquals("NO_DATA",r.get("M-06").verdict());
    }
    @Test void staleUnknownAiNonWebDoNotContributePageEvidence(){
        for(var m:List.of(manual("STALE","WEB","OVERALL"),manual("UNKNOWN","WEB","OVERALL"),manual("FRESH","WEB","GENERATIVE_AI"),manual("FRESH","IMAGE","OVERALL"))){
            row(m,A,5L,100L,7);var r=evaluate(List.of("M-X7","M-06","A-16","M-34"),List.of(),m);
            for(String id:List.of("M-X7","M-06","M-34")){assertEquals("NO_DATA",r.get(id).verdict());assertTrue(r.get(id).evidence().isEmpty());}
            assertEquals("PARTIAL",r.get("A-16").verdict());assertEquals("SUMMARY",r.get("A-16").evidence().getFirst().kind());
        }
    }
    @Test void optionalHttpErrorPairRequiresExactManuallyClickedHash(){
        var m=manual("FRESH","WEB","OVERALL");row(m,A,1L,100L,7);var o=open("FRESH");errorPage(o,B);
        var r=evaluate(List.of("M-06"),List.of(),m,o).get("M-06");assertEquals(List.of("OWNER_DECLARED_HISTORICAL_LANDING"),r.reasonCodes());assertEquals(1,r.evidence().size());
        errorPage(o,A);r=evaluate(List.of("M-06"),List.of(),m,o).get("M-06");assertEquals("PARTIAL",r.verdict());assertEquals(List.of("OWNER_DECLARED_HISTORICAL_LANDING","HTTP_ERROR_CANDIDATE"),r.reasonCodes());
        assertEquals(2,r.evidence().size());assertTrue(r.evidence().stream().anyMatch(x->x.source().equals("OPENSEO")&&x.ordinal()==2));
    }
    @Test void independentAuthenticatedFailureDominatesManualAndDoesNotLinkManual(){
        var m=manual("STALE","WEB","OVERALL");row(m,A,5L,100L,7);var o=open("FRESH");errorPage(o,A);
        var r=evaluate(List.of("M-06","A-16"),List.of(A),m,o);assertEquals("FAIL",r.get("M-06").verdict());assertTrue(r.get("M-06").evidence().stream().allMatch(x->x.source().equals("OPENSEO")));
        ((ObjectNode)o.receipt()).withArray("crawlStopTypes").add("crawl-page-limit");
        r=evaluate(List.of("A-16"),List.of(),m,o);assertEquals("FAIL",r.get("A-16").verdict());assertEquals(List.of("SOURCE_COVERAGE_LIMIT"),r.get("A-16").reasonCodes());assertTrue(r.get("A-16").evidence().stream().allMatch(x->x.source().equals("OPENSEO")));
    }
    @Test void titleDescriptionRequireExactIssueHashAndRetainEverySelectedWitnessPairAtCap(){
        var m=manual("FRESH","WEB","OVERALL");var o=open("FRESH");
        for(int i=1;i<=110;i++){String hash=String.format("%064x",i);row(m,hash,1L,100L,7);issue(o,hash,"missing-title");}
        var r=evaluate(List.of("M-34"),List.of(),m,o).get("M-34");assertEquals("PARTIAL",r.verdict());assertTrue(r.reasonCodes().contains("OWNER_DECLARED_IMPRESSION_CANDIDATE"));
        assertEquals(100,r.evidence().size());assertEquals(220,r.matchedEvidenceCount());
        Set<Integer> page=new HashSet<>(),issues=new HashSet<>();for(var e:r.evidence())if(e.source().equals("GSC_PAGE_CSV"))page.add(e.ordinal());else issues.add(e.ordinal());assertEquals(50,page.size());assertEquals(page,issues);
        issue(o,B,"missing-meta-description");r=evaluate(List.of("M-35"),List.of(),m,o).get("M-35");assertEquals("DESCRIPTION_CANDIDATE",r.reasonCodes().getFirst());assertTrue(r.evidence().stream().noneMatch(x->x.source().equals("GSC_PAGE_CSV")));
        row(m,B,1L,100L,7);r=evaluate(List.of("M-35"),List.of(),m,o).get("M-35");assertTrue(r.reasonCodes().contains("OWNER_DECLARED_IMPRESSION_CANDIDATE"));
    }
}
