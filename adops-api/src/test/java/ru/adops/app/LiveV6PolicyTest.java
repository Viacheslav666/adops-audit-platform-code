package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveV6PolicyTest {
    private static final String HOME="https://example.com/",ROOT=HOME+"robots.txt",PAGE=HOME+"catalog",OTHER=HOME+"other",ALIAS=HOME+"index.php";
    private static final String OTHER_HOST="https://example.org/",OTHER_ROOT=OTHER_HOST+"robots.txt",OTHER_PAGE=OTHER_HOST+"catalog";
    private static final Instant CREATED=Instant.parse("2026-12-24T05:30:00Z");
    private final ObjectMapper json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private final LiveV6Policy compiler=new LiveV6Policy(json);private final LiveV5Policy v5=new LiveV5Policy(json);
    private ArrayNode empty(){return json.createArrayNode();}
    private Input input(Set<String> selected,List<PolicyInput> prior){
        return new Input(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),UUID.randomUUID(),CatalogSnapshot.BASELINE,
            Set.of(HOME,ROOT,PAGE,OTHER,ALIAS,OTHER_ROOT,OTHER_PAGE),selected,prior);
    }
    private PolicyInput robots(){return new PolicyInput("M-26",null,null,null,null,null,null,
        List.of(new RobotsPath(ROOT,PAGE,"googlebot",true,true)),null,null);}
    private ObjectNode owner(){
        var n=json.createObjectNode().put("ownerDecisionVersion","policy-2026-12").put("ownerDeclaredAt","2026-12-23T09:00:00Z").put("confirmOwnerPolicy",true);
        n.putArray("cells");n.putArray("separationPairs");return n;
    }
    private void cell(ObjectNode n,String root,String target,String role,String agent,String expected){
        ((ArrayNode)n.get("cells")).addObject().put("robotsUrl",root).put("targetUrl",target).put("purpose",role).put("agent",agent).put("expectedDecision",expected);
    }
    private void pair(ObjectNode n,String root,String target,String search,String train){
        ((ArrayNode)n.get("separationPairs")).addObject().put("robotsUrl",root).put("targetUrl",target).put("searchAgent",search).put("trainingAgent",train);
    }
    private ObjectNode paired(){
        var n=owner();cell(n,ROOT,PAGE,"TRAINING","GPTBot","DISALLOW");cell(n,ROOT,PAGE,"SEARCH","OAI-SearchBot","ALLOW");
        pair(n,ROOT,PAGE,"OAI-SearchBot","GPTBot");return n;
    }
    private static JsonNode row(JsonNode rows,String id){for(JsonNode r:rows)if(id.equals(r.path("ruleId").asText()))return r;throw new AssertionError(id);}
    private LiveV6Policy.Frozen freeze(Input i,ObjectNode n){return compiler.freeze(i,empty(),empty(),empty(),n,CREATED);}

    @Test void exactV5BaseAndCanonicalFifthPolicyNoAcquisitionExpansion(){
        var i=input(Set.of("M-26","M-04","M-61","M-62","F-01"),List.of(robots(),
            new PolicyInput("M-04",null,null,List.of(new Pair(ALIAS,HOME)),null,null,null,null,null,null)));
        var legacy=v5.freeze(i,empty(),empty(),empty());var f=freeze(i,paired());
        assertEquals(legacy.rules(),f.base().rules());assertEquals(legacy.roots(),f.roots());
        for(String id:List.of("M-26","M-04"))assertEquals(row(legacy.rules(),id),row(f.rules(),id));
        assertTrue(f.roots().stream().noneMatch(r->r.rootUrl().equals(PAGE)||r.allowedUrls().contains(PAGE)));
        int position=f.roots().stream().filter(r->r.rootUrl().equals(ROOT)).findFirst().orElseThrow().ordinal();
        UUID run=UUID.randomUUID();assertEquals(LiveV5Policy.guardFor(legacy,run,"a".repeat(64),position,1000,1000).targets(),
            LiveV6Policy.guardFor(f,run,"a".repeat(64),position,1000,1000).targets());
        assertEquals(Set.of(URI.create(ROOT)),LiveV6Policy.guardFor(f,run,"a".repeat(64),position,1000,1000).targets());
        for(String id:LiveV6Policy.NEW){var r=row(f.rules(),id);assertEquals(ROOT,r.path("targetUrls").get(0).asText());assertEquals(LiveV6Policy.EVIDENCE_REVISION,r.path("evaluatorRevision").asText());}
        var search=row(f.rules(),"M-61").path("policy");var train=row(f.rules(),"M-62").path("policy");var contrast=row(f.rules(),"F-01").path("policy");
        assertEquals("oai-searchbot",search.path("cells").get(0).path("agent").asText());
        assertEquals("gptbot",train.path("cells").get(0).path("agent").asText());
        assertTrue(search.path("separationPairs").isEmpty());assertTrue(train.path("separationPairs").isEmpty());assertEquals(1,contrast.path("separationPairs").size());
        assertEquals("SEARCH",contrast.path("cells").get(0).path("purpose").asText());assertEquals("TRAINING",contrast.path("cells").get(1).path("purpose").asText());
        var root=f.byUrl().get(ROOT);assertEquals(Set.of(Rule.M_61,Rule.M_62,Rule.F_01),root.selected());assertEquals(2,root.cells().size());assertEquals(1,root.pairs().size());
        var saved=compiler.restore(i,f.rules(),f.roots(),CREATED);assertEquals(f.rules(),saved.rules());assertEquals(f.byUrl(),saved.byUrl());assertEquals(legacy.rules(),saved.base().rules());
        assertEquals(38,LiveV6Policy.SUPPORTED.size());assertEquals(List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","CDN_WAF_POLICY","HTTP","SERVER_ACCESS","TRAINING_COMPLIANCE","USER_REQUEST_AGENT_POLICY","VERIFIED_TRAFFIC"),LiveV6Policy.sources("F-01"));
    }
    @Test void explicitM71RootAndF01PairOnlyNoSeparateDirectProjections()throws Exception{
        var i=input(Set.of("M-71","F-01"),List.of());
        var structures=json.readTree("[{\"ruleId\":\"M-71\",\"targets\":[{\"url\":\""+ROOT+"\",\"expectedSignals\":{\"googlebot\":{\"search\":\"YES\"}}}]}]");
        var f=compiler.freeze(i,empty(),empty(),structures,paired(),CREATED);
        assertEquals(Set.of(Rule.F_01),f.byUrl().get(ROOT).selected());assertEquals(2,f.byUrl().get(ROOT).cells().size());
        assertEquals(1,f.roots().size());assertEquals(ROOT,f.roots().getFirst().rootUrl());assertEquals(f.rules(),compiler.restore(i,f.rules(),f.roots(),CREATED).rules());
        var single=owner();cell(single,ROOT,PAGE,"SEARCH","bot","ALLOW");
        var missing=freeze(input(Set.of("M-26","M-61","F-01"),List.of(robots())),single);
        assertTrue(row(missing.rules(),"F-01").path("policy").isNull());assertTrue(row(missing.rules(),"F-01").path("targetUrls").isEmpty());
    }
    @Test void strictOwnerAndExactCellPairValidation()throws Exception{
        var i=input(Set.of("M-26","M-61","M-62","F-01"),List.of(robots()));
        var dup=paired();cell(dup,ROOT,PAGE,"SEARCH","gPtBoT","ALLOW");
        var equal=paired();((ObjectNode)equal.path("cells").get(0)).put("expectedDecision","ALLOW");
        var foreign=paired();((ObjectNode)foreign.path("cells").get(0)).put("targetUrl",OTHER_PAGE);
        var absent=paired();((ObjectNode)absent.path("cells").get(0)).put("targetUrl",HOME+"not-approved");
        var rootNotAcquired=owner();cell(rootNotAcquired,OTHER_ROOT,OTHER_PAGE,"SEARCH","bot","ALLOW");
        var badVersion=paired().put("ownerDecisionVersion","version with whitespace");
        var badTime=paired().put("ownerDeclaredAt","2026-12-23T09:00:00+00:00");
        var redundantTime=paired().put("ownerDeclaredAt","2026-12-23T09:00:00.000Z");
        var laterTime=paired().put("ownerDeclaredAt","2026-12-25T09:00:00Z");
        var tooPrecise=paired().put("ownerDeclaredAt","2026-12-23T09:00:00.000000001Z");
        var noConsent=paired().put("confirmOwnerPolicy",false);var extra=paired().put("rawText","not allowed");
        var wildcard=owner();cell(wildcard,ROOT,PAGE,"SEARCH","*","ALLOW");
        var unknown=owner();cell(unknown,ROOT,PAGE,"USER_REQUEST","bot","ALLOW");
        var duplicatePair=paired();pair(duplicatePair,ROOT,PAGE,"oai-searchbot","gptbot");
        var tooMany=owner();for(int k=0;k<33;k++)cell(tooMany,ROOT,PAGE,"SEARCH","bot"+k,"ALLOW");
        for(var bad:List.of(dup,equal,foreign,absent,rootNotAcquired,badVersion,badTime,redundantTime,laterTime,tooPrecise,noConsent,extra,wildcard,unknown,duplicatePair,tooMany))
            assertThrows(IllegalArgumentException.class,()->freeze(i,bad),bad.toString());
        assertThrows(IllegalArgumentException.class,()->freeze(input(Set.of("M-26","M-61","M-62"),List.of(robots())),paired()));
        assertThrows(IllegalArgumentException.class,()->freeze(input(Set.of("M-26","F-01"),List.of(robots())),owner()));
        var notPaired=paired();cell(notPaired,ROOT,OTHER,"SEARCH","unreferenced","ALLOW");
        assertThrows(IllegalArgumentException.class,()->freeze(input(Set.of("M-26","F-01"),List.of(robots())),notPaired));
        // Even if robots.txt was acquired for another base rule, that alone is not the M26/M71 authority.
        var unrelated=input(Set.of("M-43","M-61","M-62","F-01"),List.of());
        var unrelatedStructures=json.readTree("[{\"ruleId\":\"M-43\",\"targets\":[{\"url\":\""+ROOT+"\"}]}]");
        assertEquals(ROOT,v5.freeze(unrelated,empty(),empty(),unrelatedStructures).roots().getFirst().rootUrl());
        assertThrows(IllegalArgumentException.class,()->compiler.freeze(unrelated,empty(),empty(),unrelatedStructures,paired(),CREATED));
    }
    @Test void restoreRejectsTamperedPolicyAndAnyAcquisitionDifference(){
        var i=input(Set.of("M-26","M-61","M-62","F-01"),List.of(robots()));var f=freeze(i,paired());
        var changed=f.rules().deepCopy();((ObjectNode)row(changed,"F-01").path("policy")).put("ownerDecisionVersion","different");
        assertThrows(IllegalArgumentException.class,()->compiler.restore(i,changed,f.roots(),CREATED));
        var projected=f.rules().deepCopy();((ObjectNode)row(projected,"M-61").path("policy").path("cells").get(0)).put("expectedDecision","DISALLOW");
        assertThrows(IllegalArgumentException.class,()->compiler.restore(i,projected,f.roots(),CREATED));
        var removePair=f.rules().deepCopy();((ObjectNode)row(removePair,"F-01").path("policy")).set("separationPairs",empty());
        assertThrows(IllegalArgumentException.class,()->compiler.restore(i,removePair,f.roots(),CREATED));
        var extraRoot=new ArrayList<>(f.roots());extraRoot.add(new RootRow(2,PAGE,List.of(PAGE),0));
        assertThrows(IllegalArgumentException.class,()->compiler.restore(i,f.rules(),extraRoot,CREATED));
        var wider=List.of(new RootRow(1,ROOT,List.of(ROOT,PAGE),3));
        assertThrows(IllegalArgumentException.class,()->compiler.restore(i,f.rules(),wider,CREATED));
    }
}
