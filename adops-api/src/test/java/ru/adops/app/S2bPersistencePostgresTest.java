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
import ru.adops.domain.scope.SimulationAdmissionPolicy;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.domain.scope.SimulationAdmissionPolicy.*;

class S2bPersistencePostgresTest {
    private static final String HASH="a".repeat(64), HASH2="b".repeat(64);
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;private static TransactionTemplate tx;
    private static DomainScopeRepository scopes;
    private static EvidenceRepository evidence;
    private static FixtureBlobRepository blobs;
    private static SimulatedAdmissionRepository sim;
    private static PlanOnlyQueue queue;
    private static PlanOnlyService service;
    private static F legacy;
    private static DomainScopeRepository.Scope legacyScope;

    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2b.fixture.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2b_test"))
                throw new IllegalArgumentException("Only a dedicated loopback disposable fixture DB is permitted");
            adminUser=System.getProperty("adops.s2b.fixture.pg.user","postgres");
            adminPassword=System.getProperty("adops.s2b.fixture.pg.password","");
        }
        PGSimpleDataSource adminSource=source(url,adminUser,adminPassword);
        JdbcTemplate admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("6").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('s2b-fixture-v1',?,184)",HASH);
        admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('s2b-fixture-v1','M-01',1,'AUTO','UNIMPLEMENTED','{\"id\":\"M-01\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}')");
        admin.execute("CREATE ROLE s2b_fixture_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2b_fixture_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2b_fixture_runtime");
        PGSimpleDataSource runtime=source(url,"s2b_fixture_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);scopes=new DomainScopeRepository(db,new ObjectMapper());
        evidence=new EvidenceRepository(db,manager);blobs=new FixtureBlobRepository(db,manager);
        sim=new SimulatedAdmissionRepository(db,manager);queue=new PlanOnlyQueue(db);service=new PlanOnlyService(db,new ObjectMapper());
        legacy=create(true);
        legacyScope=scope(legacy,true).scope;
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON s2_fixture_blob,s2_fixture_blob_ref,s2_sim_session,s2_sim_intent,s2_sim_completion TO s2b_fixture_runtime");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){
        var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(user);ds.setPassword(pass);return ds;
    }
    private record F(UUID workspace,UUID project,UUID run,UUID job,String principal) {}
    private record Scoped(DomainScopeRepository.Claim claim,DomainScopeRepository.Scope scope){}
    private static <T>T in(UUID ws,Supplier<T> work){
        return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return work.get();});
    }
    private static F create(boolean fixture) {
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID(),plan=UUID.randomUUID(),run=UUID.randomUUID(),job=UUID.randomUUID();
        String principal="s2b-"+UUID.randomUUID();
        String mode=fixture?"FIXTURE_ONLY":"PLAN_ONLY",id=fixture?"test-fixture":null,rev=fixture?"v1":null,
                sha=fixture?HASH2:null,label=fixture?"Synthetic fixture":null;
        in(ws,()->{
            db.update("INSERT INTO s1_workspace(workspace_id,name) VALUES(?,'Fixture')",ws);
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'OWNER')",ws,principal);
            db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture')",ws,p);
            db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,config);
            db.update("UPDATE s1_project SET current_config_id=? WHERE id=?",config,p);
            db.update("""
               INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
               VALUES(?,?,?,?,'s2b-fixture-v1',?,now()+interval '10 minutes','["M-01"]',?,?,?,?,?)
               """,ws,p,plan,config,HASH,mode,id,rev,sha,label);
            db.update("""
                INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
                VALUES(?,?,?,?,?,'s2b-fixture-v1',?,?,'QUEUED',1,?,?,?,?,?)
                """,ws,p,run,plan,config,UUID.randomUUID().toString(),HASH,mode,id,rev,sha,label);
            db.update("""
                INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status)
                VALUES(?,?,?,?,'s2b-fixture-v1','M-01',1,'QUEUED')
                """,ws,p,run,job);
            return null;
        });
        return new F(ws,p,run,job,principal);
    }
    private static Scoped scope(F f,boolean proof){
        return in(f.workspace,()->{
            var c=scopes.createClaim(f.workspace,f.project,f.principal,"example.com");
            if(proof)scopes.recordFixtureProof(f.workspace,f.project,c.id(),HASH);
            var s=scopes.createScope(f.workspace,f.project,f.principal,List.of(
                    new DomainScopeRepository.Target("https://example.com/",c.id(),null),
                    new DomainScopeRepository.Target("https://example.com/next",c.id(),null)));
            return new Scoped(c,s);
        });
    }
    private PlanOnlyQueue.Claim claim(F f){return in(f.workspace,()->queue.claim(f.workspace).orElseThrow());}
    private void cancel(F f){in(f.workspace,()->service.cancel(f.workspace,f.principal,f.run));}
    private UUID metadata(PlanOnlyQueue.Claim c,byte[] data){
        Instant now=Instant.now().minusSeconds(1);UUID id=UUID.randomUUID();
        evidence.append(c,new EvidenceRepository.Draft(UUID.randomUUID(),id,EvidenceRepository.Source.FIXTURE_HTTP,now.minusSeconds(1),now,
                HASH,HASH2,HASH,"fixture-v1",sha(data),EvidenceRepository.ArtifactType.JSON,data.length));
        return id;
    }
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(Exception e){throw new IllegalStateException(e);}}
    private static Request dns(UUID walk,int hop,String url){return new Request(UUID.randomUUID().toString(),Phase.SIMULATED_DNS,url,walk,hop,null,0,0);}
    private static Request dial(Request d,UUID dnsId,long bytes){return new Request(UUID.randomUUID().toString(),Phase.SIMULATED_DIAL,d.targetUrl(),d.walkId(),d.hopIndex(),dnsId,bytes,1024);}
    private static UUID allowed(SimulatedAdmissionRepository.Decision d){assertTrue(d.allowed(),d.reason());assertEquals("ACCEPTED",d.reason());return d.intentId();}
    private static void denied(String reason,SimulatedAdmissionRepository.Decision d){assertFalse(d.allowed());assertEquals(reason,d.reason());assertNull(d.intentId());}
    private static int count(F f,String table){return in(f.workspace,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}

    @Test void upgradesExistingV006Scope() {
        assertEquals(legacyScope,in(legacy.workspace,()->scopes.getScope(legacy.workspace,legacy.project,legacyScope.id())).orElseThrow());
        assertEquals(0,count(legacy,"s2_sim_session"));assertEquals(0,count(legacy,"s2_fixture_blob"));
    }
    @Test void blobHashReplayScopedRefAndFixtureOnly() {
        F f=create(true),other=create(true),planOnly=create(false);var c=claim(f);byte[] bytes="synthetic fixture bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        UUID id=metadata(c,bytes);
        var stored=blobs.store(c,id,bytes);assertEquals(sha(bytes),stored.sha256());assertEquals(bytes.length,stored.byteCount());
        assertEquals("FIXTURE_ONLY",stored.source());assertEquals(stored,blobs.store(c,id,bytes));assertArrayEquals(bytes,blobs.readVerified(c,id));
        byte[] wrong=bytes.clone();wrong[0]^=1;assertThrows(IllegalArgumentException.class,()->blobs.store(c,id,wrong));
        UUID another=metadata(c,bytes);blobs.store(c,another,bytes);
        assertEquals(1,count(f,"s2_fixture_blob"));assertEquals(2,count(f,"s2_fixture_blob_ref"));
        assertThrows(RuntimeException.class,()->blobs.readVerified(claim(other),id));
        assertEquals(0,count(other,"s2_fixture_blob"));assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s2_fixture_blob",Integer.class));
        var planClaim=claim(planOnly);UUID invalid=metadata(planClaim,bytes);
        assertThrows(RuntimeException.class,()->blobs.store(planClaim,invalid,bytes));assertEquals(0,count(planOnly,"s2_fixture_blob"));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("UPDATE s2_fixture_blob SET byte_count=0")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s2_fixture_blob_ref")));
        cancel(f);assertThrows(RuntimeException.class,()->blobs.readVerified(c,id));assertThrows(RuntimeException.class,()->blobs.store(c,id,bytes));
    }

    @Test void distinctBlobQuotaEnforcedWithoutCrossTenantDedup() {
        F f=create(true);var c=claim(f);
        for(int i=0;i<16;i++){
            byte[] data=new byte[1_048_576];data[0]=(byte)i;
            blobs.store(c,metadata(c,data),data);
        }
        assertEquals(16,count(f,"s2_fixture_blob"));byte[] extra=new byte[1_048_576];extra[0]=16;
        UUID extraId=metadata(c,extra);assertThrows(RuntimeException.class,()->blobs.store(c,extraId,extra));
        byte[] duplicate=new byte[1_048_576];blobs.store(c,metadata(c,duplicate),duplicate);
        assertEquals(16,count(f,"s2_fixture_blob"));assertEquals(17,count(f,"s2_fixture_blob_ref"));
        F other=create(true);var oc=claim(other);blobs.store(oc,metadata(oc,duplicate),duplicate);
        assertEquals(1,count(other,"s2_fixture_blob"));assertEquals(16,count(f,"s2_fixture_blob"));
    }

    @Test void sessionExactReplayScopeWalkAndNoRefund(){
        F f=create(true);var c=claim(f);Scoped setup=scope(f,true);
        var s=sim.open(c,setup.scope.id());assertEquals(s,sim.open(c,setup.scope.id()));assertEquals("FIXTURE_ONLY",s.simulationMode());
        assertEquals(1,count(f,"s2_sim_session"));
        Request d=dns(UUID.randomUUID(),0,"https://example.com/");UUID dId=allowed(sim.admit(c,s.id(),d));
        assertEquals(dId,allowed(sim.admit(c,s.id(),d)));
        Request changed=new Request(d.intentKey(),d.phase(),"https://example.com/next",d.walkId(),d.hopIndex(),null,0,0);
        denied("IDEMPOTENCY_CONFLICT",sim.admit(c,s.id(),changed));
        denied("OUT_OF_SCOPE",sim.admit(c,s.id(),dns(UUID.randomUUID(),0,"https://other.com/")));
        assertFalse(sim.complete(c,s.id(),dId,"SIMULATED_COMPLETE")); // no completion record for DNS
        Request dial=dial(d,dId,1_048_575);UUID dialId=allowed(sim.admit(c,s.id(),dial));
        assertEquals(dialId,allowed(sim.admit(c,s.id(),dial)));
        Request d2=dns(UUID.randomUUID(),0,"https://example.com/next");UUID d2Id=allowed(sim.admit(c,s.id(),d2));
        denied("CONCURRENCY_LIMIT",sim.admit(c,s.id(),dial(d2,d2Id,1)));
        assertTrue(sim.complete(c,s.id(),dialId,"SIMULATED_ABORTED"));assertTrue(sim.complete(c,s.id(),dialId,"SIMULATED_ABORTED"));
        assertFalse(sim.complete(c,s.id(),dialId,"SIMULATED_COMPLETE"));
        denied("DNS_INTENT_REQUIRED",sim.admit(c,s.id(),dns(d.walkId(),1,"https://example.com/next")));
        denied("QUOTA_EXCEEDED",sim.admit(c,s.id(),dial(d2,d2Id,2)));
        UUID second=allowed(sim.admit(c,s.id(),dial(d2,d2Id,1)));
        assertTrue(sim.complete(c,s.id(),second,"SIMULATED_COMPLETE"));
        Request hop1=dns(d2.walkId(),1,"https://example.com/");UUID hopId=allowed(sim.admit(c,s.id(),hop1));
        UUID hopDialId=allowed(sim.admit(c,s.id(),dial(hop1,hopId,0)));assertTrue(sim.complete(c,s.id(),hopDialId,"SIMULATED_COMPLETE"));
        assertEquals(6,count(f,"s2_sim_intent"));assertEquals(3,count(f,"s2_sim_completion"));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("UPDATE s2_sim_intent SET reserved_body_bytes=0")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s2_sim_completion")));
        cancel(f);denied("FENCE_REJECTED",sim.admit(c,s.id(),d));assertFalse(sim.complete(c,s.id(),hopDialId,"SIMULATED_COMPLETE"));
    }

    @Test void proofAndScopeRecheckedOnEveryAction() {
        F pending=create(true);var pc=claim(pending);Scoped noProof=scope(pending,false);
        assertThrows(IllegalStateException.class,()->sim.open(pc,noProof.scope.id()));
        F f=create(true);var c=claim(f);Scoped setup=scope(f,true);var s=sim.open(c,setup.scope.id());
        Request d=dns(UUID.randomUUID(),0,"https://example.com/");UUID dnsId=allowed(sim.admit(c,s.id(),d));
        UUID dialId=allowed(sim.admit(c,s.id(),dial(d,dnsId,3)));
        in(f.workspace,()->scopes.revoke(f.workspace,f.project,setup.claim.id(),f.principal));
        denied("PROOF_STALE",sim.admit(c,s.id(),d));assertFalse(sim.complete(c,s.id(),dialId,"SIMULATED_ABORTED"));
        assertThrows(IllegalStateException.class,()->sim.open(c,setup.scope.id()));

        F g=create(true);var gc=claim(g);Scoped old=scope(g,true);var session=sim.open(gc,old.scope.id());Scoped latest=scope(g,true);
        denied("SESSION_STALE",sim.admit(gc,session.id(),dns(UUID.randomUUID(),0,"https://example.com/")));
        assertThrows(IllegalStateException.class,()->sim.open(gc,latest.scope.id())); // one/run, no renewal
        assertEquals(1,count(g,"s2_sim_session"));
    }

    @Test void quotasSerializeAndAttemptsCannotResetOpenDial() throws Exception {
        F f=create(true);Scoped setup=scope(f,true);
        // Legal short fixture claim, then reclaim through original queue.
        in(f.workspace,()->{
            db.update("UPDATE s1_run SET status='RUNNING' WHERE id=?",f.run);
            db.update("UPDATE s1_job SET status='RUNNING',attempt=1,lease_until=clock_timestamp()+interval '2 seconds' WHERE id=?",f.job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,1,'CLAIMED')",f.workspace,f.job);
            return null;
        });
        var c=new PlanOnlyQueue.Claim(f.workspace,f.run,f.job,1);
        var s=sim.open(c,setup.scope.id());Request d=dns(UUID.randomUUID(),0,"https://example.com/");UUID id=allowed(sim.admit(c,s.id(),d));
        UUID dialId=allowed(sim.admit(c,s.id(),dial(d,id,3)));
        Thread.sleep(2200);
        var current=claim(f);assertEquals(2,current.attempt());
        assertEquals(s,sim.open(current,setup.scope.id()));denied("FENCE_REJECTED",sim.admit(c,s.id(),d));
        assertFalse(sim.complete(c,s.id(),dialId,"SIMULATED_ABORTED"));assertFalse(sim.complete(current,s.id(),dialId,"SIMULATED_ABORTED"));
        Request next=dns(UUID.randomUUID(),0,"https://example.com/");UUID n=allowed(sim.admit(current,s.id(),next));
        denied("CONCURRENCY_LIMIT",sim.admit(current,s.id(),dial(next,n,0)));
        for(int i=0;i<7;i++)allowed(sim.admit(current,s.id(),dns(UUID.randomUUID(),0,"https://example.com/")));
        CountDownLatch start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->{start.await();return sim.admit(current,s.id(),dns(UUID.randomUUID(),0,"https://example.com/"));});
            var b=pool.submit(()->{start.await();return sim.admit(current,s.id(),dns(UUID.randomUUID(),0,"https://example.com/"));});
            start.countDown();var one=a.get(10,TimeUnit.SECONDS);var two=b.get(10,TimeUnit.SECONDS);
            assertEquals(1,(one.allowed()?1:0)+(two.allowed()?1:0));denied("QUOTA_EXCEEDED",one.allowed()?two:one);
        }
        assertEquals(11,count(f,"s2_sim_intent"));assertEquals(1,count(f,"s2_sim_session"));
    }
}
