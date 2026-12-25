package ru.adops.app;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.adops.app.connector.canonry.*;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** One administrative binding; no public origin, token, pin or generic injected transport. */
@Component
final class CanonryGraphGate {
    record Ready(CanonryGraphConnector.Binding binding,String bindingSha256,PublicAddress pin,CanonryGraphPinnedTransport.SecretProvider secrets){
        CanonryGraphPinnedTransport newTransport(String providerRunId,Runnable hook)throws GeneralSecurityException{return CanonryGraphPinnedTransport.systemTrust(binding,pin,providerRunId,secrets,hook);}
        @Override public String toString(){return "ReadyCanonryGraphBinding[redacted]";}
    }
    private final boolean enabled,egress,worker;
    private final UUID polledWorkspace;
    private final Ready ready;
    private final PilotAuthorization pilot;
    private final boolean controlledStage;
    CanonryGraphGate(Environment env){this(env,null);}
    @org.springframework.beans.factory.annotation.Autowired CanonryGraphGate(Environment env,PilotAuthorization pilot){
        this.pilot=pilot;this.controlledStage=pilot!=null&&pilot.pilot();
        enabled=env.getProperty("ADOPS_CANONRY_GRAPH_ENABLED",Boolean.class,false);
        egress=env.getProperty("ADOPS_CANONRY_GRAPH_EGRESS_APPROVED",Boolean.class,false);
        worker=env.getProperty("ADOPS_CANONRY_GRAPH_WORKER_ENABLED",Boolean.class,false);
        String username=env.getProperty("ADOPS_DEV_USERNAME",""),role=env.getProperty("ADOPS_DEV_ROLE","OWNER");
        polledWorkspace=controlledStage?parseWorkspace(env.getProperty("ADOPS_CANONRY_GRAPH_WORKSPACE_ID","")):!username.isBlank()&&role.equals("OWNER")?PlanOnlyService.workspaceFor(username):null;
        if((enabled||egress||worker)&&!controlledStage&&(env.getActiveProfiles().length==0||Arrays.stream(env.getActiveProfiles()).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("Canonry graph pilot requires reviewed dev/test bootstrap");
        Ready r=null;
        if(enabled&&egress&&worker){
            try{
                var b=new CanonryGraphConnector.Binding(UUID.fromString(env.getRequiredProperty("ADOPS_CANONRY_GRAPH_WORKSPACE_ID")),
                    UUID.fromString(env.getRequiredProperty("ADOPS_CANONRY_GRAPH_PROJECT_ID")),UUID.fromString(env.getRequiredProperty("ADOPS_CANONRY_GRAPH_CONNECTOR_ID")),
                    URI.create(env.getRequiredProperty("ADOPS_CANONRY_GRAPH_ORIGIN")),env.getRequiredProperty("ADOPS_CANONRY_GRAPH_CREDENTIAL_REF"),
                    CanonryGraphConnector.VERSION,env.getRequiredProperty("ADOPS_CANONRY_GRAPH_PROVIDER_PROJECT_NAME"),env.getRequiredProperty("ADOPS_CANONRY_GRAPH_PROVIDER_PROJECT_ID"),env.getRequiredProperty("ADOPS_CANONRY_GRAPH_EXPECTED_DOMAIN"),env.getRequiredProperty("ADOPS_CANONRY_GRAPH_PROVIDER_SITE_KEY"),
                    UUID.fromString(env.getRequiredProperty("ADOPS_CANONRY_GRAPH_CONFIG_VERSION_ID")));
                String pin=env.getRequiredProperty("ADOPS_CANONRY_GRAPH_PIN");
                String token=PilotAuthorization.secret(env,"ADOPS_CANONRY_GRAPH",controlledStage);
                if(!validSecret(token))throw new IllegalArgumentException();
                CanonryGraphPinnedTransport.SecretProvider secrets=(w,p,c,ref,budget)->{
                    if(!b.workspaceId().equals(w)||!b.projectId().equals(p)||!b.connectorId().equals(c)||!b.credentialRef().equals(ref))return null;
                    String fresh=PilotAuthorization.secret(env,"ADOPS_CANONRY_GRAPH",controlledStage);
                    return validSecret(fresh)?fresh.toCharArray():null;
                };
                var address=ipv4(pin);
                // Construction only confirms concrete TLS/pin config; no socket or secret resolution.
                CanonryGraphPinnedTransport.systemTrust(b,address,"configuration-check",secrets,()->{});
                r=new Ready(b,digest(b,pin),address,secrets);
            }catch(RuntimeException|GeneralSecurityException denied){r=null;}
        }
        ready=r;
    }
    List<String> blockers(UUID ws,UUID p){
        var b=new ArrayList<String>();if(!enabled)b.add("CANONRY_GRAPH_DISABLED");
        if(!egress)b.add("CANONRY_GRAPH_EGRESS_NOT_APPROVED");if(!worker)b.add("CANONRY_GRAPH_WORKER_DISABLED");
        if(ready==null)b.add("CANONRY_GRAPH_BINDING_UNAVAILABLE");else if(!matches(ws,p))b.add("CANONRY_GRAPH_PROJECT_NOT_BOUND");
        if(!ws.equals(polledWorkspace))b.add("CANONRY_GRAPH_WORKSPACE_NOT_POLLED");
        if(controlledStage&&ready!=null&&!pilot.featureAllowed(ws,p,PilotAuthorization.Feature.CANONRY_GRAPH,ready.bindingSha256()))b.add(pilot.blocker());return List.copyOf(b);
    }
    boolean matches(UUID ws,UUID p){return ready!=null&&ready.binding().workspaceId().equals(ws)&&ready.binding().projectId().equals(p);}
    Optional<Ready> ready(UUID ws,UUID p){return blockers(ws,p).isEmpty()?Optional.of(ready):Optional.empty();}
    List<String> blockers(UUID ws,UUID p,String actor){
        var b=new ArrayList<>(blockers(ws,p));if(controlledStage&&ready!=null&&!pilot.permits(ws,p,actor,PilotAuthorization.Feature.CANONRY_GRAPH,ready.bindingSha256(),java.time.Instant.now())&&!b.contains(pilot.blocker()))b.add(pilot.blocker());return List.copyOf(b);
    }
    void requireActor(UUID ws,UUID p,String actor){if(controlledStage)pilot.require(ws,p,actor,PilotAuthorization.Feature.CANONRY_GRAPH,ready==null?null:ready.bindingSha256(),java.time.Instant.now());}
    void requireBound(UUID ws,UUID p,UUID id,String digest){if(controlledStage)pilot.requireBound(ws,p,id,PilotAuthorization.Feature.CANONRY_GRAPH,digest);}
    boolean controlledStage(){return controlledStage;}
    private static UUID parseWorkspace(String value){try{return UUID.fromString(value);}catch(RuntimeException invalid){return null;}}
    Optional<Ready> workerBinding(){return ready==null?Optional.empty():ready(ready.binding().workspaceId(),ready.binding().projectId());}
    Optional<Ready> maskedBinding(UUID ws,UUID p){return matches(ws,p)?Optional.of(ready):Optional.empty();}
    private static boolean validSecret(String s){return s!=null&&s.matches("[A-Za-z0-9._~+/=-]{1,1024}");}
    static String digest(CanonryGraphConnector.Binding b,String pin){
        String canonical=String.join("\n","canonry-graph-binding-v1",b.workspaceId().toString(),b.projectId().toString(),b.connectorId().toString(),
            b.configVersionId().toString(),b.origin().toASCIIString(),b.credentialRef(),b.sourceVersion(),b.providerProjectName(),b.providerProjectId(),b.expectedDomain(),b.providerSiteKey(),pin,
            CanonryGraphConnector.REVISION,"graph-read-routes-v1","PROJECT,CRAWL,PAGES,EDGES,CRAWL_RECHECK,PROJECT_RECHECK",
            "pages:100x5:site:urlVersions=include:sort=url","edges:200x5:followable=true:linkKind=all","14:1048576:4194304:10:60");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static PublicAddress ipv4(String raw){
        if(!raw.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}"))throw new IllegalArgumentException();
        var parts=raw.split("\\.");byte[] bytes=new byte[4];for(int i=0;i<4;i++){int v=Integer.parseInt(parts[i]);if(v>255)throw new IllegalArgumentException();bytes[i]=(byte)v;}
        return new PublicAddress(bytes);
    }
}
