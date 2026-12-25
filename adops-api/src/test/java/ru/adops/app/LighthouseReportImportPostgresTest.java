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

/** Actual restricted PostgreSQL storage, synthetic pinned native report bytes only; no site/provider acquisition. */
class LighthouseReportImportPostgresTest {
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

    @Test void ownerReceiptDigestImmutableScopedDedupAndReplay()throws Exception{
        byte[] raw=rawReport();Receipt receipt=parse(cfg,raw);
        assertEquals(3,receipt.audits().size());assertFalse(receipt.populationCoverageKnown());assertFalse(receipt.authorizesMetricPass());
        assertEquals(receipt.normalizedSha256(),db.queryForObject("SELECT s3l_lighthouse_normalized_digest(?::jsonb)",String.class,json.writeValueAsString(receipt)));
        assertEquals("56323ac3a43b",db.queryForObject("SELECT encode(s3l_lighthouse_token('ä'),'hex')",String.class));
        assertEquals("4e3b",db.queryForObject("SELECT encode(s3l_lighthouse_token(NULL),'hex')",String.class));
        AuditSummary js=receipt.audits().getFirst();assertEquals(State.MEASURED,js.state());assertEquals(107,js.reportedItemCount().intValue());assertEquals(100,js.retainedItemCount().intValue());
        assertEquals(1,js.omittedZeroCount().intValue());assertEquals(1,js.omittedUnsupportedCount().intValue());assertEquals(5,js.omittedLimitCount().intValue());assertEquals(3,js.items().getFirst().ordinal());assertEquals(102,js.items().getLast().ordinal());
        assertEquals(js.items().getFirst().resourceUrlSha256(),js.items().get(1).resourceUrlSha256());
        assertEquals(State.MEASURED,receipt.audits().get(1).state());assertEquals(0,receipt.audits().get(1).reportedItemCount().intValue());
        assertEquals(State.UNAVAILABLE,receipt.audits().get(2).state());assertNull(receipt.audits().get(2).reportedItemCount());
        String masked=json.writeValueAsString(receipt);assertFalse(masked.contains("private-page"));assertFalse(masked.contains("private-resource"));assertFalse(masked.contains("private-screenshot"));assertFalse(masked.contains("private-inline-css"));
        var preview=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt);
        var duplicate=repo.preview(ws,p,OTHER,cfg,DOMAIN,receipt);
        assertEquals(receipt.normalizedSha256(),preview.previewHash());assertEquals(Duration.ofMinutes(15),Duration.between(preview.createdAt(),preview.expiresAt()));
        assertEquals(preview.previewHash(),repo.getPreview(ws,p,OWNER,preview.previewId()).previewHash());
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.getPreview(ws,p,VIEWER,preview.previewId()));
        assertCode(404,"LIGHTHOUSE_PREVIEW_NOT_FOUND",()->repo.getPreview(ws,p,OTHER,preview.previewId()));
        assertCode(404,"PROJECT_NOT_FOUND",()->repo.getPreview(ws2,p,OWNER,preview.previewId()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.preview(ws,p,VIEWER,cfg,DOMAIN,receipt));
        assertCode(409,"LIGHTHOUSE_PREVIEW_MISMATCH",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),key()));
        assertCode(404,"LIGHTHOUSE_PREVIEW_NOT_FOUND",()->repo.confirm(ws,p,OTHER,preview.previewId(),preview.previewHash(),key()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.confirm(ws,p,VIEWER,preview.previewId(),preview.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OTHER,true));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OWNER,false));
        String idem=key();LighthouseReportImportRepository.Import committed;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            var two=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            committed=one.get(20,TimeUnit.SECONDS);assertEquals(committed.importId(),two.get(20,TimeUnit.SECONDS).importId());
        }
        assertEquals("COMMITTED",committed.status());assertEquals(preview.previewHash(),committed.previewHash());
        assertEquals(receipt.normalizedSha256(),committed.receipt().normalizedSha256());
        assertEquals(1,count(ws,"s3_lighthouse_report_import"));assertEquals(2,count(ws,"s3_lighthouse_report_preview"));
        assertEquals(0,count(ws2,"s3_lighthouse_report_import"));
        var history=repo.listImports(ws,p,VIEWER);assertEquals(1,history.total());JsonNode h=history.items().getFirst().receipt();
        assertEquals(receipt.normalizedSha256(),h.path("normalizedSha256").asText());assertEquals(3,h.path("audits").size());
        for(JsonNode a:h.path("audits"))assertFalse(a.has("items"));assertTrue(h.path("audits").get(2).path("reportedItemCount").isNull());
        assertEquals(receipt.normalizedSha256(),repo.getImport(ws,p,VIEWER,committed.importId()).receipt().normalizedSha256());
        assertCode(404,"PROJECT_NOT_FOUND",()->repo.getImport(ws2,p,OWNER,committed.importId()));
        assertCode(409,"LIGHTHOUSE_PREVIEW_ALREADY_CONFIRMED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"IDEMPOTENCY_CONFLICT",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),idem));
        assertCode(409,"LIGHTHOUSE_FILE_ALREADY_IMPORTED",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(duplicate,OTHER,true)); // DB unique index, not only Java check.
        assertEquals(1,count(ws,"s3_lighthouse_report_import"));
        for(String table:List.of("s3_lighthouse_report_preview","s3_lighthouse_report_import")){
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("UPDATE "+table+" SET created_at=clock_timestamp()")));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
            assertThrows(DataAccessException.class,()->scoped(ws,()->{db.execute("TRUNCATE "+table);return true;}));
        }
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(committed.importId(),repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem).importId());
        assertCode(409,"LIGHTHOUSE_PREVIEW_STALE",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertCode(409,"LIGHTHOUSE_PREVIEW_STALE",()->repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt));
        Receipt nextReceipt=parse(next,raw);assertEquals(receipt.rawFileSha256(),nextReceipt.rawFileSha256());assertNotEquals(receipt.normalizedSha256(),nextReceipt.normalizedSha256());
        var nextPreview=repo.preview(ws,p,OWNER,next,DOMAIN,nextReceipt);var nextImport=repo.confirm(ws,p,OWNER,nextPreview.previewId(),nextPreview.previewHash(),key());
        assertNotEquals(committed.importId(),nextImport.importId());assertEquals(2,count(ws,"s3_lighthouse_report_import"));
        // Rate shared by both owners and all configs of this project. Three previews already persisted.
        for(int i=0;i<7;i++)repo.preview(ws,p,i%2==0?OWNER:OTHER,next,DOMAIN,nextReceipt);
        assertCode(429,"LIGHTHOUSE_PREVIEW_RATE_LIMIT",()->repo.preview(ws,p,OWNER,next,DOMAIN,nextReceipt));
        assertThrows(DataAccessException.class,()->rawPreview(json.valueToTree(nextReceipt),next,OWNER,true));
        assertEquals(10,count(ws,"s3_lighthouse_report_preview"));
    }

    @Test void directSqlRejectsForgedMetadataStateCountsOrdinalsAndDigestEvenAfterRehash(){
        Receipt receipt=parse(cfg,rawReport());ObjectNode raw=json.valueToTree(receipt);
        reject(raw,o->o.put("normalizedSha256","f".repeat(64)),false);
        reject(raw,o->o.put("fileName","private-name.json"),true);
        reject(raw,o->o.put("sourceVersion","13.0.0"),true);
        reject(raw,o->o.put("sourceTrust","GOOGLE_AUTHENTICATED"),true);
        reject(raw,o->o.put("workspaceId",ws2.toString()),true);
        reject(raw,o->o.put("projectId",UUID.randomUUID().toString()),true);
        reject(raw,o->o.put("configVersionId",UUID.randomUUID().toString()),true);
        reject(raw,o->o.put("catalogVersionId","wrong"),true);
        reject(raw,o->o.put("authorizesMetricPass",true),true);
        reject(raw,o->o.put("populationCoverageKnown",true),true);
        reject(raw,o->o.put("rawFileBytes",4194305),true);
        reject(raw,o->o.put("pageUrlSha256","https://example.com/private-page"),true);
        reject(raw,o->o.put("observedAt",Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MICROS).toString()),true);
        reject(raw,o->o.put("observedAt","2026-02-31T12:00:00Z"),false);
        reject(raw,o->o.put("observedAt","2026-01-01T00:00:00+00:00"),false);
        reject(raw,o->((ObjectNode)o.path("configuredViewport")).put("width",0),true);
        reject(raw,o->((ObjectNode)o.path("configuredViewport")).put("dprMilli",10001),true);
        reject(raw,o->audit(o,0).put("auditKind","CSS_UNUSED"),true);
        reject(raw,o->audit(o,0).put("state","MISSING"),true);
        reject(raw,o->audit(o,2).put("reportedItemCount",0),true);
        reject(raw,o->audit(o,2).putArray("items").add(item(o,0).deepCopy()),true);
        reject(raw,o->audit(o,0).put("retainedItemCount",99),true);
        reject(raw,o->audit(o,0).put("reportedItemCount",108),true);
        reject(raw,o->audit(o,0).putNull("omittedZeroCount"),true);
        reject(raw,o->audit(o,0).put("omittedLimitCount",4),true);
        reject(raw,o->((ObjectNode)audit(o,0).path("items").get(99)).put("ordinal",103),true); // must leave room for five later positives.
        reject(raw,o->item(o,0).put("ordinal",500),true);
        reject(raw,o->item(o,1).put("ordinal",3),true);
        reject(raw,o->item(o,0).put("totalBytes",0),true);
        reject(raw,o->item(o,0).put("wastedBytes",1001),true);
        reject(raw,o->item(o,0).put("wastedBytes",0),true);
        reject(raw,o->item(o,0).put("totalBytes","1000"),true);
        reject(raw,o->item(o,0).put("totalBytes",1000000001),true);
        reject(raw,o->item(o,0).put("resourceUrlSha256","private-inline-css"),true);
        assertThrows(DataAccessException.class,()->rawPreview(raw,cfg,VIEWER,true));
        assertThrows(DataAccessException.class,()->rawPreview(raw,cfg,OWNER,false));
        assertEquals(0,count(ws,"s3_lighthouse_report_preview"));
        assertEquals(1,rawPreview(raw,cfg,OWNER,true));
        assertEquals(1,count(ws,"s3_lighthouse_report_preview"));
        assertEquals(0,count(ws2,"s3_lighthouse_report_preview"));
        assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("INSERT INTO s3_lighthouse_report_preview(workspace_id,project_id,id,config_version_id,catalog_version,expected_domain,created_by,receipt,preview_hash,raw_file_sha256,confirm_existing_owner_report,expires_at) VALUES(?,?,?,?,?,?,?,?::jsonb,?,?,true,clock_timestamp())",ws,p,UUID.randomUUID(),cfg,CATALOG,DOMAIN,OWNER,raw.toString(),receipt.normalizedSha256(),"f".repeat(64))));
        ObjectNode absent;
        try{absent=(ObjectNode)json.readTree(rawReport());}catch(java.io.IOException e){throw new AssertionError(e);}
        ((ObjectNode)absent.path("audits")).remove("uses-responsive-images");
        Receipt missing=parse(cfg,absent.toString().getBytes(StandardCharsets.UTF_8));assertEquals(State.MISSING,missing.audits().get(2).state());assertNull(missing.audits().get(2).reportedItemCount());
        assertEquals(1,rawPreview(json.valueToTree(missing),cfg,OWNER,true));assertEquals(2,count(ws,"s3_lighthouse_report_preview"));
    }

    private byte[] rawReport(){
        String page="https://example.com/private-page?b=1&a=2";
        ObjectNode file=json.createObjectNode().put("lighthouseVersion","12.8.2").put("gatherMode","navigation")
            .put("requestedUrl",page).put("mainDocumentUrl",page).put("finalDisplayedUrl",page).put("finalUrl",page)
            .put("fetchTime",Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS).toString()).put("privateNativeField","private-screenshot");
        file.putArray("runWarnings");file.putNull("runtimeError");
        var settings=file.putObject("configSettings").put("formFactor","mobile");
        settings.putObject("screenEmulation").put("disabled",false).put("mobile",true).put("width",412).put("height",823).put("deviceScaleFactor",1.75);
        ObjectNode audits=file.putObject("audits");
        var js=audits.putObject("unused-javascript").put("id","unused-javascript").put("scoreDisplayMode","metricSavings").put("score",0.5);
        var items=js.putObject("details").put("type","opportunity").putArray("items");
        items.addObject().put("url","private-inline-css").put("totalBytes",1000).put("wastedBytes",100);
        items.addObject().put("url","https://cdn.example.net/private-resource-zero").put("totalBytes",1000).put("wastedBytes",0);
        for(int i=0;i<105;i++)items.addObject().put("url","https://cdn.example.net/private-resource.js?q=1").put("totalBytes",1000).put("wastedBytes",100);
        var css=audits.putObject("unused-css-rules").put("id","unused-css-rules").put("scoreDisplayMode","metricSavings").put("score",1);
        css.putObject("details").put("type","opportunity").putArray("items");
        audits.putObject("uses-responsive-images").put("id","uses-responsive-images").put("scoreDisplayMode","manual").putNull("score");
        return file.toString().getBytes(StandardCharsets.UTF_8);
    }
    private Receipt parse(UUID config,byte[] raw){return new LighthouseNativeReportParser(new Binding(ws,p,config,CATALOG,DOMAIN),Clock.systemUTC()).parse(new Metadata(DeclaredOrigin.NATIVE_LOCAL,true),raw);}
    private static String key(){return UUID.randomUUID().toString();}
    private static ObjectNode audit(ObjectNode o,int i){return (ObjectNode)o.path("audits").get(i);}
    private static ObjectNode item(ObjectNode o,int i){return (ObjectNode)audit(o,0).path("items").get(i);}
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(LighthouseReportImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private void reject(ObjectNode raw,java.util.function.Consumer<ObjectNode> change,boolean recalc){
        ObjectNode o=raw.deepCopy();change.accept(o);
        if(recalc)o.put("normalizedSha256",db.queryForObject("SELECT s3l_lighthouse_normalized_digest(?::jsonb)",String.class,o.toString()));
        assertThrows(DataAccessException.class,()->rawPreview(o,cfg,OWNER,true));
    }
    private int rawPreview(ObjectNode o,UUID config,String actor,boolean ok){return scoped(ws,()->db.update("INSERT INTO s3_lighthouse_report_preview(workspace_id,project_id,id,config_version_id,catalog_version,expected_domain,created_by,receipt,preview_hash,raw_file_sha256,confirm_existing_owner_report,expires_at) VALUES(?,?,?,?,?,?,?,?::jsonb,?,?,?,clock_timestamp())",ws,p,UUID.randomUUID(),config,CATALOG,DOMAIN,actor,o.toString(),o.path("normalizedSha256").asText(),o.path("rawFileSha256").asText(),ok));}
    private int rawConfirm(LighthouseReportImportRepository.Preview pr,String actor,boolean ok){return scoped(ws,()->db.update("INSERT INTO s3_lighthouse_report_import(workspace_id,project_id,id,preview_id,preview_hash,created_by,idem_key,request_sha256,config_version_id,raw_file_sha256,confirm_owner_upload) VALUES(?,?,?,?,?,?,?,?,?,?,?)",ws,p,UUID.randomUUID(),pr.previewId(),pr.previewHash(),actor,key(),"0".repeat(64),pr.configVersionId(),pr.receipt().rawFileSha256(),ok));}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Lighthouse fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
