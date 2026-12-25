package ru.adops.domain.http.transport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.adops.domain.scope.TrustedDnsTxtResolver;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.DnsWireCodecTest.*;
import static ru.adops.domain.scope.OwnershipVerificationPolicy.*;

class AuthenticatedDnsOverTlsFixtureTest {
    @TempDir static Path temp;
    static SSLContext serverContext,trustedClient,untrustedClient;
    static final PublicAddress PIN=new PublicAddress(hex("08080808"));
    static final InetAddress LOOPBACK;
    static final char[] PASSWORD="fixture-only".toCharArray();
    static final String RESOLVER="resolver.example.com", TARGET="example.com.", ABSOLUTE="_adops-verify.example.com.";
    static final Instant NOW=Instant.parse("2026-01-02T03:04:05Z");
    static final String TOKEN="aB0123456789_-abcdefghijklmnopqrstuvwxyzABC";
    static {try{LOOPBACK=InetAddress.getByAddress(hex("7f000001"));}catch(Exception e){throw new AssertionError(e);}}

    @BeforeAll static void ephemeralCertificate()throws Exception{
        Path keyStore=temp.resolve("dot-lab.p12");
        Path keytool=Path.of(System.getProperty("java.home"),"bin","keytool");
        var p=new ProcessBuilder(keytool.toString(),"-genkeypair","-noprompt","-alias","fixture",
            "-keyalg","RSA","-keysize","2048","-dname","CN="+RESOLVER,"-ext","SAN=dns:"+RESOLVER,
            "-validity","30","-storetype","PKCS12","-keystore",keyStore.toString(),"-storepass",new String(PASSWORD),
            "-keypass",new String(PASSWORD)).redirectErrorStream(true).start();
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroyForcibly();fail("Test-only keytool timed out");}
        assertEquals(0,p.exitValue(),new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        KeyStore keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(keyStore)){keys.load(in,PASSWORD);}
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(keys,PASSWORD);
        serverContext=SSLContext.getInstance("TLS","SunJSSE");serverContext.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        TrustManagerFactory tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init(trust);
        trustedClient=SSLContext.getInstance("TLS","SunJSSE");trustedClient.init(new KeyManager[0],tm.getTrustManagers(),null);
        TrustManagerFactory normal=TrustManagerFactory.getInstance("PKIX","SunJSSE");normal.init((KeyStore)null);
        untrustedClient=SSLContext.getInstance("TLS","SunJSSE");untrustedClient.init(new KeyManager[0],normal.getTrustManagers(),null);
    }

    /** Test-only mapping: exercises actual JSSE/DoT framing on loopback while asserting the
     * production adapter supplied a resolved numeric logical pin:853. This is not a real
     * production kernel/egress proof. No public target is ever connected. */
    private static final class MappedSocket extends Socket{
        final int fixturePort;InetSocketAddress requested;int dials;
        MappedSocket(int fixturePort){super(Proxy.NO_PROXY);this.fixturePort=fixturePort;}
        @Override public void connect(SocketAddress endpoint,int timeout)throws IOException{
            requested=(InetSocketAddress)endpoint;dials++;
            assertFalse(requested.isUnresolved());assertArrayEquals(PIN.bytes(),requested.getAddress().getAddress());
            assertEquals(853,requested.getPort());
            super.connect(new InetSocketAddress(LOOPBACK,fixturePort),timeout);
            assertEquals(LOOPBACK,super.getInetAddress());
        }
        @Override public InetAddress getInetAddress(){return requested==null?super.getInetAddress():requested.getAddress();}
        @Override public int getPort(){return requested==null?super.getPort():requested.getPort();}
    }
    private record Observed(boolean handshake,String sni,byte[] query,byte[] response){}
    @FunctionalInterface interface Action<R>{R run(AuthenticatedDnsOverTls adapter)throws Exception;}
    private record Lab<R>(R result,List<Observed> observed){}

    private <R> Lab<R> lab(SSLContext client,String name,List<Function<byte[],byte[]>> replies,Action<R> action)throws Exception{
        try(SSLServerSocket server=(SSLServerSocket)serverContext.getServerSocketFactory().createServerSocket()){
            server.bind(new InetSocketAddress(LOOPBACK,0));server.setSoTimeout(3500);
            try(var service=Executors.newVirtualThreadPerTaskExecutor()){
                Future<List<Observed>> future=service.submit(()->{
                    var observations=new ArrayList<Observed>();
                    for(var respond:replies){
                        try(SSLSocket peer=(SSLSocket)server.accept()){
                            peer.setSoTimeout(3000);SSLParameters params=peer.getSSLParameters();params.setApplicationProtocols(new String[]{"dot"});peer.setSSLParameters(params);
                            try{peer.startHandshake();}
                            catch(IOException ex){observations.add(new Observed(false,"",new byte[0],new byte[0]));continue;}
                            var session=(ExtendedSSLSession)peer.getSession();
                            String sni=session.getRequestedServerNames().stream().filter(n->n instanceof SNIHostName)
                                .map(n->((SNIHostName)n).getAsciiName()).findFirst().orElse("");
                            byte[] query;
                            try{query=readFrame(peer.getInputStream());}
                            catch(IOException ex){observations.add(new Observed(true,sni,new byte[0],new byte[0]));continue;}
                            byte[] wire=respond.apply(query);
                            if(wire!=null){
                                try{peer.getOutputStream().write(wire);peer.getOutputStream().flush();}catch(IOException ignored){}
                            }else{
                                // Deliberately never send a frame; expect the actual deadline/read timeout to close.
                                try{peer.getInputStream().read();}catch(IOException ignored){}
                            }
                            observations.add(new Observed(true,sni,query,wire==null?new byte[0]:wire));
                        }
                    }
                    return observations;
                });
                var sockets=new ArrayList<MappedSocket>();
                var adapter=new AuthenticatedDnsOverTls(new AuthenticatedDnsOverTls.Config(PIN,name,"lab-resolver","lab-v1"),()->{
                    var s=new MappedSocket(server.getLocalPort());sockets.add(s);return s;
                },client.getSocketFactory(),Clock.fixed(NOW,ZoneOffset.UTC));
                R result=action.run(adapter);
                List<Observed> observed=future.get(6,TimeUnit.SECONDS);
                assertEquals(replies.size(),sockets.size());assertEquals(replies.size(),observed.size());
                for(var s:sockets){assertEquals(1,s.dials);assertTrue(s.isClosed());}
                assertEquals(0,AuthenticatedDnsOverTls.queuedWatchdogs());
                return new Lab<>(result,List.copyOf(observed));
            }
        }
    }

    private static byte[] readFrame(InputStream in)throws IOException{
        int hi=in.read(),lo=in.read();if(hi<0||lo<0)throw new EOFException();
        int n=(hi<<8)|lo;byte[] bytes=in.readNBytes(n);if(bytes.length!=n)throw new EOFException();return bytes;
    }
    private static byte[] frame(byte[] packet){return concat(new byte[]{(byte)(packet.length>>>8),(byte)packet.length},packet);}
    private static DnsWireCodec.Query requireQuery(byte[] actual,String absolute,int type){
        assertTrue(actual.length>=12);
        var q=DnsWireCodec.query((actual[0]&255)*256+(actual[1]&255),absolute,type);
        assertArrayEquals(q.bytes(),actual);return q;
    }
    private static UUID id(int n){return new UUID(0,n);}
    private static ClaimSnapshot claim()throws Exception{
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(TOKEN.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        return new ClaimSnapshot(id(1),id(2),id(3),id(4),"example.com",digest,NOW.minusSeconds(60),NOW.plusSeconds(60),false);
    }
    private static void sourceIdentity(Observed o){assertTrue(o.handshake());assertEquals(RESOLVER,o.sni());}

    @Test void actualTlsTxtFrameReceiptDigestExactQuestionAndMatch()throws Exception{
        var snapshot=claim();var q=question(snapshot);
        var lab=lab(trustedClient,RESOLVER,List.of(bytes->{
            var expected=requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT);
            return frame(response(expected,FLAGS,1,0,0,rr(DnsWireCodec.TXT,txt(TOKEN.substring(0,20),TOKEN.substring(20)))));
        }),a->a.resolve(q,5000,65536));
        var receipt=lab.result();sourceIdentity(lab.observed().getFirst());
        byte[] raw=Arrays.copyOfRange(lab.observed().getFirst().response(),2,lab.observed().getFirst().response().length);
        assertEquals(raw.length,receipt.responseBytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)),receipt.responseSha256());
        assertTrue(matchesQuestion(receipt,q));assertEquals(Source.CONTROLLED_DNS_TXT,receipt.source());
        assertEquals("lab-resolver",receipt.resolverId());assertEquals("lab-v1",receipt.resolverRevision());
        assertFalse(receipt.traceId().isBlank());assertEquals(NOW,receipt.observedAt());
        assertTrue(receipt.complete());assertFalse(receipt.aliasEncountered());assertEquals(0,receipt.rcode());
        assertEquals(Decision.MATCHED_CONTROLLED,evaluate(snapshot,receipt,NOW));assertFalse(evaluate(snapshot,receipt,NOW).productionEligible());
    }
    @Test void actualDualFamilyCompleteOneNodataUnderSharedDeadline()throws Exception{
        var lab=lab(trustedClient,RESOLVER,List.of(bytes->frame(response(requireQuery(bytes,TARGET,DnsWireCodec.A),FLAGS,1,0,0,
            rr(DnsWireCodec.A,hex("08080808")))),bytes->frame(response(requireQuery(bytes,TARGET,DnsWireCodec.AAAA),FLAGS,0,0,0))),
            a->new ControlledRawDnsResolver(a).resolveAll(TARGET,5000,4));
        assertEquals(List.of(PIN),lab.result());assertEquals(2,lab.observed().size());
        lab.observed().forEach(AuthenticatedDnsOverTlsFixtureTest::sourceIdentity);
        assertEquals(2,AuthenticatedDnsOverTls.WIRE_QUERIES_PER_ADDRESS_LOOKUP);
    }
    @Test void actualMixedPublicMappedFamilyRejected()throws Exception{
        var lab=lab(trustedClient,RESOLVER,List.of(bytes->frame(response(requireQuery(bytes,TARGET,DnsWireCodec.A),FLAGS,1,0,0,
            rr(DnsWireCodec.A,hex("08080808")))),bytes->frame(response(requireQuery(bytes,TARGET,DnsWireCodec.AAAA),FLAGS,1,0,0,
            rr(DnsWireCodec.AAAA,hex("00000000000000000000ffff08080808"))))),
            a->{assertThrows(GuardedHttpWalk.Unavailable.class,()->new ControlledRawDnsResolver(a).resolveAll(TARGET,5000,4));return false;});
        assertFalse(lab.result());assertEquals(2,lab.observed().size());
    }
    @Test void actualAliasOrPrivateFirstFamilyStopsWithoutSecondQuestion()throws Exception{
        for(byte[] answer:List.of(rr(5,name("alias.example.com.")),rr(DnsWireCodec.A,hex("7f000001")))){
            var lab=lab(trustedClient,RESOLVER,List.of(bytes->frame(response(requireQuery(bytes,TARGET,DnsWireCodec.A),FLAGS,1,0,0,answer))),
                a->{assertThrows(GuardedHttpWalk.Unavailable.class,()->a.bothTypes(TARGET,5000,4));return false;});
            assertFalse(lab.result());assertEquals(1,lab.observed().size());
        }
    }
    @Test void actualNxDomainAndTruncatedTxtObservationsNotMatch()throws Exception{
        var snapshot=claim();var q=question(snapshot);
        var nx=lab(trustedClient,RESOLVER,List.of(bytes->frame(response(requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT),FLAGS|3,0,0,0))),
            a->a.resolve(q,5000,65536));
        assertEquals(Decision.NXDOMAIN,evaluate(snapshot,nx.result(),NOW));
        var tc=lab(trustedClient,RESOLVER,List.of(bytes->frame(response(requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT),FLAGS|0x0200,100,0,0))),
            a->a.resolve(q,5000,65536));
        assertTrue(tc.result().truncated());assertFalse(tc.result().complete());assertEquals(Decision.INCOMPLETE,evaluate(snapshot,tc.result(),NOW));
    }
    @Test void wrongTlsHostnameAndUntrustedCertificateNoDnsBytes()throws Exception{
        for(boolean wrong:List.of(true,false)){
            var lab=lab(wrong?trustedClient:untrustedClient,wrong?"wrong.example.com":RESOLVER,List.of(bytes->{throw new AssertionError("no query");}),
                a->{assertThrows(TrustedDnsTxtResolver.Unavailable.class,()->a.resolve(question(claim()),3000,65536));return false;});
            assertFalse(lab.result());assertEquals(0,lab.observed().getFirst().query().length);
        }
    }
    @Test void oversizedFrameAndDeadlineCloseWithoutFallback()throws Exception{
        var oversized=lab(trustedClient,RESOLVER,List.of(bytes->{
            requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT);return hex("1000"); // length 4096, body omitted
        }),a->{assertThrows(TrustedDnsTxtResolver.Unavailable.class,()->a.resolve(question(claim()),3000,128));return false;});
        assertFalse(oversized.result());
        var timed=lab(trustedClient,RESOLVER,List.of(bytes->{requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT);return null;}),
            a->{assertThrows(TrustedDnsTxtResolver.Unavailable.class,()->a.resolve(question(claim()),1200,65536));return false;});
        assertFalse(timed.result());assertEquals(1,timed.observed().size());
    }
    @Test void wrongPeerFailsBeforeTlsOrDnsWrite(){
        class WrongPeerSocket extends Socket {
            boolean connected,closed;int dials;
            @Override public void connect(SocketAddress endpoint,int timeout){
                var target=(InetSocketAddress)endpoint;assertArrayEquals(PIN.bytes(),target.getAddress().getAddress());
                assertEquals(853,target.getPort());dials++;connected=true;
            }
            @Override public boolean isConnected(){return connected;}
            @Override public boolean isClosed(){return closed;}
            @Override public InetAddress getInetAddress(){return LOOPBACK;}
            @Override public int getPort(){return 853;}
            @Override public InputStream getInputStream(){throw new AssertionError("no TLS/DNS read");}
            @Override public OutputStream getOutputStream(){throw new AssertionError("no TLS/DNS write");}
            @Override public synchronized void close(){closed=true;}
        }
        var s=new WrongPeerSocket();
        var a=new AuthenticatedDnsOverTls(new AuthenticatedDnsOverTls.Config(PIN,RESOLVER,"r","v"),()->s,
            trustedClient.getSocketFactory(),Clock.fixed(NOW,ZoneOffset.UTC));
        assertThrows(TrustedDnsTxtResolver.Unavailable.class,()->a.resolve(question(claim()),1000,65536));
        assertEquals(1,s.dials);assertTrue(s.closed);assertEquals(0,AuthenticatedDnsOverTls.queuedWatchdogs());
    }
    @Test void wrongTransactionOverActualTlsNeverProducesReceipt()throws Exception{
        var lab=lab(trustedClient,RESOLVER,List.of(bytes->{
            var expected=requireQuery(bytes,ABSOLUTE,DnsWireCodec.TXT);
            byte[] wrong=response(expected,FLAGS,1,0,0,rr(DnsWireCodec.TXT,txt(TOKEN)));
            wrong[0]^=1;return frame(wrong);
        }),a->{assertThrows(TrustedDnsTxtResolver.Unavailable.class,()->a.resolve(question(claim()),3000,65536));return false;});
        assertFalse(lab.result());assertEquals(1,lab.observed().size());
    }
    @Test void actualDualFamilyDeadlineIsSharedNotReset()throws Exception{
        long start=System.nanoTime();
        var lab=lab(trustedClient,RESOLVER,List.of(bytes->{
            var expected=requireQuery(bytes,TARGET,DnsWireCodec.A);
            try{Thread.sleep(1000);}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new AssertionError(ex);}
            return frame(response(expected,FLAGS,1,0,0,rr(DnsWireCodec.A,hex("08080808"))));
        },bytes->{requireQuery(bytes,TARGET,DnsWireCodec.AAAA);return null;}),
            a->{assertThrows(GuardedHttpWalk.Unavailable.class,()->a.bothTypes(TARGET,3000,4));return false;});
        assertFalse(lab.result());assertEquals(2,lab.observed().size());
        // A per-family reset would wait at least 4s even ignoring handshake overhead.
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<3900);
    }
    @Test void privateResolverPinAndUncanonicalTlsNameRejectedBeforeConstruction()throws Exception{
        assertThrows(IllegalArgumentException.class,()->new AuthenticatedDnsOverTls.Config(new PublicAddress(hex("7f000001")),RESOLVER,"r","v"));
        assertThrows(IllegalArgumentException.class,()->new AuthenticatedDnsOverTls.Config(PIN,"Resolver.Example.com","r","v"));
        var a=AuthenticatedDnsOverTls.systemTrust(new AuthenticatedDnsOverTls.Config(PIN,RESOLVER,"r","v"));
        assertEquals(Source.CONTROLLED_DNS_TXT,a.source());assertEquals(853,AuthenticatedDnsOverTls.PORT);
        // No resolution/connect call on production factory.
    }
}
