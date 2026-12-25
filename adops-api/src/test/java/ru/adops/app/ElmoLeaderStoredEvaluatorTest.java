package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;
import static ru.adops.app.ElmoLeaderStoredEvaluator.*;

class ElmoLeaderStoredEvaluatorTest {
    static final UUID WS=UUID.randomUUID(),PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID(),IMPORT=UUID.randomUUID();
    static final Instant AT=Instant.parse("2026-12-25T01:00:00Z");
    static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64);
    static final ObjectMapper J=new ObjectMapper();
    static SourceSnapshot snapshot(boolean stale){
        return new SourceSnapshot(SOURCE,IMPORT,CONFIG,"v0.8.2","elmo-run-v2-relative-sha",A,B,AT.minusSeconds(1),
            stale?AT.minus(Duration.ofDays(10)):AT.minusSeconds(10),"ELMO_RUN",stale?"STALE":"FRESH");
    }
    static Plan plan(List<String> rules,List<SourceSnapshot> sources,Policy policy,String revision){
        return new Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",A,AT,AT.plusSeconds(900),rules,sources,1,List.of(),rules,List.of(),revision,List.of(),List.of(),null,policy);
    }
    static ObjectNode receipt(SourceSnapshot s,boolean brand,List<String> labels){
        var r=J.createObjectNode();r.put("workspaceId",WS.toString());r.put("projectId",PROJECT.toString());r.put("connectorId",UUID.randomUUID().toString());r.put("runId",IMPORT.toString());
        r.put("sourceVersion",s.sourceVersion());r.put("revision",s.normalizerRevision());r.put("providerOrganizationId","org");r.put("providerBrandId","brand");r.put("providerPromptId",UUID.randomUUID().toString());
        var o=r.putObject("observation");o.put("providerRunId",UUID.randomUUID().toString());o.put("observedAt",s.observationAt().toString());o.put("ageSeconds",Duration.between(s.observationAt(),AT.minusSeconds(2)).getSeconds());o.putNull("model");o.put("modelSha256",A);o.putNull("provider");o.putNull("providerSha256");o.put("webSearchEnabled",false);o.putNull("country");
        o.put("brandMentioned",brand);var names=o.putArray("competitorsMentionedSha256");labels.forEach(names::add);o.put("judgeState","UNAVAILABLE_LEGACY");o.putNull("brandAssessment");o.putArray("competitorAssessments");o.put("answerState","TEXT_RETAINED");o.put("answerSha256",A);o.put("answerChars",10);o.putArray("webQueriesSha256");o.putArray("citations");
        var reads=r.putArray("sources");for(String ep:List.of("ME","BRAND","RUN","BRAND_RECHECK")){var row=reads.addObject();row.put("endpoint",ep);row.put("requestSha256",A);row.put("rawResponseSha256",B);row.put("rawResponseBytes",32);row.put("fetchedAt",AT.minusSeconds(2).toString());}
        return r;
    }
    static Policy policy(){return new Policy(RULE,List.of(B,A));}
    static Outcome evaluate(SourceSnapshot s,ObjectNode r){var p=plan(List.of(RULE),List.of(s),policy(),StoredImportEvaluator.REVISION_V10);return new StoredImportEvaluator().evaluate(p,List.of(new SourceData(s,r,WS))).getFirst();}
    @Test void strictCanonicalPolicy(){
        assertEquals(List.of(A,B),policy().leaderNameSha256());
        assertFalse(policy().toString().contains(A));assertFalse(policy().toString().contains(B));
        assertEquals(A,J.valueToTree(policy()).get("leaderNameSha256").get(0).textValue());
        assertThrows(IllegalArgumentException.class,()->new Policy(RULE,List.of(A,A)));
        assertThrows(IllegalArgumentException.class,()->new Policy(RULE,List.of("https://example.invalid")));
        assertThrows(IllegalArgumentException.class,()->new Policy("M-V3",List.of(A)));
        var raw=J.createObjectNode();raw.put("ruleId",RULE);raw.putArray("leaderNameSha256").add(B).add(A);
        assertEquals(policy(),ElmoLeaderStoredEvaluator.policy(raw,false));assertThrows(IllegalArgumentException.class,()->ElmoLeaderStoredEvaluator.policy(raw,true));
        raw.put("extra",true);assertThrows(IllegalArgumentException.class,()->ElmoLeaderStoredEvaluator.policy(raw,false));
    }
    @Test void literalSameResponseOnlyAndSingleEvidence(){
        var s=snapshot(false);var out=evaluate(s,receipt(s,true,List.of(A,B,B)));assertEquals("PARTIAL",out.verdict());assertEquals(List.of(POSITIVE),out.reasonCodes());assertFalse(out.complete());assertEquals(1,out.matchedEvidenceCount());assertEquals(0,out.omittedEvidenceCount());assertEquals(List.of(new EvidenceRef(SOURCE,IMPORT,"OBSERVATION",null)),out.evidence());
        assertEquals("NO_DATA",evaluate(s,receipt(s,false,List.of(A))).verdict());assertEquals("NO_DATA",evaluate(s,receipt(s,true,List.of(C))).verdict());assertEquals("NO_DATA",evaluate(s,receipt(s,true,List.of())).verdict());
        var stale=snapshot(true);assertEquals("NO_DATA",evaluate(stale,receipt(stale,true,List.of(A))).verdict());
        var empty=receipt(s,true,List.of(A));var o=(ObjectNode)empty.get("observation");o.put("answerChars",0);o.put("answerSha256",EMPTY_SHA);assertEquals("NO_DATA",evaluate(s,empty).verdict());
        o.put("answerState","NO_EXTRACTED_TEXT");o.putNull("answerChars");o.putNull("answerSha256");assertEquals("NO_DATA",evaluate(s,empty).verdict());
    }
    @Test void rejectsMalformedProvenanceEvenWhenNoIntersection(){
        var s=snapshot(false);var bad=receipt(s,false,List.of(C));((ObjectNode)bad.get("observation")).put("brandMentioned","false");assertThrows(Problem.class,()->evaluate(s,bad));
        var empty=receipt(s,true,List.of(A));((ObjectNode)empty.get("observation")).put("answerChars",0);assertThrows(Problem.class,()->evaluate(s,empty));
        var nonempty=receipt(s,true,List.of(A));((ObjectNode)nonempty.get("observation")).put("answerSha256",EMPTY_SHA);assertThrows(Problem.class,()->evaluate(s,nonempty));
        var future=receipt(s,true,List.of(A));((ObjectNode)future.get("observation")).put("observedAt",AT.plusSeconds(1).toString());assertThrows(Problem.class,()->evaluate(s,future));
        var wrong=receipt(s,true,List.of(A));wrong.put("workspaceId",UUID.randomUUID().toString());assertThrows(Problem.class,()->evaluate(s,wrong));
        var flag=receipt(s,true,List.of(A));flag.put("authorizesMetricPass",false);assertThrows(Problem.class,()->evaluate(s,flag));
    }
    @Test void authoritativeMicrosecondProjectionAcceptsOnlyHalfMicrosecondRounding(){
        var s=snapshot(false);var roundedDown=receipt(s,true,List.of(A));
        ((ObjectNode)roundedDown.get("observation")).put("observedAt",s.observationAt().plusNanos(500).toString());
        assertEquals("PARTIAL",evaluate(s,roundedDown).verdict());
        var roundedUp=receipt(s,true,List.of(A));
        ((ObjectNode)roundedUp.get("observation")).put("observedAt",s.observationAt().minusNanos(500).toString());
        assertEquals("PARTIAL",evaluate(s,roundedUp).verdict());
        ((ObjectNode)roundedDown.get("observation")).put("observedAt",s.observationAt().plusNanos(501).toString());
        assertThrows(Problem.class,()->evaluate(s,roundedDown));
        ((ObjectNode)roundedUp.get("observation")).put("observedAt",s.observationAt().minusNanos(501).toString());
        assertThrows(Problem.class,()->evaluate(s,roundedUp));
    }
    @Test void sharedLegacyEvidenceAndHistoricalUnsupported(){
        var s=snapshot(false);var r=receipt(s,true,List.of(A));((ObjectNode)r.get("observation")).withArray("citations").addObject().put("urlSha256",A);
        var selected=List.of("M-V3",RULE);var d=List.of(new SourceData(s,r,WS));var engine=new StoredImportEvaluator();
        var legacy=engine.evaluate(plan(selected,List.of(s),null,StoredImportEvaluator.REVISION_V4),d);
        var modern=engine.evaluate(plan(selected,List.of(s),policy(),StoredImportEvaluator.REVISION_V10),d);
        assertEquals(legacy.getFirst(),modern.getFirst());assertEquals("SKIPPED",legacy.get(1).status());assertEquals("PARTIAL",modern.get(1).verdict());
        assertEquals(modern.getFirst().evidence(),modern.get(1).evidence());
    }
    @Test void sourceAdmissionAndMissingElmo(){
        assertFalse(StoredImportEvaluator.v10SelectionsAllowed(List.of(RULE),List.of()));
        assertFalse(StoredImportEvaluator.v10SelectionsAllowed(List.of(RULE),List.of(new SourceSelection(Ga4AiReferralStoredEvaluator.SOURCE,IMPORT))));
        assertFalse(StoredImportEvaluator.v10SelectionsAllowed(List.of(RULE),List.of(new SourceSelection(LighthouseStoredEvaluator.SOURCE,IMPORT))));
        assertFalse(StoredImportEvaluator.v10SelectionsAllowed(List.of(RULE),List.of(new SourceSelection(GscJointStoredEvaluator.SOURCE,IMPORT))));
        assertTrue(StoredImportEvaluator.v10SelectionsAllowed(List.of(RULE),List.of(new SourceSelection("CRAWLSEO",IMPORT))));
        var other=new SourceSnapshot("CRAWLSEO",IMPORT,CONFIG,"v0.4.0","crawlseo-issues-v1",A,B,AT.minusSeconds(1),AT.minusSeconds(2),"SELECTED_RUN_CREATED_AT","FRESH");
        var out=new StoredImportEvaluator().evaluate(plan(List.of(RULE),List.of(other),policy(),StoredImportEvaluator.REVISION_V10),List.of(new SourceData(other,J.createObjectNode(),WS))).getFirst();
        assertEquals("NO_DATA",out.verdict());assertTrue(out.evidence().isEmpty());
    }
}
