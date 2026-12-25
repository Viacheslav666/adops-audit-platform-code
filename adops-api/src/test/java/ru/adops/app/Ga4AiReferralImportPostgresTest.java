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

/** Actual restricted PostgreSQL storage, synthetic owner-normalized CSV only; no site/provider acquisition. */
class Ga4AiReferralImportPostgresTest {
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


    @Test void ownerReceiptDigestImmutableScopedDedupAndReplay()throws Exception{
        var fixture=fixture(Instant.now().truncatedTo(ChronoUnit.MICROS));
        Receipt receipt=parse(ws,cfg,fixture,SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L);
        assertEquals(7,receipt.returnedRows());assertEquals(3,receipt.knownReferralPathRows());assertEquals(1,receipt.knownReferralNoPathRows());
        assertEquals(1,receipt.knownNonReferralRows());assertEquals(2,receipt.unrecognizedSourceRows());assertFalse(receipt.populationCoverageKnown());assertFalse(receipt.authorizesMetricPass());
        assertEquals("POSITIVE",receipt.rows().get(0).sessionsState().name());assertEquals(42L,receipt.rows().get(0).reportedSessions().longValue());
        assertEquals("EXPLICIT_ZERO",receipt.rows().get(1).sessionsState().name());assertEquals(0L,receipt.rows().get(1).reportedSessions().longValue());
        assertEquals("UNAVAILABLE",receipt.rows().get(2).sessionsState().name());assertNull(receipt.rows().get(2).reportedSessions());
        String masked=json.writeValueAsString(receipt);
        assertFalse(masked.contains("/fixture-alpha"));assertFalse(masked.contains("fixture-unknown"));assertFalse(masked.contains("123456789"));
        assertTrue(masked.contains("\"declaredExportedAt\":\""+Ga4AiReferralCsvParser.canonicalInstant(receipt.declaredExportedAt())+"\""));
        assertEquals(receipt.declarationSha256(),db.queryForObject("SELECT s3m_ai_referral_declaration_digest(?::jsonb)",String.class,masked));
        assertEquals(receipt.normalizedSha256(),db.queryForObject("SELECT s3m_ai_referral_normalized_digest(?::jsonb)",String.class,masked));
        assertEquals("00000002c3a4",db.queryForObject("SELECT encode(s3f_digest_field('ä'),'hex')",String.class));
        assertEquals("ffffffff",db.queryForObject("SELECT encode(s3f_digest_field(NULL),'hex')",String.class));

        var preview=repo.preview(ws,p,OWNER,cfg,ORIGIN,receipt);
        var duplicateReceipt=parse(ws,cfg,fixture,SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L);
        assertEquals(receipt.declarationSha256(),duplicateReceipt.declarationSha256());
        var duplicate=repo.preview(ws,p,OTHER,cfg,ORIGIN,duplicateReceipt);
        assertEquals(receipt.receiptId(),preview.previewId());assertNotEquals(receipt.normalizedSha256(),preview.previewHash());
        assertEquals(Duration.ofMinutes(15),Duration.between(preview.createdAt(),preview.expiresAt()));
        assertEquals(Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-preview-hash-v1",ws,p,cfg,CATALOG,preview.previewId(),OWNER,preview.createdAt(),preview.expiresAt(),receipt.declarationSha256(),receipt.normalizedSha256()),preview.previewHash());
        assertEquals(preview.previewHash(),repo.getPreview(ws,p,OWNER,preview.previewId()).previewHash());
        assertEquals(8,json.valueToTree(preview).size());
        assertTrue(json.writeValueAsString(preview).contains("\"createdAt\":\""+Ga4AiReferralCsvParser.canonicalInstant(preview.createdAt())+"\""));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.getPreview(ws,p,VIEWER,preview.previewId()));
        assertCode(404,"GA4_AI_REFERRAL_NOT_FOUND",()->repo.getPreview(ws,p,OTHER,preview.previewId()));
        assertCode(404,"GA4_AI_REFERRAL_NOT_FOUND",()->repo.getPreview(ws2,p,OWNER,preview.previewId()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.preview(ws,p,VIEWER,cfg,ORIGIN,parse(ws,cfg,fixture,SourceSelection.OWNER_SELECTED_ROWS,null)));
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_MISMATCH",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),key()));
        assertCode(404,"GA4_AI_REFERRAL_NOT_FOUND",()->repo.confirm(ws,p,OTHER,preview.previewId(),preview.previewHash(),key()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.confirm(ws,p,VIEWER,preview.previewId(),preview.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OTHER,true));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OWNER,false));
        String idem=key();Ga4AiReferralImportRepository.Import committed;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            var two=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            committed=one.get(20,TimeUnit.SECONDS);assertEquals(committed.importId(),two.get(20,TimeUnit.SECONDS).importId());
        }
        assertEquals("COMMITTED",committed.status());assertEquals(preview.previewHash(),committed.previewHash());
        assertEquals(receipt.normalizedSha256(),committed.receipt().normalizedSha256());
        assertEquals(9,json.valueToTree(committed).size());
        assertEquals(Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-confirm-hash-v1",ws,p,OWNER,preview.previewId(),preview.previewHash(),true),scoped(ws,()->db.queryForObject("SELECT request_sha256 FROM s3_ga4_ai_referral_import WHERE id=?",String.class,committed.importId())));
        assertEquals(1,count(ws,"s3_ga4_ai_referral_import"));assertEquals(0,count(ws2,"s3_ga4_ai_referral_import"));
        var history=repo.listImports(ws,p,VIEWER);assertEquals(1,history.total());JsonNode h=history.items().getFirst().receipt();
        assertEquals(receipt.normalizedSha256(),h.path("normalizedSha256").asText());assertEquals(40,h.size());assertFalse(h.has("rows"));
        assertEquals(receipt.normalizedSha256(),repo.getImport(ws,p,VIEWER,committed.importId()).receipt().normalizedSha256());
        assertCode(404,"GA4_AI_REFERRAL_NOT_FOUND",()->repo.getImport(ws2,p,OWNER,committed.importId()));
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"IDEMPOTENCY_CONFLICT",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),idem));
        assertCode(409,"GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(duplicate,OTHER,true)); // composite unique, not Java alone.
        // Same raw bytes with a different declaration are separately identifiable, not aggregated.
        Receipt selected=parse(ws,cfg,fixture,SourceSelection.OWNER_SELECTED_ROWS,null);
        assertEquals(receipt.rawFileSha256(),selected.rawFileSha256());assertNotEquals(receipt.declarationSha256(),selected.declarationSha256());
        var selectedPreview=repo.preview(ws,p,OWNER,cfg,ORIGIN,selected);
        assertNotEquals(committed.importId(),repo.confirm(ws,p,OWNER,selectedPreview.previewId(),selectedPreview.previewHash(),key()).importId());
        var cross=repo.preview(ws2,p,OWNER,cfg,ORIGIN,parse(ws2,cfg,fixture,SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L));
        var crossImport=repo.confirm(ws2,p,OWNER,cross.previewId(),cross.previewHash(),key());
        assertNotEquals(committed.importId(),crossImport.importId());assertEquals(1,count(ws2,"s3_ga4_ai_referral_import"));
        for(String table:List.of("s3_ga4_ai_referral_preview","s3_ga4_ai_referral_import")){
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("UPDATE "+table+" SET created_at=clock_timestamp()")));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
            assertThrows(DataAccessException.class,()->scoped(ws,()->{db.execute("TRUNCATE "+table);return true;}));
        }
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(committed.importId(),repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem).importId());
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_STALE",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_STALE",()->repo.preview(ws,p,OWNER,cfg,ORIGIN,parse(ws,cfg,fixture,SourceSelection.OWNER_SELECTED_ROWS,null)));
        var nextReceipt=parse(ws,next,fixture,SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L);
        var nextPreview=repo.preview(ws,p,OWNER,next,ORIGIN,nextReceipt);
        assertNotEquals(committed.importId(),repo.confirm(ws,p,OWNER,nextPreview.previewId(),nextPreview.previewHash(),key()).importId());
        assertEquals(3,count(ws,"s3_ga4_ai_referral_import"));
        // Rate shared by both owners and all configs of this project. Four previews already persisted.
        for(int i=0;i<6;i++)repo.preview(ws,p,i%2==0?OWNER:OTHER,next,ORIGIN,parse(ws,next,fixture,SourceSelection.OWNER_SELECTED_ROWS,null));
        assertCode(429,"GA4_AI_REFERRAL_PREVIEW_RATE_LIMIT",()->repo.preview(ws,p,OWNER,next,ORIGIN,parse(ws,next,fixture,SourceSelection.OWNER_SELECTED_ROWS,null)));
        Receipt overflow=parse(ws,next,fixture,SourceSelection.OWNER_SELECTED_ROWS,null);
        assertThrows(DataAccessException.class,()->rawPreview(json.valueToTree(overflow),overflow.receiptId(),next,OWNER));
        assertEquals(10,count(ws,"s3_ga4_ai_referral_preview"));
    }

    @Test void directSqlRejectsForgedMetadataStateCountsOrdinalsAndDigestEvenAfterRehash(){
        Receipt receipt=parse(ws,cfg,fixture(Instant.now().truncatedTo(ChronoUnit.MICROS)),SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L);
        ObjectNode raw=json.valueToTree(receipt);
        reject(raw,o->o.put("normalizedSha256","f".repeat(64)),false);
        reject(raw,o->o.put("declarationSha256","f".repeat(64)),false);
        reject(raw,o->o.put("propertyId","123456789"),true);
        reject(raw,o->o.put("expectedOriginSha256","f".repeat(64)),true);
        reject(raw,o->o.put("sourceTrust","GOOGLE_AUTHENTICATED"),true);
        reject(raw,o->o.put("workspaceId",ws2.toString()),true);
        reject(raw,o->o.put("projectId",UUID.randomUUID().toString()),true);
        reject(raw,o->o.put("configVersionId",UUID.randomUUID().toString()),true);
        reject(raw,o->o.put("receiptId",UUID.randomUUID().toString()),true);
        reject(raw,o->o.put("catalogVersionId","wrong"),true);
        reject(raw,o->o.put("populationCoverageKnown",true),true);
        reject(raw,o->o.put("authorizesMetricPass",true),true);
        reject(raw,o->o.put("confirmLandingPathWithoutQueryAndNoSensitiveData",false),true);
        reject(raw,o->o.put("declaredProviderRowCount",8),true);
        reject(raw,o->{o.put("sourceSelection","OWNER_SELECTED_ROWS");o.put("declaredProviderRowCount",6);},true);
        reject(raw,o->o.put("knownReferralPathRows",2),true);
        reject(raw,o->o.put("rawFileBytes",1048577),true);
        reject(raw,o->o.put("propertyTimezone","Bad/Zone"),true);
        reject(raw,o->o.put("currentEndExclusiveAt",Ga4AiReferralCsvParser.canonicalInstant(receipt.currentEndExclusiveAt().plusSeconds(3600))),true);
        reject(raw,o->o.put("declaredExportedAt",Ga4AiReferralCsvParser.canonicalInstant(receipt.parsedAt().plusSeconds(1))),true);
        reject(raw,o->o.put("declaredExportedAt",Ga4AiReferralCsvParser.canonicalInstant(receipt.declaredExportedAt()).replace("Z","000Z")),false);
        reject(raw,o->o.put("currentStartDate",receipt.currentStartDate().plusDays(1).toString()),true);
        reject(raw,o->row(o,0).put("ordinal",2),true);
        reject(raw,o->row(o,0).put("date",receipt.priorStartDate().minusDays(1).toString()),true);
        reject(raw,o->row(o,0).put("sourceHost","notchatgpt.com"),true);
        reject(raw,o->row(o,0).put("landingPathSha256","/fixture-alpha"),true);
        reject(raw,o->row(o,0).put("reportedSessions",9007199254740992L),true);
        reject(raw,o->row(o,0).put("reportedSessions",0),true);
        reject(raw,o->row(o,1).put("reportedSessions",20),true);
        reject(raw,o->row(o,2).put("reportedSessions",0),true);
        reject(raw,o->row(o,3).put("landingKind","PATH"),true);
        reject(raw,o->row(o,4).put("reportedSessions",1),true);
        reject(raw,o->row(o,5).put("sourceHost","chatgpt.com"),true);
        reject(raw,o->row(o,5).put("landingPathSha256","f".repeat(64)),true);
        reject(raw,o->{for(String k:List.of("date","sourceHost","landingPathSha256"))row(o,1).set(k,row(o,0).get(k));},true); // duplicate even across positive/zero states
        assertThrows(DataAccessException.class,()->rawPreview(raw,receipt.receiptId(),cfg,VIEWER));
        assertEquals(0,count(ws,"s3_ga4_ai_referral_preview"));
        assertEquals(1,rawPreview(raw,receipt.receiptId(),cfg,OWNER));
        assertEquals(1,count(ws,"s3_ga4_ai_referral_preview"));
        assertEquals(0,count(ws2,"s3_ga4_ai_referral_preview"));
    }

    @Test void historicalExpiryReplayBoundaryAndProjectLifetimeCap(){
        // Only this disposable Testcontainers owner seeds past immutable snapshots. No runtime
        // privilege or trigger is changed in application code. Restore insert guards before commit.
        Instant old=Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MICROS);
        var fixture=fixture(old);var historic=parse(ws,cfg,fixture,SourceSelection.OWNER_SELECTED_ROWS,null);
        var expired=parse(ws,cfg,fixture,SourceSelection.OWNER_SELECTED_ROWS,null);UUID importId=UUID.randomUUID();String idem=key();
        var ownerDb=new JdbcTemplate(migrator);var ownerTx=new TransactionTemplate(new DataSourceTransactionManager(migrator));
        String oldHash=ownerTx.execute(status->{
            ownerDb.execute("SET LOCAL ROLE adops_owner");ownerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_preview DISABLE TRIGGER s3m_ai_referral_preview_insert");
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_import DISABLE TRIGGER s3m_ai_referral_import_insert");
            Instant created=old.plusSeconds(1),expires=created.plusSeconds(900);
            String hash=historicalPreview(ownerDb,historic,created,expires);
            historicalPreview(ownerDb,expired,created,expires);
            ownerDb.update("INSERT INTO s3_ga4_ai_referral_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by,idem_key,request_sha256,confirm_owner_upload,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,true,?)",
                ws,p,importId,historic.receiptId(),cfg,CATALOG,historic.rawFileSha256(),historic.declarationSha256(),hash,OWNER,idem,
                Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-confirm-hash-v1",ws,p,OWNER,historic.receiptId(),hash,true),offset(expires.minus(1,ChronoUnit.MICROS)));
            for(int i=0;i<98;i++)historicalPreview(ownerDb,parse(ws,cfg,fixture,SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,7L),created,expires);
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_preview ENABLE TRIGGER s3m_ai_referral_preview_insert");
            ownerDb.execute("ALTER TABLE s3_ga4_ai_referral_import ENABLE TRIGGER s3m_ai_referral_import_insert");
            assertEquals(100,ownerDb.queryForObject("SELECT count(*)::int FROM s3_ga4_ai_referral_preview p WHERE s3m_ai_referral_preview_proof(p)",Integer.class));
            assertTrue(Boolean.TRUE.equals(ownerDb.queryForObject("SELECT s3m_ai_referral_import_proof(p,r) FROM s3_ga4_ai_referral_preview p JOIN s3_ga4_ai_referral_import r ON (p.workspace_id,p.project_id,p.id)=(r.workspace_id,r.project_id,r.preview_id) WHERE r.id=?",Boolean.class,importId)));
            return hash;
        });
        assertEquals(100,count(ws,"s3_ga4_ai_referral_preview"));
        assertEquals(importId,repo.confirm(ws,p,OWNER,historic.receiptId(),oldHash,idem).importId());
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED",()->repo.confirm(ws,p,OWNER,historic.receiptId(),oldHash,key()));
        var expiredPreview=repo.getPreview(ws,p,OWNER,expired.receiptId());
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_STALE",()->repo.confirm(ws,p,OWNER,expired.receiptId(),expiredPreview.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(expiredPreview,OWNER,true));
        // Existing valid confirmation at expiry-1us is accepted; exact expiry is rejected by proof.
        assertThrows(DataAccessException.class,()->scoped(ws,()->db.queryForObject("SELECT s3m_ai_referral_import_proof(p,jsonb_populate_record(r,jsonb_build_object('created_at',p.expires_at))) FROM s3_ga4_ai_referral_preview p JOIN s3_ga4_ai_referral_import r ON (p.workspace_id,p.project_id,p.id)=(r.workspace_id,r.project_id,r.preview_id) WHERE r.id=?",Boolean.class,importId)));
        Receipt fresh=parse(ws,cfg,fixture(Instant.now().truncatedTo(ChronoUnit.MICROS)),SourceSelection.OWNER_SELECTED_ROWS,null);
        assertCode(409,"GA4_AI_REFERRAL_PREVIEW_LIMIT",()->repo.preview(ws,p,OTHER,cfg,ORIGIN,fresh));
        assertThrows(DataAccessException.class,()->rawPreview(json.valueToTree(fresh),fresh.receiptId(),cfg,OTHER));
    }
    private String historicalPreview(JdbcTemplate owner,Receipt receipt,Instant created,Instant expires){
        String hash=Ga4AiReferralCsvParser.digestTokens("ga4-ai-referral-preview-hash-v1",ws,p,cfg,CATALOG,receipt.receiptId(),OWNER,created,expires,receipt.declarationSha256(),receipt.normalizedSha256());
        owner.update("INSERT INTO s3_ga4_ai_referral_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,created_by,receipt,preview_hash,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?,?,?)",
            ws,p,receipt.receiptId(),cfg,CATALOG,receipt.rawFileSha256(),receipt.declarationSha256(),OWNER,json.valueToTree(receipt).toString(),hash,offset(created),offset(expires));
        return hash;
    }
    private static OffsetDateTime offset(Instant i){return i.atOffset(ZoneOffset.UTC);}
    private record Fixture(Instant parsed,LocalDate currentStart,LocalDate currentEnd,LocalDate priorStart,LocalDate priorEnd,byte[] raw){}
    private static Fixture fixture(Instant parsed){
        LocalDate currentEnd=LocalDate.ofInstant(parsed.minusSeconds(1),ZoneOffset.UTC).minusDays(3),currentStart=currentEnd.minusDays(27),priorEnd=currentStart.minusDays(1),priorStart=priorEnd.minusDays(27);
        String c=currentEnd.toString().replace("-",""),p=priorStart.toString().replace("-","");
        String table="date,sessionSource,sessionMedium,landingPage,sessions\n"+
            c+",ChatGPT.com,referral,/fixture-alpha,42\n"+
            c+",chatgpt.com,referral,/fixture-zero,0\n"+
            p+",claude.ai,referral,/fixture-prior,~\n"+
            p+",perplexity.ai,referral,(not set),10\n"+
            c+",gemini.google.com,cpc,/fixture-nonreferral,9\n"+
            p+",fixture-unknown,referral,/fixture-discarded,8\n"+
            p+",(direct),(none),/,7\n";
        return new Fixture(parsed,currentStart,currentEnd,priorStart,priorEnd,table.getBytes(StandardCharsets.UTF_8));
    }
    private Receipt parse(UUID workspace,UUID config,Fixture f,SourceSelection selection,Long count){
        return new Ga4AiReferralCsvParser(new Binding(workspace,p,config,CATALOG,ORIGIN),Clock.fixed(f.parsed(),ZoneOffset.UTC))
            .parse(UUID.randomUUID(),new Metadata("123456789","UTC",ORIGIN,f.currentStart(),f.currentEnd(),f.priorStart(),f.priorEnd(),f.parsed().minusSeconds(1),
                selection,QualityDeclaration.UNKNOWN,QualityDeclaration.YES,QualityDeclaration.UNKNOWN,count,true,true,true,true),f.raw());
    }
    private static String key(){return UUID.randomUUID().toString();}
    private static ObjectNode row(ObjectNode o,int i){return (ObjectNode)o.path("rows").get(i);}
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(Ga4AiReferralImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private void reject(ObjectNode raw,java.util.function.Consumer<ObjectNode> change,boolean recalc){
        ObjectNode o=raw.deepCopy();change.accept(o);
        if(recalc){
            o.put("declarationSha256",db.queryForObject("SELECT s3m_ai_referral_declaration_digest(?::jsonb)",String.class,o.toString()));
            o.put("normalizedSha256",db.queryForObject("SELECT s3m_ai_referral_normalized_digest(?::jsonb)",String.class,o.toString()));
        }
        UUID id=UUID.fromString(raw.path("receiptId").asText());
        assertThrows(DataAccessException.class,()->rawPreview(o,id,cfg,OWNER));
    }
    private int rawPreview(ObjectNode o,UUID id,UUID config,String actor){return scoped(ws,()->db.update("INSERT INTO s3_ga4_ai_referral_preview(workspace_id,project_id,id,config_version_id,catalog_version,created_by,receipt,preview_hash,raw_file_sha256,declaration_sha256,expires_at) VALUES(?,?,?,?,?,?,?::jsonb,?,?,?,clock_timestamp())",
        ws,p,id,config,CATALOG,actor,o.toString(),"0".repeat(64),o.path("rawFileSha256").asText(),o.path("declarationSha256").asText()));}
    private int rawConfirm(Ga4AiReferralImportRepository.Preview pr,String actor,boolean ok){return scoped(ws,()->db.update("INSERT INTO s3_ga4_ai_referral_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by,idem_key,request_sha256,confirm_owner_upload) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
        ws,p,UUID.randomUUID(),pr.previewId(),pr.configVersionId(),pr.catalogVersionId(),pr.receipt().rawFileSha256(),pr.receipt().declarationSha256(),pr.previewHash(),actor,key(),"0".repeat(64),ok));}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'GA4 AI referral fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
