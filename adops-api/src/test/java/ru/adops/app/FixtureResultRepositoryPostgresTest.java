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

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.FixtureResultRepository.Outcome;

class FixtureResultRepositoryPostgresTest {
    private static final String HASH="a".repeat(64), HASH2="b".repeat(64);
    private static final String CATALOG="fixture-result-catalog-v1", RULE1="M-01",RULE2="M-02";
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static EvidenceRepository evidence;
    private static FixtureResultRepository repo;
    private static PlanOnlyQueue queue;
    private static PlanOnlyService service;
    private static F legacy;
    private static UUID legacyEvidence;

    @BeforeAll static void start() {
        String url=System.getProperty("adops.fixture.result.pg.url"),adminUser,adminPassword;
        if(url==null) {
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        } else {
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_fixture_result_test"))
                throw new IllegalArgumentException("Only a dedicated loopback disposable fixture DB is permitted");
            adminUser=System.getProperty("adops.fixture.result.pg.user","postgres");
            adminPassword=System.getProperty("adops.fixture.result.pg.password","");
        }
        PGSimpleDataSource adminSource=source(url,adminUser,adminPassword);
        JdbcTemplate admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("4").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",CATALOG,HASH);
        for(int i=1;i<=2;i++) {
            String rule=i==1?RULE1:RULE2;
            admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",
                    CATALOG,rule,i,"{\"id\":\""+rule+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        }
        admin.execute("CREATE ROLE result_fixture_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO result_fixture_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO result_fixture_runtime");
        PGSimpleDataSource runtime=source(url,"result_fixture_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);evidence=new EvidenceRepository(db,manager);repo=new FixtureResultRepository(db,manager,new ObjectMapper());
        queue=new PlanOnlyQueue(db);service=new PlanOnlyService(db,new ObjectMapper());
        seedLegacyV004();
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON s1_fixture_result,s1_fixture_result_evidence TO result_fixture_runtime");
        admin.execute("GRANT TRUNCATE ON s1_fixture_result,s1_fixture_result_evidence TO result_fixture_runtime");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass) {
        var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(user);ds.setPassword(pass);return ds;
    }
    private record F(UUID workspace,UUID project,UUID run,UUID job,String principal) {}
    // Real upgrade path: V004 persisted a completed PLAN_ONLY run with immutable fixture metadata.
    // Seed using the historical columns only, so the test fails if V005 rewrites or loses prior rows.
    private static void seedLegacyV004() {
        String principal="legacy-"+UUID.randomUUID();
        UUID ws=PlanOnlyService.workspaceFor(principal),p=UUID.randomUUID(),cfg=UUID.randomUUID(),plan=UUID.randomUUID(),
                run=UUID.randomUUID(),job=UUID.randomUUID();
        in(ws,()->{
            db.update("INSERT INTO s1_workspace(workspace_id,name) VALUES(?,'Legacy')",ws);
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'OWNER')",ws,principal);
            db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Legacy')",ws,p);
            db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,cfg);
            db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);
            db.update("""
                INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids)
                VALUES(?,?,?,?,?,?,now()+interval '10 minutes','["M-01"]')
                """,ws,p,plan,cfg,CATALOG,HASH);
            db.update("""
                INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected)
                VALUES(?,?,?,?,?,?,?,?,'QUEUED',1)
                """,ws,p,run,plan,cfg,CATALOG,UUID.randomUUID().toString(),HASH);
            db.update("""
                INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status)
                VALUES(?,?,?,?,?,?,1,'QUEUED')
                """,ws,p,run,job,CATALOG,RULE1);
            db.update("UPDATE s1_run SET status='RUNNING' WHERE id=?",run);
            db.update("UPDATE s1_job SET status='RUNNING',attempt=1,lease_until=clock_timestamp()+interval '30 seconds' WHERE id=?",job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,1,'CLAIMED')",ws,job);
            return null;
        });
        legacy=new F(ws,p,run,job,principal);
        Instant now=Instant.now().minusSeconds(1);legacyEvidence=UUID.randomUUID();
        evidence.append(new PlanOnlyQueue.Claim(ws,run,job,1),new EvidenceRepository.Draft(UUID.randomUUID(),legacyEvidence,
                EvidenceRepository.Source.FIXTURE_HTTP,now.minusSeconds(1),now,HASH,HASH2,HASH,"fixture-v1",HASH2,
                EvidenceRepository.ArtifactType.JSON,24));
        in(ws,()->{
            db.update("UPDATE s1_job SET status='SKIPPED',verdict='NO_DATA',reason='AUDIT_EXECUTION_NOT_IMPLEMENTED',lease_until=NULL WHERE id=?",job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,1,'SKIPPED')",ws,job);
            db.update("UPDATE s1_run SET status='COMPLETED_PARTIAL' WHERE id=?",run);
            return null;
        });
    }

    @Test void upgradesExistingV004PlanOnlyHistory() {
        assertEquals("COMPLETED_PARTIAL",status(legacy));
        assertEquals("PLAN_ONLY",in(legacy.workspace,()->db.queryForObject("SELECT execution_mode FROM s1_run WHERE id=?",String.class,legacy.run)));
        assertNull(in(legacy.workspace,()->db.queryForObject("SELECT fixture_id FROM s1_run WHERE id=?",String.class,legacy.run)));
        assertEquals(1,in(legacy.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_evidence WHERE evidence_id=?",Integer.class,legacyEvidence)));
        assertEquals(0,count(legacy));
    }

    private F create(boolean fixture,int jobs) {
        String principal="fixture-result-"+UUID.randomUUID();
        UUID ws=PlanOnlyService.workspaceFor(principal),p=UUID.randomUUID(),cfg=UUID.randomUUID(),plan=UUID.randomUUID(),
                run=UUID.randomUUID(),job=UUID.randomUUID();
        String mode=fixture?"FIXTURE_ONLY":"PLAN_ONLY",id=fixture?"test-fixture":null,rev=fixture?"v1":null,
                sha=fixture?HASH2:null,label=fixture?"Synthetic fixture":null;
        in(ws,()->{
            service.seed(principal,"OWNER");
            db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture')",ws,p);
            db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,cfg);
            db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);
            db.update("""
                INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
                VALUES(?,?,?,?,?,?,now()+interval '10 minutes',?::jsonb,?,?,?,?,?)
                """,ws,p,plan,cfg,CATALOG,HASH,jobs==1?"[\"M-01\"]":"[\"M-01\",\"M-02\"]",mode,id,rev,sha,label);
            db.update("""
                INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
                VALUES(?,?,?,?,?,?,?,?,'QUEUED',?,?,?,?,?,?)
                """,ws,p,run,plan,cfg,CATALOG,UUID.randomUUID().toString(),HASH,jobs,mode,id,rev,sha,label);
            for(int i=1;i<=jobs;i++)db.update("""
                INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status)
                VALUES(?,?,?,?,?,?,?,'QUEUED')
                """,ws,p,run,i==1?job:UUID.randomUUID(),CATALOG,i==1?RULE1:RULE2,i);
            return null;
        });
        return new F(ws,p,run,job,principal);
    }
    private static <T> T in(UUID ws,Supplier<T> work) {
        return tx.execute(status->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return work.get();});
    }
    private PlanOnlyQueue.Claim claim(F f){return in(f.workspace,()->queue.claim(f.workspace).orElseThrow());}
    private UUID proof(PlanOnlyQueue.Claim c) {
        Instant now=Instant.now().minusSeconds(1); UUID id=UUID.randomUUID();
        evidence.append(c,new EvidenceRepository.Draft(UUID.randomUUID(),id,EvidenceRepository.Source.FIXTURE_HTTP,now.minusSeconds(1),now,
                HASH,HASH2,HASH,"fixture-v1",HASH2,EvidenceRepository.ArtifactType.JSON,24));
        return id;
    }
    private Outcome done(String verdict,boolean complete,List<UUID> proof) {
        return new Outcome("COMPLETED",verdict,complete,List.of("FIXTURE_"+verdict),complete?List.of():List.of("GSC"),proof);
    }
    private Outcome skipped(){return new Outcome("SKIPPED","NO_DATA",false,List.of("FIXTURE_RULE_UNSUPPORTED"),List.of(),List.of());}
    private String status(F f){return in(f.workspace,()->db.queryForObject("SELECT status FROM s1_run WHERE id=?",String.class,f.run));}
    private int count(F f){return in(f.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_fixture_result WHERE run_id=?",Integer.class,f.run));}
    private void cancel(F f){in(f.workspace,()->service.cancel(f.workspace,f.principal,f.run));}

    @Test void planOnlyOriginalSemanticsAndFixtureIdentity() {
        F f=create(false,1);var c=claim(f);
        var context=repo.describe(c);assertEquals("PLAN_ONLY",context.executionMode());assertNull(context.fixtureId());
        assertThrows(IllegalArgumentException.class,()->repo.finish(c,skipped()));
        assertTrue(in(f.workspace,()->queue.skipUnsupported(c)));assertEquals("COMPLETED_PARTIAL",status(f));assertEquals(0,count(f));
        F x=create(true,1);var cx=claim(x);var fixture=repo.describe(cx);
        assertEquals("FIXTURE_ONLY",fixture.executionMode());assertEquals("test-fixture",fixture.fixtureId());
        assertEquals("v1",fixture.fixtureRevision());assertEquals(HASH2,fixture.fixtureSha256());assertEquals(HASH,fixture.planHash());
        assertThrows(DataAccessException.class,()->in(x.workspace,()->db.update("UPDATE s1_run SET fixture_revision='v2' WHERE id=?",x.run)));
        assertThrows(DataAccessException.class,()->in(x.workspace,()->db.update("""
           UPDATE s1_job SET status='COMPLETED',verdict='PASS',reason='FIXTURE_PASS',lease_until=NULL WHERE id=?
           """,x.job)));
        assertEquals(0,count(x));
        assertTrue(repo.finish(cx,skipped()));assertEquals("COMPLETED_PARTIAL",status(x));
    }

    @Test void completeOnlyWhenAllWinningResultsInformativeAndComplete() {
        F f=create(true,2);var first=claim(f);
        UUID id1=proof(first);var firstOutcome=done("PASS",true,List.of(id1));
        assertTrue(repo.finish(first,firstOutcome));assertEquals("RUNNING",status(f));assertEquals(1,count(f));
        assertFalse(repo.finish(first,firstOutcome));assertEquals(1,count(f));
        var second=claim(f);UUID id2=proof(second);
        assertTrue(repo.finish(second,done("FAIL",true,List.of(id2))));assertEquals("COMPLETED",status(f));assertEquals(2,count(f));
        assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s1_fixture_result",Integer.class));
        F other=create(true,1);
        assertEquals(0,in(other.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_fixture_result_evidence WHERE evidence_id=?",Integer.class,id1)));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("UPDATE s1_fixture_result SET complete=false")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s1_fixture_result_evidence")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->{db.execute("TRUNCATE s1_fixture_result_evidence");return null;}));
        F partial=create(true,1);var c=claim(partial);
        assertTrue(repo.finish(c,done("FAIL",false,List.of(proof(c)))));assertEquals("COMPLETED_PARTIAL",status(partial));
        F error=create(true,1);var ce=claim(error);
        assertTrue(repo.finish(ce,new Outcome("ERROR","NO_DATA",false,List.of("FIXTURE_EVALUATION_ERROR"),List.of(),List.of())));
        assertEquals("COMPLETED_PARTIAL",status(error));
    }

    @Test void rejectsOldAttemptProofAndRollsBackOnWrongLink() throws Exception {
        F f=create(true,1);
        in(f.workspace,()->{
            db.update("UPDATE s1_run SET status='RUNNING' WHERE id=?",f.run);
            db.update("UPDATE s1_job SET status='RUNNING',attempt=1,lease_until=clock_timestamp()+interval '1 second' WHERE id=?",f.job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,1,'CLAIMED')",f.workspace,f.job);
            return null;
        });
        var old=new PlanOnlyQueue.Claim(f.workspace,f.run,f.job,1);UUID oldId=proof(old);
        Thread.sleep(1200);var current=claim(f);assertEquals(2,current.attempt());
        assertFalse(repo.finish(old,done("PASS",true,List.of(oldId))));
        assertThrows(DataAccessException.class,()->repo.finish(current,done("PASS",true,List.of(oldId))));
        assertEquals(0,count(f));assertEquals("RUNNING",status(f));
        UUID valid=proof(current);assertTrue(repo.finish(current,done("PASS",true,List.of(valid))));assertEquals("COMPLETED",status(f));
        assertEquals(0,in(f.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_fixture_result_evidence WHERE evidence_id=?",Integer.class,oldId)));
        assertEquals(1,in(f.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_fixture_result_evidence WHERE evidence_id=?",Integer.class,valid)));
    }

    @Test void directInsertRequiresAtomicTerminalJobAndParent() {
        F f=create(true,1);var c=claim(f);
        assertThrows(org.springframework.transaction.TransactionSystemException.class,()->in(f.workspace,()->db.update("""
            INSERT INTO s1_fixture_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason_codes,missing_sources)
              VALUES(?,?,?,?,?,'SKIPPED','NO_DATA',false,'["FIXTURE_RULE_UNSUPPORTED"]','[]')
            """,f.workspace,f.project,f.run,f.job,c.attempt())));
        assertEquals(0,count(f));
        assertThrows(org.springframework.transaction.TransactionSystemException.class,()->in(f.workspace,()->{
            db.update("""
               INSERT INTO s1_fixture_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason_codes,missing_sources)
                 VALUES(?,?,?,?,?,'SKIPPED','NO_DATA',false,'["FIXTURE_RULE_UNSUPPORTED"]','[]')
               """,f.workspace,f.project,f.run,f.job,c.attempt());
            db.update("UPDATE s1_job SET status='SKIPPED',verdict='NO_DATA',reason='FIXTURE_RULE_UNSUPPORTED',lease_until=NULL WHERE id=?",f.job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,?,'SKIPPED')",f.workspace,f.job,c.attempt());
            return null; // deliberately omitted parent finalization
        }));
        assertEquals(0,count(f));assertEquals("RUNNING",status(f));
        assertTrue(repo.finish(c,skipped()));
    }

    @Test void cancellationRaceKeepsOnlyWinningResult() throws Exception {
        F f=create(true,1);var c=claim(f);UUID id=proof(c);Outcome o=done("PASS",true,List.of(id));
        CountDownLatch start=new CountDownLatch(1);
        boolean won;
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{start.await();return repo.finish(c,o);});
            var b=pool.submit(()->{start.await();cancel(f);return true;});
            start.countDown();won=a.get(10,TimeUnit.SECONDS);assertTrue(b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(won?1:0,count(f));assertEquals(won?"COMPLETED":"CANCELLED",status(f));
        assertFalse(repo.finish(c,o));
    }
}
