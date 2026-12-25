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
import org.springframework.transaction.support.TransactionTemplate;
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
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=scope-api-owner","ADOPS_DEV_PASSWORD=test-password-1234",
    "ADOPS_PLAN_WORKER_ENABLED=false","ADOPS_SCOPE_SETUP_ENABLED=true"})
@ActiveProfiles("test") @AutoConfigureMockMvc
class ScopeSetupApiIntegrationTest {
    private static final UUID WS=PlanOnlyService.workspaceFor("scope-api-owner");
    private static final String P="/api/v1",H="X-Workspace-Id";
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",WS::toString);r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;@Autowired TransactionTemplate tx;
    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r){
        return r.header(H,WS.toString()).with(user("scope-api-owner").roles("OWNER")).with(csrf()).contentType("application/json");
    }
    private JsonNode body(ResultActions r)throws Exception{return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void ownerScopeSetupViewerGateAndNoPublicProof()throws Exception{
        var project=body(mvc.perform(owner(post(P+"/projects")).content("""
            {"name":"Scope setup","config":{"siteUrl":"https://unused.example.com","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """)).andExpect(status().isCreated()));
        String base=P+"/projects/"+project.get("id").asText();
        mvc.perform(get(base+"/domain-claims").header(H,WS.toString())).andExpect(status().isUnauthorized());
        mvc.perform(owner(get(base+"/live-readiness"))).andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false)).andExpect(jsonPath("$.proofMode").value("UNVERIFIED"));
        mvc.perform(post(base+"/domain-claims").header(H,WS.toString()).with(user("scope-api-owner").roles("OWNER")).contentType("application/json").content("{\"host\":\"example.com\"}")).andExpect(status().isForbidden());
        mvc.perform(owner(post(base+"/domain-claims")).content("{\"host\":\"example.com\",\"status\":\"VERIFIED_FIXTURE\"}")).andExpect(status().isBadRequest());
        var claim=body(mvc.perform(owner(post(base+"/domain-claims")).content("{\"host\":\"EXAMPLE.COM\"}")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.productionEligible").value(false)));
        assertEquals("_adops-verify.example.com",claim.get("challengeName").asText());
        String claimId=claim.get("claimId").asText();
        String target="{\"url\":\"https://example.com/p\",\"claimId\":\""+claimId+"\"}";
        mvc.perform(owner(post(base+"/scope-versions")).content("{\"targets\":["+target+"],\"limits\":{\"maxRequests\":1000}}")).andExpect(status().isBadRequest());
        var scope=body(mvc.perform(owner(post(base+"/scope-versions")).content("{\"targets\":["+target+"]}")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.productionEligible").value(false)));
        assertEquals(10,scope.get("limits").get("maxRequests").asInt());
        mvc.perform(owner(get(base+"/live-readiness"))).andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false)).andExpect(jsonPath("$.scopeVersionId").value(scope.get("scopeVersionId").asText()));
        tx.executeWithoutResult(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,"scope-api-viewer");});
        mvc.perform(get(base+"/domain-claims").header(H,WS.toString()).with(user("scope-api-viewer").roles("VIEWER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(post(base+"/domain-claims").header(H,WS.toString()).with(user("scope-api-viewer").roles("VIEWER")).with(csrf()).contentType("application/json").content("{\"host\":\"other.example.com\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(owner(post(base+"/domain-claims/"+claimId+"/revoke"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
        mvc.perform(owner(post(base+"/scope-versions")).content("{\"targets\":["+target+"]}")).andExpect(status().isConflict());
        mvc.perform(owner(get(base+"/scope-versions"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        // S2c exposes the explicit controlled verification trigger but default-off and no public
        // fixture proof submit: valid key still denies, malformed receipt cannot bypass it.
        String verify=base+"/domain-claims/"+claimId+"/verify";
        mvc.perform(owner(post(verify)).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(owner(post(verify)).header("Idempotency-Key",UUID.randomUUID().toString()).content("{}"))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAL_PROOF_DISABLED"));
        mvc.perform(owner(post(verify)).header("Idempotency-Key",UUID.randomUUID().toString()).content("{\"source\":\"FIXTURE_ONLY\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(owner(get(base+"/domain-claims/"+claimId+"/verification-attempts")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(owner(post(base+"/run-plans")).content("{\"configVersionId\":\""+project.get("configVersionId").asText()+"\",\"ruleIds\":[\"M-01\"],\"executionMode\":\"LIVE\"}")).andExpect(status().isBadRequest());
    }
}
