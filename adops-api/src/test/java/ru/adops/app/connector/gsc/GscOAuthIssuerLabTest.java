package ru.adops.app.connector.gsc;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class GscOAuthIssuerLabTest {
    @TempDir Path temp;
    private static final Instant NOW=Instant.parse("2026-03-01T10:00:00Z");
    private static final URI CALLBACK=URI.create("https://127.0.0.1:9443/oauth/gsc/callback");
    private static final String PROPERTY="sc-domain:example.test";
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final class MutableClock extends Clock{
        Instant t=NOW;
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return t;}
    }
    private static GscOAuthSafety.AuthorizeMaterial material(){
        return GscOAuthSafety.issue(new GscOAuthSafety.StateBinding(new GscOAuthSafety.Binding(UUID.randomUUID(),UUID.randomUUID(),
            UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),"b".repeat(64)),"oidc:"+"c".repeat(64),"d".repeat(64)),NOW);
    }
    private static String text(GscOAuthSafety.Secret secret){byte[] b=secret.copy();try{return new String(b,StandardCharsets.US_ASCII);}finally{Arrays.fill(b,(byte)0);}}
    private static HttpResponse<String> send(HttpClient c,HttpRequest r)throws Exception{return c.send(r,HttpResponse.BodyHandlers.ofString());}
    private static Map<String,String> callback(HttpResponse<String> response){
        assertEquals(303,response.statusCode());URI uri=URI.create(response.headers().firstValue("location").orElseThrow());
        assertEquals(CALLBACK.getHost(),uri.getHost());assertEquals(CALLBACK.getPath(),uri.getPath());assertEquals(CALLBACK.getPort(),uri.getPort());
        var m=new HashMap<String,String>();for(String part:uri.getRawQuery().split("&")){String[] a=part.split("=",2);m.put(a[0],URLDecoder.decode(a[1],StandardCharsets.UTF_8));}return m;
    }
    private static String authorize(GscOAuthIssuerLab lab,HttpClient c,GscOAuthSafety.AuthorizeMaterial a)throws Exception{
        var q=callback(send(c,HttpRequest.newBuilder(lab.authorizeUri(text(a.state()),a.challenge())).GET().build()));
        assertEquals(text(a.state()),q.get("state"));assertEquals(Set.of("state","code"),q.keySet());return q.get("code");
    }
    private static String token(HttpResponse<String> r,String key)throws Exception{assertEquals(200,r.statusCode());return JSON.readTree(r.body()).get(key).textValue();}
    @Test void fullSyntheticRoundTripAndOneUseRotation()throws Exception{
        var clock=new MutableClock();
        try(var lab=new GscOAuthIssuerLab(temp,CALLBACK,PROPERTY,clock);var c=lab.client();var a=material()){
            String code=authorize(lab,c,a);
            HttpResponse<String> r=send(c,lab.codeRequest(code,text(a.verifier())));
            assertEquals(200,r.statusCode());try(var parsed=GscOAuthSafety.parseTokenResponse(r.body().getBytes(StandardCharsets.UTF_8),GscOAuthSafety.Exchange.NEW_GRANT,NOW)){
                String access=text(parsed.access()),refresh=text(parsed.refresh().orElseThrow());
                var property=send(c,lab.propertyRequest(access));
                assertEquals(200,property.statusCode());assertEquals(PROPERTY,JSON.readTree(property.body()).get("siteUrl").textValue());
                assertEquals("siteOwner",JSON.readTree(property.body()).get("permissionLevel").textValue());
                assertEquals(400,send(c,lab.codeRequest(code,text(a.verifier()))).statusCode());
                lab.tokenMode(GscOAuthIssuerLab.TokenMode.ROTATE_REFRESH);
                var rotated=send(c,lab.refreshRequest(refresh));String next=token(rotated,"refresh_token");assertNotEquals(refresh,next);
                assertEquals(400,send(c,lab.refreshRequest(refresh)).statusCode());
                assertEquals(200,send(c,lab.refreshRequest(next)).statusCode());
                clock.t=NOW.plusSeconds(3600);
                assertEquals(401,send(c,lab.propertyRequest(access)).statusCode());
            }
            assertEquals(1,lab.authCalls());assertEquals(5,lab.tokenCalls());assertEquals(2,lab.propertyCalls());
        }
    }
    @Test void denyConsentExpiryPkceWrongAndConcurrentReplay()throws Exception{
        var clock=new MutableClock();
        try(var lab=new GscOAuthIssuerLab(temp,CALLBACK,PROPERTY,clock);var c=lab.client();var a=material();var b=material()){
            lab.consent(GscOAuthIssuerLab.Consent.DENY);
            var q=callback(send(c,HttpRequest.newBuilder(lab.authorizeUri(text(a.state()),a.challenge())).GET().build()));
            assertEquals("access_denied",q.get("error"));assertEquals(Set.of("state","error"),q.keySet());assertEquals(0,lab.tokenCalls());
            lab.consent(GscOAuthIssuerLab.Consent.ALLOW);
            String expired=authorize(lab,c,a);clock.t=NOW.plusSeconds(120);
            assertEquals(400,send(c,lab.codeRequest(expired,text(a.verifier()))).statusCode());
            String wrong=authorize(lab,c,a);
            assertEquals(400,send(c,lab.codeRequest(wrong,text(b.verifier()))).statusCode());
            assertEquals(400,send(c,lab.codeRequest(wrong,text(a.verifier()))).statusCode());
            String once=authorize(lab,c,a);
            var f1=c.sendAsync(lab.codeRequest(once,text(a.verifier())),HttpResponse.BodyHandlers.discarding());
            var f2=c.sendAsync(lab.codeRequest(once,text(a.verifier())),HttpResponse.BodyHandlers.discarding());
            assertEquals(Set.of(200,400),Set.of(f1.get().statusCode(),f2.get().statusCode()));
        }
    }
    @Test void exactScopeAndBadProviderModesNoFollow()throws Exception{
        try(var lab=new GscOAuthIssuerLab(temp,CALLBACK,PROPERTY,new MutableClock());var c=lab.client();var a=material()){
            URI normal=lab.authorizeUri(text(a.state()),a.challenge());
            URI broader=URI.create(normal+"&scope=openid");
            assertEquals(400,send(c,HttpRequest.newBuilder(broader).GET().build()).statusCode());
            URI extra=URI.create(normal+"&prompt=consent");
            assertEquals(400,send(c,HttpRequest.newBuilder(extra).GET().build()).statusCode());
            for(var mode:List.of(GscOAuthIssuerLab.TokenMode.BROAD_SCOPE,GscOAuthIssuerLab.TokenMode.MISSING_SCOPE,GscOAuthIssuerLab.TokenMode.MISSING_REFRESH,GscOAuthIssuerLab.TokenMode.EXPIRED)){
                lab.tokenMode(mode);String code=authorize(lab,c,a);
                var r=send(c,lab.codeRequest(code,text(a.verifier())));assertEquals(200,r.statusCode());
                assertThrows(GscOAuthSafety.Rejected.class,()->GscOAuthSafety.parseTokenResponse(r.body().getBytes(StandardCharsets.UTF_8),GscOAuthSafety.Exchange.NEW_GRANT,NOW));
            }
            lab.tokenMode(GscOAuthIssuerLab.TokenMode.REDIRECT);String code=authorize(lab,c,a);
            int before=lab.tokenCalls();assertEquals(302,send(c,lab.codeRequest(code,text(a.verifier()))).statusCode());assertEquals(before+1,lab.tokenCalls());
            lab.tokenMode(GscOAuthIssuerLab.TokenMode.NORMAL);String access=token(send(c,lab.codeRequest(authorize(lab,c,a),text(a.verifier()))),"access_token");
            lab.propertyMode(GscOAuthIssuerLab.PropertyMode.WRONG_PROPERTY);assertNotEquals(PROPERTY,token(send(c,lab.propertyRequest(access)),"siteUrl"));
            lab.propertyMode(GscOAuthIssuerLab.PropertyMode.DENIED);assertEquals(403,send(c,lab.propertyRequest(access)).statusCode());
            lab.propertyMode(GscOAuthIssuerLab.PropertyMode.UNVERIFIED);assertEquals("siteUnverifiedUser",token(send(c,lab.propertyRequest(access)),"permissionLevel"));
            lab.propertyMode(GscOAuthIssuerLab.PropertyMode.REDIRECT);int prior=lab.propertyCalls();
            assertEquals(302,send(c,lab.propertyRequest(access)).statusCode());assertEquals(prior+1,lab.propertyCalls());
        }
    }
}