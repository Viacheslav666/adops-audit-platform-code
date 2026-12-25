package ru.adops.app.connector.elmo;
import org.junit.jupiter.api.Test;
import ru.adops.domain.http.transport.ElmoPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.elmo.ElmoConnector.*;
import static ru.adops.app.connector.elmo.ElmoConnectorTest.*;

class ElmoPinnedTransportTest{
 static Get get(Endpoint e){return new Get(W,P,C,exactUri(binding(),RUN,e),"ref1",e,READ_TIMEOUT,MAX_BYTES);}
 static ElmoPinnedHttp11.Reply response(String s){return new ElmoPinnedHttp11.Reply(200,"application/json",null,s.getBytes());}
 static ElmoPinnedTransport transport(ElmoPinnedTransport.ReadClient client){return new ElmoPinnedTransport(binding(),request(),(w,p,c,r,b)->"elmo_fixture".toCharArray(),client,CLOCK);}
 @Test void exactSequenceAndSharedTimestampAndWipe(){
  List<Endpoint> calls=new ArrayList<>();List<char[]> keys=new ArrayList<>();
  var t=new ElmoPinnedTransport(binding(),request(),(w,p,c,r,b)->{assertEquals(W,w);assertEquals(P,p);assertEquals(C,c);assertEquals("ref1",r);return "elmo_fixture".toCharArray();},(route,key,timeout,cap)->{
    var e=Endpoint.valueOf(route.name());calls.add(e);keys.add(key);assertTrue(timeout<=10000&&cap<=MAX_BYTES);return response(data(e));
  },CLOCK);
  var receipt=run(t);assertEquals(List.of(Endpoint.ME,Endpoint.BRAND,Endpoint.RUN,Endpoint.BRAND_RECHECK),calls);assertTrue(receipt.sources().stream().allMatch(s->s.fetchedAt().equals(NOW)));assertTrue(keys.stream().allMatch(k->Arrays.equals(k,new char[k.length])));assertThrows(Failure.class,()->t.get(get(Endpoint.ME)));
 }
 @Test void noSkippingAndNoArbitraryUri(){
  var t=transport((a,b,c,d)->{throw new AssertionError("no dial");});assertThrows(Failure.class,()->t.get(get(Endpoint.RUN)));
  var g=get(Endpoint.ME);var bad=new Get(W,P,C,binding().origin().resolve("/api/v1/opportunities"),g.credentialRef(),g.endpoint(),g.timeout(),g.maxBytes());
  assertThrows(Failure.class,()->transport((a,b,c,d)->{throw new AssertionError("no dial");}).get(bad));
 }
 @Test void keyRotationAfterMeStopsBeforeSecondDial(){
  AtomicInteger keys=new AtomicInteger(),calls=new AtomicInteger();
  var t=new ElmoPinnedTransport(binding(),request(),(w,p,c,r,b)->("elmo_fixture"+keys.incrementAndGet()).toCharArray(),(route,key,tm,cap)->{calls.incrementAndGet();return response(ME);},CLOCK);
  assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->run(t)).reason());assertEquals(1,calls.get());
 }
 @Test void authAndBrandMismatchStopAtExactStep(){
  for(Endpoint stop:List.of(Endpoint.ME,Endpoint.BRAND)){
   List<Endpoint> calls=new ArrayList<>();var t=transport((route,key,tm,cap)->{Endpoint e=Endpoint.valueOf(route.name());calls.add(e);return response(e==stop?data(e).replace("org1","org2"):data(e));});
   assertThrows(Failure.class,()->run(t));assertEquals(stop,calls.getLast());assertThrows(Failure.class,()->t.get(get(Endpoint.ME)));
  }
 }
 @Test void lowerRoutesMatchExactUrisWithoutDial()throws Exception{
  var lower=ElmoPinnedHttp11.systemTrust(new ElmoPinnedHttp11.Config(binding().origin(),new PublicAddress(new byte[]{10,1,2,3}),"brand1",PROMPT,RUN));
  for(Endpoint e:Endpoint.values())assertEquals(exactUri(binding(),RUN,e),lower.exactUri(ElmoPinnedHttp11.Route.valueOf(e.name())));
 }
 @Test void non200ClosesNoFallback(){
  for(int status:List.of(302,401,403,429,500)){AtomicInteger n=new AtomicInteger();var t=transport((a,b,c,d)->{n.incrementAndGet();return new ElmoPinnedHttp11.Reply(status,"application/json",null,"{}".getBytes());});assertThrows(Failure.class,()->run(t));assertThrows(Failure.class,()->t.get(get(Endpoint.ME)));assertEquals(1,n.get());}
 }
}
