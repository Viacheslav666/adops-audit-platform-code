package ru.adops.app.connector.gsc;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.GscPageCsvParser.*;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.SearchType;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.Scope;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.Device;
import static ru.adops.app.connector.gsc.SearchConsoleConnector.PropertyKind;

class GscPageCsvParserTest{
 static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),I=UUID.randomUUID();
 static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
 static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
 static final Binding B=new Binding(W,P,C,"example.com");
 static final String HEAD="Top pages,Clicks,Impressions,CTR,Position\n";
 static final String ROW="https://example.com/a?token=SECRET,2,30,6.67%,4.5\n";
 static Metadata meta(){return new Metadata("https://example.com/",LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-20"),SearchType.WEB,Scope.OVERALL,true,null,null,null,true,CsvLocale.EN,Delimiter.COMMA,Decimal.DOT,CtrFormat.PERCENT_SUFFIX,new Mapping(0,1,2,3,4));}
 static Receipt parse(Metadata m,String csv){return new GscPageCsvParser(B,CLOCK).parse(I,m,csv.getBytes(StandardCharsets.UTF_8));}
 static Failure error(Metadata m,String csv){return assertThrows(Failure.class,()->parse(m,csv));}
 @Test void exactEnglishCsvHashAndUnverifiedReceipt(){
  var r=parse(meta(),HEAD+ROW);assertEquals(SourceTrust.OWNER_UPLOADED_UNVERIFIED,r.sourceTrust());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());assertEquals(Coverage.OWNER_EXPORTED_TOP_ROWS_UNKNOWN,r.coverage());assertEquals(1,r.returnedRows());
  var row=r.rows().getFirst();assertEquals(2L,row.clicks());assertEquals(30L,row.impressions());assertEquals(new BigDecimal("0.0667"),row.ctr());assertEquals(new BigDecimal("4.5"),row.position());assertTrue(row.zeroEncoded().isEmpty());assertFalse(r.toString().contains("SECRET"));assertFalse(r.toString().contains("https://example.com/"));assertEquals("America/Los_Angeles",r.declared().timezone());assertEquals(NOW,r.parsedAt());
  assertEquals(r.rawFileSha256(),parse(meta(),HEAD+ROW).rawFileSha256());assertEquals(r.normalizedSha256(),parse(meta(),HEAD+ROW).normalizedSha256());
  assertNotEquals(r.normalizedSha256(),parse(meta(),HEAD+ROW.replace("4.5","4.6")).normalizedSha256());
 }
 @Test void ruLocalizedHeaderExplicitIndexesSemicolonCommaAndBom(){
  var m=new Metadata("https://example.com/",meta().startDate(),meta().endDate(),SearchType.WEB,Scope.OVERALL,null,"RUS",Device.MOBILE,null,true,CsvLocale.RU,Delimiter.SEMICOLON,Decimal.COMMA,CtrFormat.PERCENT_SUFFIX,new Mapping(4,1,3,0,2));
  var r=parse(m,"\uFEFFCTR;Клики;Позиция;Показы;Популярные страницы\r\n6,67%;2;4,5;30;https://example.com/a\r\n");
  assertEquals(new BigDecimal("0.0667"),r.rows().getFirst().ctr());assertNull(r.declared().ownerDeclaredFinal());assertEquals(Device.MOBILE,r.declared().deviceEquals());
  var m2=new Metadata("https://example.com/",m.startDate(),m.endDate(),m.searchType(),m.scope(),null,null,null,null,true,CsvLocale.EN,Delimiter.COMMA,Decimal.COMMA,CtrFormat.PERCENT_SUFFIX,new Mapping(0,1,2,3,4));
  assertEquals(new BigDecimal("0.0667"),parse(m2,"Страницы,Клики,Показы,CTR,Позиция\nhttps://example.com/a,2,30,\"6,67%\",\"4,5\"").rows().getFirst().ctr());
 }
 @Test void zeroEncodedAndUnavailableNeverMeasuredZero(){
  var r=parse(meta(),HEAD+"https://example.com/a,0,0,0%,0\nhttps://example.com/b,~,,-,-\n");
  var a=r.rows().get(0);assertNull(a.clicks());assertNull(a.impressions());assertNull(a.ctr());assertNull(a.position());assertEquals(List.of(Metric.CLICKS,Metric.IMPRESSIONS,Metric.CTR,Metric.POSITION),a.zeroEncoded());
  var b=r.rows().get(1);assertNull(b.clicks());assertNull(b.impressions());assertNull(b.ctr());assertNull(b.position());assertTrue(b.zeroEncoded().isEmpty());assertFalse(r.populationCoverageKnown());
  assertEquals(Reason.INCONSISTENT_METRICS,error(meta(),HEAD+"https://example.com/a,3,0,0%,0").reason());
 }
 @Test void declaredGenerativeAiNoPositionAndDateGuard(){
  var m=new Metadata("sc-domain:example.com",LocalDate.parse("2026-06-01"),LocalDate.parse("2026-06-20"),SearchType.WEB,Scope.GENERATIVE_AI,true,null,null,null,true,CsvLocale.EN,Delimiter.COMMA,Decimal.DOT,CtrFormat.FRACTION,new Mapping(0,1,2,3,null));
  var r=parse(m,"Page,Clicks,Impressions,CTR\nhttps://example.com/a,1,10,0.1");assertNull(r.rows().getFirst().position());assertEquals(Scope.GENERATIVE_AI,r.declared().scope());assertEquals(PropertyKind.DOMAIN,r.declared().propertyKind());assertFalse(r.authorizesMetricPass());
  assertEquals(Reason.INVALID_HEADER,error(m,HEAD+ROW).reason());
  var bad=new Metadata(m.siteProperty(),LocalDate.parse("2026-05-17"),LocalDate.parse("2026-05-20"),m.searchType(),m.scope(),true,null,null,null,true,m.locale(),m.delimiter(),m.decimal(),m.ctrFormat(),m.mapping());
  assertEquals(Reason.INVALID_METADATA,error(bad,"Page,Clicks,Impressions,CTR").reason());
 }
 @Test void exactDomainPrefixAndFilterNoAliases(){
  var p=new Metadata("https://example.com/blog/",meta().startDate(),meta().endDate(),SearchType.WEB,Scope.OVERALL,true,null,null,"https://example.com/blog/a?filter=secret",true,CsvLocale.EN,Delimiter.COMMA,Decimal.DOT,CtrFormat.PERCENT_SUFFIX,new Mapping(0,1,2,3,4));
  var r=parse(p,HEAD+"https://example.com/blog/a?filter=secret,1,20,5%,4");assertFalse(r.toString().contains("filter=secret"));assertNotNull(r.declared().pageEqualsSha256());
  for(String u:List.of("https://example.com/blog2/a","https://www.example.com/blog/a","http://example.com/blog/a","https://example.com/blog/a?filter=different"))assertEquals(Reason.SCOPE_MISMATCH,error(p,HEAD+u+",1,20,5%,4").reason());
  for(String u:List.of("https://user@example.com/a","https://example.com:8443/a","https://example.com/a#secret","https://example.com/a/../b","https://example.com/%2e%2e/b"))assertEquals(Reason.INVALID_URL,error(meta(),HEAD+u+",1,20,5%,4").reason());
 }
 @Test void duplicatesAndMalformedCsvAndFormulasFail(){
  assertEquals(Reason.DUPLICATE_URL,error(meta(),HEAD+ROW+ROW).reason());
  for(String f:List.of("=HYPERLINK(1)","+1","@1","-1","1e3","NaN","Infinity","1,000","1 000"))
   assertThrows(Failure.class,()->parse(meta(),HEAD+"https://example.com/a,\""+f+"\",30,10%,4.5"));
  for(String bad:List.of(HEAD+"\"https://example.com/a\nnext\",2,30,6.67%,4.5",HEAD+"\"https://example.com/a\"tail,2,30,6.67%,4.5",HEAD+"\"https://example.com/a,2,30,6.67%,4.5",HEAD+"https://example.com/a,2,30,6.67%,4.5,extra",HEAD+"\r"))assertEquals(Reason.INVALID_CSV,error(meta(),bad).reason());
  assertEquals(Reason.INVALID_HEADER,error(meta(),"Page,Clicks,Clicks,CTR,Position\n"+ROW).reason());
  assertEquals(Reason.INVALID_HEADER,error(meta(),"=formula,Clicks,Impressions,CTR,Position\n"+ROW).reason());
 }
 @Test void formulaMarkersAfterLeadingUnicodeSpaceOrFormatFailWithoutTrimming(){
  for(String f:List.of(" =1","\u00a0+1","\u2003@x","\u200b-1")){
   assertEquals(Reason.INVALID_HEADER,error(meta(),f+",Clicks,Impressions,CTR,Position\n"+ROW).reason());
   assertEquals(Reason.INVALID_URL,error(meta(),HEAD+f+",2,30,6.67%,4.5").reason());
   assertEquals(Reason.INVALID_NUMBER,error(meta(),HEAD+"https://example.com/a,"+f+",30,6.67%,4.5").reason());
   assertEquals(Reason.INVALID_NUMBER,error(meta(),HEAD+"https://example.com/a,2,30,"+f+",4.5").reason());
  }
  assertEquals(Reason.INVALID_ENCODING,error(meta(),"\t=1,Clicks,Impressions,CTR,Position\n"+ROW).reason());
  assertEquals(Reason.INVALID_HEADER,error(meta(),"\u00a0,Clicks,Impressions,CTR,Position\n"+ROW).reason());
  var r=parse(meta()," Page,Clicks,Impressions,CTR,Position\nhttps://example.com/a+b?q=+,0,~,,-");
  assertEquals(1,r.returnedRows());assertEquals(List.of(Metric.CLICKS),r.rows().getFirst().zeroEncoded());
  assertEquals(Reason.INVALID_NUMBER,error(meta(),HEAD+"https://example.com/a, -,30,6.67%,4.5").reason());
 }
 @Test void explicitMappingUnitAndNumericConsistency(){
  var q=meta();var bad=new Metadata(q.siteProperty(),q.startDate(),q.endDate(),q.searchType(),q.scope(),q.ownerDeclaredFinal(),null,null,null,true,q.locale(),q.delimiter(),q.decimal(),q.ctrFormat(),new Mapping(0,1,1,3,4));
  assertEquals(Reason.INVALID_MAPPING,error(bad,HEAD+ROW).reason());
  for(String f:List.of("https://example.com/a,31,30,100%,4","https://example.com/a,2,30,50%,4","https://example.com/a,2,30,6.67,4","https://example.com/a,2,30,101%,4","https://example.com/a,2,30,6.67%,0.5"))assertThrows(Failure.class,()->parse(q,HEAD+f));
  var r=parse(q,HEAD+"https://example.com/a,1,3,33.33%,1");assertEquals(new BigDecimal("0.3333"),r.rows().getFirst().ctr());
 }
 @Test void rowFileAndEncodingCapsAndHeaderOnly(){
  var rows=new StringBuilder(HEAD);for(int i=0;i<MAX_ROWS;i++)rows.append("https://example.com/page").append(i).append(",1,10,10%,2\n");assertEquals(Coverage.OWNER_EXPORTED_TOP_ROWS_UNKNOWN,parse(meta(),rows.toString()).coverage());
  rows.append("https://example.com/over,1,10,10%,2");assertEquals(Reason.ROW_LIMIT,error(meta(),rows.toString()).reason());
  var p=new GscPageCsvParser(B,CLOCK);assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->p.parse(I,meta(),new byte[MAX_FILE_BYTES+1])).reason());assertEquals(Reason.INVALID_ENCODING,assertThrows(Failure.class,()->p.parse(I,meta(),new byte[]{(byte)0xc3,(byte)0x28})).reason());
  assertEquals(Coverage.OWNER_EXPORTED_TOP_ROWS_UNKNOWN,parse(meta(),HEAD).coverage());assertEquals(0,parse(meta(),HEAD).returnedRows());
 }
}
