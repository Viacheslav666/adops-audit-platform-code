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
import ru.adops.app.connector.openseo.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual HTTP login, CSRF, existing provider durable receipt, local-only evaluation under real PostgreSQL. */
class StoredImportProviderCandidateWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="stored-provider-candidate-owner",PASSWORD="stored-fixture-password",HASH="a".repeat(64);
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s6d.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s6d_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s6d_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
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
    @Test void exactProviderCandidatesPreserveOldFailureAndNoProviderIo()throws Exception{
        var b=client();assertEquals(401,get(b,"/api/v1/me").statusCode());String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Stored source fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),config=UUID.fromString(project.path("configVersionId").asText());
        var repo=app.getBean(OpenSeoImportRepository.class);
        var binding=new OpenSeoConnector.Binding(WS,id,UUID.randomUUID(),URI.create("https://openseo.internal:8443"),URI.create("https://dashboard.internal:9443"),"fixture-ref",OpenSeoConnector.VERSION,"project1","example.com");
        var queued=repo.create(binding,HASH,USER,"audit1",UUID.randomUUID().toString(),config,binding.providerProjectId(),binding.expectedDomain(),HASH);
        var claim=repo.claim(binding,HASH).orElseThrow();int[] calls={0};
        Instant observed=Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var connector=new OpenSeoConnector(binding,req->{
            calls[0]++;var intent=repo.reserveRead(claim,binding,HASH,req);assertTrue(intent.allowed()&&intent.newlyIssued());
            var fixture=OpenSeoWorkflowFixture.response(req);byte[] bytes;
            try{
                var raw=J.readTree(fixture.rawJsonRpc());var structured=(ObjectNode)raw.path("result").path("structuredContent");
                if(req.phase()==OpenSeoConnector.Phase.LIST||req.phase()==OpenSeoConnector.Phase.RECHECK){
                    var audit=(ObjectNode)structured.path("audits").get(1);audit.put("startedAt",java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC).format(observed.minusSeconds(60))).put("completedAt",observed.toString());
                }else if(req.phase()==OpenSeoConnector.Phase.PAGES){
                    ((ObjectNode)structured.path("pages").get(0)).put("statusCode",404).put("fetchClass","error");
                    ((ObjectNode)structured.path("pages").get(1)).put("h1Count",0).put("statusCode",200).put("fetchClass","ok").put("isIndexable",false).put("responseTimeMs",321);
                }else if(req.phase()==OpenSeoConnector.Phase.ISSUES){
                    var ss=structured.putArray("summary");ss.addObject().put("issueType","redirect-chain").put("severity","warning").put("count",1);
                    ss.addObject().put("issueType","missing-h1").put("severity","warning").put("count",1);
                    var rows=structured.putArray("issues");rows.addObject().put("issueType","redirect-chain").put("severity","warning").put("url","https://example.com/page2?token=SECRET");
                    rows.addObject().put("issueType","missing-h1").put("severity","warning").put("url","https://example.com/page2?token=SECRET");
                }
                bytes=J.writeValueAsBytes(raw);
            }catch(Exception e){throw new AssertionError(e);}
            Instant now=Instant.now();assertTrue(repo.completeRead(claim,intent.intentId(),binding,HASH,"COMPLETE",FixtureRegistry.sha(bytes),bytes.length,now));
            return new OpenSeoConnector.Reply(200,"application/json",null,bytes,now);
        },Clock.systemUTC());
        var receipt=connector.importCompletedExisting(new OpenSeoConnector.Request(WS,id,binding.connectorId(),queued.id(),"audit1"));
        assertTrue(repo.finish(claim,binding,HASH,receipt));assertEquals(4,calls[0]);
        String important=receipt.pages().getFirst().urlSha256();
        var input=J.createObjectNode().put("configVersionId",config.toString()).put("catalogVersionId","2026-12-23-v1").put("maxAgeDays",90);
        input.putArray("ruleIds").add("M-16").add("M-X2").add("M-12").add("M-06").add("N-07").add("N-11").add("M-X7").add("M-08");
        input.putArray("sourceImports").addObject().put("source","OPENSEO").put("importId",queued.id().toString());
        input.putArray("importantUrlSha256").add(important).add(receipt.pages().get(1).urlSha256());
        String route="/api/v1/projects/"+id;
        assertEquals(403,post(b,route+"/stored-import-plans",input,null,null).statusCode());
        var invalid=input.deepCopy();invalid.put("providerUrl","https://not-called.invalid");assertEquals(400,post(b,route+"/stored-import-plans",invalid,csrf,null).statusCode());
        var plan=body(post(b,route+"/stored-import-plans",input,csrf,null),201);assertEquals("STORED_IMPORT_ONLY",plan.path("mode").asText());assertEquals("stored-import-evaluator-v4",plan.path("evaluatorRevision").asText());assertFalse(plan.path("sources").get(0).has("sourceTrust"));
        assertEquals("FRESH",plan.path("sources").get(0).path("freshness").asText());assertEquals("OPENSEO",plan.path("sources").get(0).path("source").asText());
        assertEquals(plan,body(get(b,route+"/stored-import-plans/"+plan.path("planId").asText()),200));
        var request=J.createObjectNode().put("planId",plan.path("planId").asText()).put("planHash",plan.path("planHash").asText());String key=UUID.randomUUID().toString();
        var run=body(post(b,route+"/stored-import-runs",request,csrf,key),201);assertEquals("COMPLETED_PARTIAL",run.path("status").asText());assertEquals("stored-import-evaluator-v4",run.path("evaluatorRevision").asText());assertEquals(0,run.path("informative").asInt());
        assertEquals(1,run.path("verdictCounts").path("FAIL").asInt());assertEquals(2,run.path("verdictCounts").path("PARTIAL").asInt());assertEquals(5,run.path("verdictCounts").path("NO_DATA").asInt());
        assertEquals(0,run.path("verdictCounts").path("PASS").asInt());assertTrue(run.path("quality").isNull());assertEquals(8,run.path("coverage").path("denominator").asInt());
        String runPath=route+"/stored-import-runs/"+run.path("runId").asText();
        assertEquals(run,body(get(b,runPath),200));var results=body(get(b,runPath+"/rules"),200);var evidence=body(get(b,runPath+"/evidence"),200);
        assertEquals(8,results.path("total").asInt());Set<String> seen=new HashSet<>();Map<String,String> verdicts=new HashMap<>();
        for(var x:evidence.path("items")){assertFalse(x.has("sourceTrust"));assertEquals(queued.id().toString(),x.path("importId").asText());assertEquals(plan.path("sources").get(0).path("normalizedSha256"),x.path("normalizedSha256"));seen.add(x.path("evidenceId").asText());}
        for(var x:results.path("items")){assertFalse(x.path("complete").asBoolean());verdicts.put(x.path("ruleId").asText(),x.path("verdict").asText());for(var ref:x.path("evidenceIds"))assertTrue(seen.contains(ref.asText()));}
        assertEquals("FAIL",verdicts.get("M-06"));assertEquals("PARTIAL",verdicts.get("M-16"));assertEquals("PARTIAL",verdicts.get("M-X2"));
        for(String idNoData:List.of("M-12","N-07","N-11","M-X7"))assertEquals("NO_DATA",verdicts.get(idNoData));
        assertEquals("NO_DATA",verdicts.get("M-08"));assertEquals(run,body(post(b,route+"/stored-import-runs",request,csrf,key),201));
        assertEquals(409,post(b,route+"/stored-import-runs",request,csrf,UUID.randomUUID().toString()).statusCode());
        assertEquals(1,body(get(b,route+"/stored-import-runs"),200).path("total").asInt());
        var db=app.getBean(JdbcTemplate.class);var tx=new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        assertEquals(4,tx.<Integer>execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_openseo_intent WHERE import_id=?",Integer.class,queued.id());}));
        assertEquals(4,calls[0]);assertFalse(evidence.toString().contains("SECRET"));assertFalse(results.toString().contains("SECRET"));
    }
}
