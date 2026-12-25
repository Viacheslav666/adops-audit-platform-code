package ru.adops.app;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.adops.app.connector.crawlseo.*;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;

/** One administrative binding; no public origin, token, pin or generic injected transport. */
@Component
final class CrawlSeoGate {
    record Ready(CrawlSeoConnector.Binding binding,String bindingSha256,CrawlSeoConnector connector,CrawlSeoPinnedTransport transport){
        Ready(CrawlSeoConnector.Binding binding,String bindingSha256,CrawlSeoConnector connector){this(binding,bindingSha256,connector,null);}
        CrawlSeoConnector withHook(Runnable beforeDial){if(transport==null)throw new IllegalStateException("Pinned transport required");return new CrawlSeoConnector(binding,request->transport.get(request,beforeDial),Clock.systemUTC());}
    }
    private final boolean enabled,egress,worker;
    private final UUID polledWorkspace;
    private final Ready ready;
    private final PilotAuthorization pilot;
    private final boolean controlledStage;
    CrawlSeoGate(Environment env){this(env,null);}
    @org.springframework.beans.factory.annotation.Autowired CrawlSeoGate(Environment env,PilotAuthorization pilot){
        this.pilot=pilot;this.controlledStage=pilot!=null&&pilot.pilot();
        enabled=env.getProperty("ADOPS_CRAWLSEO_ENABLED",Boolean.class,false);
        egress=env.getProperty("ADOPS_CRAWLSEO_EGRESS_APPROVED",Boolean.class,false);
        worker=env.getProperty("ADOPS_CRAWLSEO_WORKER_ENABLED",Boolean.class,false);
        String username=env.getProperty("ADOPS_DEV_USERNAME",""),role=env.getProperty("ADOPS_DEV_ROLE","OWNER");
        polledWorkspace=controlledStage?parseWorkspace(env.getProperty("ADOPS_CRAWLSEO_WORKSPACE_ID","")):!username.isBlank()&&role.equals("OWNER")?PlanOnlyService.workspaceFor(username):null;
        if(enabled&&!controlledStage&&(env.getActiveProfiles().length==0||Arrays.stream(env.getActiveProfiles()).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("CrawlSEO pilot requires reviewed dev/test bootstrap");
        Ready r=null;
        if(enabled&&egress&&worker){
            try{
                var b=new CrawlSeoConnector.Binding(UUID.fromString(env.getRequiredProperty("ADOPS_CRAWLSEO_WORKSPACE_ID")),
                    UUID.fromString(env.getRequiredProperty("ADOPS_CRAWLSEO_PROJECT_ID")),UUID.fromString(env.getRequiredProperty("ADOPS_CRAWLSEO_CONNECTOR_ID")),
                    URI.create(env.getRequiredProperty("ADOPS_CRAWLSEO_ORIGIN")),env.getRequiredProperty("ADOPS_CRAWLSEO_CREDENTIAL_REF"),
                    CrawlSeoConnector.VERSION,env.getRequiredProperty("ADOPS_CRAWLSEO_SITE_ID"),env.getRequiredProperty("ADOPS_CRAWLSEO_EXPECTED_DOMAIN"));
                String pin=env.getRequiredProperty("ADOPS_CRAWLSEO_PIN");
                String token=PilotAuthorization.secret(env,"ADOPS_CRAWLSEO",controlledStage);
                if(!validSecret(token))throw new IllegalArgumentException();
                var transport=CrawlSeoPinnedTransport.systemTrust(b,ipv4(pin),(w,p,c,ref,budget)->{
                    if(!b.workspaceId().equals(w)||!b.projectId().equals(p)||!b.connectorId().equals(c)||!b.credentialRef().equals(ref))return null;
                    String fresh=PilotAuthorization.secret(env,"ADOPS_CRAWLSEO",controlledStage);
                    return validSecret(fresh)?fresh.toCharArray():null;
                });
                r=new Ready(b,digest(b,pin),new CrawlSeoConnector(b,transport,Clock.systemUTC()),transport);
            }catch(RuntimeException|GeneralSecurityException denied){r=null;}
        }
        ready=r;
    }
    List<String> blockers(UUID ws,UUID p){
        var b=new ArrayList<String>();if(!enabled)b.add("CRAWLSEO_DISABLED");
        if(!egress)b.add("CRAWLSEO_EGRESS_NOT_APPROVED");if(!worker)b.add("CRAWLSEO_WORKER_DISABLED");
        if(ready==null)b.add("CRAWLSEO_BINDING_UNAVAILABLE");else if(!matches(ws,p))b.add("CRAWLSEO_PROJECT_NOT_BOUND");
        if(!ws.equals(polledWorkspace))b.add("CRAWLSEO_WORKSPACE_NOT_POLLED");
        if(controlledStage&&ready!=null&&!pilot.featureAllowed(ws,p,PilotAuthorization.Feature.CRAWLSEO,ready.bindingSha256()))b.add(pilot.blocker());return List.copyOf(b);
    }
    boolean matches(UUID ws,UUID p){return ready!=null&&ready.binding().workspaceId().equals(ws)&&ready.binding().projectId().equals(p);}
    Optional<Ready> ready(UUID ws,UUID p){return blockers(ws,p).isEmpty()?Optional.of(ready):Optional.empty();}
    List<String> blockers(UUID ws,UUID p,String actor){
        var b=new ArrayList<>(blockers(ws,p));if(controlledStage&&ready!=null&&!pilot.permits(ws,p,actor,PilotAuthorization.Feature.CRAWLSEO,ready.bindingSha256(),java.time.Instant.now())&&!b.contains(pilot.blocker()))b.add(pilot.blocker());return List.copyOf(b);
    }
    void requireActor(UUID ws,UUID p,String actor){if(controlledStage)pilot.require(ws,p,actor,PilotAuthorization.Feature.CRAWLSEO,ready==null?null:ready.bindingSha256(),java.time.Instant.now());}
    void requireBound(UUID ws,UUID p,UUID id,String digest){if(controlledStage)pilot.requireBound(ws,p,id,PilotAuthorization.Feature.CRAWLSEO,digest);}
    boolean controlledStage(){return controlledStage;}
    private static UUID parseWorkspace(String value){try{return UUID.fromString(value);}catch(RuntimeException invalid){return null;}}
    Optional<Ready> workerBinding(){return ready==null?Optional.empty():ready(ready.binding().workspaceId(),ready.binding().projectId());}
    Optional<Ready> maskedBinding(UUID ws,UUID p){return matches(ws,p)?Optional.of(ready):Optional.empty();}
    private static boolean validSecret(String s){return s!=null&&s.matches("[A-Za-z0-9._~+/=-]{1,1024}");}
    static String digest(CrawlSeoConnector.Binding b,String pin){
        String canonical=String.join("\n","crawlseo-binding-v1",b.workspaceId().toString(),b.projectId().toString(),b.connectorId().toString(),b.origin().toASCIIString(),b.credentialRef(),b.sourceVersion(),b.siteId(),b.expectedDomain(),pin);
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static PublicAddress ipv4(String raw){
        if(!raw.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}"))throw new IllegalArgumentException();
        var parts=raw.split("\\.");byte[] bytes=new byte[4];for(int i=0;i<4;i++){int v=Integer.parseInt(parts[i]);if(v>255)throw new IllegalArgumentException();bytes[i]=(byte)v;}
        return new PublicAddress(bytes);
    }
}
