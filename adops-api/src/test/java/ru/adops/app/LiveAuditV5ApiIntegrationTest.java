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
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=live-v5-api-owner","ADOPS_DEV_PASSWORD=test-password-1234",
    "ADOPS_PLAN_WORKER_ENABLED=false","ADOPS_SCOPE_SETUP_ENABLED=true"})
@ActiveProfiles("test") @AutoConfigureMockMvc
class LiveAuditV5ApiIntegrationTest {
    private static final UUID WS=PlanOnlyService.workspaceFor("live-v5-api-owner");
    private static final String P="/api/v1",H="X-Workspace-Id";
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",WS::toString);r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;
    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r){
        return r.header(H,WS.toString()).with(user("live-v5-api-owner").roles("OWNER")).with(csrf()).contentType("application/json");
    }
    private JsonNode body(ResultActions r)throws Exception{return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void v5DefaultsOffAndStrictPoliciesCannotCreateConsentOrRun()throws Exception{
        var project=body(mvc.perform(owner(post(P+"/projects")).content("""
            {"name":"Live disabled","config":{"siteUrl":"https://unused.example.com","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """)).andExpect(status().isCreated()));
        String base=P+"/projects/"+project.get("id").asText();
        mvc.perform(get(base+"/live-capability").header(H,WS.toString())).andExpect(status().isUnauthorized());
        mvc.perform(owner(get(base+"/live-capability"))).andExpect(status().isOk()).andExpect(jsonPath("$.liveHttpAvailable").value(false)).andExpect(jsonPath("$.v5LiveHttpAvailable").value(false));
        var claim=body(mvc.perform(owner(post(base+"/domain-claims")).content("{\"host\":\"example.com\"}")).andExpect(status().isCreated()));
        mvc.perform(owner(get(base+"/domain-claims/"+claim.get("claimId").asText()+"/controlled-proof"))).andExpect(status().isOk()).andExpect(content().string("null"));
        var scope=body(mvc.perform(owner(post(base+"/scope-versions")).content("{\"targets\":[{\"url\":\"https://example.com/p\",\"claimId\":\""+claim.get("claimId").asText()+"\"}]}")).andExpect(status().isCreated()));
        var draft=body(mvc.perform(owner(post(base+"/audit-drafts")).content("{\"scopeVersionId\":\""+scope.get("scopeVersionId").asText()+"\",\"configVersionId\":\""+project.get("configVersionId").asText()+"\",\"ruleIds\":[\"M-22\"]}")).andExpect(status().isCreated()));
        String preview=base+"/audit-drafts/"+draft.get("draftId").asText()+"/live-preview-v5";
        String hash="a".repeat(64),expected="b".repeat(64);
        String request="{\"policies\":[],\"staticPolicies\":[],\"contentPolicies\":[],\"structurePolicies\":[{\"ruleId\":\"M-22\",\"targets\":[{\"url\":\"https://example.com/p\",\"expectedRelativeHrefTargets\":{\""+hash+"\":\""+expected+"\"}}]}]}";
        mvc.perform(post(preview).header(H,WS.toString()).with(user("live-v5-api-owner").roles("OWNER")).contentType("application/json").content(request)).andExpect(status().isForbidden());
        mvc.perform(owner(post(preview)).content(request.replace(hash,"not-a-hash"))).andExpect(status().isBadRequest());
        mvc.perform(owner(post(preview)).content(request.replace("\"url\":\"https://example.com/p\"","\"url\":\"https://example.com/p\",\"untrustedFlag\":true"))).andExpect(status().isBadRequest());
        mvc.perform(owner(post(preview)).content(request.replace("https://example.com/p","https://unapproved.invalid/p"))).andExpect(status().isBadRequest());
        var blocked=body(mvc.perform(owner(post(preview)).content(request)).andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false)).andExpect(jsonPath("$.quotaRevision").value("live-http-audit-v5")).andExpect(jsonPath("$.supportedRuleIds[0]").value("M-22")).andExpect(jsonPath("$.acquisitionRoots[0].ordinal").value(1)));
        assertTrue(blocked.get("previewId").isNull());assertTrue(blocked.get("previewSha256").isNull());
        mvc.perform(owner(get(base+"/live-consents"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(owner(get(base+"/live-runs"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }
}
