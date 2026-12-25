package ru.adops.app;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.adops.domain.http.transport.*;
import ru.adops.domain.audit.*;
import java.util.*;
import java.time.Instant;

/** Administrative concrete capability wiring. No generic resolver/connector bean can grant it. */
@Component
final class LivePilotGate {
    private final boolean proofFlag,liveFlag,egressApproved,workerEnabled,controlledStage,v3Flag,v4Flag,v5Flag,v6Flag;
    private final Set<UUID> allowlist;
    private final UUID polledWorkspace;
    private final AuthenticatedDnsOverTls dns;
    private final PinnedSocketHttp11Connector http;
    private final AuthenticatedDnsOverTls.Config dnsConfig;
    private final String dnsDigest,liveDigest,v3Digest,v4Digest,v5Digest,v6Digest;
    private final PilotAuthorization pilot;
    LivePilotGate(Environment env){this(env,null);}
    @org.springframework.beans.factory.annotation.Autowired LivePilotGate(Environment env,PilotAuthorization pilot){
        this.pilot=pilot;controlledStage=pilot!=null&&pilot.pilot();
        v3Flag=env.getProperty("ADOPS_LIVE_V3_ENABLED",Boolean.class,false);
        v4Flag=env.getProperty("ADOPS_LIVE_V4_ENABLED",Boolean.class,false);
        v5Flag=env.getProperty("ADOPS_LIVE_V5_ENABLED",Boolean.class,false);
        v6Flag=env.getProperty("ADOPS_LIVE_V6_ENABLED",Boolean.class,false);
        proofFlag=env.getProperty("ADOPS_REAL_PROOF_ENABLED",Boolean.class,false);
        liveFlag=env.getProperty("ADOPS_LIVE_HTTP_ENABLED",Boolean.class,false);
        egressApproved=env.getProperty("ADOPS_LIVE_EGRESS_APPROVED",Boolean.class,false);
        workerEnabled=env.getProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED",Boolean.class,false);
        allowlist=parse(env.getProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",""));
        String username=env.getProperty("ADOPS_DEV_USERNAME",""), role=env.getProperty("ADOPS_DEV_ROLE","OWNER");
        polledWorkspace=!username.isBlank()&&role.equals("OWNER")?PlanOnlyService.workspaceFor(username):null;
        if((proofFlag||liveFlag)&&!controlledStage&&(env.getActiveProfiles().length==0||Arrays.stream(env.getActiveProfiles()).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("Live pilot currently requires reviewed dev/test bootstrap");
        AuthenticatedDnsOverTls d=null;PinnedSocketHttp11Connector h=null;AuthenticatedDnsOverTls.Config config=null;String digest=null;
        if(egressApproved&&(proofFlag||liveFlag)){
            try{
                String pin=env.getProperty("ADOPS_CONTROLLED_DNS_PIN","");
                String host=env.getProperty("ADOPS_CONTROLLED_DNS_TLS_HOST",""),id=env.getProperty("ADOPS_CONTROLLED_DNS_ID",""),rev=env.getProperty("ADOPS_CONTROLLED_DNS_REVISION","");
                config=new AuthenticatedDnsOverTls.Config(ipv4(pin),host,id,rev);
                digest=dnsDescriptor(pin,host,id,rev);
                d=AuthenticatedDnsOverTls.systemTrust(config);
                if(liveFlag)h=PinnedSocketHttp11Connector.systemTrust();
            }catch(RuntimeException|java.security.GeneralSecurityException rejected){d=null;h=null;config=null;digest=null;}
        }
        dns=d;http=h;dnsConfig=config;dnsDigest=digest;liveDigest=digest==null?null:liveDescriptor(digest);v3Digest=digest==null?null:v3Descriptor(digest);v4Digest=digest==null?null:v4Descriptor(digest);v5Digest=digest==null?null:v5Descriptor(digest);v6Digest=digest==null?null:v6Descriptor(digest);
    }
    static String dnsDescriptor(String canonicalPin,String tlsHost,String id,String revision){return PilotAuthorization.sha(String.join("\n","controlled-dns-v1",canonicalPin,tlsHost,id,revision));}
    static String liveDescriptor(String dnsDigest){return PilotAuthorization.sha(String.join("\n","live-http-policy-v1",dnsDigest,"http-live-m08-v1",AcquiredAuditEvaluator.REVISION,"live-http-pilot-v1",LiveV2PolicyCompiler.QUOTA_REVISION,"approved-targets-v1"));}
    static String v3Descriptor(String dnsDigest){return PilotAuthorization.sha(String.join("\n","live-http-policy-v3",dnsDigest,AcquiredAuditEvaluator.REVISION,StaticHtmlEvidence.REVISION,LiveV3Policy.REVISION,"approved-targets-v1"));}
    boolean v3Available(UUID ws,UUID p,String actor){return v3Flag&&baseLive(ws)&&(!controlledStage?liveAvailable(ws):proofAvailable(ws,p,actor)&&pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v3Digest,Instant.now()));}
    boolean v3Available(UUID ws){return v3Flag&&liveAvailable(ws);}
    void requireV3(UUID ws,UUID p,String actor){if(controlledStage){requireProof(ws,p,actor);pilot.require(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v3Digest,Instant.now());}
        if(!v3Available(ws,p,actor))throw new PlanOnlyProblem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"LIVE_V3_UNAVAILABLE","Static live audit unavailable");}
    boolean v3BoundAvailable(UUID ws,UUID p,UUID run){return v3Flag&&controlledStage&&baseLive(ws)&&pilot.permitsBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,v3Digest);}
    void requireV3Bound(UUID ws,UUID p,UUID run){if(!v3BoundAvailable(ws,p,run))throw new IllegalStateException("Static pilot authorization denied");}
    List<PilotAuthorization.Project> v3Projects(){if(!v3Flag||!controlledStage)return List.of();return pilot.projects(PilotAuthorization.Feature.LIVE_HTTP,v3Digest).stream()
        .filter(p->baseLive(p.workspaceId())&&pilot.featureAllowed(p.workspaceId(),p.projectId(),PilotAuthorization.Feature.DNS_PROOF,dnsDigest)).toList();}
    static String v4Descriptor(String dnsDigest){return PilotAuthorization.sha(String.join("\n","live-http-policy-v4",dnsDigest,AcquiredAuditEvaluator.REVISION,StaticHtmlEvidence.REVISION,StaticContentEvidence.REVISION,LiveV4Policy.REVISION,"approved-targets-v1"));}
    boolean v4Available(UUID ws,UUID p,String actor){return v4Flag&&baseLive(ws)&&(!controlledStage?liveAvailable(ws):proofAvailable(ws,p,actor)&&pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v4Digest,Instant.now()));}
    boolean v4Available(UUID ws){return v4Flag&&liveAvailable(ws);}
    void requireV4(UUID ws,UUID p,String actor){if(controlledStage){requireProof(ws,p,actor);pilot.require(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v4Digest,Instant.now());}
        if(!v4Available(ws,p,actor))throw new PlanOnlyProblem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"LIVE_V4_UNAVAILABLE","Static content audit unavailable");}
    boolean v4BoundAvailable(UUID ws,UUID p,UUID run){return v4Flag&&controlledStage&&baseLive(ws)&&pilot.permitsBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,v4Digest);}
    void requireV4Bound(UUID ws,UUID p,UUID run){if(!v4BoundAvailable(ws,p,run))throw new IllegalStateException("Static content pilot authorization denied");}
    List<PilotAuthorization.Project> v4Projects(){if(!v4Flag||!controlledStage)return List.of();return pilot.projects(PilotAuthorization.Feature.LIVE_HTTP,v4Digest).stream()
        .filter(p->baseLive(p.workspaceId())&&pilot.featureAllowed(p.workspaceId(),p.projectId(),PilotAuthorization.Feature.DNS_PROOF,dnsDigest)).toList();}
    static String v5Descriptor(String dnsDigest){return PilotAuthorization.sha(String.join("\n","live-http-policy-v5",dnsDigest,AcquiredAuditEvaluator.REVISION,StaticHtmlEvidence.REVISION,StaticContentEvidence.REVISION,StaticStructureEvidence.REVISION,LiveV5Policy.REVISION,"approved-targets-v1"));}
    boolean v5Available(UUID ws,UUID p,String actor){return v5Flag&&baseLive(ws)&&(!controlledStage?liveAvailable(ws):proofAvailable(ws,p,actor)&&pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v5Digest,Instant.now()));}
    boolean v5Available(UUID ws){return v5Flag&&liveAvailable(ws);}
    void requireV5(UUID ws,UUID p,String actor){if(controlledStage){requireProof(ws,p,actor);pilot.require(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v5Digest,Instant.now());}
        if(!v5Available(ws,p,actor))throw new PlanOnlyProblem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"LIVE_V5_UNAVAILABLE","Static structure audit unavailable");}
    boolean v5BoundAvailable(UUID ws,UUID p,UUID run){return v5Flag&&controlledStage&&baseLive(ws)&&pilot.permitsBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,v5Digest);}
    void requireV5Bound(UUID ws,UUID p,UUID run){if(!v5BoundAvailable(ws,p,run))throw new IllegalStateException("Static structure pilot authorization denied");}
    List<PilotAuthorization.Project> v5Projects(){if(!v5Flag||!controlledStage)return List.of();return pilot.projects(PilotAuthorization.Feature.LIVE_HTTP,v5Digest).stream()
        .filter(p->baseLive(p.workspaceId())&&pilot.featureAllowed(p.workspaceId(),p.projectId(),PilotAuthorization.Feature.DNS_PROOF,dnsDigest)).toList();}
    static String v6Descriptor(String dnsDigest){return PilotAuthorization.sha(String.join("\n","live-http-policy-v6",dnsDigest,AcquiredAuditEvaluator.REVISION,StaticHtmlEvidence.REVISION,StaticContentEvidence.REVISION,StaticStructureEvidence.REVISION,LiveV6Policy.EVIDENCE_REVISION,LiveV6Policy.REVISION,"approved-targets-v1"));}
    boolean v6Available(UUID ws,UUID p,String actor){return v6Flag&&baseLive(ws)&&(!controlledStage?liveAvailable(ws):proofAvailable(ws,p,actor)&&pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v6Digest,Instant.now()));}
    boolean v6Available(UUID ws){return v6Flag&&liveAvailable(ws);}
    void requireV6(UUID ws,UUID p,String actor){if(controlledStage){requireProof(ws,p,actor);pilot.require(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,v6Digest,Instant.now());}
        if(!v6Available(ws,p,actor))throw new PlanOnlyProblem(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"LIVE_V6_UNAVAILABLE","AI robots declaration audit unavailable");}
    boolean v6BoundAvailable(UUID ws,UUID p,UUID run){return v6Flag&&controlledStage&&baseLive(ws)&&pilot.permitsBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,v6Digest);}
    void requireV6Bound(UUID ws,UUID p,UUID run){if(!v6BoundAvailable(ws,p,run))throw new IllegalStateException("AI robots declaration pilot authorization denied");}
    List<PilotAuthorization.Project> v6Projects(){if(!v6Flag||!controlledStage)return List.of();return pilot.projects(PilotAuthorization.Feature.LIVE_HTTP,v6Digest).stream()
        .filter(p->baseLive(p.workspaceId())&&pilot.featureAllowed(p.workspaceId(),p.projectId(),PilotAuthorization.Feature.DNS_PROOF,dnsDigest)).toList();}
    boolean controlledStage(){return controlledStage;}
    private boolean baseProof(UUID ws){return proofFlag&&egressApproved&&allowlist.contains(ws)&&dns!=null;}
    private boolean baseLive(UUID ws){return liveFlag&&workerEnabled&&baseProof(ws)&&http!=null;}
    // Old workspace-only API deliberately unavailable in pilot staging.
    boolean proofAvailable(UUID ws){return !controlledStage&&baseProof(ws);}
    boolean liveAvailable(UUID ws){return !controlledStage&&baseLive(ws)&&ws.equals(polledWorkspace);}
    boolean proofAvailable(UUID ws,UUID p,String actor){return baseProof(ws)&&(!controlledStage||pilot.permits(ws,p,actor,PilotAuthorization.Feature.DNS_PROOF,dnsDigest,Instant.now()));}
    boolean liveAvailable(UUID ws,UUID p,String actor){return !controlledStage?liveAvailable(ws):baseLive(ws)&&proofAvailable(ws,p,actor)&&pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,liveDigest,Instant.now());}
    void requireProof(UUID ws,UUID p,String actor){if(controlledStage)pilot.require(ws,p,actor,PilotAuthorization.Feature.DNS_PROOF,dnsDigest,Instant.now());}
    void requireLive(UUID ws,UUID p,String actor){if(controlledStage){requireProof(ws,p,actor);pilot.require(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,liveDigest,Instant.now());}}
    boolean boundAvailable(UUID ws,UUID p,UUID run){return controlledStage&&baseLive(ws)&&pilot.permitsBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,liveDigest);}
    void requireBound(UUID ws,UUID p,UUID run){if(controlledStage)pilot.requireBound(ws,p,run,PilotAuthorization.Feature.LIVE_HTTP,liveDigest);}
    List<PilotAuthorization.Project> liveProjects(){if(!controlledStage)return List.of();return pilot.projects(PilotAuthorization.Feature.LIVE_HTTP,liveDigest).stream()
        .filter(p->baseLive(p.workspaceId())&&pilot.featureAllowed(p.workspaceId(),p.projectId(),PilotAuthorization.Feature.DNS_PROOF,dnsDigest)).toList();}
    List<String> blockers(UUID ws){return blockers(ws,null,null);}
    List<String> blockers(UUID ws,UUID p,String actor){
        var b=new ArrayList<String>();if(!proofFlag)b.add("REAL_PROOF_DISABLED");
        if(!liveFlag)b.add("LIVE_HTTP_DISABLED");if(!allowlist.contains(ws))b.add("LIVE_WORKSPACE_NOT_ENABLED");
        if(!egressApproved)b.add("EGRESS_NOT_APPROVED");if(dns==null)b.add("CONTROLLED_DNS_UNAVAILABLE");
        if(http==null)b.add("PINNED_HTTP_UNAVAILABLE");if(!workerEnabled)b.add("LIVE_WORKER_DISABLED");
        if(controlledStage){if(p==null||!pilot.permits(ws,p,actor,PilotAuthorization.Feature.DNS_PROOF,dnsDigest,Instant.now())||!pilot.permits(ws,p,actor,PilotAuthorization.Feature.LIVE_HTTP,liveDigest,Instant.now()))b.add(pilot.blocker());}
        else if(!ws.equals(polledWorkspace))b.add("LIVE_WORKSPACE_NOT_POLLED");return List.copyOf(b);
    }
    AuthenticatedDnsOverTls dns(UUID ws){if(!proofAvailable(ws))throw new IllegalStateException("Controlled resolver unavailable");return dns;}
    AuthenticatedDnsOverTls dns(UUID ws,UUID p,String actor){if(!proofAvailable(ws,p,actor))throw new IllegalStateException("Controlled resolver unavailable");return dns;}
    AuthenticatedDnsOverTls proofAttempt(UUID ws,UUID p,String actor,UUID claim,UUID attempt){
        if(!controlledStage)return dns(ws);
        requireProof(ws,p,actor);
        return newDns(()->pilot.requireProofAttempt(ws,p,claim,attempt,actor,dnsDigest));
    }
    GuardedHttpWalk.Resolver resolver(UUID ws){
        if(!liveAvailable(ws))throw new IllegalStateException("Live HTTP unavailable");return new ControlledRawDnsResolver(dns);}
    GuardedHttpWalk.PinnedConnector connector(UUID ws){
        if(!liveAvailable(ws))throw new IllegalStateException("Live HTTP unavailable");return http;}
    GuardedHttpWalk.Resolver resolver(UUID ws,Runnable beforeDial){if(!controlledStage)return resolver(ws);return new ControlledRawDnsResolver(newDns(beforeDial));}
    GuardedHttpWalk.PinnedConnector connector(UUID ws,Runnable beforeDial){
        if(!controlledStage)return connector(ws);
        if(!baseLive(ws))throw new IllegalStateException("Live HTTP unavailable");
        try{return PinnedSocketHttp11Connector.systemTrust(beforeDial);}catch(java.security.GeneralSecurityException e){throw new IllegalStateException("Pinned HTTP unavailable");}
    }
    private AuthenticatedDnsOverTls newDns(Runnable beforeDial){
        if(dnsConfig==null)throw new IllegalStateException("Controlled resolver unavailable");
        try{return AuthenticatedDnsOverTls.systemTrust(dnsConfig,beforeDial);}catch(java.security.GeneralSecurityException e){throw new IllegalStateException("Controlled resolver unavailable");}
    }
    GuardedHttpWalk walk(UUID ws,GuardedHttpWalk.AdmissionGate gate){
        if(!liveAvailable(ws))return GuardedHttpWalk.disabled();return new GuardedHttpWalk(new ControlledRawDnsResolver(dns),http,gate);}
    private static PublicAddress ipv4(String raw){
        if(raw==null||!raw.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}"))throw new IllegalArgumentException("Numeric IPv4 pin required");
        String[] parts=raw.split("\\.");byte[] bytes=new byte[4];
        for(int i=0;i<4;i++){int b=Integer.parseInt(parts[i]);if(b>255)throw new IllegalArgumentException("Invalid pin");bytes[i]=(byte)b;}
        return PublicAddress.choose(List.of(new PublicAddress(bytes)),1);
    }
    private static Set<UUID> parse(String value){
        if(value.isBlank())return Set.of();var ids=new HashSet<UUID>();
        for(String raw:value.split(",",-1)){String s=raw.strip();UUID u=UUID.fromString(s);
            if(!u.toString().equalsIgnoreCase(s)||!ids.add(u))throw new IllegalArgumentException("Invalid live workspace allowlist");}
        return Set.copyOf(ids);
    }
}
