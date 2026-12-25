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
class StoredImportAnalyticsWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="stored-analytics-fixture-owner",PASSWORD="fixture-owner-password";
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s6c.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s6c_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s6c_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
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
    private static ObjectNode query(UUID cfg){
        LocalDate end=LocalDate.now(ZoneId.of("America/Los_Angeles")).minusDays(2);
        byte[] file="Queries,Clicks,Impressions,CTR,Position\nfixture raw query,5,100,5%,7\nother query,0,0,0%,0\n".getBytes(StandardCharsets.UTF_8);
        var n=J.createObjectNode().put("configVersionId",cfg.toString()).put("property","https://example.com/").put("searchType","WEB").put("scope","OVERALL")
            .put("startDate",end.minusDays(27).toString()).put("endDate",end.toString()).putNull("country").putNull("device")
            .put("ownerDeclaredFinal",true).put("confirmOnlyDeclaredFilters",true).put("locale","EN").put("delimiter","COMMA").put("decimalSeparator","DOT").put("ctrFormat","PERCENT_SUFFIX")
            .put("fileBase64",Base64.getEncoder().encodeToString(file));
        n.putObject("columnMap").put("query",0).put("clicks",1).put("impressions",2).put("ctr",3).put("position",4);
        return n;
    }
    private static ObjectNode ga4(UUID cfg,boolean current){
        LocalDate end=LocalDate.now(ZoneOffset.UTC).minusDays(current?2:30);
        byte[] file=("Landing page,Sessions,Engaged sessions\n/fixture-private?token=RAW_SECRET,"+(current?"5,3":"10,5")+"\n(not set),0,0\n").getBytes(StandardCharsets.UTF_8);
        var n=J.createObjectNode().put("configVersionId",cfg.toString()).put("propertyId","123456789").put("declaredOrigin","https://example.com/").put("propertyTimezone","UTC")
            .put("startDate",end.minusDays(27).toString()).put("endDate",end.toString()).put("sessionSource","google").put("sessionMedium","organic")
            .put("confirmSingleWebHostname",true).put("confirmOnlyDeclaredFilters",true).put("thresholding","NOT_APPLIED").put("sampling","NOT_APPLIED")
            .put("locale","EN").put("delimiter","COMMA").put("fileBase64",Base64.getEncoder().encodeToString(file));
        n.putObject("columnMap").put("landingPage",0).put("sessions",1).put("engagedSessions",2);return n;
    }
    private static ObjectNode confirmation(JsonNode preview){return J.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmOwnerUpload",true);}
    private static JsonNode upload(HttpClient b,String base,String kind,ObjectNode input,String csrf)throws Exception{
        var preview=body(post(b,base+"/"+kind+"-import-previews",input,csrf,null),201);
        return body(post(b,base+"/"+kind+"-imports",confirmation(preview),csrf,UUID.randomUUID().toString()),201);
    }
    @Test void confirmedQueryAndAdjacentGa4RolesArePartialOnlyAndHistoricalReplay()throws Exception{
        var b=client();String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"S6c fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());String route="/api/v1/projects/"+id;
        var q=upload(b,route,"gsc-query",query(cfg),csrf);var current=upload(b,route,"ga4-landing",ga4(cfg,true),csrf);var baseline=upload(b,route,"ga4-landing",ga4(cfg,false),csrf);
        var request=J.createObjectNode().put("configVersionId",cfg.toString()).put("catalogVersionId","2026-12-23-v1").put("maxAgeDays",14);
        request.putArray("ruleIds").add("N-07").add("N-11").add("A-16").add("M-X7").add("N-12");
        request.putArray("sourceImports").addObject().put("source","GSC_QUERY_CSV").put("importId",q.path("importId").asText());
        request.withArray("sourceImports").addObject().put("source","GA4_LANDING_CURRENT_CSV").put("importId",current.path("importId").asText());
        request.withArray("sourceImports").addObject().put("source","GA4_LANDING_BASELINE_CSV").put("importId",baseline.path("importId").asText());
        request.putArray("importantUrlSha256");
        var wrong=request.deepCopy();((ObjectNode)wrong.path("sourceImports").get(2)).put("importId",current.path("importId").asText());
        assertEquals(400,post(b,route+"/stored-import-plans",wrong,csrf,null).statusCode());
        var plan=body(post(b,route+"/stored-import-plans",request,csrf,null),201);assertEquals("stored-import-evaluator-v3",plan.path("evaluatorRevision").asText());
        var sources=new HashMap<String,JsonNode>();for(var src:plan.path("sources"))sources.put(src.path("source").asText(),src);
        var query=sources.get("GSC_QUERY_CSV");assertEquals("PROPERTY_LEVEL_ONLY",query.path("attribution").asText());assertTrue(query.get("country").isNull());assertTrue(query.get("device").isNull());
        assertEquals("FRESH",query.path("freshness").asText());assertEquals("STALE",sources.get("GA4_LANDING_BASELINE_CSV").path("freshness").asText());
        assertEquals("PROPERTY_DECLARED_SINGLE_HOST",sources.get("GA4_LANDING_CURRENT_CSV").path("attribution").asText());assertFalse(plan.toString().contains("123456789"));
        var launch=J.createObjectNode().put("planId",plan.path("planId").asText()).put("planHash",plan.path("planHash").asText());String key=UUID.randomUUID().toString();
        var run=body(post(b,route+"/stored-import-runs",launch,csrf,key),201);assertEquals("stored-import-evaluator-v3",run.path("evaluatorRevision").asText());
        assertEquals(3,run.path("verdictCounts").path("PARTIAL").asInt());assertEquals(2,run.path("verdictCounts").path("NO_DATA").asInt());assertEquals(0,run.path("verdictCounts").path("FAIL").asInt());assertEquals(0,run.path("informative").asInt());assertTrue(run.path("quality").isNull());
        String detail=route+"/stored-import-runs/"+run.path("runId").asText();
        var ev=body(get(b,detail+"/evidence"),200);assertEquals(6,ev.path("total").asInt());
        for(var e:ev.path("items")){
            assertEquals("OWNER_UPLOADED_UNVERIFIED",e.path("sourceTrust").asText());assertEquals(sources.get(e.path("source").asText()).path("normalizedSha256"),e.path("normalizedSha256"));
            if(e.path("kind").asText().equals("SUMMARY"))assertFalse(e.has("analyticsRow"));
            else assertTrue(e.path("analyticsRow").isObject());
        }
        assertFalse(ev.toString().contains("RAW_SECRET"));assertFalse(ev.toString().contains("fixture raw query"));assertFalse(ev.toString().contains("123456789"));
        var rows=body(get(b,detail+"/rules"),200);var rules=new HashMap<String,JsonNode>();for(var r:rows.path("items"))rules.put(r.path("ruleId").asText(),r);
        assertEquals("OWNER_DECLARED_QUERY_OPPORTUNITY",rules.get("N-07").path("reasonCodes").get(0).asText());
        assertEquals("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS",rules.get("N-11").path("reasonCodes").get(0).asText());assertEquals(2,rules.get("N-11").path("evidenceIds").size());
        assertTrue(rules.get("A-16").path("reasonCodes").toString().contains("OWNER_DECLARED_BASELINE_PERIOD"));assertFalse(rules.get("A-16").path("reasonCodes").toString().contains("OWNER_DECLARED_REPORT_STALE"));
        assertEquals("NO_DATA",rules.get("M-X7").path("verdict").asText());assertEquals("SKIPPED",rules.get("N-12").path("status").asText());
        assertEquals(run,body(get(b,detail),200));assertEquals(run,body(post(b,route+"/stored-import-runs",launch,csrf,key),201));
        assertEquals(plan,body(get(b,route+"/stored-import-plans/"+plan.path("planId").asText()),200));
    }
}
