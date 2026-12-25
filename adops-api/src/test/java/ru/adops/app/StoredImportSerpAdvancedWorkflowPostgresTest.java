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
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParserTest;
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
class StoredImportSerpAdvancedWorkflowPostgresTest {
    private static final String PW="serp-advanced-workflow-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'SERP advanced workflow fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new BrowserComparisonImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void actualV14PositiveMissingStaleAndMixedPriorFamiliesWithFrozenReplay()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);
        List<String> rules=List.of("N-44","N-45","N-46");UUID saved=serpImport(Instant.now().minusSeconds(120),true);
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,request(rules,null,null,saved)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,request(rules,null,null,saved)));
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,request(List.of("N-44","M-12"),null,null,saved)));
        var plan=service.create(ws,p,OWNER,request(rules,null,null,saved));
        assertEquals(StoredImportEvaluator.REVISION_V14,plan.evaluatorRevision());assertEquals(rules,plan.supportedRuleIds());
        var snapshot=json.valueToTree(plan).path("sources").get(0);
        assertEquals(14,snapshot.size());assertEquals(37,snapshot.path("receipt").size());assertFalse(snapshot.path("receipt").has("items"));
        assertEquals(SerpAdvancedReportParser.shaUtf8("example.com"),snapshot.path("declaredProjectHostSha256").asText());assertFalse(snapshot.has("proof"));
        String idem=key();var run=service.launch(ws,p,OWNER,idem,launch(plan));var results=service.rules(ws,p,VIEWER,run.runId()).items();var evidence=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals(StoredImportEvaluator.REVISION_V14,run.evaluatorRevision());assertEquals(3,run.verdictCounts().get("PARTIAL").intValue());assertEquals(7,evidence.size());
        var byRule=new HashMap<String,StoredImportRepository.RuleView>();results.forEach(r->byRule.put(r.ruleId(),r));
        for(var r:results){assertEquals("PARTIAL",r.verdict());assertFalse(r.complete());assertEquals(Boolean.FALSE,r.authorizesMetricPass());assertEquals(11,json.valueToTree(r).size());assertNull(r.browserWitnessGroups());assertNull(r.canonryIssueWitnessGroups());}
        assertEquals(1,byRule.get("N-44").evidenceIds().size());assertEquals(2,byRule.get("N-45").evidenceIds().size());assertEquals(4,byRule.get("N-46").evidenceIds().size());
        var snippet=json.valueToTree(byRule.get("N-44").serpWitnessGroups().getFirst());assertEquals(5,snippet.size());assertTrue(snippet.path("declaredProjectHostHashMatch").asBoolean());
        var paa=json.valueToTree(byRule.get("N-45").serpWitnessGroups().getFirst());assertEquals(9,paa.size());assertEquals(2,paa.path("retainedAnswerCount").asInt());
        assertEquals(3,byRule.get("N-46").serpWitnessGroups().size());assertEquals("TOP_LEVEL",json.valueToTree(byRule.get("N-46").serpWitnessGroups().getFirst()).path("referenceLocation").asText());
        for(var row:evidence){assertEquals(8,json.valueToTree(row).size());assertEquals("OWNER_UPLOADED_UNVERIFIED",row.sourceTrust());assertEquals(row.ordinal().intValue(),row.serpRow().flatOrdinal());assertEquals(saved,row.importId());}
        assertEquals(List.of(2,3,4,5,6,7,8),evidence.stream().map(StoredImportService.EvidenceView::ordinal).toList());
        assertFalse(json.writeValueAsString(List.of(plan,results,evidence)).contains("example.com"));
        UUID c=canonry("v14run1",Instant.now().minusSeconds(120),"8.2.0"),browser=browserImport();
        var legacy=service.create(ws,p,OWNER,request(List.of("M-12","M-76","M-23"),c,browser,null));var legacyRun=service.launch(ws,p,OWNER,key(),launch(legacy));
        var oldResults=service.rules(ws,p,VIEWER,legacyRun.runId()).items();var oldRows=service.evidence(ws,p,VIEWER,legacyRun.runId()).items();
        assertEquals(StoredImportEvaluator.REVISION_V13,legacy.evaluatorRevision());
        var all=new ArrayList<>(rules);all.addAll(List.of("M-12","M-76","M-23"));var mixed=service.create(ws,p,OWNER,request(all,c,browser,saved));
        var mixedRun=service.launch(ws,p,OWNER,key(),launch(mixed));var mixedResults=service.rules(ws,p,VIEWER,mixedRun.runId()).items();var mixedRows=service.evidence(ws,p,VIEWER,mixedRun.runId()).items();
        assertEquals(StoredImportEvaluator.REVISION_V14,mixed.evaluatorRevision());assertEquals(6,mixedRun.verdictCounts().get("PARTIAL").intValue());
        assertEquals(oldRows.size()+7,mixedRows.size());var mixedByRule=new HashMap<String,StoredImportRepository.RuleView>();mixedResults.forEach(r->mixedByRule.put(r.ruleId(),r));
        var shared=mixedByRule.get("M-12").evidenceIds().getFirst();assertEquals(shared,mixedByRule.get("M-76").canonryIssueWitnessGroups().getFirst().pageEvidenceId());assertEquals(1,mixedByRule.get("M-23").browserWitnessGroups().size());
        for(var prior:oldResults){var actual=mixedByRule.get(prior.ruleId());assertEquals(prior.verdict(),actual.verdict());assertEquals(prior.reasonCodes(),actual.reasonCodes());assertEquals(prior.matchedEvidenceCount(),actual.matchedEvidenceCount());}
        var missing=service.create(ws,p,OWNER,request(rules,c,null,null));var missingRun=service.launch(ws,p,OWNER,key(),launch(missing));
        assertEquals(0,service.evidence(ws,p,VIEWER,missingRun.runId()).total());for(var r:service.rules(ws,p,VIEWER,missingRun.runId()).items()){assertEquals(List.of("SERP_SOURCE_MISSING_OR_STALE"),r.reasonCodes());assertEquals(List.of(),r.serpWitnessGroups());}
        UUID stale=serpImport(Instant.now().minus(Duration.ofDays(31)),true),empty=serpImport(Instant.now().minusSeconds(120),false);
        for(UUID id:List.of(stale,empty)){
            var pl=service.create(ws,p,OWNER,request(rules,null,null,id));var rr=service.launch(ws,p,OWNER,key(),launch(pl));assertEquals(0,service.evidence(ws,p,VIEWER,rr.runId()).total());
            for(var r:service.rules(ws,p,VIEWER,rr.runId()).items())assertEquals(List.of(id.equals(stale)?"SERP_SOURCE_MISSING_OR_STALE":"NO_ELIGIBLE_RETAINED_SERP_FEATURE"),r.reasonCodes());
        }
        var pending=service.create(ws,p,OWNER,request(rules,null,null,saved));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));assertEquals(results,service.rules(ws,p,VIEWER,run.runId()).items());assertEquals(evidence,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(oldResults,service.rules(ws,p,VIEWER,legacyRun.runId()).items());assertEquals(oldRows,service.evidence(ws,p,VIEWER,legacyRun.runId()).items());
    }
    @Test void actualV14LargeMatchedCountOnlyNewFamilyAndWholePrefix()throws Exception{
        var raw=serpFixture(Instant.now().minusSeconds(120),true);raw.put("nativeItemsCount",90);
        var original=raw.path("items").get(2);var items=raw.putArray("items");
        for(int i=1;i<=90;i++){
            ObjectNode block=original.deepCopy();block.put("itemOrdinal",i);block.put("rankGroup",i);block.put("rankAbsolute",i);
            ObjectNode detail=(ObjectNode)block.get("details");detail.put("questionsState","ARRAY_RETAINED");var questions=detail.putArray("questions");detail.put("otherChildCount",0);
            for(int q=1;q<=30;q++)questions.addObject().put("questionOrdinal",q).put("questionSha256","a".repeat(64)).put("expandedState","NOT_AVAILABLE").putArray("answers");
            for(JsonNode q:questions)((ObjectNode)q).put("otherExpandedCount",0);
            items.add(block);
        }
        byte[] bytes=json.writeValueAsBytes(raw);assertTrue(bytes.length<=SerpAdvancedReportParser.MAX_FILE_BYTES);
        UUID id=serpImport(raw);var service=new StoredImportService(new StoredImportRepository(db,json,tm));
        var plan=service.create(ws,p,OWNER,request(List.of("N-45"),null,null,id));var run=service.launch(ws,p,OWNER,key(),launch(plan));
        var result=service.rules(ws,p,VIEWER,run.runId()).items().getFirst();assertEquals("PARTIAL",result.verdict());assertEquals(2790,result.matchedEvidenceCount());assertEquals(2690,result.omittedEvidenceCount());
        assertEquals(100,result.evidenceIds().size());assertEquals(96,result.serpWitnessGroups().size());assertEquals(100,service.evidence(ws,p,VIEWER,run.runId()).total());
    }
    private ObjectNode serpFixture(Instant observed,boolean positive)throws Exception{
        ObjectNode raw=(ObjectNode)json.readTree(SerpAdvancedReportParserTest.fixtureBytes());raw.put("observedAt",observed.truncatedTo(ChronoUnit.SECONDS).toString());raw.put("nativeFileSha256",SerpAdvancedReportParser.shaUtf8(key()));
        raw.put("expectedOriginSha256",SerpAdvancedReportParser.shaUtf8(ORIGIN));
        var items=(com.fasterxml.jackson.databind.node.ArrayNode)raw.get("items");
        if(positive){var snippet=(ObjectNode)items.get(1).get("url");snippet.put("state","USABLE");snippet.put("urlSha256","a".repeat(64));snippet.put("hostSha256",SerpAdvancedReportParser.shaUtf8("example.com"));}
        else{var first=items.get(0);items.removeAll();items.add(first);}
        return raw;
    }
    private UUID serpImport(Instant observed,boolean positive)throws Exception{return serpImport(serpFixture(observed,positive));}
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
    private ObjectNode request(List<String> rules,UUID canonry,UUID browser,UUID serp){
        var n=json.createObjectNode().put("configVersionId",cfg.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",90);
        var ids=n.putArray("ruleIds");rules.forEach(ids::add);n.putArray("importantUrlSha256");var sources=n.putArray("sourceImports");
        if(canonry!=null)sources.addObject().put("source","CANONRY").put("importId",canonry.toString());
        if(browser!=null)sources.addObject().put("source",BrowserComparisonStoredEvaluator.SOURCE).put("importId",browser.toString());
        if(serp!=null)sources.addObject().put("source",SerpAdvancedStoredEvaluator.SOURCE).put("importId",serp.toString());return n;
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
