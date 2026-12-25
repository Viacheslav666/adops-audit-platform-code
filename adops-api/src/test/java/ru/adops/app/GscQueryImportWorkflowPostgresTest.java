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
class GscQueryImportWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="gsc-query-fixture-owner",PASSWORD="fixture-owner-password";
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s3g.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s3g_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3g_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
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
            .put("startDate",today.minusDays(10).toString()).put("endDate",today.minusDays(3).toString()).putNull("country").putNull("device")
            .put("ownerDeclaredFinal",true).put("confirmOnlyDeclaredFilters",true).put("locale","EN").put("delimiter","COMMA").put("decimalSeparator","DOT").put("ctrFormat","PERCENT_SUFFIX")
            .put("fileBase64",Base64.getEncoder().encodeToString(file));
        n.putObject("columnMap").put("query",0).put("clicks",1).put("impressions",2).put("ctr",3).put("position",4);
        return n;
    }
    private static byte[] csv(String rows){return ("Top queries,Clicks,Impressions,CTR,Position\n"+rows).getBytes(StandardCharsets.UTF_8);}
    private static ObjectNode confirmation(JsonNode preview){return J.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmOwnerUpload",true);}
    @Test void queryOnlyReviewConfirmReplayStaleAndNoRawQueries()throws Exception{
        var b=client();assertEquals(401,get(b,"/api/v1/me").statusCode());String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Manual GSC query fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
        String route="/api/v1/projects/"+id,previewRoute=route+"/gsc-query-import-previews",imports=route+"/gsc-query-imports";
        byte[] file=csv("raw secret query,10,100,10%,5\nother query,0,0,0%,0\nthird query,~,-,,~\n");
        var data=input(cfg,file);
        assertEquals(403,post(b,previewRoute,data,null,null).statusCode());
        var wrong=data.deepCopy();wrong.put("pageEquals","https://example.com/");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("property","https://other.invalid/");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("scope","GENERATIVE_AI");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();wrong.put("searchType","DISCOVER");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        wrong=data.deepCopy();((ObjectNode)wrong.path("columnMap")).putNull("position");assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        var over=input(cfg,new byte[GscUploadBody.MAX_FILE_BYTES+1]);assertEquals(413,post(b,previewRoute,over,csrf,null).statusCode());
        var bad=input(cfg,csv("=FORMULA,1,2,50%,1\n"));assertEquals(400,post(b,previewRoute,bad,csrf,null).statusCode());
        var preview=body(post(b,previewRoute,data,csrf,null),201);
        assertEquals(preview,body(get(b,previewRoute+"/"+preview.path("previewId").asText()),200));
        assertEquals(404,get(b,previewRoute+"/"+preview.path("previewId").asText(),UUID.randomUUID()).statusCode());
        var r=preview.path("result");assertEquals("OWNER_UPLOADED_UNVERIFIED",r.path("sourceTrust").asText());assertEquals("OWNER_EXPORTED_TOP_ROWS_UNKNOWN",r.path("coverage").asText());
        assertEquals("gsc-query-csv-v1",r.path("normalizerRevision").asText());assertEquals("PROPERTY_LEVEL_ONLY",r.path("attribution").asText());assertEquals("America/Los_Angeles",r.path("timezone").asText());
        assertFalse(r.has("pageEqualsSha256"));assertEquals(FixtureRegistry.sha(file),r.path("rawFileSha256").asText());
        assertFalse(r.path("populationCoverageKnown").asBoolean());assertFalse(r.path("authorizesMetricPass").asBoolean());assertEquals(3,r.path("rowCount").asInt());
        var rows=r.path("rows");assertEquals(FixtureRegistry.sha("raw secret query".getBytes(StandardCharsets.UTF_8)),rows.get(0).path("querySha256").asText());
        assertTrue(rows.get(0).path("n07Candidate").asBoolean());assertFalse(rows.get(1).path("n07Candidate").asBoolean());assertFalse(rows.get(2).path("n07Candidate").asBoolean());
        assertFalse(rows.get(0).has("urlSha256"));assertEquals(4,rows.get(1).path("zeroEncoded").size());
        for(String metric:List.of("clicks","impressions","ctr","position")){assertTrue(rows.get(1).get(metric).isNull());assertTrue(rows.get(2).get(metric).isNull());}
        assertFalse(preview.toString().contains("raw secret query"));assertFalse(preview.toString().contains("Top queries"));
        var db=app.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var tx=new org.springframework.transaction.support.TransactionTemplate(app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        String persisted=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            return db.queryForObject("SELECT receipt::text FROM s3_gsc_query_preview WHERE workspace_id=? AND project_id=? AND id=?",String.class,WS,id,UUID.fromString(preview.path("previewId").asText()));});
        assertNotNull(persisted);assertTrue(persisted.contains(FixtureRegistry.sha(file)));for(String forbidden:List.of("raw secret query","Top queries","fileBase64"))assertFalse(persisted.contains(forbidden));
        assertEquals(0,body(get(b,imports),200).path("total").asInt());assertEquals(0,body(get(b,route+"/gsc-page-imports"),200).path("total").asInt());
        String key=UUID.randomUUID().toString();var commit=confirmation(preview);
        assertEquals(403,post(b,imports,commit,null,key).statusCode());assertEquals(400,post(b,imports,commit.deepCopy().put("confirmOwnerUpload",false),csrf,key).statusCode());
        var confirmed=body(post(b,imports,commit,csrf,key),201);assertEquals("COMPLETED",confirmed.path("status").asText());assertEquals(r,confirmed.path("result"));
        assertEquals(confirmed,body(get(b,imports+"/"+confirmed.path("importId").asText()),200));assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));
        assertEquals("GSC_QUERY_PREVIEW_ALREADY_CONFIRMED",body(post(b,imports,commit,csrf,UUID.randomUUID().toString()),409).path("code").asText());
        var image=input(cfg,file);image.put("searchType","IMAGE");var img=body(post(b,previewRoute,image,csrf,null),201);
        assertFalse(img.path("result").path("rows").get(0).path("n07Candidate").asBoolean());
        var empty=body(post(b,previewRoute,input(cfg,csv("")),csrf,null),201);assertEquals(0,empty.path("result").path("rowCount").asInt());
        assertEquals("IDEMPOTENCY_CONFLICT",body(post(b,imports,confirmation(empty),csrf,key),409).path("code").asText());
        var change=J.createObjectNode().put("expectedVersionId",cfg.toString());var newCfg=((ObjectNode)project.path("config")).deepCopy().put("maxPages",101);change.set("config",newCfg);
        body(post(b,route+"/config-versions",change,csrf,null),201);
        assertEquals("GSC_QUERY_PREVIEW_STALE",body(post(b,imports,confirmation(empty),csrf,UUID.randomUUID().toString()),409).path("code").asText());
        assertEquals("GSC_QUERY_PREVIEW_STALE",body(post(b,previewRoute,data,csrf,null),409).path("code").asText());
        assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));assertEquals(1,body(get(b,imports),200).path("total").asInt());
    }
    @Test void validLargeQueryUploadRemainsBounded(){
        try{
            var b=client();String csrf=login(b);
            var project=body(post(b,"/api/v1/projects",J.readTree("""
                {"name":"Large query upload fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":1000,"maxDepth":4}}
                """),csrf,null),201);
            UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
            var data=new StringBuilder();for(int i=0;i<850;i++)data.append("query").append(i).append(" ").append("A".repeat(1000)).append(",1,2,50%,4\n");
            byte[] file=csv(data.toString());assertTrue(file.length>786432&&file.length<=GscUploadBody.MAX_FILE_BYTES);
            var preview=body(post(b,"/api/v1/projects/"+id+"/gsc-query-import-previews",input(cfg,file),csrf,null),201);
            assertEquals(850,preview.path("result").path("rowCount").asInt());assertFalse(preview.toString().contains("A".repeat(100)));
        }catch(Exception e){throw new AssertionError(e);}
    }
}

