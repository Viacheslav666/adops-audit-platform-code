package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import ru.adops.app.connector.gsc.*;
import java.util.*;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GscReadFixtureGateTest {
    private final UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID(),scope=UUID.randomUUID();
    private MockEnvironment environment(boolean grant,boolean read){
        var e=new MockEnvironment().withProperty("ADOPS_STAGING_WORKSPACE_IDS",ws.toString())
            .withProperty("ADOPS_OIDC_ISSUER_URI","http://127.0.0.1:8081/issuer").withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client")
            .withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","http://127.0.0.1:8082")
            .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false")
            .withProperty("server.servlet.session.cookie.secure","false").withProperty("ADOPS_GSC_OAUTH_FIXTURE_ENABLED",Boolean.toString(grant))
            .withProperty("ADOPS_GSC_READ_FIXTURE_ENABLED",Boolean.toString(read))
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_WORKSPACE_ID",ws.toString()).withProperty("ADOPS_GSC_OAUTH_FIXTURE_PROJECT_ID",p.toString())
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_CONFIG_VERSION_ID",cfg.toString()).withProperty("ADOPS_GSC_OAUTH_FIXTURE_SCOPE_VERSION_ID",scope.toString())
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_EXPECTED_DOMAIN","example.com").withProperty("ADOPS_GSC_OAUTH_FIXTURE_PROPERTY_ID","sc-domain:example.com")
            .withProperty("ADOPS_GSC_OAUTH_FIXTURE_KEY_ID","fixture-key");
        e.setActiveProfiles("staging","oidc-local-lab");return e;
    }
    private GscReadFixtureGate gate(MockEnvironment env,GscIndexSitemapsFixtureProvider read){
        var mode=new AdopsRuntimeMode(env);var factory=new StaticListableBeanFactory();
        var provider=mock(GscOAuthFixtureProvider.class);when(provider.clientId()).thenReturn("gsc-client");when(provider.authorizationEndpoint()).thenReturn(URI.create("https://127.0.0.1:8443/fixture/authorize"));
        factory.addBean("grant",provider);factory.addBean("keys",new GscOAuthFixtureKeys(){
            public String keyId(){return "fixture-key";} public byte[] sessionHmacKey(){return new byte[32];}
            public byte[] encryptionKey(){byte[] x=new byte[32];Arrays.fill(x,(byte)1);return x;}
        });
        if(read!=null)factory.addBean("read",read);
        var grantGate=new GscOAuthFixtureGate(mode,env,factory.getBeanProvider(GscOAuthFixtureProvider.class),factory.getBeanProvider(GscOAuthFixtureKeys.class));
        return new GscReadFixtureGate(mode,grantGate,factory.getBeanProvider(GscIndexSitemapsFixtureProvider.class),env);
    }
    private GscIndexSitemapsFixtureProvider provider(String client,String route){
        var p=mock(GscIndexSitemapsFixtureProvider.class);
        when(p.descriptor()).thenReturn(new GscIndexSitemapsFixtureProvider.FixtureTransportDescriptor(URI.create("https://127.0.0.1:19191"),route.repeat(64),"f".repeat(64),
            GscIndexSitemapsConnector.sha(client),GscIndexSitemapsFixtureProvider.TRANSPORT_REVISION));return p;
    }
    @Test void readDefaultOffIndependentOfGrantAndUnsupportedRealFlags(){
        var read=provider("gsc-client","a");
        assertFalse(gate(environment(true,false),read).enabled());verifyNoInteractions(read);
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(environment(false,true)));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(environment(true,true).withProperty("ADOPS_GSC_READ_ENABLED","true")));
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(environment(true,false).withProperty("ADOPS_GSC_READ_ENDPOINT","https://example.invalid")));
        var plain=environment(true,true);plain.setActiveProfiles("staging");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(plain));
    }
    @Test void exactFixtureDescriptorAndCurrentScopeOnly(){
        assertThrows(IllegalStateException.class,()->gate(environment(true,true),null));
        assertThrows(IllegalStateException.class,()->gate(environment(true,true),provider("wrong-client","a")));
        var read=provider("gsc-client","a");var g=gate(environment(true,true),read);
        var r=g.ready(ws,p,cfg,scope,"b".repeat(64),"example.com",List.of("https://example.com/")).orElseThrow();
        assertNotEquals(r.readBindingRevision(),g.ready(ws,p,cfg,scope,"c".repeat(64),"example.com",List.of("https://example.com/")).orElseThrow().readBindingRevision());
        assertTrue(g.ready(ws,UUID.randomUUID(),cfg,scope,"b".repeat(64),"example.com",List.of("https://example.com/")).isEmpty());
        assertTrue(g.ready(ws,p,cfg,scope,"b".repeat(64),"example.com",List.of("https://other.example/")).isEmpty());
        var changed=provider("gsc-client","b");var changedDescriptor=changed.descriptor();
        when(read.descriptor()).thenReturn(changedDescriptor);
        assertTrue(g.ready(ws,p,cfg,scope,"b".repeat(64),"example.com",List.of("https://example.com/")).isEmpty());
        verify(read,never()).open(any(),anyList());
    }
}
