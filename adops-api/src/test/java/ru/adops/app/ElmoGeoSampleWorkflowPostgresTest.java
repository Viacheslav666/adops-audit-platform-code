package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.app.connector.elmo.ElmoWorkflowFixture;
import javax.sql.DataSource;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual restricted PG + signed local OIDC HTTP + pure V016 stored fixtures. No Elmo provider socket or secret. */
class ElmoGeoSampleWorkflowPostgresTest {
    private static final String PW="geo-http-fixture-role-password";
    private final UUID ws=UUID.randomUUID(),unlisted=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID(),connectorId=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper();
    private PostgreSQLContainer<?> pg;private ConfigurableApplicationContext app;private MockOidcIssuer issuer;private PGSimpleDataSource migrator;
    private JdbcTemplate runtime;private TransactionTemplate tx;private ElmoImportRepository imports;private ElmoConnector.Binding binding;
    private String actor,digest,origin;
    @BeforeEach void start()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        String stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");
        execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        String catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString();
        StagingMigration.migrate(stage,PW,catalog);
        migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        issuer=new MockOidcIssuer();actor=OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER);
        provision(ws,actor,"OWNER");provision(ws,OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.VIEWER),"VIEWER");provision(unlisted,actor,"OWNER");
        var data=source(stage,"adops_runtime",PW);runtime=new JdbcTemplate(data);var tm=new DataSourceTransactionManager(data);tx=new TransactionTemplate(tm);
        in(()->{
            runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Geo sample')",ws,p);
            runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);
            runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;
        });
        binding=new ElmoConnector.Binding(ws,p,connectorId,URI.create("https://elmo.example.com:8443"),"fixture-ref",ElmoConnector.VERSION,
            "org1","brand1",ElmoWorkflowFixture.promptId(),"example.com");
        String pin="93.184.216.34";digest=ElmoGate.digest(binding,pin);imports=new ElmoImportRepository(runtime,json,tm);
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        origin="http://127.0.0.1:"+port;
        app=new SpringApplicationBuilder(AdopsApplication.class).run(
            "--spring.profiles.active=staging,oidc-local-lab","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+stage,"--SPRING_DATASOURCE_USERNAME=adops_runtime","--SPRING_DATASOURCE_PASSWORD="+PW,
            "--ADOPS_STAGING_WORKSPACE_IDS="+ws,"--ADOPS_OIDC_ISSUER_URI="+issuer.issuer(),"--ADOPS_OIDC_CLIENT_ID="+MockOidcIssuer.CLIENT,
            "--ADOPS_OIDC_CLIENT_SECRET="+MockOidcIssuer.SECRET,"--ADOPS_PUBLIC_BASE_URL="+origin,"--ADOPS_CATALOG_PATH="+catalog,
            "--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_ELMO_ENABLED=false","--ADOPS_ELMO_WORKER_ENABLED=false","--ADOPS_ELMO_EGRESS_APPROVED=false",
            "--ADOPS_ELMO_WORKSPACE_ID="+ws,"--ADOPS_ELMO_PROJECT_ID="+p,"--ADOPS_ELMO_CONNECTOR_ID="+connectorId,
            "--ADOPS_ELMO_ORIGIN="+binding.origin(),"--ADOPS_ELMO_CREDENTIAL_REF="+binding.credentialRef(),"--ADOPS_ELMO_PIN="+pin,
            "--ADOPS_ELMO_PROVIDER_ORGANIZATION_ID="+binding.providerOrganizationId(),"--ADOPS_ELMO_PROVIDER_BRAND_ID="+binding.providerBrandId(),
            "--ADOPS_ELMO_PROVIDER_PROMPT_ID="+binding.providerPromptId(),"--ADOPS_ELMO_EXPECTED_DOMAIN="+binding.expectedDomain(),
            "--spring.main.banner-mode=off","--logging.level.root=WARN");
    }
    @AfterEach void stop(){if(app!=null)app.close();if(issuer!=null)issuer.close();if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
    private void provision(UUID workspace,String who,String role)throws Exception{
        var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+who+"'")
            .replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Geo fixture'").replace("\\gset",";");
        execute(migrator,pre);
    }
    private <T>T in(java.util.function.Supplier<T> action){return tx.execute(t->{runtime.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return action.get();});}
    private int count(String table){return in(()->runtime.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private UUID store(UUID providerRun,boolean mention,boolean text){
        var queued=imports.create(binding,digest,actor,providerRun,UUID.randomUUID().toString(),cfg,binding.providerOrganizationId(),binding.providerBrandId(),binding.providerPromptId(),binding.expectedDomain(),digest);
        var claim=imports.claim(binding,digest).orElseThrow();
        var connector=new ElmoConnector(binding,request->{
            var intent=imports.reserveRead(claim,binding,digest,request);assertTrue(intent.allowed());assertTrue(intent.newlyIssued());
            var fixture=ElmoWorkflowFixture.response(request);
            String body=new String(fixture.body(),StandardCharsets.UTF_8);
            if(request.endpoint()==ElmoConnector.Endpoint.RUN){
                body=body.replace(ElmoWorkflowFixture.runId().toString(),providerRun.toString());
                if(!mention)body=body.replace("\"brandMentioned\":true","\"brandMentioned\":false").replace("https://example.com/a?secret","https://other.invalid/a?secret").replace("\"domain\":\"example.com\"","\"domain\":\"other.invalid\"");
                if(!text)body=body.replace("\"SECRET_ANSWER\"","null");
            }
            byte[] raw=body.getBytes(StandardCharsets.UTF_8);Instant fetched=Instant.now().truncatedTo(ChronoUnit.MICROS);
            assertTrue(imports.completeRead(claim,intent.intentId(),binding,digest,"COMPLETE",FixtureRegistry.sha(raw),raw.length,fetched));return new ElmoConnector.Reply(200,"application/json",null,raw,fetched);
        },Clock.systemUTC());
        var receipt=connector.importExisting(new ElmoConnector.Request(ws,p,binding.connectorId(),queued.id(),providerRun));
        assertTrue(imports.finish(claim,binding,digest,receipt));return queued.id();
    }

    private record Browser(HttpClient http,CookieManager cookies){}
    private Browser browser(){var c=new CookieManager(null,CookiePolicy.ACCEPT_ALL);return new Browser(HttpClient.newBuilder().cookieHandler(c)
        .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build(),c);}
    private HttpResponse<String> get(Browser b,String path,UUID workspace)throws Exception{
        var req=HttpRequest.newBuilder(URI.create(path.startsWith("http://")?path:origin+path)).GET().timeout(Duration.ofSeconds(10));
        if(workspace!=null)req.header("X-Workspace-Id",workspace.toString());
        return b.http().send(req.build(),HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> post(Browser b,String path,String body,String csrf,UUID workspace,String idem)throws Exception{
        var req=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10)).header("Content-Type","application/json");
        if(csrf!=null)req.header("X-CSRF-TOKEN",csrf);if(workspace!=null)req.header("X-Workspace-Id",workspace.toString());if(idem!=null)req.header("Idempotency-Key",idem);
        return b.http().send(req.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static String location(HttpResponse<String> r){return r.headers().firstValue("location").orElseThrow();}
    private JsonNode body(HttpResponse<String> r)throws Exception{return json.readTree(r.body());}
    private String route(){return "/api/v1/projects/"+p;}
    private String login(Browser b,String subject)throws Exception{
        issuer.subject(subject);
        var login=get(b,"/login",null);assertEquals(302,login.statusCode());assertEquals("/oauth2/authorization/adops",location(login));
        var redirect=get(b,location(login),null);assertEquals(302,redirect.statusCode());var uri=URI.create(location(redirect));
        assertEquals(URI.create(issuer.issuer()).getAuthority(),uri.getAuthority());var q=MockOidcIssuer.form(uri.getRawQuery());
        assertEquals(origin+"/login/oauth2/code/adops",q.get("redirect_uri"));assertEquals("S256",q.get("code_challenge_method"));assertNotNull(q.get("nonce"));assertNotNull(q.get("state"));
        var result=get(b,uri.toString(),null);assertEquals(302,result.statusCode());assertTrue(location(result).startsWith(origin+"/login/oauth2/code/adops?"));
        var callback=get(b,location(result),null);assertEquals(302,callback.statusCode());assertEquals("/",location(callback));
        var csrf=get(b,"/api/v1/csrf",null);assertEquals(200,csrf.statusCode());String token=body(csrf).path("token").asText();assertFalse(token.isBlank());return token;
    }
    @Test void signedOwnerViewerAndExactNoProviderHistoricalReplay()throws Exception{
        UUID a=store(ElmoWorkflowFixture.runId(),true,true),b=store(UUID.randomUUID(),false,true);
        int intents=count("s3_elmo_intent"),responses=count("s3_elmo_response");assertEquals(8,intents);assertEquals(8,responses);
        Browser owner=browser(),viewer=browser();String csrf=login(owner,MockOidcIssuer.OWNER),viewerCsrf=login(viewer,MockOidcIssuer.VIEWER);
        var c=get(owner,route()+"/geo-sample-candidates?limit=1",ws);assertEquals(200,c.statusCode());assertEquals("no-store",c.headers().firstValue("cache-control").orElseThrow());
        var first=body(c);assertTrue(first.path("available").asBoolean(),first.path("blockers").toString());assertEquals(1,first.path("items").size());
        var next=body(get(owner,route()+"/geo-sample-candidates?limit=1&afterId="+first.path("nextAfterId").asText(),ws));
        assertEquals(1,next.path("items").size());assertTrue(next.path("nextAfterId").isNull());
        assertEquals(Set.of(a.toString(),b.toString()),Set.of(first.path("items").get(0).path("importId").asText(),next.path("items").get(0).path("importId").asText()));
        assertEquals(403,get(viewer,route()+"/geo-sample-candidates",ws).statusCode());assertEquals(404,get(owner,route()+"/geo-sample-candidates",unlisted).statusCode());
        var selection=json.createObjectNode().put("configVersionId",cfg.toString()).put("connectorId",connectorId.toString()).put("bindingRevision",digest)
            .put("windowStart","2026-12-22T12:00:00Z").put("windowEnd","2026-12-22T12:01:00Z");
        selection.putObject("declarations").put("expectedPromptId",binding.providerPromptId().toString()).putNull("declaredPromptTextSha256").putNull("declaredLanguage").putNull("declaredBrandDictionarySha256");
        var cell=selection.putArray("cells").addObject();cell.putObject("key").put("model","chatgpt").put("provider","openai-api").put("country","US").put("webSearchEnabled",true);
        cell.put("expectedCount",3).putArray("selectedImportIds").add(a.toString()).add(b.toString());
        String req=selection.toString();
        assertEquals(403,post(owner,route()+"/geo-sample-plans",req,null,ws,null).statusCode());
        assertEquals(403,post(viewer,route()+"/geo-sample-plans",req,viewerCsrf,ws,null).statusCode());
        assertEquals(400,post(owner,route()+"/geo-sample-plans",req.replace("\"expectedCount\":3","\"expectedCount\":3,\"expectedCount\":2"),csrf,ws,null).statusCode());
        assertEquals(0,count("s6_geo_sample_plan"));
        var response=post(owner,route()+"/geo-sample-plans",req,csrf,ws,null);assertEquals(200,response.statusCode(),body(response).path("code").asText());var plan=body(response);
        assertEquals("PARTIAL",plan.path("result").path("metric").path("verdict").asText());assertFalse(plan.path("authorizesMetricPass").asBoolean());
        assertEquals(1,plan.path("result").path("cells").get(0).path("observedMentionRate").path("numerator").intValue());
        assertEquals(2,plan.path("result").path("cells").get(0).path("observedMentionRate").path("denominator").intValue());
        String planId=plan.path("planId").asText();assertEquals(plan,body(get(owner,route()+"/geo-sample-plans/"+planId,ws)));
        assertNotEquals(200,get(viewer,route()+"/geo-sample-plans/"+planId,ws).statusCode());
        String register=json.createObjectNode().put("planId",planId).put("planSha256",plan.path("planSha256").asText()).put("confirmStoredGeoSample",true).toString();
        String key="fixture-geo-sample-key-001";
        assertEquals(403,post(viewer,route()+"/geo-samples",register,viewerCsrf,ws,key).statusCode());
        response=post(owner,route()+"/geo-samples",register,csrf,ws,key);assertEquals(200,response.statusCode(),body(response).path("code").asText());
        var sample=body(response);String id=sample.path("sampleId").asText();assertFalse(id.isBlank());assertEquals(1,count("s6_geo_sample"));
        assertEquals(sample,body(post(owner,route()+"/geo-samples",register,csrf,ws,key)));
        var history=body(get(viewer,route()+"/geo-samples",ws));assertEquals(1,history.path("total").intValue());assertEquals(sample,history.path("items").get(0));
        var detail=body(get(viewer,route()+"/geo-samples/"+id,ws));assertEquals(plan.path("result"),detail.path("result"));
        assertFalse(detail.toString().contains("SECRET_ANSWER"));assertFalse(detail.toString().contains("example.com"));
        assertEquals(intents,count("s3_elmo_intent"));assertEquals(responses,count("s3_elmo_response"));assertEquals(2,count("s3_elmo_result"));
    }
}
