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
import ru.adops.app.connector.canonry.CanonryConnector;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.connector.canonry.CanonryConnector.VERSION;
import static ru.adops.app.connector.canonry.CanonryConnector.MAX_BYTES;

/** Actual PostgreSQL with pure connector and lab HTTP receipts; no provider/network. */
class CanonryImportRepositoryPostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static CanonryImportRepository repo;private static F legacy;
    private static final String HASH="a".repeat(64),CHANGED="b".repeat(64);private record F(UUID ws,UUID p,String owner,UUID config,Binding binding){}
    static final String PROJECT="{\"id\":\"provider-project\",\"name\":\"site1\",\"canonicalDomain\":\"example.com\",\"configRevision\":3,\"displayName\":\"PRIVATE\"}";
    static final String SCORE="""
       {"project":"site1","runId":"run1","runStatus":"completed","runSelection":{"reason":"explicit-run"},"hasData":true,"aggregateScore":83,
        "auditedAt":"2026-01-01T10:00:00Z","pagesDiscovered":2,"pagesAudited":2,"pagesSkipped":0,"pagesErrored":0,"sites":[{"host":"example.com","main":true}]}
       """;
    static final String CRAWL="""
       {"project":"site1","runId":"run1","runStatus":"completed","hasCrawlData":true,"complete":true,"termination":"complete","detailsAvailable":true,
       "requestedRootUrl":"https://example.com/","rootUrl":"https://example.com/","crawlSchemaVersion":"1.0","engineVersion":"8.0.0","inventorySummary":{"total":2},
       "counts":{"pagesDiscovered":2,"pagesFetched":2,"pagesEligible":2,"findings":2},"sites":[{"host":"example.com","main":true}]}
       """;
    static final String PAGE="""
       {"nodeKey":"NODE","url":"https://example.com/PAGE?token=PRIVATE","canonicalUrl":"https://example.com/PAGE?token=PRIVATE","fetchState":"fetched",
        "httpStatus":200,"indexabilityState":"indexable","auditState":"audited","auditScore":83,"inventoryEligible":true,"healthState":"healthy","healthReason":"ok"}
       """;
    static final String ISSUE="""
       {"id":"ID","stableIdentity":true,"code":"robots.noindex","source":"page-finding","severity":null,"factorId":"robots","findingType":"missing",
       "disposition":"actionable","message":"UPSTREAM_PRIVATE","affectedPages":1,"examples":[{"url":"https://example.com/sensitive?token=PRIVATE"}],"examplesTruncated":false}
       """;
    @BeforeAll static void start(){String url=System.getProperty("adops.s3b.fixture.pg.url"),user,password;if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();user=pg.getUsername();password=pg.getPassword();}else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s3b_test"))throw new IllegalArgumentException("Dedicated loopback synthetic DB required");user=System.getProperty("adops.s3b.fixture.pg.user","postgres");password=System.getProperty("adops.s3b.fixture.pg.password","");}
        var adminSource=source(url,user,password);var admin=new JdbcTemplate(adminSource);assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("12").load().migrate();admin.execute("CREATE ROLE s3b_canonry_persist_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");admin.execute("GRANT USAGE ON SCHEMA public TO s3b_canonry_persist_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s3b_canonry_persist_runtime");var runtime=source(url,"s3b_canonry_persist_runtime","fixture-only-test-password");db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);repo=new CanonryImportRepository(db,new ObjectMapper(),manager);legacy=create();Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s3b_canonry_persist_runtime");}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    private static <T>T in(UUID ws,Supplier<T> operation){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    private static F create(){UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID(),connector=UUID.randomUUID();String owner="s3b-"+UUID.randomUUID();in(ws,()->{
        db.update("INSERT INTO s1_workspace VALUES(?,'Lab')",ws);db.update("INSERT INTO s1_member VALUES(?,?,'OWNER')",ws,owner);db.update("INSERT INTO s1_member VALUES(?,'viewer','VIEWER')",ws);db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Lab')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,config);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws,p);return true;});return new F(ws,p,owner,config,new Binding(ws,p,connector,URI.create("https://canonry.internal:8443"),"admin-ref-private",VERSION,"site1","provider-project","example.com"));}
    private static String key(){return UUID.randomUUID().toString();}
    private static CanonryImportRepository.ImportRun createImport(F f,String run,String key){return repo.create(f.binding,HASH,f.owner,run,key,f.config,f.binding.providerProjectId(),f.binding.providerProjectName(),f.binding.expectedDomain(),HASH);}
    private static CanonryImportRepository.Claim claim(F f){return repo.claim(f.binding,HASH).orElseThrow();}
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(Exception e){throw new AssertionError(e);}}
    private static Get get(F f,Endpoint phase,String path){return new Get(f.ws,f.p,f.binding.connectorId(),f.binding.origin().resolve(path),f.binding.credentialRef(),phase,Duration.ofSeconds(10),MAX_BYTES);}
    private static String pages(String rows,String cursor,int total){return "{\"project\":\"site1\",\"runId\":\"run1\",\"hasCrawlData\":true,\"complete\":true,\"termination\":\"complete\",\"inventorySummary\":{\"total\":"+total+"},\"total\":"+total+",\"nextCursor\":"+cursor+",\"pages\":["+rows+"]}";}
    private static String issues(String rows,String cursor,int total){return "{\"project\":\"site1\",\"runId\":\"run1\",\"runStatus\":\"completed\",\"complete\":true,\"termination\":\"complete\",\"attemptId\":\"attempt1\",\"auditedAt\":\"2026-01-01T10:00:00Z\",\"state\":\"available\",\"coverage\":{\"pageFindings\":\"available\",\"crossPage\":\"available\",\"auditedPages\":2,\"pagesWithFindingEvidence\":2,\"pagesWithoutFindingEvidence\":0,\"omittedFindings\":0},\"total\":"+total+",\"nextCursor\":"+cursor+",\"issues\":["+rows+"]}";}
    private static String page(int n){return PAGE.replace("NODE","node"+n).replace("PAGE","page"+n);}private static String issue(int n){return ISSUE.replace("ID","issue"+n);}
    private static Receipt fetch(F f,CanonryImportRepository.Claim c,boolean partial,boolean noCrawl){int[] pagesCount={0},issuesCount={0};var connector=new CanonryConnector(f.binding,g->{
        var a=repo.reserveRead(c,f.binding,HASH,g);assertTrue(a.allowed(),a.reason());assertTrue(a.newlyIssued());assertEquals(sha(g.uri().toASCIIString().getBytes(StandardCharsets.UTF_8)),a.requestSha256());assertFalse(repo.reserveRead(c,f.binding,HASH,g).allowed());
        String body=switch(g.endpoint()){
            case PROJECT,PROJECT_RECHECK->PROJECT;
            case SCORE->noCrawl?SCORE.replace(",\"sites\":[{\"host\":\"example.com\",\"main\":true}]",""):SCORE;
            case CRAWL->noCrawl?"{\"project\":\"site1\",\"runId\":null,\"runStatus\":null,\"hasCrawlData\":false,\"complete\":false,\"detailsAvailable\":false,\"termination\":null}":partial?CRAWL.replace("\"total\":2","\"total\":1000"):CRAWL;
            case PAGES->{int n=++pagesCount[0];yield partial?pages(page(n),"\"pagecursor"+n+"\"",1000):pages(page(n),n==1?"\"pagecursor\"":"null",2);}
            case ISSUES->{int n=++issuesCount[0];yield partial?issues(issue(n),"\"issuecursor"+n+"\"",1000):issues(issue(n),n==1?"\"issuecursor\"":"null",2);}};
        byte[] raw=body.getBytes(StandardCharsets.UTF_8);Instant observed=Instant.now();assertTrue(repo.completeRead(c,a.intentId(),f.binding,HASH,"COMPLETE",sha(raw),raw.length,observed));return new Reply(200,"application/json",null,raw);
    },Clock.systemUTC());return connector.importExisting(new Request(f.ws,f.p,f.binding.connectorId(),c.importId(),c.providerRunId()));}
    private static Receipt changed(Receipt r,List<SourceEvidence> sources){return new Receipt(r.workspaceId(),r.projectId(),r.connectorId(),r.runId(),r.sourceVersion(),r.revision(),r.providerProjectId(),r.providerProjectName(),r.providerRunId(),r.runStatus(),r.fetchedAt(),r.score(),r.crawl(),r.pageCoverage(),r.pages(),r.issueListCoverage(),r.issueCoverage(),r.issues(),sources);}
    @Test void upgradeAndExactExpectedPreviewReplay(){assertEquals(legacy.config,in(legacy.ws,()->db.queryForObject("SELECT current_config_id FROM s1_project WHERE id=?",UUID.class,legacy.p)));assertEquals(400,assertThrows(CanonryImportRepository.Problem.class,()->createImport(legacy,"latest",key())).status());assertEquals(403,assertThrows(CanonryImportRepository.Problem.class,()->repo.create(legacy.binding,HASH,"viewer","run1",key(),legacy.config,"provider-project","site1","example.com",HASH)).status());
        String k=key();assertEquals("IMPORT_PREVIEW_STALE",assertThrows(CanonryImportRepository.Problem.class,()->repo.create(legacy.binding,HASH,legacy.owner,"run1",k,legacy.config,"provider-project","wrong","example.com",HASH)).code());assertEquals(0,repo.listWithTotal(legacy.ws,legacy.p,legacy.owner).total());var r=createImport(legacy,"run1",k);repo.cancel(legacy.ws,legacy.p,r.id(),legacy.owner);assertEquals(r.id(),repo.replay(legacy.ws,legacy.p,legacy.owner,legacy.binding.connectorId(),"run1",k,legacy.config,"provider-project","site1","example.com",HASH).orElseThrow().id());assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(CanonryImportRepository.Problem.class,()->repo.replay(legacy.ws,legacy.p,legacy.owner,legacy.binding.connectorId(),"run1",k,legacy.config,"provider-project","site1","example.com",CHANGED)).code());assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_canonry_intent",Integer.class)));}
    @Test void exactEightReadsSourceMatchingAndRedactedResult(){F f=create();String k=key();var run=createImport(f,"run1",k);assertEquals(run,createImport(f,"run1",k));CanonryImportRepository.Claim c;try(var pool=Executors.newVirtualThreadPerTaskExecutor()){var a=pool.submit(()->repo.claim(f.binding,HASH));var b=pool.submit(()->repo.claim(f.binding,HASH));try{var x=a.get(5,TimeUnit.SECONDS);var y=b.get(5,TimeUnit.SECONDS);assertNotEquals(x.isPresent(),y.isPresent());c=x.orElseGet(y::orElseThrow);}catch(Exception e){throw new AssertionError(e);}}
        assertFalse(repo.reserveRead(c,f.binding,HASH,get(f,Endpoint.SCORE,"/api/v1/projects/site1/agent-readiness?runId=run1")).allowed());assertFalse(repo.reserveRead(c,f.binding,HASH,get(f,Endpoint.PROJECT,"/api/v1/projects/wrong")).allowed());
        Receipt observed=fetch(f,c,false,false);assertEquals(8,observed.sources().size());var tampered=new ArrayList<>(observed.sources());var first=tampered.getFirst();tampered.set(0,new SourceEvidence(first.endpoint(),first.requestSha256(),CHANGED,first.rawResponseBytes(),first.fetchedAt()));assertFalse(repo.finish(c,f.binding,HASH,changed(observed,tampered)));assertNull(repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result());assertTrue(repo.finish(c,f.binding,HASH,observed));var saved=repo.get(f.ws,f.p,run.id(),"viewer").orElseThrow();assertEquals("COMPLETED",saved.run().status());assertEquals(2,saved.result().receipt().pages().size());assertEquals(2,saved.result().receipt().issues().size());assertEquals(CoverageState.COMPLETE_RETAINED,saved.result().receipt().pageCoverage().state());assertEquals(83.0,saved.result().receipt().score().aggregateScore());assertFalse(saved.result().authorizesMetricPass());assertEquals(8,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_canonry_intent",Integer.class)));
        String stored=in(f.ws,()->db.queryForObject("SELECT receipt::text FROM s3_canonry_result",String.class));for(String privateValue:List.of("PRIVATE","pagecursor","issuecursor","canonry.internal","admin-ref-private","sensitive?"))assertFalse(stored.contains(privateValue));assertEquals(saved.result().normalizedSha256(),in(f.ws,()->db.queryForObject("SELECT encode(sha256(convert_to(jsonb_build_object('bindingSha256',binding_sha256,'receipt',receipt,'authorizesMetricPass',false)::text,'UTF8')),'hex') FROM s3_canonry_result",String.class)));assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s3_canonry_result WHERE workspace_id=?",Integer.class,f.ws)));assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("UPDATE s3_canonry_result SET authorizes_metric_pass=true")));
    }
    @Test void boundedFourteenReadsAndNoCrawlScoreSuppression(){F f=create();var run=createImport(f,"run1",key());var c=claim(f);Receipt observed=fetch(f,c,true,false);assertEquals(14,observed.sources().size());assertEquals(CoverageState.PARTIAL_LIMIT,observed.pageCoverage().state());assertEquals(CoverageState.PARTIAL_LIMIT,observed.issueListCoverage().state());assertFalse(repo.reserveRead(c,f.binding,HASH,get(f,Endpoint.PAGES,"/api/v1/projects/site1/agent-readiness/crawl/pages?runId=run1&limit=100&sort=url&cursor=extra")).allowed());assertTrue(repo.finish(c,f.binding,HASH,observed));assertFalse(repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result().authorizesMetricPass());
        F legacyScore=create();var rr=createImport(legacyScore,"run1",key());var cc=claim(legacyScore);Receipt score=fetch(legacyScore,cc,false,true);assertEquals(4,score.sources().size());assertTrue(score.score().hasData());assertNull(score.score().aggregateScore());assertFalse(score.score().historicalDomainVerified());assertFalse(score.crawl().hasCrawlData());assertTrue(repo.finish(cc,legacyScore.binding,HASH,score));assertNull(repo.get(legacyScore.ws,legacyScore.p,rr.id(),legacyScore.owner).orElseThrow().result().receipt().score().aggregateScore());}
    @Test void cancelStaleAndUnknownResultNoRetry(){F f=create();var run=createImport(f,"run1",key());var c=claim(f);Get project=get(f,Endpoint.PROJECT,"/api/v1/projects/site1");var read=repo.reserveRead(c,f.binding,HASH,project);assertTrue(read.allowed());assertTrue(repo.completeRead(c,read.intentId(),f.binding,HASH,"UNKNOWN",null,0,null));assertFalse(repo.reserveRead(c,f.binding,HASH,get(f,Endpoint.SCORE,"/api/v1/projects/site1/agent-readiness?runId=run1")).allowed());assertFalse(repo.reserveRead(c,f.binding,HASH,project).allowed());assertTrue(repo.fail(c,"SOURCE_UNAVAILABLE"));assertNull(repo.get(f.ws,f.p,run.id(),f.owner).orElseThrow().result());
        var r2=createImport(f,"run2",key());var c2=claim(f);var rInt=repo.reserveRead(c2,f.binding,HASH,project);assertTrue(rInt.allowed());repo.cancel(f.ws,f.p,r2.id(),f.owner);assertFalse(repo.completeRead(c2,rInt.intentId(),f.binding,HASH,"COMPLETE",HASH,1,Instant.now()));assertNull(repo.get(f.ws,f.p,r2.id(),f.owner).orElseThrow().result());
        var r3=createImport(f,"run3",key());assertTrue(repo.claim(f.binding,CHANGED).isEmpty());assertEquals("BINDING_STALE",repo.get(f.ws,f.p,r3.id(),f.owner).orElseThrow().run().reason());}
}
