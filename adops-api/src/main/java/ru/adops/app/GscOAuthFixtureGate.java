package ru.adops.app;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.adops.app.connector.gsc.*;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Separate fixture grant control plane. No configured Google endpoint or production credential source. */
@Component
final class GscOAuthFixtureGate {
    record Configuration(UUID workspaceId,UUID projectId,UUID configVersionId,UUID scopeVersionId,
        String expectedDomain,String propertyId,String propertySha256,String propertyType,String keyId,
        URI authorizationEndpoint,URI callback,String clientId){
        @Override public String toString(){return "GscOAuthFixtureConfiguration[redacted]";}
        String descriptor(String scopeSha256){
            if(scopeSha256==null||!scopeSha256.matches("[0-9a-f]{64}"))throw invalid();
            return FixtureRegistry.sha(String.join("\n","gsc-oauth-fixture-v1",workspaceId.toString(),projectId.toString(),configVersionId.toString(),
                scopeVersionId.toString(),scopeSha256,expectedDomain,propertySha256,propertyType,clientId,authorizationEndpoint.toASCIIString(),callback.toASCIIString(),
                keyId,GscOAuthSafety.REVISION,GscOAuthSafety.SCOPE,GscIndexSitemapsConnector.REVISION).getBytes(StandardCharsets.UTF_8));
        }
        void checkInventory(List<String> urls){
            // Pure property/inventory validation, NOT an acquisition plan.
            new GscIndexSitemapsConnector.Binding(workspaceId,projectId,configVersionId,scopeVersionId,expectedDomain,propertyId,urls,List.of(),true,List.of());
        }
    }
    private final AdopsRuntimeMode mode;
    private final Configuration configuration;
    private final GscOAuthFixtureProvider provider;
    private final GscOAuthFixtureKeys keys;
    GscOAuthFixtureGate(AdopsRuntimeMode mode,Environment env,ObjectProvider<GscOAuthFixtureProvider> providers,ObjectProvider<GscOAuthFixtureKeys> keyProviders){
        this.mode=mode;
        if(!mode.gscOAuthFixture()){configuration=null;provider=null;keys=null;return;}
        provider=providers.getIfAvailable();keys=keyProviders.getIfAvailable();
        if(provider==null||keys==null)throw invalid();
        try{
            UUID ws=id(env,"WORKSPACE_ID"),p=id(env,"PROJECT_ID"),cfg=id(env,"CONFIG_VERSION_ID"),scope=id(env,"SCOPE_VERSION_ID");
            String domain=required(env,"EXPECTED_DOMAIN"),property=required(env,"PROPERTY_ID"),keyId=required(env,"KEY_ID");
            if(!mode.allows(ws)||!domain.equals(ScopeValidator.canonicalClaimHost(domain))||
                !keyId.matches("[A-Za-z0-9._:-]{1,128}")||!keyId.equals(keys.keyId()))throw invalid();
            String type;
            if(property.equals("sc-domain:"+domain))type="DOMAIN";else{
                if(!property.endsWith("/")||!ScopeValidator.canonicalUrl(property,domain).equals(property))throw invalid();type="URL_PREFIX";
            }
            URI auth=provider.authorizationEndpoint(),callback=URI.create(mode.gscOAuthCallback());
            if(!loopback(auth,"https","/fixture/authorize")||!loopback(callback,"http","/oauth/gsc/callback"))throw invalid();
            String client=provider.clientId();if(client==null||client.equals(mode.clientId())||!client.matches("[A-Za-z0-9._:-]{1,128}"))throw invalid();
            configuration=new Configuration(ws,p,cfg,scope,domain,property,FixtureRegistry.sha(property.getBytes(StandardCharsets.UTF_8)),type,keyId,auth,callback,client);
            validateKeys();
        }catch(RuntimeException denied){throw invalid();}
    }
    Optional<Configuration> configuration(UUID ws,UUID p){return Optional.ofNullable(configuration).filter(c->mode.gscOAuthFixture()&&mode.allows(ws)&&c.workspaceId().equals(ws)&&c.projectId().equals(p)&&c.authorizationEndpoint().equals(provider.authorizationEndpoint())&&c.clientId().equals(provider.clientId()));}
    GscOAuthFixtureProvider provider(){if(provider==null)throw invalid();return provider;}
    byte[] sessionKey(){if(keys==null||!configuration.keyId().equals(keys.keyId()))throw invalid();return key(keys.sessionHmacKey());}
    byte[] encryptionKey(){if(keys==null||!configuration.keyId().equals(keys.keyId()))throw invalid();return key(keys.encryptionKey());}
    private void validateKeys(){byte[] a=null,b=null;try{a=sessionKey();b=encryptionKey();if(java.security.MessageDigest.isEqual(a,b))throw invalid();}finally{if(a!=null)Arrays.fill(a,(byte)0);if(b!=null)Arrays.fill(b,(byte)0);}}
    private static byte[] key(byte[] b){if(b==null||b.length!=32){if(b!=null)Arrays.fill(b,(byte)0);throw invalid();}return b;}
    private static boolean loopback(URI u,String scheme,String path){return u!=null&&scheme.equals(u.getScheme())&&"127.0.0.1".equals(u.getHost())&&u.getPort()>=1024&&u.getPort()<=65535&&path.equals(u.getRawPath())&&u.getRawQuery()==null&&u.getRawFragment()==null&&u.getRawUserInfo()==null;}
    private static UUID id(Environment e,String suffix){String s=required(e,suffix);UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw invalid();return u;}
    private static String required(Environment e,String suffix){String s=e.getProperty("ADOPS_GSC_OAUTH_FIXTURE_"+suffix,"");if(s.isBlank()||s.length()>4096||s.chars().anyMatch(Character::isISOControl))throw invalid();return s;}
    private static IllegalStateException invalid(){return new IllegalStateException("GSC OAuth local fixture unavailable or invalid");}
}
