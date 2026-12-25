package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParserTest;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual importer -> V12 stored plan/run/evidence across restricted local PostgreSQL; synthetic typed browser report only. */
class StoredImportCrossPageWorkflowPostgresTest {
    private static final String PW="cross-page-stored-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private BrowserComparisonImportRepository repo;
    @BeforeEach void setup()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        String stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString());
        migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        provision(ws,OWNER,"OWNER");provision(ws,VIEWER,"VIEWER");provision(ws,OTHER,"OWNER");provision(ws2,OWNER,"OWNER");
        var runtime=source(stage,"adops_runtime",PW);db=new JdbcTemplate(runtime);tm=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(tm);
        new StagingDatabaseRoleGuard(db).verify();
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Browser comparison fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new BrowserComparisonImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void v12OnlyAndMixedRulesShareV041EvidenceAndPreserveRecordedV11History()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);
        var receipt=report(Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS),"a".repeat(64));
        var preview=repo.preview(ws,p,OWNER,cfg,ORIGIN,receipt);var commit=repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());
        List<String> oldRules=List.of("M-18","M-19","M-25"),newRules=List.of("M-18","M-19","M-23","M-25");
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,request(cfg,commit.importId(),List.of("M-23","M-X7"))));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(cfg,preview.previewId(),List.of("M-23"))));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,request(cfg,commit.importId(),List.of("M-23"))));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,request(cfg,commit.importId(),List.of("M-23"))));
        var oldPlan=service.create(ws,p,OWNER,request(cfg,commit.importId(),oldRules));
        assertEquals(StoredImportEvaluator.REVISION_V11,oldPlan.evaluatorRevision());
        var oldRun=service.launch(ws,p,OWNER,key(),launch(oldPlan));var oldResults=service.rules(ws,p,VIEWER,oldRun.runId()).items();
        var oldEvidence=service.evidence(ws,p,VIEWER,oldRun.runId()).items();
        var plan=service.create(ws,p,OWNER,request(cfg,commit.importId(),newRules));
        assertEquals(StoredImportEvaluator.REVISION_V12,plan.evaluatorRevision());assertEquals(new HashSet<>(newRules),new HashSet<>(plan.supportedRuleIds()));
        var source=json.valueToTree(plan).path("sources").get(0);assertEquals(13,source.size());assertEquals(48,source.path("receipt").size());assertFalse(source.path("receipt").has("groups"));
        assertEquals(receipt.normalizedSha256(),source.path("normalizedSha256").asText());assertEquals("FRESH",source.path("freshness").asText());
        String idem=key();var run=service.launch(ws,p,OWNER,idem,launch(plan));
        assertEquals(StoredImportEvaluator.REVISION_V12,run.evaluatorRevision());assertEquals(4,run.verdictCounts().get("PARTIAL").intValue());
        assertEquals(0,run.informative());assertNull(run.quality());
        var result=service.rules(ws,p,VIEWER,run.runId()).items();var evidence=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals(8,evidence.size());assertEquals(8,oldEvidence.size());
        var byRule=new TreeMap<String,StoredImportRepository.RuleView>();result.forEach(r->byRule.put(r.ruleId(),r));
        var cross=byRule.get("M-23");assertEquals(11,json.valueToTree(cross).size());assertEquals("PARTIAL",cross.verdict());assertEquals(Boolean.FALSE,cross.authorizesMetricPass());
        assertEquals(List.of("OWNER_DECLARED_EQUAL_MAIN_TEXT_FINGERPRINT_CANDIDATE"),cross.reasonCodes());
        assertEquals(2,cross.matchedEvidenceCount());assertEquals(0,cross.omittedEvidenceCount());assertEquals(1,cross.browserWitnessGroups().size());
        var group=(BrowserComparisonStoredEvaluator.CrossPageMainTextEqualView)cross.browserWitnessGroups().getFirst();assertEquals(8,json.valueToTree(group).size());
        assertEquals(1,group.leftGroupOrdinal());assertEquals(2,group.rightGroupOrdinal());assertEquals(1,group.leftProfileOrdinal());assertEquals(1,group.rightProfileOrdinal());
        assertEquals(10,group.codePointCount());assertEquals(List.of(group.leftEvidenceId(),group.rightEvidenceId()),cross.evidenceIds());
        assertTrue(byRule.get("M-19").evidenceIds().containsAll(cross.evidenceIds()));assertTrue(byRule.get("M-25").evidenceIds().containsAll(cross.evidenceIds()));
        for(var prior:oldResults)assertEquals(normalizeLinks(prior,oldEvidence),normalizeLinks(byRule.get(prior.ruleId()),evidence));
        assertFalse(json.writeValueAsString(List.of(plan,result,evidence)).contains("example.com"));
        var only=service.create(ws,p,OWNER,request(cfg,commit.importId(),List.of("M-23")));var onlyRun=service.launch(ws,p,OWNER,key(),launch(only));
        var onlyResult=service.rules(ws,p,VIEWER,onlyRun.runId()).items().getFirst();var onlyEvidence=service.evidence(ws,p,VIEWER,onlyRun.runId()).items();
        assertEquals(2,onlyEvidence.size());assertEquals(normalizeLinks(cross,evidence),normalizeLinks(onlyResult,onlyEvidence));
        UUID legacy=gsc();var missing=service.create(ws,p,OWNER,legacyRequest(legacy,List.of("M-23")));var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));
        assertEquals(StoredImportEvaluator.REVISION_V12,missing.evaluatorRevision());assertEquals(List.of(BrowserComparisonStoredEvaluator.SOURCE_MISSING),service.rules(ws,p,VIEWER,missingRun.runId()).items().getFirst().reasonCodes());
        assertEquals(0,service.evidence(ws,p,VIEWER,missingRun.runId()).total());
        var legacyPlan=service.create(ws,p,OWNER,legacyRequest(legacy,List.of("M-X7")));var legacyRun=service.launch(ws,p,OWNER,key(),launch(legacyPlan));
        var mixed=request(cfg,commit.importId(),List.of("M-23","M-X7"));((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source","GSC_PAGE_CSV").put("importId",legacy.toString());
        var mixedPlan=service.create(ws,p,OWNER,mixed);var mixedRun=service.launch(ws,p,OWNER,key(),launch(mixedPlan));
        var legacyExpected=service.rules(ws,p,VIEWER,legacyRun.runId()).items().getFirst();var legacyActual=service.rules(ws,p,VIEWER,mixedRun.runId()).items().stream().filter(x->x.ruleId().equals("M-X7")).findFirst().orElseThrow();
        var priorNode=(ObjectNode)json.valueToTree(legacyExpected);var actualNode=(ObjectNode)json.valueToTree(legacyActual);priorNode.remove("evidenceIds");actualNode.remove("evidenceIds");assertEquals(priorNode,actualNode);
        assertNull(legacyActual.browserWitnessGroups());
        var staleReceipt=report(Instant.now().minus(Duration.ofDays(31)).truncatedTo(ChronoUnit.MICROS),"b".repeat(64));
        var stalePreview=repo.preview(ws,p,OWNER,cfg,ORIGIN,staleReceipt);
        var staleImport=repo.confirm(ws,p,OWNER,stalePreview.previewId(),stalePreview.previewHash(),key());
        var stalePlan=service.create(ws,p,OWNER,request(cfg,staleImport.importId(),List.of("M-23")));
        assertEquals("STALE",json.valueToTree(stalePlan).path("sources").get(0).path("freshness").asText());
        var staleRun=service.launch(ws,p,OWNER,key(),launch(stalePlan));
        assertEquals(List.of(BrowserComparisonStoredEvaluator.SOURCE_MISSING),service.rules(ws,p,VIEWER,staleRun.runId()).items().getFirst().reasonCodes());
        assertEquals(0,service.evidence(ws,p,VIEWER,staleRun.runId()).total());
        var pending=service.create(ws,p,OWNER,request(cfg,commit.importId(),List.of("M-23")));
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(oldResults,service.rules(ws,p,VIEWER,oldRun.runId()).items());assertEquals(oldEvidence,service.evidence(ws,p,VIEWER,oldRun.runId()).items());
        assertEquals(result,service.rules(ws,p,VIEWER,run.runId()).items());assertEquals(evidence,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));assertEquals(run,service.get(ws,p,VIEWER,run.runId()));
    }
    private ObjectNode normalizeLinks(StoredImportRepository.RuleView rule,List<StoredImportService.EvidenceView> evidence){
        var ids=new HashMap<UUID,Integer>();for(var e:evidence)ids.put(e.evidenceId(),e.ordinal());
        var node=(ObjectNode)json.valueToTree(rule);var links=(com.fasterxml.jackson.databind.node.ArrayNode)node.get("evidenceIds");
        for(int i=0;i<links.size();i++)links.set(i,com.fasterxml.jackson.databind.node.IntNode.valueOf(ids.get(UUID.fromString(links.get(i).asText()))));
        for(JsonNode group:node.get("browserWitnessGroups"))for(String key:List.of("evidenceId","desktopEvidenceId","mobileEvidenceId","jsOffEvidenceId","jsOnEvidenceId","leftEvidenceId","rightEvidenceId"))
            if(group.has(key))((ObjectNode)group).put(key,ids.get(UUID.fromString(group.get(key).asText())));
        return node;
    }
    private BrowserComparisonReportParser.Receipt report(Instant captured,String run)throws Exception{
        String stamp=BrowserComparisonReportParser.timestamp(captured);
        String raw=new String(BrowserComparisonReportParserTest.fixtureBytes(),StandardCharsets.UTF_8).replace("https://audit.example.com/",ORIGIN+"/fixture-page").replace("2026-01-01T00:00:00Z",stamp);
        ObjectNode n=(ObjectNode)json.readTree(raw);n.put("runSha256",run);
        // Both mobile pairs differ, and both actual mobile widths overflow.
        ObjectNode mobile=(ObjectNode)n.path("groups").get(0).path("profiles").get(2);
        mobile.put("documentScrollWidthCssPx",392);((ObjectNode)mobile.get("title")).put("sha256","8".repeat(64));
        var groups=(com.fasterxml.jackson.databind.node.ArrayNode)n.get("groups");
        var second=(ObjectNode)groups.get(0).deepCopy();String url=ORIGIN+"/fixture-second";second.put("targetUrl",url);
        for(JsonNode profile:second.get("profiles"))((ObjectNode)profile).put("finalUrl",url);
        groups.add(second);
        return BrowserComparisonReportParser.parse(new BrowserComparisonReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),json.writeValueAsBytes(n));
    }
    private ObjectNode request(UUID config,UUID source,List<String> rules){
        var n=json.createObjectNode().put("configVersionId",config.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",90);
        var ids=n.putArray("ruleIds");rules.forEach(ids::add);n.putArray("importantUrlSha256");n.putArray("sourceImports").addObject().put("source",BrowserComparisonStoredEvaluator.SOURCE).put("importId",source.toString());return n;
    }
    private ObjectNode legacyRequest(UUID source,List<String> rules){var n=request(cfg,source,rules);((ObjectNode)n.path("sourceImports").get(0)).put("source","GSC_PAGE_CSV");return n;}
    private ObjectNode launch(StoredImportService.PlanView p){return json.createObjectNode().put("planId",p.planId().toString()).put("planHash",p.planHash());}
    private UUID gsc()throws Exception{
        var service=new GscPageImportService(new OwnershipAccess(db),new GscPageImportRepository(db,json,tm),db,tm);
        LocalDate today=LocalDate.now(ZoneId.of("America/Los_Angeles"));
        var n=json.createObjectNode().put("configVersionId",cfg.toString()).put("property",ORIGIN+"/").put("searchType","WEB").put("scope","OVERALL")
            .put("startDate",today.minusDays(10).toString()).put("endDate",today.minusDays(3).toString()).putNull("country").putNull("device").putNull("pageEquals")
            .put("ownerDeclaredFinal",true).put("confirmOnlyDeclaredFilters",true).put("locale","EN").put("delimiter","COMMA").put("decimalSeparator","DOT").put("ctrFormat","PERCENT_SUFFIX")
            .put("fileBase64",Base64.getEncoder().encodeToString("Top pages,Clicks,Impressions,CTR,Position\nhttps://example.com/a,5,100,5%,7\n".getBytes(StandardCharsets.UTF_8)));
        n.putObject("columnMap").put("page",0).put("clicks",1).put("impressions",2).put("ctr",3).put("position",4);
        var pre=service.preview(ws,p,OWNER,body(n));var confirm=json.createObjectNode().put("previewId",pre.previewId().toString()).put("previewHash",pre.previewHash()).put("confirmOwnerUpload",true);
        return service.confirm(ws,p,OWNER,key(),body(confirm)).importId();
    }
    private org.springframework.mock.web.MockHttpServletRequest body(JsonNode n)throws Exception{var request=new org.springframework.mock.web.MockHttpServletRequest();request.setMethod("POST");request.setContentType("application/json");request.setContent(json.writeValueAsBytes(n));return request;}
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(StoredImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Browser comparison fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
