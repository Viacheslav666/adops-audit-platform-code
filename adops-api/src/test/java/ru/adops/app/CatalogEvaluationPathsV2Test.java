package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CatalogEvaluationPathsV2Test {
    private static Set<String> fields(com.fasterxml.jackson.databind.JsonNode n){var result=new HashSet<String>();n.fieldNames().forEachRemaining(result::add);return result;}
    @Test void exactHistoricV1AndSeparateV2UnionOnCurrent184Rules()throws Exception{
        var json=new ObjectMapper();
        var catalog=CatalogBootstrap.baseline(json,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString()).snapshot();
        var v1=CatalogController.evaluationPaths(catalog,LiveV5Policy.SUPPORTED,StoredImportRepository.SUPPORTED_V5.stream().sorted().toList());
        var v2=CatalogController.evaluationPathsV2(catalog,LiveV6Policy.SUPPORTED,StoredImportRepository.SUPPORTED_V27.stream().sorted().toList());
        assertEquals(184,v1.totalRules());assertEquals(62,v1.supportedEvaluationPathCount());assertFalse(v1.supportedEvaluationPaths().contains("M-V1"));
        assertEquals(LiveV5Policy.REVISION,v1.liveHttp().revision());assertEquals(LiveV6Policy.REVISION,v2.liveHttp().revision());
        var liveUnion=new TreeSet<>(v1.liveHttp().ruleIds());liveUnion.addAll(LiveV6Policy.NEW);assertEquals(List.copyOf(liveUnion),v2.liveHttp().ruleIds());assertEquals(StoredImportEvaluator.REVISION_V5,v1.storedImport().revision());assertEquals(StoredImportEvaluator.REVISION_V27,v2.storedImport().revision());var storedUnion=new TreeSet<>(v1.storedImport().ruleIds());storedUnion.addAll(CanonryWitnessEvaluator.SUPPORTED);storedUnion.addAll(GscJointStoredEvaluator.SUPPORTED);storedUnion.addAll(LighthouseStoredEvaluator.SUPPORTED);storedUnion.add(Ga4AiReferralStoredEvaluator.SUPPORTED_RULE);storedUnion.add(ElmoLeaderStoredEvaluator.RULE);storedUnion.addAll(BrowserComparisonStoredEvaluator.SUPPORTED_V12);storedUnion.addAll(CanonryPageFindingStoredEvaluator.SUPPORTED);storedUnion.addAll(SerpAdvancedStoredEvaluator.SUPPORTED_V15);storedUnion.addAll(LighthouseDeliveryStoredEvaluator.SUPPORTED);storedUnion.addAll(HarImageResponseStoredEvaluator.SUPPORTED);storedUnion.addAll(CanonryTrafficEventsStoredEvaluator.SUPPORTED);storedUnion.addAll(ElmoAgentReadinessStoredEvaluator.SUPPORTED);storedUnion.addAll(ElmoArticlePassagesStoredEvaluator.SUPPORTED);storedUnion.addAll(HarVideoResponseStoredEvaluator.SUPPORTED);storedUnion.addAll(ElmoAuditManifestStoredEvaluator.SUPPORTED);storedUnion.addAll(CanonryAgentJourneyStoredEvaluator.SUPPORTED);storedUnion.add(ElmoAuditManifestStoredEvaluator.LASTMOD_RULE);storedUnion.add(ElmoAuditManifestStoredEvaluator.FRESHNESS_RULE);storedUnion.add(ElmoAuditManifestStoredEvaluator.SAMEAS_RULE);storedUnion.add(ElmoAuditManifestStoredEvaluator.REACHABILITY_RULE);assertFalse(StoredImportRepository.SUPPORTED_V26.contains(ElmoAuditManifestStoredEvaluator.REACHABILITY_RULE));assertFalse(StoredImportRepository.SUPPORTED_V25.contains(ElmoAuditManifestStoredEvaluator.SAMEAS_RULE));assertFalse(StoredImportRepository.SUPPORTED_V24.contains(ElmoAuditManifestStoredEvaluator.FRESHNESS_RULE));assertFalse(StoredImportRepository.SUPPORTED_V23.contains(ElmoAuditManifestStoredEvaluator.LASTMOD_RULE));assertFalse(StoredImportRepository.SUPPORTED_V22.contains(CanonryAgentJourneyStoredEvaluator.RULE));assertFalse(StoredImportRepository.SUPPORTED_V21.contains(ElmoAuditManifestStoredEvaluator.RULE));assertFalse(StoredImportRepository.SUPPORTED_V20.contains(HarVideoResponseStoredEvaluator.RULE));assertFalse(StoredImportRepository.SUPPORTED_V19.contains(ElmoArticlePassagesStoredEvaluator.RULE));assertFalse(StoredImportRepository.SUPPORTED_V18.contains(ElmoAgentReadinessStoredEvaluator.RULE));assertFalse(StoredImportRepository.SUPPORTED_V17.contains(CanonryTrafficEventsStoredEvaluator.RULE));assertEquals(List.copyOf(storedUnion),v2.storedImport().ruleIds());assertFalse(v2.storedImport().ruleIds().contains("M-V1"));
        assertFalse(v2.liveHttp().ruleIds().contains("M-V1"));assertEquals(v1.catalogVersionId(),v2.catalogVersionId());assertEquals(184,v2.totalRules());
        var union=new TreeSet<>(v1.supportedEvaluationPaths());union.addAll(LiveV6Policy.NEW);union.addAll(CanonryWitnessEvaluator.SUPPORTED);union.addAll(GscJointStoredEvaluator.SUPPORTED);union.addAll(LighthouseStoredEvaluator.SUPPORTED);union.add(Ga4AiReferralStoredEvaluator.SUPPORTED_RULE);union.add(ElmoLeaderStoredEvaluator.RULE);union.addAll(BrowserComparisonStoredEvaluator.SUPPORTED_V12);union.addAll(CanonryPageFindingStoredEvaluator.SUPPORTED);union.addAll(SerpAdvancedStoredEvaluator.SUPPORTED_V15);union.addAll(LighthouseDeliveryStoredEvaluator.SUPPORTED);union.addAll(HarImageResponseStoredEvaluator.SUPPORTED);union.addAll(CanonryTrafficEventsStoredEvaluator.SUPPORTED);union.addAll(ElmoAgentReadinessStoredEvaluator.SUPPORTED);union.addAll(ElmoArticlePassagesStoredEvaluator.SUPPORTED);union.addAll(HarVideoResponseStoredEvaluator.SUPPORTED);union.addAll(ElmoAuditManifestStoredEvaluator.SUPPORTED);union.addAll(CanonryAgentJourneyStoredEvaluator.SUPPORTED);union.add(ElmoAuditManifestStoredEvaluator.LASTMOD_RULE);union.add(ElmoAuditManifestStoredEvaluator.FRESHNESS_RULE);union.add(ElmoAuditManifestStoredEvaluator.SAMEAS_RULE);union.add(ElmoAuditManifestStoredEvaluator.REACHABILITY_RULE);union.add("M-V1");union.add("N-49");assertEquals(List.copyOf(union),v2.supportedEvaluationPaths());assertEquals(100,v2.supportedEvaluationPathCount());assertEquals(60,v2.storedImport().ruleIds().size());
        assertEquals("evaluation-paths-v2",v2.contractRevision());assertEquals("elmo-local-observed-sample-v2",v2.storedGeoSample().revision());
        assertEquals(List.of("M-V1","N-49"),v2.storedGeoSample().ruleIds());assertTrue(v2.storedGeoSample().requiresStoredEvidence());assertFalse(v2.storedGeoSample().authorizesMetricPass());
        assertFalse(v1.fullRuleCompletionAssumed());assertFalse(v2.fullRuleCompletionAssumed());
        var legacy=json.valueToTree(v1);var newShape=json.valueToTree(v2);
        var oldFields=Set.of("catalogVersionId","totalRules","supportedEvaluationPaths","supportedEvaluationPathCount","liveHttp","storedImport","fullRuleCompletionAssumed");
        assertEquals(oldFields,fields(legacy));var newFields=new HashSet<>(oldFields);newFields.add("contractRevision");newFields.add("storedGeoSample");
        assertEquals(newFields,fields(newShape));assertEquals(Set.of("revision","ruleIds","requiresStoredEvidence","authorizesMetricPass"),fields(newShape.path("storedGeoSample")));
        assertThrows(IllegalStateException.class,()->CatalogController.evaluationPathsV2(catalog,List.of("not-a-catalog-rule"),List.of()));
        var store=mock(CatalogStore.class);when(store.readCurrent()).thenReturn(catalog);
        var mvc=MockMvcBuilders.standaloneSetup(new CatalogController(store,null,null)).build();
        mvc.perform(get("/api/v1/catalog/versions/current/evaluation-paths")).andExpect(status().isOk()).andExpect(content().json(legacy.toString(),true));
        mvc.perform(get("/api/v1/catalog/versions/current/evaluation-paths/v2")).andExpect(status().isOk()).andExpect(content().json(newShape.toString(),true));
    }
}
