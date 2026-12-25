package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import java.net.URI;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class GscOAuthFixtureGateTest {
    private final UUID ws=UUID.randomUUID(),project=UUID.randomUUID(),config=UUID.randomUUID(),scope=UUID.randomUUID();
    private MockEnvironment mode(boolean enabled){
        var e=new MockEnvironment().withProperty("ADOPS_STAGING_WORKSPACE_IDS",ws.toString())
            .withProperty("ADOPS_OIDC_ISSUER_URI","http://127.0.0.1:8081/issuer").withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client")
            .withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","http://127.0.0.1:8082")
            .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false")
            .withProperty("server.servlet.session.cookie.secure","false").withProperty("ADOPS_GSC_OAUTH_FIXTURE_ENABLED",String.valueOf(enabled))
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_WORKSPACE_ID",ws.toString()).withProperty("ADOPS_GSC_OAUTH_FIXTURE_PROJECT_ID",project.toString())
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_CONFIG_VERSION_ID",config.toString()).withProperty("ADOPS_GSC_OAUTH_FIXTURE_SCOPE_VERSION_ID",scope.toString())
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_GSC_OAUTH_FIXTURE_PROPERTY_ID","sc-domain:example.com")
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_KEY_ID","test-key");
        e.setActiveProfiles("staging","oidc-local-lab");return e;
    }
    private GscOAuthFixtureProvider provider(String url,String client){return new GscOAuthFixtureProvider(){
        public URI authorizationEndpoint(){return URI.create(url);}
        public String clientId(){return client;}
        public byte[] exchange(String c,GscOAuthSafety.Secret v,URI redirect,Runnable fence){throw new AssertionError("Gate must never exchange");}
        public byte[] property(String p,GscOAuthSafety.Secret t,Runnable fence){throw new AssertionError("Gate must never read property");}
    };}
    private GscOAuthFixtureKeys keys(boolean equal){return new GscOAuthFixtureKeys(){
        public String keyId(){return "test-key";}
        public byte[] sessionHmacKey(){var b=new byte[32];Arrays.fill(b,(byte)1);return b;}
        public byte[] encryptionKey(){var b=new byte[32];Arrays.fill(b,(byte)(equal?1:2));return b;}
    };}
    private GscOAuthFixtureGate gate(MockEnvironment e,GscOAuthFixtureProvider p,GscOAuthFixtureKeys k){
        var f=new StaticListableBeanFactory();if(p!=null)f.addBean("provider",p);if(k!=null)f.addBean("keys",k);
        return new GscOAuthFixtureGate(new AdopsRuntimeMode(e),e,f.getBeanProvider(GscOAuthFixtureProvider.class),f.getBeanProvider(GscOAuthFixtureKeys.class));
    }
    @Test void defaultDisabledAndNoProductionFlag(){
        assertTrue(gate(mode(false),null,null).configuration(ws,project).isEmpty());
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(false).withProperty("ADOPS_GSC_OAUTH_ENABLED","true")));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(false).withProperty("ADOPS_GSC_OAUTH_EGRESS_APPROVED","true")));
        var plain=mode(true);plain.setActiveProfiles("staging");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(plain));
        var dev=mode(true);dev.setActiveProfiles("test");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(dev));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(true).withProperty("server.tomcat.accesslog.enabled","true")));
    }
    @Test void configuredExactLocalMockAndIndependentKeysOnly(){
        var p=provider("https://127.0.0.1:8443/fixture/authorize","gsc-fixture-client");
        assertThrows(IllegalStateException.class,()->gate(mode(true),null,keys(false)));
        assertThrows(IllegalStateException.class,()->gate(mode(true),p,keys(true)));
        assertThrows(IllegalStateException.class,()->gate(mode(true),provider("https://accounts.google.com/o/oauth2/v2/auth","gsc-fixture-client"),keys(false)));
        assertThrows(IllegalStateException.class,()->gate(mode(true),provider("https://127.0.0.1:8443/fixture/authorize","fixture-client"),keys(false)));
        var g=gate(mode(true),p,keys(false));var c=g.configuration(ws,project).orElseThrow();
        assertTrue(g.configuration(ws,UUID.randomUUID()).isEmpty());
        assertEquals("DOMAIN",c.propertyType());c.checkInventory(List.of("https://example.com/"));
        assertThrows(IllegalArgumentException.class,()->c.checkInventory(List.of("https://elsewhere.com/")));
        assertNotEquals(c.descriptor("a".repeat(64)),c.descriptor("b".repeat(64)));
        assertFalse(c.toString().contains("sc-domain:"));
        var prefix=gate(mode(true).withProperty("ADOPS_GSC_OAUTH_FIXTURE_PROPERTY_ID","https://example.com/catalog/"),p,keys(false)).configuration(ws,project).orElseThrow();
        assertEquals("URL_PREFIX",prefix.propertyType());prefix.checkInventory(List.of("https://example.com/catalog/item"));
        assertThrows(IllegalArgumentException.class,()->prefix.checkInventory(List.of("https://example.com/")));
    }
}
