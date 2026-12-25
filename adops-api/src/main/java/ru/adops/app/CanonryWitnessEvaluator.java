package ru.adops.app;

import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import java.util.*;
import static ru.adops.app.CanonryGraphEvaluator.*;

/** Additional positive-only retained witnesses, using the exact S6e graph admission and ordered BFS.
 * No acquisition, no synthetic evidence, no negative or parent metric conclusion. */
final class CanonryWitnessEvaluator {
    static final Set<String> SUPPORTED=Set.of("N-17","F-07");
    private static final Map<String,List<String>> MISSING=Map.of(
        "N-17",List.of("COMPETITOR_NAVIGATION","NAVIGATION_LABELS_EDITOR_REVIEW","TASK_MAPPING"),
        "F-07",List.of("CMS_FACT_FRESHNESS","EDITOR_REVIEW","TOPIC_MAP"));
    private static final Comparator<Ref> ORDER=Comparator.comparing(Ref::kind).thenComparingInt(Ref::ordinal);
    record ReciprocalPair(String hubUrlSha256,String childUrlSha256){}
    record Policy(String ruleId,List<String> ownTargetUrlSha256,List<ReciprocalPair> pairs){
        Policy{
            require(ruleId!=null&&SUPPORTED.contains(ruleId));
            if("N-17".equals(ruleId)){
                require(ownTargetUrlSha256!=null&&!ownTargetUrlSha256.isEmpty()&&ownTargetUrlSha256.size()<=5&&pairs==null);
                var sorted=new TreeSet<String>();for(String h:ownTargetUrlSha256){hash(h);require(sorted.add(h));}
                ownTargetUrlSha256=List.copyOf(sorted);
            }else{
                require(ownTargetUrlSha256==null&&pairs!=null&&!pairs.isEmpty()&&pairs.size()<=20);
                var sorted=new TreeSet<ReciprocalPair>(Comparator.comparing(ReciprocalPair::hubUrlSha256).thenComparing(ReciprocalPair::childUrlSha256));
                for(var p:pairs){require(p!=null);hash(p.hubUrlSha256());hash(p.childUrlSha256());require(!p.hubUrlSha256().equals(p.childUrlSha256())&&sorted.add(p));}
                pairs=List.copyOf(sorted);
            }
        }
    }
    sealed interface Group permits NavigationWitness,ReciprocalWitness {List<Ref> refs();}
    record NavigationWitness(String targetUrlSha256,List<Ref> refs) implements Group {
        NavigationWitness{refs=List.copyOf(refs);}
    }
    /** Ordered positions explicitly mean hub PAGE, forward EDGE, child PAGE, reverse EDGE. */
    record ReciprocalWitness(String hubUrlSha256,String childUrlSha256,List<Ref> refs) implements Group {
        ReciprocalWitness{refs=List.copyOf(refs);}
    }
    record Outcome(String ruleId,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,
                   List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<Group> witnessGroups){
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);witnessGroups=List.copyOf(witnessGroups);}
        public boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Policy policy,Selection selection,Receipt receipt){
        require(ruleId!=null&&SUPPORTED.contains(ruleId));
        // S6e precedence: no policy means source eligibility not evaluated.
        if(policy==null)return noData(ruleId,"GRAPH_POLICY_REQUIRED");
        require(ruleId.equals(policy.ruleId()));
        if(!compatible(selection,receipt))return noData(ruleId,"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        Graph graph=Graph.read(receipt);
        if(graph==null)return noData(ruleId,"FRESH_COMPATIBLE_GRAPH_REQUIRED");
        var groups=new ArrayList<Group>();
        if("N-17".equals(ruleId)){
            for(String sha:policy.ownTargetUrlSha256()){
                Page target=graph.byUrl.get(sha);if(target==null)continue;
                // Exact S6e visited BFS, but deliberately never use its inbound-only fallback.
                var path=graph.path(target);if(path.isEmpty())continue;
                var ordered=new ArrayList<Ref>();ordered.add(page(path.getFirst().from()));
                for(Link l:path){ordered.add(edge(l.edge()));ordered.add(page(l.to()));}
                groups.add(new NavigationWitness(sha,ordered));
            }
        }else{
            for(var p:policy.pairs()){
                Page hub=graph.byUrl.get(p.hubUrlSha256()),child=graph.byUrl.get(p.childUrlSha256());
                if(hub==null||child==null)continue;
                Link forward=first(graph,hub,child),reverse=first(graph,child,hub);
                if(forward==null||reverse==null)continue;
                groups.add(new ReciprocalWitness(p.hubUrlSha256(),p.childUrlSha256(),
                    List.of(page(hub),edge(forward.edge()),page(child),edge(reverse.edge()))));
            }
        }
        if(groups.isEmpty())return noData(ruleId,"NO_RETAINED_GRAPH_WITNESS");
        var refs=new TreeSet<Ref>(ORDER);for(Group group:groups)refs.addAll(group.refs());
        int max="N-17".equals(ruleId)?5*17:20*4;
        if(refs.size()>max||refs.size()>100)throw new IllegalStateException("Witness union exceeded bounded whole-group accounting");
        String reason="N-17".equals(ruleId)?"RETAINED_OWN_NAVIGATION_PATH":"RETAINED_RECIPROCAL_ANCHOR_PAIR";
        return new Outcome(ruleId,"PARTIAL",false,List.of(reason),MISSING.get(ruleId),List.copyOf(refs),refs.size(),0,groups);
    }
    private static Link first(Graph graph,Page from,Page to){
        return graph.outgoing.getOrDefault(from.nodeKeySha256(),List.of()).stream()
            .filter(x->x.to().nodeKeySha256().equals(to.nodeKeySha256())).findFirst().orElse(null);
    }
    private static Ref page(Page p){return new Ref("PAGE",p.ordinal());}
    private static Ref edge(Edge e){return new Ref("EDGE",e.ordinal());}
    private static Outcome noData(String id,String reason){
        var missing=new TreeSet<>(MISSING.get(id));if("FRESH_COMPATIBLE_GRAPH_REQUIRED".equals(reason))missing.add("FRESH_COMPATIBLE_IMPORT");
        return new Outcome(id,"NO_DATA",false,List.of(reason),List.copyOf(missing),List.of(),0,0,List.of());
    }
    private static void hash(String h){require(h!=null&&h.matches("[0-9a-f]{64}"));}
    private static void require(boolean valid){if(!valid)throw new IllegalArgumentException("Invalid stored graph witness policy");}
}
