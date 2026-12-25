package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class StagingModeValidationTest {
    private static MockEnvironment stage(){
        var e=new MockEnvironment().withProperty("ADOPS_STAGING_WORKSPACE_IDS",UUID.randomUUID().toString()).withProperty("ADOPS_OIDC_ISSUER_URI","https://issuer.example.com/realm")
            .withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client").withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","https://stage.example.com")
            .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false").withProperty("server.servlet.session.cookie.secure","true");
        e.setActiveProfiles("staging");return e;
    }
    @Test void stageOnlyRejectsMixedProfileDevCredentialsAndExternalFlags(){
        var valid=new AdopsRuntimeMode(stage());assertTrue(valid.staging());assertEquals("https://stage.example.com/login/oauth2/code/adops",valid.callback());assertEquals(1,valid.workspaces().size());assertFalse(valid.planWorkerEnabled());assertTrue(new AdopsRuntimeMode(stage().withProperty("ADOPS_PLAN_WORKER_ENABLED","true")).planWorkerEnabled());
        var mixed=stage();mixed.setActiveProfiles("staging","dev");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mixed));
        var prod=stage();prod.setActiveProfiles("prod");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(prod));
        for(String flag:new String[]{"ADOPS_FIXTURE_ENABLED","ADOPS_SCOPE_SETUP_ENABLED","ADOPS_REAL_PROOF_ENABLED","ADOPS_LIVE_HTTP_ENABLED","ADOPS_CRAWLSEO_ENABLED","ADOPS_CANONRY_ENABLED","ADOPS_OPENSEO_ENABLED","ADOPS_OPENSEO_WORKER_ENABLED","ADOPS_OPENSEO_EGRESS_APPROVED","ADOPS_ELMO_ENABLED","ADOPS_ELMO_WORKER_ENABLED","ADOPS_ELMO_EGRESS_APPROVED","spring.flyway.enabled"})
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty(flag,"true")),flag);
        for(String key:new String[]{"ADOPS_DEV_USERNAME","ADOPS_DEV_PASSWORD","ADOPS_DEV_ROLE"})assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty(key,"fixture")),key);
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty("spring.datasource.username","postgres")));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty("server.servlet.session.cookie.secure","false")));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty("server.forward-headers-strategy","framework")));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(new MockEnvironment()));
        var dev=new MockEnvironment();dev.setActiveProfiles("dev");assertThrows(IllegalStateException.class,()->new SecurityConfig().devIdentity(dev));
    }
    @Test void localLabOnlyLiteralLoopbackAndSecureStagingOtherwise(){
        var lab=stage().withProperty("ADOPS_OIDC_ISSUER_URI","http://127.0.0.1:18080/issuer").withProperty("ADOPS_PUBLIC_BASE_URL","http://127.0.0.1:18081").withProperty("server.servlet.session.cookie.secure","false");
        lab.setActiveProfiles("staging","oidc-local-lab");assertTrue(new AdopsRuntimeMode(lab).lab());
        lab.withProperty("ADOPS_OIDC_ISSUER_URI","http://example.com:18080/issuer");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(lab));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(stage().withProperty("ADOPS_OIDC_ISSUER_URI","http://issuer.example.com")));
    }
    @Test void issuerSubjectExactLengthPrefixedAndNoWhitespaceOrControl(){
        String a=OidcPrincipalIdentity.principal("https://issuer.example.com/","Case-Sensitive-Ё-user");
        assertTrue(a.matches("oidc:[a-f0-9]{64}"));assertNotEquals(a,OidcPrincipalIdentity.principal("https://issuer.example.com","Case-Sensitive-Ё-user"));
        assertNotEquals(a,OidcPrincipalIdentity.principal("https://issuer.example.com/","case-sensitive-Ё-user"));
        assertNotEquals(OidcPrincipalIdentity.principal("ab","c"),OidcPrincipalIdentity.principal("a","bc"));
        for(String bad:new String[]{""," ","\u00a0","a\n","a\u007f","a".repeat(1025),"\ud800"})assertThrows(IllegalArgumentException.class,()->OidcPrincipalIdentity.principal("https://issuer.example.com/",bad));
    }
}
