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
import ru.adops.app.connector.canonry.CanonryConnector;
import ru.adops.domain.http.transport.CanonryWorkflowTlsLab;
import ru.adops.app.connector.canonry.CanonryWorkflowFixture;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CanonryWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static CanonryImportRepository repo;private static final String OWNER="canonry-test-owner",VIEWER="canonry-test-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    @TempDir Path temp;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3b.workflow.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3b_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        var adminSource=source(url,a,p);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE canonry_workflow_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO canonry_workflow_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO canonry_workflow_runtime");
        var s=source(url,"canonry_workflow_runtime","fixture-only-test-password");db=new JdbcTemplate(s);manager=new DataSourceTransactionManager(s);tx=new TransactionTemplate(manager);
        var json=new ObjectMapper();projects=new PlanOnlyService(db,json);repo=new CanonryImportRepository(db,json,manager);
        tx.executeWithoutResult(t->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);});
    }
    private static PGSimpleDataSource source(String u,String n,String p){var s=new PGSimpleDataSource();s.setURL(u);s.setUser(n);s.setPassword(p);return s;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private UUID setup(){return tx.execute(t->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("CrawlSEO fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))).id());}
    private CanonryGate gate(UUID project,UUID connector,boolean enabled){return gate(project,connector,enabled,"site1");}
    private CanonryGate gate(UUID project,UUID connector,boolean enabled,String site){
        var e=new MockEnvironment().withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_CANONRY_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_CANONRY_EGRESS_APPROVED","true").withProperty("ADOPS_CANONRY_WORKER_ENABLED","true")
            .withProperty("ADOPS_CANONRY_WORKSPACE_ID",WS.toString()).withProperty("ADOPS_CANONRY_PROJECT_ID",project.toString())
            .withProperty("ADOPS_CANONRY_CONNECTOR_ID",connector.toString()).withProperty("ADOPS_CANONRY_ORIGIN","https://canonry.internal:8443")
            .withProperty("ADOPS_CANONRY_PIN","10.1.2.3").withProperty("ADOPS_CANONRY_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_CANONRY_PROVIDER_PROJECT_NAME",site).withProperty("ADOPS_CANONRY_PROVIDER_PROJECT_ID","provider-project").withProperty("ADOPS_CANONRY_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_CANONRY_API_KEY","fixture_key-123");
        e.setActiveProfiles("test");return new CanonryGate(e);
    }
    private CanonryModels.Create request(CanonryService svc,UUID project){var c=svc.connection(WS,project,OWNER);return new CanonryModels.Create(c.connectorId(),"run1",true,c.configVersionId(),c.providerProjectId(),c.providerProjectName(),c.expectedDomain(),c.bindingRevision());}
    private CanonryService service(CanonryGate g){return new CanonryService(new OwnershipAccess(db),g,repo,manager,db);}

    private int intents(UUID importId){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_canonry_intent WHERE workspace_id=? AND import_id=?",Integer.class,WS,importId);});}
    @Test void exactStoredRunEightReadsActualPinnedTlsAndDurableReceipt()throws Exception{
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var ready=g.ready(WS,p).orElseThrow();
        assertTrue(svc.connection(WS,p,OWNER).available());assertNull(svc.connection(WS,setup(),OWNER).connectorId());
        String key=UUID.randomUUID().toString();var req=request(svc,p);var queued=svc.create(WS,p,OWNER,key,req);
        assertEquals("QUEUED",queued.status());assertFalse(queued.authorizesMetricPass());assertEquals(queued.importId(),svc.create(WS,p,OWNER,key,req).importId());
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();
        try(var lab=new CanonryWorkflowTlsLab(temp,CanonryWorkflowFixture.paths(),CanonryWorkflowFixture.bodies())){
            new CanonryWorker(gate(p,c,false),repo).execute(claim,ready,CanonryWorkflowFixture.transport(ready.binding(),claim.providerRunId(),lab));
            assertEquals(8,lab.dials());assertEquals(CanonryWorkflowFixture.paths(),lab.requests());
        }
        var result=svc.get(WS,p,queued.importId(),VIEWER);assertEquals("COMPLETED",result.status());assertNotNull(result.result());
        assertEquals(83.0,result.result().score().aggregateScore());assertEquals(2,result.result().pages().size());assertEquals(2,result.result().issues().size());assertEquals(8,result.result().sources().size());assertEquals(8,intents(result.importId()));assertEquals(List.of(CanonryConnector.Endpoint.PROJECT,CanonryConnector.Endpoint.SCORE,CanonryConnector.Endpoint.CRAWL,CanonryConnector.Endpoint.PAGES,CanonryConnector.Endpoint.PAGES,CanonryConnector.Endpoint.ISSUES,CanonryConnector.Endpoint.ISSUES,CanonryConnector.Endpoint.PROJECT_RECHECK),result.result().sources().stream().map(CanonryConnector.SourceEvidence::endpoint).toList());
        assertFalse(result.authorizesMetricPass());assertFalse(result.toString().contains("SECRET"));assertFalse(result.toString().contains("pagecursor"));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
        assertEquals(result,service(gate(p,c,false)).create(WS,p,OWNER,key,req));assertEquals(1,svc.list(WS,p,OWNER).total());
    }
    @Test void changedSameConnectorOrConfigFailsWithoutImportAndExactReplayBeforeGate(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var req=request(svc,p);String key=UUID.randomUUID().toString();
        var changed=service(gate(p,c,true,"site2"));assertNotEquals(req.bindingRevision(),changed.connection(WS,p,OWNER).bindingRevision());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->changed.create(WS,p,OWNER,key,req)).code);assertEquals(0,changed.list(WS,p,OWNER).total());
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(req.configVersionId(),new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var next=request(svc,p);var queued=svc.create(WS,p,OWNER,key,next);assertEquals(next.bindingRevision(),queued.bindingRevision());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CanonryImportRepository.Problem.class,()->svc.create(WS,p,OWNER,key,req)).code());
        assertEquals(queued.importId(),service(gate(p,c,false)).create(WS,p,OWNER,key,next).importId());
        assertEquals("CANCELLED",svc.cancel(WS,p,queued.importId(),OWNER).status());
    }
    @Test void defaultDisabledViewerAndMidImportCancelNoSecondGet(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var off=gate(p,c,false);var svc=service(off);var req=request(service(on),p);String key=UUID.randomUUID().toString();
        assertFalse(svc.connection(WS,p,OWNER).available());
        assertEquals("CANONRY_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,VIEWER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var queued=service(on).create(WS,p,OWNER,key,req);var ready=on.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new CanonryWorker(off,repo).execute(claim,ready,g->{calls.incrementAndGet();service(on).cancel(WS,p,queued.importId(),OWNER);return CanonryWorkflowFixture.project();});
        assertEquals(1,calls.get());var cancelled=svc.get(WS,p,queued.importId(),OWNER);assertEquals("CANCELLED",cancelled.status());assertNull(cancelled.result());assertEquals(1,intents(cancelled.importId()));
    }
    @Test void failedReadNeverRetriesOrPublishesPartialReceipt(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var svc=service(on);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));var ready=on.ready(WS,p).orElseThrow();
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new CanonryWorker(gate(p,c,false),repo).execute(claim,ready,g->{int n=calls.incrementAndGet();if(n==3)return new CanonryConnector.Reply(429,"application/json",null,"upstream secret".getBytes());return CanonryWorkflowFixture.response(g);});
        assertEquals(3,calls.get());var failed=svc.get(WS,p,queued.importId(),OWNER);assertEquals("FAILED",failed.status());assertEquals("RATE_LIMITED",failed.reason());assertNull(failed.result());assertEquals(3,intents(failed.importId()));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
    }
}
