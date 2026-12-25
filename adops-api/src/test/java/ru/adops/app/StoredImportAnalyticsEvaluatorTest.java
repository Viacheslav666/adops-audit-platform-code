package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;

class StoredImportAnalyticsEvaluatorTest {
    private static final UUID PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID();
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),D="d".repeat(64);
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final LocalDate CURRENT=LocalDate.of(2026,11,24),BASELINE=CURRENT.minusDays(28);
    private static final ObjectMapper J=new ObjectMapper();
    private static ObjectNode receipt(String revision,LocalDate start,LocalDate end){
        var r=J.createObjectNode().put("projectId",PROJECT.toString()).put("configVersionId",CONFIG.toString()).put("importId",UUID.randomUUID().toString()).put("revision",revision)
            .put("sourceTrust","OWNER_UPLOADED_UNVERIFIED").put("normalizedSha256",A).put("populationCoverageKnown",false).put("authorizesMetricPass",false);
        r.putObject("declared").put("startDate",start.toString()).put("endDate",end.toString());r.putArray("rows");r.put("returnedRows",0);return r;
    }
    private static SourceData query(String type,boolean declaredFinal,String freshness,int days){
        var start=CURRENT;var end=start.plusDays(days-1);var r=receipt("gsc-query-csv-v1",start,end);var m=(ObjectNode)r.path("declared");
        m.put("sitePropertySha256",B).put("propertyKind","DOMAIN").put("searchType",type).put("scope","OVERALL").put("ownerDeclaredFinal",declaredFinal)
            .put("timezone","America/Los_Angeles").putNull("countryEquals").putNull("deviceEquals");
        return new SourceData(new SourceSnapshot("GSC_QUERY_CSV",UUID.randomUUID(),CONFIG,"owner-upload-v1","gsc-query-csv-v1",D,A,NOW,NOW.minusSeconds(600),
            "OWNER_DECLARED_REPORT_END",freshness,"OWNER_UPLOADED_UNVERIFIED",B,"example.com",type,"OVERALL",start,end,declaredFinal,
            "DOMAIN",null,null,"PROPERTY_LEVEL_ONLY",null,null,null,null,null,null,null,null,null,null),r);
    }
    private static SourceData ga4(boolean current,String property,String quality,LocalDate start,String freshness){
        var end=start.plusDays(27);var r=receipt("ga4-landing-csv-v1",start,end);var m=(ObjectNode)r.path("declared");
        m.put("propertyIdSha256",property).put("originSha256",C).put("propertyTimezone","UTC").put("sessionSource","google").put("sessionMedium","organic")
            .put("confirmSingleWebHostname",true).put("confirmOnlyDeclaredFilters",true).put("thresholding",quality).put("sampling","NOT_APPLIED");
        return new SourceData(new SourceSnapshot(current?"GA4_LANDING_CURRENT_CSV":"GA4_LANDING_BASELINE_CSV",UUID.randomUUID(),CONFIG,"owner-upload-v1","ga4-landing-csv-v1",D,A,NOW,NOW.minusSeconds(600),
            "OWNER_DECLARED_REPORT_END",freshness,"OWNER_UPLOADED_UNVERIFIED",null,null,null,null,start,end,null,
            null,null,null,"PROPERTY_DECLARED_SINGLE_HOST",property,C,"https://example.com/","UTC","google","organic",true,true,quality,"NOT_APPLIED"),r);
    }
    private static void queryRow(SourceData d,String hash,Long impressions,Integer pos){
        var r=(ObjectNode)d.receipt();var a=r.withArray("rows");var row=a.addObject().put("ordinal",a.size()).put("querySha256",hash);
        if(impressions==null)row.putNull("impressions");else row.put("impressions",impressions);if(pos==null)row.putNull("position");else row.put("position",pos);
        row.put("n07Candidate",d.source().searchType().equals("WEB")&&impressions!=null&&pos!=null&&pos>=4&&pos<=20);r.put("returnedRows",a.size());
    }
    private static void landing(SourceData d,String kind,String sha,Long sessions){
        var r=(ObjectNode)d.receipt();var a=r.withArray("rows");var row=a.addObject().put("ordinal",a.size()).put("landingKind",kind);
        if(sha==null)row.putNull("landingPathSha256");else row.put("landingPathSha256",sha);if(sessions==null)row.putNull("sessions");else row.put("sessions",sessions);
        row.putNull("engagedSessions");r.put("returnedRows",a.size());
    }
    private static Map<String,Outcome> evaluate(List<String> rules,SourceData... data){
        var list=List.of(data);var plan=new Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",A,NOW,NOW.plusSeconds(900),rules,list.stream().map(SourceData::source).toList(),30,List.of(),
            rules.stream().filter(StoredImportRepository.SUPPORTED::contains).toList(),rules.stream().filter(x->!StoredImportRepository.SUPPORTED.contains(x)).toList(),"stored-import-evaluator-v3");
        var result=new LinkedHashMap<String,Outcome>();new StoredImportEvaluator().evaluate(plan,list).forEach(o->{assertFalse(o.complete());assertNotEquals("PASS",o.verdict());assertEquals(o.matchedEvidenceCount(),o.evidence().size()+o.omittedEvidenceCount());result.put(o.ruleId(),o);});return result;
    }
    @Test void queryOpportunityOnlyDeclaredFreshWebFull28AndPositiveKnownThreshold(){
        var q=query("WEB",true,"FRESH",28);queryRow(q,A,100L,4);queryRow(q,B,99L,20);queryRow(q,C,null,null);queryRow(q,D,100L,21);
        var r=evaluate(List.of("N-07","N-11","A-16","M-X7","N-12"),q);
        assertEquals("OWNER_DECLARED_QUERY_OPPORTUNITY",r.get("N-07").reasonCodes().getFirst());assertEquals("PARTIAL",r.get("N-07").verdict());
        assertEquals(1,r.get("N-07").evidence().size());assertEquals("QUERY",r.get("N-07").evidence().getFirst().kind());assertEquals(1,r.get("N-07").evidence().getFirst().ordinal());
        assertEquals("NO_DATA",r.get("N-11").verdict());assertEquals("NO_DATA",r.get("M-X7").verdict());assertEquals("SKIPPED",r.get("N-12").status());
        for(var bad:List.of(query("IMAGE",true,"FRESH",28),query("WEB",false,"FRESH",28),query("WEB",true,"STALE",28),query("WEB",true,"FRESH",27))){
            queryRow(bad,A,100L,5);assertEquals("NO_DATA",evaluate(List.of("N-07"),bad).get("N-07").verdict());}
        var empty=query("WEB",true,"FRESH",28);queryRow(empty,A,null,null);
        var sample=evaluate(List.of("N-07"),empty).get("N-07");assertEquals("OWNER_DECLARED_QUERY_SAMPLE_ONLY",sample.reasonCodes().getFirst());assertEquals("SUMMARY",sample.evidence().getFirst().kind());
    }
    @Test void adjacentPeriodsPairOnlyExactPathPositiveAndKeepLowerWitnessAtCap(){
        var current=ga4(true,B,"NOT_APPLIED",CURRENT,"FRESH");var base=ga4(false,B,"NOT_APPLIED",BASELINE,"STALE");
        for(int i=1;i<=55;i++){String hash=String.format("%064x",i);landing(current,"PATH",hash,i==55?1L:2L);landing(base,"PATH",hash,2L);}
        landing(current,"NOT_SET",null,10L);landing(base,"NOT_SET",null,100L);landing(current,"PATH",D,null);landing(base,"PATH",D,100L);
        var r=evaluate(List.of("N-11","A-16"),current,base);
        var n=r.get("N-11");assertEquals("PARTIAL",n.verdict());assertEquals("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS",n.reasonCodes().getFirst());assertEquals(100,n.evidence().size());assertEquals(110,n.matchedEvidenceCount());
        Set<Integer> c=new HashSet<>(),b=new HashSet<>();for(var e:n.evidence())if(e.source().equals("GA4_LANDING_CURRENT_CSV"))c.add(e.ordinal());else b.add(e.ordinal());
        assertEquals(c,b);assertTrue(c.contains(55));assertFalse(c.contains(56));assertFalse(c.contains(57));
        var age=r.get("A-16");assertEquals("PARTIAL",age.verdict());assertTrue(age.reasonCodes().contains("OWNER_DECLARED_BASELINE_PERIOD"));assertTrue(age.reasonCodes().contains("OWNER_DECLARED_REPORT_FRESH"));assertFalse(age.reasonCodes().contains("OWNER_DECLARED_REPORT_STALE"));
    }
    @Test void incompatibleOrUnpairedNeverImplyLoss(){
        var current=ga4(true,B,"NOT_APPLIED",CURRENT,"FRESH");landing(current,"PATH",A,2L);
        for(var base:List.of(ga4(false,C,"NOT_APPLIED",BASELINE,"STALE"),ga4(false,B,"UNKNOWN",BASELINE,"STALE"),ga4(false,B,"NOT_APPLIED",BASELINE.minusDays(1),"STALE"))){
            landing(base,"PATH",A,3L);assertEquals("NO_DATA",evaluate(List.of("N-11"),current,base).get("N-11").verdict());}
        var base=ga4(false,B,"NOT_APPLIED",BASELINE,"STALE");landing(base,"PATH",B,3L);
        assertEquals("NO_DATA",evaluate(List.of("N-11"),current,base).get("N-11").verdict());
        landing(base,"PATH",A,1L);assertEquals("OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS",evaluate(List.of("N-11"),current,base).get("N-11").reasonCodes().getFirst());
    }
}
