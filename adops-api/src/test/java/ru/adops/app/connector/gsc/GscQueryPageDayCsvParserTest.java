package ru.adops.app.connector.gsc;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;

class GscQueryPageDayCsvParserTest {
    private static final String HEADER="date,query,page,country,device,clicks,impressions,ctr,position";
    private static final LocalDate START=LocalDate.of(2026,3,1), END=START.plusDays(55);
    private static final Binding BINDING=new Binding(UUID.fromString("00000000-0000-0000-0000-000000000001"),
        UUID.fromString("00000000-0000-0000-0000-000000000002"),UUID.fromString("00000000-0000-0000-0000-000000000003"),
        "2026-12-23-v1","example.com");
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-04-26T07:00:00Z"),ZoneOffset.UTC);
    private static final GscQueryPageDayCsvParser PARSER=new GscQueryPageDayCsvParser(BINDING,CLOCK);
    private static final Metadata META=metadata(PropertyKind.DOMAIN,"sc-domain:example.com",START,END,"USA",Device.DESKTOP);
    private static Metadata metadata(PropertyKind kind,String property,LocalDate start,LocalDate end,String country,Device device){
        return new Metadata(kind,property,start,end,"America/Los_Angeles","WEB","OVERALL","FINAL",country,device,GRAIN,true);
    }
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static Receipt parse(String... rows){return PARSER.parse(META,bytes(HEADER+(rows.length==0?"":"\n"+String.join("\n",rows))));}
    private static String row(String query,String url,String metrics){return "2026-03-01,"+query+","+url+",USA,DESKTOP,"+metrics;}
    private static String row(String metrics){return row("query","https://example.com/a",metrics);}
    private static Failure reject(String... rows){return assertThrows(Failure.class,()->parse(rows));}
    private static String hash(String literal)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(literal)));}

    @Test void exactQueryUrlAndQuotedFieldsNeverEchoRaw(){
        String q="=Sensitive, \"привет\" ";
        String u="https://example.com/a?b=%2f&a=1";
        Receipt r=parse(row("\"=Sensitive, \"\"привет\"\" \"",u,"2,10,0.99999999,2.50000000"),
            row("\"=Sensitive, \"\"привет\"\" \"","https://example.com/a?a=1&b=%2f","0,0,0.000,0"));
        assertEquals(2,r.rowCount());assertEquals(2,r.retainedRowCount());
        try{assertEquals(hash(q),r.rows().get(0).querySha256());assertEquals(hash(u),r.rows().get(0).urlSha256());}
        catch(Exception e){throw new AssertionError(e);}
        assertNotEquals(r.rows().get(0).urlSha256(),r.rows().get(1).urlSha256());
        assertFalse(r.toString().contains("Sensitive"));assertFalse(r.toString().contains("/a?"));
        assertFalse(META.toString().contains("example.com"));
        assertFalse(r.toString().contains(r.normalizedSha256()));
        assertFalse(r.rows().get(0).toString().contains(r.rows().get(0).querySha256()));
        assertEquals(new BigDecimal("0.99999999"),r.rows().get(0).ctr()); // no ratio verification
        assertEquals(new BigDecimal("2.5"),r.rows().get(0).position());
        assertFalse(r.reportedCtrConsistencyVerified());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        assertEquals(List.of(Metric.CLICKS,Metric.IMPRESSIONS,Metric.CTR,Metric.POSITION),r.rows().get(1).zeroEncoded());
        assertNull(r.rows().get(1).impressions());
        assertEquals(1,r.rows().get(0).ordinal());assertEquals(2,r.rows().get(1).ordinal());
        for(String query:List.of("+x","-x","@x","=x"," leading ","A","a"))assertEquals(1,parse(row(query,u,"1,1,,")).rowCount());
    }
    @Test void unknownAndZeroAreDistinctAndImpossibleZeroCtrRejected(){
        var unknown=parse(row(",,,")).rows().getFirst();assertNull(unknown.clicks());assertTrue(unknown.zeroEncoded().isEmpty());
        var zero=parse(row("0,,0,0.00000000")).rows().getFirst();
        assertNull(zero.clicks());assertNull(zero.ctr());assertNull(zero.position());
        assertEquals(List.of(Metric.CLICKS,Metric.CTR,Metric.POSITION),zero.zeroEncoded());
        assertEquals(List.of(Metric.CTR),parse(row("1,2,0,1")).rows().getFirst().zeroEncoded());
        assertEquals(new BigDecimal("0.5"),parse(row(",,0.5,")).rows().getFirst().ctr());
        for(String metrics:List.of("1,0,,","2,1,,","0,2,0.1,","1,0,0.1,","0,,0.1,",",0,0.1,"))
            assertEquals(Reason.INCONSISTENT_METRICS,reject(row(metrics)).reason(),metrics);
        for(String token:List.of(" ","~","-","N/A","+1","-1","01","1e1","1.0","9007199254740992","NaN"))
            assertEquals(Reason.INVALID_NUMBER,reject(row(token+",,,")).reason(),token);
        for(String token:List.of("00.1",".1","0.","1.000000001","1.00000001","1%","1e-1","-0","NaN","Infinity"))
            assertEquals(Reason.INVALID_NUMBER,reject(row(",,"+token+",")).reason(),token);
        for(String token:List.of("0.99","1000000.00000001","1000001"))
            assertEquals(Reason.INVALID_NUMBER,reject(row(",,,"+token)).reason(),token);
        assertEquals(MAX_INTEGER,parse(row("9007199254740991,9007199254740991,1,1000000")).rows().getFirst().clicks().longValue());
    }
    @Test void dateBoundaryAndSpringFallDst(){
        assertEquals(Instant.parse("2026-04-26T07:00:00Z"),parse().observationAt());
        Clock tooEarly=Clock.fixed(Instant.parse("2026-04-26T06:59:59Z"),ZoneOffset.UTC);
        assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->new GscQueryPageDayCsvParser(BINDING,tooEarly).parse(META,bytes(HEADER))).reason());
        LocalDate fall=LocalDate.of(2026,9,13),fallEnd=fall.plusDays(55);
        var fallMeta=metadata(PropertyKind.DOMAIN,"sc-domain:example.com",fall,fallEnd,"USA",Device.DESKTOP);
        var fallParser=new GscQueryPageDayCsvParser(BINDING,Clock.fixed(Instant.parse("2026-11-08T08:00:00Z"),ZoneOffset.UTC));
        assertEquals(Instant.parse("2026-11-08T08:00:00Z"),fallParser.parse(fallMeta,bytes(HEADER)).observationAt());
        assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->PARSER.parse(metadata(PropertyKind.DOMAIN,"sc-domain:example.com",START,END.minusDays(1),"USA",Device.DESKTOP),bytes(HEADER))).reason());
        LocalDate oldest=LocalDate.of(2024,12,26);
        assertEquals(0,PARSER.parse(metadata(PropertyKind.DOMAIN,"sc-domain:example.com",oldest,oldest.plusDays(55),"USA",Device.DESKTOP),bytes(HEADER)).rowCount());
        assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->PARSER.parse(metadata(PropertyKind.DOMAIN,"sc-domain:example.com",oldest.minusDays(1),oldest.plusDays(54),"USA",Device.DESKTOP),bytes(HEADER))).reason());
        for(String d:List.of("2026-02-29","2026-03-1","2026-02-28","2026-04-26","0000-03-01"))
            assertEquals(Reason.INVALID_DATE,reject(d+",x,https://example.com/a,USA,DESKTOP,1,1,,").reason(),d);
    }
    @Test void exactMarketAndStrictLocalProperty(){
        for(String c:List.of("ZZZ","usa","US","XKX","123")){
            var m=metadata(PropertyKind.DOMAIN,"sc-domain:example.com",START,END,c,Device.DESKTOP);
            assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->PARSER.parse(m,bytes(HEADER))).reason());
        }
        assertEquals(Reason.MARKET_MISMATCH,reject("2026-03-01,q,https://example.com/a,GBR,DESKTOP,1,1,,").reason());
        assertEquals(Reason.MARKET_MISMATCH,reject("2026-03-01,q,https://example.com/a,USA,MOBILE,1,1,,").reason());
        for(String p:List.of("sc-domain:Example.com","sc-domain:www.example.com","https://example.com/")){
            var m=metadata(PropertyKind.DOMAIN,p,START,END,"USA",Device.DESKTOP);
            assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->PARSER.parse(m,bytes(HEADER))).reason());
        }
        for(String p:List.of("https://example.com/path","https://example.com/?x=1","https://other.com/","https://example.com/%00/","https://example.com/#x")){
            var m=metadata(PropertyKind.URL_PREFIX,p,START,END,"USA",Device.DESKTOP);
            assertEquals(Reason.INVALID_METADATA,assertThrows(Failure.class,()->PARSER.parse(m,bytes(HEADER))).reason());
        }
        var prefix=metadata(PropertyKind.URL_PREFIX,"https://example.com/path/",START,END,"USA",Device.DESKTOP);
        String good="https://example.com/path/a?x=%2f";
        assertEquals(1,PARSER.parse(prefix,bytes(HEADER+"\n"+row("q",good,"1,1,,"))).retainedRowCount());
        for(String bad:List.of("https://example.com:443/path/a","http://example.com/path/a","https://example.com/pathology/a")){
            assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->PARSER.hashLocalUrl(prefix,bad)).reason());
        }
        var rootPrefix=metadata(PropertyKind.URL_PREFIX,"https://example.com/",START,END,"USA",Device.DESKTOP);
        for(String bad:List.of("https://example.com/../a","https://example.com/../../a","https://example.com/../")){
            assertEquals(Reason.INVALID_URL,assertThrows(Failure.class,()->PARSER.hashLocalUrl(rootPrefix,bad)).reason());
            assertEquals(Reason.INVALID_URL,assertThrows(Failure.class,()->PARSER.parse(rootPrefix,bytes(HEADER+"\n"+row("q",bad,"1,1,,")))).reason());
            assertEquals(Reason.INVALID_URL,reject(row("q",bad,"1,1,,")).reason());
        }
        assertNotEquals(PARSER.hashLocalUrl(META,"https://example.com/a"),PARSER.hashLocalUrl(META,"https://example.com:443/a"));
        assertNotEquals(PARSER.hashLocalUrl(META,"https://example.com/a?x=%2f"),PARSER.hashLocalUrl(META,"https://example.com/a?x=%2F"));
        for(String u:List.of("HTTPS://example.com/a","https://Example.com/a","https://www.example.com/a","https://example.com:444/a",
            "https://example.com:/a","https://example.com","https://u@example.com/a","https://example.com/a#x","https://example.com/a/../b",
            "https://example.com/../a","https://example.com/../../a","https://example.com/../","https://example.com/a//b","https://example.com/a%2Fb","https://example.com/a%5cb","https://example.com/%2E/a",
            "https://example.com/a?q=%00","https://example.com/a?q=%1F","https://example.com/a?q=%7f","https://example.com/a q",
            "https://example.com/a\u00A0","https://example.com/a\\b"))assertThrows(Failure.class,()->PARSER.hashLocalUrl(META,u),u);
    }
    @Test void exactCsvGrammarPrivacyAndEncoding(){
        assertEquals(0,parse().rowCount());
        assertEquals(0,PARSER.parse(META,bytes(HEADER+"\r\n")).rowCount());
        assertEquals(1,PARSER.parse(META,bytes(HEADER+"\r\n"+row("1,1,,")+"\r\n")).rowCount());
        for(String input:List.of("",HEADER.toUpperCase(Locale.ROOT),HEADER+",extra",HEADER+"\n\n",HEADER+"\r"+row("1,1,,"),
            HEADER+"\n"+HEADER,HEADER+"\n"+row("q","https://example.com/a","1,1,")+",extra",HEADER+"\n"+row("\"bad\nquery\"","https://example.com/a","1,1,,"),
            HEADER+"\n"+row("\"bad\"tail","https://example.com/a","1,1,,"),HEADER+"\n"+row("bad\"quote","https://example.com/a","1,1,,"),"\uFEFF"+HEADER,
            HEADER+"\n"+row("abc\u0000","https://example.com/a","1,1,,"),HEADER+"\n"+row("\tquery","https://example.com/a","1,1,,")))
            assertThrows(Failure.class,()->PARSER.parse(META,bytes(input)));
        byte[] bad=bytes(HEADER+"\n"+row("x","https://example.com/a","1,1,,"));
        bad[HEADER.length()+1+11]=(byte)0xc0; // malformed UTF8 byte replaces query x
        assertEquals(Reason.INVALID_ENCODING,assertThrows(Failure.class,()->PARSER.parse(META,bad)).reason());
        for(String q:List.of("","   ","\u00A0"))assertEquals(Reason.INVALID_QUERY,reject(row(q,"https://example.com/a","1,1,,")).reason());
        var failure=reject(row("private-query","https://example.com/private-page","-1,,,"));
        assertFalse(failure.getMessage().contains("private"));assertNull(failure.getCause());assertEquals(0,failure.getStackTrace().length);
        assertEquals(Reason.DUPLICATE_ROW,reject(row("1,1,,"),row("2,2,,")).reason());
        assertEquals(2,parse(row("1,1,,"),"2026-03-02,query,https://example.com/a,USA,DESKTOP,1,1,,").rowCount());
    }
    @Test void hardCapsBeforeAllocationAndNoTruncation(){
        assertEquals(1,parse(row("я".repeat(1024),"https://example.com/a","1,1,,")).rowCount());
        assertEquals(Reason.INVALID_CSV,reject(row("я".repeat(1025),"https://example.com/a","1,1,,")).reason());
        String prefix="https://example.com/";
        assertEquals(1,parse(row("q",prefix+"a".repeat(MAX_URL_BYTES-prefix.length()),"1,1,,")).rowCount());
        assertEquals(Reason.INVALID_CSV,reject(row("q",prefix+"a".repeat(MAX_URL_BYTES-prefix.length()+1),"1,1,,")).reason());
        String[] rows=new String[1001];for(int i=0;i<rows.length;i++)rows[i]=row("q"+i,"https://example.com/a","1,1,,");
        assertEquals(MAX_ROWS,parse(Arrays.copyOf(rows,MAX_ROWS)).rowCount());
        assertEquals(Reason.ROW_LIMIT,reject(rows).reason());
        assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->PARSER.parse(META,new byte[MAX_FILE_BYTES+1])).reason());
        byte[] raw=new byte[MAX_FILE_BYTES];String encoded=Base64.getEncoder().encodeToString(raw);
        assertEquals(MAX_BASE64_CHARS,encoded.length());assertArrayEquals(raw,decodeFile(encoded));
        assertThrows(Failure.class,()->decodeFile(Base64.getEncoder().encodeToString(new byte[MAX_FILE_BYTES+1])));
        assertArrayEquals(bytes("x"),decodeFile("eA=="));
        for(String malformed:List.of("eA","eA=","eB==","eA==\n","eA-_","===="," eA="))
            assertThrows(Failure.class,()->decodeFile(malformed));
    }
    @Test void exactIndependentLengthPrefixedDigest()throws Exception{
        var raw=bytes(HEADER+"\n"+row("q","https://example.com/a?z=1","0,2,0.00000000,3.2000"));
        var r=PARSER.parse(META,raw);
        var stream=new ByteArrayOutputStream();var out=new DataOutputStream(stream);
        for(String v:new String[]{"gsc-query-page-day-csv-v1","owner-upload-v1","OWNER_UPLOADED_UNVERIFIED",
            BINDING.workspaceId().toString(),BINDING.projectId().toString(),BINDING.configVersionId().toString(),BINDING.catalogVersionId(),
            "example.com","DOMAIN",hash("sc-domain:example.com"),"2026-03-01","2026-04-25","America/Los_Angeles","WEB","OVERALL","FINAL",
            "USA","DESKTOP","QUERY_PAGE_DAY_COUNTRY_DEVICE","true","gsc-query-page-day-fixed-nine-v1","false","OWNER_EXPORTED_TOP_ROWS_UNKNOWN",
            "false","false",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)),Integer.toString(raw.length),"1",
            "1","2026-03-01",hash("q"),hash("https://example.com/a?z=1"),"USA","DESKTOP",null,"2",null,"3.2","2","CLICKS","CTR"}){
            if(v==null)out.writeInt(-1);else{byte[] value=bytes(v);out.writeInt(value.length);out.write(value);}
        }
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.toByteArray())),r.normalizedSha256());
        assertEquals(r.normalizedSha256(),normalizedSha(r));
        var later=new GscQueryPageDayCsvParser(BINDING,Clock.offset(CLOCK,Duration.ofHours(1)));
        assertEquals(r.normalizedSha256(),later.parse(META,raw).normalizedSha256());
        assertNotEquals(r.normalizedSha256(),PARSER.parse(META,bytes(new String(raw,StandardCharsets.UTF_8)+"\n")).normalizedSha256());
        var otherBinding=new Binding(BINDING.workspaceId(),BINDING.projectId(),BINDING.configVersionId(),"different-catalog",BINDING.expectedDomain());
        assertNotEquals(r.normalizedSha256(),new GscQueryPageDayCsvParser(otherBinding,CLOCK).parse(META,raw).normalizedSha256());
        String a=row("a","https://example.com/a","1,1,,"),b=row("b","https://example.com/a","1,1,,");
        assertNotEquals(parse(a,b).normalizedSha256(),parse(b,a).normalizedSha256());
    }
}
