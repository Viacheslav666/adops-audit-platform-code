package ru.adops.app;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import ru.adops.app.connector.gsc.*;
import java.util.*;
import java.net.URI;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Explicit fixture-only admission. No real endpoint, credential source or default worker bean. */
@Component
final class GscReadFixtureGate {
    static final String REVISION="gsc-index-read-fixture-v1", WORKER_ROLE="adops_gsc_fixture_worker";
    private final AdopsRuntimeMode mode;
    private final GscOAuthFixtureGate oauth;
    private final GscIndexSitemapsFixtureProvider provider;
    private final GscIndexSitemapsFixtureProvider.FixtureTransportDescriptor descriptor;
    GscReadFixtureGate(AdopsRuntimeMode mode,GscOAuthFixtureGate oauth,ObjectProvider<GscIndexSitemapsFixtureProvider> providers,Environment env){
        this.mode=mode;this.oauth=oauth;
        if(!mode.gscReadFixture()){provider=null;descriptor=null;return;}
        provider=providers.getIfAvailable();
        if(provider==null)throw unavailable();
        descriptor=provider.descriptor();
        if(!valid(descriptor))throw unavailable();
        try{
            UUID ws=UUID.fromString(env.getRequiredProperty("ADOPS_GSC_OAUTH_FIXTURE_WORKSPACE_ID")),p=UUID.fromString(env.getRequiredProperty("ADOPS_GSC_OAUTH_FIXTURE_PROJECT_ID"));
            var config=oauth.configuration(ws,p).orElseThrow();
            if(!descriptor.clientIdSha256().equals(GscIndexSitemapsConnector.sha(config.clientId())))throw unavailable();
        }catch(RuntimeException invalid){throw unavailable();}
    }
    record Ready(GscOAuthFixtureGate.Configuration config,String scopeSha256,String grantBindingRevision,String readBindingRevision,String clientIdSha256){
        @Override public String toString(){return "GscReadFixtureReady[redacted]";}
    }
    boolean enabled(){return mode.gscReadFixture();}
    Optional<Ready> ready(UUID ws,UUID p,UUID cfg,UUID scope,String scopeSha,String domain,List<String> urls){
        if(!enabled()||descriptor==null||!descriptor.equals(provider.descriptor())||!sha(scopeSha))return Optional.empty();
        var c=oauth.configuration(ws,p).orElse(null);
        if(c==null||!c.configVersionId().equals(cfg)||!c.scopeVersionId().equals(scope)||!c.expectedDomain().equals(domain))return Optional.empty();
        try{
            if(urls.isEmpty()||!descriptor.clientIdSha256().equals(GscIndexSitemapsConnector.sha(c.clientId())))return Optional.empty();
            c.checkInventory(urls);
            String grant=c.descriptor(scopeSha);
            String digest=recordsDigest(List.of(REVISION,grant,ws.toString(),p.toString(),cfg.toString(),scope.toString(),scopeSha,c.propertySha256(),c.propertyType(),
                descriptor.clientIdSha256(),GscIndexSitemapsConnector.REVISION,GscOAuthSafety.REVISION,descriptor.transportRevision(),
                descriptor.origin().toASCIIString(),descriptor.routeMapSha256(),descriptor.trustSha256(),WORKER_ROLE,
                "/fixture/token","/fixture/gsc/webmasters/v3/sites/","/fixture/gsc/v1/urlInspection/index:inspect",
                "29","28","20","5","100","10","1000","120","10","4194304","1048576","16384"));
            return Optional.of(new Ready(c,scopeSha,grant,digest,descriptor.clientIdSha256()));
        }catch(RuntimeException invalid){return Optional.empty();}
    }
    GscOAuthFixtureGate.Configuration workerConfig(GscReadModels.WorkerBinding binding){
        provider();var c=oauth.configuration(binding.workspaceId(),binding.projectId()).orElseThrow(GscReadFixtureGate::unavailable);
        if(!descriptor.clientIdSha256().equals(binding.clientIdSha256())||!c.propertySha256().equals(binding.propertySha256()))throw unavailable();
        return c;
    }
    GscIndexSitemapsFixtureProvider provider(){
        if(!enabled()||provider==null||!descriptor.equals(provider.descriptor()))throw unavailable();return provider;
    }
    byte[] encryptionKey(){return oauth.encryptionKey();}
    static String recordsDigest(List<String> values){
        try{
            var b=new ByteArrayOutputStream();var d=new DataOutputStream(b);
            for(String s:values){byte[] v=s.getBytes(StandardCharsets.UTF_8);d.writeInt(v.length);d.write(v);}
            return GscIndexSitemapsConnector.sha(b.toByteArray());
        }catch(IOException impossible){throw unavailable();}
    }
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static boolean valid(GscIndexSitemapsFixtureProvider.FixtureTransportDescriptor d){
        if(d==null||!sha(d.routeMapSha256())||!sha(d.trustSha256())||!sha(d.clientIdSha256())||
            d.transportRevision()==null||!d.transportRevision().matches("[A-Za-z0-9._:-]{1,128}"))return false;
        URI u=d.origin();
        return u!=null&&"https".equals(u.getScheme())&&"127.0.0.1".equals(u.getHost())&&u.getPort()>=1024&&u.getPort()<=65535&&
            u.getRawUserInfo()==null&&u.getRawQuery()==null&&u.getRawFragment()==null&&(u.getRawPath().isEmpty()||u.getRawPath().equals("/"));
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("GSC read fixture unavailable");}
}
