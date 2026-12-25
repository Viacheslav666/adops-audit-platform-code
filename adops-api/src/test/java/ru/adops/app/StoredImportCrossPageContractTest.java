package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParserTest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.StoredImportRepository.*;

/** Exact recorded-revision dispatch; synthetic local receipts only. */
class StoredImportCrossPageContractTest {
    private static final ObjectMapper J=new ObjectMapper();
    private static final String CAT=BrowserComparisonReportParser.CATALOG;
    private static final String ORIGIN="https://audit.example.com";
    private static final UUID WS=ElmoLeaderStoredEvaluatorTest.WS,PROJECT=ElmoLeaderStoredEvaluatorTest.PROJECT,CONFIG=ElmoLeaderStoredEvaluatorTest.CONFIG,IMPORT=UUID.randomUUID();
    private static final Instant AT=ElmoLeaderStoredEvaluatorTest.AT,PARSED=AT.minusSeconds(120),IMPORTED=AT.minusSeconds(60);
    private static SourceSelection select(String src){return new SourceSelection(src,UUID.randomUUID());}
    @Test void exactRevisionActivationAndResidualAdmission(){
        String v11=StoredImportEvaluator.REVISION_V11,v12=StoredImportEvaluator.REVISION_V12;
        var browser=select(BrowserComparisonStoredEvaluator.SOURCE);var page=select("GSC_PAGE_CSV");
        assertEquals(v12,StoredImportEvaluator.currentBrowserRevision(List.of("M-23")));
        assertEquals(v12,StoredImportEvaluator.currentBrowserRevision(List.of("M-23","M-18")));
        assertEquals(v11,StoredImportEvaluator.currentBrowserRevision(List.of("M-18","M-19")));
        assertNull(StoredImportEvaluator.currentBrowserRevision(List.of("M-05")));
        assertTrue(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23"),List.of(browser)));
        assertTrue(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23"),List.of(page)));
        assertTrue(StoredImportEvaluator.browserSelectionsAllowed(v11,List.of("M-18","M-23"),List.of(browser,page)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v11,List.of("M-18","M-23"),List.of(browser)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v11,List.of("M-23"),List.of(browser)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-18"),List.of(browser)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23","M-05"),List.of(browser)));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23"),List.of(browser,select(GscJointStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23"),List.of(browser,select(LighthouseStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23"),List.of(browser,select(Ga4AiReferralStoredEvaluator.SOURCE))));
        assertFalse(StoredImportEvaluator.browserSelectionsAllowed(v12,List.of("M-23","M-05"),List.of(browser,new SourceSelection("CRAWLSEO",browser.importId()))));
    }
    @Test void archivedV11M23UnsupportedAndCurrentV12ExactSharedOldWitnesses()throws Exception{
        var verified=verified();
        var browserSnapshot=browserComparisonSnapshot(verified.snapshot());
        var elmo=ElmoLeaderStoredEvaluatorTest.snapshot(false);var elmoReceipt=ElmoLeaderStoredEvaluatorTest.receipt(elmo,true,List.of(ElmoLeaderStoredEvaluatorTest.A));
        var sources=List.of(browserSnapshot,elmo);var data=List.of(new SourceData(browserSnapshot,null,WS,null,null,null,verified),new SourceData(elmo,elmoReceipt,WS));
        var historical=plan(StoredImportEvaluator.REVISION_V11,List.of("M-18","M-23"),sources);
        assertEquals(List.of("M-18"),historical.supportedRuleIds());assertEquals(List.of("M-23"),historical.unsupportedRuleIds());
        var evaluator=new StoredImportEvaluator();var old=evaluator.evaluate(historical,data);
        assertEquals("PARTIAL",old.getFirst().verdict());assertEquals("SKIPPED",old.getLast().status());assertEquals(List.of("RULE_UNSUPPORTED"),old.getLast().reasonCodes());
        assertNull(old.getLast().browserOutcome());
        var current=plan(StoredImportEvaluator.REVISION_V12,List.of("M-18","M-23"),sources);
        var now=evaluator.evaluate(current,data);assertEquals(old.getFirst(),now.getFirst());
        assertEquals("PARTIAL",now.getLast().verdict());assertEquals(2,now.getLast().matchedEvidenceCount());
        assertEquals(List.of(1,5),now.getLast().evidence().stream().map(EvidenceRef::ordinal).toList());
        assertEquals(1,now.getLast().browserOutcome().groups().size());
        var group=BrowserComparisonStoredEvaluator.projectGroups(now.getLast().browserOutcome(),ordinal->new UUID(0,ordinal)).getFirst();
        assertInstanceOf(BrowserComparisonStoredEvaluator.CrossPageMainTextEqualView.class,group);
        assertEquals(8,J.valueToTree(group).size());assertEquals("CROSS_PAGE_MAIN_TEXT_EQUAL",J.valueToTree(group).path("kind").asText());
        var only=plan(StoredImportEvaluator.REVISION_V12,List.of("M-23"),List.of(browserSnapshot));
        assertEquals(now.getLast(),evaluator.evaluate(only,List.of(data.getFirst())).getFirst());
        assertFalse(StoredImportEvaluator.browserPlanSupported(StoredImportEvaluator.REVISION_V11,historical.ruleIds(),sources).contains("M-23"));
    }
    private static Plan plan(String revision,List<String> rules,List<SourceSnapshot> sources){
        var admitted=StoredImportEvaluator.browserPlanSupported(revision,rules,sources);
        return new Plan(UUID.randomUUID(),PROJECT,CONFIG,CAT,"e".repeat(64),AT,AT.plusSeconds(900),rules,sources,1,List.of(),
            rules.stream().filter(admitted::contains).toList(),rules.stream().filter(x->!admitted.contains(x)).toList(),revision);
    }
    private static BrowserComparisonStoredEvaluator.Verified verified()throws Exception{
        String stamp=BrowserComparisonReportParser.timestamp(AT.minusSeconds(3600));
        var raw=(ObjectNode)J.readTree(new String(BrowserComparisonReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.UTF_8).replace("2026-01-01T00:00:00Z",stamp));
        var groups=(com.fasterxml.jackson.databind.node.ArrayNode)raw.get("groups");var second=(ObjectNode)groups.get(0).deepCopy();
        String url=ORIGIN+"/second";second.put("targetUrl",url);for(JsonNode p:second.get("profiles"))((ObjectNode)p).put("finalUrl",url);groups.add(second);
        UUID previewId=UUID.randomUUID();
        var receipt=BrowserComparisonReportParser.parse(new BrowserComparisonReportParser.Binding(WS,PROJECT,CONFIG,CAT,ORIGIN),previewId,PARSED,J.writeValueAsBytes(raw));
        var context=new BrowserComparisonStoredEvaluator.Context(WS,PROJECT,CONFIG,CAT,IMPORT,AT,1,receipt.expectedOriginSha256());
        var snapshot=new BrowserComparisonStoredEvaluator.Snapshot(BrowserComparisonStoredEvaluator.SOURCE,IMPORT,CONFIG,"owner-upload-v1",receipt.normalizerRevision(),receipt.bindingRevision(),receipt.normalizedSha256(),
            BrowserComparisonReportParser.timestamp(IMPORTED),receipt.capturedEndAt(),"OWNER_DECLARED_BROWSER_CAPTURE_END","FRESH",receipt.sourceTrust(),BrowserComparisonReportParser.summary(receipt));
        String hash=BrowserComparisonReportParser.previewHash(receipt,"fixture-owner",PARSED,PARSED.plusSeconds(900));
        var proof=new BrowserComparisonStoredEvaluator.Proof(previewId,BrowserComparisonReportParser.timestamp(PARSED),BrowserComparisonReportParser.timestamp(PARSED.plusSeconds(900)),hash,
            BrowserComparisonReportParser.timestamp(IMPORTED),BrowserComparisonReportParser.confirmHash(WS,PROJECT,"fixture-owner","fixture-key-123456",previewId,hash));
        return new BrowserComparisonStoredEvaluator.Verified(context,snapshot,receipt,proof);
    }
}
