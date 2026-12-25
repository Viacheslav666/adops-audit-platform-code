package ru.adops.app;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.Arrays;

/** Real-proof flag defaults off; S2c has no controlled DNS backend and no production verifier. */
@Component
final class OwnershipVerificationGate {
    private final boolean enabled;
    private final boolean testProfile;
    OwnershipVerificationGate(Environment env){this(env,null);}
    @Autowired OwnershipVerificationGate(Environment env,PilotAuthorization pilot){
        this(env.getProperty("ADOPS_REAL_PROOF_ENABLED",Boolean.class,false),pilot!=null&&pilot.pilot(),env.getActiveProfiles());
    }
    OwnershipVerificationGate(boolean enabled,String... profiles){this(enabled,false,profiles);}
    private OwnershipVerificationGate(boolean enabled,boolean pilot,String... profiles){
        this.enabled=enabled;
        this.testProfile=profiles.length>0&&Arrays.stream(profiles).allMatch("test"::equals);
        if(enabled&&!pilot&&(profiles.length==0||Arrays.stream(profiles).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("S2c real-proof seam is dev/test only");
    }
    boolean enabled(){return enabled;}
    boolean testOnlyFixtureEnabled(){return testProfile;}
}
