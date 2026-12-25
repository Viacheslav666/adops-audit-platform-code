package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.canonry.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual HTTP login, CSRF, existing graph durable receipt, local-only evaluation under real PostgreSQL. */
class StoredImportGraphWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="stored-graph-evaluator-owner",PASSWORD="stored-fixture-password",HASH="a".repeat(64);
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s6e.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s6e_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s6e_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        base="http://127.0.0.1:"+port;String catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString();
        app=new SpringApplicationBuilder(AdopsApplication.class).run("--spring.profiles.active=test","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+u,"--SPRING_DATASOURCE_USERNAME="+a,"--SPRING_DATASOURCE_PASSWORD="+p,"--ADOPS_DEV_USERNAME="+USER,"--ADOPS_DEV_PASSWORD="+PASSWORD,
            "--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_CATALOG_PATH="+catalog,"--spring.main.banner-mode=off","--logging.level.root=WARN");
    }
    @AfterAll static void stop(){if(app!=null)app.close();if(pg!=null)pg.stop();}
    private static HttpClient client(){return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).followRedirects(HttpClient.Redirect.NEVER).build();}
    private static HttpResponse<String> get(HttpClient b,String path)throws Exception{return b.send(HttpRequest.newBuilder(URI.create(base+path)).header("X-Workspace-Id",WS.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());}
    private static HttpResponse<String> post(HttpClient b,String path,JsonNode body,String csrf,String key)throws Exception{
        var q=HttpRequest.newBuilder(URI.create(base+path)).header("X-Workspace-Id",WS.toString()).header("Content-Type","application/json");
        if(csrf!=null)q.header("X-CSRF-TOKEN",csrf);if(key!=null)q.header("Idempotency-Key",key);
        return b.send(q.POST(HttpRequest.BodyPublishers.ofString(J.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static JsonNode body(HttpResponse<String> r,int status)throws Exception{assertEquals(status,r.statusCode(),r.body());return J.readTree(r.body());}
    private static String login(HttpClient b)throws Exception{
        var html=get(b,"/login");assertEquals(200,html.statusCode());var match=java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html.body());assertTrue(match.find());
        String form="username="+USER+"&password="+PASSWORD+"&_csrf="+URLEncoder.encode(match.group(1),StandardCharsets.UTF_8);
        var auth=b.send(HttpRequest.newBuilder(URI.create(base+"/login")).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(302,auth.statusCode());assertEquals("/",auth.headers().firstValue("location").orElseThrow());
        return body(get(b,"/api/v1/csrf"),200).path("token").asText();
    }
    @Test void exactGraphReceiptEvaluatedLocallyAndOldRulesNotGraphDerived()throws Exception{
        var b=client();assertEquals(401,get(b,"/api/v1/me").statusCode());String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Stored graph fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),config=UUID.fromString(project.path("configVersionId").asText());
        var repo=app.getBean(CanonryGraphImportRepository.class);
        var binding=new CanonryGraphConnector.Binding(WS,id,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"fixture-ref",CanonryGraphConnector.VERSION,"project1","provider-project","example.com","example.com",config);
        var queued=repo.create(binding,HASH,USER,"run1",UUID.randomUUID().toString(),config,binding.providerProjectId(),binding.providerProjectName(),binding.expectedDomain(),binding.providerSiteKey(),HASH);
        var claim=repo.claim(binding,HASH).orElseThrow();int[] calls={0};
        Instant observed=Instant.now().minus(Duration.ofDays(2)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var connector=new CanonryGraphConnector(binding,req->{
            calls[0]++;var intent=repo.reserveRead(claim,binding,HASH,req);assertTrue(intent.allowed()&&intent.newlyIssued());
            var fixture=CanonryGraphWorkflowFixture.body(binding,"run1",req.endpoint());
            if(fixture.has("runSelection")){
                var selection=(ObjectNode)fixture.path("runSelection");
                selection.put("date",observed.atZone(ZoneOffset.UTC).toLocalDate().toString());
                ((ObjectNode)selection.path("candidates").get(0)).put("createdAt",observed.toString());
            }
            byte[] bytes=fixture.toString().getBytes(StandardCharsets.UTF_8);
            var reply=new CanonryGraphConnector.Reply(200,"application/json",null,bytes,Instant.now());
            assertTrue(repo.completeRead(claim,intent.intentId(),binding,HASH,"COMPLETE",FixtureRegistry.sha(bytes),bytes.length,reply.fetchedAt()));
            return reply;
        },Clock.systemUTC());
        var receipt=connector.importExisting(new CanonryGraphConnector.Request(WS,id,binding.connectorId(),queued.id(),"run1"));
        assertTrue(repo.finish(claim,binding,HASH,receipt));assertEquals(6,calls[0]);
        var first=receipt.pages().getFirst();var second=receipt.pages().get(1);
        var input=J.createObjectNode().put("configVersionId",config.toString()).put("catalogVersionId","2026-12-23-v1").put("maxAgeDays",90);
        input.putArray("ruleIds").add("M-31").add("M-38").add("M-46").add("M-06").add("N-07").add("M-X7").add("M-16").add("M-08").add("A-16");
        input.putArray("sourceImports").addObject().put("source","CANONRY_GRAPH").put("importId",queued.id().toString());
        input.putArray("importantUrlSha256").add(second.urlSha256());
        var policies=input.putArray("graphPolicies");
        policies.addObject().put("ruleId","M-46").putArray("pairs").addObject().put("fromUrlSha256",first.urlSha256()).put("toUrlSha256",second.urlSha256());
        policies.addObject().put("ruleId","M-31").putArray("targets").addObject().put("urlSha256",second.urlSha256()).put("expectedParentPathSha256",second.parentPathSha256());
        policies.addObject().put("ruleId","M-38").putArray("importantTargetUrlSha256").add(second.urlSha256());
        String route="/api/v1/projects/"+id;
        assertEquals(403,post(b,route+"/stored-import-plans",input,null,null).statusCode());
        var invalid=input.deepCopy();((ObjectNode)invalid.path("graphPolicies").get(0)).put("url","https://not-called.invalid");
        assertEquals(400,post(b,route+"/stored-import-plans",invalid,csrf,null).statusCode());
        var plan=body(post(b,route+"/stored-import-plans",input,csrf,null),201);
        assertEquals("stored-import-evaluator-v5",plan.path("evaluatorRevision").asText());assertEquals("M-31",plan.path("graphPolicies").get(0).path("ruleId").asText());
        assertFalse(plan.path("graphPolicies").get(0).has("pairs"));assertFalse(plan.path("sources").get(0).has("sourceTrust"));
        assertEquals("FRESH",plan.path("sources").get(0).path("freshness").asText());
        assertEquals("SELECTED_RUN_CREATED_AT",plan.path("sources").get(0).path("ageBasis").asText());
        assertEquals(plan,body(get(b,route+"/stored-import-plans/"+plan.path("planId").asText()),200));
        var request=J.createObjectNode().put("planId",plan.path("planId").asText()).put("planHash",plan.path("planHash").asText());String key=UUID.randomUUID().toString();
        var run=body(post(b,route+"/stored-import-runs",request,csrf,key),201);assertEquals("COMPLETED_PARTIAL",run.path("status").asText());
        assertEquals("stored-import-evaluator-v5",run.path("evaluatorRevision").asText());assertEquals(0,run.path("informative").asInt());
        assertEquals(0,run.path("verdictCounts").path("FAIL").asInt());assertEquals(3,run.path("verdictCounts").path("PARTIAL").asInt());
        assertEquals(6,run.path("verdictCounts").path("NO_DATA").asInt());assertEquals(0,run.path("verdictCounts").path("PASS").asInt());
        assertTrue(run.path("quality").isNull());assertEquals(9,run.path("coverage").path("denominator").asInt());
        String runPath=route+"/stored-import-runs/"+run.path("runId").asText();
        assertEquals(run,body(get(b,runPath),200));var results=body(get(b,runPath+"/rules"),200);var evidence=body(get(b,runPath+"/evidence"),200);
        assertEquals(9,results.path("total").asInt());assertEquals(3,evidence.path("total").asInt());
        Set<String> seen=new HashSet<>();Map<String,JsonNode> rows=new HashMap<>();
        for(var x:evidence.path("items")){
            assertFalse(x.has("sourceTrust"));assertFalse(x.has("analyticsRow"));assertEquals("CANONRY_GRAPH",x.path("source").asText());
            assertEquals(queued.id().toString(),x.path("importId").asText());assertEquals(plan.path("sources").get(0).path("normalizedSha256"),x.path("normalizedSha256"));
            assertEquals(x.path("ordinal"),x.path("graphRow").path("ordinal"));seen.add(x.path("evidenceId").asText());
        }
        for(var x:results.path("items")){assertFalse(x.path("complete").asBoolean());rows.put(x.path("ruleId").asText(),x);for(var ref:x.path("evidenceIds"))assertTrue(seen.contains(ref.asText()));}
        assertEquals("RETAINED_HIERARCHY_MATCH",rows.get("M-31").path("reasonCodes").get(0).asText());
        assertEquals("RETAINED_FOLLOWABLE_PATH",rows.get("M-38").path("reasonCodes").get(0).asText());
        assertEquals("RETAINED_PAGINATION_ANCHOR",rows.get("M-46").path("reasonCodes").get(0).asText());
        assertEquals(1,rows.get("M-31").path("matchedEvidenceCount").asInt());assertEquals(3,rows.get("M-38").path("matchedEvidenceCount").asInt());
        assertEquals(3,rows.get("M-46").path("matchedEvidenceCount").asInt());
        for(String noData:List.of("M-06","N-07","M-X7","M-16","A-16")){
            assertEquals("COMPLETED",rows.get(noData).path("status").asText());assertEquals("NO_DATA",rows.get(noData).path("verdict").asText());
        }
        assertEquals("SKIPPED",rows.get("M-08").path("status").asText());
        assertEquals(run,body(post(b,route+"/stored-import-runs",request,csrf,key),201));
        assertEquals(409,post(b,route+"/stored-import-runs",request,csrf,UUID.randomUUID().toString()).statusCode());
        var staleInput=input.deepCopy().put("maxAgeDays",1);var stalePlan=body(post(b,route+"/stored-import-plans",staleInput,csrf,null),201);
        assertEquals("STALE",stalePlan.path("sources").get(0).path("freshness").asText());
        var staleRequest=J.createObjectNode().put("planId",stalePlan.path("planId").asText()).put("planHash",stalePlan.path("planHash").asText());
        var staleRun=body(post(b,route+"/stored-import-runs",staleRequest,csrf,UUID.randomUUID().toString()),201);
        assertEquals(0,staleRun.path("verdictCounts").path("PARTIAL").asInt());
        assertEquals(0,body(get(b,route+"/stored-import-runs/"+staleRun.path("runId").asText()+"/evidence"),200).path("total").asInt());
        var missingPolicy=input.deepCopy();missingPolicy.remove("graphPolicies");
        var missingPlan=body(post(b,route+"/stored-import-plans",missingPolicy,csrf,null),201);assertTrue(missingPlan.path("graphPolicies").isArray());assertEquals(0,missingPlan.path("graphPolicies").size());
        var db=app.getBean(JdbcTemplate.class);var tx=new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        assertEquals(6,tx.<Integer>execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_canonry_graph_intent WHERE import_id=?",Integer.class,queued.id());}));
        assertEquals(6,calls[0]);assertFalse(evidence.toString().contains("private=query"));assertFalse(evidence.toString().contains("private anchor"));
    }
}
