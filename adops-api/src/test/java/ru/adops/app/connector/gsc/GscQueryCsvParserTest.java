package ru.adops.app.connector.gsc;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.GscQueryCsvParser.*;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.Scope;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.Device;
class GscQueryCsvParserTest{
 static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),I=UUID.randomUUID();
 static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
 static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
 static final Binding B=new Binding(W,P,C,"example.com");
 static final String HEAD="Queries,Clicks,Impressions,CTR,Position\n";
 static Metadata meta(SearchType type,Scope scope,String property){return new Metadata(property,LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),type,scope,true,null,null,true,CsvLocale.EN,Delimiter.COMMA,Decimal.DOT,CtrFormat.PERCENT_SUFFIX,new Mapping(0,1,2,3,4));}
 static Metadata meta(){return meta(SearchType.WEB,Scope.OVERALL,"https://example.com/");}
 static Receipt parse(Metadata m,String csv){return new GscQueryCsvParser(B,CLOCK).parse(I,m,csv.getBytes(StandardCharsets.UTF_8));}
 static Failure error(Metadata m,String csv){return assertThrows(Failure.class,()->parse(m,csv));}
 @Test void exactQueryHashAndCandidateBoundaries(){
  String csv=HEAD+"private@example.invalid,2,30,6.67%,4\nquery two,1,10,10%,20\nthird,1,10,10%,3.99\nfourth,1,10,10%,20.01\nunknown,0,0,0%,10\nunknown pos,1,10,10%,0";
  var r=parse(meta(),csv);assertEquals(6,r.returnedRows());assertEquals(List.of(true,true,false,false,false,false),r.rows().stream().map(Row::n07Candidate).toList());
  assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());assertEquals(SourceTrust.OWNER_UPLOADED_UNVERIFIED,r.sourceTrust());assertFalse(r.toString().contains("private@example.invalid"));assertFalse(r.toString().contains("query two"));assertEquals(NOW,r.parsedAt());
  assertEquals(r.normalizedSha256(),parse(meta(),csv).normalizedSha256());assertNotEquals(r.normalizedSha256(),parse(meta(),csv.replace("query two","Query Two")).normalizedSha256());
 }
 @Test void queryScopeAndPropertyBoundary(){
  for(var t:List.of(SearchType.DISCOVER,SearchType.GOOGLE_NEWS,SearchType.WEB_MULTIMODAL))assertEquals(Reason.INVALID_METADATA,error(meta(t,Scope.OVERALL,"https://example.com/"),HEAD).reason());
  assertEquals(Reason.INVALID_METADATA,error(meta(SearchType.WEB,Scope.GENERATIVE_AI,"https://example.com/"),HEAD).reason());
  for(var t:List.of(SearchType.IMAGE,SearchType.VIDEO,SearchType.NEWS))assertFalse(parse(meta(t,Scope.OVERALL,"sc-domain:example.com"),HEAD+"query,1,10,10%,6").rows().getFirst().n07Candidate());
  assertEquals(Reason.INVALID_METADATA,error(meta(SearchType.WEB,Scope.OVERALL,"sc-domain:www.example.com"),HEAD).reason());
  assertEquals(Reason.INVALID_METADATA,error(meta(SearchType.WEB,Scope.OVERALL,"https://example.com/a?token=x"),HEAD).reason());
 }
 @Test void exactRawQueryDistinctAndDuplicatesRejected(){
  var r=parse(meta(),HEAD+"query,1,10,10%,5\nQuery,1,10,10%,6\n query,1,10,10%,7\nC++,1,10,10%,8");
  assertEquals(4,r.rows().stream().map(Row::querySha256).distinct().count());
  assertEquals(Reason.DUPLICATE_QUERY,error(meta(),HEAD+"one,1,10,10%,5\none,1,10,10%,6").reason());
  for(String f:List.of("","    ","\u00a0"," =1","\u2003+1","\u200b@abc","-1"))assertEquals(Reason.INVALID_QUERY,error(meta(),HEAD+f+",1,10,10%,5").reason());
  assertEquals(Reason.INVALID_ENCODING,error(meta(),HEAD+"bad\tquery,1,10,10%,5").reason());
 }
 @Test void explicitRuMappingQuotedQueryBom(){
  var q=meta();var m=new Metadata(q.siteProperty(),q.startDate(),q.endDate(),q.searchType(),q.scope(),null,"RUS",Device.MOBILE,true,CsvLocale.RU,Delimiter.SEMICOLON,Decimal.COMMA,CtrFormat.PERCENT_SUFFIX,new Mapping(4,1,3,0,2));
  var r=parse(m,"\uFEFFCTR;Клики;Позиция;Показы;Запросы\r\n6,67%;2;4,5;30;\"купить; деталь \"\"А\"\"\"\r\n");assertEquals(new BigDecimal("0.0667"),r.rows().getFirst().ctr());assertTrue(r.rows().getFirst().n07Candidate());assertNull(r.declared().ownerDeclaredFinal());assertFalse(r.toString().contains("деталь"));
 }
 @Test void zerosAndUnavailableNoCandidateInference(){
  var r=parse(meta(),HEAD+"one,0,0,0%,0\ntwo,~,,-,-");
  var a=r.rows().getFirst();assertNull(a.clicks());assertNull(a.impressions());assertNull(a.ctr());assertNull(a.position());assertEquals(List.of(Metric.CLICKS,Metric.IMPRESSIONS,Metric.CTR,Metric.POSITION),a.zeroEncoded());assertFalse(a.n07Candidate());assertTrue(r.rows().get(1).zeroEncoded().isEmpty());
  for(String row:List.of("one,2,1,50%,5","one,1,10,100%,5","one,1,0,0%,5","one,1,10,NaN,5","one,1,10,10%,0.9"))assertThrows(Failure.class,()->parse(meta(),HEAD+row));
 }
 @Test void strictCapsAndNoPageCrossJoin(){
  assertEquals(Reason.INVALID_CSV,error(meta(),"Query,Page,Clicks,Impressions,CTR,Position\n").reason());
  assertEquals(Reason.INVALID_HEADER,error(meta(),"Query,Clicks,Impressions,CTR\n").reason());
  assertEquals(Reason.INVALID_HEADER,error(meta(),"\u00a0=bad,Clicks,Impressions,CTR,Position\n").reason());
  var buf=new StringBuilder(HEAD);for(int i=0;i<MAX_ROWS;i++)buf.append("row").append(i).append(",1,10,10%,5\n");assertEquals(MAX_ROWS,parse(meta(),buf.toString()).returnedRows());assertFalse(parse(meta(),buf.toString()).populationCoverageKnown());buf.append("over,1,10,10%,5");assertEquals(Reason.ROW_LIMIT,error(meta(),buf.toString()).reason());
  var p=new GscQueryCsvParser(B,CLOCK);assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->p.parse(I,meta(),new byte[MAX_FILE_BYTES+1])).reason());assertEquals(0,parse(meta(),HEAD).returnedRows());
 }
}
