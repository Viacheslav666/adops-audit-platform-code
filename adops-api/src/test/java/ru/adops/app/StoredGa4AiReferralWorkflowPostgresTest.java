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

/** Actual restricted PostgreSQL V9 stored-result guards; synthetic owner inputs only. */
class StoredGa4AiReferralWorkflowPostgresTest {
    private static final String PW="ga4-ai-referral-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com/";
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


    private static final String SRC="GA4_AI_REFERRAL_CSV", KIND="GA4_AI_REFERRAL_ROW", HASH="f".repeat(64), RULE="M-V7";
    private record Plan(UUID id,String hash,Instant at,JsonNode sources){}
    private Receipt receipt(UUID workspace,int age,int positives){
        Instant parsed=Instant.now().truncatedTo(ChronoUnit.MICROS);
        LocalDate currentEnd=LocalDate.ofInstant(parsed.minusSeconds(1),ZoneOffset.UTC).minusDays(age),currentStart=currentEnd.minusDays(27),priorEnd=currentStart.minusDays(1),priorStart=priorEnd.minusDays(27);
        String c=currentEnd.toString().replace("-",""),q=priorStart.toString().replace("-","");
        var table=new StringBuilder("date,sessionSource,sessionMedium,landingPage,sessions\n");
        table.append(c).append(",chatgpt.com,referral,/zero,0\n");
        table.append(c).append(",claude.ai,referral,/unavailable,~\n");
        table.append(c).append(",fixture-source,referral,/discarded,55\n");
        table.append(c).append(",chatgpt.com,referral,(not set),15\n");
        for(int i=1;i<=positives;i++)table.append(i<=100?q:c).append(",chatgpt.com,referral,/retained-").append(i).append(',').append(i).append('\n');
        return new Ga4AiReferralCsvParser(new Binding(workspace,p,cfg,CATALOG,ORIGIN),Clock.fixed(parsed,ZoneOffset.UTC))
            .parse(UUID.randomUUID(),new Metadata("123456789","UTC",ORIGIN,currentStart,currentEnd,priorStart,priorEnd,parsed.minusSeconds(1),
                SourceSelection.OWNER_SELECTED_ROWS,QualityDeclaration.UNKNOWN,QualityDeclaration.YES,QualityDeclaration.UNKNOWN,null,true,true,true,true),table.toString().getBytes(StandardCharsets.UTF_8));
    }
    private Ga4AiReferralImportRepository.Import commit(Receipt r){
        var pr=repo.preview(ws,p,OWNER,cfg,ORIGIN,r);return repo.confirm(ws,p,OWNER,pr.previewId(),pr.previewHash(),key());
    }
    @Test void exactRetainedRowsFirstHundredFreshnessAndFrozenScope(){
        var receipt=receipt(ws,3,105);var imp=commit(receipt);
        Plan plan=plan(List.of(RULE),List.of(selection(SRC,imp.importId())),90);
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT evaluator_revision FROM s6_stored_plan WHERE id=?",String.class,plan.id())));
        JsonNode source=plan.sources().get(0);assertEquals(39,source.size());
        assertEquals(receipt.normalizedSha256(),source.path("normalizedSha256").asText());
        assertEquals(receipt.declarationSha256(),source.path("declarationSha256").asText());
        assertEquals("OWNER_DECLARED_CURRENT_PERIOD_END",source.path("ageBasis").asText());
        assertEquals(receipt.currentEndExclusiveAt(),Instant.parse(source.path("observationAt").asText()));
        assertEquals(imp.importId().toString(),source.path("importId").asText());
        assertEquals("FRESH",source.path("freshness").asText());
        assertFalse(source.path("populationCoverageKnown").asBoolean(true));assertFalse(source.path("authorizesMetricPass").asBoolean(true));
        JsonNode envelope=sourceData(ws,cfg,imp.importId(),plan.at(),90,false);
        assertEquals(Set.of("source","receipt","confirmation"),keys(envelope));
        assertEquals(source,envelope.path("source"));assertEquals(6,envelope.path("confirmation").size());
        assertEquals(imp.previewHash(),envelope.path("confirmation").path("previewHash").asText());
        assertEquals(receipt.normalizedSha256(),envelope.path("receipt").path("normalizedSha256").asText());
        assertEquals("FRESH",sourceData(ws,cfg,imp.importId(),receipt.currentEndExclusiveAt().plusSeconds(30L*86400),90,false).path("source").path("freshness").asText());
        assertEquals("STALE",sourceData(ws,cfg,imp.importId(),receipt.currentEndExclusiveAt().plusSeconds(30L*86400).plusNanos(1000),90,false).path("source").path("freshness").asText());
        assertEquals("FRESH",sourceData(ws,cfg,imp.importId(),receipt.currentEndExclusiveAt().plusSeconds(7L*86400),7,false).path("source").path("freshness").asText());
        assertEquals("STALE",sourceData(ws,cfg,imp.importId(),receipt.currentEndExclusiveAt().plusSeconds(7L*86400).plusNanos(1000),7,false).path("source").path("freshness").asText());
        assertThrows(DataAccessException.class,()->sourceData(ws,cfg,imp.importId(),receipt.parsedAt().minusNanos(1000),90,false));
        assertThrows(DataAccessException.class,()->sourceData(ws2,cfg,imp.importId(),plan.at(),90,false));
        assertThrows(DataAccessException.class,()->sourceData(ws,UUID.randomUUID(),imp.importId(),plan.at(),90,false));
        assertThrows(DataAccessException.class,()->sourceData(ws,cfg,imp.previewId(),plan.at(),90,false));
        assertThrows(DataAccessException.class,()->scoped(ws,()->db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,SRC,imp.importId(),plan.at().atOffset(ZoneOffset.UTC),90)));
        assertThrows(DataAccessException.class,()->plan(List.of("M-05"),List.of(selection(SRC,imp.importId())),90));
        assertThrows(DataAccessException.class,()->plan(List.of(RULE),List.of(selection(SRC,imp.importId()),selection("CRAWLSEO",imp.importId())),90));
        JsonNode expected=expected(plan);assertEquals("PARTIAL",expected.path("verdict").asText());assertEquals(105,expected.path("matched").asInt());assertEquals(5,expected.path("omitted").asInt());
        assertEquals(100,expected.path("refs").size());
        for(int i=0;i<100;i++){JsonNode e=expected.path("refs").get(i);assertEquals(i+5,e.path("ordinal").asInt());assertEquals(KIND,e.path("kind").asText());}
        // Direct runtime writes cannot attach discarded, zero, unavailable, omitted or foreign evidence.
        for(int slot:List.of(1,2,3,4,105,110))reject(plan,run->insertEvidence(run,imp.importId(),receipt.normalizedSha256(),KIND,slot));
        reject(plan,run->insertEvidence(run,imp.importId(),receipt.normalizedSha256(),"LANDING",5));
        reject(plan,run->insertEvidence(run,imp.importId(),HASH,KIND,5));
        reject(plan,run->insertEvidence(run,UUID.randomUUID(),receipt.normalizedSha256(),KIND,5));
        reject(plan,run->insertResult(run,expected,List.of(),105,105));
        reject(plan,run->{var ids=insertExactEvidence(run,imp.importId(),receipt.normalizedSha256(),expected);Collections.swap(ids,0,1);insertResult(run,expected,ids,105,5);});
        reject(plan,run->{var ids=insertExactEvidence(run,imp.importId(),receipt.normalizedSha256(),expected);insertResult(run,expected,ids,104,4);});
        UUID actual=scoped(ws,()->{UUID run=insertRun(plan);var ids=insertExactEvidence(run,imp.importId(),receipt.normalizedSha256(),expected);insertResult(run,expected,ids,105,5);return run;});
        assertEquals(100,count(ws,"s6_stored_evidence"));assertEquals(1,count(ws,"s6_stored_rule_result"));
        assertEquals(0,count(ws2,"s6_stored_evidence"));assertEquals(0,count(ws2,"s6_stored_rule_result"));
        assertThrows(DataAccessException.class,()->scoped(ws,()->insertEvidence(actual,imp.importId(),receipt.normalizedSha256(),KIND,5)));
        Plan stale=plan(List.of(RULE),List.of(selection(SRC,imp.importId())),1);assertEquals("STALE",stale.sources().get(0).path("freshness").asText());
        JsonNode missing=expected(stale);assertEquals("NO_DATA",missing.path("verdict").asText());assertEquals("SOURCE_MISSING_OR_STALE",missing.path("reasonCodes").get(0).asText());
        reject(stale,run->insertEvidence(run,imp.importId(),receipt.normalizedSha256(),KIND,5));
        scoped(ws,()->{UUID run=insertRun(stale);insertResult(run,missing,List.of(),0,0);return run;});
        var empty=commit(receipt(ws,4,0));var noPositive=plan(List.of(RULE),List.of(selection(SRC,empty.importId())),90);
        JsonNode noData=expected(noPositive);assertEquals("NO_DATA",noData.path("verdict").asText());assertEquals("NO_RETAINED_POSITIVE_REPORTED_REFERRAL_ROW",noData.path("reasonCodes").get(0).asText());
        scoped(ws,()->{UUID run=insertRun(noPositive);insertResult(run,noData,List.of(),0,0);return run;});
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(source,sourceData(ws,cfg,imp.importId(),plan.at(),90,false).path("source"));
        assertEquals(expected,expected(plan));assertThrows(DataAccessException.class,()->sourceData(ws,cfg,imp.importId(),plan.at(),90,true));
    }

    /** Test-only malformed retained envelope with recomputed hashes, independently rejected by V9 read. */
    @Test void independentlyRejectRehashedMalformedStoredReceipt() {
        var r=receipt(ws,3,1);var fake=json.valueToTree(r);((ObjectNode)fake.path("rows").get(4)).put("reportedSessions",0);
        var obj=(ObjectNode)fake;
        obj.put("declarationSha256",db.queryForObject("SELECT s3m_ai_referral_declaration_digest(?::jsonb)",String.class,obj.toString()));
        obj.put("normalizedSha256",db.queryForObject("SELECT s3m_ai_referral_normalized_digest(?::jsonb)",String.class,obj.toString()));
        var ownerDb=new JdbcTemplate(migrator);var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(migrator));
        UUID importId=UUID.randomUUID();
        ownerTx.executeWithoutResult(status->{
            ownerDb.execute("SET LOCAL ROLE adops_owner");ownerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_preview DISABLE TRIGGER s3m_ai_referral_preview_insert");
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_import DISABLE TRIGGER s3m_ai_referral_import_insert");
            Instant created=r.parsedAt(),expires=created.plusSeconds(900);
            String previewHash=Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-preview-hash-v1",ws,p,cfg,CATALOG,r.receiptId(),OWNER,created,expires,obj.path("declarationSha256").asText(),obj.path("normalizedSha256").asText());
            ownerDb.update("INSERT INTO s3_ga4_ai_referral_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,created_by,receipt,preview_hash,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?,?,?)",
                ws,p,r.receiptId(),cfg,CATALOG,r.rawFileSha256(),obj.path("declarationSha256").asText(),OWNER,obj.toString(),previewHash,created.atOffset(ZoneOffset.UTC),expires.atOffset(ZoneOffset.UTC));
            ownerDb.update("INSERT INTO s3_ga4_ai_referral_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by,idem_key,request_sha256,confirm_owner_upload,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,true,?)",
                ws,p,importId,r.receiptId(),cfg,CATALOG,r.rawFileSha256(),obj.path("declarationSha256").asText(),previewHash,OWNER,key(),
                Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-confirm-hash-v1",ws,p,OWNER,r.receiptId(),previewHash,true),created.atOffset(ZoneOffset.UTC));
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_preview ENABLE TRIGGER s3m_ai_referral_preview_insert");
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_import ENABLE TRIGGER s3m_ai_referral_import_insert");
        });
        var ex=assertThrows(DataAccessException.class,()->sourceData(ws,cfg,importId,Instant.now(),90,false));
        assertTrue(ex.getMostSpecificCause().getMessage().contains("INVALID_STORED_SOURCE"));
        assertEquals(0,count(ws,"s6_stored_run"));
    }

    private Map<String,String> selection(String src,UUID id){return Map.of("source",src,"importId",id.toString());}
    private Plan plan(List<String> rules,List<Map<String,String>> selections,int age){
        return scoped(ws,()->{
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,joint_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,'[]','[]',NULL,clock_timestamp(),?)",
             ws,p,id,cfg,CATALOG,OWNER,json.valueToTree(rules).toString(),json.valueToTree(selections).toString(),age,HASH);
            return db.queryForObject("SELECT id,plan_hash,created_at,sources::text FROM s6_stored_plan WHERE id=?",(rs,n)->new Plan(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,OffsetDateTime.class).toInstant(),node(rs.getString(4))),id);
        });
    }
    private JsonNode expected(Plan plan){return scoped(ws,()->node(db.queryForObject("SELECT s6k_expected(x,?)::text FROM s6_stored_plan x WHERE id=?",String.class,RULE,plan.id())));}
    private JsonNode sourceData(UUID w,UUID config,UUID id,Instant at,int age,boolean strict){
        return scoped(w,()->node(db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,w,p,config,SRC,id,at.atOffset(ZoneOffset.UTC),age,strict)));
    }
    private JsonNode node(String text){try{return json.readTree(text);}catch(java.io.IOException e){throw new AssertionError(e);}}
    private static Set<String> keys(JsonNode o){Set<String> k=new HashSet<>();o.fieldNames().forEachRemaining(k::add);return k;}
    private UUID insertRun(Plan plan){UUID run=UUID.randomUUID();db.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",
        ws,p,run,plan.id(),OWNER,plan.hash(),key(),HASH);return run;}
    private UUID insertEvidence(UUID run,UUID imp,String hash,String kind,int slot){UUID id=UUID.randomUUID();
        db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,run,id,SRC,imp,hash,kind,slot);return id;}
    private List<UUID> insertExactEvidence(UUID run,UUID imp,String hash,JsonNode expected){List<UUID> ids=new ArrayList<>();for(JsonNode ref:expected.path("refs"))ids.add(insertEvidence(run,imp,hash,KIND,ref.path("ordinal").asInt()));return ids;}
    private void insertResult(UUID run,JsonNode o,List<UUID> evidence,int matched,int omitted){
        db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count) VALUES(?,?,?,?,?,'COMPLETED',?,false,?::jsonb,?::jsonb,?::jsonb,?,?)",
           ws,p,run,RULE,CATALOG,o.path("verdict").asText(),o.path("reasonCodes").toString(),o.path("missingSources").toString(),json.valueToTree(evidence).toString(),matched,omitted);
    }
    private void reject(Plan plan,java.util.function.Consumer<UUID> attempt){
        tx.executeWithoutResult(status->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());UUID run=insertRun(plan);assertThrows(DataAccessException.class,()->attempt.accept(run));status.setRollbackOnly();});
    }
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'GA4 AI referral fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
