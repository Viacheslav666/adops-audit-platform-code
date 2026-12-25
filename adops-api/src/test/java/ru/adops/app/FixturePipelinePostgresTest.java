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

class FixturePipelinePostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static PlanOnlyQueue queue;
    private static PlanOnlyService service;
    private static FixtureWorker worker;
    private static final String OWNER="fixture-owner",VIEWER="fixture-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final UUID VW=PlanOnlyService.workspaceFor(VIEWER);
    private static final List<String> IDS=List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28","M-99");

    @BeforeAll static void start(){
        String url=System.getProperty("adops.pipeline.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_fixture_pipeline_test"))
                throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.pipeline.pg.user","postgres");adminPassword=System.getProperty("adops.pipeline.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        // Small synthetic catalog subset for service/worker integration (production catalog ingestion is tested elsewhere).
        String catalog=ru.adops.domain.CatalogSnapshot.BASELINE;admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalog,"a".repeat(64));
        int i=0;for(String id:IDS)admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",
            catalog,id,++i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE fixture_pipeline_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO fixture_pipeline_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO fixture_pipeline_runtime");
        var runtime=source(url,"fixture_pipeline_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);
        tx=new TransactionTemplate(manager);var json=new ObjectMapper();
        var registry=new FixtureRegistry(json,true,Set.of(WS,VW));
        queue=new PlanOnlyQueue(db){
            @Override public boolean skipUnsupported(Claim c){return call(()->super.skipUnsupported(c));}
        };
        service=new PlanOnlyService(db,json,registry);
        worker=new FixtureWorker(registry,new FixtureResultRepository(db,manager,json),new EvidenceRepository(db,manager),queue);
        call(()->{service.seed(OWNER,"OWNER");service.seed(VIEWER,"VIEWER");return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T> supplier){return tx.execute(s->supplier.get());}
    private static Project project(){return call(()->service.createProject(WS,OWNER,new CreateProject("Offline fixture",new Config("https://project-not-accessed.example","US","en","DESKTOP","UTC",100,4))));}
    private static Plan plan(Project p,List<String> ids,String mode,String fixture){return call(()->service.plan(WS,OWNER,p.id(),new CreatePlan(p.configVersionId(),ids,mode,fixture)));}
    private static Run launch(Project p,Plan plan,String key){return call(()->service.launch(WS,OWNER,p.id(),key,new Launch(plan.planId(),plan.planHash())));}
    private static void settle(int n){for(int i=0;i<n;i++)worker.process(call(()->queue.claim(WS)).orElseThrow());}
    @Test void pipelineThroughServiceClaimsAndEvidence(){
        assertEquals(1,call(()->service.fixtures(WS,OWNER)).total());assertEquals(0,call(()->service.fixtures(VW,VIEWER)).total());
        var p=project();assertEquals("NOT_FOUND",assertThrows(PlanOnlyProblem.class,()->call(()->service.getProject(WS,VIEWER,p.id()))).code);
        assertEquals("INVALID_EXECUTION_MODE",assertThrows(PlanOnlyProblem.class,()->plan(p,List.of("M-01"),"PLAN_ONLY","synthetic-mixed")).code);
        var plan=plan(p,IDS,"FIXTURE_ONLY","synthetic-mixed");
        assertEquals(9,plan.supportedRuleIds().size());assertEquals(List.of("M-99"),plan.unsupportedRuleIds());
        var initial=launch(p,plan,"fixture-key-"+UUID.randomUUID());assertEquals("QUEUED",initial.status());assertEquals(10,initial.selected());
        settle(10);
        var result=call(()->service.getRun(WS,OWNER,p.id(),initial.runId()));
        assertEquals("COMPLETED_PARTIAL",result.status());assertEquals(5,result.informative());assertEquals(0.5,result.coverage().value());
        assertEquals(0.6,result.quality());assertEquals(3,result.verdictCounts().get("PASS"));assertEquals(3,result.verdictCounts().get("FAIL"));assertEquals(3,result.verdictCounts().get("PARTIAL"));
        var rules=call(()->service.rules(WS,OWNER,p.id(),initial.runId())).items();
        var artifacts=call(()->service.evidence(WS,OWNER,p.id(),initial.runId())).items();
        assertEquals(9,artifacts.size());assertEquals(9,rules.stream().flatMap(r->r.evidenceIds().stream()).distinct().count());
        assertFalse(rules.stream().filter(r->r.ruleId().equals("M-28")).findFirst().orElseThrow().complete());
        assertEquals("SKIPPED",rules.stream().filter(r->r.ruleId().equals("M-99")).findFirst().orElseThrow().status());
        // An exact idempotent replay remains original even if fixture feature is later disabled.
        var disabledService=new PlanOnlyService(db,new ObjectMapper(),new FixtureRegistry(new ObjectMapper(),false,Set.of(WS)));
        var plannedBeforeDisable=plan(p,List.of("M-01"),"FIXTURE_ONLY","synthetic-mixed");
        var blocked=assertThrows(PlanOnlyProblem.class,()->call(()->disabledService.launch(WS,OWNER,p.id(),"disabled-after-plan-key",new Launch(plannedBeforeDisable.planId(),plannedBeforeDisable.planHash()))));
        assertEquals("FIXTURE_DISABLED",blocked.code);
        var replayPlan=plan(p,List.of("M-01"),"FIXTURE_ONLY","synthetic-mixed");
        String replayKey="fixture-replay-key-"+UUID.randomUUID();
        var replayRun=launch(p,replayPlan,replayKey);settle(1);
        assertEquals(replayRun,call(()->disabledService.launch(WS,OWNER,p.id(),replayKey,new Launch(replayPlan.planId(),replayPlan.planHash()))));
        var only=plan(p,List.of("M-01","M-08"),"FIXTURE_ONLY","synthetic-mixed");
        var run2=launch(p,only,"fixture-key-"+UUID.randomUUID());settle(2);
        var done=call(()->service.getRun(WS,OWNER,p.id(),run2.runId()));assertEquals("COMPLETED",done.status());assertEquals(1d,done.coverage().value());
        var defaultPlan=plan(p,List.of("M-01"),null,null);assertNull(defaultPlan.fixture());assertEquals("PLAN_ONLY",defaultPlan.executionMode());
        var defaultRun=launch(p,defaultPlan,"default-key-"+UUID.randomUUID());settle(1);
        assertEquals("COMPLETED_PARTIAL",call(()->service.getRun(WS,OWNER,p.id(),defaultRun.runId())).status());
        assertEquals(0,call(()->service.evidence(WS,OWNER,p.id(),defaultRun.runId())).total());
    }
}
