package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual loopback HTTP, PostgreSQL and bounded JSON upload; no Google/OAuth/host/provider network. */
class StoredImportManualWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="stored-manual-fixture-owner",PASSWORD="fixture-owner-password";
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s6b.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s6b_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s6b_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        base="http://127.0.0.1:"+port;String catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString();
        app=new SpringApplicationBuilder(AdopsApplication.class).run("--spring.profiles.active=test","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+u,"--SPRING_DATASOURCE_USERNAME="+a,"--SPRING_DATASOURCE_PASSWORD="+p,"--ADOPS_DEV_USERNAME="+USER,"--ADOPS_DEV_PASSWORD="+PASSWORD,
            "--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_CATALOG_PATH="+catalog,"--spring.main.banner-mode=off","--logging.level.root=WARN");
    }
    @AfterAll static void stop(){if(app!=null)app.close();if(pg!=null)pg.stop();}
    private static HttpClient client(){return HttpClient.newBuilder().cookieHandler(new CookieManager(null,CookiePolicy.ACCEPT_ALL)).followRedirects(HttpClient.Redirect.NEVER).build();}
    private static HttpResponse<String> get(HttpClient b,String path)throws Exception{return get(b,path,WS);}
    private static HttpResponse<String> get(HttpClient b,String path,UUID ws)throws Exception{return b.send(HttpRequest.newBuilder(URI.create(base+path)).header("X-Workspace-Id",ws.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());}
    private static HttpResponse<String> post(HttpClient b,String path,JsonNode body,String csrf,String key)throws Exception{return raw(b,path,J.writeValueAsString(body),csrf,key);}
    private static HttpResponse<String> raw(HttpClient b,String path,String body,String csrf,String key)throws Exception{
        var q=HttpRequest.newBuilder(URI.create(base+path)).header("X-Workspace-Id",WS.toString()).header("Content-Type","application/json");
        if(csrf!=null)q.header("X-CSRF-TOKEN",csrf);if(key!=null)q.header("Idempotency-Key",key);
        return b.send(q.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static JsonNode body(HttpResponse<String> r,int status)throws Exception{assertEquals(status,r.statusCode(),r.body());return J.readTree(r.body());}
    private static String login(HttpClient b)throws Exception{
        var html=get(b,"/login");assertEquals(200,html.statusCode());var match=java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(html.body());assertTrue(match.find());
        String form="username="+USER+"&password="+PASSWORD+"&_csrf="+URLEncoder.encode(match.group(1),StandardCharsets.UTF_8);
        var auth=b.send(HttpRequest.newBuilder(URI.create(base+"/login")).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(302,auth.statusCode());assertEquals("/",auth.headers().firstValue("location").orElseThrow());
        return body(get(b,"/api/v1/csrf"),200).path("token").asText();
    }
    private static ObjectNode input(UUID cfg,byte[] file){
        LocalDate today=LocalDate.now(ZoneId.of("America/Los_Angeles"));
        var n=J.createObjectNode().put("configVersionId",cfg.toString()).put("property","https://example.com/").put("searchType","WEB").put("scope","OVERALL")
            .put("startDate",today.minusDays(10).toString()).put("endDate",today.minusDays(3).toString()).putNull("country").putNull("device").putNull("pageEquals")
            .put("ownerDeclaredFinal",true).put("confirmOnlyDeclaredFilters",true).put("locale","EN").put("delimiter","COMMA").put("decimalSeparator","DOT").put("ctrFormat","PERCENT_SUFFIX")
            .put("fileBase64",Base64.getEncoder().encodeToString(file));
        n.putObject("columnMap").put("page",0).put("clicks",1).put("impressions",2).put("ctr",3).put("position",4);
        return n;
    }
    private static byte[] csv(String rows){return ("Top pages,Clicks,Impressions,CTR,Position\n"+rows).getBytes(StandardCharsets.UTF_8);}
    private static ObjectNode confirmation(JsonNode preview){return J.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmOwnerUpload",true);}
    @Test void confirmedCsvFeedsVersionedPartialOnlyStoredImportAndHistoricalReplay()throws Exception{
        var b=client();String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"S6b fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());String route="/api/v1/projects/"+id;
        byte[] file=csv("https://example.com/a?token=RAW_SECRET,5,100,5%,7\nhttps://example.com/b,0,0,0%,0\n");
        var preview=body(post(b,route+"/gsc-page-import-previews",input(cfg,file),csrf,null),201);
        var confirmed=body(post(b,route+"/gsc-page-imports",confirmation(preview),csrf,UUID.randomUUID().toString()),201);
        var request=J.createObjectNode().put("configVersionId",cfg.toString()).put("catalogVersionId","2026-12-23-v1").put("maxAgeDays",90);
        request.putArray("ruleIds").add("M-X7").add("M-06").add("A-16").add("M-34").add("M-01");
        request.putArray("sourceImports").addObject().put("source","GSC_PAGE_CSV").put("importId",confirmed.path("importId").asText());
        request.putArray("importantUrlSha256");
        var wrong=request.deepCopy();((ObjectNode)wrong.path("sourceImports").get(0)).put("importId",preview.path("previewId").asText());
        assertEquals(409,post(b,route+"/stored-import-plans",wrong,csrf,null).statusCode());
        var plan=body(post(b,route+"/stored-import-plans",request,csrf,null),201);
        assertEquals("stored-import-evaluator-v2",plan.path("evaluatorRevision").asText());var source=plan.path("sources").get(0);
        assertEquals("OWNER_UPLOADED_UNVERIFIED",source.path("sourceTrust").asText());assertEquals("OWNER_DECLARED_REPORT_END",source.path("ageBasis").asText());assertEquals("FRESH",source.path("freshness").asText());
        assertEquals(preview.path("previewHash"),source.path("bindingRevision"));assertEquals("owner-upload-v1",source.path("sourceVersion").asText());assertEquals("WEB",source.path("searchType").asText());assertFalse(plan.toString().contains("RAW_SECRET"));
        var launch=J.createObjectNode().put("planId",plan.path("planId").asText()).put("planHash",plan.path("planHash").asText());String key=UUID.randomUUID().toString();
        var run=body(post(b,route+"/stored-import-runs",launch,csrf,key),201);assertEquals("stored-import-evaluator-v2",run.path("evaluatorRevision").asText());
        assertEquals(3,run.path("verdictCounts").path("PARTIAL").asInt());assertEquals(2,run.path("verdictCounts").path("NO_DATA").asInt());assertEquals(0,run.path("verdictCounts").path("FAIL").asInt());assertEquals(0,run.path("informative").asInt());assertTrue(run.path("quality").isNull());
        String detail=route+"/stored-import-runs/"+run.path("runId").asText();
        var evidence=body(get(b,detail+"/evidence"),200);assertEquals(2,evidence.path("total").asInt());
        for(var e:evidence.path("items")){assertEquals("OWNER_UPLOADED_UNVERIFIED",e.path("sourceTrust").asText());assertEquals(source.path("normalizedSha256"),e.path("normalizedSha256"));assertEquals(confirmed.path("importId"),e.path("importId"));}
        var rows=body(get(b,detail+"/rules"),200);var rules=new HashMap<String,JsonNode>();for(var q:rows.path("items"))rules.put(q.path("ruleId").asText(),q);
        assertEquals(rules.get("M-X7").path("evidenceIds"),rules.get("M-06").path("evidenceIds"));assertEquals("OWNER_DECLARED_PAGE_OPPORTUNITY",rules.get("M-X7").path("reasonCodes").get(0).asText());
        assertEquals("OWNER_DECLARED_REPORT_FRESH",rules.get("A-16").path("reasonCodes").get(0).asText());assertEquals("NO_DATA",rules.get("M-34").path("verdict").asText());assertEquals("SKIPPED",rules.get("M-01").path("status").asText());
        assertEquals(run,body(get(b,detail),200));assertEquals(run,body(post(b,route+"/stored-import-runs",launch,csrf,key),201));
        assertEquals(plan,body(get(b,route+"/stored-import-plans/"+plan.path("planId").asText()),200));
    }
}

