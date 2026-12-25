package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.app.connector.elmo.ElmoWorkflowFixture;
import ru.adops.app.ElmoLocalGeoSample.*;
import ru.adops.app.GeoSampleModels.*;

import javax.sql.DataSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual dedicated restricted-role PG workflow with pure synthetic V016 response bodies; no provider transport. */
class ElmoGeoSamplePostgresTest {
    private static final String PW="geo-fixture-only-password",HASH="a".repeat(64),ACTOR="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper();
    private PostgreSQLContainer<?> pg;private JdbcTemplate runtime;private TransactionTemplate tx;private PGSimpleDataSource runtimeSource,migrator;
    private ElmoGeoSampleRepository geo;private ElmoImportRepository imports;private ElmoConnector.Binding binding;private CurrentBinding current;
    @BeforeEach void setup()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        String stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");
        execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString());
        migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        provision(ws,ACTOR,"OWNER");provision(ws,VIEWER,"VIEWER");provision(ws,OTHER,"OWNER");provision(ws2,ACTOR,"OWNER");
        runtimeSource=source(stage,"adops_runtime",PW);runtime=new JdbcTemplate(runtimeSource);new StagingDatabaseRoleGuard(runtime).verify();var tm=new DataSourceTransactionManager(runtimeSource);tx=new TransactionTemplate(tm);
        in(ws,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Geo sample')",ws,p);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;});
        imports=new ElmoImportRepository(runtime,json,tm);geo=new ElmoGeoSampleRepository(runtime,json,tm);
        binding=new ElmoConnector.Binding(ws,p,UUID.randomUUID(),URI.create("https://elmo.internal:8443"),"fixture-ref",ElmoConnector.VERSION,"org1","brand1",ElmoWorkflowFixture.promptId(),"example.com");
        current=new CurrentBinding(binding.connectorId(),HASH,binding.providerOrganizationId(),binding.providerBrandId(),binding.providerPromptId(),binding.expectedDomain());
    }
    @AfterEach void stop(){if(pg!=null)pg.stop();}
    @Test void exactStoredCohortDerivesIndependentCountsAndImmutableHistory(){
        UUID run1=ElmoWorkflowFixture.runId(),run2=UUID.randomUUID(),run3=UUID.randomUUID();
        UUID a=store(run1,true,true),b=store(run2,false,true),c=store(run3,false,false),dup=store(run1,true,true);
        var candidates=geo.candidates(ws,p,ACTOR,null,2,current);assertTrue(candidates.get("available").booleanValue());assertEquals(2,candidates.get("items").size());
        var next=geo.candidates(ws,p,ACTOR,UUID.fromString(candidates.get("nextAfterId").textValue()),2,current);assertEquals(2,next.get("items").size());assertTrue(next.get("nextAfterId").isNull());
        assertFalse(geo.candidates(ws,p,ACTOR,null,10,null).get("available").booleanValue());assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.candidates(ws,p,VIEWER,null,10,current));
        var key=new CellKey("chatgpt","openai-api","US",true);var empty=new CellKey("claude","anthropic-api",null,false);
        var dec=new Declarations(binding.providerPromptId(),HASH,"en",null);
        Instant start=Instant.parse("2026-12-22T12:00:00Z"),end=start.plusSeconds(60);
        var selection=new Selection(cfg,binding.connectorId(),HASH,start,end,dec,List.of(new CellPlan(key,5,List.of(a,b,c)),new CellPlan(empty,1,List.of())));
        var preview=geo.createPlan(ws,p,ACTOR,selection,current);UUID plan=UUID.fromString(preview.get("planId").textValue());String sha=preview.get("planSha256").textValue();
        assertEquals(preview,geo.plan(ws,p,ACTOR,plan));assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.plan(ws,p,OTHER,plan));assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.plan(ws,p,VIEWER,plan));
        var cell=preview.get("result").get("cells").get(0);
        assertEquals(5,cell.get("expectedCount").intValue());assertEquals(3,cell.get("selectedCount").intValue());assertEquals(2,cell.get("eligibleCount").intValue());assertEquals(1,cell.get("noExtractedTextCount").intValue());assertEquals(2,cell.get("unselectedExpectedCount").intValue());
        assertEquals(1,cell.get("reportedBrandMentions").intValue());assertEquals(1,cell.get("withOwnDomainCitation").intValue());assertEquals(3,cell.get("selectionCoverage").get("numerator").intValue());assertEquals(5,cell.get("selectionCoverage").get("denominator").intValue());assertEquals(1,cell.get("observedMentionRate").get("numerator").intValue());assertEquals(2,cell.get("observedMentionRate").get("denominator").intValue());
        assertEquals("PARTIAL",preview.get("result").get("metric").get("verdict").textValue());assertEquals(2,preview.get("result").get("metric").get("eligibleSourceImportIds").size());
        assertTrue(preview.get("result").get("cells").get(1).get("observedMentionRate").isNull());assertFalse(preview.get("authorizesMetricPass").booleanValue());assertFalse(preview.toString().contains("SECRET_"));assertFalse(preview.toString().contains("example.com"));
        // Direct SQL forgery independently rejected despite valid current owner + exact binding GUC.
        var forged=assertThrows(DataAccessException.class,()->in(ws,()->{
            geoContext();
            return runtime.update("""
              INSERT INTO s6_geo_sample_plan(workspace_id,project_id,id,owner_principal,config_version_id,catalog_version_id,connector_id,binding_sha256,provider_organization_id,provider_brand_id,provider_prompt_id,expected_domain,window_start,window_end,planned_at,expires_at,declarations,cells,preview_result,plan_sha256)
              SELECT workspace_id,project_id,?,owner_principal,config_version_id,catalog_version_id,connector_id,binding_sha256,provider_organization_id,provider_brand_id,provider_prompt_id,expected_domain,window_start,window_end,planned_at,expires_at,declarations,cells,jsonb_set(preview_result,'{cells,0,eligibleCount}','3'),? FROM s6_geo_sample_plan WHERE id=?
              """,UUID.randomUUID(),"0".repeat(64),plan);
        }));assertTrue(forged.getMostSpecificCause().getMessage().contains("forged preview result"));
        // V016 source observedAt nanos are preserved in JSON. PG's timestamp rounding alone would wrongly admit b at +1us.
        var boundary=assertThrows(DataAccessException.class,()->in(ws,()->runtime.queryForObject("""
            SELECT s6_geo_select(jsonb_populate_record(NULL::s6_geo_sample_plan,to_jsonb(pl)||jsonb_build_object('window_start',?::timestamptz)),pl.cells->0->'key',?)::text
            FROM s6_geo_sample_plan pl WHERE id=?
            """,String.class,start.plusNanos(1000).atOffset(ZoneOffset.UTC),b,plan)));
        assertTrue(boundary.getMostSpecificCause().getMessage().contains("selected source mismatch"));
        assertThrows(DataAccessException.class,()->in(ws,()->runtime.update("""
            INSERT INTO s6_geo_sample_selection(workspace_id,project_id,plan_id,cell_position,import_id,provider_run_id,normalized_sha256,selected)
            SELECT workspace_id,project_id,plan_id,cell_position,?,provider_run_id,normalized_sha256,jsonb_set(selected,'{importId}',to_jsonb(?::text))
            FROM s6_geo_sample_selection WHERE plan_id=? AND import_id=?
            """,dup,dup.toString(),plan,a)));
        String idem=UUID.randomUUID().toString();var sample=geo.register(ws,p,ACTOR,plan,sha,idem,current);UUID sampleId=UUID.fromString(sample.get("sampleId").textValue());
        var detail=geo.detail(ws,p,VIEWER,sampleId);assertEquals(preview.get("result"),detail.get("result"));assertEquals(1,geo.history(ws,p,VIEWER).get("total").intValue());
        assertEquals(3,count(ws,"s6_geo_sample_selection"));assertEquals(2,count(ws,"s6_geo_sample_cell"));assertEquals(3,count(ws,"s6_geo_sample_ref"));assertEquals(0,count(ws2,"s6_geo_sample"));
        assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.detail(ws2,p,ACTOR,sampleId));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.register(ws,p,OTHER,plan,sha,idem,null)).code());
        assertEquals(sample,geo.register(ws,p,ACTOR,plan,sha,idem,null));assertEquals("PLAN_ALREADY_REGISTERED",assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.register(ws,p,ACTOR,plan,sha,UUID.randomUUID().toString(),current)).code());
        // Distinct import IDs of the same original run cannot be double-counted. Both imports are valid completed V016.
        assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.createPlan(ws,p,ACTOR,new Selection(cfg,binding.connectorId(),HASH,start,end,dec,List.of(new CellPlan(key,2,List.of(a,dup)))),current));
        assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.createPlan(ws,p,ACTOR,new Selection(cfg,binding.connectorId(),HASH,start.minusSeconds(60),start,dec,List.of(new CellPlan(key,1,List.of(a)))),current));
        assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.createPlan(ws,p,ACTOR,new Selection(cfg,binding.connectorId(),HASH,start,end,dec,List.of(new CellPlan(new CellKey("chatgpt","openai-api",null,true),1,List.of(a)))),current));
        for(String table:List.of("s6_geo_sample_plan","s6_geo_sample_selection","s6_geo_sample","s6_geo_sample_cell","s6_geo_sample_ref")){
            assertFalse(runtime.queryForObject("SELECT has_any_column_privilege('adops_gsc_fixture_worker',?,'SELECT,INSERT,UPDATE,REFERENCES')",Boolean.class,table));
            assertThrows(DataAccessException.class,()->in(ws,()->runtime.update("UPDATE "+table+" SET workspace_id=workspace_id")));
            assertThrows(DataAccessException.class,()->in(ws,()->runtime.update("DELETE FROM "+table)));
            assertThrows(DataAccessException.class,()->in(ws,()->runtime.update("TRUNCATE "+table)));
        }
        // Eight explicitly declared cells and 120 owner-expected slots are bounded without inventing unseen provider runs.
        var eight=new ArrayList<CellPlan>();eight.add(new CellPlan(key,15,List.of(a)));
        for(String model:List.of("claude","gemini","copilot","perplexity","grok","mistral","deepseek"))eight.add(new CellPlan(new CellKey(model,"openai-api",null,false),15,List.of()));
        var max=geo.createPlan(ws,p,ACTOR,new Selection(cfg,binding.connectorId(),HASH,start,end,dec,eight),current);
        assertEquals(8,max.get("result").get("cells").size());
        eight.set(0,new CellPlan(key,16,List.of(a)));assertThrows(IllegalArgumentException.class,()->geo.createPlan(ws,p,ACTOR,new Selection(cfg,binding.connectorId(),HASH,start,end,dec,eight),current));
        // New config cannot open a new historical confirmation, but existing exact-key replay survives.
        var unregistered=geo.createPlan(ws,p,ACTOR,selection,current);UUID pending=UUID.fromString(unregistered.get("planId").textValue());
        var badDigest=assertThrows(DataAccessException.class,()->in(ws,()->{
            geoContext();
            return runtime.update("""
              INSERT INTO s6_geo_sample(workspace_id,project_id,id,plan_id,owner_principal,plan_sha256,idem_key,result,result_sha256)
              SELECT workspace_id,project_id,?,id,owner_principal,plan_sha256,?,preview_result,? FROM s6_geo_sample_plan WHERE id=?
              """,UUID.randomUUID(),UUID.randomUUID().toString(),"1".repeat(64),pending);
        }));assertTrue(badDigest.getMostSpecificCause().getMessage().contains("forged sample digest"));
        UUID newCfg=UUID.randomUUID();
        in(ws,()->{runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,newCfg);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",newCfg,ws,p);return true;});
        assertEquals(sample,geo.register(ws,p,ACTOR,plan,sha,idem,current));
        assertEquals("PLAN_STALE",assertThrows(ElmoGeoSampleRepository.Problem.class,()->geo.register(ws,p,ACTOR,UUID.fromString(unregistered.get("planId").textValue()),unregistered.get("planSha256").textValue(),UUID.randomUUID().toString(),current)).code());
        assertEquals(1,count(ws,"s6_geo_sample"));
        assertEquals(4,count(ws,"s3_elmo_import"));assertEquals(16,count(ws,"s3_elmo_intent"));assertEquals(16,count(ws,"s3_elmo_response"));assertEquals(4,count(ws,"s3_elmo_result"));
    }
    private UUID store(UUID providerRun,boolean mention,boolean text){
        var queued=imports.create(binding,HASH,ACTOR,providerRun,UUID.randomUUID().toString(),cfg,binding.providerOrganizationId(),binding.providerBrandId(),binding.providerPromptId(),binding.expectedDomain(),HASH);
        var claim=imports.claim(binding,HASH).orElseThrow();
        var connector=new ElmoConnector(binding,request->{
            var intent=imports.reserveRead(claim,binding,HASH,request);assertTrue(intent.allowed());assertTrue(intent.newlyIssued());
            var fixture=ElmoWorkflowFixture.response(request);
            String body=new String(fixture.body(),StandardCharsets.UTF_8);
            if(request.endpoint()==ElmoConnector.Endpoint.RUN){
                body=body.replace(ElmoWorkflowFixture.runId().toString(),providerRun.toString());
                if(!mention)body=body.replace("\"brandMentioned\":true","\"brandMentioned\":false").replace("https://example.com/a?secret","https://other.invalid/a?secret").replace("\"domain\":\"example.com\"","\"domain\":\"other.invalid\"");
                if(!mention&&text)body=body.replace("2026-12-22T12:00:00Z","2026-12-22T12:00:00.000000999Z");
                if(!text)body=body.replace("\"SECRET_ANSWER\"","null");
            }
            byte[] raw=body.getBytes(StandardCharsets.UTF_8);Instant fetched=Instant.now().truncatedTo(ChronoUnit.MICROS);
            assertTrue(imports.completeRead(claim,intent.intentId(),binding,HASH,"COMPLETE",FixtureRegistry.sha(raw),raw.length,fetched));return new ElmoConnector.Reply(200,"application/json",null,raw,fetched);
        },Clock.systemUTC());
        var receipt=connector.importExisting(new ElmoConnector.Request(ws,p,binding.connectorId(),queued.id(),providerRun));
        assertTrue(imports.finish(claim,binding,HASH,receipt));return queued.id();
    }
    private void geoContext(){runtime.queryForObject("SELECT set_config('adops.geo_actor',?,true)",String.class,ACTOR);try{runtime.queryForObject("SELECT set_config('adops.geo_binding',?,true)",String.class,json.writeValueAsString(current));}catch(Exception e){throw new AssertionError(e);}}
    private int count(UUID w,String table){return in(w,()->runtime.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private <T>T in(UUID w,java.util.function.Supplier<T> action){return tx.execute(t->{runtime.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private void provision(UUID workspace,String actor,String role)throws Exception{
        var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Geo fixture'").replace("\\gset",";");
        execute(migrator,pre);
    }
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
