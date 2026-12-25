package ru.adops.app.connector.gsc;

import com.sun.net.httpserver.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.GscIndexSitemapsFixtureProvider;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Binding;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Request;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** TEST ONLY. Closed loopback HTTPS synthetic OAuth issuer. Never accepts real credentials or forwards traffic. */
public final class GscOAuthIssuerLab implements AutoCloseable {
    private static final String CLIENT_ID="gsc-fixture-client",CLIENT_SECRET="gsc-fixture-client-secret",
        SCOPE=GscOAuthSafety.SCOPE, AUTH="/fixture/authorize", TOKEN="/fixture/token", PROPERTY="/fixture/sites/";
    private static final byte[] LOOP={127,0,0,1};
    private static final char[] PASSWORD="fixture-only".toCharArray();
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final Duration CODE_TTL=Duration.ofMinutes(2);
    private final HttpsServer server;
    private final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor();
    private final SSLContext trust;
    private final String trustSha256;
    private final URI callback;
    private final String propertyId,propertyPath;
    private final Clock clock;
    private final Map<String,Pending> codes=new HashMap<>();
    private final Set<String> refreshTokens=new HashSet<>();
    private final Map<String,Instant> accessTokens=new HashMap<>();
    private final AtomicInteger authCalls=new AtomicInteger(),tokenCalls=new AtomicInteger(),propertyCalls=new AtomicInteger();
    private volatile Consent consent=Consent.ALLOW;
    private volatile TokenMode tokenMode=TokenMode.NORMAL;
    private volatile PropertyMode propertyMode=PropertyMode.NORMAL;
    private List<Request> gscReadPlan=List.of();
    private int gscReadIndex;
    private final AtomicInteger gscReadCalls=new AtomicInteger();
    private final Map<Integer,ReadFault> gscReadFaults=new HashMap<>();
    /** Only explicit local test setup can arm these fixture routes. */
    public enum ReadFault { WRONG_PROPERTY, PERMISSION_CHANGED, UNVERIFIED, UNAUTHORIZED, FORBIDDEN, QUOTA,
        REDIRECT, ERROR, INVALID_JSON, WRONG_MEDIA, NON_IDENTITY, OVERSIZED, LARGE_VALID, SLOW_BODY, DROP_BODY }
    public enum Consent { ALLOW,DENY }
    public enum TokenMode { NORMAL,BROAD_SCOPE,MISSING_SCOPE,MISSING_REFRESH,EXPIRED,INVALID_GRANT,REDIRECT,ROTATE_REFRESH,REFRESH_OVERSIZED,ROTATE_DROP_BODY }
    public enum PropertyMode { NORMAL,WRONG_PROPERTY,DENIED,UNVERIFIED,REDIRECT }
    private record Pending(String challenge,Instant expiresAt) {}
    public GscOAuthIssuerLab(Path temp,URI callback,String propertyId,Clock clock)throws Exception{
        if(callback==null||!Set.of("http","https").contains(callback.getScheme())||!"127.0.0.1".equals(callback.getHost())
                ||callback.getPort()<1||!"/oauth/gsc/callback".equals(callback.getRawPath())||callback.getRawQuery()!=null
                ||callback.getRawUserInfo()!=null||callback.getRawFragment()!=null
                ||propertyId==null||propertyId.length()>1024||clock==null)throw new IllegalArgumentException("Invalid fixture binding");
        this.callback=callback;this.propertyId=propertyId;this.clock=clock;this.propertyPath=PROPERTY+segment(propertyId);
        Path ks=temp.resolve("gsc-oauth-fixture.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN=127.0.0.1","-ext","SAN=ip:127.0.0.1","-validity","30","-storetype","PKCS12","-keystore",ks.toString(),
            "-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("Lab certificate timeout");}
        if(p.exitValue()!=0)throw new IllegalStateException("Lab certificate failure");
        var keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PASSWORD);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        var srv=SSLContext.getInstance("TLS","SunJSSE");srv.init(km.getKeyManagers(),null,null);
        var ts=KeyStore.getInstance("PKCS12");ts.load(null,null);ts.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        trustSha256=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(keys.getCertificate("fixture").getEncoded()));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(ts);
        trust=SSLContext.getInstance("TLS","SunJSSE");trust.init(new KeyManager[0],tm.getTrustManagers(),null);
        server=HttpsServer.create(new InetSocketAddress(InetAddress.getByAddress(LOOP),0),8);
        server.setHttpsConfigurator(new HttpsConfigurator(srv));
        server.setExecutor(exec);server.createContext("/",this::dispatch);server.start();
    }
    public URI authorizeEndpoint(){return URI.create(origin()+AUTH);}
    public URI tokenEndpoint(){return URI.create(origin()+TOKEN);}
    public URI propertyEndpoint(){return URI.create(origin()+propertyPath);}
    public URI callback(){return callback;}
    public String propertyId(){return propertyId;}
    public String clientId(){return CLIENT_ID;}
    public String clientSecret(){return CLIENT_SECRET;}
    public SSLContext trust(){return trust;}
    public URI gscOrigin(){return URI.create(origin());}
    public String trustSha256(){return trustSha256;}
    public Instant fixtureNow(){return clock.instant();}
    public int gscReadCalls(){return gscReadCalls.get();}
    public synchronized void configureGscReads(Binding binding){
        if(binding==null||!propertyId.equals(binding.propertyId()))throw new IllegalArgumentException("Invalid fixture read binding");
        gscReadPlan=GscIndexSitemapsFixtureProvider.exactPlan(binding);gscReadIndex=0;gscReadFaults.clear();
    }
    public synchronized void gscReadFault(int ordinal,ReadFault fault){
        if(ordinal<1||ordinal>gscReadPlan.size()||fault==null)throw new IllegalArgumentException("Invalid fixture fault");
        gscReadFaults.put(ordinal,fault);
    }
    public int authCalls(){return authCalls.get();}
    public int tokenCalls(){return tokenCalls.get();}
    public int propertyCalls(){return propertyCalls.get();}
    public void consent(Consent c){consent=Objects.requireNonNull(c);}
    public void tokenMode(TokenMode mode){tokenMode=Objects.requireNonNull(mode);}
    public void propertyMode(PropertyMode mode){propertyMode=Objects.requireNonNull(mode);}
    private String origin(){return "https://127.0.0.1:"+server.getAddress().getPort();}
    /** Test client is isolated trust, no redirects/proxy. Expose only test-local addresses. */
    public HttpClient client(){
        return HttpClient.newBuilder().sslContext(trust).version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).proxy(new ProxySelector(){
                @Override public List<Proxy> select(URI uri){return List.of(Proxy.NO_PROXY);}
                @Override public void connectFailed(URI uri,SocketAddress sa,IOException e){}
            }).connectTimeout(Duration.ofSeconds(3)).build();
    }
    public URI authorizeUri(String state,String challenge){
        return URI.create(authorizeEndpoint()+"?"+form(Map.of("client_id",CLIENT_ID,"redirect_uri",callback.toASCIIString(),
            "scope",SCOPE,"state",state,"code_challenge",challenge,"code_challenge_method","S256",
            "access_type","offline","response_type","code")));
    }
    public HttpRequest codeRequest(String code,String verifier){
        return tokenRequest(Map.of("client_id",CLIENT_ID,"client_secret",CLIENT_SECRET,"redirect_uri",callback.toASCIIString(),
            "grant_type","authorization_code","code",code,"code_verifier",verifier));
    }
    public HttpRequest refreshRequest(String token){
        return tokenRequest(Map.of("client_id",CLIENT_ID,"client_secret",CLIENT_SECRET,"grant_type","refresh_token","refresh_token",token));
    }
    public HttpRequest tokenRequest(Map<String,String> params){
        return HttpRequest.newBuilder(tokenEndpoint()).timeout(Duration.ofSeconds(5))
            .header("Content-Type","application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form(params))).build();
    }
    public HttpRequest propertyRequest(String token){
        return HttpRequest.newBuilder(propertyEndpoint()).timeout(Duration.ofSeconds(5)).header("Authorization","Bearer "+token).GET().build();
    }
    private void dispatch(HttpExchange ex)throws IOException{
        try{
            ex.getResponseHeaders().set("Cache-Control","no-store");ex.getResponseHeaders().set("Referrer-Policy","no-referrer");
            String path=ex.getRequestURI().getRawPath();
            if(AUTH.equals(path)&&"GET".equals(ex.getRequestMethod())){authCalls.incrementAndGet();authorize(ex);}
            else if(TOKEN.equals(path)&&"POST".equals(ex.getRequestMethod())&&ex.getRequestURI().getRawQuery()==null){tokenCalls.incrementAndGet();exchange(ex);}
            else if(propertyPath.equals(path)&&"GET".equals(ex.getRequestMethod())&&ex.getRequestURI().getRawQuery()==null){propertyCalls.incrementAndGet();property(ex);}
            else if(path.startsWith("/fixture/gsc/")){gscReadCalls.incrementAndGet();gscRead(ex);}
            else error(ex,404,"invalid_request");
        }catch(IllegalArgumentException e){error(ex,400,"invalid_request");}
        finally{ex.close();}
    }
    private synchronized void authorize(HttpExchange ex)throws IOException{
        Map<String,String> p=parse(ex.getRequestURI().getRawQuery());
        if(!p.keySet().equals(Set.of("client_id","redirect_uri","scope","state","code_challenge","code_challenge_method","access_type","response_type"))
            ||!CLIENT_ID.equals(p.get("client_id"))||!callback.toASCIIString().equals(p.get("redirect_uri"))||!SCOPE.equals(p.get("scope"))
            ||!"S256".equals(p.get("code_challenge_method"))||!"offline".equals(p.get("access_type"))||!"code".equals(p.get("response_type"))
            ||!canonical43(p.get("state"))||!canonical43(p.get("code_challenge")))throw new IllegalArgumentException();
        String result;
        if(consent==Consent.DENY)result=form(Map.of("state",p.get("state"),"error","access_denied"));
        else{
            if(codes.size()>=100)throw new IllegalArgumentException();
            String code=random();codes.put(code,new Pending(p.get("code_challenge"),clock.instant().plus(CODE_TTL)));
            result=form(Map.of("state",p.get("state"),"code",code));
        }
        ex.getResponseHeaders().set("Location",callback.toASCIIString()+"?"+result);ex.sendResponseHeaders(303,-1);
    }
    private synchronized void exchange(HttpExchange ex)throws IOException{
        if(!"application/x-www-form-urlencoded".equals(ex.getRequestHeaders().getFirst("Content-Type")))throw new IllegalArgumentException();
        byte[] raw=ex.getRequestBody().readNBytes(16385);
        if(raw.length>16384)throw new IllegalArgumentException();
        Map<String,String> p;
        try{p=parse(new String(raw,StandardCharsets.US_ASCII));}finally{Arrays.fill(raw,(byte)0);}
        if(!CLIENT_ID.equals(p.get("client_id"))||!CLIENT_SECRET.equals(p.get("client_secret"))){error(ex,401,"invalid_client");return;}
        boolean isRefresh="refresh_token".equals(p.get("grant_type"));
        String oldRefresh=null;
        if(isRefresh){
            if(!p.keySet().equals(Set.of("client_id","client_secret","grant_type","refresh_token")))throw new IllegalArgumentException();
            oldRefresh=p.get("refresh_token");
            if(!refreshTokens.contains(oldRefresh)){error(ex,400,"invalid_grant");return;}
        }else{
            if(!p.keySet().equals(Set.of("client_id","client_secret","grant_type","redirect_uri","code","code_verifier"))
                ||!"authorization_code".equals(p.get("grant_type"))||!callback.toASCIIString().equals(p.get("redirect_uri")))throw new IllegalArgumentException();
            Pending pending=codes.remove(p.get("code"));
            if(pending==null||!clock.instant().isBefore(pending.expiresAt())||!canonical43(p.get("code_verifier"))
                ||!MessageDigest.isEqual(pending.challenge().getBytes(StandardCharsets.US_ASCII),challenge(p.get("code_verifier")).getBytes(StandardCharsets.US_ASCII))){
                error(ex,400,"invalid_grant");return;
            }
        }
        TokenMode mode=tokenMode;
        if(mode==TokenMode.INVALID_GRANT){error(ex,400,"invalid_grant");return;}
        if(isRefresh&&mode==TokenMode.REFRESH_OVERSIZED){rawJson(ex,new byte[16_385]);return;}
        if(mode==TokenMode.REDIRECT){ex.getResponseHeaders().set("Location",tokenEndpoint().toASCIIString());ex.sendResponseHeaders(302,-1);return;}
        if(accessTokens.size()>=100||refreshTokens.size()>=100)throw new IllegalArgumentException();
        String access="fixture-access-"+random();accessTokens.put(access,clock.instant().plusSeconds(3600));
        Map<String,Object> body=new LinkedHashMap<>();
        body.put("access_token",access);body.put("token_type","Bearer");body.put("expires_in",mode==TokenMode.EXPIRED?0:3600);
        if(mode!=TokenMode.MISSING_SCOPE)body.put("scope",mode==TokenMode.BROAD_SCOPE?SCOPE+" openid":SCOPE);
        if(mode!=TokenMode.MISSING_REFRESH&&(!isRefresh||mode==TokenMode.ROTATE_REFRESH||mode==TokenMode.ROTATE_DROP_BODY)){
            if(oldRefresh!=null)refreshTokens.remove(oldRefresh);
            String next="fixture-refresh-"+random();refreshTokens.add(next);body.put("refresh_token",next);
        }
        if(isRefresh&&mode==TokenMode.ROTATE_DROP_BODY){ex.getResponseHeaders().set("Content-Type","application/json");ex.sendResponseHeaders(200,100);ex.getResponseBody().write(123);return;}
        json(ex,200,body);
    }
    private synchronized void property(HttpExchange ex)throws IOException{
        String auth=ex.getRequestHeaders().getFirst("Authorization");
        Instant expires=auth!=null&&auth.startsWith("Bearer ")?accessTokens.get(auth.substring(7)):null;
        if(expires==null||!clock.instant().isBefore(expires)){error(ex,401,"invalid_token");return;}
        if(propertyMode==PropertyMode.DENIED){error(ex,403,"forbidden");return;}
        if(propertyMode==PropertyMode.REDIRECT){ex.getResponseHeaders().set("Location",propertyEndpoint().toASCIIString());ex.sendResponseHeaders(302,-1);return;}
        json(ex,200,Map.of("siteUrl",propertyMode==PropertyMode.WRONG_PROPERTY?"sc-domain:wrong.example":propertyId,
            "permissionLevel",propertyMode==PropertyMode.UNVERIFIED?"siteUnverifiedUser":"siteOwner"));
    }
    /** Separate V030 test-only routes. No forwarding, no serving discovered URLs or request-controlled property. */
    private void gscRead(HttpExchange ex)throws IOException{
        Request expected;
        ReadFault fault;
        synchronized(this){
            String auth=ex.getRequestHeaders().getFirst("Authorization");
            Instant expires=auth!=null&&auth.startsWith("Bearer ")?accessTokens.get(auth.substring(7)):null;
            if(expires==null||!clock.instant().isBefore(expires)){error(ex,401,"invalid_token");return;}
            if(gscReadIndex>=gscReadPlan.size()){error(ex,409,"unexpected_read");return;}
            expected=gscReadPlan.get(gscReadIndex);
            String exact="/fixture/gsc"+expected.uri().getRawPath();
            byte[] expectedBody=expected.body();
            byte[] body=ex.getRequestBody().readNBytes(expectedBody.length+1);
            if(ex.getRequestURI().getRawQuery()!=null||!exact.equals(ex.getRequestURI().getRawPath())
                ||!expected.method().name().equals(ex.getRequestMethod())||!Arrays.equals(body,expectedBody)
                ||expectedBody.length>0&&!"application/json".equals(ex.getRequestHeaders().getFirst("Content-Type"))){
                error(ex,400,"invalid_read_request");return;
            }
            fault=gscReadFaults.get(++gscReadIndex);
        }
        if(fault!=null){
            switch(fault){
                case UNAUTHORIZED->{error(ex,401,"invalid_token");return;}
                case FORBIDDEN->{error(ex,403,"forbidden");return;}
                case QUOTA->{error(ex,429,"quota");return;}
                case ERROR->{error(ex,500,"fixture_error");return;}
                case REDIRECT->{ex.getResponseHeaders().set("Location",origin()+"/fixture/unexpected-redirect");ex.sendResponseHeaders(302,-1);return;}
                case INVALID_JSON->{rawJson(ex,"{".getBytes(StandardCharsets.UTF_8));return;}
                case WRONG_MEDIA->{ex.getResponseHeaders().set("Content-Type","text/plain");raw(ex,200,new byte[]{65});return;}
                case NON_IDENTITY->{ex.getResponseHeaders().set("Content-Type","application/json");ex.getResponseHeaders().set("Content-Encoding","gzip");raw(ex,200,new byte[]{65});return;}
                case OVERSIZED->{rawJson(ex,new byte[1_048_577]);return;}
                case LARGE_VALID->{byte[] fixture=new byte[1_048_576];Arrays.fill(fixture,(byte)32);fixture[0]=123;fixture[1]=125;rawJson(ex,fixture);return;}
                case SLOW_BODY->{ex.getResponseHeaders().set("Content-Type","application/json");ex.sendResponseHeaders(200,2);
                    try{Thread.sleep(3500);}catch(InterruptedException e){Thread.currentThread().interrupt();return;}
                    ex.getResponseBody().write(new byte[]{123,125});return;}
                case DROP_BODY->{ex.getResponseHeaders().set("Content-Type","application/json");ex.sendResponseHeaders(200,100);ex.getResponseBody().write(123);return;}
                default->{}
            }
        }
        switch(expected.endpoint()){
            case PROPERTY,PROPERTY_RECHECK -> json(ex,200,Map.of(
                "siteUrl",fault==ReadFault.WRONG_PROPERTY?"sc-domain:wrong.example":propertyId,
                "permissionLevel",fault==ReadFault.PERMISSION_CHANGED?"siteFullUser":fault==ReadFault.UNVERIFIED?"siteUnverifiedUser":"siteOwner"));
            case INSPECT -> json(ex,200,Map.of("inspectionResult",Map.of("indexStatusResult",Map.of("verdict","PASS"))));
            case SITEMAPS_LIST -> json(ex,200,Map.of("sitemap",List.of()));
            case SITEMAP_GET -> {
                String path=expected.uri().getRawPath();
                String selected=URLDecoder.decode(path.substring(path.lastIndexOf('/')+1),StandardCharsets.UTF_8);
                json(ex,200,Map.of("path",selected,"type","sitemap","errors","0","warnings","0"));
            }
        }
    }
    private static void rawJson(HttpExchange ex,byte[] body)throws IOException{
        ex.getResponseHeaders().set("Content-Type","application/json");raw(ex,200,body);
    }
    private static void raw(HttpExchange ex,int status,byte[] body)throws IOException{
        ex.sendResponseHeaders(status,body.length);ex.getResponseBody().write(body);
    }
    private static void error(HttpExchange ex,int status,String code)throws IOException{json(ex,status,Map.of("error",code));}
    private static void json(HttpExchange ex,int status,Map<String,?> body)throws IOException{
        byte[] b=JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type","application/json");
        ex.sendResponseHeaders(status,b.length);ex.getResponseBody().write(b);
    }
    private static Map<String,String> parse(String raw){
        if(raw==null||raw.length()>16384||raw.isEmpty())throw new IllegalArgumentException();
        Map<String,String> m=new LinkedHashMap<>();
        for(String pair:raw.split("&",-1)){
            int i=pair.indexOf('=');if(i<=0)throw new IllegalArgumentException();
            String key=URLDecoder.decode(pair.substring(0,i),StandardCharsets.UTF_8),value=URLDecoder.decode(pair.substring(i+1),StandardCharsets.UTF_8);
            if(m.putIfAbsent(key,value)!=null||m.size()>16||value.length()>8192)throw new IllegalArgumentException();
        }
        return m;
    }
    public static String form(Map<String,String> params){
        var b=new StringJoiner("&");
        params.forEach((k,v)->b.add(URLEncoder.encode(k,StandardCharsets.UTF_8)+"="+URLEncoder.encode(v,StandardCharsets.UTF_8)));
        return b.toString();
    }
    private static String segment(String value){
        StringBuilder b=new StringBuilder();for(byte x:value.getBytes(StandardCharsets.UTF_8)){int c=x&255;
            if(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='-'||c=='_'||c=='.'||c=='~')b.append((char)c);
            else b.append('%').append("0123456789ABCDEF".charAt(c>>>4)).append("0123456789ABCDEF".charAt(c&15));}
        return b.toString();
    }
    private static String random(){byte[] b=new byte[32];RANDOM.nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    private static boolean canonical43(String value){
        return value!=null&&value.matches("[A-Za-z0-9_-]{43}")&&Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getUrlDecoder().decode(value)).equals(value);
    }
    private static String challenge(String verifier){
        try{return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));}
        catch(GeneralSecurityException e){throw new IllegalStateException("Fixture digest failure");}
    }
    @Override public void close(){server.stop(0);exec.shutdownNow();synchronized(this){codes.clear();accessTokens.clear();refreshTokens.clear();gscReadPlan=List.of();gscReadFaults.clear();}}
}
