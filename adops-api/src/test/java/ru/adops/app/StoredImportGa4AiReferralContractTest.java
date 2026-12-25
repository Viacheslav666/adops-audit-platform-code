package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluatorTest.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluator.*;
import static ru.adops.app.StoredImportRepository.*;

class StoredImportGa4AiReferralContractTest {
    private static final String V9=StoredImportEvaluator.REVISION_V9,V8=StoredImportEvaluator.REVISION_V8;
    private static final String CATALOG="2026-12-23-v1";
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static Set<String> keys(JsonNode node){var result=new HashSet<String>();node.fieldNames().forEachRemaining(result::add);return result;}
    private static SourceData data(Ga4AiReferralStoredEvaluator.Verified v){
        return new SourceData(ga4AiReferralSnapshot(v.snapshot()),null,WORKSPACE,null,null,v);
    }
    private static Plan plan(List<String> rules,List<SourceSnapshot> sources,String revision){
        Set<String> supported=V9.equals(revision)?StoredImportEvaluator.v9PlanSupported(rules,sources):
            V8.equals(revision)?StoredImportEvaluator.v8PlanSupported(rules,sources):StoredImportEvaluator.legacySupported(revision);
        return new Plan(UUID.randomUUID(),PROJECT,CONFIG,CATALOG,HASH,PLANNED,PLANNED.plusSeconds(600),rules,sources,10,List.of(),
            rules.stream().filter(supported::contains).toList(),rules.stream().filter(x->!supported.contains(x)).toList(),revision);
    }
    private static SourceSnapshot crawling(){return new SourceSnapshot("CRAWLSEO",UUID.randomUUID(),CONFIG,"fixture-v1","fixture-normalizer",HASH,HASH,IMPORTED,END,"CRAWL_FINISHED","FRESH");}
    @Test void newTypedWireHasOnlyExactKeysAndLegacySourceNullShapeUnchanged(){
        var v=verified(mixed(),PLANNED,10);var source=data(v).source();
        Set<String> exact=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","hostListRevision","normalizedSha256","declarationSha256",
            "importedAt","observationAt","ageBasis","freshness","sourceTrust","receiptId","expectedOriginSha256","propertyIdSha256","propertyTimezone","currentStartDate","currentEndDate",
            "priorStartDate","priorEndDate","declaredExportedAt","parsedAt","sourceSelection","thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount","rawFileSha256",
            "rawFileBytes","returnedRows","knownReferralPathRows","knownReferralNoPathRows","knownNonReferralRows","unrecognizedSourceRows","coverage","populationCoverageKnown","authorizesMetricPass");
        assertEquals(exact,keys(JSON.valueToTree(snapshotProjection(source))));
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        Plan p=plan(List.of("M-V7"),List.of(source),V9);
        when(repo.getPlan(WORKSPACE,PROJECT,"viewer",p.planId())).thenReturn(p);
        var mapper=JSON.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        JsonNode view=mapper.valueToTree(service.getPlan(WORKSPACE,PROJECT,"viewer",p.planId()));
        assertEquals(V9,view.path("evaluatorRevision").asText());assertFalse(view.has("graphPolicies"));assertFalse(view.has("jointPolicies"));
        var node=view.path("sources").get(0);assertEquals(exact,keys(node));assertTrue(node.get("declaredProviderRowCount").isNull());
        assertFalse(node.path("populationCoverageKnown").asBoolean(true));assertFalse(node.path("authorizesMetricPass").asBoolean(true));
        JsonNode old=JSON.valueToTree(snapshotProjection(crawling()));
        assertTrue(old.has("propertySha256"));assertTrue(old.get("propertySha256").isNull());assertFalse(old.has("ga4AiReferral"));assertFalse(old.has("declarationSha256"));
        assertFalse(old.has("hostListRevision"));assertFalse(old.has("authorizesMetricPass"));

