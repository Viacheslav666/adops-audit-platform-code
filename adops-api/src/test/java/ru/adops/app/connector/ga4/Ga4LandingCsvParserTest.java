package ru.adops.app.connector.ga4;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.ga4.Ga4LandingCsvParser.*;
class Ga4LandingCsvParserTest{
 static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),I=UUID.randomUUID();
 static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
 static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
 static final Binding B=new Binding(W,P,C,"https://example.com/");
 static final String HEAD="Landing page + query string,Sessions,Engaged sessions\n";
 static Metadata meta(){return new Metadata("123456789","Europe/Samara","https://example.com/",LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-22"),"google","organic",true,true,QualityDeclaration.UNKNOWN,QualityDeclaration.UNKNOWN,CsvLocale.EN,Delimiter.COMMA,new Mapping(0,1,2));}
 static Receipt parse(Metadata m,String csv){return new Ga4LandingCsvParser(B,CLOCK).parse(I,m,csv.getBytes(StandardCharsets.UTF_8));}
 static Failure error(Metadata m,String csv){return assertThrows(Failure.class,()->parse(m,csv));}
 @Test void exactPathHashAndUnassignedKindsNoAttributionInference(){
  String csv=HEAD+"/shop?a=private@example.invalid,10,7\n(not set),4,1\n(other),3,2";
  var r=parse(meta(),csv);assertEquals(3,r.returnedRows());assertEquals(SourceTrust.OWNER_UPLOADED_UNVERIFIED,r.sourceTrust());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());assertEquals(Coverage.OWNER_EXPORTED_ROWS_UNKNOWN,r.coverage());
  var a=r.rows().getFirst();assertEquals(LandingKind.PATH,a.landingKind());assertEquals(10L,a.sessions());assertEquals(7L,a.engagedSessions());assertNotNull(a.landingPathSha256());assertFalse(r.toString().contains("private@example.invalid"));assertFalse(r.toString().contains("123456789"));assertFalse(r.toString().contains("https://example.com/"));
  assertEquals(LandingKind.NOT_SET,r.rows().get(1).landingKind());assertNull(r.rows().get(1).landingPathSha256());assertEquals(LandingKind.OTHER,r.rows().get(2).landingKind());assertNull(r.rows().get(2).landingPathSha256());assertEquals(QualityDeclaration.UNKNOWN,r.declared().thresholding());
  assertEquals(r.normalizedSha256(),parse(meta(),csv).normalizedSha256());assertNotEquals(r.normalizedSha256(),parse(meta(),csv.replace("/shop","/Shop")).normalizedSha256());
 }
 @Test void explicitLocaleMapAndQualityOwnerDeclared(){
  var m=meta();var custom=new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),true,true,QualityDeclaration.APPLIED,QualityDeclaration.NOT_APPLIED,CsvLocale.RU,Delimiter.SEMICOLON,new Mapping(2,0,1));
  var r=parse(custom,"\uFEFFСеансы;Сеансы с взаимодействием;Целевая страница\r\n20;10;\"/path?a=1;b=2\"\r\n");assertEquals(20L,r.rows().getFirst().sessions());assertEquals(QualityDeclaration.APPLIED,r.declared().thresholding());assertFalse(r.populationCoverageKnown());
 }
 @Test void validationOfPathAndNoExternalHost(){
  for(String raw:List.of("https://example.com/a","//outside.invalid/a","/../a","/a/../b","/%2e%2e/a","/%2Foutside","/%5c","/%252e","/a#fragment","/a b"," /x","=HYPERLINK(1)","\u00a0+1","/a//b","/%0a"))assertEquals(Reason.INVALID_PATH,error(meta(),HEAD+raw+",10,7").reason(),raw);
  var r=parse(meta(),HEAD+"/c++?a=+,10,7\n/c++?a=2,10,6");assertNotEquals(r.rows().get(0).landingPathSha256(),r.rows().get(1).landingPathSha256());
  assertEquals(Reason.DUPLICATE_LANDING,error(meta(),HEAD+"/a,10,7\n/a,11,7").reason());
  assertEquals(Reason.DUPLICATE_LANDING,error(meta(),HEAD+"(other),10,7\n(other),11,7").reason());
 }
 @Test void zeroEncodedAndUnavailableNoTrafficLossInference(){
  var r=parse(meta(),HEAD+"/a,0,0\n/b,~,-");
  assertNull(r.rows().get(0).sessions());assertNull(r.rows().get(0).engagedSessions());assertEquals(List.of(Metric.SESSIONS,Metric.ENGAGED_SESSIONS),r.rows().get(0).zeroEncoded());assertTrue(r.rows().get(1).zeroEncoded().isEmpty());
  for(String raw:List.of("/a,10,11","/a,0,1","/a,1.5,1","/a,1e2,1","/a,-1,1","/a,\"1,000\",1"))assertThrows(Failure.class,()->parse(meta(),HEAD+raw));
 }
 @Test void propertyScopeTimezoneAndSingleHostAttestation(){
  var m=meta();for(var bad:List.of(
   new Metadata("properties/123",m.propertyTimezone(),m.declaredOrigin(),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),true,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping()),
   new Metadata(m.propertyId(),"+03:00",m.declaredOrigin(),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),true,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping()),
   new Metadata(m.propertyId(),m.propertyTimezone(),"https://www.example.com/",m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),true,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping()),
   new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.startDate(),m.endDate(),"google","cpc",true,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping()),
   new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),false,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping()),
   new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.startDate(),LocalDate.parse("2026-12-23"),m.sessionSource(),m.sessionMedium(),true,true,m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping())
  ))assertEquals(Reason.INVALID_METADATA,error(bad,HEAD).reason());
 }
 @Test void strictTableNoMetadataRowsOrExtraFieldsAndCap(){
  assertEquals(Reason.INVALID_HEADER,error(meta(),"# exported report\n"+HEAD).reason());
  assertEquals(Reason.INVALID_HEADER,error(meta()," \u00a0=bad,Sessions,Engaged\n").reason());
  assertEquals(Reason.INVALID_CSV,error(meta(),"Landing,Sessions,Engaged,Key events\n").reason());
  assertEquals(Reason.INVALID_PATH,error(meta(),HEAD+"Total,20,10").reason());
  var sb=new StringBuilder(HEAD);for(int i=0;i<MAX_ROWS;i++)sb.append("/a").append(i).append(",1,1\n");assertEquals(MAX_ROWS,parse(meta(),sb.toString()).returnedRows());assertFalse(parse(meta(),sb.toString()).populationCoverageKnown());sb.append("/over,1,1");assertEquals(Reason.ROW_LIMIT,error(meta(),sb.toString()).reason());
  var parser=new Ga4LandingCsvParser(B,CLOCK);assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->parser.parse(I,meta(),new byte[MAX_FILE_BYTES+1])).reason());assertEquals(0,parse(meta(),HEAD).returnedRows());
 }
}
