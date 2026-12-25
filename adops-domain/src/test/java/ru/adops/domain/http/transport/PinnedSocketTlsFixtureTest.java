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
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;
import static ru.adops.domain.http.transport.PinnedSocketHttp11ConnectorTest.*;

class PinnedSocketTlsFixtureTest {
    @TempDir static Path temp;
    static SSLContext serverContext, trustedClient, untrustedClient;
    static final char[] PASSWORD="fixture-only".toCharArray();
    static final InetAddress LOOPBACK;
    static {
        try{LOOPBACK=InetAddress.getByAddress(HexFormat.of().parseHex("7f000001"));}
        catch(UnknownHostException e){throw new ExceptionInInitializerError(e);}
    }

    @BeforeAll static void generateFixtureCertificate() throws Exception {
        Path keyStore=temp.resolve("fixture.p12");
        // Test-only ephemeral private key; no embedded credential and no prod trust changes.
        Path keytool=Path.of(System.getProperty("java.home"),"bin","keytool");
        var process=new ProcessBuilder(keytool.toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN=example.com",
            "-ext","SAN=dns:example.com","-validity","30","-storetype","PKCS12",
            "-keystore",keyStore.toString(),"-storepass",new String(PASSWORD),"-keypass",new String(PASSWORD))
            .redirectErrorStream(true).start();
        if(!process.waitFor(20,TimeUnit.SECONDS)){process.destroyForcibly();fail("Test-only keytool timed out");}
        assertEquals(0,process.exitValue(),new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        KeyStore keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(keyStore)){keys.load(in,PASSWORD);}
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        serverContext=SSLContext.getInstance("TLS","SunJSSE");serverContext.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        TrustManagerFactory tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(trust);
        trustedClient=SSLContext.getInstance("TLS","SunJSSE");trustedClient.init(new KeyManager[0],tm.getTrustManagers(),null);
        TrustManagerFactory normal=TrustManagerFactory.getInstance("PKIX","SunJSSE");normal.init((KeyStore)null);
        untrustedClient=SSLContext.getInstance("TLS","SunJSSE");untrustedClient.init(new KeyManager[0],normal.getTrustManagers(),null);
    }

    /**
     * Test-only seam maps the requested numeric pin to an isolated loopback fixture; reports
     * the logical numeric peer to exercise adapter checks. It is not a test of production
     * kernel/peer mapping; it proves the adapter supplies a numeric endpoint and TLS on that
     * connected socket, and real JSSE checks the original name and trust.
     */
    private static final class MappedFixtureSocket extends Socket {
        final int fixturePort;InetSocketAddress requested;int dials;
        MappedFixtureSocket(int fixturePort){super(Proxy.NO_PROXY);this.fixturePort=fixturePort;}
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
            requested=(InetSocketAddress)endpoint;dials++;
            assertFalse(requested.isUnresolved());assertArrayEquals(PIN.bytes(),requested.getAddress().getAddress());
            super.connect(new InetSocketAddress(LOOPBACK,fixturePort),timeout);
            assertEquals(LOOPBACK,super.getInetAddress());
        }
        @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
        @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
    }
    private record Observed(boolean handshake,String sni,String request){}

    private Observed runTls(String url,SSLContext client,boolean expectedSuccess)throws Exception{
        try(SSLServerSocket server=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket()){
            server.bind(new InetSocketAddress(LOOPBACK,0));server.setSoTimeout(3500);
            try(var service=Executors.newVirtualThreadPerTaskExecutor()){
                Future<Observed> future=service.submit(()->{
                    try(SSLSocket peer=(SSLSocket)server.accept()){
                        peer.setSoTimeout(3000);SSLParameters params=peer.getSSLParameters();
                        params.setApplicationProtocols(new String[]{"http/1.1"});peer.setSSLParameters(params);
                        try{peer.startHandshake();}
                        catch(IOException failure){return new Observed(false,"","");}
                        var session=(ExtendedSSLSession)peer.getSession();
                        String sni=session.getRequestedServerNames().stream()
                            .filter(x->x instanceof SNIHostName).map(x->((SNIHostName)x).getAsciiName()).findFirst().orElse("");
                        String request=readHeaders(peer.getInputStream());
                        if(!request.isEmpty()){
                            peer.getOutputStream().write(ascii("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nok"));
                            peer.getOutputStream().flush();
                        }
                        return new Observed(true,sni,request);
                    }
                });
                var socket=new MappedFixtureSocket(server.getLocalPort());
                var connector=new PinnedSocketHttp11Connector(()->socket,client.getSocketFactory());
                var req=req(url,PIN,64,512,16,3500);
                if(expectedSuccess){
                    var e=connector.get(req);assertEquals(200,e.status());assertArrayEquals(ascii("ok"),e.body());
                    assertTrue(e.tlsVerified());assertEquals(req.url().getHost(),e.verifiedTlsName());
                }else assertThrows(Unavailable.class,()->connector.get(req));
                var observed=future.get(5,TimeUnit.SECONDS);
                assertEquals(1,socket.dials);assertTrue(socket.isClosed());assertEquals(443,socket.requested.getPort());
                assertEquals(0,PinnedSocketHttp11Connector.queuedWatchdogs());
                return observed;
            }
        }
    }

    private static String readHeaders(InputStream in)throws IOException{
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        try{
            while(body.size()<8192){int c=in.read();if(c<0)break;body.write(c);
                if(body.size()>=4&&body.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
        }catch(SSLException ex){if(body.size()!=0)throw ex;}
        return body.toString(StandardCharsets.US_ASCII);
    }

    @Test void actualLoopbackReadTimeoutClosesConnection()throws Exception{
        try(ServerSocket server=new ServerSocket()){
            server.bind(new InetSocketAddress(LOOPBACK,0));server.setSoTimeout(2500);
            try(var service=Executors.newVirtualThreadPerTaskExecutor()){
                Future<Boolean> ended=service.submit(()->{
                    try(Socket peer=server.accept()){
                        peer.setSoTimeout(2000);String received=readHeaders(peer.getInputStream());
                        if(!received.startsWith("GET / HTTP/1.1\r\n"))return false;
                        // Never send a response. Real read timeout must close client.
                        return peer.getInputStream().read()==-1;
                    }
                });
                var socket=new MappedFixtureSocket(server.getLocalPort());
                var connector=new PinnedSocketHttp11Connector(()->socket,trustedClient.getSocketFactory());
                var request=new PinnedGet(URI.create("http://example.com/"),PIN,"example.com",null,80,500,150,1200,64,512,16);
                assertThrows(Unavailable.class,()->connector.get(request));
                assertTrue(ended.get(3,TimeUnit.SECONDS));assertTrue(socket.isClosed());assertEquals(0,PinnedSocketHttp11Connector.queuedWatchdogs());
            }
        }
    }

    @Test void trustedCertificateAndOriginalSniAndHost()throws Exception{
        var obs=runTls("https://example.com/a?q=1",trustedClient,true);
        assertTrue(obs.handshake());assertEquals("example.com",obs.sni());
        assertTrue(obs.request().startsWith("GET /a?q=1 HTTP/1.1\r\nHost: example.com\r\n"));
        assertFalse(obs.request().contains("Authorization:"));assertFalse(obs.request().contains("Cookie:"));
    }
    @Test void wrongHostnameNoHttpBytes()throws Exception{
        var obs=runTls("https://wrong.example.com/",trustedClient,false);
        assertEquals("",obs.request());
    }
    @Test void untrustedCertificateNoHttpBytes()throws Exception{
        var obs=runTls("https://example.com/",untrustedClient,false);
        assertEquals("",obs.request());
    }
}
