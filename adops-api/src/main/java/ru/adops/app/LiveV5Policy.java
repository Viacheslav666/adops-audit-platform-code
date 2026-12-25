package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import ru.adops.domain.audit.*;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.http.transport.ApprovedTargets;
import java.net.URI;
import java.util.*;

/** Additive V5 structure policy compiler. Only explicit approved first-hop roots; no discovery or authorization. */
final class LiveV5Policy {
    static final String REVISION="live-http-audit-v5";
    static final Set<String> STRUCTURE=Set.of("M-22","M-29","M-32","M-39","M-40","M-42","M-43","M-45","M-49","M-67","M-71");
    static final List<String> SUPPORTED=java.util.stream.Stream.concat(STRUCTURE.stream(),LiveV4Policy.SUPPORTED.stream()).sorted().toList();
    record Frozen(LiveV4Policy.Frozen base,ArrayNode rules,List<RootRow> roots,Map<String,Map<String,JsonNode>> byUrl){}
    private final ObjectMapper json;
    LiveV5Policy(ObjectMapper json){this.json=json;}
    static List<String> sources(String id){return switch(id){
        case "M-22"->List.of("ANCHOR_VALIDATION","HTTP","LINK_INVENTORY","RENDERED_DOM","TARGET_HTTP");
        case "M-29"->List.of("EDITOR_REVIEW","HTTP","NAVIGATION_PATH","SECTION_INVENTORY","TARGET_HTTP");
        case "M-32"->List.of("EDITOR_REVIEW","HTTP","LANGUAGE_CONTEXT","TEMPLATE_INVENTORY");
        case "M-39"->List.of("ACCESSIBLE_NAME","EDITOR_REVIEW","HTTP","RENDERED_DOM","TARGET_CONTENT");
        case "M-40"->List.of("HTTP","RENDERED_NAVIGATION","SCHEMA_VALIDATOR","TARGET_HTTP","TEMPLATE_INVENTORY");
        case "M-42"->List.of("EDITOR_REVIEW","HTTP","IMAGE_APPLICABILITY","LANGUAGE_CONTEXT","RENDERED_DOM");
        case "M-43"->List.of("COMPUTED_STYLE","EDITOR_REVIEW","HTTP","INTERACTION_STATES","RENDERED_DOM");
        case "M-45"->List.of("EDITOR_REVIEW","HTTP","PLACEMENT_REGISTRY","RENDERED_DOM","TARGET_HTTP");
        case "M-49"->List.of("HTTP","INDEXABILITY","LANGUAGE_CONTENT","RECIPROCAL_ALTERNATES","SITEMAP_XML","TARGET_HTTP");
        case "M-67"->List.of("AGENT_READINESS","BLOCK_APPLICABILITY","CRAWLER_ACCESS","HTTP","RENDERED_DOM");
        case "M-71"->List.of("AGENT_READINESS","CDN_POLICY","ENFORCEMENT_EVIDENCE","HTTP","PATH_POLICY");
        default->throw bad();
    };}
    Frozen freeze(Input input,JsonNode statics,JsonNode contents,JsonNode structures){
        if(statics==null||!statics.isArray()||contents==null||!contents.isArray()||structures==null||!structures.isArray()||structures.size()>11||
            input.policies().isEmpty()&&statics.isEmpty()&&contents.isEmpty()&&structures.isEmpty())throw bad();
        var base=new LiveV4Policy(json).freezeShared(input,statics,contents);
        var policies=new TreeMap<String,ObjectNode>();var byUrl=new TreeMap<String,Map<String,JsonNode>>();
        for(var raw:structures){
            exact(raw,"ruleId","targets");String id=text(raw,"ruleId");
            if(!STRUCTURE.contains(id)||!input.selectedRuleIds().contains(id)||policies.containsKey(id))throw bad();
            var targets=raw.get("targets");if(!targets.isArray()||targets.isEmpty()||targets.size()>8)throw bad();
            var entries=new TreeMap<String,JsonNode>();
            for(var t:targets){
                switch(id){
                    case "M-22"->exact(t,"url","expectedRelativeHrefTargets");
                    case "M-29"->exact(t,"url","expectedSectionUrlHashes");
                    case "M-32"->exact(t,"url","maxPathTokenOccurrences","maxPathChars","excludedTokenHashes");
                    case "M-39"->exact(t,"url","genericAnchorTextHashes");
                    case "M-40"->exact(t,"url","expectedItems");
                    case "M-42"->exact(t,"url","maxTokenOccurrences","maxCommaPhrases","excludedImageSrcHashes");
                    case "M-45"->exact(t,"url","registeredExternalTargets");
                    case "M-49"->exact(t,"url","expectedAlternates");
                    case "M-67"->exact(t,"url","requireIndexableDeclaration","requireSnippetAllowed","minSnippetChars","prohibitDataNosnippet");
                    case "M-71"->exact(t,"url","expectedSignals");
                    default->exact(t,"url");
                }
                String url=text(t,"url");if(!input.approvedUrls().contains(url)||entries.containsKey(url))throw bad();
                if(!StaticStructureEvidence.supportsTarget(url))throw bad();
                ObjectNode normalized=json.createObjectNode().put("url",url);
                switch(id){
                    case "M-22"->normalized.set("expectedRelativeHrefTargets",hashMap(t.get("expectedRelativeHrefTargets"),false));
                    case "M-29"->normalized.set("expectedSectionUrlHashes",hashes(t.get("expectedSectionUrlHashes"),1));
                    case "M-32"->{normalized.put("maxPathTokenOccurrences",number(t,"maxPathTokenOccurrences",1,100));normalized.put("maxPathChars",number(t,"maxPathChars",1,8192));normalized.set("excludedTokenHashes",hashes(t.get("excludedTokenHashes"),0));}
                    case "M-39"->normalized.set("genericAnchorTextHashes",hashes(t.get("genericAnchorTextHashes"),0));
                    case "M-40"->{var items=t.get("expectedItems");if(!items.isArray()||items.isEmpty()||items.size()>20)throw bad();var array=normalized.putArray("expectedItems");int i=0;
                        for(var item:items){exact(item,"position","itemSha256","nameSha256");if(number(item,"position",1,20)!=++i)throw bad();array.addObject().put("position",i).put("itemSha256",sha(text(item,"itemSha256"))).put("nameSha256",sha(text(item,"nameSha256")));}}
                    case "M-42"->{normalized.put("maxTokenOccurrences",number(t,"maxTokenOccurrences",1,100));normalized.put("maxCommaPhrases",number(t,"maxCommaPhrases",1,100));normalized.set("excludedImageSrcHashes",hashes(t.get("excludedImageSrcHashes"),0));}
                    case "M-45"->{var m=t.get("registeredExternalTargets");if(!m.isObject()||m.isEmpty()||m.size()>100)throw bad();var sorted=new TreeMap<String,Set<String>>();
                        m.fields().forEachRemaining(e->{String k=sha(e.getKey());var v=e.getValue();if(!v.isArray()||v.isEmpty()||v.size()>3)throw bad();var tokens=new TreeSet<String>();for(var token:v)if(!token.isTextual()||!Set.of("sponsored","nofollow","ugc").contains(token.asText())||!tokens.add(token.asText()))throw bad();sorted.put(k,tokens);});
                        var mapped=normalized.putObject("registeredExternalTargets");sorted.forEach((k,v)->mapped.set(k,json.valueToTree(v)));}
                    case "M-49"->normalized.set("expectedAlternates",hashMap(t.get("expectedAlternates"),true));
                    case "M-67"->{normalized.put("requireIndexableDeclaration",bool(t,"requireIndexableDeclaration"));normalized.put("requireSnippetAllowed",bool(t,"requireSnippetAllowed"));normalized.put("minSnippetChars",number(t,"minSnippetChars",0,1000000));normalized.put("prohibitDataNosnippet",bool(t,"prohibitDataNosnippet"));}
                    case "M-71"->{if(!"/robots.txt".equals(URI.create(url).getRawPath()))throw bad();var m=t.get("expectedSignals");if(!m.isObject()||m.isEmpty()||m.size()>20)throw bad();
                        var sorted=new TreeMap<String,Map<String,String>>();m.fields().forEachRemaining(e->{String ua=e.getKey();if(!ua.matches("(?:\\*|[a-z][a-z0-9_-]{0,127})"))throw bad();var v=e.getValue();if(!v.isObject()||v.isEmpty()||v.size()>3)throw bad();var categories=new TreeMap<String,String>();
                            v.fields().forEachRemaining(f->{if(!Set.of("search","ai-input","ai-train").contains(f.getKey())||!f.getValue().isTextual()||!Set.of("YES","NO").contains(f.getValue().asText()))throw bad();categories.put(f.getKey(),f.getValue().asText());});sorted.put(ua,categories);});
                        var mapped=normalized.putObject("expectedSignals");sorted.forEach((k,v)->mapped.set(k,json.valueToTree(v)));}
                }
                entries.put(url,normalized);byUrl.computeIfAbsent(url,k->new TreeMap<>()).put(id,normalized);
            }
            var p=json.createObjectNode().put("ruleId",id);var a=p.putArray("targets");entries.values().forEach(a::add);policies.put(id,p);
        }
        // Instantiate the exact pure per-root policy now, before preview/consent. No acquisition.
        byUrl.values().forEach(LiveV5Policy::extractionPolicy);
        var rows=json.createArrayNode();
        for(var row:base.rules()){
            String id=row.path("ruleId").asText();if(!STRUCTURE.contains(id)){rows.add(row);continue;}
            var r=json.createObjectNode().put("ruleId",id);var urls=r.putArray("targetUrls");var p=policies.get(id);
            if(p!=null)p.get("targets").forEach(t->urls.add(t.get("url").asText()));
            r.put("evaluatorRevision","static-structure-evidence-v1");r.set("requiredSources",json.valueToTree(sources(id)));r.set("policy",p==null?NullNode.getInstance():p);rows.add(r);
        }
        var roots=new TreeMap<String,RootRow>();for(var r:base.roots())roots.put(r.rootUrl(),r);
        for(String url:byUrl.keySet())roots.putIfAbsent(url,new RootRow(0,url,List.of(url),0));if(roots.isEmpty()||roots.size()>8)throw bad();
        var normalized=new ArrayList<RootRow>();int i=0;for(var r:roots.values())normalized.add(new RootRow(++i,r.rootUrl(),r.allowedUrls(),r.maxRedirects()));
        return new Frozen(base,rows,List.copyOf(normalized),Collections.unmodifiableMap(byUrl));
    }
    Frozen restore(Input input,JsonNode rows,List<RootRow> roots){
        var statics=json.createArrayNode();var contents=json.createArrayNode();var structures=json.createArrayNode();
        for(var r:rows)if(!r.path("policy").isNull()){
            String id=r.path("ruleId").asText();if(LiveV3Policy.STATIC.contains(id))statics.add(r.get("policy"));else if(LiveV4Policy.CONTENT.contains(id))contents.add(r.get("policy"));else if(STRUCTURE.contains(id))structures.add(r.get("policy"));
        }
        var f=freeze(input,statics,contents,structures);if(!f.rules().equals(rows)||!f.roots().equals(roots))throw bad();return f;
    }
    static ApprovedTargets guardFor(Frozen f,UUID run,String previewSha,int ordinal,int body,int ms){
        if(ordinal<1||ordinal>f.roots().size()||body<1||body>4194304||ms<1||ms>120000)throw bad();
        var root=f.roots().get(ordinal-1);var input=f.base().base().base().input();
        var id=new ApprovedTargets.PlanIdentity(input.workspaceId().toString(),input.projectId().toString(),run.toString(),previewSha);
        var urls=root.allowedUrls().stream().map(URI::create).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ApprovedTargets(id,urls,new ApprovedTargets.Limits(4,root.maxRedirects(),16,Math.min(1048576,body),32768,128,10000,3000,3000,Math.min(30000,ms)));
    }
    static StaticStructureEvidence.Policy extractionPolicy(Map<String,JsonNode> policies){
        var relative=policies.get("M-22");var sitemap=policies.get("M-29");var path=policies.get("M-32");var anchor=policies.get("M-39");
        var crumb=policies.get("M-40");var image=policies.get("M-42");var external=policies.get("M-45");var alternates=policies.get("M-49");
        var snippet=policies.get("M-67");var robots=policies.get("M-71");
        List<StaticStructureEvidence.BreadcrumbItem> items=null;
        if(crumb!=null){var list=new ArrayList<StaticStructureEvidence.BreadcrumbItem>();crumb.get("expectedItems").forEach(i->list.add(new StaticStructureEvidence.BreadcrumbItem(i.get("position").intValue(),i.get("itemSha256").asText(),i.get("nameSha256").asText())));items=List.copyOf(list);}
        Map<String,Set<StaticStructureEvidence.RelToken>> rel=null;
        if(external!=null){var map=new TreeMap<String,Set<StaticStructureEvidence.RelToken>>();
            external.get("registeredExternalTargets").fields().forEachRemaining(e->{var set=new HashSet<StaticStructureEvidence.RelToken>();e.getValue().forEach(v->set.add(StaticStructureEvidence.RelToken.valueOf(v.asText().toUpperCase(Locale.ROOT))));map.put(e.getKey(),set);});rel=map;}
        Map<String,Map<StaticStructureEvidence.SignalCategory,StaticStructureEvidence.SignalValue>> signals=null;
        if(robots!=null){var map=new TreeMap<String,Map<StaticStructureEvidence.SignalCategory,StaticStructureEvidence.SignalValue>>();
            robots.get("expectedSignals").fields().forEachRemaining(e->{var values=new EnumMap<StaticStructureEvidence.SignalCategory,StaticStructureEvidence.SignalValue>(StaticStructureEvidence.SignalCategory.class);
                e.getValue().fields().forEachRemaining(v->values.put(StaticStructureEvidence.SignalCategory.valueOf(v.getKey().replace('-','_').toUpperCase(Locale.ROOT)),StaticStructureEvidence.SignalValue.valueOf(v.getValue().asText())));map.put(e.getKey(),values);});signals=map;}
        return new StaticStructureEvidence.Policy(relative==null?null:stringMap(relative.get("expectedRelativeHrefTargets")),sitemap==null?null:strings(sitemap.get("expectedSectionUrlHashes")),
            path==null?null:new StaticStructureEvidence.PathPolicy(path.get("maxPathTokenOccurrences").intValue(),path.get("maxPathChars").intValue(),strings(path.get("excludedTokenHashes"))),
            anchor==null?null:strings(anchor.get("genericAnchorTextHashes")),items,
            image==null?null:new StaticStructureEvidence.ImagePolicy(image.get("maxTokenOccurrences").intValue(),image.get("maxCommaPhrases").intValue(),strings(image.get("excludedImageSrcHashes"))),
            policies.containsKey("M-43"),rel,alternates==null?null:stringMap(alternates.get("expectedAlternates")),
            snippet==null?null:new StaticStructureEvidence.SnippetPolicy(snippet.get("requireIndexableDeclaration").booleanValue(),snippet.get("requireSnippetAllowed").booleanValue(),snippet.get("minSnippetChars").intValue(),snippet.get("prohibitDataNosnippet").booleanValue()),signals);
    }
    private static Set<String> strings(JsonNode n){var result=new TreeSet<String>();n.forEach(v->result.add(v.asText()));return result;}
    private static Map<String,String> stringMap(JsonNode n){var result=new TreeMap<String,String>();n.fields().forEachRemaining(e->result.put(e.getKey(),e.getValue().asText()));return result;}
    private ObjectNode hashMap(JsonNode n,boolean language){
        if(n==null||!n.isObject()||n.isEmpty()||n.size()>100)throw bad();var map=new TreeMap<String,String>();
        n.fields().forEachRemaining(e->{String k=e.getKey();if(language){if(!k.matches("(?:[a-z]{2,3}(?:-[A-Z]{2})?|x-default)"))throw bad();}else sha(k);if(!e.getValue().isTextual())throw bad();map.put(k,sha(e.getValue().asText()));});
        var result=json.createObjectNode();map.forEach(result::put);return result;
    }
    private ArrayNode hashes(JsonNode n,int min){if(n==null||!n.isArray()||n.size()<min||n.size()>100)throw bad();var set=new TreeSet<String>();for(var v:n){if(!v.isTextual()||!set.add(sha(v.asText())))throw bad();}var a=json.createArrayNode();set.forEach(a::add);return a;}
    private static String sha(String s){if(!s.matches("[0-9a-f]{64}"))throw bad();return s;}
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::hasNonNull))throw bad();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.asText().isEmpty()||v.asText().length()>4096)throw bad();return v.asText();}
    private static int number(JsonNode n,String k,int min,int max){var v=n.get(k);if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw bad();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(!v.isBoolean())throw bad();return v.booleanValue();}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("Invalid frozen structure policy");}
}
