package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=CatalogController.class, properties={
    "ADOPS_DEV_ROLE=OWNER","ADOPS_DEV_USERNAME=redirect-test-owner","ADOPS_DEV_PASSWORD=test-password-1234"})
@Import({SecurityConfig.class,AdopsRuntimeMode.class})
@ActiveProfiles("test")
class RelativeLoginRedirectTest {
    @Autowired MockMvc mvc;
    @MockitoBean CatalogStore store;
    @MockitoBean PlanOnlyService projects;

    @Test void relativeFixedRedirectsAndSessionRoles() throws Exception {
        mvc.perform(post("/login").param("username","redirect-test-owner").param("password","bad-password")
            .param("redirect","https://untrusted.invalid").header("X-Forwarded-Host","untrusted.invalid").with(csrf()))
            .andExpect(status().isFound()).andExpect(header().string("Location","/login?error"));
        mvc.perform(post("/login").param("username","redirect-test-owner").param("password","test-password-1234"))
            .andExpect(status().isForbidden());

        var session=(MockHttpSession)mvc.perform(post("/login").param("username","redirect-test-owner")
            .param("password","test-password-1234").param("redirect","https://untrusted.invalid")
            .header("X-Forwarded-Host","untrusted.invalid").with(csrf()))
            .andExpect(status().isFound()).andExpect(header().string("Location","/"))
            .andReturn().getRequest().getSession(false);
        assertNotNull(session);
        mvc.perform(get("/api/v1/me").session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value("redirect-test-owner"))
            .andExpect(jsonPath("$.roles.length()").value(1))
            .andExpect(jsonPath("$.roles[0]").value("OWNER"));

        mvc.perform(post("/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/logout").session(session).param("redirect","https://untrusted.invalid")
            .header("X-Forwarded-Host","untrusted.invalid").with(csrf()))
            .andExpect(status().isFound()).andExpect(header().string("Location","/"));
        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
    }
}
