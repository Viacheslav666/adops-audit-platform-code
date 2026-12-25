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
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;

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

/** Actual importer -> V9 stored plan/run/evidence across restricted local PostgreSQL; synthetic session-source CSV only. */
class StoredImportGa4AiReferralWorkflowPostgresTest {
    private static final String PW="ga4-ai-stored-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com/";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private Ga4AiReferralImportRepository repo;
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'GA4 AI referral fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new Ga4AiReferralImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void exactStoredWorkflowAndFrozenHistory()throws Exception{
        var store=new StoredImportRepository(db,json,tm);var service=new StoredImportService(store);
        var receipt=parse(ws,cfg,false);var preview=repo.preview(ws,p,OWNER,cfg,ORIGIN,receipt);
        var commit=repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());
        List<String> rules=List.of("M-05","M-13","M-V7");
        var plan=service.create(ws,p,OWNER,request(cfg,commit.importId(),rules,90));
        assertEquals(StoredImportEvaluator.REVISION_V9,plan.evaluatorRevision());assertEquals(new HashSet<>(rules),new HashSet<>(plan.supportedRuleIds()));
        var source=json.valueToTree(plan).path("sources").get(0);
        Set<String> expected=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","hostListRevision","normalizedSha256","declarationSha256",
            "importedAt","observationAt","ageBasis","freshness","sourceTrust","receiptId","expectedOriginSha256","propertyIdSha256","propertyTimezone","currentStartDate","currentEndDate",
            "priorStartDate","priorEndDate","declaredExportedAt","parsedAt","sourceSelection","thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount","rawFileSha256",
            "rawFileBytes","returnedRows","knownReferralPathRows","knownReferralNoPathRows","knownNonReferralRows","unrecognizedSourceRows","coverage","populationCoverageKnown","authorizesMetricPass");
        assertEquals(expected,fields(source));assertEquals(receipt.normalizedSha256(),source.path("normalizedSha256").asText());assertEquals(receipt.declarationSha256(),source.path("declarationSha256").asText());
        assertEquals(receipt.currentEndExclusiveAt(),Instant.parse(source.path("observationAt").asText()));assertEquals("FRESH",source.path("freshness").asText());
        assertTrue(source.get("declaredProviderRowCount").isNull());assertFalse(source.path("populationCoverageKnown").asBoolean(true));
        var stored=scoped(ws,()->db.queryForObject("SELECT sources::text FROM s6_stored_plan WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,plan.planId()));
        var sqlSnapshot=json.readTree(stored).get(0);
        assertEquals(expected,fields(sqlSnapshot));assertEquals(Ga4AiReferralStoredReceiptDecoder.snapshot(sqlSnapshot),Ga4AiReferralStoredReceiptDecoder.snapshot(source));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(cfg,preview.previewId(),rules,90)));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(cfg,UUID.randomUUID(),rules,90)));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws2,p,OWNER,request(cfg,commit.importId(),rules,90)));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->service.create(ws,p,VIEWER,request(cfg,commit.importId(),rules,90)));

        String idem=key();var launch=launch(plan);var run=service.launch(ws,p,OWNER,idem,launch);
        assertEquals(StoredImportEvaluator.REVISION_V9,run.evaluatorRevision());assertEquals(3,run.selected());
        assertEquals(0,run.informative());assertEquals(0,run.coverage().numerator());assertNull(run.quality());
        var results=service.rules(ws,p,VIEWER,run.runId()).items();assertEquals(3,results.size());
        var byRule=new TreeMap<String,StoredImportRepository.RuleView>();results.forEach(x->byRule.put(x.ruleId(),x));
        assertEquals("NO_DATA",byRule.get("M-05").verdict());assertNull(byRule.get("M-05").authorizesMetricPass());
        assertEquals("NO_DATA",byRule.get("M-13").verdict());assertEquals(Boolean.FALSE,byRule.get("M-13").authorizesMetricPass());
        var ai=byRule.get("M-V7");assertEquals("PARTIAL",ai.verdict());assertEquals("COMPLETED",ai.status());assertFalse(ai.complete());
        assertEquals(Boolean.FALSE,ai.authorizesMetricPass());assertEquals(List.of("REPORTED_AI_HOST_REFERRAL_SESSION_ROW"),ai.reasonCodes());
        assertEquals(101,ai.matchedEvidenceCount());assertEquals(1,ai.omittedEvidenceCount());assertEquals(100,ai.evidenceIds().size());
        assertNull(ai.witnessGroups());assertNull(ai.jointWitnessGroups());
        var evidence=service.evidence(ws,p,VIEWER,run.runId()).items();assertEquals(100,evidence.size());
        var byEvidence=new HashMap<UUID,StoredImportService.EvidenceView>();evidence.forEach(x->byEvidence.put(x.evidenceId(),x));
        var aiRows=ai.evidenceIds().stream().map(byEvidence::get).toList();
        assertEquals(3,aiRows.getFirst().ordinal().intValue());assertEquals(102,aiRows.getLast().ordinal().intValue());
        for(var e:evidence){
            assertEquals("OWNER_UPLOADED_UNVERIFIED",e.sourceTrust());assertEquals(receipt.normalizedSha256(),e.normalizedSha256());
            assertEquals(commit.importId(),e.importId());assertNull(e.analyticsRow());assertNull(e.graphRow());assertNull(e.jointRow());assertNull(e.lighthouseResource());assertNull(e.lighthouseAudit());
            assertEquals(e.ordinal().intValue(),e.ga4AiReferralRow().ordinal());assertEquals(Ga4AiReferralStoredEvaluator.Period.PRIOR,e.ga4AiReferralRow().period());
            assertEquals("chatgpt.com",e.ga4AiReferralRow().sourceHost());assertEquals(3L,e.ga4AiReferralRow().reportedSessions());
        }
        // The current positive row is omitted by the first-100 policy; no inference of current absence.
        assertEquals(Set.of("evidenceId","source","importId","normalizedSha256","kind","ordinal","sourceTrust","ga4AiReferralRow"),fields(json.valueToTree(evidence.getFirst())));
        String masked=json.writeValueAsString(List.of(plan,results,evidence));
        for(String raw:List.of("123456789","/fixture-prior-","/fixture-current","/fixture-zero","fixture-unknown"))assertFalse(masked.contains(raw));

        // Fresh table with no positive row differs from stale source, neither yields fake evidence.
        var empty=repo.preview(ws,p,OWNER,cfg,ORIGIN,parse(ws,cfg,true));
        var emptyImport=repo.confirm(ws,p,OWNER,empty.previewId(),empty.previewHash(),key());
        var emptyPlan=service.create(ws,p,OWNER,request(cfg,emptyImport.importId(),List.of("M-V7"),90));
        var emptyRun=service.launch(ws,p,OWNER,key(),launch(emptyPlan));
        var emptyRule=service.rules(ws,p,VIEWER,emptyRun.runId()).items().getFirst();
        assertEquals("NO_DATA",emptyRule.verdict());assertEquals(List.of("NO_RETAINED_POSITIVE_REPORTED_REFERRAL_ROW"),emptyRule.reasonCodes());assertEquals(0,service.evidence(ws,p,VIEWER,emptyRun.runId()).total());
        var stalePlan=service.create(ws,p,OWNER,request(cfg,commit.importId(),List.of("M-V7"),1));
        var staleRun=service.launch(ws,p,OWNER,key(),launch(stalePlan));
        assertEquals("STALE",json.valueToTree(stalePlan).path("sources").get(0).path("freshness").asText());
        assertEquals(List.of("SOURCE_MISSING_OR_STALE"),service.rules(ws,p,VIEWER,staleRun.runId()).items().getFirst().reasonCodes());
        assertEquals(0,service.evidence(ws,p,VIEWER,staleRun.runId()).total());

        // Preserve the immutable selected source and exact same-key run replay across config change.
        var pending=service.create(ws,p,OWNER,request(cfg,commit.importId(),rules,90));UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://other.example/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run.runId(),service.launch(ws,p,OWNER,idem,launch).runId());
        assertCode(409,"STORED_PLAN_STALE",()->service.launch(ws,p,OWNER,key(),launch(pending)));
        assertCode(409,"SOURCE_IMPORT_UNAVAILABLE",()->service.create(ws,p,OWNER,request(next,commit.importId(),rules,90)));
        assertEquals(source,json.valueToTree(service.getPlan(ws,p,VIEWER,plan.planId())).path("sources").get(0));
        assertEquals(evidence,service.evidence(ws,p,VIEWER,run.runId()).items());
        assertEquals(3,service.history(ws,p,VIEWER).total());
        assertCode(404,"STORED_RUN_NOT_FOUND",()->service.evidence(ws2,p,OWNER,run.runId()));
    }
    private ObjectNode request(UUID config,UUID imported,List<String> rules,int age){
        var n=json.createObjectNode().put("configVersionId",config.toString()).put("catalogVersionId",CATALOG).put("maxAgeDays",age);
        var ids=n.putArray("ruleIds");rules.forEach(ids::add);n.putArray("importantUrlSha256");
        n.putArray("sourceImports").addObject().put("source",Ga4AiReferralStoredEvaluator.SOURCE).put("importId",imported.toString());return n;
    }
    private ObjectNode launch(StoredImportService.PlanView p){return json.createObjectNode().put("planId",p.planId().toString()).put("planHash",p.planHash());}
    private static Set<String> fields(JsonNode node){var s=new HashSet<String>();node.fieldNames().forEachRemaining(s::add);return s;}
    private static void assertCode(int status,String code,Runnable work){var e=assertThrows(StoredImportRepository.Problem.class,work::run);assertEquals(status,e.status());assertEquals(code,e.code());}

    private Receipt parse(UUID workspace,UUID config,boolean empty){
        Instant parsed=Instant.now().truncatedTo(ChronoUnit.MICROS);
        LocalDate currentEnd=LocalDate.ofInstant(parsed.minusSeconds(1),ZoneOffset.UTC).minusDays(4),currentStart=currentEnd.minusDays(27),priorEnd=currentStart.minusDays(1),priorStart=priorEnd.minusDays(27);
        String c=currentEnd.toString().replace("-",""),prior=priorStart.toString().replace("-","");
        var table=new StringBuilder("date,sessionSource,sessionMedium,landingPage,sessions\n");
        table.append(c).append(",chatgpt.com,referral,/fixture-zero,0\n");
        table.append(c).append(",fixture-unknown,referral,/fixture-discarded,8\n");
        if(!empty){
            for(int i=1;i<=100;i++)table.append(prior).append(",chatgpt.com,referral,/fixture-prior-").append(i).append(",3\n");
            table.append(c).append(",claude.ai,referral,/fixture-current,2\n");
        }
        return new Ga4AiReferralCsvParser(new Binding(workspace,p,config,CATALOG,ORIGIN),Clock.fixed(parsed,ZoneOffset.UTC))
            .parse(UUID.randomUUID(),new Metadata("123456789","UTC",ORIGIN,currentStart,currentEnd,priorStart,priorEnd,parsed.minusSeconds(1),
                SourceSelection.OWNER_SELECTED_ROWS,QualityDeclaration.UNKNOWN,QualityDeclaration.YES,QualityDeclaration.UNKNOWN,null,true,true,true,true),
                table.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'GA4 AI referral fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
