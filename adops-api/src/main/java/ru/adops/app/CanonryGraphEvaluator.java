package ru.adops.app;

import ru.adops.app.connector.canonry.CanonryGraphConnector;
import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import java.time.*;
import java.util.*;

/** Pure positive-witness evaluator. No graph acquisition, no verdict of PASS/FAIL,
 * no inference from absence. Caller must load and bind the actual immutable selected receipt digest; Selection validates SHA shape only. */
final class CanonryGraphEvaluator {
    static final Set<String> SUPPORTED=Set.of("M-31","M-38","M-46");
    static final int MAX_NODES=500,MAX_EDGES=1000,MAX_HOPS=8;
    private static final Map<String,List<String>> MISSING=Map.of(
        "M-31",List.of("EDITOR_REVIEW","LANGUAGE_CONTEXT","TEMPLATE_INVENTORY"),
        "M-38",List.of("FULL_LINK_INVENTORY","GSC","SITEMAP_XML","TEMPLATE_CLASSIFICATION"),
        "M-46",List.of("PAGINATION_INTENT","RENDERED_DOM","TARGET_HTTP_CURRENT"));
    private static final Comparator<Ref> ORDER=Comparator.comparing(Ref::kind).thenComparingInt(Ref::ordinal);
    record HierarchyTarget(String urlSha256,String expectedParentPathSha256){}
    record PaginationPair(String fromUrlSha256,String toUrlSha256){}
    record Policy(String ruleId,List<HierarchyTarget> targets,List<String> importantTargetUrlSha256,List<PaginationPair> pairs){
        Policy {
            if(!SUPPORTED.contains(ruleId))throw new IllegalArgumentException("Invalid graph rule");
            switch(ruleId){
                case "M-31" -> {
                    require(targets!=null&&!targets.isEmpty()&&targets.size()<=20&&importantTargetUrlSha256==null&&pairs==null);
                    var sorted=new TreeMap<String,HierarchyTarget>();
                    for(var t:targets){require(t!=null);hash(t.urlSha256());hash(t.expectedParentPathSha256());require(sorted.put(t.urlSha256(),t)==null);}
                    targets=List.copyOf(sorted.values());
                }
                case "M-38" -> {
                    require(importantTargetUrlSha256!=null&&!importantTargetUrlSha256.isEmpty()&&importantTargetUrlSha256.size()<=5&&targets==null&&pairs==null);
                    var sorted=new TreeSet<String>();for(String h:importantTargetUrlSha256){hash(h);require(sorted.add(h));}
                    importantTargetUrlSha256=List.copyOf(sorted);
                }
                case "M-46" -> {
                    require(pairs!=null&&!pairs.isEmpty()&&pairs.size()<=20&&targets==null&&importantTargetUrlSha256==null);
                    var sorted=new TreeSet<PaginationPair>(Comparator.comparing(PaginationPair::fromUrlSha256).thenComparing(PaginationPair::toUrlSha256));
                    for(var p:pairs){require(p!=null);hash(p.fromUrlSha256());hash(p.toUrlSha256());require(!p.fromUrlSha256().equals(p.toUrlSha256())&&sorted.add(p));}
                    pairs=List.copyOf(sorted);
                }
            }
        }
    }
    /** Server-selected immutable import binding; never built from a caller-supplied receipt. */
    record Selection(UUID workspaceId,UUID projectId,UUID configVersionId,UUID importId,
                     String normalizedSha256,Instant asOf,int maxAgeDays){
        Selection{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(configVersionId);Objects.requireNonNull(importId);Objects.requireNonNull(asOf);hash(normalizedSha256);require(maxAgeDays>=1&&maxAgeDays<=90);}
    }
    record Ref(String kind,int ordinal){
        Ref{require(("PAGE".equals(kind)&&ordinal>=1&&ordinal<=MAX_NODES)||("EDGE".equals(kind)&&ordinal>=1&&ordinal<=MAX_EDGES));}
    }
    record Outcome(String ruleId,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);}
    }
    static Outcome evaluate(String ruleId,Policy policy,Selection selection,Receipt receipt){
        require(SUPPORTED.contains(ruleId));
        if(policy==null)return noData(ruleId,"GRAPH_POLICY_REQUIRED");
        require(ruleId.equals(policy.ruleId()));
        if(!compatible(selection,receipt))return noData(ruleId,"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        Graph graph=Graph.read(receipt);
        if(graph==null)return noData(ruleId,"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        var reasons=new TreeSet<String>();var refs=new TreeSet<Ref>(ORDER);
        switch(ruleId){
            case "M-31" -> {
                for(var t:policy.targets()){
                    Page page=graph.byUrl.get(t.urlSha256());
                    if(page==null||!isHash(page.pathSha256())||!isHash(page.parentPathSha256())||page.pathDepth()==null||page.pathDepth()<0)continue;
                    reasons.add(t.expectedParentPathSha256().equals(page.parentPathSha256())?"RETAINED_HIERARCHY_MATCH":"RETAINED_HIERARCHY_MISMATCH_CANDIDATE");
                    refs.add(pageRef(page));
                }
            }
            case "M-38" -> {
                for(String h:policy.importantTargetUrlSha256()){
                    Page target=graph.byUrl.get(h);if(target==null)continue;
                    List<Link> path=graph.path(target);
                    if(!path.isEmpty()){
                        reasons.add("RETAINED_FOLLOWABLE_PATH");
                        for(Link link:path)addLink(refs,link);
                    }else{
                        Link inbound=graph.inbound.get(target.nodeKeySha256());
                        if(inbound!=null){reasons.add("RETAINED_INBOUND_ANCHOR");addLink(refs,inbound);}
                    }
                }
            }
            case "M-46" -> {
                for(var pair:policy.pairs()){
                    Page from=graph.byUrl.get(pair.fromUrlSha256()),to=graph.byUrl.get(pair.toUrlSha256());
                    if(from==null||to==null||!knownStatus(from)||!knownStatus(to))continue;
                    Link link=graph.outgoing.getOrDefault(from.nodeKeySha256(),List.of()).stream()
                        .filter(l->l.to().nodeKeySha256().equals(to.nodeKeySha256())).findFirst().orElse(null);
                    if(link==null)continue;
                    reasons.add("RETAINED_PAGINATION_ANCHOR");addLink(refs,link);
                    if(isHash(to.canonicalUrlSha256())&&!to.canonicalUrlSha256().equals(to.urlSha256()))reasons.add("RETAINED_PAGINATION_CANONICAL_OTHER");
                }
            }
        }
        if(refs.isEmpty())return noData(ruleId,"NO_RETAINED_GRAPH_WITNESS");
        if(refs.size()>100)throw new IllegalStateException("Graph witness accounting violated");
        return new Outcome(ruleId,"PARTIAL",false,List.copyOf(reasons),MISSING.get(ruleId),List.copyOf(refs),refs.size(),0);
    }
    static boolean compatible(Selection s,Receipt r){
        return s!=null&&r!=null&&s.workspaceId().equals(r.workspaceId())&&s.projectId().equals(r.projectId())
            &&s.configVersionId().equals(r.configVersionId())&&s.importId().equals(r.runId())
            &&CanonryGraphConnector.VERSION.equals(r.sourceVersion())&&CanonryGraphConnector.REVISION.equals(r.revision())
            &&r.observationBasis()==ObservationBasis.SELECTED_RUN_CREATED_AT&&r.observedAt()!=null&&r.fetchedAt()!=null
            &&!r.observedAt().isAfter(r.fetchedAt())&&!r.fetchedAt().isAfter(s.asOf())
            &&!r.observedAt().isBefore(s.asOf().minus(Duration.ofDays(s.maxAgeDays())))
            &&(r.runStatus()==RunStatus.COMPLETED||r.runStatus()==RunStatus.PARTIAL);
    }
    private static Outcome noData(String id,String reason){
        var missing=new TreeSet<>(MISSING.get(id));if("FRESH_COMPATIBLE_GRAPH_REQUIRED".equals(reason))missing.add("FRESH_COMPATIBLE_IMPORT");
        return new Outcome(id,"NO_DATA",false,List.of(reason),List.copyOf(missing),List.of(),0,0);
    }
    record Link(Page from,Page to,Edge edge){}
    private record Visit(String node,int depth){}
    static final class Graph {
        final Map<String,Page> byUrl;
        final Map<String,List<Link>> outgoing;
        final Map<String,Link> inbound;
        final Page root;
        Graph(Map<String,Page> byUrl,Map<String,List<Link>> outgoing,Map<String,Link> inbound,Page root){
            this.byUrl=byUrl;this.outgoing=outgoing;this.inbound=inbound;this.root=root;
        }
        static Graph read(Receipt r){
            if(r.pages().size()>MAX_NODES||r.edges().size()>MAX_EDGES||r.crawl()==null)return null;
            var nodes=new HashMap<String,Page>();var urls=new HashMap<String,Page>();var ambiguous=new HashSet<String>();
            int i=0;
            for(Page p:r.pages()){
                if(p==null||p.ordinal()!=++i||!isHash(p.nodeKeySha256())||!isHash(p.urlSha256())||nodes.put(p.nodeKeySha256(),p)!=null)return null;
                if(urls.putIfAbsent(p.urlSha256(),p)!=null)ambiguous.add(p.urlSha256());
            }
            ambiguous.forEach(urls::remove); // ambiguous URLs excluded from every endpoint and intermediate
            var outgoing=new HashMap<String,List<Link>>();var inbound=new HashMap<String,Link>();i=0;
            for(Edge e:r.edges()){
                if(e==null||e.ordinal()!=++i)return null;
                if(e.relation()!=Relation.ANCHOR||!e.internal()||!e.followable()||e.followableOccurrences()<=0||
                    e.occurrences()<e.followableOccurrences()||e.targetNodeKeySha256()==null||e.sourceNodeKeySha256()==null||
                    e.sourceNodeKeySha256().equals(e.targetNodeKeySha256()))continue;
                Page a=nodes.get(e.sourceNodeKeySha256()),b=nodes.get(e.targetNodeKeySha256());
                if(a==null||b==null||!a.urlSha256().equals(e.sourceUrlSha256())||!b.urlSha256().equals(e.targetUrlSha256())||
                    !urls.containsKey(a.urlSha256())||!urls.containsKey(b.urlSha256()))continue;
                Link link=new Link(a,b,e);
                // input verified ordinal order; outgoing adjacency and first inbound deterministic
                outgoing.computeIfAbsent(a.nodeKeySha256(),k->new ArrayList<>()).add(link);
                inbound.putIfAbsent(b.nodeKeySha256(),link);
            }
            Page root=urls.get(r.crawl().rootUrlSha256());
            if(root!=null&&!root.nodeKeySha256().equals(r.crawl().rootNodeSha256()))root=null;
            return new Graph(urls,outgoing,inbound,root);
        }
        List<Link> path(Page target){
            if(root==null||root.nodeKeySha256().equals(target.nodeKeySha256()))return List.of();
            var visited=new HashSet<String>();var predecessors=new HashMap<String,Link>();var queue=new ArrayDeque<Visit>();
            visited.add(root.nodeKeySha256());queue.add(new Visit(root.nodeKeySha256(),0));int examined=0;
            while(!queue.isEmpty()){
                Visit v=queue.removeFirst();if(v.depth()>=MAX_HOPS)continue;
                for(Link l:outgoing.getOrDefault(v.node(),List.of())){
                    if(++examined>MAX_EDGES)return List.of();
                    String next=l.to().nodeKeySha256();if(visited.contains(next))continue;
                    if(visited.size()>=MAX_NODES)return List.of();
                    visited.add(next);predecessors.put(next,l);
                    if(next.equals(target.nodeKeySha256())){
                        var result=new ArrayList<Link>();
                        for(String key=next;!key.equals(root.nodeKeySha256());){Link prev=predecessors.get(key);result.add(prev);key=prev.from().nodeKeySha256();}
                        Collections.reverse(result);return List.copyOf(result);
                    }
                    queue.addLast(new Visit(next,v.depth()+1));
                }
            }
            return List.of();
        }
    }
    private static boolean knownStatus(Page page){return page.httpStatus()!=null&&page.httpStatus()>=200&&page.httpStatus()<=599;}
    private static Ref pageRef(Page page){return new Ref("PAGE",page.ordinal());}
    private static void addLink(Set<Ref> refs,Link link){refs.add(pageRef(link.from()));refs.add(pageRef(link.to()));refs.add(new Ref("EDGE",link.edge().ordinal()));}
    private static boolean isHash(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static void hash(String s){require(isHash(s));}
    private static void require(boolean valid){if(!valid)throw new IllegalArgumentException("Invalid graph evaluation policy");}
}
