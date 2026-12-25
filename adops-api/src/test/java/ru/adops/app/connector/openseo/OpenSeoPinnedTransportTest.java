package ru.adops.app.connector.openseo;
import org.junit.jupiter.api.Test;
import ru.adops.domain.http.transport.OpenSeoPinnedHttp11;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.openseo.OpenSeoConnector.*;
import static ru.adops.app.connector.openseo.OpenSeoConnectorTest.*;

class OpenSeoPinnedTransportTest {
    static Call call(Phase phase,int ordinal,Integer page){
        Tool tool=switch(phase){case LIST,RECHECK->Tool.LIST_SITE_AUDITS;case PAGES->Tool.GET_AUDIT_PAGES;case ISSUES->Tool.GET_AUDIT_ISSUES;};
        String a=page==null?null:"audit1";Integer limit=page==null?null:LIMIT;
        return new Call(W,P,C,binding().mcpOrigin().resolve("/mcp"),"ref1",phase,tool,"project1",a,ordinal,page,limit,READ_TIMEOUT,MAX_BYTES,canonicalRequest(tool,"project1",a,ordinal,page,limit));
    }
    static OpenSeoPinnedHttp11.Reply response(Call c,String data){return new OpenSeoPinnedHttp11.Reply(200,"application/json",null,envelope(c,data).getBytes());}
    static OpenSeoPinnedTransport transport(OpenSeoPinnedTransport.ReadClient client){return new OpenSeoPinnedTransport(binding(),"audit1",(w,p,c,r,b)->"oseo_fixture".toCharArray(),client,CLOCK);}
    @Test void lowerWireMatchesCanonicalBytesForEveryTool()throws Exception{
        var lower=OpenSeoPinnedHttp11.systemTrust(new OpenSeoPinnedHttp11.Config(binding().mcpOrigin(),new ru.adops.domain.http.transport.PublicAddress(new byte[]{8,8,8,8}),"project1","audit1"));
        for(var phase:Phase.values())for(int n=1;n<=12;n++){
            Integer page=phase==Phase.PAGES||phase==Phase.ISSUES?1:null;
            assertArrayEquals(call(phase,n,page).requestBytes(),lower.request(OpenSeoPinnedHttp11.Route.valueOf(phase.name()),n,page));
        }
    }
    @Test void exactSequenceAndSharedReceiptClockAndKeyErasure(){
        List<Phase> phases=new ArrayList<>();List<char[]> keys=new ArrayList<>();
        var t=new OpenSeoPinnedTransport(binding(),"audit1",(w,p,c,r,b)->{assertEquals(W,w);assertEquals(P,p);assertEquals(C,c);assertEquals("ref1",r);return "oseo_fixture".toCharArray();},(phase,ordinal,page,key,timeout,cap)->{
            assertTrue(timeout<=10000&&cap<=MAX_BYTES);keys.add(key);var p=Phase.valueOf(phase.name());phases.add(p);var c=call(p,ordinal,page);return response(c,data(c));
        },CLOCK);
        var receipt=run(t);assertEquals(List.of(Phase.LIST,Phase.PAGES,Phase.ISSUES,Phase.RECHECK),phases);
        assertTrue(keys.stream().allMatch(k->Arrays.equals(k,new char[k.length])));assertTrue(receipt.sources().stream().allMatch(s->s.fetchedAt().equals(NOW)));
        assertThrows(Failure.class,()->t.call(call(Phase.LIST,1,null)));
    }
    @Test void invalidSequenceAndAlteredWireNeverDial(){
        var t=transport((a,b,c,d,e,f)->{throw new AssertionError("no dial");});
        assertThrows(Failure.class,()->t.call(call(Phase.PAGES,1,1)));
        assertThrows(Failure.class,()->t.call(call(Phase.LIST,1,null)));
        var q=call(Phase.LIST,1,null);
        var bad=new Call(W,P,C,q.endpoint(),q.credentialRef(),q.phase(),q.tool(),q.providerProjectId(),null,1,null,null,q.timeout(),q.maxBytes(),"{}".getBytes());
        assertThrows(Failure.class,()->transport((a,b,c,d,e,f)->{throw new AssertionError("no dial");}).call(bad));
    }
    @Test void runningOnlyTwoListsAndWrongDomainDenied(){
        var t=transport((phase,n,p,k,timeout,cap)->response(call(Phase.valueOf(phase.name()),n,p),HISTORY.replace("\"completed\"","\"running\"").replace("\"completedAt\":\"2026-12-23T10:01:00Z\"","\"completedAt\":null")));
        assertEquals(AuditCoverage.RUNNING_NO_RESULTS,run(t).auditCoverage());
        var wrong=transport((phase,n,p,k,timeout,cap)->response(call(Phase.valueOf(phase.name()),n,p),HISTORY.replace("https://example.com/","https://other.invalid/")));
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->wrong.call(call(Phase.LIST,1,null))).reason());
    }
    @Test void keyRotationAfterFirstListStopsBeforeSecondDial(){
        AtomicInteger keys=new AtomicInteger(),calls=new AtomicInteger();
        var t=new OpenSeoPinnedTransport(binding(),"audit1",(w,p,c,r,b)->("oseo_fixture"+keys.incrementAndGet()).toCharArray(),(phase,n,p,k,timeout,cap)->{calls.incrementAndGet();var c=call(Phase.valueOf(phase.name()),n,p);return response(c,data(c));},CLOCK);
        assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->run(t)).reason());assertEquals(1,calls.get());
    }
    @Test void noSseRetryOrRedirect(){
        for(int code:List.of(200,302,401,403,429,500)){
            AtomicInteger count=new AtomicInteger();var t=transport((a,b,c,d,e,f)->{count.incrementAndGet();return new OpenSeoPinnedHttp11.Reply(code,"text/event-stream",null,"{} SENSITIVE".getBytes());});
            assertThrows(Failure.class,()->run(t));assertThrows(Failure.class,()->t.call(call(Phase.LIST,1,null)));assertEquals(1,count.get());
        }
    }
    @Test void rejectSkippingPageOrRecheck(){
        var t=transport((phase,n,p,k,timeout,cap)->response(call(Phase.valueOf(phase.name()),n,p),HISTORY));
        t.call(call(Phase.LIST,1,null));assertThrows(Failure.class,()->t.call(call(Phase.RECHECK,2,null)));
    }
}
