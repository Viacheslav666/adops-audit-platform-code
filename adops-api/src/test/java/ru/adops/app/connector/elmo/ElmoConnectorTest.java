package ru.adops.app.connector.elmo;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.elmo.ElmoConnector.*;

class ElmoConnectorTest{
 static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),R=UUID.randomUUID(),PROMPT=UUID.randomUUID(),RUN=UUID.randomUUID();
 static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
 static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
 static final String ME="{\"keyType\":\"organization\",\"organizationId\":\"org1\",\"scopes\":[\"read\"],\"brandIds\":[\"brand1\"],\"expiresAt\":null}";
 static final String BRAND="{\"id\":\"brand1\",\"organizationId\":\"org1\",\"domains\":[\"example.com\"],\"createdAt\":\"2026-10-01T10:00:00Z\",\"updatedAt\":\"2026-12-20T10:00:00Z\"}";
 static final String DETAIL="""
 {"id":"RUNID","promptId":"PROMPTID","brandId":"brand1","model":"chatgpt","provider":"openai-api","webSearchEnabled":true,"country":"US","brandMentioned":true,
  "competitorsMentioned":["SECRET_COMPETITOR"],"assessments":{"brand":{"mentioned":true,"probability":0.95,"reason":null,"sentiment":"positive","sentimentProbabilities":null,"position":1,"mentionCount":2},"competitors":{}},
  "webQueries":["SECRET_QUERY"],"citationCount":2,"createdAt":"2026-12-22T12:00:00Z","answer":{"text":"SECRET_ANSWER"},
  "citations":[{"url":"https://example.com/a?secret=SECRET_TOKEN","domain":"example.com","title":"SECRET_TITLE","citationIndex":0},{"url":"https://example.com:8443/a","domain":"example.com","title":null,"citationIndex":1}]}
 """.replace("RUNID",RUN.toString()).replace("PROMPTID",PROMPT.toString());
 static Binding binding(){return new Binding(W,P,C,URI.create("https://elmo.internal:8443"),"ref1",VERSION,"org1","brand1",PROMPT,"example.com");}
 static Request request(){return new Request(W,P,C,R,RUN);}
 static String data(Endpoint e){return switch(e){case ME->ME;case BRAND,BRAND_RECHECK->BRAND;case RUN->DETAIL;};}
 static Reply reply(String json){return new Reply(200,"application/json",null,json.getBytes(),NOW);}
 static Receipt run(ReadOnlyTransport t){return new ElmoConnector(binding(),t,CLOCK).importExisting(request());}
 @Test void exactStoredReadNoFreeTextNoInventedCoverage(){
  List<Get> calls=new ArrayList<>();var r=run(g->{calls.add(g);assertEquals(exactUri(binding(),RUN,g.endpoint()),g.uri());return reply(data(g.endpoint()));});
  assertEquals(List.of(Endpoint.ME,Endpoint.BRAND,Endpoint.RUN,Endpoint.BRAND_RECHECK),calls.stream().map(Get::endpoint).toList());
  var o=r.observation();assertEquals("chatgpt",o.model());assertEquals("openai-api",o.provider());assertEquals("US",o.country());assertTrue(o.webSearchEnabled());assertTrue(o.brandMentioned());assertEquals(86400,o.ageSeconds());assertEquals(Sentiment.POSITIVE,o.brandAssessment().sentiment());assertEquals(2,o.citations().size());assertTrue(o.citations().getFirst().sameDomain());assertFalse(o.citations().getLast().sameDomain());assertFalse(o.sampleCoverageKnown());assertFalse(o.historicalBrandDomainVerified());assertNull(o.language());assertFalse(r.authorizesMetricPass());assertFalse(r.toString().contains("SECRET"));assertEquals(4,r.sources().size());
 }
 @Test void unknownModelAndProviderAreHashOnly(){
  var r=run(g->reply(g.endpoint()==Endpoint.RUN?DETAIL.replace("chatgpt","SECRET_MODEL").replace("openai-api","SECRET_PROVIDER"):data(g.endpoint())));
  assertNull(r.observation().model());assertNull(r.observation().provider());assertNotNull(r.observation().modelSha256());assertNotNull(r.observation().providerSha256());assertFalse(r.toString().contains("SECRET"));
 }
 @Test void authRejectsAdminWrongOrgWriteOrMissingBrand(){
  for(String m:List.of(ME.replace("organization\"","admin\""),ME.replace("org1","org2"),ME.replace("\"read\"","\"read\",\"write\""),ME.replace("brand1","brand2"))){
   List<Endpoint> seen=new ArrayList<>();assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->run(g->{seen.add(g.endpoint());return reply(m);})).reason());assertEquals(List.of(Endpoint.ME),seen);}
 }
 @Test void scopeAndHistoricalIdsMustMatch(){
  for(String b:List.of(BRAND.replace("org1","org2"),BRAND.replace("example.com","other.invalid"),BRAND.replace("\"example.com\"","\"other.invalid\",\"example.com\"")))
   assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.BRAND?b:data(g.endpoint())))).reason());
  assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.RUN?DETAIL.replace(RUN.toString(),UUID.randomUUID().toString()):data(g.endpoint())))).reason());
  assertEquals(Reason.BRAND_CHANGED,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.BRAND_RECHECK?BRAND.replace("2026-12-20","2026-12-21"):data(g.endpoint())))).reason());
 }
 @Test void nullableLegacyAndNoTextAreUnknown(){
  String d=DETAIL.replace("\"provider\":\"openai-api\"","\"provider\":null").replace("\"country\":\"US\"","\"country\":null").replace("\"SECRET_ANSWER\"","null").replaceFirst("\"assessments\":\\{.*?\\},\\s*\"webQueries\"","\"assessments\":null,\"webQueries\"");
  var o=run(g->reply(g.endpoint()==Endpoint.RUN?d:data(g.endpoint()))).observation();assertNull(o.provider());assertNull(o.country());assertNull(o.answerSha256());assertEquals(JudgeState.UNAVAILABLE_LEGACY,o.judgeState());assertEquals(AnswerState.NO_EXTRACTED_TEXT,o.answerState());
 }
 @Test void invalidCountMalformedAndFutureRejected(){
  for(String d:List.of(DETAIL.replace("\"citationCount\":2","\"citationCount\":3"),DETAIL.replace("2026-12-22T12","2026-12-24T12"),DETAIL.replace("0.95","1.5")))
   assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.RUN?d:data(g.endpoint())))).reason());
 }
 @Test void httpAndBodyBoundsNoRetries(){
  for(int status:List.of(302,401,403,404,429,500)){List<Get> calls=new ArrayList<>();assertThrows(Failure.class,()->run(g->{calls.add(g);return new Reply(status,"application/json",null,"SECRET".getBytes(),NOW);}));assertEquals(1,calls.size());}
  assertThrows(Failure.class,()->run(g->new Reply(200,"text/html",null,ME.getBytes(),NOW)));assertThrows(Failure.class,()->new Reply(200,"application/json",null,new byte[MAX_BYTES+1],NOW));
 }
}
