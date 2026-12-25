package ru.adops.app;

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
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.Path;
import java.util.UUID;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=canonry-graph-api-owner","ADOPS_DEV_PASSWORD=test-password-1234","ADOPS_PLAN_WORKER_ENABLED=false","ADOPS_CANONRY_GRAPH_ENABLED=false"})
@ActiveProfiles("test") @AutoConfigureMockMvc
class CanonryGraphApiIntegrationTest {
    private static final UUID WS=PlanOnlyService.workspaceFor("canonry-graph-api-owner");
    private static final String P="/api/v1",H="X-Workspace-Id";
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;
    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r){return r.header(H,WS.toString()).with(user("canonry-graph-api-owner").roles("OWNER")).with(csrf()).contentType("application/json");}
    @Test void defaultDeniedWithAuthenticationCsrfAndUnknownBodyFields()throws Exception{
        var project=json.readTree(mvc.perform(owner(post(P+"/projects")).content("""
            {"name":"Canonry disabled","config":{"siteUrl":"https://example.com","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        String base=P+"/projects/"+project.get("id").asText(),imports=base+"/canonry-graph-imports";
        mvc.perform(get(base+"/canonry-graph-connection").header(H,WS.toString())).andExpect(status().isUnauthorized());
        mvc.perform(owner(get(base+"/canonry-graph-connection"))).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false)).andExpect(jsonPath("$.sourceVersion").value("v7.200.0")).andExpect(jsonPath("$.connectorId").isEmpty());
        String req="{\"connectorId\":\""+UUID.randomUUID()+"\",\"providerRunId\":\"run1\",\"confirmReadExisting\":true,\"configVersionId\":\""+project.get("configVersionId").asText()+"\",\"providerProjectId\":\"provider-project\",\"providerProjectName\":\"site1\",\"expectedDomain\":\"example.com\",\"providerSiteKey\":\"example.com\",\"bindingRevision\":\""+"a".repeat(64)+"\"}",key=UUID.randomUUID().toString();
        mvc.perform(post(imports).header(H,WS.toString()).header("Idempotency-Key",key).with(user("canonry-graph-api-owner").roles("OWNER")).contentType("application/json").content(req)).andExpect(status().isForbidden());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req.substring(0,req.length()-1)+",\"origin\":\"https://not-allowed.test\"}")).andExpect(status().isBadRequest());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req.replace("\"confirmReadExisting\":true","\"confirmReadExisting\":\"true\""))).andExpect(status().isBadRequest());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req.substring(0,req.length()-1)+",\"providerRunId\":\"run2\"}")).andExpect(status().isBadRequest());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req.replace("\"providerRunId\":\"run1\"","\"providerRunId\":\"latest\""))).andExpect(status().isBadRequest());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req+" ".repeat(5000))).andExpect(status().isPayloadTooLarge());
        mvc.perform(owner(post(imports)).header("Idempotency-Key",key).content(req)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("CANONRY_GRAPH_UNAVAILABLE"));
        mvc.perform(owner(get(imports))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }
}
