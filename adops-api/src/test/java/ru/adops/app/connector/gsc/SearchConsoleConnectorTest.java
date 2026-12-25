package ru.adops.app.connector.gsc;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.*;

class SearchConsoleConnectorTest{
 static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),R=UUID.randomUUID();
 static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
 static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
 static final String PROPERTY="https://example.com/",PAGE="https://example.com/blog";
 static Binding binding(String property){return new Binding(W,P,C,"ref1",VERSION,property,"example.com",Set.of(PAGE));}
 static Query q(){return new Query(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),SearchType.WEB,Scope.OVERALL,List.of(Dimension.DATE,Dimension.COUNTRY,Dimension.DEVICE),DataState.FINAL,null,"USA",Device.MOBILE);}
 static Request request(Query q){return new Request(W,P,C,R,q);}
 static Reply reply(String json){return new Reply(200,"application/json",null,json.getBytes(),NOW);}
 static String site(String property,String perm){return "{\"siteUrl\":\""+property+"\",\"permissionLevel\":\""+perm+"\"}";}
 static String row(String keys){return "{\"keys\":"+keys+",\"clicks\":1,\"impressions\":10,\"ctr\":0.1,\"position\":3.2}";}
 static String rows(String values){return "{\"rows\":["+values+"],\"responseAggregationType\":\"byProperty\"}";}
 static String sample(){return rows(row("[\"2026-12-05\",\"usa\",\"MOBILE\"]"));}
 static Receipt run(Binding b,Query q,ReadOnlyTransport t){return new SearchConsoleConnector(b,t,CLOCK).importExisting(request(q));}
 @Test void exactPropertyAndReadOnlyAnalyticsBodyAndUnknownCoverage(){
  List<Call> calls=new ArrayList<>();var b=binding(PROPERTY);var r=run(b,q(),c->{calls.add(c);assertEquals(OAUTH_SCOPE,c.requiredOAuthScope());assertEquals("ref1",c.credentialRef());assertFalse(c.toString().contains("ref1"));return reply(c.endpoint()==Endpoint.QUERY?sample():site(PROPERTY,"siteOwner"));});
  assertEquals(List.of(Endpoint.PROPERTY,Endpoint.QUERY,Endpoint.PROPERTY_RECHECK),calls.stream().map(Call::endpoint).toList());
  assertEquals("https://www.googleapis.com/webmasters/v3/sites/https%3A%2F%2Fexample.com%2F",calls.getFirst().uri().toString());assertEquals(Method.GET,calls.getFirst().method());
  var call=calls.get(1);assertEquals(Method.POST,call.method());assertTrue(call.uri().toString().endsWith("/searchAnalytics/query"));
  String body=new String(call.requestBytes());assertEquals("{\"startDate\":\"2026-12-01\",\"endDate\":\"2026-12-20\",\"dimensions\":[\"date\",\"country\",\"device\"],\"type\":\"web\",\"scope\":\"overall\",\"dataState\":\"final\",\"dimensionFilterGroups\":[{\"groupType\":\"and\",\"filters\":[{\"dimension\":\"country\",\"operator\":\"equals\",\"expression\":\"USA\"},{\"dimension\":\"device\",\"operator\":\"equals\",\"expression\":\"MOBILE\"}]}],\"aggregationType\":\"auto\",\"rowLimit\":1000,\"startRow\":0}",body);
  assertEquals(Coverage.TOP_ROWS_EXHAUSTED_COVERAGE_UNKNOWN,r.coverage());assertEquals(Freshness.FINALIZED_REQUESTED,r.freshness());assertEquals(List.of(LocalDate.parse("2026-12-05")),r.observedDates());assertEquals(1,r.returnedRows());assertEquals("USA",r.rows().getFirst().keys().get(1).value());assertEquals(3.2,r.rows().getFirst().position());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
  assertEquals(requestSha(call.method(),call.uri(),call.requestBytes()),r.sources().get(1).requestSha256());
 }
 @Test void noRowsIsUnknownNotZeroMetrics(){
  var r=run(binding(PROPERTY),q(),c->reply(c.endpoint()==Endpoint.QUERY?"{}":site(PROPERTY,"siteFullUser")));assertEquals(Coverage.NO_ROWS,r.coverage());assertNull(r.aggregation());assertTrue(r.rows().isEmpty());assertFalse(r.populationCoverageKnown());
 }
 @Test void exactPageFilterAndDomainPropertyRequireApprovedUrl(){
  var q=new Query(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-05"),SearchType.WEB,Scope.OVERALL,List.of(Dimension.PAGE),DataState.FINAL,PAGE,null,null);
  var b=binding("sc-domain:example.com");var r=run(b,q,c->{assertTrue(c.uri().toString().contains("sc-domain%3Aexample.com"));return reply(c.endpoint()==Endpoint.QUERY?rows(row("[\""+PAGE+"\"]")).replace("byProperty","byPage"):site(b.siteProperty(),"siteOwner"));});
  assertEquals(PropertyKind.DOMAIN,r.propertyKind());assertEquals(Aggregation.BY_PAGE,r.aggregation());assertNull(r.rows().getFirst().keys().getFirst().value());assertNotNull(r.rows().getFirst().keys().getFirst().valueSha256());assertFalse(r.toString().contains(PAGE));
  assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(b,q(),c->{throw new AssertionError("no call");})).reason());
  var wrong=new Query(q.startDate(),q.endDate(),q.searchType(),q.scope(),q.dimensions(),q.dataState(),"https://example.com/not-approved",null,null);
  assertThrows(Failure.class,()->run(b,wrong,c->{throw new AssertionError("no call");}));
 }
 @Test void permissionAndPropertyMustStayExact(){
  for(String p:List.of("siteRestrictedUser","siteUnverifiedUser","admin")){AtomicInteger calls=new AtomicInteger();assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->run(binding(PROPERTY),q(),c->{calls.incrementAndGet();return reply(site(PROPERTY,p));})).reason());assertEquals(1,calls.get());}
  assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(binding(PROPERTY),q(),c->reply(site("https://other.invalid/","siteOwner")))).reason());
  assertEquals(Reason.PROPERTY_CHANGED,assertThrows(Failure.class,()->run(binding(PROPERTY),q(),c->reply(c.endpoint()==Endpoint.QUERY?sample():site(PROPERTY,c.endpoint()==Endpoint.PROPERTY?"siteOwner":"siteFullUser")))).reason());
 }
 @Test void generativeAiSeparateScopeAndNoPosition(){
  var g=new Query(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),SearchType.WEB,Scope.GENERATIVE_AI,List.of(Dimension.DATE),DataState.ALL,null,null,null);
  var data="{\"rows\":[{\"keys\":[\"2026-12-20\"],\"clicks\":1,\"impressions\":5,\"ctr\":0.2}],\"responseAggregationType\":\"byProperty\",\"metadata\":{\"first_incomplete_date\":\"2026-12-19\"}}";
  var r=run(binding(PROPERTY),g,c->{if(c.endpoint()==Endpoint.QUERY)assertTrue(new String(c.requestBytes()).contains("\"scope\":\"generativeAi\""));return reply(c.endpoint()==Endpoint.QUERY?data:site(PROPERTY,"siteOwner"));});
  assertEquals(Scope.GENERATIVE_AI,r.query().scope());assertNull(r.rows().getFirst().position());assertEquals(Freshness.PRELIMINARY_FROM_DATE,r.freshness());assertEquals(LocalDate.parse("2026-12-19"),r.firstIncompleteDate());
  assertThrows(IllegalArgumentException.class,()->new Query(LocalDate.parse("2026-05-17"),LocalDate.parse("2026-05-20"),SearchType.WEB,Scope.GENERATIVE_AI,List.of(Dimension.DATE),DataState.FINAL,null,null,null));
  assertThrows(IllegalArgumentException.class,()->new Query(g.startDate(),g.endDate(),SearchType.IMAGE,Scope.GENERATIVE_AI,List.of(Dimension.DATE),DataState.FINAL,null,null,null));
  assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->run(binding(PROPERTY),g,c->reply(c.endpoint()==Endpoint.QUERY?rows(row("[\"2026-12-10\"]")):site(PROPERTY,"siteOwner")))).reason());
 }
 @Test void multimodalHasNoQueryDimension(){
  var q=q();assertThrows(IllegalArgumentException.class,()->new Query(q.startDate(),q.endDate(),SearchType.WEB_MULTIMODAL,Scope.OVERALL,List.of(Dimension.QUERY),DataState.FINAL,null,null,null));
 }
 @Test void metadataAbsentAllUnknownAndFinalMetadataContradiction(){
  var q=new Query(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),SearchType.WEB,Scope.OVERALL,List.of(Dimension.DATE),DataState.ALL,null,null,null);
  var data=rows(row("[\"2026-12-10\"]"));var r=run(binding(PROPERTY),q,c->reply(c.endpoint()==Endpoint.QUERY?data:site(PROPERTY,"siteOwner")));
  assertEquals(Freshness.RECENT_DATA_COMPLETENESS_UNKNOWN,r.freshness());assertNull(r.firstIncompleteDate());
  var finalQ=new Query(q.startDate(),q.endDate(),q.searchType(),q.scope(),q.dimensions(),DataState.FINAL,null,null,null);
  String withMeta=data.substring(0,data.length()-1)+",\"metadata\":{\"first_incomplete_date\":\"2026-12-19\"}}";
  assertThrows(Failure.class,()->run(binding(PROPERTY),finalQ,c->reply(c.endpoint()==Endpoint.QUERY?withMeta:site(PROPERTY,"siteOwner"))));
 }
 @Test void paginationCapsAndDuplicatesNeverClaimPopulationComplete(){
  var q=new Query(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),SearchType.WEB,Scope.OVERALL,List.of(Dimension.QUERY),DataState.FINAL,null,null,null);
  List<Integer> starts=new ArrayList<>();
  var r=run(binding(PROPERTY),q,c->{if(c.endpoint()!=Endpoint.QUERY)return reply(site(PROPERTY,"siteOwner"));int start=c.startRow();starts.add(start);List<String> batch=new ArrayList<>();for(int i=0;i<ROW_LIMIT;i++)batch.add(row("[\"secret-query-"+(i+start)+"\"]"));return reply(rows(String.join(",",batch)));});
  assertEquals(List.of(0,1000,2000),starts);assertEquals(Coverage.LOCAL_CAP_REACHED,r.coverage());assertEquals(3000,r.returnedRows());assertFalse(r.toString().contains("secret-query"));assertFalse(r.populationCoverageKnown());assertEquals(5,r.sources().size());
  assertEquals(Reason.INCONSISTENT_PAGINATION,assertThrows(Failure.class,()->run(binding(PROPERTY),q,c->{if(c.endpoint()!=Endpoint.QUERY)return reply(site(PROPERTY,"siteOwner"));return reply(rows(String.join(",",Collections.nCopies(ROW_LIMIT,row("[\"same\"]")))));})).reason());
 }
 @Test void datesAndFiltersAndNumericShapeFailClosed(){
  var q=q();var out=new Query(q.startDate(),LocalDate.parse("2026-12-24"),q.searchType(),q.scope(),q.dimensions(),q.dataState(),null,null,null);
  assertEquals(Reason.INVALID_QUERY,assertThrows(Failure.class,()->run(binding(PROPERTY),out,c->{throw new AssertionError("must not call");})).reason());
  for(String d:List.of(sample().replace("usa","fra"),sample().replace("MOBILE","TABLET"),sample().replace("2026-12-05","2026-11-01"),sample().replace("\"ctr\":0.1","\"ctr\":1.1"),sample().replace("\"clicks\":1","\"clicks\":-1"),sample().replace("\"position\":3.2","\"position\":0.2")))
   assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->run(binding(PROPERTY),q,c->reply(c.endpoint()==Endpoint.QUERY?d:site(PROPERTY,"siteOwner")))).reason());
 }
 @Test void noGenericCallsRetriesOrUnexpectedOrigins(){
  for(String property:List.of("sc-creator-profile:tiktok.com/user/xyz","https://example.com","https://example.com:8443/","https://user@example.com/","sc-domain:other.invalid"))
    assertThrows(IllegalArgumentException.class,()->binding(property));
  for(int code:List.of(302,401,403,429,500)){AtomicInteger n=new AtomicInteger();assertThrows(Failure.class,()->run(binding(PROPERTY),q(),c->{n.incrementAndGet();return new Reply(code,"application/json",null,"SECRET".getBytes(),NOW);}));assertEquals(1,n.get());}
  assertThrows(Failure.class,()->run(binding(PROPERTY),q(),c->new Reply(200,"text/html",null,"SECRET".getBytes(),NOW)));
 }
}
