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
class StoredImportElmoAuditManifestContractTest {
    private static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CFG=new UUID(0,3),IMPORT=new UUID(0,4),CONNECTOR=new UUID(0,5);
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),DOMAIN="audit.example.com";
    private static final Instant PLAN=Instant.parse("2026-02-01T00:00:00Z"),OBS=PLAN.minusSeconds(30*86400L),START=PLAN.minusSeconds(60),END=START.plusSeconds(5);
    private static final ObjectMapper J=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void v22OnlyS01AndRecursiveV21ResidualAdmission(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);var serp=select(SerpAdvancedStoredEvaluator.SOURCE);var canonry=select("CANONRY");var browser=select(BrowserComparisonStoredEvaluator.SOURCE);var gsc=select("GSC_PAGE_CSV");
        assertTrue(StoredImportEvaluator.currentManifestFamily(List.of("S-01")));assertFalse(StoredImportEvaluator.currentManifestFamily(List.of("M-66","X-90000")));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,video,passages,readiness,traffic,har,delivery,gsc)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-68"),List.of(manifest,video,gsc)));
        assertFalse(StoredImportEvaluator.videoSelectionsAllowed(List.of("M-68"),List.of(manifest,video)));
        assertEquals(StoredImportEvaluator.REVISION_V21,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-68"),List.of()));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","F-06"),List.of(passages)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,passages,readiness,traffic,har,delivery,gsc)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","F-06"),List.of(manifest,passages,gsc)));
        assertFalse(StoredImportEvaluator.passagesSelectionsAllowed(List.of("F-06"),List.of(manifest,passages)));
        assertEquals(StoredImportEvaluator.REVISION_V20,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","F-06"),List.of()));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01"),List.of(manifest,gsc)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01"),List.of(gsc)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66"),List.of(manifest,readiness)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66"),List.of(readiness)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66"),List.of(manifest,readiness,gsc)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65"),List.of(manifest,readiness,traffic)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65"),List.of(manifest,readiness,traffic,gsc)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65","M-07"),List.of(manifest,readiness,traffic,har)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65","M-07"),List.of(manifest,readiness,traffic,har,gsc)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65","M-07","M-X8"),List.of(manifest,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65","M-07","M-X8"),List.of(manifest,readiness,traffic,har,delivery,gsc)));
        assertTrue(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-66","M-65","M-07","M-X8","S-12","N-44","M-76","M-23","M-12"),List.of(manifest,readiness,traffic,har,delivery,serp,canonry,browser)));
        assertFalse(StoredImportEvaluator.manifestSelectionsAllowed(List.of("S-01","M-12"),List.of(manifest,new SourceSelection("CRAWLSEO",manifest.importId()))));
        assertFalse(StoredImportEvaluator.readinessSelectionsAllowed(List.of("M-66"),List.of(manifest,readiness)));
        assertFalse(StoredImportEvaluator.trafficSelectionsAllowed(List.of("M-65"),List.of(manifest,traffic)));
        assertFalse(StoredImportEvaluator.harSelectionsAllowed(List.of("M-07"),List.of(manifest,har)));
        assertFalse(StoredImportEvaluator.deliverySelectionsAllowed(List.of("M-X8"),List.of(manifest,delivery)));
        assertFalse(StoredImportEvaluator.serpSelectionsAllowed(StoredImportEvaluator.REVISION_V15,List.of("S-12"),List.of(manifest,serp)));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(StoredImportEvaluator.REVISION_V12,List.of("M-23"),List.of(manifest,browser)));
        assertEquals(StoredImportEvaluator.REVISION_V19,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-66","M-65","M-07","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V18,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-65","M-07","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V17,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-07","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V16,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-X8","S-12"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V15,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","S-12","N-44"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V14,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","N-44"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V13,StoredImportEvaluator.manifestPriorRevision(List.of("S-01","M-76"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V12,StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V22,List.of("S-01","M-66","M-65","M-07","M-X8","S-12","N-44","M-76","M-23")));
        assertFalse(SUPPORTED_V21.contains("S-01"));assertTrue(SUPPORTED_V22.contains("S-01"));assertFalse(SUPPORTED_V22.contains("X-90000"));
    }
    @Test void archivedV21S01StaysUnsupportedAndMissingManifestPreservesExactResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);var rules=List.of("M-76","N-44","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01");var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V21,rules,source,StoredImportEvaluator.videoPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());for(var old:before.subList(1,9)){assertEquals("NO_DATA",old.verdict());assertEquals("COMPLETED",old.status());}
        assertEquals("SKIPPED",before.getLast().status());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());assertNull(before.getLast().manifestOutcome());
        var current=plan(StoredImportEvaluator.REVISION_V22,rules,source,StoredImportEvaluator.manifestPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,9),after.subList(0,9));
        assertEquals("COMPLETED",after.getLast().status());assertEquals("NO_DATA",after.getLast().verdict());assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),after.getLast().reasonCodes());
        assertNotNull(after.getLast().manifestOutcome());assertTrue(after.getLast().evidence().isEmpty());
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

    @Test void v24SharesManifestOnlyWhenS01RemainsAndRejectsUnrelatedSelections(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70"),List.of()));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70"),List.of(journey)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-01"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-01"),List.of(manifest,journey)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-02"),List.of(manifest,journey)));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-02"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-01","S-02"),List.of(manifest,journey)));
        assertEquals(StoredImportEvaluator.REVISION_V23,StoredImportEvaluator.lastmodPriorRevision(List.of("M-70","S-01","S-02"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.lastmodPriorRevision(List.of("M-70","S-01"),List.of()));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","M-68"),List.of(manifest,video)));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","M-68"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,journey,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-01"),List.of(manifest,new SourceSelection(ElmoAuditManifestStoredEvaluator.SOURCE,UUID.randomUUID()))));
        assertFalse(StoredImportEvaluator.lastmodSelectionsAllowed(List.of("M-70","S-02"),List.of(manifest,new SourceSelection(CanonryAgentJourneyStoredEvaluator.SOURCE,manifest.importId()))));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(manifest,journey)));
        assertFalse(SUPPORTED_V23.contains("M-70"));assertTrue(SUPPORTED_V24.contains("M-70"));assertFalse(StoredImportEvaluator.lastmodRule(StoredImportEvaluator.REVISION_V23,"M-70"));
    }
    @Test void v25SharesManifestOnlyWhenS01RemainsAndRejectsUnrelatedSelections(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10"),List.of()));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10"),List.of(journey)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("M-70","N-10"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("M-70","N-10","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("M-70","N-10","S-02"),List.of(journey)));
        assertEquals(StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.freshnessPriorRevision(List.of("M-70","N-10","S-01","S-02"),List.of()));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-01"),List.of(manifest,journey)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-02"),List.of(manifest,journey)));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-02"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-01","S-02"),List.of(manifest,journey)));
        assertEquals(StoredImportEvaluator.REVISION_V23,StoredImportEvaluator.freshnessPriorRevision(List.of("N-10","S-01","S-02"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.freshnessPriorRevision(List.of("N-10","S-01"),List.of()));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","M-68"),List.of(manifest,video)));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","M-68"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,journey,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-01"),List.of(manifest,new SourceSelection(ElmoAuditManifestStoredEvaluator.SOURCE,UUID.randomUUID()))));
        assertFalse(StoredImportEvaluator.freshnessSelectionsAllowed(List.of("N-10","S-02"),List.of(manifest,new SourceSelection(CanonryAgentJourneyStoredEvaluator.SOURCE,manifest.importId()))));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(manifest,journey)));
        assertFalse(SUPPORTED_V24.contains("N-10"));assertTrue(SUPPORTED_V25.contains("N-10"));assertFalse(StoredImportEvaluator.freshnessRule(StoredImportEvaluator.REVISION_V24,"N-10"));
    }
    @Test void v26SharesManifestWhenAnyPriorManifestRuleRemainsAndRejectsUnrelatedSelections(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56"),List.of()));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56"),List.of(journey)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","N-10"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","N-10","M-70","S-01"),List.of(manifest)));
        assertEquals(StoredImportEvaluator.REVISION_V25,StoredImportEvaluator.sameasPriorRevision(List.of("M-56","N-10","M-70","S-01","S-02"),List.of()));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-70","M-56"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-70","M-56","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-70","M-56","S-02"),List.of(journey)));
        assertEquals(StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.sameasPriorRevision(List.of("M-70","M-56","S-01","S-02"),List.of()));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-01"),List.of(manifest,journey)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-02"),List.of(manifest,journey)));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-02"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-01","S-02"),List.of(manifest,journey)));
        assertEquals(StoredImportEvaluator.REVISION_V23,StoredImportEvaluator.sameasPriorRevision(List.of("M-56","S-01","S-02"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.sameasPriorRevision(List.of("M-56","S-01"),List.of()));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","M-68"),List.of(manifest,video)));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","M-68"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,journey,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-01"),List.of(manifest,new SourceSelection(ElmoAuditManifestStoredEvaluator.SOURCE,UUID.randomUUID()))));
        assertFalse(StoredImportEvaluator.sameasSelectionsAllowed(List.of("M-56","S-02"),List.of(manifest,new SourceSelection(CanonryAgentJourneyStoredEvaluator.SOURCE,manifest.importId()))));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(manifest,journey)));
        assertFalse(SUPPORTED_V25.contains("M-56"));assertTrue(SUPPORTED_V26.contains("M-56"));assertFalse(StoredImportEvaluator.sameasRule(StoredImportEvaluator.REVISION_V25,"M-56"));
    }
    @Test void v27SharesManifestWhenAnyPriorManifestRuleRemainsAndRejectsUnrelatedSelections(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63"),List.of()));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63"),List.of(journey)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","N-10"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","N-10","M-70","S-01"),List.of(manifest)));
        assertEquals(StoredImportEvaluator.REVISION_V25,StoredImportEvaluator.reachabilityPriorRevision(List.of("M-63","N-10","M-70","S-01","S-02"),List.of()));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-70","M-63"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-70","M-63","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-70","M-63","S-02"),List.of(journey)));
        assertEquals(StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.reachabilityPriorRevision(List.of("M-70","M-63","S-01","S-02"),List.of()));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-01"),List.of(manifest,journey)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-02"),List.of(manifest,journey)));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-02"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-01","S-02"),List.of(manifest,journey)));
        assertEquals(StoredImportEvaluator.REVISION_V23,StoredImportEvaluator.reachabilityPriorRevision(List.of("M-63","S-01","S-02"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.reachabilityPriorRevision(List.of("M-63","S-01"),List.of()));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","M-68"),List.of(manifest,video)));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","M-68"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,journey,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-01"),List.of(manifest,new SourceSelection(ElmoAuditManifestStoredEvaluator.SOURCE,UUID.randomUUID()))));
        assertFalse(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","S-02"),List.of(manifest,new SourceSelection(CanonryAgentJourneyStoredEvaluator.SOURCE,manifest.importId()))));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(manifest,journey)));
        assertFalse(SUPPORTED_V26.contains("M-63"));assertTrue(SUPPORTED_V27.contains("M-63"));assertFalse(StoredImportEvaluator.reachabilityRule(StoredImportEvaluator.REVISION_V26,"M-63"));
        assertEquals(StoredImportEvaluator.REVISION_V26,StoredImportEvaluator.reachabilityPriorRevision(List.of("M-63","M-56","N-10","M-70","S-01","S-02"),List.of()));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","M-56","N-10","M-70","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.reachabilitySelectionsAllowed(List.of("M-63","M-56","N-10","M-70","S-02"),List.of(journey)));
    }
    @Test void v28SharesManifestWhenAnyPriorManifestRuleRemainsAndRejectsUnrelatedSelections(){
        var manifest=select(ElmoAuditManifestStoredEvaluator.SOURCE);var journey=select(CanonryAgentJourneyStoredEvaluator.SOURCE);var video=select(HarVideoResponseStoredEvaluator.SOURCE);var passages=select(ElmoArticlePassagesStoredEvaluator.SOURCE);var readiness=select(ElmoAgentReadinessStoredEvaluator.SOURCE);var traffic=select(CanonryTrafficEventsStoredEvaluator.SOURCE);var har=select(HarImageResponseStoredEvaluator.SOURCE);var delivery=select(LighthouseDeliveryStoredEvaluator.SOURCE);
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26"),List.of(manifest)));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26"),List.of()));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26"),List.of(journey)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","N-10"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","N-10","M-70","S-01"),List.of(manifest)));
        assertEquals(StoredImportEvaluator.REVISION_V25,StoredImportEvaluator.pricingPriorRevision(List.of("N-26","N-10","M-70","S-01","S-02"),List.of()));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("M-70","N-26"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("M-70","N-26","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("M-70","N-26","S-02"),List.of(journey)));
        assertEquals(StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.pricingPriorRevision(List.of("M-70","N-26","S-01","S-02"),List.of()));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-01"),List.of(manifest,journey)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-02"),List.of(manifest,journey)));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-02"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-01","S-02"),List.of(manifest,journey)));
        assertEquals(StoredImportEvaluator.REVISION_V23,StoredImportEvaluator.pricingPriorRevision(List.of("N-26","S-01","S-02"),List.of()));
        assertEquals(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.pricingPriorRevision(List.of("N-26","S-01"),List.of()));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-68"),List.of(video)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-68"),List.of(manifest,video)));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-68"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-02","S-01","M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(manifest,journey,video,passages,readiness,traffic,har,delivery)));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-01"),List.of(manifest,new SourceSelection(ElmoAuditManifestStoredEvaluator.SOURCE,UUID.randomUUID()))));
        assertFalse(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","S-02"),List.of(manifest,new SourceSelection(CanonryAgentJourneyStoredEvaluator.SOURCE,manifest.importId()))));
        assertFalse(StoredImportEvaluator.journeySelectionsAllowed(List.of("S-02"),List.of(manifest,journey)));
        assertFalse(SUPPORTED_V27.contains("N-26"));assertTrue(SUPPORTED_V28.contains("N-26"));assertFalse(StoredImportEvaluator.pricingRule(StoredImportEvaluator.REVISION_V27,"N-26"));
        assertEquals(StoredImportEvaluator.REVISION_V26,StoredImportEvaluator.pricingPriorRevision(List.of("N-26","M-56","N-10","M-70","S-01","S-02"),List.of()));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-56","N-10","M-70","S-01"),List.of(manifest)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-56","N-10","M-70","S-02"),List.of(journey)));
        assertTrue(StoredImportEvaluator.pricingSelectionsAllowed(List.of("N-26","M-63","M-56","N-10","M-70","S-01"),List.of(manifest)));
        assertEquals(StoredImportEvaluator.REVISION_V27,StoredImportEvaluator.pricingPriorRevision(List.of("N-26","M-63","M-56","N-10","M-70","S-01"),List.of()));
    }
    @Test void archivedV23M70UnsupportedVersusV24AbsentSourceAndPriorResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);
        var rules=List.of("M-76","M-68","F-06","M-66","M-65","M-07","M-X8","S-01","S-02","M-70");
        var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V23,rules,source,StoredImportEvaluator.journeyPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());assertEquals("SKIPPED",before.getLast().status());assertNull(before.getLast().manifestOutcome());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());
        var current=plan(StoredImportEvaluator.REVISION_V24,rules,source,StoredImportEvaluator.lastmodPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,9),after.subList(0,9));
        assertEquals("NO_DATA",after.getLast().verdict());assertTrue(after.getLast().manifestOutcome().lastmod());assertTrue(after.getLast().evidence().isEmpty());
    }
    @Test void archivedV24N10UnsupportedVersusV25AbsentSourceAndPriorResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);
        var rules=List.of("M-76","M-68","F-06","M-66","M-65","M-07","M-X8","S-01","S-02","M-70","N-10");
        var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V24,rules,source,StoredImportEvaluator.lastmodPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());assertEquals("SKIPPED",before.getLast().status());assertNull(before.getLast().manifestOutcome());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());
        var current=plan(StoredImportEvaluator.REVISION_V25,rules,source,StoredImportEvaluator.freshnessPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,10),after.subList(0,10));
        assertEquals("NO_DATA",after.getLast().verdict());assertTrue(after.getLast().manifestOutcome().freshness());assertTrue(after.getLast().evidence().isEmpty());
    }
    @Test void archivedV25M56UnsupportedVersusV26AbsentSourceAndPriorResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);
        var rules=List.of("M-76","M-68","F-06","M-66","M-65","M-07","M-X8","S-01","S-02","M-70","N-10","M-56");
        var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V25,rules,source,StoredImportEvaluator.freshnessPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());assertEquals("SKIPPED",before.getLast().status());assertNull(before.getLast().manifestOutcome());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());
        var current=plan(StoredImportEvaluator.REVISION_V26,rules,source,StoredImportEvaluator.sameasPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,11),after.subList(0,11));
        assertEquals("NO_DATA",after.getLast().verdict());assertTrue(after.getLast().manifestOutcome().sameas());assertTrue(after.getLast().evidence().isEmpty());
    }
    @Test void archivedV26M63UnsupportedVersusV27AbsentSourceAndPriorResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);
        var rules=List.of("M-76","M-68","F-06","M-66","M-65","M-07","M-X8","S-01","S-02","M-70","N-10","M-56","M-63");
        var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V26,rules,source,StoredImportEvaluator.sameasPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());assertEquals("SKIPPED",before.getLast().status());assertNull(before.getLast().manifestOutcome());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());
        var current=plan(StoredImportEvaluator.REVISION_V27,rules,source,StoredImportEvaluator.reachabilityPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,12),after.subList(0,12));
        assertEquals("NO_DATA",after.getLast().verdict());assertTrue(after.getLast().manifestOutcome().reachability());assertTrue(after.getLast().evidence().isEmpty());
    }
    @Test void archivedV27N26UnsupportedVersusV28AbsentSourceAndPriorResidual()throws Exception{
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);
        var rules=List.of("M-76","M-68","F-06","M-66","M-65","M-07","M-X8","S-01","S-02","M-70","N-10","M-56","M-63","N-26");
        var evaluator=new StoredImportEvaluator();
        var historical=plan(StoredImportEvaluator.REVISION_V27,rules,source,StoredImportEvaluator.reachabilityPlanSupported(rules,List.of(source)));
        var before=evaluator.evaluate(historical,List.of(data));
        assertEquals("PARTIAL",before.getFirst().verdict());assertEquals("SKIPPED",before.getLast().status());assertNull(before.getLast().manifestOutcome());assertEquals(List.of("RULE_UNSUPPORTED"),before.getLast().reasonCodes());
        var current=plan(StoredImportEvaluator.REVISION_V28,rules,source,StoredImportEvaluator.pricingPlanSupported(rules,List.of(source)));
        var after=evaluator.evaluate(current,List.of(data));assertEquals(before.subList(0,13),after.subList(0,13));
        assertEquals("NO_DATA",after.getLast().verdict());assertTrue(after.getLast().manifestOutcome().pricing());assertTrue(after.getLast().evidence().isEmpty());
    }
    @Test void narrowNoDataShapesCannotMasqueradeAsOtherManifestRules(){
        var verified=fixture();var source=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var data=new SourceData(source,raw,WS,null,null,null,null,verified);var evaluator=new StoredImportEvaluator();
        var lastmod=ElmoAuditManifestStoredEvaluator.evaluateLastmod("M-70",null);
        var freshness=ElmoAuditManifestStoredEvaluator.evaluateFreshness("N-10",null);
        var inventory=ElmoAuditManifestStoredEvaluator.evaluate("S-01",null);
        var sameas=ElmoAuditManifestStoredEvaluator.evaluateSameas("M-56",null);
        var reachability=ElmoAuditManifestStoredEvaluator.evaluateReachability("M-63",null);
        var pricing=ElmoAuditManifestStoredEvaluator.evaluatePricing("N-26",null);
        // All three zero-evidence verdicts share the same missing-source reason, not the same rule-specific missing set.
        assertEquals(lastmod.reasonCodes(),freshness.reasonCodes());assertEquals(inventory.reasonCodes(),freshness.reasonCodes());
        assertNotEquals(lastmod.missingSources(),freshness.missingSources());assertNotEquals(inventory.missingSources(),freshness.missingSources());
        for(var revision:List.of(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.REVISION_V25,StoredImportEvaluator.REVISION_V26,StoredImportEvaluator.REVISION_V27,StoredImportEvaluator.REVISION_V28)){
            var rules=switch(revision){
                case StoredImportEvaluator.REVISION_V22 -> List.of("M-76","S-01");
                case StoredImportEvaluator.REVISION_V24 -> List.of("M-76","S-01","M-70");
                case StoredImportEvaluator.REVISION_V25 -> List.of("M-76","S-01","M-70","N-10");
                case StoredImportEvaluator.REVISION_V26 -> List.of("M-76","S-01","M-70","N-10","M-56");
                case StoredImportEvaluator.REVISION_V27 -> List.of("M-76","S-01","M-70","N-10","M-56","M-63");
                default -> List.of("M-76","S-01","M-70","N-10","M-56","M-63","N-26");
            };
            var admitted=switch(revision){
                case StoredImportEvaluator.REVISION_V22 -> StoredImportEvaluator.manifestPlanSupported(rules,List.of(source));
                case StoredImportEvaluator.REVISION_V24 -> StoredImportEvaluator.lastmodPlanSupported(rules,List.of(source));
                case StoredImportEvaluator.REVISION_V25 -> StoredImportEvaluator.freshnessPlanSupported(rules,List.of(source));
                case StoredImportEvaluator.REVISION_V26 -> StoredImportEvaluator.sameasPlanSupported(rules,List.of(source));
                case StoredImportEvaluator.REVISION_V27 -> StoredImportEvaluator.reachabilityPlanSupported(rules,List.of(source));
                default -> StoredImportEvaluator.pricingPlanSupported(rules,List.of(source));
            };
            var pl=plan(revision,rules,source,admitted);var results=evaluator.evaluate(pl,List.of(data));
            StoredImportEvaluator.validateV11Partition(pl,results);
            for(String rule:rules){
                if("M-76".equals(rule))continue;
                for(var foreign:List.of(inventory,lastmod,freshness,sameas,reachability,pricing)){
                    if(("S-01".equals(rule)&&foreign==inventory)||("M-70".equals(rule)&&foreign==lastmod)||("N-10".equals(rule)&&foreign==freshness)||("M-56".equals(rule)&&foreign==sameas)||("M-63".equals(rule)&&foreign==reachability)||("N-26".equals(rule)&&foreign==pricing))continue;
                    var wrong=new Outcome(rule,"COMPLETED",foreign.verdict(),false,foreign.reasonCodes(),foreign.missingSources(),List.of(),0,0,
                        null,null,null,null,null,null,null,null,null,null,null,foreign);
                    var forged=new ArrayList<>(results);forged.set(rules.indexOf(rule),wrong);
                    assertThrows(IllegalArgumentException.class,()->StoredImportEvaluator.validateV11Partition(pl,forged),revision+" "+rule+" "+foreign.missingSources());
                }
            }
        }
    }
    @Test void positiveManifestShapesCannotMasqueradeAsOtherRules(){
        // Direct partition contract test only: the source proof is validated separately by the evaluator/repository.
        var source=new SourceSnapshot(ElmoAuditManifestStoredEvaluator.SOURCE,IMPORT,CFG,"owner-upload-v1","elmo-v0.8.2-audit-manifest-v1","elmo-audit-manifest-binding-v1",A,PLAN,OBS,"OWNER_DECLARED_REPORT_END","FRESH");
        var inventory=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.POSITIVE),
            List.of("ACTUAL_AUDIT_EXECUTION","CROSS_TOOL_CONCORDANCE","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_AUDIT_COVERAGE"),
            java.util.stream.IntStream.rangeClosed(1,39).mapToObj(i->new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,i)).toList(),39,0);
        var lastmod=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.LASTMOD_POSITIVE),
            List.of("ACTUAL_SITEMAP_ENTRY_VERIFICATION","CMS_CONTENT_CHANGE_HISTORY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","LASTMOD_DATE_ACCURACY","REPRESENTATIVE_SITEMAP_COVERAGE"),
            List.of(new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,24)),1,0);
        var freshness=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.FRESHNESS_POSITIVE),
            List.of("ACTUAL_CONTENT_FACT_VALIDITY","ACTUAL_PAGE_DATE_VERIFICATION","GSC_PAGE_TRAFFIC_PRIORITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_CONTENT_VALIDITY_REGISTRY","REPRESENTATIVE_CONTENT_COVERAGE"),
            List.of(new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,31)),1,0);
        var sameas=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.SAMEAS_POSITIVE),
            List.of("ACTUAL_VISIBLE_SOCIAL_LINK_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_SOCIAL_PROFILE_REGISTRY","PROFILE_OWNERSHIP_CONFIRMATION","PROFILE_STATUS_VERIFICATION","REPRESENTATIVE_MARKET_LANGUAGE_COVERAGE","SOCIAL_PROFILE_URL_CONCORDANCE"),
            List.of(new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,28)),1,0);
        var reachability=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.REACHABILITY_POSITIVE),
            List.of("ACTUAL_AI_BOT_UA_RESPONSE_DETAILS","CURRENT_SITE_RESPONSE_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","PROBE_SCOPE_AND_COVERAGE_VERIFICATION","VERIFIED_REAL_BOT_AVAILABILITY"),
            List.of(new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,6)),1,0);
        var pricing=new ElmoAuditManifestStoredEvaluator.Outcome("PARTIAL",List.of(ElmoAuditManifestStoredEvaluator.PRICING_POSITIVE),
            List.of("ACTUAL_VISIBLE_PRICE_AND_TERMS","APPROVED_BUSINESS_REFERENCE","CONTACT_GUARANTEE_RETURN_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","MARKET_CURRENCY_OFFER_CONCORDANCE","PRICING_LINK_AND_DESTINATION_VERIFICATION","REPRESENTATIVE_PAGE_COVERAGE"),
            List.of(new ElmoAuditManifestStoredEvaluator.Ref(ElmoAuditManifestStoredEvaluator.KIND,35)),1,0);
        for(var revision:List.of(StoredImportEvaluator.REVISION_V22,StoredImportEvaluator.REVISION_V24,StoredImportEvaluator.REVISION_V25,StoredImportEvaluator.REVISION_V26,StoredImportEvaluator.REVISION_V27,StoredImportEvaluator.REVISION_V28)){
            String rule=switch(revision){
                case StoredImportEvaluator.REVISION_V22 -> "S-01";
                case StoredImportEvaluator.REVISION_V24 -> "M-70";
                case StoredImportEvaluator.REVISION_V25 -> "N-10";
                case StoredImportEvaluator.REVISION_V26 -> "M-56";
                case StoredImportEvaluator.REVISION_V27 -> "M-63";
                default -> "N-26";
            };
            var pl=plan(revision,List.of(rule),source,Set.of(rule));
            var own="S-01".equals(rule)?inventory:"M-70".equals(rule)?lastmod:"N-10".equals(rule)?freshness:"M-56".equals(rule)?sameas:"M-63".equals(rule)?reachability:pricing;
            for(var candidate:List.of(inventory,lastmod,freshness,sameas,reachability,pricing)){
                var refs=candidate.evidence().stream().map(r->new EvidenceRef(source.source(),source.importId(),r.kind(),r.ordinal())).toList();
                var result=new Outcome(rule,"COMPLETED",candidate.verdict(),false,candidate.reasonCodes(),candidate.missingSources(),refs,candidate.matchedEvidenceCount(),0,
                    null,null,null,null,null,null,null,null,null,null,null,candidate);
                if(candidate==own)assertDoesNotThrow(()->StoredImportEvaluator.validateV11Partition(pl,List.of(result)));
                else assertThrows(IllegalArgumentException.class,()->StoredImportEvaluator.validateV11Partition(pl,List.of(result)),revision+" "+rule+" "+candidate.reasonCodes());
            }
        }
        var allRules=List.of("S-01","M-70","N-10","M-56","M-63","N-26");
        var allShapes=List.of(inventory,lastmod,freshness,sameas,reachability,pricing);
        var allPlan=plan(StoredImportEvaluator.REVISION_V28,allRules,source,Set.copyOf(allRules));
        var allResults=new ArrayList<Outcome>();
        for(int i=0;i<allRules.size();i++){
            var own=allShapes.get(i);
            var refs=own.evidence().stream().map(r->new EvidenceRef(source.source(),source.importId(),r.kind(),r.ordinal())).toList();
            allResults.add(new Outcome(allRules.get(i),"COMPLETED",own.verdict(),false,own.reasonCodes(),own.missingSources(),refs,own.matchedEvidenceCount(),0,
                null,null,null,null,null,null,null,null,null,null,null,own));
        }
        assertDoesNotThrow(()->StoredImportEvaluator.validateV11Partition(allPlan,allResults));
        for(int i=0;i<allRules.size();i++)for(var candidate:allShapes){
            if(candidate==allShapes.get(i))continue;
            var refs=candidate.evidence().stream().map(r->new EvidenceRef(source.source(),source.importId(),r.kind(),r.ordinal())).toList();
            var wrong=new Outcome(allRules.get(i),"COMPLETED",candidate.verdict(),false,candidate.reasonCodes(),candidate.missingSources(),refs,candidate.matchedEvidenceCount(),0,
                null,null,null,null,null,null,null,null,null,null,null,candidate);
            var forged=new ArrayList<>(allResults);forged.set(i,wrong);
            assertThrows(IllegalArgumentException.class,()->StoredImportEvaluator.validateV11Partition(allPlan,forged));
        }

    }
}
