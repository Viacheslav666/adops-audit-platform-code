package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static ru.adops.app.LighthouseStoredEvaluatorTest.*;
import static ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.SOURCE_TRUST;
import static ru.adops.app.LighthouseStoredEvaluator.*;
import static ru.adops.app.StoredImportRepository.Evidence;
import static ru.adops.app.StoredImportRepository.EvidenceRef;
import static ru.adops.app.StoredImportRepository.SourceData;
import static ru.adops.app.StoredImportRepository.SourceSnapshot;
import static ru.adops.app.StoredImportRepository.Plan;
import static ru.adops.app.StoredImportRepository.lighthouseSnapshot;
import static ru.adops.app.StoredImportRepository.snapshotProjection;

class StoredImportLighthouseContractTest {
    private static final String V8=StoredImportEvaluator.REVISION_V8;
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static Set<String> keys(JsonNode n){var result=new HashSet<String>();n.fieldNames().forEachRemaining(result::add);return result;}
    private static SourceData data(Verified v){return new SourceData(lighthouseSnapshot(v.snapshot()),null,WS,null,v);}
    private static Plan plan(List<String> rules,List<SourceSnapshot> sources,String revision){
        var supported=V8.equals(revision)?StoredImportEvaluator.v8PlanSupported(rules,sources):StoredImportEvaluator.legacySupported(revision);
        return new Plan(UUID.randomUUID(),P,CFG,CATALOG,h("plan"),PLAN,PLAN.plusSeconds(600),rules,sources,90,List.of(),
            rules.stream().filter(supported::contains).toList(),rules.stream().filter(id->!supported.contains(id)).toList(),revision);
    }
    private static SourceSnapshot crawling(){
        return new SourceSnapshot("CRAWLSEO",UUID.randomUUID(),CFG,"v0.1.0","fixture-contract",h("binding"),h("normalized"),IMPORTED,OBSERVED,"CRAWL_FINISHED","FRESH");
    }
    @Test void typedSourceAndEvidenceWireFieldsDoNotWidenLegacySerialization(){
        Verified missing=verified(receipt(empty(AuditKind.JS_UNUSED),empty(AuditKind.CSS_UNUSED),unknown(AuditKind.IMAGE_RESPONSIVE,State.MISSING)));
        var src=data(missing).source();
        Set<String> exact=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness",
            "sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256","rawFileSha256","rawFileBytes","formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass");
        assertEquals(exact,keys(JSON.valueToTree(snapshotProjection(src))));
        assertFalse(JSON.valueToTree(snapshotProjection(crawling())).has("lighthouse"));
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        Plan p=plan(List.of("M-13","S-04"),List.of(src),V8);
        when(repo.getPlan(WS,P,"viewer",p.planId())).thenReturn(p);
        var mapper=JSON.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        JsonNode view=mapper.valueToTree(service.getPlan(WS,P,"viewer",p.planId()));
        assertEquals(V8,view.path("evaluatorRevision").asText());assertFalse(view.has("graphPolicies"));assertFalse(view.has("jointPolicies"));
        var node=view.path("sources").get(0);assertEquals(exact,keys(node));
        var absent=node.path("lighthouseAudits").get(2);assertEquals("MISSING",absent.path("state").asText());assertTrue(absent.get("retainedItemCount").isNull());assertFalse(absent.has("items"));
        assertTrue(node.path("populationCoverageKnown").isBoolean());assertFalse(node.path("authorizesMetricPass").asBoolean(true));
        var old=crawling();JsonNode legacy=JSON.valueToTree(snapshotProjection(old));
        assertTrue(legacy.has("propertySha256"));assertTrue(legacy.get("propertySha256").isNull());assertFalse(legacy.has("lighthouseAudits"));
        assertFalse(legacy.has("populationCoverageKnown"));assertFalse(legacy.has("authorizesMetricPass"));

