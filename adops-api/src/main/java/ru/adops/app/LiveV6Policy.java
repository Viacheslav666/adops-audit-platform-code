package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.http.transport.ApprovedTargets;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence.*;
import java.time.*;
import java.util.*;

/** Additive V6 owner-declared AI robots policy. V5 owns all acquisition roots/allowlists/budgets. */
final class LiveV6Policy {
    static final String REVISION="live-http-audit-v6";
    static final String EVIDENCE_REVISION=AiRobotsDeclarationEvidence.REVISION;
    static final String RESULT_REVISION="ai-robots-declaration-http-v6";
    static final Set<String> NEW=Set.of("M-61","M-62","F-01");
    static final List<String> SUPPORTED=java.util.stream.Stream.concat(NEW.stream(),LiveV5Policy.SUPPORTED.stream()).distinct().sorted().toList();

    record RootPolicy(String ownerDecisionVersion,Instant ownerDeclaredAt,List<Cell> cells,List<SeparationPair> pairs,Set<Rule> selected){
        RootPolicy{cells=List.copyOf(cells);pairs=List.copyOf(pairs);selected=Set.copyOf(selected);}
        @Override public String toString(){return "RootAiRobotsPolicy[redacted]";}
    }
    record Frozen(LiveV5Policy.Frozen base,ArrayNode rules,List<RootRow> roots,Map<String,RootPolicy> byUrl){
        Frozen{roots=List.copyOf(roots);byUrl=Collections.unmodifiableMap(new TreeMap<>(byUrl));}
        @Override public String toString(){return "FrozenLiveV6Policy[redacted]";}
    }
    private record Metadata(String version,Instant declaredAt){}
    private record Key(String root,String target,String agent){}
    private record Entry(String root,Cell cell){
        Key key(){return new Key(root,cell.targetUrl(),cell.agent());}
    }
    private record PairEntry(String root,SeparationPair pair){
        Key search(){return new Key(root,pair.targetUrl(),pair.searchAgent());}
        Key training(){return new Key(root,pair.targetUrl(),pair.trainingAgent());}
    }
    private static final Comparator<Entry> CELL_ORDER=Comparator.comparing(Entry::root).thenComparing(e->e.cell.targetUrl())
        .thenComparing(e->e.cell.purpose()).thenComparing(e->e.cell.agent());
    private static final Comparator<PairEntry> PAIR_ORDER=Comparator.comparing(PairEntry::root).thenComparing(e->e.pair.targetUrl())
        .thenComparing(e->e.pair.searchAgent()).thenComparing(e->e.pair.trainingAgent());
    private final ObjectMapper json;
    LiveV6Policy(ObjectMapper json){this.json=Objects.requireNonNull(json);}

    static List<String> missing(String id){return switch(id){
        case "M-61"->List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","SERVER_ACCESS","VERIFIED_TRAFFIC");
        case "M-62"->List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","OWNER_POLICY_INDEPENDENT_VERIFICATION","TRAINING_COMPLIANCE");
        case "F-01"->List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","CDN_WAF_POLICY","SERVER_ACCESS","TRAINING_COMPLIANCE","USER_REQUEST_AGENT_POLICY","VERIFIED_TRAFFIC");
        default->throw bad();
    };}
    static List<String> sources(String id){var sources=new TreeSet<>(missing(id));sources.add("HTTP");return List.copyOf(sources);}

