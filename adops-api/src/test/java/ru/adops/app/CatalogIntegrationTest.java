package ru.adops.app;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.containers.PostgreSQLContainer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.mock.web.MockHttpSession;
import java.nio.file.Path;

@Testcontainers(disabledWithoutDocker=true)
@SpringBootTest(properties={"ADOPS_DEV_ROLE=VIEWER","ADOPS_DEV_USERNAME=s0-test-viewer","ADOPS_DEV_PASSWORD=test-password-1234"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class CatalogIntegrationTest {
    @Container static PostgreSQLContainer<?> pg=new PostgreSQLContainer<>("postgres:17.7-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("SPRING_DATASOURCE_URL",pg::getJdbcUrl);
        r.add("SPRING_DATASOURCE_USERNAME",pg::getUsername);
        r.add("SPRING_DATASOURCE_PASSWORD",pg::getPassword);
        r.add("adops.catalog.path",()->Path.of("../catalog/rules.json").toAbsolutePath().normalize().toString());
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired CatalogStore store;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Test void evaluationPathsAreAuthenticatedAndSeparateFromCatalogReadiness() throws Exception {
        var endpoint="/api/v1/catalog/versions/current/evaluation-paths";
        mvc.perform(get(endpoint)).andExpect(status().isUnauthorized());
        var session=(MockHttpSession)mvc.perform(formLogin().user("s0-test-viewer").password("test-password-1234"))
            .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
        var before=store.readCurrent();
        var response=mvc.perform(get(endpoint).session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.catalogVersionId").value(before.version()))
            .andExpect(jsonPath("$.totalRules").value(184))
            .andExpect(jsonPath("$.supportedEvaluationPathCount").value(62))
            .andExpect(jsonPath("$.supportedEvaluationPaths.length()").value(62))
            .andExpect(jsonPath("$.liveHttp.revision").value(LiveV5Policy.REVISION))
            .andExpect(jsonPath("$.liveHttp.ruleIds.length()").value(35))
            .andExpect(jsonPath("$.liveHttp.requiresExplicitEnablement").value(true))
            .andExpect(jsonPath("$.storedImport.revision").value(StoredImportEvaluator.REVISION_V5))
            .andExpect(jsonPath("$.storedImport.ruleIds.length()").value(27))
            .andExpect(jsonPath("$.storedImport.requiresStoredEvidence").value(true))
            .andExpect(jsonPath("$.fullRuleCompletionAssumed").value(false)).andReturn().getResponse();
        var node=json.readTree(response.getContentAsString());
        var live=LiveV5Policy.SUPPORTED.stream().distinct().sorted().toList();
        var stored=StoredImportRepository.SUPPORTED_V5.stream().sorted().toList();
        var union=new java.util.TreeSet<String>(live);union.addAll(stored);
        assertEquals(62,union.size());assertTrue(java.util.Collections.disjoint(live,stored));
        assertEquals(json.valueToTree(live),node.get("liveHttp").get("ruleIds"));
        assertEquals(json.valueToTree(stored),node.get("storedImport").get("ruleIds"));
        assertEquals(json.valueToTree(union),node.get("supportedEvaluationPaths"));
        assertEquals(before,store.readCurrent());
        assertThrows(IllegalStateException.class,()->CatalogController.evaluationPaths(before,java.util.List.of("UNKNOWN-FUTURE-ID"),stored));
        // Count distinct IDs even if a future executor supports the same rule by both paths.
        assertEquals(1,CatalogController.evaluationPaths(before,java.util.List.of("M-01"),java.util.List.of("M-01")).supportedEvaluationPathCount());
    }
    @Test void authenticatedCatalogReadAndImmutableRows() throws Exception {
        mvc.perform(get("/api/v1/catalog/versions/current/rules")).andExpect(status().isUnauthorized());
        mvc.perform(post("/login").param("username","s0-test-viewer").param("password","test-password-1234"))
          .andExpect(status().isForbidden());
        var session=(MockHttpSession)mvc.perform(formLogin().user("s0-test-viewer").password("test-password-1234"))
            .andExpect(status().is3xxRedirection()).andReturn().getRequest().getSession(false);
        assertNotNull(session);
        mvc.perform(get("/api/v1/me").session(session)).andExpect(status().isOk())
          .andExpect(jsonPath("$.username").value("s0-test-viewer")).andExpect(jsonPath("$.roles[0]").value("VIEWER"));
        mvc.perform(get("/api/v1/catalog/versions/current/rules").session(session)).andExpect(status().isOk())
          .andExpect(jsonPath("$.version").value("2026-12-23-v1"))
          .andExpect(jsonPath("$.rules.length()").value(184));
        assertEquals(184,db.queryForObject("SELECT count(*) FROM catalog_rule",Integer.class));
        assertThrows(org.springframework.dao.DataAccessException.class,()->db.update("UPDATE catalog_rule SET readiness='UNIMPLEMENTED'"));
    }
}
