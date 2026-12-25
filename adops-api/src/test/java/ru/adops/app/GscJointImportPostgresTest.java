package ru.adops.app;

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
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual restricted PostgreSQL storage for the offline owner-upload path. Synthetic local files only. */
class GscJointImportPostgresTest {
    private static final String PW="joint-owner-import-fixture-only",CATALOG="2026-12-23-v1",OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private static final String HEADER="date,query,page,country,device,clicks,impressions,ctr,position\n",DOMAIN="example.com";
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private GscJointImportRepository repo;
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
        scoped(ws,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Joint import fixture')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;});
        repo=new GscJointImportRepository(db,json,tm);
    }

    @AfterEach void stop(){if(pg!=null)pg.stop();}

    @Test void ownerReceiptDigestImmutableScopedReplayAndHistory()throws Exception{
        Receipt receipt=receipt(false,3);
        assertEquals(3,receipt.rowCount());assertFalse(receipt.populationCoverageKnown());assertFalse(receipt.authorizesMetricPass());
        assertEquals(receipt.normalizedSha256(),db.queryForObject("SELECT s3k_joint_normalized_digest(?::jsonb)",String.class,json.writeValueAsString(receipt)));
        assertEquals(List.of(Metric.CLICKS,Metric.IMPRESSIONS,Metric.CTR,Metric.POSITION),receipt.rows().get(1).zeroEncoded());
        assertNull(receipt.rows().get(2).impressions());
        String masked=json.writeValueAsString(receipt);assertFalse(masked.contains("private-query"));assertFalse(masked.contains("/private-url"));
        var preview=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt);
        assertEquals(receipt.normalizedSha256(),preview.previewHash());assertEquals(Duration.ofMinutes(15),Duration.between(preview.createdAt(),preview.expiresAt()));
        assertEquals(preview.previewHash(),repo.getPreview(ws,p,OWNER,preview.previewId()).previewHash());
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.getPreview(ws,p,VIEWER,preview.previewId()));
        assertCode(404,"GSC_JOINT_PREVIEW_NOT_FOUND",()->repo.getPreview(ws,p,OTHER,preview.previewId()));
        assertCode(404,"PROJECT_NOT_FOUND",()->repo.getPreview(ws2,p,OWNER,preview.previewId()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.preview(ws,p,VIEWER,cfg,DOMAIN,receipt));
        assertCode(409,"GSC_JOINT_PREVIEW_MISMATCH",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),key()));
        assertCode(404,"GSC_JOINT_PREVIEW_NOT_FOUND",()->repo.confirm(ws,p,OTHER,preview.previewId(),preview.previewHash(),key()));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.confirm(ws,p,VIEWER,preview.previewId(),preview.previewHash(),key()));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OTHER,true));
        assertThrows(DataAccessException.class,()->rawConfirm(preview,OWNER,false));
        String idem=key();GscJointImportRepository.Import committed;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            var two=pool.submit(()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem));
            committed=one.get(20,TimeUnit.SECONDS);assertEquals(committed.importId(),two.get(20,TimeUnit.SECONDS).importId());
        }
        assertEquals("COMMITTED",committed.status());assertEquals(preview.previewHash(),committed.previewHash());
        assertEquals(receipt.normalizedSha256(),committed.receipt().normalizedSha256());
        assertEquals(1,count(ws,"s3_gsc_joint_import"));assertEquals(1,count(ws,"s3_gsc_joint_preview"));
        assertEquals(0,count(ws2,"s3_gsc_joint_import"));
        var history=repo.listImports(ws,p,VIEWER);assertEquals(1,history.total());assertFalse(history.items().getFirst().receipt().has("rows"));
        assertEquals(receipt.normalizedSha256(),history.items().getFirst().receipt().path("normalizedSha256").asText());
        assertEquals(receipt.normalizedSha256(),repo.getImport(ws,p,VIEWER,committed.importId()).receipt().normalizedSha256());
        assertCode(404,"PROJECT_NOT_FOUND",()->repo.getImport(ws2,p,OWNER,committed.importId()));
        assertCode(409,"GSC_JOINT_PREVIEW_ALREADY_CONFIRMED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"IDEMPOTENCY_CONFLICT",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),idem));
        for(String table:List.of("s3_gsc_joint_preview","s3_gsc_joint_import")){
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("UPDATE "+table+" SET created_at=clock_timestamp()")));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
        }
        // Positive maximum and empty receipts are valid without making any coverage/finality claim.
        var max=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt(true,1000));assertEquals(1000,max.receipt().rows().size());
        var empty=repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt(true,0));assertEquals(0,empty.receipt().rows().size());
        var emptyCommitted=repo.confirm(ws,p,OWNER,empty.previewId(),empty.previewHash(),key());assertEquals(0,emptyCommitted.receipt().retainedRowCount());
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(committed.importId(),repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),idem).importId());
        assertCode(409,"GSC_JOINT_PREVIEW_STALE",()->repo.confirm(ws,p,OWNER,max.previewId(),max.previewHash(),key()));
        assertCode(409,"GSC_JOINT_PREVIEW_STALE",()->repo.preview(ws,p,OWNER,cfg,DOMAIN,receipt));
    }

    @Test void directSqlRejectsForgedMetadataMetricsAndRowsEvenWithRecomputedHash(){
        Receipt receipt=receipt(false,3);ObjectNode original=json.valueToTree(receipt);
        // Verify exact ISO3 membership parity across all 26^3 uppercase ASCII candidates.
        Set<String> javaIso=Arrays.stream(Locale.getISOCountries()).map(c->new Locale.Builder().setRegion(c).build().getISO3Country()).collect(Collectors.toSet());
        Set<String> sqlIso=new HashSet<>(db.queryForList("SELECT code FROM (SELECT chr(a)||chr(b)||chr(c) AS code FROM generate_series(65,90) a CROSS JOIN generate_series(65,90) b CROSS JOIN generate_series(65,90) c) t WHERE s3k_joint_country(code)",String.class));assertEquals(javaIso,sqlIso);
        reject(original,o->o.put("normalizedSha256","f".repeat(64)),false);
        reject(original,o->o.put("filename","raw-should-never-persist.csv"),true);
        reject(original,o->o.put("sourceTrust","GOOGLE_AUTHENTICATED"),true);
        reject(original,o->o.put("authorizesMetricPass",true),true);
        reject(original,o->o.put("populationCoverageKnown",true),true);
        reject(original,o->o.put("reportedCtrConsistencyVerified",true),true);
        reject(original,o->o.put("country","ZZZ"),true);
        reject(original,o->o.put("rawFileBytes",61),true);
        reject(original,o->o.put("sitePropertySha256","f".repeat(64)),true);
        reject(original,o->o.put("dateEnd",receipt.dateEnd().plusDays(1).toString()),true);
        reject(original,o->o.put("dateStart",receipt.dateStart().minusDays(1).toString()).put("dateEnd",receipt.dateEnd().minusDays(1).toString()),true); // end-row falls outside shifted period
        reject(original,o->row(o,0).put("date",receipt.dateStart().minusDays(1).toString()),true);
        reject(original,o->row(o,0).put("country","CAN"),true);
        reject(original,o->row(o,0).put("device","MOBILE"),true);
        reject(original,o->row(o,0).put("ordinal",2),true);
        reject(original,o->row(o,0).put("clicks",9007199254740992L),true);
        reject(original,o->row(o,0).put("clicks",9),true);
        reject(original,o->row(o,0).put("clicks",0),true);
        reject(original,o->row(o,0).put("ctr",1.01),true);
        reject(original,o->row(o,0).put("position",0.9),true);
        reject(original,o->row(o,0).put("ctr",new java.math.BigDecimal("0.123456789")),true);
        reject(original,o->row(o,0).putArray("zeroEncoded").add("CLICKS"),true);
        reject(original,o->row(o,1).putArray("zeroEncoded").add("CTR").add("CLICKS"),true);
        reject(original,o->{row(o,1).put("ctr",0.1);row(o,1).putArray("zeroEncoded").add("CLICKS").add("IMPRESSIONS").add("POSITION");},true);
        reject(original,o->{row(o,1).put("date",row(o,0).path("date").asText()).put("querySha256",row(o,0).path("querySha256").asText()).put("urlSha256",row(o,0).path("urlSha256").asText());},true);
        assertThrows(DataAccessException.class,()->rawPreview(original,VIEWER));
        assertEquals(0,count(ws,"s3_gsc_joint_preview"));
        // Direct valid retained preview recomputes canonical digest and database timestamps.
        assertEquals(1,rawPreview(original,OWNER));
        assertEquals(1,count(ws,"s3_gsc_joint_preview"));
    }

    private Receipt receipt(boolean bulk,int n){
        LocalDate end=LocalDate.now(GscQueryPageDayCsvParser.PACIFIC).minusDays(1),start=end.minusDays(55);
        StringBuilder csv=new StringBuilder(HEADER);
        if(bulk)for(int i=0;i<n;i++)csv.append(start).append(",private-query-").append(i).append(",https://example.com/private-url?x=").append(i).append(",USA,DESKTOP,1,3,0.12,1.00000001\n");
        else{
            csv.append(start).append(",=private-query,https://example.com/private-url?b=1&a=2,USA,DESKTOP,2,3,0.12,1.12345678\n");
            csv.append(start).append(",private-query-zero,https://example.com/private-url?z=1,USA,DESKTOP,0,0,0,0\n");
            csv.append(end).append(",private-query-unknown,https://example.com/private-url?z=2,USA,DESKTOP,,,,\n");
        }
        var binding=new Binding(ws,p,cfg,CATALOG,DOMAIN);
        var metadata=new Metadata(PropertyKind.DOMAIN,"sc-domain:"+DOMAIN,start,end,"America/Los_Angeles","WEB","OVERALL","FINAL","USA",Device.DESKTOP,GscQueryPageDayCsvParser.GRAIN,true);
        return new GscQueryPageDayCsvParser(binding,Clock.systemUTC()).parse(metadata,csv.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String key(){return UUID.randomUUID().toString();}
    private static ObjectNode row(ObjectNode o,int i){return (ObjectNode)o.path("rows").get(i);}
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(GscJointImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private void reject(ObjectNode raw,java.util.function.Consumer<ObjectNode> change,boolean recalc){
        ObjectNode o=raw.deepCopy();change.accept(o);
        if(recalc)o.put("normalizedSha256",db.queryForObject("SELECT s3k_joint_normalized_digest(?::jsonb)",String.class,o.toString()));
        assertThrows(DataAccessException.class,()->rawPreview(o,OWNER));
    }
    private int rawPreview(ObjectNode o,String actor){return scoped(ws,()->db.update("INSERT INTO s3_gsc_joint_preview(workspace_id,project_id,id,config_version_id,catalog_version,expected_domain,created_by,receipt,preview_hash,expires_at) VALUES(?,?,?,?,?,?,?,?::jsonb,?,clock_timestamp())",ws,p,UUID.randomUUID(),cfg,CATALOG,DOMAIN,actor,o.toString(),o.path("normalizedSha256").asText()));}
    private int rawConfirm(GscJointImportRepository.Preview pr,String actor,boolean ok){return scoped(ws,()->db.update("INSERT INTO s3_gsc_joint_import(workspace_id,project_id,id,preview_id,preview_hash,created_by,idem_key,request_sha256,confirm_owner_upload) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,UUID.randomUUID(),pr.previewId(),pr.previewHash(),actor,key(),"0".repeat(64),ok));}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Joint import fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