        Verified v=verified(receipt(empty(AuditKind.JS_UNUSED),measured(AuditKind.CSS_UNUSED,2,1,0,0,item(2,"resource")),empty(AuditKind.IMAGE_RESPONSIVE)));
        UUID run=UUID.randomUUID();String digest=v.snapshot().normalizedSha256();
        var resource=new Evidence(UUID.randomUUID(),SOURCE,IMPORT,digest,RESOURCE_KIND,502,null,null,null,resourceEvidence(v,502),null);
        var metadata=new Evidence(UUID.randomUUID(),SOURCE,IMPORT,digest,AUDIT_KIND,2,null,null,null,null,auditEvidence(v,2));
        when(repo.evidence(WS,P,"viewer",run)).thenReturn(List.of(resource,metadata));
        JsonNode e=JSON.valueToTree(service.evidence(WS,P,"viewer",run)).path("items");
        var common=Set.of("evidenceId","source","importId","normalizedSha256","kind","ordinal","sourceTrust");var resourceKeys=new HashSet<>(common);resourceKeys.add("lighthouseResource");var metadataKeys=new HashSet<>(common);metadataKeys.add("lighthouseAudit");
        assertEquals(resourceKeys,keys(e.get(0)));assertEquals(metadataKeys,keys(e.get(1)));assertEquals(SOURCE_TRUST,e.get(0).path("sourceTrust").asText());
        assertEquals(502,e.get(0).path("ordinal").asInt());assertEquals(2,e.get(0).path("lighthouseResource").path("ordinal").asInt());
        assertEquals(digest,e.get(0).path("normalizedSha256").asText());assertEquals("CSS_UNUSED",e.get(1).path("lighthouseAudit").path("auditKind").asText());
        assertEquals(Set.of("source","importId","kind","ordinal"),keys(JSON.valueToTree(new EvidenceRef(SOURCE,IMPORT,RESOURCE_KIND,502))));
        when(repo.evidence(WS,P,"viewer",run)).thenReturn(List.of(new Evidence(UUID.randomUUID(),SOURCE,IMPORT,digest,RESOURCE_KIND,501,null,null,null,resourceEvidence(v,502),null)));
        assertThrows(StoredImportRepository.Problem.class,()->service.evidence(WS,P,"viewer",run));
    }
    @Test void v8DispatchesToExactLegacyAndNeverFeedsReportToOldRules(){
        var v=verified(receipt(measured(AuditKind.JS_UNUSED,3,1,0,0,item(2,"same"),item(3,"same")),empty(AuditKind.CSS_UNUSED),empty(AuditKind.IMAGE_RESPONSIVE)));var d=data(v);var evaluator=new StoredImportEvaluator();
        var mixed=plan(List.of("M-05","M-13","M-14","M-X7","S-04"),List.of(d.source()),V8);
        assertEquals(StoredImportEvaluator.REVISION,StoredImportEvaluator.v8LegacyRevision(mixed.ruleIds(),mixed.sources()));
        var outcomes=evaluator.evaluate(mixed,List.of(d));
        assertEquals("NO_DATA",outcomes.get(0).verdict());assertEquals("PARTIAL",outcomes.get(1).verdict());
        assertEquals(List.of(new EvidenceRef(SOURCE,IMPORT,RESOURCE_KIND,2),new EvidenceRef(SOURCE,IMPORT,RESOURCE_KIND,3)),outcomes.get(1).evidence());
        assertEquals("NO_DATA",outcomes.get(2).verdict());assertEquals("SKIPPED",outcomes.get(3).status());assertEquals("PARTIAL",outcomes.get(4).verdict());
        assertEquals(List.of(new EvidenceRef(SOURCE,IMPORT,AUDIT_KIND,1),new EvidenceRef(SOURCE,IMPORT,AUDIT_KIND,2),new EvidenceRef(SOURCE,IMPORT,AUDIT_KIND,3)),outcomes.get(4).evidence());
        var wrong=new SourceData(d.source(),JSON.createObjectNode(),WS);
        assertThrows(IllegalArgumentException.class,()->evaluator.evaluate(mixed,List.of(wrong)));
        var old=new Plan(mixed.planId(),P,CFG,CATALOG,mixed.planHash(),PLAN,mixed.expiresAt(),List.of("M-05"),mixed.sources(),90,List.of(),List.of("M-05"),List.of(),StoredImportEvaluator.REVISION);
        assertThrows(IllegalArgumentException.class,()->evaluator.evaluate(old,List.of(d)));
        // No Lighthouse report is permitted; new result is NO_DATA even if old receipts are selected.
        var oldData=new SourceData(crawling(),JSON.createObjectNode(),WS);
        var newOnly=plan(List.of("M-13"),List.of(oldData.source()),V8);
        assertEquals("FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED",evaluator.evaluate(newOnly,List.of(oldData)).getFirst().reasonCodes().getFirst());
    }
    private static ObjectNode request(String rule,String source){
        var n=JSON.createObjectNode().put("configVersionId",CFG.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",90);
        n.putArray("ruleIds").add(rule);n.putArray("sourceImports").addObject().put("source",source).put("importId",IMPORT.toString());n.putArray("importantUrlSha256");return n;
    }
    @Test void noExtraPolicyAndOldOnlySourceRejectedBeforeRepository(){
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",request("M-05",SOURCE))).code);
        var unknown=request("M-13",SOURCE);unknown.putArray("lighthousePolicies");
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",unknown)).code);
        var j=request("M-13",GscJointStoredEvaluator.SOURCE);assertEquals("INVALID_JOINT_POLICY",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",j)).code);
        var emptyJoint=request("M-13",SOURCE);emptyJoint.putArray("jointPolicies");
        assertEquals("INVALID_JOINT_POLICY",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",emptyJoint)).code);
        var oversized=request("M-13",SOURCE);
        for(int i=0;i<11;i++)((com.fasterxml.jackson.databind.node.ArrayNode)oversized.get("sourceImports")).addObject().put("source","CRAWLSEO").put("importId",UUID.randomUUID().toString());
        assertEquals("INVALID_REQUEST",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",oversized)).code);
        verifyNoInteractions(repo);

        var d=data(verified(emptyReport()));var p=plan(List.of("M-13"),List.of(d.source()),V8);
        when(repo.createPlan(eq(WS),eq(P),eq("owner"),eq(CFG),eq(CATALOG),eq(List.of("M-13")),anyList(),eq(90),eq(List.of()))).thenReturn(p);
        assertEquals(V8,service.create(WS,P,"owner",request("M-13",SOURCE)).evaluatorRevision());
    }
}