    Frozen freeze(Input input,JsonNode statics,JsonNode contents,JsonNode structures,JsonNode aiRobotsPolicy,Instant previewCreatedAt){
        var base=new LiveV5Policy(json).freeze(input,statics,contents,structures);
        return project(input,base,aiRobotsPolicy,previewCreatedAt);
    }
    private Frozen project(Input input,LiveV5Policy.Frozen base,JsonNode raw,Instant previewCreatedAt){
        exact(raw,"ownerDecisionVersion","ownerDeclaredAt","confirmOwnerPolicy","cells","separationPairs");
        Metadata metadata=metadata(raw,previewCreatedAt);
        var cellsRaw=raw.get("cells");var pairsRaw=raw.get("separationPairs");
        if(!cellsRaw.isArray()||cellsRaw.isEmpty()||cellsRaw.size()>64||!pairsRaw.isArray()||pairsRaw.size()>16)throw bad();
        var explicitRoots=new HashSet<String>();
        for(JsonNode row:base.rules()){
            String id=row.path("ruleId").asText();var policy=row.path("policy");
            if(policy.isNull())continue;
            if(id.equals("M-26"))for(JsonNode path:policy.path("robotsPaths"))explicitRoots.add(text(path,"robotsUrl"));
            if(id.equals("M-71"))for(JsonNode target:policy.path("targets"))explicitRoots.add(text(target,"url"));
        }
        // A preexisting root is insufficient unless it was explicitly acquired for M26 or M71.
        var actualRoots=new HashSet<String>();for(RootRow root:base.roots())actualRoots.add(root.rootUrl());
        explicitRoots.retainAll(actualRoots);
        var byKey=new HashMap<Key,Entry>();var cells=new ArrayList<Entry>();var pairs=new ArrayList<PairEntry>();
        var cellCount=new HashMap<String,Integer>();var pairCount=new HashMap<String,Integer>();
        for(JsonNode n:cellsRaw){
            Entry e=cell(n);
            if(!explicitRoots.contains(e.root)||!input.approvedUrls().contains(e.cell.targetUrl())||
                cellCount.merge(e.root,1,Integer::sum)>32||byKey.put(e.key(),e)!=null)throw bad();
            AiRobotsDeclarationEvidence.validateTarget(e.root,e.cell.targetUrl());cells.add(e);
        }
        var uniquePairs=new HashSet<PairEntry>();var paired=new HashSet<Key>();
        for(JsonNode n:pairsRaw){
            PairEntry pair=pair(n);var search=byKey.get(pair.search());var training=byKey.get(pair.training());
            if(!input.selectedRuleIds().contains("F-01")||search==null||training==null||
                search.cell.purpose()!=Purpose.SEARCH||training.cell.purpose()!=Purpose.TRAINING||
                search.cell.expectedDecision()==training.cell.expectedDecision()||!uniquePairs.add(pair)||pairCount.merge(pair.root,1,Integer::sum)>8)throw bad();
            pairs.add(pair);paired.add(pair.search());paired.add(pair.training());
        }
        for(Entry e:cells){
            String direct=e.cell.purpose()==Purpose.SEARCH?"M-61":"M-62";
            if(!input.selectedRuleIds().contains(direct)&&!paired.contains(e.key()))throw bad();
        }
        cells.sort(CELL_ORDER);pairs.sort(PAIR_ORDER);
        var rootPolicies=new TreeMap<String,RootPolicy>();
        for(String root:cellCount.keySet()){
            var group=cells.stream().filter(e->root.equals(e.root)).map(Entry::cell).toList();
            var contrasts=pairs.stream().filter(e->root.equals(e.root)).map(PairEntry::pair).toList();
            var selected=EnumSet.noneOf(Rule.class);
            if(input.selectedRuleIds().contains("M-61")&&group.stream().anyMatch(x->x.purpose()==Purpose.SEARCH))selected.add(Rule.M_61);
            if(input.selectedRuleIds().contains("M-62")&&group.stream().anyMatch(x->x.purpose()==Purpose.TRAINING))selected.add(Rule.M_62);
            if(!contrasts.isEmpty())selected.add(Rule.F_01);
            // Pure policy preparation only, no observation or transport. Ensures the worker sees exactly admissible cells.
            AiRobotsDeclarationEvidence.evaluate(root,null,group,contrasts,selected,()->false);
            rootPolicies.put(root,new RootPolicy(metadata.version,metadata.declaredAt,group,contrasts,selected));
        }
        var rows=json.createArrayNode();boolean actionable=false;
        for(JsonNode row:base.rules()){
            String id=row.path("ruleId").asText();if(!NEW.contains(id)){rows.add(row);continue;}
            List<Entry> projection=switch(id){
                case "M-61"->cells.stream().filter(e->e.cell.purpose()==Purpose.SEARCH).toList();
                case "M-62"->cells.stream().filter(e->e.cell.purpose()==Purpose.TRAINING).toList();
                case "F-01"->cells.stream().filter(e->paired.contains(e.key())).toList();
                default->throw bad();
            };
            var r=json.createObjectNode().put("ruleId",id);
            var urls=r.putArray("targetUrls");projection.stream().map(Entry::root).distinct().sorted().forEach(urls::add);
            r.put("evaluatorRevision",EVIDENCE_REVISION);r.set("requiredSources",json.valueToTree(sources(id)));
            if(projection.isEmpty())r.set("policy",NullNode.getInstance());
            else{r.set("policy",policy(metadata,id,projection,id.equals("F-01")?pairs:List.of()));actionable=true;}
            rows.add(r);
        }
        if(!actionable)throw bad();
        // Exact same list of immutable root records; no separate V6 acquisition compiler.
        return new Frozen(base,rows,base.roots(),rootPolicies);
    }

