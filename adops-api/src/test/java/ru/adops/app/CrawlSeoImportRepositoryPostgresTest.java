package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Lab fixture connector responses and disposable PG; no real provider or network access. */
class CrawlSeoImportRepositoryPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static CrawlSeoImportRepository repo;
    private static final String HASH="a".repeat(64),CHANGED="b".repeat(64);private static F legacy;
    private record F(UUID ws,UUID p,String owner,UUID config,Binding binding){}
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s3a.fixture.pg.url"),user,password;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();user=pg.getUsername();password=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3a_test"))throw new IllegalArgumentException("Dedicated loopback synthetic DB required");user=System.getProperty("adops.s3a.fixture.pg.user","postgres");password=System.getProperty("adops.s3a.fixture.pg.password","");}
        var adminSource=source(url,user,password);var admin=new JdbcTemplate(adminSource);assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("10").load().migrate();
        admin.execute("CREATE ROLE s3a_import_test_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");admin.execute("GRANT USAGE ON SCHEMA public TO s3a_import_test_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s3a_import_test_runtime");
        var runtime=source(url,"s3a_import_test_runtime","fixture-only-test-password");db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);repo=new CrawlSeoImportRepository(db,new ObjectMapper(),manager);legacy=create("example.com");
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s3a_import_test_runtime");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    private static <T>T in(UUID ws,Supplier<T> operation){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    private static F create(String domain){UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID(),connector=UUID.randomUUID();String owner="s3a-"+UUID.randomUUID();in(ws,()->{
        db.update("INSERT INTO s1_workspace VALUES(?,'Lab')",ws);db.update("INSERT INTO s1_member VALUES(?,?,'OWNER')",ws,owner);db.update("INSERT INTO s1_member VALUES(?,'viewer','VIEWER')",ws);db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Lab')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,?::jsonb)",ws,p,config,"{\"siteUrl\":\"https://"+domain+"/\"}");db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws,p);return true;});
        return new F(ws,p,owner,config,new Binding(ws,p,connector,URI.create("https://provider.example.com"),"admin-secret-ref",CrawlSeoConnector.VERSION,"site_1",domain));}
    private static String key(){return UUID.randomUUID().toString();}
    private static CrawlSeoImportRepository.ImportRun createImport(F f,String crawl,String key){return repo.create(f.binding,HASH,f.owner,crawl,key,f.config,f.binding.siteId(),f.binding.expectedDomain(),HASH);}
    private static Receipt receipt(F f,CrawlSeoImportRepository.Claim c,int count,int total){
        String issue="{\"severity\":\"WARNING\",\"type\":\"MISSING_TITLE\",\"url\":\"https://"+f.binding.expectedDomain()+"/raw-private-path?token=PRIVATE\",\"message\":\"PRIVATE MESSAGE VALUE\"}";
        String list=String.join(",",Collections.nCopies(count,issue));
        String body="{\"site\":{\"id\":\""+f.binding.siteId()+"\",\"domain\":\""+f.binding.expectedDomain()+"\"},\"crawl\":{\"id\":\""+c.crawlId()+"\",\"status\":\"COMPLETED\",\"startedAt\":\"2026-01-01T00:00:00Z\",\"finishedAt\":\"2026-01-01T00:01:00Z\",\"pagesFound\":10,\"issuesFound\":999,\"healthScore\":null},\"total\":"+total+",\"bySeverity\":{\"CRITICAL\":0,\"WARNING\":"+total+",\"INFO\":0},\"noindexPages\":8,\"noindexWarning\":{\"noindexPages\":8,\"fetchedPages\":10},\"issues\":["+list+"]}";
        var connector=new CrawlSeoConnector(f.binding,get->{assertEquals(f.binding.origin().resolve("/api/v1/sites/site_1/crawls/"+c.crawlId()+"/issues?limit=500"),get.uri());return new Reply(200,"application/json",null,body.getBytes(StandardCharsets.UTF_8));},Clock.systemUTC());
        return connector.importExisting(new Request(f.ws,f.p,f.binding.connectorId(),c.importId(),c.crawlId(),500));
    }
    private static Receipt changed(Receipt r,Coverage coverage,URI uri){return new Receipt(r.workspaceId(),r.projectId(),r.connectorId(),r.runId(),r.sourceVersion(),r.revision(),r.siteId(),r.crawlId(),uri,r.fetchedAt(),r.crawlStartedAt(),r.crawlFinishedAt(),r.pagesFound(),r.providerIssuesFound(),r.healthScore(),r.visibleTotal(),r.bySeverity(),r.noindexPages(),r.noindexWarning(),r.requestedLimit(),coverage,r.issues(),r.rawResponseSha256(),r.rawResponseBytes());}
    @Test void upgradesExistingConfigAndEnforcesDomainOwnerAndExplicitId(){
        assertEquals(legacy.config,in(legacy.ws,()->db.queryForObject("SELECT current_config_id FROM s1_project WHERE id=?",UUID.class,legacy.p)));
        assertEquals(400,assertThrows(CrawlSeoImportRepository.Problem.class,()->createImport(legacy,"latest",key())).status());assertEquals(403,assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(legacy.binding,HASH,"viewer","crawl_x",key(),legacy.config,legacy.binding.siteId(),legacy.binding.expectedDomain(),HASH)).status());
        Binding wrong=new Binding(legacy.ws,legacy.p,legacy.binding.connectorId(),legacy.binding.origin(),"ref",CrawlSeoConnector.VERSION,legacy.binding.siteId(),"other.com");assertEquals("CONFIG_DOMAIN_MISMATCH",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(wrong,HASH,legacy.owner,"crawl_x",key(),legacy.config,wrong.siteId(),wrong.expectedDomain(),HASH)).code());
        assertThrows(DataAccessException.class,()->in(legacy.ws,()->db.update("INSERT INTO s3_crawlseo_import(workspace_id,project_id,id,connector_id,binding_sha256,config_version_id,site_id,expected_domain,crawl_id,created_by,idem_key,request_sha256,status,attempt) VALUES(?,?,?,?,?,?,?,?,?,?,?,?, 'QUEUED',0)",legacy.ws,legacy.p,UUID.randomUUID(),legacy.binding.connectorId(),HASH,legacy.config,"site_1","example.com","crawl",legacy.owner,key(),HASH)));
    }
    @Test void oneClaimOneCommittedGetAndAtomicRedactedReceipt(){F f=create("example.com");String k=key();var run=createImport(f,"crawl_1",k);assertEquals(run,repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_1",k,f.config,f.binding.siteId(),f.binding.expectedDomain(),HASH).orElseThrow());assertEquals(run,createImport(f,"crawl_1",k));assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CrawlSeoImportRepository.Problem.class,()->createImport(f,"different",k)).code());assertEquals("IMPORT_ALREADY_ACTIVE",assertThrows(CrawlSeoImportRepository.Problem.class,()->createImport(f,"crawl_2",key())).code());
        CrawlSeoImportRepository.Claim c;CrawlSeoImportRepository.Admission read;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var a=pool.submit(()->repo.claim(f.binding,HASH));var b=pool.submit(()->repo.claim(f.binding,HASH));try{var one=a.get(5,TimeUnit.SECONDS);var two=b.get(5,TimeUnit.SECONDS);assertNotEquals(one.isPresent(),two.isPresent());c=one.orElseGet(two::orElseThrow);}catch(Exception e){throw new AssertionError(e);}
            var x=pool.submit(()->repo.reserveRead(c,f.binding,HASH));var y=pool.submit(()->repo.reserveRead(c,f.binding,HASH));try{var p1=x.get(5,TimeUnit.SECONDS);var p2=y.get(5,TimeUnit.SECONDS);assertNotEquals(p1.allowed(),p2.allowed());assertEquals(p1.intentId(),p2.intentId());read=p1.allowed()?p1:p2;}catch(Exception e){throw new AssertionError(e);}
        }
        Receipt observed=receipt(f,c,2,2);assertFalse(repo.complete(c,read.intentId(),f.binding,HASH,changed(observed,Coverage.PARTIAL_LIMIT,observed.sourceUri())));assertFalse(repo.complete(c,read.intentId(),f.binding,HASH,changed(observed,observed.coverage(),URI.create("https://other.example.com/"))));assertNull(repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result());assertEquals("RUNNING",repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().run().status());
        assertTrue(repo.complete(c,read.intentId(),f.binding,HASH,observed));var saved=repo.get(f.ws,f.p,run.id(),"viewer").orElseThrow();assertEquals("COMPLETED",saved.run().status());assertEquals(Coverage.COMPLETE_VISIBLE_ISSUE_LIST,saved.result().coverage());assertEquals(2,saved.result().issues().size());assertEquals(saved.result().issues().get(0),saved.result().issues().get(1));assertEquals(999,saved.result().providerIssuesFound());assertFalse(saved.result().authorizesMetricPass());assertNotNull(saved.result().normalizedSha256());assertEquals(4,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_crawlseo_event",Integer.class)));
        String normalized=in(f.ws,()->db.queryForObject("SELECT s3_crawlseo_normalized(r)::text FROM s3_crawlseo_result r",String.class));assertFalse(normalized.contains("PRIVATE"));assertFalse(normalized.contains("provider.example.com"));assertFalse(normalized.contains("admin-secret-ref"));assertFalse(normalized.contains("raw-private-path"));assertEquals(saved.result().normalizedSha256(),in(f.ws,()->db.queryForObject("SELECT encode(sha256(convert_to(s3_crawlseo_normalized(r)::text,'UTF8')),'hex') FROM s3_crawlseo_result r",String.class)));
        assertFalse(repo.complete(c,read.intentId(),f.binding,HASH,observed));assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("UPDATE s3_crawlseo_result SET authorizes_metric_pass=true")));assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_crawlseo_result WHERE workspace_id=?",Integer.class,f.ws)));
    }
    @Test void coverageLimitAndInconsistentVisibleCountsAreNeverPass(){F f=create("example.com");var run=createImport(f,"crawl_2",key());var c=repo.claim(f.binding,HASH).orElseThrow();var read=repo.reserveRead(c,f.binding,HASH);Receipt observed=receipt(f,c,500,501);assertEquals(Coverage.PARTIAL_LIMIT,observed.coverage());assertTrue(repo.complete(c,read.intentId(),f.binding,HASH,observed));var result=repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result();assertEquals(500,result.issues().size());assertEquals(501,result.visibleTotal());assertFalse(result.authorizesMetricPass());
        var run2=createImport(f,"crawl_3",key());var c2=repo.claim(f.binding,HASH).orElseThrow();var read2=repo.reserveRead(c2,f.binding,HASH);Receipt inconsistent=receipt(f,c2,1,7);assertEquals(Coverage.PARTIAL_INCONSISTENT_COUNTS,inconsistent.coverage());assertTrue(repo.complete(c2,read2.intentId(),f.binding,HASH,inconsistent));assertEquals(Coverage.PARTIAL_INCONSISTENT_COUNTS,repo.get(f.ws,f.p,run2.id(),f.owner).orElseThrow().result().coverage());
    }
    @Test void cancellationBindingConfigAndFailuresNeverCreateResult(){F f=create("example.com");var run=createImport(f,"crawl_4",key());var c=repo.claim(f.binding,HASH).orElseThrow();var read=repo.reserveRead(c,f.binding,HASH);Receipt observed=receipt(f,c,1,1);assertEquals("CANCELLED",repo.cancel(f.ws,f.p,run.id(),f.owner).status());assertFalse(repo.complete(c,read.intentId(),f.binding,HASH,observed));assertFalse(repo.reserveRead(c,f.binding,HASH).allowed());assertNull(repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result());
        var second=createImport(f,"crawl_5",key());assertTrue(repo.claim(f.binding,CHANGED).isEmpty());assertEquals("BINDING_STALE",repo.get(f.ws,f.p,second.id(),f.owner).orElseThrow().run().reason());var third=createImport(f,"crawl_6",key());var cc=repo.claim(f.binding,HASH).orElseThrow();assertTrue(repo.fail(cc,"AUTH_DENIED"));assertEquals("FAILED",repo.get(f.ws,f.p,third.id(),f.owner).orElseThrow().run().status());assertNull(repo.get(f.ws,f.p,third.id(),f.owner).orElseThrow().result());
        var fourth=createImport(f,"crawl_7",key());in(f.ws,()->{UUID next=UUID.randomUUID();db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",f.ws,f.p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,f.ws,f.p);return true;});assertTrue(repo.claim(f.binding,HASH).isEmpty());assertEquals("CONFIG_STALE",repo.get(f.ws,f.p,fourth.id(),f.owner).orElseThrow().run().reason());assertEquals(1,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_crawlseo_intent",Integer.class)));
    }
    @Test void rateLimitAndHistoricalReplayNoDispatch(){F f=create("example.com");String first=key();var r=createImport(f,"crawl_0",first);repo.cancel(f.ws,f.p,r.id(),f.owner);for(int i=1;i<10;i++){var next=createImport(f,"crawl_"+i,key());repo.cancel(f.ws,f.p,next.id(),f.owner);}assertEquals(429,assertThrows(CrawlSeoImportRepository.Problem.class,()->createImport(f,"new",key())).status());assertEquals(r.id(),repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_0",first,f.config,f.binding.siteId(),f.binding.expectedDomain(),HASH).orElseThrow().id());assertEquals(10,repo.list(f.ws,f.p,"viewer").size());assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_crawlseo_intent",Integer.class)));
    }
    @Test void stalePreviewAndDifferentExpectedReplayNeverReserve(){F f=create("example.com");String k=key();
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(f.binding,HASH,f.owner,"crawl_a",k,f.config,"wrong_site",f.binding.expectedDomain(),HASH)).code());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(f.binding,HASH,f.owner,"crawl_a",k,f.config,f.binding.siteId(),f.binding.expectedDomain(),CHANGED)).code());
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(f.binding,HASH,f.owner,"crawl_a",k,f.config,f.binding.siteId(),"other.com",HASH)).code());
        assertEquals(0,repo.listWithTotal(f.ws,f.p,f.owner).total());var original=createImport(f,"crawl_a",k);repo.cancel(f.ws,f.p,original.id(),f.owner);
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_a",k,f.config,"wrong_site",f.binding.expectedDomain(),HASH)).code());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_a",k,f.config,f.binding.siteId(),f.binding.expectedDomain(),CHANGED)).code());
        UUID next=UUID.randomUUID();in(f.ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",f.ws,f.p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,f.ws,f.p);return true;});
        assertEquals("IMPORT_PREVIEW_STALE",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.create(f.binding,HASH,f.owner,"crawl_b",key(),f.config,f.binding.siteId(),f.binding.expectedDomain(),HASH)).code());
        assertEquals(original.id(),repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_a",k,f.config,f.binding.siteId(),f.binding.expectedDomain(),HASH).orElseThrow().id());
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CrawlSeoImportRepository.Problem.class,()->repo.replay(f.ws,f.p,f.owner,f.binding.connectorId(),"crawl_a",k,next,f.binding.siteId(),f.binding.expectedDomain(),HASH)).code());
        assertEquals(1,repo.listWithTotal(f.ws,f.p,f.owner).total());assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_crawlseo_intent",Integer.class)));
    }

}
