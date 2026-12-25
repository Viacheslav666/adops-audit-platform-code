package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;

class StoredImportProviderCandidateEvaluatorTest {
    private static final UUID PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID();
    private static final String A="a".repeat(64),B="b".repeat(64);
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final ObjectMapper J=new ObjectMapper();
    private static final List<String> NEW=List.of("M-12","M-16","M-X2","F-03","M-V3","M-V4","N-36","N-40","N-42","A-10","S-09");
    private static SourceData source(String name,String freshness){
        UUID id=UUID.randomUUID();String version=switch(name){case "CRAWLSEO"->"v0.4.0";case "CANONRY"->"v7.200.0";case "OPENSEO"->"v0.1.37";default->"v0.8.2";};
        String revision=switch(name){case "CRAWLSEO"->"crawlseo-issues-v1";case "CANONRY"->"canonry-readiness-v1";case "OPENSEO"->"openseo-stored-audit-v1";default->"elmo-run-v2-relative-sha";};
        var r=J.createObjectNode().put("projectId",PROJECT.toString()).put("sourceVersion",version);
        if(name.equals("CRAWLSEO")){r.put("importId",id.toString()).put("normalizerRevision",revision).putArray("issues");}
        else {r.put("runId",id.toString()).put("revision",revision);switch(name){
            case "OPENSEO"->{r.putObject("metadata").put("status","COMPLETED");r.putArray("pages");r.putArray("issues");}
            case "CANONRY"->r.putArray("pages");
            default->{var o=r.putObject("observation");o.put("answerState","TEXT_RETAINED").put("answerSha256",B).put("answerChars",10).put("model","claude").put("provider","anthropic-api").put("brandMentioned",false).put("judgeState","RETAINED_EXPERIMENTAL");
                o.putObject("brandAssessment").put("mentioned",true).put("sentiment","NEGATIVE");o.putArray("citations").addObject().put("urlSha256",A);}
        }}
        return new SourceData(new SourceSnapshot(name,id,CONFIG,version,revision,A,B,NOW,NOW.minusSeconds(60),"CRAWL_FINISHED",freshness),r);
    }
    private static void issue(SourceData s,String type,boolean same){((ObjectNode)s.receipt()).withArray("issues").addObject().put("urlSha256",A).put("sameDomain",same).put("type",type);}
    private static void canonPage(SourceData s,boolean same,Integer status,Boolean canonical){var p=((ObjectNode)s.receipt()).withArray("pages").addObject().put("urlSha256",A).put("sameDomain",same);
        if(status==null)p.putNull("httpStatus");else p.put("httpStatus",status);if(canonical==null)p.putNull("canonicalSameUrl");else p.put("canonicalSameUrl",canonical);}
    private static void openPage(SourceData s,boolean same,int status,String fetch,boolean indexable,Integer ms){var p=((ObjectNode)s.receipt()).withArray("pages").addObject().put("urlSha256",A).put("sameDomain",same).put("statusCode",status).put("fetchClass",fetch)
        .put("indexable",indexable).put("h1Count",1).put("imagesMissingAlt",0).put("missingTitle",false).put("hasTitle",true).put("hasMetaDescription",true);
        if(ms==null)p.putNull("responseTimeMs");else p.put("responseTimeMs",ms);}
    private static Map<String,Outcome> run(List<String> rules,List<String> important,SourceData... data){
        var sources=List.of(data);var plan=new Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",A,NOW,NOW.plusSeconds(900),rules,sources.stream().map(SourceData::source).toList(),30,important,rules,List.of(),"stored-import-evaluator-v4");
        var result=new LinkedHashMap<String,Outcome>();new StoredImportEvaluator().evaluate(plan,sources).forEach(o->{assertFalse(o.complete());assertNotEquals("PASS",o.verdict());assertEquals(o.matchedEvidenceCount(),o.evidence().size()+o.omittedEvidenceCount());result.put(o.ruleId(),o);});return result;
    }
    @Test void allElevenExactCandidatesAndOriginalOptionalNoData(){
        var c=source("CRAWLSEO","FRESH");issue(c,"MISSING_CANONICAL",true);issue(c,"SLOW_PAGE",true);issue(c,"MISSING_SCHEMA",true);issue(c,"LLMS_TXT_INVALID",true);issue(c,"LLMS_TXT_INCOMPLETE",true);issue(c,"LLMS_FULL_DUPLICATE",true);
        var k=source("CANONRY","FRESH");canonPage(k,true,200,false);
        var o=source("OPENSEO","FRESH");openPage(o,true,200,"OK",false,100);
        var e=source("ELMO","FRESH");
        var ids=new ArrayList<>(NEW);ids.addAll(List.of("N-07","N-11","M-X7","M-08"));var found=run(ids,List.of(A),c,k,o,e);
        for(String id:NEW){assertEquals("PARTIAL",found.get(id).verdict(),id);assertTrue(found.get(id).evidence().size()>0,id);assertEquals(found.get(id).reasonCodes().stream().sorted().toList(),found.get(id).reasonCodes());assertEquals(found.get(id).missingSources().stream().sorted().toList(),found.get(id).missingSources());}
        assertEquals(List.of("PROVIDER_CANONICAL_MISSING","RETAINED_CANONICAL_DIFFERS"),found.get("M-12").reasonCodes());
        assertEquals(List.of("PROVIDER_SLOW_PAGE_CANDIDATE","RETAINED_HTTP_RESPONSE_TIME"),found.get("M-16").reasonCodes());
        assertEquals(List.of("PROVIDER_LLMS_CANDIDATE","PROVIDER_SCHEMA_CANDIDATE"),found.get("F-03").reasonCodes());
        for(String id:NEW.subList(4,NEW.size()))assertEquals("OBSERVATION",found.get(id).evidence().getFirst().kind());
        for(String id:List.of("N-07","N-11","M-X7")){assertEquals("COMPLETED",found.get(id).status());assertEquals("NO_DATA",found.get(id).verdict());}
        assertEquals("SKIPPED",found.get("M-08").status());
    }
    @Test void nullStaleForeignAndUnsupportedDoNotQualify(){
        var c=source("CRAWLSEO","FRESH");issue(c,"MISSING_CANONICAL",false);issue(c,"SLOW_PAGE",false);issue(c,"MISSING_SCHEMA",false);
        var k=source("CANONRY","FRESH");canonPage(k,true,404,false);canonPage(k,true,200,null);canonPage(k,false,200,false);
        var o=source("OPENSEO","FRESH");openPage(o,true,200,"OK",true,null);openPage(o,false,200,"OK",false,100);openPage(o,true,404,"ERROR",false,100);
        var e=source("ELMO","FRESH");var observation=(ObjectNode)e.receipt().path("observation");observation.put("answerState","NO_EXTRACTED_TEXT").putNull("answerSha256").putNull("answerChars");
        var found=run(NEW,List.of(A),c,k,o,e);
        for(String id:NEW)if(!id.equals("A-10")){assertEquals("NO_DATA",found.get(id).verdict(),id);assertTrue(found.get(id).evidence().isEmpty());assertTrue(found.get(id).missingSources().contains("FRESH_COMPATIBLE_IMPORT"));}
        assertEquals("PARTIAL",found.get("A-10").verdict());
        var stale=source("ELMO","STALE");for(String id:NEW)assertEquals("NO_DATA",run(NEW,List.of(),stale).get(id).verdict(),id);
    }
    @Test void reserveBothCategoryWitnessesBeforeCapAndNoFakePass(){
        var c=source("CRAWLSEO","FRESH");for(int i=0;i<101;i++)issue(c,"SLOW_PAGE",true);
        var o=source("OPENSEO","FRESH");openPage(o,true,200,"OK",false,250);
        var r=run(List.of("M-16","M-X2"),List.of(),c,o);
        var slow=r.get("M-16");assertEquals(102,slow.matchedEvidenceCount());assertEquals(100,slow.evidence().size());assertEquals(2,slow.omittedEvidenceCount());
        assertTrue(slow.evidence().stream().anyMatch(x->x.source().equals("OPENSEO")&&x.ordinal()==1));
        assertEquals("NO_DATA",r.get("M-X2").verdict());
    }
    @Test void ownerUploadedPageCannotWitnessNewAuthenticatedRules(){
        var r=J.createObjectNode().put("projectId",PROJECT.toString()).put("configVersionId",CONFIG.toString()).put("importId",UUID.randomUUID().toString())
            .put("revision","gsc-page-csv-v1").put("sourceTrust","OWNER_UPLOADED_UNVERIFIED").put("normalizedSha256",A).put("populationCoverageKnown",false).put("authorizesMetricPass",false);
        r.putObject("declared").put("sitePropertySha256",B).put("searchType","WEB").put("scope","OVERALL").put("startDate","2026-12-01").put("endDate","2026-12-21").put("ownerDeclaredFinal",true).put("timezone","America/Los_Angeles");
        r.putArray("rows").addObject().put("ordinal",1).put("urlSha256",A).put("clicks",5).put("impressions",200).put("position",5);r.put("returnedRows",1);
        var manual=new SourceData(new SourceSnapshot("GSC_PAGE_CSV",UUID.randomUUID(),CONFIG,"owner-upload-v1","gsc-page-csv-v1",B,A,NOW,NOW.minusSeconds(600),
            "OWNER_DECLARED_REPORT_END","FRESH","OWNER_UPLOADED_UNVERIFIED",B,"example.com","WEB","OVERALL",LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-21"),true),r);
        var rules=new ArrayList<>(NEW);rules.add("M-X7");rules.add("N-07");rules.add("N-11");var out=run(rules,List.of(A),manual);
        for(String id:NEW){assertEquals("NO_DATA",out.get(id).verdict());assertTrue(out.get(id).evidence().isEmpty());}
        assertEquals("PARTIAL",out.get("M-X7").verdict());assertEquals("NO_DATA",out.get("N-07").verdict());assertEquals("NO_DATA",out.get("N-11").verdict());
    }
    @Test void stubModelProviderDoesNotEstablishExecutionObservation(){
        var e=source("ELMO","FRESH");((ObjectNode)e.receipt().path("observation")).put("provider","stub");
        var result=run(List.of("S-09","M-V3"),List.of(),e);assertEquals("NO_DATA",result.get("S-09").verdict());assertEquals("PARTIAL",result.get("M-V3").verdict());
    }
}
