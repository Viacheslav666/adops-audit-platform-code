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
@SpringBootTest(properties={"ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=ownership-api-owner","ADOPS_DEV_PASSWORD=test-password-1234",
    "ADOPS_PLAN_WORKER_ENABLED=false","ADOPS_SCOPE_SETUP_ENABLED=true","ADOPS_REAL_PROOF_ENABLED=true"})
@ActiveProfiles("test") @AutoConfigureMockMvc
class OwnershipApiIntegrationTest {
    private static final UUID WS=PlanOnlyService.workspaceFor("ownership-api-owner");
    private static final String P="/api/v1",H="X-Workspace-Id";
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",WS::toString);r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;@Autowired TransactionTemplate tx;
    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder r){
        return r.header(H,WS.toString()).with(user("ownership-api-owner").roles("OWNER")).with(csrf()).contentType("application/json");
    }
    private JsonNode body(ResultActions r)throws Exception{return json.readTree(r.andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void noResolverNoAttemptAndPreparationOnlyRoutes()throws Exception{
        var project=body(mvc.perform(owner(post(P+"/projects")).content("""
            {"name":"Preparation","config":{"siteUrl":"https://unused.example.com","market":"US","language":"en","device":"DESKTOP","timezone":"UTC","maxPages":100,"maxDepth":4}}
            """)).andExpect(status().isCreated()));
        String base=P+"/projects/"+project.get("id").asText();
        var claim=body(mvc.perform(owner(post(base+"/domain-claims")).content("{\"host\":\"example.com\"}")).andExpect(status().isCreated()));
        String claimBase=base+"/domain-claims/"+claim.get("claimId").asText(),idem=UUID.randomUUID().toString();
        mvc.perform(post(claimBase+"/verify").header(H,WS.toString()).header("Idempotency-Key",idem).with(user("ownership-api-owner").roles("OWNER")).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(owner(post(claimBase+"/verify")).header("Idempotency-Key",idem).content("{\"source\":\"CONTROLLED_DNS_TXT\"}")).andExpect(status().isBadRequest());
        mvc.perform(owner(post(claimBase+"/verify")).header("Idempotency-Key",idem).content("{}")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("REAL_PROOF_RESOLVER_UNAVAILABLE"));
        mvc.perform(owner(get(claimBase+"/verification-attempts"))).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        var scope=body(mvc.perform(owner(post(base+"/scope-versions")).content("{\"targets\":[{\"url\":\"https://example.com/p\",\"claimId\":\""+claim.get("claimId").asText()+"\"}]}")).andExpect(status().isCreated()));
        String rule=db.queryForObject("SELECT rule_id FROM catalog_rule ORDER BY ordinal LIMIT 1",String.class);
        String draftBody="{\"scopeVersionId\":\""+scope.get("scopeVersionId").asText()+"\",\"configVersionId\":\""+project.get("configVersionId").asText()+"\",\"ruleIds\":[\""+rule+"\"]}";
        var draft=body(mvc.perform(owner(post(base+"/audit-drafts")).content(draftBody)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.mode").value("PREPARATION_ONLY")).andExpect(jsonPath("$.productionEligible").value(false)).andExpect(jsonPath("$.estimatedMaxCost").value(0)));
        tx.executeWithoutResult(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,"ownership-api-viewer");});
        mvc.perform(get(base+"/audit-drafts").header(H,WS.toString()).with(user("ownership-api-viewer").roles("VIEWER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(post(base+"/audit-drafts").header(H,WS.toString()).with(user("ownership-api-viewer").roles("VIEWER")).with(csrf()).contentType("application/json").content(draftBody))
            .andExpect(status().isForbidden());
        mvc.perform(owner(post(base+"/audit-drafts/"+draft.get("draftId").asText()+"/revoke")).content("{}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
        mvc.perform(owner(get(base+"/live-readiness"))).andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(false));
    }
}
