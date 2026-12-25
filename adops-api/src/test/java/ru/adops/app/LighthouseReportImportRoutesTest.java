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
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LighthouseReportImportRoutesTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String PREVIEW="/api/v1/projects/"+P+"/lighthouse-report-import-previews",
        IMPORT="/api/v1/projects/"+P+"/lighthouse-report-imports";
    @TestConfiguration @EnableWebMvc @EnableWebSecurity
    static class WebFixture {
        @Bean LighthouseReportImportService service(){return mock(LighthouseReportImportService.class);}
        @Bean LighthouseReportImportController controller(LighthouseReportImportService service){return new LighthouseReportImportController(service);}
        @Bean LighthouseReportImportAdvice advice(){return new LighthouseReportImportAdvice();}
    }
    @Test void actualSecurityChainRequiresCsrfAndAuthenticatedIdentity()throws Exception{
        try(var context=new AnnotationConfigWebApplicationContext()){
            context.setServletContext(new MockServletContext());context.getEnvironment().setActiveProfiles("test");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("synthetic-test",
                Map.<String,Object>of("ADOPS_DEV_USERNAME","synthetic-owner","ADOPS_DEV_PASSWORD","synthetic-password-for-local-test")));
            context.register(WebFixture.class,SecurityConfig.class);context.refresh();
            var service=context.getBean(LighthouseReportImportService.class);
            MockMvc mvc=MockMvcBuilders.webAppContextSetup(context).addFilters(new LighthouseUploadFilter()).apply(springSecurity()).build();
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
}
