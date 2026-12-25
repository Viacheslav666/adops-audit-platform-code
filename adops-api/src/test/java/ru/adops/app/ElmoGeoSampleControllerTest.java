package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ElmoGeoSampleControllerTest {
    private static MockHttpServletRequest request(String body){
        var req=new MockHttpServletRequest();req.setMethod("POST");req.setContentType("application/json");req.setContent(body.getBytes(StandardCharsets.UTF_8));return req;
    }
    private static String body(UUID config,UUID connector,UUID prompt,UUID selected){
        return "{\"configVersionId\":\""+config+"\",\"connectorId\":\""+connector+"\",\"bindingRevision\":\""+"a".repeat(64)+
            "\",\"windowStart\":\"2026-10-01T00:00:00Z\",\"windowEnd\":\"2026-10-02T00:00:00Z\",\"declarations\":{\"expectedPromptId\":\""+prompt+
            "\",\"declaredPromptTextSha256\":null,\"declaredLanguage\":null,\"declaredBrandDictionarySha256\":null},\"cells\":[{\"key\":{\"model\":\"chatgpt\",\"provider\":\"openai-api\",\"country\":null,\"webSearchEnabled\":false},\"expectedCount\":2,\"selectedImportIds\":[\""+selected+"\"]}]}";
    }
    @Test void strictSelectionShapeAndCountRejectBeforeRepository(){
        var s=mock(ElmoGeoSampleService.class);var c=new ElmoGeoSampleController(s);
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID(),cn=UUID.randomUUID(),pr=UUID.randomUUID(),id=UUID.randomUUID();var auth=mock(Authentication.class);
        String valid=body(cfg,cn,pr,id);
        String cell=valid.substring(valid.indexOf("{\"key\""),valid.length()-2);
        for(String invalid:List.of(
            valid.replace("\"expectedCount\":2","\"expectedCount\":2,\"expectedCount\":3"),
            valid+"{}",valid.replace("\"country\":null","\"country\":\"UNKNOWN\""),
            valid.replace("\"provider\":\"openai-api\"","\"provider\":\"stub\""),
            valid.replace("\"expectedCount\":2","\"expectedCount\":61"),
            valid.replace("\"expectedCount\":2","\"expectedCount\":2.0"),
            valid.replace("\"webSearchEnabled\":false","\"webSearchEnabled\":\"false\""),
            valid.replace("\"declaredLanguage\":null","\"declaredLanguage\":\"EN\""),
            valid.replace("\"declaredLanguage\":null","\"declaredLanguage\":null,\"verified\":true"),
            valid.replace("\"windowEnd\":\"2026-10-02T00:00:00Z\"","\"windowEnd\":\"2026-10-01T00:00:00Z\""),
            valid.replace("2026-10-02T00:00:00Z","2026-10-02T00:00:00.1234567Z"),
            valid.replace("2026-10-02T00:00:00Z","2026-10-02T24:00:00Z"),
            valid.replace("2026-10-02T00:00:00Z","2026-10-02T00:00:00+00:00"),
            valid.replace("[\""+id+"\"]","[\""+id+"\",\""+id+"\"]"),
            valid.substring(0,valid.length()-2)+","+cell+"]}",
            valid.substring(0,valid.length()-1)+",\"rawAnswer\":\"not allowed\"}"," ".repeat(16384)+valid)){
            assertThrows(PlanOnlyProblem.class,()->c.preview(ws.toString(),p,auth,request(invalid)),invalid.length()<1000?invalid:"oversize");
        }
        var query=request(valid);query.setQueryString("url=unsafe");assertThrows(PlanOnlyProblem.class,()->c.preview(ws.toString(),p,auth,query));
        verify(s,never()).preview(any(),any(),any(),any());
        var reply=c.preview(ws.toString(),p,auth,request(valid));assertEquals(200,reply.getStatusCode().value());assertEquals("no-store",reply.getHeaders().getFirst("Cache-Control"));
        verify(s).preview(eq(ws),eq(p),eq(auth),argThat(x->x.configVersionId().equals(cfg)&&x.cells().getFirst().key().country()==null&&x.cells().getFirst().selectedImportIds().equals(List.of(id))));
    }
    @Test void ownerCheckPrecedesBodyAndRegisterRequiresExplicitConsentAndSingleKey(){
        var s=mock(ElmoGeoSampleService.class);var c=new ElmoGeoSampleController(s);
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),plan=UUID.randomUUID();var auth=mock(Authentication.class);
        String valid="{\"planId\":\""+plan+"\",\"planSha256\":\""+"a".repeat(64)+"\",\"confirmStoredGeoSample\":true}";
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,request(valid)));
        var dup=request(valid);dup.addHeader("Idempotency-Key","fixture-idempotency-key1");dup.addHeader("Idempotency-Key","fixture-idempotency-key2");
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,dup));
        var notConfirmed=request(valid.replace("true","false"));notConfirmed.addHeader("Idempotency-Key","fixture-idempotency-key1");
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,notConfirmed));verify(s,never()).register(any(),any(),any(),any(),anyString(),anyString());
        var yes=request(valid);yes.addHeader("Idempotency-Key","fixture-idempotency-key1");assertEquals(200,c.register(ws.toString(),p,auth,yes).getStatusCode().value());
        verify(s).register(ws,p,auth,plan,"a".repeat(64),"fixture-idempotency-key1");
        doThrow(new PlanOnlyProblem(org.springframework.http.HttpStatus.FORBIDDEN,"OWNER_REQUIRED","Rejected")).when(s).requireOwner(ws,p,auth);
        var denied=assertThrows(PlanOnlyProblem.class,()->c.preview(ws.toString(),p,auth,request("{")));
        assertEquals("OWNER_REQUIRED",denied.code);verify(s,never()).preview(any(),any(),any(),any());
    }
    @Test void candidatePageDisallowsUnknownDuplicateAndOversizeParameters(){
        var s=mock(ElmoGeoSampleService.class);var c=new ElmoGeoSampleController(s);UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),after=UUID.randomUUID();var auth=mock(Authentication.class);
        for(String key:List.of("providerRunId","raw","url")){
            var r=new MockHttpServletRequest();r.addParameter(key,"x");assertThrows(PlanOnlyProblem.class,()->c.candidates(ws.toString(),p,auth,r));
        }
        var r=new MockHttpServletRequest();r.addParameter("limit","100","1");assertThrows(PlanOnlyProblem.class,()->c.candidates(ws.toString(),p,auth,r));
        var oversize=new MockHttpServletRequest();oversize.addParameter("limit","101");assertThrows(PlanOnlyProblem.class,()->c.candidates(ws.toString(),p,auth,oversize));
        verify(s,never()).candidates(any(),any(),any(),any(),anyInt());
        var ok=new MockHttpServletRequest();ok.addParameter("afterId",after.toString());ok.addParameter("limit","100");
        assertEquals(200,c.candidates(ws.toString(),p,auth,ok).getStatusCode().value());verify(s).candidates(ws,p,auth,after,100);
    }
}
