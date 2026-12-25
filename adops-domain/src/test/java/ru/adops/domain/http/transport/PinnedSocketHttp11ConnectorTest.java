package ru.adops.domain.http.transport;

import org.junit.jupiter.api.Test;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

class PinnedSocketHttp11ConnectorTest {
    static final PublicAddress PIN=new PublicAddress(HexFormat.of().parseHex("08080808"));
    static final PublicAddress LOCAL=new PublicAddress(HexFormat.of().parseHex("7f000001"));
    static PinnedGet req(String url,PublicAddress pin,int body,int headers,int values,int deadline){
        URI u=ApprovedTargets.canonical(URI.create(url));boolean tls=u.getScheme().equals("https");
        return new PinnedGet(u,pin,u.getHost(),tls?u.getHost():null,tls?443:80,Math.min(500,deadline),Math.min(500,deadline),
            deadline,body,headers,values);
    }
    static PinnedGet request(int cap) {return req("http://example.com/a?q=1",PIN,cap,512,16,1500);}
    static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}

    private static class MemorySocket extends Socket{
        InetSocketAddress target;boolean connected,closed;int dials;PublicAddress peer=PIN;
        final ByteArrayOutputStream output=new ByteArrayOutputStream();final ByteArrayInputStream input;
        final List<Integer> timeouts=new ArrayList<>();
        MemorySocket(String response){input=new ByteArrayInputStream(ascii(response));}
        @Override public void connect(SocketAddress endpoint,int timeout){
            target=(InetSocketAddress)endpoint;dials++;connected=true;
        }
        @Override public boolean isConnected(){return connected;}
        @Override public boolean isClosed(){return closed;}
        @Override public InetAddress getInetAddress(){try{return InetAddress.getByAddress(peer.bytes());}catch(Exception e){throw new AssertionError(e);}}
        @Override public int getPort(){return target==null?0:target.getPort();}
        @Override public void setSoTimeout(int n){timeouts.add(n);}
        @Override public InputStream getInputStream(){return input;}
        @Override public OutputStream getOutputStream(){return output;}
        @Override public synchronized void close(){closed=true;}
    }
    private static PinnedSocketHttp11Connector fixture(MemorySocket socket){
        return new PinnedSocketHttp11Connector(()->socket,(SSLSocketFactory)SSLSocketFactory.getDefault());
    }

    @Test void writesOnlyFixedGetOriginFormAndLogicalHost() throws Exception{
        var socket=new MemorySocket("HTTP/1.1 200 OK\r\nContent-Length: 3\r\nX-Robots-Tag: noindex\r\nX-Robots-Tag: nofollow\r\n\r\nabc");
        var ex=fixture(socket).get(request(10));
        assertEquals(200,ex.status());assertArrayEquals(ascii("abc"),ex.body());assertTrue(ex.completeBody());
        assertEquals(PIN,ex.actualPeer());assertFalse(ex.tlsVerified());assertNull(ex.verifiedTlsName());
        assertEquals(1,socket.dials);assertFalse(socket.target.isUnresolved());assertArrayEquals(PIN.bytes(),socket.target.getAddress().getAddress());
        assertEquals(80,socket.target.getPort());assertTrue(socket.closed);
        assertEquals("GET /a?q=1 HTTP/1.1\r\nHost: example.com\r\nAccept-Encoding: identity\r\nConnection: close\r\nUser-Agent: AdOps-Guarded-HTTP/1\r\n\r\n",
            socket.output.toString(StandardCharsets.US_ASCII));
        assertEquals(List.of("noindex","nofollow"),ex.headers().stream().filter(h->h.name().equals("X-Robots-Tag")).map(Header::value).toList());
        assertTrue(socket.timeouts.stream().allMatch(t->t>0&&t<=500));assertEquals(0,PinnedSocketHttp11Connector.queuedWatchdogs());
    }
    @Test void nonPublicPinRejectedBeforeSocketConstruction(){
        int[] opens={0};var connector=new PinnedSocketHttp11Connector(()->{opens[0]++;throw new AssertionError("no open");},
            (SSLSocketFactory)SSLSocketFactory.getDefault());
        assertThrows(Unavailable.class,()->connector.get(req("http://example.com/",LOCAL,10,500,10,500)));
        assertEquals(0,opens[0]);assertEquals(End.URL_INVALID,GuardedHttpWalk.disabled().get(
            new ApprovedTargets(new ApprovedTargets.PlanIdentity("t","p","r","a".repeat(64)),java.util.Set.of(URI.create("http://example.com/")),
                new ApprovedTargets.Limits(1,0,2,10,500,10,200,200,200,500)),URI.create("http://127.0.0.1/")).end());
    }
    @Test void actualPeerMismatchPrecedesEveryHttpWrite(){
        var s=new MemorySocket("HTTP/1.1 200 OK\r\n\r\n");s.peer=LOCAL;
        assertThrows(Unavailable.class,()->fixture(s).get(request(10)));
        assertEquals(0,s.output.size());assertEquals(1,s.dials);assertTrue(s.closed);
    }
    @Test void neverFollowsRedirectOrRetries()throws Exception{
        var s=new MemorySocket("HTTP/1.1 301 Moved\r\nLocation: https://unapproved.example.org/\r\nContent-Length: 0\r\n\r\n");
        assertEquals(301,fixture(s).get(request(10)).status());assertEquals(1,s.dials);
    }
    @Test void contentLengthCapNeverReadsBeyondBodyBudget()throws Exception{
        var s=new MemorySocket("HTTP/1.1 200 OK\r\nContent-Length: 6\r\n\r\nabcdef");
        var e=fixture(s).get(request(3));
        assertArrayEquals(ascii("abc"),e.body());assertFalse(e.completeBody());assertEquals(3,s.input.available());
    }
    @Test void closeDelimitedCapConservativelyIncomplete()throws Exception{
        var s=new MemorySocket("HTTP/1.0 200 OK\r\n\r\nabc");
        assertFalse(fixture(s).get(request(3)).completeBody());
        var shortBody=new MemorySocket("HTTP/1.0 200 OK\r\n\r\nabc");
        assertTrue(fixture(shortBody).get(request(4)).completeBody());
    }
    @Test void chunkedDecodesOnlyFramingWithinByteBudget()throws Exception{
        var s=new MemorySocket("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n3\r\ncde\r\n0\r\n\r\n");
        var e=fixture(s).get(request(5));assertArrayEquals(ascii("abcde"),e.body());assertTrue(e.completeBody());
        var capped=new MemorySocket("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nabcde\r\n0\r\n\r\n");
        e=fixture(capped).get(request(3));assertArrayEquals(ascii("abc"),e.body());assertFalse(e.completeBody());
        assertEquals("de\r\n0\r\n\r\n",new String(capped.input.readAllBytes(),StandardCharsets.US_ASCII));
    }
    @Test void malformedFramingAndUnsupportedCompressionFailClosed(){
        for(String response:List.of(
            "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\n\r\n",
            "HTTP/1.1 101 Switching Protocols\r\n\r\n","HTTP/2 200 OK\r\n\r\n",
            "HTTP/1.1 200 OK\nContent-Length: 0\n\n",
            "HTTP/1.1 200 OK\r\nContent-Length : 0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n  fold\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nContent-Length: 0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nTransfer-Encoding: chunked\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\na",
            "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\n\r\nzip",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip, chunked\r\n\r\n",
            "HTTP/1.0 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1;ext=x\r\na\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1\r\naXX0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\nX-Robots-Tag: noindex\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nTrailer: X-Robots-Tag\r\n\r\n0\r\n\r\n",
            "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n")){
            var s=new MemorySocket(response);
            assertThrows(Unavailable.class,()->fixture(s).get(request(10)),response);
            assertTrue(s.closed);assertEquals(1,s.dials);
        }
    }
    @Test void headerCountAndControlBudgetBoundBeforeBody(){
        var count=new MemorySocket("HTTP/1.1 200 OK\r\nX-A: 1\r\nX-B: 2\r\n\r\nabc");
        assertThrows(Unavailable.class,()->fixture(count).get(req("http://example.com/",PIN,10,500,1,1000)));
        var longLine=new MemorySocket("HTTP/1.1 200 OK\r\nX-A: "+"x".repeat(200)+"\r\n\r\nabc");
        int total=longLine.input.available();
        assertThrows(Unavailable.class,()->fixture(longLine).get(req("http://example.com/",PIN,10,32,8,1000)));
        assertEquals(total-32,longLine.input.available());
        var chunkControl=new MemorySocket("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n1\r\na\r\n1\r\nb\r\n0\r\n\r\n");
        assertThrows(Unavailable.class,()->fixture(chunkControl).get(req("http://example.com/",PIN,10,55,8,1000)));
    }
    @Test void status304NoBodyDespiteLengthHeader()throws Exception{
        var s=new MemorySocket("HTTP/1.1 304 Not Modified\r\nContent-Length: 123\r\n\r\n");
        var ex=fixture(s).get(request(2));assertEquals(304,ex.status());assertTrue(ex.completeBody());assertEquals(0,ex.bodySize());
    }
    @Test void watchdogClosesRawSocketDuringBlockedWriteAndCancelsTask(){
        var closeLatch=new CountDownLatch(1);
        var s=new MemorySocket("") {
            @Override public OutputStream getOutputStream(){return new OutputStream(){
                @Override public void write(int b)throws IOException{
                    try{if(!closeLatch.await(2,TimeUnit.SECONDS))throw new IOException("watchdog absent");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                    throw new IOException("closed");
                }
            };}
            @Override public synchronized void close(){super.close();closeLatch.countDown();}
        };
        long start=System.nanoTime();
        assertThrows(Unavailable.class,()->fixture(s).get(req("http://example.com/",PIN,10,500,16,80)));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<1500);
        assertTrue(s.closed);assertEquals(0,PinnedSocketHttp11Connector.queuedWatchdogs());
    }
    @Test void resolverPreservesRawAnswersAndRequiresCompleteDualQuery()throws Exception{
        byte[] raw=PIN.bytes();var a=new ControlledRawDnsResolver.Record(ControlledRawDnsResolver.Type.A,raw);raw[0]=127;
        var aaaa=new ControlledRawDnsResolver.Record(ControlledRawDnsResolver.Type.AAAA,HexFormat.of().parseHex("26064700470000000000000000001111"));
        var resolver=new ControlledRawDnsResolver((q,t,n)->new ControlledRawDnsResolver.Answers(q,true,true,List.of(a,aaaa)));
        assertEquals(List.of(PIN,new PublicAddress(aaaa.address())),resolver.resolveAll("example.com.",100,4));
        for(var bad:List.of(new ControlledRawDnsResolver.Answers("example.com.",true,false,List.of(a)),
            new ControlledRawDnsResolver.Answers("other.example.com.",true,true,List.of(a)),
            new ControlledRawDnsResolver.Answers("example.com.",true,true,List.of(a,
                new ControlledRawDnsResolver.Record(ControlledRawDnsResolver.Type.AAAA,HexFormat.of().parseHex("00000000000000000000ffff08080808")))))){
            assertThrows(Unavailable.class,()->new ControlledRawDnsResolver((q,t,n)->bad).resolveAll("example.com.",100,4));
        }
    }
}
