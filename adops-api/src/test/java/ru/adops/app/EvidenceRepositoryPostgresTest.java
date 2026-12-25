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
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.EvidenceRepository.*;

class EvidenceRepositoryPostgresTest {
    private static final String HASH="a".repeat(64), HASH2="b".repeat(64);
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static EvidenceRepository repo;
    private static PlanOnlyQueue queue;
    private static PlanOnlyService service;
    private static final String CATALOG="evidence-fixture-v1", RULE="M-01";

    @BeforeAll static void start() {
        // CI uses Testcontainers. Optional explicit loopback postgres fixture is for
        // restricted developer sandboxes with no Docker; never accept an arbitrary DB.
        String url=System.getProperty("adops.fixture.pg.url");
        String adminUser, adminPassword;
        if(url==null) {
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
            pg.start();url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        } else {
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_evidence_test"))
                throw new IllegalArgumentException("Only a dedicated loopback disposable fixture DB is permitted");
            adminUser=System.getProperty("adops.fixture.pg.user","postgres");
            adminPassword=System.getProperty("adops.fixture.pg.password","");
        }
        PGSimpleDataSource adminSource=source(url,adminUser,adminPassword);
        JdbcTemplate admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class),
                "Dedicated fixture database must be empty");
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",CATALOG,HASH);
        admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,1,'AUTO','UNIMPLEMENTED',?::jsonb)",
                CATALOG,RULE,"{\"id\":\"M-01\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        // Deliberately separate migrator and runtime. Runtime cannot bypass FORCE RLS.
        admin.execute("CREATE ROLE evidence_fixture_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO evidence_fixture_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO evidence_fixture_runtime");
        admin.execute("GRANT TRUNCATE ON s1_evidence TO evidence_fixture_runtime");
        PGSimpleDataSource runtime=source(url,"evidence_fixture_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);
        var manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);repo=new EvidenceRepository(db,manager);queue=new PlanOnlyQueue(db);
        service=new PlanOnlyService(db,new ObjectMapper());
    }
    @AfterAll static void stop() { if(pg!=null) pg.stop(); }

    private static PGSimpleDataSource source(String url,String user,String pass) {
        var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(user);ds.setPassword(pass);return ds;
    }
    private record Fixture(UUID workspace,UUID project,UUID run,UUID job,String principal) {}
    private Fixture create() {
        String principal="fixture-"+UUID.randomUUID();
        UUID ws=PlanOnlyService.workspaceFor(principal),p=UUID.randomUUID(),cfg=UUID.randomUUID(),
                plan=UUID.randomUUID(),run=UUID.randomUUID(),job=UUID.randomUUID();
        in(ws,()->{
            service.seed(principal,"OWNER");
            db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture')",ws,p);
            db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,cfg);
            db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);
            db.update("""
                INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids)
                VALUES(?,?,?,?,?,?,now()+interval '10 minutes','["M-01"]')""",ws,p,plan,cfg,CATALOG,HASH);
            db.update("""
                INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected)
                VALUES(?,?,?,?,?,?,?,?,'QUEUED',1)""",ws,p,run,plan,cfg,CATALOG,UUID.randomUUID().toString(),HASH);
            db.update("""
                INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status)
                VALUES(?,?,?,?,?,?,1,'QUEUED')""",ws,p,run,job,CATALOG,RULE);
            return null;
        });
        return new Fixture(ws,p,run,job,principal);
    }
    private static <T> T in(UUID ws,Supplier<T> work) {
        return tx.execute(status->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return work.get();});
    }
    private PlanOnlyQueue.Claim claim(Fixture f) {return in(f.workspace,()->queue.claim(f.workspace).orElseThrow());}
    private Draft draft() {Instant now=Instant.now().minusSeconds(1);return new Draft(UUID.randomUUID(),UUID.randomUUID(),
            Source.FIXTURE_HTTP,now.minusSeconds(1),now,HASH,HASH2,HASH,"fixture-v1",HASH2,ArtifactType.JSON,24);}
    private static Draft changed(Draft d) {return new Draft(d.probeId(),d.evidenceId(),d.source(),d.observedAt(),d.fetchedAt(),
            d.scopeSha256(),d.argsSha256(),d.observationSha256(),d.normalizerRevision(),HASH,d.artifactType(),d.artifactBytes());}
    private int count(Fixture f){return in(f.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_evidence WHERE run_id=?",Integer.class,f.run));}
    private void cancel(Fixture f) {in(f.workspace,()->service.cancel(f.workspace,f.principal,f.run));}

    @Test void bindingAndReplayAndRlsAndImmutability() {
        Fixture f=create();Fixture other=create();var c=claim(f);Draft d=draft();
        Stored first=repo.append(c,d);
        assertEquals(f.workspace,first.binding().workspaceId());assertEquals(f.project,first.binding().projectId());
        assertEquals(f.job,first.binding().jobId());assertEquals(f.run,first.binding().runId());
        assertEquals(RULE,first.binding().ruleId());assertEquals(HASH,first.binding().planHash());assertEquals(CATALOG,first.binding().catalogVersion());
        assertEquals(first,repo.append(c,d));assertEquals(1,count(f));
        // V002 requires a RUNNING job to have a lease; V003 blocks arbitrary
        // changes. V004 also explicitly fails closed for a hypothetical NULL.
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update(
                "UPDATE s1_job SET lease_until=NULL WHERE workspace_id=? AND id=?",f.workspace,f.job)));
        assertTrue(in(f.workspace,()->db.queryForObject(
                "SELECT lease_until IS NOT NULL FROM s1_job WHERE workspace_id=? AND id=?",Boolean.class,f.workspace,f.job)));

        assertThrows(ReplayConflict.class,()->repo.append(c,changed(d)));
        assertThrows(FenceRejected.class,()->repo.append(new PlanOnlyQueue.Claim(other.workspace,f.run,f.job,c.attempt()),draft()));
        assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s1_evidence",Integer.class));
        assertEquals(0,count(other));
        assertEquals(0,in(other.workspace,()->db.queryForObject("SELECT count(*)::int FROM s1_evidence WHERE evidence_id=?",Integer.class,d.evidenceId())));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("UPDATE s1_evidence SET artifact_bytes=1")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s1_evidence")));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->{db.execute("TRUNCATE s1_evidence");return null;}));
        // Trigger independently verifies immutable plan hash, not merely repository logic.
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("""
            INSERT INTO s1_evidence(workspace_id,project_id,run_id,job_id,attempt,rule_id,plan_id,config_id,catalog_version,plan_hash,
                probe_id,evidence_id,source,observed_at,fetched_at,scope_sha256,args_sha256,observation_sha256,normalizer_revision,artifact_sha256,artifact_type,artifact_bytes)
              SELECT workspace_id,project_id,run_id,job_id,attempt,rule_id,plan_id,config_id,catalog_version,?,probe_id,?,source,observed_at,
                fetched_at,scope_sha256,args_sha256,observation_sha256,normalizer_revision,artifact_sha256,artifact_type,artifact_bytes
              FROM s1_evidence WHERE evidence_id=?
            """,HASH2,UUID.randomUUID(),d.evidenceId())));
        assertTrue(in(f.workspace,()->queue.skipUnsupported(c)));
        assertThrows(FenceRejected.class,()->repo.append(c,d)); // active-only replay
        assertEquals(1,count(f));
    }

    @Test void expiredAndSupersededAttempt() throws Exception {
        Fixture f=create();
        // Legal first claim with a short fixture lease, no production queue change.
        in(f.workspace,()->{
            db.update("UPDATE s1_run SET status='RUNNING' WHERE workspace_id=? AND id=?",f.workspace,f.run);
            db.update("UPDATE s1_job SET status='RUNNING',attempt=1,lease_until=clock_timestamp()+interval '500 milliseconds' WHERE workspace_id=? AND id=?",f.workspace,f.job);
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) VALUES(?,?,1,'CLAIMED')",f.workspace,f.job);
            return null;
        });
        PlanOnlyQueue.Claim old=new PlanOnlyQueue.Claim(f.workspace,f.run,f.job,1);
        Thread.sleep(800);
        assertThrows(FenceRejected.class,()->repo.append(old,draft()));
        var current=claim(f);assertEquals(2,current.attempt());
        assertThrows(FenceRejected.class,()->repo.append(old,draft()));
        assertEquals(2,repo.append(current,draft()).binding().attempt());
        cancel(f);assertThrows(FenceRejected.class,()->repo.append(current,draft()));
        assertEquals(1,count(f));
    }

    @Test void cancellationRaceSerializesAndCannotAppendAfterTerminal() throws Exception {
        Fixture f=create();var c=claim(f);Draft d=draft();
        CountDownLatch start=new CountDownLatch(1);
        boolean appended;
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{start.await();try {repo.append(c,d);return true;}catch(FenceRejected ex){return false;}});
            var b=pool.submit(()->{start.await();cancel(f);return true;});
            start.countDown();
            appended=a.get(10,TimeUnit.SECONDS);assertTrue(b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(appended?1:0,count(f));
        assertThrows(FenceRejected.class,()->repo.append(c,draft()));
        assertThrows(FenceRejected.class,()->repo.append(c,d));
        assertEquals(appended?1:0,count(f));
    }
}
