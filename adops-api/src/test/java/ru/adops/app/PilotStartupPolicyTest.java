package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PilotStartupPolicyTest {
    @TempDir Path temp;private final UUID ws=UUID.randomUUID(),p=UUID.randomUUID();
    private final String actor="oidc:"+"a".repeat(64),digest="b".repeat(64);
    private MockEnvironment mode(Path path){var e=new MockEnvironment().withProperty("ADOPS_STAGING_WORKSPACE_IDS",ws.toString())
        .withProperty("ADOPS_OIDC_ISSUER_URI","https://issuer.example.com/realm").withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client")
        .withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","https://stage.example.com")
        .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false").withProperty("server.servlet.session.cookie.secure","true")
        .withProperty("ADOPS_PILOT_EGRESS_ENABLED","true").withProperty("ADOPS_PILOT_POLICY_FILE",path.toString());
        e.setActiveProfiles("staging","pilot-egress");return e;}
    private String policy(Instant expires){return """
        {"revision":"pilot-v1","expiresAt":"%s","entries":[{"workspaceId":"%s","projectId":"%s","ownerPrincipals":["%s"],"features":{"ELMO":"%s"}}]}
        """.formatted(expires,ws,p,actor,digest);}
    private Path file(String content)throws Exception{Path f=Files.createTempFile(temp,"policy-",".json");Files.writeString(f,content);Files.setPosixFilePermissions(f,PosixFilePermissions.fromString("r--r--r--"));return f;}
    @Test void exactProfileFlagPolicyExpiryAndNoDevSecretOrFixture(){
        try{
            Path f=file(policy(Instant.now().plusSeconds(1200)));var e=mode(f);var r=new AdopsRuntimeMode(e);
            assertTrue(r.staging()&&r.pilot());assertTrue(r.policy().matches(ws,p,actor,PilotAuthorization.Feature.ELMO,digest,Instant.now()));
            assertFalse(r.policy().matches(ws,p,actor,PilotAuthorization.Feature.CANONRY,digest,Instant.now()));
            assertFalse(r.policy().matches(ws,p,actor,PilotAuthorization.Feature.ELMO,digest,Instant.now().plusSeconds(1300)));
            for(String flag:List.of("ADOPS_FIXTURE_ENABLED","spring.flyway.enabled"))assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f).withProperty(flag,"true")));
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f).withProperty("ADOPS_ELMO_API_KEY","fixture")));
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f).withProperty("ADOPS_CANONRY_GRAPH_API_KEY","fixture")));
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f).withProperty("ADOPS_DEV_USERNAME","fixture")));
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f).withProperty("ADOPS_PILOT_EGRESS_ENABLED","false")));
            var mixed=mode(f);mixed.setActiveProfiles("staging","dev","pilot-egress");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mixed));
            var missing=mode(f);missing.setActiveProfiles("staging");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(missing));
        }catch(Exception e){throw new AssertionError(e);}
    }
    @Test void strictNoWritableSymlinkUnknownDuplicateOrOutOfRange(){
        try{
            String valid=policy(Instant.now().plusSeconds(1200));for(String malformed:List.of(
                valid.replace("\"revision\":\"pilot-v1\"","\"revision\":\"pilot-v1\",\"revision\":\"pilot-v1\""),
                valid.replace("\"revision\":\"pilot-v1\"","\"revision\":\"pilot-v1\",\"ignored\":true"),
                valid.replace("ELMO","UNKNOWN"),valid.replace(actor,"email@example.com"),valid.replace(ws.toString(),UUID.randomUUID().toString()),
                policy(Instant.now().minusSeconds(1)),policy(Instant.now().plus(Duration.ofDays(31)))))assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(file(malformed))));
            Path f=file(valid);Path link=temp.resolve("link");Files.createSymbolicLink(link,f);assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(link)));
            Files.setPosixFilePermissions(f,PosixFilePermissions.fromString("rw-------"));assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(f)));
            assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(mode(file(" ".repeat(PilotPolicy.MAX_BYTES+1)))));
        }catch(Exception e){throw new AssertionError(e);}
    }
    @Test void policyReplacementRevokesSnapshotInsteadOfHotAddingAuthority()throws Exception{
        Path f=file(policy(Instant.now().plusSeconds(300)));var policy=new AdopsRuntimeMode(mode(f)).policy();assertTrue(policy.stillSame());
        Files.setPosixFilePermissions(f,PosixFilePermissions.fromString("rw-------"));Files.writeString(f,policy(Instant.now().plusSeconds(600)));
        Files.setPosixFilePermissions(f,PosixFilePermissions.fromString("r--r--r--"));assertFalse(policy.stillSame());
    }
    @Test void v3AloneForbiddenInOrdinaryStaging(){
        var e=new MockEnvironment().withProperty("ADOPS_STAGING_WORKSPACE_IDS",ws.toString())
            .withProperty("ADOPS_OIDC_ISSUER_URI","https://issuer.example.com/realm").withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client")
            .withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","https://stage.example.com")
            .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false").withProperty("server.servlet.session.cookie.secure","true");
        e.setActiveProfiles("staging");assertTrue(new AdopsRuntimeMode(e).staging());
        assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(e.withProperty("ADOPS_LIVE_V3_ENABLED","true")));
        assertNotEquals(LivePilotGate.liveDescriptor(digest),LivePilotGate.v3Descriptor(digest));
        var v4=e.withProperty("ADOPS_LIVE_V3_ENABLED","false").withProperty("ADOPS_LIVE_V4_ENABLED","true");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(v4));
        assertNotEquals(LivePilotGate.v3Descriptor(digest),LivePilotGate.v4Descriptor(digest));
        var v5=e.withProperty("ADOPS_LIVE_V4_ENABLED","false").withProperty("ADOPS_LIVE_V5_ENABLED","true");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(v5));
        assertNotEquals(LivePilotGate.v4Descriptor(digest),LivePilotGate.v5Descriptor(digest));
        e.withProperty("ADOPS_LIVE_V5_ENABLED","false");
        for(String flag:List.of("ADOPS_CANONRY_GRAPH_ENABLED","ADOPS_CANONRY_GRAPH_EGRESS_APPROVED","ADOPS_CANONRY_GRAPH_WORKER_ENABLED")){
            e.withProperty(flag,"true");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(e));e.withProperty(flag,"false");
        }
        assertTrue(new AdopsRuntimeMode(e).staging());
    }
}
