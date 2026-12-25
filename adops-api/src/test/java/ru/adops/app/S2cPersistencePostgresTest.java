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
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class S2cPersistencePostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;private static TransactionTemplate tx;private static DomainScopeRepository scopes;
    private static TxtVerificationRepository receipts;private static FutureAuditDraftRepository drafts;
    private static String HASH="a".repeat(64);private static F legacy;
    private record F(UUID ws,UUID p,String owner,UUID config,DomainScopeRepository.Claim claim,DomainScopeRepository.Scope scope){}
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2c.fixture.pg.url"),user,password;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();user=pg.getUsername();password=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2c_test"))throw new IllegalArgumentException("Dedicated loopback synthetic DB required");user=System.getProperty("adops.s2c.fixture.pg.user","postgres");password=System.getProperty("adops.s2c.fixture.pg.password","");}
        var adminSource=source(url,user,password);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("7").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('2026-12-23-v1',?,184)",HASH);
        for(int i=1;i<=2;i++){String id="R-0"+i;admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1',?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",id,i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");}
        admin.execute("CREATE ROLE s2c_receipt_test_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2c_receipt_test_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s2c_receipt_test_runtime");
        var runtime=source(url,"s2c_receipt_test_runtime","fixture-only-test-password");db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);scopes=new DomainScopeRepository(db,new ObjectMapper());receipts=new TxtVerificationRepository(db,manager);drafts=new FutureAuditDraftRepository(db,new ObjectMapper(),manager);
        legacy=fixture();
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s2c_receipt_test_runtime");
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    private static <T>T in(UUID ws,Supplier<T> operation){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    private static F fixture(){UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID();String owner="s2c-"+UUID.randomUUID();return in(ws,()->{
        db.update("INSERT INTO s1_workspace VALUES(?,'Fixture')",ws);db.update("INSERT INTO s1_member VALUES(?,?,'OWNER')",ws,owner);db.update("INSERT INTO s1_member VALUES(?,'viewer','VIEWER')",ws);
        db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,config);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws,p);
        var claim=scopes.createClaim(ws,p,owner,"example.com");var scope=scopes.createScope(ws,p,owner,List.of(new DomainScopeRepository.Target("https://example.com/",claim.id(),null)));
        return new F(ws,p,owner,config,claim,scope);
    });}
    private static String key(){return UUID.randomUUID().toString();}
    private static TxtVerificationRepository.Attempt attempt(F f,String key){return receipts.reserve(f.ws,f.p,f.claim.id(),f.owner,"FIXTURE_ONLY",key);}
    private static TxtReceipt receipt(F f,TxtVerificationRepository.Attempt a,Source source,String trace,UUID attemptId){return new TxtReceipt(f.ws,f.p,f.claim.id(),attemptId,a.question(),source,"fixture-adapter","v1",trace,Instant.now(),0,true,false,false,List.of(new TxtRecord(a.question(),List.of(f.claim.challengeValue().getBytes(StandardCharsets.US_ASCII)))),HASH,128);}
    @Test void upgradesExistingScopeAndDefaultNoActualProof(){
        assertEquals(legacy.scope,in(legacy.ws,()->scopes.getScope(legacy.ws,legacy.p,legacy.scope.id())).orElseThrow());
        var ex=assertThrows(TxtVerificationRepository.Problem.class,()->receipts.reserve(legacy.ws,legacy.p,legacy.claim.id(),legacy.owner,"CONTROLLED_DNS_TXT",key()));assertEquals("CONTROLLED_DNS_DISABLED",ex.code());
        assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_controlled_txt_proof",Integer.class)));
    }
    @Test void exactFixtureReceiptNoProofAndReplay(){F f=fixture();String k=key();var a=attempt(f,k);assertFalse(a.replayed());assertEquals("_adops-verify.example.com.",a.question());assertEquals(Duration.ofSeconds(30),Duration.between(a.requestedAt(),a.deadlineAt()));
        var result=receipts.finalize(a,receipt(f,a,Source.FIXTURE_ONLY,"trace-1",a.id()),Decision.MATCHED_FIXTURE);assertEquals(Decision.MATCHED_FIXTURE,result.decision());assertEquals(HASH,result.responseSha256());assertEquals(128L,result.responseBytes());
        var replay=attempt(f,k);assertTrue(replay.replayed());assertEquals(a.id(),replay.id());assertEquals(result,receipts.finalize(replay,null,Decision.TRANSIENT));assertEquals(1,receipts.list(f.ws,f.p,f.claim.id(),"viewer").size());
        assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_domain_proof",Integer.class)));
        assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("INSERT INTO s2_controlled_txt_proof(workspace_id,project_id,claim_id,attempt_id,source) VALUES(?,?,?,?,'CONTROLLED_DNS_TXT')",f.ws,f.p,f.claim.id(),a.id())));
        assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("UPDATE s2_txt_verification_result SET decision='NO_MATCH'")));
        assertEquals(429,assertThrows(TxtVerificationRepository.Problem.class,()->attempt(f,key())).status());
    }
    @Test void invalidReceiptAndRevocationDoNotInventMetadata(){F f=fixture();var a=attempt(f,key());var bad=receipts.finalize(a,receipt(f,a,Source.CONTROLLED_DNS_TXT,"trace-2",a.id()),Decision.MATCHED_CONTROLLED);assertEquals(Decision.INVALID_RECEIPT,bad.decision());assertNull(bad.responseSha256());
        F other=fixture();var b=attempt(other,key());in(other.ws,()->scopes.revoke(other.ws,other.p,other.claim.id(),other.owner));var revoked=receipts.finalize(b,receipt(other,b,Source.FIXTURE_ONLY,"trace-3",b.id()),Decision.MATCHED_FIXTURE);assertEquals(Decision.REVOKED,revoked.decision());assertNull(revoked.observedAt());assertNull(revoked.responseBytes());
        F third=fixture();var c=attempt(third,key());var missing=receipts.finalize(c,null,Decision.TRANSIENT);assertEquals(Decision.TRANSIENT,missing.decision());assertNull(missing.resolverId());
    }
    @Test void tenantOwnerAndRateRace(){F f=fixture(),other=fixture();assertThrows(TxtVerificationRepository.Problem.class,()->receipts.reserve(f.ws,f.p,f.claim.id(),"viewer","FIXTURE_ONLY",key()));assertThrows(TxtVerificationRepository.Problem.class,()->receipts.reserve(other.ws,other.p,f.claim.id(),other.owner,"FIXTURE_ONLY",key()));
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            String k=key();var a=pool.submit(()->attempt(f,k));var b=pool.submit(()->attempt(f,k));try{var x=a.get(5,TimeUnit.SECONDS);var y=b.get(5,TimeUnit.SECONDS);assertEquals(x.id(),y.id());assertNotEquals(x.replayed(),y.replayed());}catch(Exception e){throw new AssertionError(e);}
        }
        assertEquals(0,in(other.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_txt_verification_attempt WHERE workspace_id=?",Integer.class,f.ws)));
    }
    @Test void immutableDraftBindsScopeConfigCatalogSelectionAndRevokes(){F f=fixture();var d=drafts.create(f.ws,f.p,f.owner,f.scope.id(),f.config,List.of("R-02","R-01"));assertEquals("PREPARATION_ONLY",d.mode());assertEquals(List.of("R-01","R-02"),d.selectedRuleIds());assertEquals(0,d.costMinor());assertFalse(d.productionEligible());assertEquals(f.scope.scopeSha256(),d.scopeSha256());assertEquals(Duration.ofHours(24),Duration.between(d.createdAt(),d.expiresAt()));assertTrue(d.draftSha256().matches("[0-9a-f]{64}"));
        assertEquals(d.draftSha256(),in(f.ws,()->db.queryForObject("SELECT s2c_draft_digest(workspace_id,project_id,id,version,scope_version_id,scope_sha256,config_id,catalog_version,created_by,selected_rule_ids,created_at,expires_at) FROM s2_future_audit_draft WHERE id=?",String.class,d.id())));
        assertEquals("PREPARED",drafts.list(f.ws,f.p,"viewer").getFirst().status());var rev=drafts.revoke(f.ws,f.p,d.id(),f.owner);assertEquals("REVOKED",rev.status());assertEquals(rev,drafts.revoke(f.ws,f.p,d.id(),f.owner));
        assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("UPDATE s2_future_audit_draft SET mode='LIVE'")));assertThrows(DataAccessException.class,()->in(f.ws,()->{db.execute("TRUNCATE s2_future_audit_draft CASCADE");return true;}));
        assertThrows(FutureAuditDraftRepository.Problem.class,()->drafts.create(f.ws,f.p,"viewer",f.scope.id(),f.config,List.of("R-01")));assertThrows(FutureAuditDraftRepository.Problem.class,()->drafts.create(f.ws,f.p,f.owner,f.scope.id(),f.config,List.of("not-known")));
        in(f.ws,()->scopes.createScope(f.ws,f.p,f.owner,List.of(new DomainScopeRepository.Target("https://example.com/other",f.claim.id(),null))));assertEquals("SCOPE_STALE",assertThrows(FutureAuditDraftRepository.Problem.class,()->drafts.create(f.ws,f.p,f.owner,f.scope.id(),f.config,List.of("R-01"))).code());
    }
}
