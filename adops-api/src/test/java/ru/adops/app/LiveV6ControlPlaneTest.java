package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveV6ControlPlaneTest {
    private static MockHttpServletRequest request(String body){
        var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(body.getBytes(StandardCharsets.UTF_8));return r;
    }
    private static String body(){return """
        {"policies":[],"staticPolicies":[],"contentPolicies":[],"structurePolicies":[],"aiRobotsPolicy":{
         "ownerDecisionVersion":"p1","ownerDeclaredAt":"2026-12-23T09:00:00Z","confirmOwnerPolicy":true,"cells":[],"separationPairs":[]}}
        """;}
    @Test void v6RawDecoderRejectsDuplicateNestedTrailingUnknownAndOversize(){
        String b=body();
        for(String invalid:List.of(b.replace("\"confirmOwnerPolicy\":true","\"confirmOwnerPolicy\":true,\"confirmOwnerPolicy\":false"),b+"{}",b.replace("\"policies\":[]","\"policies\":[],\"policies\":[]"),
            b.replace("\"policies\":[]","\"unknown\":[]"),"\uFEFF"+b," ".repeat(131072)+b))
            assertThrows(PlanOnlyProblem.class,()->LiveController.parseV6(request(invalid)));
        var q=request(b);q.setQueryString("other=1");assertThrows(PlanOnlyProblem.class,()->LiveController.parseV6(q));
        var parsed=LiveController.parseV6(request(b));assertTrue(parsed.policies().isArray());assertEquals("p1",parsed.aiRobotsPolicy().path("ownerDecisionVersion").asText());
        // Parser accepts only shape; compiler independently rejects empty/new or bogus owner cells.
    }
    @Test void v6DefaultOffAndDistinctControlledDescriptor(){
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID();
        var e=new MockEnvironment();e.setActiveProfiles("test");var gate=new LivePilotGate(e);
        assertFalse(gate.v6Available(ws));assertFalse(gate.v6Available(ws,p,"owner"));assertTrue(gate.v6Projects().isEmpty());
        String dns="a".repeat(64);assertNotEquals(LivePilotGate.v5Descriptor(dns),LivePilotGate.v6Descriptor(dns));
        assertEquals(PilotAuthorization.sha(String.join("\n","live-http-policy-v6",dns,ru.adops.domain.audit.AcquiredAuditEvaluator.REVISION,
            ru.adops.domain.audit.StaticHtmlEvidence.REVISION,ru.adops.domain.audit.StaticContentEvidence.REVISION,ru.adops.domain.audit.StaticStructureEvidence.REVISION,
            LiveV6Policy.EVIDENCE_REVISION,LiveV6Policy.REVISION,"approved-targets-v1")),LivePilotGate.v6Descriptor(dns));
        var plain=new MockEnvironment().withProperty("ADOPS_LIVE_V6_ENABLED","true")
            .withProperty("ADOPS_STAGING_WORKSPACE_IDS",ws.toString()).withProperty("ADOPS_OIDC_ISSUER_URI","https://issuer.example.com")
            .withProperty("ADOPS_OIDC_CLIENT_ID","fixture-client").withProperty("ADOPS_OIDC_CLIENT_SECRET","fixture-secret").withProperty("ADOPS_PUBLIC_BASE_URL","https://app.example.com")
            .withProperty("spring.datasource.username","adops_runtime").withProperty("spring.flyway.enabled","false");
        plain.setActiveProfiles("staging");assertThrows(IllegalStateException.class,()->new AdopsRuntimeMode(plain));
    }
    @Test void oldEvidenceDtoDoesNotEmitNewNullableFactField()throws Exception{
        var json=new ObjectMapper().findAndRegisterModules();Instant at=Instant.parse("2026-12-23T09:00:00Z");
        var old=new LiveModels.Evidence(UUID.randomUUID(),"M-26","HTTP",at,at,"a".repeat(64),"JSON",42,"acquired-audit-v1",List.of("M-26"));
        var n=json.valueToTree(old);assertFalse(n.has("aiRobotsFacts"));assertFalse(n.has("staticFacts"));assertFalse(n.has("contentFacts"));assertFalse(n.has("structureFacts"));
        var facts=new LiveModels.AiRobotsFacts(1,0,UUID.randomUUID(),UUID.randomUUID(),"b".repeat(64),"a".repeat(64),42,200,true,true,"c".repeat(64),"p1",at,"OWNER_DECLARED_POLICY",false,
            json.readTree("{\"bodyState\":\"READY_200_UTF8_TEXT\",\"cells\":[],\"pairs\":[]}"));
        var v6=new LiveModels.Evidence(UUID.randomUUID(),"M-61","HTTP_AI_ROBOTS_DECLARATION",at,at,"d".repeat(64),"JSON",42,LiveV6Policy.EVIDENCE_REVISION,List.of("M-61"),null,null,null,facts);
        var typed=json.valueToTree(v6).path("aiRobotsFacts");assertTrue(typed.isObject());assertFalse(typed.has("targetUrl"));assertFalse(typed.path("authorizesMetricPass").asBoolean());
    }
}
