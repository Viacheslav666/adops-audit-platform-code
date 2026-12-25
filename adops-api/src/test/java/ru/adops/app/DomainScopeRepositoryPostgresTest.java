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

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.DomainScopeRepository.*;

class DomainScopeRepositoryPostgresTest {
    private static final String HASH="a".repeat(64), HASH2="b".repeat(64);
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static DomainScopeRepository repo;
    private static F legacy;
    private static UUID legacyRun;

    @BeforeAll static void start(){
        String url=System.getProperty("adops.scope.fixture.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_scope_setup_test"))
                throw new IllegalArgumentException("Only a dedicated loopback disposable fixture DB is permitted");
            adminUser=System.getProperty("adops.scope.fixture.pg.user","postgres");
            adminPassword=System.getProperty("adops.scope.fixture.pg.password","");
        }
        PGSimpleDataSource adminSource=source(url,adminUser,adminPassword);
        JdbcTemplate admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("5").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('scope-upgrade-v1',?,184)",HASH);
        admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('scope-upgrade-v1','M-01',1,'AUTO','UNIMPLEMENTED','{\"id\":\"M-01\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}')");
        admin.execute("CREATE ROLE scope_fixture_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO scope_fixture_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO scope_fixture_runtime");
        PGSimpleDataSource runtime=source(url,"scope_fixture_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);tx=new TransactionTemplate(new DataSourceTransactionManager(runtime));repo=new DomainScopeRepository(db,new ObjectMapper());
        // Seed history through pre-V006 schema, then upgrade while retaining it.
        legacy=create("OWNER");
        legacyRun=UUID.randomUUID();
        in(legacy.workspace,()->{
            UUID config=UUID.randomUUID(),plan=UUID.randomUUID(),job=UUID.randomUUID();
            db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",legacy.workspace,legacy.project,config);
            db.update("UPDATE s1_project SET current_config_id=? WHERE id=?",config,legacy.project);
            db.update("""
                INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
                VALUES(?,?,?,?,'scope-upgrade-v1',?,now()+interval '10 minutes','["M-01"]','FIXTURE_ONLY','test-fixture','v1',?,'Synthetic fixture')
                """,legacy.workspace,legacy.project,plan,config,HASH,HASH2);
            db.update("""
                INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected,
                   execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
                VALUES(?,?,?,?,?,'scope-upgrade-v1',?,?,'QUEUED',1,'FIXTURE_ONLY','test-fixture','v1',?,'Synthetic fixture')
                """,legacy.workspace,legacy.project,legacyRun,plan,config,UUID.randomUUID().toString(),HASH,HASH2);
            db.update("""
                INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status)
                VALUES(?,?,?,?,'scope-upgrade-v1','M-01',1,'QUEUED')
                """,legacy.workspace,legacy.project,legacyRun,job);
            return null;
        });
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON s2_domain_claim,s2_domain_proof,s2_domain_revocation,s2_scope_version TO scope_fixture_runtime");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){
        var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(user);ds.setPassword(pass);return ds;
    }
    private record F(UUID workspace,UUID project,String principal) {}
    private static F create(String role){
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID();String principal="scope-"+UUID.randomUUID();
        in(ws,()->{
            db.update("INSERT INTO s1_workspace(workspace_id,name) VALUES(?,'Scope test')",ws);
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,?)",ws,principal,role);
            db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Scope fixture')",ws,p);
            return null;
        });return new F(ws,p,principal);
    }
    private static <T>T in(UUID ws,Supplier<T> work){
        return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return work.get();});
    }
    private Claim claim(F f,String host){return in(f.workspace,()->repo.createClaim(f.workspace,f.project,f.principal,host));}
    private Scope scope(F f,Target... targets){return in(f.workspace,()->repo.createScope(f.workspace,f.project,f.principal,List.of(targets)));}
    private static Target target(Claim c,String path){return new Target("https://"+c.host()+path,c.id(),null);}
    private static void isCode(String expected,Runnable test){assertEquals(expected,assertThrows(Problem.class,test::run).code());}

    @Test void upgradesExistingV005FixtureHistory(){
        assertEquals("FIXTURE_ONLY",in(legacy.workspace,()->db.queryForObject("SELECT execution_mode FROM s1_run WHERE id=?",String.class,legacyRun)));
        assertEquals(HASH2,in(legacy.workspace,()->db.queryForObject("SELECT fixture_sha256 FROM s1_run WHERE id=?",String.class,legacyRun)));
        assertEquals("QUEUED",in(legacy.workspace,()->db.queryForObject("SELECT status FROM s1_run WHERE id=?",String.class,legacyRun)));
        assertEquals(List.of(),in(legacy.workspace,()->repo.claims(legacy.workspace,legacy.project)));
        assertEquals(List.of(),in(legacy.workspace,()->repo.scopes(legacy.workspace,legacy.project)));
    }

    @Test void challengeAndCanonicalFrozenPendingScope(){
        F f=create("OWNER");Claim c=claim(f,"Example.COM");
        assertEquals("example.com",c.host());assertEquals("DNS_TXT",c.method());assertEquals(43,c.challengeValue().length());
        assertEquals(Duration.ofHours(24),Duration.between(c.createdAt(),c.expiresAt()));
        assertEquals(1,in(f.workspace,()->db.queryForObject("""
            SELECT count(*)::int FROM s2_domain_claim WHERE id=? AND challenge_hash=encode(sha256(convert_to(challenge_value,'UTF8')),'hex')
            """,Integer.class,c.id())));
        Claim d=claim(f,"other.com");assertNotEquals(c.challengeValue(),d.challengeValue());
        Scope v1=scope(f,target(d,"/path"),new Target("HTTPS://EXAMPLE.COM:443",c.id(),null));
        assertEquals(1,v1.version());assertEquals("scope-url-v1",v1.canonicalPolicyRevision());assertEquals("s2a-fixed-v1",v1.quotaPolicyRevision());
        assertEquals(List.of(new Target("https://example.com/",c.id(),null),target(d,"/path")),v1.targets());
        assertEquals(10,v1.maxRequests());assertEquals(10,v1.maxDnsQueries());assertEquals(1048576,v1.maxBodyBytes());
        assertEquals(32768,v1.maxHeaderBytes());assertEquals(3,v1.maxRedirects());assertEquals(1,v1.maxConcurrency());assertEquals(30000,v1.totalTimeoutMs());
        Scope v2=scope(f,target(c,"/"),target(d,"/path"));assertEquals(2,v2.version());assertEquals(v1.scopeSha256(),v2.scopeSha256());
        assertEquals(v1,in(f.workspace,()->repo.getScope(f.workspace,f.project,v1.id())).orElseThrow());
        isCode("INVALID_SCOPE",()->scope(f,new Target("https://example.com/?token=secret",c.id(),null)));
        isCode("INVALID_SCOPE",()->scope(f,target(c,"/?")));
        isCode("INVALID_SCOPE",()->scope(f,target(c,"/#")));
        isCode("INVALID_SCOPE",()->scope(f,new Target("https://other.com/",c.id(),null)));
        isCode("INVALID_SCOPE",()->scope(f,target(c,"/"),new Target("https://EXAMPLE.com:443/",c.id(),null)));
        isCode("INVALID_SCOPE",()->scope(f,new Target("https://example.com/",c.id(),UUID.randomUUID())));
        isCode("INVALID_DOMAIN",()->claim(f,"localhost"));
        Claim duplicateHost=claim(f,"example.com");
        isCode("INVALID_SCOPE",()->scope(f,target(c,"/a"),target(duplicateHost,"/b")));
        // Defense in depth: fixed quotas / digest / canonical target validation / immutable rows.
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("UPDATE s2_scope_version SET max_requests=999 WHERE id=?",v1.id())));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s2_domain_claim WHERE id=?",c.id())));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->{db.execute("TRUNCATE s2_scope_version");return null;}));
        String bad="{\"url\":\"https://other.com/\",\"claimId\":\""+c.id()+"\",\"proofId\":null}";
        assertThrows(DataAccessException.class,()->badScopeInsert(f,3,"["+bad+"]"));
    }

    @Test void challengeNameLengthCapAtDnsBoundary(){
        F f=create("OWNER");
        String prefix="a".repeat(63)+"."+"b".repeat(63)+"."+"c".repeat(63)+".";
        String host=prefix+"d".repeat(43)+".com";
        String tooLong=prefix+"d".repeat(44)+".com";
        assertEquals(239,host.length());assertEquals(240,tooLong.length());
        Claim allowed=claim(f,host);
        assertEquals(253,("_adops-verify."+allowed.host()).length());
        isCode("INVALID_DOMAIN",()->claim(f,tooLong));
        // DB independently rejects direct persistence, even with valid existing challenge data.
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("""
            INSERT INTO s2_domain_claim(workspace_id,project_id,id,host,challenge_hash,challenge_value,created_by,expires_at)
            SELECT workspace_id,project_id,?,?,challenge_hash,challenge_value,created_by,expires_at
              FROM s2_domain_claim WHERE id=?
            """,UUID.randomUUID(),tooLong,allowed.id())));
    }

    @Test void fixtureProofOnlyAndRevocationPreservesScope(){
        F f=create("OWNER");Claim c=claim(f,"example.com");
        Proof p=in(f.workspace,()->repo.recordFixtureProof(f.workspace,f.project,c.id(),HASH));
        assertEquals("FIXTURE_ONLY",p.source());assertEquals(c.expiresAt(),p.validUntil());
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("""
            INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,source,valid_until,evidence_sha256)
            VALUES(?,?,?,?,'DNS_TXT',?,?)
            """,f.workspace,f.project,c.id(),UUID.randomUUID(),c.expiresAt().atOffset(java.time.ZoneOffset.UTC),HASH)));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("""
            INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256)
            VALUES(?,?,?,?,?,?)
            """,f.workspace,f.project,c.id(),UUID.randomUUID(),c.expiresAt().plusSeconds(1).atOffset(java.time.ZoneOffset.UTC),HASH)));
        Scope before=scope(f,target(c,"/"));assertEquals(p.id(),before.targets().getFirst().proofId());
        Revocation first=in(f.workspace,()->repo.revoke(f.workspace,f.project,c.id(),f.principal));
        assertEquals(first,in(f.workspace,()->repo.revoke(f.workspace,f.project,c.id(),f.principal)));
        assertEquals(before,in(f.workspace,()->repo.getScope(f.workspace,f.project,before.id())).orElseThrow());
        assertNotNull(in(f.workspace,()->repo.claims(f.workspace,f.project)).getFirst().revocation());
        isCode("DOMAIN_REVOKED",()->scope(f,target(c,"/")));
        isCode("DOMAIN_REVOKED",()->in(f.workspace,()->repo.recordFixtureProof(f.workspace,f.project,c.id(),HASH2)));
        assertThrows(DataAccessException.class,()->in(f.workspace,()->db.update("DELETE FROM s2_domain_revocation WHERE claim_id=?",c.id())));
    }

    @Test void scopedReadsOwnerAndDirectCrossBindingRejected(){
        F a=create("OWNER"),b=create("OWNER"),viewer=create("VIEWER");Claim c=claim(a,"example.com");
        Scope s=scope(a,target(c,"/"));
        assertEquals(List.of(),in(b.workspace,()->repo.claims(b.workspace,b.project)));
        assertTrue(in(b.workspace,()->repo.getScope(b.workspace,b.project,s.id())).isEmpty());
        isCode("PROJECT_NOT_FOUND",()->in(b.workspace,()->repo.scopes(b.workspace,a.project)));
        isCode("DOMAIN_NOT_FOUND",()->scope(b,target(c,"/")));
        isCode("FORBIDDEN",()->claim(viewer,"example.com"));
        assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s2_domain_claim",Integer.class));
        assertEquals(0,in(b.workspace,()->db.queryForObject("SELECT count(*)::int FROM s2_scope_version WHERE id=?",Integer.class,s.id())));
        String forged="[{\"url\":\"https://example.com/\",\"claimId\":\""+c.id()+"\",\"proofId\":null}]";
        assertThrows(DataAccessException.class,()->badScopeInsert(b,1,forged));
        assertThrows(DataAccessException.class,()->in(a.workspace,()->db.update("""
             INSERT INTO s2_scope_version(workspace_id,project_id,id,version,created_by,targets,scope_sha256)
             VALUES(?,?,?,2,?,?::jsonb,?)
             """,a.workspace,a.project,UUID.randomUUID(),a.principal,forged,HASH)));
    }

    @Test void expiredSyntheticProofDoesNotAuthorizeNewScope() throws Exception {
        F f=create("OWNER");Claim c=claim(f,"example.com");
        UUID p=UUID.randomUUID();
        in(f.workspace,()->{
            db.update("""
              INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256)
              VALUES(?,?,?,?,clock_timestamp()+interval '1 second',?)
              """,f.workspace,f.project,c.id(),p,HASH);
            return null;
        });
        Scope old=scope(f,target(c,"/"));assertEquals(p,old.targets().getFirst().proofId());
        Thread.sleep(1200);
        Scope fresh=scope(f,target(c,"/"));assertNull(fresh.targets().getFirst().proofId());
        assertNotEquals(old.scopeSha256(),fresh.scopeSha256());
        assertEquals(old,in(f.workspace,()->repo.getScope(f.workspace,f.project,old.id())).orElseThrow());
    }

    @Test void scopeVsRevokeRaceSerializes() throws Exception {
        F f=create("OWNER");Claim c=claim(f,"example.com");CountDownLatch start=new CountDownLatch(1);
        boolean won;
        try(var pool=Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->{start.await();try{scope(f,target(c,"/"));return true;}catch(Problem ex){assertEquals("DOMAIN_REVOKED",ex.code());return false;}});
            var b=pool.submit(()->{start.await();return in(f.workspace,()->repo.revoke(f.workspace,f.project,c.id(),f.principal));});
            start.countDown();won=a.get(10,TimeUnit.SECONDS);assertNotNull(b.get(10,TimeUnit.SECONDS));
        }
        assertEquals(won?1:0,in(f.workspace,()->repo.scopes(f.workspace,f.project)).size());
        isCode("DOMAIN_REVOKED",()->scope(f,target(c,"/")));
    }

    private void badScopeInsert(F f,int version,String targets){
        in(f.workspace,()->db.update("""
            INSERT INTO s2_scope_version(workspace_id,project_id,id,version,created_by,targets,scope_sha256)
            VALUES(?,?,?,?,?,?::jsonb,s2_scope_digest(?,?,?::jsonb))
            """,f.workspace,f.project,UUID.randomUUID(),version,f.principal,targets,f.workspace,f.project,targets));
    }
}
