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
import ru.adops.app.connector.har.HarVideoResponseReportParser;
import ru.adops.app.connector.har.HarVideoResponseReportParser.*;
import ru.adops.app.connector.har.HarVideoResponseReportParserTest;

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
class HarVideoResponseImportPostgresTest {
    private static final String PW="har-video-response-fixture-only",CATALOG="2026-12-23-v1",ORIGIN="https://example.com";
    private static final String OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private HarVideoResponseImportRepository repo;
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
        for(UUID tenant:List.of(ws,ws2))scoped(tenant,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'HAR_VIDEO_RESPONSE fixture')",tenant,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",tenant,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,tenant,p);return true;});
        repo=new HarVideoResponseImportRepository(db,json,tm);
    }


    @AfterEach void stop(){if(pg!=null)pg.stop();}


    @Test void authorizedImportReplayAndHistoryWithRealRestrictedRepository()throws Exception{
        var service=new HarVideoResponseImportService(repo);
        byte[] raw=fixture("b".repeat(64),"/fixture-public-page");
        var preview=service.preview(ws,p,OWNER,body(upload(raw,cfg)));
        // The authoritative preview creation time, not the earlier parsedAt, limits captures.
        var binding=new Binding(ws,p,cfg,CATALOG,ORIGIN);
        var olderClock=HarVideoResponseReportParser.parse(binding,UUID.randomUUID(),Instant.parse("2025-12-31T23:59:59Z"),fixture("d".repeat(64),"/fixture-public-page"));
        var olderPreview=repo.preview(ws,p,OWNER,cfg,ORIGIN,olderClock);
        assertTrue(Instant.parse(olderClock.documentStartedAt()).isAfter(Instant.parse(olderClock.parsedAt())));
        assertEquals(olderPreview,repo.getPreview(ws,p,OWNER,olderPreview.previewId()));
        Instant future=Instant.now().plus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);
        var futureReceipt=HarVideoResponseReportParser.parse(binding,UUID.randomUUID(),Instant.parse("2026-01-01T00:00:00Z"),fixture("e".repeat(64),"/fixture-public-page",future));
        assertCode(400,"INVALID_HAR_VIDEO_RESPONSE_REPORT",()->repo.preview(ws,p,OWNER,cfg,ORIGIN,futureReceipt));
        assertEquals(2,preview.receipt().rows().size());
        assertEquals(2,json.valueToTree(preview.receipt()).path("counts").path("retainedCount").asInt());
        assertEquals(404,preview.receipt().rows().getFirst().reportedStatus());
        assertEquals(410,preview.receipt().rows().getLast().reportedStatus());
        assertTrue(Instant.parse(preview.receipt().pageStartedAt()).isAfter(Instant.parse(preview.receipt().documentStartedAt())));
        assertFalse(preview.receipt().authorizesMetricPass());
        assertEquals(7,json.valueToTree(preview).size());
        assertFalse(json.writeValueAsString(preview).contains("fixture-public-page"));
        assertEquals(Duration.ofMinutes(15),Duration.between(Instant.parse(preview.createdAt()),Instant.parse(preview.expiresAt())));
        assertCode(403,"WORKSPACE_ACCESS_DENIED",()->repo.getPreview(ws,p,VIEWER,preview.previewId()));
        assertCode(404,"HAR_VIDEO_RESPONSE_PREVIEW_NOT_FOUND",()->repo.getPreview(ws,p,OTHER,preview.previewId()));
        assertCode(404,"HAR_VIDEO_RESPONSE_PREVIEW_NOT_FOUND",()->repo.getPreview(ws2,p,OWNER,preview.previewId()));
        var duplicate=service.preview(ws,p,OTHER,body(upload(raw,cfg)));
        var sameRun=service.preview(ws,p,OTHER,body(upload(fixture("b".repeat(64),"/fixture-other-public-page"),cfg)));
        var unused=service.preview(ws,p,OWNER,body(upload(fixture("c".repeat(64),"/fixture-public-page"),cfg)));
        String idem=key();HarVideoResponseImportRepository.Import committed;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var one=pool.submit(()->service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
            var two=pool.submit(()->service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
            committed=one.get(20,TimeUnit.SECONDS);assertEquals(committed,two.get(20,TimeUnit.SECONDS));
        }
        assertEquals("COMMITTED",committed.status());assertEquals(preview.receipt(),committed.receipt());
        assertEquals(8,json.valueToTree(committed).size());assertEquals(1,count(ws,"s3_har_video_response_import"));
        var summary=repo.listImports(ws,p,VIEWER).items().getFirst();
        assertFalse(summary.receipt().has("rows"));assertFalse(summary.receipt().has("approvedMedia"));assertEquals(31,summary.receipt().size());assertEquals(HarVideoResponseReportParser.summary(committed.receipt()),summary.receipt());
        assertEquals(committed,repo.getImport(ws,p,VIEWER,committed.importId()));
        assertCode(404,"HAR_VIDEO_RESPONSE_IMPORT_NOT_FOUND",()->repo.getImport(ws2,p,OWNER,committed.importId()));
        assertCode(409,"HAR_VIDEO_RESPONSE_PREVIEW_USED",()->repo.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key()));
        assertCode(409,"IDEMPOTENCY_CONFLICT",()->repo.confirm(ws,p,OWNER,preview.previewId(),"f".repeat(64),idem));
        assertCode(409,"HAR_VIDEO_RESPONSE_DUPLICATE_REPORT",()->repo.confirm(ws,p,OTHER,duplicate.previewId(),duplicate.previewHash(),key()));
        assertCode(409,"HAR_VIDEO_RESPONSE_DUPLICATE_REPORT",()->repo.confirm(ws,p,OTHER,sameRun.previewId(),sameRun.previewHash(),key()));
        UUID next=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.org/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(committed,service.confirm(ws,p,OWNER,idem,body(confirm(preview))));
        assertEquals(preview,repo.getPreview(ws,p,OWNER,preview.previewId()));
        assertEquals(committed,repo.getImport(ws,p,VIEWER,committed.importId()));
        assertCode(409,"HAR_VIDEO_RESPONSE_CONFIG_STALE",()->repo.confirm(ws,p,OWNER,unused.previewId(),unused.previewHash(),key()));
    }
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    static class WebFixture {
        @Bean HarVideoResponseImportController controller(HarVideoResponseImportService service){return new HarVideoResponseImportController(service);}
        @Bean HarVideoResponseImportAdvice advice(){return new HarVideoResponseImportAdvice();}
    }
    @Test void actualHttpRouteWithRestrictedStorageRejectsNativeAndReplaysMaskedReport()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);
            context.addBeanFactoryPostProcessor(factory->factory.registerSingleton("harService",new HarVideoResponseImportService(repo)));
            context.refresh();
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new HarVideoResponseUploadFilter()).apply(springSecurity()).build();
            String previews="/api/v1/projects/"+p+"/har-video-response-import-previews",imports="/api/v1/projects/"+p+"/har-video-response-imports";
            byte[] raw=HarVideoResponseReportParserTest.writerMaskedFixture(); // Exact masked output from sealed synthetic pinned writer fixture.
            String request=upload(raw,cfg);
            mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).header("X-Workspace-Id",ws.toString()).contentType("application/json").content(request))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"));
            mvc.perform(post(previews).with(user(VIEWER).roles("VIEWER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).contentType("application/json").content(request))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"));
            byte[] nativeRaw;try(var in=getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-video-writer-output.har.json")){assertNotNull(in);nativeRaw=in.readAllBytes();}
            assertEquals(4629,raw.length);assertEquals("fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376",sha(new String(raw,StandardCharsets.US_ASCII)));
            assertEquals(30661,nativeRaw.length);assertEquals("e8c30809a6fefdad99532b1f1ad50c360d2624c2f9621ea3b6ab10186529f9e4",sha(new String(nativeRaw,StandardCharsets.UTF_8)));
            var rejected=mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString())
                .contentType("application/json").content(upload(nativeRaw,cfg))).andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store")).andReturn();
            var rejection=json.readTree(rejected.getResponse().getContentAsString());assertEquals(6,rejection.size());assertFalse(rejection.toString().contains("example.com"));assertFalse(rejection.toString().contains("WebInspector"));assertEquals(0,count(ws,"s3_har_video_response_preview"));
            byte[] manifestRaw;try(var in=getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-video-targets.json")){assertNotNull(in);manifestRaw=in.readAllBytes();}
            assertEquals(1773,manifestRaw.length);assertEquals("4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6",sha(new String(manifestRaw,StandardCharsets.US_ASCII)));
            var rejectedManifest=mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).contentType("application/json").content(upload(manifestRaw,cfg))).andExpect(status().isBadRequest()).andReturn();
            assertFalse(rejectedManifest.getResponse().getContentAsString().contains("example.com"));assertEquals(0,count(ws,"s3_har_video_response_preview"));
            var created=mvc.perform(post(previews).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString())
                .contentType("application/json").content(request)).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store")).andReturn();
            var preview=json.readTree(created.getResponse().getContentAsString());assertEquals(7,preview.size());assertEquals(33,preview.path("receipt").size());assertFalse(preview.has("catalogVersionId"));
            assertEquals(sha(new String(raw,StandardCharsets.US_ASCII)),preview.path("receipt").path("fileSha256").asText());
            var counts=preview.path("receipt").path("counts");
            assertEquals(8,counts.size());assertEquals(23,counts.path("nativeEntriesCount").asInt());assertEquals(21,counts.path("approvedMediaCount").asInt());assertEquals(4,counts.path("retainedCount").asInt());assertEquals(7,counts.path("omittedUnknownCount").asInt());assertEquals(2,counts.path("omittedUnsupportedCount").asInt());assertEquals(1,counts.path("omittedUnselectedCount").asInt());assertEquals(8,counts.path("omittedNoneligibleCount").asInt());assertEquals(0,counts.path("omittedLimitCount").asInt());
            var rr=preview.path("receipt");assertEquals(2,rr.path("documentOrdinal").asInt());assertEquals(21,rr.path("approvedMedia").size());assertEquals(4,rr.path("rows").size());
            assertEquals(List.of(3,4,5,6),java.util.stream.IntStream.range(0,4).mapToObj(i->rr.path("rows").get(i).path("ordinal").asInt()).toList());
            assertEquals(List.of(404,410,200,200),java.util.stream.IntStream.range(0,4).mapToObj(i->rr.path("rows").get(i).path("reportedStatus").asInt()).toList());
            assertEquals(List.of("video/mp4","UNRETAINED","text/html","application/json"),java.util.stream.IntStream.range(0,4).mapToObj(i->rr.path("rows").get(i).path("reportedMime").asText()).toList());
            assertEquals("4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6",rr.path("approvedInventoryFileSha256").asText());assertEquals(1773,rr.path("approvedInventoryFileBytes").asInt());
            assertEquals("e8c30809a6fefdad99532b1f1ad50c360d2624c2f9621ea3b6ab10186529f9e4",preview.path("receipt").path("nativeFileSha256").asText());
            assertFalse(preview.toString().contains("example.com"));assertFalse(preview.toString().contains("WebInspector"));assertFalse(preview.path("receipt").path("authorizesMetricPass").asBoolean());
            String confirm=json.createObjectNode().put("previewId",preview.path("previewId").asText()).put("previewHash",preview.path("previewHash").asText()).put("confirmImport",true).toString(),idem=key();
            var committed=mvc.perform(post(imports).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).header("Idempotency-Key",idem)
                .contentType("application/json").content(confirm)).andExpect(status().isCreated()).andReturn();
            JsonNode commit=json.readTree(committed.getResponse().getContentAsString());assertEquals(8,commit.size());assertFalse(commit.has("catalogVersionId"));
            var replay=mvc.perform(post(imports).with(user(OWNER).roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",ws.toString()).header("Idempotency-Key",idem)
                .contentType("application/json").content(confirm)).andExpect(status().isCreated()).andReturn();
            assertEquals(commit,json.readTree(replay.getResponse().getContentAsString()));assertEquals(1,count(ws,"s3_har_video_response_import"));
            var history=mvc.perform(get(imports).with(user(VIEWER).roles("VIEWER")).header("X-Workspace-Id",ws.toString())).andExpect(status().isOk()).andReturn();
            var listed=json.readTree(history.getResponse().getContentAsString());assertEquals(1,listed.path("total").asInt());assertFalse(listed.path("items").path(0).path("receipt").has("rows"));assertFalse(listed.path("items").path(0).path("receipt").has("approvedMedia"));assertEquals(31,listed.path("items").path(0).path("receipt").size());
            mvc.perform(get(imports+"/"+commit.path("importId").asText()).with(user(OWNER).roles("OWNER")).header("X-Workspace-Id",ws2.toString())).andExpect(status().isNotFound());
        }
    }
    private byte[] fixture(String nativeHash,String page)throws Exception{return fixture(nativeHash,page,Instant.parse("2026-01-01T00:00:00Z"));}
    private byte[] fixture(String nativeHash,String page,Instant observed)throws Exception{
        // Explicit unit-only normalized synthetic variant; no claim of actual native provenance.
        ObjectNode o=json.createObjectNode().put("schema","har-video-response-owner-file-v1").put("adapterRevision","har-video-response-offline-v1");
        o.put("nativeFileSha256",nativeHash).put("nativeFileBytes",123).put("nativeHarVersion","1.2").put("creatorProduct","WEBINSPECTOR_WEBKIT_537_36");
        o.put("expectedOriginSha256",sha(ORIGIN)).put("pageUrlSha256",sha(ORIGIN+page));
        o.put("pageStartedAt",HarVideoResponseReportParser.timestamp(observed.plusMillis(1))).put("documentOrdinal",1).put("documentStartedAt",HarVideoResponseReportParser.timestamp(observed));
        // Two selected same-origin declarations; sorted by hash, not URL order.
        String first=sha(ORIGIN+"/fixture-resource"),second=sha(ORIGIN+"/fixture-resource-two");
        o.put("approvedInventoryFileSha256",sha("synthetic-manifest-"+page)).put("approvedInventoryFileBytes",123);
        var media=o.putArray("approvedMedia");for(String h:new TreeSet<>(List.of(first,second)))media.addObject().put("resourceUrlSha256",h).put("declaredExpectedMime","video/mp4");
        o.putObject("counts").put("nativeEntriesCount",3).put("approvedMediaCount",2).put("retainedCount",2).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedUnselectedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
        var rows=o.putArray("rows");
        rows.addObject().put("ordinal",2).put("resourceUrlSha256",first).put("startedAt",HarVideoResponseReportParser.timestamp(observed.plusMillis(20))).put("reportedStatus",404).put("declaredExpectedMime","video/mp4").put("reportedMime","video/mp4").put("candidateKind","REPORTED_HTTP_NOT_FOUND");
        rows.addObject().put("ordinal",3).put("resourceUrlSha256",second).put("startedAt",HarVideoResponseReportParser.timestamp(observed.plusMillis(30))).put("reportedStatus",410).put("declaredExpectedMime","video/mp4").put("reportedMime","UNRETAINED").put("candidateKind","REPORTED_HTTP_NOT_FOUND");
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
    private String confirm(HarVideoResponseImportRepository.Preview pr){return json.createObjectNode().put("previewId",pr.previewId().toString()).put("previewHash",pr.previewHash()).put("confirmImport",true).toString();}
    private static org.springframework.mock.web.MockHttpServletRequest body(String content){
        var r=new org.springframework.mock.web.MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(content.getBytes(StandardCharsets.UTF_8));return r;
    }
    private static void assertCode(int status,String code,Runnable run){var ex=assertThrows(HarVideoResponseImportRepository.Problem.class,run::run);assertEquals(status,ex.status());assertEquals(code,ex.code());}
    private static String key(){return UUID.randomUUID().toString();}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'HAR_VIDEO_RESPONSE fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
