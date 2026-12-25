package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.time.Instant;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import ru.adops.app.connector.elmo.*;
import ru.adops.domain.http.transport.ElmoWorkflowTlsLab;
import ru.adops.domain.http.transport.PilotDnsHttpWorkflowLab;
import ru.adops.domain.http.transport.ControlledRawDnsResolver;
import org.springframework.transaction.support.TransactionTemplate;
import static ru.adops.domain.scope.OwnershipVerificationPolicy.*;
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

/** Real OIDC/PKCE, restricted staging PG roles and actual mapped TLS with exact pilot policy; no production socket. */
class PilotPolicyOidcPostgresTest {
    private static PostgreSQLContainer<?> pg;private static ConfigurableApplicationContext app;private static MockOidcIssuer issuer;
    private static String origin,stageUrl,catalogPath,clusterUrl,clusterUser,clusterPassword;private static UUID workspace=UUID.randomUUID(),unlisted=UUID.randomUUID();private static Path scripts;
    @TempDir Path temp;
    private static Path pilotPolicy;
    private static final String PW="fixture-only-role-password";private static final ObjectMapper json=new ObjectMapper();
    @BeforeAll static void start()throws Exception{
        scripts=Path.of("..","infra","staging");assertTrue(Files.isRegularFile(scripts.resolve("bootstrap-roles.sql")));
        Path catalog=Path.of("..","catalog","rules.json").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(catalog),"Exact checked-in catalog required");
        String url=System.getProperty("adops.s5b.pilot.pg.url"),a,p;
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
        var args=new ArrayList<>(List.of(
            "--spring.profiles.active=staging,oidc-local-lab"+(pilotPolicy==null?"":",pilot-egress"),"--server.address=127.0.0.1","--server.port="+port,
            "--SPRING_DATASOURCE_URL="+stage,"--SPRING_DATASOURCE_USERNAME=adops_runtime","--SPRING_DATASOURCE_PASSWORD="+PW,
            "--ADOPS_STAGING_WORKSPACE_IDS="+workspace,"--ADOPS_OIDC_ISSUER_URI="+issuer.issuer(),
            "--ADOPS_OIDC_CLIENT_ID="+MockOidcIssuer.CLIENT,"--ADOPS_OIDC_CLIENT_SECRET="+MockOidcIssuer.SECRET,
            "--ADOPS_PUBLIC_BASE_URL="+base,"--ADOPS_CATALOG_PATH="+catalog,
            "--ADOPS_PLAN_WORKER_ENABLED=false","--spring.main.banner-mode=off","--logging.level.root=WARN"));
        if(pilotPolicy!=null){args.add("--ADOPS_PILOT_EGRESS_ENABLED=true");args.add("--ADOPS_PILOT_POLICY_FILE="+pilotPolicy);}
        return new SpringApplicationBuilder(AdopsApplication.class).run(args.toArray(String[]::new));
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

