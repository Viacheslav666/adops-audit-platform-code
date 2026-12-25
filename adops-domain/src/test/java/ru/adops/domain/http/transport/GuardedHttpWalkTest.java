package ru.adops.domain.http.transport;

import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;
import static ru.adops.domain.http.transport.ApprovedTargets.*;

class GuardedHttpWalkTest {
    static URI u(String s) { return URI.create(s); }
    static final URI HTTP=u("http://www.example.com/page?part=1"), HTTPS=u("https://example.com/page?part=1");
    static final PublicAddress P1=ip("08080808"), P2=ip("01010101");
    static PublicAddress ip(String hex) { return new PublicAddress(HexFormat.of().parseHex(hex)); }
    static Limits caps(int requests,int redirects,int body) {
        return new Limits(requests,redirects,4,body,256,12,100,100,100,500);
    }
    static ApprovedTargets scope(URI... uris) { return new ApprovedTargets(
        new PlanIdentity("tenant", "project", "run", "a".repeat(64)),Set.of(uris),caps(4,3,1024)); }
    static Exchange receipt(PinnedGet r,int status,List<Header> headers,byte... body) {
        return new Exchange(r.pin(),r.tlsServerName(),r.tlsServerName()!=null,status,headers,body,true);
    }
    static Header location(String target){ return new Header("Location",target); }
    static final AdmissionGate FIXTURE_GATE=(id,target,phase,budget)->true;
    static class Fixture {
        final List<String> dnsCalls=new ArrayList<>();
        final List<PinnedGet> requests=new ArrayList<>();
        final Map<String,List<PublicAddress>> dns=new HashMap<>();
        java.util.function.Function<PinnedGet,Exchange> responder=r->receipt(r,200,List.of());
        GuardedHttpWalk walk() { return new GuardedHttpWalk((h,t,m)->{
            dnsCalls.add(h); return dns.getOrDefault(h,List.of(P1));},r->{requests.add(r);return responder.apply(r);},FIXTURE_GATE);}
    }

