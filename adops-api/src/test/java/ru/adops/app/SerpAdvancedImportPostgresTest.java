package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParser.*;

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

/** Actual restricted PostgreSQL storage, synthetic owner-normalized report only; no site/provider acquisition. */
class SerpAdvancedImportPostgresTest {
    private static final String PW="serp-advanced-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private SerpAdvancedImportRepository repo;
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'SERP fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new SerpAdvancedImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void authorizedImportReplayAndHistoryWithRealRestrictedRepository()throws Exception{
        var service=new SerpAdvancedImportService(repo);
        byte[] raw=fixture("b".repeat(64),"/fixture-public-page");
        var preview=service.preview(ws,p,OWNER,body(upload(raw,cfg)));
        // The authoritative preview creation time, not the earlier parsedAt, limits captures.
        var binding=new Binding(ws,p,cfg,CATALOG,ORIGIN);
        var olderClock=SerpAdvancedReportParser.parse(binding,UUID.randomUUID(),Instant.parse("2025-12-31T23:59:59Z"),fixture("d".repeat(64),"/fixture-public-page"));
        var olderPreview=repo.preview(ws,p,OWNER,cfg,ORIGIN,olderClock);
        assertTrue(Instant.parse(olderClock.observedAt()).isAfter(Instant.parse(olderClock.parsedAt())));
        assertEquals(olderPreview,repo.getPreview(ws,p,OWNER,olderPreview.previewId()));
        Instant future=Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);
        var futureReceipt=SerpAdvancedReportParser.parse(binding,UUID.randomUUID(),Instant.parse("2026-01-01T00:00:00Z"),fixture("e".repeat(64),"/fixture-public-page",future));
        assertCode(400,"INVALID_SERP_REPORT",()->repo.preview(ws,p,OWNER,cfg,ORIGIN,futureReceipt));
        assertEquals(1,preview.receipt().items().size());
        assertEquals(2,preview.receipt().nativeItemsCount());
        assertFalse(preview.receipt().authorizesMetricPass());
        assertEquals(8,json.valueToTree(preview).size());
        assertFalse(json.writeValueAsString(preview).contains("fixture-public-page"));
        assertEquals(Duration.ofMinutes(15),Duration.between(Instant.parse(preview.createdAt()),Instant.parse(preview.expiresAt())));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.getPreview(ws,p,VIEWER,preview.previewId()));
        assertCode(404,"SERP_PREVIEW_NOT_FOUND",()->repo.getPreview(ws,p,OTHER,preview.previewId()));
        assertCode(404,"SERP_PREVIEW_NOT_FOUND",()->repo.getPreview(ws2,p,OWNER,preview.previewId()));
        var duplicate=service.preview(ws,p,OTHER,body(upload(raw,cfg)));
        var sameRun=service.preview(ws,p,OTHER,body(upload(fixture("b".repeat(64),"/fixture-other-public-page"),cfg)));
        var unused=service.preview(ws,p,OWNER,body(upload(fixture("c".repeat(64),"/fixture-public-page"),cfg)));
        String idem=key();SerpAdvancedImportRepository.Import committed;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
            var two=pool.submit(()->service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
            committed=one.get(20,TimeUnit.SECONDS);assertEquals(committed,two.get(20,TimeUnit.SECONDS));
        }
        assertEquals("COMMITTED",committed.status());assertEquals(preview.receipt(),committed.receipt());
        assertEquals(9,json.valueToTree(committed).size());assertEquals(1,count(ws,"s3o_serp_advanced_import"));
        var summary=repo.listImports(ws,p,VIEWER).items().getFirst();
        assertFalse(summary.receipt().has("items"));assertEquals(SerpAdvancedReportParser.summary(committed.receipt()),summary.receipt());
        assertEquals(committed,repo.getImport(ws,p,VIEWER,committed.importId()));
        assertCode(404,"SERP_IMPORT_NOT_FOUND",()->repo.getImport(ws2,p,OWNER,committed.importId()));
        assertCode(409,"SERP_PREVIEW_USED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"IDEMPOTENCY_CONFLICT",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),idem));
        assertCode(409,"SERP_DUPLICATE_REPORT",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertCode(409,"SERP_DUPLICATE_REPORT",()->repo.confirm(ws,p,OTHER,sameRun.previewId(),sameRun.previewHash(),key()));
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.org/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(committed,service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
        assertEquals(preview,repo.getPreview(ws,p,OWNER,preview.previewId()));
        assertEquals(committed,repo.getImport(ws,p,VIEWER,committed.importId()));
        assertCode(409,"SERP_CONFIG_STALE",()->repo.confirm(ws,p,OWNER,unused.previewId(),unused.previewHash(),key()));
    }
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    static class WebFixture {
        @Bean SerpAdvancedImportController controller(SerpAdvancedImportService service){return new SerpAdvancedImportController(service);}
        @Bean SerpAdvancedImportAdvice advice(){return new SerpAdvancedImportAdvice();}
    }
    @Test void actualHttpRouteWithRestrictedStorageRejectsNativeAndReplaysMaskedReport()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);
            context.addBeanFactoryPostProcessor(factory->factory.registerSingleton("serpService",new SerpAdvancedImportService(repo)));
            context.refresh();
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new SerpAdvancedUploadFilter()).apply(springSecurity()).build();
            String previews="/api/v1/projects/"+p+"/serp-advanced-import-previews",imports="/api/v1/projects/"+p+"/serp-advanced-imports";
            byte[] raw=fixture("c".repeat(64),"/synthetic-private-test");
            String request=upload(raw,cfg);
            mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).header("X-Workspace-Id",ws.toString()).contentType("application/json").content(request))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"));
            mvc.perform(post(previews).with(user(VIEWER).roles("VIEWER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).contentType("application/json").content(request))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"));
            byte[] nativeRaw="{\"version\":\"0.1.1\",\"keyword\":\"private-fixture-query\"}".getBytes(StandardCharsets.UTF_8);
            var rejected=mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString())
                .contentType("application/json").content(upload(nativeRaw,cfg))).andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store")).andReturn();
            assertFalse(rejected.getResponse().getContentAsString().contains("private-fixture-query"));assertEquals(0,count(ws,"s3o_serp_advanced_preview"));
            var created=mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString())
                .contentType("application/json").content(request)).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store")).andReturn();
            var preview=json.readTree(created.getResponse().getContentAsString());assertEquals(8,preview.size());
            assertEquals(sha(new String(raw,StandardCharsets.US_ASCII)),preview.path("receipt").path("fileSha256").asText());
            assertEquals(1,preview.path("receipt").path("counts").path("retainedItems").asInt());
            assertFalse(preview.toString().contains("synthetic-private-test"));assertFalse(preview.path("receipt").path("authorizesMetricPass").asBoolean());
            String confirm=json.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmImport",true).toString(),idem=key();
            var committed=mvc.perform(post(imports).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).header("Idempotency-Key",idem)
                .contentType("application/json").content(confirm)).andExpect(status().isCreated()).andReturn();
            JsonNode commit=json.readTree(committed.getResponse().getContentAsString());assertEquals(9,commit.size());
            var replay=mvc.perform(post(imports).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).header("Idempotency-Key",idem)
                .contentType("application/json").content(confirm)).andExpect(status().isCreated()).andReturn();
            assertEquals(commit,json.readTree(replay.getResponse().getContentAsString()));assertEquals(1,count(ws,"s3o_serp_advanced_import"));
            var history=mvc.perform(get(imports).with(user(VIEWER).roles("VIEWER")).header("X-Workspace-Id",ws.toString())).andExpect(status().isOk()).andReturn();
            var listed=json.readTree(history.getResponse().getContentAsString());assertEquals(1,listed.path("total").asInt());assertFalse(listed.path("items").path(0).path("receipt").has("items"));
            mvc.perform(get(imports+"/"+commit.path("importId").asText()).with(user(OWNER).roles("OWNER")).header("X-Workspace-Id",ws2.toString())).andExpect(status().isNotFound());
        }
    }
    private byte[] fixture(String nativeHash,String page)throws Exception{return fixture(nativeHash,page,Instant.parse("2026-01-01T00:00:00Z"));}
    private byte[] fixture(String nativeHash,String page,Instant observed)throws Exception{
        ObjectNode o=json.createObjectNode();o.put("schema","serp-advanced-owner-file-v1");o.put("adapterRevision","serp-advanced-offline-v1");
        o.put("nativeFileSha256",nativeHash);o.put("nativeFileBytes",123);o.put("nativeApiVersion","0.1.1");
        o.put("expectedOriginSha256",sha(ORIGIN));o.put("querySha256","a".repeat(64));o.put("searchDomainSha256","b".repeat(64));
        o.put("locationCode",1);o.put("languageCode","en");o.put("device","DESKTOP");o.put("os","WINDOWS");o.put("observedAt",observed.toString());
        o.put("spellState","NONE_REPORTED");o.putNull("correctionType");o.putNull("correctedQuerySha256");
        o.put("nativeItemsState","ARRAY_RETAINED");o.put("nativeItemsCount",2);
        var summary=o.putArray("typeSummary");for(String type:List.of("ORGANIC","FEATURED_SNIPPET","PEOPLE_ALSO_ASK","AI_OVERVIEW"))
            summary.addObject().put("type",type).put("listed",type.equals("ORGANIC"));
        var item=o.putArray("items").addObject();item.put("itemOrdinal",2);item.put("type","ORGANIC");item.put("rankGroup",1);item.put("rankAbsolute",1);item.put("page",1);item.put("position","LEFT");
        item.putObject("url").put("state","USABLE").put("urlSha256",sha(ORIGIN+page)).put("hostSha256",sha("example.com"));item.putNull("details");
        return json.writeValueAsBytes(o);
    }
    private static String sha(String value){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new AssertionError(e);}
    }
    private String upload(byte[] raw,UUID config)throws Exception{
        var o=json.createObjectNode();o.put("configVersionId",config.toString());o.put("catalogVersionId",CATALOG);o.put("fileBase64",Base64.getEncoder().encodeToString(raw));
        for(String flag:List.of("alreadyHeldNativeReport","authorizedProjectScope","noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage"))o.put(flag,true);
        return json.writeValueAsString(o);
    }
    private String confirm(SerpAdvancedImportRepository.Preview pr){return json.createObjectNode().put("previewId",pr.previewId().toString()).put("previewHash",pr.previewHash()).put("confirmImport",true).toString();}
    private static org.springframework.mock.web.MockHttpServletRequest body(String content){
        var r=new org.springframework.mock.web.MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(content.getBytes(StandardCharsets.UTF_8));return r;
    }
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(SerpAdvancedImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'SERP fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
