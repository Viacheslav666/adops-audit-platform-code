package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class LiveGateTest {
    @Test void defaultDisabledAndUnpolledWorkspaceFailClosed(){
        var ws=PlanOnlyService.workspaceFor("owner");
        var env=new MockEnvironment();env.setActiveProfiles("test");
        var off=new LivePilotGate(env);assertFalse(off.proofAvailable(ws));assertFalse(off.liveAvailable(ws));
        env.withProperty("ADOPS_REAL_PROOF_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_ENABLED","true")
            .withProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED","true").withProperty("ADOPS_LIVE_EGRESS_APPROVED","true")
            .withProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",ws.toString());
        assertFalse(new LivePilotGate(env).liveAvailable(ws)); // no controlled resolver config
        env.withProperty("ADOPS_CONTROLLED_DNS_PIN","8.8.8.8").withProperty("ADOPS_CONTROLLED_DNS_TLS_HOST","dns.google")
            .withProperty("ADOPS_CONTROLLED_DNS_ID","test-config").withProperty("ADOPS_CONTROLLED_DNS_REVISION","test-v1")
            .withProperty("ADOPS_DEV_USERNAME","other").withProperty("ADOPS_DEV_ROLE","OWNER");
        // Construct TLS contexts only; no target or DNS contacted.
        var unpolled=new LivePilotGate(env);assertFalse(unpolled.liveAvailable(ws));assertTrue(unpolled.blockers(ws).contains("LIVE_WORKSPACE_NOT_POLLED"));
        env.withProperty("ADOPS_DEV_USERNAME","owner");assertTrue(new LivePilotGate(env).liveAvailable(ws));
        env.withProperty("ADOPS_DEV_ROLE","VIEWER");assertFalse(new LivePilotGate(env).liveAvailable(ws));
        env.setActiveProfiles("prod");assertThrows(IllegalStateException.class,()->new LivePilotGate(env));
    }
}
