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
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.domain.http.transport.ElmoWorkflowTlsLab;
import ru.adops.app.connector.elmo.ElmoWorkflowFixture;
import java.time.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ElmoWorkflowPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static ElmoImportRepository repo;private static final String OWNER="elmo-test-owner",VIEWER="elmo-test-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    @TempDir Path temp;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3d.workflow.pg.url"),a,p;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();a=pg.getUsername();p=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3d_workflow_test"))throw new IllegalArgumentException("Dedicated loopback test only");a="postgres";p="";}
        var adminSource=source(url,a,p);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE elmo_workflow_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO elmo_workflow_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO elmo_workflow_runtime");
        var s=source(url,"elmo_workflow_runtime","fixture-only-test-password");db=new JdbcTemplate(s);manager=new DataSourceTransactionManager(s);tx=new TransactionTemplate(manager);
        var json=new ObjectMapper();projects=new PlanOnlyService(db,json);repo=new ElmoImportRepository(db,json,manager);
        tx.executeWithoutResult(t->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);});
    }
    private static PGSimpleDataSource source(String u,String n,String p){var s=new PGSimpleDataSource();s.setURL(u);s.setUser(n);s.setPassword(p);return s;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private UUID setup(){return tx.execute(t->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("CrawlSEO fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))).id());}
    private ElmoGate gate(UUID project,UUID connector,boolean enabled){return gate(project,connector,enabled,"org1");}
    private ElmoGate gate(UUID project,UUID connector,boolean enabled,String site){
        var e=new MockEnvironment().withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_ELMO_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_ELMO_EGRESS_APPROVED","true").withProperty("ADOPS_ELMO_WORKER_ENABLED","true")
            .withProperty("ADOPS_ELMO_WORKSPACE_ID",WS.toString()).withProperty("ADOPS_ELMO_PROJECT_ID",project.toString())
            .withProperty("ADOPS_ELMO_CONNECTOR_ID",connector.toString()).withProperty("ADOPS_ELMO_ORIGIN","https://elmo.internal:8443")
            .withProperty("ADOPS_ELMO_PIN","10.1.2.3").withProperty("ADOPS_ELMO_CREDENTIAL_REF","credential1")
            .withProperty("ADOPS_ELMO_PROVIDER_ORGANIZATION_ID",site).withProperty("ADOPS_ELMO_PROVIDER_BRAND_ID","brand1").withProperty("ADOPS_ELMO_PROVIDER_PROMPT_ID",ElmoWorkflowFixture.promptId().toString()).withProperty("ADOPS_ELMO_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_ELMO_API_KEY","elmo_fixture-123");
        e.setActiveProfiles("test");return new ElmoGate(e);
    }
    private ElmoModels.Create request(ElmoService svc,UUID project){var c=svc.connection(WS,project,OWNER);return new ElmoModels.Create(c.connectorId(),ElmoWorkflowFixture.runId(),true,c.configVersionId(),c.providerOrganizationId(),c.providerBrandId(),c.providerPromptId(),c.expectedDomain(),c.bindingRevision());}
    private ElmoService service(ElmoGate g){return new ElmoService(new OwnershipAccess(db),g,repo,manager,db);}

    private int intents(UUID importId){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return db.queryForObject("SELECT count(*)::int FROM s3_elmo_intent WHERE workspace_id=? AND import_id=?",Integer.class,WS,importId);});}
    @Test void exactStoredRunFourCallsActualPinnedTlsAndDurableReceipt()throws Exception{
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var ready=g.ready(WS,p).orElseThrow();
        assertTrue(svc.connection(WS,p,OWNER).available());assertNull(svc.connection(WS,setup(),OWNER).connectorId());
        String key=UUID.randomUUID().toString();var req=request(svc,p);var queued=svc.create(WS,p,OWNER,key,req);
        assertEquals("QUEUED",queued.status());assertFalse(queued.authorizesMetricPass());assertEquals(queued.importId(),svc.create(WS,p,OWNER,key,req).importId());
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();
        try(var lab=new ElmoWorkflowTlsLab(temp,ElmoWorkflowFixture.paths(),ElmoWorkflowFixture.bodies())){
            new ElmoWorker(gate(p,c,false),repo).execute(claim,ready,ElmoWorkflowFixture.transport(ready.binding(),new ElmoConnector.Request(claim.workspaceId(),claim.projectId(),claim.connectorId(),claim.importId(),claim.providerRunId()),lab));
            assertEquals(4,lab.dials());assertEquals(ElmoWorkflowFixture.paths(),lab.requests());
        }
        var result=svc.get(WS,p,queued.importId(),VIEWER);assertEquals("COMPLETED",result.status());assertNotNull(result.result());
        assertFalse(result.result().historicalBrandDomainVerified());assertFalse(result.result().sampleCoverageKnown());assertNull(result.result().language());assertEquals("chatgpt",result.result().observation().model());assertEquals("US",result.result().observation().country());assertEquals(2,result.result().observation().citations().size());assertEquals(4,result.result().sources().size());assertEquals(4,intents(result.importId()));
        assertEquals(List.of(ElmoConnector.Endpoint.ME,ElmoConnector.Endpoint.BRAND,ElmoConnector.Endpoint.RUN,ElmoConnector.Endpoint.BRAND_RECHECK),result.result().sources().stream().map(ElmoConnector.SourceEvidence::endpoint).toList());
        assertFalse(result.authorizesMetricPass());assertFalse(result.toString().contains("SECRET"));assertFalse(result.toString().contains("pagecursor"));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
        assertEquals(result,service(gate(p,c,false)).create(WS,p,OWNER,key,req));assertEquals(1,svc.list(WS,p,OWNER).total());
    }
    @Test void changedSameConnectorOrConfigFailsWithoutImportAndExactReplayBeforeGate(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var req=request(svc,p);String key=UUID.randomUUID().toString();
        var changed=service(gate(p,c,true,"org2"));assertNotEquals(req.bindingRevision(),changed.connection(WS,p,OWNER).bindingRevision());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->changed.create(WS,p,OWNER,key,req)).code);assertEquals(0,changed.list(WS,p,OWNER).total());
        tx.execute(t->projects.changeConfig(WS,OWNER,p,new PlanOnlyModels.ChangeConfig(req.configVersionId(),new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",101,4))));
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var next=request(svc,p);var queued=svc.create(WS,p,OWNER,key,next);assertEquals(next.bindingRevision(),queued.bindingRevision());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(ElmoImportRepository.Problem.class,()->svc.create(WS,p,OWNER,key,req)).code());
        assertEquals(queued.importId(),service(gate(p,c,false)).create(WS,p,OWNER,key,next).importId());
        assertEquals("CANCELLED",svc.cancel(WS,p,queued.importId(),OWNER).status());
    }
    @Test void defaultDisabledViewerAndMidImportCancelNoSecondGet(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var off=gate(p,c,false);var svc=service(off);var req=request(service(on),p);String key=UUID.randomUUID().toString();
        assertFalse(svc.connection(WS,p,OWNER).available());
        assertEquals("ELMO_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,OWNER,key,req)).code);
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->svc.create(WS,p,VIEWER,key,req)).code);assertEquals(0,svc.list(WS,p,OWNER).total());
        var queued=service(on).create(WS,p,OWNER,key,req);var ready=on.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new ElmoWorker(off,repo).execute(claim,ready,g->{calls.incrementAndGet();service(on).cancel(WS,p,queued.importId(),OWNER);return ElmoWorkflowFixture.response(g);});
        assertEquals(1,calls.get());var cancelled=svc.get(WS,p,queued.importId(),OWNER);assertEquals("CANCELLED",cancelled.status());assertNull(cancelled.result());assertEquals(1,intents(cancelled.importId()));
    }
    @Test void failedReadNeverRetriesOrPublishesPartialReceipt(){
        UUID p=setup(),c=UUID.randomUUID();var on=gate(p,c,true);var svc=service(on);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));var ready=on.ready(WS,p).orElseThrow();
        var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new ElmoWorker(gate(p,c,false),repo).execute(claim,ready,g->{int n=calls.incrementAndGet();if(n==3)return new ElmoConnector.Reply(429,"application/json",null,"upstream secret".getBytes(),Instant.now());return ElmoWorkflowFixture.response(g);});
        assertEquals(3,calls.get());var failed=svc.get(WS,p,queued.importId(),OWNER);assertEquals("FAILED",failed.status());assertEquals("RATE_LIMITED",failed.reason());assertNull(failed.result());assertEquals(3,intents(failed.importId()));
        assertTrue(repo.claim(ready.binding(),ready.bindingSha256()).isEmpty());
    }
    @Test void nonReadOnlyOrgKeyStopsAfterMe(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));
        var ready=g.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var calls=new AtomicInteger();
        new ElmoWorker(gate(p,c,false),repo).execute(claim,ready,call->{calls.incrementAndGet();return ElmoWorkflowFixture.writeKey(call);});
        var result=svc.get(WS,p,queued.importId(),OWNER);assertEquals("FAILED",result.status());assertEquals("AUTH_DENIED",result.reason());assertNull(result.result());assertEquals(1,calls.get());
    }
    @Test void databaseRejectsForgedIntentAndReplayIsNeverDispatchable(){
        UUID p=setup(),c=UUID.randomUUID();var g=gate(p,c,true);var svc=service(g);var queued=svc.create(WS,p,OWNER,UUID.randomUUID().toString(),request(svc,p));
        var ready=g.ready(WS,p).orElseThrow();var claim=repo.claim(ready.binding(),ready.bindingSha256()).orElseThrow();var b=ready.binding();var hash=ready.bindingSha256();
        assertThrows(org.springframework.dao.DataAccessException.class,()->tx.execute(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.queryForObject("SELECT set_config('adops.elmo_enabled','on',true)",String.class);
            db.queryForObject("SELECT set_config('adops.elmo_binding_sha256',?,true)",String.class,hash);
            return db.update("INSERT INTO s3_elmo_intent(workspace_id,project_id,import_id,id,attempt,sequence,endpoint,connector_id,binding_sha256,request_sha256,reserved_body_bytes,timeout_ms,deadline_at) VALUES(?,?,?,?,1,1,'ME',?,?,?,1024,1000,clock_timestamp()+interval '1 second')",WS,p,claim.importId(),UUID.randomUUID(),c,hash,"0".repeat(64));
        }));
        var req=new ElmoConnector.Get(WS,p,c,ElmoConnector.exactUri(b,claim.providerRunId(),ElmoConnector.Endpoint.ME),b.credentialRef(),ElmoConnector.Endpoint.ME,Duration.ofSeconds(5),1024);
        var wrong=new ElmoConnector.Get(WS,p,c,java.net.URI.create("https://unapproved.invalid/api/v1/me"),b.credentialRef(),ElmoConnector.Endpoint.ME,Duration.ofSeconds(5),1024);
        assertEquals(ElmoConnector.requestSha256(req.uri()),ElmoConnector.requestSha256(wrong.uri()));assertFalse(repo.reserveRead(claim,b,hash,wrong).allowed());assertEquals(0,intents(queued.importId()));
        var first=repo.reserveRead(claim,b,hash,req);assertTrue(first.allowed());assertTrue(first.newlyIssued());
        var replay=repo.reserveRead(claim,b,hash,req);assertFalse(replay.allowed());assertFalse(replay.newlyIssued());assertEquals(first.intentId(),replay.intentId());
        var p2=new ElmoConnector.Get(WS,p,c,ElmoConnector.exactUri(b,claim.providerRunId(),ElmoConnector.Endpoint.BRAND),b.credentialRef(),ElmoConnector.Endpoint.BRAND,Duration.ofSeconds(5),1024);
        assertFalse(repo.reserveRead(claim,b,hash,p2).allowed());assertEquals(1,intents(queued.importId()));
        svc.cancel(WS,p,queued.importId(),OWNER);
    }
}
