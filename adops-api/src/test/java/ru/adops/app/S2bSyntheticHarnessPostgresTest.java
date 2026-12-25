package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.PlanOnlyModels.*;
import ru.adops.domain.scope.SimulationAdmissionPolicy.Request;
import ru.adops.domain.scope.SimulationAdmissionPolicy.Phase;

/** Internal integration fixture; no real DNS lookup, sockets, public dispatch, credentials or provider costs. */
class S2bSyntheticHarnessPostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static DataSourceTransactionManager manager;
    private static TransactionTemplate tx;
    private static ObjectMapper json;
    private static PlanOnlyQueue queue;
    private static PlanOnlyService service;
    private static DomainScopeRepository scopes;
    private static SyntheticFixtureCaseHarness cases;
    private static FixtureResultRepository results;
    private static EvidenceRepository evidence;
    private static FixtureRegistry registry;
    private static FixtureBlobRepository blobs;
    private static SimulatedAdmissionRepository admission;
    private static final String OWNER="s2b-fixture-owner";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final String RULE="M-01";
    private static final String URL="https://example.com/p";
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2b.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2b_synthetic_test"))
                throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.s2b.pg.user","postgres");adminPassword=System.getProperty("adops.s2b.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        String catalog=ru.adops.domain.CatalogSnapshot.BASELINE;admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalog,"a".repeat(64));
        admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,1,'AUTO','UNIMPLEMENTED',?::jsonb)",
            catalog,RULE,"{\"id\":\"M-01\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE s2b_harness_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2b_harness_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2b_harness_runtime");
        var runtime=source(url,"s2b_harness_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);json=new ObjectMapper();
        registry=new FixtureRegistry(json,true,Set.of(WS));
        queue=new PlanOnlyQueue(db);service=new PlanOnlyService(db,json,registry);scopes=new DomainScopeRepository(db,json);
        results=new FixtureResultRepository(db,manager,json);evidence=new EvidenceRepository(db,manager);cases=new SyntheticFixtureCaseHarness(registry,results,evidence);
        blobs=new FixtureBlobRepository(db,manager);admission=new SimulatedAdmissionRepository(db,manager);
        call(()->{service.seed(OWNER,"OWNER");return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T> supplier){return tx.execute(s->supplier.get());}
    private static <T>T scoped(Supplier<T> supplier){return call(()->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return supplier.get();});}
    private record Setup(UUID project,UUID run,PlanOnlyQueue.Claim claim,DomainScopeRepository.Claim domain,DomainScopeRepository.Scope scope){}
    private static Setup setup(boolean fixture,boolean proof){
        var p=call(()->service.createProject(WS,OWNER,new CreateProject("Simulated scope only",new Config(URL,"US","en","DESKTOP","UTC",100,4))));
        var domain=scoped(()->scopes.createClaim(WS,p.id(),OWNER,"example.com"));
        if(proof)scoped(()->scopes.recordFixtureProof(WS,p.id(),domain.id(),"b".repeat(64)));
        var scope=scoped(()->scopes.createScope(WS,p.id(),OWNER,List.of(new DomainScopeRepository.Target(URL,domain.id(),null))));
        var plan=call(()->service.plan(WS,OWNER,p.id(),new CreatePlan(p.configVersionId(),List.of(RULE),fixture?"FIXTURE_ONLY":null,fixture?"synthetic-mixed":null)));
        var run=call(()->service.launch(WS,OWNER,p.id(),"s2b-fixture-key-"+UUID.randomUUID(),new Launch(plan.planId(),plan.planHash())));
        var claim=call(()->queue.claim(WS)).orElseThrow();assertEquals(run.runId(),claim.runId());
        return new Setup(p.id(),run.runId(),claim,domain,scope);
    }
    private static void cancel(Setup x){call(()->service.cancel(WS,OWNER,x.run()));}
    private static void revoke(Setup x){scoped(()->scopes.revoke(WS,x.project(),x.domain().id(),OWNER));}
    private static Request dns(String key,UUID walk,int hop,String url){return new Request(key,Phase.SIMULATED_DNS,url,walk,hop,null,0,0);}
    private static Request dial(String key,UUID walk,int hop,String url,UUID dns,long bytes){return new Request(key,Phase.SIMULATED_DIAL,url,walk,hop,dns,bytes,1024);}
    private static String key(){return UUID.randomUUID().toString();}
    @Test void pinnedCanonicalArtifactStoreReplayReadAndResultBinding(){
        var x=setup(true,true);var bound=cases.bind(x.claim());var eid=bound.metadata().draft().evidenceId();
        byte[] bytes=bound.canonicalCase();
        assertEquals("0a321b9b3a546f0511595d8b01e5752f5dfb4fc1baaf9ee9f790673d6f291372",FixtureRegistry.sha(bytes));
        var stored=blobs.store(x.claim(),eid,bytes);assertEquals(FixtureRegistry.sha(bytes),stored.sha256());
        assertEquals(bytes.length,stored.byteCount());assertEquals("FIXTURE_ONLY",stored.source());
        assertEquals(stored,blobs.store(x.claim(),eid,cases.bind(x.claim()).canonicalCase()));
        assertArrayEquals(bytes,blobs.readVerified(x.claim(),eid));
        assertEquals(1,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_fixture_blob WHERE workspace_id=? AND project_id=?",Integer.class,WS,x.project())));
        assertEquals(1,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_fixture_blob_ref WHERE workspace_id=? AND project_id=?",Integer.class,WS,x.project())));
        byte[] altered=bytes.clone();altered[0]^=1;
        assertThrows(RuntimeException.class,()->blobs.store(x.claim(),eid,altered));
        var foreign=setup(true,true);assertThrows(RuntimeException.class,()->blobs.readVerified(foreign.claim(),eid));cancel(foreign);
        assertTrue(cases.finish(bound));assertThrows(RuntimeException.class,()->blobs.readVerified(x.claim(),eid));
        assertEquals(1,call(()->service.evidence(WS,OWNER,x.project(),x.run())).total());
    }
    @Test void simulatedIntentsExactReplayScopeWalkPairingAndQuotas(){
        var x=setup(true,true);var session=admission.open(x.claim(),x.scope().id());UUID sid=session.id();UUID walk=UUID.randomUUID();
        var outside=admission.admit(x.claim(),sid,dns(key(),walk,0,"https://example.com/other"));assertFalse(outside.allowed());assertEquals("OUT_OF_SCOPE",outside.reason());
        var firstRequest=dns(key(),walk,0,URL);var first=admission.admit(x.claim(),sid,firstRequest);assertTrue(first.allowed());assertNotNull(first.intentId());
        var replay=admission.admit(x.claim(),sid,firstRequest);assertTrue(replay.allowed());assertEquals(first.intentId(),replay.intentId());
        assertEquals(1,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=?",Integer.class,WS,sid)));
        var changed=admission.admit(x.claim(),sid,dns(firstRequest.intentKey(),UUID.randomUUID(),0,URL));assertFalse(changed.allowed());assertEquals("IDEMPOTENCY_CONFLICT",changed.reason());
        assertFalse(admission.admit(x.claim(),sid,dial(key(),UUID.randomUUID(),0,URL,first.intentId(),100)).allowed());
        var d1=admission.admit(x.claim(),sid,dial(key(),walk,0,URL,first.intentId(),800_000));assertTrue(d1.allowed());
        assertFalse(admission.admit(x.claim(),sid,dial(key(),walk,0,URL,first.intentId(),1)).allowed());
        UUID nextWalk=UUID.randomUUID();var d2dns=admission.admit(x.claim(),sid,dns(key(),nextWalk,0,URL));assertTrue(d2dns.allowed());
        var busy=admission.admit(x.claim(),sid,dial(key(),nextWalk,0,URL,d2dns.intentId(),1));assertFalse(busy.allowed());assertEquals("CONCURRENCY_LIMIT",busy.reason());
        assertTrue(admission.complete(x.claim(),sid,d1.intentId(),"SIMULATED_ABORTED"));
        var over=admission.admit(x.claim(),sid,dial(key(),nextWalk,0,URL,d2dns.intentId(),300_000));assertFalse(over.allowed());assertEquals("QUOTA_EXCEEDED",over.reason());
        var d2=admission.admit(x.claim(),sid,dial(key(),nextWalk,0,URL,d2dns.intentId(),248_576));assertTrue(d2.allowed());
        assertTrue(admission.complete(x.claim(),sid,d2.intentId(),"SIMULATED_COMPLETE"));
        for(int i=0;i<8;i++)assertTrue(admission.admit(x.claim(),sid,dns(key(),UUID.randomUUID(),0,URL)).allowed());
        var quota=admission.admit(x.claim(),sid,dns(key(),UUID.randomUUID(),0,URL));assertFalse(quota.allowed());assertEquals("QUOTA_EXCEEDED",quota.reason());
        assertEquals(10,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND phase='SIMULATED_DNS'",Integer.class,WS,sid)));
        assertEquals(2,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND phase='SIMULATED_DIAL'",Integer.class,WS,sid)));
        assertEquals(1_048_576L,scoped(()->db.queryForObject("SELECT sum(reserved_body_bytes) FROM s2_sim_intent WHERE workspace_id=? AND session_id=?",Long.class,WS,sid)));
        assertEquals(2,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_sim_completion WHERE workspace_id=? AND session_id=?",Integer.class,WS,sid)));
        cancel(x);assertFalse(admission.admit(x.claim(),sid,firstRequest).allowed());
    }
    @Test void simulationScopeVersionAndWalkProgressionStayFrozen(){
        var x=setup(true,true);var session=admission.open(x.claim(),x.scope().id());UUID sid=session.id();
        assertEquals(session,admission.open(x.claim(),x.scope().id()));
        UUID walk=UUID.randomUUID();
        assertFalse(admission.admit(x.claim(),sid,dns(key(),walk,1,URL)).allowed());
        var rootDns=admission.admit(x.claim(),sid,dns(key(),walk,0,URL));assertTrue(rootDns.allowed());
        var rootDial=admission.admit(x.claim(),sid,dial(key(),walk,0,URL,rootDns.intentId(),10));assertTrue(rootDial.allowed());
        assertTrue(admission.complete(x.claim(),sid,rootDial.intentId(),"SIMULATED_COMPLETE"));
        var hopRequest=dns(key(),walk,1,URL);var next=admission.admit(x.claim(),sid,hopRequest);assertTrue(next.allowed());
        var staleClaim=new PlanOnlyQueue.Claim(WS,x.run(),x.claim().jobId(),x.claim().attempt()+1);
        assertFalse(admission.admit(staleClaim,sid,hopRequest).allowed());
        var newer=scoped(()->scopes.createScope(WS,x.project(),OWNER,List.of(new DomainScopeRepository.Target(URL,x.domain().id(),null))));
        assertNotEquals(x.scope().id(),newer.id());
        var stale=admission.admit(x.claim(),sid,hopRequest);assertFalse(stale.allowed());assertEquals("SESSION_STALE",stale.reason());
        assertThrows(RuntimeException.class,()->admission.open(x.claim(),newer.id()));
        assertEquals(2,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_sim_intent WHERE workspace_id=? AND session_id=? AND phase='SIMULATED_DNS'",Integer.class,WS,sid)));
        cancel(x);
    }
    @Test void cancellationRevocationAndUnverifiedScopesFailClosed(){
        var unverified=setup(true,false);assertThrows(RuntimeException.class,()->admission.open(unverified.claim(),unverified.scope().id()));cancel(unverified);
        var planOnly=setup(false,true);assertThrows(RuntimeException.class,()->admission.open(planOnly.claim(),planOnly.scope().id()));cancel(planOnly);
        var revoked=setup(true,true);var session=admission.open(revoked.claim(),revoked.scope().id());
        var prior=dns(key(),UUID.randomUUID(),0,URL);assertTrue(admission.admit(revoked.claim(),session.id(),prior).allowed());
        revoke(revoked);assertFalse(admission.admit(revoked.claim(),session.id(),prior).allowed());
        assertFalse(admission.admit(revoked.claim(),session.id(),dns(key(),UUID.randomUUID(),0,URL)).allowed());cancel(revoked);
        var cancelled=setup(true,true);var session2=admission.open(cancelled.claim(),cancelled.scope().id());
        UUID walk=UUID.randomUUID();var d=admission.admit(cancelled.claim(),session2.id(),dns(key(),walk,0,URL));assertTrue(d.allowed());
        var inflight=admission.admit(cancelled.claim(),session2.id(),dial(key(),walk,0,URL,d.intentId(),10));assertTrue(inflight.allowed());
        cancel(cancelled);assertFalse(admission.complete(cancelled.claim(),session2.id(),inflight.intentId(),"SIMULATED_COMPLETE"));
        assertFalse(admission.admit(cancelled.claim(),session2.id(),dns(key(),UUID.randomUUID(),0,URL)).allowed());
    }
}
