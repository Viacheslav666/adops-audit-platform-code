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
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParserTest;
import ru.adops.app.connector.har.HarImageResponseReportParser;
import ru.adops.app.connector.har.HarImageResponseReportParserTest;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParserTest;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest;
import ru.adops.app.connector.browser.BrowserComparisonReportParserTest;
import ru.adops.app.connector.canonry.CanonryConnector;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.net.URI;
import java.security.MessageDigest;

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

/** Actual restricted PostgreSQL storage, synthetic Canonry lab replies and offline owner browser report only; no provider/network. */
class StoredImportElmoAuditManifestWorkflowPostgresTest {
    private static final String PW="elmo-audit-manifest-workflow-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private BrowserComparisonImportRepository repo;private byte[] shiftedWarnNative;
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Elmo audit manifest workflow fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new BrowserComparisonImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void actualV22ManifestDirectMixedResidualAndFrozenReplay()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);List<String> rules=List.of("S-01");
        UUID stale=manifestImport(manifestFixture("stale")),saved=manifestImport(manifestFixture("positive"));
        UUID zeroReach=manifestImport(manifestFixture("zero-reach")),zeroRead=manifestImport(manifestFixture("zero-read")),zeroUnderstand=manifestImport(manifestFixture("zero-understand"));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(rules,null,saved)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(rules,null,saved)));
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,manifestRequest(List.of("S-01","F-06"),null,saved)));
        var invalidOld=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(List.of("F-06"),null,saved)));assertEquals(400,invalidOld.status.value());assertEquals("INVALID_REQUEST",invalidOld.code);
        var plan=service.create(ws,p,OWNER,manifestRequest(rules,null,saved));assertEquals(StoredImportEvaluator.REVISION_V22,plan.evaluatorRevision());assertEquals(rules,plan.supportedRuleIds());
        var snapshot=json.valueToTree(plan).path("sources").get(0);assertEquals(15,snapshot.size());assertEquals(28,snapshot.path("receiptSummary").size());
        assertFalse(snapshot.has("proof"));assertFalse(snapshot.path("receiptSummary").has("checks"));assertFalse(snapshot.path("receiptSummary").has("pages"));assertEquals("FRESH",snapshot.path("freshness").asText());
        assertEquals(snapshot.path("receiptSummary").path("auditedAt"),snapshot.path("observationAt"));assertFalse(snapshot.path("populationCoverageKnown").asBoolean());assertFalse(snapshot.path("authorizesMetricPass").asBoolean());assertEquals("OWNER_DECLARED_REPORT_END",snapshot.path("ageBasis").asText());
        String idem=key();var run=service.launch(ws,p,OWNER,idem,launch(plan));assertEquals(StoredImportEvaluator.REVISION_V22,run.evaluatorRevision());
        var results=service.rules(ws,p,VIEWER,run.runId()).items();var result=results.getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",result.verdict());assertEquals("COMPLETED",result.status());assertFalse(result.complete());assertEquals(Boolean.FALSE,result.authorizesMetricPass());
        assertEquals(List.of("RETAINED_ELMO_AUDIT_STATUS_MANIFEST"),result.reasonCodes());
        assertEquals(List.of("ACTUAL_AUDIT_EXECUTION","CROSS_TOOL_CONCORDANCE","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_AUDIT_COVERAGE"),result.missingSources());
        assertEquals(39,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertEquals(java.util.stream.IntStream.rangeClosed(1,39).boxed().toList(),rows.stream().map(StoredImportService.EvidenceView::ordinal).toList());
        assertEquals(rows.stream().map(StoredImportService.EvidenceView::evidenceId).toList(),result.evidenceIds());assertNull(result.serpWitnessGroups());assertEquals(10,json.valueToTree(result).size());
        for(var row:rows){assertEquals(8,json.valueToTree(row).size());assertEquals(4,json.valueToTree(row.elmoAuditManifestRow()).size());assertEquals(row.ordinal().intValue(),row.elmoAuditManifestRow().ordinal());assertEquals("OWNER_UPLOADED_UNVERIFIED",row.sourceTrust());assertEquals(saved,row.importId());assertEquals(snapshot.path("normalizedSha256").asText(),row.normalizedSha256());}
        assertEquals("robots-valid",rows.getFirst().elmoAuditManifestRow().checkId());assertEquals("schema-feeds",rows.getLast().elmoAuditManifestRow().checkId());
        assertTrue(rows.stream().anyMatch(r->r.elmoAuditManifestRow().reportedStatus().equals("info")));assertTrue(rows.stream().anyMatch(r->r.elmoAuditManifestRow().reportedStatus().equals("not_checked")));
        String wire=json.writeValueAsString(List.of(plan,results,rows));for(String secret:List.of("example.com","previewHash","requestSha256","userAgent"))assertFalse(wire.contains(secret));
        UUID video=videoImport(videoFixture("positive")),passages=passagesImport(shiftedPassages("warn")),readiness=readinessImport(shiftedReadiness("warn")),traffic=trafficImport(shiftedTraffic(true)),har=harImport(shiftedWriter(true)),delivery=deliveryImport(deliveryFixture(Instant.now().minusSeconds(120),true));
        UUID c=canonry("v21run1",Instant.now().minusSeconds(120),"8.2.0"),browser=browserImport(),serp=serpImport(positionFixture(Instant.now().minusSeconds(120),false,true));
        List<String> oldRules=List.of("M-68","F-06","M-66","M-65","M-07","M-X8","S-12","N-44","N-45","N-46","M-12","M-76","M-23");
        var priorReq=passagesRequest(oldRules,c,browser,serp,delivery,har,traffic,readiness,passages);((com.fasterxml.jackson.databind.node.ArrayNode)priorReq.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var prior=service.create(ws,p,OWNER,priorReq);var priorRun=service.launch(ws,p,OWNER,key(),launch(prior));assertEquals(StoredImportEvaluator.REVISION_V21,prior.evaluatorRevision());
        var priorResults=service.rules(ws,p,VIEWER,priorRun.runId()).items();var priorRows=service.evidence(ws,p,VIEWER,priorRun.runId()).items();
        var all=new ArrayList<>(oldRules);all.add("S-01");var mixedRequest=passagesRequest(all,c,browser,serp,delivery,har,traffic,readiness,passages);((com.fasterxml.jackson.databind.node.ArrayNode)mixedRequest.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        ((com.fasterxml.jackson.databind.node.ArrayNode)mixedRequest.get("sourceImports")).addObject().put("source",ElmoAuditManifestStoredEvaluator.SOURCE).put("importId",saved.toString());
        var mixed=service.create(ws,p,OWNER,mixedRequest);var mixedRun=service.launch(ws,p,OWNER,key(),launch(mixed));
        var mixedResults=service.rules(ws,p,VIEWER,mixedRun.runId()).items();var mixedRows=service.evidence(ws,p,VIEWER,mixedRun.runId()).items();
        assertEquals(StoredImportEvaluator.REVISION_V22,mixed.evaluatorRevision());assertEquals(14,mixedRun.verdictCounts().get("PARTIAL").intValue());assertEquals(priorRows.size()+39,mixedRows.size());
        var byRule=new HashMap<String,StoredImportRepository.RuleView>();mixedResults.forEach(r->byRule.put(r.ruleId(),r));assertEquals(byRule.get("M-12").evidenceIds().getFirst(),byRule.get("M-76").canonryIssueWitnessGroups().getFirst().pageEvidenceId());assertEquals(1,byRule.get("M-23").browserWitnessGroups().size());
        assertNull(byRule.get("S-12").serpWitnessGroups());assertEquals(1,byRule.get("N-44").serpWitnessGroups().size());for(String rule:List.of("M-X8","M-07","M-65","M-66","F-06","M-68","S-01"))assertNull(byRule.get(rule).serpWitnessGroups());
        for(var old:priorResults){var actual=byRule.get(old.ruleId());assertEquals(old.verdict(),actual.verdict());assertEquals(old.reasonCodes(),actual.reasonCodes());assertEquals(old.matchedEvidenceCount(),actual.matchedEvidenceCount());}
        // GSC is compatible with some residual rules, so use the strict two-family residual for unrelated-source rejection.
        var strict=manifestRequest(List.of("S-01","M-68"),null,saved);((com.fasterxml.jackson.databind.node.ArrayNode)strict.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());((com.fasterxml.jackson.databind.node.ArrayNode)strict.get("sourceImports")).addObject().put("source","GSC_PAGE_CSV").put("importId",UUID.randomUUID().toString());
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,strict));
        var missingReq=manifestRequest(List.of("S-01","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)missingReq.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());var missing=service.create(ws,p,OWNER,missingReq);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));
        var noSource=service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("S-01")).findFirst().orElseThrow();assertNoData(noSource,"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED");
        for(var entry:Map.of(stale,"FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED",zeroReach,"REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT",zeroRead,"REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT",zeroUnderstand,"REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT").entrySet()){
            var pl=service.create(ws,p,OWNER,manifestRequest(rules,null,entry.getKey()));var rr=service.launch(ws,p,OWNER,key(),launch(pl));assertNoData(service.rules(ws,p,VIEWER,rr.runId()).items().getFirst(),entry.getValue());assertEquals(0,service.evidence(ws,p,VIEWER,rr.runId()).total());
        }
        var pending=service.create(ws,p,OWNER,manifestRequest(rules,null,saved));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));assertEquals(results,service.rules(ws,p,VIEWER,run.runId()).items());assertEquals(rows,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(priorResults,service.rules(ws,p,VIEWER,priorRun.runId()).items());assertEquals(priorRows,service.evidence(ws,p,VIEWER,priorRun.runId()).items());
        assertEquals(mixedResults,service.rules(ws,p,VIEWER,mixedRun.runId()).items());assertEquals(mixedRows,service.evidence(ws,p,VIEWER,mixedRun.runId()).items());
    }

    @Test void actualV24LastmodSharedEvidenceIndependentEligibilityAndFrozenReplay()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> single=List.of("M-70"),both=List.of("M-70","S-01");
        UUID positive=manifestImport(manifestFixture("positive")),stale=manifestImport(manifestFixture("stale")),zeroReach=manifestImport(manifestFixture("zero-reach")),zeroRead=manifestImport(manifestFixture("zero-read"));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(single,null,positive)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(single,null,positive)));
        var empty=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(single,null,null)));assertEquals(400,empty.status.value());assertEquals("INVALID_REQUEST",empty.code);
        var pl=service.create(ws,p,OWNER,manifestRequest(single,null,positive));assertEquals(StoredImportEvaluator.REVISION_V24,pl.evaluatorRevision());
        var run=service.launch(ws,p,OWNER,key(),launch(pl));var one=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",one.verdict());assertEquals("COMPLETED",one.status());assertFalse(one.complete());assertEquals(Boolean.FALSE,one.authorizesMetricPass());
        assertEquals(List.of(ElmoAuditManifestStoredEvaluator.LASTMOD_POSITIVE),one.reasonCodes());assertEquals(1,one.matchedEvidenceCount());assertEquals(0,one.omittedEvidenceCount());
        assertEquals(1,rows.size());var row=rows.getFirst();assertEquals(24,row.ordinal().intValue());assertEquals(positive,row.importId());
        assertEquals(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check(24,"sitemap-lastmod","read","warn"),row.elmoAuditManifestRow());assertEquals(8,json.valueToTree(row).size());assertEquals(List.of(row.evidenceId()),one.evidenceIds());
        var plan=service.create(ws,p,OWNER,manifestRequest(both,null,positive));assertEquals(StoredImportEvaluator.REVISION_V24,plan.evaluatorRevision());
        String idem=key();var shared=service.launch(ws,p,OWNER,idem,launch(plan));var sharedResults=service.rules(ws,p,VIEWER,shared.runId()).items();var sharedRows=service.evidence(ws,p,VIEWER,shared.runId()).items();
        var map=new HashMap<String,StoredImportRepository.RuleView>();sharedResults.forEach(r->map.put(r.ruleId(),r));assertEquals(39,sharedRows.size());
        assertEquals(39,map.get("S-01").matchedEvidenceCount());assertEquals(1,map.get("M-70").matchedEvidenceCount());
        var ordinal24=sharedRows.stream().filter(r->r.ordinal()==24).findFirst().orElseThrow().evidenceId();
        assertEquals(List.of(ordinal24),map.get("M-70").evidenceIds());assertEquals(ordinal24,map.get("S-01").evidenceIds().get(23));
        for(UUID id:List.of(zeroReach,zeroRead,stale)){
            var x=service.create(ws,p,OWNER,manifestRequest(both,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(x));var result=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,rr.runId()).items().forEach(r->result.put(r.ruleId(),r));
            assertNoData(result.get("S-01"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.NO_WITNESS);
            if(id.equals(zeroReach)){assertEquals("PARTIAL",result.get("M-70").verdict());assertEquals(1,service.evidence(ws,p,VIEWER,rr.runId()).total());}
            else{assertNoData(result.get("M-70"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.LASTMOD_NO_WITNESS);assertEquals(0,service.evidence(ws,p,VIEWER,rr.runId()).total());}
        }
        UUID video=videoImport(videoFixture("positive"));var mixed=manifestRequest(List.of("M-70","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var missing=service.create(ws,p,OWNER,mixed);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));assertNoData(service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("M-70")).findFirst().orElseThrow(),ElmoAuditManifestStoredEvaluator.SOURCE_MISSING);
        var pending=service.create(ws,p,OWNER,manifestRequest(both,null,positive));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(shared,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(sharedResults,service.rules(ws,p,VIEWER,shared.runId()).items());assertEquals(sharedRows,service.evidence(ws,p,VIEWER,shared.runId()).items());assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));
    }
    @Test void actualV25ContentFreshnessSharedUnionIndependentWarningsAndFrozenReplay()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> single=List.of("N-10"),both=List.of("M-70","N-10"),triple=List.of("M-70","N-10","S-01");
        Instant anchor=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS);
        UUID positive=manifestImport(manifestFixtureAt("positive",anchor)),stale=manifestImport(manifestFixtureAt("stale",anchor)),
            zeroReach=manifestImport(manifestFixtureAt("zero-reach",anchor)),zeroRead=manifestImport(manifestFixtureAt("zero-read",anchor)),
            zeroUnderstand=manifestImport(manifestFixtureAt("zero-understand",anchor)),unavailable=manifestImport(manifestFixtureAt("retimed-native-notchecked",anchor));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(single,null,positive)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(single,null,positive)));
        var empty=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(single,null,null)));assertEquals(400,empty.status.value());assertEquals("INVALID_REQUEST",empty.code);
        var pl=service.create(ws,p,OWNER,manifestRequest(single,null,positive));assertEquals(StoredImportEvaluator.REVISION_V25,pl.evaluatorRevision());
        var run=service.launch(ws,p,OWNER,key(),launch(pl));var one=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",one.verdict());assertEquals("COMPLETED",one.status());assertFalse(one.complete());assertEquals(Boolean.FALSE,one.authorizesMetricPass());
        assertEquals(List.of(ElmoAuditManifestStoredEvaluator.FRESHNESS_POSITIVE),one.reasonCodes());assertEquals(1,one.matchedEvidenceCount());assertEquals(0,one.omittedEvidenceCount());
        assertEquals(1,rows.size());var row=rows.getFirst();assertEquals(31,row.ordinal().intValue());assertEquals(positive,row.importId());
        assertEquals(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check(31,"content-freshness","understand","warn"),row.elmoAuditManifestRow());assertEquals(8,json.valueToTree(row).size());assertEquals(List.of(row.evidenceId()),one.evidenceIds());
        var bothPlan=service.create(ws,p,OWNER,manifestRequest(both,null,positive));var bothRun=service.launch(ws,p,OWNER,key(),launch(bothPlan));
        assertEquals(List.of(24,31),service.evidence(ws,p,VIEWER,bothRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var plan=service.create(ws,p,OWNER,manifestRequest(triple,null,positive));assertEquals(StoredImportEvaluator.REVISION_V25,plan.evaluatorRevision());
        String idem=key();var shared=service.launch(ws,p,OWNER,idem,launch(plan));var sharedResults=service.rules(ws,p,VIEWER,shared.runId()).items();var sharedRows=service.evidence(ws,p,VIEWER,shared.runId()).items();
        var map=new HashMap<String,StoredImportRepository.RuleView>();sharedResults.forEach(r->map.put(r.ruleId(),r));assertEquals(39,sharedRows.size());
        assertEquals(39,map.get("S-01").matchedEvidenceCount());assertEquals(1,map.get("M-70").matchedEvidenceCount());assertEquals(1,map.get("N-10").matchedEvidenceCount());
        for(var pair:Map.of("M-70",24,"N-10",31).entrySet()){
            var ordinal=sharedRows.stream().filter(r->r.ordinal().equals(pair.getValue())).findFirst().orElseThrow().evidenceId();
            assertEquals(List.of(ordinal),map.get(pair.getKey()).evidenceIds());assertEquals(ordinal,map.get("S-01").evidenceIds().get(pair.getValue()-1));
        }
        for(UUID id:List.of(zeroReach,zeroRead,zeroUnderstand,unavailable,stale)){
            var x=service.create(ws,p,OWNER,manifestRequest(triple,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(x));var result=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,rr.runId()).items().forEach(r->result.put(r.ruleId(),r));
            assertNoData(result.get("S-01"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.NO_WITNESS);
            boolean lm=id.equals(zeroReach)||id.equals(zeroUnderstand)||id.equals(unavailable),fresh=id.equals(zeroReach)||id.equals(zeroRead);
            if(lm)assertEquals("PARTIAL",result.get("M-70").verdict());else assertNoData(result.get("M-70"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.LASTMOD_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("N-10").verdict());else assertNoData(result.get("N-10"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.FRESHNESS_NO_WITNESS);
            var expected=new ArrayList<Integer>();if(lm)expected.add(24);if(fresh)expected.add(31);
            assertEquals(expected,service.evidence(ws,p,VIEWER,rr.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        }
        int statusVariant=0;
        for(String status:List.of("pass","fail","info")){
            var masked=(ObjectNode)json.readTree(manifestFixtureAt("positive",anchor.plusMillis(++statusVariant)));((ObjectNode)masked.get("checks").get(30)).put("reportedStatus",status);
            // Explicit test-only mutated masked observation; the ordinary import path computes its exact receipt and proof.
            var changed=manifestImport(json.writeValueAsBytes(masked));var q=service.create(ws,p,OWNER,manifestRequest(triple,null,changed));var qRun=service.launch(ws,p,OWNER,key(),launch(q));
            var rs=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,qRun.runId()).items().forEach(r->rs.put(r.ruleId(),r));
            assertNoData(rs.get("N-10"),ElmoAuditManifestStoredEvaluator.FRESHNESS_NO_WITNESS);assertEquals("PARTIAL",rs.get("S-01").verdict());assertEquals(39,service.evidence(ws,p,VIEWER,qRun.runId()).total());
        }
        UUID video=videoImport(videoFixture("positive"));var mixed=manifestRequest(List.of("N-10","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var missing=service.create(ws,p,OWNER,mixed);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));assertNoData(service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("N-10")).findFirst().orElseThrow(),ElmoAuditManifestStoredEvaluator.SOURCE_MISSING);
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,manifestRequest(List.of("N-10","M-68"),null,positive)));
        var pending=service.create(ws,p,OWNER,manifestRequest(triple,null,positive));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(shared,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(sharedResults,service.rules(ws,p,VIEWER,shared.runId()).items());assertEquals(sharedRows,service.evidence(ws,p,VIEWER,shared.runId()).items());assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));
    }
    @Test void actualV26SameasSharedUnionIndependentIssuesAndFrozenReplay()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> single=List.of("M-56"),both=List.of("M-56","M-70"),narrow=List.of("M-56","M-70","N-10"),quad=List.of("M-56","M-70","N-10","S-01");
        Instant anchor=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS);
        UUID positive=manifestImport(manifestFixtureAt("positive",anchor)),stale=manifestImport(manifestFixtureAt("stale",anchor)),
            zeroReach=manifestImport(manifestFixtureAt("zero-reach",anchor)),zeroRead=manifestImport(manifestFixtureAt("zero-read",anchor)),
            zeroUnderstand=manifestImport(manifestFixtureAt("zero-understand",anchor)),unavailable=manifestImport(manifestFixtureAt("retimed-native-notchecked",anchor));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(single,null,positive)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(single,null,positive)));
        var empty=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(single,null,null)));assertEquals(400,empty.status.value());assertEquals("INVALID_REQUEST",empty.code);
        var pl=service.create(ws,p,OWNER,manifestRequest(single,null,positive));assertEquals(StoredImportEvaluator.REVISION_V26,pl.evaluatorRevision());
        var run=service.launch(ws,p,OWNER,key(),launch(pl));var one=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",one.verdict());assertEquals("COMPLETED",one.status());assertFalse(one.complete());assertEquals(Boolean.FALSE,one.authorizesMetricPass());
        assertEquals(List.of(ElmoAuditManifestStoredEvaluator.SAMEAS_POSITIVE),one.reasonCodes());assertEquals(1,one.matchedEvidenceCount());assertEquals(0,one.omittedEvidenceCount());
        assertEquals(1,rows.size());var row=rows.getFirst();assertEquals(28,row.ordinal().intValue());assertEquals(positive,row.importId());
        assertEquals(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check(28,"json-ld-sameas","understand","fail"),row.elmoAuditManifestRow());assertEquals(8,json.valueToTree(row).size());assertEquals(List.of(row.evidenceId()),one.evidenceIds());
        var bothPlan=service.create(ws,p,OWNER,manifestRequest(both,null,positive));var bothRun=service.launch(ws,p,OWNER,key(),launch(bothPlan));
        assertEquals(List.of(24,28),service.evidence(ws,p,VIEWER,bothRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var another=service.create(ws,p,OWNER,manifestRequest(List.of("M-56","N-10"),null,positive));var anotherRun=service.launch(ws,p,OWNER,key(),launch(another));
        assertEquals(List.of(28,31),service.evidence(ws,p,VIEWER,anotherRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var narrowPlan=service.create(ws,p,OWNER,manifestRequest(narrow,null,positive));var narrowRun=service.launch(ws,p,OWNER,key(),launch(narrowPlan));
        assertEquals(List.of(24,28,31),service.evidence(ws,p,VIEWER,narrowRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var plan=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));assertEquals(StoredImportEvaluator.REVISION_V26,plan.evaluatorRevision());
        String idem=key();var shared=service.launch(ws,p,OWNER,idem,launch(plan));var sharedResults=service.rules(ws,p,VIEWER,shared.runId()).items();var sharedRows=service.evidence(ws,p,VIEWER,shared.runId()).items();
        var map=new HashMap<String,StoredImportRepository.RuleView>();sharedResults.forEach(r->map.put(r.ruleId(),r));assertEquals(39,sharedRows.size());
        assertEquals(39,map.get("S-01").matchedEvidenceCount());assertEquals(1,map.get("M-70").matchedEvidenceCount());assertEquals(1,map.get("N-10").matchedEvidenceCount());assertEquals(1,map.get("M-56").matchedEvidenceCount());
        for(var pair:Map.of("M-70",24,"N-10",31,"M-56",28).entrySet()){
            var ordinal=sharedRows.stream().filter(r->r.ordinal().equals(pair.getValue())).findFirst().orElseThrow().evidenceId();
            assertEquals(List.of(ordinal),map.get(pair.getKey()).evidenceIds());assertEquals(ordinal,map.get("S-01").evidenceIds().get(pair.getValue()-1));
        }
        for(UUID id:List.of(zeroReach,zeroRead,zeroUnderstand,unavailable,stale)){
            var x=service.create(ws,p,OWNER,manifestRequest(quad,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(x));var result=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,rr.runId()).items().forEach(r->result.put(r.ruleId(),r));
            assertNoData(result.get("S-01"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.NO_WITNESS);
            boolean lm=id.equals(zeroReach)||id.equals(zeroUnderstand)||id.equals(unavailable),fresh=id.equals(zeroReach)||id.equals(zeroRead);
            if(lm)assertEquals("PARTIAL",result.get("M-70").verdict());else assertNoData(result.get("M-70"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.LASTMOD_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("N-10").verdict());else assertNoData(result.get("N-10"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.FRESHNESS_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("M-56").verdict());else assertNoData(result.get("M-56"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.SAMEAS_NO_WITNESS);
            var expected=new ArrayList<Integer>();if(lm)expected.add(24);if(fresh){expected.add(28);expected.add(31);}
            assertEquals(expected,service.evidence(ws,p,VIEWER,rr.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        }
        int statusVariant=0;
        for(String status:List.of("warn","pass","info")){
            byte[] masked=manifestFixtureAt("sameas-"+status,anchor.plusMillis(++statusVariant));
            // Explicit test-only mutated masked observation; the ordinary import path computes its exact receipt and proof.
            var changed=manifestImport(masked);var q=service.create(ws,p,OWNER,manifestRequest(quad,null,changed));var qRun=service.launch(ws,p,OWNER,key(),launch(q));
            var rs=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,qRun.runId()).items().forEach(r->rs.put(r.ruleId(),r));
            if("warn".equals(status)){assertEquals("PARTIAL",rs.get("M-56").verdict());assertEquals(List.of(ElmoAuditManifestStoredEvaluator.SAMEAS_POSITIVE),rs.get("M-56").reasonCodes());assertEquals(rs.get("S-01").evidenceIds().get(27),rs.get("M-56").evidenceIds().getFirst());}else assertNoData(rs.get("M-56"),ElmoAuditManifestStoredEvaluator.SAMEAS_NO_WITNESS);assertEquals("PARTIAL",rs.get("N-10").verdict());assertEquals("PARTIAL",rs.get("S-01").verdict());assertEquals(39,service.evidence(ws,p,VIEWER,qRun.runId()).total());
        }
        UUID video=videoImport(videoFixture("positive"));var mixed=manifestRequest(List.of("M-56","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var missing=service.create(ws,p,OWNER,mixed);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));assertNoData(service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("M-56")).findFirst().orElseThrow(),ElmoAuditManifestStoredEvaluator.SOURCE_MISSING);
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,manifestRequest(List.of("M-56","M-68"),null,positive)));
        var pending=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(shared,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(sharedResults,service.rules(ws,p,VIEWER,shared.runId()).items());assertEquals(sharedRows,service.evidence(ws,p,VIEWER,shared.runId()).items());assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));
    }
    @Test void actualV27ReachabilitySharedUnionIndependentStatusAndFrozenReplay()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> single=List.of("M-63"),both=List.of("M-63","M-70"),narrow=List.of("M-63","M-56","M-70","N-10"),quad=List.of("M-63","M-56","M-70","N-10","S-01");
        Instant anchor=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS);
        UUID positive=manifestImport(manifestFixtureAt("positive",anchor)),stale=manifestImport(manifestFixtureAt("stale",anchor)),
            zeroReach=manifestImport(manifestFixtureAt("zero-reach",anchor)),zeroRead=manifestImport(manifestFixtureAt("zero-read",anchor)),
            zeroUnderstand=manifestImport(manifestFixtureAt("zero-understand",anchor)),unavailable=manifestImport(manifestFixtureAt("retimed-native-notchecked",anchor));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(single,null,positive)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(single,null,positive)));
        var empty=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(single,null,null)));assertEquals(400,empty.status.value());assertEquals("INVALID_REQUEST",empty.code);
        var pl=service.create(ws,p,OWNER,manifestRequest(single,null,positive));assertEquals(StoredImportEvaluator.REVISION_V27,pl.evaluatorRevision());
        var run=service.launch(ws,p,OWNER,key(),launch(pl));var one=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",one.verdict());assertEquals("COMPLETED",one.status());assertFalse(one.complete());assertEquals(Boolean.FALSE,one.authorizesMetricPass());
        assertEquals(List.of(ElmoAuditManifestStoredEvaluator.REACHABILITY_POSITIVE),one.reasonCodes());assertEquals(1,one.matchedEvidenceCount());assertEquals(0,one.omittedEvidenceCount());
        assertEquals(1,rows.size());var row=rows.getFirst();assertEquals(6,row.ordinal().intValue());assertEquals(positive,row.importId());
        assertEquals(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check(6,"bot-reachability","reach","pass"),row.elmoAuditManifestRow());assertEquals(8,json.valueToTree(row).size());assertEquals(List.of(row.evidenceId()),one.evidenceIds());
        var bothPlan=service.create(ws,p,OWNER,manifestRequest(both,null,positive));var bothRun=service.launch(ws,p,OWNER,key(),launch(bothPlan));
        assertEquals(List.of(6,24),service.evidence(ws,p,VIEWER,bothRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var another=service.create(ws,p,OWNER,manifestRequest(List.of("M-63","N-10"),null,positive));var anotherRun=service.launch(ws,p,OWNER,key(),launch(another));
        assertEquals(List.of(6,31),service.evidence(ws,p,VIEWER,anotherRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var narrowPlan=service.create(ws,p,OWNER,manifestRequest(narrow,null,positive));var narrowRun=service.launch(ws,p,OWNER,key(),launch(narrowPlan));
        assertEquals(List.of(6,24,28,31),service.evidence(ws,p,VIEWER,narrowRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var plan=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));assertEquals(StoredImportEvaluator.REVISION_V27,plan.evaluatorRevision());
        String idem=key();var shared=service.launch(ws,p,OWNER,idem,launch(plan));var sharedResults=service.rules(ws,p,VIEWER,shared.runId()).items();var sharedRows=service.evidence(ws,p,VIEWER,shared.runId()).items();
        var map=new HashMap<String,StoredImportRepository.RuleView>();sharedResults.forEach(r->map.put(r.ruleId(),r));assertEquals(39,sharedRows.size());
        assertEquals(39,map.get("S-01").matchedEvidenceCount());assertEquals(1,map.get("M-70").matchedEvidenceCount());assertEquals(1,map.get("N-10").matchedEvidenceCount());assertEquals(1,map.get("M-56").matchedEvidenceCount());assertEquals(1,map.get("M-63").matchedEvidenceCount());
        for(var pair:Map.of("M-70",24,"N-10",31,"M-56",28,"M-63",6).entrySet()){
            var ordinal=sharedRows.stream().filter(r->r.ordinal().equals(pair.getValue())).findFirst().orElseThrow().evidenceId();
            assertEquals(List.of(ordinal),map.get(pair.getKey()).evidenceIds());assertEquals(ordinal,map.get("S-01").evidenceIds().get(pair.getValue()-1));
        }
        for(UUID id:List.of(zeroReach,zeroRead,zeroUnderstand,unavailable,stale)){
            var x=service.create(ws,p,OWNER,manifestRequest(quad,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(x));var result=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,rr.runId()).items().forEach(r->result.put(r.ruleId(),r));
            assertNoData(result.get("S-01"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.NO_WITNESS);
            boolean lm=id.equals(zeroReach)||id.equals(zeroUnderstand)||id.equals(unavailable),fresh=id.equals(zeroReach)||id.equals(zeroRead);
            if(lm)assertEquals("PARTIAL",result.get("M-70").verdict());else assertNoData(result.get("M-70"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.LASTMOD_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("N-10").verdict());else assertNoData(result.get("N-10"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.FRESHNESS_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("M-56").verdict());else assertNoData(result.get("M-56"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.SAMEAS_NO_WITNESS);
            boolean reach=id.equals(zeroRead)||id.equals(zeroUnderstand)||id.equals(unavailable);
            if(reach)assertEquals("PARTIAL",result.get("M-63").verdict());else assertNoData(result.get("M-63"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.REACHABILITY_NO_WITNESS);
            var expected=new ArrayList<Integer>();if(reach)expected.add(6);if(lm)expected.add(24);if(fresh){expected.add(28);expected.add(31);}
            assertEquals(expected,service.evidence(ws,p,VIEWER,rr.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        }
        int statusVariant=0;
        for(String status:List.of("warn","fail","info","not-checked")){
            byte[] masked=manifestFixtureAt("bot-reachability-"+status,anchor.plusMillis(++statusVariant));
            // Explicit test-only mutated masked observation; the ordinary import path computes its exact receipt and proof.
            var changed=manifestImport(masked);var q=service.create(ws,p,OWNER,manifestRequest(quad,null,changed));var qRun=service.launch(ws,p,OWNER,key(),launch(q));
            var rs=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,qRun.runId()).items().forEach(r->rs.put(r.ruleId(),r));
            if("warn".equals(status)||"fail".equals(status)){assertEquals("PARTIAL",rs.get("M-63").verdict());assertEquals(List.of(ElmoAuditManifestStoredEvaluator.REACHABILITY_POSITIVE),rs.get("M-63").reasonCodes());assertEquals(rs.get("S-01").evidenceIds().get(5),rs.get("M-63").evidenceIds().getFirst());var retained=service.evidence(ws,p,VIEWER,qRun.runId()).items().stream().filter(r->r.ordinal()==6).findFirst().orElseThrow();assertEquals(status,retained.elmoAuditManifestRow().reportedStatus());}else assertNoData(rs.get("M-63"),ElmoAuditManifestStoredEvaluator.REACHABILITY_NO_WITNESS);assertEquals("PARTIAL",rs.get("M-56").verdict());assertEquals("PARTIAL",rs.get("N-10").verdict());assertEquals("PARTIAL",rs.get("S-01").verdict());assertEquals(39,service.evidence(ws,p,VIEWER,qRun.runId()).total());
        }
        UUID video=videoImport(videoFixture("positive"));var mixed=manifestRequest(List.of("M-63","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var missing=service.create(ws,p,OWNER,mixed);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));assertNoData(service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("M-63")).findFirst().orElseThrow(),ElmoAuditManifestStoredEvaluator.SOURCE_MISSING);
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,manifestRequest(List.of("M-63","M-68"),null,positive)));
        var pending=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(shared,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(sharedResults,service.rules(ws,p,VIEWER,shared.runId()).items());assertEquals(sharedRows,service.evidence(ws,p,VIEWER,shared.runId()).items());assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));
    }
    @Test void actualV28PricingSharedUnionIndependentStatusAndFrozenReplay()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> single=List.of("N-26"),both=List.of("N-26","M-70"),narrow=List.of("N-26","M-63","M-56","M-70","N-10"),quad=List.of("N-26","M-63","M-56","M-70","N-10","S-01");
        Instant anchor=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS);
        UUID positive=manifestImport(manifestFixtureAt("positive",anchor)),stale=manifestImport(manifestFixtureAt("stale",anchor)),
            zeroReach=manifestImport(manifestFixtureAt("zero-reach",anchor)),zeroRead=manifestImport(manifestFixtureAt("zero-read",anchor)),
            zeroUnderstand=manifestImport(manifestFixtureAt("zero-understand",anchor)),unavailable=manifestImport(manifestFixtureAt("retimed-native-notchecked",anchor)),infoOnly=manifestImport(manifestFixtureAt("pricing-info-only-understand",anchor));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,manifestRequest(single,null,positive)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,manifestRequest(single,null,positive)));
        var empty=assertThrows(PlanOnlyProblem.class,()->service.create(ws,p,OWNER,manifestRequest(single,null,null)));assertEquals(400,empty.status.value());assertEquals("INVALID_REQUEST",empty.code);
        var pl=service.create(ws,p,OWNER,manifestRequest(single,null,positive));assertEquals(StoredImportEvaluator.REVISION_V28,pl.evaluatorRevision());
        var run=service.launch(ws,p,OWNER,key(),launch(pl));var one=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",one.verdict());assertEquals("COMPLETED",one.status());assertFalse(one.complete());assertEquals(Boolean.FALSE,one.authorizesMetricPass());
        assertEquals(List.of(ElmoAuditManifestStoredEvaluator.PRICING_POSITIVE),one.reasonCodes());assertEquals(1,one.matchedEvidenceCount());assertEquals(0,one.omittedEvidenceCount());
        assertEquals(1,rows.size());var row=rows.getFirst();assertEquals(35,row.ordinal().intValue());assertEquals(positive,row.importId());
        assertEquals(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check(35,"pricing","understand","info"),row.elmoAuditManifestRow());assertEquals(8,json.valueToTree(row).size());assertEquals(List.of(row.evidenceId()),one.evidenceIds());
        var bothPlan=service.create(ws,p,OWNER,manifestRequest(both,null,positive));var bothRun=service.launch(ws,p,OWNER,key(),launch(bothPlan));
        assertEquals(List.of(24,35),service.evidence(ws,p,VIEWER,bothRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var another=service.create(ws,p,OWNER,manifestRequest(List.of("N-26","N-10"),null,positive));var anotherRun=service.launch(ws,p,OWNER,key(),launch(another));
        assertEquals(List.of(31,35),service.evidence(ws,p,VIEWER,anotherRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var narrowPlan=service.create(ws,p,OWNER,manifestRequest(narrow,null,positive));var narrowRun=service.launch(ws,p,OWNER,key(),launch(narrowPlan));
        assertEquals(List.of(6,24,28,31,35),service.evidence(ws,p,VIEWER,narrowRun.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        var plan=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));assertEquals(StoredImportEvaluator.REVISION_V28,plan.evaluatorRevision());
        String idem=key();var shared=service.launch(ws,p,OWNER,idem,launch(plan));var sharedResults=service.rules(ws,p,VIEWER,shared.runId()).items();var sharedRows=service.evidence(ws,p,VIEWER,shared.runId()).items();
        var map=new HashMap<String,StoredImportRepository.RuleView>();sharedResults.forEach(r->map.put(r.ruleId(),r));assertEquals(39,sharedRows.size());
        assertEquals(39,map.get("S-01").matchedEvidenceCount());assertEquals(1,map.get("M-70").matchedEvidenceCount());assertEquals(1,map.get("N-10").matchedEvidenceCount());assertEquals(1,map.get("M-56").matchedEvidenceCount());assertEquals(1,map.get("N-26").matchedEvidenceCount());assertEquals(1,map.get("M-63").matchedEvidenceCount());
        for(var pair:Map.of("M-70",24,"N-10",31,"M-56",28,"M-63",6,"N-26",35).entrySet()){
            var ordinal=sharedRows.stream().filter(r->r.ordinal().equals(pair.getValue())).findFirst().orElseThrow().evidenceId();
            assertEquals(List.of(ordinal),map.get(pair.getKey()).evidenceIds());assertEquals(ordinal,map.get("S-01").evidenceIds().get(pair.getValue()-1));
        }
        for(UUID id:List.of(zeroReach,zeroRead,zeroUnderstand,unavailable,infoOnly,stale)){
            var x=service.create(ws,p,OWNER,manifestRequest(quad,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(x));var result=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,rr.runId()).items().forEach(r->result.put(r.ruleId(),r));
            assertNoData(result.get("S-01"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.NO_WITNESS);
            boolean lm=id.equals(zeroReach)||id.equals(zeroUnderstand)||id.equals(unavailable)||id.equals(infoOnly),fresh=id.equals(zeroReach)||id.equals(zeroRead);
            if(lm)assertEquals("PARTIAL",result.get("M-70").verdict());else assertNoData(result.get("M-70"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.LASTMOD_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("N-10").verdict());else assertNoData(result.get("N-10"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.FRESHNESS_NO_WITNESS);
            if(fresh)assertEquals("PARTIAL",result.get("M-56").verdict());else assertNoData(result.get("M-56"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.SAMEAS_NO_WITNESS);
            boolean reach=id.equals(zeroRead)||id.equals(zeroUnderstand)||id.equals(unavailable)||id.equals(infoOnly);
            if(reach)assertEquals("PARTIAL",result.get("M-63").verdict());else assertNoData(result.get("M-63"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.REACHABILITY_NO_WITNESS);
            boolean pricing=fresh||id.equals(infoOnly);if(pricing)assertEquals("PARTIAL",result.get("N-26").verdict());else assertNoData(result.get("N-26"),id.equals(stale)?ElmoAuditManifestStoredEvaluator.SOURCE_MISSING:ElmoAuditManifestStoredEvaluator.PRICING_NO_WITNESS);
            var expected=new ArrayList<Integer>();if(reach)expected.add(6);if(lm)expected.add(24);if(fresh){expected.add(28);expected.add(31);}if(pricing)expected.add(35);
            assertEquals(expected,service.evidence(ws,p,VIEWER,rr.runId()).items().stream().map(StoredImportService.EvidenceView::ordinal).toList());
        }
        UUID video=videoImport(videoFixture("positive"));var mixed=manifestRequest(List.of("N-26","M-68"),null,null);((com.fasterxml.jackson.databind.node.ArrayNode)mixed.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());
        var missing=service.create(ws,p,OWNER,mixed);var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));assertNoData(service.rules(ws,p,VIEWER,missingRun.runId()).items().stream().filter(r->r.ruleId().equals("N-26")).findFirst().orElseThrow(),ElmoAuditManifestStoredEvaluator.SOURCE_MISSING);
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,manifestRequest(List.of("N-26","M-68"),null,positive)));
        var pending=service.create(ws,p,OWNER,manifestRequest(quad,null,positive));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(shared,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(sharedResults,service.rules(ws,p,VIEWER,shared.runId()).items());assertEquals(sharedRows,service.evidence(ws,p,VIEWER,shared.runId()).items());assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));
    }
    @Test void actualV28PricingRetainedStatusVariantsWithinIndependentProjectBudget()throws Exception{
        var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        List<String> quad=List.of("N-26","M-63","M-56","M-70","N-10","S-01");
        Instant anchor=db.queryForObject("SELECT clock_timestamp()",java.time.OffsetDateTime.class).toInstant().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS);
        int statusVariant=0;
        for(String status:List.of("warn","pass","fail","not-checked")){
            byte[] masked=manifestFixtureAt("pricing-"+status,anchor.plusMillis(++statusVariant));
            // Explicit test-only mutated masked observation; the ordinary import path computes its exact receipt and proof.
            var changed=manifestImport(masked);var q=service.create(ws,p,OWNER,manifestRequest(quad,null,changed));var qRun=service.launch(ws,p,OWNER,key(),launch(q));
            var rs=new HashMap<String,StoredImportRepository.RuleView>();service.rules(ws,p,VIEWER,qRun.runId()).items().forEach(r->rs.put(r.ruleId(),r));
            if("warn".equals(status)||"pass".equals(status)){assertEquals("PARTIAL",rs.get("N-26").verdict());assertEquals(List.of(ElmoAuditManifestStoredEvaluator.PRICING_POSITIVE),rs.get("N-26").reasonCodes());assertEquals(rs.get("S-01").evidenceIds().get(34),rs.get("N-26").evidenceIds().getFirst());var retained=service.evidence(ws,p,VIEWER,qRun.runId()).items().stream().filter(r->r.ordinal()==35).findFirst().orElseThrow();assertEquals(status,retained.elmoAuditManifestRow().reportedStatus());}else assertNoData(rs.get("N-26"),ElmoAuditManifestStoredEvaluator.PRICING_NO_WITNESS);assertEquals("PARTIAL",rs.get("M-56").verdict());assertEquals("PARTIAL",rs.get("N-10").verdict());assertEquals("PARTIAL",rs.get("S-01").verdict());assertEquals(39,service.evidence(ws,p,VIEWER,qRun.runId()).total());
        }
    }
    private UUID manifestImport(byte[] raw)throws Exception{
        var source=new ElmoAuditManifestImportRepository(db,json,tm);
        var receipt=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.parse(new ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private byte[] manifestFixture(String variant)throws Exception{
        var args=new ArrayList<>(List.of("python3",Path.of("..","scripts","synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize().toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS)));}
        var proc=new ProcessBuilder(args).start();assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",sha(raw));
        return raw;
    }
    private byte[] manifestFixtureAt(String variant,Instant anchor)throws Exception{
        var args=new ArrayList<>(List.of("python3",Path.of("..","scripts","synthetic_elmo_audit_manifest_fixture.py").toAbsolutePath().normalize().toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(anchor));}
        var proc=new ProcessBuilder(args).start();assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");byte[] raw=proc.getInputStream().readAllBytes();assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",sha(raw));
        return raw;
    }
    private ObjectNode manifestRequest(List<String> rules,UUID passages,UUID manifest){
        var n=passagesRequest(rules,null,null,null,null,null,null,null,passages);
        if(manifest!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",ElmoAuditManifestStoredEvaluator.SOURCE).put("importId",manifest.toString());return n;
    }
    private UUID videoImport(byte[] raw)throws Exception{
        var source=new HarVideoResponseImportRepository(db,json,tm);
        var receipt=ru.adops.app.connector.har.HarVideoResponseReportParser.parse(new ru.adops.app.connector.har.HarVideoResponseReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private byte[] videoFixture(String variant)throws Exception{
        var args=new ArrayList<>(List.of("python3",Path.of("..","scripts","synthetic_har_video_response_fixture.py").toAbsolutePath().normalize().toString(),"--synthetic-test-only","--variant",variant));
        if(!"stale".equals(variant)){args.add("--anchor");args.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter().format(Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS)));}
        var proc=new ProcessBuilder(args).start();byte[] raw=proc.getInputStream().readAllBytes();assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue());assertTrue(raw.length>0&&raw.length<=65536);
        if("stale".equals(variant))assertEquals("fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376",sha(raw));
        return raw;
    }
    private ObjectNode videoRequest(List<String> rules,UUID passages,UUID video){
        var n=passagesRequest(rules,null,null,null,null,null,null,null,passages);
        if(video!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",HarVideoResponseStoredEvaluator.SOURCE).put("importId",video.toString());return n;
    }
    private UUID passagesImport(byte[] raw)throws Exception{
        var source=new ElmoArticlePassagesImportRepository(db,json,tm);
        var receipt=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.parse(new ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private byte[] sealedPassages(String status,boolean masked)throws Exception{
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-article-passages-"+status+(masked?".masked":"")+".json")){
            assertNotNull(in);byte[] raw=in.readAllBytes();
            if(masked&&status.equals("warn"))assertEquals("8acb4cb791209fd5aadfda236320f349f94a6ef2058bf831d5ff46bd3ce66ad4",sha(raw));
            return raw;
        }
    }
    /** Explicit test-only derivative of sealed synthetic native report. Change only auditedAt lexical field;
     * recompute native/masked commitments with existing offline adapter. No capture, acquisition or provider. */
    private byte[] shiftedPassages(String status)throws Exception{
        byte[] raw=sealedPassages(status,false);var seals=Map.of("warn","2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49","fail","c261e3c3bc23038e3b982202b0f2b4fa8ba7a178e86742209f6029eac12b597d","pass","8d61abe6d62ca18c66e69c72a3ba791a5bb503d78e4f2d8fbc3224a3b39b737e","not_checked","52b5cd41a59fb3ccb06e5d19df3e0a28c8a5d454c0047e9cb16b8337625c3fb6");
        assertEquals(seals.get(status),sha(raw));String original=new String(raw,StandardCharsets.UTF_8);String old="\"auditedAt\": \"2026-01-02T11:00:00.000Z\"";
        var fmt=new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter();String shifted="\"auditedAt\": \""+fmt.format(Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS))+"\"";
        assertTrue(original.contains(old));byte[] nativeBytes=original.replace(old,shifted).getBytes(StandardCharsets.UTF_8);
        if(status.equals("warn"))shiftedWarnNative=nativeBytes.clone();
        Path dir=Files.createTempDirectory("passages-synthetic-test-");Path input=dir.resolve("synthetic.json"),output=dir.resolve("masked.json");
        try{
            Files.write(input,nativeBytes);
            var proc=new ProcessBuilder("python3",Path.of("..","scripts","normalize_saved_elmo_article_passages.py").toAbsolutePath().normalize().toString(),"--input",input.toString(),"--output",output.toString(),"--project-origin",ORIGIN,"--native-release","v0.8.2").redirectErrorStream(true).start();
            assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue(),"Offline synthetic normalization rejected fixture");
            byte[] masked=Files.readAllBytes(output);var canonical=json.readTree(masked);
            assertEquals(sha(nativeBytes),canonical.path("nativeFileSha256").asText());assertNotEquals(sha(raw),canonical.path("nativeFileSha256").asText());assertEquals(status,canonical.path("reportedCheckStatus").asText());
            assertEquals(status.equals("warn")?2:status.equals("fail")?3:0,canonical.path("affectedPageCount").asInt());
            return masked;
        }finally{Files.deleteIfExists(output);Files.deleteIfExists(input);Files.deleteIfExists(dir);}
    }
    private byte[] maskSameNativeReadiness()throws Exception{
        assertNotNull(shiftedWarnNative);
        Path dir=Files.createTempDirectory("same-native-synthetic-test-");Path input=dir.resolve("synthetic.json"),output=dir.resolve("masked.json");
        try{
            Files.write(input,shiftedWarnNative);
            var proc=new ProcessBuilder("python3",Path.of("..","scripts","normalize_saved_elmo_agent_readiness.py").toAbsolutePath().normalize().toString(),"--input",input.toString(),"--output",output.toString(),"--project-origin",ORIGIN,"--native-release","v0.8.2").redirectErrorStream(true).start();
            assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue(),"Offline separate diagnostic normalization rejected fixture");
            byte[] masked=Files.readAllBytes(output);var canonical=json.readTree(masked);
            assertEquals(sha(shiftedWarnNative),canonical.path("nativeFileSha256").asText());assertEquals("pass",canonical.path("reportedCheckStatus").asText());assertEquals(0,canonical.path("affectedPageCount").asInt());
            return masked;
        }finally{Files.deleteIfExists(output);Files.deleteIfExists(input);Files.deleteIfExists(dir);}
    }
    private ObjectNode passagesRequest(List<String> rules,UUID canonry,UUID browser,UUID serp,UUID delivery,UUID har,UUID traffic,UUID readiness,UUID passages){
        var n=readinessRequest(rules,canonry,browser,serp,delivery,har,traffic,readiness);if(passages!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",ElmoArticlePassagesStoredEvaluator.SOURCE).put("importId",passages.toString());return n;
    }
    private UUID readinessImport(byte[] raw)throws Exception{
        var source=new ElmoAgentReadinessImportRepository(db,json,tm);
        var receipt=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.parse(new ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private byte[] sealedReadiness(String status,boolean masked)throws Exception{
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-"+status+(masked?".masked":"")+".json")){
            assertNotNull(in);byte[] raw=in.readAllBytes();
            if(masked&&status.equals("warn"))assertEquals("4cd576bfc8849761c14568aaa5b52b405aae52f23d6e7198e667ea54d962a4a8",sha(raw));
            return raw;
        }
    }
    /** Explicit test-only derivative of sealed synthetic native report. Change only auditedAt lexical field;
     * recompute native/masked commitments with existing offline adapter. No capture, acquisition or provider. */
    private byte[] shiftedReadiness(String status)throws Exception{
        byte[] raw=sealedReadiness(status,false);var seals=Map.of("warn","2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e","fail","cce980e925e8cf0a0cf8556a341b49f9b97e2bc9d2668299dc0bd2b90de742f7","pass","cfefc1f474a352296e0b5a07d0d0d462e8a2b34eb4e9580fad75ab5e853b9c94","not_checked","c862658a97c902b5c53f94ca1aff7e536fb01fd870dff1147cbf9529213a8752");
        assertEquals(seals.get(status),sha(raw));String original=new String(raw,StandardCharsets.UTF_8);String old="\"auditedAt\": \"2026-01-02T11:00:00.000Z\"";
        var fmt=new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter();String shifted="\"auditedAt\": \""+fmt.format(Instant.now().minusSeconds(120).truncatedTo(ChronoUnit.MILLIS))+"\"";
        assertTrue(original.contains(old));byte[] nativeBytes=original.replace(old,shifted).getBytes(StandardCharsets.UTF_8);
        Path dir=Files.createTempDirectory("readiness-synthetic-test-");Path input=dir.resolve("synthetic.json"),output=dir.resolve("masked.json");
        try{
            Files.write(input,nativeBytes);
            var proc=new ProcessBuilder("python3",Path.of("..","scripts","normalize_saved_elmo_agent_readiness.py").toAbsolutePath().normalize().toString(),"--input",input.toString(),"--output",output.toString(),"--project-origin",ORIGIN,"--native-release","v0.8.2").redirectErrorStream(true).start();
            assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue(),"Offline synthetic normalization rejected fixture");
            byte[] masked=Files.readAllBytes(output);var canonical=json.readTree(masked);
            assertEquals(sha(nativeBytes),canonical.path("nativeFileSha256").asText());assertNotEquals(sha(raw),canonical.path("nativeFileSha256").asText());assertEquals(status,canonical.path("reportedCheckStatus").asText());
            assertEquals(status.equals("warn")||status.equals("fail")?2:0,canonical.path("affectedPageCount").asInt());
            return masked;
        }finally{Files.deleteIfExists(output);Files.deleteIfExists(input);Files.deleteIfExists(dir);}
    }
    private ObjectNode readinessRequest(List<String> rules,UUID canonry,UUID browser,UUID serp,UUID delivery,UUID har,UUID traffic,UUID readiness){
        var n=trafficRequest(rules,canonry,browser,serp,delivery,har,traffic);if(readiness!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",ElmoAgentReadinessStoredEvaluator.SOURCE).put("importId",readiness.toString());return n;
    }
    private UUID trafficImport(byte[] raw)throws Exception{
        var source=new CanonryTrafficEventsImportRepository(db,json,tm);
        var receipt=CanonryTrafficEventsReportParser.parse(new CanonryTrafficEventsReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    /** Explicit test-only timestamp-shifted derivative of the sealed pinned synthetic producer.
     * Full UTC hours preserved; no acquisition or network. Positive and empty variants are not original producer output. */
    private byte[] shiftedTraffic(boolean positive)throws Exception{
        byte[] original;try(var in=getClass().getResourceAsStream("/canonry-v7.200.0/synthetic-traffic-events.json")){assertNotNull(in);original=in.readAllBytes();}
        assertEquals("7ca2fdfd284d4adafaaf6fa6e7a07cf6beabd13bf8f1a6f8f511e1ee4c5868c3",sha(original));
        var raw=(ObjectNode)json.readTree(original);Instant base=Instant.parse(raw.path("windowStart").asText());
        Instant shifted=Instant.now().truncatedTo(ChronoUnit.HOURS).minusSeconds((positive?2:4)*3600L);
        Duration delta=Duration.between(base,shifted);var format=new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter();
        shiftFullHours(raw,delta,format);
        if(!positive){var row=(ObjectNode)raw.path("events").get(1);row.put("verificationUnattributedHits",row.path("hits").asInt());row.putArray("verificationManifests");}
        Path dir=Files.createTempDirectory("traffic-synthetic-test-");Path input=dir.resolve("synthetic.json"),output=dir.resolve("masked.json");
        try{
            byte[] nativeBytes=json.writeValueAsBytes(raw);Files.write(input,nativeBytes);
            var proc=new ProcessBuilder("python3",Path.of("..","scripts","normalize_saved_canonry_traffic_events.py").toAbsolutePath().normalize().toString(),"--input",input.toString(),"--output",output.toString(),"--project-origin",ORIGIN,"--source-id","synthetic-source","--native-release","v7.200.0").redirectErrorStream(true).start();
            assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue(),"Offline synthetic normalization rejected fixture");
            byte[] masked=Files.readAllBytes(output);var canonical=json.readTree(masked);
            assertEquals(sha(nativeBytes),canonical.path("nativeFileSha256").asText());assertNotEquals(sha(original),canonical.path("nativeFileSha256").asText());assertEquals(positive?1:0,canonical.path("counts").path("retainedCount").asInt());
            return masked;
        }finally{Files.deleteIfExists(output);Files.deleteIfExists(input);Files.deleteIfExists(dir);}
    }
    private static void shiftFullHours(JsonNode value,Duration delta,java.time.format.DateTimeFormatter fmt){
        if(value instanceof ObjectNode object){var fields=object.fields();while(fields.hasNext()){var field=fields.next();var v=field.getValue();
            if(v.isTextual()&&v.asText().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:00:00\\.000Z"))object.put(field.getKey(),fmt.format(Instant.parse(v.asText()).plus(delta)));else shiftFullHours(v,delta,fmt);}}
        else if(value.isArray())for(var v:value)shiftFullHours(v,delta,fmt);
    }
    private ObjectNode trafficRequest(List<String> rules,UUID canonry,UUID browser,UUID serp,UUID delivery,UUID har,UUID traffic){
        var n=harRequest(rules,canonry,browser,serp,delivery,har);if(traffic!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",CanonryTrafficEventsStoredEvaluator.SOURCE).put("importId",traffic.toString());return n;
    }
    private UUID harImport(byte[] raw)throws Exception{
        var source=new HarImageResponseImportRepository(db,json,tm);
        var receipt=HarImageResponseReportParser.parse(new HarImageResponseReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),raw);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    /** Explicit test-only timestamp-shifted derivative of sealed synthetic writer,
     * retains relative millisecond deltas; no browser capture or site calls. */
    private byte[] shiftedWriter(boolean positive)throws Exception{
        byte[] original;try(var in=getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-writer-output.har.json")){assertNotNull(in);original=in.readAllBytes();}
        assertEquals("84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9",sha(original));
        var raw=(ObjectNode)json.readTree(original);Instant base=Instant.parse("2026-01-01T00:00:00Z");
        Instant shifted=Instant.now().minusSeconds(positive?120:180).truncatedTo(ChronoUnit.MILLIS);var format=new java.time.format.DateTimeFormatterBuilder().appendInstant(3).toFormatter();
        for(String group:List.of("pages","entries"))for(JsonNode entry:raw.path("log").path(group)){var o=(ObjectNode)entry;Instant before=Instant.parse(o.path("startedDateTime").asText());o.put("startedDateTime",format.format(shifted.plus(Duration.between(base,before))));}
        if(!positive)for(int ordinal:List.of(2,3))((ObjectNode)raw.path("log").path("entries").get(ordinal-1).path("response")).put("status",403);
        Path dir=Files.createTempDirectory("har-synthetic-test-");Path input=dir.resolve("synthetic.json"),output=dir.resolve("masked.json");
        try{
            byte[] nativeBytes=json.writeValueAsBytes(raw);Files.write(input,nativeBytes);
            var proc=new ProcessBuilder("python3",Path.of("..","scripts","normalize_saved_har_image_response.py").toAbsolutePath().normalize().toString(),"--input",input.toString(),"--output",output.toString(),"--project-origin",ORIGIN).redirectErrorStream(true).start();
            assertTrue(proc.waitFor(30,TimeUnit.SECONDS),"Offline synthetic normalization timed out");assertEquals(0,proc.exitValue(),"Offline synthetic normalization rejected fixture");
            byte[] masked=Files.readAllBytes(output);var canonical=json.readTree(masked);
            assertEquals(sha(nativeBytes),canonical.path("nativeFileSha256").asText());assertNotEquals(sha(original),canonical.path("nativeFileSha256").asText());assertEquals(positive?2:0,canonical.path("counts").path("retainedCount").asInt());
            return masked;
        }finally{Files.deleteIfExists(output);Files.deleteIfExists(input);Files.deleteIfExists(dir);}
    }
    private ObjectNode harRequest(List<String> rules,UUID canonry,UUID browser,UUID serp,UUID delivery,UUID har){
        var n=request(rules,canonry,browser,serp,delivery);if(har!=null)((com.fasterxml.jackson.databind.node.ArrayNode)n.get("sourceImports")).addObject().put("source",HarImageResponseStoredEvaluator.SOURCE).put("importId",har.toString());return n;
    }
    private void assertNoData(StoredImportRepository.RuleView r,String reason){
        assertEquals("NO_DATA",r.verdict());assertEquals("COMPLETED",r.status());assertEquals(Boolean.FALSE,r.authorizesMetricPass());
        assertEquals(List.of(reason),r.reasonCodes());assertEquals(List.of(),r.evidenceIds());assertEquals(0,r.matchedEvidenceCount());assertEquals(0,r.omittedEvidenceCount());assertNull(r.serpWitnessGroups());assertEquals(10,json.valueToTree(r).size());
    }
    private ObjectNode deliveryFixture(Instant observed,boolean positive)throws Exception{
        ObjectNode raw=(ObjectNode)json.readTree(LighthouseDeliveryReportParserTest.fixtureBytes());
        raw.put("observedAt",LighthouseDeliveryReportParser.timestamp(observed.truncatedTo(ChronoUnit.MICROS)));raw.put("nativeFileSha256",LighthouseDeliveryReportParser.shaUtf8(key()));
        raw.put("expectedOriginSha256",LighthouseDeliveryReportParser.shaUtf8(ORIGIN));
        if(!positive){
            ObjectNode text=(ObjectNode)raw.path("audits").get(0),cache=(ObjectNode)raw.path("audits").get(1);
            text.put("reportedItemCount",0).put("retainedItemCount",0).put("omittedZeroCount",0).put("omittedUnsupportedCount",0).put("omittedLimitCount",0);text.putArray("items");
            cache.put("state","UNAVAILABLE");for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))cache.putNull(k);cache.putArray("items");
        }
        return raw;
    }
    private UUID deliveryImport(ObjectNode raw)throws Exception{
        byte[] bytes=json.writeValueAsBytes(raw);var source=new LighthouseDeliveryImportRepository(db,json,tm);
        var receipt=LighthouseDeliveryReportParser.parse(new LighthouseDeliveryReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),bytes);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private ObjectNode positionFixture(Instant observed,boolean corrected,boolean own)throws Exception{
        ObjectNode raw=(ObjectNode)json.readTree(SerpAdvancedReportParserTest.fixtureBytes());raw.put("observedAt",observed.truncatedTo(ChronoUnit.SECONDS).toString());raw.put("nativeFileSha256",SerpAdvancedReportParser.shaUtf8(key()));
        raw.put("expectedOriginSha256",SerpAdvancedReportParser.shaUtf8(ORIGIN));raw.put("spellState",corrected?"CORRECTION_REPORTED":"NONE_REPORTED");
        if(corrected){raw.put("correctionType","DID_YOU_MEAN");raw.put("correctedQuerySha256","c".repeat(64));}else{raw.putNull("correctionType");raw.putNull("correctedQuerySha256");}
        var items=(com.fasterxml.jackson.databind.node.ArrayNode)raw.get("items");var snippet=(ObjectNode)items.get(1).get("url");snippet.put("state","USABLE");snippet.put("urlSha256","a".repeat(64));snippet.put("hostSha256",SerpAdvancedReportParser.shaUtf8("example.com"));
        var first=(ObjectNode)items.get(0);first.put("rankGroup",2);first.put("rankAbsolute",6);first.put("page",2);first.put("position","RIGHT");
        var url=(ObjectNode)first.get("url");url.put("state","USABLE");url.put("urlSha256","b".repeat(64));url.put("hostSha256",SerpAdvancedReportParser.shaUtf8(own?"example.com":"sub.example.com"));
        var duplicate=first.deepCopy();duplicate.put("itemOrdinal",6);duplicate.put("rankGroup",3);duplicate.put("rankAbsolute",10);duplicate.put("page",3);duplicate.put("position","LEFT");items.add(duplicate);
        var other=duplicate.deepCopy();other.put("itemOrdinal",7);((ObjectNode)other.get("url")).put("hostSha256",SerpAdvancedReportParser.shaUtf8("other.example.com"));items.add(other);raw.put("nativeItemsCount",7);
        return raw;
    }
    private UUID serpImport(ObjectNode raw)throws Exception{
        byte[] bytes=json.writeValueAsBytes(raw);var source=new SerpAdvancedImportRepository(db,json,tm);
        var receipt=SerpAdvancedReportParser.parse(new SerpAdvancedReportParser.Binding(ws,p,cfg,CATALOG,ORIGIN),UUID.randomUUID(),Instant.now().truncatedTo(ChronoUnit.MICROS),bytes);
        var preview=source.preview(ws,p,OWNER,cfg,ORIGIN,receipt);
        return source.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private UUID canonry(String runId,Instant audited,String engine)throws Exception{
        var imports=new CanonryImportRepository(db,json,tm);var binding=new Binding(ws,p,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"fixture-ref",CanonryConnector.VERSION,"site1","provider-project","example.com");
        String hash="a".repeat(64);var run=imports.create(binding,hash,OWNER,runId,key(),cfg,binding.providerProjectId(),binding.providerProjectName(),binding.expectedDomain(),hash);
        var claim=imports.claim(binding,hash).orElseThrow();
        var connector=new CanonryConnector(binding,g->{
            var intent=imports.reserveRead(claim,binding,hash,g);assertTrue(intent.allowed(),intent.reason());
            String score=CanonryImportRepositoryPostgresTest.SCORE.replace("run1",runId).replace("2026-01-01T10:00:00Z",audited.toString()).replace("\"pagesAudited\":2","\"pagesAudited\":1").replace("\"pagesSkipped\":0","\"pagesSkipped\":1");
            String crawl=CanonryImportRepositoryPostgresTest.CRAWL.replace("run1",runId).replace("\"crawlSchemaVersion\":\"1.0\"","\"crawlSchemaVersion\":\"2.0\"").replace("8.0.0",engine).replace("\"pagesEligible\":2","\"pagesEligible\":1").replace("\"findings\":2","\"findings\":3");
            String page1=CanonryImportRepositoryPostgresTest.PAGE.replace("NODE","node1").replace("PAGE?token=PRIVATE","p1").replace("\"canonicalUrl\":\"https://example.com/p1\"","\"canonicalUrl\":\"https://example.com/other\"").replace("\"fetched\"","\"html\"").replace("\"audited\"","\"success\"");
            String page2=page1.replace("node1","node2").replace("/p1","/p2").replace("\"httpStatus\":200","\"httpStatus\":404").replace("\"auditState\":\"success\"","\"auditState\":\"skipped\"").replace("\"auditScore\":83","\"auditScore\":null");
            var issueRows=List.of(issue("agent-skill-exposure.forms.weak","missing"),issue("eeat-signals.author.missing","missing"),issue("content-extractability.direct-answer.none","info"));
            String body=switch(g.endpoint()){
                case PROJECT,PROJECT_RECHECK->CanonryImportRepositoryPostgresTest.PROJECT;
                case SCORE->score;case CRAWL->crawl;
                case PAGES->"{\"project\":\"site1\",\"runId\":\""+runId+"\",\"hasCrawlData\":true,\"complete\":true,\"termination\":\"complete\",\"inventorySummary\":{\"total\":2},\"total\":2,\"nextCursor\":null,\"pages\":["+page1+","+page2+"]}";
                case ISSUES->"{\"project\":\"site1\",\"runId\":\""+runId+"\",\"runStatus\":\"completed\",\"complete\":true,\"termination\":\"complete\",\"attemptId\":\"attempt1\",\"auditedAt\":\""+audited+"\",\"state\":\"available\",\"coverage\":{\"pageFindings\":\"available\",\"crossPage\":\"available\",\"auditedPages\":1,\"pagesWithFindingEvidence\":1,\"pagesWithoutFindingEvidence\":0,\"omittedFindings\":0},\"total\":3,\"nextCursor\":null,\"issues\":["+String.join(",",issueRows)+"]}";
            };
            byte[] raw=body.getBytes(StandardCharsets.UTF_8);Instant observed=Instant.now();assertTrue(imports.completeRead(claim,intent.intentId(),binding,hash,"COMPLETE",sha(raw),raw.length,observed));return new Reply(200,"application/json",null,raw);
        },Clock.systemUTC());
        var receipt=connector.importExisting(new Request(ws,p,binding.connectorId(),claim.importId(),claim.providerRunId()));
        assertTrue(imports.finish(claim,binding,hash,receipt));return run.id();
    }
    private String issue(String code,String type){
        String factor=code.substring(0,code.indexOf('.')),id="page-issue:"+sha(("[\"page-finding-v1\",\""+factor+"\",\""+code+"\",\""+type+"\"]").getBytes(StandardCharsets.UTF_8));
        return "{\"id\":\""+id+"\",\"stableIdentity\":true,\"code\":\""+code+"\",\"source\":\"page-finding\",\"severity\":null,\"factorId\":\""+factor+"\",\"findingType\":\""+type+"\",\"disposition\":\""+("missing".equals(type)?"actionable":"informational")+"\",\"affectedPages\":1,\"examples\":[{\"url\":\"https://example.com/p1\"}],\"examplesTruncated\":false}";
    }
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(Exception e){throw new AssertionError(e);}}
    private UUID browserImport()throws Exception{
        var receipt=report(Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS),"b".repeat(64));
        var preview=repo.preview(ws,p,OWNER,cfg,ORIGIN,receipt);return repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private ObjectNode request(List<String> rules,UUID canonry,UUID browser,UUID serp,UUID delivery){
        var n=json.createObjectNode().put("configVersionId",cfg.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",90);
        var ids=n.putArray("ruleIds");rules.forEach(ids::add);n.putArray("importantUrlSha256");var sources=n.putArray("sourceImports");
        if(canonry!=null)sources.addObject().put("source","CANONRY").put("importId",canonry.toString());
        if(browser!=null)sources.addObject().put("source",BrowserComparisonStoredEvaluator.SOURCE).put("importId",browser.toString());
        if(serp!=null)sources.addObject().put("source",SerpAdvancedStoredEvaluator.SOURCE).put("importId",serp.toString());
        if(delivery!=null)sources.addObject().put("source",LighthouseDeliveryStoredEvaluator.SOURCE).put("importId",delivery.toString());return n;
    }
    private ObjectNode normalizeLinks(StoredImportRepository.RuleView rule,List<StoredImportService.EvidenceView> evidence){
        var rows=new HashMap<UUID,String>();for(var e:evidence)rows.put(e.evidenceId(),e.source()+":"+e.kind()+":"+e.ordinal());
        var node=(ObjectNode)json.valueToTree(rule);var links=(com.fasterxml.jackson.databind.node.ArrayNode)node.get("evidenceIds");
        for(int i=0;i<links.size();i++)links.set(i,com.fasterxml.jackson.databind.node.TextNode.valueOf(rows.get(UUID.fromString(links.get(i).asText()))));return node;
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
    private ObjectNode launch(StoredImportService.PlanView p){return json.createObjectNode().put("planId",p.planId().toString()).put("planHash",p.planHash());}
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(StoredImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Browser comparison fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
