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
class Ga4LandingImportWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="ga4-landing-fixture-owner",PASSWORD="fixture-owner-password";
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s3h.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s3h_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3h_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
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
        var n=J.createObjectNode().put("configVersionId",cfg.toString()).put("propertyId","123456789").put("propertyTimezone","America/Los_Angeles").put("declaredOrigin","https://example.com/")
            .put("startDate",today.minusDays(10).toString()).put("endDate",today.minusDays(3).toString()).put("sessionSource","google").put("sessionMedium","organic")
            .put("confirmSingleWebHostname",true).put("confirmOnlyDeclaredFilters",true).put("thresholding","UNKNOWN").put("sampling","UNKNOWN").put("locale","EN").put("delimiter","COMMA")
            .put("fileBase64",Base64.getEncoder().encodeToString(file));
        n.putObject("columnMap").put("landingPage",0).put("sessions",1).put("engagedSessions",2);
        return n;
    }
    private static byte[] csv(String rows){return ("Landing page,Sessions,Engaged sessions\n"+rows).getBytes(StandardCharsets.UTF_8);}
    private static ObjectNode confirmation(JsonNode preview){return J.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmOwnerUpload",true);}
    @Test void landingReviewConfirmReplayStaleAndNoRawPaths()throws Exception{
        var b=client();assertEquals(401,get(b,"/api/v1/me").statusCode());String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Manual GA4 landing fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
        String route="/api/v1/projects/"+id,previewRoute=route+"/ga4-landing-import-previews",imports=route+"/ga4-landing-imports";
        byte[] file=csv("/private-raw-path?secret=abc,100,50\n(not set),0,0\n(other),~,-\n");
        var data=input(cfg,file);
        assertEquals(403,post(b,previewRoute,data,null,null).statusCode());
        var wrong=data.deepCopy();wrong.put("declaredOrigin","https://other.invalid/");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("confirmSingleWebHostname",false);assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("sessionMedium","paid");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("propertyId","abc");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("endDate",LocalDate.now(ZoneId.of("America/Los_Angeles")).toString());assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();((ObjectNode)wrong.path("columnMap")).put("sessions",0);assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("pageEquals","https://example.com/");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        var over=input(cfg,new byte[GscUploadBody.MAX_FILE_BYTES+1]);assertEquals(413,post(b,previewRoute,over,csrf,null).statusCode());
        for(String invalid:List.of("=FORMULA,1,1\n","/error,1,2\n","//evil.invalid,1,1\n"))assertEquals(400,post(b,previewRoute,input(cfg,csv(invalid)),csrf,null).statusCode());
        var preview=body(post(b,previewRoute,data,csrf,null),201);
        assertEquals(preview,body(get(b,previewRoute+"/"+preview.path("previewId").asText()),200));
        assertEquals(404,get(b,previewRoute+"/"+preview.path("previewId").asText(),UUID.randomUUID()).statusCode());
        var r=preview.path("result");assertEquals("OWNER_UPLOADED_UNVERIFIED",r.path("sourceTrust").asText());assertEquals("OWNER_EXPORTED_ROWS_UNKNOWN",r.path("coverage").asText());
        assertEquals("ga4-landing-csv-v1",r.path("normalizerRevision").asText());assertEquals("America/Los_Angeles",r.path("propertyTimezone").asText());
        assertEquals(FixtureRegistry.sha(file),r.path("rawFileSha256").asText());
        assertFalse(r.path("populationCoverageKnown").asBoolean());assertFalse(r.path("authorizesMetricPass").asBoolean());assertEquals(3,r.path("rowCount").asInt());
        var rows=r.path("rows");assertEquals(FixtureRegistry.sha("/private-raw-path?secret=abc".getBytes(StandardCharsets.UTF_8)),rows.get(0).path("landingPathSha256").asText());
        assertEquals("PATH",rows.get(0).path("landingKind").asText());assertEquals("NOT_SET",rows.get(1).path("landingKind").asText());assertEquals("OTHER",rows.get(2).path("landingKind").asText());
        assertTrue(rows.get(1).path("landingPathSha256").isNull());assertTrue(rows.get(2).path("landingPathSha256").isNull());assertEquals(2,rows.get(1).path("zeroEncoded").size());
        for(String metric:List.of("sessions","engagedSessions")){assertTrue(rows.get(1).get(metric).isNull());assertTrue(rows.get(2).get(metric).isNull());}
        assertFalse(preview.toString().contains("private-raw-path"));assertFalse(preview.toString().contains("123456789"));
        var db=app.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var tx=new org.springframework.transaction.support.TransactionTemplate(app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        String persisted=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            return db.queryForObject("SELECT receipt::text FROM s3_ga4_landing_preview WHERE workspace_id=? AND project_id=? AND id=?",String.class,WS,id,UUID.fromString(preview.path("previewId").asText()));});
        assertNotNull(persisted);assertTrue(persisted.contains(FixtureRegistry.sha(file)));for(String forbidden:List.of("private-raw-path","123456789","fileBase64"))assertFalse(persisted.contains(forbidden));
        assertEquals(0,body(get(b,imports),200).path("total").asInt());assertEquals(0,body(get(b,route+"/gsc-page-imports"),200).path("total").asInt());
        String key=UUID.randomUUID().toString();var commit=confirmation(preview);
        assertEquals(403,post(b,imports,commit,null,key).statusCode());assertEquals(400,post(b,imports,commit.deepCopy().put("confirmOwnerUpload",false),csrf,key).statusCode());
        var confirmed=body(post(b,imports,commit,csrf,key),201);assertEquals("COMPLETED",confirmed.path("status").asText());assertEquals(r,confirmed.path("result"));
        assertEquals(confirmed,body(get(b,imports+"/"+confirmed.path("importId").asText()),200));assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));
        assertEquals("GA4_LANDING_PREVIEW_ALREADY_CONFIRMED",body(post(b,imports,commit,csrf,UUID.randomUUID().toString()),409).path("code").asText());
        var empty=body(post(b,previewRoute,input(cfg,csv("")),csrf,null),201);assertEquals(0,empty.path("result").path("rowCount").asInt());
        assertEquals("IDEMPOTENCY_CONFLICT",body(post(b,imports,confirmation(empty),csrf,key),409).path("code").asText());
        var change=J.createObjectNode().put("expectedVersionId",cfg.toString());var newCfg=((ObjectNode)project.path("config")).deepCopy().put("maxPages",101);change.set("config",newCfg);
        body(post(b,route+"/config-versions",change,csrf,null),201);
        assertEquals("GA4_LANDING_PREVIEW_STALE",body(post(b,imports,confirmation(empty),csrf,UUID.randomUUID().toString()),409).path("code").asText());
        assertEquals("GA4_LANDING_PREVIEW_STALE",body(post(b,previewRoute,data,csrf,null),409).path("code").asText());
        assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));assertEquals(1,body(get(b,imports),200).path("total").asInt());
    }
    @Test void validLargeLandingUploadRemainsBounded(){
        try{
            var b=client();String csrf=login(b);
            var project=body(post(b,"/api/v1/projects",J.readTree("""
                {"name":"Large GA4 upload fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":1000,"maxDepth":4}}
                """),csrf,null),201);
            UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
            var data=new StringBuilder();for(int i=0;i<850;i++)data.append("/landing").append(i).append("-").append("A".repeat(1000)).append(",2,1\n");
            byte[] file=csv(data.toString());assertTrue(file.length>786432&&file.length<=GscUploadBody.MAX_FILE_BYTES);
            var preview=body(post(b,"/api/v1/projects/"+id+"/ga4-landing-import-previews",input(cfg,file),csrf,null),201);
            assertEquals(850,preview.path("result").path("rowCount").asInt());assertFalse(preview.toString().contains("A".repeat(100)));
        }catch(Exception e){throw new AssertionError(e);}
    }
}