    @Test void strictPublicDnsCanonicalization() {
        assertEquals(HTTPS,canonical(u("HTTPS://EXAMPLE.COM:443/page?part=1")));
        assertEquals(u("http://example.com/"),canonical(u("http://example.com")));
        for(String url:List.of("file:///etc/passwd","gopher://example.com/","http://user@example.com/",
            "http://example.com:81/","https://example.com:80/","http://example.com./",
            "http://127.0.0.1/","http://[::1]/","http://0x7f.0x0.0x0.0x1/",
            "http://localhost/","http://host.internal/","http://host.local/",
            "http://example.com/a/%2e%2e/b","http://example.com/a/../b","http://example.com/a//b",
            "http://example.com/?q=%00","http://example.com/a#frag","http://example.com:080/",
            "http://example.com/a;param","http://example.com:"))
            assertThrows(RuntimeException.class,()->canonical(u(url)),url);
    }
    @Test void noScopeInheritanceOrQueryRewrite() {
        var s=scope(HTTPS);
        assertFalse(s.permits(u("https://www.example.com/page?part=1")));
        assertFalse(s.permits(u("https://example.com/page?part=2")));
        assertFalse(s.permits(u("https://example.com/page")));
        assertFalse(s.permits(u("https://example.com/page/?part=1")));
        assertFalse(s.permits(u("http://example.com/page?part=1")));
    }
    @Test void redirectSyntaxBeforeNormalization() {
        var start=u("https://example.com/p/a");
        assertEquals(u("https://example.com/p/a?q=1"),resolveRedirect(start,"?q=1"));
        assertEquals(u("https://example.com/p/b"),resolveRedirect(start,"b"));
        assertEquals(u("https://example.com/p"),resolveRedirect(start,"/p"));
        for(String loc:List.of("../b","./b","/a/../b","/%2e%2e/b","/a\\b","#frag",
            " https://example.com/","https://u@example.com/","https://example.com:81/"))
            assertThrows(RuntimeException.class,()->resolveRedirect(start,loc),loc);
    }
    @Test void forbiddenAddressRangesIncludingMappedAndCloudMetadata() {
        for(String s:List.of("00000000","0a000001","64400001","647fffff","7f000001","a9fea9fe",
            "a83f8110","ac100001","ac1fffff","c0000008","c0000201","c01fc401","c034c101","c0586301",
            "c0a80001","c0af3001","c6120001","c6336401","cb007101","e0000001","ffffffff",
            "00000000000000000000000000000000","00000000000000000000000000000001",
            "00000000000000000000ffff7f000001","00000000000000000000ffff08080808",
            "0064ff9b000000000000000008080808","fd000000000000000000000000000001",
            "fe800000000000000000000000000001","ff020000000000000000000000000001",
            "20010000000000000000000000000001","20010db8000000000000000000000001",
            "20020808080800000000000000000001","3fff0000000000000000000000000001"))
            assertFalse(ip(s).isPublic(),s);
        assertTrue(P1.isPublic()); assertTrue(ip("26064700470000000000000000001111").isPublic());
        assertTrue(ip("20014860486000000000000000008888").isPublic());
    }
    @Test void rawAddressIsImmutable() {
        byte[] raw=HexFormat.of().parseHex("08080808"); var a=new PublicAddress(raw);
        raw[0]=127; a.bytes()[0]=127; assertEquals(P1,a); assertTrue(a.isPublic());
    }
    @Test void unapprovedInitialTargetDoesNotResolveOrDial() {
        var f=new Fixture(); var walk=f.walk();
        assertEquals(End.OUT_OF_SCOPE,walk.get(scope(HTTPS),HTTP).end());
        assertEquals(End.URL_INVALID,walk.get(scope(HTTPS),u("http://127.0.0.1/")).end());
        assertTrue(f.dnsCalls.isEmpty()); assertTrue(f.requests.isEmpty());
    }
    @Test void disabledIsFailClosedBeforeCalls() {
        var result=GuardedHttpWalk.disabled().get(scope(HTTPS),HTTPS);
        assertEquals(End.ADAPTER_DISABLED,result.end()); assertEquals(0,result.requests()); assertEquals(0,result.resolutions());
    }
    @Test void mixedDnsAnswersOrMissingAnswersNeverDial() {
        for(List<PublicAddress> answers:List.of(List.of(P1,ip("7f000001")),List.of(ip("00000000000000000000ffff08080808")),
            List.<PublicAddress>of(),List.of(P1,P2,P1,P2,P1))) {
            var f=new Fixture(); f.dns.put("example.com.",answers);
            assertEquals(End.DNS_REJECTED,f.walk().get(scope(HTTPS),HTTPS).end());
            assertEquals(1,f.dnsCalls.size()); assertTrue(f.requests.isEmpty());
        }
    }
    @Test void pinnedRedirectWalkPreservesIdentityAndFixedReadOnlyHeaders() {
        var f=new Fixture(); f.dns.put("www.example.com.",List.of(P1,P2));f.dns.put("example.com.",List.of(P2));
        f.responder=r->r.url().equals(HTTP)?receipt(r,301,List.of(location(HTTPS.toString()))):
            receipt(r,200,List.of(new Header("Content-Length","2"),new Header("Set-Cookie","private"),
                new Header("X-Robots-Tag","noindex"),new Header("X-Robots-Tag","nofollow")), (byte)1,(byte)2);
        var s=scope(HTTP,HTTPS);var result=f.walk().get(s,HTTP);
        assertEquals(End.COMPLETE,result.end()); assertEquals(s.identity(),result.identity()); assertEquals(2,result.hops().size());
        assertEquals(List.of("www.example.com.","example.com."),f.dnsCalls);
        var first=f.requests.getFirst();var second=f.requests.get(1);
        assertEquals(P1,first.pin());assertEquals(P2,second.pin());assertEquals(80,first.port());assertEquals(443,second.port());
        assertEquals("www.example.com",first.hostHeader());assertNull(first.tlsServerName());
        assertEquals("example.com",second.hostHeader());assertEquals("example.com",second.tlsServerName());
        assertEquals("GET",second.method());assertEquals(List.of("Host","Accept-Encoding","Connection","User-Agent"),
            second.requestHeaders().stream().map(Header::name).toList());
        assertFalse(result.hops().get(1).headers().stream().anyMatch(h->h.name().equalsIgnoreCase("Set-Cookie")));
        assertEquals(List.of("noindex","nofollow"),result.hops().get(1).values("x-robots-tag"));
    }
    @Test void forbiddenRedirectHasNoDnsOrConnectionForDestination() {
        for(String target:List.of("https://forbidden.com/page","https://example.com/other","https://example.com/page?part=2")) {
            var f=new Fixture();f.responder=r->receipt(r,301,List.of(location(target)));
            var result=f.walk().get(scope(HTTP,HTTPS),HTTP);
            assertEquals(End.OUT_OF_SCOPE,result.end());assertEquals(1,result.hops().size());assertEquals(1,f.requests.size());
            assertEquals(List.of("www.example.com."),f.dnsCalls);assertEquals(List.of(target),result.hops().getFirst().values("Location"));
        }
    }
    @Test void redirectRevalidatesDnsEvenForSameHost() {
        var initial=u("http://example.com/start");var next=u("http://example.com/end");
        var resolutions=new ArrayList<String>();var requests=new ArrayList<PinnedGet>();
        var walk=new GuardedHttpWalk((h,t,m)->{resolutions.add(h);return resolutions.size()==1?List.of(P1):List.of(P1,ip("0a000001"));},
            r->{requests.add(r);return receipt(r,302,List.of(location("/end")));},FIXTURE_GATE);
        var result=walk.get(scope(initial,next),initial);
        assertEquals(End.DNS_REJECTED,result.end());assertEquals(List.of("example.com.","example.com."),resolutions);
        assertEquals(1,requests.size());
    }
    @Test void actualPeerMustEqualSelectedPinEvenIfAnotherAnswerPublic() {
        var f=new Fixture(); f.dns.put("example.com.",List.of(P1,P2));
        f.responder=r->new Exchange(P2,r.tlsServerName(),true,200,List.of(),new byte[0],true);
        var result=f.walk().get(scope(HTTPS),HTTPS);
        assertEquals(End.PEER_MISMATCH,result.end());assertTrue(result.hops().isEmpty());assertEquals(1,f.requests.size());
    }
    @Test void tlsVerifiedOriginalNameRequired() {
        for(Exchange ex:List.of(new Exchange(P1,"wrong.example.com",true,200,List.of(),new byte[0],true),
            new Exchange(P1,"example.com",false,200,List.of(),new byte[0],true))) {
            var f=new Fixture();f.responder=r->ex;
            var result=f.walk().get(scope(HTTPS),HTTPS);
            assertEquals(End.TLS_UNVERIFIED,result.end());assertTrue(result.hops().isEmpty());
        }
    }
    @Test void redirectLoopsAndLimitsBeforeNextResolver() {
        var first=u("https://example.com/a");var second=u("https://example.com/b");
        var f=new Fixture();f.responder=r->receipt(r,301,List.of(location(r.url().equals(first)?"/b":"/a")));
        assertEquals(End.REDIRECT_LOOP,f.walk().get(scope(first,second),first).end());assertEquals(2,f.requests.size());
        var g=new Fixture();g.responder=r->receipt(r,301,List.of(location("/b")));
        var bounded=new ApprovedTargets(scope(first,second).identity(),Set.of(first,second),caps(1,0,50));
        assertEquals(End.REDIRECT_LIMIT,g.walk().get(bounded,first).end());assertEquals(1,g.dnsCalls.size());
    }
    @Test void invalidMissingOrMultipleLocationDoesNotDialAgain() {
        for(List<Header> headers:List.of(List.<Header>of(),List.of(location("/a"),location("/b")),
            List.of(location("http://127.0.0.1/")),List.of(location("https://user@example.com/")),
            List.of(location("/a/../b")))) {
            var f=new Fixture();f.responder=r->receipt(r,301,headers);
            assertEquals(End.REDIRECT_INVALID,f.walk().get(scope(HTTPS),HTTPS).end());
            assertEquals(1,f.requests.size());assertEquals(1,f.dnsCalls.size());
        }
    }
    @Test void status304NotRedirect() {
        var f=new Fixture();f.responder=r->receipt(r,304,List.of(location("http://127.0.0.1/")));
        assertEquals(End.COMPLETE,f.walk().get(scope(HTTPS),HTTPS).end());assertEquals(1,f.requests.size());
    }
    @Test void bodyBudgetSharedAcrossAllHopsAndIncompleteHopPreserved() {
        var s=new ApprovedTargets(scope(HTTP,HTTPS).identity(),Set.of(HTTP,HTTPS),caps(3,2,4));
        var f=new Fixture();f.responder=r->r.url().equals(HTTP)?receipt(r,301,List.of(location(HTTPS.toString())),(byte)1,(byte)2):
            new Exchange(r.pin(),r.tlsServerName(),true,200,List.of(new Header("Content-Length","9")),new byte[]{3,4},false);
        var result=f.walk().get(s,HTTP);
        assertEquals(End.BODY_LIMIT,result.end());assertEquals(2,result.hops().size());assertFalse(result.hops().get(1).completeBody());
        assertEquals(2,f.requests.get(1).maxBodyBytes());
        var g=new Fixture();g.responder=r->receipt(r,200,List.of(),new byte[5]);
        assertEquals(End.BODY_LIMIT,g.walk().get(s,HTTPS).end());
    }
    @Test void rejectCompressedOrAmbiguousFramingAndOverlongHeaders() {
        for(List<Header> headers:List.of(List.of(new Header("Content-Encoding","gzip")),
            List.of(new Header("Content-Length","0"),new Header("Content-Length","0")),
            List.of(new Header("Content-Length","0"),new Header("Transfer-Encoding","chunked")),
            List.of(new Header("Content-Length","2")),List.of(new Header("X-Test","x".repeat(300))),
            List.of(new Header("X-Test","a\r\nb")))) {
            var f=new Fixture();f.responder=r->receipt(r,200,headers);
            var result=f.walk().get(scope(HTTPS),HTTPS);
            assertEquals(End.RESPONSE_REJECTED,result.end());assertTrue(result.hops().isEmpty());
        }
    }
    @Test void deadlineElapsedAfterDnsNeverDials() {
        var nanos=new AtomicLong();var calls=new ArrayList<PinnedGet>();
        var walk=new GuardedHttpWalk((h,t,m)->{nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(501));return List.of(P1);},
            r->{calls.add(r);return receipt(r,200,List.of());},FIXTURE_GATE,nanos::get,true);
        assertEquals(End.DEADLINE,walk.get(scope(HTTPS),HTTPS).end());assertTrue(calls.isEmpty());
    }
    @Test void deadlineElapsedAfterConnectorCannotStartAnotherHop() {
        var nanos=new AtomicLong();var calls=new ArrayList<PinnedGet>();
        var walk=new GuardedHttpWalk((h,t,m)->List.of(P1),r->{calls.add(r);
            nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(501));return receipt(r,301,List.of(location(HTTPS.toString())));},
            FIXTURE_GATE,nanos::get,true);
        assertEquals(End.DEADLINE,walk.get(scope(HTTP,HTTPS),HTTP).end());assertEquals(1,calls.size());
    }
    @Test void deniedBeforeDnsOrDialMakesNoConnection() {
        for(Phase blocked:Phase.values()) {
            var phases=new ArrayList<Phase>();var dns=new ArrayList<String>();var requests=new ArrayList<PinnedGet>();
            var scope=scope(HTTPS);
            var walk=new GuardedHttpWalk((h,t,m)->{dns.add(h);return List.of(P1);},r->{
                requests.add(r);return receipt(r,200,List.of());},(identity,target,phase,budget)->{
                assertEquals(scope.identity(),identity);assertEquals(HTTPS,target);phases.add(phase);return phase!=blocked;
            });
            assertEquals(End.ADMISSION_DENIED,walk.get(scope,HTTPS).end());
            assertEquals(blocked==Phase.DIAL?1:0,dns.size());assertTrue(requests.isEmpty());
            assertEquals(blocked==Phase.DIAL?List.of(Phase.DNS,Phase.DIAL):List.of(Phase.DNS),phases);
        }
    }
    @Test void cancelledAfterRedirectCannotResolveSecondTarget() {
        var dns=new ArrayList<String>();var requests=new ArrayList<PinnedGet>();var phases=new ArrayList<Phase>();
        var walk=new GuardedHttpWalk((h,t,m)->{dns.add(h);return List.of(P1);},r->{
            requests.add(r);return receipt(r,301,List.of(location(HTTPS.toString())));},(id,target,phase,budget)->{
            phases.add(phase);return target.equals(HTTP);
        });
        var result=walk.get(scope(HTTP,HTTPS),HTTP);
        assertEquals(End.ADMISSION_DENIED,result.end());assertEquals(1,result.hops().size());
        assertEquals(List.of("www.example.com."),dns);assertEquals(1,requests.size());
        assertEquals(List.of(Phase.DNS,Phase.DIAL,Phase.DNS),phases);
    }
    @Test void latePositiveDnsAdmissionCannotResolve() {
        var clock=new AtomicLong();var calls=new ArrayList<String>();var budgets=new ArrayList<Integer>();
        var walk=new GuardedHttpWalk((h,t,m)->{calls.add(h);return List.of(P1);},
            r->{throw new AssertionError("no call");},(id,target,phase,budget)->{
            assertEquals(Phase.DNS,phase);budgets.add(budget);clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(budget));return true;
        },clock::get,true);
        var result=walk.get(scope(HTTPS),HTTPS);
        assertEquals(End.DEADLINE,result.end());assertEquals(List.of(500),budgets);assertTrue(calls.isEmpty());
    }
    @Test void latePositiveDialAdmissionCannotDial() {
        var clock=new AtomicLong();var calls=new ArrayList<String>();var budgets=new ArrayList<Integer>();
        var walk=new GuardedHttpWalk((h,t,m)->{calls.add(h);clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));return List.of(P1);},
            r->{throw new AssertionError("no call");},(id,target,phase,budget)->{
            budgets.add(budget);
            if(phase==Phase.DIAL)clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(budget));return true;
        },clock::get,true);
        var result=walk.get(scope(HTTPS),HTTPS);
        assertEquals(End.DEADLINE,result.end());assertEquals(List.of(500,400),budgets);
        assertEquals(List.of("example.com."),calls);assertEquals(0,result.requests());
    }
    @Test void gateExceptionFailsClosed() {
        var calls=new ArrayList<String>();var walk=new GuardedHttpWalk((h,t,m)->{calls.add(h);return List.of(P1);},
            r->{throw new AssertionError("no call");},(id,target,phase,budget)->{throw new IllegalStateException("private message");});
        assertEquals(End.ADMISSION_DENIED,walk.get(scope(HTTPS),HTTPS).end());assertTrue(calls.isEmpty());
    }
    @Test void adapterExceptionsDoNotCauseFallback() {
        var attempts=new ArrayList<PinnedGet>();
        var walk=new GuardedHttpWalk((h,t,m)->List.of(P1,P2),r->{attempts.add(r);throw new Unavailable();},FIXTURE_GATE);
        var result=walk.get(scope(HTTPS),HTTPS);
        assertEquals(End.CONNECTOR_UNAVAILABLE,result.end());assertEquals(1,attempts.size());
    }
}