        UUID run=UUID.randomUUID();var row=Ga4AiReferralStoredEvaluator.evidence(v,7);String digest=v.snapshot().normalizedSha256();
        var e=new Evidence(UUID.randomUUID(),SOURCE,IMPORT,digest,KIND,7,null,null,null,null,null,row);
        when(repo.evidence(WORKSPACE,PROJECT,"viewer",run)).thenReturn(List.of(e));
        JsonNode projected=mapper.valueToTree(service.evidence(WORKSPACE,PROJECT,"viewer",run)).path("items").get(0);
        assertEquals(Set.of("evidenceId","source","importId","normalizedSha256","kind","ordinal","sourceTrust","ga4AiReferralRow"),keys(projected));
        assertEquals(Set.of("ordinal","date","period","sourceHost","landingPathSha256","reportedSessions"),keys(projected.path("ga4AiReferralRow")));
        assertEquals("OWNER_UPLOADED_UNVERIFIED",projected.path("sourceTrust").asText());assertEquals(7,projected.path("ordinal").asInt());
        assertEquals("CURRENT",projected.path("ga4AiReferralRow").path("period").asText());assertEquals(7,projected.path("ga4AiReferralRow").path("reportedSessions").asLong());
        assertEquals(Set.of("source","importId","kind","ordinal"),keys(JSON.valueToTree(new EvidenceRef(SOURCE,IMPORT,KIND,7))));
        when(repo.evidence(WORKSPACE,PROJECT,"viewer",run)).thenReturn(List.of(new Evidence(UUID.randomUUID(),SOURCE,IMPORT,digest,KIND,1,null,null,null,null,null,row)));
        assertEquals("INVALID_STORED_SOURCE",assertThrows(StoredImportRepository.Problem.class,()->service.evidence(WORKSPACE,PROJECT,"viewer",run)).code());
    }
    @Test void exactV9DispatchAndLegacyUnsupportedRuleRemainSeparate(){
        var v=verified(mixed(),PLANNED,10);var d=data(v);var evaluator=new StoredImportEvaluator();
        var p=plan(List.of("M-05","M-13","M-V7"),List.of(d.source()),V9);
        assertEquals(V8,StoredImportEvaluator.v9LegacyRevision(p.ruleIds(),p.sources()));
        var outcomes=evaluator.evaluate(p,List.of(d));
        assertEquals("NO_DATA",outcomes.get(0).verdict());assertEquals("NO_DATA",outcomes.get(1).verdict());
        var ai=outcomes.get(2);assertEquals("PARTIAL",ai.verdict());assertFalse(ai.complete());
        assertEquals(List.of(new EvidenceRef(SOURCE,IMPORT,KIND,1),new EvidenceRef(SOURCE,IMPORT,KIND,7)),ai.evidence());
        assertEquals(2,ai.matchedEvidenceCount());assertNull(ai.jointWitnessGroups());assertNull(ai.witnessGroups());
        var forged=new SourceData(d.source(),JSON.createObjectNode(),WORKSPACE);
        assertEquals("INVALID_STORED_SOURCE",assertThrows(StoredImportRepository.Problem.class,()->evaluator.evaluate(p,List.of(forged))).code());
        var oldPlan=new Plan(p.planId(),PROJECT,CONFIG,CATALOG,HASH,p.createdAt(),p.expiresAt(),List.of("M-05"),p.sources(),10,List.of(),List.of("M-05"),List.of(),StoredImportEvaluator.REVISION);
        assertThrows(IllegalArgumentException.class,()->evaluator.evaluate(oldPlan,List.of(d)));
        var crawl=new SourceData(crawling(),JSON.createObjectNode(),WORKSPACE);
        var absent=plan(List.of("M-V7"),List.of(crawl.source()),V9);
        assertEquals("SOURCE_MISSING_OR_STALE",evaluator.evaluate(absent,List.of(crawl)).getFirst().reasonCodes().getFirst());
        // A genuine V8 verified diagnostic is independently evaluated in both revisions.
        var lh=verifiedLighthouse();var lhData=new SourceData(lighthouseSnapshot(lh.snapshot()),null,WORKSPACE,null,lh);
        var historical=plan(List.of("M-V7","M-13","S-04"),List.of(lhData.source()),V8);
        assertFalse(historical.supportedRuleIds().contains("M-V7"));
        var oldOutcomes=evaluator.evaluate(historical,List.of(lhData));assertEquals("SKIPPED",oldOutcomes.getFirst().status());
        var combined=plan(List.of("M-V7","M-13","S-04"),List.of(d.source(),lhData.source()),V9);
        var latest=evaluator.evaluate(combined,List.of(d,lhData));
        assertEquals("PARTIAL",latest.getFirst().verdict());assertEquals(oldOutcomes.subList(1,3),latest.subList(1,3));
        var oldResult=new StoredImportRepository.RuleView("M-V7","SKIPPED","NO_DATA",false,List.of("RULE_UNSUPPORTED"),List.of(),List.of(),0,0);
        assertFalse(JSON.valueToTree(oldResult).has("authorizesMetricPass"));
    }
    private static LighthouseStoredEvaluator.Verified verifiedLighthouse(){
        var observed=PLANNED.minusSeconds(7200);var preview=observed.plusSeconds(5);var imported=preview.plusSeconds(1);
        var aid=ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.AuditKind.JS_UNUSED;
        var r=LighthouseStoredEvaluatorTest.receiptAt(observed,List.of(
            LighthouseStoredEvaluatorTest.measured(aid,1,0,0,0,LighthouseStoredEvaluatorTest.item(1,"synthetic-resource")),
            LighthouseStoredEvaluatorTest.empty(ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.AuditKind.CSS_UNUSED),
            LighthouseStoredEvaluatorTest.empty(ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.AuditKind.IMAGE_RESPONSIVE)));
        UUID id=LighthouseStoredEvaluatorTest.IMPORT;
        var c=new LighthouseStoredEvaluator.Context(WORKSPACE,PROJECT,CONFIG,CATALOG,"example.com",PLANNED,10,id);
        var proof=new LighthouseStoredEvaluator.Confirmed(id,r.normalizedSha256(),true,true,preview,preview.plusSeconds(900),imported,r);
        var snapshot=LighthouseStoredEvaluatorTest.snapshot(r,c,LighthouseStoredEvaluator.declarationSha(r),r.normalizedSha256(),"FRESH",r.sourceTrust(),imported,
            observed,id,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),LighthouseStoredEvaluator.summaries(r),false,false);
        return LighthouseStoredEvaluator.verify(c,snapshot,proof);
    }
    private static ObjectNode request(String rule,String source){
        var n=JSON.createObjectNode().put("configVersionId",CONFIG.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",10);
        n.putArray("ruleIds").add(rule);n.putArray("sourceImports").addObject().put("source",source).put("importId",IMPORT.toString());n.putArray("importantUrlSha256");return n;
    }
    @Test void sourceSelectionIsExplicitBoundedAndNewOnly(){
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WORKSPACE,PROJECT,"owner",request("M-05",SOURCE))).code);
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WORKSPACE,PROJECT,"owner",request("M-V7",LighthouseStoredEvaluator.SOURCE))).code);
        var extra=request("M-V7",SOURCE);extra.putArray("ga4AiReferralPolicies");
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WORKSPACE,PROJECT,"owner",extra)).code);
        var duplicate=request("M-V7",SOURCE);((com.fasterxml.jackson.databind.node.ArrayNode)duplicate.get("sourceImports")).addObject().put("source","CRAWLSEO").put("importId",IMPORT.toString());
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WORKSPACE,PROJECT,"owner",duplicate)).code);
        var oversized=request("M-V7",SOURCE);
        for(int i=0;i<12;i++)((com.fasterxml.jackson.databind.node.ArrayNode)oversized.get("sourceImports")).addObject().put("source","CRAWLSEO").put("importId",UUID.randomUUID().toString());
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WORKSPACE,PROJECT,"owner",oversized)).code);
        verifyNoInteractions(repo);
        var d=data(verified("",PLANNED,10));var p=plan(List.of("M-V7"),List.of(d.source()),V9);
        when(repo.createPlan(eq(WORKSPACE),eq(PROJECT),eq("owner"),eq(CONFIG),eq(CATALOG),eq(List.of("M-V7")),anyList(),eq(10),eq(List.of()))).thenReturn(p);
        assertEquals(V9,service.create(WORKSPACE,PROJECT,"owner",request("M-V7",SOURCE)).evaluatorRevision());
    }
}
