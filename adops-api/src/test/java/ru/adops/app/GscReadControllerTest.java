package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GscReadControllerTest {
    private static MockHttpServletRequest request(String body){
        var req=new MockHttpServletRequest();req.setMethod("POST");req.setContentType("application/json");req.setContent(body.getBytes(StandardCharsets.UTF_8));return req;
    }
    private static String preview(UUID cfg,UUID scope,UUID grant){
        return "{\"configVersionId\":\""+cfg+"\",\"scopeVersionId\":\""+scope+"\",\"scopeSha256\":\""+"a".repeat(64)+"\",\"grantId\":\""+grant+
            "\",\"grantGeneration\":1,\"propertySha256\":\""+"b".repeat(64)+"\",\"grantBindingRevision\":\""+"c".repeat(64)+
            "\",\"readBindingRevision\":\""+"d".repeat(64)+"\",\"inspectionTargetOrdinals\":[2,1],\"includeSitemapList\":false,\"sitemapDetailTargetOrdinals\":[]}";
    }
    @Test void strictMalformedOrUnapprovedInputNeverReachesPreview(){
        var s=mock(GscReadService.class);var c=new GscReadController(s);UUID ws=UUID.randomUUID(),p=UUID.randomUUID();var auth=mock(org.springframework.security.core.Authentication.class);
        String valid=preview(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID());
        for(String invalid:List.of(valid.replace("\"grantGeneration\":1","\"grantGeneration\":1,\"grantGeneration\":2"),valid+"{}",valid.replace("[2,1]","[2,2]"),
            valid.replace("false","\"false\""),valid.replace("[2,1]","[101]"),valid.replace("[2,1]","[]"),valid.substring(0,valid.length()-1)+",\"rawUrl\":\"https://unsafe.example/\"}"," ".repeat(16384)+valid)){
            assertThrows(PlanOnlyProblem.class,()->c.preview(ws.toString(),p,auth,request(invalid)));
        }
        var query=request(valid);query.setQueryString("url=unsafe");assertThrows(PlanOnlyProblem.class,()->c.preview(ws.toString(),p,auth,query));
        verify(s,never()).preview(any(),any(),any(),any());
        c.preview(ws.toString(),p,auth,request(valid));verify(s).preview(eq(ws),eq(p),eq(auth),argThat(x->x.inspectionTargetOrdinals().equals(List.of(2,1))));
    }
    @Test void explicitConfirmAndExactlyOneCanonicalIdempotencyHeader(){
        var s=mock(GscReadService.class);var c=new GscReadController(s);UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),plan=UUID.randomUUID();var auth=mock(org.springframework.security.core.Authentication.class);
        String valid="{\"planId\":\""+plan+"\",\"planSha256\":\""+"a".repeat(64)+"\",\"confirmReadExistingFixture\":true}";
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,request(valid)));
        var duplicate=request(valid);duplicate.addHeader("Idempotency-Key","fixture-idempotency-key1");duplicate.addHeader("Idempotency-Key","fixture-idempotency-key2");
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,duplicate));
        var falseConfirm=request(valid.replace("true","false"));falseConfirm.addHeader("Idempotency-Key","fixture-idempotency-key1");
        assertThrows(PlanOnlyProblem.class,()->c.register(ws.toString(),p,auth,falseConfirm));
        verify(s,never()).register(any(),any(),any(),any(),anyString(),anyString());
        var req=request(valid);req.addHeader("Idempotency-Key","fixture-idempotency-key1");
        assertEquals(202,c.register(ws.toString(),p,auth,req).getStatusCode().value());verify(s).register(ws,p,auth,plan,"a".repeat(64),"fixture-idempotency-key1");
    }
    @Test void devPrincipalMayReadMetadataButCannotMutate(){
        var auth=new UsernamePasswordAuthenticationToken("dev","synthetic",List.of());
        assertEquals("dev",GscReadService.principal(auth,false));assertThrows(PlanOnlyProblem.class,()->GscReadService.principal(auth,true));
    }
}
