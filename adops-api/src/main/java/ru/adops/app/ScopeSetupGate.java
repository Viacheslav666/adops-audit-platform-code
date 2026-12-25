package ru.adops.app;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.*;

/** Setup mutations only; neither flag grants proof, live mode, network access or feature readiness. */
@Component
final class ScopeSetupGate {
    private final boolean enabled;
    private final Set<UUID> allowlist;private final PilotAuthorization pilot;
    ScopeSetupGate(Environment env){this(env,null);}
    @Autowired ScopeSetupGate(Environment env,PilotAuthorization pilot){
        this(env.getProperty("ADOPS_SCOPE_SETUP_ENABLED",Boolean.class,false),
             parse(env.getProperty("ADOPS_SCOPE_SETUP_WORKSPACE_IDS","")),pilot,env.getActiveProfiles());
    }
    ScopeSetupGate(boolean enabled,Set<UUID> allowlist,String... profiles){this(enabled,allowlist,null,profiles);}
    private ScopeSetupGate(boolean enabled,Set<UUID> allowlist,PilotAuthorization pilot,String... profiles){
        this.pilot=pilot;
        if(enabled&&!(pilot!=null&&pilot.pilot())&&(profiles.length==0||Arrays.stream(profiles).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("Scope setup is dev/test only");
        this.enabled=enabled;this.allowlist=Set.copyOf(allowlist);
    }
    boolean pilot(){return pilot!=null&&pilot.pilot();}
    boolean enabled(UUID ws){return enabled&&allowlist.contains(ws)&&!(pilot!=null&&pilot.pilot());}
    boolean enabled(UUID ws,UUID p,String actor){return enabled&&allowlist.contains(ws)&&(!(pilot!=null&&pilot.pilot())||pilot.permits(ws,p,actor,PilotAuthorization.Feature.SCOPE_SETUP,PilotAuthorization.SCOPE_DIGEST,java.time.Instant.now()));}
    boolean pairEnabled(UUID ws,UUID p){return enabled&&allowlist.contains(ws)&&(!(pilot!=null&&pilot.pilot())||pilot.featureAllowed(ws,p,PilotAuthorization.Feature.SCOPE_SETUP,PilotAuthorization.SCOPE_DIGEST));}
    void require(UUID ws,UUID p,String actor){
        if(pilot!=null&&pilot.pilot())pilot.require(ws,p,actor,PilotAuthorization.Feature.SCOPE_SETUP,PilotAuthorization.SCOPE_DIGEST,java.time.Instant.now());
        if(!enabled(ws,p,actor))throw new PlanOnlyProblem(org.springframework.http.HttpStatus.FORBIDDEN,"SCOPE_SETUP_DISABLED","Offline scope setup disabled");
    }
    private static Set<UUID> parse(String value){
        if(value.isBlank())return Set.of();
        var out=new HashSet<UUID>();for(String raw:value.split(",",-1)){
            String s=raw.strip();UUID u=UUID.fromString(s);
            if(!u.toString().equalsIgnoreCase(s)||!out.add(u))throw new IllegalArgumentException("Invalid scope workspace allowlist");
        }return Set.copyOf(out);
    }
}
