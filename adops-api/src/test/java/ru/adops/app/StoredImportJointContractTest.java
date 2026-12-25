package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import static ru.adops.app.StoredImportRepository.*;
import static ru.adops.app.GscJointStoredEvaluatorTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class StoredImportJointContractTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final String V7=StoredImportEvaluator.REVISION_V7,CATALOG=GscJointStoredEvaluator.CATALOG;
    private static final UUID GRAPH=UUID.randomUUID();
    private static Plan plan(List<String> rules,List<SourceSnapshot> sources,String revision,List<CanonryGraphEvaluator.Policy> graph,
                             List<CanonryWitnessEvaluator.Policy> witnesses,List<GscJointStoredEvaluator.Policy> joint){
        Set<String> supported=StoredImportEvaluator.REVISION_V8.equals(revision)?StoredImportEvaluator.v8PlanSupported(rules,sources):V7.equals(revision)?StoredImportEvaluator.v7PlanSupported(rules,sources):
            StoredImportEvaluator.REVISION_V6.equals(revision)?StoredImportEvaluator.v6PlanSupported(rules,sources):StoredImportEvaluator.legacySupported(revision);
        return new Plan(UUID.randomUUID(),P,CFG,CATALOG,h("plan"),PLAN,PLAN.plusSeconds(600),rules,sources,90,List.of(),
            rules.stream().filter(supported::contains).toList(),rules.stream().filter(x->!supported.contains(x)).toList(),revision,graph,witnesses,joint);
    }
    private static SourceData joint(){
        var v=verified(GscJointStoredEvaluatorTest.receipt(row(0,"inventory",A,""),row(1,"q",C,"1")));
        return new SourceData(jointSnapshot(v.snapshot()),null,WS,v);
    }
    private static String gh(int n){return String.format(Locale.ROOT,"%064x",n);}
    private static Page page(int n){
        return new Page(n,gh(1000+n),gh(n),gh(2000+n),gh(3000+n),n,false,null,null,null,null,null,null,
            DiscoverySource.LINK,FetchState.HTML,200,IndexabilityState.INDEXABLE,true,n,0,0,0,0);
    }
    private static Edge link(int n,Page from,Page to){
        return new Edge(n,gh(5000+n),from.nodeKeySha256(),from.urlSha256(),to.nodeKeySha256(),to.urlSha256(),
            Relation.ANCHOR,true,true,1,1,0,0,null,null,TemplateSource.UNMEASURED,null);
    }
    private static SourceData graph(){
        var a=page(1);var b=page(2);var observed=PLAN.minus(Duration.ofDays(1));
        var receipt=new Receipt(WS,P,UUID.randomUUID(),GRAPH,"v7.200.0","canonry-stored-graph-v1","project","project","example.com","example.com","run-1",CFG,1,
            RunStatus.PARTIAL,PLAN.minusSeconds(2),observed,ObservationBasis.SELECTED_RUN_CREATED_AT,
            new Crawl(false,true,Termination.MAX_PAGES,a.urlSha256(),a.urlSha256(),a.nodeKeySha256(),null,null,null,null,false,null,"2026-04-25"),
            new ListCoverage(CoverageState.PARTIAL_LIMIT,3,2),List.of(a,b),new ListCoverage(CoverageState.PARTIAL_LIMIT,3,2),
            TemplateDetection.UNAVAILABLE_LEGACY_SCAN,List.of(link(1,a,b),link(2,b,a)),List.of());
        var src=new SourceSnapshot("CANONRY_GRAPH",GRAPH,CFG,"v7.200.0","canonry-stored-graph-v1",gh(8000),gh(9000),
            PLAN.minusSeconds(1),observed,"SELECTED_RUN_CREATED_AT","FRESH");
        return new SourceData(src,JSON.valueToTree(receipt),WS);
    }
    @Test void v7UsesTwoLevelLegacySelectionAndNoJointEvidenceForOldRules(){
        SourceData data=joint();
        var mixed=plan(List.of("M-X7","N-05","N-17"),List.of(data.source()),V7,List.of(),List.of(),List.of(mappings(mapping("q",A))));
        assertEquals(StoredImportEvaluator.REVISION_V6,StoredImportEvaluator.v7LegacyRevision(mixed.ruleIds(),mixed.sources()));
        assertEquals(List.of("N-05","N-17"),mixed.supportedRuleIds());assertEquals(List.of("M-X7"),mixed.unsupportedRuleIds());
        var result=new StoredImportEvaluator().evaluate(mixed,List.of(data));
        assertEquals("SKIPPED",result.get(0).status());assertNull(result.get(0).jointWitnessGroups());assertTrue(result.get(0).evidence().isEmpty());
        assertEquals("PARTIAL",result.get(1).verdict());assertEquals(1,result.get(1).jointWitnessGroups().size());assertEquals(List.of(new EvidenceRef(GscJointStoredEvaluator.SOURCE,IMPORT,"QUERY_PAGE_DAY",2)),result.get(1).evidence());
        assertNull(result.get(1).witnessGroups());assertEquals("NO_DATA",result.get(2).verdict());assertNotNull(result.get(2).witnessGroups());assertNull(result.get(2).jointWitnessGroups());
        var missing=plan(List.of("N-05"),List.of(data.source()),V7,List.of(),List.of(),List.of());
        var otherAt=new Plan(missing.planId(),P,CFG,CATALOG,missing.planHash(),PLAN.plusSeconds(1),missing.expiresAt(),missing.ruleIds(),missing.sources(),90,List.of(),
            missing.supportedRuleIds(),missing.unsupportedRuleIds(),V7,List.of(),List.of(),List.of());
        assertThrows(IllegalArgumentException.class,()->new StoredImportEvaluator().evaluate(otherAt,List.of(data)));
        assertThrows(IllegalArgumentException.class,()->new StoredImportEvaluator().evaluate(missing,List.of(new SourceData(data.source(),JSON.createObjectNode(),WS))));
    }
    @Test void mixedGraphWitnessAndOldGraphRuleRemainExact(){
        SourceData j=joint(),g=graph();
        var oldPolicy=new CanonryGraphEvaluator.Policy("M-38",null,List.of(gh(2)),null);
        var witness=new CanonryWitnessEvaluator.Policy("N-17",List.of(gh(2)),null);
        var reciprocal=new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(gh(1),gh(2))));
        var old=plan(List.of("F-07","M-38","N-17"),List.of(g.source()),StoredImportEvaluator.REVISION_V6,List.of(oldPolicy),List.of(witness,reciprocal),null);
        var mixed=plan(List.of("F-07","M-38","N-05","N-17"),List.of(g.source(),j.source()),V7,List.of(oldPolicy),List.of(witness,reciprocal),List.of(mappings(mapping("q",A))));
        var ev=new StoredImportEvaluator();var expected=ev.evaluate(old,List.of(g));var actual=ev.evaluate(mixed,List.of(g,j));
        assertEquals(expected.get(0),actual.get(0));assertEquals(expected.get(1),actual.get(1));assertEquals(expected.get(2),actual.get(3));
        assertEquals("PARTIAL",actual.get(0).verdict());assertFalse(actual.get(0).witnessGroups().isEmpty());assertNull(actual.get(0).jointWitnessGroups());
        assertEquals("PARTIAL",actual.get(2).verdict());assertNull(actual.get(2).witnessGroups());assertEquals(1,actual.get(2).jointWitnessGroups().size());
        assertEquals("PARTIAL",actual.get(3).verdict());assertFalse(actual.get(3).witnessGroups().isEmpty());
    }
    @Test void v8PreservesMixedV7AndV6WitnessGroups(){
        var v=LighthouseStoredEvaluatorTest.verified(LighthouseStoredEvaluatorTest.emptyReport());
        var lh=new SourceData(lighthouseSnapshot(v.snapshot()),null,v.context().workspaceId(),null,v);
        // Existing graph and joint test contexts differ in confirmation/plan time; the mixed plan must not
        // accept a report bound to another context. Use the same exact receipt with the existing
        // joint/graph context for this integration and recompute both digests.
        var oldReceipt=v.receipt();
        var nativeReceipt=new ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.Receipt(
            oldReceipt.normalizerRevision(),oldReceipt.sourceVersion(),oldReceipt.sourceTrust(),WS,P,CFG,CATALOG,"example.com",oldReceipt.declaredOrigin(),
            oldReceipt.pageUrlSha256(),PREVIEW.minusSeconds(1),oldReceipt.rawFileSha256(),oldReceipt.rawFileBytes(),oldReceipt.formFactor(),oldReceipt.configuredViewport(),
            false,false,oldReceipt.audits(),null);
        nativeReceipt=LighthouseStoredEvaluatorTest.copy(nativeReceipt,nativeReceipt.audits(),ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.normalizedSha(nativeReceipt));
        var context=new LighthouseStoredEvaluator.Context(WS,P,CFG,CATALOG,"example.com",PLAN,90,UUID.randomUUID());
        var snapshot=new LighthouseStoredEvaluator.Snapshot(LighthouseStoredEvaluator.SOURCE,context.selectedImportId(),CFG,nativeReceipt.sourceVersion(),nativeReceipt.normalizerRevision(),
            LighthouseStoredEvaluator.declarationSha(nativeReceipt),nativeReceipt.normalizedSha256(),CONFIRMED,nativeReceipt.observedAt(),LighthouseStoredEvaluator.AGE_BASIS,"FRESH",
            nativeReceipt.sourceTrust(),"example.com",nativeReceipt.declaredOrigin(),nativeReceipt.pageUrlSha256(),nativeReceipt.rawFileSha256(),nativeReceipt.rawFileBytes(),
            nativeReceipt.formFactor(),nativeReceipt.configuredViewport(),LighthouseStoredEvaluator.summaries(nativeReceipt),false,false);
        var verified=LighthouseStoredEvaluator.verify(context,snapshot,new LighthouseStoredEvaluator.Confirmed(context.selectedImportId(),nativeReceipt.normalizedSha256(),true,true,
            PREVIEW,PREVIEW.plusSeconds(900),CONFIRMED,nativeReceipt));
        SourceData data=new SourceData(lighthouseSnapshot(snapshot),null,WS,null,verified);
        SourceData j=joint(),g=graph();
        var oldPolicy=new CanonryGraphEvaluator.Policy("M-38",null,List.of(gh(2)),null);
        var witness=new CanonryWitnessEvaluator.Policy("N-17",List.of(gh(2)),null);
        var reciprocal=new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(gh(1),gh(2))));
        var prior=plan(List.of("F-07","M-38","N-05","N-17"),List.of(g.source(),j.source()),V7,List.of(oldPolicy),List.of(witness,reciprocal),List.of(mappings(mapping("q",A))));
        var mixed=plan(List.of("F-07","M-38","N-05","N-17","S-04"),List.of(g.source(),j.source(),data.source()),StoredImportEvaluator.REVISION_V8,
            List.of(oldPolicy),List.of(witness,reciprocal),List.of(mappings(mapping("q",A))));
        var ev=new StoredImportEvaluator();var expected=ev.evaluate(prior,List.of(g,j));var results=ev.evaluate(mixed,List.of(g,j,data));
        assertEquals(V7,StoredImportEvaluator.v8LegacyRevision(mixed.ruleIds(),mixed.sources()));
        assertEquals(StoredImportEvaluator.REVISION_V6,StoredImportEvaluator.graphRevision(mixed.evaluatorRevision(),mixed.ruleIds(),mixed.sources()));
        assertEquals(expected,results.subList(0,4));assertEquals("PARTIAL",results.getLast().verdict());assertEquals(3,results.getLast().evidence().size());
        assertNull(results.getLast().witnessGroups());assertNull(results.getLast().jointWitnessGroups());
        var repo=mock(StoredImportRepository.class);when(repo.getPlan(WS,P,"viewer",mixed.planId())).thenReturn(mixed);
        JsonNode view=JSON.valueToTree(new StoredImportService(repo).getPlan(WS,P,"viewer",mixed.planId()));
        assertTrue(view.path("jointPolicies").isArray());assertEquals(3,view.path("graphPolicies").size());
        assertThrows(IllegalArgumentException.class,()->ev.evaluate(mixed,List.of(g,j,lh)));
    }
    private static ObjectNode request(String rule,String source){
        var n=JSON.createObjectNode().put("configVersionId",CFG.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",90);
        n.putArray("ruleIds").add(rule);n.putArray("sourceImports").addObject().put("source",source).put("importId",IMPORT.toString());n.putArray("importantUrlSha256");return n;
    }
    private static void policy(ObjectNode n){
        n.putArray("jointPolicies").addObject().put("ruleId","N-05").putArray("mappings").addObject()
            .put("querySha256",h("q")).put("country","USA").put("device","DESKTOP").put("expectedUrlSha256",h(A)).putArray("allowedAlternativeUrlSha256");
    }
    @Test void strictServiceOldOnlyAndV7PolicyPresence(){
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        var old=request("M-05","CRAWLSEO");old.putArray("jointPolicies");
        assertEquals("INVALID_JOINT_POLICY",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",old)).code);
        assertEquals("INVALID_JOINT_POLICY",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",request("M-05",GscJointStoredEvaluator.SOURCE))).code);
        var invalid=request("N-05",GscJointStoredEvaluator.SOURCE);policy(invalid);
        ((ObjectNode)invalid.path("jointPolicies").get(0).path("mappings").get(0)).put("rawQuery","private");
        assertEquals("INVALID_JOINT_POLICY",assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",invalid)).code);
        var badGraph=request("N-05",GscJointStoredEvaluator.SOURCE);badGraph.putArray("graphPolicies");
        assertThrows(PlanOnlyProblem.class,()->service.create(WS,P,"owner",badGraph));verifyNoInteractions(repo);
        SourceData data=joint();
        when(repo.createPlan(eq(WS),eq(P),eq("owner"),eq(CFG),eq(CATALOG),eq(List.of("N-05")),
            anyList(),eq(90),eq(List.of()),eq(List.of()),eq(List.of()),anyList())).thenReturn(
                plan(List.of("N-05"),List.of(data.source()),V7,List.of(),List.of(),List.of(mappings(mapping("q",A)))));
        var valid=request("N-05",GscJointStoredEvaluator.SOURCE);policy(valid);var view=service.create(WS,P,"owner",valid);
        var j=JSON.valueToTree(view);assertEquals(V7,j.path("evaluatorRevision").asText());assertFalse(j.has("graphPolicies"));
        assertTrue(j.path("jointPolicies").isArray());assertEquals("N-05",j.path("jointPolicies").get(0).path("ruleId").asText());
        var source=j.path("sources").get(0);assertEquals("USA",source.path("country").asText());assertEquals("DESKTOP",source.path("device").asText());
        assertFalse(source.path("reportedCtrConsistencyVerified").asBoolean(true));assertFalse(source.path("populationCoverageKnown").asBoolean(true));
        assertFalse(source.path("authorizesMetricPass").asBoolean(true));assertFalse(source.has("attribution"));
    }
    @Test void oldSourceNullAbsenceAndEvidenceTrustUnchanged(){
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        var old=new SourceSnapshot("GSC_QUERY_CSV",IMPORT,CFG,"owner-upload-v1","gsc-query-csv-v1",h("b"),h("d"),CONFIRMED,PREVIEW,
            "OWNER_DECLARED_REPORT_END","FRESH","OWNER_UPLOADED_UNVERIFIED",h("property"),"example.com","WEB","OVERALL",START,END,true);
        Plan p=plan(List.of("N-07"),List.of(old),StoredImportEvaluator.REVISION_V3,List.of(),List.of(),null);
        when(repo.getPlan(WS,P,"viewer",p.planId())).thenReturn(p);
        JsonNode view=JSON.valueToTree(service.getPlan(WS,P,"viewer",p.planId()));
        assertFalse(view.has("jointPolicies"));assertFalse(view.has("graphPolicies"));
        var source=view.path("sources").get(0);assertTrue(source.has("country"));assertTrue(source.get("country").isNull());assertTrue(source.has("device"));assertTrue(source.get("device").isNull());
        for(String field:List.of("sourceTimeZone","grain","dataStateDeclared","csvFormatRevision","reportedCtrConsistencyVerified","populationCoverageKnown","authorizesMetricPass"))
            assertFalse(source.has(field));
        UUID run=UUID.randomUUID();var g=graph();
        var jointRow=JSON.valueToTree(joint().joint().receipt().rows().getFirst());
        when(repo.evidence(WS,P,"viewer",run)).thenReturn(List.of(
            new Evidence(UUID.randomUUID(),"GSC_QUERY_CSV",IMPORT,h("d"),"QUERY",1,JSON.createObjectNode()),
            new Evidence(UUID.randomUUID(),g.source().source(),GRAPH,g.source().normalizedSha256(),"PAGE",1,null,JSON.createObjectNode()),
            new Evidence(UUID.randomUUID(),GscJointStoredEvaluator.SOURCE,IMPORT,joint().source().normalizedSha256(),"QUERY_PAGE_DAY",1,null,null,jointRow)));
        JsonNode evidence=JSON.valueToTree(service.evidence(WS,P,"viewer",run)).path("items");
        assertEquals("OWNER_UPLOADED_UNVERIFIED",evidence.get(0).path("sourceTrust").asText());assertFalse(evidence.get(0).has("jointRow"));
        assertFalse(evidence.get(1).has("sourceTrust"));assertFalse(evidence.get(1).has("jointRow"));
        assertEquals("OWNER_UPLOADED_UNVERIFIED",evidence.get(2).path("sourceTrust").asText());assertEquals(jointRow,evidence.get(2).get("jointRow"));
        assertFalse(evidence.get(2).has("graphRow"));assertFalse(evidence.get(2).has("analyticsRow"));
    }
}
