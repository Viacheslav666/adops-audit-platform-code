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
import java.time.*;
import ru.adops.app.connector.gsc.GscOAuthIssuerLab;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual PostgreSQL role bootstrap, one-shot migration and real HTTP OAuth2/OIDC code+PKCE against local mock only. */
class GscOAuthGrantWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;private static MockOidcIssuer issuer;
    private static String origin,stageUrl,catalogPath,clusterUrl,clusterUser,clusterPassword;
    private static UUID projectId,configId,scopeId;private static GscOAuthIssuerLab oauth;private static Path temp;private static final String PROPERTY="sc-domain:example.com";private static UUID workspace=UUID.randomUUID(),unlisted=UUID.randomUUID();private static Path scripts;
    private static final String PW="fixture-only-role-password";private static final ObjectMapper json=new ObjectMapper();
    @BeforeAll static void start()throws Exception{
        scripts=Path.of("..","infra","staging");assertTrue(Files.isRegularFile(scripts.resolve("bootstrap-roles.sql")));
        Path catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(catalog),"Exact checked-in catalog required");
        String url=System.getProperty("adops.s3j.oidc.pg.url"),a,p;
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
        var ownerSource=new AbstractDataSource(){
            @Override public Connection getConnection()throws SQLException{return setOwner(migrator.getConnection());}
            @Override public Connection getConnection(String u,String p)throws SQLException{return setOwner(migrator.getConnection(u,p));}
            private Connection setOwner(Connection c)throws SQLException{try(var q=c.createStatement()){q.execute("SET ROLE adops_owner");return c;}catch(SQLException e){c.close();throw e;}}
        };
        var jdbc=new JdbcTemplate(ownerSource);var manager=new DataSourceTransactionManager(ownerSource);var tx=new TransactionTemplate(manager);var mapper=new ObjectMapper().findAndRegisterModules();
        String actor=OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER);
        tx.executeWithoutResult(t->{
            var projects=new PlanOnlyService(jdbc,mapper);var created=projects.createProject(workspace,actor,new PlanOnlyModels.CreateProject("GSC grant fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",10,2)));
            projectId=created.id();configId=created.configVersionId();
            jdbc.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            var scopes=new DomainScopeRepository(jdbc,mapper);var claim=scopes.createClaim(workspace,projectId,actor,"example.com");
            scopes.recordFixtureProof(workspace,projectId,claim.id(),"a".repeat(64));
            var scope=scopes.createScope(workspace,projectId,actor,List.of(new DomainScopeRepository.Target("https://example.com/",claim.id(),null)));
            scopeId=scope.id();
        });
        temp=Files.createTempDirectory("adops-gsc-fixture");
        oauth=new GscOAuthIssuerLab(temp,URI.create(origin+"/oauth/gsc/callback"),PROPERTY,Clock.systemUTC());
        app=startApp(stage,port,origin,catalog.toString());
    }
    private static ConfigurableApplicationContext startApp(String stage,int port,String base,String catalog){
        return new SpringApplicationBuilder(AdopsApplication.class,FixtureConfig.class).run(
            "--spring.profiles.active=staging,oidc-local-lab","--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+stage,"--SPRING_DATASOURCE_USERNAME=adops_runtime","--SPRING_DATASOURCE_PASSWORD="+PW,
            "--ADOPS_STAGING_WORKSPACE_IDS="+workspace,"--ADOPS_OIDC_ISSUER_URI="+issuer.issuer(),
            "--ADOPS_OIDC_CLIENT_ID="+MockOidcIssuer.CLIENT,"--ADOPS_OIDC_CLIENT_SECRET="+MockOidcIssuer.SECRET,
            "--ADOPS_PUBLIC_BASE_URL="+base,"--ADOPS_CATALOG_PATH="+catalog,
            "--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_GSC_OAUTH_FIXTURE_ENABLED=true",
            "--ADOPS_GSC_OAUTH_FIXTURE_WORKSPACE_ID="+workspace,"--ADOPS_GSC_OAUTH_FIXTURE_PROJECT_ID="+projectId,
            "--ADOPS_GSC_OAUTH_FIXTURE_CONFIG_VERSION_ID="+configId,"--ADOPS_GSC_OAUTH_FIXTURE_SCOPE_VERSION_ID="+scopeId,
            "--ADOPS_GSC_OAUTH_FIXTURE_EXPECTED_DOMAIN=example.com","--ADOPS_GSC_OAUTH_FIXTURE_PROPERTY_ID="+PROPERTY,"--ADOPS_GSC_OAUTH_FIXTURE_KEY_ID=fixture-key-v1","--spring.main.banner-mode=off","--logging.level.root=WARN");
    }
    @AfterAll static void stop(){if(app!=null)app.close();if(oauth!=null)oauth.close();if(issuer!=null)issuer.close();if(pg!=null)pg.stop();}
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
    @TestConfiguration(proxyBeanMethods=false)
    static class FixtureConfig {
        @Bean GscOAuthFixtureProvider gscProvider(){return new GscOAuthLabProvider(oauth,PROPERTY);}
        @Bean GscOAuthFixtureKeys gscKeys(){
            byte[] hmac=new byte[32],aes=new byte[32];var rng=new java.security.SecureRandom();rng.nextBytes(hmac);rng.nextBytes(aes);
            return new GscOAuthFixtureKeys(){
                public String keyId(){return "fixture-key-v1";}
                public byte[] sessionHmacKey(){return hmac.clone();}
                public byte[] encryptionKey(){return aes.clone();}
            };
        }
    }
    private static String route(){return "/api/v1/projects/"+projectId;}
    private static HttpResponse<String> connection(Browser b,UUID ws)throws Exception{
        return b.http().send(HttpRequest.newBuilder(URI.create(origin+route()+"/gsc-connection")).header("X-Workspace-Id",ws.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());
    }
    private static String form(JsonNode c,String csrf){
        var values=new LinkedHashMap<String,String>();values.put("workspaceId",workspace.toString());
        for(String key:List.of("configVersionId","scopeVersionId","propertySha256","bindingRevision"))values.put(key,c.path(key).asText());
        values.put("confirmReadOnlyGrant","true");if(csrf!=null)values.put("_csrf",csrf);
        return values.entrySet().stream().map(e->e.getKey()+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
    }
    private static HttpResponse<String> authorize(Browser b,String form)throws Exception{
        return b.http().send(HttpRequest.newBuilder(URI.create(origin+route()+"/gsc-grants/authorize")).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static String providerCallback(HttpResponse<String> auth)throws Exception{
        assertEquals(303,auth.statusCode());assertEquals("no-store",auth.headers().firstValue("Cache-Control").orElseThrow());
        URI uri=URI.create(loc(auth));assertEquals(oauth.authorizeEndpoint().getAuthority(),uri.getAuthority());assertEquals("/fixture/authorize",uri.getPath());
        var reply=oauth.client().send(HttpRequest.newBuilder(uri).GET().build(),HttpResponse.BodyHandlers.ofString());assertEquals(303,reply.statusCode());
        String callback=loc(reply);assertTrue(callback.startsWith(origin+"/oauth/gsc/callback?"));return callback;
    }
    @Test void realSignedSessionLocalOAuthGrantAndNoRepeatExchange()throws Exception{
        var owner=browser();assertEquals("/",loc(login(owner,MockOidcIssuer.OWNER,false,false,false)));
        var viewer=browser();assertEquals("/",loc(login(viewer,MockOidcIssuer.VIEWER,false,false,false)));
        String ownerCsrf=body(get(owner,"/api/v1/csrf")).path("token").asText(),viewerCsrf=body(get(viewer,"/api/v1/csrf")).path("token").asText();
        var c=body(connection(owner,workspace));assertTrue(c.path("available").asBoolean());assertEquals("NOT_CONNECTED",c.path("grantStatus").asText());assertEquals("FIXTURE_ONLY",c.path("sourceTrust").asText());assertFalse(c.path("productionEligible").asBoolean());
        assertFalse(c.toString().contains(PROPERTY));assertEquals(404,connection(owner,unlisted).statusCode());
        assertEquals(403,authorize(owner,form(c,null)).statusCode());
        assertEquals(403,authorize(viewer,form(c,viewerCsrf)).statusCode());
        assertEquals(400,authorize(owner,form(c,ownerCsrf)+"&returnUrl=https%3A%2F%2Fexample.invalid").statusCode());
        assertEquals(0,oauth.authCalls());assertEquals(0,oauth.tokenCalls());
        String callback=providerCallback(authorize(owner,form(c,ownerCsrf)));
        assertEquals(401,get(browser(),callback).statusCode());
        assertEquals("/?gsc=failed",loc(get(viewer,callback)));
        assertEquals("/?gsc=failed",loc(get(owner,callback+"&state=duplicate")));
        assertEquals(0,oauth.tokenCalls());
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            var first=pool.submit(()->loc(get(owner,callback)));var second=pool.submit(()->loc(get(owner,callback)));
            assertEquals(Set.of("/?gsc=connected","/?gsc=failed"),Set.of(first.get(),second.get()));
        }finally{pool.shutdownNow();}
        assertEquals(1,oauth.tokenCalls());assertEquals(1,oauth.propertyCalls());
        assertEquals("/?gsc=failed",loc(get(owner,callback)));assertEquals(1,oauth.tokenCalls());
        var active=body(connection(owner,workspace));assertEquals("ACTIVE",active.path("grantStatus").asText());assertEquals("SITE_OWNER",active.path("permissionLevel").asText());assertFalse(active.path("productionEligible").asBoolean());
        assertFalse(active.toString().contains("refresh_token"));assertFalse(active.toString().contains("access_token"));assertFalse(active.toString().contains(PROPERTY));
        String grantId=active.path("grantId").asText();
        String disconnectPath=route()+"/gsc-grants/"+grantId+"/disconnect";
        for(String invalid:List.of("{\"confirmLocalDisconnect\":false,\"confirmLocalDisconnect\":true}","{\"confirmLocalDisconnect\":true,\"confirmLocalDisconnect\":true}",
            "{\"confirmLocalDisconnect\":true} {}","{\"confirmLocalDisconnect\":\"true\"}","{\"confirmLocalDisconnect\":true,\"extra\":1}"," ".repeat(1025)+"{}")){
            assertEquals(400,post(owner,disconnectPath,invalid,ownerCsrf,workspace,null).statusCode());
            assertEquals("ACTIVE",body(connection(owner,workspace)).path("grantStatus").asText());
        }
        var disconnected=post(owner,disconnectPath,"{\"confirmLocalDisconnect\":true}",ownerCsrf,workspace,null);
        assertEquals(200,disconnected.statusCode());assertEquals("REVOKED",body(disconnected).path("grantStatus").asText());assertEquals(1,oauth.tokenCalls());
        oauth.tokenMode(GscOAuthIssuerLab.TokenMode.BROAD_SCOPE);
        String broad=providerCallback(authorize(owner,form(body(connection(owner,workspace)),ownerCsrf)));
        assertEquals("/?gsc=failed",loc(get(owner,broad)));assertEquals(2,oauth.tokenCalls());assertEquals(1,oauth.propertyCalls());
        oauth.tokenMode(GscOAuthIssuerLab.TokenMode.NORMAL);oauth.consent(GscOAuthIssuerLab.Consent.DENY);
        String denied=providerCallback(authorize(owner,form(body(connection(owner,workspace)),ownerCsrf)));
        assertEquals("/?gsc=denied",loc(get(owner,denied)));assertEquals(2,oauth.tokenCalls());assertEquals("REVOKED",body(connection(owner,workspace)).path("grantStatus").asText());
    }
}
