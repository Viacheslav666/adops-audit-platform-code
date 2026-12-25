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
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;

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

/** Actual importer -> V8 stored plan/run/evidence across restricted local PostgreSQL; synthetic saved report only. */
class StoredImportLighthouseWorkflowPostgresTest {
    private static final String PW="lighthouse-owner-fixture-only",CATALOG="2026-12-23-v1",DOMAIN="example.com";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private LighthouseReportImportRepository repo;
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
        scoped(ws,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Lighthouse fixture')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;});
        repo=new LighthouseReportImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}

    @Test void exactStoredWorkflowAndFrozenHistory()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);
        var receipt=parse(cfg,rawReport(false,false));var preview=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt);
        var commit=repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());
        List<String> rules=List.of("M-05","M-13","M-14","M-17","S-04");
        var plan=service.create(ws,p,OWNER,request(cfg,commit.importId(),rules,90));
        assertEquals(StoredImportEvaluator.REVISION_V8,plan.evaluatorRevision());assertEquals(rules,plan.supportedRuleIds());assertTrue(plan.unsupportedRuleIds().isEmpty());
        var source=json.valueToTree(plan).path("sources").get(0);
        Set<String> expected=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256","rawFileSha256","rawFileBytes","formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass");
        assertEquals(expected,fields(source));assertEquals(receipt.normalizedSha256(),source.path("normalizedSha256").asText());
        assertEquals(LighthouseStoredEvaluator.declarationSha(receipt),source.path("bindingRevision").asText());
        assertEquals(receipt.observedAt(),Instant.parse(source.path("observationAt").asText()));assertEquals("FRESH",source.path("freshness").asText());
        var rawSource=scoped(ws,()->db.queryForObject("SELECT sources::text FROM s6_stored_plan WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,plan.planId()));
        var sqlSnapshot=json.readTree(rawSource).get(0);
        assertEquals(expected,fields(sqlSnapshot));assertEquals(LighthouseStoredReceiptDecoder.snapshot(sqlSnapshot),LighthouseStoredReceiptDecoder.snapshot(source)); // Same exact frozen typed projection; UTC fractions may be formatted differently.
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(cfg,preview.previewId(),rules,90)));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(cfg,UUID.randomUUID(),rules,90)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,request(cfg,commit.importId(),rules,90)));

        String idem=key();var launch=launch(plan);var run=service.launch(ws,p,OWNER,idem,launch);
        assertEquals(StoredImportEvaluator.REVISION_V8,run.evaluatorRevision());assertEquals(5,run.selected());
        assertEquals(0,run.informative());assertEquals(0,run.coverage().numerator());assertNull(run.quality());
        var results=service.rules(ws,p,VIEWER,run.runId()).items();assertEquals(5,results.size());
        var byRule=new TreeMap<String,StoredImportRepository.RuleView>();results.forEach(x->byRule.put(x.ruleId(),x));
        assertEquals("NO_DATA",byRule.get("M-05").verdict());assertNull(byRule.get("M-05").authorizesMetricPass());
        assertEquals("PARTIAL",byRule.get("M-13").verdict());assertEquals(100,byRule.get("M-13").matchedEvidenceCount());
        assertEquals("NO_DATA",byRule.get("M-14").verdict());assertTrue(byRule.get("M-14").evidenceIds().isEmpty());
        assertEquals("PARTIAL",byRule.get("M-17").verdict());assertEquals("PARTIAL",byRule.get("S-04").verdict());assertEquals(3,byRule.get("S-04").matchedEvidenceCount());
        for(String id:LighthouseStoredEvaluator.SUPPORTED){
            var row=byRule.get(id);assertFalse(row.complete());assertEquals(Boolean.FALSE,row.authorizesMetricPass());assertEquals(0,row.omittedEvidenceCount());
            assertNull(row.witnessGroups());assertNull(row.jointWitnessGroups());
        }
        var evidence=service.evidence(ws,p,VIEWER,run.runId()).items();assertEquals(104,evidence.size());
        var byEvidence=new HashMap<UUID,StoredImportService.EvidenceView>();evidence.forEach(x->byEvidence.put(x.evidenceId(),x));
        var js=byRule.get("M-13").evidenceIds().stream().map(byEvidence::get).toList();
        assertEquals(3,js.getFirst().ordinal().intValue());assertEquals(102,js.getLast().ordinal().intValue());
        assertEquals(3,js.getFirst().lighthouseResource().ordinal());assertEquals(js.getFirst().lighthouseResource().resourceUrlSha256(),js.get(1).lighthouseResource().resourceUrlSha256());
        var image=byEvidence.get(byRule.get("M-17").evidenceIds().getFirst());assertEquals(1001,image.ordinal().intValue());assertEquals(1,image.lighthouseResource().ordinal());
        var audits=byRule.get("S-04").evidenceIds().stream().map(byEvidence::get).toList();assertEquals(List.of(1,2,3),audits.stream().map(StoredImportService.EvidenceView::ordinal).toList());
        assertEquals(0,audits.get(1).lighthouseAudit().retainedItemCount().intValue());
        for(var e:evidence){
            assertEquals("OWNER_UPLOADED_UNVERIFIED",e.sourceTrust());assertEquals(receipt.normalizedSha256(),e.normalizedSha256());
            assertEquals(commit.importId(),e.importId());assertNull(e.analyticsRow());assertNull(e.graphRow());assertNull(e.jointRow());assertTrue((e.lighthouseResource()==null)^(e.lighthouseAudit()==null));
        }
        String masked=json.writeValueAsString(List.of(plan,results,evidence));
        for(String raw:List.of("private-page","private-resource","private-image","private-screenshot","private-inline"))assertFalse(masked.contains(raw));

        // Measured-empty and stale receipts are distinct, not successful resource diagnoses.
        var empty=repo.preview(ws,p,OWNER,cfg,DOMAIN,parse(cfg,rawReport(true,false)));
        var emptyImport=repo.confirm(ws,p,OWNER,empty.previewId(),empty.previewHash(),key());
        var emptyPlan=service.create(ws,p,OWNER,request(cfg,emptyImport.importId(),rules,90));var emptyRun=service.launch(ws,p,OWNER,key(),launch(emptyPlan));
        assertEquals(3,service.evidence(ws,p,VIEWER,emptyRun.runId()).total()); // exact three measured metadata witnesses, no fake resource.
        assertEquals("NO_DATA",service.rules(ws,p,VIEWER,emptyRun.runId()).items().stream().filter(x->x.ruleId().equals("M-13")).findFirst().orElseThrow().verdict());
        var stale=repo.preview(ws,p,OWNER,cfg,DOMAIN,parse(cfg,rawReport(true,true)));
        var staleImport=repo.confirm(ws,p,OWNER,stale.previewId(),stale.previewHash(),key());
        var stalePlan=service.create(ws,p,OWNER,request(cfg,staleImport.importId(),rules,1));var staleRun=service.launch(ws,p,OWNER,key(),launch(stalePlan));
        assertEquals("STALE",json.valueToTree(stalePlan).path("sources").get(0).path("freshness").asText());
        assertEquals(0,service.evidence(ws,p,VIEWER,staleRun.runId()).total());
        var pending=service.create(ws,p,OWNER,request(cfg,commit.importId(),rules,90));

        // Current scope becomes a different config. Exact same-key replay still returns old run;
        // new launches fail stale, but verified frozen source/evidence remain visible for members.
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run.runId(),service.launch(ws,p,OWNER,idem,launch).runId());
        assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(next,commit.importId(),rules,90)));
        assertEquals(source,json.valueToTree(service.getPlan(ws,p,VIEWER,plan.planId())).path("sources").get(0));
        assertEquals(evidence,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(3,service.history(ws,p,VIEWER).total());
        assertCode(404,"PROJECT_NOT_FOUND",()->service.evidence(ws2,p,OWNER,run.runId()));
    }
    private ObjectNode request(UUID config,UUID imported,List<String> rules,int age){
        var n=json.createObjectNode().put("configVersionId",config.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",age);
        var ids=n.putArray("ruleIds");rules.forEach(ids::add);n.putArray("importantUrlSha256");
        n.putArray("sourceImports").addObject().put("source",LighthouseStoredEvaluator.SOURCE).put("importId",imported.toString());
        return n;
    }
    private ObjectNode launch(StoredImportService.PlanView p){return json.createObjectNode().put("planId",p.planId().toString()).put("planHash",p.planHash());}
    private static Set<String> fields(JsonNode node){var s=new HashSet<String>();node.fieldNames().forEachRemaining(s::add);return s;}
    private static void assertCode(int status,String code,Runnable work){var e=assertThrows(StoredImportRepository.Problem.class,work::run);assertEquals(status,e.status());assertEquals(code,e.code());}

    private byte[] rawReport(boolean empty,boolean stale){
        String page="https://example.com/private-page?b=1&a=2";
        ObjectNode file=json.createObjectNode().put("lighthouseVersion","12.8.2").put("gatherMode","navigation")
            .put("requestedUrl",page).put("mainDocumentUrl",page).put("finalDisplayedUrl",page).put("finalUrl",page)
            .put("fetchTime",Instant.now().minusSeconds(stale?8*86400:1).truncatedTo(ChronoUnit.MICROS).toString()).put("privateNativeField","private-screenshot");
        file.putArray("runWarnings");file.putNull("runtimeError");
        var settings=file.putObject("configSettings").put("formFactor","mobile");
        settings.putObject("screenEmulation").put("disabled",false).put("mobile",true).put("width",412).put("height",823).put("deviceScaleFactor",1.75);
        ObjectNode audits=file.putObject("audits");
        var js=audits.putObject("unused-javascript").put("id","unused-javascript").put("scoreDisplayMode","metricSavings").put("score",0.5);
        var items=js.putObject("details").put("type","opportunity").putArray("items");
        if(!empty){
        items.addObject().put("url","private-inline-css").put("totalBytes",1000).put("wastedBytes",100);
        items.addObject().put("url","https://cdn.example.net/private-resource-zero").put("totalBytes",1000).put("wastedBytes",0);
        for(int i=0;i<105;i++)items.addObject().put("url","https://cdn.example.net/private-resource.js?q=1").put("totalBytes",1000).put("wastedBytes",100);
        }
        var css=audits.putObject("unused-css-rules").put("id","unused-css-rules").put("scoreDisplayMode","metricSavings").put("score",1);
        css.putObject("details").put("type","opportunity").putArray("items");
        var image=audits.putObject("uses-responsive-images").put("id","uses-responsive-images").put("scoreDisplayMode","metricSavings").put("score",0.5);
        var images=image.putObject("details").put("type","opportunity").putArray("items");
        if(!empty)images.addObject().put("url","https://cdn.example.net/private-image.png").put("totalBytes",2000).put("wastedBytes",200);
        return file.toString().getBytes(StandardCharsets.UTF_8);
    }
    private Receipt parse(UUID config,byte[] raw){return new LighthouseNativeReportParser(new Binding(ws,p,config,CATALOG,DOMAIN),Clock.systemUTC()).parse(new Metadata(DeclaredOrigin.NATIVE_LOCAL,true),raw);}
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Lighthouse fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
