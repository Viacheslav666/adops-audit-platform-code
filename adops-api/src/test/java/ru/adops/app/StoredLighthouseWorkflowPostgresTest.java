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

/** Actual restricted PostgreSQL V8 guard contract. Native synthetic owner uploads only; no site/provider acquisition. */
class StoredLighthouseWorkflowPostgresTest {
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

    private record Plan(UUID id,String hash,Instant at,JsonNode sources){}
    private record Ref(String kind,int slot){}
    private record Outcome(String rule,String verdict,String reason,List<String> missing,List<Ref> refs){}
    private static final List<String> RULES=List.of("M-13","M-14","M-17","S-04");
    private static final String HASH="f".repeat(64);

    @Test void exactBoundarySlotsWholePositiveEvidenceAndFrozenHistory()throws Exception{
        Instant observed=Instant.now().minusSeconds(10).truncatedTo(ChronoUnit.MICROS);
        Receipt receipt=parse(cfg,rawReport(observed,"BOUNDARY",true));
        var committed=commit(receipt);
        Plan plan=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",committed.importId())),90,null);
        assertEquals("stored-import-evaluator-v8",revision(plan.id()));
        JsonNode source=plan.sources().get(0);
        assertEquals(Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256","rawFileSha256","rawFileBytes","formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass"),keys(source));
        assertEquals(receipt.normalizedSha256(),source.path("normalizedSha256").asText());
        assertEquals(committed.importId().toString(),source.path("importId").asText());
        assertFalse(source.path("populationCoverageKnown").asBoolean(true));assertFalse(source.path("authorizesMetricPass").asBoolean(true));
        assertEquals(observed,Instant.parse(source.path("observationAt").asText()));
        assertEquals("OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME",source.path("ageBasis").asText());
        assertEquals(javaDeclaration(receipt),source.path("bindingRevision").asText());
        for(JsonNode a:source.path("lighthouseAudits")){assertEquals(500,a.path("reportedItemCount").asInt());assertEquals(2,a.path("retainedItemCount").asInt());assertFalse(a.has("items"));}
        JsonNode envelope=sourceData(ws,cfg,committed.importId(),plan.at(),90,false);
        assertEquals(Set.of("source","receipt","confirmation"),keys(envelope));
        assertEquals(source,envelope.path("source"));
        JsonNode confirm=envelope.path("confirmation");
        assertEquals(Set.of("importId","previewHash","confirmOwnerUpload","confirmExistingOwnerReport","previewCreatedAt","previewExpiresAt","importedAt"),keys(confirm));
        assertTrue(confirm.path("confirmOwnerUpload").asBoolean());assertTrue(confirm.path("confirmExistingOwnerReport").asBoolean());
        assertEquals(Duration.ofSeconds(900),Duration.between(Instant.parse(confirm.path("previewCreatedAt").asText()),Instant.parse(confirm.path("previewExpiresAt").asText())));
        assertEquals("FRESH",sourceData(ws,cfg,committed.importId(),observed.plusSeconds(86400),1,false).path("source").path("freshness").asText());
        assertEquals("STALE",sourceData(ws,cfg,committed.importId(),observed.plusSeconds(86400).plusNanos(1000),1,false).path("source").path("freshness").asText());
        assertThrows(DataAccessException.class,()->sourceData(ws2,cfg,committed.importId(),plan.at(),90,false));
        assertThrows(DataAccessException.class,()->scoped(ws,()->db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,"LIGHTHOUSE_REPORT",committed.importId(),OffsetDateTime.ofInstant(plan.at(),ZoneOffset.UTC),90)));
        assertThrows(DataAccessException.class,()->plan(List.of("M-05"),List.of(selection("LIGHTHOUSE_REPORT",committed.importId())),90,null));
        assertThrows(DataAccessException.class,()->plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",committed.importId()),selection("LIGHTHOUSE_REPORT",committed.importId())),90,null));

        List<Outcome> outcomes=List.of(partial("M-13",1,500),partial("M-14",501,1000),partial("M-17",1001,1500),availability());
        for(Outcome o:outcomes)assertExpected(plan,committed.importId(),o);
        // Reject direct evidence writes before any deferred completeness constraint can fire.
        rejectWrite(plan,run->insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",2));
        rejectWrite(plan,run->insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1501));
        rejectWrite(plan,run->insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_AUDIT",4));
        rejectWrite(plan,run->insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"PAGE",1));
        rejectWrite(plan,run->insertEvidence(run,committed.importId(),HASH,"LIGHTHOUSE_RESOURCE",1));
        rejectWrite(plan,run->insertEvidence(run,UUID.randomUUID(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1));
        // Forged direct results use valid stored refs but incorrect order or kind or incomplete links.
        rejectResult(plan,run->{
            UUID a=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1),b=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",500);
            insertResult(run,outcomes.getFirst(),List.of(b,a),2,0);
        });
        rejectResult(plan,run->{
            UUID a=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1);
            insertResult(run,outcomes.getFirst(),List.of(a),1,0);
        });
        rejectResult(plan,run->{
            UUID a=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_AUDIT",1),b=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_AUDIT",2);
            insertResult(run,outcomes.getFirst(),List.of(a,b),2,0);
        });
        rejectResult(plan,run->insertResult(run,noData("M-13","NO_RETAINED_LIGHTHOUSE_RESOURCE",false),List.of(),0,0));
        rejectResult(plan,run->{
            UUID a=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1),b=insertEvidence(run,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",500);
            insertResult(run,outcomes.getFirst(),List.of(a,b),3,1);
        });
        UUID actual=commitRun(plan,committed.importId(),receipt.normalizedSha256(),outcomes);
        assertEquals(9,count(ws,"s6_stored_evidence"));assertEquals(4,count(ws,"s6_stored_rule_result"));
        assertEquals(0,count(ws2,"s6_stored_evidence"));assertEquals(0,count(ws2,"s6_stored_rule_result"));
        assertThrows(DataAccessException.class,()->scoped(ws,()->insertEvidence(actual,committed.importId(),receipt.normalizedSha256(),"LIGHTHOUSE_RESOURCE",1)));
        for(String table:List.of("s6_stored_plan","s6_stored_run","s6_stored_evidence","s6_stored_rule_result")){
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
            assertThrows(DataAccessException.class,()->scoped(ws,()->{db.execute("TRUNCATE "+table);return true;}));
        }
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(source,sourceData(ws,cfg,committed.importId(),plan.at(),90,false).path("source"));
        assertThrows(DataAccessException.class,()->sourceData(ws,cfg,committed.importId(),plan.at(),90,true));
        for(Outcome o:outcomes)assertExpected(plan,committed.importId(),o);
    }

    @Test void emptyUnavailableAbsentStaleAndMixedEffectiveLegacyGuards()throws Exception{
        Instant observed=Instant.now().minusSeconds(10).truncatedTo(ChronoUnit.MICROS);
        var empty=commit(parse(cfg,rawReport(observed,"EMPTY",true)));
        Plan ep=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",empty.importId())),90,null);
        List<Outcome> zero=List.of(noData("M-13","NO_RETAINED_LIGHTHOUSE_RESOURCE",false),noData("M-14","NO_RETAINED_LIGHTHOUSE_RESOURCE",false),noData("M-17","NO_RETAINED_LIGHTHOUSE_RESOURCE",false),availability());
        for(Outcome o:zero)assertExpected(ep,empty.importId(),o);
        commitRun(ep,empty.importId(),empty.receipt().normalizedSha256(),zero);
        assertEquals(3,count(ws,"s6_stored_evidence"));
        var limited=commit(parse(cfg,rawReport(observed,"LIMIT",true)));
        Plan lp=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",limited.importId())),90,null);
        var js=lp.sources().get(0).path("lighthouseAudits").get(0);
        assertEquals(105,js.path("reportedItemCount").asInt());assertEquals(100,js.path("retainedItemCount").asInt());assertEquals(5,js.path("omittedLimitCount").asInt());
        List<Outcome> cap=List.of(partial("M-13",java.util.stream.IntStream.rangeClosed(1,100).toArray()),partial("M-14",501),noData("M-17","NO_RETAINED_LIGHTHOUSE_RESOURCE",false),availability());
        for(Outcome o:cap)assertExpected(lp,limited.importId(),o);
        commitRun(lp,limited.importId(),limited.receipt().normalizedSha256(),cap);
        assertEquals(107,count(ws,"s6_stored_evidence")); // 3 prior metadata + exactly 100+1+3 retained new refs.
        var unavailable=commit(parse(cfg,rawReport(observed,"MISSING",false)));
        Plan up=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",unavailable.importId())),90,null);
        assertExpected(up,unavailable.importId(),noData("M-17","LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE",false));
        assertExpected(up,unavailable.importId(),noData("S-04","LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE",false));
        rejectWrite(up,run->insertEvidence(run,unavailable.importId(),unavailable.receipt().normalizedSha256(),"LIGHTHOUSE_AUDIT",3));
        var explicitUnavailable=commit(parse(cfg,rawReport(observed,"UNAVAILABLE",false)));
        Plan mp=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",explicitUnavailable.importId())),90,null);
        assertEquals("UNAVAILABLE",mp.sources().get(0).path("lighthouseAudits").get(2).path("state").asText());
        assertExpected(mp,explicitUnavailable.importId(),noData("M-17","LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE",false));
        assertExpected(mp,explicitUnavailable.importId(),noData("S-04","LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE",false));
        var pending=repo.preview(ws,p,OWNER,cfg,DOMAIN,parse(cfg,rawReport(observed.minusSeconds(100),"EMPTY",true)));
        assertThrows(DataAccessException.class,()->plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",pending.previewId())),90,null));
        var stale=commit(parse(cfg,rawReport(observed.minusSeconds(2*86400),"EMPTY",true)));
        Plan sp=plan(RULES,List.of(selection("LIGHTHOUSE_REPORT",stale.importId())),1,null);
        for(String r:RULES)assertExpected(sp,stale.importId(),noData(r,"FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED",true));
        rejectWrite(sp,run->insertEvidence(run,stale.importId(),stale.receipt().normalizedSha256(),"LIGHTHOUSE_AUDIT",1));
        UUID legacy=gscPage();
        Plan absent=plan(RULES,List.of(selection("GSC_PAGE_CSV",legacy)),90,null);
        assertEquals("stored-import-evaluator-v8",revision(absent.id()));
        for(String r:RULES)assertExpected(absent,null,noData(r,"FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED",true));
        assertThrows(DataAccessException.class,()->plan(RULES,List.of(selection("GSC_PAGE_CSV",legacy)),90,"[]"));

        // Both existing joint and graph layers still independently derive and guard their own outcomes.
        Plan mixed=plan(List.of("M-13","N-05","F-08","N-17","F-07","M-38","M-12","M-05"),
            List.of(selection("LIGHTHOUSE_REPORT",empty.importId())),90,"[]");
        assertEquals("stored-import-evaluator-v8",revision(mixed.id()));assertExpected(mixed,empty.importId(),zero.getFirst());
        scoped(ws,()->{
            assertEquals("stored-import-evaluator-v7",db.queryForObject("SELECT s6j_legacy_revision(rule_ids,sources,true,true) FROM s6_stored_plan WHERE id=?",String.class,mixed.id()));
            assertEquals("stored-import-evaluator-v6",db.queryForObject("SELECT s6j_legacy_revision(rule_ids,sources,false,true) FROM s6_stored_plan WHERE id=?",String.class,mixed.id()));
            assertEquals("stored-import-evaluator-v5",db.queryForObject("SELECT s6h_legacy_revision(x) FROM s6_stored_plan x WHERE id=?",String.class,mixed.id()));
            assertTrue(node(db.queryForObject("SELECT s6i_expected(x,'N-05')::text FROM s6_stored_plan x WHERE id=?",String.class,mixed.id())).path("jointWitnessGroups").isArray());
            assertTrue(node(db.queryForObject("SELECT s6h_expected(x,'N-17')::text FROM s6_stored_plan x WHERE id=?",String.class,mixed.id())).path("witnessGroups").isArray());
            assertEquals("NO_DATA",node(db.queryForObject("SELECT s6e_expected(x,'M-38')::text FROM s6_stored_plan x WHERE id=?",String.class,mixed.id())).path("verdict").asText());
            assertEquals("NO_DATA",node(db.queryForObject("SELECT s6d_expected(x,'M-12')::text FROM s6_stored_plan x WHERE id=?",String.class,mixed.id())).path("verdict").asText());
            return true;
        });
        // The V8 result guard must not bypass existing whole-witness checks in mixed plans.
        rejectResult(mixed,run->insertResult(run,new Outcome("N-05","NO_DATA","JOINT_POLICY_REQUIRED",List.of(),List.of()),List.of(),0,0));
        rejectResult(mixed,run->insertResult(run,new Outcome("N-17","NO_DATA","GRAPH_POLICY_REQUIRED",List.of(),List.of()),List.of(),0,0));
    }

    private LighthouseReportImportRepository.Import commit(Receipt receipt){var preview=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt);return repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());}
    private byte[] rawReport(Instant observed,String shape,boolean measuredImage){
        String page="https://example.com/synthetic-ci-page";
        ObjectNode file=json.createObjectNode().put("lighthouseVersion","12.8.2").put("gatherMode","navigation")
            .put("requestedUrl",page).put("mainDocumentUrl",page).put("finalDisplayedUrl",page).put("finalUrl",page)
            .put("fetchTime",observed.toString());
        file.putArray("runWarnings");file.putNull("runtimeError");
        file.putObject("configSettings").put("formFactor","mobile").putObject("screenEmulation")
            .put("disabled",false).put("mobile",true).put("width",412).put("height",823).put("deviceScaleFactor",1.75);
        ObjectNode audits=file.putObject("audits");
        for(String name:List.of("unused-javascript","unused-css-rules","uses-responsive-images")){
            if(!measuredImage&&name.equals("uses-responsive-images")){
                if(shape.equals("UNAVAILABLE"))audits.putObject(name).put("id",name).put("scoreDisplayMode","manual").putNull("score");
                continue;
            }
            var rows=audits.putObject(name).put("id",name).put("scoreDisplayMode","metricSavings").put("score",0.5).putObject("details").put("type","opportunity").putArray("items");
            if(shape.equals("BOUNDARY"))for(int i=1;i<=500;i++)rows.addObject().put("url","https://cdn.example.net/synthetic.js").put("totalBytes",2000).put("wastedBytes",i==1||i==500?100:0);
            if(shape.equals("LIMIT")){
                int n=name.equals("unused-javascript")?105:name.equals("unused-css-rules")?1:0;
                for(int i=1;i<=n;i++)rows.addObject().put("url","https://cdn.example.net/synthetic.js").put("totalBytes",2000).put("wastedBytes",100);
            }
        }
        return file.toString().getBytes(StandardCharsets.UTF_8);
    }
    private UUID gscPage(){
        var g=new GscPageImportRepository(db,new ObjectMapper(),tm);var parser=new ru.adops.app.connector.gsc.GscPageCsvParser(new ru.adops.app.connector.gsc.GscPageCsvParser.Binding(ws,p,cfg,DOMAIN),Clock.systemUTC());
        var date=LocalDate.now(ZoneId.of("America/Los_Angeles")).minusDays(7);
        var meta=new ru.adops.app.connector.gsc.GscPageCsvParser.Metadata("sc-domain:example.com",date,date,ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType.WEB,ru.adops.app.connector.gsc.SearchConsoleConnector.Scope.OVERALL,true,null,null,null,true,ru.adops.app.connector.gsc.GscPageCsvParser.CsvLocale.EN,ru.adops.app.connector.gsc.GscPageCsvParser.Delimiter.COMMA,ru.adops.app.connector.gsc.GscPageCsvParser.Decimal.DOT,ru.adops.app.connector.gsc.GscPageCsvParser.CtrFormat.PERCENT_SUFFIX,new ru.adops.app.connector.gsc.GscPageCsvParser.Mapping(0,1,2,3,4));
        var preview=g.preview(ws,p,OWNER,cfg,DOMAIN,parser.parse(UUID.randomUUID(),meta,"URL,Clicks,Impressions,CTR,Position\nhttps://example.com/synthetic,1,10,10%,4\n".getBytes(StandardCharsets.UTF_8)));
        return g.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()).importId();
    }
    private Map<String,String> selection(String kind,UUID id){return Map.of("source",kind,"importId",id.toString());}
    private Plan plan(List<String> rules,List<Map<String,String>> selections,int age,String joint){
        return scoped(ws,()->{
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,joint_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,'[]','[]',?::jsonb,clock_timestamp(),?)",
             ws,p,id,cfg,CATALOG,OWNER,json.valueToTree(rules).toString(),json.valueToTree(selections).toString(),age,joint,HASH);
            return db.queryForObject("SELECT id,plan_hash,created_at,sources::text FROM s6_stored_plan WHERE id=?",(rs,n)->new Plan(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class).toInstant(),node(rs.getString(4))),id);
        });
    }
    private String revision(UUID id){return scoped(ws,()->db.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,id));}
    private JsonNode sourceData(UUID w,UUID config,UUID id,Instant at,int age,boolean strict){
        return scoped(w,()->node(db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,w,p,config,"LIGHTHOUSE_REPORT",id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strict)));
    }
    private JsonNode node(String text){try{return json.readTree(text);}catch(java.io.IOException e){throw new AssertionError(e);}}
    private static Set<String> keys(JsonNode o){Set<String> k=new HashSet<>();o.fieldNames().forEachRemaining(k::add);return k;}
    private String javaDeclaration(Receipt r){
        JsonNode j=json.valueToTree(r);List<String> tokens=new ArrayList<>(List.of("lighthouse-owner-declaration-v1"));
        for(String k:List.of("workspaceId","projectId","configVersionId","catalogVersionId","expectedDomain","normalizerRevision","sourceVersion","sourceTrust","declaredOrigin","pageUrlSha256"))tokens.add(j.path(k).asText());
        tokens.add(new java.time.format.DateTimeFormatterBuilder().appendInstant(6).toFormatter().format(r.observedAt()));
        for(String k:List.of("rawFileSha256","rawFileBytes","formFactor"))tokens.add(j.path(k).asText());
        for(String k:List.of("width","height","dprMilli"))tokens.add(j.path("configuredViewport").path(k).asText());
        for(String k:List.of("populationCoverageKnown","authorizesMetricPass"))tokens.add(j.path(k).asText());
        var out=new java.io.ByteArrayOutputStream();
        for(String value:tokens){byte[] b=value.getBytes(StandardCharsets.UTF_8);out.writeBytes(("V"+b.length+":").getBytes(StandardCharsets.UTF_8));out.writeBytes(b);out.write(';');}
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(out.toByteArray()));}
        catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static List<String> missing(String rule,boolean freshMissing){
        List<String> x=new ArrayList<>(switch(rule){
            case "M-13"->List.of("ACTUAL_TRANSFER_BYTES","INTERACTION_COVERAGE","TEMPLATE_BUDGET");
            case "M-14"->List.of("ACTUAL_TRANSFER_BYTES","INTERACTION_COVERAGE","RENDER_BLOCKING_DIAGNOSTICS","TEMPLATE_BUDGET");
            case "M-17"->List.of("ACTUAL_DISPLAYED_IMAGE_DIMENSIONS","ACTUAL_IMAGE_FORMAT","ACTUAL_NATURAL_IMAGE_DIMENSIONS","GALLERY_VIEWPORT_REVIEW","IMAGE_QUALITY_REVIEW");
            default->List.of("EXPECTED_TEMPLATE_DEVICE_INVENTORY","INDEPENDENT_TRANSFER_VALIDATION","UNCOVERED_TEMPLATE_DEVICE_MEASUREMENTS");
        });if(freshMissing)x.add("FRESH_COMPATIBLE_IMPORT");Collections.sort(x);return x;
    }
    private static Outcome noData(String rule,String reason,boolean freshMissing){return new Outcome(rule,"NO_DATA",reason,missing(rule,freshMissing),List.of());}
    private static Outcome partial(String rule,int... slots){
        String reason=switch(rule){case "M-13"->"RETAINED_UNUSED_JS_DIAGNOSTIC_CANDIDATE";case "M-14"->"RETAINED_UNUSED_CSS_DIAGNOSTIC_CANDIDATE";default->"RETAINED_RESPONSIVE_IMAGE_SIZE_CANDIDATE";};
        return new Outcome(rule,"PARTIAL",reason,missing(rule,false),Arrays.stream(slots).mapToObj(n->new Ref("LIGHTHOUSE_RESOURCE",n)).toList());
    }
    private static Outcome availability(){return new Outcome("S-04","PARTIAL","RETAINED_LIGHTHOUSE_DIAGNOSTIC_AVAILABILITY",missing("S-04",false),List.of(new Ref("LIGHTHOUSE_AUDIT",1),new Ref("LIGHTHOUSE_AUDIT",2),new Ref("LIGHTHOUSE_AUDIT",3)));}
    private void assertExpected(Plan plan,UUID imp,Outcome expected){
        JsonNode actual=scoped(ws,()->node(db.queryForObject("SELECT s6j_expected(x,?)::text FROM s6_stored_plan x WHERE id=?",String.class,expected.rule(),plan.id())));
        assertEquals(expected.verdict(),actual.path("verdict").asText());assertEquals(json.valueToTree(List.of(expected.reason())),actual.path("reasonCodes"));
        assertEquals(json.valueToTree(expected.missing()),actual.path("missingSources"));assertEquals(expected.refs().size(),actual.path("matched").asInt());assertEquals(0,actual.path("omitted").asInt());
        var refs=json.createArrayNode();for(Ref ref:expected.refs())refs.addObject().put("source","LIGHTHOUSE_REPORT").put("importId",imp.toString()).put("kind",ref.kind()).put("ordinal",ref.slot());
        assertEquals(refs,actual.path("refs"));
    }
    private UUID insertRun(Plan plan){
        UUID run=UUID.randomUUID();
        db.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",
            ws,p,run,plan.id(),OWNER,plan.hash(),key(),HASH);return run;
    }
    private UUID insertEvidence(UUID run,UUID imp,String hash,String kind,int slot){
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",
            ws,p,run,id,"LIGHTHOUSE_REPORT",imp,hash,kind,slot);return id;
    }
    private void insertResult(UUID run,Outcome o,List<UUID> evidence,int matched,int omitted){
        db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count) VALUES(?,?,?,?,?,'COMPLETED',?,false,?::jsonb,?::jsonb,?::jsonb,?,?)",
            ws,p,run,o.rule(),CATALOG,o.verdict(),json.valueToTree(List.of(o.reason())).toString(),json.valueToTree(o.missing()).toString(),json.valueToTree(evidence).toString(),matched,omitted);
    }
    private UUID commitRun(Plan plan,UUID imp,String hash,List<Outcome> outcomes){
        return scoped(ws,()->{UUID run=insertRun(plan);for(Outcome o:outcomes){List<UUID> links=new ArrayList<>();for(Ref r:o.refs())links.add(insertEvidence(run,imp,hash,r.kind(),r.slot()));insertResult(run,o,links,links.size(),0);}return run;});
    }
    private void rejectWrite(Plan plan,java.util.function.Consumer<UUID> attempt){
        tx.executeWithoutResult(status->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());UUID run=insertRun(plan);assertThrows(DataAccessException.class,()->attempt.accept(run));status.setRollbackOnly();});
    }
    private void rejectResult(Plan plan,java.util.function.Consumer<UUID> attempt){
        tx.executeWithoutResult(status->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());UUID run=insertRun(plan);assertThrows(DataAccessException.class,()->attempt.accept(run));status.setRollbackOnly();});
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
