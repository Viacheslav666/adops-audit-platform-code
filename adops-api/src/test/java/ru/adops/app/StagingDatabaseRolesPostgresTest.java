package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import javax.sql.DataSource;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual dedicated local PG roles, exact staging infra scripts, no external OIDC. */
class StagingDatabaseRolesPostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate admin,runtime,owner;private static PGSimpleDataSource migratorSource,runtimeSource;
    private static TransactionTemplate tx;private static String stageUrl;private static Path scripts;
    private static final String PASSWORD="fixture-only-test-password",HASH="a".repeat(64),ISSUER="https://issuer.example.com/",SUB="Case-Sensitive-Ё-user";
    private static UUID ws1=UUID.randomUUID(),ws2=UUID.randomUUID(),oldWs=UUID.randomUUID(),oldProject=UUID.randomUUID();private static String principal,oldActor,oldKey;private static StoredImportRepository.Plan oldPlan;private static StoredImportRepository.Run oldRun;private static GscPageImportRepository.Preview oldPagePreview;private static GscPageImportRepository.Import oldPageImport;private static String oldPageKey;private static GscQueryImportRepository.Preview oldQueryPreview;private static GscQueryImportRepository.Import oldQueryImport;private static String oldQueryKey;private static StoredImportRepository.Plan oldV2Plan;private static StoredImportRepository.Run oldV2Run;private static String oldV2Key;private static StoredImportRepository.Plan oldV3Plan;private static StoredImportRepository.Run oldV3Run;private static String oldV3Key;private static UUID archivedV11Plan=UUID.randomUUID(),archivedV11Run=UUID.randomUUID();private static String archivedV11Hash,archivedV11Key=UUID.randomUUID().toString();private static UUID archivedV12Plan=UUID.randomUUID(),archivedV12Run=UUID.randomUUID();private static String archivedV12Hash,archivedV12Key=UUID.randomUUID().toString();private static UUID archivedV13Project=UUID.randomUUID(),archivedV13Config=UUID.randomUUID(),archivedV13Plan=UUID.randomUUID(),archivedV13Run=UUID.randomUUID();private static String archivedV13Hash,archivedV13Key=UUID.randomUUID().toString();
    private static UUID archivedV14Plan=UUID.randomUUID(),archivedV14Run=UUID.randomUUID();private static String archivedV14Hash,archivedV14Key=UUID.randomUUID().toString();
    private static UUID archivedV15Plan=UUID.randomUUID(),archivedV15Run=UUID.randomUUID();private static String archivedV15Hash,archivedV15Key=UUID.randomUUID().toString();
    private static UUID archivedV16Plan=UUID.randomUUID(),archivedV16Run=UUID.randomUUID();private static String archivedV16Hash,archivedV16Key=UUID.randomUUID().toString();
    private static UUID archivedV17Plan=UUID.randomUUID(),archivedV17Run=UUID.randomUUID();private static String archivedV17Hash,archivedV17Key=UUID.randomUUID().toString();
    private static UUID archivedV18Plan=UUID.randomUUID(),archivedV18Run=UUID.randomUUID();private static String archivedV18Hash,archivedV18Key=UUID.randomUUID().toString();
    private static UUID archivedV19Plan=UUID.randomUUID(),archivedV19Run=UUID.randomUUID();private static String archivedV19Hash,archivedV19Key=UUID.randomUUID().toString();
    private static UUID archivedV21Plan=UUID.randomUUID(),archivedV21Run=UUID.randomUUID();private static String archivedV21Hash,archivedV21Key=UUID.randomUUID().toString();
    private static UUID archivedV22Plan=UUID.randomUUID(),archivedV22Run=UUID.randomUUID();private static String archivedV22Hash,archivedV22Key=UUID.randomUUID().toString();
    private static UUID archivedV20Plan=UUID.randomUUID(),archivedV20Run=UUID.randomUUID();private static String archivedV20Hash,archivedV20Key=UUID.randomUUID().toString();
    @BeforeAll static void start()throws Exception{
        scripts=Path.of("..","infra","staging");if(!Files.isDirectory(scripts))scripts=Path.of("infra","staging");assertTrue(Files.isRegularFile(scripts.resolve("bootstrap-roles.sql")));
        String url=System.getProperty("adops.s5a.fixture.pg.url"),user,password;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();url=pg.getJdbcUrl();user=pg.getUsername();password=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/postgres"))throw new IllegalArgumentException("Dedicated loopback fixture cluster required");user=System.getProperty("adops.s5a.fixture.pg.user","postgres");password=System.getProperty("adops.s5a.fixture.pg.password","");}
        var cluster=source(url,user,password);admin=new JdbcTemplate(cluster);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM pg_database WHERE datname NOT IN ('postgres','template0','template1')",Integer.class),"Only fresh disposable cluster permitted");
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM pg_roles WHERE rolname IN ('adops_owner','adops_migrator','adops_runtime','adops_gsc_fixture_worker')",Integer.class));
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");stageUrl=url.replaceFirst("/postgres(?=\\?|$)","/adops_staging");var stageAdmin=source(stageUrl,user,password);execute(stageAdmin,read("bootstrap-schema.sql"));
        // Test-only SCRAM credentials for Testcontainers. Production bootstrap takes secret files.
        admin.execute("ALTER ROLE adops_migrator PASSWORD 'fixture-only-test-password'");admin.execute("ALTER ROLE adops_runtime PASSWORD 'fixture-only-test-password'");
        migratorSource=source(stageUrl,"adops_migrator",PASSWORD);runtimeSource=source(stageUrl,"adops_runtime",PASSWORD);
        DataSource ownerSource=new AbstractDataSource(){public Connection getConnection()throws SQLException{return setOwner(migratorSource.getConnection());}public Connection getConnection(String u,String p)throws SQLException{return setOwner(migratorSource.getConnection(u,p));}};
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("15").load().migrate();owner=new JdbcTemplate(ownerSource);
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("16").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("17").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("18").load().migrate();
        owner.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('2026-12-23-v1',?,184)",HASH);
        owner.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1','M-08',8,'AUTO','UNIMPLEMENTED','{\"id\":\"M-08\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}')");
        for(String rule:List.of("A-16","M-05","M-06","M-33","M-X7","N-07","N-11","F-03","M-12","M-16","M-X2","M-V3","M-V4","N-36","N-40","N-42","A-10","S-09","M-31","M-38","M-46","F-17","M-18","M-19","M-25","M-23","M-76","F-12","N-43","N-44","N-45","N-46","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01","S-02","M-70","N-10","M-56"))owner.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1',?,?,'AUTO','UNIMPLEMENTED',jsonb_build_object('id',?,'mode','AUTO','readiness','UNIMPLEMENTED'))",rule,100+List.of("A-16","M-05","M-06","M-33","M-X7","N-07","N-11","F-03","M-12","M-16","M-X2","M-V3","M-V4","N-36","N-40","N-42","A-10","S-09","M-31","M-38","M-46","F-17","M-18","M-19","M-25","M-23","M-76","F-12","N-43","N-44","N-45","N-46","S-12","M-X8","M-07","M-65","M-66","F-06","M-68","S-01","S-02","M-70","N-10","M-56").indexOf(rule),rule);
        owner.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1','M-63',144,'UNCLASSIFIED','UNIMPLEMENTED','{\"id\":\"M-63\",\"mode\":\"UNCLASSIFIED\",\"readiness\":\"UNIMPLEMENTED\"}')");
        owner.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1','N-26',145,'PARTIAL','UNIMPLEMENTED','{\"id\":\"N-26\",\"mode\":\"PARTIAL\",\"readiness\":\"UNIMPLEMENTED\"}')");
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV1BeforeV019(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("19").load().migrate();
        seedPageBeforeV020(ownerSource);
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("20").load().migrate();
        seedQueryBeforeV021(ownerSource);
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("21").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("22").load().migrate();
        var storedBeforeV023=new StoredImportRepository(owner,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(ownerSource));
        oldV2Plan=storedBeforeV023.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("A-16"),List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",oldPageImport.importId())),90,List.of());
        oldV2Key=UUID.randomUUID().toString();
        oldV2Run=storedBeforeV023.launch(oldWs,oldProject,oldActor,oldV2Plan.planId(),oldV2Plan.planHash(),oldV2Key,(p,d)->List.of(new StoredImportRepository.Outcome("A-16","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_REPORT_FRESH"),List.of(),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",oldPageImport.importId(),"SUMMARY",null)),1,0)));
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("23").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("24").load().migrate();
        var storedBeforeV025=new StoredImportRepository(owner,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(ownerSource));
        oldV3Plan=storedBeforeV025.createPlan(oldWs,oldProject,oldActor,oldQueryImport.configVersionId(),"2026-12-23-v1",List.of("A-16"),List.of(new StoredImportRepository.SourceSelection("GSC_QUERY_CSV",oldQueryImport.importId())),90,List.of());
        oldV3Key=UUID.randomUUID().toString();
        oldV3Run=storedBeforeV025.launch(oldWs,oldProject,oldActor,oldV3Plan.planId(),oldV3Plan.planHash(),oldV3Key,(p,d)->List.of(new StoredImportRepository.Outcome("A-16","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_REPORT_FRESH"),List.of(),List.of(new StoredImportRepository.EvidenceRef("GSC_QUERY_CSV",oldQueryImport.importId(),"SUMMARY",null)),1,0)));
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("25").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("26").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("27").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("28").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("29").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("30").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("31").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("32").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("33").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("34").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("35").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("36").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("37").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("38").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("39").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("40").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("41").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("42").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV11BeforeV043(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("43").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV12BeforeV044(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("44").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("45").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV13BeforeV046(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("46").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV14BeforeV047(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("47").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("48").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV15BeforeV049(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("49").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("50").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV16BeforeV051(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("52").load().migrate();
        seedV17BeforeV053(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("55").load().migrate();
        seedV18BeforeV056(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("57").load().migrate();
        seedV19BeforeV058(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("59").load().migrate();
        seedV20BeforeV060(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("61").load().migrate();
        seedV21BeforeV062(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("63").load().migrate();
        seedV22BeforeV064(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("64").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV23BeforeV065(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("65").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV24BeforeV066(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("66").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV25BeforeV067(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("67").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV26BeforeV068(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("68").load().migrate();
        assertThrows(SQLException.class,()->execute(migratorSource,read("grants.sql")));
        seedV27BeforeV069(ownerSource);
        Flyway.configure().dataSource(ownerSource).locations("classpath:db/migration").target("69").load().migrate();
        // Run exact grant script twice to confirm repeatable privilege reconciliation.
        execute(migratorSource,read("grants.sql"));execute(migratorSource,read("grants.sql"));runtime=new JdbcTemplate(runtimeSource);tx=new TransactionTemplate(new DataSourceTransactionManager(runtimeSource));
        principal=principal(ISSUER,SUB);provision(ws1,principal,"OWNER","Lab One");provision(ws2,principal,"VIEWER","Lab Two",true); // explicit owner creates second workspace, then viewer separately
    }






    private static void seedV20BeforeV060(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID passages=seedV058Passages(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_ARTICLE_PASSAGES_OWNER\",\"importId\":\""+passages+"\"}]";
            archivedV20Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"F-06\",\"M-68\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV20Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v20",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV20Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV20Run,archivedV20Plan,oldActor,archivedV20Hash,archivedV20Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_ARTICLE_PASSAGES_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_ARTICLE_PASSAGES_OWNER'),'ELMO_ARTICLE_PASSAGE_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6w_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV20Run,archivedV20Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'F-06','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_ARTICLE_PASSAGE_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6w_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV20Run,archivedV20Run,archivedV20Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-68','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV20Run);
        });
    }
    @Test void preV060ArchivedV20VideoRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV20Plan);assertEquals("stored-import-evaluator-v20",plan.evaluatorRevision());assertEquals(archivedV20Hash,plan.planHash());assertEquals(List.of("M-68"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV20Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV20Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-68")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV20Plan,archivedV20Hash,archivedV20Key,(a,b)->{throw new AssertionError("archived V20 replay must not upgrade to V21");}));
    }



    static UUID seedV060Video(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","ordinary","dense","near","page_before").contains(variant))throw new IllegalArgumentException("V060 synthetic video variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        String stem="/har/devtools-ea72e560/synthetic-video-"+(variant.equals("ordinary")?"ordinary-":"")+"writer-output";
        byte[] raw;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".masked.json")){assertNotNull(stream);raw=stream.readAllBytes();}
        if(!variant.equals("sealed")){
            byte[] nativeFixture;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".har.json")){assertNotNull(stream);nativeFixture=stream.readAllBytes();}
            byte[] manifest;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream("/har/devtools-ea72e560/synthetic-video-targets.json")){assertNotNull(stream);manifest=stream.readAllBytes();}
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            assertEquals(f.path("nativeFileSha256").asText(),FixtureRegistry.sha(nativeFixture));assertEquals(f.path("nativeFileBytes").asInt(),nativeFixture.length);
            assertEquals(f.path("approvedInventoryFileSha256").asText(),FixtureRegistry.sha(manifest));assertEquals(f.path("approvedInventoryFileBytes").asInt(),manifest.length);
            var anchor=parsed.plusSeconds(3600).minusSeconds(variant.equals("near")?30*86400L:0).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC);
            var fixed6=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
            var oldAnchor=java.time.Instant.parse(f.path("documentStartedAt").asText());long delta=java.time.Duration.between(oldAnchor,anchor).toMillis();
            // Derive test-only native bytes by exact lexical replacement of every supported absolute
            // page/entry start field, preserve all other native values and original relative differences.
            String nativeText=new String(nativeFixture,java.nio.charset.StandardCharsets.UTF_8);
            var pattern=java.util.regex.Pattern.compile("(\"startedDateTime\"\\s*:\\s*\")([^\"]+)(\")");
            var matcher=pattern.matcher(nativeText);var shiftedText=new StringBuffer();int changes=0;
            while(matcher.find()){
                String old=matcher.group(2);var instant=java.time.Instant.parse(old);assertEquals(millis.format(instant),old);
                matcher.appendReplacement(shiftedText,java.util.regex.Matcher.quoteReplacement(matcher.group(1)+millis.format(instant.plusMillis(delta))+matcher.group(3)));changes++;
            }
            matcher.appendTail(shiftedText);byte[] shifted=shiftedText.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(nativeFixture.length,shifted.length);
            var original=mapper.readTree(nativeFixture);var changed=mapper.readTree(shifted);
            assertEquals(original.path("log").path("pages").size()+original.path("log").path("entries").size(),changes);
            var reversed=changed.deepCopy();
            for(String section:List.of("pages","entries")){
                var before=original.path("log").path(section);var after=changed.path("log").path(section);var restore=reversed.path("log").path(section);
                assertEquals(before.size(),after.size());
                for(int pos=0;pos<before.size();pos++){
                    String old=before.get(pos).path("startedDateTime").asText();String now=after.get(pos).path("startedDateTime").asText();
                    assertEquals(millis.format(java.time.Instant.parse(old).plusMillis(delta)),now);
                    ((com.fasterxml.jackson.databind.node.ObjectNode)restore.get(pos)).put("startedDateTime",old);
                }
            }
            assertEquals(original,reversed);
            // The browser fixture independently reruns the actual offline adapter. This isolated
            // DB test independently projects only the proven same native timestamps from the sealed mask.
            f.put("nativeFileSha256",FixtureRegistry.sha(shifted)).put("nativeFileBytes",shifted.length);
            f.put("documentStartedAt",fixed6.format(anchor)).put("pageStartedAt",fixed6.format(java.time.Instant.parse(f.path("pageStartedAt").asText()).plusMillis(delta)));
            assertEquals(java.time.Instant.parse(changed.path("log").path("pages").get(0).path("startedDateTime").asText()),java.time.Instant.parse(f.path("pageStartedAt").asText()));
            assertEquals(java.time.Instant.parse(changed.path("log").path("entries").get(f.path("documentOrdinal").asInt()-1).path("startedDateTime").asText()),anchor);
            for(var row:f.path("rows")){
                var obj=(com.fasterxml.jackson.databind.node.ObjectNode)row;var at=java.time.Instant.parse(obj.path("startedAt").asText()).plusMillis(delta);
                obj.put("startedAt",fixed6.format(at));
                assertEquals(java.time.Instant.parse(changed.path("log").path("entries").get(obj.path("ordinal").asInt()-1).path("startedDateTime").asText()),at);
            }
            if(variant.equals("dense")){
                // Explicit additional synthetic masked-only cap fixture, not a native capture/preimage.
                f.put("nativeFileSha256",runtimeHash(db,"V060 synthetic masked-only dense "+UUID.randomUUID())).put("documentOrdinal",2);
                var approved=f.at("/approvedMedia/0");String hash=approved.path("resourceUrlSha256").asText(),mime=approved.path("declaredExpectedMime").asText();
                f.putObject("counts").put("nativeEntriesCount",2000).put("approvedMediaCount",f.path("approvedMedia").size()).put("retainedCount",100).put("omittedUnknownCount",1899).put("omittedUnsupportedCount",0).put("omittedUnselectedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
                var rows=f.putArray("rows");for(int oi=1;oi<=100;oi++)rows.addObject().put("ordinal",oi<100?oi+2:2000).put("resourceUrlSha256",hash).put("startedAt",fixed6.format(anchor)).put("reportedStatus",oi%2==0?404:410).put("declaredExpectedMime",mime).put("reportedMime","UNRETAINED").put("candidateKind","REPORTED_HTTP_NOT_FOUND");
            }else if(variant.equals("page_before")){
                // Explicit synthetic masked-only alternate page chronology; no matching native preimage.
                f.put("nativeFileSha256",runtimeHash(db,"V060 synthetic masked-only page before document "+UUID.randomUUID())).put("pageStartedAt",fixed6.format(anchor.minusMillis(1)));
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.har.HarVideoResponseReportParser.parse(new ru.adops.app.connector.har.HarVideoResponseReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(VIDEO_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(VIDEO_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    @Test void v060VideoDirectOriginalRefsAndConservativeAnchorProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V060 test-only shifted masked video retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV060Video(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6x_har_video_response_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(33,data.path("receipt").size());assertEquals(31,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_HAR_CAPTURE_ANCHOR",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertFalse(snapshot.path("receiptSummary").has("approvedMedia"));assertEquals(data.at("/receipt/documentStartedAt"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/documentStartedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6x_har_video_response_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));

        String oneDay=ageSql.replace(",90,false",",1,false");
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("HAR_VIDEO_RESPONSE_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-68"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v21",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(4,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_HAR_VIDEO_RESPONSE_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(3,4,5,6),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("harVideoResponseRow");}).toList();
        assertEquals(4,rows.size());assertTrue(rows.stream().allMatch(e->e.size()==7&&e.path("resourceUrlSha256").asText().matches("[0-9a-f]{64}")));assertEquals(Set.of(3,4,5,6),rows.stream().map(e->e.path("ordinal").asInt()).collect(java.util.stream.Collectors.toSet()));
        for(String variant:List.of("dense","ordinary","page_before","near","sealed")){
            UUID id=seedV060Video(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-68"),List.of(new StoredImportRepository.SourceSelection("HAR_VIDEO_RESPONSE_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6x_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:variant.equals("page_before")?4:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(2000,prev);
            if(variant.equals("page_before")){var sourceProof=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,id)));assertEquals(sourceProof.at("/receipt/pageStartedAt"),sourceProof.at("/source/observationAt"));}
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("ordinary")?"NO_RETAINED_HAR_VIDEO_RESPONSE_ROW":"FRESH_COMPATIBLE_HAR_VIDEO_RESPONSE_REQUIRED"),rr.reasonCodes());}
        }


        // V21 absent video remains NO_DATA only with compatible explicit prior source.
        UUID delivery=seedV049Delivery(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID har=seedV051Har(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID traffic=seedV053Traffic(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID video=seedV060Video(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var dsel=new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",delivery);
        var hsel=new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",har);
        var tsel=new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",traffic);
        var rsel=new StoredImportRepository.SourceSelection("HAR_VIDEO_RESPONSE_OWNER",video);
        UUID readiness=seedV056Readiness(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var prior=new StoredImportRepository.SourceSelection("ELMO_AGENT_READINESS_OWNER",readiness);
        UUID passages=seedV058Passages(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var priorPassages=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-68","F-06"),List.of(priorPassages),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_HAR_VIDEO_RESPONSE_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("M-68")).findFirst().orElseThrow().reasonCodes());
        var all=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-68","F-06","M-66","M-65","M-07","M-X8"),List.of(dsel,hsel,tsel,rsel,prior,priorPassages),90,List.of());
        var allRun=repo.launch(oldWs,oldProject,oldActor,all.planId(),all.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,allRun.runId())));
        for(var rr:repo.rules(oldWs,oldProject,oldActor,allRun.runId()))assertEquals("PARTIAL",rr.verdict());
        // Strict residual V20 article-only, then V19 readiness, V18 traffic, V17 image HAR and V16 delivery.
        String h="[{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\""+video+"\"},{\"source\":\"ELMO_ARTICLE_PASSAGES_OWNER\",\"importId\":\""+passages+"\"}";
        String readinessPart=",{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+readiness+"\"}";
        String trafficPart=",{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}";
        String harPart=",{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+har+"\"}";
        String deliveryPart=",{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivery+"\"}";
        String gscPart=",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\",\"F-06\"]",h+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\",\"F-06\",\"M-66\"]",h+readinessPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\",\"F-06\",\"M-66\",\"M-65\"]",h+readinessPart+trafficPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\",\"F-06\",\"M-66\",\"M-65\",\"M-07\"]",h+readinessPart+trafficPart+harPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\",\"F-06\",\"M-66\",\"M-65\",\"M-07\",\"M-X8\"]",h+readinessPart+trafficPart+harPart+deliveryPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\"]","[{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\""+video+"\"}"+harPart+"]",HASH)));
        for(String rules:List.of("[\"M-06\"]","[\"M-65\"]","[\"M-68\",\"M-65\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-68"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'HAR_VIDEO_RESPONSE_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'HAR_VIDEO_RESPONSE_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=3 THEN 2 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6x_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-68','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6x_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V21 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v060VideoStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6x_har_video_response_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6x_har_video_response_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6x_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6x_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    private static void seedV19BeforeV058(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID readiness=seedV056Readiness(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+readiness+"\"}]";
            archivedV19Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-66\",\"F-06\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV19Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v19",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV19Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV19Run,archivedV19Plan,oldActor,archivedV19Hash,archivedV19Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AGENT_READINESS_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AGENT_READINESS_OWNER'),'ELMO_AGENT_READINESS_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6v_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV19Run,archivedV19Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-66','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AGENT_READINESS_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6v_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV19Run,archivedV19Run,archivedV19Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'F-06','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV19Run);
        });
    }
    @Test void preV058ArchivedV19PassagesRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV19Plan);assertEquals("stored-import-evaluator-v19",plan.evaluatorRevision());assertEquals(archivedV19Hash,plan.planHash());assertEquals(List.of("F-06"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV19Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV19Run);
        var row=rows.stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-66")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV19Plan,archivedV19Hash,archivedV19Key,(a,b)->{throw new AssertionError("archived V19 replay must not upgrade to V20");}));
    }



    static UUID seedV058Passages(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","fail","pass","not_checked","dense","near").contains(variant))throw new IllegalArgumentException("V058 synthetic passages variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        String kind=Set.of("fail","pass","not_checked").contains(variant)?variant:"warn";
        String stem="/elmo-v0.8.2/synthetic-article-passages-"+kind;
        byte[] raw;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".masked.json")){assertNotNull(stream);raw=stream.readAllBytes();}
        if(!variant.equals("sealed")){
            byte[] nativeFixture;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".json")){assertNotNull(stream);nativeFixture=stream.readAllBytes();}
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            assertEquals(f.path("nativeFileSha256").asText(),FixtureRegistry.sha(nativeFixture));
            assertEquals(f.path("nativeFileBytes").asInt(),nativeFixture.length);
            var anchor=parsed.plusSeconds(3600).minusSeconds(variant.equals("near")?30*86400L:0).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC);
            var fixed6=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
            // Exact test-only native auditedAt lexical substitution; no other producer bytes changed.
            String nativeText=new String(nativeFixture,java.nio.charset.StandardCharsets.UTF_8);
            String oldNative=f.path("auditedAt").asText().substring(0,23)+"Z";
            assertEquals(1,nativeText.split(java.util.regex.Pattern.quote(oldNative),-1).length-1);
            byte[] shifted=nativeText.replace(oldNative,millis.format(anchor)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(nativeFixture.length,shifted.length);
            f.put("nativeFileSha256",FixtureRegistry.sha(shifted)).put("auditedAt",fixed6.format(anchor));
            if(variant.equals("dense")){
                // Explicit additional masked-only cap fixture, not a native capture or matching native preimage.
                f.put("nativeFileSha256",runtimeHash(db,"V058 test-only dense masked inventory "+UUID.randomUUID())).put("sampledPageCount",100).put("affectedPageCount",100);
                String root=f.at("/pages/0/pageUrlSha256").asText();var pages=f.putArray("pages");var rows=f.putArray("rows");
                for(int oi=1;oi<=100;oi++){var entry=pages.addObject().put("ordinal",oi).put("pageUrlSha256",oi==1?root:String.format("%064x",oi));rows.add(entry.deepCopy());}
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.parse(new ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(PASSAGES_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(PASSAGES_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    @Test void v058PassagesDirectOriginalRefsAndDeclaredCompletionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V058 test-only shifted masked passages retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV058Passages(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6w_elmo_article_passages_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(31,data.path("receipt").size());assertEquals(29,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertFalse(snapshot.path("receiptSummary").has("pages"));assertEquals(data.at("/receipt/auditedAt"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/auditedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6w_elmo_article_passages_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));

        String oneDay=ageSql.replace(",90,false",",1,false");
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("F-06"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v20",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(2,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_ARTICLE_PASSAGE_PAGE_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(2,4),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("elmoArticlePassageRow");}).toList();
        assertEquals(2,rows.size());assertTrue(rows.stream().allMatch(e->e.size()==2&&e.path("pageUrlSha256").asText().matches("[0-9a-f]{64}")));assertEquals(Set.of(2,4),rows.stream().map(e->e.path("ordinal").asInt()).collect(java.util.stream.Collectors.toSet()));
        for(String variant:List.of("dense","fail","pass","not_checked","near","sealed")){
            UUID id=seedV058Passages(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("F-06"),List.of(new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6w_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:variant.equals("fail")?3:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(100,prev);
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(Set.of("pass","not_checked").contains(variant)?"NO_RETAINED_ELMO_ARTICLE_PASSAGE_PAGE":"FRESH_COMPATIBLE_ELMO_ARTICLE_PASSAGES_REQUIRED"),rr.reasonCodes());}
        }


        // V20 absent passages remains NO_DATA only with compatible explicit prior source.
        UUID delivery=seedV049Delivery(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID har=seedV051Har(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID traffic=seedV053Traffic(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID passages=seedV058Passages(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var dsel=new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",delivery);
        var hsel=new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",har);
        var tsel=new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",traffic);
        var rsel=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        UUID readiness=seedV056Readiness(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var prior=new StoredImportRepository.SourceSelection("ELMO_AGENT_READINESS_OWNER",readiness);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("F-06","M-66"),List.of(prior),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_ELMO_ARTICLE_PASSAGES_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("F-06")).findFirst().orElseThrow().reasonCodes());
        var all=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("F-06","M-66","M-65","M-07","M-X8"),List.of(dsel,hsel,tsel,rsel,prior),90,List.of());
        var allRun=repo.launch(oldWs,oldProject,oldActor,all.planId(),all.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,allRun.runId())));
        for(var rr:repo.rules(oldWs,oldProject,oldActor,allRun.runId()))assertEquals("PARTIAL",rr.verdict());
        // After stripping passages, inherited V18 M-65-only still requires TRAFFIC only;
        // deeper V17/HAR and V16/DELIVERY-only restrictions remain, not unrelated legacy sources.
        String h="[{\"source\":\"ELMO_ARTICLE_PASSAGES_OWNER\",\"importId\":\""+passages+"\"},{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+readiness+"\"}";
        String trafficPart=",{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}";
        String harPart=",{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+har+"\"}";
        String deliveryPart=",{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivery+"\"}";
        String gscPart=",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"F-06\",\"M-66\"]",h+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"F-06\",\"M-66\",\"M-65\"]",h+trafficPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"F-06\",\"M-66\",\"M-65\",\"M-07\"]",h+trafficPart+harPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"F-06\",\"M-66\",\"M-65\",\"M-07\",\"M-X8\"]",h+trafficPart+harPart+deliveryPart+gscPart,HASH)));
        for(String rules:List.of("[\"M-06\"]","[\"M-65\"]","[\"F-06\",\"M-65\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"ELMO_ARTICLE_PASSAGES_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"F-06\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("F-06"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_ARTICLE_PASSAGES_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'CANONRY_TRAFFIC_ROW' ELSE 'ELMO_ARTICLE_PASSAGE_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=2 THEN 1 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6w_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'F-06','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6w_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V20 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v058PassagesStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6w_elmo_article_passages_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6w_elmo_article_passages_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6w_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6w_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    private static void seedV18BeforeV056(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID traffic=seedV053Traffic(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}]";
            archivedV18Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-65\",\"M-66\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV18Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v18",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV18Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV18Run,archivedV18Plan,oldActor,archivedV18Hash,archivedV18Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'CANONRY_TRAFFIC_EVENTS_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER'),'CANONRY_TRAFFIC_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6t_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV18Run,archivedV18Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-65','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='CANONRY_TRAFFIC_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6t_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV18Run,archivedV18Run,archivedV18Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-66','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV18Run);
        });
    }
    @Test void preV056ArchivedV18ReadinessRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV18Plan);assertEquals("stored-import-evaluator-v18",plan.evaluatorRevision());assertEquals(archivedV18Hash,plan.planHash());assertEquals(List.of("M-66"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV18Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV18Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-66")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-65")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV18Plan,archivedV18Hash,archivedV18Key,(a,b)->{throw new AssertionError("archived V18 replay must not upgrade to V19");}));
    }



    static UUID seedV056Readiness(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","fail","pass","not_checked","dense","near").contains(variant))throw new IllegalArgumentException("V056 synthetic readiness variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        String kind=Set.of("fail","pass","not_checked").contains(variant)?variant:"warn";
        String stem="/elmo-v0.8.2/synthetic-agent-readiness-"+kind;
        byte[] raw;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".masked.json")){assertNotNull(stream);raw=stream.readAllBytes();}
        if(!variant.equals("sealed")){
            byte[] nativeFixture;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".json")){assertNotNull(stream);nativeFixture=stream.readAllBytes();}
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            assertEquals(f.path("nativeFileSha256").asText(),FixtureRegistry.sha(nativeFixture));
            assertEquals(f.path("nativeFileBytes").asInt(),nativeFixture.length);
            var anchor=parsed.plusSeconds(3600).minusSeconds(variant.equals("near")?30*86400L:0).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC);
            var fixed6=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
            // Exact test-only native auditedAt lexical substitution; no other producer bytes changed.
            String nativeText=new String(nativeFixture,java.nio.charset.StandardCharsets.UTF_8);
            String oldNative=f.path("auditedAt").asText().substring(0,23)+"Z";
            assertEquals(1,nativeText.split(java.util.regex.Pattern.quote(oldNative),-1).length-1);
            byte[] shifted=nativeText.replace(oldNative,millis.format(anchor)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(nativeFixture.length,shifted.length);
            f.put("nativeFileSha256",FixtureRegistry.sha(shifted)).put("auditedAt",fixed6.format(anchor));
            if(variant.equals("dense")){
                // Explicit additional masked-only cap fixture, not a native capture or matching native preimage.
                f.put("nativeFileSha256",runtimeHash(db,"V056 test-only dense masked inventory "+UUID.randomUUID())).put("sampledPageCount",100).put("affectedPageCount",100);
                String root=f.at("/pages/0/pageUrlSha256").asText();var pages=f.putArray("pages");var rows=f.putArray("rows");
                for(int oi=1;oi<=100;oi++){var entry=pages.addObject().put("ordinal",oi).put("pageUrlSha256",oi==1?root:String.format("%064x",oi));rows.add(entry.deepCopy());}
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(new ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(READINESS_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(READINESS_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    @Test void v056ReadinessDirectOriginalRefsAndDeclaredCompletionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V056 test-only shifted masked readiness retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV056Readiness(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6v_elmo_agent_readiness_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(31,data.path("receipt").size());assertEquals(29,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertFalse(snapshot.path("receiptSummary").has("pages"));assertEquals(data.at("/receipt/auditedAt"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/auditedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6v_elmo_agent_readiness_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));

        String oneDay=ageSql.replace(",90,false",",1,false");
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AGENT_READINESS_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-66"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v19",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(2,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_AGENT_READINESS_PAGE_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(2,3),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("elmoAgentReadinessRow");}).toList();
        assertEquals(2,rows.size());assertTrue(rows.stream().allMatch(e->e.size()==2&&e.path("pageUrlSha256").asText().matches("[0-9a-f]{64}")));assertEquals(Set.of(2,3),rows.stream().map(e->e.path("ordinal").asInt()).collect(java.util.stream.Collectors.toSet()));
        for(String variant:List.of("dense","fail","pass","not_checked","near","sealed")){
            UUID id=seedV056Readiness(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-66"),List.of(new StoredImportRepository.SourceSelection("ELMO_AGENT_READINESS_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6v_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:variant.equals("fail")?2:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(100,prev);
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(Set.of("pass","not_checked").contains(variant)?"NO_RETAINED_ELMO_AGENT_READINESS_PAGE":"FRESH_COMPATIBLE_ELMO_AGENT_READINESS_REQUIRED"),rr.reasonCodes());}
        }


        // V19 absent readiness remains NO_DATA only with compatible explicit prior source.
        UUID delivery=seedV049Delivery(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID har=seedV051Har(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID traffic=seedV053Traffic(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID readiness=seedV056Readiness(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var dsel=new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",delivery);
        var hsel=new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",har);
        var tsel=new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",traffic);
        var rsel=new StoredImportRepository.SourceSelection("ELMO_AGENT_READINESS_OWNER",readiness);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-66","M-65"),List.of(tsel),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AGENT_READINESS_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("M-66")).findFirst().orElseThrow().reasonCodes());
        var all=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-66","M-65","M-07","M-X8"),List.of(dsel,hsel,tsel,rsel),90,List.of());
        var allRun=repo.launch(oldWs,oldProject,oldActor,all.planId(),all.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,allRun.runId())));
        for(var rr:repo.rules(oldWs,oldProject,oldActor,allRun.runId()))assertEquals("PARTIAL",rr.verdict());
        // After stripping readiness, inherited V18 M-65-only still requires TRAFFIC only;
        // deeper V17/HAR and V16/DELIVERY-only restrictions remain, not unrelated legacy sources.
        String h="[{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+readiness+"\"},{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}";
        String harPart=",{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+har+"\"}";
        String deliveryPart=",{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivery+"\"}";
        String gscPart=",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-66\",\"M-65\"]",h+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-66\",\"M-65\",\"M-07\"]",h+harPart+gscPart,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-66\",\"M-65\",\"M-07\",\"M-X8\"]",h+harPart+deliveryPart+gscPart,HASH)));
        for(String rules:List.of("[\"M-06\"]","[\"M-65\"]","[\"M-66\",\"M-65\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-66\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-66"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AGENT_READINESS_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'CANONRY_TRAFFIC_ROW' ELSE 'ELMO_AGENT_READINESS_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=2 THEN 1 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6v_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-66','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6v_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V19 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v056ReadinessStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6v_elmo_agent_readiness_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6v_elmo_agent_readiness_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6v_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6v_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    private static void seedV17BeforeV053(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID har=seedV051Har(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+har+"\"}]";
            archivedV17Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-07\",\"M-65\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV17Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v17",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV17Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV17Run,archivedV17Plan,oldActor,archivedV17Hash,archivedV17Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'HAR_IMAGE_RESPONSE_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='HAR_IMAGE_RESPONSE_OWNER'),'HAR_IMAGE_RESPONSE_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6s_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV17Run,archivedV17Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-07','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='HAR_IMAGE_RESPONSE_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6s_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV17Run,archivedV17Run,archivedV17Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-65','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV17Run);
        });
    }
    @Test void preV053ArchivedV17TrafficRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV17Plan);assertEquals("stored-import-evaluator-v17",plan.evaluatorRevision());assertEquals(archivedV17Hash,plan.planHash());assertEquals(List.of("M-65"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV17Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV17Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-65")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-07")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV17Plan,archivedV17Hash,archivedV17Key,(a,b)->{throw new AssertionError("archived V17 replay must not upgrade to V18");}));
    }

    private static void seedV16BeforeV051(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID delivered=seedV049Delivery(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivered+"\"}]";
            archivedV16Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-X8\",\"M-07\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV16Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v16",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV16Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV16Run,archivedV16Plan,oldActor,archivedV16Hash,archivedV16Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'LIGHTHOUSE_DELIVERY_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='LIGHTHOUSE_DELIVERY_OWNER'),'LIGHTHOUSE_DELIVERY_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6r_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV16Run,archivedV16Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-X8','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='LIGHTHOUSE_DELIVERY_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6r_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV16Run,archivedV16Run,archivedV16Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-07','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV16Run);
        });
    }
    @Test void preV051ArchivedV16HarRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV16Plan);assertEquals("stored-import-evaluator-v16",plan.evaluatorRevision());assertEquals(archivedV16Hash,plan.planHash());assertEquals(List.of("M-07"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV16Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV16Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-07")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-X8")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV16Plan,archivedV16Hash,archivedV16Key,(a,b)->{throw new AssertionError("archived V16 replay must not upgrade to V17");}));
    }

    private static void seedV15BeforeV049(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            String selected=owner.queryForObject("""
                SELECT jsonb_agg(jsonb_build_object('source',j->'source','importId',j->'importId') ORDER BY j->>'source')::text
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(p.sources) j WHERE p.id=?
                """,String.class,archivedV14Plan);
            archivedV15Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"S-12\",\"M-X8\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV15Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v15",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV15Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV15Run,archivedV15Plan,oldActor,archivedV15Hash,archivedV15Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'SERP_ADVANCED_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='SERP_ADVANCED_OWNER'),'SERP_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6q_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV15Run,archivedV15Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'S-12','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='SERP_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6q_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV15Run,archivedV15Run,archivedV15Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-X8','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV15Run);
        });
    }
    @Test void preV049ArchivedV15DeliveryRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV15Plan);assertEquals("stored-import-evaluator-v15",plan.evaluatorRevision());assertEquals(archivedV15Hash,plan.planHash());assertEquals(List.of("M-X8"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV15Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV15Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-X8")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("S-12")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV15Plan,archivedV15Hash,archivedV15Key,(a,b)->{throw new AssertionError("archived V15 replay must not upgrade to V16");}));
    }

    private static void seedV14BeforeV047(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID serp=seedV046Serp(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"SERP_ADVANCED_OWNER\",\"importId\":\""+serp+"\"}]";
            archivedV14Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"N-44\",\"S-12\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV14Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v14",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV14Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV14Run,archivedV14Plan,oldActor,archivedV14Hash,archivedV14Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'SERP_ADVANCED_OWNER',?,(SELECT j->>'normalizedSha256' FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER'),'SERP_ROW',(j->>'ordinal')::int FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6p_expected(p,'N-44')->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV14Run,serp,archivedV14Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                SELECT ?,?,?,'N-44','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='SERP_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int,s6p_resolve_groups(p,?,q)
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6p_expected(p,'N-44') AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV14Run,archivedV14Run,archivedV14Run,archivedV14Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'S-12','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV14Run);
        });
    }
    @Test void preV047ArchivedV14OrganicRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV14Plan);assertEquals("stored-import-evaluator-v14",plan.evaluatorRevision());assertEquals(archivedV14Hash,plan.planHash());assertEquals(List.of("S-12"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV14Run);
        var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV14Run);
        var row=rows.stream().filter(r->r.ruleId().equals("S-12")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("N-44")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV14Plan,archivedV14Hash,archivedV14Key,(a,b)->{throw new AssertionError("archived V14 replay must not upgrade to V15");}));
    }

    private static void seedV13BeforeV046(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            owner.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V044 Synthetic Fixture archived V13')",oldWs,archivedV13Project);
            owner.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",oldWs,archivedV13Project,archivedV13Config);
            owner.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",archivedV13Config,oldWs,archivedV13Project);
        });
        UUID imported=seedV044Fixture(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+imported+"\"}]";
            archivedV13Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-76\",\"N-44\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV13Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v13",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV13Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV13Run,archivedV13Plan,oldActor,archivedV13Hash,archivedV13Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'CANONRY',?,(SELECT normalized_sha256 FROM s3_canonry_result WHERE import_id=?),j->>'kind',(j->>'ordinal')::int FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6o_expected(p,'M-76')->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV13Run,imported,imported,archivedV13Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,canonry_issue_witness_groups)
                SELECT ?,?,?,'M-76','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind=ids.j->>'kind' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,0,s6o_resolve_groups(p,?,q)
                FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6o_expected(p,'M-76') AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV13Run,archivedV13Run,archivedV13Run,archivedV13Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'N-44','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV13Run);
        });
    }
    @Test void preV046ArchivedV13SerpRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV13Plan);assertEquals("stored-import-evaluator-v13",plan.evaluatorRevision());assertEquals(archivedV13Hash,plan.planHash());assertEquals(List.of("N-44"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV13Run);
        var row=repo.rules(oldWs,archivedV13Project,oldActor,archivedV13Run).stream().filter(r->r.ruleId().equals("N-44")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV13Plan,archivedV13Hash,archivedV13Key,(a,b)->{throw new AssertionError("archived V13 replay must not upgrade to V14");}));
    }
    private static void seedV12BeforeV044(DataSource ownerSource){
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            String selected=owner.queryForObject("SELECT jsonb_agg(jsonb_build_object('source',j->'source','importId',j->'importId'))::text FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(p.sources) j WHERE p.id=?",String.class,archivedV11Plan);
            archivedV12Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-23\",\"M-76\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,oldProject,archivedV12Plan,oldPageImport.configVersionId(),oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v12",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV12Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,oldProject,archivedV12Run,archivedV12Plan,oldActor,archivedV12Hash,archivedV12Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,browser_witness_groups)
                SELECT ?,?,?,'M-23','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources','[]',0,0,'[]' FROM (SELECT s6m_expected(p,'M-23') AS q FROM s6_stored_plan p WHERE id=?) a
                """,oldWs,oldProject,archivedV12Run,archivedV12Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-76','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,oldProject,archivedV12Run);
        });
    }
    @Test void preV044ArchivedV12CanonryRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,oldProject,oldActor,archivedV12Plan);assertEquals("stored-import-evaluator-v12",plan.evaluatorRevision());assertEquals(archivedV12Hash,plan.planHash());assertEquals(List.of("M-76"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,oldProject,oldActor,archivedV12Run);
        var row=repo.rules(oldWs,oldProject,oldActor,archivedV12Run).stream().filter(r->r.ruleId().equals("M-76")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("canonryIssueWitnessGroups"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals(run,repo.launch(oldWs,oldProject,oldActor,archivedV12Plan,archivedV12Hash,archivedV12Key,(a,b)->{throw new AssertionError("archived V12 replay must not upgrade to V13");}));
    }
    private static void seedV11BeforeV043(DataSource ownerSource)throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();
        var root=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(ru.adops.app.connector.browser.BrowserComparisonReportParserTest.fixtureBytes());
        var parsed=owner.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant();
        String observed=ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(parsed.minusSeconds(30));
        root.put("capturedStartAt",observed);root.put("capturedEndAt",observed);root.put("runSha256","8".repeat(64));
        for(var group:root.path("groups")){
            ((com.fasterxml.jackson.databind.node.ObjectNode)group).put("targetUrl","https://example.com/archive-browser-fixture");
            for(var profile:group.path("profiles")){var item=(com.fasterxml.jackson.databind.node.ObjectNode)profile;item.put("capturedAt",observed);item.put("finalUrl","https://example.com/archive-browser-fixture");}
        }
        var cfg=oldPageImport.configVersionId();
        var receipt=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(new ru.adops.app.connector.browser.BrowserComparisonReportParser.Binding(oldWs,oldProject,cfg,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,mapper.writeValueAsBytes(root));
        String receiptJson=mapper.writeValueAsString(receipt);UUID browserImport=UUID.randomUUID();
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            String previewHash=owner.queryForObject("INSERT INTO s3n_browser_comparison_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,created_by,receipt,expires_at,preview_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?::jsonb,clock_timestamp(),?) RETURNING preview_hash",String.class,oldWs,oldProject,receipt.receiptId(),cfg,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),oldActor,receiptJson,HASH);
            owner.queryForObject("INSERT INTO s3n_browser_comparison_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by,confirm_existing_report,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,true,?,?) RETURNING request_sha256",String.class,oldWs,oldProject,browserImport,receipt.receiptId(),cfg,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),previewHash,oldActor,UUID.randomUUID().toString(),HASH);
            String selected="[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"},{\"source\":\"BROWSER_COMPARISON_REPORT\",\"importId\":\""+browserImport+"\"}]";
            archivedV11Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-18\",\"M-23\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,oldProject,archivedV11Plan,oldPageImport.configVersionId(),oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v11",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV11Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,oldProject,archivedV11Run,archivedV11Plan,oldActor,archivedV11Hash,archivedV11Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'BROWSER_COMPARISON_REPORT',?,?,'BROWSER_PROFILE',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6m_expected(p,'M-18')->'refs') j WHERE p.id=?
                """,oldWs,oldProject,archivedV11Run,browserImport,receipt.normalizedSha256(),archivedV11Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,browser_witness_groups)
                SELECT ?,?,?,'M-18','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                (SELECT coalesce(jsonb_agg(e.id ORDER BY (j->>'ordinal')::int),'[]'::jsonb) FROM jsonb_array_elements(q->'refs') j JOIN s6_stored_evidence e ON e.ordinal=(j->>'ordinal')::int AND e.run_id=? AND e.workspace_id=? AND e.project_id=? AND e.source='BROWSER_COMPARISON_REPORT'),
                (q->>'matched')::int,(q->>'omitted')::int,s6m_resolve_groups(p,?,q)
                FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6m_expected(p,'M-18') AS q) x WHERE p.id=?
                """,oldWs,oldProject,archivedV11Run,archivedV11Run,oldWs,oldProject,archivedV11Run,archivedV11Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-23','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,oldProject,archivedV11Run);
        });
    }
    @Test void preV043M23UnsupportedArchivedV11RemainsExact(){
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(runtimeSource));
        var plan=stored.getPlan(oldWs,oldProject,oldActor,archivedV11Plan);
        assertEquals(archivedV11Hash,plan.planHash());assertEquals("stored-import-evaluator-v11",plan.evaluatorRevision());
        assertEquals(List.of("M-23"),plan.unsupportedRuleIds());
        var run=stored.getRun(oldWs,oldProject,oldActor,archivedV11Run);
        var row=stored.rules(oldWs,oldProject,oldActor,archivedV11Run).stream().filter(r->r.ruleId().equals("M-23")).findFirst().orElseThrow();
        assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());assertEquals(0,row.matchedEvidenceCount());
        var mapper=new ObjectMapper().findAndRegisterModules();
        com.fasterxml.jackson.databind.JsonNode oldRule=mapper.valueToTree(row);assertEquals(9,oldRule.size());assertFalse(oldRule.has("browserWitnessGroups"));assertFalse(oldRule.has("authorizesMetricPass"));
        var m18=stored.rules(oldWs,oldProject,oldActor,archivedV11Run).stream().filter(r->r.ruleId().equals("M-18")).findFirst().orElseThrow();
        assertEquals("PARTIAL",m18.verdict());assertEquals(1,m18.matchedEvidenceCount());
        assertEquals(run,stored.launch(oldWs,oldProject,oldActor,archivedV11Plan,archivedV11Hash,archivedV11Key,(a,d)->{throw new AssertionError("archived V11 replay must not upgrade to V12");}));
    }
    private static void seedV1BeforeV019(DataSource ownerSource)throws Exception{
        oldActor=principal(ISSUER,"old-v1-owner");provision(oldWs,oldActor,"OWNER","Before V019");
        UUID cfg=UUID.randomUUID();var manager=new DataSourceTransactionManager(ownerSource);var t=new TransactionTemplate(manager);t.executeWithoutResult(x->{owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());owner.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V018 existing project')",oldWs,oldProject);owner.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",oldWs,oldProject,cfg);owner.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,oldWs,oldProject);});
        var mapper=new ObjectMapper().findAndRegisterModules();var imports=new CrawlSeoImportRepository(owner,mapper,manager);
        var b=new CrawlSeoConnector.Binding(oldWs,oldProject,UUID.randomUUID(),URI.create("https://provider.example.com"),"lab-ref",CrawlSeoConnector.VERSION,"site1","example.com");
        var queued=imports.create(b,HASH,oldActor,"crawl1",UUID.randomUUID().toString(),cfg,b.siteId(),b.expectedDomain(),HASH);var claim=imports.claim(b,HASH).orElseThrow();var intent=imports.reserveRead(claim,b,HASH);
        var at=java.time.Instant.now().minusSeconds(1);var receipt=new CrawlSeoConnector.Receipt(oldWs,oldProject,b.connectorId(),queued.id(),CrawlSeoConnector.VERSION,CrawlSeoConnector.REVISION,b.siteId(),"crawl1",b.origin().resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=500"),java.time.Instant.now(),at.minusSeconds(10),at,1,1,80,1,Map.of(CrawlSeoConnector.Severity.CRITICAL,0L,CrawlSeoConnector.Severity.WARNING,1L,CrawlSeoConnector.Severity.INFO,0L),0,null,500,CrawlSeoConnector.Coverage.COMPLETE_VISIBLE_ISSUE_LIST,List.of(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.REDIRECT,HASH,true)),HASH,123);assertTrue(imports.complete(claim,intent.intentId(),b,HASH,receipt));
        var stored=new StoredImportRepository(owner,mapper,manager);oldPlan=stored.createPlan(oldWs,oldProject,oldActor,cfg,"2026-12-23-v1",List.of("M-05","M-X7"),List.of(new StoredImportRepository.SourceSelection("CRAWLSEO",queued.id())),90,List.of());assertEquals("stored-import-evaluator-v1",oldPlan.evaluatorRevision());assertEquals(List.of("M-X7"),oldPlan.unsupportedRuleIds());
        oldKey=UUID.randomUUID().toString();oldRun=stored.launch(oldWs,oldProject,oldActor,oldPlan.planId(),oldPlan.planHash(),oldKey,(a,d)->List.of(new StoredImportRepository.Outcome("M-05","COMPLETED","PARTIAL",false,List.of("REDIRECT_HINT"),List.of(),List.of(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",1)),1,0),new StoredImportRepository.Outcome("M-X7","SKIPPED","NO_DATA",false,List.of("RULE_UNSUPPORTED"),List.of(),List.of(),0,0)));
    }
    @Test void preV019V1HistoryHashAndReplayUnchanged(){
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(runtimeSource));
        assertEquals(oldPlan,stored.getPlan(oldWs,oldProject,oldActor,oldPlan.planId()));assertEquals(oldRun,stored.getRun(oldWs,oldProject,oldActor,oldRun.runId()));
        assertEquals(oldRun,stored.launch(oldWs,oldProject,oldActor,oldPlan.planId(),oldPlan.planHash(),oldKey,(a,d)->{throw new AssertionError("V018 historical replay cannot reevaluate");}));assertEquals("SKIPPED",stored.rules(oldWs,oldProject,oldActor,oldRun.runId()).stream().filter(r->r.ruleId().equals("M-X7")).findFirst().orElseThrow().status());
    }
    private static void seedPageBeforeV020(DataSource ownerSource){
        var manager=new DataSourceTransactionManager(ownerSource);var t=new TransactionTemplate(manager);UUID cfg=t.execute(x->{owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());return owner.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,oldWs,oldProject);});
        var repo=new GscPageImportRepository(owner,new ObjectMapper(),manager);var parser=new ru.adops.app.connector.gsc.GscPageCsvParser(new ru.adops.app.connector.gsc.GscPageCsvParser.Binding(oldWs,oldProject,cfg,"example.com"),java.time.Clock.systemUTC());
        var date=java.time.LocalDate.now(java.time.ZoneId.of("America/Los_Angeles")).minusDays(7);var meta=new ru.adops.app.connector.gsc.GscPageCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,null,true,ru.adops.app.connector.gsc.GscPageCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscPageCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscPageCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscPageCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscPageCsvParser.Mapping(0,1,2,3,4));
        oldPagePreview=repo.preview(oldWs,oldProject,oldActor,cfg,"example.com",parser.parse(UUID.randomUUID(),meta,"URL,Clicks,Impressions,CTR,Position\nhttps://example.com/old,1,10,10%,4\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));oldPageKey=UUID.randomUUID().toString();oldPageImport=repo.confirm(oldWs,oldProject,oldActor,oldPagePreview.previewId(),oldPagePreview.previewHash(),oldPageKey);
    }
    @Test void preV020PageHistoryUnchangedAndCannotBeReadAsQuery(){
        var manager=new DataSourceTransactionManager(runtimeSource);var page=new GscPageImportRepository(runtime,new ObjectMapper(),manager);var query=new GscQueryImportRepository(runtime,new ObjectMapper(),manager);
        assertEquals(oldPagePreview,page.getPreview(oldWs,oldProject,oldActor,oldPagePreview.previewId()));assertEquals(oldPageImport,page.getImport(oldWs,oldProject,oldActor,oldPageImport.importId()));assertEquals(oldPageImport,page.confirm(oldWs,oldProject,oldActor,oldPagePreview.previewId(),oldPagePreview.previewHash(),oldPageKey));
        assertEquals(404,assertThrows(GscQueryImportRepository.Problem.class,()->query.getImport(oldWs,oldProject,oldActor,oldPageImport.importId())).status());var history=query.listImports(oldWs,oldProject,oldActor);assertEquals(1,history.total());assertEquals(List.of(oldQueryImport.importId()),history.items().stream().map(GscQueryImportRepository.Import::importId).toList());
    }
    private static void seedQueryBeforeV021(DataSource ownerSource){
        var manager=new DataSourceTransactionManager(ownerSource);var t=new TransactionTemplate(manager);UUID cfg=t.execute(x->{owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());return owner.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,oldWs,oldProject);});
        var repo=new GscQueryImportRepository(owner,new ObjectMapper(),manager);var parser=new ru.adops.app.connector.gsc.GscQueryCsvParser(new ru.adops.app.connector.gsc.GscQueryCsvParser.Binding(oldWs,oldProject,cfg,"example.com"),java.time.Clock.systemUTC());
        var date=java.time.LocalDate.now(java.time.ZoneId.of("America/Los_Angeles")).minusDays(7);var meta=new ru.adops.app.connector.gsc.GscQueryCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,true,ru.adops.app.connector.gsc.GscQueryCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscQueryCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscQueryCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscQueryCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscQueryCsvParser.Mapping(0,1,2,3,4));
        oldQueryPreview=repo.preview(oldWs,oldProject,oldActor,cfg,"example.com",parser.parse(UUID.randomUUID(),meta,"Query,Clicks,Impressions,CTR,Position\nhistoric synthetic query,1,10,10%,4\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));oldQueryKey=UUID.randomUUID().toString();oldQueryImport=repo.confirm(oldWs,oldProject,oldActor,oldQueryPreview.previewId(),oldQueryPreview.previewHash(),oldQueryKey);
    }
    @Test void preV021QueryHistoryUnchangedAndCannotBeReadAsGa4(){
        var manager=new DataSourceTransactionManager(runtimeSource);var query=new GscQueryImportRepository(runtime,new ObjectMapper(),manager);var ga4=new Ga4LandingImportRepository(runtime,new ObjectMapper(),manager);
        assertEquals(oldQueryPreview,query.getPreview(oldWs,oldProject,oldActor,oldQueryPreview.previewId()));assertEquals(oldQueryImport,query.getImport(oldWs,oldProject,oldActor,oldQueryImport.importId()));assertEquals(oldQueryImport,query.confirm(oldWs,oldProject,oldActor,oldQueryPreview.previewId(),oldQueryPreview.previewHash(),oldQueryKey));
        assertEquals(404,assertThrows(Ga4LandingImportRepository.Problem.class,()->ga4.getImport(oldWs,oldProject,oldActor,oldQueryImport.importId())).status());assertEquals(0,ga4.listImports(oldWs,oldProject,oldActor).total());
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    private static Connection setOwner(Connection c)throws SQLException{try(Statement s=c.createStatement()){s.execute("SET ROLE adops_owner");return c;}catch(SQLException e){c.close();throw e;}}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
    private static String read(String name)throws Exception{return Files.readString(scripts.resolve(name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static String principal(String issuer,String sub)throws Exception{byte[] a=issuer.getBytes(StandardCharsets.UTF_8),b=sub.getBytes(StandardCharsets.UTF_8);ByteBuffer input=ByteBuffer.allocate(8+a.length+b.length);input.putInt(a.length).put(a).putInt(b.length).put(b);return "oidc:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.array()));}
    private static String literal(String s){return "'"+s.replace("'","''")+"'";}
    private static void provision(UUID ws,String p,String role,String name)throws Exception{String sql=read("preprovision.sql").replace(" :'workspace_id'", " "+literal(ws.toString())).replace(" :'principal'"," "+literal(p)).replace(" :'role'"," "+literal(role)).replace(" :'workspace_name'"," "+literal(name)).replace("\\gset",";");execute(migratorSource,sql);}
    private static void provision(UUID ws,String p,String role,String name,boolean create)throws Exception{if(create){provision(ws,principal("https://issuer.example.com/","another-owner"),"OWNER",name);provision(ws,p,role,"");}else provision(ws,p,role,name);}
    private static <T>T in(UUID ws,Supplier<T> operation){return tx.execute(t->{runtime.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    @Test void rolesAndOwnershipNoRuntimeDdlOrMembershipMutation(){
        new StagingDatabaseRoleGuard(runtime).verify();
        assertEquals("adops_runtime",runtime.queryForObject("SELECT current_user",String.class));assertEquals("adops_runtime",runtime.queryForObject("SELECT session_user",String.class));
        assertTrue(runtime.queryForObject("SELECT rolcanlogin AND NOT rolsuper AND NOT rolbypassrls AND NOT rolcreatedb AND NOT rolcreaterole AND NOT rolinherit AND NOT rolreplication FROM pg_roles WHERE rolname=current_user",Boolean.class));
        assertFalse(runtime.queryForObject("SELECT pg_has_role(current_user,'adops_owner','MEMBER')",Boolean.class));assertFalse(runtime.queryForObject("SELECT has_schema_privilege(current_user,'public','CREATE') OR has_database_privilege(current_user,current_database(),'CREATE,TEMP')",Boolean.class));
        assertEquals(0,runtime.queryForObject("SELECT count(*)::int FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_roles r ON r.oid=c.relowner WHERE n.nspname='public' AND c.relkind='r' AND r.rolname<>'adops_owner'",Integer.class));
        assertEquals(0,runtime.queryForObject("SELECT count(*)::int FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p') AND c.relname ~ '^s[1236]_' AND (NOT c.relrowsecurity OR NOT c.relforcerowsecurity)",Integer.class));assertEquals(68,runtime.queryForObject("SELECT count(*)::int FROM flyway_schema_history WHERE success AND version IS NOT NULL",Integer.class));
        assertEquals(java.util.stream.IntStream.rangeClosed(1,69).filter(v->v!=14).boxed().toList(),runtime.queryForList("SELECT CAST(version AS int) FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY CAST(version AS int)",Integer.class));
        for(String sql:List.of("CREATE TABLE public.forbidden(id int)","CREATE TEMP TABLE forbidden(id int)","CREATE SCHEMA forbidden","CREATE ROLE forbidden","SET ROLE adops_owner","ALTER TABLE s1_workspace DISABLE ROW LEVEL SECURITY","TRUNCATE s1_workspace","DELETE FROM catalog_rule","INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('bad','"+HASH+"',184)"))assertThrows(DataAccessException.class,()->runtime.execute(sql),sql);
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'OWNER')",ws1,"oidc:"+HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s1_member SET role='OWNER' WHERE principal=?",principal)));
        assertEquals(ws1,in(ws1,()->runtime.queryForObject("SELECT workspace_id FROM s1_workspace WHERE workspace_id=? FOR UPDATE",UUID.class,ws1)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s1_workspace SET workspace_id=workspace_id WHERE workspace_id=?",ws1)));
    }
    @Test void exactOidcPreprovisionNoEmailOrImplicitRoleChange()throws Exception{
        var process=new ProcessBuilder("python3",scripts.resolve("preprovision_oidc.py").toAbsolutePath().toString(),"--workspace",ws1.toString(),"--role","OWNER","--hash-only").redirectErrorStream(true).start();try(var input=process.getOutputStream()){input.write(new ObjectMapper().writeValueAsBytes(Map.of("issuer",ISSUER,"sub",SUB)));}String out=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();assertEquals(0,process.waitFor());assertEquals(principal,out);assertFalse(out.contains(SUB));assertNotEquals(principal,principal(ISSUER.substring(0,ISSUER.length()-1),SUB));assertNotEquals(principal,principal(ISSUER,SUB.toLowerCase(Locale.ROOT)));
        provision(ws1,principal,"OWNER","");assertThrows(SQLException.class,()->provision(ws1,principal,"VIEWER",""));assertEquals("OWNER",in(ws1,()->runtime.queryForObject("SELECT role FROM s1_member WHERE principal=?",String.class,principal)));assertEquals("VIEWER",in(ws2,()->runtime.queryForObject("SELECT role FROM s1_member WHERE principal=?",String.class,principal)));
    }
    @Test void tenantAndPoolContextIsolation(){assertEquals(0,runtime.queryForObject("SELECT count(*)::int FROM s1_workspace",Integer.class));assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s1_workspace",Integer.class)));assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s1_workspace WHERE workspace_id=?",Integer.class,ws2)));assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Foreign')",ws2,UUID.randomUUID())));
        HikariConfig config=new HikariConfig();config.setJdbcUrl(stageUrl);config.setUsername("adops_runtime");config.setPassword(PASSWORD);config.setMaximumPoolSize(1);config.setMinimumIdle(0);try(var pool=new HikariDataSource(config)){JdbcTemplate pooled=new JdbcTemplate(pool);var t=new TransactionTemplate(new DataSourceTransactionManager(pool));Integer first=t.execute(x->{pooled.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws1.toString());return pooled.queryForObject("SELECT count(*)::int FROM s1_workspace",Integer.class);});assertEquals(1,first);assertEquals(0,pooled.queryForObject("SELECT count(*)::int FROM s1_workspace",Integer.class));UUID second=t.execute(x->{pooled.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws2.toString());return pooled.queryForObject("SELECT workspace_id FROM s1_workspace",UUID.class);});assertEquals(ws2,second);assertEquals(0,pooled.queryForObject("SELECT count(*)::int FROM s1_workspace",Integer.class));}
    }
    @Test void actualRepositoriesWorkWithoutBroadMutablePrivileges(){UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var scopes=new DomainScopeRepository(runtime,new ObjectMapper());var claim=in(ws1,()->scopes.createClaim(ws1,project,principal,"example.com"));var scope=in(ws1,()->scopes.createScope(ws1,project,principal,List.of(new DomainScopeRepository.Target("https://example.com/",claim.id(),null))));assertNotNull(scope);assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s2_domain_claim SET id=id WHERE id=?",claim.id())));
        var controlled=new ControlledTxtVerificationRepository(runtime,manager);String intent=UUID.randomUUID().toString();var attempt=controlled.reserve(ws1,project,claim.id(),principal,intent,new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"lab","v1"));assertNotNull(attempt);in(ws1,()->scopes.revoke(ws1,project,claim.id(),principal));assertEquals(Decision.REVOKED,controlled.recoverExpired(ws1,project,claim.id(),principal,intent).orElseThrow().decision());
        var imports=new CrawlSeoImportRepository(runtime,new ObjectMapper(),manager);var binding=new CrawlSeoConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://provider.example.com"),"lab-ref",CrawlSeoConnector.VERSION,"site1","example.com");var run=imports.create(binding,HASH,principal,"crawl1",UUID.randomUUID().toString(),config,binding.siteId(),binding.expectedDomain(),HASH);assertEquals("QUEUED",run.status());assertEquals("CANCELLED",imports.cancel(ws1,project,run.id(),principal).status());
    }
    // Deterministic half-microsecond tie: JDBC half-up and SQL text cast half-even disagree at this exact timestamp.
    private static java.time.Instant halfMicroFixture(java.time.Instant now){
        var half=now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if((half.getNano()/1000)%2!=0)half=half.minusNanos(1000);
        return half.minusNanos(2000).plusNanos(500);
    }
    @Test void openseoV015RuntimePrivilegesAndScopedDurableWrites(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'OpenSEO Stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var repo=new OpenSeoImportRepository(runtime,new ObjectMapper(),manager);
        var b=new ru.adops.app.connector.openseo.OpenSeoConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://openseo.internal:8443"),URI.create("https://dashboard.internal:9443"),"lab-ref",ru.adops.app.connector.openseo.OpenSeoConnector.VERSION,"project1","example.com");
        var queued=repo.create(b,HASH,principal,"audit1",UUID.randomUUID().toString(),config,b.providerProjectId(),b.expectedDomain(),HASH);
        var claim=repo.claim(b,HASH).orElseThrow();
        // Internal test fixture only, no staging gate activation/network. Durable repository runs under exact restricted runtime role.
        var connector=new ru.adops.app.connector.openseo.OpenSeoConnector(b,request->{
            var intent=repo.reserveRead(claim,b,HASH,request);assertTrue(intent.allowed());assertTrue(intent.newlyIssued());
            var original=ru.adops.app.connector.openseo.OpenSeoWorkflowFixture.response(request);
            var reply=new ru.adops.app.connector.openseo.OpenSeoConnector.Reply(original.httpStatus(),original.mediaType(),original.contentEncoding(),original.rawJsonRpc(),halfMicroFixture(original.fetchedAt()));
            assertTrue(repo.completeRead(claim,intent.intentId(),b,HASH,"COMPLETE",FixtureRegistry.sha(reply.rawJsonRpc()),reply.rawJsonRpc().length,reply.fetchedAt()));
            assertEquals(reply.fetchedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS),in(ws1,()->runtime.queryForObject("SELECT observed_at FROM s3_openseo_response WHERE intent_id=?",java.time.OffsetDateTime.class,intent.intentId()).toInstant()));return reply;
        },java.time.Clock.systemUTC());
        var receipt=connector.importCompletedExisting(new ru.adops.app.connector.openseo.OpenSeoConnector.Request(ws1,project,b.connectorId(),queued.id(),"audit1"));
        assertTrue(repo.finish(claim,b,HASH,receipt));assertEquals("COMPLETED",repo.get(ws1,project,queued.id(),principal).orElseThrow().run().status());
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),manager);
        var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-05"),List.of(new StoredImportRepository.SourceSelection("OPENSEO",queued.id())),90,List.of());
        assertEquals("AUDIT_COMPLETED",plan.sources().getFirst().ageBasis());assertNotNull(plan.sources().getFirst().observationAt());

        assertEquals(4,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_openseo_intent WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(4,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_openseo_response WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_openseo_result WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_openseo_import WHERE id=?",Integer.class,queued.id())));
        assertEquals(0,runtime.queryForObject("SELECT count(*)::int FROM s3_openseo_import",Integer.class));
        for(String sql:List.of("ALTER TABLE s3_openseo_import DISABLE ROW LEVEL SECURITY","TRUNCATE s3_openseo_result","DELETE FROM s3_openseo_import","UPDATE s3_openseo_import SET expected_domain='other.invalid'","UPDATE s3_openseo_intent SET page=2","UPDATE s3_openseo_response SET raw_response_bytes=0","UPDATE s3_openseo_result SET authorizes_metric_pass=true"))
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(sql)),sql);
    }
    @Test void elmoV016RuntimePrivilegesAndScopedDurableWrites(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Elmo Stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var repo=new ElmoImportRepository(runtime,new ObjectMapper(),manager);
        var b=new ru.adops.app.connector.elmo.ElmoConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://elmo.internal:8443"),"lab-ref",ru.adops.app.connector.elmo.ElmoConnector.VERSION,"org1","brand1",ru.adops.app.connector.elmo.ElmoWorkflowFixture.promptId(),"example.com");
        var queued=repo.create(b,HASH,principal,ru.adops.app.connector.elmo.ElmoWorkflowFixture.runId(),UUID.randomUUID().toString(),config,b.providerOrganizationId(),b.providerBrandId(),b.providerPromptId(),b.expectedDomain(),HASH);
        var claim=repo.claim(b,HASH).orElseThrow();
        // Internal test fixture only, no staging gate activation/network. Durable repository runs under exact restricted runtime role.
        var providerObserved=java.time.Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).plusNanos(123456789L);
        var connector=new ru.adops.app.connector.elmo.ElmoConnector(b,request->{
            var intent=repo.reserveRead(claim,b,HASH,request);assertTrue(intent.allowed());assertTrue(intent.newlyIssued());
            var original=ru.adops.app.connector.elmo.ElmoWorkflowFixture.response(request);
            byte[] body=original.body();
            if(request.endpoint()==ru.adops.app.connector.elmo.ElmoConnector.Endpoint.RUN)
                body=new String(body,StandardCharsets.UTF_8).replace("2026-12-22T12:00:00Z",providerObserved.toString()).getBytes(StandardCharsets.UTF_8);
            var reply=new ru.adops.app.connector.elmo.ElmoConnector.Reply(original.status(),original.mediaType(),original.contentEncoding(),body,halfMicroFixture(original.fetchedAt()));
            assertTrue(repo.completeRead(claim,intent.intentId(),b,HASH,"COMPLETE",FixtureRegistry.sha(reply.body()),reply.body().length,reply.fetchedAt()));
            assertEquals(reply.fetchedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS),in(ws1,()->runtime.queryForObject("SELECT observed_at FROM s3_elmo_response WHERE intent_id=?",java.time.OffsetDateTime.class,intent.intentId()).toInstant()));return reply;
        },java.time.Clock.systemUTC());
        var receipt=connector.importExisting(new ru.adops.app.connector.elmo.ElmoConnector.Request(ws1,project,b.connectorId(),queued.id(),ru.adops.app.connector.elmo.ElmoWorkflowFixture.runId()));
        assertTrue(repo.finish(claim,b,HASH,receipt));assertEquals("COMPLETED",repo.get(ws1,project,queued.id(),principal).orElseThrow().run().status());
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),manager);
        var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-05"),List.of(new StoredImportRepository.SourceSelection("ELMO",queued.id())),90,List.of());
        assertEquals("ELMO_RUN",plan.sources().getFirst().ageBasis());assertNotNull(plan.sources().getFirst().observationAt());
        assertEquals(providerObserved,receipt.observation().observedAt());
        assertEquals(123456789,receipt.observation().observedAt().getNano());
        assertEquals(123457000,plan.sources().getFirst().observationAt().getNano());
        // V040 uses the same durable receipt, not any new provider call or mutable connector gate.
        var leader=receipt.observation().competitorsMentionedSha256().getFirst();
        var policy="{\"ruleId\":\"F-17\",\"leaderNameSha256\":[\""+leader+"\"]}";
        var selected="[{\"source\":\"ELMO\",\"importId\":\""+queued.id()+"\"}]";
        var v10Plan=UUID.randomUUID();
        var planSql="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,elmo_leader_policy,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',?::jsonb,clock_timestamp(),?) RETURNING plan_hash";
        var v10Hash=in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,v10Plan,config,principal,"[\"F-17\",\"M-V3\"]",selected,policy,HASH));
        assertEquals("stored-import-evaluator-v10",in(ws1,()->runtime.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,v10Plan)));
        assertEquals("stored-import-evaluator-v4",in(ws1,()->runtime.queryForObject("SELECT s6l_prior_revision(p) FROM s6_stored_plan p WHERE id=?",String.class,v10Plan)));
        var expected=in(ws1,()->runtime.queryForMap("SELECT s6l_expected(p,'F-17')->>'verdict' AS verdict,s6l_expected(p,'F-17')->>'matched' AS matched FROM s6_stored_plan p WHERE id=?",v10Plan));
        assertEquals("PARTIAL",expected.get("verdict"));assertEquals("1",expected.get("matched"));
        assertEquals("PARTIAL",in(ws1,()->runtime.queryForObject("SELECT s6d_expected(p,'M-V3')->>'verdict' FROM s6_stored_plan p WHERE id=?",String.class,v10Plan)));
        for(String invalid:List.of("null","{}",policy.replace(leader,leader+"x"),policy.replace(leader,leader+"\",\""+leader))){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"F-17\"]",selected,invalid,HASH)));
        }
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"M-V3\"]",selected,policy,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"F-17\"]",selected,null,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"F-17\"]","[]",policy,HASH)));
        assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject("SELECT s6l_elmo_source_data(?,?,?,?,clock_timestamp(),90,false)::text",String.class,ws1,project,config,queued.id())));
        var resultSql="INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count) SELECT ?,?,?,?,'2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',jsonb_build_array(?::text),(q->>'matched')::int,(q->>'omitted')::int FROM (SELECT CASE WHEN ?='F-17' THEN s6l_expected(p,'F-17') ELSE s6d_expected(p,'M-V3') END AS q FROM s6_stored_plan p WHERE id=?) t";
        var runSql="INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())";
        var runId=UUID.randomUUID();var evId=UUID.randomUUID();
        assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update(runSql,ws1,project,runId,v10Plan,principal,v10Hash,UUID.randomUUID().toString(),HASH);
            runtime.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count) VALUES(?,?,?,'F-17','2026-12-23-v1','COMPLETED','NO_DATA',false,'[\"NO_ELIGIBLE_RETAINED_CO_OCCURRENCE\"]','[]','[]',0,0)",ws1,project,runId);
            return true;
        }));
        in(ws1,()->{
            runtime.update(runSql,ws1,project,runId,v10Plan,principal,v10Hash,UUID.randomUUID().toString(),HASH);
            runtime.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) SELECT ?,?,?,?,'ELMO',?,sources->0->>'normalizedSha256','OBSERVATION',NULL FROM s6_stored_plan WHERE id=?",ws1,project,runId,evId,queued.id(),v10Plan);
            assertEquals(1,runtime.update(resultSql,ws1,project,runId,"F-17",evId.toString(),"F-17",v10Plan));
            assertEquals(1,runtime.update(resultSql,ws1,project,runId,"M-V3",evId.toString(),"M-V3",v10Plan));
            return true;
        });
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,runId)));
        assertEquals(2,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_rule_result WHERE run_id=? AND jsonb_exists(evidence_ids,?::text)",Integer.class,runId,evId.toString())));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s6_stored_plan SET elmo_leader_policy='null' WHERE id=?",v10Plan)));

        // V11 no-browser retains actual positive shared ELMO V10/F17 + V4/M-V3 witness.
        UUID v11ElmoPlan=UUID.randomUUID();
        String v11ElmoHash=in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,v11ElmoPlan,config,principal,"[\"M-18\",\"F-17\",\"M-V3\"]",selected,policy,HASH));
        assertEquals("stored-import-evaluator-v11",in(ws1,()->runtime.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,v11ElmoPlan)));
        assertEquals("stored-import-evaluator-v10",in(ws1,()->runtime.queryForObject("SELECT s6m_prior_revision(p) FROM s6_stored_plan p WHERE id=?",String.class,v11ElmoPlan)));
        assertEquals("PARTIAL",in(ws1,()->runtime.queryForObject("SELECT s6l_expected(p,'F-17')->>'verdict' FROM s6_stored_plan p WHERE id=?",String.class,v11ElmoPlan)));
        UUID v11ElmoRun=UUID.randomUUID(),v11ElmoRef=UUID.randomUUID();
        in(ws1,()->{
            runtime.update(runSql,ws1,project,v11ElmoRun,v11ElmoPlan,principal,v11ElmoHash,UUID.randomUUID().toString(),HASH);
            runtime.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) SELECT ?,?,?,?,'ELMO',?,sources->0->>'normalizedSha256','OBSERVATION',NULL FROM s6_stored_plan WHERE id=?",ws1,project,v11ElmoRun,v11ElmoRef,queued.id(),v11ElmoPlan);
            assertEquals(1,runtime.update(resultSql,ws1,project,v11ElmoRun,"F-17",v11ElmoRef.toString(),"F-17",v11ElmoPlan));
            assertEquals(1,runtime.update(resultSql,ws1,project,v11ElmoRun,"M-V3",v11ElmoRef.toString(),"M-V3",v11ElmoPlan));
            assertEquals(1,runtime.update("""
              INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,browser_witness_groups)
              SELECT ?,?,?,'M-18','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources','[]',0,0,'[]' FROM (SELECT s6m_expected(p,'M-18') AS q FROM s6_stored_plan p WHERE id=?) t
              """,ws1,project,v11ElmoRun,v11ElmoPlan));
            return true;
        });
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,v11ElmoRun)));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,v11ElmoRun)));
        assertEquals(2,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_rule_result WHERE run_id=? AND jsonb_exists(evidence_ids,?::text)",Integer.class,v11ElmoRun,v11ElmoRef.toString())));
        // New config cannot admit an old source, but historical proof still binds exact old config/receipt.
        UUID nextConfig=UUID.randomUUID();
        in(ws1,()->{
            runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,nextConfig);
            runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",nextConfig,ws1,project);return true;
        });
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(planSql,String.class,ws1,project,UUID.randomUUID(),nextConfig,principal,"[\"F-17\"]",selected,policy,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6l_elmo_source_data(?,?,?,?,clock_timestamp(),90,true)::text",String.class,ws1,project,config,queued.id())));
        assertEquals("PARTIAL",in(ws1,()->runtime.queryForObject("SELECT s6l_expected(p,'F-17')->>'verdict' FROM s6_stored_plan p WHERE id=?",String.class,v10Plan)));
        // Inject impossible *rehashed* receipts inside a disposable owner transaction.
        // On expected rejection the entire DDL/data mutation is rolled back; original frozen receipt remains.
        var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        var futureNs=receipt.sources().get(2).fetchedAt().plusNanos(1).toString();
        for(var bad:List.of(Map.entry("observedAt",futureNs),Map.entry("answerSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))){
            var invalid=assertThrows(DataAccessException.class,()->ownerTx.executeWithoutResult(st->{
                owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws1.toString());
                owner.execute("ALTER TABLE s3_elmo_result DISABLE TRIGGER s3d_immutable");
                assertEquals(1,owner.update("""
                    WITH changed AS (
                      SELECT jsonb_set(jsonb_set(receipt,ARRAY['observation',?],to_jsonb(?::text)),
                         '{observation,ageSeconds}',CASE WHEN ?='observedAt' THEN '0'::jsonb ELSE receipt#>'{observation,ageSeconds}' END) AS q,binding_sha256
                      FROM s3_elmo_result WHERE workspace_id=? AND import_id=?
                    )
                    UPDATE s3_elmo_result r SET receipt=x.q,normalized_sha256=encode(sha256(convert_to(jsonb_build_object('bindingSha256',x.binding_sha256,'receipt',x.q,'authorizesMetricPass',false)::text,'UTF8')),'hex')
                    FROM changed x WHERE r.workspace_id=? AND r.import_id=?
                    """,bad.getKey(),bad.getValue(),bad.getKey(),ws1,queued.id(),ws1,queued.id()));
                owner.queryForObject("SELECT s6l_elmo_source_data(?,?,?,?,clock_timestamp(),90,false)::text",String.class,ws1,project,config,queued.id());
            }));
            assertTrue(invalid.getMostSpecificCause().getMessage().contains("INVALID_STORED_SOURCE"));
        }
        assertEquals("PARTIAL",in(ws1,()->runtime.queryForObject("SELECT s6l_expected(p,'F-17')->>'verdict' FROM s6_stored_plan p WHERE id=?",String.class,v10Plan)));
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,v11ElmoRun)));




        assertEquals(4,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_intent WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(4,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_response WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_result WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_import WHERE id=?",Integer.class,queued.id())));
        assertEquals(0,runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_import",Integer.class));
        for(String sql:List.of("ALTER TABLE s3_elmo_import DISABLE ROW LEVEL SECURITY","TRUNCATE s3_elmo_result","DELETE FROM s3_elmo_import","UPDATE s3_elmo_import SET expected_domain='other.invalid'","UPDATE s3_elmo_intent SET sequence=2","UPDATE s3_elmo_response SET raw_response_bytes=0","UPDATE s3_elmo_result SET authorizes_metric_pass=true"))
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(sql)),sql);
    }
    @Test void canonryV017PlanBindsOldestObservationFromCompletedReceipt(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Canonry Stored stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var repo=new CanonryImportRepository(runtime,new ObjectMapper(),manager);
        var b=new ru.adops.app.connector.canonry.CanonryConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"lab-ref",ru.adops.app.connector.canonry.CanonryConnector.VERSION,"site1","provider-project","example.com");
        var queued=repo.create(b,HASH,principal,"run1",UUID.randomUUID().toString(),config,b.providerProjectId(),b.providerProjectName(),b.expectedDomain(),HASH);var claim=repo.claim(b,HASH).orElseThrow();
        var connector=new ru.adops.app.connector.canonry.CanonryConnector(b,request->{var intent=repo.reserveRead(claim,b,HASH,request);assertTrue(intent.allowed());var reply=ru.adops.app.connector.canonry.CanonryWorkflowFixture.response(request);assertTrue(repo.completeRead(claim,intent.intentId(),b,HASH,"COMPLETE",FixtureRegistry.sha(reply.body()),reply.body().length,java.time.Instant.now()));return reply;},java.time.Clock.systemUTC());
        var receipt=connector.importExisting(new ru.adops.app.connector.canonry.CanonryConnector.Request(ws1,project,b.connectorId(),queued.id(),"run1"));assertTrue(repo.finish(claim,b,HASH,receipt));
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),manager);var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-05"),List.of(new StoredImportRepository.SourceSelection("CANONRY",queued.id())),90,List.of());
        assertEquals("CANONRY_SCORE",plan.sources().getFirst().ageBasis());assertEquals(java.time.Instant.parse("2026-12-23T10:00:00Z"),plan.sources().getFirst().observationAt());
    }
    @Test void storedV017AtomicRunReplayAndEvidenceUnderRestrictedRole(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Stored Stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var mapper=new ObjectMapper().findAndRegisterModules();
        var imports=new CrawlSeoImportRepository(runtime,mapper,manager);
        var b=new CrawlSeoConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://provider.example.com"),"lab-ref",CrawlSeoConnector.VERSION,"site1","example.com");
        var queued=imports.create(b,HASH,principal,"crawl1",UUID.randomUUID().toString(),config,b.siteId(),b.expectedDomain(),HASH);
        var claim=imports.claim(b,HASH).orElseThrow();var intent=imports.reserveRead(claim,b,HASH);assertTrue(intent.allowed());
        var now=java.time.Instant.now().minusSeconds(1);var receipt=new CrawlSeoConnector.Receipt(ws1,project,b.connectorId(),queued.id(),CrawlSeoConnector.VERSION,CrawlSeoConnector.REVISION,b.siteId(),"crawl1",b.origin().resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=500"),java.time.Instant.now(),now.minusSeconds(10),now,1,1,80,1,Map.of(CrawlSeoConnector.Severity.CRITICAL,0L,CrawlSeoConnector.Severity.WARNING,1L,CrawlSeoConnector.Severity.INFO,0L),0,null,500,CrawlSeoConnector.Coverage.COMPLETE_VISIBLE_ISSUE_LIST,List.of(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.REDIRECT,HASH,true)),HASH,123);
        assertTrue(imports.complete(claim,intent.intentId(),b,HASH,receipt));
        var stored=new StoredImportRepository(runtime,mapper,manager);var selection=List.of(new StoredImportRepository.SourceSelection("CRAWLSEO",queued.id()));
        var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-05","M-08"),selection,1,List.of(HASH));assertEquals("FRESH",plan.sources().getFirst().freshness());assertEquals("stored-import-evaluator-v1",plan.evaluatorRevision());assertEquals(List.of("M-05"),plan.supportedRuleIds());
        var eval=(StoredImportRepository.Evaluator)(pl,data)->List.of(
            new StoredImportRepository.Outcome("M-05","COMPLETED","PARTIAL",false,List.of("REDIRECT_HINT"),List.of("REDIRECT_CHAIN"),List.of(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",1)),1,0),
            new StoredImportRepository.Outcome("M-08","SKIPPED","NO_DATA",false,List.of("UNSUPPORTED_RULE"),List.of(),List.of(),0,0));
        String key=UUID.randomUUID().toString();var run=stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,eval);
        assertEquals("COMPLETED_PARTIAL",run.status());assertEquals(1,run.verdictCounts().get("PARTIAL"));assertEquals(0,run.verdictCounts().get("PASS"));
        assertEquals(run,stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,d)->{throw new AssertionError("Replay must not reevaluate");}));
        assertEquals(2,stored.rules(ws1,project,principal,run.runId()).size());assertEquals(1,stored.evidence(ws1,project,principal,run.runId()).size());assertEquals(plan,stored.getPlan(ws1,project,principal,plan.planId()));
        assertEquals(1,stored.listRuns(ws1,project,principal).total());assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_plan",Integer.class)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s6_stored_plan SET max_age_days=90")));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws1,project,run.runId(),UUID.randomUUID(),"CRAWLSEO",queued.id(),plan.sources().getFirst().normalizedSha256(),"ISSUE",1)));
        assertThrows(StoredImportRepository.Problem.class,()->stored.createPlan(ws2,project,principal,config,"2026-12-23-v1",List.of("M-05"),selection,1,List.of()));
        var p2=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-05"),selection,1,List.of());assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,p2.planId(),p2.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-05","COMPLETED","FAIL",false,List.of("REDIRECT_CHAIN_OR_LOOP"),List.of(),List.of(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",2)),1,0))));
        assertEquals(1,stored.listRuns(ws1,project,principal).total());
        // Exact stale explicit source: coverage rule can report stale, never a metric PASS.
        var oldImport=imports.create(b,HASH,principal,"crawl2",UUID.randomUUID().toString(),config,b.siteId(),b.expectedDomain(),HASH);
        var oldClaim=imports.claim(b,HASH).orElseThrow();var oldIntent=imports.reserveRead(oldClaim,b,HASH);
        var oldAt=java.time.Instant.now().minus(java.time.Duration.ofDays(10));
        var oldReceipt=new CrawlSeoConnector.Receipt(ws1,project,b.connectorId(),oldImport.id(),CrawlSeoConnector.VERSION,CrawlSeoConnector.REVISION,b.siteId(),"crawl2",b.origin().resolve("/api/v1/sites/site1/crawls/crawl2/issues?limit=500"),java.time.Instant.now(),oldAt.minusSeconds(10),oldAt,1,1,80,1,Map.of(CrawlSeoConnector.Severity.CRITICAL,0L,CrawlSeoConnector.Severity.WARNING,1L,CrawlSeoConnector.Severity.INFO,0L),0,null,500,CrawlSeoConnector.Coverage.COMPLETE_VISIBLE_ISSUE_LIST,List.of(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.REDIRECT,HASH,true)),HASH,123);
        assertTrue(imports.complete(oldClaim,oldIntent.intentId(),b,HASH,oldReceipt));
        var stalePlan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("A-16"),List.of(new StoredImportRepository.SourceSelection("CRAWLSEO",oldImport.id())),1,List.of());assertEquals("STALE",stalePlan.sources().getFirst().freshness());
        var staleRun=stored.launch(ws1,project,principal,stalePlan.planId(),stalePlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("A-16","COMPLETED","FAIL",false,List.of("SOURCE_STALE"),List.of("SITE_COVERAGE"),List.of(new StoredImportRepository.EvidenceRef("CRAWLSEO",oldImport.id(),"CRAWL",null)),1,0)));
        assertEquals(1,staleRun.verdictCounts().get("FAIL"));assertEquals(2,stored.listRuns(ws1,project,principal).total());
        // Replay remains historical after config changes; new plan launch cannot use old configuration.
        UUID next=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,next);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws1,project);return true;});
        assertEquals(run,stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,d)->{throw new AssertionError("Historical replay");}));
        assertEquals("STORED_PLAN_STALE",assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws1,project,principal,p2.planId(),p2.planHash(),UUID.randomUUID().toString(),eval)).code());
        assertEquals("SOURCE_IMPORT_UNAVAILABLE",assertThrows(StoredImportRepository.Problem.class,()->stored.createPlan(ws1,project,principal,next,"2026-12-23-v1",List.of("M-05"),selection,1,List.of())).code());
    }
    @Test void gscV018CreatorPreviewConfirmedHistoryAndDigestUnderRestrictedRole()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'GSC stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"gsc-viewer"),anotherOwner=principal(ISSUER,"gsc-other-owner");provision(ws1,viewer,"VIEWER","");provision(ws1,anotherOwner,"OWNER","");
        var mapper=new ObjectMapper().findAndRegisterModules();var manager=new DataSourceTransactionManager(runtimeSource);var repo=new GscPageImportRepository(runtime,mapper,manager);
        var parser=new ru.adops.app.connector.gsc.GscPageCsvParser(new ru.adops.app.connector.gsc.GscPageCsvParser.Binding(ws1,project,config,"example.com"),java.time.Clock.systemUTC());
        var date=java.time.LocalDate.now(java.time.ZoneId.of("America/Los_Angeles")).minusDays(7);
        var meta=new ru.adops.app.connector.gsc.GscPageCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,null,true,ru.adops.app.connector.gsc.GscPageCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscPageCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscPageCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscPageCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscPageCsvParser.Mapping(0,1,2,3,4));
        byte[] raw="Page,Clicks,Impressions,CTR,Position\nhttps://example.com/a?token=SECRET,2,10,20%,1.50\nhttps://example.com/b,0,0,0%,0\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var receipt=parser.parse(UUID.randomUUID(),meta,raw);var preview=repo.preview(ws1,project,principal,config,"example.com",receipt);
        assertEquals(receipt.rawFileSha256(),preview.result().rawFileSha256());assertEquals(receipt.normalizedSha256(),preview.result().normalizedSha256());assertEquals(2,preview.result().returnedRows());assertEquals(4,preview.result().rows().get(1).zeroEncoded().size());assertNull(preview.result().rows().get(1).clicks());assertFalse(preview.result().authorizesMetricPass());
        assertEquals(preview,repo.getPreview(ws1,project,principal,preview.previewId()));assertEquals(0,repo.listImports(ws1,project,viewer).total());
        assertEquals(403,assertThrows(GscPageImportRepository.Problem.class,()->repo.getPreview(ws1,project,viewer,preview.previewId())).status());
        assertEquals(404,assertThrows(GscPageImportRepository.Problem.class,()->repo.getPreview(ws1,project,anotherOwner,preview.previewId())).status());
        assertEquals(404,assertThrows(GscPageImportRepository.Problem.class,()->repo.getPreview(ws2,project,principal,preview.previewId())).status());
        String key=UUID.randomUUID().toString();var imported=repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key);assertEquals("COMPLETED",imported.status());assertNotEquals(preview.previewId(),imported.importId());
        assertEquals(imported,repo.getImport(ws1,project,viewer,imported.importId()));assertEquals(1,repo.listImports(ws1,project,viewer).total());
        assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(GscPageImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,UUID.randomUUID(),preview.previewHash(),key)).code());
        assertEquals("GSC_PREVIEW_ALREADY_CONFIRMED",assertThrows(GscPageImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),UUID.randomUUID().toString())).code());
        String stored=in(ws1,()->runtime.queryForObject("SELECT receipt::text FROM s3_gsc_page_preview WHERE id=?",String.class,preview.previewId()));assertFalse(stored.contains("SECRET"));assertFalse(stored.contains("https://example.com"));assertFalse(stored.contains("Page,Clicks"));
        // Forged normalized hash is rejected by DB guard independently of trusted parser and leaves no row.
        var forged=parser.parse(UUID.randomUUID(),meta,raw);var bad=new ru.adops.app.connector.gsc.GscPageCsvParser.Receipt(forged.workspaceId(),forged.projectId(),forged.configVersionId(),forged.importId(),forged.revision(),forged.sourceTrust(),forged.declared(),forged.rawFileSha256(),forged.rawFileBytes(),HASH,forged.parsedAt(),forged.coverage(),forged.returnedRows(),forged.rows(),false,false);
        assertThrows(GscPageImportRepository.Problem.class,()->repo.preview(ws1,project,principal,config,"example.com",bad));
        // Maximum-size row count with 4-column AI export; decimal comma and percent suffix.
        var ai=new ru.adops.app.connector.gsc.GscPageCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.GENERATIVE_AI,false,null,null,null,true,ru.adops.app.connector.gsc.GscPageCsvParser.CsvLocale.RU,ru.adops.app.connector.gsc.GscPageCsvParser.Delimiter.SEMICOLON,ru.adops.app.connector.gsc.GscPageCsvParser.Decimal.COMMA,ru.adops.app.connector.gsc.GscPageCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscPageCsvParser.Mapping(0,1,2,3,null));
        var lines=new StringBuilder("URL;Клики;Показы;CTR\n");for(int i=1;i<=1000;i++)lines.append("https://example.com/row").append(i).append(";1;8;12,5%\n");
        var max=repo.preview(ws1,project,principal,config,"example.com",parser.parse(UUID.randomUUID(),ai,lines.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertEquals(1000,max.result().returnedRows());assertNull(max.result().declared().mapping().position());assertNull(max.result().rows().getLast().position());
        // V019 v2 only for explicit confirmed manual source; PT report end, owner trust and exact immutable digests.
        var storedRepo=new StoredImportRepository(runtime,mapper,manager);
        byte[] opportunity="Page,Clicks,Impressions,CTR,Position\nhttps://example.com/opportunity,2,200,1%,5\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var oppPreview=repo.preview(ws1,project,principal,config,"example.com",parser.parse(UUID.randomUUID(),meta,opportunity));
        var opp=repo.confirm(ws1,project,principal,oppPreview.previewId(),oppPreview.previewHash(),UUID.randomUUID().toString());
        var selected=List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",opp.importId()));
        var v2=storedRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X7","M-06","A-16"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v2",v2.evaluatorRevision());var manual=v2.sources().getFirst();
        assertEquals("OWNER_UPLOADED_UNVERIFIED",manual.sourceTrust());assertEquals(oppPreview.previewHash(),manual.bindingRevision());assertEquals(opp.result().normalizedSha256(),manual.normalizedSha256());
        assertEquals("OWNER_DECLARED_REPORT_END",manual.ageBasis());assertEquals(date.plusDays(1).atStartOfDay(java.time.ZoneId.of("America/Los_Angeles")).toInstant(),manual.observationAt());assertEquals("FRESH",manual.freshness());assertEquals(date,manual.endDate());
        String v2key=UUID.randomUUID().toString();var v2run=storedRepo.launch(ws1,project,principal,v2.planId(),v2.planHash(),v2key,(a,d)->List.of(
            new StoredImportRepository.Outcome("M-X7","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_PAGE_OPPORTUNITY"),List.of("FULL_SITE_COVERAGE"),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"PAGE",1)),1,0),
            new StoredImportRepository.Outcome("M-06","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_HISTORICAL_LANDING"),List.of("LIVE_HTTP"),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"PAGE",1)),1,0),
            new StoredImportRepository.Outcome("A-16","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_REPORT_FRESH"),List.of("PROVIDER_AUTHORITY"),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"SUMMARY",null)),1,0)));
        assertEquals("stored-import-evaluator-v2",v2run.evaluatorRevision());assertEquals(3,v2run.verdictCounts().get("PARTIAL"));assertEquals(0,v2run.verdictCounts().get("FAIL"));assertEquals(0,v2run.verdictCounts().get("PASS"));assertEquals(2,storedRepo.evidence(ws1,project,viewer,v2run.runId()).size());
        // Manual source cannot be turned into FAIL even with a caller-provided important hash.
        var forgedPlan=storedRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-06"),selected,90,List.of(opp.result().rows().getFirst().urlSha256()));
        assertThrows(DataAccessException.class,()->storedRepo.launch(ws1,project,principal,forgedPlan.planId(),forgedPlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-06","COMPLETED","FAIL",false,List.of("IMPORTANT_URL_HTTP_ERROR"),List.of(),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"PAGE",1)),1,0))));
        // Explicit stale age is PARTIAL only. Also confirm 1000-row AI export and reject PAGE opportunity.
        var stalePlan=storedRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("A-16"),selected,1,List.of());assertEquals("STALE",stalePlan.sources().getFirst().freshness());
        var staleRun=storedRepo.launch(ws1,project,principal,stalePlan.planId(),stalePlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("A-16","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_REPORT_STALE"),List.of("PROVIDER_AUTHORITY"),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"SUMMARY",null)),1,0)));assertEquals(1,staleRun.verdictCounts().get("PARTIAL"));
        var aiImport=repo.confirm(ws1,project,principal,max.previewId(),max.previewHash(),UUID.randomUUID().toString());
        var aiPlan=storedRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X7"),List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",aiImport.importId())),90,List.of());
        assertThrows(DataAccessException.class,()->storedRepo.launch(ws1,project,principal,aiPlan.planId(),aiPlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-X7","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_PAGE_OPPORTUNITY"),List.of(),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",aiImport.importId(),"PAGE",1000)),1,0))));
        assertThrows(DataAccessException.class,()->storedRepo.launch(ws1,project,principal,aiPlan.planId(),aiPlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-X7","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_SAMPLE_ONLY"),List.of("PROVIDER_AUTHORITY"),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",aiImport.importId(),"SUMMARY",null)),1,0))));
        var aiRun=storedRepo.launch(ws1,project,principal,aiPlan.planId(),aiPlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-X7","COMPLETED","NO_DATA",false,List.of("SOURCE_MISSING_OR_STALE"),List.of("PROVIDER_AUTHORITY"),List.of(),0,0)));assertEquals(1,aiRun.verdictCounts().get("NO_DATA"));
        var staleOpportunity=storedRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X7"),selected,1,List.of());
        assertThrows(DataAccessException.class,()->storedRepo.launch(ws1,project,principal,staleOpportunity.planId(),staleOpportunity.planHash(),UUID.randomUUID().toString(),(a,d)->List.of(new StoredImportRepository.Outcome("M-X7","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_SAMPLE_ONLY"),List.of(),List.of(new StoredImportRepository.EvidenceRef("GSC_PAGE_CSV",opp.importId(),"SUMMARY",null)),1,0))));
        var pending=repo.preview(ws1,project,principal,config,"example.com",parser.parse(UUID.randomUUID(),meta,raw));UUID next=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,next);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws1,project);return true;});
        assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));assertEquals("GSC_PREVIEW_STALE",assertThrows(GscPageImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,pending.previewId(),pending.previewHash(),UUID.randomUUID().toString())).code());
        assertEquals(3,repo.listImports(ws1,project,viewer).total());assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_page_preview",Integer.class)));
        assertEquals(v2run,storedRepo.launch(ws1,project,principal,v2.planId(),v2.planHash(),v2key,(a,d)->{throw new AssertionError("historical replay");}));
        assertEquals("STORED_PLAN_STALE",assertThrows(StoredImportRepository.Problem.class,()->storedRepo.launch(ws1,project,principal,forgedPlan.planId(),forgedPlan.planHash(),UUID.randomUUID().toString(),(a,d)->List.of())).code());
        for(String sql:List.of("UPDATE s3_gsc_page_preview SET receipt='{}'","DELETE FROM s3_gsc_page_import","TRUNCATE s3_gsc_page_preview"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(sql)));
    }
    @Test void gscV020SeparateQueryPreviewConfirmationAndCandidateGuards()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'GSC query stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"query-viewer"),anotherOwner=principal(ISSUER,"query-other-owner");provision(ws1,viewer,"VIEWER","");provision(ws1,anotherOwner,"OWNER","");
        var mapper=new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);var manager=new DataSourceTransactionManager(runtimeSource);var repo=new GscQueryImportRepository(runtime,mapper,manager);
        var parser=new ru.adops.app.connector.gsc.GscQueryCsvParser(new ru.adops.app.connector.gsc.GscQueryCsvParser.Binding(ws1,project,config,"example.com"),java.time.Clock.systemUTC());var date=java.time.LocalDate.now(java.time.ZoneId.of("America/Los_Angeles")).minusDays(7);
        var meta=new ru.adops.app.connector.gsc.GscQueryCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,true,ru.adops.app.connector.gsc.GscQueryCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscQueryCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscQueryCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscQueryCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscQueryCsvParser.Mapping(0,1,2,3,4));
        byte[] raw="Query,Clicks,Impressions,CTR,Position\nPRIVATE_QUERY_Ё,2,10,20%,5.50\nother secret,0,0,0%,0\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var receipt=parser.parse(UUID.randomUUID(),meta,raw);var preview=repo.preview(ws1,project,principal,config,"example.com",receipt);
        assertEquals(receipt.normalizedSha256(),preview.result().normalizedSha256());assertTrue(preview.result().rows().getFirst().n07Candidate());assertFalse(preview.result().rows().getLast().n07Candidate());assertNull(preview.result().rows().getLast().clicks());assertEquals(4,preview.result().rows().getLast().zeroEncoded().size());assertFalse(preview.result().authorizesMetricPass());
        assertEquals(preview,repo.getPreview(ws1,project,principal,preview.previewId()));assertEquals(0,repo.listImports(ws1,project,viewer).total());
        assertEquals(403,assertThrows(GscQueryImportRepository.Problem.class,()->repo.getPreview(ws1,project,viewer,preview.previewId())).status());assertEquals(404,assertThrows(GscQueryImportRepository.Problem.class,()->repo.getPreview(ws1,project,anotherOwner,preview.previewId())).status());
        String key=UUID.randomUUID().toString();var imported=repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key);assertEquals(imported,repo.getImport(ws1,project,viewer,imported.importId()));assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(GscQueryImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,UUID.randomUUID(),preview.previewHash(),key)).code());assertEquals("GSC_QUERY_PREVIEW_ALREADY_CONFIRMED",assertThrows(GscQueryImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),UUID.randomUUID().toString())).code());
        String dbJson=in(ws1,()->runtime.queryForObject("SELECT receipt::text FROM s3_gsc_query_preview WHERE id=?",String.class,preview.previewId()));assertFalse(dbJson.contains("PRIVATE_QUERY"));assertFalse(dbJson.contains("other secret"));assertFalse(dbJson.contains("Query,Clicks"));assertFalse(dbJson.contains("sc-domain:example.com"));
        // Forged candidate boolean plus recomputed normalized digest rejected by DB independent of parser hash.
        var forged=parser.parse(UUID.randomUUID(),meta,raw);var doc=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(forged);((com.fasterxml.jackson.databind.node.ObjectNode)doc.path("rows").get(0)).put("n07Candidate",false);
        String digest=in(ws1,()->runtime.queryForObject("SELECT s3g_normalized_digest(?::jsonb,?)",String.class,doc.toString(),"example.com"));doc.put("normalizedSha256",digest);
        var err=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s3_gsc_query_preview(workspace_id,project_id,id,config_version_id,created_by,expected_domain,receipt,preview_hash,expires_at) VALUES(?,?,?,?,?,?,?::jsonb,?,clock_timestamp())",ws1,project,forged.importId(),config,principal,"example.com",doc.toString(),HASH)));assertTrue(err.getMostSpecificCause().getMessage().contains("invalid retained query candidate"));
        // Source report scope is property-level; 1000 rows and alternate search type cannot fabricate WEB opportunity.
        var image=new ru.adops.app.connector.gsc.GscQueryCsvParser.Metadata("https://example.com/",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.IMAGE,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,false,"USA",null,true,ru.adops.app.connector.gsc.GscQueryCsvParser.CsvLocale.RU,ru.adops.app.connector.gsc.GscQueryCsvParser.Delimiter.SEMICOLON,ru.adops.app.connector.gsc.GscQueryCsvParser.Decimal.COMMA,ru.adops.app.connector.gsc.GscQueryCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscQueryCsvParser.Mapping(0,1,2,3,4));
        var lines=new StringBuilder("Запрос;Клики;Показы;CTR;Позиция\n");for(int i=1;i<=1000;i++)lines.append("query ").append(i).append(";1;8;12,5%;4,5\n");
        var max=repo.preview(ws1,project,principal,config,"example.com",parser.parse(UUID.randomUUID(),image,lines.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertEquals(1000,max.result().returnedRows());assertTrue(max.result().rows().stream().noneMatch(r->r.n07Candidate()));
        UUID next=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,next);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws1,project);return true;});
        assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));assertEquals("GSC_QUERY_PREVIEW_STALE",assertThrows(GscQueryImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,max.previewId(),max.previewHash(),UUID.randomUUID().toString())).code());
        assertEquals(1,repo.listImports(ws1,project,viewer).total());assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_query_preview",Integer.class)));assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_page_import WHERE project_id=?",Integer.class,project)));
        for(String sql:List.of("UPDATE s3_gsc_query_preview SET receipt='{}'","DELETE FROM s3_gsc_query_import","TRUNCATE s3_gsc_query_preview"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(sql)));
    }
    @Test void ga4V021SeparateLandingPreviewConfirmAndMetricGuards()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'GA4 landing stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/products\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"ga4-viewer"),anotherOwner=principal(ISSUER,"ga4-other-owner");provision(ws1,viewer,"VIEWER","");provision(ws1,anotherOwner,"OWNER","");
        var mapper=new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);var manager=new DataSourceTransactionManager(runtimeSource);var repo=new Ga4LandingImportRepository(runtime,mapper,manager);
        var parser=new ru.adops.app.connector.ga4.Ga4LandingCsvParser(new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Binding(ws1,project,config,"https://example.com/"),java.time.Clock.systemUTC());var date=java.time.LocalDate.now(java.time.ZoneId.of("America/New_York")).minusDays(7);
        var meta=new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Metadata("123456789","America/New_York","https://example.com/",date,date,"google","organic",true,true,ru.adops.app.connector.ga4.Ga4LandingCsvParser.QualityDeclaration.UNKNOWN,ru.adops.app.connector.ga4.Ga4LandingCsvParser.QualityDeclaration.APPLIED,ru.adops.app.connector.ga4.Ga4LandingCsvParser.CsvLocale.EN,ru.adops.app.connector.ga4.Ga4LandingCsvParser.Delimiter.COMMA,new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Mapping(0,1,2));
        byte[] raw="Landing page,Sessions,Engaged sessions\n/private?token=SECRET,10,7\n(not set),0,0\n(other),~,~\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var receipt=parser.parse(UUID.randomUUID(),meta,raw);var preview=repo.preview(ws1,project,principal,config,"https://example.com/",receipt);
        assertEquals(receipt.normalizedSha256(),preview.result().normalizedSha256());assertEquals(3,preview.result().returnedRows());assertEquals(ru.adops.app.connector.ga4.Ga4LandingCsvParser.LandingKind.PATH,preview.result().rows().getFirst().landingKind());assertEquals(ru.adops.app.connector.ga4.Ga4LandingCsvParser.LandingKind.NOT_SET,preview.result().rows().get(1).landingKind());assertNull(preview.result().rows().get(1).landingPathSha256());assertNull(preview.result().rows().get(1).sessions());assertEquals(2,preview.result().rows().get(1).zeroEncoded().size());assertEquals(ru.adops.app.connector.ga4.Ga4LandingCsvParser.LandingKind.OTHER,preview.result().rows().getLast().landingKind());assertTrue(preview.result().rows().getLast().zeroEncoded().isEmpty());assertFalse(preview.result().authorizesMetricPass());
        assertEquals(preview,repo.getPreview(ws1,project,principal,preview.previewId()));assertEquals(0,repo.listImports(ws1,project,viewer).total());
        assertEquals(403,assertThrows(Ga4LandingImportRepository.Problem.class,()->repo.getPreview(ws1,project,viewer,preview.previewId())).status());assertEquals(404,assertThrows(Ga4LandingImportRepository.Problem.class,()->repo.getPreview(ws1,project,anotherOwner,preview.previewId())).status());
        String key=UUID.randomUUID().toString();var imported=repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key);assertEquals(imported,repo.getImport(ws1,project,viewer,imported.importId()));assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(Ga4LandingImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,UUID.randomUUID(),preview.previewHash(),key)).code());assertEquals("GA4_LANDING_PREVIEW_ALREADY_CONFIRMED",assertThrows(Ga4LandingImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),UUID.randomUUID().toString())).code());
        String dbJson=in(ws1,()->runtime.queryForObject("SELECT receipt::text FROM s3_ga4_landing_preview WHERE id=?",String.class,preview.previewId()));assertFalse(dbJson.contains("SECRET"));assertFalse(dbJson.contains("/private"));assertFalse(dbJson.contains("Landing page,Sessions"));assertFalse(dbJson.contains("123456789"));
        // Forged inconsistent session counts with recomputed canonical digest fail independently of parser.
        var forged=parser.parse(UUID.randomUUID(),meta,raw);var doc=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(forged);((com.fasterxml.jackson.databind.node.ObjectNode)doc.path("rows").get(0)).put("engagedSessions",11);
        String digest=in(ws1,()->runtime.queryForObject("SELECT s3h_normalized_digest(?::jsonb,?)",String.class,doc.toString(),"https://example.com/"));doc.put("normalizedSha256",digest);
        var err=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s3_ga4_landing_preview(workspace_id,project_id,id,config_version_id,created_by,expected_origin,receipt,preview_hash,expires_at) VALUES(?,?,?,?,?,?,?::jsonb,?,clock_timestamp())",ws1,project,forged.importId(),config,principal,"https://example.com/",doc.toString(),HASH)));assertTrue(err.getMostSpecificCause().getMessage().contains("inconsistent metrics"));
        var lines=new StringBuilder("Landing page,Sessions,Engaged sessions\n");for(int i=1;i<=1000;i++)lines.append("/row").append(i).append(",1,1\n");
        var max=repo.preview(ws1,project,principal,config,"https://example.com/",parser.parse(UUID.randomUUID(),meta,lines.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertEquals(1000,max.result().returnedRows());
        UUID next=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,next);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws1,project);return true;});
        assertEquals(imported,repo.confirm(ws1,project,principal,preview.previewId(),preview.previewHash(),key));assertEquals("GA4_LANDING_PREVIEW_STALE",assertThrows(Ga4LandingImportRepository.Problem.class,()->repo.confirm(ws1,project,principal,max.previewId(),max.previewHash(),UUID.randomUUID().toString())).code());
        assertEquals(1,repo.listImports(ws1,project,viewer).total());assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_ga4_landing_preview",Integer.class)));assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_page_import WHERE project_id=?",Integer.class,project)));assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_query_import WHERE project_id=?",Integer.class,project)));
        for(String sql:List.of("UPDATE s3_ga4_landing_preview SET receipt='{}'","DELETE FROM s3_ga4_landing_import","TRUNCATE s3_ga4_landing_preview"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(sql)));
    }
    @Test void v022StaticSharedRedirectRequiresActualMirrorSourceAndExactDestination()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V3 topology fixture')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var scopes=new DomainScopeRepository(runtime,new ObjectMapper());
        var main=in(ws1,()->scopes.createClaim(ws1,project,principal,"example.com"));
        var www=in(ws1,()->scopes.createClaim(ws1,project,principal,"www.example.com"));
        String canonical="https://example.com/",mirror="http://example.com/",other="http://www.example.com/",fourth="https://www.example.com/";
        in(ws1,()->scopes.createScope(ws1,project,principal,List.of(new DomainScopeRepository.Target(canonical,main.id(),null),new DomainScopeRepository.Target(mirror,main.id(),null),new DomainScopeRepository.Target(other,www.id(),null),new DomainScopeRepository.Target(fourth,www.id(),null))));
        UUID scope=in(ws1,()->runtime.queryForObject("SELECT id FROM s2_scope_version WHERE workspace_id=? AND project_id=?",UUID.class,ws1,project));
        var json=new ObjectMapper();
        String draft=json.writeValueAsString(Map.of("workspace_id",ws1,"project_id",project,"scope_version_id",scope,"selected_rule_ids",List.of("M-01","M-X1")));
        String rules="""
              [{"ruleId":"M-01","targetUrls":["http://example.com/","http://www.example.com/","https://example.com/","https://www.example.com/"],"evaluatorRevision":"acquired-audit-v1","requiredSources":["HTTP"],"policy":{"canonicalUrl":"https://example.com/","mirrorUrls":["http://example.com/","http://www.example.com/","https://www.example.com/"]}},
               {"ruleId":"M-X1","targetUrls":["http://example.com/","https://example.com/"],"evaluatorRevision":"static-html-evidence-v1","requiredSources":["HTTP"],"policy":{"ruleId":"M-X1","targets":[{"url":"http://example.com/"},{"url":"https://example.com/"}]}}]
              """;
        String roots="""
              [{"ordinal":1,"rootUrl":"http://example.com/","allowedUrls":["http://example.com/","https://example.com/"],"maxRedirects":3},
               {"ordinal":2,"rootUrl":"http://www.example.com/","allowedUrls":["http://www.example.com/","https://example.com/"],"maxRedirects":3},
               {"ordinal":3,"rootUrl":"https://example.com/","allowedUrls":["https://example.com/"],"maxRedirects":0},
               {"ordinal":4,"rootUrl":"https://www.example.com/","allowedUrls":["https://example.com/","https://www.example.com/"],"maxRedirects":3}]
              """;
        String sql="SELECT s2e_validate_preview(jsonb_populate_record(NULL::s2_live_preview,?::jsonb),jsonb_populate_record(NULL::s2_future_audit_draft,?::jsonb))";
        var preview=json.createObjectNode();preview.put("quota_revision","live-http-audit-v3");preview.set("rule_policy",json.readTree(rules));preview.set("acquisition_roots",json.readTree(roots));
        assertDoesNotThrow(()->in(ws1,()->runtime.queryForObject(sql,Object.class,preview.toString(),draft)));
        var badCanonical=preview.deepCopy();var badRoot=(com.fasterxml.jackson.databind.node.ObjectNode)badCanonical.path("acquisition_roots").get(2);badRoot.put("maxRedirects",3);badRoot.putArray("allowedUrls").add(mirror).add(canonical);
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sql,Object.class,badCanonical.toString(),draft)));
        var extra=preview.deepCopy();((com.fasterxml.jackson.databind.node.ArrayNode)extra.path("acquisition_roots").get(0).path("allowedUrls")).add(other);
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sql,Object.class,extra.toString(),draft)));
        var wrong=preview.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)wrong.path("acquisition_roots").get(0)).putArray("allowedUrls").add(mirror).add(other);
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sql,Object.class,wrong.toString(),draft)));
    }
    @Test void v022StaticTypedFactsIndependentGuardAndRestrictedPrivileges()throws Exception{
        byte[] body="<html><head><meta name=\"keywords\" content=\"seo, test\"><script type=\"application/ld+json\">{bad}</script></head><!-- private comment --></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var policy=new ru.adops.domain.audit.StaticHtmlEvidence.Policy(31536000L,true,0,0,true,Set.of(ru.adops.domain.audit.StaticHtmlEvidence.SchemaType.Organization));
        var facts=ru.adops.domain.audit.StaticHtmlEvidence.extract(new ru.adops.domain.audit.StaticHtmlEvidence.Response(true,true,200,true,true,List.of(
            new ru.adops.domain.audit.StaticHtmlEvidence.Header("Content-Type","text/html; charset=UTF-8"),
            new ru.adops.domain.audit.StaticHtmlEvidence.Header("Strict-Transport-Security","max-age=1")),body),policy);
        var json=new ObjectMapper();String payload=json.writeValueAsString(facts);
        String policies="""
            [{"ruleId":"X-01","target":{"url":"https://example.com/","minHstsSeconds":31536000,"requireIncludeSubdomains":true}},
             {"ruleId":"M-X1","target":{"url":"https://example.com/"}},{"ruleId":"M-15","target":{"url":"https://example.com/","maxCommentBytes":0,"maxCommentBasisPoints":0}},
             {"ruleId":"M-21","target":{"url":"https://example.com/"}},{"ruleId":"M-37","target":{"url":"https://example.com/","prohibitKeywordLists":true}},
             {"ruleId":"M-48a","target":{"url":"https://example.com/","expectedTypes":["Organization"]}}]
            """;
        String completion=json.writeValueAsString(Map.of("receipt_sha256",facts.bodySha256(),"body_bytes",body.length,"http_status",200,"tls_verified",true,"complete_body",true));
        String sql="SELECT s2f_validate_facts(?::jsonb,?::jsonb,jsonb_populate_record(NULL::s2_live_v2_completion,?::jsonb),true)";
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,payload,policies,completion));
        assertEquals(ru.adops.domain.audit.StaticHtmlEvidence.LocalVerdict.FAIL,facts.findings().get("X-01").verdict());
        assertEquals(ru.adops.domain.audit.StaticHtmlEvidence.LocalVerdict.FAIL,facts.findings().get("M-15").verdict());
        assertEquals(ru.adops.domain.audit.StaticHtmlEvidence.LocalVerdict.FAIL,facts.findings().get("M-37").verdict());
        assertEquals(ru.adops.domain.audit.StaticHtmlEvidence.LocalVerdict.FAIL,facts.findings().get("M-48a").verdict());
        var forged=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);
        ((com.fasterxml.jackson.databind.node.ObjectNode)forged.path("keywords")).put("largestList",1);
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,forged.toString(),policies,completion));
        // A missing includeSubDomains witness needs a known max-age meeting the frozen minimum.
        var sub=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);
        var subFacts=(com.fasterxml.jackson.databind.node.ObjectNode)sub.path("hsts");
        subFacts.put("reason","HSTS_SUBDOMAINS_REQUIRED");
        ((com.fasterxml.jackson.databind.node.ArrayNode)sub.path("findings").path("X-01").path("reasons")).set(0,json.getNodeFactory().textNode("HSTS_SUBDOMAINS_REQUIRED"));
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,sub.toString(),policies,completion));
        subFacts.putNull("maxAgeSeconds");
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,sub.toString(),policies,completion));
        subFacts.put("maxAgeSeconds",31536000);
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,sub.toString(),policies,completion));
        var partial=(com.fasterxml.jackson.databind.node.ObjectNode)sub.deepCopy();
        var partialFact=(com.fasterxml.jackson.databind.node.ObjectNode)partial.path("hsts");
        var partialFinding=(com.fasterxml.jackson.databind.node.ObjectNode)partial.path("findings").path("X-01");
        partialFact.put("localVerdict","PARTIAL").put("reason","HSTS_OBSERVED");
        partialFinding.put("verdict","PARTIAL");
        ((com.fasterxml.jackson.databind.node.ArrayNode)partialFinding.path("reasons")).set(0,json.getNodeFactory().textNode("HSTS_OBSERVED"));
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,partial.toString(),policies,completion));
        partialFact.put("includeSubdomains",true);
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,partial.toString(),policies,completion));
        partialFact.put("maxAgeSeconds",1);
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,partial.toString(),policies,completion));
        partialFact.putNull("maxAgeSeconds").put("state","UNSUPPORTED").put("reason","PARSER_LIMIT");
        ((com.fasterxml.jackson.databind.node.ArrayNode)partialFinding.path("reasons")).set(0,json.getNodeFactory().textNode("PARSER_LIMIT"));
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,partial.toString(),policies,completion));
        partialFact.put("maxAgeSeconds",31536000);
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,partial.toString(),policies,completion));
        var raw=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);raw.put("rawHtml","secret");
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,raw.toString(),policies,completion));
        var fakePass=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);fakePass.put("parentMetricPassAuthorized",true);
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,fakePass.toString(),policies,completion));
        assertFalse(payload.contains("private comment"));assertFalse(payload.contains("seo, test"));
        new StagingDatabaseRoleGuard(runtime).verify();
        for(String mutation:List.of("UPDATE s2_live_v3_static_evidence SET normalized_payload='{}'","DELETE FROM s2_live_v3_rule_evidence","TRUNCATE s2_live_v3_static_evidence"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(mutation)));
    }
    @Test void v023PriorV2HashAndRunReplayUnchanged(){
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(runtimeSource));
        assertEquals("stored-import-evaluator-v2",oldV2Plan.evaluatorRevision());
        assertEquals(oldV2Plan,stored.getPlan(oldWs,oldProject,oldActor,oldV2Plan.planId()));
        assertEquals(oldV2Run,stored.launch(oldWs,oldProject,oldActor,oldV2Plan.planId(),oldV2Plan.planHash(),oldV2Key,(p,d)->{throw new AssertionError("historical replay must not evaluate");}));
    }
    @Test void v023ManualQueryAndPairedGa4WitnessesUnderRestrictedRole()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V23 audit fixture')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var mapper=new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);var manager=new DataSourceTransactionManager(runtimeSource);
        var qr=new GscQueryImportRepository(runtime,mapper,manager);var qp=new ru.adops.app.connector.gsc.GscQueryCsvParser(new ru.adops.app.connector.gsc.GscQueryCsvParser.Binding(ws1,project,config,"example.com"),java.time.Clock.systemUTC());
        var qEnd=java.time.LocalDate.now(java.time.ZoneId.of("America/Los_Angeles")).minusDays(7);
        var qMeta=new ru.adops.app.connector.gsc.GscQueryCsvParser.Metadata("sc-domain:example.com",qEnd.minusDays(27),qEnd,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,true,ru.adops.app.connector.gsc.GscQueryCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscQueryCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscQueryCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscQueryCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscQueryCsvParser.Mapping(0,1,2,3,4));
        var q=qr.preview(ws1,project,principal,config,"example.com",qp.parse(UUID.randomUUID(),qMeta,"Query,Clicks,Impressions,CTR,Position\nabove threshold,10,100,10%,4\nbelow threshold,0,99,0%,20\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        UUID qId=qr.confirm(ws1,project,principal,q.previewId(),q.previewHash(),UUID.randomUUID().toString()).importId();
        var gr=new Ga4LandingImportRepository(runtime,mapper,manager);var gp=new ru.adops.app.connector.ga4.Ga4LandingCsvParser(new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Binding(ws1,project,config,"https://example.com/"),java.time.Clock.systemUTC());
        var end=java.time.LocalDate.now(java.time.ZoneId.of("America/New_York")).minusDays(7);var start=end.minusDays(27);
        var quality=ru.adops.app.connector.ga4.Ga4LandingCsvParser.QualityDeclaration.NOT_APPLIED;
        java.util.function.BiFunction<java.time.LocalDate,java.time.LocalDate,ru.adops.app.connector.ga4.Ga4LandingCsvParser.Metadata> meta=(a,b)->new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Metadata("123456789","America/New_York","https://example.com/",a,b,"google","organic",true,true,quality,quality,ru.adops.app.connector.ga4.Ga4LandingCsvParser.CsvLocale.EN,ru.adops.app.connector.ga4.Ga4LandingCsvParser.Delimiter.COMMA,new ru.adops.app.connector.ga4.Ga4LandingCsvParser.Mapping(0,1,2));
        var current=gr.preview(ws1,project,principal,config,"https://example.com/",gp.parse(UUID.randomUUID(),meta.apply(start,end),"Landing page,Sessions,Engaged sessions\n/private?a=secret,10,5\n/stable,15,5\n/unmatched?a=secret,5,2\n(not set),20,1\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var baseline=gr.preview(ws1,project,principal,config,"https://example.com/",gp.parse(UUID.randomUUID(),meta.apply(start.minusDays(28),start.minusDays(1)),"Landing page,Sessions,Engaged sessions\n/private?a=secret,20,7\n/stable,15,5\n/unmatched?b=secret,9,3\n(not set),30,2\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(current.result().rows().getFirst().landingPathSha256(),baseline.result().rows().getFirst().landingPathSha256());
        assertNotEquals(current.result().rows().get(2).landingPathSha256(),baseline.result().rows().get(2).landingPathSha256(),"Different query strings must not join by base path");
        UUID currentId=gr.confirm(ws1,project,principal,current.previewId(),current.previewHash(),UUID.randomUUID().toString()).importId(),baselineId=gr.confirm(ws1,project,principal,baseline.previewId(),baseline.previewHash(),UUID.randomUUID().toString()).importId();
        var stored=new StoredImportRepository(runtime,mapper,manager);var selections=List.of(new StoredImportRepository.SourceSelection("GSC_QUERY_CSV",qId),new StoredImportRepository.SourceSelection("GA4_LANDING_CURRENT_CSV",currentId),new StoredImportRepository.SourceSelection("GA4_LANDING_BASELINE_CSV",baselineId));
        assertThrows(StoredImportRepository.Problem.class,()->stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-11"),List.of(selections.get(1),new StoredImportRepository.SourceSelection("GA4_LANDING_BASELINE_CSV",currentId)),14,List.of()));
        var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-07","N-11"),selections,14,List.of());
        assertEquals("stored-import-evaluator-v3",plan.evaluatorRevision());assertEquals(List.of("N-07","N-11"),plan.supportedRuleIds());
        var queryGood=new StoredImportRepository.EvidenceRef("GSC_QUERY_CSV",qId,"QUERY",1);var queryBad=new StoredImportRepository.EvidenceRef("GSC_QUERY_CSV",qId,"QUERY",2);
        var c=new StoredImportRepository.EvidenceRef("GA4_LANDING_CURRENT_CSV",currentId,"LANDING",1);var b=new StoredImportRepository.EvidenceRef("GA4_LANDING_BASELINE_CSV",baselineId,"LANDING",1);
        var cStable=new StoredImportRepository.EvidenceRef("GA4_LANDING_CURRENT_CSV",currentId,"LANDING",2);var bStable=new StoredImportRepository.EvidenceRef("GA4_LANDING_BASELINE_CSV",baselineId,"LANDING",2);
        var queryOutcome=new StoredImportRepository.Outcome("N-07","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_QUERY_OPPORTUNITY"),List.of(),List.of(queryGood),1,0);
        var ga4Outcome=new StoredImportRepository.Outcome("N-11","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS"),List.of(),List.of(c,b,cStable,bStable),4,0);
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("N-07","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_QUERY_OPPORTUNITY"),List.of(),List.of(queryBad),1,0),ga4Outcome)));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(queryOutcome,new StoredImportRepository.Outcome("N-11","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS"),List.of(),List.of(c),1,0))));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(queryOutcome,new StoredImportRepository.Outcome("N-11","COMPLETED","FAIL",false,List.of("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS"),List.of(),List.of(c,b),2,0))));
        // Full retained sample counts: a trusted writer still cannot inflate cardinality, hide an informative result, or omit the lower pair.
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("N-07","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_QUERY_OPPORTUNITY"),List.of(),List.of(queryGood),2,1),ga4Outcome)));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("N-07","COMPLETED","NO_DATA",false,List.of("SOURCE_UNAVAILABLE"),List.of(),List.of(),0,0),ga4Outcome)));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(queryOutcome,new StoredImportRepository.Outcome("N-11","COMPLETED","NO_DATA",false,List.of("SOURCE_UNAVAILABLE"),List.of(),List.of(),0,0))));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(queryOutcome,new StoredImportRepository.Outcome("N-11","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS"),List.of(),List.of(cStable,bStable),4,2))));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(queryOutcome,new StoredImportRepository.Outcome("N-11","COMPLETED","PARTIAL",false,List.of("OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS"),List.of(),List.of(c,b,cStable,bStable),6,2))));
        String key=UUID.randomUUID().toString();var run=stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(p,d)->List.of(queryOutcome,ga4Outcome));
        assertEquals("stored-import-evaluator-v3",run.evaluatorRevision());assertEquals(2,run.verdictCounts().get("PARTIAL"));var evidence=stored.evidence(ws1,project,principal,run.runId());assertEquals(5,evidence.size());assertTrue(evidence.stream().allMatch(x->x.analyticsRow()!=null));assertFalse(mapper.writeValueAsString(evidence).contains("/private"));assertFalse(mapper.writeValueAsString(evidence).contains("above threshold"));
        assertEquals(run,stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(p,d)->{throw new AssertionError("replay");}));assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,run.runId())));
    }
    @Test void v024ContentIndependentTypedFactsAndNoRawOrMutablePrivileges()throws Exception{
        String target="https://example.com/llms.txt",entity=target+"#company",href=ru.adops.domain.audit.StaticContentEvidence.sha256("/bad%GG");
        var type=ru.adops.domain.audit.StaticContentEvidence.SchemaType.Organization;
        String idHash=ru.adops.domain.audit.StaticContentEvidence.canonicalCompanyIdentitySha256(entity),nameHash=ru.adops.domain.audit.StaticContentEvidence.canonicalCompanyFactSha256(ru.adops.domain.audit.StaticContentEvidence.CompanyField.NAME,"Expected");
        String phoneHash=ru.adops.domain.audit.StaticContentEvidence.sha256("tel:+12345678"),mailHash=ru.adops.domain.audit.StaticContentEvidence.sha256("mailto:a@example.com");
        var policy=new ru.adops.domain.audit.StaticContentEvidence.Policy(Set.of(href),true,true,new ru.adops.domain.audit.StaticContentEvidence.SchemaTemplate(ru.adops.domain.audit.StaticContentEvidence.SchemaType.Article,Set.of(ru.adops.domain.audit.StaticContentEvidence.Property.HEADLINE)),new ru.adops.domain.audit.StaticContentEvidence.ContactPolicy(Set.of(phoneHash)),new ru.adops.domain.audit.StaticContentEvidence.ContactPolicy(Set.of(mailHash)),new ru.adops.domain.audit.StaticContentEvidence.CompanyPolicy(type,idHash,Map.of(ru.adops.domain.audit.StaticContentEvidence.CompanyField.NAME,nameHash)),true,new ru.adops.domain.audit.StaticContentEvidence.ResourcePolicy(Set.of("https://example.com/")));
        var xml=new TreeMap<String,Map<String,Object>>();xml.put("M-30",Map.of("url",target,"expectedRawInternalHrefHashes",List.of(href)));xml.put("M-36",Map.of("url",target));xml.put("M-44",Map.of("url",target));xml.put("M-48b",Map.of("url",target,"expectedType","Article","requiredProperties",List.of("HEADLINE")));xml.put("M-54",Map.of("url",target,"approvedCanonicalHashes",List.of(phoneHash)));xml.put("M-55",Map.of("url",target,"approvedCanonicalHashes",List.of(mailHash)));xml.put("M-72",Map.of("url",target,"type","Organization","idSha256",idHash,"expectedHashes",Map.of("NAME",nameHash)));xml.put("M-73",Map.of("url",target,"llmsRequired",true));xml.put("X-02",Map.of("url",target,"allowedOrigins",List.of("https://example.com/")));
        var json=new ObjectMapper();String policies=json.writeValueAsString(xml.entrySet().stream().map(e->Map.of("ruleId",e.getKey(),"target",e.getValue())).toList());
        for(var e:xml.entrySet()){
            var row=Map.of("ruleId",e.getKey(),"targetUrls",List.of(target),"evaluatorRevision","static-content-evidence-v1","requiredSources",List.of("HTTP"),"policy",Map.of("ruleId",e.getKey(),"targets",List.of(e.getValue())));
            assertDoesNotThrow(()->runtime.queryForObject("SELECT s2g_validate_content_policy(?::jsonb)",Object.class,json.writeValueAsString(row)));
        }
        String body="""
             <html><head><script type='application/ld+json'>{"@context":"https://schema.org","@type":"Organization","@id":"%s","name":"Different"}</script><script type='application/ld+json'>{"@context":"https://schema.org","@type":"Article","headline":"Fixture"}</script></head><body><h1>A</h1><h3></h3><p><strong>hello</strong> world</p><a href='/bad%%GG'>link</a><a href='tel:+12345678'>call</a><a href='mailto:a@example.com'>mail</a><img src='https://other.example/a.png'></body></html>
             """.formatted(entity);
        byte[] raw=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);var facts=ru.adops.domain.audit.StaticContentEvidence.extract(new ru.adops.domain.audit.StaticContentEvidence.Response(target,true,true,200,true,true,List.of(new ru.adops.domain.audit.StaticHtmlEvidence.Header("content-type","text/html; charset=UTF-8")),raw),policy);
        String payload=json.writeValueAsString(facts),completion=json.writeValueAsString(Map.of("receipt_sha256",facts.bodySha256(),"body_bytes",raw.length,"http_status",200,"tls_verified",true,"complete_body",true));String sql="SELECT s2g_validate_facts(?::jsonb,?::jsonb,jsonb_populate_record(NULL::s2_live_v2_completion,?::jsonb),?)";
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,payload,policies,completion,target));
        assertEquals(ru.adops.domain.audit.StaticContentEvidence.LocalVerdict.FAIL,facts.findings().get("M-30").verdict());assertEquals(ru.adops.domain.audit.StaticContentEvidence.LocalVerdict.FAIL,facts.findings().get("M-72").verdict());assertEquals(ru.adops.domain.audit.StaticContentEvidence.LocalVerdict.FAIL,facts.findings().get("M-73").verdict());
        var changed=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("company")).put("allIdsCanonicalAbsolute",false);
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,changed.toString(),policies,completion,target));
        var forged=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);forged.put("rawHtml","secret");assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,forged.toString(),policies,completion,target));
        var missing=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);((com.fasterxml.jackson.databind.node.ObjectNode)missing.path("findings").path("M-72")).putArray("missingSources").add("RENDERED_DOM");
        assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,missing.toString(),policies,completion,target));
        var bad=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(payload);((com.fasterxml.jackson.databind.node.ObjectNode)bad.path("links")).put("malformedExpected",0);assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,bad.toString(),policies,completion,target));
        assertFalse(payload.contains("tel:+12345678"));assertFalse(payload.contains("a@example.com"));assertFalse(payload.contains("/bad%GG"));assertFalse(payload.contains("Different"));assertFalse(payload.contains("other.example"));
        new StagingDatabaseRoleGuard(runtime).verify();
        for(String mutation:List.of("UPDATE s2_live_v4_content_evidence SET normalized_payload='{}'","DELETE FROM s2_live_v4_rule_evidence","TRUNCATE s2_live_v4_content_evidence"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(mutation)));
    }
    @Test void v025PriorV3PlanAndRunReplayUnchanged(){
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(runtimeSource));
        assertEquals("stored-import-evaluator-v3",oldV3Plan.evaluatorRevision());assertEquals(oldV3Plan,stored.getPlan(oldWs,oldProject,oldActor,oldV3Plan.planId()));
        assertEquals(oldV3Run,stored.launch(oldWs,oldProject,oldActor,oldV3Plan.planId(),oldV3Plan.planHash(),oldV3Key,(p,d)->{throw new AssertionError("historical replay must not evaluate");}));
    }
    @Test void v025ProviderWitnessCategoriesAndExactBoundedInventory(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V25 provider fixture')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var mapper=new ObjectMapper().findAndRegisterModules();var repo=new CrawlSeoImportRepository(runtime,mapper,manager);
        var b=new CrawlSeoConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://provider.example.com"),"lab-ref",CrawlSeoConnector.VERSION,"site1","example.com");
        var queued=repo.create(b,HASH,principal,"crawl-v25",UUID.randomUUID().toString(),config,b.siteId(),b.expectedDomain(),HASH);var claim=repo.claim(b,HASH).orElseThrow();var intent=repo.reserveRead(claim,b,HASH);
        var issues=new ArrayList<CrawlSeoConnector.Issue>();for(int i=1;i<=101;i++)issues.add(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.MISSING_SCHEMA,String.format("%064x",i),true));
        issues.add(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.LLMS_TXT_INVALID,HASH,true));issues.add(new CrawlSeoConnector.Issue(CrawlSeoConnector.Severity.WARNING,CrawlSeoConnector.IssueType.MISSING_CANONICAL,"b".repeat(64),true));
        var at=java.time.Instant.now().minusSeconds(1);var receipt=new CrawlSeoConnector.Receipt(ws1,project,b.connectorId(),queued.id(),CrawlSeoConnector.VERSION,CrawlSeoConnector.REVISION,b.siteId(),"crawl-v25",b.origin().resolve("/api/v1/sites/site1/crawls/crawl-v25/issues?limit=500"),java.time.Instant.now(),at.minusSeconds(10),at,1,103,80,103,Map.of(CrawlSeoConnector.Severity.CRITICAL,0L,CrawlSeoConnector.Severity.WARNING,103L,CrawlSeoConnector.Severity.INFO,0L),0,null,500,CrawlSeoConnector.Coverage.COMPLETE_VISIBLE_ISSUE_LIST,issues,HASH,123);assertTrue(repo.complete(claim,intent.intentId(),b,HASH,receipt));
        var stored=new StoredImportRepository(runtime,mapper,manager);var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("F-03","M-12","N-07","M-V3"),List.of(new StoredImportRepository.SourceSelection("CRAWLSEO",queued.id())),90,List.of());
        assertEquals("stored-import-evaluator-v4",plan.evaluatorRevision());assertEquals(List.of("F-03","M-12","M-V3","N-07"),plan.supportedRuleIds());
        var refs=new ArrayList<StoredImportRepository.EvidenceRef>();for(int i=1;i<=99;i++)refs.add(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",i));refs.add(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",102));
        var missingF=List.of("API_INVENTORY","LLMS_CONTENT","RELEASE_MATCH","SCHEMA_VALIDATOR","VISIBLE_CONTENT");var reasonsF=List.of("PROVIDER_LLMS_CANDIDATE","PROVIDER_SCHEMA_CANDIDATE");
        var f=new StoredImportRepository.Outcome("F-03","COMPLETED","PARTIAL",false,reasonsF,missingF,refs,102,2);
        var m=new StoredImportRepository.Outcome("M-12","COMPLETED","PARTIAL",false,List.of("PROVIDER_CANONICAL_MISSING"),List.of("GOOGLE_CANONICAL","PARAMETER_POLICY","URL_INSPECTION","USER_CANONICAL"),List.of(new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",103)),1,0);
        var absent=new StoredImportRepository.Outcome("M-V3","COMPLETED","NO_DATA",false,List.of("SOURCE_MISSING_OR_STALE"),List.of("CITATION_CLASSIFICATION","CITATION_TEXT","FRESH_COMPATIBLE_IMPORT","MARKET_FILTERS","REPEATED_RUNS"),List.of(),0,0);
        var oldAbsent=new StoredImportRepository.Outcome("N-07","COMPLETED","NO_DATA",false,List.of("SOURCE_MISSING_OR_STALE"),List.of(),List.of(),0,0);
        var wrong=new ArrayList<>(refs);wrong.set(99,new StoredImportRepository.EvidenceRef("CRAWLSEO",queued.id(),"ISSUE",100));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("F-03","COMPLETED","PARTIAL",false,reasonsF,missingF,wrong,102,2),m,absent,oldAbsent)));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("F-03","COMPLETED","NO_DATA",false,List.of("SOURCE_MISSING_OR_STALE"),missingF,List.of(),0,0),m,absent,oldAbsent)));
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(p,d)->List.of(new StoredImportRepository.Outcome("F-03","COMPLETED","PARTIAL",false,List.of("PROVIDER_SCHEMA_CANDIDATE"),missingF,refs,102,2),m,absent,oldAbsent)));
        String key=UUID.randomUUID().toString();var run=stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(p,d)->List.of(f,m,absent,oldAbsent));assertEquals("stored-import-evaluator-v4",run.evaluatorRevision());assertEquals(2,run.verdictCounts().get("PARTIAL"));assertEquals(2,run.verdictCounts().get("NO_DATA"));assertEquals(101,stored.evidence(ws1,project,principal,run.runId()).size());assertEquals(run,stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(p,d)->{throw new AssertionError("replay");}));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,run.runId())));
    }
    @Test void v026StructureExactTypedWitnessesAndRestrictedPrivileges()throws Exception{
        String target="https://example.com/section/test-test",relativeHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("../wrong"),expectedHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("https://example.com/right"),sectionHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("https://example.com/x"),anchorHash=ru.adops.domain.audit.StaticStructureEvidence.normalizedAnchorHash("More details"),itemHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("https://example.com/"),nameHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("Home"),imageHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("/logo.svg"),externalHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("https://partner.example/item"),alternateHash=ru.adops.domain.audit.StaticStructureEvidence.sha256("https://example.com/en");
        var policy=new ru.adops.domain.audit.StaticStructureEvidence.Policy(Map.of(relativeHash,expectedHash),Set.of(sectionHash),new ru.adops.domain.audit.StaticStructureEvidence.PathPolicy(1,10,Set.of()),Set.of(anchorHash),List.of(new ru.adops.domain.audit.StaticStructureEvidence.BreadcrumbItem(1,itemHash,nameHash)),new ru.adops.domain.audit.StaticStructureEvidence.ImagePolicy(1,2,Set.of(imageHash)),true,Map.of(externalHash,Set.of(ru.adops.domain.audit.StaticStructureEvidence.RelToken.SPONSORED,ru.adops.domain.audit.StaticStructureEvidence.RelToken.NOFOLLOW)),Map.of("en",alternateHash),new ru.adops.domain.audit.StaticStructureEvidence.SnippetPolicy(true,true,20,true),null);
        var selected=new TreeMap<String,Map<String,Object>>();selected.put("M-22",Map.of("url",target,"expectedRelativeHrefTargets",Map.of(relativeHash,expectedHash)));selected.put("M-29",Map.of("url",target,"expectedSectionUrlHashes",List.of(sectionHash)));selected.put("M-32",Map.of("url",target,"maxPathTokenOccurrences",1,"maxPathChars",10,"excludedTokenHashes",List.of()));selected.put("M-39",Map.of("url",target,"genericAnchorTextHashes",List.of(anchorHash)));selected.put("M-40",Map.of("url",target,"expectedItems",List.of(Map.of("position",1,"itemSha256",itemHash,"nameSha256",nameHash))));selected.put("M-42",Map.of("url",target,"maxTokenOccurrences",1,"maxCommaPhrases",2,"excludedImageSrcHashes",List.of(imageHash)));selected.put("M-43",Map.of("url",target));selected.put("M-45",Map.of("url",target,"registeredExternalTargets",Map.of(externalHash,List.of("nofollow","sponsored"))));selected.put("M-49",Map.of("url",target,"expectedAlternates",Map.of("en",alternateHash)));selected.put("M-67",Map.of("url",target,"requireIndexableDeclaration",true,"requireSnippetAllowed",true,"minSnippetChars",20,"prohibitDataNosnippet",true));
        String body="""
             <html><head><link rel='alternate' hreflang='en' href='https://example.com/en'><meta name='robots' content='noindex,max-snippet:10'><script type='application/ld+json'>{"@context":"https://schema.org","@type":"BreadcrumbList","itemListElement":[{"@type":"ListItem","position":1,"name":"Home","item":"https://example.com/"}]}</script></head><body><a href='../wrong'>One</a><a href='/x'>More details</a><img src='/logo.svg' alt='logo'><img src='/product' alt='green green, red, blue' title='Title'><div hidden style='display:none; visibility:hidden' data-nosnippet>Private content</div><a href='https://partner.example/item' rel='ugc'>Two</a></body></html>
             """;
        var json=new ObjectMapper();
        String policies=json.writeValueAsString(selected.entrySet().stream().map(e->Map.of("ruleId",e.getKey(),"target",e.getValue())).toList());
        for(var e:selected.entrySet()){
            var row=Map.of("ruleId",e.getKey(),"targetUrls",List.of(target),"evaluatorRevision","static-structure-evidence-v1","requiredSources",List.of("HTTP"),"policy",Map.of("ruleId",e.getKey(),"targets",List.of(e.getValue())));
            assertDoesNotThrow(()->runtime.queryForObject("SELECT s2h_validate_structure_policy(?::jsonb)",Object.class,json.writeValueAsString(row)));
        }
        byte[] raw=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);var facts=ru.adops.domain.audit.StaticStructureEvidence.extract(new ru.adops.domain.audit.StaticContentEvidence.Response(target,true,true,200,true,true,List.of(new ru.adops.domain.audit.StaticHtmlEvidence.Header("content-type","text/html; charset=UTF-8")),raw),policy);
        var payloadTree=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(facts);((com.fasterxml.jackson.databind.node.ObjectNode)payloadTree.path("findings")).retain(selected.keySet());String payload=payloadTree.toString(),completion=json.writeValueAsString(Map.of("receipt_sha256",facts.bodySha256(),"body_bytes",raw.length,"http_status",200,"tls_verified",true,"complete_body",true));String sql="SELECT s2h_validate_facts(?::jsonb,?::jsonb,jsonb_populate_record(NULL::s2_live_v2_completion,?::jsonb),?)";
        assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,payload,policies,completion,target));assertEquals(ru.adops.domain.audit.StaticStructureEvidence.LocalVerdict.FAIL,facts.findings().get("M-22").verdict());
        var changed=payloadTree.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("relative")).put("baseAmbiguous",true);assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,changed.toString(),policies,completion,target));
        var forged=payloadTree.deepCopy();forged.put("rawHtml","secret");assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,forged.toString(),policies,completion,target));
        var path=payloadTree.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)path.path("urlPath")).put("maxOccurrences",1);assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,path.toString(),policies,completion,target));
        var missing=payloadTree.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)missing.path("findings").path("M-22")).putArray("missingSources").add("RENDERED_DOM");assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,missing.toString(),policies,completion,target));
        assertFalse(payload.contains("Private content"));assertFalse(payload.contains("../wrong"));assertFalse(payload.contains("partner.example"));assertFalse(payload.contains("More details"));
        String robots="https://example.com/robots.txt";var robotPolicy=new ru.adops.domain.audit.StaticStructureEvidence.Policy(null,null,null,null,null,null,false,null,null,null,Map.of("*",Map.of(ru.adops.domain.audit.StaticStructureEvidence.SignalCategory.SEARCH,ru.adops.domain.audit.StaticStructureEvidence.SignalValue.YES,ru.adops.domain.audit.StaticStructureEvidence.SignalCategory.AI_TRAIN,ru.adops.domain.audit.StaticStructureEvidence.SignalValue.NO)));
        String robotPolicies=json.writeValueAsString(List.of(Map.of("ruleId","M-71","target",Map.of("url",robots,"expectedSignals",Map.of("*",Map.of("search","YES","ai-train","NO"))))));
        for(int status:List.of(200,404)){
            byte[] robotRaw=(status==200?"User-agent: *\nContent-Signal: search=yes, ai-train=yes\n":"missing").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var robotFacts=ru.adops.domain.audit.StaticStructureEvidence.extract(new ru.adops.domain.audit.StaticContentEvidence.Response(robots,true,true,status,true,true,List.of(new ru.adops.domain.audit.StaticHtmlEvidence.Header("content-type","text/plain; charset=UTF-8")),robotRaw),robotPolicy);
            var robotDoc=(com.fasterxml.jackson.databind.node.ObjectNode)json.valueToTree(robotFacts);((com.fasterxml.jackson.databind.node.ObjectNode)robotDoc.path("findings")).retain("M-71");
            String robotCompletion=json.writeValueAsString(Map.of("receipt_sha256",robotFacts.bodySha256(),"body_bytes",robotRaw.length,"http_status",status,"tls_verified",true,"complete_body",true));
            assertDoesNotThrow(()->runtime.queryForObject(sql,Object.class,robotDoc.toString(),robotPolicies,robotCompletion,robots));
            if(status==404){((com.fasterxml.jackson.databind.node.ObjectNode)robotDoc.path("contentSignals")).put("unspecifiedExpected",2);assertThrows(DataAccessException.class,()->runtime.queryForObject(sql,Object.class,robotDoc.toString(),robotPolicies,robotCompletion,robots));}
        }
        new StagingDatabaseRoleGuard(runtime).verify();for(String mutation:List.of("UPDATE s2_live_v5_structure_evidence SET normalized_payload='{}'","DELETE FROM s2_live_v5_rule_evidence","TRUNCATE s2_live_v5_structure_evidence"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(mutation)));
    }
    @Test void v027GraphScopedExactStoredReadAndImmutableReceipt(){
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Canonry graph Stage project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://www.example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var manager=new DataSourceTransactionManager(runtimeSource);var repo=new CanonryGraphImportRepository(runtime,new ObjectMapper(),manager);
        var b=new ru.adops.app.connector.canonry.CanonryGraphConnector.Binding(ws1,project,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"lab-ref",ru.adops.app.connector.canonry.CanonryGraphConnector.VERSION,"project1","provider_id","www.example.com","example.com",config);
        String key=UUID.randomUUID().toString();var queued=repo.create(b,HASH,principal,"run1",key,config,b.providerProjectId(),b.providerProjectName(),b.expectedDomain(),b.providerSiteKey(),HASH);
        assertEquals(queued,repo.replay(ws1,project,principal,b.connectorId(),"run1",key,config,b.providerProjectId(),b.providerProjectName(),b.expectedDomain(),b.providerSiteKey(),HASH).orElseThrow());
        var claim=repo.claim(b,HASH).orElseThrow();assertTrue(repo.current(claim,b,HASH));
        var request=new ru.adops.app.connector.canonry.CanonryGraphConnector.Request(ws1,project,b.connectorId(),queued.id(),"run1");
        // Freeze one selected-run timestamp for all six responses; fixture derives the UTC date from it.
        var observedAt=java.time.Instant.now().minus(java.time.Duration.ofDays(2)).truncatedTo(java.time.temporal.ChronoUnit.DAYS);
        var graph=new ru.adops.app.connector.canonry.CanonryGraphConnector(b,get->{
            assertTrue(repo.current(claim,b,HASH));var intent=repo.reserveRead(claim,b,HASH,get);assertTrue(intent.allowed());assertTrue(intent.newlyIssued());assertTrue(repo.current(claim,b,HASH));
            var prior=repo.reserveRead(claim,b,HASH,get);assertFalse(prior.allowed());assertFalse(prior.newlyIssued());
            var reply=ru.adops.app.connector.canonry.CanonryGraphWorkflowFixture.response(b,request,get,observedAt);
            assertTrue(repo.completeRead(claim,intent.intentId(),b,HASH,"COMPLETE",FixtureRegistry.sha(reply.body()),reply.body().length,reply.fetchedAt()));return reply;
        },java.time.Clock.systemUTC());
        var receipt=graph.importExisting(request);assertEquals(6,receipt.sources().size());assertEquals(2,receipt.pages().size());assertEquals(1,receipt.edges().size());assertFalse(receipt.authorizesMetricPass());
        assertEquals(observedAt,receipt.observedAt());
        assertTrue(repo.finish(claim,b,HASH,receipt));assertFalse(repo.current(claim,b,HASH));var saved=repo.get(ws1,project,queued.id(),principal).orElseThrow();assertEquals("COMPLETED",saved.run().status());assertEquals(receipt,saved.result().receipt());assertFalse(saved.result().authorizesMetricPass());
        assertEquals(6,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_graph_intent WHERE import_id=?",Integer.class,queued.id())));assertEquals(6,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_graph_response WHERE import_id=? AND http_status=200",Integer.class,queued.id())));assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_graph_result WHERE import_id=?",Integer.class,queued.id())));
        assertEquals(saved.run(),repo.replay(ws1,project,principal,b.connectorId(),"run1",key,config,b.providerProjectId(),b.providerProjectName(),b.expectedDomain(),b.providerSiteKey(),HASH).orElseThrow());
        assertThrows(CanonryGraphImportRepository.Problem.class,()->repo.replay(ws1,project,principal,b.connectorId(),"run2",key,config,b.providerProjectId(),b.providerProjectName(),b.expectedDomain(),b.providerSiteKey(),HASH));
        String raw=in(ws1,()->runtime.queryForObject("SELECT receipt::text FROM s3_canonry_graph_result WHERE import_id=?",String.class,queued.id()));assertFalse(raw.contains("https://www.example.com/"));assertFalse(raw.contains("lab-ref"));assertFalse(raw.contains("anchor text"));
        var stored=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),manager);
        var page0=receipt.pages().getFirst();var page1=receipt.pages().get(1);
        var policies=List.of(new CanonryGraphEvaluator.Policy("M-31",List.of(new CanonryGraphEvaluator.HierarchyTarget(page0.urlSha256(),page0.parentPathSha256())),null,null),
             new CanonryGraphEvaluator.Policy("M-38",null,List.of(page1.urlSha256()),null),
             new CanonryGraphEvaluator.Policy("M-46",null,null,List.of(new CanonryGraphEvaluator.PaginationPair(page0.urlSha256(),page1.urlSha256()))));
        var selection=List.of(new StoredImportRepository.SourceSelection("CANONRY_GRAPH",queued.id()));
        var plan=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-31","M-38","M-46"),selection,90,List.of(),policies);
        assertEquals("stored-import-evaluator-v5",plan.evaluatorRevision());assertEquals("FRESH",plan.sources().getFirst().freshness());assertEquals(policies,plan.graphPolicies());
        assertEquals(plan,stored.getPlan(ws1,project,principal,plan.planId()));assertThrows(StoredImportRepository.Problem.class,()->stored.getPlan(ws2,project,principal,plan.planId()));
        StoredImportRepository.Evaluator evaluate=(p0,data)->p0.ruleIds().stream().map(rid->{
            var policy=p0.graphPolicies().stream().filter(x->x.ruleId().equals(rid)).findFirst().orElse(null);
            var o=CanonryGraphEvaluator.evaluate(rid,policy,new CanonryGraphEvaluator.Selection(ws1,project,config,queued.id(),p0.sources().getFirst().normalizedSha256(),p0.createdAt(),p0.maxAgeDays()),receipt);
            return new StoredImportRepository.Outcome(rid,"COMPLETED",o.verdict(),o.complete(),o.reasonCodes(),o.missingSources(),o.evidence().stream().map(e->new StoredImportRepository.EvidenceRef("CANONRY_GRAPH",queued.id(),e.kind(),e.ordinal())).toList(),o.matchedEvidenceCount(),o.omittedEvidenceCount());
        }).toList();
        var runKey=UUID.randomUUID().toString();
        assertThrows(DataAccessException.class,()->stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),runKey,(p0,data)->evaluate.evaluate(p0,data).stream().map(o->o.ruleId().equals("M-38")?new StoredImportRepository.Outcome(o.ruleId(),o.status(),"FAIL",false,o.reasonCodes(),o.missingSources(),o.evidence(),o.matchedEvidenceCount(),o.omittedEvidenceCount()):o).toList()));
        var audited=stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),runKey,evaluate);assertEquals(audited,stored.launch(ws1,project,principal,plan.planId(),plan.planHash(),runKey,(p0,data)->{throw new AssertionError("replay evaluated");}));
        assertEquals(3,audited.selected());assertEquals(0,audited.verdictCounts().get("FAIL"));assertTrue(stored.rules(ws1,project,principal,audited.runId()).stream().noneMatch(r->r.complete()||Set.of("PASS","FAIL").contains(r.verdict())));
        assertTrue(stored.evidence(ws1,project,principal,audited.runId()).stream().anyMatch(e->e.kind().equals("EDGE")&&e.graphRow()!=null));
        var stale=stored.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-38"),selection,1,List.of(),List.of(policies.get(1)));assertEquals("STALE",stale.sources().getFirst().freshness());
        var staleRun=stored.launch(ws1,project,principal,stale.planId(),stale.planHash(),UUID.randomUUID().toString(),evaluate);assertEquals("NO_DATA",stored.rules(ws1,project,principal,staleRun.runId()).getFirst().verdict());assertTrue(stored.evidence(ws1,project,principal,staleRun.runId()).isEmpty());
        new StagingDatabaseRoleGuard(runtime).verify();for(String mutation:List.of("UPDATE s3_canonry_graph_import SET provider_site_key='foreign.invalid'","DELETE FROM s3_canonry_graph_intent","TRUNCATE s3_canonry_graph_result","UPDATE s3_canonry_graph_response SET http_status=201"))assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(mutation)));
    }
    @Test void v029FixtureOAuthGrantLifecycleNonceFenceAndNoRefreshRead()throws Exception{
        UUID project=UUID.randomUUID(),config=UUID.randomUUID(),proof=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture OAuth project')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var scopes=new DomainScopeRepository(runtime,new ObjectMapper());var claim=in(ws1,()->scopes.createClaim(ws1,project,principal,"example.com"));
        in(ws1,()->{runtime.update("INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256) VALUES(?,?,?,?,clock_timestamp()+interval '1 hour',?)",ws1,project,claim.id(),proof,HASH);return true;});
        in(ws1,()->scopes.createScope(ws1,project,principal,List.of(new DomainScopeRepository.Target("https://example.com/",claim.id(),null))));
        UUID scope=in(ws1,()->runtime.queryForObject("SELECT id FROM s2_scope_version WHERE workspace_id=? AND project_id=?",UUID.class,ws1,project));
        var repo=new GscOAuthGrantRepository(runtime,new DataSourceTransactionManager(runtimeSource));assertTrue(repo.current(ws1,project,principal,true).eligible());assertTrue(repo.status(ws1,project,principal).isEmpty());
        byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);String keyId="fixture-aead-key";
        try{
            var b=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,UUID.randomUUID(),config,scope,HASH,HASH);
            var state=new ru.adops.app.connector.gsc.GscOAuthSafety.StateBinding(b,principal,HASH);
            try(var issued=ru.adops.app.connector.gsc.GscOAuthSafety.issue(state,java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS))){
                var verifier=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(b,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.ATTEMPT_PKCE,keyId,1),key,issued.verifier());
                var pending=repo.issue(issued.pending(),keyId,verifier);
                assertEquals(pending,repo.lookup(ws1,project,b.id(),principal).orElseThrow().pending());assertThrows(GscOAuthGrantRepository.Problem.class,()->repo.lookup(ws2,project,b.id(),principal));
                try(var ex=java.util.concurrent.Executors.newFixedThreadPool(2)){
                    var a=ex.submit(()->repo.reserve(pending,keyId));var z=ex.submit(()->repo.reserve(pending,keyId));assertEquals(1,(a.get().isPresent()?1:0)+(z.get().isPresent()?1:0));
                }
                assertTrue(repo.currentExchange(pending));assertTrue(repo.lookup(ws1,project,b.id(),principal).isEmpty());assertTrue(repo.reserve(pending,keyId).isEmpty());
                UUID grant=UUID.randomUUID();var gb=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,grant,config,scope,HASH,HASH);
                var tokenResponse=("{\"token_type\":\"Bearer\",\"scope\":\""+ru.adops.app.connector.gsc.GscOAuthSafety.SCOPE+"\",\"access_token\":\"fixture-access\",\"refresh_token\":\"fixture-refresh\",\"expires_in\":3600}").getBytes(StandardCharsets.UTF_8);
                try(var tokens=ru.adops.app.connector.gsc.GscOAuthSafety.parseTokenResponse(tokenResponse,ru.adops.app.connector.gsc.GscOAuthSafety.Exchange.NEW_GRANT,java.time.Instant.now())){
                    var refresh=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(gb,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.GRANT_REFRESH,keyId,1),key,tokens.refresh().orElseThrow());
                    var now=java.time.Instant.now();var until=now.plus(java.time.Duration.ofDays(1));
                    assertThrows(GscOAuthGrantRepository.Problem.class,()->repo.finish(pending,grant,"SITE_OWNER",now,until,keyId,verifier)); // same nonce across verifier and refresh
                    assertTrue(repo.currentExchange(pending));assertTrue(repo.finish(pending,grant,"SITE_OWNER",java.time.Instant.now(),until,keyId,refresh));
                }
                var active=repo.status(ws1,project,principal,HASH).orElseThrow();assertEquals("ACTIVE",active.status());assertTrue(active.fixtureOnly());assertFalse(repo.currentExchange(pending));
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT ciphertext IS NULL FROM s3_gsc_grant_attempt WHERE id=?",Boolean.class,b.id())));
                assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT ciphertext FROM s3_gsc_grant_secret WHERE grant_id=?",byte[].class,grant)));
                assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_gsc_grant_secret WHERE grant_id=?",grant)));
                var b2=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,UUID.randomUUID(),config,scope,HASH,HASH);
                try(var next=ru.adops.app.connector.gsc.GscOAuthSafety.issue(new ru.adops.app.connector.gsc.GscOAuthSafety.StateBinding(b2,principal,HASH),java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS))){
                    var ver2=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(b2,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.ATTEMPT_PKCE,keyId,1),key,next.verifier());
                    var p2=repo.issue(next.pending(),keyId,ver2);assertTrue(repo.reserve(p2,keyId).isPresent());
                    UUID grant2=UUID.randomUUID();var gb2=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,grant2,config,scope,HASH,HASH);
                    java.time.Instant verified=java.time.Instant.now(),expiry=verified.plusSeconds(8);
                    try(var tokens2=ru.adops.app.connector.gsc.GscOAuthSafety.parseTokenResponse(tokenResponse,ru.adops.app.connector.gsc.GscOAuthSafety.Exchange.NEW_GRANT,verified)){
                        var refresh2=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(gb2,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.GRANT_REFRESH,keyId,1),key,tokens2.refresh().orElseThrow());
                        assertTrue(repo.finish(p2,grant2,"SITE_OWNER",verified,expiry,keyId,refresh2));
                    }
                    assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(grant_id)::int FROM s3_gsc_grant_secret WHERE grant_id=?",Integer.class,grant)));
                    var b3=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,UUID.randomUUID(),config,scope,HASH,HASH);
                    try(var third=ru.adops.app.connector.gsc.GscOAuthSafety.issue(new ru.adops.app.connector.gsc.GscOAuthSafety.StateBinding(b3,principal,HASH),java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS))){
                        var ver3=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(b3,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.ATTEMPT_PKCE,keyId,1),key,third.verifier());
                        var p3=repo.issue(third.pending(),keyId,ver3);assertTrue(repo.reserve(p3,keyId).isPresent());
                        assertTrue(repo.disconnect(ws1,project,principal,grant));assertTrue(repo.currentExchange(p3)); // historical ID does not cancel latest reconnect
                        long wait=Math.max(0,java.time.Duration.between(java.time.Instant.now(),expiry.plusMillis(100)).toMillis());Thread.sleep(wait);
                        assertEquals("EXPIRED",repo.status(ws1,project,principal).orElseThrow().status());
                        assertTrue(repo.disconnect(ws1,project,principal,grant2));assertFalse(repo.currentExchange(p3));assertTrue(repo.disconnect(ws1,project,principal,grant2));
                        assertEquals("CANCELLED",in(ws1,()->runtime.queryForObject("SELECT status FROM s3_gsc_grant_attempt WHERE id=?",String.class,b3.id())));
                    }
                    assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(grant_id)::int FROM s3_gsc_grant_secret WHERE grant_id=?",Integer.class,grant2)));
                }
                assertEquals("EXPIRED",repo.status(ws1,project,principal).orElseThrow().status());assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_gsc_grant WHERE id=?",Integer.class,grant)));
                new StagingDatabaseRoleGuard(runtime).verify();
                owner.execute("GRANT SELECT(ciphertext) ON s3_gsc_grant_secret TO adops_runtime");try{assertThrows(IllegalStateException.class,()->new StagingDatabaseRoleGuard(runtime).verify());}finally{owner.execute("REVOKE SELECT(ciphertext) ON s3_gsc_grant_secret FROM adops_runtime");}
            }
        }finally{Arrays.fill(key,(byte)0);}
    }

    @Test void v030DedicatedReadRoleAndUndeterminedRefreshCancellation()throws Exception{
        assertTrue(runtime.queryForObject("SELECT NOT rolcanlogin AND NOT rolsuper AND NOT rolbypassrls FROM pg_roles WHERE rolname='adops_gsc_fixture_worker'",Boolean.class));
        assertThrows(DataAccessException.class,()->runtime.execute("SET ROLE adops_gsc_fixture_worker"));
        assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT count(*) FROM s3_gsc_fixture_worker_binding",Long.class));
        assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT count(*) FROM s3_gsc_fixture_inspection_quota_slot",Long.class));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID(),proof=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture read worker test')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var scopes=new DomainScopeRepository(runtime,new ObjectMapper());var domainClaim=in(ws1,()->scopes.createClaim(ws1,project,principal,"example.com"));
        in(ws1,()->{runtime.update("INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256) VALUES(?,?,?,?,clock_timestamp()+interval '1 hour',?)",ws1,project,domainClaim.id(),proof,HASH);return true;});
        in(ws1,()->scopes.createScope(ws1,project,principal,List.of(new DomainScopeRepository.Target("https://example.com/",domainClaim.id(),null))));
        UUID scope=in(ws1,()->runtime.queryForObject("SELECT id FROM s2_scope_version WHERE workspace_id=? AND project_id=?",UUID.class,ws1,project));
        String property="sc-domain:example.com",url="https://example.com/",propertyHash=ru.adops.app.connector.gsc.GscIndexSitemapsConnector.sha(property),
            urlHash=ru.adops.app.connector.gsc.GscIndexSitemapsConnector.sha(url),descriptor="b".repeat(64),readDescriptor="c".repeat(64),clientHash="d".repeat(64);
        var tm=new DataSourceTransactionManager(runtimeSource);var oauthRepo=new GscOAuthGrantRepository(runtime,tm);byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        UUID grant=UUID.randomUUID();String keyId="fixture-gsc-read-key";
        try{
            var ab=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,UUID.randomUUID(),config,scope,propertyHash,descriptor);
            var gb=new ru.adops.app.connector.gsc.GscOAuthSafety.Binding(ws1,project,grant,config,scope,propertyHash,descriptor);
            try(var issued=ru.adops.app.connector.gsc.GscOAuthSafety.issue(new ru.adops.app.connector.gsc.GscOAuthSafety.StateBinding(ab,principal,HASH),java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS))){
                var verifier=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(ab,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.ATTEMPT_PKCE,keyId,1),key,issued.verifier());
                var pending=oauthRepo.issue(issued.pending(),keyId,verifier);assertTrue(oauthRepo.reserve(pending,keyId).isPresent());
                var tokenResponse=("{\"token_type\":\"Bearer\",\"scope\":\""+ru.adops.app.connector.gsc.GscOAuthSafety.SCOPE+"\",\"access_token\":\"fixture-access\",\"refresh_token\":\"fixture-refresh\",\"expires_in\":3600}").getBytes(StandardCharsets.UTF_8);
                try(var tokens=ru.adops.app.connector.gsc.GscOAuthSafety.parseTokenResponse(tokenResponse,ru.adops.app.connector.gsc.GscOAuthSafety.Exchange.NEW_GRANT,java.time.Instant.now())){
                    var refresh=ru.adops.app.connector.gsc.GscOAuthSafety.seal(new ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext(gb,ru.adops.app.connector.gsc.GscOAuthSafety.Purpose.GRANT_REFRESH,keyId,1),key,tokens.refresh().orElseThrow());
                    var now=java.time.Instant.now();assertTrue(oauthRepo.finish(pending,grant,"SITE_OWNER",now,now.plusSeconds(1800),keyId,refresh));
                }
            }
            var repo=new GscReadRepository(runtime,tm);var current=repo.current(ws1,project,principal,true);assertEquals("ACTIVE",current.grant().status());
            var mapper=new ObjectMapper();var inspections=mapper.createArrayNode().add(mapper.createObjectNode().put("scopeOrdinal",1).put("urlSha256",urlHash));
            var requests=mapper.createArrayNode();
            String base="https://www.googleapis.com/webmasters/v3/sites/sc-domain%3Aexample.com";
            requests.add(v030Request(mapper,1,"PROPERTY","GET",base,"",null));
            requests.add(v030Request(mapper,2,"INSPECT","POST","https://searchconsole.googleapis.com/v1/urlInspection/index:inspect","{\"inspectionUrl\":\"https://example.com/\",\"siteUrl\":\"sc-domain:example.com\",\"languageCode\":\"en-US\"}",urlHash));
            requests.add(v030Request(mapper,3,"PROPERTY_RECHECK","GET",base,"",null));
            var f=new GscReadModels.FrozenPlan(ws1,project,config,scope,current.scopeSha256(),current.grant(),"DOMAIN",readDescriptor,clientHash,
                v030Records("gsc-index-sitemaps-v1:inventory","1",url),v030Records("gsc-index-sitemaps-v1:selection","inspect","1",url,"list","false","detail","0"),inspections,mapper.createArrayNode(),false,requests);
            var pl=repo.preview(principal,f,property);assertEquals(3,pl.get("expectedReadCount").intValue());UUID plan=UUID.fromString(pl.get("planId").asText());String planSha=pl.get("planSha256").asText(),idem=UUID.randomUUID().toString();
            var registered=repo.register(ws1,project,principal,plan,planSha,idem,readDescriptor,descriptor);UUID jid=UUID.fromString(registered.get("jobId").asText());
            assertEquals(registered,repo.register(ws1,project,principal,plan,planSha,idem,null,null));
            owner.update("INSERT INTO s3_gsc_fixture_worker_binding(role_name,workspace_id,project_id,read_descriptor_sha256,grant_descriptor_sha256,property_sha256,client_sha256) VALUES('adops_gsc_fixture_worker',?,?,?,?,?,?)",ws1,project,readDescriptor,descriptor,propertyHash,clientHash);
            admin.execute("ALTER ROLE adops_gsc_fixture_worker LOGIN PASSWORD 'fixture-only-test-password'");
            try{
                var workerSource=source(stageUrl,"adops_gsc_fixture_worker",PASSWORD);var workerDb=new JdbcTemplate(workerSource);
                var wtx=new TransactionTemplate(new DataSourceTransactionManager(workerSource));
                assertEquals(0,wtx.<Integer>execute(t->{workerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws1.toString());return workerDb.queryForObject("SELECT count(*)::int FROM s3_gsc_grant_secret",Integer.class);}).intValue());
                assertEquals(0,wtx.<Integer>execute(t->{workerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws2.toString());return workerDb.queryForObject("SELECT count(*)::int FROM s1_project",Integer.class);}).intValue());
                assertThrows(DataAccessException.class,()->workerDb.queryForObject("SELECT count(*) FROM s3_gsc_grant_attempt",Long.class));
                assertThrows(DataAccessException.class,()->wtx.execute(t->{workerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws1.toString());workerDb.queryForObject("SELECT set_config('adops.gsc_oauth_actor',?,true)",String.class,principal);
                    return workerDb.update("UPDATE s3_gsc_grant SET status='REVOKED' WHERE id=?",grant);}));
                assertEquals("ACTIVE",oauthRepo.status(ws1,project,principal).orElseThrow().status());
                var worker=GscReadRepository.worker(workerDb,new DataSourceTransactionManager(workerSource));var binding=new GscReadModels.WorkerBinding(ws1,project,readDescriptor,descriptor,propertyHash,clientHash);worker.verify(binding);
                owner.execute("GRANT SELECT(state_sha256) ON s3_gsc_grant_attempt TO adops_gsc_fixture_worker");
                try{assertThrows(GscReadRepository.Problem.class,()->worker.verify(binding));}finally{owner.execute("REVOKE SELECT(state_sha256) ON s3_gsc_grant_attempt FROM adops_gsc_fixture_worker");}
                owner.execute("GRANT UPDATE(name) ON s1_project TO adops_gsc_fixture_worker");
                try{assertThrows(GscReadRepository.Problem.class,()->worker.verify(binding));}finally{owner.execute("REVOKE UPDATE(name) ON s1_project FROM adops_gsc_fixture_worker");}
                worker.verify(binding);
                var c=worker.claim(binding,property).orElseThrow();assertEquals(jid,c.jobId());assertTrue(worker.claim(binding,property).isEmpty());
                assertThrows(GscReadRepository.Problem.class,()->worker.preDial(c,new GscReadModels.Intent(UUID.randomUUID(),0)));
                var refreshDigest=v030Records("gsc-s3j-fixture-refresh-v1",ws1.toString(),project.toString(),c.jobId().toString(),c.leaseId().toString(),grant.toString(),Long.toString(current.grant().generation()),readDescriptor,"1");
                var i=worker.reserve(c,0,"REFRESH",refreshDigest);assertEquals(1,worker.secret(c,i).version());
                worker.preDial(c,i);assertThrows(GscReadRepository.Problem.class,()->worker.preDial(c,i));
                assertEquals("CANCELLED",repo.cancel(ws1,project,principal,jid).get("status").asText());
                assertEquals("REAUTH_REQUIRED",oauthRepo.status(ws1,project,principal).orElseThrow().status());
                assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT count(grant_id)::int FROM s3_gsc_grant_secret WHERE grant_id=?",Integer.class,grant)));
                assertFalse(worker.active(c));assertThrows(GscReadRepository.Problem.class,()->worker.secret(c,i));
                assertEquals(1,repo.detail(ws1,project,principal,jid).get("job").get("refreshUnknownCount").intValue());
                assertEquals("CANCELLED",repo.cancel(ws1,project,principal,jid).get("status").asText());
            }finally{admin.execute("ALTER ROLE adops_gsc_fixture_worker NOLOGIN PASSWORD NULL");}
        }finally{Arrays.fill(key,(byte)0);}
        new StagingDatabaseRoleGuard(runtime).verify();
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode v030Request(ObjectMapper m,int pos,String endpoint,String method,String uri,String body,String selected){
        var o=m.createObjectNode().put("position",pos).put("endpoint",endpoint).put("method",method).put("requestSha256",
            ru.adops.app.connector.gsc.GscIndexSitemapsConnector.sha(method+"\n"+uri+"\n"+ru.adops.app.connector.gsc.GscIndexSitemapsConnector.sha(body)));
        if(selected==null)o.putNull("selectedUrlSha256");else o.put("selectedUrlSha256",selected);return o;
    }
    private static String v030Records(String... records){
        try{var d=MessageDigest.getInstance("SHA-256");for(String x:records){byte[] b=x.getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(b.length).array());d.update(b);}return HexFormat.of().formatHex(d.digest());}
        catch(java.security.NoSuchAlgorithmException e){throw new AssertionError();}
    }
    @Test void v031GeoRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT ON s6_geo_sample TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT ON s6_geo_sample FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6_geo_sha(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6_geo_sha(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(workspace_id) ON s6_geo_sample_ref TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(workspace_id) ON s6_geo_sample_ref FROM adops_runtime");}
        guard.verify();
    }
    @Test void v032AiRobotsRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT ON s2_live_v6_ai_robots_evidence TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT ON s2_live_v6_ai_robots_evidence FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s2i_sha(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s2i_sha(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(workspace_id) ON s2_live_v6_rule_evidence TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(workspace_id) ON s2_live_v6_rule_evidence FROM adops_runtime");}
        guard.verify();
    }
    @Test void v033OwnGraphRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(witness_groups) ON s6_stored_rule_result TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(witness_groups) ON s6_stored_rule_result FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6h_new_rule(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6h_new_rule(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(witness_groups) ON s6_stored_rule_result TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(witness_groups) ON s6_stored_rule_result FROM adops_runtime");}
        guard.verify();
    }
    @Test void v034JointUploadRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(receipt) ON s3_gsc_joint_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_gsc_joint_preview FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT INSERT(preview_id) ON s3_gsc_joint_import TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE INSERT(preview_id) ON s3_gsc_joint_import FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3k_joint_country(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3k_joint_country(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(receipt) ON s3_gsc_joint_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_gsc_joint_preview FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3k_joint_country(text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3k_joint_country(text) TO adops_runtime");}
        guard.verify();
    }
    @Test void v035JointWitnessRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(joint_policies) ON s6_stored_plan TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(joint_policies) ON s6_stored_plan FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT SELECT(joint_witness_groups) ON s6_stored_rule_result TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(joint_witness_groups) ON s6_stored_rule_result FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6i_new_rule(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6i_new_rule(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(joint_policies) ON s6_stored_plan TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(joint_policies) ON s6_stored_plan FROM adops_runtime");}
        owner.execute("GRANT UPDATE(joint_witness_groups) ON s6_stored_rule_result TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(joint_witness_groups) ON s6_stored_rule_result FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6i_new_rule(text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6i_new_rule(text) TO adops_runtime");}
        guard.verify();
    }
    @Test void v036LighthouseReportRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(receipt) ON s3_lighthouse_report_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_lighthouse_report_preview FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT INSERT(raw_file_sha256) ON s3_lighthouse_report_import TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE INSERT(raw_file_sha256) ON s3_lighthouse_report_import FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3l_lighthouse_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3l_lighthouse_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(receipt) ON s3_lighthouse_report_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_lighthouse_report_preview FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3l_lighthouse_token(text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3l_lighthouse_token(text) TO adops_runtime");}
        guard.verify();
    }
    @Test void v037LighthouseEvidenceRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6j_lighthouse_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6j_lighthouse_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT SELECT(normalized_sha256) ON s6_stored_evidence TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(normalized_sha256) ON s6_stored_evidence FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(normalized_sha256) ON s6_stored_evidence TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(normalized_sha256) ON s6_stored_evidence FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6j_expected(s6_stored_plan,text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6j_expected(s6_stored_plan,text) TO adops_runtime");}
        guard.verify();
    }

    @Test void v041BrowserComparisonNormalizedProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Browser comparison fixture')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var parsed=in(ws1,()->runtime.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant());
        var start=parsed.minusSeconds(30);var end=parsed.minusSeconds(10);
        var root=mapper.createObjectNode();
        root.put("schema","browser-comparison-file-v1");root.put("capturedStartAt",ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(start));root.put("capturedEndAt",ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(end));
        root.put("browserFamily","CHROMIUM");root.put("browserVersion","144.0.1");root.put("runSha256",HASH);root.put("releaseSha256","b".repeat(64));root.put("locale","en-US");root.put("region","US");root.put("contextSha256","c".repeat(64));
        var group=root.putArray("groups").addObject();group.put("targetUrl","https://example.com/fixture-non-sensitive-path");group.put("mainSelectorSha256","d".repeat(64));
        var profiles=group.putArray("profiles");
        var profileNames=List.of("DESKTOP_JS_ON","MOBILE_360_JS_ON","MOBILE_390_JS_ON","DESKTOP_JS_OFF");
        for(int i=0;i<4;i++){
            var profile=profiles.addObject();profile.put("profile",profileNames.get(i));boolean failed=i==2;profile.put("state",failed?"TIMEOUT":"CAPTURED");
            profile.put("capturedAt",ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(i==3?end:start));
            if(failed){profile.putNull("finalUrl");profile.putNull("httpStatus");profile.putNull("userAgentSha256");profile.putNull("documentClientWidthCssPx");profile.putNull("documentScrollWidthCssPx");profile.putNull("title");profile.putNull("mainText");profile.putNull("h1Count");profile.putNull("canonical");continue;}
            profile.put("finalUrl","https://example.com/fixture-non-sensitive-path");profile.put("httpStatus",200);profile.put("userAgentSha256",i==1?"e".repeat(64):"f".repeat(64));
            profile.put("documentClientWidthCssPx",i==1?360:1280);profile.put("documentScrollWidthCssPx",i==1?380:1280);profile.put("h1Count",0);
            var title=profile.putObject("title");title.put("state","MEASURED_NONEMPTY");title.put("codePointCount",3);title.put("sha256",(i==1?"3":"1").repeat(64));
            var main=profile.putObject("mainText");main.put("state",i==3?"MEASURED_EMPTY":"MEASURED_NONEMPTY");main.put("codePointCount",i==3?0:3);main.put("sha256",i==3?"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855":"2".repeat(64));
            var canonical=profile.putObject("canonical");canonical.put("state","ABSENT");canonical.putNull("hrefSha256");
        }
        byte[] raw=mapper.writeValueAsBytes(root);
        var binding=new ru.adops.app.connector.browser.BrowserComparisonReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com");
        UUID preview=UUID.randomUUID();
        var receipt=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,preview,parsed,raw);
        String jsonReceipt=mapper.writeValueAsString(receipt);
        assertFalse(jsonReceipt.contains("fixture-non-sensitive-path"));assertFalse(jsonReceipt.contains("targetUrl"));assertFalse(jsonReceipt.contains("finalUrl"));
        assertEquals(receipt.expectedOriginSha256(),in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_origin_sha(?,?,?)",String.class,ws1,project,config)));
        assertEquals(receipt.bindingSha256(),in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_binding_digest(?::jsonb)",String.class,jsonReceipt)));
        assertEquals(receipt.declarationSha256(),in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_declaration_digest(?::jsonb)",String.class,jsonReceipt)));
        assertEquals(receipt.normalizedSha256(),in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_normalized_digest(?::jsonb)",String.class,jsonReceipt)));
        String previewSql="INSERT INTO s3n_browser_comparison_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,created_by,receipt,expires_at,preview_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?::jsonb,clock_timestamp(),?) RETURNING preview_hash";
        String previewHash=in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,preview,config,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),principal,jsonReceipt,HASH));
        var previewRow=in(ws1,()->runtime.queryForMap("SELECT created_at,expires_at,s3n_browser_comparison_preview_proof(p) AS proof FROM s3n_browser_comparison_preview p WHERE id=?",preview));
        assertEquals(Boolean.TRUE,previewRow.get("proof"));
        var created=in(ws1,()->runtime.queryForObject("SELECT created_at FROM s3n_browser_comparison_preview WHERE id=?",java.time.OffsetDateTime.class,preview).toInstant());
        var expiry=in(ws1,()->runtime.queryForObject("SELECT expires_at FROM s3n_browser_comparison_preview WHERE id=?",java.time.OffsetDateTime.class,preview).toInstant());
        assertEquals(ru.adops.app.connector.browser.BrowserComparisonReportParser.previewHash(receipt,principal,created,expiry),previewHash);
        assertEquals(3,in(ws1,()->runtime.queryForObject("SELECT (receipt->>'capturedProfiles')::int FROM s3n_browser_comparison_preview WHERE id=?",Integer.class,preview)));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT (receipt->>'pairDesktopMobile360Eligible')::int FROM s3n_browser_comparison_preview WHERE id=?",Integer.class,preview)));
        assertEquals(0,in(ws1,()->runtime.queryForObject("SELECT (receipt->>'pairDesktopMobile390Eligible')::int FROM s3n_browser_comparison_preview WHERE id=?",Integer.class,preview)));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT (receipt->>'pairDesktopJsToggleEligible')::int FROM s3n_browser_comparison_preview WHERE id=?",Integer.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3n_browser_comparison_preview WHERE id=?",Integer.class,preview)));
        // A rehashed normalized payload does not bypass derived count, profile order, state or bound checks.
        var mutations=List.of(Map.entry("{capturedProfiles}","99"),Map.entry("{groups,0,pairDesktopMobile360Eligible}","false"),Map.entry("{groups,0,profiles,1,profileOrdinal}","4"),Map.entry("{groups,0,profiles,1,documentScrollWidthCssPx}","1"),Map.entry("{groups,0,profiles,3,mainText,sha256}","\""+"a".repeat(64)+"\""),Map.entry("{captureProvenanceVerified}","true"),Map.entry("{capturedStartAt}","\""+ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(start.minusSeconds(1))+"\""));
        for(var mutation:mutations){
            var invalid=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
                WITH altered AS (SELECT jsonb_set(?::jsonb,?::text[],?::jsonb) AS j),
                  rehashed AS (SELECT jsonb_set(j,'{normalizedSha256}',to_jsonb(s3n_browser_comparison_normalized_digest(j))) AS j FROM altered)
                SELECT s3n_browser_comparison_validate(j,?,?,?,'2026-12-23-v1',?,?,clock_timestamp()) FROM rehashed
                """,String.class,jsonReceipt,mutation.getKey(),mutation.getValue(),ws1,project,config,preview,receipt.expectedOriginSha256())));
            assertTrue(invalid.getMostSpecificCause().getMessage().contains("INVALID_BROWSER_COMPARISON_RECEIPT"));
        }
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        String confirmSql="INSERT INTO s3n_browser_comparison_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by,confirm_existing_report,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,true,?,?) RETURNING request_sha256";
        String requestHash=in(ws1,()->runtime.queryForObject(confirmSql,String.class,ws1,project,imported,preview,config,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),previewHash,principal,key,HASH));
        assertEquals(ru.adops.app.connector.browser.BrowserComparisonReportParser.confirmHash(ws1,project,principal,key,preview,previewHash),requestHash);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_import_proof(p,i) FROM s3n_browser_comparison_import i JOIN s3n_browser_comparison_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3n_browser_comparison_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3n_browser_comparison_import WHERE id=?",imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3n_browser_comparison_import WHERE id=?",Integer.class,imported)));

        var used=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(confirmSql,String.class,ws1,project,UUID.randomUUID(),preview,config,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),previewHash,principal,UUID.randomUUID().toString(),HASH)));
        assertEquals("P0414",((SQLException)used.getMostSpecificCause()).getSQLState());
        // parsedAt and capturedEndAt are independently bounded by actual preview createdAt, not each other.
        var duplicateRaw=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),start,raw);
        String duplicateRawJson=mapper.writeValueAsString(duplicateRaw);
        String duplicateRawHash=in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,duplicateRaw.receiptId(),config,duplicateRaw.rawFileSha256(),duplicateRaw.declarationSha256(),duplicateRaw.runSha256(),principal,duplicateRawJson,HASH));
        var dupFile=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(confirmSql,String.class,ws1,project,UUID.randomUUID(),duplicateRaw.receiptId(),config,duplicateRaw.rawFileSha256(),duplicateRaw.declarationSha256(),duplicateRaw.runSha256(),duplicateRawHash,principal,UUID.randomUUID().toString(),HASH)));
        assertEquals("P0415",((SQLException)dupFile.getMostSpecificCause()).getSQLState());
        root.put("browserVersion","144.0.2");byte[] changedRaw=mapper.writeValueAsBytes(root);
        var duplicateRun=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),parsed,changedRaw);
        String duplicateRunJson=mapper.writeValueAsString(duplicateRun);
        String duplicateRunHash=in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,duplicateRun.receiptId(),config,duplicateRun.rawFileSha256(),duplicateRun.declarationSha256(),duplicateRun.runSha256(),principal,duplicateRunJson,HASH));
        var dupRun=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(confirmSql,String.class,ws1,project,UUID.randomUUID(),duplicateRun.receiptId(),config,duplicateRun.rawFileSha256(),duplicateRun.declarationSha256(),duplicateRun.runSha256(),duplicateRunHash,principal,UUID.randomUUID().toString(),HASH)));
        assertEquals("P0416",((SQLException)dupRun.getMostSpecificCause()).getSQLState());



        // Fifty groups, two exact measured device mismatches each -> 150 distinct matched profiles.
        var capRoot=root.deepCopy();capRoot.put("runSha256","9".repeat(64));
        var template=(com.fasterxml.jackson.databind.node.ObjectNode)capRoot.path("groups").get(0);
        var capGroups=capRoot.putArray("groups");
        for(int i=1;i<=50;i++){
            var cg=template.deepCopy();String target="https://example.com/browser-cap-fixture-"+i;cg.put("targetUrl",target);
            var cp=(com.fasterxml.jackson.databind.node.ArrayNode)cg.path("profiles");
            var mobile390=((com.fasterxml.jackson.databind.node.ObjectNode)cp.get(1)).deepCopy();
            mobile390.put("profile","MOBILE_390_JS_ON");mobile390.put("documentClientWidthCssPx",390);mobile390.put("documentScrollWidthCssPx",392);mobile390.put("userAgentSha256","7".repeat(64));cp.set(2,mobile390);
            for(var item:cp)((com.fasterxml.jackson.databind.node.ObjectNode)item).put("finalUrl",target);
            capGroups.add(cg);
        }
        var capReceipt=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),parsed,mapper.writeValueAsBytes(capRoot));
        String capJson=mapper.writeValueAsString(capReceipt);
        String capPreviewHash=in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,capReceipt.receiptId(),config,capReceipt.rawFileSha256(),capReceipt.declarationSha256(),capReceipt.runSha256(),principal,capJson,HASH));
        UUID capImported=UUID.randomUUID();in(ws1,()->runtime.queryForObject(confirmSql,String.class,ws1,project,capImported,capReceipt.receiptId(),config,capReceipt.rawFileSha256(),capReceipt.declarationSha256(),capReceipt.runSha256(),capPreviewHash,principal,UUID.randomUUID().toString(),HASH));
        // Future capture is valid in a parser-only fixture but rejected against DB preview-created clock.
        var futureRoot=root.deepCopy();String futureAt=ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(parsed.plusSeconds(3600));
        futureRoot.put("capturedStartAt",futureAt);futureRoot.put("capturedEndAt",futureAt);
        for(var item:futureRoot.path("groups").get(0).path("profiles"))if(!item.path("capturedAt").isNull())((com.fasterxml.jackson.databind.node.ObjectNode)item).put("capturedAt",futureAt);
        var futureReceipt=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),parsed,mapper.writeValueAsBytes(futureRoot));
        String futureJson=mapper.writeValueAsString(futureReceipt);
        var futureError=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,futureReceipt.receiptId(),config,futureReceipt.rawFileSha256(),futureReceipt.declarationSha256(),futureReceipt.runSha256(),principal,futureJson,HASH)));
        assertEquals("P0419",((SQLException)futureError.getMostSpecificCause()).getSQLState());
        // Exactly ten lifetime/current-hour previews accepted; eleventh insert independently rate-limited.
        for(int i=0;i<6;i++){
            var extra=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
            String extraJson=mapper.writeValueAsString(extra);
            in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,extra.receiptId(),config,extra.rawFileSha256(),extra.declarationSha256(),extra.runSha256(),principal,extraJson,HASH));
        }
        assertEquals(10,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3n_browser_comparison_preview WHERE project_id=?",Integer.class,project)));
        var capped=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
        String cappedJson=mapper.writeValueAsString(capped);
        var rate=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,capped.receiptId(),config,capped.rawFileSha256(),capped.declarationSha256(),capped.runSha256(),principal,cappedJson,HASH)));
        assertEquals("P0412",((SQLException)rate.getMostSpecificCause()).getSQLState());

        // V042 selects the exact existing V041 committed report, independently rederives three outcomes.
        String storedPlanSql="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash";
        String browserSelection="[{\"source\":\"BROWSER_COMPARISON_REPORT\",\"importId\":\""+imported+"\"}]";
        UUID browserPlan=UUID.randomUUID();
        String browserPlanHash=in(ws1,()->runtime.queryForObject(storedPlanSql,String.class,ws1,project,browserPlan,config,principal,"[\"M-18\",\"M-19\",\"M-25\"]",browserSelection,HASH));
        assertEquals("stored-import-evaluator-v11",in(ws1,()->runtime.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,browserPlan)));
        assertEquals("stored-import-evaluator-v1",in(ws1,()->runtime.queryForObject("SELECT s6m_prior_revision(p) FROM s6_stored_plan p WHERE id=?",String.class,browserPlan)));
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_plan_proof(p) FROM s6_stored_plan p WHERE id=?",Boolean.class,browserPlan)));
        assertEquals(browserPlanHash,in(ws1,()->runtime.queryForObject("SELECT s6m_plan_digest(p) FROM s6_stored_plan p WHERE id=?",String.class,browserPlan)));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT (s6m_expected(p,'M-18')->>'matched')::int FROM s6_stored_plan p WHERE id=?",Integer.class,browserPlan)));
        assertEquals(2,in(ws1,()->runtime.queryForObject("SELECT (s6m_expected(p,'M-19')->>'matched')::int FROM s6_stored_plan p WHERE id=?",Integer.class,browserPlan)));
        assertEquals(2,in(ws1,()->runtime.queryForObject("SELECT (s6m_expected(p,'M-25')->>'matched')::int FROM s6_stored_plan p WHERE id=?",Integer.class,browserPlan)));
        assertEquals("PARTIAL",in(ws1,()->runtime.queryForObject("SELECT s6m_expected(p,'M-25')->>'verdict' FROM s6_stored_plan p WHERE id=?",String.class,browserPlan)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(storedPlanSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"M-18\",\"M-05\"]",browserSelection,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(storedPlanSql,String.class,ws1,project,UUID.randomUUID(),config,principal,"[\"M-18\"]",browserSelection.replace("BROWSER_COMPARISON_REPORT","GA4_AI_REFERRAL_CSV"),HASH)));
        assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject("SELECT s6m_browser_comparison_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,false)::text",String.class,ws1,project,config,imported)));
        UUID browserRun=UUID.randomUUID();
        // Direct restricted runtime write. First forge the value in an otherwise exact group to test SQL refusal.
        assertThrows(DataAccessException.class,()->in(ws1,()->{
            insertBrowserRunAndEvidence(project,browserPlan,browserRun,browserPlanHash,imported,receipt.normalizedSha256());
            insertBrowserResult(project,browserPlan,browserRun,"M-18",true);
            return true;
        }));
        in(ws1,()->{
            insertBrowserRunAndEvidence(project,browserPlan,browserRun,browserPlanHash,imported,receipt.normalizedSha256());
            for(String rule:List.of("M-18","M-19","M-25"))insertBrowserResult(project,browserPlan,browserRun,rule,false);
            return true;
        });
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,browserRun)));
        assertEquals(3,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,browserRun)));
        assertEquals(5,in(ws1,()->runtime.queryForObject("SELECT sum(jsonb_array_length(evidence_ids))::int FROM s6_stored_rule_result WHERE run_id=?",Integer.class,browserRun)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,browserRun)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s6_stored_rule_result SET browser_witness_groups='[]' WHERE run_id=?",browserRun)));

        UUID capPlan=UUID.randomUUID();String capSelection="[{\"source\":\"BROWSER_COMPARISON_REPORT\",\"importId\":\""+capImported+"\"}]";
        String capPlanHash=in(ws1,()->runtime.queryForObject(storedPlanSql,String.class,ws1,project,capPlan,config,principal,"[\"M-19\"]",capSelection,HASH));
        var capExpected=in(ws1,()->runtime.queryForMap("SELECT (s6m_expected(p,'M-19')->>'matched')::int AS matched,(s6m_expected(p,'M-19')->>'omitted')::int AS omitted,jsonb_array_length(s6m_expected(p,'M-19')->'refs') AS retained,jsonb_array_length(s6m_expected(p,'M-19')->'browserWitnessGroups') AS group_count FROM s6_stored_plan p WHERE id=?",capPlan));
        assertEquals(150,capExpected.get("matched"));assertEquals(51,capExpected.get("omitted"));assertEquals(99,capExpected.get("retained"));assertEquals(66,capExpected.get("group_count"));
        UUID capRun=UUID.randomUUID();
        in(ws1,()->{insertBrowserRunAndEvidence(project,capPlan,capRun,capPlanHash,capImported,capReceipt.normalizedSha256());insertBrowserResult(project,capPlan,capRun,"M-19",false);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,capRun)));
        assertEquals(99,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,capRun)));

        // V043 same immutable 50-page receipt gives a deterministic 49-edge path, 50 profiles,
        // zero omitted; M19 keeps its independent V11 prefix and shares existing desktop refs.
        UUID duplicatePlan=UUID.randomUUID();
        String duplicatePlanHash=in(ws1,()->runtime.queryForObject(storedPlanSql,String.class,ws1,project,duplicatePlan,config,principal,"[\"M-19\",\"M-23\"]",capSelection,HASH));
        assertEquals("stored-import-evaluator-v12",in(ws1,()->runtime.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,duplicatePlan)));
        var duplicateExpected=in(ws1,()->runtime.queryForMap("SELECT (q->>'matched')::int AS matched,(q->>'omitted')::int AS omitted,jsonb_array_length(q->'refs') AS retained,jsonb_array_length(q->'browserWitnessGroups') AS group_count FROM (SELECT s6m_expected(p,'M-23') AS q FROM s6_stored_plan p WHERE id=?) x",duplicatePlan));
        assertEquals(50,duplicateExpected.get("matched"));assertEquals(0,duplicateExpected.get("omitted"));assertEquals(50,duplicateExpected.get("retained"));assertEquals(49,duplicateExpected.get("group_count"));
        String adjacencyJson=in(ws1,()->runtime.queryForObject("SELECT (s6m_expected(p,'M-23')->'browserWitnessGroups')::text FROM s6_stored_plan p WHERE id=?",String.class,duplicatePlan));
        var adjacency=mapper.readTree(adjacencyJson);
        for(int i=0;i<49;i++){
            var edge=adjacency.get(i);
            assertEquals("CROSS_PAGE_MAIN_TEXT_EQUAL",edge.path("kind").asText());assertEquals(i+1,edge.path("leftGroupOrdinal").asInt());assertEquals(i+2,edge.path("rightGroupOrdinal").asInt());
            assertEquals(i*4+1,edge.path("leftEvidenceOrdinal").asInt());assertEquals((i+1)*4+1,edge.path("rightEvidenceOrdinal").asInt());assertEquals(3,edge.path("codePointCount").asInt());
        }
        UUID duplicateRunId=UUID.randomUUID();
        assertThrows(DataAccessException.class,()->in(ws1,()->{insertBrowserRunAndEvidence(project,duplicatePlan,duplicateRunId,duplicatePlanHash,capImported,capReceipt.normalizedSha256());insertBrowserResult(project,duplicatePlan,duplicateRunId,"M-23",true);return true;}));
        in(ws1,()->{insertBrowserRunAndEvidence(project,duplicatePlan,duplicateRunId,duplicatePlanHash,capImported,capReceipt.normalizedSha256());insertBrowserResult(project,duplicatePlan,duplicateRunId,"M-19",false);insertBrowserResult(project,duplicatePlan,duplicateRunId,"M-23",false);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,duplicateRunId)));
        assertEquals(116,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,duplicateRunId)));
        assertEquals(49,in(ws1,()->runtime.queryForObject("SELECT jsonb_array_length(browser_witness_groups) FROM s6_stored_rule_result WHERE run_id=? AND rule_id='M-23'",Integer.class,duplicateRunId)));

        // V14 outer missing SERP, actual prior V12 browser-only source remains sufficient.
        var missingSerpRepo=new StoredImportRepository(runtime,new ObjectMapper().findAndRegisterModules(),new DataSourceTransactionManager(runtimeSource));
        var missingSerpPlan=missingSerpRepo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-23","N-44"),List.of(new StoredImportRepository.SourceSelection("BROWSER_COMPARISON_REPORT",capImported)),90,List.of());
        assertEquals("stored-import-evaluator-v14",missingSerpPlan.evaluatorRevision());
        var missingSerpRun=missingSerpRepo.launch(ws1,project,principal,missingSerpPlan.planId(),missingSerpPlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        var missingSerpRules=missingSerpRepo.rules(ws1,project,principal,missingSerpRun.runId());assertEquals("PARTIAL",missingSerpRules.stream().filter(r->r.ruleId().equals("M-23")).findFirst().orElseThrow().verdict());
        var noSerp=missingSerpRules.stream().filter(r->r.ruleId().equals("N-44")).findFirst().orElseThrow();assertEquals("NO_DATA",noSerp.verdict());assertEquals(List.of("SERP_SOURCE_MISSING_OR_STALE"),noSerp.reasonCodes());
        // Source-only V041 cannot be selected as an evaluator input.
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-05\"]',?::jsonb,30,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"BROWSER_COMPARISON_REPORT\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID next=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,next);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3n_browser_comparison_import_proof(p,i) FROM s3n_browser_comparison_import i JOIN s3n_browser_comparison_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,browserRun)));
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_plan_proof(p) FROM s6_stored_plan p WHERE id=?",Boolean.class,browserPlan)));
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,duplicateRunId)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6m_browser_comparison_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text",String.class,ws1,project,config,imported)));

        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(previewSql,String.class,ws1,project,UUID.randomUUID(),config,receipt.rawFileSha256(),receipt.declarationSha256(),receipt.runSha256(),principal,jsonReceipt,HASH)));
    }


    private static void insertBrowserRunAndEvidence(UUID project,UUID plan,UUID run,String planHash,UUID imported,String receiptHash){
        assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,run,plan,principal,planHash,UUID.randomUUID().toString(),HASH));
        runtime.update("""
            INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
            SELECT ?,?,?,gen_random_uuid(),'BROWSER_COMPARISON_REPORT',?,?,'BROWSER_PROFILE',ord FROM (
              SELECT DISTINCT (j->>'ordinal')::int AS ord FROM s6_stored_plan p
              CROSS JOIN LATERAL jsonb_array_elements_text(p.rule_ids) r(rid)
              CROSS JOIN LATERAL jsonb_array_elements(s6m_expected(p,r.rid)->'refs') j
              WHERE p.id=?
            ) q
            """,ws1,project,run,imported,receiptHash,plan);
    }
    private static void insertBrowserResult(UUID project,UUID plan,UUID run,String rid,boolean forge){
        assertEquals(1,runtime.update("""
            INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,browser_witness_groups)
            SELECT ?,?,?,?,'2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
            (SELECT coalesce(jsonb_agg(e.id ORDER BY (j->>'ordinal')::int),'[]'::jsonb) FROM jsonb_array_elements(q->'refs') j JOIN s6_stored_evidence e ON e.ordinal=(j->>'ordinal')::int AND e.run_id=? AND e.workspace_id=? AND e.project_id=? AND e.source='BROWSER_COMPARISON_REPORT'),
            (q->>'matched')::int,(q->>'omitted')::int,
            CASE WHEN ? THEN jsonb_set(s6m_resolve_groups(p,?,q),'{0,deltaCssPx}','9999'::jsonb) ELSE s6m_resolve_groups(p,?,q) END
            FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6m_expected(p,?) AS q) x WHERE p.id=?
            """,ws1,project,run,rid,run,ws1,project,forge,run,run,rid,plan));
    }
    @Test void v041BrowserComparisonCanonicalTokenEnvelopeVectors()throws Exception{
        var fixed=ru.adops.app.connector.browser.BrowserComparisonReportParserTest.fixedReceipt();
        String j=new ObjectMapper().findAndRegisterModules().writeValueAsString(fixed);
        assertEquals("f45c2873f9af11b36b9ac687aa433b0b718dd6a79bf886e8cc50a14aad076ba4",runtime.queryForObject("SELECT s3n_browser_comparison_binding_digest(?::jsonb)",String.class,j));
        assertEquals("7f088c591fa2f0547f750dc57197e49e1f1d3d6adc8fcb1baa9f5faa32446985",runtime.queryForObject("SELECT s3n_browser_comparison_declaration_digest(?::jsonb)",String.class,j));
        assertEquals("4af34c78a422c423edc6353c59668b61d6d0d7cb26515c11a49077a98e9db084",runtime.queryForObject("SELECT s3n_browser_comparison_normalized_digest(?::jsonb)",String.class,j));
        var previewHash=runtime.queryForObject("""
            SELECT s3n_browser_comparison_preview_digest(jsonb_populate_record(NULL::s3n_browser_comparison_preview,
                jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
                'created_at','2026-01-02T00:00:00.000000Z','expires_at','2026-01-02T00:15:00.000000Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("1f547bef9bbf50e3c718ce00719c93f42a834b10fa25a4f78eb161f0512afcc8",previewHash);
        var confirmHash=runtime.queryForObject("""
            SELECT s3n_browser_comparison_request_digest(jsonb_populate_record(NULL::s3n_browser_comparison_import,
                jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','test-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_existing_report',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("75c4d281cf9c48b79e3644d5f5890101ed211f9473aa04f077194b1f50f86d89",confirmHash);
    }



    static UUID seedV046Serp(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("fresh","stale","noeligible","dense","organic","corrected","foreign","unsafe","empty").contains(variant))throw new IllegalArgumentException("SERP synthetic fixture variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant();
        var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(ru.adops.app.connector.serp.SerpAdvancedReportParserTest.fixtureBytes());
        f.put("nativeFileSha256",ru.adops.app.connector.serp.SerpAdvancedReportParser.shaUtf8("V046 synthetic "+UUID.randomUUID()));
        f.put("observedAt",parsed.minusSeconds((variant.equals("stale")?40:1)*86400L).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
        if(variant.equals("dense")){
            f.put("nativeItemsCount",90);var items=f.putArray("items");
            for(int i=1;i<=90;i++){
                var item=items.addObject().put("itemOrdinal",i).put("type","PEOPLE_ALSO_ASK").put("rankGroup",i).put("rankAbsolute",i).put("page",1).put("position","LEFT").putNull("url");
                var d=item.putObject("details").put("questionsState","ARRAY_RETAINED");var qs=d.putArray("questions");
                for(int q=1;q<=30;q++){var question=qs.addObject().put("questionOrdinal",q).put("questionSha256","a".repeat(64)).put("expandedState","NOT_AVAILABLE");question.putArray("answers");question.put("otherExpandedCount",0);}
                d.put("otherChildCount",0);
            }
        }else if(variant.equals("noeligible")){
            var d=(com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/2/details");d.putArray("questions");d.put("otherChildCount",2);
            for(var ref:f.at("/items/3/details/references"))((com.fasterxml.jackson.databind.node.ObjectNode)ref.get("url")).put("state","UNSAFE_OR_UNSUPPORTED").putNull("urlSha256").putNull("hostSha256");
            for(var el:f.at("/items/3/details/elements"))for(var ref:el.path("references"))((com.fasterxml.jackson.databind.node.ObjectNode)ref.get("url")).put("state","UNSAFE_OR_UNSUPPORTED").putNull("urlSha256").putNull("hostSha256");
        }else{
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/1")).set("url",f.at("/items/0/url").deepCopy());
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/3/details/elements/0/references/0/url")).put("state","UNSAFE_OR_UNSUPPORTED").putNull("urlSha256").putNull("hostSha256");
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/3/details/elements/0/references/1/url")).put("hostSha256","b".repeat(64));
        }
        if(variant.equals("organic")){
            var items=(com.fasterxml.jackson.databind.node.ArrayNode)f.get("items");
            var first=(com.fasterxml.jackson.databind.node.ObjectNode)items.get(0);first.put("rankGroup",2).put("rankAbsolute",7).put("page",2).put("position","RIGHT");
            var dup=first.deepCopy().put("itemOrdinal",2).put("rankGroup",3).put("rankAbsolute",8);
            items.insert(1,dup); // distinct retained occurrences, same URL hash, original dense order
        }else if(variant.equals("corrected")){
            f.put("spellState","CORRECTION_REPORTED").put("correctionType","DID_YOU_MEAN").put("correctedQuerySha256","b".repeat(64));
        }else if(variant.equals("foreign")){
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/0/url")).put("hostSha256","b".repeat(64));
        }else if(variant.equals("unsafe")){
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/items/0/url")).put("state","UNSAFE_OR_UNSUPPORTED").putNull("urlSha256").putNull("hostSha256");
        }else if(variant.equals("empty")){
            f.put("nativeItemsCount",0);f.putArray("items");
        }
        byte[] raw=mapper.writeValueAsBytes(f);assertTrue(raw.length<=524288);
        var receipt=ru.adops.app.connector.serp.SerpAdvancedReportParser.parse(new ru.adops.app.connector.serp.SerpAdvancedReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(SERP_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(SERP_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    @Test void v046SerpDenseIndexProofWholeGroupsAndConditionalLargeMatched()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V046 synthetic retained SERP proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV046Serp(runtimeSource,ws1,project,config,principal,"fresh"),stale=seedV046Serp(runtimeSource,ws1,project,config,principal,"stale"),none=seedV046Serp(runtimeSource,ws1,project,config,principal,"noeligible"),dense=seedV046Serp(runtimeSource,ws1,project,config,principal,"dense");
        String sourceSql="SELECT s6p_serp_advanced_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        String proofJson=in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh));var data=mapper.readTree(proofJson);var summary=data.path("source");assertEquals(14,summary.size());assertEquals(38,data.path("receipt").size());assertEquals(37,summary.path("receipt").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",summary.path("freshness").asText());
        assertEquals(ru.adops.app.connector.serp.SerpAdvancedReportParser.shaUtf8("example.com"),summary.path("declaredProjectHostSha256").asText());
        String rowJson=in(ws1,()->runtime.queryForObject("SELECT jsonb_agg(serp_row ORDER BY flat_ordinal)::text FROM s6p_serp_rows((?::jsonb)->'receipt')",String.class,proofJson));
        var rows=mapper.readTree(rowJson);
        assertEquals(8,rows.size());assertEquals("BLOCK",rows.get(0).path("rowKind").asText());assertEquals("ORGANIC",rows.get(0).path("block").path("type").asText());assertEquals("QUESTION",rows.get(3).path("rowKind").asText());assertEquals("TOP_LEVEL",rows.get(5).path("referenceLocation").asText());assertEquals("UNSAFE_OR_UNSUPPORTED",rows.get(6).path("reference").path("url").path("state").asText());assertEquals(8,rows.get(7).path("flatOrdinal").asInt());
        assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var observed=java.time.Instant.parse(summary.path("observationAt").asText());
        String ageSql="SELECT s6p_serp_advanced_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var ids=List.of("N-44","N-45","N-46");var selected=List.of(new StoredImportRepository.SourceSelection("SERP_ADVANCED_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,selected,90,List.of());
        assertEquals("stored-import-evaluator-v14",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(6,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,run.runId())));
        var rules=repo.rules(ws1,project,principal,run.runId());for(var row:rules)assertEquals("PARTIAL",row.verdict());
        var n44=mapper.valueToTree(rules.stream().filter(r->r.ruleId().equals("N-44")).findFirst().orElseThrow());assertEquals(1,n44.path("matchedEvidenceCount").asInt());assertTrue(n44.path("serpWitnessGroups").get(0).path("declaredProjectHostHashMatch").asBoolean());
        var n45=mapper.valueToTree(rules.stream().filter(r->r.ruleId().equals("N-45")).findFirst().orElseThrow());assertEquals(2,n45.path("matchedEvidenceCount").asInt());assertEquals(2,n45.path("serpWitnessGroups").get(0).path("retainedAnswerCount").asInt());assertEquals(1,n45.path("serpWitnessGroups").get(0).path("declaredProjectHostMatchedAnswerCount").asInt());
        var n46=mapper.valueToTree(rules.stream().filter(r->r.ruleId().equals("N-46")).findFirst().orElseThrow());assertEquals(3,n46.path("matchedEvidenceCount").asInt());assertEquals(2,n46.path("serpWitnessGroups").size());assertFalse(n46.path("serpWitnessGroups").get(1).path("declaredProjectHostHashMatch").asBoolean());assertEquals("DIRECT_ELEMENT",n46.path("serpWitnessGroups").get(1).path("referenceLocation").asText());
        for(UUID absent:List.of(stale,none)){
            var noPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,List.of(new StoredImportRepository.SourceSelection("SERP_ADVANCED_OWNER",absent)),90,List.of());
            var noRun=repo.launch(ws1,project,principal,noPlan.planId(),noPlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            for(var no:repo.rules(ws1,project,principal,noRun.runId())){assertEquals("NO_DATA",no.verdict());assertEquals(List.of(absent.equals(stale)?"SERP_SOURCE_MISSING_OR_STALE":"NO_ELIGIBLE_RETAINED_SERP_FEATURE"),no.reasonCodes());assertEquals(0,no.matchedEvidenceCount());}
        }

        // New family can be NO_DATA with only a compatible previously stored PAGE CSV.
        var missingPlan=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",ids,List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",oldPageImport.importId())),90,List.of());
        var missingRun=repo.launch(oldWs,oldProject,oldActor,missingPlan.planId(),missingPlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        for(var no:repo.rules(oldWs,oldProject,oldActor,missingRun.runId())){assertEquals("NO_DATA",no.verdict());assertEquals(List.of("SERP_SOURCE_MISSING_OR_STALE"),no.reasonCodes());assertEquals(0,no.matchedEvidenceCount());}
        var densePlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-45"),List.of(new StoredImportRepository.SourceSelection("SERP_ADVANCED_OWNER",dense)),90,List.of());
        var denseExpected=in(ws1,()->runtime.queryForMap("SELECT (q->>'matched')::int AS matched,(q->>'omitted')::int AS omitted,jsonb_array_length(q->'refs') AS retained,jsonb_array_length(q->'serpWitnessGroups') AS groups FROM (SELECT s6p_expected(p,'N-45') AS q FROM s6_stored_plan p WHERE id=?) a",densePlan.planId()));
        assertEquals(2790,denseExpected.get("matched"));assertEquals(2690,denseExpected.get("omitted"));assertEquals(100,denseExpected.get("retained"));assertEquals(96,denseExpected.get("groups"));
        var denseRun=repo.launch(ws1,project,principal,densePlan.planId(),densePlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,denseRun.runId())));
        assertEquals(2790,repo.rules(ws1,project,principal,denseRun.runId()).get(0).matchedEvidenceCount());assertEquals(100,repo.evidence(ws1,project,principal,denseRun.runId()).size());
        // Restricted runtime, correct evidence identities but forged group host boolean.
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-44"),selected,90,List.of());UUID rawRun=UUID.randomUUID();
        assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'SERP_ADVANCED_OWNER',?,?,'SERP_ROW',(j->>'ordinal')::int FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6p_expected(p,'N-44')->'refs') j WHERE p.id=?
                """,ws1,project,rawRun,fresh,summary.path("normalizedSha256").asText(),rawPlan.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                SELECT ?,?,?,'N-44','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='SERP_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,0,jsonb_set(s6p_resolve_groups(p,?,q),'{0,declaredProjectHostHashMatch}','false'::jsonb)
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6p_expected(p,'N-44') AS q) x WHERE p.id=?
                """,ws1,project,rawRun,rawRun,rawRun,rawPlan.planId());return true;
        }));
        // Raw DB plan rejects old residual rule without compatible old source.
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"N-44\",\"M-05\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"SERP_ADVANCED_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V14 exact replay must not evaluate");}));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
    }

    @Test void v047DirectOrganicPositionsProofAndScopedReplay()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V047 synthetic organic position proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV046Serp(runtimeSource,ws1,project,config,principal,"organic");
        var selected=List.of(new StoredImportRepository.SourceSelection("SERP_ADVANCED_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-12","N-44","N-45","N-46"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v15",plan.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6q_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,plan.planId())));
        assertEquals(2,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").get(0).path("ordinal").asInt());assertEquals(2,expected.path("refs").get(1).path("ordinal").asInt());assertFalse(expected.has("serpWitnessGroups"));assertEquals("RETAINED_DECLARED_ORGANIC_POSITION",expected.path("reasonCodes").get(0).asText());
        String key=UUID.randomUUID().toString();var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(8,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).stream().filter(r->r.ruleId().equals("S-12")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertEquals("PARTIAL",result.verdict());assertEquals("COMPLETED",result.status());assertEquals(2,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertFalse(encoded.path("complete").asBoolean());assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertEquals(List.of("RETAINED_DECLARED_ORGANIC_POSITION"),result.reasonCodes());
        var evidence=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n;}).filter(e->"ORGANIC".equals(e.path("serpRow").path("block").path("type").asText())).toList();
        assertEquals(2,evidence.size());var first=evidence.stream().filter(e->e.path("serpRow").path("flatOrdinal").asInt()==1).findFirst().orElseThrow().path("serpRow").path("block");
        var second=evidence.stream().filter(e->e.path("serpRow").path("flatOrdinal").asInt()==2).findFirst().orElseThrow().path("serpRow").path("block");
        assertEquals(first.path("url").path("urlSha256"),second.path("url").path("urlSha256"));assertEquals(2,first.path("rankGroup").asInt());assertEquals(7,first.path("rankAbsolute").asInt());assertEquals(2,first.path("page").asInt());assertEquals("RIGHT",first.path("position").asText());
        for(var variant:List.of("stale","corrected","foreign","unsafe","empty")){
            UUID id=seedV046Serp(runtimeSource,ws1,project,config,principal,variant);
            var noPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-12"),List.of(new StoredImportRepository.SourceSelection("SERP_ADVANCED_OWNER",id)),90,List.of());
            var noRun=repo.launch(ws1,project,principal,noPlan.planId(),noPlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,noRun.runId())));
            var no=repo.rules(ws1,project,principal,noRun.runId()).getFirst();
            assertEquals("NO_DATA",no.verdict());assertEquals(0,no.matchedEvidenceCount());assertEquals(0,no.omittedEvidenceCount());assertEquals(List.of(variant.equals("stale")?"FRESH_COMPATIBLE_SERP_REQUIRED":variant.equals("corrected")?"SERP_QUERY_CORRECTION_REPORTED":"NO_RETAINED_PROJECT_ORGANIC_POSITION"),no.reasonCodes());assertTrue(repo.evidence(ws1,project,principal,noRun.runId()).isEmpty());
        }
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("S-12"),List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",oldPageImport.importId())),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_SERP_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).getFirst().reasonCodes());
        // Direct restricted SQL cannot admit old residual rules solely on SERP, or forge/ref-order a direct result.
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"S-12\",\"M-05\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"SERP_ADVANCED_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-12"),selected,90,List.of());
        for(String forged:List.of("ORDER","WRONG_ROW","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'SERP_ADVANCED_OWNER',?,p.sources->0->>'normalizedSha256','SERP_ROW',CASE WHEN ?='WRONG_ROW' AND (j->>'ordinal')::int=2 THEN 3 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6q_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'S-12','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6q_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://sub.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V15 exact replay must not reevaluate");}));
        assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
    }
    @Test void v047OrganicProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6q_expected(s6_stored_plan) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6q_expected(s6_stored_plan) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6q_rule_proof(s6_stored_plan,s6_stored_rule_result) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6q_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM PUBLIC");}
        guard.verify();
    }
    @Test void v046SerpEvidenceAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6p_serp_advanced_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6p_serp_advanced_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6p_serp_rows(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6p_serp_rows(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(serp_witness_groups) ON s6_stored_rule_result TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(serp_witness_groups) ON s6_stored_rule_result FROM adops_runtime");}
        guard.verify();
    }


    static UUID seedV049Delivery(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("fresh","balanced","skew","only","empty","stale").contains(variant))throw new IllegalArgumentException("V049 synthetic delivery variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '60 seconds'",java.time.OffsetDateTime.class).toInstant();
        var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest.fixtureBytes());
        f.put("nativeFileSha256",ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.shaUtf8("V049 synthetic "+UUID.randomUUID()));
        f.put("observedAt",ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.timestamp(parsed.plusSeconds(30).minusSeconds(variant.equals("stale")?40*86400L:0)));
        if(Set.of("balanced","skew","only").contains(variant)){
            for(int ai=0;ai<2;ai++){
                int n=ai==0?100:variant.equals("balanced")?100:variant.equals("skew")?1:0;
                var a=(com.fasterxml.jackson.databind.node.ObjectNode)f.path("audits").get(ai);
                a.put("reportedItemCount",n*3).put("retainedItemCount",n).put("omittedZeroCount",n).put("omittedUnsupportedCount",n).put("omittedLimitCount",0);
                var items=a.putArray("items");
                for(int oi=1;oi<=n;oi++){
                    var row=items.addObject().put("ordinal",oi*3).put("resourceUrlSha256","a".repeat(64)).put("totalBytes",1000).put("wastedBytes",1);
                    if(ai==0)row.putNull("cacheLifetimeMs");else row.put("cacheLifetimeMs",oi==1?0:315360000000L);
                }
            }
        }else if(variant.equals("empty")){
            var a=(com.fasterxml.jackson.databind.node.ObjectNode)f.path("audits").get(0);
            a.put("state","MISSING").putNull("reportedItemCount").putNull("retainedItemCount").putNull("omittedZeroCount").putNull("omittedUnsupportedCount").putNull("omittedLimitCount").putArray("items");
            var b=(com.fasterxml.jackson.databind.node.ObjectNode)f.path("audits").get(1);
            b.put("reportedItemCount",0).put("retainedItemCount",0).put("omittedZeroCount",0).put("omittedUnsupportedCount",0).put("omittedLimitCount",0).putArray("items");
        }
        byte[] raw=mapper.writeValueAsBytes(f);
        var receipt=ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.parse(new ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(DELIVERY_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(DELIVERY_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    @Test void v049DeliveryFairDirectWitnessesAndScopeProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V049 synthetic delivery retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length>=CASE column_name WHEN 'source' THEN length('LIGHTHOUSE_DELIVERY_OWNER') ELSE length('LIGHTHOUSE_DELIVERY_ROW') END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV049Delivery(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6r_lighthouse_delivery_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(28,data.path("receipt").size());assertEquals(28,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("SOURCE_OBSERVED_AT",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").at("/audits/0").has("items"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/observedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6r_lighthouse_delivery_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X8"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v16",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(4,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_DELIVERY_DIAGNOSTIC_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));
        var actualSlots=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(1,4,501,502),actualSlots);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("lighthouseDeliveryRow");}).toList();
        assertEquals(4,rows.size());assertEquals(2,rows.stream().filter(e->"TEXT_COMPRESSION".equals(e.path("auditKind").asText())).count());
        assertTrue(rows.stream().anyMatch(e->"CACHE_TTL".equals(e.path("auditKind").asText())&&e.path("ordinal").asInt()==1&&e.path("cacheLifetimeMs").asLong()==0));assertTrue(rows.stream().anyMatch(e->"CACHE_TTL".equals(e.path("auditKind").asText())&&e.path("ordinal").asInt()==2&&e.path("cacheLifetimeMs").asLong()==315360000000L));
        for(String variant:List.of("balanced","skew","only","empty","stale")){
            UUID id=seedV049Delivery(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X8"),List.of(new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6r_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=switch(variant){case "balanced"->200;case "skew"->101;case "only"->100;default->0;};int linked=Math.min(matched,100);
            assertEquals(matched,expected.path("matched").asInt());assertEquals(matched-linked,expected.path("omitted").asInt());assertEquals(linked,expected.path("refs").size());
            int text=0,cache=0,prev=0;for(var ref:expected.path("refs")){int slot=ref.path("ordinal").asInt();assertTrue(slot>prev);prev=slot;if(slot<=500)text++;else cache++;}
            assertEquals(switch(variant){case "balanced"->50;case "skew"->99;case "only"->100;default->0;},text);assertEquals(switch(variant){case "balanced"->50;case "skew"->1;default->0;},cache);
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(matched-linked,rr.omittedEvidenceCount());assertEquals(linked,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(linked==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("stale")?"FRESH_COMPATIBLE_LIGHTHOUSE_DELIVERY_REQUIRED":"NO_RETAINED_DELIVERY_DIAGNOSTIC"),rr.reasonCodes());}
        }
        // Old compatible source with a real residual rule permits M-X8 missing. M-X8-only cannot admit an unrelated old source.
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-X8","M-05"),List.of(new StoredImportRepository.SourceSelection("GSC_PAGE_CSV",oldPageImport.importId())),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_LIGHTHOUSE_DELIVERY_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("M-X8")).findFirst().orElseThrow().reasonCodes());
        // Direct SQL rejects selected delivery for a prior rule and rejects delivery-only selection for residual old rules.
        for(String rules:List.of("[\"S-12\"]","[\"M-X8\",\"S-12\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-X8\"]',?::jsonb,90,'[]',clock_timestamp(),?)",oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-X8"),selected,90,List.of());
        for(String forged:List.of("ORDER","WRONG_SLOT","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'LIGHTHOUSE_DELIVERY_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'SERP_ROW' ELSE 'LIGHTHOUSE_DELIVERY_ROW' END,CASE WHEN ?='WRONG_SLOT' AND (j->>'ordinal')::int=4 THEN 3 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6r_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-X8','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6r_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V16 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v049DeliveryStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6r_lighthouse_delivery_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6r_lighthouse_delivery_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6r_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6r_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }



    static UUID seedV051Har(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","dense","empty","near","stale").contains(variant))throw new IllegalArgumentException("V051 synthetic HAR variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '60 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.har.HarImageResponseReportParserTest.fixtureBytes();
        if(!variant.equals("sealed")){
            // Explicit test-only timestamp/shape transform of the masked fixture, not a new
            // native capture or claim of matching sealed native bytes.
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            f.put("nativeFileSha256",runtimeHash(db,"V051 synthetic masked-only "+UUID.randomUUID()));
            var anchor=parsed.plusSeconds(30).minusSeconds(variant.equals("near")?30*86400L+1:variant.equals("stale")?40*86400L:0).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
            f.put("documentStartedAt",millis.format(anchor)).put("pageStartedAt",millis.format(anchor.plusMillis(1)));
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/rows/0")).put("startedAt",millis.format(anchor.plusMillis(10)));
            ((com.fasterxml.jackson.databind.node.ObjectNode)f.at("/rows/1")).put("startedAt",millis.format(anchor.plusSeconds(variant.equals("near")?1800:0).plusMillis(20)));
            if(variant.equals("dense")){
                f.putObject("counts").put("nativeEntriesCount",2000).put("retainedCount",100).put("omittedUnknownCount",1899).put("omittedUnsupportedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
                var rows=f.putArray("rows");for(int oi=1;oi<=100;oi++)rows.addObject().put("ordinal",oi<100?oi+1:2000).put("resourceUrlSha256","a".repeat(64)).put("startedAt",millis.format(anchor)).put("reportedStatus",oi%2==0?404:410);
            }else if(variant.equals("empty")){
                f.putArray("rows");f.putObject("counts").put("nativeEntriesCount",1).put("retainedCount",0).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.har.HarImageResponseReportParser.parse(new ru.adops.app.connector.har.HarImageResponseReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(HAR_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(HAR_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    private static String runtimeHash(JdbcTemplate db,String text){return db.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,text);}
    static UUID seedV053Traffic(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","dense","empty","near","stale").contains(variant))throw new IllegalArgumentException("V053 synthetic traffic variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var now=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant();var parsed=now.minusSeconds(14400);
        byte[] raw=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest.fixtureBytes();
        if(!variant.equals("sealed")){
            // Explicit test-only timestamp/shape transform of the masked synthetic fixture.
            // Not a new native capture or assertion of matching sealed native bytes.
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            f.put("nativeFileSha256",runtimeHash(db,"V053 synthetic masked-only "+UUID.randomUUID()));
            var anchor=now.minusSeconds(variant.equals("near")?30*86400L:variant.equals("stale")?40*86400L:10800L).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            var hour=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH':00:00.000000Z'").withZone(java.time.ZoneOffset.UTC);
            f.put("windowStart",hour.format(anchor)).put("windowEnd",hour.format(anchor.plusSeconds(10800)));
            var first=(com.fasterxml.jackson.databind.node.ObjectNode)f.at("/rows/0");first.put("tsHour",hour.format(anchor.plusSeconds(7200)));
            if(variant.equals("dense")){
                var exemplar=first.deepCopy();
                f.putObject("counts").put("nativeEventRowsCount",2000).put("retainedCount",100).put("omittedUnknownBotCount",1900).put("omittedUnknownVerificationCount",0).put("omittedClaimedUnverifiedCount",0).put("omittedNoneligibleCount",0).put("omittedUnsupportedPathCount",0).put("omittedIncompleteManifestCount",0).put("omittedLimitCount",0);
                var rows=f.putArray("rows");for(int oi=1;oi<=100;oi++){var row=exemplar.deepCopy();row.put("ordinal",oi<100?oi:2000).put("pathSha256",String.format("%064x",oi));rows.add(row);}
            }else if(variant.equals("empty")){
                f.putArray("rows");f.putObject("counts").put("nativeEventRowsCount",0).put("retainedCount",0).put("omittedUnknownBotCount",0).put("omittedUnknownVerificationCount",0).put("omittedClaimedUnverifiedCount",0).put("omittedNoneligibleCount",0).put("omittedUnsupportedPathCount",0).put("omittedIncompleteManifestCount",0).put("omittedLimitCount",0);
            }else{
                // Same path/hour with distinct reported HTTP status is a distinct original event.
                var second=first.deepCopy();second.put("ordinal",3).put("status",503);
                ((com.fasterxml.jackson.databind.node.ArrayNode)f.path("rows")).add(second);
                ((com.fasterxml.jackson.databind.node.ObjectNode)f.path("counts")).put("nativeEventRowsCount",4).put("retainedCount",2);
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.parse(new ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(TRAFFIC_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(TRAFFIC_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    @Test void v053TrafficDirectOriginalRefsAndConservativeWindowProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V053 test-only shifted masked traffic retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV053Traffic(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6t_canonry_traffic_events_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(28,data.path("receipt").size());assertEquals(27,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("SOURCE_OBSERVED_AT",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertEquals(data.at("/receipt/windowStart"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/windowStart").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertTrue(java.time.Instant.parse(data.at("/receipt/windowEnd").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/windowStart").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6t_canonry_traffic_events_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-65"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v18",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(2,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_CANONRY_TRAFFIC_EVENT_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(2,3),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("canonryTrafficRow");}).toList();
        assertEquals(2,rows.size());assertTrue(rows.stream().anyMatch(e->e.path("ordinal").asInt()==2&&e.path("status").asInt()==200));assertTrue(rows.stream().anyMatch(e->e.path("ordinal").asInt()==3&&e.path("status").asInt()==503));
        for(String variant:List.of("dense","empty","near","stale","sealed")){
            UUID id=seedV053Traffic(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-65"),List.of(new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6t_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(2000,prev);
            if(variant.equals("near")){
                // A retained last row is after cutoff, but the original window start is stale.
                String proof=in(ws1,()->runtime.queryForObject("SELECT s6t_canonry_traffic_events_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,?,p.created_at,p.max_age_days,false)::text FROM s6_stored_plan p WHERE id=?",String.class,id,p.planId()));
                var near=mapper.readTree(proof);assertEquals("STALE",near.at("/source/freshness").asText());
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT ((?::jsonb)#>>'{receipt,rows,1,tsHour}')::timestamptz>=created_at-make_interval(secs=>least(max_age_days,30)*86400) FROM s6_stored_plan WHERE id=?",Boolean.class,proof,p.planId())));
            }
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("empty")?"NO_RETAINED_CANONRY_TRAFFIC_EVENT":"FRESH_COMPATIBLE_CANONRY_TRAFFIC_EVENTS_REQUIRED"),rr.reasonCodes());}
        }
        // V18 absent traffic remains valid NO_DATA only with compatible explicit prior source.
        UUID delivery=seedV049Delivery(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID har=seedV051Har(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID traffic=seedV053Traffic(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var dsel=new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",delivery);
        var hsel=new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",har);
        var tsel=new StoredImportRepository.SourceSelection("CANONRY_TRAFFIC_EVENTS_OWNER",traffic);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-65","M-07"),List.of(hsel),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_CANONRY_TRAFFIC_EVENTS_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("M-65")).findFirst().orElseThrow().reasonCodes());
        var both=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-65","M-07","M-X8"),List.of(dsel,hsel,tsel),90,List.of());
        var bothRun=repo.launch(oldWs,oldProject,oldActor,both.planId(),both.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,bothRun.runId())));
        for(var rr:repo.rules(oldWs,oldProject,oldActor,bothRun.runId()))assertEquals("PARTIAL",rr.verdict());
        // After stripping traffic, inherited V17 M-07-only still requires HAR only;
        // after stripping both traffic and HAR, V16 M-X8-only requires DELIVERY only.
        String h="[{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+har+"\"},{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}";
        String extraPrior=h+",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        String extraDeep=h+",{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivery+"\"},{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-65\",\"M-07\"]",extraPrior,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-65\",\"M-07\",\"M-X8\"]",extraDeep,HASH)));
        for(String rules:List.of("[\"M-06\"]","[\"M-07\"]","[\"M-65\",\"M-07\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-65\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-65"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'CANONRY_TRAFFIC_EVENTS_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'LIGHTHOUSE_DELIVERY_ROW' ELSE 'CANONRY_TRAFFIC_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=2 THEN 1 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6t_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-65','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6t_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V18 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v054ComparisonTypedDigestIndependentCrossLanguageVector(){
        // Same exact fixed synthetic comparison vector as independent Java/Node/Python derivation,
        // not an assertion of an existing historical source.
        String projection="""
            {"comparisonRevision":"elmo-local-observed-model-comparison-v1","ruleId":"N-49","sampleId":"00000000-0000-0000-0000-000000000003","planId":"00000000-0000-0000-0000-000000000004","planSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","resultSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","configVersionId":"00000000-0000-0000-0000-000000000005","catalogVersionId":"2026-12-23-v1","bindingRevision":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","sourceTrust":"STORED_GEO_SAMPLE_ONLY","declarationTrust":"OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED","declaredMetadataPresent":{"promptText":true,"language":true,"brandDictionary":true},"windowStart":"2026-01-02T00:00:00Z","windowEnd":"2026-01-03T00:00:00Z","sampleCreatedAt":"2026-01-04T00:16:00Z","plannedAt":"2026-01-04T00:00:00Z","selection":{"leftModel":"chatgpt","rightModel":"claude","provider":"searchapi","country":"US","webSearchEnabled":true,"utcDay":"2026-01-02","metric":"REPORTED_BRAND_MENTION"},"limitations":{"sampleCoverageKnown":false,"historicalBrandDomainVerified":false,"historicalPromptVersionVerified":false,"historicalLanguageVerified":false,"modelVersionVerified":false},"verdict":"PARTIAL","reason":"RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE","missingSources":["ACTUAL_MODEL_VERSION_VERIFICATION","HISTORICAL_BRAND_DOMAIN_VERIFICATION","HISTORICAL_LANGUAGE_VERIFICATION","HISTORICAL_PROMPT_VERSION_VERIFICATION","INDEPENDENT_ACQUISITION_CHANNEL_VERIFICATION","RECOMMENDATION_LABEL_EVIDENCE","REPRESENTATIVE_SAMPLE_COVERAGE"],"sides":[{"model":"chatgpt","selectedCountInDay":3,"eligibleCount":2,"ineligibleCount":1,"reportedPositiveCount":1,"observedRate":{"numerator":1,"denominator":2},"refs":[{"importId":"00000000-0000-0000-0000-000000000010","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":true},{"importId":"00000000-0000-0000-0000-000000000011","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":false}]},{"model":"claude","selectedCountInDay":4,"eligibleCount":4,"ineligibleCount":0,"reportedPositiveCount":3,"observedRate":{"numerator":3,"denominator":4},"refs":[{"importId":"00000000-0000-0000-0000-000000000020","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":true},{"importId":"00000000-0000-0000-0000-000000000021","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":true},{"importId":"00000000-0000-0000-0000-000000000022","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":true},{"importId":"00000000-0000-0000-0000-000000000023","normalizedSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","observedAt":"2026-01-02T10:00:00.123456789Z","fetchedAt":"2026-01-02T11:00:00Z","reportedLabel":false}]}],"absoluteDifference":{"numerator":2,"denominator":8},"complete":false,"authorizesMetricPass":false,"comparisonSha256":"fedd1badabbd87cd2a53dba07b67f0eec5e81ebeeeef2f93f5206edbba9160fc"}
            """;
        assertEquals("fedd1badabbd87cd2a53dba07b67f0eec5e81ebeeeef2f93f5206edbba9160fc",
            runtime.queryForObject("SELECT s6u_geo_comparison_digest(?,?,?::jsonb)",String.class,UUID.fromString("00000000-0000-0000-0000-000000000001"),UUID.fromString("00000000-0000-0000-0000-000000000002"),projection));
    }

    @Test void v054ReadOnlyGeoComparisonProofAclAndCanonicalScope(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertFalse(runtime.queryForObject("SELECT has_function_privilege('adops_gsc_fixture_worker','s6u_geo_comparison_proof(uuid,uuid,uuid,jsonb)','EXECUTE')",Boolean.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6u_geo_comparison_proof(uuid,uuid,uuid,jsonb) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_proof(uuid,uuid,uuid,jsonb) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6u_geo_comparison_original(uuid,uuid,uuid) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_original(uuid,uuid,uuid) FROM PUBLIC");}
        guard.verify();
        assertEquals(999L,runtime.queryForObject("SELECT (s6u_geo_comparison_epoch_ns('2026-12-22T00:00:00.000000999Z')-s6u_geo_comparison_epoch_ns('2026-12-22T00:00:00Z'))::bigint",Long.class));
        for(String invalid:List.of("2026-02-29T00:00:00Z","2026-12-22T24:00:00Z","2026-12-22T23:59:60Z","0000-01-01T00:00:00Z"))assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT s6u_geo_comparison_epoch_ns(?)",java.math.BigDecimal.class,invalid));
        assertEquals("22023",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6u_geo_comparison_proof(?,?,?,'{}'::jsonb)::text",String.class,ws1,UUID.randomUUID(),UUID.randomUUID())))));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s6u_geo_comparison_proof(?,?,?,'{"leftModel":"chatgpt","rightModel":"claude","provider":"openai-api","country":"US","webSearchEnabled":true,"utcDay":"2026-12-22","metric":"REPORTED_BRAND_MENTION"}'::jsonb)::text
            """,String.class,ws1,UUID.randomUUID(),UUID.randomUUID())))));
    }

    @Test void v053TrafficStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6t_canonry_traffic_events_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6t_canonry_traffic_events_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6t_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6t_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }

    @Test void v051HarDirectOriginalRefsAndConservativeAnchorProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V051 test-only shifted masked HAR retained proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length>=CASE column_name WHEN 'source' THEN length('HAR_IMAGE_RESPONSE_OWNER') ELSE length('HAR_IMAGE_RESPONSE_ROW') END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV051Har(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6s_har_image_response_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(30,data.path("receipt").size());assertEquals(29,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("SOURCE_OBSERVED_AT",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertEquals(data.at("/receipt/documentStartedAt"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/documentStartedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertTrue(java.time.Instant.parse(data.at("/receipt/pageStartedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/documentStartedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6s_har_image_response_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-07"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v17",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(2,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_HAR_IMAGE_RESPONSE_CANDIDATE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(List.of(2,3),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("harImageResponseRow");}).toList();
        assertEquals(2,rows.size());assertTrue(rows.stream().anyMatch(e->e.path("ordinal").asInt()==2&&e.path("reportedStatus").asInt()==404));assertTrue(rows.stream().anyMatch(e->e.path("ordinal").asInt()==3&&e.path("reportedStatus").asInt()==410));
        for(String variant:List.of("dense","empty","near","stale","sealed")){
            UUID id=seedV051Har(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-07"),List.of(new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6s_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(2000,prev);
            if(variant.equals("near")){
                // A retained last row is after cutoff, but the original document anchor is stale.
                String proof=in(ws1,()->runtime.queryForObject("SELECT s6s_har_image_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,?,p.created_at,p.max_age_days,false)::text FROM s6_stored_plan p WHERE id=?",String.class,id,p.planId()));
                var near=mapper.readTree(proof);assertEquals("STALE",near.at("/source/freshness").asText());
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT ((?::jsonb)#>>'{receipt,rows,1,startedAt}')::timestamptz>=created_at-make_interval(secs=>least(max_age_days,30)*86400) FROM s6_stored_plan WHERE id=?",Boolean.class,proof,p.planId())));
            }
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("empty")?"NO_RETAINED_HAR_IMAGE_RESPONSE":"FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED"),rr.reasonCodes());}
        }
        // Current V17 with an actual prior V16 delivery-only source and no HAR is valid NO_DATA for M-07.
        UUID delivery=seedV049Delivery(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID oldHar=seedV051Har(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var dsel=new StoredImportRepository.SourceSelection("LIGHTHOUSE_DELIVERY_OWNER",delivery);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-07","M-X8"),List.of(dsel),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_HAR_IMAGE_RESPONSE_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("M-07")).findFirst().orElseThrow().reasonCodes());
        var both=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("M-07","M-X8"),List.of(dsel,new StoredImportRepository.SourceSelection("HAR_IMAGE_RESPONSE_OWNER",oldHar)),90,List.of());
        var bothRun=repo.launch(oldWs,oldProject,oldActor,both.planId(),both.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,bothRun.runId())));
        for(var rr:repo.rules(oldWs,oldProject,oldActor,bothRun.runId()))assertEquals("PARTIAL",rr.verdict());
        // After stripping HAR, inherited V16 M-X8-only must still require exactly DELIVERY.
        String extraPrior="[{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+oldHar+"\"},{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+delivery+"\"},{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-07\",\"M-X8\"]',?::jsonb,90,'[]',clock_timestamp(),?)",oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,extraPrior,HASH)));
        for(String rules:List.of("[\"M-X8\"]","[\"M-07\",\"M-X8\"]")){
            assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,rules,"[{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        }
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-07\"]',?::jsonb,90,'[]',clock_timestamp(),?)",oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-07"),selected,90,List.of());
        for(String forged:List.of("ORDER","ANCHOR_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'HAR_IMAGE_RESPONSE_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'LIGHTHOUSE_DELIVERY_ROW' ELSE 'HAR_IMAGE_RESPONSE_ROW' END,CASE WHEN ?='ANCHOR_ORDINAL' AND (j->>'ordinal')::int=2 THEN 1 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6s_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-07','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6s_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V17 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v051HarStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6s_har_image_response_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6s_har_image_response_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6s_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6s_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }

    private static final String VIDEO_PREVIEW_SQL="INSERT INTO s3_har_video_response_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String VIDEO_CONFIRM_SQL="INSERT INTO s3_har_video_response_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String VIDEO_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','har-video-response-owner-file-v1')";
    private static String videoCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3u_har_video_response_canonical("+VIDEO_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode videoRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=videoCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3u_har_video_response_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3u_har_video_response_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3u_har_video_response_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String videoPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(VIDEO_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String videoConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(VIDEO_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    @Test void v059VideoIndependentTypedProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V059 pinned synthetic writer masked HAR video responses')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v059-viewer-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '60 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.har.HarVideoResponseReportParserTest.fixtureBytes();
        var receipt=ru.adops.app.connector.har.HarVideoResponseReportParser.parse(new ru.adops.app.connector.har.HarVideoResponseReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),videoCanonical(r));
        assertEquals(33,r.size());assertEquals(8,r.path("counts").size());assertEquals(23,r.at("/counts/nativeEntriesCount").asInt());assertEquals(21,r.at("/counts/approvedMediaCount").asInt());assertEquals(21,r.path("approvedMedia").size());assertEquals(4,r.at("/counts/retainedCount").asInt());assertEquals(4,r.path("rows").size());assertEquals(2,r.path("documentOrdinal").asInt());
        assertEquals(List.of(3,4,5,6),java.util.stream.StreamSupport.stream(r.path("rows").spliterator(),false).map(row->row.path("ordinal").asInt()).toList());
        assertEquals(List.of(404,410,200,200),java.util.stream.StreamSupport.stream(r.path("rows").spliterator(),false).map(row->row.path("reportedStatus").asInt()).toList());
        assertEquals(List.of("video/mp4","UNRETAINED","text/html","application/json"),java.util.stream.StreamSupport.stream(r.path("rows").spliterator(),false).map(row->row.path("reportedMime").asText()).toList());
        assertTrue(java.util.stream.StreamSupport.stream(r.path("rows").spliterator(),false).allMatch(row->row.size()==7));
        assertEquals(Set.of("REPORTED_HTTP_NOT_FOUND","REPORTED_NONVIDEO_MIME_HTTP200"),java.util.stream.StreamSupport.stream(r.path("rows").spliterator(),false).map(row->row.path("candidateKind").asText()).collect(java.util.stream.Collectors.toSet()));
        assertTrue(java.time.Instant.parse(r.path("pageStartedAt").asText()).isAfter(java.time.Instant.parse(r.path("documentStartedAt").asText())));
        // The exact pinned synthetic writer fixture is held historical data, not a current capture.
        assertThrows(DataAccessException.class,()->videoPreview(project,config,viewer,r));
        String hash=videoPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3u_har_video_response_preview_proof(p) FROM s3_har_video_response_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_video_response_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0595",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->videoConfirm(project,config,imported,viewer,r,hash,key));
        String request=videoConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3u_har_video_response_import_proof(p,i) FROM s3_har_video_response_import i JOIN s3_har_video_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_video_response_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0600",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0597",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Independent dedup by declared native SHA or the same canonical masked file.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("approvedInventoryFileSha256","a".repeat(64));
        var firstApproved=(com.fasterxml.jackson.databind.node.ObjectNode)sameNative.at("/approvedMedia/0");String target=firstApproved.path("resourceUrlSha256").asText(),mime=firstApproved.path("declaredExpectedMime").asText().equals("video/mp4")?"video/webm":"video/mp4";firstApproved.put("declaredExpectedMime",mime);
        for(var retained:sameNative.path("rows"))if(retained.path("resourceUrlSha256").asText().equals(target))((com.fasterxml.jackson.databind.node.ObjectNode)retained).put("declaredExpectedMime",mime);
        videoRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=videoPreview(project,config,principal,sameNative);
        assertEquals("P0598",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());videoRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=videoPreview(project,config,principal,sameFile);
        assertEquals("P0598",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Same declared owner manifest may accompany a distinct declared native capture; source families are independent.
        var newNative=r.deepCopy();newNative.put("receiptId",UUID.randomUUID().toString()).put("nativeFileSha256","b".repeat(64));videoRehash(newNative,true);
        String newNativeHash=videoPreview(project,config,principal,newNative);UUID newImport=UUID.randomUUID();assertNotNull(videoConfirm(project,config,newImport,principal,newNative,newNativeHash,UUID.randomUUID().toString()));
        assertEquals(r.path("approvedInventoryFileSha256"),newNative.path("approvedInventoryFileSha256"));
        var image=ru.adops.app.connector.har.HarImageResponseReportParser.parse(new ru.adops.app.connector.har.HarImageResponseReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,ru.adops.app.connector.har.HarImageResponseReportParserTest.fixtureBytes());
        com.fasterxml.jackson.databind.node.ObjectNode imageReceipt=mapper.valueToTree(image);imageReceipt.put("nativeFileSha256",r.path("nativeFileSha256").asText());harRehash(imageReceipt,true);
        String imagePreviewHash=harPreview(project,config,principal,imageReceipt);assertNotNull(harConfirm(project,config,UUID.randomUUID(),principal,imageReceipt,imagePreviewHash,UUID.randomUUID().toString()));
        // Actual sealed ordinary writer case retained zero; independent native digest and same declaration inventory are allowed.
        byte[] ordinaryRaw;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream("/har/devtools-ea72e560/synthetic-video-ordinary-writer-output.masked.json")){assertNotNull(stream);ordinaryRaw=stream.readAllBytes();}
        var ordinary=ru.adops.app.connector.har.HarVideoResponseReportParser.parse(new ru.adops.app.connector.har.HarVideoResponseReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,ordinaryRaw);
        com.fasterxml.jackson.databind.node.ObjectNode ordinaryReceipt=mapper.valueToTree(ordinary);assertEquals(0,ordinaryReceipt.at("/counts/retainedCount").asInt());assertEquals(r.path("approvedInventoryFileSha256"),ordinaryReceipt.path("approvedInventoryFileSha256"));assertNotEquals(r.path("nativeFileSha256"),ordinaryReceipt.path("nativeFileSha256"));
        String ordinaryHash=videoPreview(project,config,principal,ordinaryReceipt);assertNotNull(videoConfirm(project,config,UUID.randomUUID(),principal,ordinaryReceipt,ordinaryHash,UUID.randomUUID().toString()));
        // Rehash malformed typed values to distinguish independent DB validation from simple digest equality.
        for(String bad:List.of("APPROVED_COUNT","APPROVED_ORDER","APPROVED_DUPLICATE","APPROVED_MIME","INVENTORY_EMPTY_SHA","INVENTORY_BYTES","ROW_MEMBERSHIP","ROW_EXPECTED_MIME","ROW_REPORTED_MIME","ROW_KIND","ROW_200_VIDEO","ROW_UNKNOWN_KIND","COUNT","DOC_ORDINAL","ROW_ORDINAL","ANCHOR_COLLISION","DUPLICATE_ORDINAL","UNSORTED","STATUS","FLOAT","LIMIT","ROW_PRECISION","PAGE_PRECISION","DOC_PRECISION","PAGE_WINDOW","ROW_BEFORE","ROW_AFTER","EMPTY_SHA","NATIVE_EMPTY_SHA","WRONG_FILE_SHA","WRONG_FILE_BYTES","CREATOR","HAR_VERSION","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var counts=(com.fasterxml.jackson.databind.node.ObjectNode)forged.path("counts");var row=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/rows/0");var second=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/rows/1");
            switch(bad){
                case "APPROVED_COUNT" -> counts.put("approvedMediaCount",r.path("approvedMedia").size()+1);
                case "APPROVED_ORDER" -> {var approved=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("approvedMedia");var first=approved.get(0);approved.set(0,approved.get(1));approved.set(1,first);}
                case "APPROVED_DUPLICATE" -> ((com.fasterxml.jackson.databind.node.ArrayNode)forged.path("approvedMedia")).set(1,forged.at("/approvedMedia/0").deepCopy());
                case "APPROVED_MIME" -> ((com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/approvedMedia/0")).put("declaredExpectedMime","image/png");
                case "INVENTORY_EMPTY_SHA" -> forged.put("approvedInventoryFileSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "INVENTORY_BYTES" -> forged.put("approvedInventoryFileBytes",65537);
                case "ROW_MEMBERSHIP" -> row.put("resourceUrlSha256","f".repeat(64));
                case "ROW_EXPECTED_MIME" -> row.put("declaredExpectedMime",row.path("declaredExpectedMime").asText().equals("video/mp4")?"video/webm":"video/mp4");
                case "ROW_REPORTED_MIME" -> row.put("reportedMime","application/octet-stream");
                case "ROW_KIND" -> row.put("reportedStatus",404).put("candidateKind","REPORTED_NONVIDEO_MIME_HTTP200");
                case "ROW_200_VIDEO" -> row.put("reportedStatus",200).put("candidateKind","REPORTED_NONVIDEO_MIME_HTTP200").put("reportedMime","video/mp4");
                case "ROW_UNKNOWN_KIND" -> row.put("candidateKind","SYNTHETIC_UNSUPPORTED");
                case "COUNT" -> counts.put("retainedCount",r.path("rows").size()+1);
                case "DOC_ORDINAL" -> forged.put("documentOrdinal",r.at("/counts/nativeEntriesCount").asInt()+1);
                case "ROW_ORDINAL" -> second.put("ordinal",r.at("/counts/nativeEntriesCount").asInt()+1);
                case "ANCHOR_COLLISION" -> row.put("ordinal",r.path("documentOrdinal").asInt());
                case "DUPLICATE_ORDINAL" -> second.put("ordinal",row.path("ordinal").asInt());
                case "UNSORTED" -> row.put("ordinal",second.path("ordinal").asInt()+1);
                case "STATUS" -> row.put("reportedStatus",405);
                case "FLOAT" -> row.put("reportedStatus",404.5);
                case "LIMIT" -> counts.put("nativeEntriesCount",r.at("/counts/nativeEntriesCount").asInt()+1).put("omittedLimitCount",1);
                case "ROW_PRECISION" -> row.put("startedAt","2026-01-01T00:00:00.010001Z");
                case "PAGE_PRECISION" -> forged.put("pageStartedAt","2026-01-01T00:00:00.001001Z");
                case "DOC_PRECISION" -> forged.put("documentStartedAt","2026-01-01T00:00:00.000001Z");
                case "PAGE_WINDOW" -> forged.put("pageStartedAt","2026-01-01T01:00:00.001000Z");
                case "ROW_BEFORE" -> row.put("startedAt","2025-12-31T23:59:59.999000Z");
                case "ROW_AFTER" -> row.put("startedAt","2026-01-01T01:00:00.001000Z");
                case "EMPTY_SHA" -> row.put("resourceUrlSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "CREATOR" -> forged.put("creatorProduct","unsupported");
                case "HAR_VERSION" -> forged.put("nativeHarVersion","1.3");
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            videoRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("XX000",state(assertThrows(DataAccessException.class,()->videoPreview(project,config,principal,forged))),bad);
        }
        // Syntactically valid future capture dates are rejected by actual authoritative DB time.
        for(String field:List.of("pageStartedAt","documentStartedAt","row")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString());
            if(field.equals("row"))((com.fasterxml.jackson.databind.node.ObjectNode)future.at("/rows/1")).put("startedAt","2099-12-31T23:59:59.999000Z");else future.put(field,"2099-12-31T23:59:59.999000Z");
            videoRehash(future,true);assertEquals("P0602",state(assertThrows(DataAccessException.class,()->videoPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));videoRehash(origin,true);
        assertEquals("P0594",state(assertThrows(DataAccessException.class,()->videoPreview(project,config,principal,origin))));
        var empty=r.deepCopy();empty.put("receiptId",UUID.randomUUID().toString()).put("documentOrdinal",1).put("nativeFileBytes",1).put("approvedInventoryFileBytes",1);empty.putArray("rows");
        empty.putArray("approvedMedia").add(r.at("/approvedMedia/0").deepCopy());
        empty.putObject("counts").put("nativeEntriesCount",1).put("approvedMediaCount",1).put("retainedCount",0).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedUnselectedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
        videoRehash(empty,true);assertEquals(1045,empty.path("fileBytes").asInt());videoPreview(project,config,principal,empty);
        // Generated masked test-only structure: full approved inventory and all 100 retained rows, trailing anchor.
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("documentOrdinal",102);
        var inventory=dense.putArray("approvedMedia");for(int oi=1;oi<=100;oi++)inventory.addObject().put("resourceUrlSha256",String.format("%064x",oi)).put("declaredExpectedMime","video/mp4");
        dense.putObject("counts").put("nativeEntriesCount",102).put("approvedMediaCount",100).put("retainedCount",100).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedUnselectedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",1);
        var rows=dense.putArray("rows");for(int oi=1;oi<=100;oi++)rows.addObject().put("ordinal",oi).put("resourceUrlSha256",String.format("%064x",oi)).put("startedAt",r.path("documentStartedAt").asText()).put("reportedStatus",oi%2==0?404:410).put("declaredExpectedMime","video/mp4").put("reportedMime","UNRETAINED").put("candidateKind","REPORTED_HTTP_NOT_FOUND");
        videoRehash(dense,true);videoPreview(project,config,principal,dense);
        var trailing=dense.deepCopy();trailing.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)trailing.at("/rows/99")).put("ordinal",101);videoRehash(trailing,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->videoPreview(project,config,principal,trailing))));
        // The actual DB creation time is independent from parsedAt, native observation can be later than parsedAt.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());var doc=parsed.plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        java.time.format.DateTimeFormatter millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("documentStartedAt",millis.format(doc)).put("pageStartedAt",millis.format(doc.plusMillis(1)));
        for(var retained:later.path("rows"))((com.fasterxml.jackson.databind.node.ObjectNode)retained).put("startedAt",millis.format(doc.plusMillis(10)));
        videoRehash(later,true);videoPreview(project,config,principal,later);
        assertEquals(8,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_video_response_preview WHERE project_id=?",Integer.class,project)));
        for(int i=0;i<2;i++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());videoRehash(extra,true);videoPreview(project,config,principal,extra);}
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());videoRehash(capped,true);
        assertEquals("P0593",state(assertThrows(DataAccessException.class,()->videoPreview(project,config,principal,capped))));
        // Full proof rejects an import at the preview's exclusive expiry.
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3u_har_video_response_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_har_video_response_import i JOIN s3_har_video_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_har_video_response_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_har_video_response_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-07\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3u_har_video_response_import_proof(p,i) FROM s3_har_video_response_import i JOIN s3_har_video_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0600",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0591",state(assertThrows(DataAccessException.class,()->videoConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }
    @Test void v059VideoCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.har.HarVideoResponseReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(4629,fixed.fileBytes());assertEquals("fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.har.HarVideoResponseReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),videoCanonical(r));
        assertEquals("8dfc691116245d5abd18204ba337586a825a39f9a585a375f47c1905f589f9a1",runtime.queryForObject("SELECT s3u_har_video_response_binding_digest(?::jsonb)",String.class,j));
        assertEquals("0e6288ffaac161e9745284f415fb2516a9d8ec5ae20d700b92ba94571b36caab",runtime.queryForObject("SELECT s3u_har_video_response_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("462d4f9a38e712c69f0d91e09272cab8533bd276a0a30bc03e8e0941dc06801c",runtime.queryForObject("SELECT s3u_har_video_response_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3u_har_video_response_preview_digest(jsonb_populate_record(NULL::s3_har_video_response_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("96d3b2b8f0522540e441811865cd03e47503d7bb011b0e6ff4ac7a592adef8bd",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3u_har_video_response_request_digest(jsonb_populate_record(NULL::s3_har_video_response_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("17db4a50ff0598fd8da3f16315069be7591e5397dc15c6fc63984a7ef95d7804",confirm);
    }
    @Test void v059VideoAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3u_har_video_response_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3u_har_video_response_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3u_har_video_response_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3u_har_video_response_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_har_video_response_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_har_video_response_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_har_video_response_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_har_video_response_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3u_har_video_response_import_proof(s3_har_video_response_preview,s3_har_video_response_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3u_har_video_response_import_proof(s3_har_video_response_preview,s3_har_video_response_import) TO adops_runtime");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3v_elmo_audit_manifest_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3v_elmo_audit_manifest_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3v_elmo_audit_manifest_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3v_elmo_audit_manifest_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_elmo_audit_manifest_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_elmo_audit_manifest_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_elmo_audit_manifest_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_elmo_audit_manifest_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3v_elmo_audit_manifest_import_proof(s3_elmo_audit_manifest_preview,s3_elmo_audit_manifest_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3v_elmo_audit_manifest_import_proof(s3_elmo_audit_manifest_preview,s3_elmo_audit_manifest_import) TO adops_runtime");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3w_canonry_agent_journey_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3w_canonry_agent_journey_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_canonry_agent_journey_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_canonry_agent_journey_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_canonry_agent_journey_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_canonry_agent_journey_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_import_proof(s3_canonry_agent_journey_preview,s3_canonry_agent_journey_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3w_canonry_agent_journey_import_proof(s3_canonry_agent_journey_preview,s3_canonry_agent_journey_import) TO adops_runtime");}
        guard.verify();
    }


    private static final String HAR_PREVIEW_SQL="INSERT INTO s3_har_image_response_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String HAR_CONFIRM_SQL="INSERT INTO s3_har_image_response_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String HAR_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','har-image-response-owner-file-v1')";
    private static String harCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3q_har_image_response_canonical("+HAR_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode harRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=harCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3q_har_image_response_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3q_har_image_response_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3q_har_image_response_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String harPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(HAR_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String harConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(HAR_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    @Test void v050HarImageIndependentTypedProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V050 pinned synthetic writer masked HAR image responses')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v050-viewer-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '60 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.har.HarImageResponseReportParserTest.fixtureBytes();
        var receipt=ru.adops.app.connector.har.HarImageResponseReportParser.parse(new ru.adops.app.connector.har.HarImageResponseReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),harCanonical(r));
        assertEquals(30,r.size());assertEquals(12,r.at("/counts/nativeEntriesCount").asInt());assertEquals(2,r.path("rows").size());assertEquals(1,r.path("documentOrdinal").asInt());assertEquals(404,r.at("/rows/0/reportedStatus").asInt());assertEquals(410,r.at("/rows/1/reportedStatus").asInt());assertEquals(2,r.at("/rows/0/ordinal").asInt());assertEquals(3,r.at("/rows/1/ordinal").asInt());
        assertTrue(java.time.Instant.parse(r.path("pageStartedAt").asText()).isAfter(java.time.Instant.parse(r.path("documentStartedAt").asText())));
        // The exact pinned synthetic writer fixture is held historical data, not a current capture.
        assertThrows(DataAccessException.class,()->harPreview(project,config,viewer,r));
        String hash=harPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3q_har_image_response_preview_proof(p) FROM s3_har_image_response_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_image_response_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0505",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->harConfirm(project,config,imported,viewer,r,hash,key));
        String request=harConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3q_har_image_response_import_proof(p,i) FROM s3_har_image_response_import i JOIN s3_har_image_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_image_response_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0510",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0507",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Independent dedup by declared native SHA or the same canonical masked file.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("pageUrlSha256","a".repeat(64));harRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=harPreview(project,config,principal,sameNative);
        assertEquals("P0508",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());harRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=harPreview(project,config,principal,sameFile);
        assertEquals("P0508",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Rehash malformed typed values to distinguish independent DB validation from simple digest equality.
        for(String bad:List.of("COUNT","DOC_ORDINAL","ROW_ORDINAL","ANCHOR_COLLISION","DUPLICATE_ORDINAL","UNSORTED","STATUS","FLOAT","LIMIT","ROW_PRECISION","PAGE_PRECISION","DOC_PRECISION","PAGE_WINDOW","ROW_BEFORE","ROW_AFTER","EMPTY_SHA","NATIVE_EMPTY_SHA","WRONG_FILE_SHA","WRONG_FILE_BYTES","CREATOR","HAR_VERSION","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var counts=(com.fasterxml.jackson.databind.node.ObjectNode)forged.path("counts");var row=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/rows/0");var second=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/rows/1");
            switch(bad){
                case "COUNT" -> counts.put("retainedCount",3);
                case "DOC_ORDINAL" -> forged.put("documentOrdinal",13);
                case "ROW_ORDINAL" -> second.put("ordinal",13);
                case "ANCHOR_COLLISION" -> row.put("ordinal",1);
                case "DUPLICATE_ORDINAL" -> second.put("ordinal",2);
                case "UNSORTED" -> row.put("ordinal",4);
                case "STATUS" -> row.put("reportedStatus",405);
                case "FLOAT" -> row.put("reportedStatus",404.5);
                case "LIMIT" -> counts.put("nativeEntriesCount",13).put("omittedLimitCount",1);
                case "ROW_PRECISION" -> row.put("startedAt","2026-01-01T00:00:00.010001Z");
                case "PAGE_PRECISION" -> forged.put("pageStartedAt","2026-01-01T00:00:00.001001Z");
                case "DOC_PRECISION" -> forged.put("documentStartedAt","2026-01-01T00:00:00.000001Z");
                case "PAGE_WINDOW" -> forged.put("pageStartedAt","2026-01-01T01:00:00.001000Z");
                case "ROW_BEFORE" -> row.put("startedAt","2025-12-31T23:59:59.999000Z");
                case "ROW_AFTER" -> row.put("startedAt","2026-01-01T01:00:00.001000Z");
                case "EMPTY_SHA" -> row.put("resourceUrlSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "CREATOR" -> forged.put("creatorProduct","unsupported");
                case "HAR_VERSION" -> forged.put("nativeHarVersion","1.3");
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            harRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("XX000",state(assertThrows(DataAccessException.class,()->harPreview(project,config,principal,forged))),bad);
        }
        // Syntactically valid future capture dates are rejected by actual authoritative DB time.
        for(String field:List.of("pageStartedAt","documentStartedAt","row")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString());
            if(field.equals("row"))((com.fasterxml.jackson.databind.node.ObjectNode)future.at("/rows/1")).put("startedAt","2099-12-31T23:59:59.999000Z");else future.put(field,"2099-12-31T23:59:59.999000Z");
            harRehash(future,true);assertEquals("P0512",state(assertThrows(DataAccessException.class,()->harPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));harRehash(origin,true);
        assertEquals("P0504",state(assertThrows(DataAccessException.class,()->harPreview(project,config,principal,origin))));
        var empty=r.deepCopy();empty.put("receiptId",UUID.randomUUID().toString());empty.putArray("rows");
        empty.putObject("counts").put("nativeEntriesCount",1).put("retainedCount",0).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
        harRehash(empty,true);harPreview(project,config,principal,empty);
        // Generated masked test-only structure: anchor may be after the retained rows in actual array order.
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("documentOrdinal",102);
        dense.putObject("counts").put("nativeEntriesCount",102).put("retainedCount",100).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",1);
        var rows=dense.putArray("rows");for(int oi=1;oi<=100;oi++)rows.addObject().put("ordinal",oi).put("resourceUrlSha256","b".repeat(64)).put("startedAt",r.path("documentStartedAt").asText()).put("reportedStatus",oi%2==0?404:410);
        harRehash(dense,true);harPreview(project,config,principal,dense);
        var trailing=dense.deepCopy();trailing.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)trailing.at("/rows/99")).put("ordinal",101);harRehash(trailing,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->harPreview(project,config,principal,trailing))));
        // The actual DB creation time is independent from parsedAt, native observation can be later than parsedAt.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());var doc=parsed.plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        java.time.format.DateTimeFormatter millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("documentStartedAt",millis.format(doc)).put("pageStartedAt",millis.format(doc.plusMillis(1)));
        ((com.fasterxml.jackson.databind.node.ObjectNode)later.at("/rows/0")).put("startedAt",millis.format(doc.plusMillis(10)));
        ((com.fasterxml.jackson.databind.node.ObjectNode)later.at("/rows/1")).put("startedAt",millis.format(doc.plusMillis(20)));
        harRehash(later,true);harPreview(project,config,principal,later);
        assertEquals(6,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_har_image_response_preview WHERE project_id=?",Integer.class,project)));
        for(int i=0;i<4;i++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());harRehash(extra,true);harPreview(project,config,principal,extra);}
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());harRehash(capped,true);
        assertEquals("P0503",state(assertThrows(DataAccessException.class,()->harPreview(project,config,principal,capped))));
        // Full proof rejects an import at the preview's exclusive expiry.
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3q_har_image_response_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_har_image_response_import i JOIN s3_har_image_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_har_image_response_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_har_image_response_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-X8\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"HAR_IMAGE_RESPONSE_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3q_har_image_response_import_proof(p,i) FROM s3_har_image_response_import i JOIN s3_har_image_response_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0510",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0501",state(assertThrows(DataAccessException.class,()->harConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }
    @Test void v050HarCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.har.HarImageResponseReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(1057,fixed.fileBytes());assertEquals("10c374e42c92493bdf89f33f0be8003ee67aefbf6473c707cd1bfbd7ad219733",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.har.HarImageResponseReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),harCanonical(r));
        assertEquals("cead6e1864854426f5e5c45a5843bfdc0db87ad66c03983d85989a6968dc0a25",runtime.queryForObject("SELECT s3q_har_image_response_binding_digest(?::jsonb)",String.class,j));
        assertEquals("718dc017e2916058328313543bb0b58fcfcc3bf51a0108f7db1271da8f282003",runtime.queryForObject("SELECT s3q_har_image_response_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("313f6adeb83f52e56d88369ac15047e14851d52c0c0223b105e63790e561c115",runtime.queryForObject("SELECT s3q_har_image_response_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3q_har_image_response_preview_digest(jsonb_populate_record(NULL::s3_har_image_response_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-02T00:00:00.123456Z','expires_at','2026-01-02T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("b754fe65a6a5715b9715d11d412a1d2fd746118a1120e420ccf6e292773d03ab",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3q_har_image_response_request_digest(jsonb_populate_record(NULL::s3_har_image_response_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("00ffc592ba245328feea3dfcbfe95f4db94d33e598c968f03aa95fed6deb663f",confirm);
    }
    @Test void v050HarAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3q_har_image_response_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3q_har_image_response_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3q_har_image_response_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3q_har_image_response_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_har_image_response_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_har_image_response_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_har_image_response_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_har_image_response_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3q_har_image_response_import_proof(s3_har_image_response_preview,s3_har_image_response_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3q_har_image_response_import_proof(s3_har_image_response_preview,s3_har_image_response_import) TO adops_runtime");}
        guard.verify();
    }

    private static final String PASSAGES_PREVIEW_SQL="INSERT INTO s3_elmo_article_passages_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String PASSAGES_CONFIRM_SQL="INSERT INTO s3_elmo_article_passages_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String PASSAGES_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','elmo-article-passages-owner-file-v1')";
    private static String passagesCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3t_elmo_article_passages_canonical("+PASSAGES_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode passagesRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=passagesCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3t_elmo_article_passages_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3t_elmo_article_passages_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3t_elmo_article_passages_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String passagesPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(PASSAGES_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String passagesConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(PASSAGES_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    

    @Test void v057ArticlePassagesIndependentInventorySubsetAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V057 pinned synthetic editorial passage report')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com:443/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v057-viewer-"+UUID.randomUUID()),secondOwner=principal(ISSUER,"v057-owner-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");provision(ws1,secondOwner,"OWNER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParserTest.fixtureBytes();
        var binding=new ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com");
        var receipt=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),passagesCanonical(r));
        assertEquals(31,r.size());assertEquals(4,r.path("sampledPageCount").asInt());assertEquals(2,r.path("affectedPageCount").asInt());assertEquals(4,r.path("pages").size());assertEquals(2,r.path("rows").size());assertEquals(32,r.path("reportedCheckOrdinal").asInt());assertEquals("warn",r.path("reportedCheckStatus").asText());
        assertEquals(2,r.at("/rows/0/ordinal").asInt());assertEquals(4,r.at("/rows/1/ordinal").asInt());assertEquals(r.at("/pages/1/pageUrlSha256"),r.at("/rows/0/pageUrlSha256"));assertEquals(r.at("/pages/3/pageUrlSha256"),r.at("/rows/1/pageUrlSha256"));
        String rootHash=runtime.queryForObject("SELECT encode(sha256(convert_to('https://example.com/','UTF8')),'hex')",String.class);
        assertEquals(rootHash,r.at("/pages/0/pageUrlSha256").asText());
        var scopeProof=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s3t_elmo_article_passages_origin_hashes(?,?,?)::text",String.class,ws1,project,config)));
        assertEquals(2,scopeProof.size());assertEquals(r.path("expectedOriginSha256"),scopeProof.path("expectedOriginSha256"));assertEquals(rootHash,scopeProof.path("rootPageUrlSha256").asText());assertFalse(scopeProof.toString().contains("example.com"));
        // Actual sealed upstream synthetic producer bytes normalized offline; no native capture or target request.
        assertThrows(DataAccessException.class,()->passagesPreview(project,config,viewer,r));
        String hash=passagesPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3t_elmo_article_passages_preview_proof(p) FROM s3_elmo_article_passages_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_article_passages_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0575",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->passagesConfirm(project,config,imported,viewer,r,hash,key));
        assertEquals("P0581",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,imported,secondOwner,r,hash,key))));
        String request=passagesConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        String importProof="SELECT s3t_elmo_article_passages_import_proof(p,i) FROM s3_elmo_article_passages_import i JOIN s3_elmo_article_passages_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?";
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_article_passages_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0580",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0577",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Separate explicit constituent imports may carry the same declared native SHA. This test-only
        // typed masked collision does not claim matching original native bytes or automatically reuse them.
        var readiness=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(new ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,ru.adops.app.connector.elmo.ElmoAgentReadinessReportParserTest.fixtureBytes());
        com.fasterxml.jackson.databind.node.ObjectNode sibling=mapper.valueToTree(readiness);
        sibling.put("nativeFileSha256",r.path("nativeFileSha256").asText()).put("nativeFileBytes",r.path("nativeFileBytes").asInt());
        readinessRehash(sibling,true);
        String siblingHash=readinessPreview(project,config,principal,sibling);UUID siblingId=UUID.randomUUID();
        assertNotNull(readinessConfirm(project,config,siblingId,principal,sibling,siblingHash,key));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_agent_readiness_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_article_passages_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        // Independent source-only dedup by declared native SHA or same canonical file across actors.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("reportedBudgetExhausted",!r.path("reportedBudgetExhausted").asBoolean());passagesRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=passagesPreview(project,config,secondOwner,sameNative);
        assertEquals("P0578",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());passagesRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=passagesPreview(project,config,principal,sameFile);
        assertEquals("P0578",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Forge canonical masked files and all dependent digests: independent DB semantic checks must reject.
        String emptySha="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        for(String bad:List.of("SAMPLED_COUNT","AFFECTED_COUNT","SAMPLED_ZERO","SAMPLED_CAP","INVENTORY_GAP","ROOT_HASH","DUPLICATE_HASH","INVENTORY_ORDER","ROW_ORDINAL","ROW_HASH","DUPLICATE_ROW","ROW_ORDER","ROW_FLOAT","ROW_EMPTY_SHA","INVENTORY_EMPTY_SHA","PASS_WITH_ROWS","NOT_CHECKED_WITH_ROWS","WARN_WITHOUT_ROWS","STATUS_INFO","CHECK_ORDINAL","BUDGET_STRING","NATIVE_PRECISION","NATIVE_YEAR","NATIVE_CALENDAR","NATIVE_EMPTY_SHA","RELEASE","WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var pages=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("pages");var rows=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("rows");var row=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(0);var first=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(0);var page2=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(1);
            switch(bad){
                case "SAMPLED_COUNT" -> forged.put("sampledPageCount",5);
                case "AFFECTED_COUNT" -> forged.put("affectedPageCount",1);
                case "SAMPLED_ZERO" -> {forged.put("sampledPageCount",0).put("affectedPageCount",0).put("reportedCheckStatus","pass");pages.removeAll();rows.removeAll();}
                case "SAMPLED_CAP" -> {forged.put("sampledPageCount",101);for(int i=5;i<=101;i++)pages.addObject().put("ordinal",i).put("pageUrlSha256",String.format("%064x",i));}
                case "INVENTORY_GAP" -> page2.put("ordinal",4);
                case "ROOT_HASH" -> first.put("pageUrlSha256","a".repeat(64));
                case "DUPLICATE_HASH" -> page2.put("pageUrlSha256",first.path("pageUrlSha256").asText());
                case "INVENTORY_ORDER" -> {var before=pages.get(0).deepCopy();pages.set(0,pages.get(1));pages.set(1,before);}
                case "ROW_ORDINAL" -> row.put("ordinal",1);
                case "ROW_HASH" -> row.put("pageUrlSha256",pages.get(2).path("pageUrlSha256").asText());
                case "DUPLICATE_ROW" -> rows.set(1,row.deepCopy());
                case "ROW_ORDER" -> {var before=rows.get(0).deepCopy();rows.set(0,rows.get(1));rows.set(1,before);}
                case "ROW_FLOAT" -> row.put("ordinal",2.5);
                case "ROW_EMPTY_SHA" -> row.put("pageUrlSha256",emptySha);
                case "INVENTORY_EMPTY_SHA" -> page2.put("pageUrlSha256",emptySha);
                case "PASS_WITH_ROWS" -> forged.put("reportedCheckStatus","pass");
                case "NOT_CHECKED_WITH_ROWS" -> forged.put("reportedCheckStatus","not_checked");
                case "WARN_WITHOUT_ROWS" -> {rows.removeAll();forged.put("affectedPageCount",0);}
                case "STATUS_INFO" -> forged.put("reportedCheckStatus","info");
                case "CHECK_ORDINAL" -> forged.put("reportedCheckOrdinal",12);
                case "BUDGET_STRING" -> forged.put("reportedBudgetExhausted","false");
                case "NATIVE_PRECISION" -> forged.put("auditedAt","2026-01-02T11:00:00.000001Z");
                case "NATIVE_YEAR" -> forged.put("auditedAt","1969-12-31T23:59:59.999000Z");
                case "NATIVE_CALENDAR" -> forged.put("auditedAt","2026-02-29T11:00:00.000000Z");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256",emptySha);
                case "RELEASE" -> forged.put("nativeRelease","v0.8.3");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            passagesRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("P0582",state(assertThrows(DataAccessException.class,()->passagesPreview(project,config,principal,forged))),bad);
        }
        // Historical proof independently rejects a substituted root even when all typed and envelope digests are rehashed.
        var forgedRoot=r.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)forgedRoot.at("/pages/0")).put("pageUrlSha256","a".repeat(64));passagesRehash(forgedRoot,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            WITH candidate AS (
              SELECT jsonb_populate_record(p,jsonb_build_object('receipt',?::jsonb,'file_sha256',?::text,'binding_sha256',?::text,'declaration_sha256',?::text)) AS q
              FROM s3_elmo_article_passages_preview p WHERE id=?
            ) SELECT s3t_elmo_article_passages_preview_proof(jsonb_populate_record(q,jsonb_build_object('preview_hash',s3t_elmo_article_passages_preview_digest(q)))) FROM candidate
            """,Boolean.class,forgedRoot.toString(),forgedRoot.path("fileSha256").asText(),forgedRoot.path("bindingSha256").asText(),forgedRoot.path("declarationSha256").asText(),preview)))));
        // Future report completion and future parser time independently fail against DB preview time.
        for(String field:List.of("auditedAt","parsedAt")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put(field,"2099-12-31T23:00:00.000000Z");
            passagesRehash(future,field.equals("auditedAt"));assertEquals("P0582",state(assertThrows(DataAccessException.class,()->passagesPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));passagesRehash(origin,true);
        assertEquals("P0574",state(assertThrows(DataAccessException.class,()->passagesPreview(project,config,principal,origin))));
        // Each exact actual pinned variant, including empty retained labels, is a valid saved source.
        for(String variant:List.of("fail","pass","not_checked")){
            byte[] masked;try(var stream=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-article-passages-"+variant+".masked.json")){assertNotNull(stream);masked=stream.readAllBytes();}
            var variantReceipt=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.parse(binding,UUID.randomUUID(),parsed,masked);
            com.fasterxml.jackson.databind.node.ObjectNode v=mapper.valueToTree(variantReceipt);assertEquals(variant,v.path("reportedCheckStatus").asText());assertEquals(4,v.path("sampledPageCount").asInt());if(variant.equals("fail"))assertEquals(List.of(1,2,4),v.path("rows").findValues("ordinal").stream().map(com.fasterxml.jackson.databind.JsonNode::asInt).toList());assertEquals(new String(masked,java.nio.charset.StandardCharsets.US_ASCII),passagesCanonical(v));assertEquals(variant.equals("fail")?3:0,v.path("affectedPageCount").asInt());
            passagesPreview(project,config,principal,v);
        }
        // Explicit typed masked-only minimum/boundary test, not a native artifact or a new acquisition.
        var minimum=r.deepCopy();minimum.put("receiptId",UUID.randomUUID().toString()).put("nativeFileBytes",1).put("reportedBudgetExhausted",true).put("reportedCheckStatus","pass").put("sampledPageCount",1).put("affectedPageCount",0);
        minimum.putArray("pages").addObject().put("ordinal",1).put("pageUrlSha256",rootHash);minimum.putArray("rows");
        passagesRehash(minimum,true);assertEquals(610,minimum.path("fileBytes").asInt());passagesPreview(project,config,principal,minimum);
        // Full 100 dense inventory and 100 reported affected refs: no clipping or reordinaling.
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("sampledPageCount",100).put("affectedPageCount",100);
        var inv=dense.putArray("pages");var refs=dense.putArray("rows");for(int oi=1;oi<=100;oi++){var entry=inv.addObject().put("ordinal",oi).put("pageUrlSha256",oi==1?rootHash:String.format("%064x",oi));refs.add(entry.deepCopy());}
        passagesRehash(dense,true);passagesPreview(project,config,principal,dense);
        // Native completion may occur after parsedAt as long as both independently precede actual preview creation.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());
        var audited=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        java.time.format.DateTimeFormatter millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("auditedAt",millis.format(audited));assertTrue(audited.isAfter(parsed));passagesRehash(later,true);passagesPreview(project,config,principal,later);
        assertEquals(9,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_article_passages_preview WHERE project_id=?",Integer.class,project)));
        var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());passagesRehash(extra,true);passagesPreview(project,config,principal,extra);
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());passagesRehash(capped,true);
        assertEquals("P0573",state(assertThrows(DataAccessException.class,()->passagesPreview(project,config,principal,capped))));
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3t_elmo_article_passages_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_elmo_article_passages_import i JOIN s3_elmo_article_passages_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_elmo_article_passages_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_elmo_article_passages_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-06\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"ELMO_ARTICLE_PASSAGES_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals("P0580",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0571",state(assertThrows(DataAccessException.class,()->passagesConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }

    @Test void v057ArticlePassagesCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(1099,fixed.fileBytes());assertEquals("8acb4cb791209fd5aadfda236320f349f94a6ef2058bf831d5ff46bd3ce66ad4",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.elmo.ElmoArticlePassagesReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),passagesCanonical(r));
        assertEquals("7d48eeb72642f0a9782405d4742e526aa350a2b49abdff3bb5b49c30143d085b",runtime.queryForObject("SELECT s3t_elmo_article_passages_binding_digest(?::jsonb)",String.class,j));
        assertEquals("988a3ce5003bd655b640b7291d82fc8760bd3f8c61d6ca04490754e40c94a6b7",runtime.queryForObject("SELECT s3t_elmo_article_passages_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("8277bfaea89d4d0f1384eb477ee3bcd2a4dd500c45b6784f7fb114387f9035fb",runtime.queryForObject("SELECT s3t_elmo_article_passages_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3t_elmo_article_passages_preview_digest(jsonb_populate_record(NULL::s3_elmo_article_passages_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("ef6883ed4d41475555aa01eef77a5df75f6c5eac2ac43897ef938591265cd46a",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3t_elmo_article_passages_request_digest(jsonb_populate_record(NULL::s3_elmo_article_passages_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("9811165b190e5769597d92f44ca5dde4f0f634ec1ddf0514b1e3c8da3e448b20",confirm);
    }
    @Test void v057ArticlePassagesAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3t_elmo_article_passages_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3t_elmo_article_passages_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_elmo_article_passages_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_elmo_article_passages_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_elmo_article_passages_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_elmo_article_passages_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_import_proof(s3_elmo_article_passages_preview,s3_elmo_article_passages_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3t_elmo_article_passages_import_proof(s3_elmo_article_passages_preview,s3_elmo_article_passages_import) TO adops_runtime");}
        guard.verify();
    }


    private static final String READINESS_PREVIEW_SQL="INSERT INTO s3_elmo_agent_readiness_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String READINESS_CONFIRM_SQL="INSERT INTO s3_elmo_agent_readiness_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String READINESS_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','elmo-agent-readiness-owner-file-v1')";
    private static String readinessCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3s_elmo_agent_readiness_canonical("+READINESS_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode readinessRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=readinessCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String readinessPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(READINESS_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String readinessConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(READINESS_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    

    @Test void v055ReadinessIndependentInventorySubsetAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V055 pinned synthetic agent readiness report')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com:443/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v055-viewer-"+UUID.randomUUID()),secondOwner=principal(ISSUER,"v055-owner-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");provision(ws1,secondOwner,"OWNER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParserTest.fixtureBytes();
        var binding=new ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com");
        var receipt=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),readinessCanonical(r));
        assertEquals(31,r.size());assertEquals(3,r.path("sampledPageCount").asInt());assertEquals(2,r.path("affectedPageCount").asInt());assertEquals(3,r.path("pages").size());assertEquals(2,r.path("rows").size());assertEquals(12,r.path("reportedCheckOrdinal").asInt());assertEquals("warn",r.path("reportedCheckStatus").asText());
        assertEquals(2,r.at("/rows/0/ordinal").asInt());assertEquals(3,r.at("/rows/1/ordinal").asInt());assertEquals(r.at("/pages/1/pageUrlSha256"),r.at("/rows/0/pageUrlSha256"));assertEquals(r.at("/pages/2/pageUrlSha256"),r.at("/rows/1/pageUrlSha256"));
        String rootHash=runtime.queryForObject("SELECT encode(sha256(convert_to('https://example.com/','UTF8')),'hex')",String.class);
        assertEquals(rootHash,r.at("/pages/0/pageUrlSha256").asText());
        var scopeProof=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s3s_elmo_agent_readiness_origin_hashes(?,?,?)::text",String.class,ws1,project,config)));
        assertEquals(2,scopeProof.size());assertEquals(r.path("expectedOriginSha256"),scopeProof.path("expectedOriginSha256"));assertEquals(rootHash,scopeProof.path("rootPageUrlSha256").asText());assertFalse(scopeProof.toString().contains("example.com"));
        // Actual sealed upstream synthetic producer bytes normalized offline; no native capture or target request.
        assertThrows(DataAccessException.class,()->readinessPreview(project,config,viewer,r));
        String hash=readinessPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3s_elmo_agent_readiness_preview_proof(p) FROM s3_elmo_agent_readiness_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_agent_readiness_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0555",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->readinessConfirm(project,config,imported,viewer,r,hash,key));
        assertEquals("P0561",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,imported,secondOwner,r,hash,key))));
        String request=readinessConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        String importProof="SELECT s3s_elmo_agent_readiness_import_proof(p,i) FROM s3_elmo_agent_readiness_import i JOIN s3_elmo_agent_readiness_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?";
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_agent_readiness_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0560",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0557",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Independent source-only dedup by declared native SHA or same canonical file across actors.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("reportedBudgetExhausted",!r.path("reportedBudgetExhausted").asBoolean());readinessRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=readinessPreview(project,config,secondOwner,sameNative);
        assertEquals("P0558",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());readinessRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=readinessPreview(project,config,principal,sameFile);
        assertEquals("P0558",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Forge canonical masked files and all dependent digests: independent DB semantic checks must reject.
        String emptySha="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        for(String bad:List.of("SAMPLED_COUNT","AFFECTED_COUNT","SAMPLED_ZERO","SAMPLED_CAP","INVENTORY_GAP","ROOT_HASH","DUPLICATE_HASH","INVENTORY_ORDER","ROW_ORDINAL","ROW_HASH","DUPLICATE_ROW","ROW_ORDER","ROW_FLOAT","ROW_EMPTY_SHA","INVENTORY_EMPTY_SHA","PASS_WITH_ROWS","NOT_CHECKED_WITH_ROWS","WARN_WITHOUT_ROWS","STATUS_INFO","CHECK_ORDINAL","BUDGET_STRING","NATIVE_PRECISION","NATIVE_YEAR","NATIVE_CALENDAR","NATIVE_EMPTY_SHA","RELEASE","WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var pages=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("pages");var rows=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("rows");var row=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(0);var first=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(0);var page2=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(1);
            switch(bad){
                case "SAMPLED_COUNT" -> forged.put("sampledPageCount",4);
                case "AFFECTED_COUNT" -> forged.put("affectedPageCount",1);
                case "SAMPLED_ZERO" -> {forged.put("sampledPageCount",0).put("affectedPageCount",0).put("reportedCheckStatus","pass");pages.removeAll();rows.removeAll();}
                case "SAMPLED_CAP" -> {forged.put("sampledPageCount",101);for(int i=4;i<=101;i++)pages.addObject().put("ordinal",i).put("pageUrlSha256",String.format("%064x",i));}
                case "INVENTORY_GAP" -> page2.put("ordinal",4);
                case "ROOT_HASH" -> first.put("pageUrlSha256","a".repeat(64));
                case "DUPLICATE_HASH" -> page2.put("pageUrlSha256",first.path("pageUrlSha256").asText());
                case "INVENTORY_ORDER" -> {var before=pages.get(0).deepCopy();pages.set(0,pages.get(1));pages.set(1,before);}
                case "ROW_ORDINAL" -> row.put("ordinal",1);
                case "ROW_HASH" -> row.put("pageUrlSha256",pages.get(2).path("pageUrlSha256").asText());
                case "DUPLICATE_ROW" -> rows.set(1,row.deepCopy());
                case "ROW_ORDER" -> {var before=rows.get(0).deepCopy();rows.set(0,rows.get(1));rows.set(1,before);}
                case "ROW_FLOAT" -> row.put("ordinal",2.5);
                case "ROW_EMPTY_SHA" -> row.put("pageUrlSha256",emptySha);
                case "INVENTORY_EMPTY_SHA" -> page2.put("pageUrlSha256",emptySha);
                case "PASS_WITH_ROWS" -> forged.put("reportedCheckStatus","pass");
                case "NOT_CHECKED_WITH_ROWS" -> forged.put("reportedCheckStatus","not_checked");
                case "WARN_WITHOUT_ROWS" -> {rows.removeAll();forged.put("affectedPageCount",0);}
                case "STATUS_INFO" -> forged.put("reportedCheckStatus","info");
                case "CHECK_ORDINAL" -> forged.put("reportedCheckOrdinal",11);
                case "BUDGET_STRING" -> forged.put("reportedBudgetExhausted","false");
                case "NATIVE_PRECISION" -> forged.put("auditedAt","2026-01-02T11:00:00.000001Z");
                case "NATIVE_YEAR" -> forged.put("auditedAt","1969-12-31T23:59:59.999000Z");
                case "NATIVE_CALENDAR" -> forged.put("auditedAt","2026-02-29T11:00:00.000000Z");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256",emptySha);
                case "RELEASE" -> forged.put("nativeRelease","v0.8.3");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            readinessRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("P0562",state(assertThrows(DataAccessException.class,()->readinessPreview(project,config,principal,forged))),bad);
        }
        // Historical proof independently rejects a substituted root even when all typed and envelope digests are rehashed.
        var forgedRoot=r.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)forgedRoot.at("/pages/0")).put("pageUrlSha256","a".repeat(64));readinessRehash(forgedRoot,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            WITH candidate AS (
              SELECT jsonb_populate_record(p,jsonb_build_object('receipt',?::jsonb,'file_sha256',?::text,'binding_sha256',?::text,'declaration_sha256',?::text)) AS q
              FROM s3_elmo_agent_readiness_preview p WHERE id=?
            ) SELECT s3s_elmo_agent_readiness_preview_proof(jsonb_populate_record(q,jsonb_build_object('preview_hash',s3s_elmo_agent_readiness_preview_digest(q)))) FROM candidate
            """,Boolean.class,forgedRoot.toString(),forgedRoot.path("fileSha256").asText(),forgedRoot.path("bindingSha256").asText(),forgedRoot.path("declarationSha256").asText(),preview)))));
        // Future report completion and future parser time independently fail against DB preview time.
        for(String field:List.of("auditedAt","parsedAt")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put(field,"2099-12-31T23:00:00.000000Z");
            readinessRehash(future,field.equals("auditedAt"));assertEquals("P0562",state(assertThrows(DataAccessException.class,()->readinessPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));readinessRehash(origin,true);
        assertEquals("P0554",state(assertThrows(DataAccessException.class,()->readinessPreview(project,config,principal,origin))));
        // Each exact actual pinned variant, including empty retained labels, is a valid saved source.
        for(String variant:List.of("fail","pass","not_checked")){
            byte[] masked;try(var stream=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-"+variant+".masked.json")){assertNotNull(stream);masked=stream.readAllBytes();}
            var variantReceipt=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(binding,UUID.randomUUID(),parsed,masked);
            com.fasterxml.jackson.databind.node.ObjectNode v=mapper.valueToTree(variantReceipt);assertEquals(variant,v.path("reportedCheckStatus").asText());assertEquals(new String(masked,java.nio.charset.StandardCharsets.US_ASCII),readinessCanonical(v));assertEquals(variant.equals("fail")?2:0,v.path("affectedPageCount").asInt());
            readinessPreview(project,config,principal,v);
        }
        // Explicit typed masked-only minimum/boundary test, not a native artifact or a new acquisition.
        var minimum=r.deepCopy();minimum.put("receiptId",UUID.randomUUID().toString()).put("nativeFileBytes",1).put("reportedBudgetExhausted",true).put("reportedCheckStatus","pass").put("sampledPageCount",1).put("affectedPageCount",0);
        minimum.putArray("pages").addObject().put("ordinal",1).put("pageUrlSha256",rootHash);minimum.putArray("rows");
        readinessRehash(minimum,true);assertEquals(608,minimum.path("fileBytes").asInt());readinessPreview(project,config,principal,minimum);
        // Full 100 dense inventory and 100 reported affected refs: no clipping or reordinaling.
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("sampledPageCount",100).put("affectedPageCount",100);
        var inv=dense.putArray("pages");var refs=dense.putArray("rows");for(int oi=1;oi<=100;oi++){var entry=inv.addObject().put("ordinal",oi).put("pageUrlSha256",oi==1?rootHash:String.format("%064x",oi));refs.add(entry.deepCopy());}
        readinessRehash(dense,true);readinessPreview(project,config,principal,dense);
        // Native completion may occur after parsedAt as long as both independently precede actual preview creation.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());
        var audited=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        java.time.format.DateTimeFormatter millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("auditedAt",millis.format(audited));assertTrue(audited.isAfter(parsed));readinessRehash(later,true);readinessPreview(project,config,principal,later);
        assertEquals(9,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_agent_readiness_preview WHERE project_id=?",Integer.class,project)));
        var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());readinessRehash(extra,true);readinessPreview(project,config,principal,extra);
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());readinessRehash(capped,true);
        assertEquals("P0553",state(assertThrows(DataAccessException.class,()->readinessPreview(project,config,principal,capped))));
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3s_elmo_agent_readiness_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_elmo_agent_readiness_import i JOIN s3_elmo_agent_readiness_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_elmo_agent_readiness_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_elmo_agent_readiness_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-06\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"ELMO_AGENT_READINESS_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals("P0560",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0551",state(assertThrows(DataAccessException.class,()->readinessConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }

    @Test void v055ReadinessCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(1000,fixed.fileBytes());assertEquals("4cd576bfc8849761c14568aaa5b52b405aae52f23d6e7198e667ea54d962a4a8",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.elmo.ElmoAgentReadinessReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),readinessCanonical(r));
        assertEquals("f7545ac3da7edf1bae5af8b1add86900175fb717bdbe6b2c5eb17aee980d20b2",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_binding_digest(?::jsonb)",String.class,j));
        assertEquals("45cceacc1656e9b932e4e83e2ccd855f7c5afc8e501b27aef82b4d045f17976f",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("7245bdccf0b8ec5c0ea3fb4214451fdabc0635c9b4ef9c722b63f748397ea174",runtime.queryForObject("SELECT s3s_elmo_agent_readiness_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3s_elmo_agent_readiness_preview_digest(jsonb_populate_record(NULL::s3_elmo_agent_readiness_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("026151b2db5155623ca251453beddb4baaed7775cb216031eed3d98b78de26c7",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3s_elmo_agent_readiness_request_digest(jsonb_populate_record(NULL::s3_elmo_agent_readiness_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("4cb4afbfd670e0c123025a6c09a0285e8b13380028cff65bb39dd7aeed644f53",confirm);
    }
    @Test void v055ReadinessAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3s_elmo_agent_readiness_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3s_elmo_agent_readiness_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3s_elmo_agent_readiness_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3s_elmo_agent_readiness_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_elmo_agent_readiness_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_elmo_agent_readiness_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_elmo_agent_readiness_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_elmo_agent_readiness_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3s_elmo_agent_readiness_import_proof(s3_elmo_agent_readiness_preview,s3_elmo_agent_readiness_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3s_elmo_agent_readiness_import_proof(s3_elmo_agent_readiness_preview,s3_elmo_agent_readiness_import) TO adops_runtime");}
        guard.verify();
    }


    private static final String TRAFFIC_PREVIEW_SQL="INSERT INTO s3_canonry_traffic_events_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String TRAFFIC_CONFIRM_SQL="INSERT INTO s3_canonry_traffic_events_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String TRAFFIC_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','canonry-traffic-events-owner-file-v1')";
    private static String trafficCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3r_canonry_traffic_events_canonical("+TRAFFIC_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode trafficRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=trafficCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3r_canonry_traffic_events_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3r_canonry_traffic_events_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3r_canonry_traffic_events_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String trafficPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(TRAFFIC_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String trafficConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(TRAFFIC_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    @Test void v052TrafficIndependentTypedProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V052 pinned synthetic route masked traffic observations')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com:443/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v052-viewer-"+UUID.randomUUID()),secondOwner=principal(ISSUER,"v052-owner-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");provision(ws1,secondOwner,"OWNER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest.fixtureBytes();
        var receipt=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.parse(new ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),trafficCanonical(r));
        assertEquals(28,r.size());assertEquals(3,r.at("/counts/nativeEventRowsCount").asInt());assertEquals(1,r.path("rows").size());assertEquals(1,r.at("/counts/omittedClaimedUnverifiedCount").asInt());assertEquals(1,r.at("/counts/omittedIncompleteManifestCount").asInt());
        assertEquals(2,r.at("/rows/0/ordinal").asInt());assertEquals("openai-gptbot",r.at("/rows/0/botId").asText());assertEquals(5,r.at("/rows/0/hits").asInt());assertEquals(2,r.at("/rows/0/manifestUsages").size());
        // Actual sealed upstream synthetic route export, not a current capture or independently verified bot.
        assertThrows(DataAccessException.class,()->trafficPreview(project,config,viewer,r));
        String hash=trafficPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3r_canonry_traffic_events_preview_proof(p) FROM s3_canonry_traffic_events_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_traffic_events_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0525",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->trafficConfirm(project,config,imported,viewer,r,hash,key));
        assertEquals("P0531",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,imported,secondOwner,r,hash,key))));
        String request=trafficConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3r_canonry_traffic_events_import_proof(p,i) FROM s3_canonry_traffic_events_import i JOIN s3_canonry_traffic_events_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_traffic_events_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0530",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0527",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Independent source-only dedup by declared native SHA or same canonical file across actors.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("sourceIdSha256","a".repeat(64));trafficRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=trafficPreview(project,config,secondOwner,sameNative);
        assertEquals("P0528",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());trafficRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=trafficPreview(project,config,principal,sameFile);
        assertEquals("P0528",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Forge canonical masked files and all dependent digests: the DB must independently reject semantic contradictions.
        for(String bad:List.of("COUNT","ROW_ORDINAL","DUPLICATE_ORDINAL","DUPLICATE_KEY","ASCENDING_HOUR","STATUS","FLOAT","LIMIT","ROW_PRECISION","WINDOW_PRECISION","WINDOW_TOO_LONG","START_AFTER_END","ROW_BEFORE","ROW_AT_END","ROW_YEAR","BOT","VERIFICATION","PATH_CLASS","HITS_ZERO","UNATTRIBUTED","MANIFEST_DUP","MANIFEST_SUM","MANIFEST_OVERFLOW","MANIFEST_EMPTY","MANIFEST_CAP","MANIFEST_EMPTY_SHA","PATH_EMPTY_SHA","NATIVE_EMPTY_SHA","SOURCE_EMPTY_SHA","NATIVE_RELEASE","WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var counts=(com.fasterxml.jackson.databind.node.ObjectNode)forged.path("counts");var row=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/rows/0");var rows=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("rows");var manifests=(com.fasterxml.jackson.databind.node.ArrayNode)row.path("manifestUsages");
            switch(bad){
                case "COUNT" -> counts.put("retainedCount",2);
                case "ROW_ORDINAL" -> row.put("ordinal",4);
                case "DUPLICATE_ORDINAL","DUPLICATE_KEY","ASCENDING_HOUR" -> {
                    var second=row.deepCopy();counts.put("nativeEventRowsCount",4).put("retainedCount",2);
                    second.put("ordinal",bad.equals("DUPLICATE_ORDINAL")?2:3);
                    if(bad.equals("DUPLICATE_ORDINAL"))second.put("status",503);
                    if(bad.equals("ASCENDING_HOUR")){forged.put("windowEnd","2026-01-02T12:00:00.000000Z");second.put("tsHour","2026-01-02T11:00:00.000000Z");}
                    rows.add(second);
                }
                case "STATUS" -> row.put("status",0);
                case "FLOAT" -> row.put("hits",5.5);
                case "LIMIT" -> counts.put("nativeEventRowsCount",4).put("omittedLimitCount",1);
                case "ROW_PRECISION" -> row.put("tsHour","2026-01-02T10:00:00.000001Z");
                case "WINDOW_PRECISION" -> forged.put("windowStart","2026-01-02T10:00:00.001000Z");
                case "WINDOW_TOO_LONG" -> forged.put("windowStart","2025-12-26T10:00:00.000000Z");
                case "START_AFTER_END" -> forged.put("windowStart","2026-01-02T12:00:00.000000Z");
                case "ROW_BEFORE" -> row.put("tsHour","2026-01-02T09:00:00.000000Z");
                case "ROW_AT_END" -> row.put("tsHour","2026-01-02T11:00:00.000000Z");
                case "ROW_YEAR" -> row.put("tsHour","1969-12-31T23:00:00.000000Z");
                case "BOT" -> row.put("botId","unknown-crawler");
                case "VERIFICATION" -> row.put("verificationStatus","claimed_unverified");
                case "PATH_CLASS" -> row.put("pathClass","unknown");
                case "HITS_ZERO" -> row.put("hits",0);
                case "UNATTRIBUTED" -> row.put("verificationUnattributedHits",1);
                case "MANIFEST_DUP" -> ((com.fasterxml.jackson.databind.node.ObjectNode)manifests.get(1)).put("manifestSha256",manifests.get(0).path("manifestSha256").asText());
                case "MANIFEST_SUM" -> ((com.fasterxml.jackson.databind.node.ObjectNode)manifests.get(1)).put("hits",4);
                case "MANIFEST_OVERFLOW" -> {
                    row.put("hits",705032704);manifests.removeAll();
                    // 5,000,000,000 wraps to 705,032,704 as int. bigint/long must reject.
                    for(int mi=1;mi<=5;mi++)manifests.addObject().put("manifestSha256",String.format("%064x",mi)).put("hits",1000000000);
                }
                case "MANIFEST_EMPTY" -> manifests.removeAll();
                case "MANIFEST_CAP" -> {manifests.removeAll();row.put("hits",9);for(int mi=1;mi<=9;mi++)manifests.addObject().put("manifestSha256",String.format("%064x",mi)).put("hits",1);}
                case "MANIFEST_EMPTY_SHA" -> ((com.fasterxml.jackson.databind.node.ObjectNode)manifests.get(0)).put("manifestSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "PATH_EMPTY_SHA" -> row.put("pathSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "SOURCE_EMPTY_SHA" -> forged.put("sourceIdSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "NATIVE_RELEASE" -> forged.put("nativeRelease","v7.201.0");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            trafficRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("XX000",state(assertThrows(DataAccessException.class,()->trafficPreview(project,config,principal,forged))),bad);
        }
        // Syntactically valid future full hours are rejected by actual authoritative DB time.
        for(String field:List.of("windowStart","windowEnd","row")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString());
            if(field.equals("row"))((com.fasterxml.jackson.databind.node.ObjectNode)future.at("/rows/0")).put("tsHour","2099-12-31T23:00:00.000000Z");else future.put(field,"2099-12-31T23:00:00.000000Z");
            trafficRehash(future,true);assertEquals("P0532",state(assertThrows(DataAccessException.class,()->trafficPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));trafficRehash(origin,true);
        assertEquals("P0524",state(assertThrows(DataAccessException.class,()->trafficPreview(project,config,principal,origin))));
        var empty=r.deepCopy();empty.put("receiptId",UUID.randomUUID().toString()).put("nativeFileBytes",1);empty.putArray("rows");
        empty.putObject("counts").put("nativeEventRowsCount",0).put("retainedCount",0).put("omittedUnknownBotCount",0).put("omittedUnknownVerificationCount",0).put("omittedClaimedUnverifiedCount",0).put("omittedNoneligibleCount",0).put("omittedUnsupportedPathCount",0).put("omittedIncompleteManifestCount",0).put("omittedLimitCount",0);
        trafficRehash(empty,true);assertEquals(774,empty.path("fileBytes").asInt());trafficPreview(project,config,principal,empty);
        // Same hour+path may occur at different status; preserve separate native ordinals and exact tie order.
        var tie=r.deepCopy();tie.put("receiptId",UUID.randomUUID().toString());
        ((com.fasterxml.jackson.databind.node.ObjectNode)tie.path("counts")).put("nativeEventRowsCount",4).put("retainedCount",2);
        var tied=((com.fasterxml.jackson.databind.node.ObjectNode)tie.at("/rows/0")).deepCopy();tied.put("ordinal",3).put("status",503);
        ((com.fasterxml.jackson.databind.node.ArrayNode)tie.path("rows")).add(tied);trafficRehash(tie,true);trafficPreview(project,config,principal,tie);
        // Generated masked test-only dense 100×8 (not upstream captured output). Exact 604800-second UTC boundary.
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("windowStart","2025-12-26T11:00:00.000000Z");
        dense.putObject("counts").put("nativeEventRowsCount",101).put("retainedCount",100).put("omittedUnknownBotCount",0).put("omittedUnknownVerificationCount",0).put("omittedClaimedUnverifiedCount",0).put("omittedNoneligibleCount",0).put("omittedUnsupportedPathCount",0).put("omittedIncompleteManifestCount",0).put("omittedLimitCount",1);
        var rows=dense.putArray("rows");for(int oi=1;oi<=100;oi++){
            var row=rows.addObject().put("ordinal",oi).put("tsHour","2026-01-02T10:00:00.000000Z").put("botId","openai-gptbot").put("verificationStatus","verified").put("pathSha256",String.format("%064x",oi)).put("pathClass","other").put("status",200).put("hits",1000000000).put("verificationUnattributedHits",0);
            var usages=row.putArray("manifestUsages");for(int mi=1;mi<=8;mi++)usages.addObject().put("manifestSha256",String.format("%064x",mi)).put("hits",125000000);
        }
        trafficRehash(dense,true);trafficPreview(project,config,principal,dense);
        var trailing=dense.deepCopy();trailing.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)trailing.at("/rows/99")).put("ordinal",101);trafficRehash(trailing,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->trafficPreview(project,config,principal,trailing))));
        // The native full-hour window may end after parsedAt, while both precede actual preview creation.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());
        var end=parsed.plusSeconds(5400).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        java.time.format.DateTimeFormatter hour=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH':00:00.000000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("windowStart",hour.format(end.minusSeconds(3600))).put("windowEnd",hour.format(end));
        ((com.fasterxml.jackson.databind.node.ObjectNode)later.at("/rows/0")).put("tsHour",hour.format(end.minusSeconds(3600)));
        assertTrue(end.isAfter(parsed));trafficRehash(later,true);trafficPreview(project,config,principal,later);
        assertEquals(7,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_traffic_events_preview WHERE project_id=?",Integer.class,project)));
        for(int i=0;i<3;i++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());trafficRehash(extra,true);trafficPreview(project,config,principal,extra);}
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());trafficRehash(capped,true);
        assertEquals("P0523",state(assertThrows(DataAccessException.class,()->trafficPreview(project,config,principal,capped))));
        // Full proof rejects an import at the preview's exclusive expiry.
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3r_canonry_traffic_events_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_canonry_traffic_events_import i JOIN s3_canonry_traffic_events_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_canonry_traffic_events_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_canonry_traffic_events_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-06\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3r_canonry_traffic_events_import_proof(p,i) FROM s3_canonry_traffic_events_import i JOIN s3_canonry_traffic_events_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0530",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0521",state(assertThrows(DataAccessException.class,()->trafficConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }
    @Test void v052TrafficCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(1251,fixed.fileBytes());assertEquals("9cda0898d07febd5968062230b876d6d644441f70dcec7758d1727f9b6a406bf",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),trafficCanonical(r));
        assertEquals("f60f7b736007c6dfd07baab7258d19c379b4523ce9ee4e3de06b15bf47abb0b6",runtime.queryForObject("SELECT s3r_canonry_traffic_events_binding_digest(?::jsonb)",String.class,j));
        assertEquals("8ee557fec6a506fc371ee8cdc54aecd971745276e3f7ce8c6d4804bd9cbc9460",runtime.queryForObject("SELECT s3r_canonry_traffic_events_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("4893316e2a59b8b370cbe7c27c65e7a19c609004a137c761cc12bf22db57252c",runtime.queryForObject("SELECT s3r_canonry_traffic_events_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3r_canonry_traffic_events_preview_digest(jsonb_populate_record(NULL::s3_canonry_traffic_events_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("78ee0804b70f26ca803176ddca5bd346111767e347f4504b9270e31cb5016bf9",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3r_canonry_traffic_events_request_digest(jsonb_populate_record(NULL::s3_canonry_traffic_events_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("b09c7a9c8902b2bc4588e46bd92a0a3fa01a8f1b7d443185a117d527766fd614",confirm);
    }
    @Test void v052TrafficAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3r_canonry_traffic_events_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3r_canonry_traffic_events_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_canonry_traffic_events_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_canonry_traffic_events_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_canonry_traffic_events_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_canonry_traffic_events_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_import_proof(s3_canonry_traffic_events_preview,s3_canonry_traffic_events_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3r_canonry_traffic_events_import_proof(s3_canonry_traffic_events_preview,s3_canonry_traffic_events_import) TO adops_runtime");}
        guard.verify();
    }

    private static final String DELIVERY_PREVIEW_SQL="INSERT INTO s3_lighthouse_delivery_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String DELIVERY_CONFIRM_SQL="INSERT INTO s3_lighthouse_delivery_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String DELIVERY_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','lighthouse-delivery-owner-file-v1')";
    private static String deliveryCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3p_lighthouse_delivery_canonical("+DELIVERY_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode deliveryRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=deliveryCanonical(r);
            r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3p_lighthouse_delivery_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3p_lighthouse_delivery_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3p_lighthouse_delivery_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String deliveryPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(DELIVERY_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String deliveryConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(DELIVERY_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    @Test void v048DeliveryIndependentTypedProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V048 synthetic masked Lighthouse delivery')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v048-viewer-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '60 seconds'",java.time.OffsetDateTime.class).toInstant();
        String observed=runtime.queryForObject("SELECT s3m_ai_referral_time(clock_timestamp()-interval '30 seconds')",String.class);
        var file=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest.fixtureBytes());file.put("observedAt",observed);
        byte[] raw=mapper.writeValueAsBytes(file);
        var receipt=ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.parse(new ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),deliveryCanonical(r));
        assertEquals(28,r.size());assertEquals(2,r.path("audits").size());assertEquals(0,r.at("/audits/1/items/0/cacheLifetimeMs").asLong());assertEquals(315360000000L,r.at("/audits/1/items/1/cacheLifetimeMs").asLong());
        // ObservedAt after parser timestamp allowed: each independently <= database creation.
        assertThrows(DataAccessException.class,()->deliveryPreview(project,config,viewer,r));
        String hash=deliveryPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3p_lighthouse_delivery_preview_proof(p) FROM s3_lighthouse_delivery_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_lighthouse_delivery_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0485",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,imported,viewer,r,hash,key));
        String request=deliveryConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3p_lighthouse_delivery_import_proof(p,i) FROM s3_lighthouse_delivery_import i JOIN s3_lighthouse_delivery_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_lighthouse_delivery_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0490",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0487",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Same native SHA, different structurally valid original masked bytes; and exact duplicate file with new receipt ID.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)sameNative.path("configuredViewport")).put("width",413);deliveryRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=deliveryPreview(project,config,principal,sameNative);
        assertEquals("P0488",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());deliveryRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=deliveryPreview(project,config,principal,sameFile);
        assertEquals("P0488",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Full rehash of forged values (including structural canonical masked SHA) must not bypass SQL type/count/order proof.
        for(String bad:List.of("COUNT","ORDINAL","TTL","COMPRESSION_TTL","WASTED","UNAVAILABLE","LIMIT","FLOAT","EMPTY_SHA","NATIVE_EMPTY_SHA","WRONG_FILE_SHA","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var compression=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/audits/0");
            var item=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/audits/0/items/0");
            switch(bad){
                case "COUNT" -> compression.put("retainedItemCount",3);
                case "ORDINAL" -> ((com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/audits/0/items/1")).put("ordinal",1);
                case "TTL" -> ((com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/audits/1/items/1")).put("cacheLifetimeMs",315360000001L);
                case "COMPRESSION_TTL" -> item.put("cacheLifetimeMs",0);
                case "WASTED" -> item.put("wastedBytes",1000000000);
                case "UNAVAILABLE" -> compression.put("state","UNAVAILABLE");
                case "LIMIT" -> compression.put("reportedItemCount",5).put("omittedLimitCount",1);
                case "FLOAT" -> item.put("ordinal",1.5);
                case "EMPTY_SHA" -> item.put("resourceUrlSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            deliveryRehash(forged,!Set.of("WRONG_FILE_SHA","EXTRA_ROOT").contains(bad));
            assertEquals("XX000",state(assertThrows(DataAccessException.class,()->deliveryPreview(project,config,principal,forged))),bad);
        }
        var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put("observedAt","2099-12-31T23:59:59.999999Z");deliveryRehash(future,true);
        assertEquals("P0492",state(assertThrows(DataAccessException.class,()->deliveryPreview(project,config,principal,future))));
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));deliveryRehash(origin,true);
        assertEquals("P0484",state(assertThrows(DataAccessException.class,()->deliveryPreview(project,config,principal,origin))));
        var empty=r.deepCopy();empty.put("receiptId",UUID.randomUUID().toString());
        var ec=(com.fasterxml.jackson.databind.node.ObjectNode)empty.at("/audits/0");ec.put("reportedItemCount",0).put("retainedItemCount",0).put("omittedZeroCount",0).put("omittedUnsupportedCount",0).put("omittedLimitCount",0).putArray("items");
        var un=(com.fasterxml.jackson.databind.node.ObjectNode)empty.at("/audits/1");un.put("state","UNAVAILABLE").putNull("reportedItemCount").putNull("retainedItemCount").putNull("omittedZeroCount").putNull("omittedUnsupportedCount").putNull("omittedLimitCount").putArray("items");
        deliveryRehash(empty,true);deliveryPreview(project,config,principal,empty);
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString());
        for(int ai=0;ai<2;ai++){
            var a=(com.fasterxml.jackson.databind.node.ObjectNode)dense.path("audits").get(ai);
            a.put("reportedItemCount",500).put("retainedItemCount",100).put("omittedZeroCount",100).put("omittedUnsupportedCount",100).put("omittedLimitCount",200);
            var items=a.putArray("items");for(int oi=1;oi<=100;oi++){var v=items.addObject().put("ordinal",oi*3).put("resourceUrlSha256","a".repeat(64)).put("totalBytes",1000000000).put("wastedBytes",1);if(ai==0)v.putNull("cacheLifetimeMs");else v.put("cacheLifetimeMs",315360000000L);}
        }
        deliveryRehash(dense,true);deliveryPreview(project,config,principal,dense);
        assertEquals(5,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_lighthouse_delivery_preview WHERE project_id=?",Integer.class,project)));
        for(int i=0;i<5;i++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());deliveryRehash(extra,true);deliveryPreview(project,config,principal,extra);}
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());deliveryRehash(capped,true);
        assertEquals("P0483",state(assertThrows(DataAccessException.class,()->deliveryPreview(project,config,principal,capped))));
        // The exact historical import proof independently rejects a forged import time at the exclusive expiry boundary.
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3p_lighthouse_delivery_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_lighthouse_delivery_import i JOIN s3_lighthouse_delivery_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_lighthouse_delivery_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_lighthouse_delivery_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"S-12\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"LIGHTHOUSE_DELIVERY_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3p_lighthouse_delivery_import_proof(p,i) FROM s3_lighthouse_delivery_import i JOIN s3_lighthouse_delivery_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0490",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0481",state(assertThrows(DataAccessException.class,()->deliveryConfirm(project,config,UUID.randomUUID(),principal,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }
    @Test void v048DeliveryCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest.fixedReceipt();
        var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(1546,fixed.fileBytes());assertEquals("34b5c316f9bd86642c0317e31654dd8e1b9164761096f9c38900fa9aa2b1372f",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),deliveryCanonical(r));
        assertEquals("b9e5de79bc7fbde0dd732406aed55188973f1b555ccf8f0160ca09e0604c7739",runtime.queryForObject("SELECT s3p_lighthouse_delivery_binding_digest(?::jsonb)",String.class,j));
        assertEquals("096eba9948bff40076938693f866aaf138558427944163dc8d4b88297cbe36e2",runtime.queryForObject("SELECT s3p_lighthouse_delivery_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("c6d1763ba52bb4693b477f2af233a28f9420fe80c53566d3b1c39eda7fd6de85",runtime.queryForObject("SELECT s3p_lighthouse_delivery_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3p_lighthouse_delivery_preview_digest(jsonb_populate_record(NULL::s3_lighthouse_delivery_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-02T00:00:00.000000Z','expires_at','2026-01-02T00:15:00.000000Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("5e0f9ade8b34a22415978c8cf7017c70f54d95647a1d10f8900ec46612adaec5",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3p_lighthouse_delivery_request_digest(jsonb_populate_record(NULL::s3_lighthouse_delivery_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("ceb0c14ffe6dfa5fb3a3158969343c69ff60bc289908ceda41444781c8dcf4cc",confirm);
    }
    @Test void v048DeliveryAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3p_lighthouse_delivery_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3p_lighthouse_delivery_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3p_lighthouse_delivery_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3p_lighthouse_delivery_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3_lighthouse_delivery_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_lighthouse_delivery_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3_lighthouse_delivery_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_lighthouse_delivery_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3p_lighthouse_delivery_import_proof(s3_lighthouse_delivery_preview,s3_lighthouse_delivery_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3p_lighthouse_delivery_import_proof(s3_lighthouse_delivery_preview,s3_lighthouse_delivery_import) TO adops_runtime");}
        guard.verify();
    }

    private static final String SERP_PREVIEW_SQL="INSERT INTO s3o_serp_advanced_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String SERP_CONFIRM_SQL="INSERT INTO s3o_serp_advanced_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    // Deliberately synthetic direct DB proof fixture; file bytes/preimages are not proven by SQL.
    private static com.fasterxml.jackson.databind.node.ObjectNode serpDbShape(ObjectMapper mapper,UUID project,UUID config)throws Exception{
        UUID id=UUID.randomUUID();
        String parsed=in(ws1,()->runtime.queryForObject("SELECT s3m_ai_referral_time(clock_timestamp()-interval '60 seconds')",String.class));
        String observed=in(ws1,()->runtime.queryForObject("SELECT to_char((clock_timestamp()-interval '30 seconds') AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')",String.class));
        String origin=in(ws1,()->runtime.queryForObject("SELECT s3o_serp_advanced_origin_sha(?,?,?)",String.class,ws1,project,config));
        var r=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree("""
            {"receiptId":"%s","workspaceId":"%s","projectId":"%s","configVersionId":"%s","catalogVersionId":"2026-12-23-v1","expectedOriginSha256":"%s",
            "source":"SERP_ADVANCED_OWNER","sourceVersion":"owner-upload-v1","normalizerRevision":"dataforseo-google-organic-task-get-advanced-v1","bindingRevision":"serp-advanced-binding-v1","sourceTrust":"OWNER_UPLOADED_UNVERIFIED","authorizesMetricPass":false,"populationCoverageKnown":false,
            "parsedAt":"%s","fileSha256":"%s","fileBytes":4096,"bindingSha256":"%s","declarationSha256":"%s","normalizedSha256":"%s",
            "nativeApiVersion":"0.1.20260425","nativeFileSha256":"%s","nativeFileBytes":8192,"adapterRevision":"serp-advanced-offline-v1","querySha256":"%s","searchDomainSha256":"%s","locationCode":2840,"languageCode":"en-us","device":"DESKTOP","os":"WINDOWS","observedAt":"%s",
            "spellState":"NONE_REPORTED","correctionType":null,"correctedQuerySha256":null,"nativeItemsState":"ARRAY_RETAINED","nativeItemsCount":5,
            "typeSummary":[{"type":"ORGANIC","listed":true},{"type":"FEATURED_SNIPPET","listed":true},{"type":"PEOPLE_ALSO_ASK","listed":true},{"type":"AI_OVERVIEW","listed":true}],
            "items":[
              {"itemOrdinal":1,"type":"ORGANIC","rankGroup":1,"rankAbsolute":1,"page":1,"position":"LEFT","url":{"state":"USABLE","urlSha256":"%s","hostSha256":"%s"},"details":null},
              {"itemOrdinal":3,"type":"FEATURED_SNIPPET","rankGroup":1,"rankAbsolute":1,"page":1,"position":"LEFT","url":{"state":"UNSAFE_OR_UNSUPPORTED","urlSha256":null,"hostSha256":null},"details":null},
              {"itemOrdinal":4,"type":"PEOPLE_ALSO_ASK","rankGroup":1,"rankAbsolute":3,"page":1,"position":"LEFT","url":null,"details":{"questionsState":"ARRAY_RETAINED","questions":[{"questionOrdinal":2,"questionSha256":"%s","expandedState":"ARRAY_RETAINED","answers":[{"answerOrdinal":2,"url":{"state":"UNAVAILABLE","urlSha256":null,"hostSha256":null},"textState":"NONEMPTY"}],"otherExpandedCount":1}],"otherChildCount":1}},
              {"itemOrdinal":5,"type":"AI_OVERVIEW","rankGroup":1,"rankAbsolute":3,"page":1,"position":"RIGHT","url":null,"details":{"asynchronous":true,"markdownState":"UNAVAILABLE","elementsState":"ARRAY_RETAINED","elements":[{"elementOrdinal":2,"textState":"EMPTY","referencesState":"ARRAY_RETAINED","references":[{"referenceOrdinal":1,"url":{"state":"UNSAFE_OR_UNSUPPORTED","urlSha256":null,"hostSha256":null}}],"otherReferenceCount":0}],"otherElementCount":1,"referencesState":"ARRAY_RETAINED","references":[{"referenceOrdinal":2,"url":{"state":"USABLE","urlSha256":"%s","hostSha256":"%s"}}],"otherReferenceCount":1}}
            ],
            "counts":{"retainedItems":4,"otherTopItems":1,"organicItems":1,"featuredSnippetItems":1,"paaItems":1,"aioItems":1,"paaQuestions":1,"paaAnswers":1,"aioElements":1,"aioReferences":2,"usableUrls":2,"unavailableUrls":1,"unsupportedUrls":2}}
            """.formatted(id,ws1,project,config,origin,parsed,HASH,HASH,HASH,HASH,"b".repeat(64),"c".repeat(64),"d".repeat(64),observed,"e".repeat(64),"f".repeat(64),"1".repeat(64),"e".repeat(64),"f".repeat(64)));
        return serpRehash(r);
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode serpRehash(com.fasterxml.jackson.databind.node.ObjectNode r){
        r.put("bindingSha256",runtime.queryForObject("SELECT s3o_serp_advanced_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3o_serp_advanced_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3o_serp_advanced_normalized_digest(?::jsonb)",String.class,r.toString()));
        return r;
    }
    private static UUID serpReceiptId(com.fasterxml.jackson.databind.JsonNode r){return UUID.fromString(r.path("receiptId").asText());}
    private static String serpPreview(UUID project,UUID config,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(SERP_PREVIEW_SQL,String.class,ws1,project,serpReceiptId(r),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),principal,r.toString(),HASH));
    }
    private static String serpConfirm(UUID project,UUID config,UUID imported,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(SERP_CONFIRM_SQL,String.class,ws1,project,imported,serpReceiptId(r),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,principal,key,HASH));
    }
    private static String state(DataAccessException e){return ((SQLException)e.getMostSpecificCause()).getSQLState();}
    @Test void v045MaskedSerpIndependentProofAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V045 masked SERP fixture')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        var r=serpDbShape(mapper,project,config);
        // ObservedAt after parsedAt is permitted: both independently precede DB preview-created time.
        String hash=serpPreview(project,config,r);UUID preview=serpReceiptId(r);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3o_serp_advanced_preview_proof(p) FROM s3o_serp_advanced_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3o_serp_advanced_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        String request=serpConfirm(project,config,imported,r,hash,key);
        assertNotNull(request);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3o_serp_advanced_import_proof(p,i) FROM s3o_serp_advanced_import i JOIN s3o_serp_advanced_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0460",state(assertThrows(DataAccessException.class,()->serpConfirm(project,config,UUID.randomUUID(),r,hash,key))));
        assertEquals("P0457",state(assertThrows(DataAccessException.class,()->serpConfirm(project,config,UUID.randomUUID(),r,hash,UUID.randomUUID().toString()))));
        // Independent masked hashes prevent duplicate imports even if other hash is different.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("fileSha256","2".repeat(64));serpRehash(sameNative);String sameNativeHash=serpPreview(project,config,sameNative);
        assertEquals("P0458",state(assertThrows(DataAccessException.class,()->serpConfirm(project,config,UUID.randomUUID(),sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString()).put("nativeFileSha256","3".repeat(64));serpRehash(sameFile);String sameFileHash=serpPreview(project,config,sameFile);
        assertEquals("P0458",state(assertThrows(DataAccessException.class,()->serpConfirm(project,config,UUID.randomUUID(),sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Rehash malformed normalized JSON to demonstrate independent typed validation, not merely digest equality.
        var wrongCount=r.deepCopy();wrongCount.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)wrongCount.get("counts")).put("aioReferences",1);serpRehash(wrongCount);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,wrongCount))));
        var wrongOrdinal=r.deepCopy();wrongOrdinal.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)wrongOrdinal.at("/items/2/details/questions/0/answers/0")).put("answerOrdinal",3);serpRehash(wrongOrdinal);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,wrongOrdinal))));
        var wrongUrl=r.deepCopy();wrongUrl.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)wrongUrl.at("/items/1/url")).put("urlSha256",HASH);serpRehash(wrongUrl);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,wrongUrl))));
        var wrongList=r.deepCopy();wrongList.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)wrongList.at("/typeSummary/2")).put("listed",false);serpRehash(wrongList);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,wrongList))));
        var wrongOrigin=r.deepCopy();wrongOrigin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256",HASH);serpRehash(wrongOrigin);
        assertEquals("P0454",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,wrongOrigin))));
        var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put("observedAt","2099-12-31T23:59:59Z");serpRehash(future);
        assertEquals("P0462",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,future))));
        // Each nested list is individually valid, yet >50k lexical-equivalent tokens across all items.
        var giant=r.deepCopy();giant.put("receiptId",UUID.randomUUID().toString()).put("fileBytes",524288).put("nativeItemsCount",3);
        var items=giant.putArray("items");
        for(int itemOrdinal=1;itemOrdinal<=3;itemOrdinal++){
            var top=items.addObject().put("itemOrdinal",itemOrdinal).put("type","AI_OVERVIEW").put("rankGroup",1).put("rankAbsolute",itemOrdinal).put("page",1).put("position","LEFT").putNull("url");
            var d=top.putObject("details").put("asynchronous",true).put("markdownState","UNAVAILABLE").put("elementsState","ARRAY_RETAINED");
            var elements=d.putArray("elements");for(int elementOrdinal=1;elementOrdinal<=30;elementOrdinal++){
                var e=elements.addObject().put("elementOrdinal",elementOrdinal).put("textState","EMPTY").put("referencesState","ARRAY_RETAINED");var refs=e.putArray("references");
                for(int referenceOrdinal=1;referenceOrdinal<=50;referenceOrdinal++)refs.addObject().put("referenceOrdinal",referenceOrdinal).putObject("url").put("state","UNAVAILABLE").putNull("urlSha256").putNull("hostSha256");
                e.put("otherReferenceCount",0);
            }
            d.put("otherElementCount",0).put("referencesState","ARRAY_RETAINED").put("otherReferenceCount",0).putArray("references");
        }
        var counts=giant.putObject("counts");counts.put("retainedItems",3).put("otherTopItems",0).put("organicItems",0).put("featuredSnippetItems",0).put("paaItems",0).put("aioItems",3).put("paaQuestions",0).put("paaAnswers",0).put("aioElements",90).put("aioReferences",4500).put("usableUrls",0).put("unavailableUrls",4500).put("unsupportedUrls",0);
        serpRehash(giant);assertEquals("XX000",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,giant))));
        // Valid empty retained array and valid unavailable are distinct; summary metadata is not evidence.
        var unavailable=r.deepCopy();unavailable.put("receiptId",UUID.randomUUID().toString()).put("nativeItemsState","NOT_AVAILABLE").put("nativeItemsCount",0).putArray("items");
        var zero=unavailable.putObject("counts");for(String name:List.of("retainedItems","otherTopItems","organicItems","featuredSnippetItems","paaItems","aioItems","paaQuestions","paaAnswers","aioElements","aioReferences","usableUrls","unavailableUrls","unsupportedUrls"))zero.put(name,0);
        serpRehash(unavailable);serpPreview(project,config,unavailable);
        var empty=unavailable.deepCopy();empty.put("receiptId",UUID.randomUUID().toString()).put("nativeItemsState","ARRAY_RETAINED");serpRehash(empty);serpPreview(project,config,empty);
        assertEquals(5,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3o_serp_advanced_preview WHERE project_id=?",Integer.class,project)));
        for(int idx=0;idx<5;idx++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());serpRehash(extra);serpPreview(project,config,extra);}
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());serpRehash(capped);
        assertEquals("P0453",state(assertThrows(DataAccessException.class,()->serpPreview(project,config,capped))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3o_serp_advanced_preview SET preview_hash=? WHERE id=?",HASH,preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3o_serp_advanced_import WHERE id=?",imported)));
        // No V045 source admission to any stored evaluator. Prior capabilities remain unchanged.
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-05\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"SERP_ADVANCED_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3o_serp_advanced_import_proof(p,i) FROM s3o_serp_advanced_import i JOIN s3o_serp_advanced_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?",Boolean.class,imported)));
        assertEquals("P0451",state(assertThrows(DataAccessException.class,()->serpConfirm(project,config,UUID.randomUUID(),sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }

    @Test void v045SerpCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.serp.SerpAdvancedReportParserTest.fixedReceipt();
        String j=new ObjectMapper().findAndRegisterModules().writeValueAsString(fixed);
        assertEquals("3ce6ee2a615429c7c057316b19154a3ac56eb8cdf2ff240d04734844f15825fe",fixed.fileSha256());assertEquals(3145,fixed.fileBytes());
        assertEquals("996fb039787cc631a785798473b79bae75c734238df405ba38dae66881ab176d",runtime.queryForObject("SELECT encode(sha256(s3o_serp_advanced_token('V045')||s3o_serp_advanced_token(NULL::text)||s3o_serp_advanced_token('')||s3o_serp_advanced_token('é')),'hex')",String.class));
        assertEquals("cffad14ce58e4aec0afd96137163b930eb7860194f3e3720a1a11203006a7a90",runtime.queryForObject("SELECT s3o_serp_advanced_binding_digest(?::jsonb)",String.class,j));
        assertEquals("3dcc91af7323f5112aab1ea77bd0315074a7948ae740b4a8870ae1c0236a75c6",runtime.queryForObject("SELECT s3o_serp_advanced_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("daac3fe9fb85e3c5f80d6ba54f35e4199afff3c3b1a46847204a0b5531703b25",runtime.queryForObject("SELECT s3o_serp_advanced_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3o_serp_advanced_preview_digest(jsonb_populate_record(NULL::s3o_serp_advanced_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-02T00:00:00.000000Z','expires_at','2026-01-02T00:15:00.000000Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("14fa02175f3ccaaa8a9ea7b0543e00d32363ba7217ffc6cb98b0bd5555bff9d6",previewHash);
        String confirmation=runtime.queryForObject("""
            SELECT s3o_serp_advanced_request_digest(jsonb_populate_record(NULL::s3o_serp_advanced_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("f63099e8ae15d7b97545a15071abef438014f2f31beacf930765a5014c54411b",confirmation);
    }
    @Test void v045SerpAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s3o_serp_advanced_token(text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_token(text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3o_serp_advanced_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3o_serp_advanced_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3o_serp_advanced_preview FROM adops_runtime");}
        owner.execute("GRANT SELECT(receipt) ON s3o_serp_advanced_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3o_serp_advanced_preview FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_import_proof(s3o_serp_advanced_preview,s3o_serp_advanced_import) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3o_serp_advanced_import_proof(s3o_serp_advanced_preview,s3o_serp_advanced_import) TO adops_runtime");}
        guard.verify();
    }
    static UUID seedV044Fixture(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("fresh","stale","old-engine","forged-label","forged-numeric").contains(variant))throw new IllegalArgumentException("fixture variant");
        Path file=Path.of("..","scripts","fixtures","v044_canonry_receipt.sql");if(!Files.isRegularFile(file))file=Path.of("scripts","fixtures","v044_canonry_receipt.sql");
        UUID imported=UUID.randomUUID();String sql=Files.readString(file).replaceAll("(?m)^\\\\(?:set|if|else|endif|echo)[^\\n]*\\n","").replace("\\gset",";");
        for(var entry:Map.of("workspace",workspace.toString(),"project",project.toString(),"config",config.toString(),"owner",actor,"import_id",imported.toString(),"fixture_token","V044_LOCAL_SYNTHETIC_ONLY","fixture_variant",variant).entrySet())
            sql=sql.replace(":'"+entry.getKey()+"'","'"+entry.getValue().replace("'","''")+"'");
        execute(source,sql);return imported;
    }
    @Test void v044CanonryStrictSourceAndSharedPageWitnesses()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V044 Synthetic Fixture role proof')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID imported=seedV044Fixture(runtimeSource,ws1,project,config,principal,"fresh");
        UUID stale=seedV044Fixture(runtimeSource,ws1,project,config,principal,"stale");
        UUID oldEngine=seedV044Fixture(runtimeSource,ws1,project,config,principal,"old-engine");
        UUID forged=seedV044Fixture(runtimeSource,ws1,project,config,principal,"forged-label");
        UUID numeric=seedV044Fixture(runtimeSource,ws1,project,config,principal,"forged-numeric");
        String sourceSql="SELECT s6o_canonry_source_data(?,?,?,?,clock_timestamp(),90,true)::text";
        String proofJson=in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,imported));var proof=mapper.readTree(proofJson);assertEquals(12,proof.path("proof").size());assertEquals(19,proof.path("receipt").size());assertEquals(11,proof.path("source").size());
        assertEquals("FRESH",proof.path("source").path("freshness").asText());assertEquals(6,proof.path("receipt").path("sources").size());
        assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,imported)));
        var bad=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,forged)));
        assertEquals("XX000",((SQLException)bad.getMostSpecificCause()).getSQLState());
        // V013 accepted a self-consistent digest and coercible numeric identity; V13 must require raw strings.
        String oldNumeric=in(ws1,()->runtime.queryForObject("SELECT s6_source_data(?,?,?,'CANONRY',?,clock_timestamp(),90,true)::text",String.class,ws1,project,config,numeric));
        var oldNumericReceipt=mapper.readTree(oldNumeric).path("receipt");assertTrue(oldNumericReceipt.path("providerProjectId").isIntegralNumber());assertTrue(oldNumericReceipt.path("providerProjectName").isIntegralNumber());assertTrue(oldNumericReceipt.path("providerRunId").isIntegralNumber());
        var wrongType=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,numeric)));
        assertEquals("XX000",((SQLException)wrongType.getMostSpecificCause()).getSQLState());
        var all=List.of("M-76","F-12","N-43","M-12");
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",all,List.of(new StoredImportRepository.SourceSelection("CANONRY",imported)),90,List.of());
        assertEquals("stored-import-evaluator-v13",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(4,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s6_stored_evidence WHERE run_id=?",Integer.class,run.runId())));
        var rules=repo.rules(ws1,project,principal,run.runId());var page=repo.evidence(ws1,project,principal,run.runId()).stream().filter(e->e.kind().equals("PAGE")).findFirst().orElseThrow();
        for(String rid:List.of("M-76","F-12","N-43")){
            var row=rules.stream().filter(r->r.ruleId().equals(rid)).findFirst().orElseThrow();assertEquals("PARTIAL",row.verdict());assertEquals(2,row.matchedEvidenceCount());assertTrue(row.evidenceIds().contains(page.evidenceId()));
            com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);var group=encoded.path("canonryIssueWitnessGroups").get(0);assertEquals(11,group.size());assertEquals(page.evidenceId().toString(),group.path("pageEvidenceId").asText());
        }
        var m12=rules.stream().filter(r->r.ruleId().equals("M-12")).findFirst().orElseThrow();assertEquals("PARTIAL",m12.verdict());assertTrue(m12.evidenceIds().contains(page.evidenceId()));
        for(UUID absent:List.of(stale,oldEngine)){
            var noPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-76"),List.of(new StoredImportRepository.SourceSelection("CANONRY",absent)),90,List.of());
            var noRun=repo.launch(ws1,project,principal,noPlan.planId(),noPlan.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var no=repo.rules(ws1,project,principal,noRun.runId()).get(0);assertEquals("NO_DATA",no.verdict());assertEquals(List.of("CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED"),no.reasonCodes());
        }
        // Direct restricted DB write with wrong group field, exact receipt and valid refs must fail trigger.
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-76"),List.of(new StoredImportRepository.SourceSelection("CANONRY",imported)),90,List.of());UUID rawRun=UUID.randomUUID();
        assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'CANONRY',?,?,j->>'kind',(j->>'ordinal')::int FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6o_expected(p,'M-76')->'refs') j WHERE p.id=?
                """,ws1,project,rawRun,imported,proof.path("source").path("normalizedSha256").asText(),rawPlan.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,canonry_issue_witness_groups)
                SELECT ?,?,?,'M-76','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind=ids.j->>'kind' AND e.ordinal=(ids.j->>'ordinal')::int),
                (q->>'matched')::int,0,jsonb_set(s6o_resolve_groups(p,?,q),'{0,pageOrdinal}','999'::jsonb)
                FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6o_expected(p,'M-76') AS q) x WHERE p.id=?
                """,ws1,project,rawRun,rawRun,rawRun,rawPlan.planId());return true;
        }));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_canonry_result SET normalized_sha256=? WHERE import_id=?",HASH,imported)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V13 exact replay must not evaluate");}));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,imported)));
    }
    @Test void v044CanonryIssueWitnessAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6o_canonry_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6o_canonry_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6o_label_rule(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6o_label_rule(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(canonry_issue_witness_groups) ON s6_stored_rule_result TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(canonry_issue_witness_groups) ON s6_stored_rule_result FROM adops_runtime");}
        guard.verify();
    }
    @Test void v043BrowserAdjacencyAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6n_browser_rule(text,text) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6n_browser_rule(text,text) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6n_residual_rules(text,jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6n_residual_rules(text,jsonb) FROM PUBLIC");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6n_browser_rule(text,text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6n_browser_rule(text,text) TO adops_runtime");}
        guard.verify();
    }
    @Test void v042BrowserStoredWitnessAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6m_browser_comparison_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6m_browser_comparison_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6m_expected(s6_stored_plan,text) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6m_expected(s6_stored_plan,text) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(browser_witness_groups) ON s6_stored_rule_result TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(browser_witness_groups) ON s6_stored_rule_result FROM adops_runtime");}
        owner.execute("GRANT SELECT(browser_witness_groups) ON s6_stored_rule_result TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(browser_witness_groups) ON s6_stored_rule_result FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6m_run_proof(uuid,uuid,uuid) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6m_run_proof(uuid,uuid,uuid) TO adops_runtime");}
        guard.verify();
    }
    @Test void v041BrowserComparisonRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(receipt) ON s3n_browser_comparison_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3n_browser_comparison_preview FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT INSERT(run_sha256) ON s3n_browser_comparison_import TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE INSERT(run_sha256) ON s3n_browser_comparison_import FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3n_browser_comparison_normalized_digest(jsonb) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_normalized_digest(jsonb) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3n_browser_comparison_normalized_digest(jsonb) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_normalized_digest(jsonb) FROM PUBLIC");}
        owner.execute("GRANT UPDATE(receipt) ON s3n_browser_comparison_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3n_browser_comparison_preview FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_declaration_digest(jsonb) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3n_browser_comparison_declaration_digest(jsonb) TO adops_runtime");}
        guard.verify();
        assertEquals("bbf00a3db40bedfadaa6756cd8a060b30badc64c9ca3391e941375c532ffa36d",
            runtime.queryForObject("SELECT encode(sha256(s3f_digest_field('V041')||s3f_digest_field(NULL)||s3f_digest_field('')||s3f_digest_field('é')||s3f_digest_field('2026-01-01T00:00:00.000000Z')),'hex')",String.class));
    }
    @Test void v040ElmoWitnessRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6l_elmo_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6l_elmo_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6l_expected(s6_stored_plan,text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6l_expected(s6_stored_plan,text) TO adops_runtime");}
        owner.execute("GRANT UPDATE(elmo_leader_policy) ON s6_stored_plan TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(elmo_leader_policy) ON s6_stored_plan FROM adops_runtime");}
        guard.verify();
    }
    @Test void v038Ga4AiReferralRoleAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT SELECT(receipt) ON s3_ga4_ai_referral_preview TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE SELECT(receipt) ON s3_ga4_ai_referral_preview FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT INSERT(declaration_sha256) ON s3_ga4_ai_referral_import TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE INSERT(declaration_sha256) ON s3_ga4_ai_referral_import FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s3m_ai_referral_normalized_digest(jsonb) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s3m_ai_referral_normalized_digest(jsonb) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT UPDATE(receipt) ON s3_ga4_ai_referral_preview TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(receipt) ON s3_ga4_ai_referral_preview FROM adops_runtime");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s3m_ai_referral_declaration_digest(jsonb) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s3m_ai_referral_declaration_digest(jsonb) TO adops_runtime");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6k_ga4_ai_referral_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6k_ga4_ai_referral_source_data(uuid,uuid,uuid,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("REVOKE EXECUTE ON FUNCTION s6k_expected(s6_stored_plan,text) FROM adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("GRANT EXECUTE ON FUNCTION s6k_expected(s6_stored_plan,text) TO adops_runtime");}
        guard.verify();
    }
    @Test void exactVersionAndOpenSeoColumnGrantDriftFailsStartup(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        // Disposable DB only: simulate an unexpected version set with unchanged count/min/max.
        owner.update("UPDATE flyway_schema_history SET version='014' WHERE version='012'");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.update("UPDATE flyway_schema_history SET version='012' WHERE version='014'");}
        owner.execute("GRANT UPDATE(expected_domain) ON s3_openseo_import TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(expected_domain) ON s3_openseo_import FROM adops_runtime");}
        owner.execute("GRANT UPDATE(provider_brand_id) ON s3_elmo_import TO adops_runtime");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE UPDATE(provider_brand_id) ON s3_elmo_import FROM adops_runtime");}
        guard.verify();
    }

    private static final String MANIFEST_PREVIEW_SQL="INSERT INTO s3_elmo_audit_manifest_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String MANIFEST_CONFIRM_SQL="INSERT INTO s3_elmo_audit_manifest_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String MANIFEST_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','elmo-audit-manifest-owner-file-v1')";
    private static String manifestCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3v_elmo_audit_manifest_canonical("+MANIFEST_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode manifestRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=manifestCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String manifestPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(MANIFEST_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String manifestConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(MANIFEST_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    

    private static void manifestValidate(UUID project,UUID config,com.fasterxml.jackson.databind.JsonNode r){
        in(ws1,()->runtime.queryForObject("SELECT true FROM (SELECT s3v_elmo_audit_manifest_validate(?::jsonb,?,?,?,'2026-12-23-v1',?,s3v_elmo_audit_manifest_origin_hashes(?,?,?),clock_timestamp(),true,true,true,true)) q",Boolean.class,r.toString(),ws1,project,config,UUID.fromString(r.path("receiptId").asText()),ws1,project,config));
    }
    @Test void v061AuditManifestIndependentMatrixAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V061 pinned synthetic full audit manifest')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com:443/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v061-viewer-"+UUID.randomUUID()),secondOwner=principal(ISSUER,"v061-owner-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");provision(ws1,secondOwner,"OWNER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.elmo.ElmoAuditManifestReportParserTest.fixtureBytes();
        var binding=new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com");
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),manifestCanonical(r));
        assertEquals(30,r.size());assertEquals(3,r.path("sampledPageCount").asInt());assertEquals(3,r.path("pages").size());assertEquals(39,r.path("checks").size());
        assertEquals("robots-valid",r.at("/checks/0/checkId").asText());assertEquals("reach",r.at("/checks/10/group").asText());assertEquals("read",r.at("/checks/11/group").asText());assertEquals("understand",r.at("/checks/26/group").asText());assertEquals("schema-feeds",r.at("/checks/38/checkId").asText());
        assertFalse(r.path("reportedBudgetExhausted").asBoolean());assertTrue(r.path("reportedRequestUsed").asInt()<=r.path("reportedRequestLimit").asInt());
        String rootHash=runtime.queryForObject("SELECT encode(sha256(convert_to('https://example.com/','UTF8')),'hex')",String.class);
        assertEquals(rootHash,r.at("/pages/0/pageUrlSha256").asText());
        var scopeProof=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_origin_hashes(?,?,?)::text",String.class,ws1,project,config)));
        assertEquals(2,scopeProof.size());assertEquals(r.path("expectedOriginSha256"),scopeProof.path("expectedOriginSha256"));assertEquals(rootHash,scopeProof.path("rootPageUrlSha256").asText());assertFalse(scopeProof.toString().contains("example.com"));
        // Actual sealed upstream synthetic producer bytes normalized offline; no native capture or target request.
        assertThrows(DataAccessException.class,()->manifestPreview(project,config,viewer,r));
        String hash=manifestPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_preview_proof(p) FROM s3_elmo_audit_manifest_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0615",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->manifestConfirm(project,config,imported,viewer,r,hash,key));
        assertEquals("P0621",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,imported,secondOwner,r,hash,key))));
        String request=manifestConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        String importProof="SELECT s3v_elmo_audit_manifest_import_proof(p,i) FROM s3_elmo_audit_manifest_import i JOIN s3_elmo_audit_manifest_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?";
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0620",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0617",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Separate explicit constituent imports from the same sealed synthetic native report.
        // Independent source-family dedup must not imply automatic reuse or provenance authentication.
        var readiness=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(new ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,ru.adops.app.connector.elmo.ElmoAgentReadinessReportParserTest.fixtureBytes());
        com.fasterxml.jackson.databind.node.ObjectNode sibling=mapper.valueToTree(readiness);
        assertEquals(r.path("nativeFileSha256"),sibling.path("nativeFileSha256"));assertEquals(r.path("nativeFileBytes"),sibling.path("nativeFileBytes"));
        String siblingHash=readinessPreview(project,config,principal,sibling);UUID siblingId=UUID.randomUUID();
        assertNotNull(readinessConfirm(project,config,siblingId,principal,sibling,siblingHash,key));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_agent_readiness_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        // Independent source-only dedup by declared native SHA or same canonical file across actors.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString()).put("reportedRequestUsed",r.path("reportedRequestUsed").asInt()-1);manifestRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=manifestPreview(project,config,secondOwner,sameNative);
        assertEquals("P0618",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());manifestRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=manifestPreview(project,config,principal,sameFile);
        assertEquals("P0618",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Forge canonical masked files and all dependent digests: independent DB semantic checks must reject.
        String emptySha="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        for(String bad:List.of("SAMPLED_COUNT","SAMPLED_ZERO","SAMPLED_CAP","INVENTORY_GAP","ROOT_HASH","DUPLICATE_HASH","INVENTORY_ORDER","CHECK_ORDINAL","CHECK_ID","CHECK_GROUP","CHECK_STATUS","CHECK_STATUS_TYPE","CHECK_COUNT","CHECK_DUPLICATE","CHECK_ORDER","CHECK_FLOAT","BUDGET_TRUE","BUDGET_STRING","USED_LIMIT","USED_CAP","LIMIT_ZERO","LIMIT_CAP","NATIVE_PRECISION","NATIVE_YEAR","NATIVE_CALENDAR","NATIVE_EMPTY_SHA","RELEASE","WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var pages=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("pages");var checks=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("checks");var check=(com.fasterxml.jackson.databind.node.ObjectNode)checks.get(0);var first=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(0);var page2=(com.fasterxml.jackson.databind.node.ObjectNode)pages.get(1);
            switch(bad){
                case "SAMPLED_COUNT" -> forged.put("sampledPageCount",5);
                case "SAMPLED_ZERO" -> {forged.put("sampledPageCount",0);pages.removeAll();}
                case "SAMPLED_CAP" -> {forged.put("sampledPageCount",101);for(int i=4;i<=101;i++)pages.addObject().put("ordinal",i).put("pageUrlSha256",String.format("%064x",i));}
                case "INVENTORY_GAP" -> page2.put("ordinal",4);
                case "ROOT_HASH" -> first.put("pageUrlSha256","a".repeat(64));
                case "DUPLICATE_HASH" -> page2.put("pageUrlSha256",first.path("pageUrlSha256").asText());
                case "INVENTORY_ORDER" -> {var before=pages.get(0).deepCopy();pages.set(0,pages.get(1));pages.set(1,before);}
                case "CHECK_ORDINAL" -> check.put("ordinal",2);
                case "CHECK_ID" -> check.put("checkId","robots-ai-search");
                case "CHECK_GROUP" -> check.put("group","read");
                case "CHECK_STATUS" -> check.put("reportedStatus","PASS");
                case "CHECK_STATUS_TYPE" -> check.put("reportedStatus",true);
                case "CHECK_COUNT" -> checks.remove(38);
                case "CHECK_DUPLICATE" -> checks.set(1,check.deepCopy());
                case "CHECK_ORDER" -> {var before=checks.get(0).deepCopy();checks.set(0,checks.get(1));checks.set(1,before);}
                case "CHECK_FLOAT" -> check.put("ordinal",1.5);
                case "BUDGET_TRUE" -> forged.put("reportedBudgetExhausted",true);
                case "BUDGET_STRING" -> forged.put("reportedBudgetExhausted","false");
                case "USED_LIMIT" -> forged.put("reportedRequestUsed",76);
                case "USED_CAP" -> forged.put("reportedRequestUsed",1000001);
                case "LIMIT_ZERO" -> forged.put("reportedRequestLimit",0);
                case "LIMIT_CAP" -> forged.put("reportedRequestLimit",1000001);
                case "NATIVE_PRECISION" -> forged.put("auditedAt","2026-01-02T11:00:00.000001Z");
                case "NATIVE_YEAR" -> forged.put("auditedAt","1969-12-31T23:59:59.999000Z");
                case "NATIVE_CALENDAR" -> forged.put("auditedAt","2026-02-29T11:00:00.000000Z");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256",emptySha);
                case "RELEASE" -> forged.put("nativeRelease","v0.8.3");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            manifestRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,forged))),bad);
        }
        // V066 uses ordinal 31. Recompute the full set of digests for invalid typed values.
        // Extra fields cannot be canonicalized or digested: prove a valid complete receipt
        // first, then mutate only the check shape and require explicit rejection.
        for(String bad:List.of("ORDINAL","ID","GROUP","STATUS","EXTRA")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/checks/30");
            assertEquals(31,check.path("ordinal").asInt());
            switch(bad){
                case "ORDINAL" -> check.put("ordinal",30);
                case "ID" -> check.put("checkId","sitemap-lastmod");
                case "GROUP" -> check.put("group","read");
                case "STATUS" -> check.put("reportedStatus","WARN");
                case "EXTRA" -> {
                    manifestRehash(forged,true);
                    manifestValidate(project,config,forged);
                    check.put("rawField","synthetic denied shape");
                    var canonicalFailure=assertThrows(DataAccessException.class,()->manifestCanonical(forged));
                    assertEquals("P0001",state(canonicalFailure));
                    assertTrue(canonicalFailure.getMostSpecificCause().getMessage().contains("S3v canonical object"));
                    var digestFailure=assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,forged.toString()));
                    assertEquals("P0001",state(digestFailure));
                    assertTrue(digestFailure.getMostSpecificCause().getMessage().contains("S3v digest check"));
                    var shapeFailure=assertThrows(DataAccessException.class,()->manifestValidate(project,config,forged));
                    assertEquals("P0001",state(shapeFailure));
                    assertTrue(shapeFailure.getMostSpecificCause().getMessage().contains("S3v exact check row shape"));
                }
                default -> throw new AssertionError(bad);
            }
            if(!"EXTRA".equals(bad))manifestRehash(forged,true);
            assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,forged))),bad);
        }
        // V067 uses ordinal 28. Recompute the full set of digests for invalid typed values.
        // Extra fields cannot be canonicalized or digested: prove a valid complete receipt
        // first, then mutate only the check shape and require explicit rejection.
        for(String bad:List.of("ORDINAL","ID","GROUP","STATUS","EXTRA")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/checks/27");
            assertEquals(28,check.path("ordinal").asInt());
            switch(bad){
                case "ORDINAL" -> check.put("ordinal",27);
                case "ID" -> check.put("checkId","content-freshness");
                case "GROUP" -> check.put("group","read");
                case "STATUS" -> check.put("reportedStatus","WARN");
                case "EXTRA" -> {
                    manifestRehash(forged,true);
                    manifestValidate(project,config,forged);
                    check.put("rawField","synthetic denied shape");
                    var canonicalFailure=assertThrows(DataAccessException.class,()->manifestCanonical(forged));
                    assertEquals("P0001",state(canonicalFailure));
                    assertTrue(canonicalFailure.getMostSpecificCause().getMessage().contains("S3v canonical object"));
                    var digestFailure=assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,forged.toString()));
                    assertEquals("P0001",state(digestFailure));
                    assertTrue(digestFailure.getMostSpecificCause().getMessage().contains("S3v digest check"));
                    var shapeFailure=assertThrows(DataAccessException.class,()->manifestValidate(project,config,forged));
                    assertEquals("P0001",state(shapeFailure));
                    assertTrue(shapeFailure.getMostSpecificCause().getMessage().contains("S3v exact check row shape"));
                }
                default -> throw new AssertionError(bad);
            }
            if(!"EXTRA".equals(bad))manifestRehash(forged,true);
            assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,forged))),bad);
        }
        // V068 uses ordinal 6. Recompute the full set of digests for invalid typed values.
        // Extra fields cannot be canonicalized or digested: prove a valid complete receipt
        // first, then mutate only the check shape and require explicit rejection.
        for(String bad:List.of("ORDINAL","ID","GROUP","STATUS","EXTRA")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/checks/5");
            assertEquals(6,check.path("ordinal").asInt());
            switch(bad){
                case "ORDINAL" -> check.put("ordinal",5);
                case "ID" -> check.put("checkId","content-freshness");
                case "GROUP" -> check.put("group","understand");
                case "STATUS" -> check.put("reportedStatus","WARN");
                case "EXTRA" -> {
                    manifestRehash(forged,true);
                    manifestValidate(project,config,forged);
                    check.put("rawField","synthetic denied shape");
                    var canonicalFailure=assertThrows(DataAccessException.class,()->manifestCanonical(forged));
                    assertEquals("P0001",state(canonicalFailure));
                    assertTrue(canonicalFailure.getMostSpecificCause().getMessage().contains("S3v canonical object"));
                    var digestFailure=assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,forged.toString()));
                    assertEquals("P0001",state(digestFailure));
                    assertTrue(digestFailure.getMostSpecificCause().getMessage().contains("S3v digest check"));
                    var shapeFailure=assertThrows(DataAccessException.class,()->manifestValidate(project,config,forged));
                    assertEquals("P0001",state(shapeFailure));
                    assertTrue(shapeFailure.getMostSpecificCause().getMessage().contains("S3v exact check row shape"));
                }
                default -> throw new AssertionError(bad);
            }
            if(!"EXTRA".equals(bad))manifestRehash(forged,true);
            assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,forged))),bad);
        }
        // V069 uses ordinal 35. Recompute the full set of digests for invalid typed values.
        // Extra fields cannot be canonicalized or digested: prove a valid complete receipt
        // first, then mutate only the check shape and require explicit rejection.
        for(String bad:List.of("ORDINAL","ID","GROUP","STATUS","EXTRA")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)forged.at("/checks/34");
            assertEquals(35,check.path("ordinal").asInt());
            switch(bad){
                case "ORDINAL" -> check.put("ordinal",34);
                case "ID" -> check.put("checkId","content-freshness");
                case "GROUP" -> check.put("group","read");
                case "STATUS" -> check.put("reportedStatus","WARN");
                case "EXTRA" -> {
                    manifestRehash(forged,true);
                    manifestValidate(project,config,forged);
                    check.put("rawField","synthetic denied shape");
                    var canonicalFailure=assertThrows(DataAccessException.class,()->manifestCanonical(forged));
                    assertEquals("P0001",state(canonicalFailure));
                    assertTrue(canonicalFailure.getMostSpecificCause().getMessage().contains("S3v canonical object"));
                    var digestFailure=assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,forged.toString()));
                    assertEquals("P0001",state(digestFailure));
                    assertTrue(digestFailure.getMostSpecificCause().getMessage().contains("S3v digest check"));
                    var shapeFailure=assertThrows(DataAccessException.class,()->manifestValidate(project,config,forged));
                    assertEquals("P0001",state(shapeFailure));
                    assertTrue(shapeFailure.getMostSpecificCause().getMessage().contains("S3v exact check row shape"));
                }
                default -> throw new AssertionError(bad);
            }
            if(!"EXTRA".equals(bad))manifestRehash(forged,true);
            assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,forged))),bad);
        }
        // Historical proof independently rejects a substituted root even when all typed and envelope digests are rehashed.
        var forgedRoot=r.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)forgedRoot.at("/pages/0")).put("pageUrlSha256","a".repeat(64));manifestRehash(forgedRoot,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            WITH candidate AS (
              SELECT jsonb_populate_record(p,jsonb_build_object('receipt',?::jsonb,'file_sha256',?::text,'binding_sha256',?::text,'declaration_sha256',?::text)) AS q
              FROM s3_elmo_audit_manifest_preview p WHERE id=?
            ) SELECT s3v_elmo_audit_manifest_preview_proof(jsonb_populate_record(q,jsonb_build_object('preview_hash',s3v_elmo_audit_manifest_preview_digest(q)))) FROM candidate
            """,Boolean.class,forgedRoot.toString(),forgedRoot.path("fileSha256").asText(),forgedRoot.path("bindingSha256").asText(),forgedRoot.path("declarationSha256").asText(),preview)))));
        // Future report completion and future parser time independently fail against DB preview time.
        for(String field:List.of("auditedAt","parsedAt")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put(field,"2099-12-31T23:00:00.000000Z");
            manifestRehash(future,field.equals("auditedAt"));assertEquals("P0622",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));manifestRehash(origin,true);
        assertEquals("P0614",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,origin))));
        // Full masks from all eight sealed synthetic reports. First was already imported above.
        for(String family:List.of("agent-readiness","article-passages"))for(String variant:List.of("warn","fail","pass","not_checked")){
            if(family.equals("agent-readiness")&&variant.equals("warn"))continue;
            byte[] masked;try(var stream=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-"+family+"-"+variant+".audit-manifest.masked.json")){assertNotNull(stream);masked=stream.readAllBytes();}
            var variantReceipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(binding,UUID.randomUUID(),parsed,masked);
            com.fasterxml.jackson.databind.node.ObjectNode v=mapper.valueToTree(variantReceipt);assertEquals(39,v.path("checks").size());assertEquals(family.equals("agent-readiness")?3:4,v.path("sampledPageCount").asInt());assertEquals(new String(masked,java.nio.charset.StandardCharsets.US_ASCII),manifestCanonical(v));
            manifestPreview(project,config,principal,v);
        }
        // Validate structural-only min and dense boundaries directly with frozen scope, without consuming preview quota.
        var minimum=r.deepCopy();minimum.put("receiptId",UUID.randomUUID().toString()).put("nativeFileBytes",1).put("reportedRequestUsed",0).put("reportedRequestLimit",1).put("sampledPageCount",1).put("auditedAt","1970-01-01T00:00:00.000000Z");
        minimum.putArray("pages").addObject().put("ordinal",1).put("pageUrlSha256",rootHash);
        for(var c:minimum.path("checks"))((com.fasterxml.jackson.databind.node.ObjectNode)c).put("reportedStatus","fail");
        manifestRehash(minimum,true);assertEquals(3818,minimum.path("fileBytes").asInt());manifestValidate(project,config,minimum);
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("sampledPageCount",100).put("reportedRequestUsed",1000000).put("reportedRequestLimit",1000000);
        var inv=dense.putArray("pages");for(int oi=1;oi<=100;oi++)inv.addObject().put("ordinal",oi).put("pageUrlSha256",oi==1?rootHash:String.format("%064x",oi));
        manifestRehash(dense,true);manifestValidate(project,config,dense);
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());
        var audited=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        java.time.format.DateTimeFormatter millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        later.put("auditedAt",millis.format(audited));assertTrue(audited.isAfter(parsed));manifestRehash(later,true);manifestValidate(project,config,later);
        assertEquals(10,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_preview WHERE project_id=?",Integer.class,project)));
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());manifestRehash(capped,true);
        assertEquals("P0613",state(assertThrows(DataAccessException.class,()->manifestPreview(project,config,principal,capped))));
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3v_elmo_audit_manifest_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_elmo_audit_manifest_import i JOIN s3_elmo_audit_manifest_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_elmo_audit_manifest_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_elmo_audit_manifest_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-06\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals("P0620",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0611",state(assertThrows(DataAccessException.class,()->manifestConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }

    @Test void v061AuditManifestCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.elmo.ElmoAuditManifestReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(4053,fixed.fileBytes());assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.elmo.ElmoAuditManifestReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),manifestCanonical(r));
        assertEquals("f79e01609e33cfda18d6ea493a20de532fc90aa5770faef8b44ba14b238b48ef",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_binding_digest(?::jsonb)",String.class,j));
        assertEquals("ad243df9ddacda659f89e7229de56656fe1a65756ecd8ffb6d025f92d775ac5a",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("0cab9971be8120f17b6a7c4a0eea882d791b2f8551afd101f1b5599c00cc7e14",runtime.queryForObject("SELECT s3v_elmo_audit_manifest_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3v_elmo_audit_manifest_preview_digest(jsonb_populate_record(NULL::s3_elmo_audit_manifest_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("9f776573d097431fae706ec134ef66798c4caf79a5cc7f12ed281a5bc6dbfd6c",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3v_elmo_audit_manifest_request_digest(jsonb_populate_record(NULL::s3_elmo_audit_manifest_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("942b9916fc86c6e3bd11e25ea5183140cc71d6f37936b7ea4d81a24b36c33baa",confirm);
    }

    private static void seedV21BeforeV062(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID video=seedV060Video(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\"" +video+"\"}]";
            archivedV21Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-68\",\"S-01\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV21Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v21",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV21Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV21Run,archivedV21Plan,oldActor,archivedV21Hash,archivedV21Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'HAR_VIDEO_RESPONSE_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='HAR_VIDEO_RESPONSE_OWNER'),'HAR_VIDEO_RESPONSE_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6x_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV21Run,archivedV21Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-68','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='HAR_VIDEO_RESPONSE_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6x_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV21Run,archivedV21Run,archivedV21Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'S-01','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV21Run);
        });
    }
    @Test void preV062ArchivedV21ManifestRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV21Plan);assertEquals("stored-import-evaluator-v21",plan.evaluatorRevision());assertEquals(archivedV21Hash,plan.planHash());assertEquals(List.of("S-01"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV21Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV21Run);
        var row=rows.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-68")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV21Plan,archivedV21Hash,archivedV21Key,(a,b)->{throw new AssertionError("archived V21 replay must not upgrade to V22");}));
    }




    static UUID seedV062Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","reach","read","understand","minimum_qualifying").contains(variant))throw new IllegalArgumentException("V062 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        String stem="/elmo-v0.8.2/synthetic-agent-readiness-warn";
        byte[] raw;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".audit-manifest.masked.json")){assertNotNull(stream);raw=stream.readAllBytes();}
        if(!variant.equals("sealed")){
            byte[] nativeFixture;try(var stream=StagingDatabaseRolesPostgresTest.class.getResourceAsStream(stem+".json")){assertNotNull(stream);nativeFixture=stream.readAllBytes();}
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            assertEquals(f.path("nativeFileSha256").asText(),FixtureRegistry.sha(nativeFixture));assertEquals(f.path("nativeFileBytes").asInt(),nativeFixture.length);
            var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC);
            var fixed6=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
            String nativeText=new String(nativeFixture,java.nio.charset.StandardCharsets.UTF_8),old=millis.format(java.time.Instant.parse(f.path("auditedAt").asText())),replacement=millis.format(anchor);
            assertEquals(nativeText.indexOf(old),nativeText.lastIndexOf(old));assertTrue(nativeText.contains(old));
            String shiftedText=nativeText.replace(old,replacement);assertEquals(nativeText,shiftedText.replace(replacement,old));
            byte[] shifted=shiftedText.getBytes(java.nio.charset.StandardCharsets.UTF_8);assertEquals(nativeFixture.length,shifted.length);
            // Test-only retime; independently rederive native SHA and exact masked time.
            // Browser fixture reruns actual adapter. The additional matrix variants below are explicitly masked-only and do not claim native preimages.
            f.put("nativeFileSha256",FixtureRegistry.sha(shifted)).put("nativeFileBytes",shifted.length).put("auditedAt",fixed6.format(anchor));
            if(!variant.equals("fresh")){
                f.put("nativeFileSha256",runtimeHash(db,"V062 synthetic masked-only group "+variant+" "+UUID.randomUUID()));
                for(var row:f.path("checks")){
                    var check=(com.fasterxml.jackson.databind.node.ObjectNode)row;int ordinal=check.path("ordinal").asInt();
                    if(variant.equals("minimum_qualifying")){
                        check.put("reportedStatus",ordinal==1?"pass":ordinal==12?"warn":ordinal==27?"fail":ordinal%2==0?"info":"not_checked");
                    }else if(variant.equals(check.path("group").asText())){
                        check.put("reportedStatus",ordinal%2==0?"info":"not_checked");
                    }
                }
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    @Test void v062StatusInventoryAllGroupProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V062 test-only shifted masked report inventory')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV062Manifest(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(30,data.path("receipt").size());assertEquals(28,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("checks"));assertFalse(snapshot.path("receiptSummary").has("pages"));assertEquals(data.at("/receipt/auditedAt"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/auditedAt").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));

        String oneDay=ageSql.replace(",90,false",",1,false");
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-01"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v22",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(39,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_AUDIT_STATUS_MANIFEST"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(java.util.stream.IntStream.rangeClosed(1,39).boxed().toList(),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("elmoAuditManifestRow");}).toList();
        assertEquals(39,rows.size());assertTrue(rows.stream().allMatch(e->e.size()==4));assertEquals(java.util.stream.IntStream.rangeClosed(1,39).boxed().collect(java.util.stream.Collectors.toSet()),rows.stream().map(e->e.path("ordinal").asInt()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(39,data.path("receipt").path("checks").size());assertTrue(rows.stream().anyMatch(e->e.path("reportedStatus").asText().equals("info")));assertTrue(rows.stream().anyMatch(e->e.path("reportedStatus").asText().equals("not_checked")));
        for(String variant:List.of("reach","read","understand","minimum_qualifying","sealed")){
            UUID id=seedV062Manifest(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-01"),List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6y_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("minimum_qualifying")?39:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==39)assertEquals(39,prev);
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("sealed")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT"),rr.reasonCodes());}
        }



        UUID video=seedV060Video(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID manifest=seedV062Manifest(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var vsel=new StoredImportRepository.SourceSelection("HAR_VIDEO_RESPONSE_OWNER",video);
        var msel=new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",manifest);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("S-01","M-68"),List.of(vsel),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("S-01")).findFirst().orElseThrow().reasonCodes());
        var both=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("S-01","M-68"),List.of(msel,vsel),90,List.of());
        var bothRun=repo.launch(oldWs,oldProject,oldActor,both.planId(),both.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,bothRun.runId())));
        assertTrue(repo.rules(oldWs,oldProject,oldActor,bothRun.runId()).stream().allMatch(rr->rr.verdict().equals("PARTIAL")));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+manifest+"\"},{\"source\":\"HAR_VIDEO_RESPONSE_OWNER\",\"importId\":\""+video+"\"}";
        String gsc=",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-01\",\"M-68\"]",mixed+gsc,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-01\"]",mixed+"]",HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"M-68\"]",mixed+"]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"S-01\",\"M-68\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-01"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=3 THEN 40 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6y_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'S-01','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6y_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V22 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v062ManifestStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6y_elmo_audit_manifest_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6y_elmo_audit_manifest_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6y_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6y_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    private static final String JOURNEY_PREVIEW_SQL="INSERT INTO s3_canonry_agent_journey_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,created_by,receipt,expires_at,preview_hash,already_held_native_report,authorized_project_scope,no_personal_secrets_or_restricted_data,acknowledge_unverified_and_no_coverage) VALUES(?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?::jsonb,clock_timestamp(),?,true,true,true,true) RETURNING preview_hash";
    private static final String JOURNEY_CONFIRM_SQL="INSERT INTO s3_canonry_agent_journey_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by,confirm_import,idem_key,request_sha256) VALUES(?,?,?,?,?,'2026-12-23-v1',?,?,?,?,?,?,true,?,?) RETURNING request_sha256";
    private static final String JOURNEY_FILE_PROJECTION="(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','canonry-agent-journey-owner-file-v1')";
    private static String journeyCanonical(com.fasterxml.jackson.databind.JsonNode r){
        return runtime.queryForObject("SELECT s3w_canonry_agent_journey_canonical("+JOURNEY_FILE_PROJECTION+",'file') FROM (SELECT ?::jsonb AS r) x",String.class,r.toString());
    }
    private static com.fasterxml.jackson.databind.node.ObjectNode journeyRehash(com.fasterxml.jackson.databind.node.ObjectNode r,boolean file){
        if(file){
            String canonical=journeyCanonical(r);r.put("fileBytes",canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            r.put("fileSha256",runtime.queryForObject("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')",String.class,canonical));
        }
        r.put("bindingSha256",runtime.queryForObject("SELECT s3w_canonry_agent_journey_binding_digest(?::jsonb)",String.class,r.toString()));
        r.put("declarationSha256",runtime.queryForObject("SELECT s3w_canonry_agent_journey_declaration_digest(?::jsonb,true,true,true,true)",String.class,r.toString()));
        r.put("normalizedSha256",runtime.queryForObject("SELECT s3w_canonry_agent_journey_normalized_digest(?::jsonb)",String.class,r.toString()));return r;
    }
    private static String journeyPreview(UUID project,UUID config,String actor,com.fasterxml.jackson.databind.JsonNode r){
        return in(ws1,()->runtime.queryForObject(JOURNEY_PREVIEW_SQL,String.class,ws1,project,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),actor,r.toString(),HASH));
    }
    private static String journeyConfirm(UUID project,UUID config,UUID imported,String actor,com.fasterxml.jackson.databind.JsonNode r,String previewHash,String key){
        return in(ws1,()->runtime.queryForObject(JOURNEY_CONFIRM_SQL,String.class,ws1,project,imported,UUID.fromString(r.path("receiptId").asText()),config,r.path("fileSha256").asText(),r.path("nativeFileSha256").asText(),r.path("bindingSha256").asText(),r.path("declarationSha256").asText(),previewHash,actor,key,HASH));
    }
    

    private static void journeyValidate(UUID project,UUID config,com.fasterxml.jackson.databind.JsonNode r){
        in(ws1,()->runtime.queryForObject("SELECT true FROM (SELECT s3w_canonry_agent_journey_validate(?::jsonb,?,?,?,'2026-12-23-v1',?,s3w_canonry_agent_journey_origin_sha(?,?,?),clock_timestamp(),true,true,true,true)) q",Boolean.class,r.toString(),ws1,project,config,UUID.fromString(r.path("receiptId").asText()),ws1,project,config));
    }
    @Test void v063AgentJourneyIndependentSequenceAndImmutableScope()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V063 pinned synthetic agent journey')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com:443/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        String viewer=principal(ISSUER,"v063-viewer-"+UUID.randomUUID()),secondOwner=principal(ISSUER,"v063-owner-"+UUID.randomUUID());provision(ws1,viewer,"VIEWER","");provision(ws1,secondOwner,"OWNER","");
        var parsed=runtime.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        byte[] raw=ru.adops.app.connector.canonry.CanonryAgentJourneyReportParserTest.fixtureBytes();
        var binding=new ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com");
        var receipt=ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.parse(binding,UUID.randomUUID(),parsed,raw);
        com.fasterxml.jackson.databind.node.ObjectNode r=mapper.valueToTree(receipt);
        assertEquals(new String(raw,java.nio.charset.StandardCharsets.US_ASCII),journeyCanonical(r));
        assertEquals(35,r.size());assertEquals(4,r.path("reportedEventCount").asInt());assertEquals(2,r.path("reportedErrorCount").asInt());assertEquals(4,r.path("rows").size());
        assertEquals(List.of(200,404,200,500),r.path("rows").findValues("reportedStatus").stream().map(com.fasterxml.jackson.databind.JsonNode::asInt).toList());
        assertEquals(r.at("/rows/0/pathSha256"),r.at("/rows/2/pathSha256"));assertNotEquals(r.at("/rows/0/ordinal"),r.at("/rows/2/ordinal"));
        assertEquals(r.path("reportedStartedAt"),r.at("/rows/0/observedAt"));assertEquals(r.path("reportedEndedAt"),r.at("/rows/3/observedAt"));
        String originHash=in(ws1,()->runtime.queryForObject("SELECT s3w_canonry_agent_journey_origin_sha(?,?,?)",String.class,ws1,project,config));assertEquals(r.path("expectedOriginSha256").asText(),originHash);
        // Actual sealed upstream synthetic producer bytes normalized offline; no native capture or target request.
        assertThrows(DataAccessException.class,()->journeyPreview(project,config,viewer,r));
        String hash=journeyPreview(project,config,principal,r);UUID preview=receipt.receiptId();
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s3w_canonry_agent_journey_preview_proof(p) FROM s3_canonry_agent_journey_preview p WHERE id=?",Boolean.class,preview)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_agent_journey_preview WHERE id=?",Integer.class,preview)));
        UUID imported=UUID.randomUUID();String key=UUID.randomUUID().toString();
        assertEquals("P0635",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,imported,principal,r,HASH,key))));
        assertThrows(DataAccessException.class,()->journeyConfirm(project,config,imported,viewer,r,hash,key));
        assertEquals("P0641",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,imported,secondOwner,r,hash,key))));
        String request=journeyConfirm(project,config,imported,principal,r,hash,key);assertNotNull(request);
        String importProof="SELECT s3w_canonry_agent_journey_import_proof(p,i) FROM s3_canonry_agent_journey_import i JOIN s3_canonry_agent_journey_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?";
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals(0,in(ws2,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_agent_journey_import WHERE id=?",Integer.class,imported)));
        assertEquals("P0640",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0637",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),principal,r,hash,UUID.randomUUID().toString()))));
        // Separate explicit source families may hold the same declared native SHA. This test-only typed collision
        // does not claim matching raw native bytes, authenticity or automatic source reuse.
        var traffic=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.parse(new ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Binding(ws1,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest.fixtureBytes());
        com.fasterxml.jackson.databind.node.ObjectNode sibling=mapper.valueToTree(traffic);
        sibling.put("nativeFileSha256",r.path("nativeFileSha256").asText()).put("nativeFileBytes",r.path("nativeFileBytes").asInt());trafficRehash(sibling,true);
        String siblingHash=trafficPreview(project,config,principal,sibling);UUID siblingId=UUID.randomUUID();assertNotNull(trafficConfirm(project,config,siblingId,principal,sibling,siblingHash,key));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_traffic_events_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_agent_journey_import WHERE project_id=? AND native_file_sha256=?",Integer.class,project,r.path("nativeFileSha256").asText())));
        // Independent source-only dedup by declared native SHA or same canonical file across actors.
        var sameNative=r.deepCopy();sameNative.put("receiptId",UUID.randomUUID().toString());((com.fasterxml.jackson.databind.node.ObjectNode)sameNative.at("/rows/0")).put("reportedStatus",201);journeyRehash(sameNative,true);assertNotEquals(r.path("fileSha256"),sameNative.path("fileSha256"));
        String sameNativeHash=journeyPreview(project,config,secondOwner,sameNative);
        assertEquals("P0638",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
        var sameFile=r.deepCopy();sameFile.put("receiptId",UUID.randomUUID().toString());journeyRehash(sameFile,true);assertEquals(r.path("fileSha256"),sameFile.path("fileSha256"));
        String sameFileHash=journeyPreview(project,config,principal,sameFile);
        assertEquals("P0638",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),principal,sameFile,sameFileHash,UUID.randomUUID().toString()))));
        // Forge canonical masked files and all dependent digests: independent DB semantic checks must reject.
        String emptySha="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        for(String bad:List.of("EVENT_COUNT","EVENT_ZERO","ERROR_COUNT","ORDINAL","DUPLICATE_ORDINAL","ROW_ORDER","ROW_FLOAT","STATUS","STATUS_TYPE","METHOD","PATH_EMPTY_SHA","SOURCE_EMPTY_SHA","AGENT","CORRELATION","CORRELATION_BASIS","SOURCE_TYPE","WINDOW_REVERSED","WINDOW_CAP","ROW_BEFORE","ROW_AFTER","ROW_TIE","GAP_EXACT","START_MISMATCH","END_MISMATCH","REASON_ORDER","REASON_DUPLICATE","REASON_UNKNOWN","REASON_TYPE","NO_IP","TWO_IP","UNUSUAL_DOCUMENTED","TRUST_FAKE","TRUST_FORGED","VERIFICATION_FORGED","MANIFEST_EMPTY_SHA","MANIFEST_TYPE","NATIVE_PRECISION","NATIVE_YEAR","NATIVE_CALENDAR","NATIVE_EMPTY_SHA","RELEASE","WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT")){
            var forged=r.deepCopy();forged.put("receiptId",UUID.randomUUID().toString());
            var rows=(com.fasterxml.jackson.databind.node.ArrayNode)forged.path("rows");var row=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(0);var second=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(1);
            switch(bad){
                case "EVENT_COUNT" -> forged.put("reportedEventCount",5);
                case "EVENT_ZERO" -> {forged.put("reportedEventCount",0).put("reportedErrorCount",0);rows.removeAll();}
                case "ERROR_COUNT" -> forged.put("reportedErrorCount",1);
                case "ORDINAL" -> row.put("ordinal",3);
                case "DUPLICATE_ORDINAL" -> second.put("ordinal",1);
                case "ROW_ORDER" -> {var before=rows.get(0).deepCopy();rows.set(0,rows.get(1));rows.set(1,before);}
                case "ROW_FLOAT" -> row.put("ordinal",1.5);
                case "STATUS" -> row.put("reportedStatus",600);
                case "STATUS_TYPE" -> row.put("reportedStatus","200");
                case "METHOD" -> row.put("reportedMethod","POST");
                case "PATH_EMPTY_SHA" -> row.put("pathSha256",emptySha);
                case "SOURCE_EMPTY_SHA" -> forged.put("declaredSourceSha256",emptySha);
                case "AGENT" -> forged.put("reportedAgentId","other");
                case "CORRELATION" -> forged.put("reportedCorrelation","unlinked");
                case "CORRELATION_BASIS" -> forged.put("reportedCorrelationBasis","unlinked");
                case "SOURCE_TYPE" -> forged.put("reportedSourceType","wordpress");
                case "WINDOW_REVERSED" -> forged.put("windowEnd","2026-01-02T09:00:00.000000Z");
                case "WINDOW_CAP" -> forged.put("windowEnd","2026-01-10T10:00:00.000000Z");
                case "ROW_BEFORE" -> row.put("observedAt","2026-01-02T09:59:59.999000Z");
                case "ROW_AFTER" -> row.put("observedAt","2026-01-02T11:00:00.001000Z");
                case "ROW_TIE" -> second.put("observedAt",row.path("observedAt").asText());
                case "GAP_EXACT" -> {second.put("observedAt","2026-01-02T10:30:00.000000Z");((com.fasterxml.jackson.databind.node.ObjectNode)rows.get(2)).put("observedAt","2026-01-02T10:31:00.000000Z");((com.fasterxml.jackson.databind.node.ObjectNode)rows.get(3)).put("observedAt","2026-01-02T10:32:00.000000Z");forged.put("reportedEndedAt","2026-01-02T10:32:00.000000Z");}
                case "START_MISMATCH" -> forged.put("reportedStartedAt","2026-01-02T10:00:00.001000Z");
                case "END_MISMATCH" -> forged.put("reportedEndedAt","2026-01-02T10:04:00.001000Z");
                case "REASON_ORDER" -> row.putArray("reportedTrustReasons").add("documented-user-agent").add("ip-in-published-list");
                case "REASON_DUPLICATE" -> row.putArray("reportedTrustReasons").add("ip-in-published-list").add("ip-in-published-list");
                case "REASON_UNKNOWN" -> row.putArray("reportedTrustReasons").add("unknown");
                case "REASON_TYPE" -> row.putArray("reportedTrustReasons").add(true);
                case "NO_IP" -> row.putArray("reportedTrustReasons").add("documented-user-agent");
                case "TWO_IP" -> row.putArray("reportedTrustReasons").add("ip-in-published-list").add("no-ip").add("documented-user-agent");
                case "UNUSUAL_DOCUMENTED" -> row.putArray("reportedTrustReasons").add("unusual-user-agent").add("ip-in-published-list").add("documented-user-agent");
                case "TRUST_FAKE" -> {row.put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","unknown");row.putArray("reportedTrustReasons").add("scanner-path").add("no-ip");}
                case "TRUST_FORGED" -> row.put("reportedTrust","likely_real");
                case "VERIFICATION_FORGED" -> row.put("reportedVerificationStatus","claimed_unverified");
                case "MANIFEST_EMPTY_SHA" -> row.put("verificationManifestSha256",emptySha);
                case "MANIFEST_TYPE" -> row.put("verificationManifestSha256",true);
                case "NATIVE_PRECISION" -> row.put("observedAt","2026-01-02T10:00:00.000001Z");
                case "NATIVE_YEAR" -> forged.put("windowStart","1969-12-31T23:59:59.999000Z");
                case "NATIVE_CALENDAR" -> forged.put("windowStart","2026-02-29T11:00:00.000000Z");
                case "NATIVE_EMPTY_SHA" -> forged.put("nativeFileSha256",emptySha);
                case "RELEASE" -> forged.put("nativeRelease","v7.200.1");
                case "WRONG_FILE_SHA" -> forged.put("fileSha256","a".repeat(64));
                case "WRONG_FILE_BYTES" -> forged.put("fileBytes",r.path("fileBytes").asInt()+1);
                case "EXTRA_ROOT" -> forged.put("rawField","synthetic denied shape");
                default -> throw new AssertionError(bad);
            }
            journeyRehash(forged,!Set.of("WRONG_FILE_SHA","WRONG_FILE_BYTES","EXTRA_ROOT").contains(bad));
            assertEquals("P0642",state(assertThrows(DataAccessException.class,()->journeyPreview(project,config,principal,forged))),bad);
        }
        // Historical proof independently rejects a substituted frozen origin even when all typed and envelope digests are rehashed.
        var forgedOrigin=r.deepCopy();forgedOrigin.put("expectedOriginSha256","a".repeat(64));journeyRehash(forgedOrigin,true);
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            WITH candidate AS (
              SELECT jsonb_populate_record(p,jsonb_build_object('receipt',?::jsonb,'file_sha256',?::text,'binding_sha256',?::text,'declaration_sha256',?::text)) AS q
              FROM s3_canonry_agent_journey_preview p WHERE id=?
            ) SELECT s3w_canonry_agent_journey_preview_proof(jsonb_populate_record(q,jsonb_build_object('preview_hash',s3w_canonry_agent_journey_preview_digest(q)))) FROM candidate
            """,Boolean.class,forgedOrigin.toString(),forgedOrigin.path("fileSha256").asText(),forgedOrigin.path("bindingSha256").asText(),forgedOrigin.path("declarationSha256").asText(),preview)))));
        // Future report completion and future parser time independently fail against DB preview time.
        for(String field:List.of("windowEnd","parsedAt")){
            var future=r.deepCopy();future.put("receiptId",UUID.randomUUID().toString()).put(field,"2099-12-31T23:00:00.000000Z");
            journeyRehash(future,field.equals("windowEnd"));assertEquals("P0642",state(assertThrows(DataAccessException.class,()->journeyPreview(project,config,principal,future))),field);
        }
        var origin=r.deepCopy();origin.put("receiptId",UUID.randomUUID().toString()).put("expectedOriginSha256","a".repeat(64));journeyRehash(origin,true);
        assertEquals("P0634",state(assertThrows(DataAccessException.class,()->journeyPreview(project,config,principal,origin))));
        // Exact sealed native ordinary/mixed masks: zero errors and null manifest are valid source-only.
        for(String variant:List.of("ordinary","mixed")){
            byte[] masked;try(var stream=getClass().getResourceAsStream("/canonry-v7.200.0/synthetic-agent-journey-"+variant+".masked.json")){assertNotNull(stream);masked=stream.readAllBytes();}
            var variantReceipt=ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.parse(binding,UUID.randomUUID(),parsed,masked);
            com.fasterxml.jackson.databind.node.ObjectNode v=mapper.valueToTree(variantReceipt);assertEquals(variant.equals("ordinary")?3:4,v.path("rows").size());assertEquals(variant.equals("ordinary")?0:2,v.path("reportedErrorCount").asInt());assertEquals(new String(masked,java.nio.charset.StandardCharsets.US_ASCII),journeyCanonical(v));
            if(variant.equals("mixed"))assertTrue(v.at("/rows/1/verificationManifestSha256").isNull());journeyPreview(project,config,principal,v);
        }
        // Structural-only minimal and dense boundary fixtures, no matching native preimage claim.
        var minimum=r.deepCopy();minimum.put("receiptId",UUID.randomUUID().toString()).put("nativeFileBytes",1).put("reportedEventCount",1).put("reportedErrorCount",0).put("windowStart","1970-01-01T00:00:00.000000Z").put("windowEnd","1970-01-01T00:00:00.001000Z").put("reportedStartedAt","1970-01-01T00:00:00.000000Z").put("reportedEndedAt","1970-01-01T00:00:00.000000Z");
        var minRow=(com.fasterxml.jackson.databind.node.ObjectNode)r.at("/rows/0").deepCopy();minRow.put("observedAt","1970-01-01T00:00:00.000000Z").put("reportedStatus",100).put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","unknown").putNull("verificationManifestSha256");minRow.putArray("reportedTrustReasons").add("no-ip");minimum.putArray("rows").add(minRow);
        journeyRehash(minimum,true);assertEquals(1120,minimum.path("fileBytes").asInt());journeyValidate(project,config,minimum);
        var dense=r.deepCopy();dense.put("receiptId",UUID.randomUUID().toString()).put("reportedEventCount",100).put("reportedErrorCount",0);
        var inv=dense.putArray("rows");var original=(com.fasterxml.jackson.databind.node.ObjectNode)r.at("/rows/0");
        var start=java.time.Instant.parse("2026-01-02T10:00:00Z");
        var fmt=new java.time.format.DateTimeFormatterBuilder().appendInstant(6).toFormatter();
        for(int oi=1;oi<=100;oi++){var entry=original.deepCopy();entry.put("ordinal",oi).put("observedAt",fmt.format(start.plusSeconds(oi-1)));inv.add(entry);}
        dense.put("reportedEndedAt",fmt.format(start.plusSeconds(99)));journeyRehash(dense,true);journeyValidate(project,config,dense);
        // Declared report end may occur after parsedAt as long as both independently precede actual preview creation.
        var later=r.deepCopy();later.put("receiptId",UUID.randomUUID().toString());
        var windowEnd=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);var windowStart=windowEnd.minusSeconds(3600);
        for(int oi=0;oi<4;oi++)((com.fasterxml.jackson.databind.node.ObjectNode)later.path("rows").get(oi)).put("observedAt",fmt.format(windowStart.plusSeconds(oi*60L)));
        later.put("windowStart",fmt.format(windowStart)).put("windowEnd",fmt.format(windowEnd)).put("reportedStartedAt",fmt.format(windowStart)).put("reportedEndedAt",fmt.format(windowStart.plusSeconds(180)));assertTrue(windowEnd.isAfter(parsed));journeyRehash(later,true);journeyValidate(project,config,later);
        // Saturate rolling preview quota without confirming a duplicate.
        for(int oi=0;oi<5;oi++){var extra=r.deepCopy();extra.put("receiptId",UUID.randomUUID().toString());journeyRehash(extra,true);journeyPreview(project,config,principal,extra);}
        assertEquals(10,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_canonry_agent_journey_preview WHERE project_id=?",Integer.class,project)));
        var capped=r.deepCopy();capped.put("receiptId",UUID.randomUUID().toString());journeyRehash(capped,true);
        assertEquals("P0633",state(assertThrows(DataAccessException.class,()->journeyPreview(project,config,principal,capped))));
        assertEquals("XX000",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("""
            SELECT s3w_canonry_agent_journey_import_proof(p,jsonb_populate_record(i,jsonb_build_object('created_at',p.expires_at)))
            FROM s3_canonry_agent_journey_import i JOIN s3_canonry_agent_journey_preview p ON (p.workspace_id,p.project_id,p.id)=(i.workspace_id,i.project_id,i.preview_id) WHERE i.id=?
            """,Boolean.class,imported)))));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("UPDATE s3_canonry_agent_journey_preview SET receipt='{}' WHERE id=?",preview)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("DELETE FROM s3_canonry_agent_journey_import WHERE id=?",imported)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-06\"]',?::jsonb,90,'[]',clock_timestamp(),?)",ws1,project,UUID.randomUUID(),config,principal,"[{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+imported+"\"}]",HASH)));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject(importProof,Boolean.class,imported)));
        assertEquals("P0640",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),principal,r,hash,key))));
        assertEquals("P0631",state(assertThrows(DataAccessException.class,()->journeyConfirm(project,config,UUID.randomUUID(),secondOwner,sameNative,sameNativeHash,UUID.randomUUID().toString()))));
    }

    @Test void v063AgentJourneyCanonicalIndependentDigestVectors()throws Exception{
        var fixed=ru.adops.app.connector.canonry.CanonryAgentJourneyReportParserTest.fixedReceipt();var mapper=new ObjectMapper().findAndRegisterModules();com.fasterxml.jackson.databind.JsonNode r=mapper.valueToTree(fixed);String j=r.toString();
        assertEquals(2463,fixed.fileBytes());assertEquals("2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f",fixed.fileSha256());assertEquals(new String(ru.adops.app.connector.canonry.CanonryAgentJourneyReportParserTest.fixtureBytes(),java.nio.charset.StandardCharsets.US_ASCII),journeyCanonical(r));
        assertEquals("90521996c13f907fe6948f0e1149ecfc0fc23b1c39f08d48ff74d973ea5f4689",runtime.queryForObject("SELECT s3w_canonry_agent_journey_binding_digest(?::jsonb)",String.class,j));
        assertEquals("203a063d894e930963bf01ce74ebcb39fbca790742dd4f4af0b68538dbff0e39",runtime.queryForObject("SELECT s3w_canonry_agent_journey_declaration_digest(?::jsonb,true,true,true,true)",String.class,j));
        assertEquals("4e8f3e35e2e65d956396b5b660b185433b2068a289bea5ae211c16c13f70efaa",runtime.queryForObject("SELECT s3w_canonry_agent_journey_normalized_digest(?::jsonb)",String.class,j));
        String previewHash=runtime.queryForObject("""
            SELECT s3w_canonry_agent_journey_preview_digest(jsonb_populate_record(NULL::s3_canonry_agent_journey_preview,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'config_version_id',?::text,'catalog_version','2026-12-23-v1','id',?::text,'created_by','owner-é',
              'created_at','2026-01-03T00:00:00.123456Z','expires_at','2026-01-03T00:15:00.123456Z','receipt',?::jsonb)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.configVersionId().toString(),fixed.receiptId().toString(),j);
        assertEquals("ddfab1d07c6b1a938379f6bff0e54b0f4bc5ddbefa6754f257ab26715f15b415",previewHash);
        String confirm=runtime.queryForObject("""
            SELECT s3w_canonry_agent_journey_request_digest(jsonb_populate_record(NULL::s3_canonry_agent_journey_import,
              jsonb_build_object('workspace_id',?::text,'project_id',?::text,'created_by','owner-é','idem_key','fixture-key-12345678','preview_id',?::text,'preview_hash',?::text,'confirm_import',true)))
            """,String.class,fixed.workspaceId().toString(),fixed.projectId().toString(),fixed.receiptId().toString(),previewHash);
        assertEquals("893b61ff5982c83d04ddb8042fbf4f370475f5d5f0040e7cd72d38ffea0ec318",confirm);
    }

    private static void seedV22BeforeV064(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID video=seedV062Manifest(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\"" +video+"\"}]";
            archivedV22Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"S-01\",\"S-02\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV22Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v22",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV22Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV22Run,archivedV22Plan,oldActor,archivedV22Hash,archivedV22Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AUDIT_MANIFEST_OWNER'),'ELMO_AUDIT_MANIFEST_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6y_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV22Run,archivedV22Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'S-01','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AUDIT_MANIFEST_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6y_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV22Run,archivedV22Run,archivedV22Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'S-02','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV22Run);
        });
    }
    @Test void preV064ArchivedV22JourneyRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV22Plan);assertEquals("stored-import-evaluator-v22",plan.evaluatorRevision());assertEquals(archivedV22Hash,plan.planHash());assertEquals(List.of("S-02"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV22Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV22Run);
        var row=rows.stream().filter(r->r.ruleId().equals("S-02")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow().verdict());
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV22Plan,archivedV22Hash,archivedV22Key,(a,b)->{throw new AssertionError("archived V22 replay must not upgrade to V23");}));
    }




    // Deliberately test-only synthetic derivative of a sealed V063 fixture. No collection or clock override.
    static UUID seedV064Journey(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("sealed","fresh","ordinary","mixed","short","missing_manifest","dense").contains(variant))throw new IllegalArgumentException("V064 synthetic journey variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        String nativeVariant=variant.equals("sealed")?"stale":variant.equals("ordinary")||variant.equals("mixed")?variant:"positive";
        var anchor=parsed.plusSeconds(1800).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        var millis=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC);
        var fixed6=java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'000Z'").withZone(java.time.ZoneOffset.UTC);
        var args=new java.util.ArrayList<>(List.of("python3",java.nio.file.Path.of("..","scripts","synthetic_canonry_agent_journey_fixture.py").toAbsolutePath().normalize().toString(),"--synthetic-test-only","--variant",nativeVariant));
        if(!nativeVariant.equals("stale")){args.add("--anchor");args.add(millis.format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if(variant.equals("sealed"))assertEquals("2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f",FixtureRegistry.sha(raw));
        if(Set.of("short","missing_manifest","dense").contains(variant)){
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            var rows=(com.fasterxml.jackson.databind.node.ArrayNode)f.path("rows");
            // These additional variants are explicitly masked-only synthetic commitments, not native preimages.
            {
                f.put("nativeFileSha256",runtimeHash(db,"V064 synthetic masked-only "+variant+" "+UUID.randomUUID()));
                if(variant.equals("short")){
                    var row=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(1).deepCopy();row.put("ordinal",1);rows.removeAll().add(row);
                    f.put("reportedStartedAt",row.path("observedAt").asText()).put("reportedEndedAt",row.path("observedAt").asText()).put("reportedEventCount",1).put("reportedErrorCount",1);
                }else if(variant.equals("missing_manifest")){
                    ((com.fasterxml.jackson.databind.node.ObjectNode)rows.get(0)).putNull("verificationManifestSha256");
                }else{
                    var template=(com.fasterxml.jackson.databind.node.ObjectNode)rows.get(0).deepCopy();rows.removeAll();
                    for(int ordinal=1;ordinal<=100;ordinal++){
                        var row=template.deepCopy();row.put("ordinal",ordinal).put("observedAt",fixed6.format(anchor.plusSeconds(ordinal-1))).put("reportedStatus",ordinal==2?400:ordinal==100?599:200);rows.add(row);
                    }
                    f.put("reportedStartedAt",fixed6.format(anchor)).put("reportedEndedAt",fixed6.format(anchor.plusSeconds(99))).put("reportedEventCount",100).put("reportedErrorCount",2);
                }
            }
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.parse(new ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(JOURNEY_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(JOURNEY_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }
    @Test void v064JourneyAllRowProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V064 test-only shifted masked retained sequence')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        assertTrue(runtime.queryForObject("SELECT bool_and(character_maximum_length=CASE column_name WHEN 'source' THEN 32 ELSE 24 END) FROM information_schema.columns WHERE table_schema='public' AND table_name='s6_stored_evidence' AND column_name IN ('source','kind')",Boolean.class));
        UUID fresh=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        String sourceSql="SELECT s6z_canonry_agent_journey_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals(3,data.size());assertEquals(15,snapshot.size());assertEquals(35,data.path("receipt").size());assertEquals(34,snapshot.path("receiptSummary").size());assertEquals(6,data.path("proof").size());assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_JOURNEY_WINDOW_START",snapshot.path("ageBasis").asText());assertFalse(snapshot.path("receiptSummary").has("rows"));assertEquals(data.at("/receipt/windowStart"),snapshot.path("observationAt"));
        assertTrue(java.time.Instant.parse(data.at("/receipt/windowStart").asText()).isAfter(java.time.Instant.parse(data.at("/receipt/parsedAt").asText())));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        String ageSql="SELECT s6z_canonry_agent_journey_source_data(?,?,?,'2026-12-23-v1',?,?,90,false)#>>'{source,freshness}'";
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(30*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));

        String oneDay=ageSql.replace(",90,false",",1,false");
        assertEquals("FRESH",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400),java.time.ZoneOffset.UTC))));
        assertEquals("STALE",in(ws1,()->runtime.queryForObject(oneDay,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(86400).plusNanos(1000),java.time.ZoneOffset.UTC))));
        var selected=List.of(new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",fresh));
        var plan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-02"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v23",plan.evaluatorRevision());String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        var result=repo.rules(ws1,project,principal,run.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(4,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_CANONRY_AGENT_JOURNEY_ERROR_SEQUENCE"),result.reasonCodes());
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(result);assertTrue(encoded.has("authorizesMetricPass"));assertFalse(encoded.path("authorizesMetricPass").asBoolean());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("browserWitnessGroups"));
        var actualOrdinals=in(ws1,()->runtime.queryForList("""
            SELECT e.ordinal FROM s6_stored_rule_result r CROSS JOIN LATERAL jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ord) JOIN s6_stored_evidence e ON e.run_id=r.run_id AND e.id=ids.id::uuid WHERE r.run_id=? ORDER BY ids.ord
            """,Integer.class,run.runId()));assertEquals(java.util.stream.IntStream.rangeClosed(1,4).boxed().toList(),actualOrdinals);
        var rows=repo.evidence(ws1,project,principal,run.runId()).stream().map(e->{com.fasterxml.jackson.databind.JsonNode n=mapper.valueToTree(e);return n.path("canonryAgentJourneyRow");}).toList();
        assertEquals(4,rows.size());assertTrue(rows.stream().allMatch(e->e.size()==9));assertEquals(java.util.stream.IntStream.rangeClosed(1,4).boxed().collect(java.util.stream.Collectors.toSet()),rows.stream().map(e->e.path("ordinal").asInt()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(4,data.path("receipt").path("rows").size());assertEquals(2,rows.stream().filter(e->e.path("reportedStatus").asInt()>=400).mapToInt(e->e.path("ordinal").asInt()).min().orElseThrow());
        for(String variant:List.of("ordinary","mixed","short","missing_manifest","dense","sealed")){
            UUID id=seedV064Journey(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-02"),List.of(new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",id)),90,List.of());
            var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6z_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,p.planId())));
            int matched=variant.equals("dense")?100:0;assertEquals(matched,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(matched,expected.path("refs").size());
            int prev=0;for(var ref:expected.path("refs")){int ord=ref.path("ordinal").asInt();assertTrue(ord>prev);prev=ord;}if(matched==100)assertEquals(100,prev);
            var evaluated=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,evaluated.runId())));
            var rr=repo.rules(ws1,project,principal,evaluated.runId()).getFirst();assertEquals(matched,rr.matchedEvidenceCount());assertEquals(0,rr.omittedEvidenceCount());assertEquals(matched,repo.evidence(ws1,project,principal,evaluated.runId()).size());
            if(matched==0){assertEquals("NO_DATA",rr.verdict());assertEquals(List.of(variant.equals("sealed")?"FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED":variant.equals("ordinary")?"NO_REPORTED_CANONRY_AGENT_JOURNEY_HTTP_ERROR":"RETAINED_CANONRY_AGENT_JOURNEY_SEQUENCE_INSUFFICIENT"),rr.reasonCodes());}
        }



        UUID video=seedV062Manifest(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        UUID manifest=seedV064Journey(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        var vsel=new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",video);
        var msel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",manifest);
        var absent=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("S-02","S-01"),List.of(vsel),90,List.of());
        var absentRun=repo.launch(oldWs,oldProject,oldActor,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED"),repo.rules(oldWs,oldProject,oldActor,absentRun.runId()).stream().filter(rr->rr.ruleId().equals("S-02")).findFirst().orElseThrow().reasonCodes());
        var both=repo.createPlan(oldWs,oldProject,oldActor,oldPageImport.configVersionId(),"2026-12-23-v1",List.of("S-02","S-01"),List.of(msel,vsel),90,List.of());
        var bothRun=repo.launch(oldWs,oldProject,oldActor,both.planId(),both.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,oldProject,bothRun.runId())));
        assertTrue(repo.rules(oldWs,oldProject,oldActor,bothRun.runId()).stream().allMatch(rr->rr.verdict().equals("PARTIAL")));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+manifest+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+video+"\"}";
        String gsc=",{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-02\",\"S-01\"]",mixed+gsc,HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-02\"]",mixed+"]",HASH)));
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-01\"]",mixed+"]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"S-02\",\"S-01\"]","[{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        UUID traffic=seedV053Traffic(runtimeSource,oldWs,oldProject,oldPageImport.configVersionId(),oldActor,"fresh");
        String crossSource="[{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+manifest+"\"},{\"source\":\"CANONRY_TRAFFIC_EVENTS_OWNER\",\"importId\":\""+traffic+"\"}]";
        assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.update(rawInsert,oldWs,oldProject,UUID.randomUUID(),oldPageImport.configVersionId(),oldActor,"[\"S-02\"]",crossSource,HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("S-02"),selected,90,List.of());
        for(String forged:List.of("ORDER","UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'CANONRY_AGENT_JOURNEY_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'CANONRY_AGENT_EVENT_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' AND (j->>'ordinal')::int=3 THEN 5 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6z_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'S-02','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT jsonb_agg(e.id ORDER BY CASE WHEN ?='ORDER' THEN -e.ordinal ELSE e.ordinal END) FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6z_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertEquals(Boolean.TRUE,in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("V23 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }
    @Test void v064JourneyStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        owner.execute("GRANT EXECUTE ON FUNCTION s6z_canonry_agent_journey_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6z_canonry_agent_journey_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6z_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6z_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }



    private static UUID archivedV23Plan=UUID.randomUUID(),archivedV23Run=UUID.randomUUID();
    private static String archivedV23Hash,archivedV23Key=UUID.randomUUID().toString();

    // Existing sealed test fixtures only; the helper reruns the pinned adapter on a deliberately
    // shifted synthetic native report. The pass/fail/info/not_checked cases below are masked-only.
    static UUID seedV065Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("positive","stale","zero-reach","zero-read","zero-understand","masked-pass","masked-fail","masked-info","masked-not_checked").contains(variant))throw new IllegalArgumentException("V065 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Path helper=scripts.resolve("../../scripts/synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(helper));
        var args=new ArrayList<>(List.of("python3",helper.toString(),"--synthetic-test-only","--variant",variant.startsWith("masked-")?"positive":variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",FixtureRegistry.sha(raw));
        if(variant.startsWith("masked-")){
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            f.put("nativeFileSha256",runtimeHash(db,"V065 synthetic masked-only "+variant+" "+UUID.randomUUID()));
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)f.path("checks").get(23);
            assertEquals(24,check.path("ordinal").asInt());assertEquals("sitemap-lastmod",check.path("checkId").asText());assertEquals("read",check.path("group").asText());assertEquals("warn",check.path("reportedStatus").asText());
            check.put("reportedStatus",variant.substring("masked-".length()));
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    private static void seedV23BeforeV065(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID journey=seedV064Journey(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"fresh");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
            archivedV23Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-70\",\"S-02\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV23Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v23",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV23Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV23Run,archivedV23Plan,oldActor,archivedV23Hash,archivedV23Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'CANONRY_AGENT_JOURNEY_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='CANONRY_AGENT_JOURNEY_OWNER'),'CANONRY_AGENT_EVENT_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6z_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV23Run,archivedV23Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'S-02','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='CANONRY_AGENT_EVENT_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6z_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV23Run,archivedV23Run,archivedV23Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-70','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV23Run);
        });
    }

    @Test void preV065ArchivedV23LastmodRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV23Plan);assertEquals("stored-import-evaluator-v23",plan.evaluatorRevision());assertEquals(archivedV23Hash,plan.planHash());assertEquals(List.of("M-70"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV23Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV23Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("S-02")).findFirst().orElseThrow().verdict());
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,archivedV13Project,archivedV23Run)));
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV23Plan,archivedV23Hash,archivedV23Key,(a,b)->{throw new AssertionError("archived V23 replay must not upgrade to V24");}));
    }

    @Test void v065LastmodRuleAndExactSharedUnionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V065 synthetic manifest retained warning')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV065Manifest(runtimeSource,ws1,project,config,principal,"positive");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertEquals(39,data.path("receipt").path("checks").size());
        var retained=data.at("/receipt/checks/23");assertEquals(24,retained.path("ordinal").asInt());assertEquals("sitemap-lastmod",retained.path("checkId").asText());assertEquals("read",retained.path("group").asText());assertEquals("warn",retained.path("reportedStatus").asText());
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        for(int days:List.of(30,1)){
            String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,"+(days==30?90:1)+",false)#>>'{source,freshness}'";
            assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L),java.time.ZoneOffset.UTC))));
            assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        }
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var one=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v24",one.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6aa_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,one.planId())));
        assertEquals(1,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").size());assertEquals(24,expected.at("/refs/0/ordinal").asInt());
        var single=repo.launch(ws1,project,principal,one.planId(),one.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,single.runId())));
        var result=repo.rules(ws1,project,principal,single.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_SITEMAP_LASTMOD_WARNING"),result.reasonCodes());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        var evidence=repo.evidence(ws1,project,principal,single.runId());assertEquals(1,evidence.size());assertEquals(24,evidence.getFirst().ordinal().intValue());assertEquals(List.of(evidence.getFirst().evidenceId()),result.evidenceIds());
        assertEquals(retained,mapper.valueToTree(evidence.getFirst()).path("elmoAuditManifestRow"));
        var both=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","S-01"),selected,90,List.of());
        String key=UUID.randomUUID().toString();var run=repo.launch(ws1,project,principal,both.planId(),both.planHash(),key,new StoredImportEvaluator()::evaluate);
        var rr=repo.rules(ws1,project,principal,run.runId());var warning=rr.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow();var s01=rr.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
        assertEquals(39,s01.matchedEvidenceCount());assertEquals(1,warning.matchedEvidenceCount());assertEquals(39,repo.evidence(ws1,project,principal,run.runId()).size());assertEquals(List.of(s01.evidenceIds().get(23)),warning.evidenceIds());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        for(String variant:List.of("zero-reach","zero-read","zero-understand","masked-pass","masked-fail","masked-info","masked-not_checked","stale")){
            UUID id=seedV065Manifest(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","S-01"),List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
            var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var outcomes=repo.rules(ws1,project,principal,x.runId());var m=outcomes.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow();var s=outcomes.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
            int mc=Set.of("zero-reach","zero-understand").contains(variant)?1:0;int sc=variant.startsWith("masked-")?39:0;
            assertEquals(mc,m.matchedEvidenceCount(),variant);assertEquals(sc,s.matchedEvidenceCount(),variant);assertEquals(Math.max(mc,sc),repo.evidence(ws1,project,principal,x.runId()).size(),variant);
            assertEquals(mc==1?"PARTIAL":"NO_DATA",m.verdict());assertEquals(sc==39?"PARTIAL":"NO_DATA",s.verdict());assertEquals(0,m.omittedEvidenceCount());
            assertEquals(List.of(mc==1?"RETAINED_ELMO_SITEMAP_LASTMOD_WARNING":variant.equals("stale")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"NO_RETAINED_ELMO_SITEMAP_LASTMOD_WARNING"),m.reasonCodes());
            assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
        }
        UUID journey=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        var jsel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",journey);
        var absent=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","S-02"),List.of(jsel),90,List.of());
        var absentRun=repo.launch(ws1,project,principal,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow().reasonCodes());
        var triple=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","S-02","S-01"),List.of(selected.getFirst(),jsel),90,List.of());
        var tripleRun=repo.launch(ws1,project,principal,triple.planId(),triple.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(43,repo.evidence(ws1,project,principal,tripleRun.runId()).size());assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,tripleRun.runId())));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-70\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-70\",\"S-01\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-70\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-70\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70"),selected,90,List.of());
        for(String forged:List.of("UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS","FAIL","DUPLICATE")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' THEN 23 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6aa_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-70','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' WHEN ?='FAIL' THEN 'FAIL' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT CASE WHEN ?='DUPLICATE' THEN jsonb_agg(e.id)||jsonb_agg(e.id) ELSE jsonb_agg(e.id) END FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6aa_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        var cross=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","S-01"),selected,90,List.of());
        UUID forgedRun=UUID.randomUUID();
        var crossForgery=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,cross.planId(),principal,cross.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,p.sources->0->>'normalizedSha256','ELMO_AUDIT_MANIFEST_ROW',23 FROM s6_stored_plan p WHERE p.id=?
                """,ws1,project,forgedRun,fresh,cross.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-70','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id) FROM s6_stored_evidence e WHERE e.run_id=?),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6aa_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,forgedRun,forgedRun,cross.planId());return true;
        }));
        assertTrue(crossForgery.getMostSpecificCause().getMessage().contains("S6aa exact retained reported sitemap lastmod warning"));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,both.planId(),both.planHash(),key,(a,d)->{throw new AssertionError("V24 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }

    @Test void v065LastmodStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertEquals(5,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='public' AND p.proname LIKE 's6aa_%'
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6aa_rule_proof(s6_stored_plan,s6_stored_rule_result) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6aa_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6aa_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6aa_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    private static UUID archivedV24Plan=UUID.randomUUID(),archivedV24Run=UUID.randomUUID();
    private static String archivedV24Hash,archivedV24Key=UUID.randomUUID().toString();

    static UUID seedV066Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("positive","stale","zero-reach","zero-read","zero-understand","retimed-native-notchecked","masked-pass","masked-fail","masked-info","masked-not_checked").contains(variant))throw new IllegalArgumentException("V066 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Path helper=scripts.resolve("../../scripts/synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(helper));
        var args=new ArrayList<>(List.of("python3",helper.toString(),"--synthetic-test-only","--variant",variant.startsWith("masked-")?"positive":variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",FixtureRegistry.sha(raw));
        if(variant.startsWith("masked-")){
            var f=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(raw);
            f.put("nativeFileSha256",runtimeHash(db,"V066 synthetic masked-only "+variant+" "+UUID.randomUUID()));
            var check=(com.fasterxml.jackson.databind.node.ObjectNode)f.path("checks").get(30);
            assertEquals(31,check.path("ordinal").asInt());assertEquals("content-freshness",check.path("checkId").asText());assertEquals("understand",check.path("group").asText());assertEquals("warn",check.path("reportedStatus").asText());
            check.put("reportedStatus",variant.substring("masked-".length()));
            raw=mapper.writeValueAsBytes(f);
        }
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    private static void seedV24BeforeV066(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID manifest=seedV065Manifest(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"positive");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+manifest+"\"}]";
            archivedV24Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"N-10\",\"M-70\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV24Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v24",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV24Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV24Run,archivedV24Plan,oldActor,archivedV24Hash,archivedV24Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AUDIT_MANIFEST_OWNER'),'ELMO_AUDIT_MANIFEST_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6aa_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV24Run,archivedV24Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-70','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AUDIT_MANIFEST_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6aa_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV24Run,archivedV24Run,archivedV24Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'N-10','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV24Run);
        });
    }

    @Test void preV066ArchivedV24ContentFreshnessRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV24Plan);assertEquals("stored-import-evaluator-v24",plan.evaluatorRevision());assertEquals(archivedV24Hash,plan.planHash());assertEquals(List.of("N-10"),plan.unsupportedRuleIds());
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV24Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV24Run);
        var row=rows.stream().filter(r->r.ruleId().equals("N-10")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow().verdict());
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,archivedV13Project,archivedV24Run)));
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV24Plan,archivedV24Hash,archivedV24Key,(a,b)->{throw new AssertionError("archived V24 replay must not upgrade to V25");}));
    }

    @Test void v066ContentFreshnessRuleAndExactSharedUnionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V066 synthetic manifest retained warning')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV066Manifest(runtimeSource,ws1,project,config,principal,"positive");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertEquals(39,data.path("receipt").path("checks").size());
        var retained=data.at("/receipt/checks/30");assertEquals(31,retained.path("ordinal").asInt());assertEquals("content-freshness",retained.path("checkId").asText());assertEquals("understand",retained.path("group").asText());assertEquals("warn",retained.path("reportedStatus").asText());
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        for(int days:List.of(30,1)){
            String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,"+(days==30?90:1)+",false)#>>'{source,freshness}'";
            assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L),java.time.ZoneOffset.UTC))));
            assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        }
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var one=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v25",one.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6ab_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,one.planId())));
        for(String patch:List.of("{\"sources\":[]}","{\"rule_ids\":[\"M-70\"]}","{\"evaluator_revision\":\"stored-import-evaluator-v24\"}")){
            var wrong=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6ab_expected(jsonb_populate_record(p,?::jsonb))::text FROM s6_stored_plan p WHERE id=?",String.class,patch,one.planId())));
            assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ab authoritative plan binding"));
        }

        assertEquals(1,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").size());assertEquals(31,expected.at("/refs/0/ordinal").asInt());
        var single=repo.launch(ws1,project,principal,one.planId(),one.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,single.runId())));
        var result=repo.rules(ws1,project,principal,single.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_CONTENT_FRESHNESS_WARNING"),result.reasonCodes());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        var evidence=repo.evidence(ws1,project,principal,single.runId());assertEquals(1,evidence.size());assertEquals(31,evidence.getFirst().ordinal().intValue());assertEquals(List.of(evidence.getFirst().evidenceId()),result.evidenceIds());
        assertEquals(retained,mapper.valueToTree(evidence.getFirst()).path("elmoAuditManifestRow"));
        var both=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","N-10"),selected,90,List.of());
        var bothRun=repo.launch(ws1,project,principal,both.planId(),both.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(Set.of(24,31),repo.evidence(ws1,project,principal,bothRun.runId()).stream().map(e->e.ordinal().intValue()).collect(java.util.stream.Collectors.toSet()));
        for(var r:repo.rules(ws1,project,principal,bothRun.runId())){
            assertEquals("PARTIAL",r.verdict());assertEquals(1,r.matchedEvidenceCount());assertEquals(0,r.omittedEvidenceCount());
            var ref=repo.evidence(ws1,project,principal,bothRun.runId()).stream().filter(e->e.ordinal().intValue()==(r.ruleId().equals("M-70")?24:31)).findFirst().orElseThrow();
            assertEquals(List.of(ref.evidenceId()),r.evidenceIds());
        }
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,bothRun.runId())));
        var all=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","N-10","S-01"),selected,90,List.of());
        String key=UUID.randomUUID().toString();var run=repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,new StoredImportEvaluator()::evaluate);
        var rr=repo.rules(ws1,project,principal,run.runId());
        var m70=rr.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow();
        var n10=rr.stream().filter(r->r.ruleId().equals("N-10")).findFirst().orElseThrow();
        var s01=rr.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
        assertEquals(39,s01.matchedEvidenceCount());assertEquals(39,repo.evidence(ws1,project,principal,run.runId()).size());assertEquals(1,m70.matchedEvidenceCount());assertEquals(1,n10.matchedEvidenceCount());assertEquals(List.of(s01.evidenceIds().get(23)),m70.evidenceIds());assertEquals(List.of(s01.evidenceIds().get(30)),n10.evidenceIds());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        for(String variant:List.of("zero-reach","zero-read","zero-understand","retimed-native-notchecked","masked-pass","masked-fail","masked-info","masked-not_checked","stale")){
            UUID id=seedV066Manifest(runtimeSource,ws1,project,config,principal,variant);
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-70","N-10","S-01"),List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
            var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var outcomes=repo.rules(ws1,project,principal,x.runId());
            var m=outcomes.stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow();var n=outcomes.stream().filter(r->r.ruleId().equals("N-10")).findFirst().orElseThrow();var g=outcomes.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
            int mc=Set.of("zero-read","stale").contains(variant)?0:1;int nc=Set.of("zero-reach","zero-read").contains(variant)?1:0;int sc=variant.startsWith("masked-")?39:0;
            assertEquals(mc,m.matchedEvidenceCount(),variant);assertEquals(nc,n.matchedEvidenceCount(),variant);assertEquals(sc,g.matchedEvidenceCount(),variant);
            var union=repo.evidence(ws1,project,principal,x.runId());
            assertEquals(sc==39?39:mc+nc,union.size(),variant);
            assertEquals(mc==1?"PARTIAL":"NO_DATA",m.verdict());assertEquals(nc==1?"PARTIAL":"NO_DATA",n.verdict());assertEquals(sc==39?"PARTIAL":"NO_DATA",g.verdict());assertEquals(0,n.omittedEvidenceCount());
            assertEquals(List.of(nc==1?"RETAINED_ELMO_CONTENT_FRESHNESS_WARNING":variant.equals("stale")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"NO_RETAINED_ELMO_CONTENT_FRESHNESS_WARNING"),n.reasonCodes(),variant);
            if(mc==1)assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==24).findFirst().orElseThrow().evidenceId()),m.evidenceIds());
            if(nc==1)assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==31).findFirst().orElseThrow().evidenceId()),n.evidenceIds());
            assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
        }
        UUID journey=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        var jsel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",journey);
        var absent=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10","M-70","S-02"),List.of(jsel),90,List.of());
        var absentRun=repo.launch(ws1,project,principal,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        for(String rid:List.of("N-10","M-70"))assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals(rid)).findFirst().orElseThrow().reasonCodes());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,absentRun.runId())));
        var deep=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10","M-70","S-02","S-01"),List.of(selected.getFirst(),jsel),90,List.of());
        var deepRun=repo.launch(ws1,project,principal,deep.planId(),deep.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(43,repo.evidence(ws1,project,principal,deepRun.runId()).size());assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deepRun.runId())));
        UUID passages=seedV058Passages(runtimeSource,ws1,project,config,principal,"fresh");
        var psel=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        var deeper=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10","M-70","S-02","S-01","F-06"),List.of(selected.getFirst(),jsel,psel),90,List.of());
        var deeperRun=repo.launch(ws1,project,principal,deeper.planId(),deeper.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals("PARTIAL",repo.rules(ws1,project,principal,deeperRun.runId()).stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow().verdict());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deeperRun.runId())));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-10\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-10\",\"S-01\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-10\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-10\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10"),selected,90,List.of());
        for(String forged:List.of("UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS","FAIL","DUPLICATE")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' THEN 30 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ab_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'N-10','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' WHEN ?='FAIL' THEN 'FAIL' ELSE q->>'verdict' END,false,q->'reasonCodes',q->'missingSources',
                     (SELECT CASE WHEN ?='DUPLICATE' THEN jsonb_agg(e.id)||jsonb_agg(e.id) ELSE jsonb_agg(e.id) END FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ab_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        var cross=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-10","S-01"),selected,90,List.of());
        for(int ordinal:List.of(24,30)){
        UUID forgedRun=UUID.randomUUID();
        var crossForgery=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,cross.planId(),principal,cross.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,p.sources->0->>'normalizedSha256','ELMO_AUDIT_MANIFEST_ROW',? FROM s6_stored_plan p WHERE p.id=?
                """,ws1,project,forgedRun,fresh,ordinal,cross.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'N-10','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id) FROM s6_stored_evidence e WHERE e.run_id=?),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ab_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,forgedRun,forgedRun,cross.planId());return true;
        }));
        assertTrue(crossForgery.getMostSpecificCause().getMessage().contains("S6ab exact retained reported content freshness warning"));
        }
        // Existing valid evidence UUID from a different run cannot satisfy this run's N-10 proof.
        UUID foreignRun=UUID.randomUUID();var foreignEvidence=evidence.getFirst().evidenceId();
        var foreign=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,foreignRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'N-10','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 jsonb_build_array(?::uuid),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ab_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,foreignRun,foreignEvidence,rawPlan.planId());return true;
        }));
        assertTrue(foreign.getMostSpecificCause().getMessage().contains("S6ab exact retained reported content freshness warning"));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,(a,d)->{throw new AssertionError("V25 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }


    // The production BEFORE INSERT trigger computes the revision, so exercise its ordinary
    // restricted role path above and test the actual migrated CHECK expressions independently
    // in a disposable owner TEMP relation; never disable a trigger or alter a persistent row.
    private void v066DdlCase(int revision,String rules,int graphs,boolean joint,boolean elmo,String rejected){
        var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        Runnable probe=()->ownerTx.executeWithoutResult(status->{
            owner.execute("CREATE TEMP TABLE v066_plan_check_probe(evaluator_revision text NOT NULL,rule_ids jsonb NOT NULL,graph_policies jsonb NOT NULL,joint_policies jsonb,elmo_leader_policy jsonb) ON COMMIT DROP");
            var definitions=owner.queryForList("""
                SELECT conname,pg_get_constraintdef(oid) AS definition FROM pg_constraint
                WHERE conrelid='public.s6_stored_plan'::regclass
                AND conname IN ('s6_stored_plan_graph_policies_check','s6_stored_plan_evaluator_revision_check','s6_stored_plan_joint_revision_check','s6l_elmo_policy_revision','s6aa_v24_required_rule','s6ab_v25_required_rule')
                """);
            assertEquals(6,definitions.size());
            for(var d:definitions)owner.execute("ALTER TABLE v066_plan_check_probe ADD CONSTRAINT "+d.get("conname")+" "+d.get("definition"));
            owner.update("INSERT INTO v066_plan_check_probe VALUES(?,?::jsonb,?::jsonb,?::jsonb,?::jsonb)","stored-import-evaluator-v"+revision,rules,"["+String.join(",",Collections.nCopies(graphs,"{}"))+"]",joint?"{}":null,elmo?"{}":null);
        });
        if(rejected==null)probe.run();else{
            var failure=assertThrows(DataAccessException.class,probe::run);
            assertEquals("23514",state(failure));assertTrue(failure.getMostSpecificCause().getMessage().contains(rejected));
        }
    }

    @Test void v066PersistedPlanChecksExactlyAdmitV25(){
        for(int rev=1;rev<=24;rev++){
            String rules=rev==24?"[\"M-70\",\"N-10\"]":"[\"N-10\"]";
            v066DdlCase(rev,rules,rev<5?0:rev==5?3:5,rev==7,rev==10,null);
        }
        v066DdlCase(25,"[\"N-10\"]",5,false,false,null);
        v066DdlCase(25,"[\"N-10\",\"N-05\",\"F-17\"]",5,true,true,null);
        v066DdlCase(25,"[\"N-10\",\"F-08\"]",0,true,false,null);
        v066DdlCase(25,"[\"M-70\"]",0,false,false,"s6ab_v25_required_rule");
        v066DdlCase(24,"[\"N-10\"]",0,false,false,"s6aa_v24_required_rule");
        v066DdlCase(29,"[\"N-10\"]",0,false,false,"s6_stored_plan_evaluator_revision_check");
        v066DdlCase(25,"[\"N-10\"]",6,false,false,"s6_stored_plan_graph_policies_check");
        v066DdlCase(5,"[\"N-10\"]",4,false,false,"s6_stored_plan_graph_policies_check");
        v066DdlCase(4,"[\"N-10\"]",1,false,false,"s6_stored_plan_evaluator_revision_check");
        v066DdlCase(25,"[\"N-10\",\"N-05\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v066DdlCase(25,"[\"N-10\",\"F-08\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v066DdlCase(25,"[\"N-10\"]",0,true,false,"s6_stored_plan_joint_revision_check");
        v066DdlCase(25,"[\"N-10\",\"F-17\"]",0,false,false,"s6l_elmo_policy_revision");
        v066DdlCase(25,"[\"N-10\"]",0,false,true,"s6l_elmo_policy_revision");
    }
    @Test void v066ContentFreshnessStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertEquals(Set.of("s6ab_prior_outer_revision","s6ab_residual_sources","s6ab_residual_rules","s6ab_expected","s6ab_rule_proof","s6ab_manifest_refs"),new HashSet<>(runtime.queryForList("""
            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname LIKE 's6ab_%'
            """,String.class)));
        assertEquals(6,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='public' AND p.proname LIKE 's6ab_%'
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6ab_rule_proof(s6_stored_plan,s6_stored_rule_result) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ab_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6ab_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ab_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    static UUID seedV067Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("positive","stale","zero-reach","zero-read","zero-understand","retimed-native-notchecked","sameas-pass","sameas-warn","sameas-info").contains(variant))throw new IllegalArgumentException("V067 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Path helper=scripts.resolve("../../scripts/synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(helper));
        var args=new ArrayList<>(List.of("python3",helper.toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",FixtureRegistry.sha(raw));
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    private static UUID archivedV25Plan=UUID.randomUUID(),archivedV25Run=UUID.randomUUID();
    private static String archivedV25Hash,archivedV25Key=UUID.randomUUID().toString();

    private static void seedV25BeforeV067(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID manifest=seedV066Manifest(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"positive");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+manifest+"\"}]";
            archivedV25Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-56\",\"N-10\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV25Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v25",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV25Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV25Run,archivedV25Plan,oldActor,archivedV25Hash,archivedV25Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AUDIT_MANIFEST_OWNER'),'ELMO_AUDIT_MANIFEST_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ab_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV25Run,archivedV25Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'N-10','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AUDIT_MANIFEST_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ab_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV25Run,archivedV25Run,archivedV25Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-56','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV25Run);
        });
    }

    @Test void preV067ArchivedV25SameAsRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV25Plan);assertEquals("stored-import-evaluator-v25",plan.evaluatorRevision());assertEquals(archivedV25Hash,plan.planHash());assertEquals(List.of("M-56"),plan.unsupportedRuleIds());
        var wrong=assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.queryForObject("SELECT s6ac_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,archivedV25Plan)));
        assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ac authoritative plan binding"));
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV25Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV25Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-56")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("N-10")).findFirst().orElseThrow().verdict());
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,archivedV13Project,archivedV25Run)));
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV25Plan,archivedV25Hash,archivedV25Key,(a,b)->{throw new AssertionError("archived V25 replay must not upgrade to V26");}));
    }

    @Test void v067SameAsRuleAndExactSharedUnionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V067 synthetic manifest retained warning')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV067Manifest(runtimeSource,ws1,project,config,principal,"positive");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertEquals(39,data.path("receipt").path("checks").size());
        var retained=data.at("/receipt/checks/27");assertEquals(28,retained.path("ordinal").asInt());assertEquals("json-ld-sameas",retained.path("checkId").asText());assertEquals("understand",retained.path("group").asText());assertEquals("fail",retained.path("reportedStatus").asText());
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        for(int days:List.of(30,1)){
            String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,"+(days==30?90:1)+",false)#>>'{source,freshness}'";
            assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L),java.time.ZoneOffset.UTC))));
            assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        }
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var one=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v26",one.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6ac_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,one.planId())));
        for(String patch:List.of("{\"sources\":[]}","{\"rule_ids\":[\"M-70\"]}","{\"evaluator_revision\":\"stored-import-evaluator-v25\"}")){
            var wrong=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6ac_expected(jsonb_populate_record(p,?::jsonb))::text FROM s6_stored_plan p WHERE id=?",String.class,patch,one.planId())));
            assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ac authoritative plan binding"));
        }

        assertEquals(1,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").size());assertEquals(28,expected.at("/refs/0/ordinal").asInt());
        var single=repo.launch(ws1,project,principal,one.planId(),one.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,single.runId())));
        var result=repo.rules(ws1,project,principal,single.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"),result.reasonCodes());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        var evidence=repo.evidence(ws1,project,principal,single.runId());assertEquals(1,evidence.size());assertEquals(28,evidence.getFirst().ordinal().intValue());assertEquals(List.of(evidence.getFirst().evidenceId()),result.evidenceIds());
        assertEquals(retained,mapper.valueToTree(evidence.getFirst()).path("elmoAuditManifestRow"));
        var baseMissing=List.of("ACTUAL_VISIBLE_SOCIAL_LINK_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_SOCIAL_PROFILE_REGISTRY","PROFILE_OWNERSHIP_CONFIRMATION","PROFILE_STATUS_VERIFICATION","REPRESENTATIVE_MARKET_LANGUAGE_COVERAGE","SOCIAL_PROFILE_URL_CONCORDANCE");
        assertEquals(baseMissing,result.missingSources());
        // All selections of the three older manifest rules independently compose with M-56.
        var priorIds=List.of("M-70","N-10","S-01");
        var priorOrdinals=Map.of("M-70",24,"N-10",31,"M-56",28);
        for(int mask=1;mask<7;mask++){
            var ids=new ArrayList<String>();ids.add("M-56");for(int bit=0;bit<3;bit++)if((mask&(1<<bit))!=0)ids.add(priorIds.get(bit));
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,selected,90,List.of());
            assertEquals("stored-import-evaluator-v26",p.evaluatorRevision());
            var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var union=repo.evidence(ws1,project,principal,x.runId());
            assertEquals(ids.contains("S-01")?39:ids.size(),union.size());
            assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
            for(var r:repo.rules(ws1,project,principal,x.runId())){
                assertEquals("PARTIAL",r.verdict());assertEquals(0,r.omittedEvidenceCount());
                if("S-01".equals(r.ruleId()))assertEquals(39,r.matchedEvidenceCount());
                else{
                    assertEquals(1,r.matchedEvidenceCount());
                    assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==priorOrdinals.get(r.ruleId())).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                }
            }
            assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
        }
        var all=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56","M-70","N-10","S-01"),selected,90,List.of());
        String key=UUID.randomUUID().toString();var run=repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,new StoredImportEvaluator()::evaluate);
        var rr=repo.rules(ws1,project,principal,run.runId());
        var s01=rr.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();
        assertEquals(39,s01.matchedEvidenceCount());assertEquals(39,repo.evidence(ws1,project,principal,run.runId()).size());assertEquals(39,new HashSet<>(s01.evidenceIds()).size());
        for(var r:rr)if(!"S-01".equals(r.ruleId())){
            assertEquals(1,r.matchedEvidenceCount());assertEquals(0,r.omittedEvidenceCount());
            assertEquals(List.of(s01.evidenceIds().get(priorOrdinals.get(r.ruleId())-1)),r.evidenceIds());
        }
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        for(String variant:List.of("zero-reach","zero-read","zero-understand","retimed-native-notchecked","sameas-warn","sameas-pass","sameas-info","stale")){
            UUID id=seedV067Manifest(runtimeSource,ws1,project,config,principal,variant);
            for(boolean inventory:List.of(false,true)){
                var ids=new ArrayList<>(List.of("M-56","M-70","N-10"));if(inventory)ids.add("S-01");
                var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
                var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
                var outcomes=repo.rules(ws1,project,principal,x.runId());
                int mc=Set.of("zero-read","stale").contains(variant)?0:1;
                int nc=Set.of("zero-reach","zero-read","sameas-warn","sameas-pass","sameas-info").contains(variant)?1:0;
                int fc=Set.of("zero-reach","zero-read","sameas-warn").contains(variant)?1:0;
                int sc=inventory&&variant.startsWith("sameas-")?39:0;
                var union=repo.evidence(ws1,project,principal,x.runId());
                assertEquals(sc==39?39:mc+nc+fc,union.size(),variant);
                assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
                var counts=Map.of("M-70",mc,"N-10",nc,"M-56",fc,"S-01",sc);
                for(var r:outcomes){
                    int count=counts.get(r.ruleId());assertEquals(count,r.matchedEvidenceCount(),variant+" "+r.ruleId());assertEquals(count>0?"PARTIAL":"NO_DATA",r.verdict());assertEquals(0,r.omittedEvidenceCount());
                    if("M-56".equals(r.ruleId())){
                        assertEquals(List.of(fc==1?"RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE":variant.equals("stale")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"NO_RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"),r.reasonCodes(),variant);
                        var expectedMissing=new ArrayList<>(baseMissing);
                        if(fc==0)expectedMissing.add(variant.equals("stale")?"FRESH_COMPATIBLE_IMPORT":"RETAINED_REPORTED_JSON_LD_SAMEAS_ISSUE");
                        Collections.sort(expectedMissing);assertEquals(expectedMissing,r.missingSources(),variant);
                        assertEquals("COMPLETED",r.status());assertFalse(r.complete());assertEquals(Boolean.FALSE,r.authorizesMetricPass());
                        if(fc==1){
                            var ref=union.stream().filter(e->e.ordinal().intValue()==28).findFirst().orElseThrow();
                            assertEquals(variant.equals("sameas-warn")?"warn":"fail",mapper.valueToTree(ref).path("elmoAuditManifestRow").path("reportedStatus").asText());
                        }
                    }
                    if(count==1)assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==priorOrdinals.get(r.ruleId())).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                    if(count==0)assertTrue(r.evidenceIds().isEmpty());
                }
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
            }
        }
        UUID journey=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        var jsel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",journey);
        var absent=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56","N-10","M-70","S-02"),List.of(jsel),90,List.of());
        var absentRun=repo.launch(ws1,project,principal,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        for(String rid:List.of("M-56","N-10","M-70"))assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals(rid)).findFirst().orElseThrow().reasonCodes());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,absentRun.runId())));
        var deep=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56","N-10","M-70","S-02","S-01"),List.of(selected.getFirst(),jsel),90,List.of());
        var deepRun=repo.launch(ws1,project,principal,deep.planId(),deep.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(43,repo.evidence(ws1,project,principal,deepRun.runId()).size());assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deepRun.runId())));
        UUID passages=seedV058Passages(runtimeSource,ws1,project,config,principal,"fresh");
        var psel=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        var deeper=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56","N-10","M-70","S-02","S-01","F-06"),List.of(selected.getFirst(),jsel,psel),90,List.of());
        var deeperRun=repo.launch(ws1,project,principal,deeper.planId(),deeper.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals("PARTIAL",repo.rules(ws1,project,principal,deeperRun.runId()).stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow().verdict());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deeperRun.runId())));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-56\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-56\",\"S-01\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-56\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-56\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-56\"]","[]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56"),selected,90,List.of());
        for(String forged:List.of("UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS","FAIL","DUPLICATE","MISSING_REF","WRONG_REASON","WRONG_MISSING","OMITTED")){
            UUID rawRun=UUID.randomUUID();
            assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' THEN 27 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ac_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-56','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' WHEN ?='FAIL' THEN 'FAIL' ELSE q->>'verdict' END,false,CASE WHEN ?='WRONG_REASON' THEN '["RETAINED_ELMO_CONTENT_FRESHNESS_WARNING"]'::jsonb ELSE q->'reasonCodes' END,CASE WHEN ?='WRONG_MISSING' THEN '[]'::jsonb ELSE q->'missingSources' END,
                     (SELECT CASE WHEN ?='DUPLICATE' THEN jsonb_agg(e.id)||jsonb_agg(e.id) WHEN ?='MISSING_REF' THEN '[]'::jsonb ELSE jsonb_agg(e.id) END FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ? IN ('COUNT','OMITTED') THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ac_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,forged,forged,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
        }
        var cross=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-56","S-01"),selected,90,List.of());
        for(int ordinal:List.of(24,27,31)){
        UUID forgedRun=UUID.randomUUID();
        var crossForgery=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,cross.planId(),principal,cross.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,p.sources->0->>'normalizedSha256','ELMO_AUDIT_MANIFEST_ROW',? FROM s6_stored_plan p WHERE p.id=?
                """,ws1,project,forgedRun,fresh,ordinal,cross.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-56','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id) FROM s6_stored_evidence e WHERE e.run_id=?),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ac_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,forgedRun,forgedRun,cross.planId());return true;
        }));
        assertTrue(crossForgery.getMostSpecificCause().getMessage().contains("S6ac exact retained reported JSON-LD sameAs issue"));
        }
        // Existing valid evidence UUID from a different run cannot satisfy this run's M-56 proof.
        UUID foreignRun=UUID.randomUUID();var foreignEvidence=evidence.getFirst().evidenceId();
        var foreign=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,foreignRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-56','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 jsonb_build_array(?::uuid),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ac_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,foreignRun,foreignEvidence,rawPlan.planId());return true;
        }));
        assertTrue(foreign.getMostSpecificCause().getMessage().contains("S6ac exact retained reported JSON-LD sameAs issue"));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,(a,d)->{throw new AssertionError("V26 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }


    // The production BEFORE INSERT trigger computes the revision, so exercise its ordinary
    // restricted role path above and test the actual migrated CHECK expressions independently
    // in a disposable owner TEMP relation; never disable a trigger or alter a persistent row.
    private void v068DdlCase(int revision,String rules,int graphs,boolean joint,boolean elmo,String rejected){
        var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        Runnable probe=()->ownerTx.executeWithoutResult(status->{
            owner.execute("CREATE TEMP TABLE v068_plan_check_probe(evaluator_revision text NOT NULL,rule_ids jsonb NOT NULL,graph_policies jsonb NOT NULL,joint_policies jsonb,elmo_leader_policy jsonb) ON COMMIT DROP");
            var definitions=owner.queryForList("""
                SELECT conname,pg_get_constraintdef(oid) AS definition FROM pg_constraint
                WHERE conrelid='public.s6_stored_plan'::regclass
                AND conname IN ('s6_stored_plan_graph_policies_check','s6_stored_plan_evaluator_revision_check','s6_stored_plan_joint_revision_check','s6l_elmo_policy_revision','s6aa_v24_required_rule','s6ab_v25_required_rule','s6ac_v26_required_rule','s6ad_v27_required_rule')
                """);
            assertEquals(8,definitions.size());
            for(var d:definitions)owner.execute("ALTER TABLE v068_plan_check_probe ADD CONSTRAINT "+d.get("conname")+" "+d.get("definition"));
            owner.update("INSERT INTO v068_plan_check_probe VALUES(?,?::jsonb,?::jsonb,?::jsonb,?::jsonb)","stored-import-evaluator-v"+revision,rules,"["+String.join(",",Collections.nCopies(graphs,"{}"))+"]",joint?"{}":null,elmo?"{}":null);
        });
        if(rejected==null)probe.run();else{
            var failure=assertThrows(DataAccessException.class,probe::run);
            assertEquals("23514",state(failure));assertTrue(failure.getMostSpecificCause().getMessage().contains(rejected));
        }
    }

    @Test void v068PersistedPlanChecksExactlyAdmitV27(){
        for(int rev=1;rev<=25;rev++){
            String rules=rev==24?"[\"M-70\",\"M-56\"]":rev==25?"[\"N-10\",\"M-56\"]":"[\"M-56\"]";
            v068DdlCase(rev,rules,rev<5?0:rev==5?3:5,rev==7,rev==10,null);
        }
        v068DdlCase(26,"[\"M-56\"]",5,false,false,null);
        v068DdlCase(26,"[\"M-56\",\"N-05\",\"F-17\"]",5,true,true,null);
        v068DdlCase(26,"[\"M-56\",\"F-08\"]",0,true,false,null);
        v068DdlCase(26,"[\"M-70\"]",0,false,false,"s6ac_v26_required_rule");
        v068DdlCase(24,"[\"M-56\"]",0,false,false,"s6aa_v24_required_rule");
        v068DdlCase(25,"[\"M-56\"]",0,false,false,"s6ab_v25_required_rule");
        v068DdlCase(27,"[\"M-56\"]",0,false,false,"s6ad_v27_required_rule");
        v068DdlCase(27,"[\"M-63\"]",5,false,false,null);
        v068DdlCase(27,"[\"M-63\",\"N-05\",\"F-17\"]",5,true,true,null);
        v068DdlCase(27,"[\"M-63\",\"F-08\"]",0,true,false,null);
        v068DdlCase(29,"[\"M-63\"]",0,false,false,"s6_stored_plan_evaluator_revision_check");
        v068DdlCase(27,"[\"M-63\"]",6,false,false,"s6_stored_plan_graph_policies_check");
        v068DdlCase(27,"[\"M-63\",\"N-05\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(27,"[\"M-63\",\"F-08\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(27,"[\"M-63\"]",0,true,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(27,"[\"M-63\",\"F-17\"]",0,false,false,"s6l_elmo_policy_revision");
        v068DdlCase(27,"[\"M-63\"]",0,false,true,"s6l_elmo_policy_revision");
        v068DdlCase(26,"[\"M-63\"]",0,false,false,"s6ac_v26_required_rule");
        v068DdlCase(25,"[\"M-63\"]",0,false,false,"s6ab_v25_required_rule");
        v068DdlCase(24,"[\"M-63\"]",0,false,false,"s6aa_v24_required_rule");
        v068DdlCase(26,"[\"M-56\",\"M-63\"]",0,false,false,null);
        v068DdlCase(26,"[\"M-56\"]",6,false,false,"s6_stored_plan_graph_policies_check");
        v068DdlCase(5,"[\"M-56\"]",4,false,false,"s6_stored_plan_graph_policies_check");
        v068DdlCase(4,"[\"M-56\"]",1,false,false,"s6_stored_plan_evaluator_revision_check");
        v068DdlCase(26,"[\"M-56\",\"N-05\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(26,"[\"M-56\",\"F-08\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(26,"[\"M-56\"]",0,true,false,"s6_stored_plan_joint_revision_check");
        v068DdlCase(26,"[\"M-56\",\"F-17\"]",0,false,false,"s6l_elmo_policy_revision");
        v068DdlCase(26,"[\"M-56\"]",0,false,true,"s6l_elmo_policy_revision");
    }
    @Test void v067SameAsStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertEquals(Set.of("s6ac_prior_outer_revision","s6ac_residual_sources","s6ac_residual_rules","s6ac_expected","s6ac_rule_proof","s6ac_manifest_refs"),new HashSet<>(runtime.queryForList("""
            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname LIKE 's6ac_%'
            """,String.class)));
        assertEquals(6,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='public' AND p.proname LIKE 's6ac_%'
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6ac_rule_proof(s6_stored_plan,s6_stored_rule_result) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ac_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6ac_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ac_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }


    static UUID seedV068Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("positive","stale","zero-reach","zero-read","zero-understand","retimed-native-notchecked","bot-reachability-warn","bot-reachability-fail","bot-reachability-info","bot-reachability-not-checked").contains(variant))throw new IllegalArgumentException("V068 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Path helper=scripts.resolve("../../scripts/synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(helper));
        var args=new ArrayList<>(List.of("python3",helper.toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",FixtureRegistry.sha(raw));
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    private static UUID archivedV26Plan=UUID.randomUUID(),archivedV26Run=UUID.randomUUID();
    private static String archivedV26Hash,archivedV26Key=UUID.randomUUID().toString();

    private static void seedV26BeforeV068(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID manifest=seedV067Manifest(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"positive");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+manifest+"\"}]";
            archivedV26Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-56\",\"M-63\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV26Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v26",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV26Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV26Run,archivedV26Plan,oldActor,archivedV26Hash,archivedV26Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AUDIT_MANIFEST_OWNER'),'ELMO_AUDIT_MANIFEST_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ac_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV26Run,archivedV26Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-56','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AUDIT_MANIFEST_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ac_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV26Run,archivedV26Run,archivedV26Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'M-63','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV26Run);
        });
    }

    @Test void preV068ArchivedV26BotReachabilityRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV26Plan);assertEquals("stored-import-evaluator-v26",plan.evaluatorRevision());assertEquals(archivedV26Hash,plan.planHash());assertEquals(List.of("M-63"),plan.unsupportedRuleIds());
        var wrong=assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.queryForObject("SELECT s6ad_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,archivedV26Plan)));
        assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ad authoritative plan binding"));
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV26Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV26Run);
        var row=rows.stream().filter(r->r.ruleId().equals("M-63")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-56")).findFirst().orElseThrow().verdict());
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,archivedV13Project,archivedV26Run)));
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV26Plan,archivedV26Hash,archivedV26Key,(a,b)->{throw new AssertionError("archived V26 replay must not upgrade to V27");}));
    }

    @Test void v068BotReachabilityRuleAndExactSharedUnionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V068 synthetic manifest retained reachability status')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV068Manifest(runtimeSource,ws1,project,config,principal,"positive");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertEquals(39,data.path("receipt").path("checks").size());
        var retained=data.at("/receipt/checks/5");assertEquals(6,retained.path("ordinal").asInt());assertEquals("bot-reachability",retained.path("checkId").asText());assertEquals("reach",retained.path("group").asText());assertEquals("pass",retained.path("reportedStatus").asText());
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        for(int days:List.of(30,1)){
            String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,"+(days==30?90:1)+",false)#>>'{source,freshness}'";
            assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L),java.time.ZoneOffset.UTC))));
            assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        }
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var one=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v27",one.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6ad_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,one.planId())));
        for(String patch:List.of("{\"sources\":[]}","{\"rule_ids\":[\"M-70\"]}","{\"evaluator_revision\":\"stored-import-evaluator-v26\"}")){
            var wrong=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6ad_expected(jsonb_populate_record(p,?::jsonb))::text FROM s6_stored_plan p WHERE id=?",String.class,patch,one.planId())));
            assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ad authoritative plan binding"));
        }

        assertEquals(1,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").size());assertEquals(6,expected.at("/refs/0/ordinal").asInt());
        var single=repo.launch(ws1,project,principal,one.planId(),one.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,single.runId())));
        var result=repo.rules(ws1,project,principal,single.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_BOT_REACHABILITY_STATUS"),result.reasonCodes());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        var evidence=repo.evidence(ws1,project,principal,single.runId());assertEquals(1,evidence.size());assertEquals(6,evidence.getFirst().ordinal().intValue());assertEquals(List.of(evidence.getFirst().evidenceId()),result.evidenceIds());
        assertEquals(retained,mapper.valueToTree(evidence.getFirst()).path("elmoAuditManifestRow"));
        var baseMissing=List.of("ACTUAL_AI_BOT_UA_RESPONSE_DETAILS","CURRENT_SITE_RESPONSE_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","PROBE_SCOPE_AND_COVERAGE_VERIFICATION","VERIFIED_REAL_BOT_AVAILABILITY");
        assertEquals(baseMissing,result.missingSources());
        // Every nonempty subset of the four independent narrow rules, with and without S-01;
        // the empty narrow subset is lawful when S-01 is selected. Verify old outer dispatch too.
        var narrow=List.of("M-63","M-56","N-10","M-70");
        var ordinals=Map.of("M-63",6,"M-56",28,"N-10",31,"M-70",24);
        for(int mask=0;mask<16;mask++)for(boolean inventory:List.of(false,true)){
            if(mask==0&&!inventory)continue;
            var ids=new ArrayList<String>();
            for(int bit=0;bit<4;bit++)if((mask&(1<<bit))!=0)ids.add(narrow.get(bit));
            if(inventory)ids.add("S-01");
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,selected,90,List.of());
            String revision=ids.contains("M-63")?"v27":ids.contains("M-56")?"v26":ids.contains("N-10")?"v25":ids.contains("M-70")?"v24":"v22";
            assertEquals("stored-import-evaluator-"+revision,p.evaluatorRevision(),ids.toString());
            var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var results=repo.rules(ws1,project,principal,x.runId());
            var union=repo.evidence(ws1,project,principal,x.runId());
            assertEquals(inventory?39:ids.size(),union.size(),ids.toString());
            assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
            assertEquals(ids.size(),results.size());
            var inventoryResult=results.stream().filter(r->r.ruleId().equals("S-01")).findFirst();
            if(inventory){
                assertEquals(39,inventoryResult.orElseThrow().matchedEvidenceCount());
                assertEquals(39,new HashSet<>(inventoryResult.orElseThrow().evidenceIds()).size());
                assertEquals(java.util.stream.IntStream.rangeClosed(1,39).boxed().toList(),inventoryResult.orElseThrow().evidenceIds().stream().map(id->union.stream().filter(e->e.evidenceId().equals(id)).findFirst().orElseThrow().ordinal()).toList());
            }else{
                assertEquals(new HashSet<>(ids.stream().map(ordinals::get).toList()),new HashSet<>(union.stream().map(e->e.ordinal()).toList()));
                assertTrue(inventoryResult.isEmpty());
            }
            for(var r:results){
                assertEquals("PARTIAL",r.verdict());assertEquals(0,r.omittedEvidenceCount());assertFalse(r.complete());
                if(!"S-01".equals(r.ruleId())){
                    assertEquals(1,r.matchedEvidenceCount());
                    int ordinal=ordinals.get(r.ruleId());
                    assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==ordinal).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                    if(inventory)assertEquals(List.of(inventoryResult.orElseThrow().evidenceIds().get(ordinal-1)),r.evidenceIds());
                }
            }
            assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
        }
        var all=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","M-56","M-70","N-10","S-01"),selected,90,List.of());
        String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(39,repo.evidence(ws1,project,principal,run.runId()).size());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        for(String variant:List.of("zero-reach","zero-read","zero-understand","retimed-native-notchecked","bot-reachability-warn","bot-reachability-fail","bot-reachability-info","bot-reachability-not-checked","stale")){
            UUID id=seedV068Manifest(runtimeSource,ws1,project,config,principal,variant);
            for(boolean inventory:List.of(false,true)){
                var ids=new ArrayList<>(narrow);if(inventory)ids.add("S-01");
                var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
                assertEquals("stored-import-evaluator-v27",p.evaluatorRevision());
                var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
                var outcomes=repo.rules(ws1,project,principal,x.runId());
                int bc=Set.of("zero-reach","stale","bot-reachability-info","bot-reachability-not-checked").contains(variant)?0:1;
                int mc=Set.of("zero-read","stale").contains(variant)?0:1;
                int nc=Set.of("zero-understand","retimed-native-notchecked","stale").contains(variant)?0:1;
                int fc=nc; // same native row28 FAIL and row31 WARN, both absent on unavailable Understand.
                int sc=inventory&&variant.startsWith("bot-reachability-")?39:0;
                var union=repo.evidence(ws1,project,principal,x.runId());
                assertEquals(sc==39?39:bc+mc+nc+fc,union.size(),variant);
                assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
                var counts=Map.of("M-63",bc,"M-70",mc,"N-10",nc,"M-56",fc,"S-01",sc);
                for(var r:outcomes){
                    int count=counts.get(r.ruleId());assertEquals(count,r.matchedEvidenceCount(),variant+" "+r.ruleId());assertEquals(count>0?"PARTIAL":"NO_DATA",r.verdict());assertEquals(0,r.omittedEvidenceCount());
                    if("M-63".equals(r.ruleId())){
                        assertEquals(List.of(bc==1?"RETAINED_ELMO_BOT_REACHABILITY_STATUS":variant.equals("stale")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"NO_RETAINED_ELMO_BOT_REACHABILITY_STATUS"),r.reasonCodes(),variant);
                        var expectedMissing=new ArrayList<>(baseMissing);
                        if(bc==0)expectedMissing.add(variant.equals("stale")?"FRESH_COMPATIBLE_IMPORT":"RETAINED_REPORTED_BOT_REACHABILITY_STATUS");
                        Collections.sort(expectedMissing);assertEquals(expectedMissing,r.missingSources(),variant);
                        assertEquals("COMPLETED",r.status());assertFalse(r.complete());assertEquals(Boolean.FALSE,r.authorizesMetricPass());
                        if(bc==1){
                            var ref=union.stream().filter(e->e.ordinal().intValue()==6).findFirst().orElseThrow();
                            String status=variant.equals("bot-reachability-warn")?"warn":variant.equals("bot-reachability-fail")?"fail":"pass";
                            var row=mapper.valueToTree(ref).path("elmoAuditManifestRow");
                            assertEquals(status,row.path("reportedStatus").asText());assertEquals("bot-reachability",row.path("checkId").asText());assertEquals("reach",row.path("group").asText());assertEquals(4,row.size());
                        }
                    }
                    if(count==1)assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==ordinals.get(r.ruleId())).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                    if(count==0)assertTrue(r.evidenceIds().isEmpty());
                }
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
            }
        }
        UUID journey=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        var jsel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",journey);
        var absent=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","M-56","N-10","M-70","S-02"),List.of(jsel),90,List.of());
        var absentRun=repo.launch(ws1,project,principal,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        for(String rid:List.of("M-63","M-56","N-10","M-70"))assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals(rid)).findFirst().orElseThrow().reasonCodes());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,absentRun.runId())));

        var missingRule=repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals("M-63")).findFirst().orElseThrow();
        var missingKeys=new ArrayList<>(baseMissing);missingKeys.add("FRESH_COMPATIBLE_IMPORT");Collections.sort(missingKeys);
        assertEquals(missingKeys,missingRule.missingSources());assertEquals("NO_DATA",missingRule.verdict());
        assertEquals("COMPLETED",missingRule.status());assertFalse(missingRule.complete());assertEquals(Boolean.FALSE,missingRule.authorizesMetricPass());
        assertEquals(0,missingRule.matchedEvidenceCount());assertEquals(0,missingRule.omittedEvidenceCount());assertTrue(missingRule.evidenceIds().isEmpty());
        // Shared SOURCE_MISSING reason is not enough: a no-ref M-56 result shape must
        // not be substituted for the independent M-63 outcome.
        var foreignMissingRule=repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals("M-56")).findFirst().orElseThrow();
        assertEquals(missingRule.reasonCodes(),foreignMissingRule.reasonCodes());
        assertEquals("NO_DATA",foreignMissingRule.verdict());
        assertTrue(foreignMissingRule.evidenceIds().isEmpty());
        assertNotEquals(missingRule.missingSources(),foreignMissingRule.missingSources());
        for(String forgery:List.of("FOREIGN_SHARED_REASON_SHAPE","FOREIGN_NON_EVALUATED_REASON")){
            // A stored plan can be consumed only once. Use a fresh otherwise-identical
            // plan so the raw run insertion does not reject before the forged result.
            var forgedPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","M-56","N-10","M-70","S-02"),List.of(jsel),90,List.of());
            assertNotEquals(absent.planId(),forgedPlan.planId());
            assertEquals("stored-import-evaluator-v27",forgedPlan.evaluatorRevision());
            String reasonJson=mapper.writeValueAsString("FOREIGN_NON_EVALUATED_REASON".equals(forgery)?List.of("NO_RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"):missingRule.reasonCodes());
            String missingJson=mapper.writeValueAsString("FOREIGN_SHARED_REASON_SHAPE".equals(forgery)?foreignMissingRule.missingSources():missingRule.missingSources());
            UUID forgedRun=UUID.randomUUID();
            var failure=assertThrows(DataAccessException.class,()->in(ws1,()->{
                assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,forgedPlan.planId(),principal,forgedPlan.planHash(),UUID.randomUUID().toString(),HASH));
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                    VALUES(?,?,?,'M-63','2026-12-23-v1','COMPLETED','NO_DATA',false,?::jsonb,?::jsonb,'[]',0,0)
                    """,ws1,project,forgedRun,reasonJson,missingJson);return true;
            }),forgery);
            assertEquals("P0001",state(failure),()->forgery+": "+failure.getMostSpecificCause().getMessage());
            assertTrue(failure.getMostSpecificCause().getMessage().contains("S6ad exact retained reported bot-reachability status"),()->forgery+": "+failure.getMostSpecificCause().getMessage());
        }

        var deep=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","M-56","N-10","M-70","S-02","S-01"),List.of(selected.getFirst(),jsel),90,List.of());
        var deepRun=repo.launch(ws1,project,principal,deep.planId(),deep.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(43,repo.evidence(ws1,project,principal,deepRun.runId()).size());assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deepRun.runId())));
        UUID passages=seedV058Passages(runtimeSource,ws1,project,config,principal,"fresh");
        var psel=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        var deeper=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","M-56","N-10","M-70","S-02","S-01","F-06"),List.of(selected.getFirst(),jsel,psel),90,List.of());
        var deeperRun=repo.launch(ws1,project,principal,deeper.planId(),deeper.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals("PARTIAL",repo.rules(ws1,project,principal,deeperRun.runId()).stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow().verdict());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deeperRun.runId())));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-63\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-63\",\"S-01\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-63\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-63\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"M-63\"]","[]",HASH)));
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63"),selected,90,List.of());
        for(String forged:List.of("UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS","FAIL","DUPLICATE","MISSING_REF","WRONG_REASON","WRONG_MISSING","OMITTED")){
            UUID rawRun=UUID.randomUUID();
            var failure=assertThrows(DataAccessException.class,()->in(ws1,()->{
                runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' THEN 5 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ad_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'M-63','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' WHEN ?='FAIL' THEN 'FAIL' ELSE q->>'verdict' END,false,CASE WHEN ?='WRONG_REASON' THEN '["RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"]'::jsonb ELSE q->'reasonCodes' END,CASE WHEN ?='WRONG_MISSING' THEN '[]'::jsonb ELSE q->'missingSources' END,
                     (SELECT CASE WHEN ?='DUPLICATE' THEN jsonb_agg(e.id)||jsonb_agg(e.id) WHEN ?='MISSING_REF' THEN '[]'::jsonb ELSE jsonb_agg(e.id) END FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ? IN ('COUNT','OMITTED') THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ad_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,forged,forged,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
            if("UNRETAINED_ORDINAL".equals(forged))assertTrue(failure.getMostSpecificCause().getMessage().contains("S6ad invalid exact rule union ordinal"));
            if("WRONG_KIND".equals(forged))assertTrue(failure.getMostSpecificCause().getMessage().contains("S6ad invalid manifest evidence"));
        }
        var cross=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("M-63","S-01"),selected,90,List.of());
        for(int ordinal:List.of(5,24,28,31)){
        UUID forgedRun=UUID.randomUUID();
        var crossForgery=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,cross.planId(),principal,cross.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,p.sources->0->>'normalizedSha256','ELMO_AUDIT_MANIFEST_ROW',? FROM s6_stored_plan p WHERE p.id=?
                """,ws1,project,forgedRun,fresh,ordinal,cross.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-63','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id) FROM s6_stored_evidence e WHERE e.run_id=?),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ad_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,forgedRun,forgedRun,cross.planId());return true;
        }));
        assertTrue(crossForgery.getMostSpecificCause().getMessage().contains("S6ad exact retained reported bot-reachability status"));
        }
        // Existing valid evidence UUID from a different run cannot satisfy this run's M-63 proof.
        UUID foreignRun=UUID.randomUUID();var foreignEvidence=evidence.getFirst().evidenceId();
        var foreign=assertThrows(DataAccessException.class,()->in(ws1,()->{
            runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,foreignRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH);
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-63','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 jsonb_build_array(?::uuid),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ad_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,foreignRun,foreignEvidence,rawPlan.planId());return true;
        }));
        assertTrue(foreign.getMostSpecificCause().getMessage().contains("S6ad exact retained reported bot-reachability status"));
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,(a,d)->{throw new AssertionError("V27 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }


    @Test void v068BotReachabilityStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertEquals(Set.of("s6ad_prior_outer_revision","s6ad_residual_sources","s6ad_residual_rules","s6ad_expected","s6ad_rule_proof","s6ad_manifest_refs"),new HashSet<>(runtime.queryForList("""
            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname LIKE 's6ad_%'
            """,String.class)));
        assertEquals(6,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='public' AND p.proname LIKE 's6ad_%'
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6ad_rule_proof(s6_stored_plan,s6_stored_rule_result) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ad_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6ad_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ad_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }

    @Test void v069PriorRevisionHelpersEvaluateEachPredecessorOnce(){
        var chain=List.of("s6ad","s6ac","s6ab","s6aa","s6z","s6y","s6x","s6w","s6v","s6t","s6s");
        var child=List.of("s6ae","s6ad","s6ac","s6ab","s6aa","s6z","s6y","s6x","s6w","s6v","s6t");
        String sql="""
            SELECT l.lanname,p.provolatile::text AS volatility,p.proisstrict,p.prosecdef,p.prosrc,r.rolname
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_language l ON l.oid=p.prolang JOIN pg_roles r ON r.oid=p.proowner
            WHERE n.nspname='public' AND p.proname=? AND oidvectortypes(p.proargtypes)='text, jsonb'
            """;
        String all="[\"N-26\",\"M-63\",\"M-56\",\"N-10\",\"M-70\",\"S-02\",\"S-01\",\"M-68\",\"F-06\",\"M-66\",\"M-65\",\"M-07\",\"M-X8\"]";
        for(int i=0;i<chain.size();i++){
            String fn=chain.get(i)+"_prior_outer_revision",predecessor=child.get(i)+"_prior_outer_revision";
            var row=runtime.queryForMap(sql,fn);
            assertEquals("plpgsql",row.get("lanname"),fn);assertEquals("i",row.get("volatility"),fn);assertEquals(Boolean.TRUE,row.get("proisstrict"),fn);assertEquals(Boolean.FALSE,row.get("prosecdef"),fn);assertEquals("adops_owner",row.get("rolname"),fn);
            String body=(String)row.get("prosrc");
            var call=java.util.regex.Pattern.compile("\\b"+java.util.regex.Pattern.quote(predecessor)+"\\s*\\(").matcher(body);
            assertEquals(1L,call.results().count(),fn);
            assertTrue(body.contains("prior_revision:="+predecessor+"(revision,rules);"),fn);
            assertTrue(body.contains("THEN prior_revision"),fn);
            String invoke="SELECT "+fn+"(?,?::jsonb)";
            assertEquals("stored-import-evaluator-v"+(26-i),runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v27",all),fn);
            assertEquals("stored-import-evaluator-v"+(26-i),runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v28",all),fn);
            assertEquals("stored-import-evaluator-v8",runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v8",all),fn);
            assertEquals("stored-import-evaluator-v99",runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v99",all),fn);
            assertNull(runtime.queryForObject(invoke,String.class,null,all),fn);
            assertNull(runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v27",(String)null),fn);
            assertNull(runtime.queryForObject(invoke,String.class,"stored-import-evaluator-v28",(String)null),fn);
        }
        var top=runtime.queryForMap(sql,"s6ae_prior_outer_revision");
        assertEquals("sql",top.get("lanname"));assertEquals("i",top.get("volatility"));assertEquals(Boolean.TRUE,top.get("proisstrict"));assertEquals(Boolean.FALSE,top.get("prosecdef"));assertEquals("adops_owner",top.get("rolname"));
        assertEquals("stored-import-evaluator-v26",runtime.queryForObject("SELECT s6ad_prior_outer_revision(?,?::jsonb)",String.class,"stored-import-evaluator-v27",all));
        assertEquals("stored-import-evaluator-v27",runtime.queryForObject("SELECT s6ad_prior_outer_revision(?,?::jsonb)",String.class,"stored-import-evaluator-v27","[\"M-63\"]"));
        assertEquals("stored-import-evaluator-v27",runtime.queryForObject("SELECT s6ae_prior_outer_revision(?,?::jsonb)",String.class,"stored-import-evaluator-v28",all));
        assertEquals("stored-import-evaluator-v28",runtime.queryForObject("SELECT s6ae_prior_outer_revision(?,?::jsonb)",String.class,"stored-import-evaluator-v28","[\"N-26\"]"));
        assertEquals(97,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles r ON r.oid=p.proowner
            WHERE n.nspname='public' AND p.proname ~ '^s6(p|q|r|s|t|u|v|w|x|y|z|aa|ab|ac|ad|ae)_'
              AND r.rolname='adops_owner' AND NOT p.prosecdef
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
    }




    static UUID seedV069Manifest(DataSource source,UUID workspace,UUID project,UUID config,String actor,String variant)throws Exception{
        if(!Set.of("positive","stale","zero-reach","zero-read","zero-understand","retimed-native-notchecked","pricing-warn","pricing-pass","pricing-fail","pricing-not-checked","pricing-info-only-understand").contains(variant))throw new IllegalArgumentException("V069 synthetic manifest variant");
        var db=new JdbcTemplate(source);var tx0=new TransactionTemplate(new DataSourceTransactionManager(source));var mapper=new ObjectMapper().findAndRegisterModules();
        var parsed=db.queryForObject("SELECT clock_timestamp()-interval '7200 seconds'",java.time.OffsetDateTime.class).toInstant();
        var anchor=parsed.plusSeconds(3600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Path helper=scripts.resolve("../../scripts/synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(helper));
        var args=new ArrayList<>(List.of("python3",helper.toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();
        assertTrue(proc.waitFor(30,java.util.concurrent.TimeUnit.SECONDS),"Offline synthetic normalization timed out");
        byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",FixtureRegistry.sha(raw));
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(workspace,project,config,"2026-12-23-v1","https://example.com"),UUID.randomUUID(),parsed,raw);
        String j=mapper.writeValueAsString(receipt);UUID imported=UUID.randomUUID();
        tx0.executeWithoutResult(x->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
            String previewHash=db.queryForObject(MANIFEST_PREVIEW_SQL,String.class,workspace,project,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),actor,j,HASH);
            db.queryForObject(MANIFEST_CONFIRM_SQL,String.class,workspace,project,imported,receipt.receiptId(),config,receipt.fileSha256(),receipt.nativeFileSha256(),receipt.bindingSha256(),receipt.declarationSha256(),previewHash,actor,UUID.randomUUID().toString(),HASH);
        });
        return imported;
    }

    private static UUID archivedV27Plan=UUID.randomUUID(),archivedV27Run=UUID.randomUUID();
    private static String archivedV27Hash,archivedV27Key=UUID.randomUUID().toString();

    private static void seedV27BeforeV069(DataSource ownerSource)throws Exception{
        var t=new TransactionTemplate(new DataSourceTransactionManager(ownerSource));
        UUID manifest=seedV068Manifest(ownerSource,oldWs,archivedV13Project,archivedV13Config,oldActor,"positive");
        t.executeWithoutResult(x->{
            owner.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,oldWs.toString());
            UUID canonry=owner.queryForObject("SELECT (sources->0->>'importId')::uuid FROM s6_stored_plan WHERE id=?",UUID.class,archivedV13Plan);
            String selected="[{\"source\":\"CANONRY\",\"importId\":\""+canonry+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+manifest+"\"}]";
            archivedV27Hash=owner.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,'[\"M-63\",\"N-26\"]',?::jsonb,90,'[]',clock_timestamp(),?) RETURNING plan_hash",String.class,oldWs,archivedV13Project,archivedV27Plan,archivedV13Config,oldActor,selected,HASH);
            assertEquals("stored-import-evaluator-v27",owner.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,archivedV27Plan));
            owner.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",oldWs,archivedV13Project,archivedV27Run,archivedV27Plan,oldActor,archivedV27Hash,archivedV27Key,HASH);
            owner.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',(j->>'importId')::uuid,(SELECT src->>'normalizedSha256' FROM jsonb_array_elements(p.sources) src WHERE src->>'source'='ELMO_AUDIT_MANIFEST_OWNER'),'ELMO_AUDIT_MANIFEST_ROW',(j->>'ordinal')::int
                FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ad_expected(p)->'refs') j WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV27Run,archivedV27Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'M-63','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id ORDER BY ids.ord) FROM jsonb_array_elements(q->'refs') WITH ORDINALITY ids(j,ord) JOIN s6_stored_evidence e ON e.run_id=? AND e.kind='ELMO_AUDIT_MANIFEST_ROW' AND e.ordinal=(ids.j->>'ordinal')::int),
                 (q->>'matched')::int,(q->>'omitted')::int FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ad_expected(p) AS q) x WHERE p.id=?
                """,oldWs,archivedV13Project,archivedV27Run,archivedV27Run,archivedV27Plan);
            owner.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                VALUES(?,?,?,'N-26','2026-12-23-v1','SKIPPED','NO_DATA',false,'["RULE_UNSUPPORTED"]','[]','[]',0,0)
                """,oldWs,archivedV13Project,archivedV27Run);
        });
    }

    @Test void preV069ArchivedV27PricingRuleRemainsUnsupported(){
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        var plan=repo.getPlan(oldWs,archivedV13Project,oldActor,archivedV27Plan);assertEquals("stored-import-evaluator-v27",plan.evaluatorRevision());assertEquals(archivedV27Hash,plan.planHash());assertEquals(List.of("N-26"),plan.unsupportedRuleIds());
        var wrong=assertThrows(DataAccessException.class,()->in(oldWs,()->runtime.queryForObject("SELECT s6ae_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,archivedV27Plan)));
        assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ae authoritative plan binding"));
        var run=repo.getRun(oldWs,archivedV13Project,oldActor,archivedV27Run);var rows=repo.rules(oldWs,archivedV13Project,oldActor,archivedV27Run);
        var row=rows.stream().filter(r->r.ruleId().equals("N-26")).findFirst().orElseThrow();
        com.fasterxml.jackson.databind.JsonNode encoded=mapper.valueToTree(row);assertEquals(9,encoded.size());assertFalse(encoded.has("serpWitnessGroups"));assertFalse(encoded.has("authorizesMetricPass"));assertEquals("SKIPPED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of("RULE_UNSUPPORTED"),row.reasonCodes());
        assertEquals("PARTIAL",rows.stream().filter(r->r.ruleId().equals("M-63")).findFirst().orElseThrow().verdict());
        assertTrue(in(oldWs,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,oldWs,archivedV13Project,archivedV27Run)));
        assertEquals(run,repo.launch(oldWs,archivedV13Project,oldActor,archivedV27Plan,archivedV27Hash,archivedV27Key,(a,b)->{throw new AssertionError("archived V27 replay must not upgrade to V28");}));
    }

    private void v069DdlCase(int revision,String rules,int graphs,boolean joint,boolean elmo,String rejected){
        var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        Runnable probe=()->ownerTx.executeWithoutResult(status->{
            owner.execute("CREATE TEMP TABLE v069_plan_check_probe(evaluator_revision text NOT NULL,rule_ids jsonb NOT NULL,graph_policies jsonb NOT NULL,joint_policies jsonb,elmo_leader_policy jsonb) ON COMMIT DROP");
            var definitions=owner.queryForList("""
                SELECT conname,pg_get_constraintdef(oid) AS definition FROM pg_constraint
                WHERE conrelid='public.s6_stored_plan'::regclass
                AND conname IN ('s6_stored_plan_graph_policies_check','s6_stored_plan_evaluator_revision_check','s6_stored_plan_joint_revision_check','s6l_elmo_policy_revision','s6aa_v24_required_rule','s6ab_v25_required_rule','s6ac_v26_required_rule','s6ad_v27_required_rule','s6ae_v28_required_rule')
                """);
            assertEquals(9,definitions.size());
            for(var d:definitions)owner.execute("ALTER TABLE v069_plan_check_probe ADD CONSTRAINT "+d.get("conname")+" "+d.get("definition"));
            owner.update("INSERT INTO v069_plan_check_probe VALUES(?,?::jsonb,?::jsonb,?::jsonb,?::jsonb)","stored-import-evaluator-v"+revision,rules,"["+String.join(",",Collections.nCopies(graphs,"{}"))+"]",joint?"{}":null,elmo?"{}":null);
        });
        if(rejected==null)probe.run();else{
            var failure=assertThrows(DataAccessException.class,probe::run);
            assertEquals("23514",state(failure));assertTrue(failure.getMostSpecificCause().getMessage().contains(rejected));
        }
    }

    @Test void v069PersistedPlanChecksExactlyAdmitV28(){
        for(int rev=1;rev<=27;rev++){
            String rules=rev==24?"[\"M-70\",\"N-26\"]":rev==25?"[\"N-10\",\"N-26\"]":rev==26?"[\"M-56\",\"N-26\"]":rev==27?"[\"M-63\",\"N-26\"]":"[\"N-26\"]";
            v069DdlCase(rev,rules,rev<5?0:rev==5?3:5,rev==7,rev==10,null);
        }
        v069DdlCase(28,"[\"N-26\"]",5,false,false,null);
        v069DdlCase(28,"[\"N-26\",\"N-05\",\"F-17\"]",5,true,true,null);
        v069DdlCase(28,"[\"N-26\",\"F-08\"]",0,true,false,null);
        v069DdlCase(28,"[\"M-63\"]",0,false,false,"s6ae_v28_required_rule");
        v069DdlCase(27,"[\"N-26\"]",0,false,false,"s6ad_v27_required_rule");
        v069DdlCase(26,"[\"N-26\"]",0,false,false,"s6ac_v26_required_rule");
        v069DdlCase(25,"[\"N-26\"]",0,false,false,"s6ab_v25_required_rule");
        v069DdlCase(24,"[\"N-26\"]",0,false,false,"s6aa_v24_required_rule");
        v069DdlCase(29,"[\"N-26\"]",0,false,false,"s6_stored_plan_evaluator_revision_check");
        v069DdlCase(28,"[\"N-26\"]",6,false,false,"s6_stored_plan_graph_policies_check");
        v069DdlCase(28,"[\"N-26\",\"N-05\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v069DdlCase(28,"[\"N-26\",\"F-08\"]",0,false,false,"s6_stored_plan_joint_revision_check");
        v069DdlCase(28,"[\"N-26\"]",0,true,false,"s6_stored_plan_joint_revision_check");
        v069DdlCase(28,"[\"N-26\",\"F-17\"]",0,false,false,"s6l_elmo_policy_revision");
        v069DdlCase(28,"[\"N-26\"]",0,false,true,"s6l_elmo_policy_revision");
    }

    @Test void v069PricingStoredProofAclDriftRejected(){
        var guard=new StagingDatabaseRoleGuard(runtime);guard.verify();
        assertEquals(Set.of("s6ae_prior_outer_revision","s6ae_residual_sources","s6ae_residual_rules","s6ae_expected","s6ae_rule_proof","s6ae_manifest_refs"),new HashSet<>(runtime.queryForList("""
            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname LIKE 's6ae_%'
            """,String.class)));
        assertEquals(6,runtime.queryForObject("""
            SELECT count(*)::int FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname='public' AND p.proname LIKE 's6ae_%'
              AND has_function_privilege('adops_runtime',p.oid,'EXECUTE')
              AND NOT has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE')
              AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
            """,Integer.class));
        owner.execute("GRANT EXECUTE ON FUNCTION s6ae_rule_proof(s6_stored_plan,s6_stored_rule_result) TO adops_gsc_fixture_worker");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ae_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM adops_gsc_fixture_worker");}
        owner.execute("GRANT EXECUTE ON FUNCTION s6ae_expected(s6_stored_plan) TO PUBLIC");
        try{assertThrows(IllegalStateException.class,guard::verify);}finally{owner.execute("REVOKE EXECUTE ON FUNCTION s6ae_expected(s6_stored_plan) FROM PUBLIC");}
        guard.verify();
    }

    @Test void v069PricingRuleAndExactSharedUnionProof()throws Exception{
        var mapper=new ObjectMapper().findAndRegisterModules();var repo=new StoredImportRepository(runtime,mapper,new DataSourceTransactionManager(runtimeSource));
        UUID project=UUID.randomUUID(),config=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V069 synthetic manifest retained homepage pricing-link status')",ws1,project);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,project,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws1,project);return true;});
        UUID fresh=seedV069Manifest(runtimeSource,ws1,project,config,principal,"positive");
        String sourceSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,clock_timestamp(),90,true)::text";
        var data=mapper.readTree(in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)));
        var snapshot=data.path("source");assertEquals("FRESH",snapshot.path("freshness").asText());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());assertEquals(39,data.path("receipt").path("checks").size());
        var retained=data.at("/receipt/checks/34");assertEquals(35,retained.path("ordinal").asInt());assertEquals("pricing",retained.path("checkId").asText());assertEquals("understand",retained.path("group").asText());assertEquals("info",retained.path("reportedStatus").asText());
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws2,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
        var observed=java.time.Instant.parse(snapshot.path("observationAt").asText());
        for(int days:List.of(30,1)){
            String ageSql="SELECT s6y_elmo_audit_manifest_source_data(?,?,?,'2026-12-23-v1',?,?,"+(days==30?90:1)+",false)#>>'{source,freshness}'";
            assertEquals("FRESH",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L),java.time.ZoneOffset.UTC))));
            assertEquals("STALE",in(ws1,()->runtime.queryForObject(ageSql,String.class,ws1,project,config,fresh,java.time.OffsetDateTime.ofInstant(observed.plusSeconds(days*86400L).plusNanos(1000),java.time.ZoneOffset.UTC))));
        }
        var selected=List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",fresh));
        var one=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26"),selected,90,List.of());
        assertEquals("stored-import-evaluator-v28",one.evaluatorRevision());
        var expected=mapper.readTree(in(ws1,()->runtime.queryForObject("SELECT s6ae_expected(p)::text FROM s6_stored_plan p WHERE id=?",String.class,one.planId())));
        for(String patch:List.of("{\"sources\":[]}","{\"rule_ids\":[\"M-70\"]}","{\"evaluator_revision\":\"stored-import-evaluator-v27\"}")){
            var wrong=assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject("SELECT s6ae_expected(jsonb_populate_record(p,?::jsonb))::text FROM s6_stored_plan p WHERE id=?",String.class,patch,one.planId())));
            assertTrue(wrong.getMostSpecificCause().getMessage().contains("S6ae authoritative plan binding"));
        }

        assertEquals(1,expected.path("matched").asInt());assertEquals(0,expected.path("omitted").asInt());assertEquals(1,expected.path("refs").size());assertEquals(35,expected.at("/refs/0/ordinal").asInt());
        var single=repo.launch(ws1,project,principal,one.planId(),one.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,single.runId())));
        var result=repo.rules(ws1,project,principal,single.runId()).getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS"),result.reasonCodes());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        var evidence=repo.evidence(ws1,project,principal,single.runId());assertEquals(1,evidence.size());assertEquals(35,evidence.getFirst().ordinal().intValue());assertEquals(List.of(evidence.getFirst().evidenceId()),result.evidenceIds());
        assertEquals(retained,mapper.valueToTree(evidence.getFirst()).path("elmoAuditManifestRow"));
        var baseMissing=List.of("ACTUAL_VISIBLE_PRICE_AND_TERMS","APPROVED_BUSINESS_REFERENCE","CONTACT_GUARANTEE_RETURN_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","MARKET_CURRENCY_OFFER_CONCORDANCE","PRICING_LINK_AND_DESTINATION_VERIFICATION","REPRESENTATIVE_PAGE_COVERAGE");
        assertEquals(baseMissing,result.missingSources());
        // Every nonempty subset of the five independent narrow rules, with and without S-01;
        // the empty narrow subset is lawful when S-01 is selected. Verify old outer dispatch too.
        var narrow=List.of("N-26","M-63","M-56","N-10","M-70");
        var ordinals=Map.of("N-26",35,"M-63",6,"M-56",28,"N-10",31,"M-70",24);
        for(int mask=0;mask<32;mask++)for(boolean inventory:List.of(false,true)){
            if(mask==0&&!inventory)continue;
            var ids=new ArrayList<String>();
            for(int bit=0;bit<5;bit++)if((mask&(1<<bit))!=0)ids.add(narrow.get(bit));
            if(inventory)ids.add("S-01");
            var p=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",ids,selected,90,List.of());
            String revision=ids.contains("N-26")?"v28":ids.contains("M-63")?"v27":ids.contains("M-56")?"v26":ids.contains("N-10")?"v25":ids.contains("M-70")?"v24":"v22";
            assertEquals("stored-import-evaluator-"+revision,p.evaluatorRevision(),ids.toString());
            var x=repo.launch(ws1,project,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
            var results=repo.rules(ws1,project,principal,x.runId());
            var union=repo.evidence(ws1,project,principal,x.runId());
            assertEquals(inventory?39:ids.size(),union.size(),ids.toString());
            assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
            assertEquals(ids.size(),results.size());
            var inventoryResult=results.stream().filter(r->r.ruleId().equals("S-01")).findFirst();
            if(inventory){
                assertEquals(39,inventoryResult.orElseThrow().matchedEvidenceCount());
                assertEquals(39,new HashSet<>(inventoryResult.orElseThrow().evidenceIds()).size());
                assertEquals(java.util.stream.IntStream.rangeClosed(1,39).boxed().toList(),inventoryResult.orElseThrow().evidenceIds().stream().map(id->union.stream().filter(e->e.evidenceId().equals(id)).findFirst().orElseThrow().ordinal()).toList());
            }else{
                assertEquals(new HashSet<>(ids.stream().map(ordinals::get).toList()),new HashSet<>(union.stream().map(e->e.ordinal()).toList()));
                assertTrue(inventoryResult.isEmpty());
            }
            for(var r:results){
                assertEquals("PARTIAL",r.verdict());assertEquals(0,r.omittedEvidenceCount());assertFalse(r.complete());
                if(!"S-01".equals(r.ruleId())){
                    assertEquals(1,r.matchedEvidenceCount());
                    int ordinal=ordinals.get(r.ruleId());
                    assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==ordinal).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                    if(inventory)assertEquals(List.of(inventoryResult.orElseThrow().evidenceIds().get(ordinal-1)),r.evidenceIds());
                }
            }
            assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,x.runId())));
        }
        var all=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","M-63","M-56","M-70","N-10","S-01"),selected,90,List.of());
        String key=UUID.randomUUID().toString();
        var run=repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,new StoredImportEvaluator()::evaluate);
        assertEquals(39,repo.evidence(ws1,project,principal,run.runId()).size());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        // Separate disposable project: exactly ten manifest previews at the unchanged
        // per-project quota. The primary project retains its original source and config.
        UUID variantProject=UUID.randomUUID(),variantConfig=UUID.randomUUID();
        in(ws1,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V069 synthetic status variants')",ws1,variantProject);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/fixture\"}')",ws1,variantProject,variantConfig);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",variantConfig,ws1,variantProject);return true;});
        for(String variant:List.of("zero-reach","zero-read","zero-understand","retimed-native-notchecked","pricing-warn","pricing-pass","pricing-fail","pricing-not-checked","pricing-info-only-understand","stale")){
            UUID id=seedV069Manifest(runtimeSource,ws1,variantProject,variantConfig,principal,variant);
            for(boolean inventory:List.of(false,true)){
                var ids=new ArrayList<>(narrow);if(inventory)ids.add("S-01");
                var p=repo.createPlan(ws1,variantProject,principal,variantConfig,"2026-12-23-v1",ids,List.of(new StoredImportRepository.SourceSelection("ELMO_AUDIT_MANIFEST_OWNER",id)),90,List.of());
                assertEquals("stored-import-evaluator-v28",p.evaluatorRevision());
                var x=repo.launch(ws1,variantProject,principal,p.planId(),p.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
                var outcomes=repo.rules(ws1,variantProject,principal,x.runId());
                int bc=Set.of("zero-reach","stale").contains(variant)?0:1;
                int mc=Set.of("zero-read","stale").contains(variant)?0:1;
                int nc=Set.of("zero-understand","retimed-native-notchecked","pricing-info-only-understand","stale").contains(variant)?0:1;
                int fc=nc;
                int pc=Set.of("zero-understand","retimed-native-notchecked","pricing-fail","pricing-not-checked","stale").contains(variant)?0:1;
                int sc=inventory&&Set.of("pricing-warn","pricing-pass","pricing-fail","pricing-not-checked").contains(variant)?39:0;
                var union=repo.evidence(ws1,variantProject,principal,x.runId());
                assertEquals(sc==39?39:bc+mc+nc+fc+pc,union.size(),variant);
                assertEquals(union.size(),new HashSet<>(union.stream().map(e->e.evidenceId()).toList()).size());
                var counts=Map.of("N-26",pc,"M-63",bc,"M-70",mc,"N-10",nc,"M-56",fc,"S-01",sc);
                if(sc==0){
                    var wanted=ids.stream().filter(rid->counts.get(rid)==1).map(ordinals::get).sorted().toList();
                    assertEquals(wanted,union.stream().map(e->e.ordinal()).sorted().toList(),variant);
                }
                for(var r:outcomes){
                    int count=counts.get(r.ruleId());assertEquals(count,r.matchedEvidenceCount(),variant+" "+r.ruleId());assertEquals(count>0?"PARTIAL":"NO_DATA",r.verdict());assertEquals(0,r.omittedEvidenceCount());
                    if("N-26".equals(r.ruleId())){
                        assertEquals(List.of(pc==1?"RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS":variant.equals("stale")?"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED":"NO_RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS"),r.reasonCodes(),variant);
                        var expectedMissing=new ArrayList<>(baseMissing);
                        if(pc==0)expectedMissing.add(variant.equals("stale")?"FRESH_COMPATIBLE_IMPORT":"RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS");
                        Collections.sort(expectedMissing);assertEquals(expectedMissing,r.missingSources(),variant);
                        assertEquals("COMPLETED",r.status());assertFalse(r.complete());assertEquals(Boolean.FALSE,r.authorizesMetricPass());
                        if(pc==1){
                            var ref=union.stream().filter(e->e.ordinal().intValue()==35).findFirst().orElseThrow();
                            String status=variant.equals("pricing-warn")?"warn":variant.equals("pricing-pass")?"pass":"info";
                            var row=mapper.valueToTree(ref).path("elmoAuditManifestRow");
                            assertEquals(status,row.path("reportedStatus").asText());assertEquals("pricing",row.path("checkId").asText());assertEquals("understand",row.path("group").asText());assertEquals(35,row.path("ordinal").asInt());assertEquals(4,row.size());
                        }
                    }
                    if(count==1)assertEquals(List.of(union.stream().filter(e->e.ordinal().intValue()==ordinals.get(r.ruleId())).findFirst().orElseThrow().evidenceId()),r.evidenceIds());
                    if(count==0)assertTrue(r.evidenceIds().isEmpty());
                }
                if("pricing-info-only-understand".equals(variant)){
                    assertEquals(List.of(6,24,35),union.stream().map(e->e.ordinal()).sorted().toList());
                    assertEquals("PARTIAL",outcomes.stream().filter(r->r.ruleId().equals("N-26")).findFirst().orElseThrow().verdict());
                    if(inventory)assertEquals(List.of("REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT"),outcomes.stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow().reasonCodes());
                }
                assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,variantProject,x.runId())));
            }
        }
        assertEquals(10,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_preview WHERE project_id=?",Integer.class,variantProject)));
        assertEquals(1,in(ws1,()->runtime.queryForObject("SELECT count(*)::int FROM s3_elmo_audit_manifest_preview WHERE project_id=?",Integer.class,project)));
        UUID journey=seedV064Journey(runtimeSource,ws1,project,config,principal,"fresh");
        var jsel=new StoredImportRepository.SourceSelection("CANONRY_AGENT_JOURNEY_OWNER",journey);
        var absent=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","M-63","M-56","N-10","M-70","S-02"),List.of(jsel),90,List.of());
        var absentRun=repo.launch(ws1,project,principal,absent.planId(),absent.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        for(String rid:List.of("N-26","M-63","M-56","N-10","M-70"))assertEquals(List.of("FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED"),repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals(rid)).findFirst().orElseThrow().reasonCodes());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,absentRun.runId())));

        var missingRule=repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals("N-26")).findFirst().orElseThrow();
        var missingKeys=new ArrayList<>(baseMissing);missingKeys.add("FRESH_COMPATIBLE_IMPORT");Collections.sort(missingKeys);
        assertEquals(missingKeys,missingRule.missingSources());assertEquals("NO_DATA",missingRule.verdict());
        assertEquals("COMPLETED",missingRule.status());assertFalse(missingRule.complete());assertEquals(Boolean.FALSE,missingRule.authorizesMetricPass());
        assertEquals(0,missingRule.matchedEvidenceCount());assertEquals(0,missingRule.omittedEvidenceCount());assertTrue(missingRule.evidenceIds().isEmpty());
        // Shared SOURCE_MISSING reason is not enough: a no-ref M-56 result shape must
        // not be substituted for the independent N-26 outcome.
        var foreignMissingRule=repo.rules(ws1,project,principal,absentRun.runId()).stream().filter(r->r.ruleId().equals("M-56")).findFirst().orElseThrow();
        assertEquals(missingRule.reasonCodes(),foreignMissingRule.reasonCodes());
        assertEquals("NO_DATA",foreignMissingRule.verdict());
        assertTrue(foreignMissingRule.evidenceIds().isEmpty());
        assertNotEquals(missingRule.missingSources(),foreignMissingRule.missingSources());
        var rawAdversarialPlans=new HashSet<UUID>();
        for(String forgery:List.of("FOREIGN_SHARED_REASON_SHAPE","FOREIGN_NON_EVALUATED_REASON")){
            // A stored plan can be consumed only once. Use a fresh otherwise-identical
            // plan so the raw run insertion does not reject before the forged result.
            var forgedPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","M-63","M-56","N-10","M-70","S-02"),List.of(jsel),90,List.of());
            assertNotEquals(absent.planId(),forgedPlan.planId());assertTrue(rawAdversarialPlans.add(forgedPlan.planId()));
            assertEquals("stored-import-evaluator-v28",forgedPlan.evaluatorRevision());
            String reasonJson=mapper.writeValueAsString("FOREIGN_NON_EVALUATED_REASON".equals(forgery)?List.of("NO_RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"):missingRule.reasonCodes());
            String missingJson=mapper.writeValueAsString("FOREIGN_SHARED_REASON_SHAPE".equals(forgery)?foreignMissingRule.missingSources():missingRule.missingSources());
            UUID forgedRun=UUID.randomUUID();
            var failure=assertThrows(DataAccessException.class,()->in(ws1,()->{
                assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,forgedPlan.planId(),principal,forgedPlan.planHash(),UUID.randomUUID().toString(),HASH));
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                    VALUES(?,?,?,'N-26','2026-12-23-v1','COMPLETED','NO_DATA',false,?::jsonb,?::jsonb,'[]',0,0)
                    """,ws1,project,forgedRun,reasonJson,missingJson);return true;
            }),forgery);
            assertEquals("P0001",state(failure),()->forgery+": "+failure.getMostSpecificCause().getMessage());
            assertTrue(failure.getMostSpecificCause().getMessage().contains("S6ae exact retained reported homepage pricing-link status"),()->forgery+": "+failure.getMostSpecificCause().getMessage());
        }

        var deep=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","M-63","M-56","N-10","M-70","S-02","S-01"),List.of(selected.getFirst(),jsel),90,List.of());
        var deepRun=repo.launch(ws1,project,principal,deep.planId(),deep.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals(43,repo.evidence(ws1,project,principal,deepRun.runId()).size());assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deepRun.runId())));
        UUID passages=seedV058Passages(runtimeSource,ws1,project,config,principal,"fresh");
        var psel=new StoredImportRepository.SourceSelection("ELMO_ARTICLE_PASSAGES_OWNER",passages);
        var deeper=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","M-63","M-56","N-10","M-70","S-02","S-01","F-06"),List.of(selected.getFirst(),jsel,psel),90,List.of());
        var deeperRun=repo.launch(ws1,project,principal,deeper.planId(),deeper.planHash(),UUID.randomUUID().toString(),new StoredImportEvaluator()::evaluate);
        assertEquals("PARTIAL",repo.rules(ws1,project,principal,deeperRun.runId()).stream().filter(r->r.ruleId().equals("F-06")).findFirst().orElseThrow().verdict());
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,deeperRun.runId())));
        String rawInsert="INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,'2026-12-23-v1',?,?::jsonb,?::jsonb,90,'[]',clock_timestamp(),?)";
        String mixed="[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"CANONRY_AGENT_JOURNEY_OWNER\",\"importId\":\""+journey+"\"}]";
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-26\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-26\",\"S-01\"]",mixed,HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-26\"]","[{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"},{\"source\":\"ELMO_AUDIT_MANIFEST_OWNER\",\"importId\":\""+fresh+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-26\"]","[{\"source\":\"GSC_PAGE_CSV\",\"importId\":\""+oldPageImport.importId()+"\"}]",HASH)));
        assertThrows(DataAccessException.class,()->in(ws1,()->runtime.update(rawInsert,ws1,project,UUID.randomUUID(),config,principal,"[\"N-26\"]","[]",HASH)));
        for(String forged:List.of("UNRETAINED_ORDINAL","WRONG_KIND","WRONG_SHA","GROUP","COUNT","PASS","FAIL","DUPLICATE","MISSING_REF","WRONG_REASON","WRONG_MISSING","OMITTED")){
            var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26"),selected,90,List.of());
            assertEquals("stored-import-evaluator-v28",rawPlan.evaluatorRevision());assertNotEquals(one.planId(),rawPlan.planId());assertTrue(rawAdversarialPlans.add(rawPlan.planId()));
            UUID rawRun=UUID.randomUUID();
            var failure=assertThrows(DataAccessException.class,()->in(ws1,()->{
                assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,rawRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH));
                runtime.update("""
                    INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                    SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,CASE WHEN ?='WRONG_SHA' THEN ? ELSE p.sources->0->>'normalizedSha256' END,CASE WHEN ?='WRONG_KIND' THEN 'HAR_IMAGE_RESPONSE_ROW' ELSE 'ELMO_AUDIT_MANIFEST_ROW' END,CASE WHEN ?='UNRETAINED_ORDINAL' THEN 34 ELSE (j->>'ordinal')::int END
                    FROM s6_stored_plan p CROSS JOIN LATERAL jsonb_array_elements(s6ae_expected(p)->'refs') j WHERE p.id=?
                    """,ws1,project,rawRun,fresh,forged,HASH,forged,forged,rawPlan.planId());
                runtime.update("""
                    INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups)
                    SELECT ?,?,?,'N-26','2026-12-23-v1','COMPLETED',CASE WHEN ?='PASS' THEN 'PASS' WHEN ?='FAIL' THEN 'FAIL' ELSE q->>'verdict' END,false,CASE WHEN ?='WRONG_REASON' THEN '["RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"]'::jsonb ELSE q->'reasonCodes' END,CASE WHEN ?='WRONG_MISSING' THEN '[]'::jsonb ELSE q->'missingSources' END,
                     (SELECT CASE WHEN ?='DUPLICATE' THEN jsonb_agg(e.id)||jsonb_agg(e.id) WHEN ?='MISSING_REF' THEN '[]'::jsonb ELSE jsonb_agg(e.id) END FROM s6_stored_evidence e WHERE e.run_id=?),
                     (q->>'matched')::int+CASE WHEN ?='COUNT' THEN 1 ELSE 0 END,(q->>'omitted')::int+CASE WHEN ? IN ('COUNT','OMITTED') THEN 1 ELSE 0 END,CASE WHEN ?='GROUP' THEN '[]'::jsonb ELSE NULL END
                     FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ae_expected(p) AS q) x WHERE p.id=?
                    """,ws1,project,rawRun,forged,forged,forged,forged,forged,forged,rawRun,forged,forged,forged,rawPlan.planId());return true;
            }),forged);
            String diagnostic=switch(forged){
                case "UNRETAINED_ORDINAL" -> "S6ae invalid exact rule union ordinal";
                case "WRONG_KIND" -> "S6ae invalid manifest evidence";
                case "WRONG_SHA" -> "S6 unbound evidence";
                case "DUPLICATE","MISSING_REF","OMITTED" -> "S6 invalid result shape";
                default -> "S6ae exact retained reported homepage pricing-link status";
            };
            assertEquals("P0001",state(failure),()->forged+": "+failure.getMostSpecificCause().getMessage());
            assertTrue(failure.getMostSpecificCause().getMessage().contains(diagnostic),()->forged+": "+failure.getMostSpecificCause().getMessage());
        }
        for(int ordinal:List.of(34,36,6,24,28,31)){
            var cross=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26","S-01"),selected,90,List.of());
            assertNotEquals(all.planId(),cross.planId());assertTrue(rawAdversarialPlans.add(cross.planId()));assertEquals("stored-import-evaluator-v28",cross.evaluatorRevision());
        UUID forgedRun=UUID.randomUUID();
        var crossForgery=assertThrows(DataAccessException.class,()->in(ws1,()->{
            assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,forgedRun,cross.planId(),principal,cross.planHash(),UUID.randomUUID().toString(),HASH));
            runtime.update("""
                INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal)
                SELECT ?,?,?,gen_random_uuid(),'ELMO_AUDIT_MANIFEST_OWNER',?,p.sources->0->>'normalizedSha256','ELMO_AUDIT_MANIFEST_ROW',? FROM s6_stored_plan p WHERE p.id=?
                """,ws1,project,forgedRun,fresh,ordinal,cross.planId());
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'N-26','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 (SELECT jsonb_agg(e.id) FROM s6_stored_evidence e WHERE e.run_id=?),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ae_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,forgedRun,forgedRun,cross.planId());return true;
        }));
        assertEquals("P0001",state(crossForgery));assertTrue(crossForgery.getMostSpecificCause().getMessage().contains("S6ae exact retained reported homepage pricing-link status"),()->crossForgery.getMostSpecificCause().getMessage());
        }
        // Existing valid evidence UUID from a different run cannot satisfy this run's N-26 proof.
        var rawPlan=repo.createPlan(ws1,project,principal,config,"2026-12-23-v1",List.of("N-26"),selected,90,List.of());
        assertNotEquals(one.planId(),rawPlan.planId());assertTrue(rawAdversarialPlans.add(rawPlan.planId()));assertEquals("stored-import-evaluator-v28",rawPlan.evaluatorRevision());
        UUID foreignRun=UUID.randomUUID();var foreignEvidence=evidence.getFirst().evidenceId();
        var foreign=assertThrows(DataAccessException.class,()->in(ws1,()->{
            assertEquals(1,runtime.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws1,project,foreignRun,rawPlan.planId(),principal,rawPlan.planHash(),UUID.randomUUID().toString(),HASH));
            runtime.update("""
                INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count)
                SELECT ?,?,?,'N-26','2026-12-23-v1','COMPLETED',q->>'verdict',false,q->'reasonCodes',q->'missingSources',
                 jsonb_build_array(?::uuid),(q->>'matched')::int,(q->>'omitted')::int
                 FROM s6_stored_plan p CROSS JOIN LATERAL (SELECT s6ae_expected(p) AS q) x WHERE p.id=?
                """,ws1,project,foreignRun,foreignEvidence,rawPlan.planId());return true;
        }));
        assertEquals("P0001",state(foreign));assertTrue(foreign.getMostSpecificCause().getMessage().contains("S6ae exact retained reported homepage pricing-link status"),()->foreign.getMostSpecificCause().getMessage());
        UUID rotated=UUID.randomUUID();in(ws1,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws1,project,rotated);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",rotated,ws1,project);return true;});
        assertTrue(in(ws1,()->runtime.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws1,project,run.runId())));
        assertEquals(run,repo.launch(ws1,project,principal,all.planId(),all.planHash(),key,(a,d)->{throw new AssertionError("V28 exact replay must not reevaluate");}));
        assertEquals("P0002",state(assertThrows(DataAccessException.class,()->in(ws1,()->runtime.queryForObject(sourceSql,String.class,ws1,project,config,fresh)))));
    }



}
