package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static ru.adops.app.LighthouseDeliveryProblem.Code.*;

class LighthouseDeliveryImportServiceTest {
    private static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID();
    private static final String ACTOR="synthetic-owner",KEY="synthetic-key-123456";
    private final LighthouseDeliveryImportRepository repo=mock(LighthouseDeliveryImportRepository.class);
    private final LighthouseDeliveryImportService service=new LighthouseDeliveryImportService(repo);
    @Test void ownerBeforePreviewOrConfirmationBodyReads()throws Exception{
        var request=spy(body("{}"));
        when(repo.currentForPreview(W,P,ACTOR)).thenThrow(new LighthouseDeliveryImportRepository.Problem(403,"WORKSPACE_ACCESS_DENIED"));
        doThrow(new LighthouseDeliveryImportRepository.Problem(404,"PROJECT_NOT_FOUND")).when(repo).authorizeOwner(W,P,ACTOR);
        assertThrows(LighthouseDeliveryImportRepository.Problem.class,()->service.preview(W,P,ACTOR,request));
        assertThrows(LighthouseDeliveryImportRepository.Problem.class,()->service.confirm(W,P,ACTOR,KEY,request));
        verify(request,never()).getInputStream();
    }
    @Test void strictConfirmAndKeyBeforeBody()throws Exception{
        var request=spy(body("{}"));
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->service.confirm(W,P,ACTOR,"invalid,header",request));
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->service.confirm(W,P,ACTOR,null,request));
        verify(request,never()).getInputStream();
        String id=UUID.randomUUID().toString(),hash="a".repeat(64);
        reject(INVALID_LIGHTHOUSE_DELIVERY_CONFIRMATION,()->service.confirm(W,P,ACTOR,KEY,body("{\"previewId\":\""+id+"\",\"previewHash\":\""+hash+"\",\"confirmImport\":false}")));
        service.confirm(W,P,ACTOR,KEY,body("{\"previewId\":\""+id+"\",\"previewHash\":\""+hash+"\",\"confirmImport\":true}"));
        verify(repo).confirm(W,P,ACTOR,UUID.fromString(id),hash,KEY);
        verify(repo,never()).currentForPreview(W,P,ACTOR);
    }
    @Test void strictObservedHeadersAndUtf8AndBounds(){
        var chunked=body("{}");chunked.addHeader("Transfer-Encoding","chunked");
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->LighthouseDeliveryUploadBody.read(chunked,4096));
        var identity=body("{}");identity.addHeader("Content-Encoding","identity");
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->LighthouseDeliveryUploadBody.read(identity,4096));
        var duplicate=framed("{}","Content-Type","application/json","application/json");
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->LighthouseDeliveryUploadBody.read(duplicate,4096));
        var cl=framed("{}","Content-Length","03");
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->LighthouseDeliveryUploadBody.read(cl,4096));
        var mismatch=framed("{}","Content-Length","3");
        reject(INVALID_LIGHTHOUSE_DELIVERY_HEADERS,()->LighthouseDeliveryUploadBody.read(mismatch,4096));
        var wrongMedia=body("{}");wrongMedia.setContentType("application/xml");
        reject(LIGHTHOUSE_DELIVERY_MEDIA_UNSUPPORTED,()->LighthouseDeliveryUploadBody.read(wrongMedia,4096));
        var allowed=framed("{}","Content-Length","2");
        assertEquals(0,LighthouseDeliveryUploadBody.read(allowed,4096).size());
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("{\"x\":1,\"x\":2}"),4096));
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("{}{}"),4096));
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("\ufeff{}"),4096));
        var invalid=body("{}");invalid.setContent(new byte[]{(byte)0xc0,(byte)0xaf});
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(invalid,4096));
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("{\"x\":\"\\uD800\"}"),4096));
        reject(LIGHTHOUSE_DELIVERY_FILE_LIMIT,()->LighthouseDeliveryUploadBody.read(body(" ".repeat(4097)),4096));
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("{\"x\":\"a".concat("a".repeat(128)).concat("\"}")),4096));
        reject(INVALID_LIGHTHOUSE_DELIVERY_FORMAT,()->LighthouseDeliveryUploadBody.read(body("{\"nested\":{\"x\":\""+ "x".repeat(129)+"\"}}"),4096));
        reject(LIGHTHOUSE_DELIVERY_FILE_LIMIT,()->LighthouseDeliveryUploadBody.read(body("{\"fileBase64\":\""+ "A".repeat(174765)+"\"}"),185000));
    }
    @Test void metadataBeforeDecoding(){
        when(repo.currentForPreview(W,P,ACTOR)).thenReturn(new LighthouseDeliveryImportRepository.ProjectConfig(C,"https://example.com",Instant.now()));
        String input="{\"configVersionId\":\""+C+"\",\"catalogVersionId\":\"2026-12-23-v1\",\"fileBase64\":\"!invalid\",\"alreadyHeldNativeReport\":true,\"authorizedProjectScope\":false,\"noPersonalSecretsOrRestrictedData\":true,\"acknowledgeUnverifiedAndNoCoverage\":true}";
        reject(INVALID_LIGHTHOUSE_DELIVERY_CONFIRMATION,()->service.preview(W,P,ACTOR,body(input)));
        reject(LIGHTHOUSE_DELIVERY_CONFIG_STALE,()->service.preview(W,P,ACTOR,body(input.replace(C.toString(),UUID.randomUUID().toString()))));
        verify(repo,never()).preview(any(),any(),any(),any(),any(),any());
    }
    private static MockHttpServletRequest framed(String content,String header,String... values){
        var r=new MockHttpServletRequest(){
            @Override public java.util.Enumeration<String> getHeaders(String name){
                return name.equalsIgnoreCase(header)?java.util.Collections.enumeration(java.util.List.of(values)):super.getHeaders(name);
            }
        };
        r.setMethod("POST");r.setContentType("application/json");r.setContent(content.getBytes(StandardCharsets.UTF_8));return r;
    }
    private static MockHttpServletRequest body(String content){
        var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");
        r.setContent(content.getBytes(StandardCharsets.UTF_8));return r;
    }
    private static void reject(LighthouseDeliveryProblem.Code expected,Runnable action){
        assertEquals(expected,assertThrows(LighthouseDeliveryProblem.class,action::run).code());
    }
}
