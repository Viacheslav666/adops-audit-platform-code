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
import static ru.adops.app.ScopeModels.*;

class ScopeSetupPostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static PlanOnlyService projects;
    private static ScopeService service,disabled;
    private static DomainScopeRepository repo;
    private static final String OWNER="scope-owner",VIEWER="scope-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final UUID VW=PlanOnlyService.workspaceFor(VIEWER);
    @BeforeAll static void start(){
        String url=System.getProperty("adops.scope.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_scope_setup_test"))
                throw new IllegalArgumentException("Dedicated loopback disposable test database required");
            adminUser=System.getProperty("adops.scope.pg.user","postgres");adminPassword=System.getProperty("adops.scope.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        admin.execute("CREATE ROLE scope_setup_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'scope-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO scope_setup_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO scope_setup_runtime");
        var runtime=source(url,"scope_setup_runtime","scope-only-test-password");
        db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);var json=new ObjectMapper();
        projects=new PlanOnlyService(db,json);
        repo=new DomainScopeRepository(db,json);
        service=new ScopeService(db,repo,new ScopeSetupGate(true,Set.of(WS,VW),"test"));
        disabled=new ScopeService(db,repo,new ScopeSetupGate(false,Set.of(WS),"test"));
        call(()->{projects.seed(OWNER,"OWNER");projects.seed(VIEWER,"VIEWER");return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T> supplier){return tx.execute(s->supplier.get());}
    private static UUID project(){return call(()->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("Scope setup",
        new PlanOnlyModels.Config("https://unused.example.test","US","en","DESKTOP","UTC",100,4)))).id();}
    @Test void ownerClaimsImmutableScopeReadinessAndRevocation(){
        UUID id=project();var empty=call(()->service.readiness(WS,id,OWNER));
        assertEquals("UNVERIFIED",empty.proofMode());assertFalse(empty.eligible());assertNull(empty.scopeVersionId());assertTrue(empty.blockers().contains("SCOPE_VERSION_MISSING"));
        assertEquals("SCOPE_SETUP_DISABLED",assertThrows(PlanOnlyProblem.class,()->call(()->disabled.createClaim(WS,id,OWNER,new CreateClaim("example.com")))).code);
        assertEquals("NOT_FOUND",assertThrows(PlanOnlyProblem.class,()->call(()->service.claims(WS,id,VIEWER))).code);
        var claim=call(()->service.createClaim(WS,id,OWNER,new CreateClaim("EXAMPLE.COM")));
        assertEquals("example.com",claim.host());assertEquals("DNS_TXT",claim.method());assertEquals("_adops-verify.example.com",claim.challengeName());
        assertTrue(claim.challengeValue().matches("[A-Za-z0-9_-]{43}"));assertEquals("PENDING",claim.status());assertFalse(claim.productionEligible());assertNull(claim.proofId());
        var bad=new CreateScope(List.of(new TargetInput("https://www.example.com/",claim.claimId())));
        assertEquals("INVALID_SCOPE",assertThrows(PlanOnlyProblem.class,()->call(()->service.createScope(WS,id,OWNER,bad))).code);
        var query=new CreateScope(List.of(new TargetInput("https://example.com/p?secret=1",claim.claimId())));
        assertEquals("INVALID_SCOPE",assertThrows(PlanOnlyProblem.class,()->call(()->service.createScope(WS,id,OWNER,query))).code);
        var input=new CreateScope(List.of(new TargetInput("https://EXAMPLE.COM:443/p",claim.claimId())));
        var first=call(()->service.createScope(WS,id,OWNER,input));assertEquals(1,first.version());assertEquals("https://example.com/p",first.targets().getFirst().url());
        assertNull(first.targets().getFirst().proofId());assertFalse(first.productionEligible());assertEquals(10,first.limits().maxRequests());
        assertEquals("UNVERIFIED",call(()->service.readiness(WS,id,OWNER)).proofMode());
        // Test-only internal proof admission; no API route exists for this operation.
        call(()->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            repo.recordFixtureProof(WS,id,claim.claimId(),"a".repeat(64));return null;});
        var verified=call(()->service.claims(WS,id,OWNER)).items().getFirst();assertEquals("VERIFIED_FIXTURE",verified.status());assertNotNull(verified.proofId());assertFalse(verified.productionEligible());
        // Existing frozen scope never changes; create a new snapshot to bind current fixture proof.
        var second=call(()->service.createScope(WS,id,OWNER,input));assertEquals(2,second.version());assertEquals(verified.proofId(),second.targets().getFirst().proofId());
        var ready=call(()->service.readiness(WS,id,OWNER));assertFalse(ready.eligible());assertEquals("FIXTURE_ONLY",ready.proofMode());assertTrue(ready.blockers().contains("FIXTURE_PROOF_ONLY"));
        var revoked=call(()->service.revoke(WS,id,OWNER,claim.claimId()));assertEquals("REVOKED",revoked.status());assertNull(revoked.proofId());
        assertEquals(revoked,call(()->service.revoke(WS,id,OWNER,claim.claimId())));
        var stale=call(()->service.readiness(WS,id,OWNER));assertFalse(stale.eligible());assertEquals("UNVERIFIED",stale.proofMode());assertTrue(stale.blockers().contains("SCOPE_PROOF_STALE"));
        var history=call(()->disabled.scopes(WS,id,OWNER));assertEquals(2,history.total());assertTrue(history.items().contains(second));assertTrue(history.items().contains(first));
        assertTrue(call(()->disabled.readiness(WS,id,OWNER)).blockers().contains("SCOPE_SETUP_DISABLED"));
        assertThrows(DomainScopeRepository.Problem.class,()->call(()->service.createScope(WS,id,OWNER,input)));
    }
}
