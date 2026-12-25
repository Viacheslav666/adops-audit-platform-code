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
class StoredImportSerpPositionWorkflowPostgresTest {
    private static final String PW="serp-position-workflow-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'SERP position workflow fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new BrowserComparisonImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void actualV15DirectPositionAndMixedPriorFamiliesWithFrozenReplay()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);
        UUID saved=serpImport(positionFixture(Instant.now().minusSeconds(120),false,true));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,request(List.of("S-12"),null,null,saved)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,request(List.of("S-12"),null,null,saved)));
        assertCode(400,"INVALID_STORED_PLAN",()->service.create(ws,p,OWNER,request(List.of("S-12","M-12"),null,null,saved)));
        // Prior V14 feature result remains its not-upgraded archived version.
        List<String> features=List.of("N-44","N-45","N-46");var prior=service.create(ws,p,OWNER,request(features,null,null,saved));assertEquals(StoredImportEvaluator.REVISION_V14,prior.evaluatorRevision());
        var priorRun=service.launch(ws,p,OWNER,key(),launch(prior));var priorResults=service.rules(ws,p,VIEWER,priorRun.runId()).items();var priorRows=service.evidence(ws,p,VIEWER,priorRun.runId()).items();
        var plan=service.create(ws,p,OWNER,request(List.of("S-12"),null,null,saved));
        assertEquals(StoredImportEvaluator.REVISION_V15,plan.evaluatorRevision());assertEquals(List.of("S-12"),plan.supportedRuleIds());
        var source=json.valueToTree(plan).path("sources").get(0);assertEquals(14,source.size());assertEquals(37,source.path("receipt").size());assertEquals(SerpAdvancedReportParser.shaUtf8("example.com"),source.path("declaredProjectHostSha256").asText());
        String idem=key();var run=service.launch(ws,p,OWNER,idem,launch(plan));assertEquals(StoredImportEvaluator.REVISION_V15,run.evaluatorRevision());
        var results=service.rules(ws,p,VIEWER,run.runId()).items();var direct=results.getFirst();var rows=service.evidence(ws,p,VIEWER,run.runId()).items();
        assertEquals("PARTIAL",direct.verdict());assertEquals("COMPLETED",direct.status());assertFalse(direct.complete());assertEquals(Boolean.FALSE,direct.authorizesMetricPass());
        assertEquals(List.of("RETAINED_DECLARED_ORGANIC_POSITION"),direct.reasonCodes());assertEquals(List.of("COMPETITOR_SET_AND_RANK_HISTORY","FIXED_CORE_AND_COMPARABLE_DEPTH","INDEPENDENT_QUERY_MARKET_VERIFICATION","MONITORING_CADENCE"),direct.missingSources());
        assertEquals(2,direct.matchedEvidenceCount());assertEquals(0,direct.omittedEvidenceCount());assertEquals(List.of(1,9),rows.stream().map(StoredImportService.EvidenceView::ordinal).toList());
        assertEquals(rows.stream().map(StoredImportService.EvidenceView::evidenceId).toList(),direct.evidenceIds());assertNull(direct.serpWitnessGroups());assertEquals(10,json.valueToTree(direct).size());assertFalse(json.valueToTree(direct).has("serpWitnessGroups"));
        var first=json.valueToTree(rows.getFirst()).path("serpRow");var second=json.valueToTree(rows.getLast()).path("serpRow");
        for(var row:rows){assertEquals(8,json.valueToTree(row).size());assertEquals("OWNER_UPLOADED_UNVERIFIED",row.sourceTrust());assertEquals(saved,row.importId());}
        assertEquals(2,first.path("block").path("rankGroup").asInt());assertEquals(6,first.path("block").path("rankAbsolute").asInt());assertEquals(2,first.path("block").path("page").asInt());assertEquals("RIGHT",first.path("block").path("position").asText());
        assertEquals(1,first.path("itemOrdinal").asInt());assertEquals(6,second.path("itemOrdinal").asInt());assertEquals(first.path("block").path("url").path("urlSha256"),second.path("block").path("url").path("urlSha256"));
        assertFalse(json.writeValueAsString(List.of(plan,results,rows)).contains("example.com"));
        var all=new ArrayList<>(features);all.add("S-12");
        var mixed=service.create(ws,p,OWNER,request(all,null,null,saved));assertEquals(1,json.valueToTree(mixed).path("sources").size());
        var mixedRun=service.launch(ws,p,OWNER,key(),launch(mixed));var mixedResults=service.rules(ws,p,VIEWER,mixedRun.runId()).items();var mixedRows=service.evidence(ws,p,VIEWER,mixedRun.runId()).items();
        assertEquals(StoredImportEvaluator.REVISION_V15,mixed.evaluatorRevision());assertEquals(4,mixedRun.verdictCounts().get("PARTIAL").intValue());assertEquals(priorRows.size()+2,mixedRows.size());
        for(var old:priorResults){var actual=mixedResults.stream().filter(r->r.ruleId().equals(old.ruleId())).findFirst().orElseThrow();assertEquals(old.verdict(),actual.verdict());assertEquals(old.matchedEvidenceCount(),actual.matchedEvidenceCount());assertEquals(old.serpWitnessGroups().size(),actual.serpWitnessGroups().size());assertEquals(11,json.valueToTree(actual).size());}
        UUID c=canonry("v15run1",Instant.now().minusSeconds(120),"8.2.0"),browser=browserImport();
        var oldRules=new ArrayList<>(all);oldRules.addAll(List.of("M-12","M-76","M-23"));
        var nested=service.create(ws,p,OWNER,request(oldRules,c,browser,saved));var nestedRun=service.launch(ws,p,OWNER,key(),launch(nested));var nestedResults=service.rules(ws,p,VIEWER,nestedRun.runId()).items();
        assertEquals(7,nestedRun.verdictCounts().get("PARTIAL").intValue());var byRule=new HashMap<String,StoredImportRepository.RuleView>();nestedResults.forEach(r->byRule.put(r.ruleId(),r));
        assertEquals(byRule.get("M-12").evidenceIds().getFirst(),byRule.get("M-76").canonryIssueWitnessGroups().getFirst().pageEvidenceId());assertEquals(1,byRule.get("M-23").browserWitnessGroups().size());assertNull(byRule.get("S-12").serpWitnessGroups());
        var noSource=service.create(ws,p,OWNER,request(List.of("S-12"),c,null,null));var noRun=service.launch(ws,p,OWNER,key(),launch(noSource));assertNoData(service,noRun.runId(),"FRESH_COMPATIBLE_SERP_REQUIRED");
        UUID corrected=serpImport(positionFixture(Instant.now().minusSeconds(120),true,true)),stale=serpImport(positionFixture(Instant.now().minus(Duration.ofDays(31)),true,true)),other=serpImport(positionFixture(Instant.now().minusSeconds(120),false,false));
        for(var entry:Map.of(corrected,"SERP_QUERY_CORRECTION_REPORTED",stale,"FRESH_COMPATIBLE_SERP_REQUIRED",other,"NO_RETAINED_PROJECT_ORGANIC_POSITION").entrySet()){
            var pl=service.create(ws,p,OWNER,request(List.of("S-12"),null,null,entry.getKey()));var rr=service.launch(ws,p,OWNER,key(),launch(pl));assertNoData(service,rr.runId(),entry.getValue());
        }
        var pending=service.create(ws,p,OWNER,request(List.of("S-12"),null,null,saved));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run,service.launch(ws,p,OWNER,idem,launch(plan)));assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertEquals(plan,service.getPlan(ws,p,VIEWER,plan.planId()));assertEquals(results,service.rules(ws,p,VIEWER,run.runId()).items());assertEquals(rows,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(priorResults,service.rules(ws,p,VIEWER,priorRun.runId()).items());assertEquals(priorRows,service.evidence(ws,p,VIEWER,priorRun.runId()).items());
    }
    private void assertNoData(StoredImportService service,UUID run,String reason){
        var r=service.rules(ws,p,VIEWER,run).items().getFirst();assertEquals("NO_DATA",r.verdict());assertEquals("COMPLETED",r.status());assertEquals(Boolean.FALSE,r.authorizesMetricPass());
        assertEquals(List.of(reason),r.reasonCodes());assertEquals(List.of(),r.evidenceIds());assertEquals(0,r.matchedEvidenceCount());assertEquals(0,r.omittedEvidenceCount());assertNull(r.serpWitnessGroups());assertEquals(0,service.evidence(ws,p,VIEWER,run).total());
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