    private static void role(String actor,String newRole)throws Exception{
        var ds=source(stageUrl,"adops_migrator",PW);
        try(var c=ds.getConnection()){c.setAutoCommit(false);try(var stmt=c.createStatement()){
            stmt.execute("SET LOCAL ROLE adops_owner");
            stmt.execute("SELECT set_config('adops.workspace_id',"+quote(workspace.toString())+",true)");
            assertEquals(1,stmt.executeUpdate("UPDATE s1_member SET role="+quote(newRole)+" WHERE workspace_id="+quote(workspace.toString())+"::uuid AND principal="+quote(actor)));
        }c.commit();}
    }
    private MockEnvironment elmoEnv(UUID project,UUID connector,Path secret){
        var e=new MockEnvironment().withProperty("ADOPS_ELMO_ENABLED","true").withProperty("ADOPS_ELMO_WORKER_ENABLED","true").withProperty("ADOPS_ELMO_EGRESS_APPROVED","true")
            .withProperty("ADOPS_ELMO_WORKSPACE_ID",workspace.toString()).withProperty("ADOPS_ELMO_PROJECT_ID",project.toString()).withProperty("ADOPS_ELMO_CONNECTOR_ID",connector.toString())
            .withProperty("ADOPS_ELMO_ORIGIN","https://elmo.internal:8443").withProperty("ADOPS_ELMO_PIN","10.1.2.3").withProperty("ADOPS_ELMO_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_ELMO_PROVIDER_ORGANIZATION_ID","org1").withProperty("ADOPS_ELMO_PROVIDER_BRAND_ID","brand1").withProperty("ADOPS_ELMO_PROVIDER_PROMPT_ID",ElmoWorkflowFixture.promptId().toString()).withProperty("ADOPS_ELMO_EXPECTED_DOMAIN","example.com")
            .withProperty("ADOPS_ELMO_API_KEY_FILE",secret.toString());
        e.setActiveProfiles("staging","oidc-local-lab","pilot-egress");return e;
    }
    private static Path readOnly(Path p,String data)throws Exception{
        Files.writeString(p,data,StandardCharsets.UTF_8);Files.setPosixFilePermissions(p,PosixFilePermissions.fromString("r--r--r--"));assertFalse(Files.isWritable(p));return p.toAbsolutePath();
    }
    @Test void ownerExactPolicyDigestAndRealElmoWorkerRevocationBetweenPhysicalReads()throws Exception{
        var b=browser();assertEquals("/",loc(login(b,MockOidcIssuer.OWNER,false,false,false)));
        String actor=body(get(b,"/api/v1/me")).path("username").asText();
        assertEquals(OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.OWNER),actor);
        String viewer=OidcPrincipalIdentity.principal(issuer.issuer(),MockOidcIssuer.VIEWER);
        String csrf=body(get(b,"/api/v1/csrf")).path("token").asText();
        String create="{\"name\":\"Pilot fixture project\",\"config\":{\"siteUrl\":\"https://example.com/\",\"market\":\"US\",\"language\":\"en\",\"device\":\"DESKTOP\",\"timezone\":\"UTC\",\"maxPages\":10,\"maxDepth\":2}}";
        var projectResponse=post(b,"/api/v1/projects",create,csrf,workspace,null);assertEquals(201,projectResponse.statusCode());
        UUID project=UUID.fromString(body(projectResponse).path("id").asText()),connector=UUID.randomUUID();
        var v3ProjectResponse=post(b,"/api/v1/projects",create.replace("Pilot fixture project","Pilot v3 fixture project"),csrf,workspace,null);assertEquals(201,v3ProjectResponse.statusCode());
        UUID v3Project=UUID.fromString(body(v3ProjectResponse).path("id").asText()),v3Config=UUID.fromString(body(v3ProjectResponse).path("configVersionId").asText());
        var binding=new ElmoConnector.Binding(workspace,project,connector,URI.create("https://elmo.internal:8443"),"credential1",ElmoConnector.VERSION,"org1","brand1",ElmoWorkflowFixture.promptId(),"example.com");
        String digest=ElmoGate.digest(binding,"10.1.2.3");
        var feature=PilotAuthorization.Feature.ELMO;var initial=app.getBean(PilotAuthorization.class);
        assertFalse(initial.permits(workspace,project,actor,feature,digest,Instant.now()));
        app.close();app=null;
        // Only policy enabled on Spring context; all actual provider flags remain OFF.
        // Provider gate/worker below is manually constructed with a test-only mapped TLS adapter.
        var doc=json.createObjectNode();doc.put("revision","pilot-v1").put("expiresAt",Instant.now().plusSeconds(1200).toString());
        var entry=doc.putArray("entries").addObject();entry.put("workspaceId",workspace.toString()).put("projectId",project.toString());entry.putArray("ownerPrincipals").add(actor).add(viewer);String dnsDigest=LivePilotGate.dnsDescriptor("8.8.8.8","example.com","pilot-resolver","v1"),liveDigest=LivePilotGate.liveDescriptor(dnsDigest);
        entry.putObject("features").put("ELMO",digest).put("SCOPE_SETUP",PilotAuthorization.SCOPE_DIGEST).put("DNS_PROOF",dnsDigest).put("LIVE_HTTP",liveDigest);
        String v3Digest=LivePilotGate.v3Descriptor(dnsDigest);var v3Entry=doc.withArray("entries").addObject();v3Entry.put("workspaceId",workspace.toString()).put("projectId",v3Project.toString());v3Entry.putArray("ownerPrincipals").add(actor);v3Entry.putObject("features").put("SCOPE_SETUP",PilotAuthorization.SCOPE_DIGEST).put("DNS_PROOF",dnsDigest).put("LIVE_HTTP",v3Digest);
        pilotPolicy=readOnly(temp.resolve("pilot-policy.json"),doc.toString());Path secret=readOnly(temp.resolve("elmo.key"),"elmo_fixture-123");
        int port;try(var ss=new ServerSocket(0,1,InetAddress.getByAddress(new byte[]{127,0,0,1}))){port=ss.getLocalPort();}
        origin="http://127.0.0.1:"+port;app=startApp(stageUrl,port,origin,catalogPath);
        var signed=browser();assertEquals("/",loc(login(signed,MockOidcIssuer.OWNER,false,false,false)));assertEquals(actor,body(get(signed,"/api/v1/me")).path("username").asText());
        String route="/api/v1/projects/"+project;
        var disabledElmo=signed.http().send(HttpRequest.newBuilder(URI.create(origin+route+"/elmo-connection")).header("X-Workspace-Id",workspace.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,disabledElmo.statusCode());assertFalse(body(disabledElmo).path("available").asBoolean());
        var disabledLive=signed.http().send(HttpRequest.newBuilder(URI.create(origin+route+"/live-capability")).header("X-Workspace-Id",workspace.toString()).GET().build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,disabledLive.statusCode());assertFalse(body(disabledLive).path("liveHttpAvailable").asBoolean());assertFalse(body(disabledLive).path("dnsVerificationAvailable").asBoolean());assertFalse(body(disabledLive).path("v3LiveHttpAvailable").asBoolean());
        var policy=app.getBean(PilotAuthorization.class);assertTrue(policy.pilot());assertTrue(policy.permits(workspace,project,actor,feature,digest,Instant.now()));
        assertFalse(policy.permits(workspace,project,viewer,feature,digest,Instant.now()));
        assertFalse(policy.permits(unlisted,project,actor,feature,digest,Instant.now()));
        assertFalse(policy.permits(workspace,UUID.randomUUID(),actor,feature,digest,Instant.now()));
        assertFalse(policy.permits(workspace,project,actor,feature,"0".repeat(64),Instant.now()));
        assertFalse(policy.permits(workspace,project,actor,feature,digest,Instant.now().plusSeconds(1300)));
        assertFalse(policy.permits(workspace,project,actor,PilotAuthorization.Feature.CANONRY,digest,Instant.now()));
        var gate=new ElmoGate(elmoEnv(project,connector,secret),policy);var ready=gate.ready(workspace,project).orElseThrow();assertEquals(digest,ready.bindingSha256());
        var repo=app.getBean(ElmoImportRepository.class);var db=app.getBean(JdbcTemplate.class);
        var service=new ElmoService(new OwnershipAccess(db),gate,repo,app.getBean(PlatformTransactionManager.class),db);
        var preview=service.connection(workspace,project,actor);assertTrue(preview.available());assertFalse(service.connection(workspace,project,viewer).available());
        var req=new ElmoModels.Create(preview.connectorId(),ElmoWorkflowFixture.runId(),true,preview.configVersionId(),preview.providerOrganizationId(),preview.providerBrandId(),preview.providerPromptId(),preview.expectedDomain(),preview.bindingRevision());
        var key=UUID.randomUUID().toString();var queued=service.create(workspace,project,actor,key,req);
        var claim=repo.claim(ready.binding(),digest).orElseThrow();
        try(var lab=new ElmoWorkflowTlsLab(Files.createDirectory(temp.resolve("first")),ElmoWorkflowFixture.paths(),ElmoWorkflowFixture.bodies())){
            var hook=(Runnable)()->gate.requireBound(workspace,project,claim.importId(),digest);
            var transport=ElmoWorkflowFixture.transport(ready.binding(),new ElmoConnector.Request(workspace,project,connector,claim.importId(),claim.providerRunId()),lab,hook,ready.secrets());
            new ElmoWorker(gate,repo).execute(claim,ready,transport);assertEquals(4,lab.dials());assertEquals(ElmoWorkflowFixture.paths(),lab.requests());
        }
        var completed=service.get(workspace,project,queued.importId(),actor);assertEquals("COMPLETED",completed.status());assertEquals(4,completed.result().sources().size());assertFalse(completed.authorizesMetricPass());
        assertEquals(queued.importId(),service.create(workspace,project,actor,key,req).importId());
        var second=service.create(workspace,project,actor,UUID.randomUUID().toString(),req);
        var claim2=repo.claim(ready.binding(),digest).orElseThrow();assertEquals(second.importId(),claim2.importId());
        try(var lab=new ElmoWorkflowTlsLab(Files.createDirectory(temp.resolve("second")),ElmoWorkflowFixture.paths().subList(0,1),ElmoWorkflowFixture.bodies().subList(0,1))){
            var hook=(Runnable)()->gate.requireBound(workspace,project,claim2.importId(),digest);
            var transport=ElmoWorkflowFixture.transport(ready.binding(),new ElmoConnector.Request(workspace,project,connector,claim2.importId(),claim2.providerRunId()),lab,hook,ready.secrets());
            AtomicInteger calls=new AtomicInteger();
            new ElmoWorker(gate,repo).execute(claim2,ready,g->{var reply=transport.get(g);if(calls.incrementAndGet()==1)try{role(actor,"VIEWER");}catch(Exception e){throw new AssertionError(e);}return reply;});
            assertEquals(1,calls.get());assertEquals(1,lab.dials());assertEquals(1,lab.requests().size());assertFalse(policy.permits(workspace,project,actor,feature,digest,Instant.now()));
        }finally{role(actor,"OWNER");}
        var failed=service.get(workspace,project,second.importId(),actor);assertEquals("FAILED",failed.status());assertNull(failed.result());
        assertTrue(repo.claim(ready.binding(),digest).isEmpty());
        liveV3OwnerRevokedBetweenAddressFamilies(actor,v3Project,policy,dnsDigest,v3Digest,v3Config);
        liveWithRealTxtAndHttp(actor,project,policy,dnsDigest,liveDigest,preview.configVersionId());
        // Removing the administrator file must fail closed with no future capability, independent of DB OWNER.
        Files.deleteIfExists(pilotPolicy);
        assertFalse(policy.permits(workspace,project,actor,feature,digest,Instant.now()));
    }
    private void liveWithRealTxtAndHttp(String actor,UUID project,PilotAuthorization policy,String dnsDigest,String liveDigest,UUID config)throws Exception{
        var env=new MockEnvironment().withProperty("ADOPS_SCOPE_SETUP_ENABLED","true").withProperty("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",workspace.toString())
           .withProperty("ADOPS_REAL_PROOF_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED","true")
           .withProperty("ADOPS_LIVE_EGRESS_APPROVED","true").withProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",workspace.toString())
           .withProperty("ADOPS_CONTROLLED_DNS_PIN","8.8.8.8").withProperty("ADOPS_CONTROLLED_DNS_TLS_HOST","example.com")
           .withProperty("ADOPS_CONTROLLED_DNS_ID","pilot-resolver").withProperty("ADOPS_CONTROLLED_DNS_REVISION","v1");
        env.setActiveProfiles("staging","oidc-local-lab","pilot-egress");
        var setup=new ScopeSetupGate(env,policy);var liveGate=new LivePilotGate(env,policy);
        setup.require(workspace,project,actor);liveGate.requireLive(workspace,project,actor);
        var db=app.getBean(JdbcTemplate.class);var manager=app.getBean(PlatformTransactionManager.class);var tx=new TransactionTemplate(manager);
        var scopes=app.getBean(DomainScopeRepository.class);var proofs=app.getBean(ControlledTxtVerificationRepository.class);var drafts=app.getBean(FutureAuditDraftRepository.class);var runs=app.getBean(LiveAuditRepository.class);
        var claim=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());return scopes.createClaim(workspace,project,actor,"example.com");});
        var identity=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"pilot-resolver","v1");liveGate.requireProof(workspace,project,actor);
        var attempt=proofs.reserve(workspace,project,claim.id(),actor,UUID.randomUUID().toString(),identity);
        try(var lab=new PilotDnsHttpWorkflowLab(Files.createDirectory(temp.resolve("live")),claim.challengeValue(),3,1)){
            var dns=lab.dns(()->policy.requireProofAttempt(workspace,project,claim.id(),attempt.id(),actor,dnsDigest));
            var receipt=dns.resolve(question(attempt.snapshot(false)),3000,65536);
            assertEquals(Decision.MATCHED_CONTROLLED,evaluate(attempt.snapshot(false),receipt,Instant.now()));
            assertEquals(Decision.MATCHED_CONTROLLED,proofs.finalize(attempt,receipt,Decision.MATCHED_CONTROLLED,identity).decision());
            assertThrows(PlanOnlyProblem.class,()->policy.requireProofAttempt(workspace,project,claim.id(),attempt.id(),actor,dnsDigest));
            var scope=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());return scopes.createScope(workspace,project,actor,List.of(new DomainScopeRepository.Target("https://example.com/missing",claim.id(),null)));});
            var draft=drafts.create(workspace,project,actor,scope.id(),config,List.of("M-08"));
            var service=new LiveService(new OwnershipAccess(db),setup,liveGate,drafts,scopes,proofs,app.getBean(LiveConsentRepository.class),app.getBean(LiveRunRepository.class),app.getBean(LiveEvidenceResultRepository.class),app.getBean(PlanOnlyService.class),manager,runs,app.getBean(ObjectMapper.class));
            var preview=service.previewV2(workspace,project,draft.id(),actor,new LiveModels.V2PreviewRequest(json.readTree("[{\"ruleId\":\"M-08\",\"missingUrl\":\"https://example.com/missing\",\"confirmKnownMissing\":true}]")));
            assertTrue(preview.eligible(),preview.blockers().toString());
            var consent=service.approve(workspace,project,actor,new LiveModels.Approve(preview.previewId(),preview.previewSha256()));
            var run=service.launch(workspace,project,actor,UUID.randomUUID().toString(),new LiveModels.Launch(consent.consentId(),consent.consentSha256()));
            var c=runs.claim(workspace,project).orElseThrow();assertEquals(run.runId(),c.runId());
            var available=(java.util.function.BooleanSupplier)()->liveGate.boundAvailable(workspace,project,c.runId())&&setup.pairEnabled(workspace,project);
            assertTrue(available.getAsBoolean(),"Claim must be currently authorized before physical I/O");Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Pilot denied");liveGate.requireBound(workspace,project,c.runId());};
            new LiveAuditWorker(liveGate,setup,runs,app.getBean(ObjectMapper.class),"","OWNER").process(c,new ControlledRawDnsResolver(lab.dns(hook)),lab.http(hook),available);
            assertEquals(3,lab.dnsDials());assertEquals(1,lab.httpDials());assertEquals(3,lab.dnsReads());assertEquals(1,lab.httpReads());
            var result=service.run(workspace,project,run.runId(),actor);assertEquals(1,result.verdictCounts().get("PASS"));assertEquals("PASS",service.rules(workspace,project,run.runId(),actor).items().getFirst().verdict());
            assertFalse(available.getAsBoolean());
            // Fresh explicit consent, then policy removed between physical A and AAAA. No HTTP or retry.
            var preview2=service.previewV2(workspace,project,draft.id(),actor,new LiveModels.V2PreviewRequest(json.readTree("[{\"ruleId\":\"M-08\",\"missingUrl\":\"https://example.com/missing\",\"confirmKnownMissing\":true}]")));
            assertTrue(preview2.eligible());var consent2=service.approve(workspace,project,actor,new LiveModels.Approve(preview2.previewId(),preview2.previewSha256()));
            var run2=service.launch(workspace,project,actor,UUID.randomUUID().toString(),new LiveModels.Launch(consent2.consentId(),consent2.consentSha256()));
            var c2=runs.claim(workspace,project).orElseThrow();assertEquals(run2.runId(),c2.runId());
            var available2=(java.util.function.BooleanSupplier)()->liveGate.boundAvailable(workspace,project,c2.runId())&&setup.pairEnabled(workspace,project);
            assertTrue(available2.getAsBoolean());AtomicInteger checks=new AtomicInteger();
            Runnable stopBetweenFamilies=()->{
                if(checks.incrementAndGet()==2)try{Files.delete(pilotPolicy);}catch(Exception e){throw new AssertionError(e);}
                if(!available2.getAsBoolean())throw new IllegalStateException("Pilot denied");liveGate.requireBound(workspace,project,c2.runId());};
            try(var revoked=new PilotDnsHttpWorkflowLab(Files.createDirectory(temp.resolve("live-revoked")),null,1,0)){
                new LiveAuditWorker(liveGate,setup,runs,app.getBean(ObjectMapper.class),"","OWNER").process(c2,new ControlledRawDnsResolver(revoked.dns(stopBetweenFamilies)),revoked.http(stopBetweenFamilies),available2);
                assertEquals(1,revoked.dnsDials());assertEquals(0,revoked.httpDials());assertEquals(1,revoked.dnsReads());assertEquals(0,revoked.httpReads());assertEquals(2,checks.get());assertFalse(available2.getAsBoolean());
            }
            var denied=service.run(workspace,project,run2.runId(),actor);assertEquals(0,denied.verdictCounts().getOrDefault("PASS",0));
            assertTrue(runs.claim(workspace,project).isEmpty());
        }
    }

    private void liveV3OwnerRevokedBetweenAddressFamilies(String actor,UUID project,PilotAuthorization policy,String dnsDigest,String v3Digest,UUID config)throws Exception{
        var env=new MockEnvironment().withProperty("ADOPS_SCOPE_SETUP_ENABLED","true").withProperty("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",workspace.toString())
           .withProperty("ADOPS_LIVE_V3_ENABLED","true").withProperty("ADOPS_REAL_PROOF_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED","true")
           .withProperty("ADOPS_LIVE_EGRESS_APPROVED","true").withProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",workspace.toString())
           .withProperty("ADOPS_CONTROLLED_DNS_PIN","8.8.8.8").withProperty("ADOPS_CONTROLLED_DNS_TLS_HOST","example.com")
           .withProperty("ADOPS_CONTROLLED_DNS_ID","pilot-resolver").withProperty("ADOPS_CONTROLLED_DNS_REVISION","v1");
        env.setActiveProfiles("staging","oidc-local-lab","pilot-egress");
        var setup=new ScopeSetupGate(env,policy);var liveGate=new LivePilotGate(env,policy);
        setup.require(workspace,project,actor);liveGate.requireV3(workspace,project,actor);
        assertTrue(policy.permits(workspace,project,actor,PilotAuthorization.Feature.LIVE_HTTP,v3Digest,Instant.now()));
        assertFalse(liveGate.liveAvailable(workspace,project,actor));
        assertEquals(List.of(project),liveGate.v3Projects().stream().map(PilotAuthorization.Project::projectId).toList());
        assertFalse(liveGate.liveProjects().stream().anyMatch(x->x.projectId().equals(project)));
        var db=app.getBean(JdbcTemplate.class);var manager=app.getBean(PlatformTransactionManager.class);var tx=new TransactionTemplate(manager);
        var scopes=app.getBean(DomainScopeRepository.class);var proofs=app.getBean(ControlledTxtVerificationRepository.class);var drafts=app.getBean(FutureAuditDraftRepository.class);var runs=app.getBean(LiveAuditRepository.class);var statics=app.getBean(StaticLiveEvidenceRepository.class);
        var claim=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());return scopes.createClaim(workspace,project,actor,"example.com");});
        var identity=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"pilot-resolver","v1");liveGate.requireProof(workspace,project,actor);
        var attempt=proofs.reserve(workspace,project,claim.id(),actor,UUID.randomUUID().toString(),identity);
        try(var lab=new PilotDnsHttpWorkflowLab(Files.createDirectory(temp.resolve("live-v3-revoked")),claim.challengeValue(),2,0)){
            var dns=lab.dns(()->policy.requireProofAttempt(workspace,project,claim.id(),attempt.id(),actor,dnsDigest));
            var receipt=dns.resolve(question(attempt.snapshot(false)),3000,65536);
            assertEquals(Decision.MATCHED_CONTROLLED,evaluate(attempt.snapshot(false),receipt,Instant.now()));
            assertEquals(Decision.MATCHED_CONTROLLED,proofs.finalize(attempt,receipt,Decision.MATCHED_CONTROLLED,identity).decision());
            var scope=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());return scopes.createScope(workspace,project,actor,List.of(new DomainScopeRepository.Target("https://example.com/missing",claim.id(),null)));});
            var draft=drafts.create(workspace,project,actor,scope.id(),config,List.of("X-01"));
            var service=new LiveService(new OwnershipAccess(db),setup,liveGate,drafts,scopes,proofs,app.getBean(LiveConsentRepository.class),app.getBean(LiveRunRepository.class),app.getBean(LiveEvidenceResultRepository.class),app.getBean(PlanOnlyService.class),manager,runs,app.getBean(ObjectMapper.class),statics);
            var preview=service.previewV3(workspace,project,draft.id(),actor,new LiveModels.V3PreviewRequest(json.readTree("[]"),json.readTree("[{\"ruleId\":\"X-01\",\"targets\":[{\"url\":\"https://example.com/missing\",\"minHstsSeconds\":31536000,\"requireIncludeSubdomains\":true}]}]")));
            assertTrue(preview.eligible(),preview.blockers().toString());assertEquals(1,preview.expectedMaxRequests());assertEquals(2,preview.expectedMaxDnsQueries());
            var consent=service.approve(workspace,project,actor,new LiveModels.Approve(preview.previewId(),preview.previewSha256()));
            var run=service.launch(workspace,project,actor,UUID.randomUUID().toString(),new LiveModels.Launch(consent.consentId(),consent.consentSha256()));
            assertTrue(runs.claim(workspace,project).isEmpty());var c=runs.claim(workspace,project,LiveV3Policy.REVISION).orElseThrow();assertEquals(run.runId(),c.runId());
            var available=(java.util.function.BooleanSupplier)()->liveGate.v3BoundAvailable(workspace,project,c.runId())&&setup.pairEnabled(workspace,project);
            assertTrue(available.getAsBoolean());assertFalse(liveGate.boundAvailable(workspace,project,c.runId()));
            AtomicInteger checks=new AtomicInteger();
            Runnable stopBetweenFamilies=()->{
                if(checks.incrementAndGet()==2)try{role(actor,"VIEWER");}catch(Exception e){throw new AssertionError(e);}
                if(!available.getAsBoolean())throw new IllegalStateException("Pilot denied");liveGate.requireV3Bound(workspace,project,c.runId());};
            try{
                new LiveAuditWorker(liveGate,setup,runs,app.getBean(ObjectMapper.class),"","OWNER",statics).process(c,new ControlledRawDnsResolver(lab.dns(stopBetweenFamilies)),lab.http(stopBetweenFamilies),available);
                assertEquals(2,checks.get());assertEquals(2,lab.dnsDials());assertEquals(0,lab.httpDials());assertEquals(2,lab.dnsReads());assertEquals(0,lab.httpReads());assertFalse(available.getAsBoolean());
            }finally{role(actor,"OWNER");}
            var denied=service.run(workspace,project,run.runId(),actor);assertEquals(0,denied.verdictCounts().getOrDefault("PASS",0));
            assertTrue(service.evidence(workspace,project,run.runId(),actor).items().stream().noneMatch(r->r.source().equals("HTTP_STATIC")));
            assertTrue(runs.claim(workspace,project,LiveV3Policy.REVISION).isEmpty()); // no retry of dispatched attempt, even after OWNER restoration
            Integer dialIntents=tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());return db.queryForObject("SELECT count(*)::int FROM s2_live_v2_intent WHERE workspace_id=? AND run_id=? AND phase='DIAL'",Integer.class,workspace,run.runId());});assertNotNull(dialIntents);assertEquals(0,dialIntents.intValue());
        }
    }
}
