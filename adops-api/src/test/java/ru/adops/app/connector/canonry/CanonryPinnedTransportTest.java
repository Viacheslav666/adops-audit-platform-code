package ru.adops.app.connector.canonry;
import org.junit.jupiter.api.Test;
import ru.adops.domain.http.transport.CanonryPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.canonry.CanonryConnector.*;
import static ru.adops.app.connector.canonry.CanonryConnectorTest.*;

class CanonryPinnedTransportTest {
    static Get get(Endpoint endpoint,String cursor){
        URI origin=binding().origin();String base="/api/v1/projects/site1";
        String route=switch(endpoint){case PROJECT,PROJECT_RECHECK->base;case SCORE->base+"/agent-readiness?runId=run1";case CRAWL->base+"/agent-readiness/crawl?runId=run1";case PAGES->base+"/agent-readiness/crawl/pages?runId=run1&limit=100&sort=url";case ISSUES->base+"/agent-readiness/issues?runId=run1&limit=25";};
        if(cursor!=null)route+="&cursor="+cursor;
        return new Get(W,P,C,origin.resolve(route),"ref1",endpoint,READ_TIMEOUT,MAX_BYTES);
    }
    static CanonryPinnedHttp11.Reply response(String json){return new CanonryPinnedHttp11.Reply(200,"application/json",null,json.getBytes(StandardCharsets.UTF_8));}
    static CanonryPinnedTransport transport(CanonryPinnedTransport.SecretProvider keys,CanonryPinnedTransport.ReadClient client){return new CanonryPinnedTransport(binding(),"run1",keys,client);}
    @Test void exactConnectorIntegrationAndScopedSecretWipe(){
        var keys=new ArrayList<char[]>();var routes=new ArrayList<Endpoint>();var t=transport((w,p,c,r,b)->{assertEquals(W,w);assertEquals(P,p);assertEquals(C,c);assertEquals("ref1",r);assertTrue(b.compareTo(READ_TIMEOUT)<=0);var key="test_fixture".toCharArray();keys.add(key);return key;},
            (route,cursor,key,timeout,cap)->{Endpoint e=Endpoint.valueOf(route.name());routes.add(e);assertEquals("test_fixture",new String(key));assertTrue(timeout>0&&timeout<=10000);assertTrue(cap<=MAX_BYTES);return response(data(get(e,cursor)));});
        var r=run(t);assertEquals(2,r.pages().size());assertEquals(2,r.issues().size());assertEquals(8,routes.size());assertEquals(Endpoint.PROJECT_RECHECK,routes.getLast());
        for(char[] key:keys)assertArrayEquals(new char[key.length],key);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(get(Endpoint.PROJECT,null))).reason());
    }
    @Test void wrongBindingOrUriNeverReadsSecret(){
        AtomicInteger lookup=new AtomicInteger();var t=transport((w,p,c,r,b)->{lookup.incrementAndGet();throw new AssertionError("must not lookup");},(a,b,c,d,e)->{throw new AssertionError("must not dial");});
        var wrong=new Get(W,P,C,URI.create("https://other.invalid/api/v1/projects/site1"),"ref1",Endpoint.PROJECT,READ_TIMEOUT,MAX_BYTES);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(wrong)).reason());assertEquals(0,lookup.get());
        assertThrows(Failure.class,()->t.get(get(Endpoint.PROJECT,null))); // any misused request permanently closes import
    }
    @Test void continuationMustMatchExactPrecedingReturnedCursorAndNoRetry(){
        AtomicInteger calls=new AtomicInteger();var t=transport((w,p,c,r,b)->"test".toCharArray(),(route,cursor,key,timeout,cap)->{
            calls.incrementAndGet();return response(route==CanonryPinnedHttp11.Route.PAGES?"{\"nextCursor\":\"abc\"}":"{}");});
        t.get(get(Endpoint.PROJECT,null));t.get(get(Endpoint.SCORE,null));t.get(get(Endpoint.CRAWL,null));t.get(get(Endpoint.PAGES,null));
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(get(Endpoint.PAGES,"different"))).reason());assertEquals(4,calls.get());
        assertThrows(Failure.class,()->t.get(get(Endpoint.PAGES,"abc")));assertEquals(4,calls.get());
    }
    @Test void cursorCannotSkipUnconsumedPaginationOrReuseAfterEnd(){
        var t=transport((w,p,c,r,b)->"test".toCharArray(),(route,cursor,key,timeout,cap)->response(route==CanonryPinnedHttp11.Route.PAGES?"{\"nextCursor\":\"abc\"}":"{}"));
        t.get(get(Endpoint.PROJECT,null));t.get(get(Endpoint.SCORE,null));t.get(get(Endpoint.CRAWL,null));t.get(get(Endpoint.PAGES,null));
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(get(Endpoint.ISSUES,null))).reason());
    }
    @Test void aggregateBytesBeforeNextIoAndNoRetry(){
        AtomicInteger calls=new AtomicInteger();byte[] large=new byte[MAX_BYTES];Arrays.fill(large,(byte)' ');
        byte[] prefix="{\"nextCursor\":\"abc\"}".getBytes(StandardCharsets.UTF_8);System.arraycopy(prefix,0,large,0,prefix.length);
        var t=transport((w,p,c,r,b)->"test".toCharArray(),(route,cursor,key,timeout,cap)->{calls.incrementAndGet();assertEquals(MAX_BYTES,cap);return new CanonryPinnedHttp11.Reply(200,"application/json",null,large);});
        t.get(get(Endpoint.PROJECT,null));t.get(get(Endpoint.SCORE,null));t.get(get(Endpoint.CRAWL,null));t.get(get(Endpoint.PAGES,null));
        assertEquals(Reason.BODY_LIMIT,assertThrows(Failure.class,()->t.get(get(Endpoint.PAGES,"abc"))).reason());assertEquals(4,calls.get());
    }
    @Test void maximumFourteenReadsWithTwoFiveBatchLists(){
        AtomicInteger calls=new AtomicInteger();var t=transport((w,p,c,r,b)->"test".toCharArray(),(route,cursor,key,timeout,cap)->{int n=calls.incrementAndGet();return response(route==CanonryPinnedHttp11.Route.PAGES||route==CanonryPinnedHttp11.Route.ISSUES?"{\"nextCursor\":\"c"+n+"\"}":"{}");});
        t.get(get(Endpoint.PROJECT,null));t.get(get(Endpoint.SCORE,null));t.get(get(Endpoint.CRAWL,null));
        for(Endpoint e:List.of(Endpoint.PAGES,Endpoint.ISSUES)){String cursor=null;for(int n=0;n<MAX_BATCHES;n++){t.get(get(e,cursor));cursor="c"+calls.get();}}
        t.get(get(Endpoint.PROJECT_RECHECK,null));assertEquals(CanonryPinnedTransport.MAX_CALLS,calls.get());assertThrows(Failure.class,()->t.get(get(Endpoint.PROJECT,null)));
    }
    @Test void lateSecretAndInvalidKeyDoNotDialAndClear(){
        char[] key="fixture".toCharArray();var t=transport((w,p,c,r,b)->{try{Thread.sleep(30);}catch(InterruptedException e){Thread.currentThread().interrupt();}return key;},(a,b,c,d,e)->{throw new AssertionError("no network");});
        var g=get(Endpoint.PROJECT,null);var shortBudget=new Get(g.workspaceId(),g.projectId(),g.connectorId(),g.uri(),g.credentialRef(),g.endpoint(),Duration.ofMillis(1),100);
        assertEquals(Reason.DEADLINE_EXCEEDED,assertThrows(Failure.class,()->t.get(shortBudget)).reason());assertArrayEquals(new char[key.length],key);
    }
    @Test void httpErrorStopsStateMachineNoRetry(){
        AtomicInteger calls=new AtomicInteger();var t=transport((w,p,c,r,b)->"key".toCharArray(),(a,b,c,d,e)->{calls.incrementAndGet();return new CanonryPinnedHttp11.Reply(429,"application/json",null,new byte[0]);});
        assertEquals(429,t.get(get(Endpoint.PROJECT,null)).status());assertThrows(Failure.class,()->t.get(get(Endpoint.PROJECT,null)));assertEquals(1,calls.get());
    }
}
