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
class StoredImportCanonryAgentJourneyContractTest {
    private static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CFG=new UUID(0,3),IMPORT=new UUID(0,4),CONNECTOR=new UUID(0,5);
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),DOMAIN="audit.example.com";
    private static final Instant PLAN=Instant.parse("2026-02-01T00:00:00Z"),OBS=PLAN.minusSeconds(30*86400L),START=PLAN.minusSeconds(60),END=START.plusSeconds(5);
    private static final ObjectMapper J=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void v23OnlyS02AndRecursiveV22ResidualAdmission(){
        var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);var gsc=select("GSC_PAGE_CSV");
        assertTrue(StoredImportEvaluator.currentJourneyFamily(List.of("S-02")));assertFalse(StoredImportEvaluator.currentJourneyFamily(List.of("S-01","X-90000")));
        assertTrue(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(journey)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(journey,traffic)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(traffic)));
        assertTrue(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02","S-01"),List.of(journey,manifest)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02","S-01"),List.of(journey,manifest,gsc)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01"),List.of(journey,manifest)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02","S-01"),List.of(journey)));
        var rules=List.of("S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8");
        assertTrue(StoredImportEvaluator.journeySelectionsAllowed(rules,List.of(journey,manifest,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(rules,List.of(journey,manifest,video,passages,readiness,traffic,har,delivery,gsc)));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02","S-01"),List.of(journey,new SourceSelection(manifest.source(),journey.importId()))));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.journeyPriorRevision(rules,List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V21,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-68"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V20,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","F-06"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V19,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-66"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V18,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-65"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V17,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-07"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V16,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-X8"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V15,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V14,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","N-44"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V13,StoredImportEvaluator.journeyPriorRevision(List.of("S-02","M-76"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V12,StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V23,List.of("S-02","S-01","M-66","M-65","M-07","M-X8","S-12","N-44","M-76","M-23")));
        assertFalse(SUPPORTED_V22.contains("S-02"));assertTrue(SUPPORTED_V23.contains("S-02"));assertFalse(SUPPORTED_V23.contains("X-90000"));
    }
    @Test void archivedV22S02StaysUnsupportedAndMissingJourneyPreservesExactResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);var rules=List.of("M-76","N-44","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01","S-02");var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V22,rules,source,StoredImportEvaluator.manifestPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());for(var old:before.subList(1,10)){assertEquals("NO_DATA",old.verdict());assertEquals("COMPLETED",old.status());}
        assertEquals("SKIPPED",before.getLast().status());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());assertNull(before.getLast().canonryAgentJourneyOutcome());
        var current=plan(StoredImportEvaluator.REVISION_V23,rules,source,StoredImportEvaluator.journeyPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,10),after.subList(0,10));
        assertEquals("COMPLETED",after.getLast().status());assertEquals("NO_DATA",after.getLast().verdict());assertEquals(List.of("FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED"),after.getLast().reasonCodes());
        assertNotNull(after.getLast().canonryAgentJourneyOutcome());assertTrue(after.getLast().evidence().isEmpty());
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
