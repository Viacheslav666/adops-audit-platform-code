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
class GscReadWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;private static MockOidcIssuer issuer;
    private static String origin,stageUrl,catalogPath,clusterUrl,clusterUser,clusterPassword;
    private static UUID projectId,configId,scopeId;private static String scopeSha;private static GscOAuthIssuerLab oauth;private static Path temp;private static final String PROPERTY="sc-domain:example.com";private static UUID workspace=UUID.randomUUID(),unlisted=UUID.randomUUID();private static Path scripts;
    private static final String PW="fixture-only-role-password";private static final ObjectMapper json=new ObjectMapper();
    @BeforeAll static void start()throws Exception{
        scripts=Path.of("..","infra","staging");assertTrue(Files.isRegularFile(scripts.resolve("bootstrap-roles.sql")));
        Path catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(catalog),"Exact checked-in catalog required");
        String url=System.getProperty("adops.s3j.read.pg.url"),a,p;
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
            var projects=new PlanOnlyService(jdbc,mapper);var created=projects.createProject(workspace,actor,new PlanOnlyModels.CreateProject("GSC read fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",10,2)));
            projectId=created.id();configId=created.configVersionId();
            jdbc.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            var scopes=new DomainScopeRepository(jdbc,mapper);var claim=scopes.createClaim(workspace,projectId,actor,"example.com");
            scopes.recordFixtureProof(workspace,projectId,claim.id(),"a".repeat(64));
            var scope=scopes.createScope(workspace,projectId,actor,List.of(new DomainScopeRepository.Target("https://example.com/",claim.id(),null)));
            scopeId=scope.id();
            scopeSha=jdbc.queryForObject("SELECT scope_sha256 FROM s2_scope_version WHERE workspace_id=? AND project_id=? AND id=?",String.class,workspace,projectId,scopeId);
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
            "--ADOPS_PLAN_WORKER_ENABLED=false","--ADOPS_GSC_OAUTH_FIXTURE_ENABLED=true","--ADOPS_GSC_READ_FIXTURE_ENABLED=true",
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
        @Bean GscIndexSitemapsFixtureProvider gscReadProvider(){return new GscIndexSitemapsLabProvider(oauth);}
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
    private static HttpResponse<String> memberGet(Browser b,String path,UUID ws)throws Exception{
        return b.http().send(HttpRequest.newBuilder(URI.create(origin+path)).header("X-Workspace-Id",ws.toString())
            .GET().timeout(Duration.ofSeconds(10)).build(),HttpResponse.BodyHandlers.ofString());
    }
    private static JsonNode capability(Browser b)throws Exception{
        var r=memberGet(b,route()+"/gsc-read-capability",workspace);assertEquals(200,r.statusCode());return body(r);
    }
    private static String previewBody(JsonNode cap){
        var raw=json.createObjectNode();for(String key:List.of("configVersionId","scopeVersionId","scopeSha256","grantId","grantGeneration","propertySha256","grantBindingRevision","readBindingRevision"))
            raw.set(key,cap.path(key));
        raw.putArray("inspectionTargetOrdinals").add(1);raw.put("includeSitemapList",true);raw.putArray("sitemapDetailTargetOrdinals");
        return raw.toString();
    }
    private static JsonNode preview(Browser owner,String csrf,JsonNode cap)throws Exception{
        var response=post(owner,route()+"/gsc-read-plans",previewBody(cap),csrf,workspace,null);
        assertEquals(200,response.statusCode(),()->"Preview rejected: "+body(response).path("code").asText());
        var plan=body(response);assertEquals(4,plan.path("expectedReadCount").intValue());assertEquals(1,plan.path("expectedRefreshCount").intValue());assertEquals(5,plan.path("expectedMaxPhysicalCalls").intValue());
        return plan;
    }
    private static String registerBody(JsonNode plan){return json.createObjectNode().put("planId",plan.path("planId").asText()).put("planSha256",plan.path("planSha256").asText()).put("confirmReadExistingFixture",true).toString();}
    private static JsonNode register(Browser owner,String csrf,JsonNode plan,String key)throws Exception{
        var response=post(owner,route()+"/gsc-read-jobs",registerBody(plan),csrf,workspace,key);
        assertEquals(202,response.statusCode(),()->"Registration rejected: "+body(response).path("code").asText());return body(response);
    }
    private static JsonNode history(Browser b,String id)throws Exception{
        var r=memberGet(b,route()+"/gsc-read-jobs/"+id,workspace);
        assertEquals(200,r.statusCode());return body(r);
    }
    @Test void signedOwnerExactPlanSeparateWorkerLocalReadsAndPermissionFence()throws Exception{
        Browser owner=browser(),viewer=browser();assertEquals("/",loc(login(owner,MockOidcIssuer.OWNER,false,false,false)));
        assertEquals("/",loc(login(viewer,MockOidcIssuer.VIEWER,false,false,false)));
        String ownerCsrf=body(get(owner,"/api/v1/csrf")).path("token").asText(),viewerCsrf=body(get(viewer,"/api/v1/csrf")).path("token").asText();
        assertFalse(capability(owner).path("available").asBoolean());
        var grantMeta=body(connection(owner,workspace));assertTrue(grantMeta.path("available").asBoolean());
        String callback=providerCallback(authorize(owner,form(grantMeta,ownerCsrf)));
        assertEquals("/?gsc=connected",loc(get(owner,callback)));assertEquals(1,oauth.tokenCalls());assertEquals(0,oauth.gscReadCalls());
        JsonNode cap=capability(owner);assertTrue(cap.path("available").asBoolean(),cap.path("blockers").toString());assertEquals("ACTIVE",cap.path("grantStatus").asText());
        JsonNode viewCap=capability(viewer);assertFalse(viewCap.path("available").asBoolean());assertEquals("ACTIVE",viewCap.path("grantStatus").asText());assertTrue(viewCap.path("blockers").toString().contains("GSC_GRANT_OWNER_MISMATCH"));
        assertEquals(scopeSha,cap.path("scopeSha256").asText());assertEquals(1,cap.path("approvedTargets").size());assertFalse(cap.toString().contains(PROPERTY));assertEquals(404,memberGet(owner,route()+"/gsc-read-capability",unlisted).statusCode());
        assertEquals(403,post(owner,route()+"/gsc-read-plans",previewBody(cap),null,workspace,null).statusCode());
        assertEquals(403,post(viewer,route()+"/gsc-read-plans",previewBody(cap),viewerCsrf,workspace,null).statusCode());
        String duplicate=previewBody(cap).replace("\"grantGeneration\":1","\"grantGeneration\":1,\"grantGeneration\":1");
        assertEquals(400,post(owner,route()+"/gsc-read-plans",duplicate,ownerCsrf,workspace,null).statusCode());
        var plan=preview(owner,ownerCsrf,cap);var registered=register(owner,ownerCsrf,plan,"fixture-register-key-001");
        String id=registered.path("jobId").asText();assertEquals("QUEUED",registered.path("status").asText());
        assertEquals(0,oauth.gscReadCalls());assertEquals(1,oauth.tokenCalls());
        var replay=register(owner,ownerCsrf,plan,"fixture-register-key-001");assertEquals(id,replay.path("jobId").asText());
        assertEquals("QUEUED",history(viewer,id).path("job").path("status").asText());
        assertEquals(403,post(viewer,route()+"/gsc-read-jobs/"+id+"/cancel","{\"confirmCancel\":true}",viewerCsrf,workspace,null).statusCode());

        // Test-only dedicated login and immutable owner-provisioned binding, never API datasource or SET ROLE.
        new JdbcTemplate(source(clusterUrl,clusterUser,clusterPassword)).execute("ALTER ROLE adops_gsc_fixture_worker LOGIN PASSWORD '"+PW+"'");
        var admin=new JdbcTemplate(source(stageUrl,clusterUser,clusterPassword));
        var bound=new GscReadModels.WorkerBinding(workspace,projectId,cap.path("readBindingRevision").asText(),cap.path("grantBindingRevision").asText(),
            cap.path("propertySha256").asText(),ru.adops.app.connector.gsc.GscIndexSitemapsConnector.sha(oauth.clientId()));
        admin.update("INSERT INTO s3_gsc_fixture_worker_binding(role_name,workspace_id,project_id,read_descriptor_sha256,grant_descriptor_sha256,property_sha256,client_sha256) VALUES('adops_gsc_fixture_worker',?,?,?,?,?,?)",
            bound.workspaceId(),bound.projectId(),bound.readBindingRevision(),bound.grantBindingRevision(),bound.propertySha256(),bound.clientIdSha256());
        var workerData=source(stageUrl,"adops_gsc_fixture_worker",PW);
        var workerRepo=GscReadRepository.worker(new JdbcTemplate(workerData),new DataSourceTransactionManager(workerData));
        var worker=new GscReadWorker(app.getBean(GscReadFixtureGate.class),workerRepo);
        var exact=new ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Binding(workspace,projectId,configId,scopeId,"example.com",PROPERTY,
            List.of("https://example.com/"),List.of("https://example.com/"),true,List.of());
        oauth.configureGscReads(exact);oauth.tokenMode(GscOAuthIssuerLab.TokenMode.ROTATE_REFRESH);
        assertTrue(worker.runOnce(bound));assertFalse(worker.runOnce(bound));
        JsonNode detail=history(viewer,id),job=detail.path("job");
        assertEquals("COMPLETED",job.path("status").asText(),job.path("reason").asText());assertEquals(1,job.path("refreshCompletionCount").intValue());
        assertEquals(4,job.path("readCompletionCount").intValue());assertEquals(5,detail.path("attempts").size());assertEquals(4,oauth.gscReadCalls());assertEquals(2,oauth.tokenCalls());
        assertEquals(2,admin.queryForObject("SELECT secret_version FROM s3_gsc_grant_secret WHERE workspace_id=? AND project_id=? AND grant_id=?",Integer.class,workspace,projectId,UUID.fromString(cap.path("grantId").asText())));
        var receipt=detail.path("result").path("receipt");assertEquals("FIXTURE_ONLY",receipt.path("mode").asText());assertFalse(receipt.path("authorizesMetricPass").asBoolean());assertEquals(4,receipt.path("sources").size());
        assertFalse(detail.toString().contains(PROPERTY));assertFalse(detail.toString().contains("https://example.com/"));assertFalse(detail.toString().contains("access_token"));assertFalse(detail.toString().contains("refresh_token"));

        // Permission drift despite an allowed permission stops before the next logical read and invalidates only this exact grant.
        JsonNode plan2=preview(owner,ownerCsrf,capability(owner));
        String id2=register(owner,ownerCsrf,plan2,"fixture-register-key-002").path("jobId").asText();
        oauth.configureGscReads(exact);oauth.tokenMode(GscOAuthIssuerLab.TokenMode.NORMAL);oauth.gscReadFault(1,GscOAuthIssuerLab.ReadFault.PERMISSION_CHANGED);
        int before=oauth.gscReadCalls();assertTrue(worker.runOnce(bound));assertEquals(before+1,oauth.gscReadCalls());
        JsonNode failed=history(owner,id2);assertEquals("FAILED",failed.path("job").path("status").asText());assertEquals("PERMISSION_CHANGED",failed.path("job").path("reason").asText());
        assertTrue(failed.path("result").isNull());assertEquals("REAUTH_REQUIRED",capability(owner).path("grantStatus").asText());
        assertEquals("COMPLETED",history(viewer,id).path("job").path("status").asText());
        assertEquals(id,register(owner,ownerCsrf,plan,"fixture-register-key-001").path("jobId").asText());
        assertFalse(worker.runOnce(bound));assertEquals(before+1,oauth.gscReadCalls());
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM s3_gsc_grant_secret WHERE workspace_id=? AND project_id=?",Integer.class,workspace,projectId));

        // Explicit new fixture consent only, then provider-side rotation with a lost reply.
        oauth.tokenMode(GscOAuthIssuerLab.TokenMode.NORMAL);
        String callback2=providerCallback(authorize(owner,form(body(connection(owner,workspace)),ownerCsrf)));
        assertEquals("/?gsc=connected",loc(get(owner,callback2)));
        JsonNode cap2=capability(owner);assertTrue(cap2.path("available").asBoolean());assertNotEquals(cap.path("grantId").asText(),cap2.path("grantId").asText());
        var plan3=preview(owner,ownerCsrf,cap2);String id3=register(owner,ownerCsrf,plan3,"fixture-register-key-003").path("jobId").asText();
        oauth.configureGscReads(exact);oauth.tokenMode(GscOAuthIssuerLab.TokenMode.ROTATE_DROP_BODY);
        int readsBefore=oauth.gscReadCalls(),tokensBefore=oauth.tokenCalls();
        assertTrue(worker.runOnce(bound));assertEquals(readsBefore,oauth.gscReadCalls());assertEquals(tokensBefore+1,oauth.tokenCalls());
        var unknown=history(owner,id3);assertEquals("UNKNOWN_OUTCOME",unknown.path("job").path("status").asText());
        assertEquals(1,unknown.path("job").path("refreshDispatchCount").intValue());assertEquals(1,unknown.path("job").path("refreshUnknownCount").intValue());
        assertTrue(unknown.path("result").isNull());assertEquals("REAUTH_REQUIRED",capability(owner).path("grantStatus").asText());
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM s3_gsc_grant_secret WHERE workspace_id=? AND project_id=?",Integer.class,workspace,projectId));
        assertFalse(worker.runOnce(bound));assertEquals(tokensBefore+1,oauth.tokenCalls());
    }
}
