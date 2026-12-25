package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import ru.adops.app.CanonryGraphEvaluator.Ref;
import ru.adops.app.CanonryGraphEvaluator.Selection;
import ru.adops.app.CanonryWitnessEvaluator.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CanonryWitnessEvaluatorTest {
    private static final UUID WS=UUID.randomUUID(),PROJECT=UUID.randomUUID(),CONFIG=UUID.randomUUID(),IMPORT=UUID.randomUUID();
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final Selection SELECTION=new Selection(WS,PROJECT,CONFIG,IMPORT,h(9000),NOW,30);
    private static String h(int n){return String.format(Locale.ROOT,"%064x",n);}
    private static Page page(int ordinal){return page(ordinal,ordinal,200);}
    private static Page page(int ordinal,int url,Integer status){
        return new Page(ordinal,h(1000+ordinal),h(url),h(2000+ordinal),h(3000+ordinal),ordinal,false,
            null,null,null,null,null,null,DiscoverySource.LINK,FetchState.HTML,status,IndexabilityState.INDEXABLE,true,ordinal,0,0,0,0);
    }
    private static Edge link(int ordinal,Page from,Page to){return edge(ordinal,from,to,Relation.ANCHOR,true,true,1,to.urlSha256());}
    private static Edge edge(int ordinal,Page from,Page to,Relation relation,boolean internal,boolean followable,long count,String target){
        return new Edge(ordinal,h(5000+ordinal),from.nodeKeySha256(),from.urlSha256(),to.nodeKeySha256(),target,relation,internal,followable,1,count,0,0,null,null,TemplateSource.UNMEASURED,null);
    }
    private static Receipt receipt(List<Page> pages,List<Edge> edges){
        return receipt(pages,edges,NOW.minus(Duration.ofDays(1)),ObservationBasis.SELECTED_RUN_CREATED_AT,CONFIG,pages.getFirst().nodeKeySha256());
    }
    private static Receipt receipt(List<Page> pages,List<Edge> edges,Instant observed,ObservationBasis basis,UUID config,String rootNode){
        Page root=pages.getFirst();
        return new Receipt(WS,PROJECT,UUID.randomUUID(),IMPORT,"v7.200.0","canonry-stored-graph-v1","project","project","example.test","example.test","run-1",config,1,
            RunStatus.PARTIAL,NOW.minusSeconds(2),observed,basis,
            new Crawl(false,true,Termination.MAX_PAGES,root.urlSha256(),root.urlSha256(),rootNode,null,null,null,null,false,null,"2026-12-22"),
            new ListCoverage(CoverageState.PARTIAL_LIMIT,pages.size()+1,pages.size()),pages,
            new ListCoverage(CoverageState.PARTIAL_LIMIT,edges.size()+1,edges.size()),TemplateDetection.UNAVAILABLE_LEGACY_SCAN,edges,List.of());
    }
    private static Policy navigation(String... targets){return new Policy("N-17",List.of(targets),null);}
    private static Policy reciprocal(ReciprocalPair... pairs){return new Policy("F-07",null,List.of(pairs));}
    private static Ref p(int n){return new Ref("PAGE",n);}private static Ref e(int n){return new Ref("EDGE",n);}
    private static Outcome eval(Policy policy,Receipt receipt){return CanonryWitnessEvaluator.evaluate(policy.ruleId(),policy,SELECTION,receipt);}
    private static void noData(Outcome o,String reason){
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertTrue(o.evidence().isEmpty());assertTrue(o.witnessGroups().isEmpty());assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
    }
    @Test void navigationUsesFirstShortestOrdinalChainOnlyNeverInboundFallback(){
        var root=page(1);var left=page(2);var right=page(3);var target=page(4);var inboundOnly=page(5);var isolated=page(6);
        var r=receipt(List.of(root,left,right,target,inboundOnly,isolated),List.of(link(1,root,right),link(2,root,left),link(3,left,target),link(4,right,target),link(5,right,root),link(6,isolated,inboundOnly)));
        var o=eval(navigation(h(5),h(4),h(1)),r);
        assertEquals("PARTIAL",o.verdict());assertEquals(List.of("RETAINED_OWN_NAVIGATION_PATH"),o.reasonCodes());
        assertEquals(List.of(new NavigationWitness(h(4),List.of(p(1),e(1),p(3),e(4),p(4)))),o.witnessGroups());
        assertEquals(List.of(e(1),e(4),p(1),p(3),p(4)),o.evidence());assertEquals(5,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertFalse(o.complete());assertFalse(o.authorizesMetricPass());assertEquals(List.of("COMPETITOR_NAVIGATION","NAVIGATION_LABELS_EDITOR_REVIEW","TASK_MAPPING"),o.missingSources());
        noData(eval(navigation(h(5)),r),"NO_RETAINED_GRAPH_WITNESS");
        noData(eval(navigation(h(1)),r),"NO_RETAINED_GRAPH_WITNESS");
        noData(eval(navigation(h(4)),receipt(r.pages(),r.edges(),r.observedAt(),r.observationBasis(),CONFIG,h(1111))),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void navigationEightHopsWholeGroupsSharedRootDeduplicatesUnion(){
        var pages=new ArrayList<Page>();for(int i=1;i<=42;i++)pages.add(page(i));
        var edges=new ArrayList<Edge>();var targets=new ArrayList<String>();int next=2;
        for(int branch=0;branch<5;branch++){
            int previous=1;for(int hop=0;hop<8;hop++){edges.add(link(edges.size()+1,pages.get(previous-1),pages.get(next-1)));previous=next++;}
            targets.add(h(previous));
        }
        edges.add(link(edges.size()+1,pages.get(8),pages.get(41))); // ninth hop to final page
        var policy=new Policy("N-17",targets.reversed(),null);var o=eval(policy,receipt(pages,edges));
        assertEquals(5,o.witnessGroups().size());assertTrue(o.witnessGroups().stream().allMatch(g->g.refs().size()==17));
        assertEquals(81,o.matchedEvidenceCount());assertEquals(81,o.evidence().size());assertEquals(0,o.omittedEvidenceCount());
        noData(eval(navigation(h(42)),receipt(pages,edges)),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void reciprocalRequiresBothDirectEdgesEarliestOrdinalAndExplicitRoles(){
        var a=page(1,1,null);var b=page(2,2,null);var c=page(3);
        var r=receipt(List.of(a,b,c),List.of(link(1,a,b),link(2,a,b),link(3,b,a),link(4,b,a),link(5,b,c),link(6,c,a)));
        var o=eval(reciprocal(new ReciprocalPair(h(2),h(1)),new ReciprocalPair(h(1),h(2))),r);
        assertEquals(List.of(new ReciprocalWitness(h(1),h(2),List.of(p(1),e(1),p(2),e(3))),
            new ReciprocalWitness(h(2),h(1),List.of(p(2),e(3),p(1),e(1)))),o.witnessGroups());
        assertEquals(List.of(e(1),e(3),p(1),p(2)),o.evidence());assertEquals(4,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(List.of("RETAINED_RECIPROCAL_ANCHOR_PAIR"),o.reasonCodes());assertEquals(List.of("CMS_FACT_FRESHNESS","EDITOR_REVIEW","TOPIC_MAP"),o.missingSources());
        noData(eval(reciprocal(new ReciprocalPair(h(1),h(3))),r),"NO_RETAINED_GRAPH_WITNESS");
        noData(eval(reciprocal(new ReciprocalPair(h(2),h(3))),r),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void allTwentyReciprocalGroupsRetainedWithoutTruncation(){
        var pages=new ArrayList<Page>();var edges=new ArrayList<Edge>();var pairs=new ArrayList<ReciprocalPair>();
        for(int i=1;i<=40;i++)pages.add(page(i));
        for(int i=0;i<40;i+=2){Page a=pages.get(i),b=pages.get(i+1);edges.add(link(edges.size()+1,a,b));edges.add(link(edges.size()+1,b,a));pairs.add(new ReciprocalPair(a.urlSha256(),b.urlSha256()));}
        var o=eval(new Policy("F-07",null,pairs),receipt(pages,edges));assertEquals(20,o.witnessGroups().size());assertEquals(80,o.matchedEvidenceCount());
        assertTrue(o.witnessGroups().stream().allMatch(g->g.refs().size()==4));assertEquals(0,o.omittedEvidenceCount());
    }
    @Test void ambiguityMismatchAndNonqualifyingEdgesNeverWitness(){
        var a=page(1);var b=page(2);var ambiguous=page(3,2,200);
        noData(eval(navigation(h(2)),receipt(List.of(a,b,ambiguous),List.of(link(1,a,b)))),"NO_RETAINED_GRAPH_WITNESS");
        noData(eval(reciprocal(new ReciprocalPair(h(1),h(2))),receipt(List.of(a,b,ambiguous),List.of(link(1,a,b),link(2,b,a)))),"NO_RETAINED_GRAPH_WITNESS");
        var c=page(3);var ambiguousRoot=page(4,1,200);
        noData(eval(navigation(h(3)),receipt(List.of(a,b,c,ambiguousRoot),List.of(link(1,a,b),link(2,b,c)))),"NO_RETAINED_GRAPH_WITNESS");
        var missingIntermediate=page(4);
        noData(eval(navigation(h(3)),receipt(List.of(a,b,c),List.of(link(1,a,missingIntermediate),link(2,missingIntermediate,c)))),"NO_RETAINED_GRAPH_WITNESS");
        for(var bad:List.of(edge(2,b,a,Relation.ANCHOR,true,false,0,a.urlSha256()),edge(2,b,a,Relation.ANCHOR,false,true,1,a.urlSha256()),
            edge(2,b,a,Relation.ANCHOR,true,true,1,h(999)),edge(2,b,b,Relation.ANCHOR,true,true,1,b.urlSha256()),
            edge(2,b,a,Relation.CANONICAL,true,true,1,a.urlSha256()))){
            noData(eval(reciprocal(new ReciprocalPair(h(1),h(2))),receipt(List.of(a,b),List.of(link(1,a,b),bad))),"NO_RETAINED_GRAPH_WITNESS");
        }
        var dir1=receipt(List.of(a,b),List.of(link(1,a,b)));var dir2=receipt(List.of(a,b),List.of(link(1,b,a)));
        noData(eval(reciprocal(new ReciprocalPair(h(1),h(2))),dir1),"NO_RETAINED_GRAPH_WITNESS");
        noData(eval(reciprocal(new ReciprocalPair(h(1),h(2))),dir2),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void deterministicExamBoundaryAndUnsupportedGraphCap(){
        var root=page(1);var repeated=page(2);var target=page(3);
        var edges=new ArrayList<Edge>();for(int i=1;i<1000;i++)edges.add(link(i,root,repeated));edges.add(link(1000,root,target));
        var accepted=eval(navigation(h(3)),receipt(List.of(root,repeated,target),edges));assertEquals(List.of(new NavigationWitness(h(3),List.of(p(1),e(1000),p(3)))),accepted.witnessGroups());
        edges.add(link(1001,root,target));noData(eval(navigation(h(3)),receipt(List.of(root,repeated,target),edges)),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        var pages=new ArrayList<Page>();for(int i=1;i<=501;i++)pages.add(page(i));
        noData(eval(navigation(h(3)),receipt(pages,List.of(link(1,pages.get(0),pages.get(2))))),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
    }
    @Test void boundedStrictPolicyAndEligibility(){
        assertThrows(IllegalArgumentException.class,()->navigation(h(1),h(1)));
        assertThrows(IllegalArgumentException.class,()->navigation("https://example.test/a"));
        assertThrows(IllegalArgumentException.class,()->reciprocal(new ReciprocalPair(h(1),h(1))));
        assertThrows(IllegalArgumentException.class,()->reciprocal(new ReciprocalPair(h(1),h(2)),new ReciprocalPair(h(1),h(2))));
        assertThrows(IllegalArgumentException.class,()->new Policy("N-17",List.of(),null));
        var a=page(1);var b=page(2);var good=receipt(List.of(a,b),List.of(link(1,a,b)));
        noData(CanonryWitnessEvaluator.evaluate("N-17",null,null,null),"GRAPH_POLICY_REQUIRED");
        noData(CanonryWitnessEvaluator.evaluate("N-17",navigation(h(2)),null,null),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        noData(eval(navigation(h(2)),receipt(good.pages(),good.edges(),NOW.minus(Duration.ofDays(31)),ObservationBasis.SELECTED_RUN_CREATED_AT,CONFIG,a.nodeKeySha256())),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        noData(eval(navigation(h(2)),receipt(good.pages(),good.edges(),good.observedAt(),good.observationBasis(),UUID.randomUUID(),a.nodeKeySha256())),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
    }

    @Test void newRevisionPreservesExactOldRuleOutcomeAndRejectsSyntheticGraphAuthority()throws Exception{
        var a=page(1);var b=page(2);var r=receipt(List.of(a,b),List.of(link(1,a,b),link(2,b,a)));
        var mapper=new ObjectMapper().findAndRegisterModules();
        var src=new StoredImportRepository.SourceSnapshot("CANONRY_GRAPH",IMPORT,CONFIG,"v7.200.0","canonry-stored-graph-v1",h(8000),h(9000),NOW.minusSeconds(1),r.observedAt(),"SELECTED_RUN_CREATED_AT","FRESH");
        var data=new StoredImportRepository.SourceData(src,mapper.valueToTree(r),WS);
        var oldPolicy=new CanonryGraphEvaluator.Policy("M-38",null,List.of(h(2)),null);
        var old=new StoredImportRepository.Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",h(999),NOW,NOW.plusSeconds(600),
            List.of("M-38"),List.of(src),30,List.of(),List.of("M-38"),List.of(),StoredImportEvaluator.REVISION_V5,List.of(oldPolicy));
        var v6=new StoredImportRepository.Plan(old.planId(),PROJECT,CONFIG,old.catalogVersionId(),old.planHash(),NOW,NOW.plusSeconds(600),
            List.of("F-07","M-38","N-17"),List.of(src),30,List.of(),List.of("F-07","M-38","N-17"),List.of(),StoredImportEvaluator.REVISION_V6,List.of(oldPolicy),
            List.of(navigation(h(2)),reciprocal(new ReciprocalPair(h(1),h(2)))));
        var evaluator=new StoredImportEvaluator();var result=evaluator.evaluate(v6,List.of(data));
        assertEquals(evaluator.evaluate(old,List.of(data)).getFirst(),result.get(1));
        assertEquals("PARTIAL",result.getFirst().verdict());assertEquals("PARTIAL",result.getLast().verdict());assertEquals(4,result.getFirst().matchedEvidenceCount());
        assertFalse(result.getFirst().witnessGroups().isEmpty());assertNull(result.get(1).witnessGroups());
        var synthetic=new StoredImportRepository.SourceSnapshot("CANONRY_GRAPH",IMPORT,CONFIG,"v7.200.0","canonry-stored-graph-v1",h(8000),h(9000),
            NOW.minusSeconds(1),r.observedAt(),"SELECTED_RUN_CREATED_AT","FRESH","FIXTURE_ONLY",null,null,null,null,null,null,null);
        var reject=new StoredImportRepository.Plan(old.planId(),PROJECT,CONFIG,old.catalogVersionId(),old.planHash(),NOW,NOW.plusSeconds(600),
            List.of("N-17"),List.of(synthetic),30,List.of(),List.of("N-17"),List.of(),StoredImportEvaluator.REVISION_V6,List.of(),List.of(navigation(h(2))));
        var denied=evaluator.evaluate(reject,List.of(new StoredImportRepository.SourceData(synthetic,mapper.valueToTree(r),WS))).getFirst();
        assertEquals("NO_DATA",denied.verdict());assertTrue(denied.evidence().isEmpty());assertTrue(denied.witnessGroups().isEmpty());
    }
    @Test void newOnlyOrMissingGraphDoesNotUpgradeLegacyRevision(){
        var id=UUID.randomUUID();var mapper=new ObjectMapper();var r=mapper.createObjectNode().put("projectId",PROJECT.toString()).put("importId",id.toString()).put("sourceVersion","v0.4.0").put("normalizerRevision","crawlseo-issues-v1");r.putArray("issues");
        var src=new StoredImportRepository.SourceSnapshot("CRAWLSEO",id,CONFIG,"v0.4.0","crawlseo-issues-v1",h(8000),h(9000),NOW.minusSeconds(1),NOW.minusSeconds(2),"OBSERVED_AT","FRESH");
        var data=new StoredImportRepository.SourceData(src,r,WS);
        var old=new StoredImportRepository.Plan(UUID.randomUUID(),PROJECT,CONFIG,"2026-12-23-v1",h(999),NOW,NOW.plusSeconds(600),List.of("M-05"),List.of(src),30,List.of(),List.of("M-05"),List.of(),StoredImportEvaluator.REVISION);
        var v6=new StoredImportRepository.Plan(old.planId(),PROJECT,CONFIG,old.catalogVersionId(),old.planHash(),NOW,NOW.plusSeconds(600),
            List.of("M-05","N-17"),List.of(src),30,List.of(),List.of("M-05","N-17"),List.of(),StoredImportEvaluator.REVISION_V6,List.of(),List.of(navigation(h(2))));
        assertEquals(StoredImportEvaluator.REVISION,StoredImportEvaluator.effectiveLegacyRevision(List.of("M-X7","N-17"),List.of(src)));
        assertFalse(StoredImportEvaluator.v6PlanSupported(List.of("M-X7","N-17"),List.of(src)).contains("M-X7"));
        assertTrue(StoredImportEvaluator.v6PlanSupported(List.of("M-X7","N-17"),List.of(src)).contains("N-17"));
        var evaluator=new StoredImportEvaluator();var outcomes=evaluator.evaluate(v6,List.of(data));
        assertEquals(evaluator.evaluate(old,List.of(data)).getFirst(),outcomes.getFirst());
        assertEquals(List.of("FRESH_COMPATIBLE_GRAPH_REQUIRED"),outcomes.getLast().reasonCodes());assertTrue(outcomes.getLast().witnessGroups().isEmpty());
    }
}
