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
class StoredImportCanonryPageFindingContractTest {
    private static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CFG=new UUID(0,3),IMPORT=new UUID(0,4),CONNECTOR=new UUID(0,5);
    private static final String A="a".repeat(64),B="b".repeat(64),C="c".repeat(64),DOMAIN="audit.example.com";
    private static final Instant PLAN=Instant.parse("2026-02-01T00:00:00Z"),OBS=PLAN.minusSeconds(30*86400L),START=PLAN.minusSeconds(60),END=START.plusSeconds(5);
    private static final ObjectMapper J=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void v13OuterDispatchRetainsSharedSourceAndExactPriorAdmission(){
        var canonry=select("CANONRY");var browser=select(BrowserComparisonStoredEvaluator.SOURCE);var elmo=select("ELMO");
        assertTrue(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(canonry)));
        assertTrue(StoredImportEvaluator.canonrySelectionsAllowed(List.of("N-43"),List.of(elmo)));
        assertTrue(StoredImportEvaluator.canonrySelectionsAllowed(List.of("F-12","M-23"),List.of(browser)));
        assertTrue(StoredImportEvaluator.canonrySelectionsAllowed(List.of("F-12","F-17"),List.of(canonry,elmo)));
        assertTrue(StoredImportEvaluator.canonrySelectionsAllowed(List.of("F-12","M-23","M-12"),List.of(browser,canonry)));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("F-12","M-23","M-12"),List.of(browser)));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(browser)));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(select(LighthouseStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(select(Ga4AiReferralStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(select(GscJointStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of()));
        assertFalse(StoredImportEvaluator.canonrySelectionsAllowed(List.of("M-76"),List.of(canonry,new SourceSelection("CRAWLSEO",canonry.importId()))));
        assertEquals(StoredImportEvaluator.REVISION_V12,StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V13,List.of("M-76","M-23")));
        assertEquals(StoredImportEvaluator.REVISION_V11,StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V13,List.of("M-76","M-18")));
        assertNull(StoredImportEvaluator.effectiveBrowserRevision(StoredImportEvaluator.REVISION_V13,List.of("M-76")));
    }
    @Test void recordedV11V12UnsupportedCanonryLabelsStayOldAndV13SharesM12Page()throws Exception{
        var verified=fixture();var snapshot=canonryFindingSnapshot(verified.snapshot());var raw=J.<JsonNode>valueToTree(verified.receipt());
        var oldData=new SourceData(snapshot,raw,WS);var newData=new SourceData(snapshot,raw,WS,null,null,null,null,verified);
        var evaluator=new StoredImportEvaluator();
        for(String revision:List.of(StoredImportEvaluator.REVISION_V11,StoredImportEvaluator.REVISION_V12)){
            String browserRule=StoredImportEvaluator.REVISION_V11.equals(revision)?"M-18":"M-23";
            var rules=List.of(browserRule,"M-76");
            var admitted=StoredImportEvaluator.browserPlanSupported(revision,rules,List.of(snapshot));
            var archived=plan(revision,rules,snapshot,admitted);
            var prior=evaluator.evaluate(archived,List.of(oldData));assertEquals("NO_DATA",prior.getFirst().verdict());
            assertEquals("SKIPPED",prior.getLast().status());assertEquals(List.of("RULE_UNSUPPORTED"),prior.getLast().reasonCodes());assertNull(prior.getLast().canonryOutcome());
            var current=plan(StoredImportEvaluator.REVISION_V13,rules,snapshot,StoredImportEvaluator.canonryPlanSupported(rules,List.of(snapshot)));
            var now=evaluator.evaluate(current,List.of(newData));assertEquals(prior.getFirst(),now.getFirst());assertEquals("PARTIAL",now.getLast().verdict());
            assertEquals(revision,StoredImportEvaluator.canonryPriorRevision(rules,List.of(snapshot)));
        }
        var previous=plan(StoredImportEvaluator.REVISION_V4,List.of("M-12"),snapshot,SUPPORTED);
        var prior=evaluator.evaluate(previous,List.of(oldData)).getFirst();assertEquals("PARTIAL",prior.verdict());
        var rules=List.of("M-12","M-76");
        var mixed=plan(StoredImportEvaluator.REVISION_V13,rules,snapshot,StoredImportEvaluator.canonryPlanSupported(rules,List.of(snapshot)));
        var now=evaluator.evaluate(mixed,List.of(newData));assertEquals(prior,now.getFirst());assertEquals("PARTIAL",now.getLast().verdict());
        assertTrue(now.getLast().evidence().containsAll(prior.evidence()));assertEquals(2,now.stream().flatMap(r->r.evidence().stream()).distinct().count());
        var group=CanonryPageFindingStoredEvaluator.projectGroups(now.getLast().canonryOutcome(),ref->new UUID(0,ref.ordinal()+("PAGE".equals(ref.kind())?1000:0))).getFirst();
        assertEquals(11,J.valueToTree(group).size());assertEquals("CANONRY_RETAINED_PAGE_FINDING",group.kind());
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
