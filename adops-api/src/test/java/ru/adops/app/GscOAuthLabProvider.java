package ru.adops.app;

import ru.adops.app.connector.gsc.GscOAuthIssuerLab;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** TEST ONLY. Explicit injected loopback fixture; no @Component or production implementation. */
final class GscOAuthLabProvider implements GscOAuthFixtureProvider {
    private final GscOAuthIssuerLab lab;
    private final String exactPropertyId;
    GscOAuthLabProvider(GscOAuthIssuerLab lab,String exactPropertyId) {
        this.lab=Objects.requireNonNull(lab);
        this.exactPropertyId=Objects.requireNonNull(exactPropertyId);
        if(!lab.propertyId().equals(exactPropertyId))throw new IllegalArgumentException("Invalid fixture binding");
    }
    @Override public URI authorizationEndpoint(){return lab.authorizeEndpoint();}
    @Override public String clientId(){return lab.clientId();}
    @Override public byte[] exchange(String code,GscOAuthSafety.Secret verifier,URI redirectUri,Runnable beforeDial){
        if(!lab.callback().equals(redirectUri)||code==null||!code.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException("Invalid fixture token request");
        byte[] raw=verifier.copy();
        try{return request(lab.codeRequest(code,new String(raw,StandardCharsets.US_ASCII)),beforeDial);}
        finally{Arrays.fill(raw,(byte)0);}
    }
    @Override public byte[] property(String exactPropertyId,GscOAuthSafety.Secret accessToken,Runnable beforeDial){
        if(!this.exactPropertyId.equals(exactPropertyId))throw new IllegalArgumentException("Invalid fixture property request");
        byte[] raw=accessToken.copy();
        try{return request(lab.propertyRequest(new String(raw,StandardCharsets.US_ASCII)),beforeDial);}
        finally{Arrays.fill(raw,(byte)0);}
    }
    private byte[] request(HttpRequest request,Runnable beforeDial){
        Objects.requireNonNull(beforeDial);
        if(!request.uri().equals(lab.tokenEndpoint())&&!request.uri().equals(lab.propertyEndpoint()))
            throw new IllegalArgumentException("Invalid fixture endpoint");
        try(HttpClient client=lab.client()){
            beforeDial.run();
            var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
            try(var in=response.body()){
                if(response.statusCode()!=200||!"application/json".equals(response.headers().firstValue("Content-Type").orElse("")))
                    throw new IllegalStateException("Fixture provider rejected request");
                byte[] bytes=in.readNBytes(GscOAuthSafety.MAX_TOKEN_RESPONSE+1);
                if(bytes.length==0||bytes.length>GscOAuthSafety.MAX_TOKEN_RESPONSE){
                    Arrays.fill(bytes,(byte)0);throw new IllegalStateException("Fixture response bounds");
                }
                return bytes;
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("Fixture interrupted");}
        catch(IOException e){throw new IllegalStateException("Fixture I/O failure");}
    }
}
