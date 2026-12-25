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
import static ru.adops.app.StoredImportRepository.*;

/** Synthetic immutable fixtures only; checks revision/admission and shared old/new references. */
class StoredImportCanonryTrafficEventsContractTest {
    private static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CFG=new UUID(0,3),IMPORT=new UUID(0,4),CONNECTOR=new UUID(0,5);
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),DOMAIN="audit.example.com";
    private static final Instant PLAN=Instant.parse("2026-02-01T00:00:00Z"),OBS=PLAN.minusSeconds(30*86400L),START=PLAN.minusSeconds(60),END=START.plusSeconds(5);
    private static final ObjectMapper J=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void v18OnlyM65AndRecursiveV17ResidualAdmission(){
        var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);var serp=select(SerpAdvancedStoredEvaluator.SOURCE);var canonry=select("CANONRY");var browser=select(BrowserComparisonStoredEvaluator.SOURCE);var gsc=select("GSC_PAGE_CSV");
        assertTrue(StoredImportEvaluator.currentTrafficFamily(List.of("M-65")));assertFalse(StoredImportEvaluator.currentTrafficFamily(List.of("M-07","X-90000")));
        assertTrue(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65"),List.of(traffic)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65"),List.of(traffic,gsc)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65"),List.of(gsc)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07"),List.of(traffic)));
        assertTrue(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07"),List.of(traffic,har)));
        assertTrue(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07"),List.of(har)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07"),List.of(traffic,har,gsc)));
        assertTrue(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07","M-X8"),List.of(traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07","M-X8"),List.of(traffic,har,delivery,gsc)));
        assertTrue(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-07","M-X8","S-12","N-44","M-76","M-23","M-12"),List.of(traffic,har,delivery,serp,canonry,browser)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65","M-12"),List.of(traffic,new SourceSelection("CRAWLSEO",traffic.importId()))));
        assertFalse(StoredImportEvaluator.harSelectionsAllowed(List.of("M-07"),List.of(traffic,har)));
        assertFalse(StoredImportEvaluator.deliverySelectionsAllowed(List.of("M-X8"),List.of(traffic,delivery)));
        assertFalse(StoredImportEvaluator.serpSelectionsAllowed(StoredImportEvaluator.REVISION_V15,List.of("S-12"),List.of(traffic,serp)));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(traffic)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(StoredImportEvaluator.REVISION_V12,List.of("M-23"),List.of(traffic,browser)));
        assertEquals(StoredImportEvaluator.REVISION_V17,StoredImportEvaluator.trafficPriorRevision(List.of("M-65","M-07","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V16,StoredImportEvaluator.trafficPriorRevision(List.of("M-65","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V15,StoredImportEvaluator.trafficPriorRevision(List.of("M-65","S-12","N-44"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V14,StoredImportEvaluator.trafficPriorRevision(List.of("M-65","N-44"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V13,StoredImportEvaluator.trafficPriorRevision(List.of("M-65","M-76"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V12,StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V18,List.of("M-65","M-07","M-X8","S-12","N-44","M-76","M-23")));
        assertNull(StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V18,List.of("M-65","M-07","M-X8","N-46","M-76")));
        assertFalse(SUPPORTED_V17.contains("M-65"));assertTrue(SUPPORTED_V18.contains("M-65"));assertFalse(SUPPORTED_V18.contains("X-90000"));
    }
    @Test void archivedV17M65StaysUnsupportedAndMissingTrafficPreservesExactResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);var rules=List.of("M-76","N-44","S-12","M-X8","M-07","M-65");var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V17,rules,source,StoredImportEvaluator.harPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());for(var old:before.subList(1,5)){assertEquals("NO_DATA",old.verdict());assertEquals("COMPLETED",old.status());}
        assertEquals("SKIPPED",before.getLast().status());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());assertNull(before.getLast().trafficOutcome());
        var current=plan(StoredImportEvaluator.REVISION_V18,rules,source,StoredImportEvaluator.trafficPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,5),after.subList(0,5));
        assertEquals("COMPLETED",after.getLast().status());assertEquals("NO_DATA",after.getLast().verdict());assertEquals(List.of("FRESH_COMPATIBLE_CANONRY_TRAFFIC_EVENTS_REQUIRED"),after.getLast().reasonCodes());
        assertNotNull(after.getLast().trafficOutcome());assertTrue(after.getLast().evidence().isEmpty());
    }
    private static Plan plan(String revision,List<String> rules,SourceSnapshot source,Set<String> admitted){
        return new Plan(UUID.randomUUID(),PROJECT,CFG,"2026-12-23-v1",A,PLAN,PLAN.plusSeconds(900),rules,List.of(source),90,List.of(),
            rules.stream().filter(admitted::contains).toList(),rules.stream().filter(x->!admitted.contains(x)).toList(),revision);
    }
    private static CanonryPageFindingStoredEvaluator.Verified fixture(){
        var page=new Page(A,B,true,"html",200,"indexable","success",85.0,true,"healthy",null,false);
        String code="agent-skill-exposure.forms.weak";var issue=new Issue(CanonryPageFindingStoredEvaluator.stableId(code),true,code,IssueSource.PAGE_FINDING,null,"agent-skill-exposure",FindingType.MISSING,Disposition.ACTIONABLE,1,List.of(B),false);
        var src=new ArrayList<SourceEvidence>();int i=0;
        for(var endpoint:List.of(Endpoint.PROJECT,Endpoint.SCORE,Endpoint.CRAWL,Endpoint.PAGES,Endpoint.ISSUES,Endpoint.PROJECT_RECHECK))src.add(new SourceEvidence(endpoint,A,B,200,START.plusMillis(++i*100)));
        var receipt=new Receipt(WS,PROJECT,CONNECTOR,IMPORT,"v7.200.0","canonry-readiness-v1","provider-1","fixture","run-1",RunStatus.COMPLETED,END,new Score(true,85.0,OBS,1,1,0,0,true),
            new Crawl(true,true,"complete",true,"2.0","8.2.0",1,1,1,1,1L),new ListCoverage(CoverageState.COMPLETE_RETAINED,1L,1),List.of(page),new ListCoverage(CoverageState.COMPLETE_RETAINED,1L,1),
            new IssueCoverage(IssueState.AVAILABLE,EvidenceState.AVAILABLE,EvidenceState.AVAILABLE,1,1,0,0,C,OBS),List.of(issue),src);
        var env=J.createObjectNode();env.putObject("source").put("source","CANONRY").put("importId",IMPORT.toString()).put("configVersionId",CFG.toString()).put("sourceVersion","v7.200.0").put("normalizerRevision","canonry-readiness-v1").put("bindingRevision",A).put("normalizedSha256",B)
            .put("importedAt",MICRO.format(END.plusSeconds(2))).put("ageBasis","CANONRY_SCORE").put("freshness","FRESH").put("observationAt",MICRO.format(OBS));
        env.set("receipt",J.valueToTree(receipt));env.putObject("proof").put("connectorId",CONNECTOR.toString()).put("providerProjectId","provider-1").put("providerProjectName","fixture").put("providerRunId","run-1").put("expectedDomain",DOMAIN)
            .put("bindingSha256",A).put("requestSha256",C).put("createdAt",MICRO.format(START.minusSeconds(1))).put("startedAt",MICRO.format(START)).put("recordedAt",MICRO.format(END.plusSeconds(1))).put("finishedAt",MICRO.format(END.plusSeconds(2))).put("attempt",1);
        return CanonryPageFindingStoredReceiptDecoder.decode(new CanonryPageFindingStoredEvaluator.Context(WS,PROJECT,CFG,IMPORT,PLAN,90,DOMAIN),env);
    }
}
