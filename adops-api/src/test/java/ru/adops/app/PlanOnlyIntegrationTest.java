package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Executors;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=plan-owner","ADOPS_DEV_PASSWORD=test-password-1234","ADOPS_PLAN_WORKER_ENABLED=false"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class PlanOnlyIntegrationTest {
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);
        r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;
    @Autowired PlanOnlyService service;@Autowired PlanOnlyQueue queue;@Autowired TransactionTemplate tx;
    private static final String P="/api/v1";
    private static final String H="X-Workspace-Id";
    private static final String CONFIG="""
      {"siteUrl":"https://example.com","market":"CY","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}
      """;
    private JsonNode body(org.springframework.test.web.servlet.ResultActions r)throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
    private MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r,UUID ws) {
        return r.header(H,ws.toString()).with(user("plan-owner").roles("OWNER")).with(csrf())
                  .contentType("application/json");
    }
    @Test void immutableVersionsDurableQueueAndMembership() throws Exception {
        UUID ws=PlanOnlyService.workspaceFor("plan-owner");
        UUID viewer=PlanOnlyService.workspaceFor("plan-viewer");
        service.seed("plan-viewer","VIEWER");
        mvc.perform(get(P+"/projects")).andExpect(status().isUnauthorized());
        mvc.perform(get(P+"/projects").with(user("plan-owner").roles("OWNER"))).andExpect(status().isBadRequest());
        mvc.perform(owner(get(P+"/projects"),UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(post(P+"/projects").header(H,viewer.toString()).with(user("plan-viewer").roles("VIEWER")).with(csrf())
             .contentType("application/json").content("{\"name\":\"Denied\",\"config\":"+CONFIG+"}")).andExpect(status().isForbidden());

        var p=body(mvc.perform(owner(post(P+"/projects"),ws).content("{\"name\":\"Demo\",\"config\":"+CONFIG+"}"))
            .andExpect(status().isCreated()));
        String id=p.get("id").asText(),cfg=p.get("configVersionId").asText(),base=P+"/projects/"+id;
        mvc.perform(get(base).header(H,viewer.toString()).with(user("plan-viewer").roles("VIEWER"))).andExpect(status().isNotFound());
        mvc.perform(get(base).header(H,ws.toString()).with(user("plan-viewer").roles("VIEWER"))).andExpect(status().isNotFound());
        mvc.perform(post(base+"/run-plans").header(H,ws.toString()).with(user("plan-owner").roles("OWNER"))
            .contentType("application/json").content("{}")).andExpect(status().isForbidden());

        String rule=db.queryForObject("SELECT rule_id FROM catalog_rule ORDER BY ordinal LIMIT 1",String.class);
        String planBody=json.writeValueAsString(java.util.Map.of("configVersionId",cfg,"ruleIds",java.util.List.of(rule)));
        var plan=body(mvc.perform(owner(post(base+"/run-plans"),ws).content(planBody)).andExpect(status().isOk()));
        String request=json.writeValueAsString(java.util.Map.of("planId",plan.get("planId").asText(),"planHash",plan.get("planHash").asText()));
        String key="integration-key-"+UUID.randomUUID();
        var run=body(mvc.perform(owner(post(base+"/runs"),ws).header("Idempotency-Key",key).content(request))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED")));
        UUID runId=UUID.fromString(run.get("runId").asText());

        // Exactly one of two concurrent workers may claim the one queued job.
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->queue.claim(ws));var b=pool.submit(()->queue.claim(ws));
            var first=a.get();var second=b.get();
            assertEquals(1,(first.isPresent()?1:0)+(second.isPresent()?1:0));
            var claim=first.orElseGet(second::orElseThrow);
            // Simulate process crash/expired lease; old fence cannot finalize.
            // V003 freezes lease identity. Wait for the real 30s expiry instead
            // of modifying live state with an impossible UPDATE.
            Thread.sleep(31_000);
            var recovered=queue.claim(ws).orElseThrow();assertEquals(claim.attempt()+1,recovered.attempt());
            assertFalse(queue.skipUnsupported(claim));assertTrue(queue.skipUnsupported(recovered));
        }
        mvc.perform(owner(get(base+"/runs/"+runId),ws)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED_PARTIAL"))
              .andExpect(jsonPath("$.executionCounts.SKIPPED").value(1)).andExpect(jsonPath("$.verdictCounts.NO_DATA").value(1));
        mvc.perform(owner(post(base+"/config-versions"),ws).content("{\"expectedVersionId\":\""+cfg+"\",\"config\":"+CONFIG+"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.configVersion").value(2));
        mvc.perform(owner(post(base+"/runs"),ws).header("Idempotency-Key",key).content(request))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.runId").value(runId.toString()));
        mvc.perform(owner(post(base+"/runs"),ws).header("Idempotency-Key","another-key-"+UUID.randomUUID()).content(request))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PLAN_USED"));

        // A fresh run is cancelled before any claim/attempt. Its rows must still
        // be immutable, and no new job may be inserted after cancellation.
        String cfg2=body(mvc.perform(owner(get(base),ws)).andExpect(status().isOk())).get("configVersionId").asText();
        var plan2=body(mvc.perform(owner(post(base+"/run-plans"),ws).content(json.writeValueAsString(java.util.Map.of(
            "configVersionId",cfg2,"ruleIds",java.util.List.of(rule))))).andExpect(status().isOk()));
        String request2=json.writeValueAsString(java.util.Map.of("planId",plan2.get("planId").asText(),"planHash",plan2.get("planHash").asText()));
        UUID cancelled=UUID.fromString(body(mvc.perform(owner(post(base+"/runs"),ws)
            .header("Idempotency-Key","cancel-key-"+UUID.randomUUID()).content(request2)).andExpect(status().isAccepted())).get("runId").asText());
        rejectSql(ws,"UPDATE s1_run SET selected=selected+1 WHERE workspace_id=? AND id=?",ws,cancelled);
        rejectSql(ws,"UPDATE s1_job SET attempt=attempt+1 WHERE workspace_id=? AND run_id=?",ws,cancelled);
        rejectSql(ws,"UPDATE s1_job SET ordinal=2 WHERE workspace_id=? AND run_id=?",ws,cancelled);
        rejectSql(ws,"UPDATE s1_run SET status='COMPLETED_PARTIAL' WHERE workspace_id=? AND id=?",ws,cancelled);
        mvc.perform(owner(post(P+"/runs/"+cancelled+"/cancel"),ws)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.verdictCounts.NO_DATA").value(1));
        rejectSql(ws,"DELETE FROM s1_job WHERE workspace_id=? AND run_id=?",ws,cancelled);
        rejectSql(ws,"DELETE FROM s1_run WHERE workspace_id=? AND id=?",ws,cancelled);
        String another=db.queryForObject("SELECT rule_id FROM catalog_rule WHERE rule_id<>? ORDER BY ordinal LIMIT 1",String.class,rule);
        rejectSql(ws,"INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status) VALUES(?,?,?,?,?,?,2,'QUEUED')",
            ws,UUID.fromString(id),cancelled,UUID.randomUUID(),"2026-12-23-v1",another);

        // Exercise RLS as a distinct non-BYPASSRLS role, not Testcontainers' superuser.
        db.execute("CREATE ROLE s1_ro_test NOLOGIN NOBYPASSRLS");
        db.execute("GRANT USAGE ON SCHEMA public TO s1_ro_test");
        db.execute("GRANT SELECT ON s1_project TO s1_ro_test");
        tx.executeWithoutResult(t->{
            db.execute("SET LOCAL ROLE s1_ro_test");
            db.queryForObject("SELECT set_config('adops.workspace_id','',true)",String.class);
            assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s1_project",Integer.class));
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());
            assertEquals(1,db.queryForObject("SELECT count(*)::int FROM s1_project",Integer.class));
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,viewer.toString());
            assertEquals(0,db.queryForObject("SELECT count(*)::int FROM s1_project",Integer.class));
        });
    }
    private void rejectSql(UUID ws,String sql,Object... args) {
        var ex=assertThrows(org.springframework.dao.DataAccessException.class,()->tx.executeWithoutResult(t->{
            db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());
            db.update(sql,args);
        }));
        assertTrue(ex.getMostSpecificCause().getMessage().contains("S1a"),ex.getMostSpecificCause().getMessage());
    }
}
