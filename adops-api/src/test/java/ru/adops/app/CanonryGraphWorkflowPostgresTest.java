package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.mock.web.MockHttpServletRequest;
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
import ru.adops.app.connector.canonry.CanonryGraphConnector;
import ru.adops.app.connector.canonry.CanonryGraphWorkflowFixture;
import ru.adops.domain.http.transport.CanonryGraphWorkflowTlsLab;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CanonryGraphWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static CanonryGraphImportRepository repo;private static final String OWNER="canonry-graph-test-owner",VIEWER="canonry-graph-test-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    @TempDir Path temp;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3i.workflow.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3i_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        var adminSource=source(url,a,p);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE canonry_graph_workflow_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO canonry_graph_workflow_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO canonry_graph_workflow_runtime");
        var s=source(url,"canonry_graph_workflow_runtime","fixture-only-test-password");db=new JdbcTemplate(s);manager=new DataSourceTransactionManager(s);tx=new TransactionTemplate(manager);
        var json=new ObjectMapper();projects=new PlanOnlyService(db,json);repo=new CanonryGraphImportRepository(db,json,manager);
        tx.executeWithoutResult(t->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);});
    }
    private static PGSimpleDataSource source(String u,String n,String p){var s=new PGSimpleDataSource();s.setURL(u);s.setUser(n);s.setPassword(p);return s;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private UUID setup(){return tx.execute(t->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("CrawlSEO fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))).id());}
    private CanonryGraphGate gate(UUID project,UUID connector,boolean enabled){return gate(project,connector,enabled,"site1");}
    private CanonryGraphGate gate(UUID project,UUID connector,boolean enabled,String site){return gate(project,connector,enabled,site,currentConfig(project));}
    private UUID currentConfig(UUID project){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,WS,project);});}
    private CanonryGraphGate gate(UUID project,UUID connector,boolean enabled,String site,UUID cfg){
        var e=new MockEnvironment().withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_CANONRY_GRAPH_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_CANONRY_GRAPH_EGRESS_APPROVED","true").withProperty("ADOPS_CANONRY_GRAPH_WORKER_ENABLED","true")
            .withProperty("ADOPS_CANONRY_GRAPH_WORKSPACE_ID",WS.toString()).withProperty("ADOPS_CANONRY_GRAPH_PROJECT_ID",project.toString())
            .withProperty("ADOPS_CANONRY_GRAPH_CONNECTOR_ID",connector.toString()).withProperty("ADOPS_CANONRY_GRAPH_CONFIG_VERSION_ID",cfg.toString()).withProperty("ADOPS_CANONRY_GRAPH_PROVIDER_SITE_KEY","example.com").withProperty("ADOPS_CANONRY_GRAPH_ORIGIN","https://canonry.internal:8443")
            .withProperty("ADOPS_CANONRY_GRAPH_PIN","10.1.2.3").withProperty("ADOPS_CANONRY_GRAPH_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_CANONRY_GRAPH_PROVIDER_PROJECT_NAME",site).withProperty("ADOPS_CANONRY_GRAPH_PROVIDER_PROJECT_ID","provider-project").withProperty("ADOPS_CANONRY_GRAPH_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_CANONRY_GRAPH_API_KEY","fixture_key-123");
        e.setActiveProfiles("test");return new CanonryGraphGate(e);
    }
    private ObjectNode request(CanonryGraphService svc,UUID project){var c=svc.connection(WS,project,OWNER);return new ObjectMapper().createObjectNode().put("connectorId",c.connectorId().toString()).put("providerRunId","run1").put("confirmReadExisting",true).put("configVersionId",c.configVersionId().toString()).put("providerProjectId",c.providerProjectId()).put("providerProjectName",c.providerProjectName()).put("expectedDomain",c.expectedDomain()).put("providerSiteKey",c.providerSiteKey()).put("bindingRevision",c.bindingRevision());}
    private CanonryGraphModels.Import create(CanonryGraphService svc,UUID p,String actor,String key,ObjectNode body){var request=new MockHttpServletRequest();request.setContentType("application/json");request.setContent(body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));return svc.create(WS,p,actor,key,request);}
    private CanonryGraphService service(CanonryGraphGate g){return new CanonryGraphService(new OwnershipAccess(db),g,repo,manager,db);}

    private int intents(UUID importId){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_canonry_graph_intent WHERE workspace_id=? AND import_id=?",Integer.class,WS,importId);});}
    @Test void changedSameConnectorOrPinnedConfigFailsAndReplayRemainsExact(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var req=request(svc,p);String key=UUID.randomUUID().toString();
        var changed=service(gate(p,c,true,"site2"));assertNotEquals(req.path("bindingRevision").asText(),changed.connection(WS,p,OWNER).bindingRevision());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->create(changed,p,OWNER,key,req)).code);assertEquals(0,changed.list(WS,p,OWNER).total());
        var queued=create(svc,p,OWNER,key,req);assertEquals("QUEUED",queued.status());assertFalse(queued.authorizesMetricPass());
        assertEquals(queued.importId(),create(service(gate(p,c,false)),p,OWNER,key,req).importId());
        var cfg=UUID.fromString(req.path("configVersionId").asText());
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(cfg,new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertFalse(svc.connection(WS,p,OWNER).available());assertTrue(svc.connection(WS,p,OWNER).blockers().contains("CANONRY_GRAPH_CONFIG_VERSION_MISMATCH"));
        assertEquals(queued.importId(),create(svc,p,OWNER,key,req).importId());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->create(svc,p,OWNER,UUID.randomUUID().toString(),req)).code);
        var ready=g.ready(WS,p).orElseThrow();assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
        assertEquals("FAILED",svc.get(WS,p,queued.importId(),VIEWER).status());assertEquals(0,intents(queued.importId()));
        var nextSvc=service(gate(p,c,true));var next=request(nextSvc,p);assertNotEquals(req.path("bindingRevision").asText(),next.path("bindingRevision").asText());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CanonryGraphImportRepository.Problem.class,()->create(nextSvc,p,OWNER,key,next)).code());
        var nextRun=create(nextSvc,p,OWNER,UUID.randomUUID().toString(),next);assertEquals("CANCELLED",nextSvc.cancel(WS,p,nextRun.importId(),OWNER).status());
    }
    @Test void defaultDisabledViewerAndStaleClaimNoSocket(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var off=gate(p,c,false);var svc=service(off);var req=request(service(on),p);
        assertFalse(svc.connection(WS,p,OWNER).available());
        assertEquals("CANONRY_GRAPH_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->create(svc,p,OWNER,UUID.randomUUID().toString(),req)).code);
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->create(svc,p,VIEWER,UUID.randomUUID().toString(),req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var queued=create(service(on),p,OWNER,UUID.randomUUID().toString(),req);var ready=on.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();
        assertTrue(repo.current(claim,ready.binding(),ready.bindingSha256()));
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(claim.configVersionId(),new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertFalse(repo.current(claim,ready.binding(),ready.bindingSha256()));
        var calls=new AtomicInteger();new CanonryGraphWorker(off,repo).execute(claim,ready,g->{calls.incrementAndGet();throw new AssertionError("No stale socket");});
        assertEquals(0,calls.get());assertEquals(0,intents(queued.importId()));assertNull(svc.get(WS,p,queued.importId(),VIEWER).result());
    }
    @Test void sixExactStoredReadsActualMappedTlsAndDurableGraphReceipt()throws Exception{
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var ready=g.ready(WS,p).orElseThrow();
        assertTrue(svc.connection(WS,p,OWNER).available());assertNull(svc.connection(WS,setup(),OWNER).connectorId());
        var req=request(svc,p);String key=UUID.randomUUID().toString();var queued=create(svc,p,OWNER,key,req);
        assertEquals("QUEUED",queued.status());assertEquals("example.com",queued.providerSiteKey());assertFalse(queued.authorizesMetricPass());
        assertEquals(queued.importId(),create(svc,p,OWNER,key,req).importId());
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var paths=CanonryGraphWorkflowFixture.paths(ready.binding(),claim.providerRunId());
        try(var lab=new CanonryGraphWorkflowTlsLab(temp,paths,CanonryGraphWorkflowFixture.bodies(ready.binding(),claim.providerRunId()));
            var transport=CanonryGraphWorkflowFixture.transport(ready.binding(),claim.providerRunId(),lab,()->assertTrue(repo.current(claim,ready.binding(),ready.bindingSha256())))){
            new CanonryGraphWorker(gate(p,c,false),repo).execute(claim,ready,transport);
            assertEquals(6,lab.dials());assertEquals(paths,lab.requests());
        }
        var result=svc.get(WS,p,queued.importId(),VIEWER);assertEquals("COMPLETED",result.status());assertNotNull(result.result());
        assertEquals(2,result.result().pages().size());assertEquals(1,result.result().edges().size());
        assertEquals(CanonryGraphConnector.CoverageState.COMPLETE_RETAINED,result.result().pagesCoverage().state());
        assertEquals(CanonryGraphConnector.CoverageState.COMPLETE_RETAINED,result.result().edgesCoverage().state());
        assertEquals(6,result.result().sources().size());assertEquals(6,intents(result.importId()));
        assertEquals(List.of(CanonryGraphConnector.Endpoint.PROJECT,CanonryGraphConnector.Endpoint.CRAWL,CanonryGraphConnector.Endpoint.PAGES,CanonryGraphConnector.Endpoint.EDGES,CanonryGraphConnector.Endpoint.CRAWL_RECHECK,CanonryGraphConnector.Endpoint.PROJECT_RECHECK),result.result().sources().stream().map(CanonryGraphConnector.SourceEvidence::endpoint).toList());
        assertTrue(result.result().normalizedSha256().matches("[0-9a-f]{64}"));assertEquals("canonry-stored-graph-v1",result.result().normalizerRevision());
        assertTrue(result.result().pages().get(1).hasQuery());assertEquals(CanonryGraphConnector.Relation.ANCHOR,result.result().edges().getFirst().relation());
        assertNotNull(result.result().crawl().rootNodeSha256());assertFalse(result.authorizesMetricPass());
        String display=result.toString();for(String privateValue:List.of("private=query","private anchor","fixture_key-123","https://example.com/catalog/item","https://canonry.internal:8443"))assertFalse(display.contains(privateValue));
        assertEquals(result,create(service(gate(p,c,false)),p,OWNER,key,req));assertEquals(1,svc.list(WS,p,OWNER).total());
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
    }
    @Test void cancelledOrUnavailableReadNeverRetriesOrPublishesGraph(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var svc=service(on);var ready=on.ready(WS,p).orElseThrow();
        var queued=create(svc,p,OWNER,UUID.randomUUID().toString(),request(svc,p));var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new CanonryGraphWorker(gate(p,c,false),repo).execute(claim,ready,g->{calls.incrementAndGet();svc.cancel(WS,p,queued.importId(),OWNER);return CanonryGraphWorkflowFixture.response(ready.binding(),claim.providerRunId(),g);});
        assertEquals(1,calls.get());var cancelled=svc.get(WS,p,queued.importId(),OWNER);assertEquals("CANCELLED",cancelled.status());assertNull(cancelled.result());assertEquals(1,intents(cancelled.importId()));
        var second=create(svc,p,OWNER,UUID.randomUUID().toString(),request(svc,p));var active=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var count=new AtomicInteger();
        new CanonryGraphWorker(gate(p,c,false),repo).execute(active,ready,g->{if(count.incrementAndGet()==3)return new CanonryGraphConnector.Reply(429,"application/json",null,"upstream private body".getBytes(java.nio.charset.StandardCharsets.UTF_8),Instant.now());return CanonryGraphWorkflowFixture.response(ready.binding(),active.providerRunId(),g);});
        assertEquals(3,count.get());var failed=svc.get(WS,p,second.importId(),OWNER);assertEquals("FAILED",failed.status());assertEquals("RATE_LIMITED",failed.reason());assertNull(failed.result());assertEquals(3,intents(failed.importId()));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
    }
}
