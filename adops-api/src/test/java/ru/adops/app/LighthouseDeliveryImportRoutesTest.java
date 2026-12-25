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

class LighthouseDeliveryImportRoutesTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String PREVIEW="/api/v1/projects/"+P+"/lighthouse-delivery-import-previews",
        IMPORT="/api/v1/projects/"+P+"/lighthouse-delivery-imports";
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    static class WebFixture {
        @Bean LighthouseDeliveryImportService service(){return mock(LighthouseDeliveryImportService.class);}
        @Bean LighthouseDeliveryImportController controller(LighthouseDeliveryImportService service){return new LighthouseDeliveryImportController(service);}
        @Bean LighthouseDeliveryImportAdvice advice(){return new LighthouseDeliveryImportAdvice();}
    }
    @Test void priorNativeLighthouseRouteAndSerpRouteAreNotHandledByDeliveryFilter(){
        var filter=new LighthouseDeliveryUploadFilter();
        for(String route:java.util.List.of("lighthouse-report-import-previews","serp-advanced-import-previews","browser-comparison-import-previews")){
            var request=new org.springframework.mock.web.MockHttpServletRequest("POST","/api/v1/projects/"+P+"/"+route);
            assertTrue(filter.shouldNotFilter(request));
        }
    }
    @Test void actualSecurityChainRequiresCsrfAndAuthenticatedIdentity()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);context.refresh();
            var service=context.getBean(LighthouseDeliveryImportService.class);
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new LighthouseDeliveryUploadFilter()).apply(springSecurity()).build();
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
            String id="00000000-0000-0000-0000-000000000003";
            mvc.perform(get(PREVIEW+"/"+id).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString())).andExpect(status().isOk());
            verify(service).getPreview(WS,P,"synthetic-owner",UUID.fromString(id));
            mvc.perform(get(IMPORT+"/"+id).with(user("synthetic-viewer").roles("VIEWER")).header("X-Workspace-Id",WS.toString())).andExpect(status().isOk());
            verify(service).get(WS,P,"synthetic-viewer",UUID.fromString(id));
            clearInvocations(service);
            mvc.perform(get(PREVIEW).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString())).andExpect(status().isBadRequest());
            mvc.perform(put(IMPORT).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())).andExpect(status().isBadRequest());
            mvc.perform(get(IMPORT).queryParam("x","private-value").with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString())).andExpect(status().isBadRequest());
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .header("Transfer-Encoding","chunked").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .header("Content-Encoding","identity").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .header("Idempotency-Key","synthetic-idem-123456").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .contentType("text/plain").content("{}")).andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("LIGHTHOUSE_DELIVERY_MEDIA_UNSUPPORTED"));
            mvc.perform(get(IMPORT).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString()).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LIGHTHOUSE_DELIVERY_HEADERS"));
            mvc.perform(get(IMPORT+"/").with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LIGHTHOUSE_DELIVERY_FORMAT"));
            mvc.perform(get(IMPORT).with(user("synthetic-owner").roles("OWNER")).header("X-Workspace-Id",WS.toString(),P.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LIGHTHOUSE_DELIVERY_HEADERS"));
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader()).header("X-Workspace-Id",WS.toString())
                .contentType("application/json").content(" ".repeat(185001))).andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("LIGHTHOUSE_DELIVERY_FILE_LIMIT"));
            verifyNoInteractions(service);
        }
    }
    @Test void routeProblemIsClosedAndRedactedAndOwnerDenialIsEmpty()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);context.refresh();
            var service=context.getBean(LighthouseDeliveryImportService.class);
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new LighthouseDeliveryUploadFilter()).apply(springSecurity()).build();
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("INVALID_LIGHTHOUSE_DELIVERY_HEADERS"))
                .andExpect(jsonPath("$.ordinal").value(org.hamcrest.Matchers.nullValue()));
            verifyNoInteractions(service);
            when(service.get(eq(WS),eq(P),eq("synthetic-viewer"),any())).thenThrow(new LighthouseDeliveryImportRepository.Problem(404,"LIGHTHOUSE_DELIVERY_IMPORT_NOT_FOUND"));
            String detail=IMPORT+"/00000000-0000-0000-0000-000000000003";
            var result=mvc.perform(get(detail).with(user("synthetic-viewer").roles("VIEWER")).header("X-Workspace-Id",WS.toString()))
                .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("about:blank")).andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.status").value(404)).andExpect(jsonPath("$.detail").value("Lighthouse delivery import resource not found"))
                .andExpect(jsonPath("$.code").value("LIGHTHOUSE_DELIVERY_IMPORT_NOT_FOUND")).andExpect(jsonPath("$.ordinal").value(org.hamcrest.Matchers.nullValue()))
                .andReturn();
            var body=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
            assertEquals(7,body.size());assertTrue(body.get("auditKind").isNull());assertTrue(body.get("ordinal").isNull());assertFalse(body.toString().contains("private-untrusted-lookup"));
            when(service.preview(eq(WS),eq(P),eq("synthetic-viewer"),any())).thenThrow(PlanOnlyProblem.denied());
            mvc.perform(post(PREVIEW).with(user("synthetic-viewer").roles("VIEWER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store")).andExpect(content().string(""));
            when(service.confirm(eq(WS),eq(P),eq("synthetic-owner"),anyString(),any()))
                .thenThrow(new LighthouseDeliveryImportRepository.Problem(409,"IDEMPOTENCY_CONFLICT"));
            mvc.perform(post(IMPORT).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).header("Idempotency-Key","synthetic-idem-123456")
                .contentType("application/json").content("{}"))
                .andExpect(status().isConflict()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT")).andExpect(jsonPath("$.ordinal").value(org.hamcrest.Matchers.nullValue()));
            when(service.preview(eq(WS),eq(P),eq("synthetic-owner"),any())).thenThrow(new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.INVALID_LIGHTHOUSE_DELIVERY_REPORT,"CACHE_TTL",2));
            mvc.perform(post(PREVIEW).with(user("synthetic-owner").roles("OWNER")).with(csrf().asHeader())
                .header("X-Workspace-Id",WS.toString()).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.auditKind").value("CACHE_TTL")).andExpect(jsonPath("$.ordinal").value(2));
            var unknown=new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.INVALID_LIGHTHOUSE_DELIVERY_REPORT,"raw-private-string",501).dto();
            assertNull(unknown.auditKind());assertNull(unknown.ordinal());
        }
    }
}
