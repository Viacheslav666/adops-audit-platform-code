package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual PostgreSQL role bootstrap, one-shot migration and real HTTP OAuth2/OIDC code+PKCE against local mock only. */
class StagingOidcWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;private static MockOidcIssuer issuer;
    private static String origin,stageUrl,catalogPath,clusterUrl,clusterUser,clusterPassword;private static UUID workspace=UUID.randomUUID(),unlisted=UUID.randomUUID();private static Path scripts;
    private static final String PW="fixture-only-role-password";private static final ObjectMapper json=new ObjectMapper();
    @BeforeAll static void start()throws Exception{
        scripts=Path.of("..","infra","staging");assertTrue(Files.isRegularFile(scripts.resolve("bootstrap-roles.sql")));
        Path catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(catalog),"Exact checked-in catalog required");
        String url=System.getProperty("adops.s5a.oidc.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/postgres"))throw new IllegalArgumentException("Dedicated loopback fixture cluster required");a="postgres";p="";}
        clusterUrl=url;clusterUser=a;clusterPassword=p;var cluster=source(url,a,p);var admin=new JdbcTemplate(cluster);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM pg_database WHERE datname NOT IN ('postgres','template0','template1')",Integer.class));
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        // Testcontainers URL may append a JDBC query; migrate-only CLI accepts exact dedicated URL.
        String stage=url.replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");
        stageUrl=stage;catalogPath=catalog.toString();execute(source(stage,a,p),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,catalog.toString());
        var migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        issuer=new MockOidcIssuer();
        provision(migrator,workspace,OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER),"OWNER","Provisioned owner workspace");
        provision(migrator,workspace,OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.VIEWER),"VIEWER","");
        provision(migrator,unlisted,OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER),"OWNER","Unlisted workspace");
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        origin="http://127.0.0.1:"+port;
        app=startApp(stage,port,origin,catalog.toString());
    }
    private static ConfigurableApplicationContext startApp(String stage,int port,String base,String catalog){
        return new SpringApplicationBuilder(AdopsApplication.class).run(
            "--spring.profiles.active=staging,oidc-local-lab","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+stage,"--SPRING_DATASOURCE_USERNAME=adops_runtime","--SPRING_DATASOURCE_PASSWORD="+PW,
            "--ADOPS_STAGING_WORKSPACE_IDS="+workspace,"--ADOPS_OIDC_ISSUER_URI="+issuer.issuer(),
            "--ADOPS_OIDC_CLIENT_ID="+MockOidcIssuer.CLIENT,"--ADOPS_OIDC_CLIENT_SECRET="+MockOidcIssuer.SECRET,
            "--ADOPS_PUBLIC_BASE_URL="+base,"--ADOPS_CATALOG_PATH="+catalog,
            "--ADOPS_PLAN_WORKER_ENABLED=true","--ADOPS_PLAN_WORKER_DELAY_MS=50","--spring.main.banner-mode=off","--logging.level.root=WARN");
    }
    @AfterAll static void stop(){if(app!=null)app.close();if(issuer!=null)issuer.close();if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String u,String p){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(p);return ds;}
    private static String read(String name)throws Exception{return Files.readString(scripts.resolve(name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static void execute(PGSimpleDataSource ds,String sql)throws Exception{try(var c=ds.getConnection();var s=c.createStatement()){s.execute(sql);}}
    private static String quote(String s){return "'"+s.replace("'","''")+"'";}
    private static void provision(PGSimpleDataSource ds,UUID ws,String principal,String role,String name)throws Exception{
        execute(ds,read("preprovision.sql").replace(" :'workspace_id'"," "+quote(ws.toString())).replace(" :'principal'"," "+quote(principal)).replace(" :'role'"," "+quote(role)).replace(" :'workspace_name'"," "+quote(name)).replace("\\gset",";"));
    }
    private record Browser(HttpClient http,CookieManager cookies){}
    private static Browser browser(){var c=new CookieManager(null,CookiePolicy.ACCEPT_ALL);return new Browser(HttpClient.newBuilder().cookieHandler(c).followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build(),c);}
    private static HttpResponse<String> get(Browser b,String path)throws Exception{return b.http().send(HttpRequest.newBuilder(URI.create(path.startsWith("http://")?path:origin+path)).GET().timeout(Duration.ofSeconds(10)).build(),HttpResponse.BodyHandlers.ofString());}
    private static HttpResponse<String> post(Browser b,String path,String body,String csrf,UUID ws,String idem)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10)).header("Content-Type","application/json");
        if(csrf!=null)r.header("X-CSRF-TOKEN",csrf);if(ws!=null)r.header("X-Workspace-Id",ws.toString());if(idem!=null)r.header("Idempotency-Key",idem);
        return b.http().send(r.POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static String loc(HttpResponse<String> r){return r.headers().firstValue("location").orElseThrow();}
    private static JsonNode body(HttpResponse<String> r){try{return json.readTree(r.body());}catch(Exception e){throw new AssertionError(r.statusCode()+" expected JSON");}}
    private static HttpResponse<String> login(Browser b,String sub,boolean badNonce,boolean badAudience,boolean badState)throws Exception{
        issuer.subject(sub);if(badNonce)issuer.wrongNonce();if(badAudience)issuer.wrongAudience();
        var login=get(b,"/login");assertEquals(302,login.statusCode());assertEquals("/oauth2/authorization/adops",loc(login));
        var redirect=get(b,loc(login));assertEquals(302,redirect.statusCode());var uri=URI.create(loc(redirect));assertEquals(URI.create(issuer.issuer()).getAuthority(),uri.getAuthority());
        var q=MockOidcIssuer.form(uri.getRawQuery());assertEquals(origin+"/login/oauth2/code/adops",q.get("redirect_uri"));assertNotNull(q.get("nonce"));assertNotNull(q.get("state"));assertEquals("S256",q.get("code_challenge_method"));assertNotNull(q.get("code_challenge"));
        String before=b.cookies().getCookieStore().getCookies().stream().filter(c->c.getName().equals("JSESSIONID")).map(HttpCookie::getValue).findFirst().orElseThrow();
        var response=get(b,uri.toString());assertEquals(302,response.statusCode());String callback=loc(response);
        assertTrue(callback.startsWith(origin+"/login/oauth2/code/adops?"));
        if(badState)callback=callback.replaceFirst("state=[^&]+","state=tampered");
        var result=get(b,callback);if(loc(result).equals("/")){String after=b.cookies().getCookieStore().getCookies().stream().filter(c->c.getName().equals("JSESSIONID")).map(HttpCookie::getValue).findFirst().orElseThrow();assertNotEquals(before,after,"Session fixation protection");}return result;
    }
    @Test void ownerCodePkceSessionWorkspaceCsrfPlanOnlyAndLogout()throws Exception{
        var b=browser();assertEquals(401,get(b,"/api/v1/me").statusCode());
        var auth=login(b,MockOidcIssuer.OWNER,false,false,false);assertEquals(302,auth.statusCode());assertEquals("/",loc(auth));
        var me=body(get(b,"/api/v1/me"));assertEquals(OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER),me.path("username").asText());assertEquals("OWNER",me.path("roles").get(0).asText());assertFalse(me.toString().contains("same-email"));
        var workspaces=body(get(b,"/api/v1/workspaces"));assertEquals(1,workspaces.path("total").asInt());assertEquals(workspace.toString(),workspaces.path("items").get(0).path("id").asText());
        var denied=b.http().send(HttpRequest.newBuilder(URI.create(origin+"/api/v1/projects")).header("X-Workspace-Id",unlisted.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(404,denied.statusCode());
        String create="{\"name\":\"Provisioned staging project\",\"config\":{\"siteUrl\":\"https://example.com/\",\"market\":\"US\",\"language\":\"en\",\"device\":\"DESKTOP\",\"timezone\":\"UTC\",\"maxPages\":10,\"maxDepth\":2}}";
        assertEquals(403,post(b,"/api/v1/projects",create,null,workspace,null).statusCode());
        String csrf=body(get(b,"/api/v1/csrf")).path("token").asText();assertFalse(csrf.isBlank());
        var projectResponse=post(b,"/api/v1/projects",create,csrf,workspace,null);assertEquals(201,projectResponse.statusCode());var project=body(projectResponse);
        String route="/api/v1/projects/"+project.path("id").asText();
        String planReq="{\"configVersionId\":\""+project.path("configVersionId").asText()+"\",\"ruleIds\":[\"M-08\"],\"executionMode\":\"PLAN_ONLY\"}";
        var preview=post(b,route+"/run-plans",planReq,csrf,workspace,null);assertEquals(200,preview.statusCode());var plan=body(preview);
        var launch=post(b,route+"/runs","{\"planId\":\""+plan.path("planId").asText()+"\",\"planHash\":\""+plan.path("planHash").asText()+"\"}",csrf,workspace,UUID.randomUUID().toString());assertEquals(202,launch.statusCode());
        String runId=body(launch).path("runId").asText();JsonNode run=null;
        for(int i=0;i<80;i++){var r=b.http().send(HttpRequest.newBuilder(URI.create(origin+route+"/runs/"+runId)).header("X-Workspace-Id",workspace.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(200,r.statusCode());run=body(r);if("COMPLETED_PARTIAL".equals(run.path("status").asText()))break;Thread.sleep(100);}
        assertNotNull(run);assertEquals("COMPLETED_PARTIAL",run.path("status").asText());assertEquals(0,run.path("informative").asInt());assertEquals(1,run.path("verdictCounts").path("NO_DATA").asInt());
        assertEquals(302,post(b,"/logout","{}",csrf,null,null).statusCode());assertEquals(401,get(b,"/api/v1/me").statusCode());
    }
    @Test void unknownAndTamperedStateNonceAudienceRejectedNoEmailFallback()throws Exception{
        for(int i=0;i<4;i++){var b=browser();var response=login(b,i==0?MockOidcIssuer.UNKNOWN:MockOidcIssuer.OWNER,i==2,i==3,i==1);
            assertEquals(302,response.statusCode());assertEquals("/?login=denied",loc(response));assertEquals(401,get(b,"/api/v1/me").statusCode());}
    }
    @Test void unsafeDatabaseFailsBeforeIssuerDiscoveryOrApiTraffic()throws Exception{
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        int before=issuer.discoveryCalls.get();String wrong=stageUrl.replace("/adops_staging","/postgres");
        assertThrows(RuntimeException.class,()->{try(var invalid=startApp(wrong,port,"http://127.0.0.1:"+port,catalogPath)){fail("Unsafe database unexpectedly started");}});
        assertEquals(before,issuer.discoveryCalls.get(),"Must verify role/catalog before issuer discovery");
        assertThrows(java.io.IOException.class,()->get(browser(),"http://127.0.0.1:"+port+"/api/v1/me"));
    }
    @Test void unchangedDevFormLoginRelativeRedirectAndBootstrapWorkspace()throws Exception{
        var admin=new JdbcTemplate(source(clusterUrl,clusterUser,clusterPassword));admin.execute("CREATE DATABASE adops_dev_fixture");
        String url=clusterUrl.replaceFirst("/postgres(?:\\?.*)?$","/adops_dev_fixture");
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        String base="http://127.0.0.1:"+port,username="explicit-dev-fixture",password="fixture-dev-password";
        try(var dev=new SpringApplicationBuilder(AdopsApplication.class).run("--spring.profiles.active=test","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+url,"--SPRING_DATASOURCE_USERNAME="+clusterUser,"--SPRING_DATASOURCE_PASSWORD="+clusterPassword,
            "--ADOPS_DEV_USERNAME="+username,"--ADOPS_DEV_PASSWORD="+password,"--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_CATALOG_PATH="+catalogPath,
            "--spring.main.banner-mode=off","--logging.level.root=WARN")){
            var b=browser();assertEquals(401,get(b,base+"/api/v1/me").statusCode());var login=get(b,base+"/login");assertEquals(200,login.statusCode());
            var match=java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(login.body());assertTrue(match.find());
            String form="username="+username+"&password="+password+"&_csrf="+URLEncoder.encode(match.group(1),StandardCharsets.UTF_8);
            var auth=b.http().send(HttpRequest.newBuilder(URI.create(base+"/login")).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(302,auth.statusCode());assertEquals("/",loc(auth));var me=body(get(b,base+"/api/v1/me"));assertEquals(username,me.path("username").asText());
            var ws=body(get(b,base+"/api/v1/workspaces"));assertEquals(PlanOnlyService.workspaceFor(username).toString(),ws.path("items").get(0).path("id").asText());
            var rejected=b.http().send(HttpRequest.newBuilder(URI.create(base+"/logout")).POST(HttpRequest.BodyPublishers.noBody()).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(403,rejected.statusCode());assertEquals(200,get(b,base+"/api/v1/me").statusCode());
            String csrf=body(get(b,base+"/api/v1/csrf")).path("token").asText();
            var logout=b.http().send(HttpRequest.newBuilder(URI.create(base+"/logout")).header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("_csrf="+URLEncoder.encode(csrf,StandardCharsets.UTF_8))).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(302,logout.statusCode());assertEquals("/",loc(logout));assertEquals(401,get(b,base+"/api/v1/me").statusCode());
        }
    }
    @Test void explicitlyProvisionedViewerCannotMutate()throws Exception{
        var b=browser();assertEquals("/",loc(login(b,MockOidcIssuer.VIEWER,false,false,false)));
        var me=body(get(b,"/api/v1/me"));assertEquals("VIEWER",me.path("roles").get(0).asText());
        String csrf=body(get(b,"/api/v1/csrf")).path("token").asText();assertEquals(403,post(b,"/api/v1/projects","{}",csrf,workspace,null).statusCode());
    }
}
