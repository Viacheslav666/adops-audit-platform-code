package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class StoredImportWitnessContractTest {
    private final ObjectMapper json=new ObjectMapper();
    private final UUID ws=UUID.randomUUID(),project=UUID.randomUUID(),cfg=UUID.randomUUID(),source=UUID.randomUUID();
    private static String h(int n){return String.format(Locale.ROOT,"%064x",n);}
    private ObjectNode request(){
        var n=json.createObjectNode().put("configVersionId",cfg.toString()).put("catalogVersionId","2026-12-23-v1").put("maxAgeDays",30);
        n.putArray("ruleIds").add("N-17").add("F-07");n.putArray("importantUrlSha256");n.putArray("sourceImports").addObject().put("source","CANONRY_GRAPH").put("importId",source.toString());
        var policies=n.putArray("graphPolicies");policies.addObject().put("ruleId","N-17").putArray("ownTargetUrlSha256").add(h(2)).add(h(1));
        policies.addObject().put("ruleId","F-07").putArray("pairs").addObject().put("hubUrlSha256",h(1)).put("childUrlSha256",h(2));return n;
    }
    @Test void strictRawJsonAndVariantShapes(){
        var repo=mock(StoredImportRepository.class);var svc=new StoredImportService(repo);
        String valid=request().toString();
        for(String invalid:List.of(valid+"{}",valid.replace("\"ownTargetUrlSha256\":","\"ownTargetUrlSha256\":[],\"ownTargetUrlSha256\":"),"\uFEFF"+valid," ".repeat(131072)+valid))
            assertThrows(PlanOnlyProblem.class,()->StoredImportController.parsePlan(invalid.getBytes(StandardCharsets.UTF_8)));
        assertEquals(request().path("graphPolicies"),StoredImportController.parsePlan(valid.getBytes(StandardCharsets.UTF_8)).path("graphPolicies"));
        var extra=request();((ObjectNode)extra.path("graphPolicies").get(0)).put("rootUrl","https://example.test/");
        var same=request();((ObjectNode)same.path("graphPolicies").get(1).path("pairs").get(0)).put("childUrlSha256",h(1));
        var dup=request();((com.fasterxml.jackson.databind.node.ArrayNode)dup.path("graphPolicies").get(0).path("ownTargetUrlSha256")).add(h(2));
        var unselected=request();((ObjectNode)unselected.path("graphPolicies").get(0)).put("ruleId","M-38");
        var raw=request();((com.fasterxml.jackson.databind.node.ArrayNode)raw.path("graphPolicies").get(0).path("ownTargetUrlSha256")).add("https://example.test/a");
        for(var invalid:List.of(extra,same,dup,unselected,raw))assertThrows(PlanOnlyProblem.class,()->svc.create(ws,project,"owner",invalid));
        verifyNoInteractions(repo);
    }
    @Test void rejectsDeclaredAndStreamingOversizeBeforeRepositoryInvocation(){
        var repo=mock(StoredImportRepository.class);var controller=new StoredImportController(new StoredImportService(repo));
        var auth=mock(org.springframework.security.core.Authentication.class);
        var declared=new org.springframework.mock.web.MockHttpServletRequest(){
            @Override public long getContentLengthLong(){return 131073;}
            @Override public jakarta.servlet.ServletInputStream getInputStream(){throw new AssertionError("Oversize declared body must not be read");}
        };
        assertThrows(PlanOnlyProblem.class,()->controller.createRaw(ws.toString(),project,auth,declared));
        var reads=new java.util.concurrent.atomic.AtomicInteger();
        var streamed=new org.springframework.mock.web.MockHttpServletRequest(){
            @Override public long getContentLengthLong(){return -1;}
            @Override public jakarta.servlet.ServletInputStream getInputStream(){
                return new jakarta.servlet.ServletInputStream(){
                    @Override public int read(){reads.incrementAndGet();return ' ';}
                    @Override public boolean isFinished(){return false;}
                    @Override public boolean isReady(){return true;}
                    @Override public void setReadListener(jakarta.servlet.ReadListener listener){}
                };
            }
        };
        assertThrows(PlanOnlyProblem.class,()->controller.createRaw(ws.toString(),project,auth,streamed));
        assertEquals(131073,reads.get());verifyNoInteractions(repo);
    }
    @Test void dispatchesV6EvenWithoutCompatibleGraphAndSortedTypedPolicies(){
        var repo=mock(StoredImportRepository.class);var svc=new StoredImportService(repo);var r=request();
        ((ObjectNode)r.path("sourceImports").get(0)).put("source","CRAWLSEO");
        Instant at=Instant.parse("2026-12-23T12:00:00Z");
        var oldSources=List.<StoredImportRepository.SourceSnapshot>of();
        var witnesses=List.of(new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(h(1),h(2)))),
            new CanonryWitnessEvaluator.Policy("N-17",List.of(h(1),h(2)),null));
        var plan=new StoredImportRepository.Plan(UUID.randomUUID(),project,cfg,"2026-12-23-v1",h(900),at,at.plusSeconds(600),
            List.of("N-17","F-07"),oldSources,30,List.of(),List.of("N-17","F-07"),List.of(),StoredImportEvaluator.REVISION_V6,List.of(),witnesses);
        when(repo.createPlan(eq(ws),eq(project),eq("owner"),eq(cfg),eq("2026-12-23-v1"),anyList(),anyList(),eq(30),anyList(),anyList(),anyList())).thenReturn(plan);
        var view=svc.create(ws,project,"owner",r);assertEquals(StoredImportEvaluator.REVISION_V6,view.evaluatorRevision());
        assertEquals(List.of("F-07","N-17"),view.graphPolicies().stream().map(x->x.get("ruleId")).toList());
        verify(repo).createPlan(eq(ws),eq(project),eq("owner"),eq(cfg),eq("2026-12-23-v1"),anyList(),anyList(),eq(30),eq(List.of()),eq(List.of()),eq(witnesses));
    }
    @Test void ruleViewOmitsNewFieldsForHistoricalOrReusedRule(){
        var old=new StoredImportRepository.RuleView("M-38","COMPLETED","PARTIAL",false,List.of("RETAINED_FOLLOWABLE_PATH"),List.of("GSC"),List.of(),0,0);
        var oldTree=json.valueToTree(old);assertFalse(oldTree.has("witnessGroups"));assertFalse(oldTree.has("authorizesMetricPass"));
        var current=new StoredImportRepository.RuleView("N-17","COMPLETED","NO_DATA",false,List.of("GRAPH_POLICY_REQUIRED"),List.of("TASK_MAPPING"),List.of(),0,0,json.createArrayNode(),false);
        var n=json.valueToTree(current);assertTrue(n.path("witnessGroups").isArray());assertFalse(n.path("authorizesMetricPass").asBoolean());
    }
}
