package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import ru.adops.domain.audit.*;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.scope.ScopeValidator;
import ru.adops.domain.http.transport.ApprovedTargets;
import java.net.URI;
import java.util.*;

/** Additive v4 exact content policy compiler, no acquisition or authorization. */
final class LiveV4Policy {
    static final String REVISION="live-http-audit-v4";
    static final Set<String> CONTENT=Set.of("M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02");
    static final List<String> SUPPORTED=java.util.stream.Stream.concat(CONTENT.stream(),LiveV3Policy.SUPPORTED.stream()).sorted().toList();
    record Frozen(LiveV3Policy.Frozen base,ArrayNode rules,List<RootRow> roots,Map<String,Map<String,JsonNode>> byUrl){}
    private final ObjectMapper json;
    LiveV4Policy(ObjectMapper json){this.json=json;}
    static List<String> sources(String id){return switch(id){
        case "M-30"->List.of("HTTP","LINK_INVENTORY","SITEMAP_XML");
        case "M-36","M-44"->List.of("EDITOR_REVIEW","HTTP","RENDERED_DOM");
        case "M-48b"->List.of("HTTP","RICH_RESULTS","SCHEMA_VALIDATOR","TEMPLATE_INVENTORY","VISIBLE_CONTENT");
        case "M-54","M-55"->List.of("CONTACT_REGISTRY","HTTP","RENDERED_DOM");
        case "M-72"->List.of("COMPANY_REGISTRY","HTTP","RENDERED_DOM","VISIBLE_CONTENT");
        case "M-73"->List.of("HTTP","LLMS_SEMANTIC_REVIEW");
        case "X-02"->List.of("HTTP","RENDERED_DOM","RESOURCE_HAR");
        default->throw bad();
    };}
    private static String property(String type){return switch(type){
        case "Article"->"HEADLINE";case "Event"->"START_DATE";case "Product"->"OFFER_PRICE";case "FAQPage"->"MAIN_ENTITY";case "Review"->"ITEM_REVIEWED";default->throw bad();
    };}
    Frozen freeze(Input input,JsonNode staticPolicies,JsonNode contentPolicies){return freeze(input,staticPolicies,contentPolicies,false);}
    Frozen freezeShared(Input input,JsonNode staticPolicies,JsonNode contentPolicies){return freeze(input,staticPolicies,contentPolicies,true);}
    private Frozen freeze(Input input,JsonNode staticPolicies,JsonNode contentPolicies,boolean shared){
        if(contentPolicies==null||!contentPolicies.isArray()||contentPolicies.size()>9||staticPolicies==null||!staticPolicies.isArray()||
            !shared&&input.policies().isEmpty()&&staticPolicies.isEmpty()&&contentPolicies.isEmpty())throw bad();
        var base=new LiveV3Policy(json).freezeShared(input,staticPolicies);
        var policies=new TreeMap<String,ObjectNode>();var byUrl=new TreeMap<String,Map<String,JsonNode>>();
        for(var raw:contentPolicies){
            exact(raw,"ruleId","targets");String id=text(raw,"ruleId");
            if(!CONTENT.contains(id)||!input.selectedRuleIds().contains(id)||policies.containsKey(id))throw bad();
            var targets=raw.get("targets");if(!targets.isArray()||targets.isEmpty()||targets.size()>8)throw bad();
            var entries=new TreeMap<String,JsonNode>();
            for(var t:targets){
                switch(id){
                    case "M-30"->exact(t,"url","expectedRawInternalHrefHashes");
                    case "M-48b"->exact(t,"url","expectedType","requiredProperties");
                    case "M-54","M-55"->exact(t,"url","approvedCanonicalHashes");
                    case "M-72"->exact(t,"url","type","idSha256","expectedHashes");
                    case "M-73"->exact(t,"url","llmsRequired");
                    case "X-02"->exact(t,"url","allowedOrigins");
                    default->exact(t,"url");
                }
                String url=text(t,"url");if(!input.approvedUrls().contains(url)||entries.containsKey(url))throw bad();
                // Reject unsupported parser syntax before consent, never silently normalize a target.
                new StaticContentEvidence.Response(url,URI.create(url).getScheme().equals("https"),false,200,true,true,List.of(),new byte[0]);
                ObjectNode normalized=json.createObjectNode().put("url",url);
                switch(id){
                    case "M-30"->normalized.set("expectedRawInternalHrefHashes",hashes(t.get("expectedRawInternalHrefHashes")));
                    case "M-48b"->{String type=text(t,"expectedType");var props=t.get("requiredProperties");if(!props.isArray()||props.size()!=1||!props.get(0).isTextual()||!property(type).equals(props.get(0).asText()))throw bad();normalized.put("expectedType",type);normalized.putArray("requiredProperties").add(property(type));}
                    case "M-54","M-55"->normalized.set("approvedCanonicalHashes",hashes(t.get("approvedCanonicalHashes")));
                    case "M-72"->{String type=text(t,"type");if(!Set.of("Organization","LocalBusiness","Service").contains(type))throw bad();normalized.put("type",type);normalized.put("idSha256",sha(text(t,"idSha256")));
                        var expected=t.get("expectedHashes");if(!expected.isObject()||expected.isEmpty()||expected.size()>4)throw bad();
                        var sorted=new TreeMap<String,String>();expected.fields().forEachRemaining(e->{if(!Set.of("NAME","URL","TELEPHONE","EMAIL").contains(e.getKey())||!e.getValue().isTextual())throw bad();sorted.put(e.getKey(),sha(e.getValue().asText()));});
                        var mapped=normalized.putObject("expectedHashes");sorted.forEach(mapped::put);}
                    case "M-73"->{if(!"/llms.txt".equals(URI.create(url).getRawPath()))throw bad();normalized.put("llmsRequired",bool(t,"llmsRequired"));}
                    case "X-02"->{var origins=t.get("allowedOrigins");if(!origins.isArray()||origins.size()>100)throw bad();var set=new TreeSet<String>();
                        for(var v:origins){if(!v.isTextual())throw bad();String value=v.asText();URI uri=URI.create(value);if(!"/".equals(uri.getRawPath())||!value.equals(ScopeValidator.canonicalUrl(value,uri.getHost()))||!set.add(value))throw bad();}
                        new StaticContentEvidence.ResourcePolicy(set);var a=normalized.putArray("allowedOrigins");set.forEach(a::add);}
                }
                entries.put(url,normalized);byUrl.computeIfAbsent(url,k->new TreeMap<>()).put(id,normalized);
            }
            var p=json.createObjectNode().put("ruleId",id);var a=p.putArray("targets");entries.values().forEach(a::add);policies.put(id,p);
        }
        var rows=json.createArrayNode();
        for(var row:base.rules()){
            String id=row.path("ruleId").asText();if(!CONTENT.contains(id)){rows.add(row);continue;}
            var r=json.createObjectNode().put("ruleId",id);var urls=r.putArray("targetUrls");var p=policies.get(id);
            if(p!=null)p.get("targets").forEach(t->urls.add(t.get("url").asText()));
            r.put("evaluatorRevision","static-content-evidence-v1");r.set("requiredSources",json.valueToTree(sources(id)));r.set("policy",p==null?NullNode.getInstance():p);rows.add(r);
        }
        var roots=new TreeMap<String,RootRow>();for(var r:base.roots())roots.put(r.rootUrl(),r);
        for(String url:byUrl.keySet())roots.putIfAbsent(url,new RootRow(0,url,List.of(url),0));if((!shared&&roots.isEmpty())||roots.size()>8)throw bad();
        var normalized=new ArrayList<RootRow>();int i=0;for(var r:roots.values())normalized.add(new RootRow(++i,r.rootUrl(),r.allowedUrls(),r.maxRedirects()));
        return new Frozen(base,rows,List.copyOf(normalized),Collections.unmodifiableMap(byUrl));
    }
    Frozen restore(Input input,JsonNode rows,List<RootRow> roots){
        var staticPolicies=json.createArrayNode();var contentPolicies=json.createArrayNode();
        for(var r:rows)if(!r.path("policy").isNull()){
            String id=r.path("ruleId").asText();if(LiveV3Policy.STATIC.contains(id))staticPolicies.add(r.get("policy"));else if(CONTENT.contains(id))contentPolicies.add(r.get("policy"));
        }
        var f=freeze(input,staticPolicies,contentPolicies);if(!f.rules().equals(rows)||!f.roots().equals(roots))throw bad();return f;
    }
    static ApprovedTargets guardFor(Frozen f,UUID run,String previewSha,int ordinal,int body,int ms){
        if(ordinal<1||ordinal>f.roots().size()||body<1||body>4194304||ms<1||ms>120000)throw bad();
        var root=f.roots().get(ordinal-1);var input=f.base().base().input();
        var id=new ApprovedTargets.PlanIdentity(input.workspaceId().toString(),input.projectId().toString(),run.toString(),previewSha);
        var urls=root.allowedUrls().stream().map(URI::create).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ApprovedTargets(id,urls,new ApprovedTargets.Limits(4,root.maxRedirects(),16,Math.min(1048576,body),32768,128,10000,3000,3000,Math.min(30000,ms)));
    }
    static StaticContentEvidence.Policy extractionPolicy(Map<String,JsonNode> policies){
        var link=policies.get("M-30");var schema=policies.get("M-48b");var phone=policies.get("M-54");var mail=policies.get("M-55");
        var company=policies.get("M-72");var llms=policies.get("M-73");var resource=policies.get("X-02");
        StaticContentEvidence.SchemaTemplate schemaPolicy=null;
        if(schema!=null){var props=new HashSet<StaticContentEvidence.Property>();schema.get("requiredProperties").forEach(v->props.add(StaticContentEvidence.Property.valueOf(v.asText())));
            schemaPolicy=new StaticContentEvidence.SchemaTemplate(StaticContentEvidence.SchemaType.valueOf(schema.get("expectedType").asText()),props);}
        StaticContentEvidence.CompanyPolicy companyPolicy=null;
        if(company!=null){var expected=new EnumMap<StaticContentEvidence.CompanyField,String>(StaticContentEvidence.CompanyField.class);
            company.get("expectedHashes").fields().forEachRemaining(e->expected.put(StaticContentEvidence.CompanyField.valueOf(e.getKey()),e.getValue().asText()));
            companyPolicy=new StaticContentEvidence.CompanyPolicy(StaticContentEvidence.SchemaType.valueOf(company.get("type").asText()),company.get("idSha256").asText(),expected);}
        return new StaticContentEvidence.Policy(link==null?null:strings(link.get("expectedRawInternalHrefHashes")),policies.containsKey("M-36"),policies.containsKey("M-44"),schemaPolicy,
            phone==null?null:new StaticContentEvidence.ContactPolicy(strings(phone.get("approvedCanonicalHashes"))),mail==null?null:new StaticContentEvidence.ContactPolicy(strings(mail.get("approvedCanonicalHashes"))),
            companyPolicy,llms==null?null:llms.get("llmsRequired").booleanValue(),resource==null?null:new StaticContentEvidence.ResourcePolicy(strings(resource.get("allowedOrigins"))));
    }
    static StaticContentEvidence.Result filtered(StaticContentEvidence.Result r,Set<String> selected){
        var f=new TreeMap<String,StaticContentEvidence.Finding>();for(String id:selected)f.put(id,Objects.requireNonNull(r.findings().get(id)));
        return new StaticContentEvidence.Result(r.revision(),r.bodyState(),r.bodySha256(),r.links(),r.headings(),r.emphasis(),r.schema(),r.telephone(),r.mailto(),r.company(),r.llms(),r.resources(),f,false);
    }
    private static Set<String> strings(JsonNode n){var set=new TreeSet<String>();n.forEach(v->set.add(v.asText()));return set;}
    private ArrayNode hashes(JsonNode n){if(n==null||!n.isArray()||n.isEmpty()||n.size()>100)throw bad();var set=new TreeSet<String>();for(var v:n){if(!v.isTextual()||!set.add(sha(v.asText())))throw bad();}var a=json.createArrayNode();set.forEach(a::add);return a;}
    private static String sha(String s){if(!s.matches("[0-9a-f]{64}"))throw bad();return s;}
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::hasNonNull))throw bad();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.asText().isEmpty()||v.asText().length()>4096)throw bad();return v.asText();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(!v.isBoolean())throw bad();return v.booleanValue();}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("Invalid frozen content policy");}
}
