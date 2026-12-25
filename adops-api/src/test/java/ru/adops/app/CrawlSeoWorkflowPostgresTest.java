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
import ru.adops.app.connector.crawlseo.CrawlSeoConnector;
import ru.adops.domain.http.transport.CrawlSeoWorkerTlsLab;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CrawlSeoWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static CrawlSeoImportRepository repo;private static final String OWNER="crawlseo-test-owner",VIEWER="crawlseo-test-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    @TempDir Path temp;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3a.workflow.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3a_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        var adminSource=source(url,a,p);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE crawlseo_workflow_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO crawlseo_workflow_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO crawlseo_workflow_runtime");
        var s=source(url,"crawlseo_workflow_runtime","fixture-only-test-password");db=new JdbcTemplate(s);manager=new DataSourceTransactionManager(s);tx=new TransactionTemplate(manager);
        var json=new ObjectMapper();projects=new PlanOnlyService(db,json);repo=new CrawlSeoImportRepository(db,json,manager);
        tx.executeWithoutResult(t->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);});
    }
    private static PGSimpleDataSource source(String u,String n,String p){var s=new PGSimpleDataSource();s.setURL(u);s.setUser(n);s.setPassword(p);return s;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private UUID setup(){return tx.execute(t->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("CrawlSEO fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))).id());}
    private CrawlSeoGate gate(UUID project,UUID connector,boolean enabled){return gate(project,connector,enabled,"site1");}
    private CrawlSeoGate gate(UUID project,UUID connector,boolean enabled,String site){
        var e=new MockEnvironment().withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_CRAWLSEO_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_CRAWLSEO_EGRESS_APPROVED","true").withProperty("ADOPS_CRAWLSEO_WORKER_ENABLED","true")
            .withProperty("ADOPS_CRAWLSEO_WORKSPACE_ID",WS.toString()).withProperty("ADOPS_CRAWLSEO_PROJECT_ID",project.toString())
            .withProperty("ADOPS_CRAWLSEO_CONNECTOR_ID",connector.toString()).withProperty("ADOPS_CRAWLSEO_ORIGIN","https://crawlseo.internal:8443")
            .withProperty("ADOPS_CRAWLSEO_PIN","10.1.2.3").withProperty("ADOPS_CRAWLSEO_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_CRAWLSEO_SITE_ID",site).withProperty("ADOPS_CRAWLSEO_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_CRAWLSEO_API_KEY","fixture_key-123");
        e.setActiveProfiles("test");return new CrawlSeoGate(e);
    }
    private CrawlSeoModels.Create request(CrawlSeoService svc,UUID project){var c=svc.connection(WS,project,OWNER);return new CrawlSeoModels.Create(c.connectorId(),"crawl1",true,c.configVersionId(),c.siteId(),c.expectedDomain(),c.bindingRevision());}
    private CrawlSeoService service(CrawlSeoGate g){return new CrawlSeoService(new OwnershipAccess(db),g,repo,manager,db);}
    @Test void explicitImportActualTlsLoopbackAndDurableReceiptNoSecondDial() throws Exception{
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var ready=g.ready(WS,p).orElseThrow();
        assertTrue(svc.connection(WS,p,OWNER).available());assertNull(svc.connection(WS,setup(),OWNER).connectorId());
        String key=UUID.randomUUID().toString();var req=request(svc,p);var queued=svc.create(WS,p,OWNER,key,req);
        assertEquals("QUEUED",queued.status());assertFalse(queued.authorizesMetricPass());
        assertEquals(queued.importId(),svc.create(WS,p,OWNER,key,req).importId());
        var json="""
            {"site":{"id":"site1","domain":"example.com","gscProperty":null},"crawl":{"id":"crawl1","status":"COMPLETED","startedAt":"2025-01-01T10:00:00Z","finishedAt":"2025-01-01T10:01:00Z","pagesFound":12,"issuesFound":8,"healthScore":80,"error":null},"total":1,"bySeverity":{"CRITICAL":0,"WARNING":1,"INFO":0},"noindexPages":0,"noindexWarning":null,"issues":[{"type":"MISSING_TITLE","severity":"WARNING","url":"https://example.com/a?token=SECRET","message":"UPSTREAM_SECRET"}]}
            """;
        try(var lab=new CrawlSeoWorkerTlsLab(temp,json)){
            var local=new CrawlSeoConnector(ready.binding(),lab.transport(),Clock.systemUTC());
            var worker=new CrawlSeoWorker(gate(p,c,false),repo);var testReady=new CrawlSeoGate.Ready(ready.binding(),ready.bindingSha256(),local);
            worker.execute(testReady);worker.execute(testReady);
            assertEquals(1,lab.dials());assertTrue(lab.request().startsWith("GET /api/v1/sites/site1/crawls/crawl1/issues?limit=500 HTTP/1.1\r\n"));
        }
        var result=svc.get(WS,p,queued.importId(),VIEWER);assertEquals("COMPLETED",result.status());assertNotNull(result.result());
        assertEquals(8,result.result().providerIssuesFound());assertFalse(result.authorizesMetricPass());assertFalse(result.toString().contains("SECRET"));
        assertEquals(result,service(gate(p,c,false)).create(WS,p,OWNER,key,req));
        assertEquals(1,svc.list(WS,p,OWNER).total());
    }
    @Test void staleReviewedConfigAndSameConnectorChangedBindingCreateNothing(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var req=request(svc,p);String key=UUID.randomUUID().toString();
        var changed=service(gate(p,c,true,"site2"));assertNotEquals(req.bindingRevision(),changed.connection(WS,p,OWNER).bindingRevision());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->changed.create(WS,p,OWNER,key,req)).code);
        assertEquals(0,changed.list(WS,p,OWNER).total());
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(req.configVersionId(),new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);
        assertEquals(0,svc.list(WS,p,OWNER).total());
        var next=request(svc,p);var queued=svc.create(WS,p,OWNER,key,next);
        assertEquals(next.bindingRevision(),queued.bindingRevision());assertEquals(next.configVersionId(),queued.configVersionId());
        var conflict=assertThrows(CrawlSeoImportRepository.Problem.class,()->svc.create(WS,p,OWNER,key,req));assertEquals("IDEMPOTENCY_CONFLICT",conflict.code());
        assertEquals(queued.importId(),service(gate(p,c,false)).create(WS,p,OWNER,key,next).importId());
        assertEquals(1,svc.list(WS,p,OWNER).total());
    }
    @Test void defaultDeniedViewerAndCancelledNeverDispatched(){
        UUID p=setup(),c=UUID.randomUUID();var off=gate(p,c,false);var svc=service(off);var req=request(service(gate(p,c,true)),p);String key=UUID.randomUUID().toString();
        assertFalse(svc.connection(WS,p,OWNER).available());
        assertEquals("CRAWLSEO_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,VIEWER,key,req)).code);
        assertEquals(0,svc.list(WS,p,OWNER).total());
        var on=gate(p,c,true);var r=service(on).create(WS,p,OWNER,key,req);
        assertEquals("CANCELLED",service(on).cancel(WS,p,r.importId(),OWNER).status());
        var ready=on.ready(WS,p).orElseThrow();var calls=new AtomicInteger();
        new CrawlSeoWorker(off,repo).execute(new CrawlSeoGate.Ready(ready.binding(),ready.bindingSha256(),new CrawlSeoConnector(ready.binding(),q->{calls.incrementAndGet();throw new AssertionError();},Clock.systemUTC())));
        assertEquals(0,calls.get());
    }
}
