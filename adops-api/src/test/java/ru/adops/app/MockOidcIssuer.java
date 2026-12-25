package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Literal loopback mock issuer; no external auth service, client or credentials. */
final class MockOidcIssuer implements AutoCloseable {
    static final String CLIENT="fixture-client",SECRET="fixture-client-secret-1234",OWNER="Case-Sensitive-Ё-owner",VIEWER="fixture-viewer",UNKNOWN="fixture-unknown";
    private record Grant(String subject,String nonce,String challenge,String redirect,String state,boolean wrongNonce,boolean wrongAudience){}
    private final HttpServer server;private final String issuer;private final RSAKey key;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();private final ObjectMapper json=new ObjectMapper();
    private final Map<String,Grant> grants=new ConcurrentHashMap<>();
    private volatile String nextSubject=OWNER;private volatile boolean wrongNonce,wrongAudience;
    final AtomicInteger tokenCalls=new AtomicInteger(),discoveryCalls=new AtomicInteger();
    MockOidcIssuer()throws Exception{
        var gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);var pair=gen.generateKeyPair();
        key=new RSAKey.Builder((RSAPublicKey)pair.getPublic()).privateKey((RSAPrivateKey)pair.getPrivate()).keyID("fixture-key").algorithm(JWSAlgorithm.RS256).build();
        server=HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),0),0);
        issuer="http://127.0.0.1:"+server.getAddress().getPort()+"/issuer";
        server.createContext("/",this::handle);server.setExecutor(exec);server.start();
    }
    String issuer(){return issuer;}
    void subject(String value){nextSubject=value;wrongNonce=false;wrongAudience=false;}
    void wrongNonce(){wrongNonce=true;}
    void wrongAudience(){wrongAudience=true;}
    private void handle(HttpExchange x){
        try{
            String path=x.getRequestURI().getPath();
            if(path.contains(".well-known")){discoveryCalls.incrementAndGet();send(x,200,Map.of("issuer",issuer,"authorization_endpoint",issuer+"/authorize","token_endpoint",issuer+"/token","jwks_uri",issuer+"/jwks",
                "response_types_supported",List.of("code"),"subject_types_supported",List.of("public"),"id_token_signing_alg_values_supported",List.of("RS256"),
                "scopes_supported",List.of("openid"),"token_endpoint_auth_methods_supported",List.of("client_secret_basic"),"code_challenge_methods_supported",List.of("S256")));return;}
            if(path.equals("/issuer/jwks")){send(x,200,new JWKSet(key.toPublicJWK()).toJSONObject());return;}
            if(path.equals("/issuer/authorize")&&x.getRequestMethod().equals("GET")){
                var q=form(x.getRequestURI().getRawQuery());String redirect=q.get("redirect_uri"),challenge=q.get("code_challenge");
                if(!CLIENT.equals(q.get("client_id"))||!"code".equals(q.get("response_type"))||!"S256".equals(q.get("code_challenge_method"))||
                    challenge==null||q.get("state")==null||q.get("nonce")==null||redirect==null||!redirect.matches("http://127\\.0\\.0\\.1:[0-9]+/login/oauth2/code/adops")){send(x,400,Map.of("error","invalid_request"));return;}
                String code=UUID.randomUUID().toString();grants.put(code,new Grant(nextSubject,q.get("nonce"),challenge,redirect,q.get("state"),wrongNonce,wrongAudience));
                x.getResponseHeaders().set("Location",redirect+"?code="+encode(code)+"&state="+encode(q.get("state")));x.sendResponseHeaders(302,-1);return;
            }
            if(path.equals("/issuer/token")&&x.getRequestMethod().equals("POST")){
                tokenCalls.incrementAndGet();String expected="Basic "+Base64.getEncoder().encodeToString((CLIENT+":"+SECRET).getBytes(StandardCharsets.UTF_8));
                if(!expected.equals(x.getRequestHeaders().getFirst("Authorization"))){send(x,401,Map.of("error","invalid_client"));return;}
                var q=form(new String(x.getRequestBody().readNBytes(8192),StandardCharsets.UTF_8));Grant grant=grants.remove(q.get("code"));String verifier=q.get("code_verifier");
                if(grant==null||verifier==null||!"authorization_code".equals(q.get("grant_type"))||!grant.redirect().equals(q.get("redirect_uri"))||
                    !Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))).equals(grant.challenge())){send(x,400,Map.of("error","invalid_grant"));return;}
                Instant now=Instant.now();var claims=new JWTClaimsSet.Builder().issuer(issuer).subject(grant.subject()).audience(grant.wrongAudience()?"wrong-audience":CLIENT)
                    .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(180))).claim("nonce",grant.wrongNonce()?"bad-nonce":grant.nonce())
                    .claim("email","same-email@example.test").claim("roles",List.of("OWNER")).build();
                var token=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),claims);token.sign(new RSASSASigner(key));
                send(x,200,Map.of("access_token","fixture-access-token","token_type","Bearer","expires_in",180,"scope","openid","id_token",token.serialize()));return;
            }
            send(x,404,Map.of("error","not_found"));
        }catch(Exception invalid){try{send(x,500,Map.of("error","fixture_error"));}catch(Exception ignored){}}
        finally{x.close();}
    }
    private void send(HttpExchange x,int status,Object data)throws Exception{byte[] body=json.writeValueAsBytes(data);x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(status,body.length);x.getResponseBody().write(body);}
    static Map<String,String> form(String data){var m=new HashMap<String,String>();if(data!=null&&!data.isEmpty())for(String p:data.split("&")){int i=p.indexOf('=');if(i>0)m.put(URLDecoder.decode(p.substring(0,i),StandardCharsets.UTF_8),URLDecoder.decode(p.substring(i+1),StandardCharsets.UTF_8));}return m;}
    private static String encode(String v){return URLEncoder.encode(v,StandardCharsets.UTF_8);}
    @Override public void close(){server.stop(0);exec.shutdownNow();}
}
