package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.domain.scope.TrustedDnsTxtResolver;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.OwnershipModels.*;
import static ru.adops.app.PlanOnlyModels.*;

/** Actual database + in-memory TXT fixture only. No DNS client, resolver sockets or external calls. */
class OwnershipServicePostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;
    private static DomainScopeRepository scopes;
    private static TxtVerificationRepository receipts;
    private static FutureAuditDraftRepository drafts;
    private static final String OWNER="s2c-service-owner", VIEWER="s2c-service-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final String RULE="M-01";

    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2c.service.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2c_service_test"))
                throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.s2c.service.pg.user","postgres");adminPassword=System.getProperty("adops.s2c.service.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        String catalogue=ru.adops.domain.CatalogSnapshot.BASELINE;
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalogue,"a".repeat(64));
        admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,1,'AUTO','UNIMPLEMENTED',?::jsonb)",
            catalogue,RULE,"{\"id\":\"M-01\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE s2c_service_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2c_service_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2c_service_runtime");
        var runtime=source(url,"s2c_service_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);var json=new ObjectMapper();
        projects=new PlanOnlyService(db,json);scopes=new DomainScopeRepository(db,json);
        receipts=new TxtVerificationRepository(db,manager);drafts=new FutureAuditDraftRepository(db,json,manager);
        call(()->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T>s){return tx.execute(t->s.get());}
    private static <T>T scoped(Supplier<T>s){return call(()->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return s.get();});}
    private static OwnershipService service(boolean realFlag,boolean setupEnabled,TrustedDnsTxtResolver resolver,String... profiles){
        var factory=new StaticListableBeanFactory();
        if(resolver!=null)factory.addBean("inMemoryOnly",resolver);
        return new OwnershipService(new OwnershipAccess(db),new ScopeSetupGate(setupEnabled,Set.of(WS),profiles),new OwnershipVerificationGate(realFlag,profiles),
            receipts,drafts,factory.getBeanProvider(TrustedDnsTxtResolver.class),manager);
    }
    private record Setup(Project project,DomainScopeRepository.Claim claim,DomainScopeRepository.Scope scope){}
    private static Setup setup(){
        var p=call(()->projects.createProject(WS,OWNER,new CreateProject("Offline preparation only",new Config("https://unused.example.com/","US","en","DESKTOP","UTC",100,4))));
        var c=scoped(()->scopes.createClaim(WS,p.id(),OWNER,"example.com"));
        var scope=scoped(()->scopes.createScope(WS,p.id(),OWNER,List.of(new DomainScopeRepository.Target("https://example.com/p",c.id(),null))));
        return new Setup(p,c,scope);
    }
    private static String key(){return UUID.randomUUID().toString();}
    private static final class FakeResolver implements TrustedDnsTxtResolver {
        final Source source;
        final String txt;
        final AtomicInteger calls=new AtomicInteger();
        Runnable before=()->{};
        String receiptResolver="fixture-resolver";
        boolean fail=false;
        FakeResolver(Source source,String txt){this.source=source;this.txt=txt;}
        @Override public Source source(){return source;}
        @Override public String resolverId(){return "fixture-resolver";}
        @Override public String resolverRevision(){return "fixture-v1";}
        @Override public TxtReceipt resolve(TxtQuestion q,int timeout,int maxBytes){
            calls.incrementAndGet();assertEquals(10_000,timeout);assertEquals(65_536,maxBytes);
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),"Resolver invoked while holding DB transaction");
            assertEquals(WS,q.workspaceId());assertEquals("_adops-verify.example.com.",q.absoluteQuestion());
            before.run();
            if(fail)throw new Unavailable();
            byte[] raw=txt.getBytes(StandardCharsets.US_ASCII);
            return new TxtReceipt(q.workspaceId(),q.projectId(),q.claimId(),q.attemptId(),q.absoluteQuestion(),source,
                receiptResolver,resolverRevision(),"fixture-trace",Instant.now(),0,true,false,false,
                List.of(new TxtRecord(q.absoluteQuestion(),List.of(raw))),FixtureRegistry.sha(raw),raw.length);
        }
    }
    @Test void publicVerificationDisabledUnwiredAndUntrustedDoNotReserveOrInvoke(){
        var x=setup();var fake=new FakeResolver(Source.FIXTURE_ONLY,x.claim().challengeValue());
        var disabled=service(false,true,fake,"test");
        assertEquals("REAL_PROOF_DISABLED",assertThrows(PlanOnlyProblem.class,()->disabled.verify(WS,x.project().id(),x.claim().id(),OWNER,key())).code);
        assertEquals(0,disabled.attempts(WS,x.project().id(),x.claim().id(),OWNER).total());
        var missing=service(true,true,null,"test");
        assertEquals("REAL_PROOF_RESOLVER_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->missing.verify(WS,x.project().id(),x.claim().id(),OWNER,key())).code);
        var untrusted=service(true,true,fake,"test");
        assertEquals("REAL_PROOF_RESOLVER_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->untrusted.verify(WS,x.project().id(),x.claim().id(),OWNER,key())).code);
        var falselyControlled=new FakeResolver(Source.CONTROLLED_DNS_TXT,x.claim().challengeValue());
        assertEquals("REAL_PROOF_RESOLVER_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->service(true,true,falselyControlled,"test").verify(WS,x.project().id(),x.claim().id(),OWNER,key())).code);
        assertEquals(0,falselyControlled.calls.get());assertEquals(0,fake.calls.get());
        assertEquals("FORBIDDEN",assertThrows(PlanOnlyProblem.class,()->untrusted.verify(WS,x.project().id(),x.claim().id(),VIEWER,key())).code);
        assertEquals(0,untrusted.attempts(WS,x.project().id(),x.claim().id(),VIEWER).total());
    }
    @Test void fixtureReceiptExactReplayRateAndPendingReplayNoSecondResolver(){
        var x=setup();var fake=new FakeResolver(Source.FIXTURE_ONLY,x.claim().challengeValue());
        var svc=service(false,true,fake,"test");String idem=key();
        fake.before=()->{
            var pending=svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,idem);
            assertEquals("PENDING",pending.status());assertNull(pending.observedAt());assertEquals(1,fake.calls.get());
        };
        var first=svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,idem);
        assertEquals("COMPLETED",first.status());assertEquals("MATCHED_FIXTURE",first.decision());assertFalse(first.productionEligible());
        assertNotNull(first.observedAt());assertEquals(FixtureRegistry.sha(x.claim().challengeValue().getBytes(StandardCharsets.US_ASCII)),first.responseSha256());
        assertEquals(first,svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,idem));assertEquals(1,fake.calls.get());
        var limited=assertThrows(TxtVerificationRepository.Problem.class,()->svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,key()));
        assertEquals(429,limited.status());assertEquals(1,fake.calls.get());assertEquals(1,svc.attempts(WS,x.project().id(),x.claim().id(),VIEWER).total());
        assertEquals(0,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_domain_proof WHERE workspace_id=? AND project_id=?",Integer.class,WS,x.project().id())));
        var readiness=call(()->new ScopeService(db,scopes,new ScopeSetupGate(true,Set.of(WS),"test")).readiness(WS,x.project().id(),OWNER));
        assertEquals("UNVERIFIED",readiness.proofMode());assertFalse(readiness.eligible());
    }
    @Test void receiptMismatchTransientAndRevokeDuringResolutionAreNotProof(){
        var x=setup();var fake=new FakeResolver(Source.FIXTURE_ONLY,x.claim().challengeValue());
        fake.receiptResolver="not-descriptor";var svc=service(false,true,fake,"test");
        var invalid=svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,key());
        assertEquals("INVALID_RECEIPT",invalid.decision());assertNull(invalid.observedAt());assertNull(invalid.responseSha256());
        var y=setup();var failed=new FakeResolver(Source.FIXTURE_ONLY,y.claim().challengeValue());failed.fail=true;
        var transientResult=service(false,true,failed,"test").verifyFixtureForTest(WS,y.project().id(),y.claim().id(),OWNER,key());
        assertEquals("TRANSIENT",transientResult.decision());assertNull(transientResult.responseSha256());
        var z=setup();var revoked=new FakeResolver(Source.FIXTURE_ONLY,z.claim().challengeValue());
        revoked.before=()->scoped(()->scopes.revoke(WS,z.project().id(),z.claim().id(),OWNER));
        var result=service(false,true,revoked,"test").verifyFixtureForTest(WS,z.project().id(),z.claim().id(),OWNER,key());
        assertEquals("REVOKED",result.decision());assertNull(result.observedAt());
        assertEquals(0,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_domain_proof WHERE workspace_id=? AND project_id=?",Integer.class,WS,z.project().id())));
        assertEquals("REAL_PROOF_RESOLVER_UNAVAILABLE",assertThrows(PlanOnlyProblem.class,()->service(false,true,fake,"dev").verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,key())).code);
    }
    @Test void lateResolverCannotFinalizeExpiredReservation(){
        var x=setup();var fake=new FakeResolver(Source.FIXTURE_ONLY,x.claim().challengeValue());
        // Deliberately nonconforming test-only adapter exceeds supplied timeout; immutable
        // DB deadline must still fail closed. No actual network or production resolver exists.
        fake.before=()->{try{Thread.sleep(31_000);}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new TrustedDnsTxtResolver.Unavailable();}};
        var svc=service(false,true,fake,"test");String idem=key();
        var result=svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,idem);
        assertEquals("STALE",result.decision());assertFalse(result.productionEligible());assertNull(result.observedAt());assertNull(result.responseSha256());
        assertEquals(result,svc.verifyFixtureForTest(WS,x.project().id(),x.claim().id(),OWNER,idem));assertEquals(1,fake.calls.get());
    }
    @Test void preparationDraftCurrentSnapshotRevocationAndNoLive(){
        var x=setup();var svc=service(false,true,null,"test");
        var req=new CreateDraft(x.scope().id(),x.project().configVersionId(),List.of(RULE));
        var d=svc.createDraft(WS,x.project().id(),OWNER,req);
        assertEquals("PREPARATION_ONLY",d.mode());assertEquals("PREPARED",d.status());assertEquals(x.scope().scopeSha256(),d.scopeSha256());assertEquals(0,d.estimatedMaxCost());assertFalse(d.productionEligible());
        assertEquals(d,svc.drafts(WS,x.project().id(),VIEWER).items().getFirst());
        assertThrows(PlanOnlyProblem.class,()->svc.createDraft(WS,x.project().id(),VIEWER,req));
        assertEquals("SCOPE_SETUP_DISABLED",assertThrows(PlanOnlyProblem.class,()->service(false,false,null,"test").createDraft(WS,x.project().id(),OWNER,req)).code);
        var updated=call(()->projects.changeConfig(WS,OWNER,x.project().id(),new ChangeConfig(x.project().configVersionId(),x.project().config())));
        assertEquals(409,assertThrows(FutureAuditDraftRepository.Problem.class,()->svc.createDraft(WS,x.project().id(),OWNER,req)).status());
        var revoked=svc.revokeDraft(WS,x.project().id(),d.draftId(),OWNER);assertEquals("REVOKED",revoked.status());assertEquals(revoked,svc.revokeDraft(WS,x.project().id(),d.draftId(),OWNER));
        assertEquals(d.draftSha256(),revoked.draftSha256());assertFalse(revoked.productionEligible());assertNotEquals(x.project().configVersionId(),updated.configVersionId());
        assertEquals("INVALID_EXECUTION_MODE",assertThrows(PlanOnlyProblem.class,()->call(()->projects.plan(WS,OWNER,x.project().id(),new CreatePlan(updated.configVersionId(),List.of(RULE),"LIVE",null)))).code);
    }
}
