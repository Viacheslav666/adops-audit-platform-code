package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ScopeSetupGateTest {
    @Test void defaultDisabledAndExactWorkspaceAllowlist(){
        UUID ws=UUID.randomUUID();var env=new MockEnvironment();env.setActiveProfiles("test");
        assertFalse(new ScopeSetupGate(env).enabled(ws));
        env.withProperty("ADOPS_SCOPE_SETUP_ENABLED","true");
        assertFalse(new ScopeSetupGate(env).enabled(ws));
        env.withProperty("ADOPS_SCOPE_SETUP_WORKSPACE_IDS",ws.toString());
        assertTrue(new ScopeSetupGate(env).enabled(ws));
        assertFalse(new ScopeSetupGate(env).enabled(UUID.randomUUID()));
        env.setActiveProfiles("test","prod");assertThrows(IllegalStateException.class,()->new ScopeSetupGate(env));
        env.setActiveProfiles("prod");assertThrows(IllegalStateException.class,()->new ScopeSetupGate(env));
    }
    @Test void publicRequestsCannotSupplyProofOrQuotaOrStatusEvenWithLenientAppMapper()throws Exception{
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertEquals("example.test",json.readValue("{\"host\":\"example.test\"}",ScopeModels.CreateClaim.class).host());
        assertThrows(Exception.class,()->json.readValue("{\"host\":\"example.test\",\"status\":\"VERIFIED_FIXTURE\"}",ScopeModels.CreateClaim.class));
        assertThrows(Exception.class,()->json.readValue("{\"targets\":[],\"limits\":{\"maxRequests\":1000}}",ScopeModels.CreateScope.class));
        assertThrows(Exception.class,()->json.readValue("{\"targets\":[{\"url\":\"https://example.test/\",\"claimId\":\""+UUID.randomUUID()+"\",\"proofId\":null}]}",ScopeModels.CreateScope.class));
    }
}
