package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;
import static ru.adops.app.BrowserComparisonStoredEvaluator.SOURCE;

class StoredImportBrowserComparisonContractTest {
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void admissionDoesNotWidenAnyResidualRevisionOrPermitDuplicateImportIds(){
        var browser=select(SOURCE);var page=select("GSC_PAGE_CSV");var elmo=select("ELMO");
        assertTrue(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18"),List.of(browser)));
        assertTrue(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18"),List.of(page)));
        assertTrue(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18","F-17"),List.of(browser,elmo)));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18","M-05"),List.of(browser)));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18"),List.of()));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-05"),List.of(browser)));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18","M-05"),List.of(browser,select(LighthouseStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18"),List.of(browser,select(Ga4AiReferralStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18"),List.of(browser,select(GscJointStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.v11SelectionsAllowed(List.of("M-18","M-05"),List.of(browser,new SourceSelection("CRAWLSEO",browser.importId()))));
        assertFalse(StoredImportEvaluator.v10SelectionsAllowed(List.of("F-17"),List.of(browser)));
        assertFalse(StoredImportEvaluator.v9SelectionsAllowed(List.of("M-V7"),List.of(browser)));
    }
    @Test void archivedV10WithUnsupportedBrowserRuleStaysV10AndSameOldEvidence(){
        var sample=ElmoLeaderStoredEvaluatorTest.snapshot(false);
        var receipt=ElmoLeaderStoredEvaluatorTest.receipt(sample,true,List.of(ElmoLeaderStoredEvaluatorTest.A));
        var input=new SourceData(sample,receipt,ElmoLeaderStoredEvaluatorTest.WS);
        var old=ElmoLeaderStoredEvaluatorTest.plan(List.of("F-17","M-18"),List.of(sample),ElmoLeaderStoredEvaluatorTest.policy(),StoredImportEvaluator.REVISION_V10);
        var expected=new StoredImportEvaluator().evaluate(old,List.of(input));
        assertEquals("PARTIAL",expected.getFirst().verdict());assertEquals("SKIPPED",expected.getLast().status());
        assertEquals(List.of("RULE_UNSUPPORTED"),expected.getLast().reasonCodes());
        assertNull(expected.getLast().browserOutcome());assertNull(expected.getFirst().browserOutcome());
        var modern=ElmoLeaderStoredEvaluatorTest.plan(List.of("F-17","M-18"),List.of(sample),ElmoLeaderStoredEvaluatorTest.policy(),StoredImportEvaluator.REVISION_V11);
        var actual=new StoredImportEvaluator().evaluate(modern,List.of(input));
        assertEquals(expected.getFirst(),actual.getFirst());
        assertEquals("NO_DATA",actual.getLast().verdict());assertEquals(List.of(BrowserComparisonStoredEvaluator.SOURCE_MISSING),actual.getLast().reasonCodes());
        assertEquals(List.of(),actual.getLast().browserOutcome().groups());
        assertEquals(StoredImportEvaluator.REVISION_V10,StoredImportEvaluator.v11LegacyRevision(modern.ruleIds(),modern.sources()));
        assertTrue(StoredImportEvaluator.elmoLeaderRevision(modern.evaluatorRevision(),modern.ruleIds(),modern.sources()));
    }
    @Test void oldPublicProjectionsOmitNewFields(){
        var json=new ObjectMapper();
        var old=new RuleView("M-18","SKIPPED","NO_DATA",false,List.of("RULE_UNSUPPORTED"),List.of(),List.of(),0,0);
        assertFalse(json.valueToTree(old).has("browserWitnessGroups"));assertFalse(json.valueToTree(old).has("authorizesMetricPass"));
        var evidence=new StoredImportService.EvidenceView(UUID.randomUUID(),"ELMO",UUID.randomUUID(),"a".repeat(64),"OBSERVATION",null,null,null,null);
        assertFalse(json.valueToTree(evidence).has("browserProfile"));
    }
}
