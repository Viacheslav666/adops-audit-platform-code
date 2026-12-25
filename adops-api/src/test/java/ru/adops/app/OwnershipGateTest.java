package ru.adops.app;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import static org.junit.jupiter.api.Assertions.*;

class OwnershipGateTest {
    @Test void realProofDefaultOffAndMixedProfilesRejected(){
        var env=new MockEnvironment();env.setActiveProfiles("test");
        assertFalse(new OwnershipVerificationGate(env).enabled());assertTrue(new OwnershipVerificationGate(env).testOnlyFixtureEnabled());
        env.withProperty("ADOPS_REAL_PROOF_ENABLED","true");env.setActiveProfiles("dev","prod");
        assertThrows(IllegalStateException.class,()->new OwnershipVerificationGate(env));
        env.setActiveProfiles("dev");assertFalse(new OwnershipVerificationGate(env).testOnlyFixtureEnabled());
    }
    @Test void unknownProofReceiptQuotaOrModeFieldsRejectedEvenLenientJson()throws Exception{
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertNotNull(json.readValue("{}",OwnershipModels.EmptyRequest.class));
        assertThrows(Exception.class,()->json.readValue("{\"source\":\"CONTROLLED_DNS_TXT\"}",OwnershipModels.EmptyRequest.class));
        assertThrows(Exception.class,()->json.readValue("{\"scopeVersionId\":null,\"configVersionId\":null,\"ruleIds\":[],\"mode\":\"LIVE\"}",OwnershipModels.CreateDraft.class));
        assertThrows(Exception.class,()->json.readValue("{\"scopeVersionId\":null,\"configVersionId\":null,\"ruleIds\":[],\"proofId\":null}",OwnershipModels.CreateDraft.class));
    }
}
