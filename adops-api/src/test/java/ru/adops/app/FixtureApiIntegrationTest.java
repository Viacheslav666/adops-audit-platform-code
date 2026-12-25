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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=fixture-api-owner","ADOPS_DEV_PASSWORD=test-password-1234",
    "ADOPS_PLAN_WORKER_ENABLED=false","ADOPS_FIXTURE_ENABLED=true"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class FixtureApiIntegrationTest {
    private static final UUID WS=PlanOnlyService.workspaceFor("fixture-api-owner");
    private static final String P="/api/v1",H="X-Workspace-Id";
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("ADOPS_FIXTURE_WORKSPACE_IDS",WS::toString);r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired PlanOnlyQueue queue;@Autowired FixtureWorker worker;@Autowired PlanOnlyService service;@Autowired JdbcTemplate db;
    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r){
        return r.header(H,WS.toString()).with(user("fixture-api-owner").roles("OWNER")).with(csrf()).contentType("application/json");
    }
    private JsonNode body(ResultActions r)throws Exception{return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void fixtureRoutesAndNoCrossWorkspaceDisclosure()throws Exception{
        mvc.perform(get(P+"/fixtures").header(H,WS.toString())).andExpect(status().isUnauthorized());
        var f=body(mvc.perform(owner(get(P+"/fixtures"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))).get("items").get(0);
        service.seed("fixture-api-viewer","VIEWER");UUID viewer=PlanOnlyService.workspaceFor("fixture-api-viewer");
        mvc.perform(get(P+"/fixtures").header(H,viewer.toString()).with(user("fixture-api-viewer").roles("VIEWER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        var project=body(mvc.perform(owner(post(P+"/projects")).content("""
            {"name":"Fixture demo","config":{"siteUrl":"https://project-not-accessed.example","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """)).andExpect(status().isCreated()));
        String base=P+"/projects/"+project.get("id").asText(),cfg=project.get("configVersionId").asText();
        String other=db.queryForObject("SELECT rule_id FROM catalog_rule WHERE rule_id NOT IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') ORDER BY ordinal LIMIT 1",String.class);
        var req=Map.of("configVersionId",cfg,"ruleIds",List.of("M-01","M-03","M-28",other),"executionMode","FIXTURE_ONLY","fixtureId",f.get("id").asText());
        mvc.perform(post(base+"/run-plans").header(H,WS.toString()).with(user("fixture-api-owner").roles("OWNER")).contentType("application/json").content(json.writeValueAsString(req))).andExpect(status().isForbidden());
        var plan=body(mvc.perform(owner(post(base+"/run-plans")).content(json.writeValueAsString(req))).andExpect(status().isOk()).andExpect(jsonPath("$.executionMode").value("FIXTURE_ONLY")));
        String launch=json.writeValueAsString(Map.of("planId",plan.get("planId").asText(),"planHash",plan.get("planHash").asText()));String key="fixture-api-key-"+UUID.randomUUID();
        var run=body(mvc.perform(owner(post(base+"/runs")).header("Idempotency-Key",key).content(launch)).andExpect(status().isAccepted()));
        for(int i=0;i<4;i++)worker.process(queue.claim(WS).orElseThrow());
        String runPath=base+"/runs/"+run.get("runId").asText();
        mvc.perform(owner(get(runPath))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED_PARTIAL"))
            .andExpect(jsonPath("$.coverage.value").value(0.5)).andExpect(jsonPath("$.quality").value(0.5));
        mvc.perform(owner(get(runPath+"/evidence"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
        mvc.perform(owner(get(runPath+"/rules"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(4));
        mvc.perform(get(runPath+"/evidence").header(H,viewer.toString()).with(user("fixture-api-viewer").roles("VIEWER"))).andExpect(status().isNotFound());
        mvc.perform(owner(post(base+"/runs")).header("Idempotency-Key",key).content(launch)).andExpect(status().isAccepted()).andExpect(jsonPath("$.runId").value(run.get("runId").asText()));
    }
}
