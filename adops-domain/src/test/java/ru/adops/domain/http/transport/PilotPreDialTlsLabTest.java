package ru.adops.domain.http.transport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.net.ssl.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.DnsWireCodecTest.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Test-local mapped numeric sockets + actual TLS. Never performs a public/provider connection. */
class PilotPreDialTlsLabTest {
    @TempDir static Path temp;
    static final PublicAddress PIN=new PublicAddress(new byte[]{8,8,8,8});
    static final InetAddress LOOP;
    static final String HOST="example.com";
    static final URI ORIGIN=URI.create("https://"+HOST);
    static final char[] PW="fixture-only".toCharArray();
    static SSLContext serverContext,clientContext;
    static {try{LOOP=InetAddress.getByAddress(new byte[]{127,0,0,1});}catch(Exception e){throw new AssertionError(e);}}
    @BeforeAll static void certificate()throws Exception{
        Path ks=temp.resolve("pilot.p12");
        var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN="+HOST,"-ext","SAN=dns:"+HOST,
            "-validity","30","-storetype","PKCS12","-keystore",ks.toString(),"-storepass",new String(PW),"-keypass",new String(PW)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();fail("Test-only keytool timeout");}
        assertEquals(0,p.exitValue());
        KeyStore keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(ks)){keys.load(in,PW);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PW);
        serverContext=SSLContext.getInstance("TLS","SunJSSE");serverContext.init(km.getKeyManagers(),null,null);
        var trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        var tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(trust);
        clientContext=SSLContext.getInstance("TLS","SunJSSE");clientContext.init(new KeyManager[0],tm.getTrustManagers(),null);
    }
    static final class Lab implements AutoCloseable {
        final SSLServerSocket server; final ExecutorService exec=Executors.newVirtualThreadPerTaskExecutor(); final Future<List<byte[]>> requests;
        final AtomicInteger dials=new AtomicInteger(); final int logicalPort;final List<Socket> opened=new CopyOnWriteArrayList<>();
        Lab(int logicalPort,int expected,Function<Integer,Boolean> dns)throws Exception{
            this.logicalPort=logicalPort;server=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket();server.bind(new InetSocketAddress(LOOP,0));server.setSoTimeout(3500);
            requests=exec.submit(()->{var out=new ArrayList<byte[]>();
                for(int i=0;i<expected;i++)try(SSLSocket peer=(SSLSocket)server.accept()){
                    peer.setSoTimeout(3000);SSLParameters p=peer.getSSLParameters();p.setApplicationProtocols(new String[]{logicalPort==853?"dot":"http/1.1"});peer.setSSLParameters(p);peer.startHandshake();
                    assertTrue(((ExtendedSSLSession)peer.getSession()).getRequestedServerNames().stream().anyMatch(x->x instanceof SNIHostName sh&&HOST.equals(sh.getAsciiName())));
                    if(dns.apply(i)){
                        DataInputStream in=new DataInputStream(peer.getInputStream());int n=in.readUnsignedShort();byte[] raw=in.readNBytes(n);assertEquals(n,raw.length);out.add(raw);
                        int type=i==0?DnsWireCodec.A:DnsWireCodec.AAAA;
                        var q=DnsWireCodec.query((raw[0]&255)*256+(raw[1]&255),HOST+".",type);assertArrayEquals(q.bytes(),raw);
                        byte[] packet=type==DnsWireCodec.A?response(q,FLAGS,1,0,0,rr(type,PIN.bytes())):response(q,FLAGS,0,0,0);
                        DataOutputStream os=new DataOutputStream(peer.getOutputStream());os.writeShort(packet.length);os.write(packet);os.flush();
                    }else{
                        var in=peer.getInputStream();var req=new ByteArrayOutputStream();while(req.size()<8192){int c=in.read();if(c<0)break;req.write(c);if(req.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n"))break;}
                        var raw=req.toString(StandardCharsets.US_ASCII);assertTrue(raw.contains("Host: "+HOST+"\r\n"));
                        if(raw.startsWith("POST ")){int len=Integer.parseInt(raw.lines().filter(l->l.startsWith("Content-Length: ")).findFirst().orElseThrow().substring(16));assertTrue(len<4096);req.write(in.readNBytes(len));}
                        out.add(req.toByteArray());peer.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}".getBytes(StandardCharsets.US_ASCII));peer.getOutputStream().flush();
                    }
                }return out;});
        }
        Socket socket(){
            Socket s=new Socket(Proxy.NO_PROXY){
                InetSocketAddress requested;
                @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
                    requested=(InetSocketAddress)endpoint;assertFalse(requested.isUnresolved());assertArrayEquals(PIN.bytes(),requested.getAddress().getAddress());assertEquals(logicalPort,requested.getPort());dials.incrementAndGet();
                    super.connect(new InetSocketAddress(LOOP,server.getLocalPort()),timeout);
                }
                @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
                @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
            };opened.add(s);return s;
        }
        List<byte[]> observed()throws Exception{return requests.get(5,TimeUnit.SECONDS);}
        public void close()throws IOException{server.close();exec.shutdownNow();}
        void settled(int count)throws Exception{assertEquals(count,dials.get());assertEquals(count,observed().size());for(Socket s:opened)assertTrue(s.isClosed());}
    }
    static Runnable permission(AtomicBoolean allowed,AtomicInteger checks){return ()->{checks.incrementAndGet();if(!allowed.get())throw new IllegalStateException("fixture denied");};}
    static char[] key(String s){return s.toCharArray();}
    static SSLSocketFactory tls(){return clientContext.getSocketFactory();}
    @Test void allFourProvidersPermitOnePhysicalReadThenPolicyRevocationDeniesBeforeSecondDial()throws Exception{
        for(String provider:List.of("crawlseo","canonry","openseo","elmo")){
            try(var lab=new Lab(443,1,n->false)){
                var active=new AtomicBoolean(true);var checks=new AtomicInteger();Runnable beforeDial=permission(active,checks);
                UUID prompt=UUID.randomUUID(),run=UUID.randomUUID();
                switch(provider){
                    case "crawlseo"->{var c=new CrawlSeoPinnedHttp11(new CrawlSeoPinnedHttp11.Config(ORIGIN,PIN,"site1"),lab::socket,tls());
                        assertEquals(200,c.get("crawl1",100,key("fixture-key"),3000,1024,beforeDial).status());
                        active.set(false);assertThrows(CrawlSeoPinnedHttp11.Failure.class,()->c.get("crawl1",100,key("fixture-key"),3000,1024,beforeDial));}
                    case "canonry"->{var c=new CanonryPinnedHttp11(new CanonryPinnedHttp11.Config(ORIGIN,PIN,"proj1","run1"),lab::socket,tls(),beforeDial);
                        assertEquals(200,c.get(CanonryPinnedHttp11.Route.PROJECT,null,key("fixture-key"),3000,1024).status());
                        active.set(false);assertThrows(CanonryPinnedHttp11.Failure.class,()->c.get(CanonryPinnedHttp11.Route.SCORE,null,key("fixture-key"),3000,1024));}
                    case "openseo"->{var c=new OpenSeoPinnedHttp11(new OpenSeoPinnedHttp11.Config(ORIGIN,PIN,"proj1","audit1"),lab::socket,tls(),beforeDial);
                        assertEquals(200,c.post(OpenSeoPinnedHttp11.Route.LIST,1,null,key("oseo_fixture-key"),3000,1024).status());
                        active.set(false);assertThrows(OpenSeoPinnedHttp11.Failure.class,()->c.post(OpenSeoPinnedHttp11.Route.PAGES,2,1,key("oseo_fixture-key"),3000,1024));}
                    case "elmo"->{var c=new ElmoPinnedHttp11(new ElmoPinnedHttp11.Config(ORIGIN,PIN,"brand1",prompt,run),lab::socket,tls(),beforeDial);
                        assertEquals(200,c.get(ElmoPinnedHttp11.Route.ME,key("elmo_fixture-key"),3000,1024).status());
                        active.set(false);assertThrows(ElmoPinnedHttp11.Failure.class,()->c.get(ElmoPinnedHttp11.Route.BRAND,key("elmo_fixture-key"),3000,1024));}
                    default->throw new AssertionError();
                }
                assertEquals(2,checks.get());lab.settled(1);String raw=new String(lab.observed().getFirst(),StandardCharsets.US_ASCII);assertTrue(raw.contains("Authorization: Bearer "));assertTrue(raw.startsWith(provider.equals("openseo")?"POST /mcp ":"GET /api/v1/"));
            }
        }
    }
    @Test void firstDeniedAndLateAuthorizationNoSocketConnect()throws Exception{
        try(var lab=new Lab(443,0,n->false)){
            var active=new AtomicBoolean(false);var checks=new AtomicInteger();var c=new CrawlSeoPinnedHttp11(new CrawlSeoPinnedHttp11.Config(ORIGIN,PIN,"site1"),lab::socket,tls(),permission(active,checks));
            assertThrows(CrawlSeoPinnedHttp11.Failure.class,()->c.get("crawl1",100,key("fixture-key"),1000,1024));assertEquals(1,checks.get());
            // A late successful callback does not reset a consumed budget.
            var late=new CrawlSeoPinnedHttp11(new CrawlSeoPinnedHttp11.Config(ORIGIN,PIN,"site1"),lab::socket,tls(),()->{try{Thread.sleep(100);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}});
            assertThrows(CrawlSeoPinnedHttp11.Failure.class,()->late.get("crawl1",100,key("fixture-key"),20,1024));lab.settled(0);
        }
    }
    @Test void doTTwoPhysicalQueriesAndHttpsShareAuthorizationRevocationBoundary()throws Exception{
        var checks=new AtomicInteger();var active=new AtomicBoolean(true);Runnable permit=permission(active,checks);
        try(var dns=new Lab(853,2,n->true);var http=new Lab(443,1,n->false)){
            var resolver=new ControlledRawDnsResolver(new AuthenticatedDnsOverTls(new AuthenticatedDnsOverTls.Config(PIN,HOST,"lab","v1"),dns::socket,tls(),Clock.systemUTC(),permit));
            assertEquals(List.of(PIN),resolver.resolveAll(HOST+".",3000,8));
            var connector=new PinnedSocketHttp11Connector(http::socket,tls(),permit);
            var request=new PinnedGet(URI.create("https://"+HOST+"/"),PIN,HOST,HOST,443,1000,1000,3000,1024,4096,16);
            assertEquals(200,connector.get(request).status());active.set(false);assertThrows(Unavailable.class,()->connector.get(request));dns.settled(2);http.settled(1);assertEquals(4,checks.get());
        }
    }
    @Test void revokedBetweenAddressFamiliesNeverDialsAaaaOrHttp()throws Exception{
        var checks=new AtomicInteger();Runnable one=()->{if(checks.incrementAndGet()>1)throw new IllegalStateException("fixture revoked");};
        try(var dns=new Lab(853,1,n->true);var http=new Lab(443,0,n->false)){
            var resolver=new ControlledRawDnsResolver(new AuthenticatedDnsOverTls(new AuthenticatedDnsOverTls.Config(PIN,HOST,"lab","v1"),dns::socket,tls(),Clock.systemUTC(),one));
            assertThrows(Unavailable.class,()->resolver.resolveAll(HOST+".",3000,8));dns.settled(1);http.settled(0);assertEquals(2,checks.get());
        }
    }
}
