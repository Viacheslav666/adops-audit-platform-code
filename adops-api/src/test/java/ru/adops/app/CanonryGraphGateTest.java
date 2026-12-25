package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.canonry.CanonryGraphConnector;
import org.springframework.mock.env.MockEnvironment;
import java.net.URI;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class CanonryGraphGateTest {
    @Test void descriptorPinsConfigSiteAndSeparateGraphRoute(){
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),c=UUID.randomUUID(),cfg=UUID.randomUUID();
        var binding=new CanonryGraphConnector.Binding(ws,p,c,URI.create("https://canonry.internal:8443"),"credential-ref",CanonryGraphConnector.VERSION,"site1","provider1","www.example.com","example.com",cfg);
        String digest=CanonryGraphGate.digest(binding,"10.1.2.3");assertTrue(digest.matches("[0-9a-f]{64}"));
        var changed=new CanonryGraphConnector.Binding(ws,p,c,binding.origin(),binding.credentialRef(),binding.sourceVersion(),binding.providerProjectName(),binding.providerProjectId(),binding.expectedDomain(),binding.providerSiteKey(),UUID.randomUUID());
        assertNotEquals(digest,CanonryGraphGate.digest(changed,"10.1.2.3"));assertNotEquals(digest,CanonryGraphGate.digest(binding,"10.1.2.4"));
        assertThrows(IllegalArgumentException.class,()->new CanonryGraphConnector.Binding(ws,p,c,binding.origin(),binding.credentialRef(),binding.sourceVersion(),binding.providerProjectName(),binding.providerProjectId(),binding.expectedDomain(),"www.example.com",cfg));
        assertNotEquals(PilotAuthorization.Feature.CANONRY,PilotAuthorization.Feature.CANONRY_GRAPH);
    }
    @Test void noGraphDefaultBindingOrImplicitLegacyFlag(){
        var e=new MockEnvironment().withProperty("ADOPS_CANONRY_ENABLED","true").withProperty("ADOPS_CANONRY_WORKER_ENABLED","true").withProperty("ADOPS_CANONRY_EGRESS_APPROVED","true");
        e.setActiveProfiles("test");var gate=new CanonryGraphGate(e);assertTrue(gate.workerBinding().isEmpty());assertTrue(gate.blockers(UUID.randomUUID(),UUID.randomUUID()).contains("CANONRY_GRAPH_DISABLED"));
    }
}
