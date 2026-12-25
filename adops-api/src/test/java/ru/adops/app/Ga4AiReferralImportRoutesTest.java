package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class Ga4AiReferralImportRoutesTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String PREVIEW="/api/v1/projects/"+P+"/ga4-ai-referral-import-previews",
        IMPORT="/api/v1/projects/"+P+"/ga4-ai-referral-imports";
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    static class WebFixture {
        @Bean Ga4AiReferralImportService service(){return mock(Ga4AiReferralImportService.class);}
        @Bean Ga4AiReferralImportController controller(Ga4AiReferralImportService service){return new Ga4AiReferralImportController(service);}
        @Bean Ga4AiReferralImportAdvice advice(){return new Ga4AiReferralImportAdvice();}
    }
    @Test void actualSecurityChainRequiresCsrfAndAuthenticatedIdentity()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);context.refresh();
            var service=context.getBean(Ga4AiReferralImportService.class);
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new Ga4AiReferralUploadFilter()).apply(springSecurity()).build();
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString())
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(post(PREVIEW).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
            mvc.perform(post(IMPORT).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString())
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
            verifyNoInteractions(service);
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).contentType("application/json").content("{}"))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"));
            verify(service).preview(eq(WS),eq(P),eq("synthetic-owner"),any());
            mvc.perform(post(IMPORT).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).header("Idempotency-Key","synthetic-idem-123456")
                .contentType("application/json").content("{}")).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store"));
            verify(service).confirm(eq(WS),eq(P),eq("synthetic-owner"),eq("synthetic-idem-123456"),any());
            mvc.perform(get(IMPORT).with(user("synthetic-viewer").roles("VIEWER")).header("X-Workspace-Id",WS.toString()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
            verify(service).history(WS,P,"synthetic-viewer");
        }
    }
    @Test void routeProblemIsClosedAndRedactedAndOwnerDenialIsEmpty()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);context.refresh();
            var service=context.getBean(Ga4AiReferralImportService.class);
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new Ga4AiReferralUploadFilter()).apply(springSecurity()).build();
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("WORKSPACE_REQUIRED"))
                .andExpect(jsonPath("$.row").value(org.hamcrest.Matchers.nullValue()));
            verifyNoInteractions(service);
            when(service.get(eq(WS),eq(P),eq("synthetic-viewer"),any())).thenThrow(new Ga4AiReferralImportRepository.Problem(404,"private-untrusted-lookup"));
            String detail=IMPORT+"/00000000-0000-0000-0000-000000000003";
            var result=mvc.perform(get(detail).with(user("synthetic-viewer").roles("VIEWER")).header("X-Workspace-Id",WS.toString()))
                .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("about:blank")).andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.status").value(404)).andExpect(jsonPath("$.detail").value("GA4 AI referral resource not found"))
                .andExpect(jsonPath("$.code").value("GA4_AI_REFERRAL_NOT_FOUND")).andExpect(jsonPath("$.row").value(org.hamcrest.Matchers.nullValue()))
                .andReturn();
            var body=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
            assertEquals(6,body.size());assertFalse(body.toString().contains("private-untrusted-lookup"));
            when(service.preview(eq(WS),eq(P),eq("synthetic-viewer"),any())).thenThrow(PlanOnlyProblem.denied());
            mvc.perform(post(PREVIEW).with(user("synthetic-viewer").roles("VIEWER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store")).andExpect(content().string(""));
            when(service.confirm(eq(WS),eq(P),eq("synthetic-owner"),anyString(),any()))
                .thenThrow(new Ga4AiReferralImportRepository.Problem(409,"IDEMPOTENCY_CONFLICT"));
            mvc.perform(post(IMPORT).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).header("Idempotency-Key","synthetic-idem-123456")
                .contentType("application/json").content("{}"))
                .andExpect(status().isConflict()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT")).andExpect(jsonPath("$.row").value(org.hamcrest.Matchers.nullValue()));
        }
    }
}
