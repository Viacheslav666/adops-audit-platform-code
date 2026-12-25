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
import static ru.adops.domain.http.transport.OpenSeoPinnedHttp11.*;

class OpenSeoPinnedHttp11Test {
    @TempDir static Path temp;
    static SSLContext serverContext,trusted,untrusted;
    static final PublicAddress PIN=pin("08080808");
    static final InetAddress LOOP=address("7f000001");
    static final String HOST="openseo.test";
    static final char[] KEY="oseo_fixture-key123".toCharArray(), PASSWORD="fixture-only".toCharArray();
    static PublicAddress pin(String hex){return new PublicAddress(HexFormat.of().parseHex(hex));}
    static InetAddress address(String hex){try{return InetAddress.getByAddress(HexFormat.of().parseHex(hex));}catch(Exception e){throw new AssertionError(e);}}
    @BeforeAll static void certificate()throws Exception{
        Path ks=temp.resolve("openseo.p12");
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
    static Config config(String host){return new Config(URI.create("https://"+host+":8443"),PIN,"site1","run1");}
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
    @FunctionalInterface interface Action<T>{T run(OpenSeoPinnedHttp11 transport)throws Exception;}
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
                        int len=0;for(String line:req.toString(StandardCharsets.US_ASCII).split("\r\n"))if(line.startsWith("Content-Length: "))len=Integer.parseInt(line.substring(16));
                        req.write(in.readNBytes(len));
                        if(response!=null){try{peer.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));peer.getOutputStream().flush();}catch(IOException ignored){}}
                        else{try{in.read();}catch(IOException ignored){}}
                        return new Observation(sni,req.toString(StandardCharsets.US_ASCII));
                    }
                });
                Mapped socket=new Mapped(server.getLocalPort(),badPeer);
                var adapter=new OpenSeoPinnedHttp11(config(host),()->socket,client.getSocketFactory());
                T result=action.run(adapter);Observation obs=f.get(5,TimeUnit.SECONDS);
                assertEquals(1,socket.dials);assertTrue(socket.isClosed());assertEquals(0,queuedWatchdogs());return new Lab<>(result,obs);
            }
        }
    }
    @Test void exactPostSniHostAndBody()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",false,a->a.post(Route.PAGES,2,1,KEY,5000,1024));
        assertEquals(200,lab.result().status());assertEquals(HOST,lab.observed().sni());
        String req=lab.observed().request();assertTrue(req.startsWith("POST /mcp HTTP/1.1\r\nHost: openseo.test:8443\r\n"));
        assertTrue(req.contains("Accept: application/json, text/event-stream\r\n"));assertTrue(req.contains("Authorization: Bearer oseo_fixture-key123\r\n"));
        assertTrue(req.endsWith("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"get_audit_pages\",\"arguments\":{\"projectId\":\"site1\",\"auditId\":\"run1\",\"page\":1,\"limit\":100,\"sort\":\"url\",\"order\":\"asc\"}}}"));
        assertFalse(req.contains("Mcp-Session-Id"));assertFalse(req.contains("Origin:"));
    }
    @Test void wrongHostnameAndUntrustedCertNeverSendBearer()throws Exception{
        for(var pair:List.of(new Object[]{trusted,"other.internal"},new Object[]{untrusted,HOST})){
            var lab=lab((SSLContext)pair[0],(String)pair[1],null,false,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,4000,1024)));
            assertEquals(Reason.UNAVAILABLE,lab.result().reason());assertEquals("",lab.observed().request());
        }
    }
    @Test void wrongNumericPeerBeforeTlsAndBearer()throws Exception{
        var lab=lab(trusted,HOST,null,true,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,4000,1024)));
        assertEquals(Reason.UNAVAILABLE,lab.result().reason());assertEquals("",lab.observed().sni());assertEquals("",lab.observed().request());
    }
    @Test void redirectNeverFollowed()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 302 Found\r\nLocation: https://unapproved.invalid/\r\nContent-Length: 0\r\n\r\n",false,a->a.post(Route.LIST,1,null,KEY,4000,1024));
        assertEquals(302,lab.result().status());assertFalse(lab.result().toString().contains("unapproved"));
    }
    @Test void bodyBoundsAndAmbiguousFraming()throws Exception{
        var capped=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 10\r\n\r\n0123456789",false,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,4000,4)));
        assertEquals(Reason.BODY_LIMIT,capped.result().reason());
        for(String invalid:List.of("Content-Length: 0\r\nContent-Length: 0\r\n","Content-Encoding: gzip\r\nContent-Length: 0\r\n","Content-Type: application/json\r\nContent-Type: text/html\r\nContent-Length: 0\r\n")){
            var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\n"+invalid+"\r\n",false,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,4000,10)));
            assertEquals(Reason.UNAVAILABLE,lab.result().reason());
        }
    }
    @Test void deadlineClosesSocket()throws Exception{
        var lab=lab(trusted,HOST,null,false,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,700,10)));
        assertTrue(lab.result().reason()==Reason.DEADLINE_EXCEEDED||lab.result().reason()==Reason.UNAVAILABLE);
    }
    @Test void badPinAndKeyNoDial(){
        for(String h:List.of("7f000001","00000000","0a000001","ffffffff","e0000001","a9fea9fe","00000000000000000000ffff08080808"))assertThrows(IllegalArgumentException.class,()->new Config(URI.create("https://openseo.test"),pin(h),"site1","run1"));
        var c=new OpenSeoPinnedHttp11(config(HOST),()->{throw new AssertionError("must not dial");},trusted.getSocketFactory());
        assertThrows(Failure.class,()->c.post(Route.LIST,1,1,KEY,100,10));
        assertThrows(Failure.class,()->c.post(Route.PAGES,2,0,KEY,100,10));
        for(char[] bad:List.of(new char[0],"x\r\nInjected: y".toCharArray(),"oseo_x y".toCharArray(),"oauth-token".toCharArray()))assertThrows(Failure.class,()->c.post(Route.LIST,1,null,bad,100,10));
    }
    @Test void sessionHeaderDenied()throws Exception{
        var lab=lab(trusted,HOST,"HTTP/1.1 200 OK\r\nMcp-Session-Id: abc\r\nContent-Length: 0\r\n\r\n",false,a->assertThrows(Failure.class,()->a.post(Route.LIST,1,null,KEY,4000,10)));
        assertEquals(Reason.UNAVAILABLE,lab.result().reason());
    }
}
