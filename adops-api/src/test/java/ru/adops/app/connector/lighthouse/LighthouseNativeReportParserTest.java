package ru.adops.app.connector.lighthouse;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;

class LighthouseNativeReportParserTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"),CFG=UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final String CATALOG="2026-12-23-v1",PAGE="https://example.com/a?z=1&x=2";
    private static final Instant NOW=Instant.parse("2026-12-24T12:00:00Z");
    private static final Binding BINDING=new Binding(WS,P,CFG,CATALOG,"example.com");
    private static final Metadata META=new Metadata(DeclaredOrigin.NATIVE_LOCAL,true);
    private static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
    private static final LighthouseNativeReportParser PARSER=new LighthouseNativeReportParser(BINDING,CLOCK);
    private static String q(String x){return "\""+x.replace("\\","\\\\").replace("\"","\\\"")+"\"";}
    private static String root(String page,String audits){
        return """
            {"lighthouseVersion":"12.8.2","gatherMode":"navigation","runWarnings":[],
            "requestedUrl":%s,"mainDocumentUrl":%s,"finalDisplayedUrl":%s,"finalUrl":%s,
            "fetchTime":"2026-12-24T11:00:00.123Z",
            "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":false,"mobile":true,"width":412,"height":823,"deviceScaleFactor":1.75}},
            "audits":{%s}}
            """.formatted(q(page),q(page),q(page),q(page),audits);
    }
    private static String audit(String key,String... items){
        return q(key)+":{\"id\":"+q(key)+",\"scoreDisplayMode\":\"metricSavings\",\"score\":0.5,\"details\":{\"type\":\"opportunity\",\"items\":["+String.join(",",items)+"]}}";
    }
    private static String row(String url,String total,String waste){
        return "{\"url\":"+q(url)+",\"totalBytes\":"+total+",\"wastedBytes\":"+waste+"}";
    }
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static Receipt parse(String s){return PARSER.parse(META,bytes(s));}
    private static Failure reject(String s){return assertThrows(Failure.class,()->parse(s));}
    private static String h(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static String h(String s)throws Exception{return h(bytes(s));}
    private static AuditSummary auditOf(Receipt r,AuditKind k){return r.audits().stream().filter(a->a.auditKind()==k).findFirst().orElseThrow();}
    private static void unknown(AuditSummary a,State state){
        assertEquals(state,a.state());assertNull(a.reportedItemCount());assertNull(a.retainedItemCount());assertNull(a.omittedZeroCount());
        assertNull(a.omittedUnsupportedCount());assertNull(a.omittedLimitCount());assertTrue(a.items().isEmpty());
    }

    @Test void exactMetadataAndMissingUnavailableMeasuredEmptyDistinguished()throws Exception{
        String unavailable="\"uses-responsive-images\":{\"id\":\"uses-responsive-images\",\"scoreDisplayMode\":\"notApplicable\",\"score\":null,\"details\":null}";
        Receipt r=parse(root(PAGE,audit("unused-css-rules")+","+unavailable));
        assertEquals(WS,r.workspaceId());assertEquals(P,r.projectId());assertEquals(CFG,r.configVersionId());assertEquals(CATALOG,r.catalogVersionId());
        assertEquals(REVISION,r.normalizerRevision());assertEquals(SOURCE_VERSION,r.sourceVersion());assertEquals(SOURCE_TRUST,r.sourceTrust());
        assertEquals(h(PAGE),r.pageUrlSha256());assertEquals(Instant.parse("2026-12-24T11:00:00.123Z"),r.observedAt());
        assertEquals("mobile",r.formFactor());assertEquals(new ConfiguredViewport(412,823,1750),r.configuredViewport());
        assertFalse(r.populationCoverageKnown());assertFalse(r.authorizesMetricPass());
        assertEquals(List.of(AuditKind.JS_UNUSED,AuditKind.CSS_UNUSED,AuditKind.IMAGE_RESPONSIVE),r.audits().stream().map(AuditSummary::auditKind).toList());
        unknown(r.audits().get(0),State.MISSING);unknown(r.audits().get(2),State.UNAVAILABLE);
        AuditSummary empty=r.audits().get(1);assertEquals(State.MEASURED,empty.state());assertEquals(0,empty.reportedItemCount().intValue());
        assertEquals(0,empty.retainedItemCount().intValue());assertEquals(0,empty.omittedZeroCount().intValue());assertEquals(0,empty.omittedUnsupportedCount().intValue());
        assertEquals(0,empty.omittedLimitCount().intValue());assertTrue(empty.items().isEmpty());
        assertFalse(r.toString().contains(PAGE));assertFalse(r.toString().contains(r.normalizedSha256()));
        assertEquals(DeclaredOrigin.NATIVE_LOCAL,r.declaredOrigin());assertEquals(r.normalizedSha256(),normalizedSha(r));
        Receipt desktop=parse(root(PAGE,"").replace("\"formFactor\":\"mobile\"","\"formFactor\":\"desktop\"").replace("\"mobile\":true","\"mobile\":false"));
        assertEquals("desktop",desktop.formFactor());assertEquals(new ConfiguredViewport(412,823,1750),desktop.configuredViewport());
    }
    @Test void rowsClassifiedInExactPrecedenceOccurrenceOrderAndCap()throws Exception{
        List<String> rows=new ArrayList<>();
        rows.add(row("inline CSS { private: url(x) }","0","0")); // unsupported first, never encoded-zero category
        rows.add(row("https://cdn.example.com/a.js?x=1","10","0"));
        rows.add(row("data:image/png;base64,private","100","99"));
        rows.add(row("https://cdn.example.com/a.js?x=1","1.2e2","60.0"));
        rows.add(row("https://cdn.example.com/a.js?x=1","120","60")); // distinct occurrence, same literal hash
        rows.add(row("https://cdn.example.com/a.js?x=2","1e2","3"));
        for(int i=0;i<99;i++)rows.add(row("http://localhost:10200/a"+i,"10","1"));
        rows.add(row("file:///private.js","0","0"));rows.add(row("https://cdn.example.com/zero.js","10","0"));
        Receipt r=parse(root(PAGE,audit("unused-javascript",rows.toArray(String[]::new))));
        AuditSummary a=auditOf(r,AuditKind.JS_UNUSED);
        assertEquals(107,a.reportedItemCount().intValue());assertEquals(100,a.retainedItemCount().intValue());
        assertEquals(2,a.omittedZeroCount().intValue());assertEquals(3,a.omittedUnsupportedCount().intValue());assertEquals(2,a.omittedLimitCount().intValue());
        assertEquals(new Item(4,h("https://cdn.example.com/a.js?x=1"),120,60),a.items().get(0));
        assertEquals(a.items().get(0).resourceUrlSha256(),a.items().get(1).resourceUrlSha256());
        assertNotEquals(a.items().get(1).resourceUrlSha256(),a.items().get(2).resourceUrlSha256());assertEquals(103,a.items().getLast().ordinal());
        assertFalse(a.toString().contains("private"));assertFalse(a.items().getFirst().toString().contains(a.items().getFirst().resourceUrlSha256()));
        for(String bad:List.of("","data:text/css,a","blob:https://example.com/x","file:///tmp/x","https://u@cdn.example.com/a",
            "https://cdn.example.com/a#x","http://cdn.example.com:65536/x","http://cdn.example.com:/x","https://cdn.example.com/a?q=%00",
            "https://cdn.example.com/a q","https://cdn.example.com/"+"x".repeat(2050))){
            AuditSummary b=auditOf(parse(root(PAGE,audit("unused-css-rules",row(bad,"0","0")))),AuditKind.CSS_UNUSED);
            assertEquals(1,b.omittedUnsupportedCount().intValue());assertEquals(0,b.omittedZeroCount().intValue());assertTrue(b.items().isEmpty());
        }
        // Local/IP/third-party resource literals are observations only, never acquisition or page-scope authority.
        for(String literal:List.of("http://127.0.0.1:8080/a","http://[::1]:8080/a","http://localhost:10200/a","https://cdn.example.com/a?x=%2F"))
            assertEquals(h(literal),auditOf(parse(root(PAGE,audit("unused-javascript",row(literal,"1","1")))),AuditKind.JS_UNUSED).items().getFirst().resourceUrlSha256());
    }
    @Test void everyComputedRowAndScoreValidatedBeforeWarnings(){
        String good=audit("unused-javascript",row("https://example.com/a.js","10","2"));
        String warn=good.replace("\"score\":0.5","\"score\":0.5,\"warnings\":[\"private warning\"]");
        unknown(auditOf(parse(root(PAGE,warn)),AuditKind.JS_UNUSED),State.UNAVAILABLE);
        for(String malformed:List.of(good.replace("\"score\":0.5","\"score\":null"),good.replace("\"score\":0.5","\"score\":\"0.5\""),
            good.replace("\"score\":0.5","\"score\":1.01"),good.replace("\"score\":0.5","\"score\":-0.1"),
            good.replace("\"score\":0.5","\"score\":true"),good.replace("\"score\":0.5,",""),good.replace("\"score\":0.5","\"score\":0.5,\"errorMessage\":null"),
            good.replace("metricSavings","numeric"),good.replace("opportunity","table"),good.replace("\"items\":[","\"other\":["),
            good.replace("\"id\":\"unused-javascript\"","\"id\":\"unused-css-rules\""),
            good.replace("\"score\":0.5","\"score\":0.5,\"warnings\":null"),good.replace("\"score\":0.5","\"score\":0.5,\"warnings\":[1]"),
            warn.replace("\"wastedBytes\":2","\"wastedBytes\":11"),warn.replace("\"totalBytes\":10","\"totalBytes\":\"10\""),
            warn.replace("\"url\":\"https://example.com/a.js\"","\"url\":null"),warn.replace("\"url\":\"https://example.com/a.js\",","")))
            assertThrows(Failure.class,()->parse(root(PAGE,malformed)));
        for(String mode:List.of("error","notApplicable","manual")){
            unknown(auditOf(parse(root(PAGE,"\"unused-javascript\":{\"id\":\"unused-javascript\",\"scoreDisplayMode\":"+q(mode)+",\"score\":null,\"errorMessage\":\"private\"}")),AuditKind.JS_UNUSED),State.UNAVAILABLE);
            assertThrows(Failure.class,()->parse(root(PAGE,good.replace("metricSavings",mode))));
            assertThrows(Failure.class,()->parse(root(PAGE,good.replace("metricSavings",mode).replace("\"score\":0.5","\"score\":null"))));
        }
        for(String token:List.of("-1","1.25","1000000001","\"1\"","true","null","1e99999","1e-99999"))
            assertThrows(Failure.class,()->parse(root(PAGE,audit("unused-css-rules",row("inline snippet","10",token)))));
        assertThrows(Failure.class,()->parse(root(PAGE,audit("unused-css-rules",row("inline snippet","1","2")))));
        assertEquals(1_000_000_000,auditOf(parse(root(PAGE,audit("unused-css-rules",row("https://cdn.example.com/a","1e9","1000000000.0")))),AuditKind.CSS_UNUSED).items().getFirst().totalBytes());
    }
    @Test void pageScopeExactNoAliasRedirectExplicitPortOrEncodedPath(){
        for(String page:List.of("http://example.com/a","https://example.com:443/a","https://example.com:/a","https://Example.com/a",
            "https://www.example.com/a","https://other.example.com/a","https://u@example.com/a","https://example.com/a#x","https://example.com",
            "https://example.com/../a","https://example.com/../../a","https://example.com/a/./b","https://example.com/a//b",
            "https://example.com/a%2Fb","https://example.com/%2e/a","https://example.com/a%5C","https://example.com/a?q=%00",
            "https://example.com/a?q=%2f","https://example.com/a q","https://example.com/и"))
            assertEquals(Reason.INVALID_SCOPE,reject(root(page,"")).reason(),page);
        String good=root(PAGE,"");
        for(String field:List.of("requestedUrl","mainDocumentUrl","finalDisplayedUrl","finalUrl")){
            assertEquals(Reason.INVALID_SCOPE,reject(good.replace(q(field)+":"+q(PAGE),q(field)+":"+q("https://example.com/a?x=2&z=1"))).reason());
        }
        parse(good.replace("\"finalUrl\":"+q(PAGE)+",","")); // deprecated field may be absent
        assertThrows(Failure.class,()->parse(good.replace("\"mainDocumentUrl\":"+q(PAGE)+",","")));
    }
    @Test void nativeVersionModeFinalityProfileAndObservedTime(){
        String good=root(PAGE,"");
        assertEquals(Reason.UNSUPPORTED_VERSION,reject(good.replace("12.8.2","13.0.0")).reason());
        assertEquals(Reason.UNSUPPORTED_MODE,reject(good.replace("navigation","snapshot")).reason());
        assertThrows(Failure.class,()->parse("{\"lighthouseResult\":"+good+"}")); // PSI outer wrapper unsupported
        for(String bad:List.of(good.replace("\"runWarnings\":[]","\"runWarnings\":[\"warning\"]"),good.replace("\"runWarnings\":[]","\"runWarnings\":null"),
            good.replace("\"runWarnings\":[],",""),good.replace("\"runWarnings\":[]","\"runWarnings\":[],\"runtimeError\":{\"code\":\"x\"}"),
            good.replace("\"disabled\":false","\"disabled\":true"),good.replace("\"mobile\":true","\"mobile\":false"),
            good.replace("\"formFactor\":\"mobile\"","\"formFactor\":\"tablet\""),good.replace("\"width\":412","\"width\":0"),
            good.replace("\"width\":412","\"width\":10001"),good.replace("\"width\":412","\"width\":412.5"),
            good.replace("\"deviceScaleFactor\":1.75","\"deviceScaleFactor\":0"),good.replace("\"deviceScaleFactor\":1.75","\"deviceScaleFactor\":10.001"),
            good.replace("\"deviceScaleFactor\":1.75","\"deviceScaleFactor\":1.7501")))
            assertThrows(Failure.class,()->parse(bad));
        assertEquals(new ConfiguredViewport(412,823,1750),parse(good.replace("1.75","1.7500")).configuredViewport());
        for(String time:List.of("2026-12-24T12:00:00.000001Z","2026-12-24T11:00:00+00:00","2026-12-24T11:00:00.1234567Z",
            "2025-02-29T11:00:00Z","2026-12-23T24:00:00Z","2026-12-23T11:00:60Z","1969-12-31T23:59:59Z","10000-01-01T00:00:00Z"))
            assertEquals(Reason.INVALID_TIME,reject(good.replace("2026-12-24T11:00:00.123Z",time)).reason(),time);
        assertEquals(Instant.EPOCH,parse(good.replace("2026-12-24T11:00:00.123Z","1970-01-01T00:00:00Z")).observedAt());
        assertEquals(NOW,parse(good.replace("2026-12-24T11:00:00.123Z",NOW.toString())).observedAt());
    }
    @Test void strictUtf8JsonAndIgnoredSubtreeValidation(){
        String good=root(PAGE,""),prefix=good.substring(0,good.lastIndexOf('}'));
        for(String bad:List.of("\uFEFF"+good,good+" {}",good.replace("\"lighthouseVersion\":\"12.8.2\"","\"lighthouseVersion\":\"12.8.2\",\"lighthouseVersion\":\"12.8.2\""),
            prefix+",\"ignored\":{\"x\":1,\"x\":2}}",prefix+",\"ignored\":[{\"x\":\"\\uD800\"}]}",
            prefix+",\"ignored\":{\"\\uDC00\":true}}",prefix+",\"ignored\":NaN}",prefix+",\"ignored\":Infinity}",
            prefix+",\"ignored\":"+"[".repeat(65)+"0"+"]".repeat(65)+"}",prefix+",\""+ "k".repeat(257)+"\":0}",
            prefix+",\"ignored\":"+"1".repeat(65)+"}",prefix+",\"ignored\":["+"0,".repeat(500_001)+"0]}"))
            assertThrows(Failure.class,()->parse(bad));
        parse(prefix+",\"ignored\":\"\\uD83D\\uDE00\"}"); // valid surrogate pair inside ignored native field
        byte[] invalid=bytes(good);invalid[3]=(byte)0xc0;
        assertEquals(Reason.INVALID_ENCODING,assertThrows(Failure.class,()->PARSER.parse(META,invalid)).reason());
        var failure=reject(root(PAGE,audit("unused-javascript",row("private-literal","invalid-number","1"))));
        assertFalse(failure.getMessage().contains("private"));assertNull(failure.getCause());assertEquals(0,failure.getStackTrace().length);
    }
    @Test void typedSummaryRejectsImpossibleLimitOrdering(){
        var rows=new ArrayList<Item>();
        for(int ordinal=2;ordinal<=101;ordinal++)rows.add(new Item(ordinal,"a".repeat(64),10,1));
        assertThrows(Failure.class,()->new AuditSummary(AuditKind.JS_UNUSED,State.MEASURED,101,100,0,0,1,rows));
    }
    @Test void boundedFileAndCanonicalBase64AndAll500ReportedRows(){
        byte[] max=new byte[MAX_FILE_BYTES];String encoded=Base64.getEncoder().encodeToString(max);
        assertEquals(MAX_BASE64_CHARS,encoded.length());assertArrayEquals(max,decodeFile(encoded));
        assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->decodeFile(Base64.getEncoder().encodeToString(new byte[MAX_FILE_BYTES+1]))).reason());
        assertEquals(Reason.FILE_LIMIT,assertThrows(Failure.class,()->PARSER.parse(META,new byte[MAX_FILE_BYTES+1])).reason());
        assertArrayEquals(bytes("x"),decodeFile("eA=="));
        for(String bad:List.of("eA","eA=","eB==","eA==\n","eA-_","===="," eA="))assertThrows(Failure.class,()->decodeFile(bad));
        String[] rows=new String[501];Arrays.fill(rows,row("https://cdn.example.com/a","10","1"));
        AuditSummary a=auditOf(parse(root(PAGE,audit("unused-javascript",Arrays.copyOf(rows,500)))),AuditKind.JS_UNUSED);
        assertEquals(500,a.reportedItemCount().intValue());assertEquals(100,a.retainedItemCount().intValue());assertEquals(400,a.omittedLimitCount().intValue());
        assertEquals(Reason.REPORT_LIMIT,reject(root(PAGE,audit("unused-javascript",rows))).reason());
        rows[499]=row("private-inline","1","2"); // numeric validation still required after retained cap
        assertEquals(Reason.INVALID_REPORT,reject(root(PAGE,audit("unused-javascript",Arrays.copyOf(rows,500)))).reason());
    }
    private static void token(ByteArrayOutputStream out,String value)throws IOException{
        if(value==null)out.write(bytes("N;"));else{
            byte[] data=bytes(value);out.write(bytes("V"+data.length+":"));out.write(data);out.write(';');
        }
    }
    @Test void independentDigestExactTenantBindingCanonicalTimesAndNullCounts()throws Exception{
        String raw=root(PAGE,audit("unused-javascript",row("https://cdn.example.com/x?b=1","1.2e2","20.0"))+","+audit("unused-css-rules"));
        Receipt r=parse(raw);var out=new ByteArrayOutputStream();
        for(String v:new String[]{"lighthouse-native-report-v1","12.8.2","OWNER_UPLOADED_UNVERIFIED",WS.toString(),P.toString(),CFG.toString(),
            CATALOG,"example.com","NATIVE_LOCAL",h(PAGE),"2026-12-24T11:00:00.123000Z",h(raw),Integer.toString(bytes(raw).length),"mobile",
            "412","823","1750","false","false","3",
            "JS_UNUSED","MEASURED","1","1","0","0","0","1","1",h("https://cdn.example.com/x?b=1"),"120","20",
            "CSS_UNUSED","MEASURED","0","0","0","0","0","0","IMAGE_RESPONSIVE","MISSING",null,null,null,null,null,"0"})token(out,v);
        assertEquals(h(out.toByteArray()),r.normalizedSha256());
        assertEquals(r.normalizedSha256(),new LighthouseNativeReportParser(BINDING,Clock.offset(CLOCK,Duration.ofMinutes(1))).parse(META,bytes(raw)).normalizedSha256());
        assertNotEquals(r.normalizedSha256(),parse(raw+" ").normalizedSha256());
        assertNotEquals(r.normalizedSha256(),PARSER.parse(new Metadata(DeclaredOrigin.PSI_NATIVE_LHR_EXPORT,true),bytes(raw)).normalizedSha256());
        var foreign=new Binding(UUID.randomUUID(),P,CFG,CATALOG,"example.com");
        assertNotEquals(r.normalizedSha256(),new LighthouseNativeReportParser(foreign,CLOCK).parse(META,bytes(raw)).normalizedSha256());
        assertThrows(Failure.class,()->PARSER.parse(new Metadata(DeclaredOrigin.NATIVE_LOCAL,false),bytes(raw)));
    }
    @Test void pinnedUpstreamFullNativeGoldenRejectsOriginalAndOnlyTestTransformExercisesShape()throws Exception{
        byte[] raw;try(InputStream in=getClass().getResourceAsStream("/lighthouse/v12.8.2/sample_v2.json")){
            assertNotNull(in);raw=in.readAllBytes();
        }
        MessageDigest git=MessageDigest.getInstance("SHA-1");git.update(bytes("blob "+raw.length+"\0"));git.update(raw);
        assertEquals("e8088ba5059a9d368af7ab458b8f7b4f9d6e38d8",HexFormat.of().formatHex(git.digest()));
        assertEquals(Reason.INVALID_SCOPE,assertThrows(Failure.class,()->PARSER.parse(META,raw)).reason());
        String transformed=new String(raw,StandardCharsets.UTF_8),original=transformed;
        // Test-only transformation of exactly four top-level URL literals; full remaining bytes/native numeric syntax preserved.
        for(String key:List.of("requestedUrl","mainDocumentUrl","finalDisplayedUrl","finalUrl")){
            String old="  "+q(key)+": "+q("http://localhost:10200/dobetterweb/dbw_tester.html")+",\n";
            String next="  "+q(key)+": "+q("https://example.com/dobetterweb/dbw_tester.html")+",\n";
            assertEquals(transformed.indexOf(old),transformed.lastIndexOf(old));assertTrue(transformed.contains(old));
            transformed=transformed.replace(old,next);
        }
        assertNotEquals(original,transformed);
        Receipt r=parse(transformed);
        assertEquals(new ConfiguredViewport(412,823,1750),r.configuredViewport());assertEquals("mobile",r.formFactor());
        assertEquals(Instant.parse("2025-02-05T01:31:01.240Z"),r.observedAt());
        AuditSummary js=auditOf(r,AuditKind.JS_UNUSED),css=auditOf(r,AuditKind.CSS_UNUSED),image=auditOf(r,AuditKind.IMAGE_RESPONSIVE);
        assertEquals(State.MEASURED,js.state());assertEquals(State.MEASURED,css.state());assertEquals(State.MEASURED,image.state());
        assertEquals(1,js.retainedItemCount().intValue());assertEquals(0,css.retainedItemCount().intValue());assertEquals(5,image.retainedItemCount().intValue());
        assertEquals(new Item(1,h("http://localhost:10200/dobetterweb/third_party/aggressive-promise-polyfill.js"),166320,94194),js.items().getFirst());
        assertEquals(new Item(1,h("http://localhost:10200/dobetterweb/lighthouse-1024x680.jpg?iar1"),112710,111815),image.items().getFirst());
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
    }
}