    /** Rebuild the old four policy arrays and the fifth canonical union from stored rows; reject any drift. */
    Frozen restore(Input input,JsonNode rows,List<RootRow> roots,Instant previewCreatedAt){
        if(rows==null||!rows.isArray()||rows.isEmpty()||rows.size()>184||roots==null||roots.isEmpty()||roots.size()>8)throw bad();
        var statics=json.createArrayNode();var contents=json.createArrayNode();var structures=json.createArrayNode();
        var entries=new HashMap<Key,Entry>();var pairs=new HashSet<PairEntry>();Metadata common=null;
        for(JsonNode r:rows){
            exactRow(r);String id=text(r,"ruleId");var p=r.get("policy");if(p.isNull())continue;
            if(LiveV3Policy.STATIC.contains(id))statics.add(p);
            else if(LiveV4Policy.CONTENT.contains(id))contents.add(p);
            else if(LiveV5Policy.STRUCTURE.contains(id))structures.add(p);
            else if(NEW.contains(id)){
                exact(p,"ruleId","ownerDecisionVersion","ownerDeclaredAt","confirmOwnerPolicy","cells","separationPairs");
                if(!id.equals(text(p,"ruleId")))throw bad();
                Metadata m=metadata(p,previewCreatedAt);if(common==null)common=m;else if(!common.equals(m))throw bad();
                var cs=p.get("cells");var ps=p.get("separationPairs");
                if(!cs.isArray()||cs.isEmpty()||cs.size()>64||!ps.isArray()||ps.size()>16)throw bad();
                var rowKeys=new HashSet<Key>();
                for(JsonNode n:cs){Entry e=cell(n);if(!rowKeys.add(e.key()))throw bad();Entry prior=entries.putIfAbsent(e.key(),e);if(prior!=null&&!prior.equals(e))throw bad();}
                for(JsonNode n:ps){if(!id.equals("F-01")||!pairs.add(pair(n)))throw bad();}
            }
        }
        if(common==null||entries.size()>64||pairs.size()>16)throw bad();
        var canonical=policy(common,null,entries.values().stream().sorted(CELL_ORDER).toList(),pairs.stream().sorted(PAIR_ORDER).toList());
        Frozen f=freeze(input,statics,contents,structures,canonical,previewCreatedAt);
        if(!f.rules.equals(rows)||!f.roots.equals(roots))throw bad();
        return f;
    }

    private ObjectNode policy(Metadata m,String id,List<Entry> cells,List<PairEntry> pairs){
        var p=json.createObjectNode();if(id!=null)p.put("ruleId",id);
        p.put("ownerDecisionVersion",m.version).put("ownerDeclaredAt",m.declaredAt.toString()).put("confirmOwnerPolicy",true);
        var cs=p.putArray("cells");for(Entry e:cells)cs.addObject().put("robotsUrl",e.root).put("targetUrl",e.cell.targetUrl())
            .put("purpose",e.cell.purpose().name()).put("agent",e.cell.agent()).put("expectedDecision",e.cell.expectedDecision().name());
        var ps=p.putArray("separationPairs");for(PairEntry e:pairs)ps.addObject().put("robotsUrl",e.root).put("targetUrl",e.pair.targetUrl())
            .put("searchAgent",e.pair.searchAgent()).put("trainingAgent",e.pair.trainingAgent());
        return p;
    }
    private static Metadata metadata(JsonNode n,Instant previewCreatedAt){
        String version=text(n,"ownerDecisionVersion"),stamp=text(n,"ownerDeclaredAt");Instant at;
        try{at=Instant.parse(stamp);}catch(DateTimeException e){throw bad();}
        if(!version.matches("[A-Za-z0-9._:-]{1,64}")||!stamp.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{3}(?:[0-9]{3})?)?Z")||stamp.startsWith("0000")||!stamp.equals(at.toString())||at.getNano()%1000!=0||
            previewCreatedAt==null||at.isAfter(previewCreatedAt)||!n.path("confirmOwnerPolicy").isBoolean()||!n.path("confirmOwnerPolicy").booleanValue())throw bad();
        return new Metadata(version,at);
    }
    private static Entry cell(JsonNode n){
        exact(n,"robotsUrl","targetUrl","purpose","agent","expectedDecision");
        String root=text(n,"robotsUrl"),target=text(n,"targetUrl");
        try{return new Entry(root,new Cell(target,Purpose.valueOf(text(n,"purpose")),agent(text(n,"agent")),Decision.valueOf(text(n,"expectedDecision"))));}
        catch(IllegalArgumentException ex){throw bad();}
    }
    private static PairEntry pair(JsonNode n){
        exact(n,"robotsUrl","targetUrl","searchAgent","trainingAgent");
        return new PairEntry(text(n,"robotsUrl"),new SeparationPair(text(n,"targetUrl"),agent(text(n,"searchAgent")),agent(text(n,"trainingAgent"))));
    }
    private static String agent(String raw){if(!raw.matches("[A-Za-z_-][A-Za-z0-9_-]{0,63}"))throw bad();return raw.toLowerCase(Locale.ROOT);}
    private static String text(JsonNode n,String key){var v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isEmpty()||v.textValue().length()>4096)throw bad();return v.textValue();}
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::hasNonNull))throw bad();}
    private static void exactRow(JsonNode n){if(n==null||!n.isObject()||n.size()!=5||!n.hasNonNull("ruleId")||!n.hasNonNull("targetUrls")||
        !n.hasNonNull("evaluatorRevision")||!n.hasNonNull("requiredSources")||!n.has("policy"))throw bad();}
    static ApprovedTargets guardFor(Frozen f,UUID run,String previewSha,int ordinal,int body,int ms){
        if(!f.roots.equals(f.base.roots()))throw bad();
        return LiveV5Policy.guardFor(f.base,run,previewSha,ordinal,body,ms);
    }
    private static IllegalArgumentException bad(){return new IllegalArgumentException("Invalid frozen AI robots policy");}
}
