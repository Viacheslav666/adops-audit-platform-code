package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.openseo.OpenSeoConnector;
import ru.adops.domain.http.transport.OpenSeoWorkflowTlsLab;
import ru.adops.app.connector.openseo.OpenSeoWorkflowFixture;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OpenSeoWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static OpenSeoImportRepository repo;private static final String OWNER="openseo-test-owner",VIEWER="openseo-test-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    @TempDir Path temp;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3c.workflow.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3c_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        var adminSource=source(url,a,p);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE openseo_workflow_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO openseo_workflow_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO openseo_workflow_runtime");
        var s=source(url,"openseo_workflow_runtime","fixture-only-test-password");db=new JdbcTemplate(s);manager=new DataSourceTransactionManager(s);tx=new TransactionTemplate(manager);
        var json=new ObjectMapper();projects=new PlanOnlyService(db,json);repo=new OpenSeoImportRepository(db,json,manager);
        tx.executeWithoutResult(t->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);});
    }
    private static PGSimpleDataSource source(String u,String n,String p){var s=new PGSimpleDataSource();s.setURL(u);s.setUser(n);s.setPassword(p);return s;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private UUID setup(){return tx.execute(t->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("CrawlSEO fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))).id());}
    private OpenSeoGate gate(UUID project,UUID connector,boolean enabled){return gate(project,connector,enabled,"project1");}
    private OpenSeoGate gate(UUID project,UUID connector,boolean enabled,String site){
        var e=new MockEnvironment().withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_OPENSEO_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_OPENSEO_EGRESS_APPROVED","true").withProperty("ADOPS_OPENSEO_WORKER_ENABLED","true")
            .withProperty("ADOPS_OPENSEO_WORKSPACE_ID",WS.toString()).withProperty("ADOPS_OPENSEO_PROJECT_ID",project.toString())
            .withProperty("ADOPS_OPENSEO_CONNECTOR_ID",connector.toString()).withProperty("ADOPS_OPENSEO_ORIGIN","https://openseo.internal:8443")
            .withProperty("ADOPS_OPENSEO_DASHBOARD_ORIGIN","https://dashboard.internal:9443").withProperty("ADOPS_OPENSEO_PIN","8.8.8.8").withProperty("ADOPS_OPENSEO_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_OPENSEO_PROVIDER_PROJECT_ID",site).withProperty("ADOPS_OPENSEO_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_OPENSEO_API_KEY","oseo_fixture-key123");
        e.setActiveProfiles("test");return new OpenSeoGate(e);
    }
    private OpenSeoModels.Create request(OpenSeoService svc,UUID project){var c=svc.connection(WS,project,OWNER);return new OpenSeoModels.Create(c.connectorId(),"audit1",true,c.configVersionId(),c.providerProjectId(),c.expectedDomain(),c.bindingRevision());}
    private OpenSeoService service(OpenSeoGate g){return new OpenSeoService(new OwnershipAccess(db),g,repo,manager,db);}

    private int intents(UUID importId){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_openseo_intent WHERE workspace_id=? AND import_id=?",Integer.class,WS,importId);});}
    @Test void exactStoredAuditFourCallsActualPinnedTlsAndDurableReceipt()throws Exception{
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var ready=g.ready(WS,p).orElseThrow();
        assertTrue(svc.connection(WS,p,OWNER).available());assertNull(svc.connection(WS,setup(),OWNER).connectorId());
        String key=UUID.randomUUID().toString();var req=request(svc,p);var queued=svc.create(WS,p,OWNER,key,req);
        assertEquals("QUEUED",queued.status());assertFalse(queued.authorizesMetricPass());assertEquals(queued.importId(),svc.create(WS,p,OWNER,key,req).importId());
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();
        try(var lab=new OpenSeoWorkflowTlsLab(temp,OpenSeoWorkflowFixture.wires(),OpenSeoWorkflowFixture.bodies())){
            new OpenSeoWorker(gate(p,c,false),repo).execute(claim,ready,OpenSeoWorkflowFixture.transport(ready.binding(),claim.providerAuditId(),lab));
            assertEquals(4,lab.dials());assertEquals(OpenSeoWorkflowFixture.wires(),lab.requests());
        }
        var result=svc.get(WS,p,queued.importId(),VIEWER);assertEquals("COMPLETED",result.status());assertNotNull(result.result());
        assertEquals(OpenSeoConnector.AuditStatus.COMPLETED,result.result().metadata().status());assertEquals(2,result.result().pages().size());assertEquals(2,result.result().issues().size());assertEquals(4,result.result().sources().size());assertEquals(4,intents(result.importId()));
        assertEquals(List.of(OpenSeoConnector.Phase.LIST,OpenSeoConnector.Phase.PAGES,OpenSeoConnector.Phase.ISSUES,OpenSeoConnector.Phase.RECHECK),result.result().sources().stream().map(OpenSeoConnector.SourceEvidence::phase).toList());
        assertFalse(result.authorizesMetricPass());assertFalse(result.toString().contains("SECRET"));assertFalse(result.toString().contains("pagecursor"));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
        assertEquals(result,service(gate(p,c,false)).create(WS,p,OWNER,key,req));assertEquals(1,svc.list(WS,p,OWNER).total());
    }
    @Test void changedSameConnectorOrConfigFailsWithoutImportAndExactReplayBeforeGate(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var req=request(svc,p);String key=UUID.randomUUID().toString();
        var changed=service(gate(p,c,true,"project2"));assertNotEquals(req.bindingRevision(),changed.connection(WS,p,OWNER).bindingRevision());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->changed.create(WS,p,OWNER,key,req)).code);assertEquals(0,changed.list(WS,p,OWNER).total());
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(req.configVersionId(),new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var next=request(svc,p);var queued=svc.create(WS,p,OWNER,key,next);assertEquals(next.bindingRevision(),queued.bindingRevision());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(OpenSeoImportRepository.Problem.class,()->svc.create(WS,p,OWNER,key,req)).code());
        assertEquals(queued.importId(),service(gate(p,c,false)).create(WS,p,OWNER,key,next).importId());
        assertEquals("CANCELLED",svc.cancel(WS,p,queued.importId(),OWNER).status());
    }
    @Test void defaultDisabledViewerAndMidImportCancelNoSecondGet(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var off=gate(p,c,false);var svc=service(off);var req=request(service(on),p);String key=UUID.randomUUID().toString();
        assertFalse(svc.connection(WS,p,OWNER).available());
        assertEquals("OPENSEO_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,VIEWER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var queued=service(on).create(WS,p,OWNER,key,req);var ready=on.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new OpenSeoWorker(off,repo).execute(claim,ready,g->{calls.incrementAndGet();service(on).cancel(WS,p,queued.importId(),OWNER);return OpenSeoWorkflowFixture.response(g);});
        assertEquals(1,calls.get());var cancelled=svc.get(WS,p,queued.importId(),OWNER);assertEquals("CANCELLED",cancelled.status());assertNull(cancelled.result());assertEquals(1,intents(cancelled.importId()));
    }
    @Test void failedReadNeverRetriesOrPublishesPartialReceipt(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var svc=service(on);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));var ready=on.ready(WS,p).orElseThrow();
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new OpenSeoWorker(gate(p,c,false),repo).execute(claim,ready,g->{int n=calls.incrementAndGet();if(n==3)return new OpenSeoConnector.Reply(429,"application/json",null,"upstream secret".getBytes(),Instant.now());return OpenSeoWorkflowFixture.response(g);});
        assertEquals(3,calls.get());var failed=svc.get(WS,p,queued.importId(),OWNER);assertEquals("FAILED",failed.status());assertEquals("RATE_LIMITED",failed.reason());assertNull(failed.result());assertEquals(3,intents(failed.importId()));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
    }
    @Test void runningAuditStopsAfterFirstList(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));
        var ready=g.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new OpenSeoWorker(gate(p,c,false),repo).execute(claim,ready,call->{calls.incrementAndGet();return OpenSeoWorkflowFixture.running(call);});
        var result=svc.get(WS,p,queued.importId(),OWNER);assertEquals("FAILED",result.status());assertEquals("AUDIT_NOT_COMPLETED",result.reason());assertNull(result.result());assertEquals(1,calls.get());
    }
    @Test void databaseRejectsForgedIntentAndReplayIsNeverDispatchable(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));
        var ready=g.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var b=ready.binding();var hash=ready.bindingSha256();
        assertThrows(org.springframework.dao.DataAccessException.class,()->tx.execute(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.queryForObject("SELECT set_config('adops.openseo_enabled','on',true)",String.class);
            db.queryForObject("SELECT set_config('adops.openseo_binding_sha256',?,true)",String.class,hash);
            return db.update("INSERT INTO s3_openseo_intent(workspace_id,project_id,import_id,id,attempt,sequence,endpoint,tool,page,connector_id,binding_sha256,request_sha256,reserved_body_bytes,timeout_ms,deadline_at) VALUES(?,?,?,?,1,1,'LIST','LIST_SITE_AUDITS',NULL,?,?,?,1024,1000,clock_timestamp()+interval '1 second')",WS,p,claim.importId(),UUID.randomUUID(),c,hash,"0".repeat(64));
        }));
        var wire=OpenSeoConnector.canonicalRequest(OpenSeoConnector.Tool.LIST_SITE_AUDITS,b.providerProjectId(),null,1,null,null);
        var req=new OpenSeoConnector.Call(WS,p,c,b.mcpOrigin().resolve("/mcp"),b.credentialRef(),OpenSeoConnector.Phase.LIST,OpenSeoConnector.Tool.LIST_SITE_AUDITS,b.providerProjectId(),null,1,null,null,Duration.ofSeconds(5),1024,wire);
        var first=repo.reserveRead(claim,b,hash,req);assertTrue(first.allowed());assertTrue(first.newlyIssued());
        var replay=repo.reserveRead(claim,b,hash,req);assertFalse(replay.allowed());assertFalse(replay.newlyIssued());assertEquals(first.intentId(),replay.intentId());
        var p2=new OpenSeoConnector.Call(WS,p,c,b.mcpOrigin().resolve("/mcp"),b.credentialRef(),OpenSeoConnector.Phase.PAGES,OpenSeoConnector.Tool.GET_AUDIT_PAGES,b.providerProjectId(),"audit1",2,1,100,Duration.ofSeconds(5),1024,OpenSeoConnector.canonicalRequest(OpenSeoConnector.Tool.GET_AUDIT_PAGES,b.providerProjectId(),"audit1",2,1,100));
        assertFalse(repo.reserveRead(claim,b,hash,p2).allowed());assertEquals(1,intents(queued.importId()));
        svc.cancel(WS,p,queued.importId(),OWNER);
    }
}
