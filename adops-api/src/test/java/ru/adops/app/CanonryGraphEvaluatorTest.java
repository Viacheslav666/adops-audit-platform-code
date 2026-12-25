package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import static ru.adops.app.CanonryGraphEvaluator.*;
import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;

class CanonryGraphEvaluatorTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"), PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"), IMPORT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final Selection SELECTION=new Selection(WS,PROJECT,CONFIG,IMPORT,h(9000),NOW,30);
    private static String h(int n){return String.format(Locale.ROOT,"%064x",n);}
    private static Page page(int ordinal){return page(ordinal,ordinal,200,null);}
    private static Page page(int ordinal,int url,Integer status,String canonical){
        return new Page(ordinal,h(1000+ordinal),h(url),h(2000+ordinal),h(3000+ordinal),ordinal,false,
            null,null,canonical,canonical==null?null:true,null,null,DiscoverySource.LINK,FetchState.HTML,status,IndexabilityState.INDEXABLE,true,ordinal,0,0,0,0);
    }
    private static Edge link(int ordinal,Page from,Page to){
        return edge(ordinal,from,to,Relation.ANCHOR,true,true,1,to.urlSha256());
    }
    private static Edge edge(int ordinal,Page from,Page to,Relation relation,boolean internal,boolean followable,long count,String targetUrl){
        return new Edge(ordinal,h(5000+ordinal),from.nodeKeySha256(),from.urlSha256(),to.nodeKeySha256(),targetUrl,relation,internal,followable,1,count,0,0,null,null,TemplateSource.UNMEASURED,null);
    }
    private static Receipt receipt(List<Page> pages,List<Edge> edges){
        return receipt(pages,edges,NOW.minus(Duration.ofDays(1)),ObservationBasis.SELECTED_RUN_CREATED_AT,CONFIG);
    }
    private static Receipt receipt(List<Page> pages,List<Edge> edges,Instant observed,ObservationBasis basis,UUID config){
        Page root=pages.getFirst();
        return new Receipt(WS,PROJECT,UUID.randomUUID(),IMPORT,"v7.200.0","canonry-stored-graph-v1","project","project","example.test","example.test","run-1",config,1,
            RunStatus.PARTIAL,NOW.minusSeconds(1),observed,basis,
            new Crawl(false,true,Termination.MAX_PAGES,root.urlSha256(),root.urlSha256(),root.nodeKeySha256(),null,null,null,null,false,null,"2026-12-22"),
            new ListCoverage(CoverageState.PARTIAL_LIMIT,pages.size()+1,pages.size()),pages,
            new ListCoverage(CoverageState.PARTIAL_LIMIT,edges.size()+1,edges.size()),TemplateDetection.UNAVAILABLE_LEGACY_SCAN,edges,List.of());
    }
    private static Outcome eval(Policy p,Receipt r){return evaluate(p.ruleId(),p,SELECTION,r);}
    private static Policy targets(String... hashes){return new Policy("M-38",null,List.of(hashes),null);}
    private static Policy pair(int a,int b){return new Policy("M-46",null,null,List.of(new PaginationPair(h(a),h(b))));}
    private static Ref p(int n){return new Ref("PAGE",n);}
    private static Ref e(int n){return new Ref("EDGE",n);}
    private static void partial(Outcome o,List<String> reasons,List<Ref> evidence){
        assertEquals("PARTIAL",o.verdict());assertFalse(o.complete());assertEquals(reasons,o.reasonCodes());assertEquals(evidence,o.evidence());assertEquals(evidence.size(),o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
    }
    private static void noData(Outcome o,String reason){
        assertEquals("NO_DATA",o.verdict());assertFalse(o.complete());assertEquals(List.of(reason),o.reasonCodes());assertTrue(o.evidence().isEmpty());assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
    }
    @Test void exactHierarchyWitnessesAndAmbiguousUrl(){
        var policy=new Policy("M-31",List.of(new HierarchyTarget(h(2),h(42)),new HierarchyTarget(h(1),h(3001)),new HierarchyTarget(h(3),h(3003))),null,null);
        assertEquals(h(1),policy.targets().getFirst().urlSha256());
        var r=receipt(List.of(page(1),page(2),page(3),page(4,3,200,null)),List.of());
        partial(eval(policy,r),List.of("RETAINED_HIERARCHY_MATCH","RETAINED_HIERARCHY_MISMATCH_CANDIDATE"),List.of(p(1),p(2)));
        noData(eval(new Policy("M-31",List.of(new HierarchyTarget(h(3),h(3003))),null,null),r),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void shortestOrdinalPathBeatsOtherPathsAndCycles(){
        var a=page(1);var b=page(2);var c=page(3);var d=page(4);
        var r=receipt(List.of(a,b,c,d),List.of(link(1,a,c),link(2,a,b),link(3,b,d),link(4,c,d),link(5,c,a),link(6,d,d)));
        partial(eval(targets(h(4)),r),List.of("RETAINED_FOLLOWABLE_PATH"),List.of(e(1),e(4),p(1),p(3),p(4)));
    }
    @Test void eightHopPathThenEarliestInboundFallback(){
        var pages=new ArrayList<Page>();for(int i=1;i<=10;i++)pages.add(page(i));
        var edges=new ArrayList<Edge>();for(int i=1;i<=9;i++)edges.add(link(i,pages.get(i-1),pages.get(i)));
        var r=receipt(pages,edges);
        var result=eval(targets(h(9)),r);assertEquals(List.of("RETAINED_FOLLOWABLE_PATH"),result.reasonCodes());assertEquals(17,result.matchedEvidenceCount());
        partial(eval(targets(h(10)),r),List.of("RETAINED_INBOUND_ANCHOR"),List.of(e(9),p(9),p(10)));
    }
    @Test void noNonanchorNofollowDisagreeSelfOrAmbiguousEndpoints(){
        var a=page(1);var b=page(2);var c=page(3);var ambiguous=page(4,3,200,null);
        var edges=List.of(edge(1,a,b,Relation.CANONICAL,true,true,1,b.urlSha256()),
            edge(2,a,b,Relation.ANCHOR,false,true,1,b.urlSha256()),edge(3,a,b,Relation.ANCHOR,true,false,0,b.urlSha256()),
            edge(4,a,b,Relation.ANCHOR,true,true,1,h(999)),link(5,b,b),link(6,c,b),link(7,a,c));
        noData(eval(targets(h(2),h(3)),receipt(List.of(a,b,c,ambiguous),edges)),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void explicitPaginationOnlyAndActualKnownStatuses(){
        var a=page(1);var b=page(2,2,200,h(1));var c=page(3,3,null,null);var d=page(4,4,404,null);
        var r=receipt(List.of(a,b,c,d),List.of(link(1,a,b),link(2,a,b),link(3,b,c),link(4,b,d)));
        partial(eval(pair(1,2),r),List.of("RETAINED_PAGINATION_ANCHOR","RETAINED_PAGINATION_CANONICAL_OTHER"),List.of(e(1),p(1),p(2)));
        partial(eval(pair(2,4),r),List.of("RETAINED_PAGINATION_ANCHOR"),List.of(e(4),p(2),p(4)));
        noData(eval(pair(2,3),r),"NO_RETAINED_GRAPH_WITNESS");
        var informational=page(2,2,103,null);
        noData(eval(pair(1,2),receipt(List.of(a,informational),List.of(link(1,a,informational)))),"NO_RETAINED_GRAPH_WITNESS");noData(eval(pair(1,4),r),"NO_RETAINED_GRAPH_WITNESS");
    }
    @Test void boundedFiveFullWitnessPathsNoTruncation(){
        var pages=new ArrayList<Page>();pages.add(page(1));var edges=new ArrayList<Edge>();var targets=new ArrayList<String>();
        for(int branch=0;branch<5;branch++){
            Page from=pages.getFirst();for(int depth=0;depth<8;depth++){
                Page to=page(pages.size()+1);pages.add(to);edges.add(link(edges.size()+1,from,to));from=to;
            }targets.add(from.urlSha256());
        }
        var result=eval(new Policy("M-38",null,targets,null),receipt(pages,edges));
        assertEquals(81,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_FOLLOWABLE_PATH"),result.reasonCodes());
    }
    @Test void freshnessIdentityAndPolicyValidation(){
        var a=page(1);var b=page(2);var pages=List.of(a,b);var edges=List.of(link(1,a,b));
        noData(eval(targets(h(2)),receipt(pages,edges,NOW.minus(Duration.ofDays(31)),ObservationBasis.SELECTED_RUN_CREATED_AT,CONFIG)),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        noData(eval(targets(h(2)),receipt(pages,edges,null,ObservationBasis.UNKNOWN,CONFIG)),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        noData(eval(targets(h(2)),receipt(pages,edges,NOW.minusSeconds(120),ObservationBasis.SELECTED_RUN_CREATED_AT,UUID.randomUUID())),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        noData(evaluate("M-38",null,SELECTION,receipt(pages,edges)),"GRAPH_POLICY_REQUIRED");
        var wrongWorkspace=new Selection(UUID.randomUUID(),PROJECT,CONFIG,IMPORT,h(9000),NOW,30);
        var wrongProject=new Selection(WS,UUID.randomUUID(),CONFIG,IMPORT,h(9000),NOW,30);
        var wrongImport=new Selection(WS,PROJECT,CONFIG,UUID.randomUUID(),h(9000),NOW,30);
        for(var wrong:List.of(wrongWorkspace,wrongProject,wrongImport))
            noData(evaluate("M-38",targets(h(2)),wrong,receipt(pages,edges)),"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        assertThrows(IllegalArgumentException.class,()->targets(h(2),h(2)));
        assertThrows(IllegalArgumentException.class,()->pair(1,1));
        assertThrows(IllegalArgumentException.class,()->new Policy("M-31",List.of(new HierarchyTarget(h(1),h(2))),List.of(h(1)),null));
        assertThrows(IllegalArgumentException.class,()->targets("raw-url"));
    }
}
