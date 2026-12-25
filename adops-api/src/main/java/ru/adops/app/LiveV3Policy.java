package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import ru.adops.domain.audit.*;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.audit.StaticHtmlEvidence.*;
import ru.adops.domain.http.transport.ApprovedTargets;
import java.net.URI;
import java.util.*;

/** Server-only compiler for the additive v3 policy; exact v2 validation and acquisition topology are retained. */
final class LiveV3Policy {
    static final String REVISION="live-http-audit-v3";
    static final Set<String> STATIC=Set.of("X-01","M-X1","M-15","M-21","M-37","M-48a");
    static final List<String> SUPPORTED=java.util.stream.Stream.concat(STATIC.stream(),LiveV2PolicyCompiler.SUPPORTED.stream()).sorted().toList();
    record Frozen(LiveV2PolicyCompiler.Frozen base,ArrayNode rules,List<RootRow> roots,Map<String,Map<String,JsonNode>> byUrl){}
    private final ObjectMapper json;
    LiveV3Policy(ObjectMapper json){this.json=json;}
    static List<String> sources(String id){return switch(id){
        case "X-01"->List.of("EXPLICIT_HSTS_SCOPE","HTTP","PRIOR_RELEASE");
        case "M-X1"->List.of("HTTP","ICON_HTTP_TARGETS","TEMPLATE_INVENTORY");
        case "M-15"->List.of("HTTP","PRIOR_RELEASE","TEMPLATE_INVENTORY");
        case "M-21"->List.of("HTTP","NU_VALIDATOR","TEMPLATE_INVENTORY");
        case "M-37"->List.of("HTTP","TEMPLATE_INVENTORY");
        case "M-48a"->List.of("HTTP","RENDERED_DOM","SCHEMA_VALIDATOR","TEMPLATE_INVENTORY");
        default->throw bad();
    };}
    Frozen freeze(Input input,JsonNode staticPolicies){return freeze(input,staticPolicies,false);}
    Frozen freezeShared(Input input,JsonNode staticPolicies){return freeze(input,staticPolicies,true);}
    private Frozen freeze(Input input,JsonNode staticPolicies,boolean shared){
        if(staticPolicies==null||!staticPolicies.isArray()||staticPolicies.size()>6||!shared&&input.policies().isEmpty()&&staticPolicies.isEmpty())throw bad();
        var base=new LiveV2PolicyCompiler().freezeShared(input);
        var policies=new TreeMap<String,ObjectNode>();
        var byUrl=new TreeMap<String,Map<String,JsonNode>>();
        for(var raw:staticPolicies){
            exact(raw,"ruleId","targets");String id=text(raw,"ruleId");
            if(!STATIC.contains(id)||!input.selectedRuleIds().contains(id)||policies.containsKey(id))throw bad();
            var targets=raw.get("targets");if(!targets.isArray()||targets.isEmpty()||targets.size()>8)throw bad();
            var entries=new TreeMap<String,JsonNode>();
            for(var t:targets){
                switch(id){
                    case "X-01"->exact(t,"url","minHstsSeconds","requireIncludeSubdomains");
                    case "M-15"->exact(t,"url","maxCommentBytes","maxCommentBasisPoints");
                    case "M-37"->exact(t,"url","prohibitKeywordLists");
                    case "M-48a"->exact(t,"url","expectedTypes");
                    default->exact(t,"url");
                }
                String url=text(t,"url");
                if(!input.approvedUrls().contains(url)||entries.containsKey(url))throw bad();
                ObjectNode normalized=json.createObjectNode().put("url",url);
                switch(id){
                    case "X-01"->{if(!URI.create(url).getScheme().equals("https"))throw bad();normalized.put("minHstsSeconds",number(t,"minHstsSeconds",1,315360000));normalized.put("requireIncludeSubdomains",bool(t,"requireIncludeSubdomains"));}
                    case "M-15"->{normalized.put("maxCommentBytes",number(t,"maxCommentBytes",0,1048576));normalized.put("maxCommentBasisPoints",number(t,"maxCommentBasisPoints",0,10000));}
                    case "M-37"->{if(!bool(t,"prohibitKeywordLists"))throw bad();normalized.put("prohibitKeywordLists",true);}
                    case "M-48a"->{var types=t.get("expectedTypes");if(!types.isArray()||types.isEmpty()||types.size()>2)throw bad();var set=new TreeSet<String>();
                        for(var v:types){if(!v.isTextual()||!Set.of("Organization","BreadcrumbList").contains(v.asText())||!set.add(v.asText()))throw bad();}
                        var a=normalized.putArray("expectedTypes");set.forEach(a::add);}
                }
                entries.put(url,normalized);
                byUrl.computeIfAbsent(url,k->new TreeMap<>()).put(id,normalized);
            }
            var p=json.createObjectNode().put("ruleId",id);var a=p.putArray("targets");entries.values().forEach(a::add);policies.put(id,p);
        }
        var rows=json.createArrayNode();
        for(var row:base.rules()){
            String id=row.ruleId();
            if(!STATIC.contains(id)){rows.add(json.valueToTree(row));continue;}
            var r=json.createObjectNode().put("ruleId",id);
            var urls=r.putArray("targetUrls");var p=policies.get(id);
            if(p!=null)p.get("targets").forEach(t->urls.add(t.get("url").asText()));
            r.put("evaluatorRevision",StaticHtmlEvidence.REVISION);
            r.set("requiredSources",json.valueToTree(sources(id)));r.set("policy",p==null?NullNode.getInstance():p);rows.add(r);
        }
        var roots=new TreeMap<String,RootRow>();
        for(var r:base.acquisitionRoots())roots.put(r.rootUrl(),r);
        for(String url:byUrl.keySet())roots.putIfAbsent(url,new RootRow(0,url,List.of(url),0));
        if((!shared&&roots.isEmpty())||roots.size()>8)throw bad();
        var normalizedRoots=new ArrayList<RootRow>();int i=0;
        for(var r:roots.values())normalizedRoots.add(new RootRow(++i,r.rootUrl(),r.allowedUrls(),r.maxRedirects()));
        return new Frozen(base,rows,List.copyOf(normalizedRoots),Collections.unmodifiableMap(byUrl));
    }
    Frozen restore(Input input,JsonNode rows,List<RootRow> roots){
        var staticPolicies=json.createArrayNode();for(var r:rows)if(STATIC.contains(r.path("ruleId").asText())&&!r.path("policy").isNull())staticPolicies.add(r.get("policy"));
        var frozen=freeze(input,staticPolicies);if(!frozen.rules().equals(rows)||!frozen.roots().equals(roots))throw bad();return frozen;
    }
    static ApprovedTargets guardFor(Frozen f,UUID run,String previewSha,int ordinal,int body,int ms){
        if(ordinal<1||ordinal>f.roots().size()||body<1||body>4194304||ms<1||ms>120000)throw bad();
        var root=f.roots().get(ordinal-1);var input=f.base().input();
        var id=new ApprovedTargets.PlanIdentity(input.workspaceId().toString(),input.projectId().toString(),run.toString(),previewSha);
        var urls=root.allowedUrls().stream().map(URI::create).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ApprovedTargets(id,urls,new ApprovedTargets.Limits(4,root.maxRedirects(),16,Math.min(1048576,body),32768,128,10000,3000,3000,Math.min(30000,ms)));
    }
    static Policy extractionPolicy(Map<String,JsonNode> policies){
        var h=policies.get("X-01");var c=policies.get("M-15");var j=policies.get("M-48a");var types=new TreeSet<SchemaType>();
        if(j!=null)j.get("expectedTypes").forEach(x->types.add(SchemaType.valueOf(x.asText())));
        return new Policy(h==null?null:h.get("minHstsSeconds").longValue(),h==null?null:h.get("requireIncludeSubdomains").booleanValue(),
            c==null?null:c.get("maxCommentBytes").intValue(),c==null?null:c.get("maxCommentBasisPoints").intValue(),policies.containsKey("M-37")?true:null,types);
    }
    static Result filtered(Result r,Set<String> selected){
        var m=new TreeMap<String,Finding>();for(String id:selected)m.put(id,Objects.requireNonNull(r.findings().get(id)));
        return new Result(r.revision(),r.bodyState(),r.bodySha256(),r.hsts(),r.sizeIcons(),r.comments(),r.encoding(),r.keywords(),r.jsonLd(),m,false);
    }
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::hasNonNull))throw bad();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.asText().isEmpty()||v.asText().length()>4096)throw bad();return v.asText();}
    private static int number(JsonNode n,String k,int min,int max){var v=n.get(k);if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw bad();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(!v.isBoolean())throw bad();return v.booleanValue();}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("Invalid frozen static policy");}
}
