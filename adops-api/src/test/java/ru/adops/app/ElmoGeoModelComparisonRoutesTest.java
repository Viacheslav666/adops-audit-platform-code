package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ElmoGeoModelComparisonRoutesTest {
    @Test void exactQueryBodylessReadAndRejectBeforeService()throws Exception{
        var service=mock(ElmoGeoSampleService.class);var mvc=MockMvcBuilders.standaloneSetup(new ElmoGeoModelComparisonController(service)).setControllerAdvice(new ElmoGeoModelComparisonAdvice()).build();
        var ws=UUID.fromString("00000000-0000-0000-0000-000000000001");var p=UUID.fromString("00000000-0000-0000-0000-000000000002");var sample=UUID.fromString("00000000-0000-0000-0000-000000000003");
        String path="/api/v1/projects/"+p+"/geo-samples/"+sample+"/model-comparison/v1";
        String q="leftModel=chatgpt&rightModel=claude&provider=searchapi&country=US&webSearchEnabled=true&utcDay=2026-01-02&metric=REPORTED_BRAND_MENTION";
        var auth=new UsernamePasswordAuthenticationToken("viewer","",java.util.List.of());
        var result=ElmoGeoModelComparison.derive(ws,p,sample,ElmoGeoModelComparison.query(q),ElmoGeoModelComparisonTest.original());
        when(service.compare(ws,p,auth,sample,ElmoGeoModelComparison.query(q))).thenReturn(result);
        mvc.perform(get(path+"?"+q).header("X-Workspace-Id",ws.toString()).principal(auth)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(content().json(result.toString(),true));
        verify(service).compare(ws,p,auth,sample,ElmoGeoModelComparison.query(q));
        for(String bad:new String[]{q+"&country=US",q.replace("country=US","country=UNKNOWN"),q.replace("webSearchEnabled=true","webSearchEnabled=True"),q.replace("leftModel=chatgpt","leftModel=claude")}){
            mvc.perform(get(path+"?"+bad).header("X-Workspace-Id",ws.toString()).principal(auth)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_GEO_COMPARISON_SELECTION")).andExpect(jsonPath("$.instance").value("/api/v1/geo-model-comparison/v1"));
        }
        mvc.perform(get(path+"?"+q).header("X-Workspace-Id",ws.toString()).principal(auth).content("x")).andExpect(status().isBadRequest());
        mvc.perform(get(path+"/?"+q).header("X-Workspace-Id",ws.toString()).principal(auth)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_GEO_COMPARISON_SELECTION")).andExpect(header().string("Cache-Control","no-store"));
        verifyNoMoreInteractions(service);
    }
}
