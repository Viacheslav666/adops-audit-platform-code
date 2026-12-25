package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** MVC routing/JSON/status contract with repository double. Actual authorization/SQL and CSRF require integration fixture. */
class ElmoGeoSampleRoutesTest {
    @Test void routeContractSafeRejectionsAndHistoricalRead(){
        var repo=mock(ElmoGeoSampleRepository.class);var descriptor=mock(ElmoGeoSampleBinding.class);
        var mvc=MockMvcBuilders.standaloneSetup(new ElmoGeoSampleController(new ElmoGeoSampleService(repo,descriptor)))
            .setControllerAdvice(new ElmoGeoSampleAdvice()).build();
        var owner=new UsernamePasswordAuthenticationToken("owner","ignored",AuthorityUtils.createAuthorityList("ROLE_OWNER"));
        var viewer=new UsernamePasswordAuthenticationToken("viewer","ignored",AuthorityUtils.createAuthorityList("ROLE_VIEWER"));
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),plan=UUID.randomUUID();String base="/api/v1/projects/"+p,header="X-Workspace-Id";
        var json=new ObjectMapper();
        var history=json.createObjectNode();history.putArray("items");history.put("total",0);
        when(repo.history(ws,p,"viewer")).thenReturn(history);
        // Current member can view history despite unavailable descriptor.
        try{
            mvc.perform(get(base+"/geo-samples").header(header,ws.toString()).principal(viewer))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.total").value(0));
            mvc.perform(get(base+"/geo-samples?unexpected=true").header(header,ws.toString()).principal(viewer))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_GEO_SAMPLE_REQUEST"));
            doThrow(PlanOnlyProblem.denied()).when(repo).requireOwner(ws,p,"viewer");
            mvc.perform(post(base+"/geo-sample-plans").header(header,ws.toString()).principal(viewer)
                .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
            verify(repo,never()).createPlan(any(),any(),anyString(),any(),any());
            var summary=json.createObjectNode().put("sampleId",UUID.randomUUID().toString());
            when(repo.register(ws,p,"owner",plan,"a".repeat(64),"fixture-register-key-001",null)).thenReturn(summary);
            String register="{\"planId\":\""+plan+"\",\"planSha256\":\""+"a".repeat(64)+"\",\"confirmStoredGeoSample\":true}";
            for(int i=0;i<2;i++)mvc.perform(post(base+"/geo-samples").header(header,ws.toString()).principal(owner).header("Idempotency-Key","fixture-register-key-001")
                .contentType(MediaType.APPLICATION_JSON).content(register))
                .andExpect(status().isOk()).andExpect(content().json(summary.toString()));
            verify(repo,times(2)).register(ws,p,"owner",plan,"a".repeat(64),"fixture-register-key-001",null);
        }catch(Exception e){throw new AssertionError(e);}
    }
}
