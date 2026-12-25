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
class GscPageImportWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;
    private static final String USER="gsc-upload-fixture-owner",PASSWORD="fixture-owner-password";
    private static final UUID WS=PlanOnlyService.workspaceFor(USER);
    private static final ObjectMapper J=new ObjectMapper();
    private static String base;
    @BeforeAll static void start()throws Exception{
        String u=System.getProperty("adops.s3f.workflow.pg.url"),a,p;
        if(u==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("adops_s3f_workflow_test");pg.start();u=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!u.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3f_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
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
    @Test void validBase64LargerThanLegacyProxyBodyLimitRemainsBounded()throws Exception{
        var b=client();String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Large bounded GSC upload fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":1000,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
        var data=new StringBuilder();for(int i=0;i<850;i++)data.append("https://example.com/page").append(i).append("?q=").append("A".repeat(1000)).append(",1,2,50%,1\n");
        byte[] file=csv(data.toString());assertTrue(file.length>786432&&file.length<=GscUploadBody.MAX_FILE_BYTES);
        var input=input(cfg,file);assertTrue(input.path("fileBase64").asText().length()>1_048_576);
        var preview=body(post(b,"/api/v1/projects/"+id+"/gsc-page-import-previews",input,csrf,null),201);
        assertEquals(850,preview.path("result").path("rowCount").asInt());assertEquals(FixtureRegistry.sha(file),preview.path("result").path("rawFileSha256").asText());
        assertFalse(preview.toString().contains("A".repeat(100)));
    }
    @Test void ownerReviewConfirmReplayStaleAndZeroCoverageUnverified()throws Exception{
        var b=client();assertEquals(401,get(b,"/api/v1/me").statusCode());String csrf=login(b);
        var project=body(post(b,"/api/v1/projects",J.readTree("""
            {"name":"Manual GSC fixture","config":{"siteUrl":"https://example.com/","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """),csrf,null),201);
        UUID id=UUID.fromString(project.path("id").asText()),cfg=UUID.fromString(project.path("configVersionId").asText());
        String route="/api/v1/projects/"+id,previewRoute=route+"/gsc-page-import-previews",imports=route+"/gsc-page-imports";
        byte[] file=csv("https://example.com/a?token=RAW_SECRET,10,100,10%,5\nhttps://example.com/b,0,0,0%,0\nhttps://example.com/c,~,-,,~\n");
        var data=input(cfg,file);
        assertEquals(403,post(b,previewRoute,data,null,null).statusCode());
        var wrong=data.deepCopy();wrong.put("filename","../malicious.csv");
        assertEquals(400,post(b,previewRoute,wrong,csrf,null).statusCode());
        assertEquals(400,raw(b,previewRoute,J.writeValueAsString(data).replaceFirst("\\{","{\"locale\":\"RU\","),csrf,null).statusCode());
        var over=input(cfg,new byte[GscUploadBody.MAX_FILE_BYTES+1]);
        assertEquals(413,post(b,previewRoute,over,csrf,null).statusCode());
        assertEquals(413,raw(b,previewRoute,"x".repeat(GscUploadBody.MAX_REQUEST_BYTES+1),csrf,null).statusCode());
        var bad=input(cfg,csv("https://other.invalid/private,1,2,50%,1\n"));
        assertEquals(400,post(b,previewRoute,bad,csrf,null).statusCode());
        var preview=body(post(b,previewRoute,data,csrf,null),201);
        assertEquals(preview,body(get(b,previewRoute+"/"+preview.path("previewId").asText()),200));
        assertEquals(404,get(b,previewRoute+"/"+preview.path("previewId").asText(),UUID.randomUUID()).statusCode());
        var r=preview.path("result");assertEquals("OWNER_UPLOADED_UNVERIFIED",r.path("sourceTrust").asText());assertEquals("OWNER_EXPORTED_TOP_ROWS_UNKNOWN",r.path("coverage").asText());
        assertEquals("gsc-page-csv-v1",r.path("normalizerRevision").asText());assertEquals("America/Los_Angeles",r.path("timezone").asText());
        assertEquals("URL_PREFIX",r.path("propertyKind").asText());assertEquals(FixtureRegistry.sha(file),r.path("rawFileSha256").asText());
        assertEquals(file.length,r.path("rawFileBytes").asInt());assertFalse(r.path("populationCoverageKnown").asBoolean());assertFalse(r.path("authorizesMetricPass").asBoolean());
        assertEquals(3,r.path("rowCount").asInt());var rows=r.path("rows");
        assertEquals(10,rows.get(0).path("clicks").asLong());assertEquals(100,rows.get(0).path("impressions").asLong());assertEquals(0.1,rows.get(0).path("ctr").asDouble(),1e-10);
        assertEquals(1,rows.get(0).path("ordinal").asInt());assertEquals(4,rows.get(1).path("zeroEncoded").size());
        for(String metric:List.of("clicks","impressions","ctr","position")){assertTrue(rows.get(1).get(metric).isNull());assertTrue(rows.get(2).get(metric).isNull());}
        assertEquals(0,rows.get(2).path("zeroEncoded").size());assertFalse(preview.toString().contains("RAW_SECRET"));assertFalse(preview.toString().contains("Top pages"));
        var db=app.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var tx=new org.springframework.transaction.support.TransactionTemplate(app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
        String persisted=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            return db.queryForObject("SELECT receipt::text FROM s3_gsc_page_preview WHERE workspace_id=? AND project_id=? AND id=?",String.class,WS,id,UUID.fromString(preview.path("previewId").asText()));});
        assertNotNull(persisted);assertTrue(persisted.contains(FixtureRegistry.sha(file)));
        for(String forbidden:List.of("RAW_SECRET","Top pages","fileBase64","https://example.com/a"))assertFalse(persisted.contains(forbidden));
        assertEquals(0,body(get(b,imports),200).path("total").asInt());
        String key=UUID.randomUUID().toString();var commit=confirmation(preview);
        assertEquals(403,post(b,imports,commit,null,key).statusCode());var no=commit.deepCopy().put("confirmOwnerUpload",false);assertEquals(400,post(b,imports,no,csrf,key).statusCode());
        var confirmed=body(post(b,imports,commit,csrf,key),201);assertEquals("COMPLETED",confirmed.path("status").asText());assertEquals(r,confirmed.path("result"));
        assertEquals(confirmed,body(get(b,imports+"/"+confirmed.path("importId").asText()),200));assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));
        assertEquals("GSC_PREVIEW_ALREADY_CONFIRMED",body(post(b,imports,commit,csrf,UUID.randomUUID().toString()),409).path("code").asText());
        var empty=body(post(b,previewRoute,input(cfg,csv("")),csrf,null),201);
        assertEquals(0,empty.path("result").path("rowCount").asInt());assertEquals("OWNER_EXPORTED_TOP_ROWS_UNKNOWN",empty.path("result").path("coverage").asText());
        assertEquals("IDEMPOTENCY_CONFLICT",body(post(b,imports,confirmation(empty),csrf,key),409).path("code").asText());
        var change=J.createObjectNode().put("expectedVersionId",cfg.toString());var newCfg=((ObjectNode)project.path("config")).deepCopy().put("maxPages",101);change.set("config",newCfg);
        body(post(b,route+"/config-versions",change,csrf,null),201);
        assertEquals("GSC_PREVIEW_STALE",body(post(b,imports,confirmation(empty),csrf,UUID.randomUUID().toString()),409).path("code").asText());
        assertEquals("GSC_PREVIEW_STALE",body(post(b,previewRoute,data,csrf,null),409).path("code").asText());
        assertEquals(confirmed,body(post(b,imports,commit,csrf,key),201));assertEquals(1,body(get(b,imports),200).path("total").asInt());
    }
}
