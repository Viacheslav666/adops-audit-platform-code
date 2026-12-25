package ru.adops.domain.http.transport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.CanonryGraphPinnedHttp11.*;

class CanonryGraphPinnedHttp11Test {
    @TempDir static Path temp;
    static SSLContext serverContext,trusted,untrusted;
    static final PublicAddress PIN=pin("0a010203");
    static final InetAddress LOOP=address("7f000001");
    static final String HOST="canonry.internal";
    static final char[] KEY="fixture_key-123".toCharArray(), PASSWORD="fixture-only".toCharArray();
    static PublicAddress pin(String hex){return new PublicAddress(HexFormat.of().parseHex(hex));}
    static InetAddress address(String hex){try{return InetAddress.getByAddress(HexFormat.of().parseHex(hex));}catch(Exception e){throw new AssertionError(e);}}
    @BeforeAll static void certificate()throws Exception{
        Path ks=temp.resolve("canonry.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN="+HOST,"-ext","SAN=dns:"+HOST,"-validity","30","-storetype","PKCS12","-keystore",ks.toString(),
            "-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();fail("fixture keytool timeout");}
        assertEquals(0,p.exitValue());KeyStore keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PASSWORD);}
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        serverContext=SSLContext.getInstance("TLS","SunJSSE");serverContext.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        trusted=client(trust);untrusted=client(null);
    }
    static SSLContext client(KeyStore trust)throws Exception{
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(trust);var c=SSLContext.getInstance("TLS","SunJSSE");c.init(new KeyManager[0],tm.getTrustManagers(),null);return c;
    }
    static Config config(String host){return new Config(URI.create("https://"+host+":8443"),PIN,"site1","run1","example.com");}
    static final class Mapped extends Socket{
        final int fixturePort;final boolean badPeer;InetSocketAddress requested;int dials;
        Mapped(int fixturePort,boolean badPeer){super(Proxy.NO_PROXY);this.fixturePort=fixturePort;this.badPeer=badPeer;}
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
            requested=(InetSocketAddress)endpoint;dials++;assertFalse(requested.isUnresolved());assertArrayEquals(PIN.bytes(),requested.getAddress().getAddress());assertEquals(8443,requested.getPort());
            super.connect(new InetSocketAddress(LOOP,fixturePort),timeout);
        }
        @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():badPeer?LOOP:requested.getAddress();}
        @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
    }
    record Observation(String sni,String request){}
    record Lab<T>(T result,Observation observed){}
    @FunctionalInterface interface Action<T>{T run(CanonryGraphPinnedHttp11 transport)throws Exception;}
    private <T> Lab<T> lab(SSLContext client,String host,String response,boolean badPeer,Action<T> action)throws Exception{
        try(SSLServerSocket server=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket()){
            server.bind(new InetSocketAddress(LOOP,0));server.setSoTimeout(3500);
            try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
                Future<Observation> f=executor.submit(()->{
                    try(SSLSocket peer=(SSLSocket)server.accept()){
                        peer.setSoTimeout(2500);SSLParameters p=peer.getSSLParameters();p.setApplicationProtocols(new String[]{"http/1.1"});peer.setSSLParameters(p);
                        try{peer.startHandshake();}catch(IOException e){return new Observation("","");}
                        String sni=((ExtendedSSLSession)peer.getSession()).getRequestedServerNames().stream().filter(n->n instanceof SNIHostName)
                            .map(n->((SNIHostName)n).getAsciiName()).findFirst().orElse("");
                        ByteArrayOutputStream req=new ByteArrayOutputStream();InputStream in=peer.getInputStream();
                        try{while(req.size()<8192){int b=in.read();if(b<0)break;req.write(b);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}}
                        catch(IOException ignored){}
                        if(response!=null){try{peer.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));peer.getOutputStream().flush();}catch(IOException ignored){}}
                        else{try{in.read();}catch(IOException ignored){}}
                        return new Observation(sni,req.toString(StandardCharsets.US_ASCII));
                    }
                });
                Mapped socket=new Mapped(server.getLocalPort(),badPeer);
                var adapter=new CanonryGraphPinnedHttp11(config(host),()->socket,client.getSocketFactory());
                T result=action.run(adapter);Observation obs=f.get(5,TimeUnit.SECONDS);
                assertEquals(1,socket.dials);assertTrue(socket.isClosed());assertEquals(0,queuedWatchdogs());return new Lab<>(result,obs);
            }
        }
    }
    @Test void exactPrivatePinTlsSniHostAndBearer()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",false,a->a.get(Route.PAGES,"cursor1",KEY,5000,1024));
        assertEquals(200,lab.result().status());assertEquals("application/json",lab.result().mediaType());assertArrayEquals("{}".getBytes(),lab.result().body());
        assertEquals(HOST,lab.observed().sni());assertEquals("GET /api/v1/projects/site1/agent-readiness/crawl/pages?runId=run1&site=example.com&urlVersions=include&sort=url&limit=100&cursor=cursor1 HTTP/1.1\r\nHost: canonry.internal:8443\r\nAccept: application/json\r\nAccept-Encoding: identity\r\nConnection: close\r\nUser-Agent: AdOps-Canonry-Graph/1\r\nAuthorization: Bearer fixture_key-123\r\n\r\n",lab.observed().request());
    }
    @Test void exactEdgesAndCrawlRecheckRoutes()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",false,a->a.get(Route.EDGES,"cursor2",KEY,5000,1024));
        assertEquals(200,lab.result().status());assertTrue(lab.observed().request().startsWith("GET /api/v1/projects/site1/agent-readiness/internal-links?runId=run1&followable=true&linkKind=all&limit=200&cursor=cursor2 HTTP/1.1\r\n"));
        var recheck=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",false,a->a.get(Route.CRAWL_RECHECK,null,KEY,5000,1024));
        assertTrue(recheck.observed().request().startsWith("GET /api/v1/projects/site1/agent-readiness/crawl?runId=run1 HTTP/1.1\r\n"));
    }
    @Test void currentAuthorizationHookDeniesBeforePhysicalDial(){
        Mapped unused=new Mapped(1,false);
        var adapter=new CanonryGraphPinnedHttp11(config(HOST),()->unused,trusted.getSocketFactory(),()->{throw new SecurityException("fixture policy revoked");});
        assertThrows(Failure.class,()->adapter.get(Route.PAGES,null,KEY,2000,1024));
        assertEquals(0,unused.dials);assertTrue(unused.isClosed());assertEquals(0,queuedWatchdogs());
    }
    @Test void projectMetadataGetHasNoQueryAndExactProject()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",false,a->a.get(Route.PROJECT,null,KEY,5000,1024));
        assertEquals(200,lab.result().status());assertTrue(lab.observed().request().startsWith("GET /api/v1/projects/site1 HTTP/1.1\r\n"));
    }
    @Test void wrongHostnameAndUntrustedCertNeverSendBearer()throws Exception{
        for(var pair:List.of(new Object[]{trusted,"other.internal"},new Object[]{untrusted,HOST})){
            var lab=lab((SSLContext)pair[0],(String)pair[1],null,false,a->assertThrows(Failure.class,()->a.get(Route.CRAWL,null,KEY,4000,1024)));
            assertEquals(Reason.UNAVAILABLE,lab.result().reason());assertEquals("",lab.observed().request());
        }
    }
    @Test void wrongNumericPeerBeforeTlsAndBearer()throws Exception{
        var lab=lab(trusted,HOST,null,true,a->assertThrows(Failure.class,()->a.get(Route.CRAWL,null,KEY,4000,1024)));
        assertEquals(Reason.UNAVAILABLE,lab.result().reason());assertEquals("",lab.observed().sni());assertEquals("",lab.observed().request());
    }
    @Test void redirectNeverFollowed()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 302 Found\r\nLocation: https://unapproved.invalid/\r\nContent-Length: 0\r\n\r\n",false,a->a.get(Route.CRAWL,null,KEY,4000,1024));
        assertEquals(302,lab.result().status());assertFalse(lab.result().toString().contains("unapproved"));
    }
    @Test void bodyBoundsAndAmbiguousFraming()throws Exception{
        var capped=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 10\r\n\r\n0123456789",false,a->assertThrows(Failure.class,()->a.get(Route.CRAWL,null,KEY,4000,4)));
        assertEquals(Reason.BODY_LIMIT,capped.result().reason());
        for(String invalid:List.of("Content-Length: 0\r\nContent-Length: 0\r\n","Content-Encoding: gzip\r\nContent-Length: 0\r\n","Content-Type: application/json\r\nContent-Type: text/html\r\nContent-Length: 0\r\n")){
            var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\n"+invalid+"\r\n",false,a->assertThrows(Failure.class,()->a.get(Route.CRAWL,null,KEY,4000,10)));
            assertEquals(Reason.UNAVAILABLE,lab.result().reason());
        }
    }
    @Test void deadlineClosesSocket()throws Exception{
        var lab=lab(trusted,HOST,null,false,a->assertThrows(Failure.class,()->a.get(Route.CRAWL,null,KEY,700,10)));
        assertTrue(lab.result().reason()==Reason.DEADLINE_EXCEEDED||lab.result().reason()==Reason.UNAVAILABLE);
    }
    @Test void explicitPrivateOrPublicPinsOnlyAndBadInputsNoDial(){
        for(String h:List.of("0a000001","ac100001","c0a80001","08080808","fd000000000000000000000000000001"))assertTrue(CrawlSeoPinnedHttp11.allowedProviderPin(pin(h)));
        for(String h:List.of("7f000001","00000000","0a0000ff","0a000000","fd000ec2000000000000000000000254","ffffffff","e0000001","a9fe a9fe".replace(" ",""),"00000000000000000000000000000001","00000000000000000000ffff0a000001","fe800000000000000000000000000001"))assertFalse(CrawlSeoPinnedHttp11.allowedProviderPin(pin(h)));
        var c=new CanonryGraphPinnedHttp11(config(HOST),()->{throw new AssertionError("must not dial");},trusted.getSocketFactory());
        for(String bad:List.of("../crawl","a/b","a%2fb","https://evil.invalid","a&x"))assertThrows(Failure.class,()->c.get(Route.PAGES,bad,KEY,100,10));
        assertThrows(Failure.class,()->c.get(Route.CRAWL,"cursor1",KEY,100,10));
        for(char[] bad:List.of(new char[0],"x\r\nInjected: y".toCharArray(),"x y".toCharArray()))assertThrows(Failure.class,()->c.get(Route.CRAWL,null,bad,100,10));
    }
}

