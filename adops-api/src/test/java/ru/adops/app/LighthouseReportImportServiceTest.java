package ru.adops.app;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import ru.adops.domain.CatalogSnapshot;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class LighthouseReportImportServiceTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CFG=UUID.fromString("00000000-0000-0000-0000-000000000003"),
        PREVIEW=UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final String ACTOR="synthetic-owner",KEY="synthetic-idem-123456",BASE="/api/v1/projects/"+P+"/",
        PREVIEW_PATH=BASE+LighthouseUploadFilter.PREVIEWS, IMPORT_PATH=BASE+LighthouseUploadFilter.IMPORTS;
    private static final Instant NOW=Instant.parse("2026-04-26T07:00:00Z");
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static final String REPORT="""
        {"lighthouseVersion":"12.8.2","gatherMode":"navigation","runWarnings":[],
         "requestedUrl":"https://example.com/private-page?p=1","mainDocumentUrl":"https://example.com/private-page?p=1",
         "finalDisplayedUrl":"https://example.com/private-page?p=1","fetchTime":"2026-04-25T07:00:00Z",
         "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":false,"mobile":true,"width":412,"height":823,"deviceScaleFactor":1.75}},
         "audits":{"unused-javascript":{"id":"unused-javascript","scoreDisplayMode":"metricSavings","score":0.5,
          "details":{"type":"opportunity","items":[{"url":"https://cdn.example.com/private-resource.js","totalBytes":10,"wastedBytes":2,"snippet":"private-script"}]}}},
         "ignoredPrivate":"private-report-text"}
        """;
    private static String valid(){return upload(Base64.getEncoder().encodeToString(bytes(REPORT)));}
    private static String upload(String encoded){
        return """
            {"configVersionId":"%s","expectedDomain":"example.com","declaredOrigin":"NATIVE_LOCAL",
            "confirmExistingOwnerReport":true,"fileBase64":"%s"}
            """.formatted(CFG,encoded);
    }
    private static final class CountingRequest extends MockHttpServletRequest{
        private final byte[] body;private final long declared;int opens,read;private int position;
        List<String> typeHeaders,lengthHeaders,transferHeaders;
        @Override public Enumeration<String> getHeaders(String name){if(typeHeaders!=null&&name.equalsIgnoreCase("Content-Type"))return Collections.enumeration(typeHeaders);
            if(lengthHeaders!=null&&name.equalsIgnoreCase("Content-Length"))return Collections.enumeration(lengthHeaders);
            if(transferHeaders!=null&&name.equalsIgnoreCase("Transfer-Encoding"))return Collections.enumeration(transferHeaders);
            return super.getHeaders(name);}
        CountingRequest(String method,String path,String type,byte[] body,long declared){
            super(method,path);if(type!=null)setContentType(type);this.body=body;this.declared=declared;
        }
        @Override public long getContentLengthLong(){return declared;}
        @Override public ServletInputStream getInputStream(){
            opens++;
            return new ServletInputStream(){
                @Override public boolean isFinished(){return position==body.length;}
                @Override public boolean isReady(){return true;}
                @Override public void setReadListener(ReadListener listener){throw new UnsupportedOperationException();}
                @Override public int read(){
                    if(position==body.length)return -1;read++;return body[position++]&255;
                }
                @Override public int read(byte[] out,int offset,int length){
                    if(position==body.length)return -1;int n=Math.min(length,body.length-position);
                    System.arraycopy(body,position,out,offset,n);position+=n;read+=n;return n;
                }
            };
        }
    }
    private static CountingRequest request(String body){
        return new CountingRequest("POST",PREVIEW_PATH,"application/json",bytes(body),-1);
    }
    private static final class Fixture{
        final OwnershipAccess access=mock(OwnershipAccess.class);
        final LighthouseReportImportRepository repo=mock(LighthouseReportImportRepository.class);
        final JdbcTemplate db=mock(JdbcTemplate.class);
        final PlatformTransactionManager tx=mock(PlatformTransactionManager.class);
        final LighthouseReportImportService service;
        Fixture(){
            when(tx.getTransaction(any())).thenAnswer(i->new SimpleTransactionStatus());
            service=new LighthouseReportImportService(access,repo,db,tx,Clock.fixed(NOW,ZoneOffset.UTC));
        }
        @SuppressWarnings({"unchecked","rawtypes"})
        void current(){
            doAnswer(i->{
                RowMapper mapper=i.getArgument(1);ResultSet rs=mock(ResultSet.class);
                when(rs.getObject(1,UUID.class)).thenReturn(CFG);when(rs.getString(2)).thenReturn("https://example.com/");
                return List.of(mapper.mapRow(rs,0));
            }).when(db).query(anyString(),any(RowMapper.class),eq(WS),eq(P));
            when(db.queryForObject("SELECT count(*)::int FROM catalog_version WHERE version=?",Integer.class,CatalogSnapshot.BASELINE)).thenReturn(1);
        }
    }

    @Test void ownerDeniedBeforeAnyBodyOrRepositoryAccess(){
        Fixture f=new Fixture();doThrow(PlanOnlyProblem.denied()).when(f.access).authorize(WS,P,ACTOR,true);
        CountingRequest preview=request(valid());
        var e=assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,preview));
        assertEquals(403,e.status.value());assertEquals(0,preview.opens);assertEquals(0,preview.read);
        CountingRequest confirm=new CountingRequest("POST",IMPORT_PATH,"application/json",bytes("{}"),-1);
        assertEquals(403,assertThrows(PlanOnlyProblem.class,()->f.service.confirm(WS,P,ACTOR,KEY,confirm)).status.value());
        assertEquals(0,confirm.opens);verifyNoInteractions(f.repo,f.db);
    }
    @Test void actualPreviewUsesMaskedReceiptAndServerTrustedIds(){
        Fixture f=new Fixture();f.current();
        when(f.repo.preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("example.com"),any(LighthouseNativeReportParser.Receipt.class)))
            .thenAnswer(i->{
                var receipt=i.getArgument(5,LighthouseNativeReportParser.Receipt.class);
                assertEquals(WS,receipt.workspaceId());assertEquals(P,receipt.projectId());assertEquals(CFG,receipt.configVersionId());
                assertEquals(CatalogSnapshot.BASELINE,receipt.catalogVersionId());assertEquals(3,receipt.audits().size());
                assertEquals(1,receipt.audits().getFirst().retainedItemCount().intValue());assertEquals(LighthouseNativeReportParser.State.MISSING,receipt.audits().get(1).state());
                assertEquals(LighthouseNativeReportParser.DeclaredOrigin.NATIVE_LOCAL,receipt.declaredOrigin());assertFalse(receipt.authorizesMetricPass());assertFalse(receipt.populationCoverageKnown());
                assertEquals(receipt.normalizedSha256(),LighthouseNativeReportParser.normalizedSha(receipt));
                assertFalse(receipt.toString().contains("private-script"));assertFalse(receipt.toString().contains("private-page"));assertFalse(receipt.toString().contains("private-resource"));
                var preview=new LighthouseReportImportRepository.Preview(PREVIEW,receipt.normalizedSha256(),P,CFG,NOW,NOW.plusSeconds(900),receipt);
                String response=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                    .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).writeValueAsString(preview);
                for(String forbidden:List.of("private-script","private-page","private-resource","private-report-text","fileBase64",Base64.getEncoder().encodeToString(bytes(REPORT))))
                    assertFalse(response.contains(forbidden));
                return preview;
            });
        CountingRequest req=request(valid());var p=f.service.preview(WS,P,ACTOR,req);
        assertEquals(PREVIEW,p.previewId());assertEquals(1,req.opens);assertEquals(bytes(valid()).length,req.read);
        var order=inOrder(f.access,f.repo);order.verify(f.access).authorize(WS,P,ACTOR,true);
        order.verify(f.repo).preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("example.com"),any());
    }
    @Test void strictJsonAndMetadataFailClosedNoRepo(){
        Fixture f=new Fixture();f.current();
        String v=valid();
        for(String bad:List.of(v.replace("\"declaredOrigin\":\"NATIVE_LOCAL\"","\"declaredOrigin\":\"NATIVE_LOCAL\",\"declaredOrigin\":\"NATIVE_LOCAL\""),v+"{}",
            v.replace("\"declaredOrigin\":\"NATIVE_LOCAL\"","\"declaredOrigin\":\"NATIVE_LOCAL\",\"workspaceId\":\""+WS+"\""),
            v.replace("\"declaredOrigin\":\"NATIVE_LOCAL\"","\"declaredOrigin\":null"),
            v.replace("\"confirmExistingOwnerReport\":true","\"confirmExistingOwnerReport\":false"),v.replace(CFG.toString(),UUID.randomUUID().toString()),
            v.replace("\"expectedDomain\":\"example.com\"","\"expectedDomain\":\"other.com\""),v.replace("NATIVE_LOCAL","UNKNOWN_ORIGIN"),
            v.replace("\"fileBase64\":\"","\"fileBase64\":\"!"),upload(Base64.getEncoder().encodeToString(bytes(REPORT.replace("12.8.2","13.0.0")))))){
            RuntimeException problem=assertThrows(RuntimeException.class,()->f.service.preview(WS,P,ACTOR,request(bad)));
            assertTrue(problem instanceof PlanOnlyProblem||problem instanceof LighthouseNativeReportParser.Failure);
        }
        verifyNoInteractions(f.repo);
    }
    @Test void hostileUnknownJsonTokenAndFieldNameCapsAreRedacted(){
        String tokenFlood="{\"privateArray\":["+"0,".repeat(130)+"0]}";
        String longName="{\"private"+"x".repeat(65)+"\":true}";
        for(String body:List.of(tokenFlood,longName,"{\"private\":\"\\uD800\"}","{\"\\uDC00\":true}")){
            var e=assertThrows(PlanOnlyProblem.class,()->LighthouseUploadBody.read(request(body),LighthouseUploadBody.MAX_REQUEST_BYTES));
            assertEquals(400,e.status.value());assertEquals("INVALID_LIGHTHOUSE_UPLOAD",e.code);
            assertFalse(e.getMessage().contains("private"));assertNull(e.getCause());
        }
    }
    @Test void actualRawBoundDeclaredAndUnknownLength(){
        Fixture f=new Fixture();f.current();int cap=LighthouseUploadBody.MAX_REQUEST_BYTES;
        CountingRequest declared=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[1],cap+1L);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,declared)).status.value());
        assertEquals(0,declared.opens);assertEquals(0,declared.read);
        CountingRequest chunked=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[cap+20],-1);chunked.addHeader("Transfer-Encoding","chunked");
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,chunked)).status.value());
        assertEquals(cap+1,chunked.read);
        CountingRequest lied=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[cap+20],1);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,lied)).status.value());
        assertEquals(cap+1,lied.read);
        verifyNoInteractions(f.repo);
        CountingRequest malformed=request("{}");assertTrue(LighthouseUploadBody.read(malformed,cap).isObject());
        byte[] bad={(byte)0x7b,(byte)0xc0,(byte)0x7d};CountingRequest invalidEncoding=new CountingRequest("POST",PREVIEW_PATH,"application/json",bad,-1);
        assertEquals("INVALID_LIGHTHOUSE_UPLOAD",assertThrows(PlanOnlyProblem.class,()->LighthouseUploadBody.read(invalidEncoding,cap)).code);
    }
    @Test void base64DecodedCapBeforePersistenceEvenWhenOuterBodyFits(){
        Fixture f=new Fixture();f.current();
        String encoded=Base64.getEncoder().encodeToString(new byte[LighthouseNativeReportParser.MAX_FILE_BYTES+1]);
        assertEquals(LighthouseNativeReportParser.MAX_BASE64_CHARS,encoded.length());
        String body=upload(encoded);assertTrue(bytes(body).length<LighthouseUploadBody.MAX_REQUEST_BYTES);
        var e=assertThrows(LighthouseNativeReportParser.Failure.class,()->f.service.preview(WS,P,ACTOR,request(body)));
        assertEquals(LighthouseNativeReportParser.Reason.FILE_LIMIT,e.reason());
        var response=new LighthouseReportImportAdvice().parse(e);assertEquals(413,response.getStatusCode().value());
        assertEquals("LIGHTHOUSE_FILE_LIMIT",response.getBody().getProperties().get("code"));verifyNoInteractions(f.repo);
    }
    @Test void preSecurityFilterRejectsWrongMediaAndAliasesWithoutRead()throws Exception{
        List<CountingRequest> bad=new ArrayList<>();
        for(String type:List.of("application/x-www-form-urlencoded","multipart/form-data; boundary=a","text/plain","application/json; charset=UTF-16",
            "application/json; charset=UTF-8; charset=UTF-8","application/json; x=y","application/json, application/json"))
            bad.add(new CountingRequest("POST",PREVIEW_PATH,type,bytes("private"),-1));
        var compressed=request(valid());compressed.addHeader("Content-Encoding","gzip");bad.add(compressed);
        var encTwice=request(valid());encTwice.addHeader("Content-Encoding","identity");encTwice.addHeader("Content-Encoding","identity");bad.add(encTwice);
        var typeTwice=request(valid());typeTwice.typeHeaders=List.of("application/json","application/json");bad.add(typeTwice);
        var query=request(valid());query.setQueryString("csrf=private");bad.add(query);
        var gzipTransfer=request(valid());gzipTransfer.addHeader("Transfer-Encoding","gzip, chunked");bad.add(gzipTransfer);
        var transferTwice=request(valid());transferTwice.transferHeaders=List.of("chunked","chunked");bad.add(transferTwice);
        var ambiguous=request(valid());ambiguous.transferHeaders=List.of("chunked");ambiguous.lengthHeaders=List.of("1");bad.add(ambiguous);
        var duplicateLength=request(valid());duplicateLength.lengthHeaders=List.of("1","1");bad.add(duplicateLength);
        var getBody=new CountingRequest("GET",IMPORT_PATH,"application/json",bytes("private"),7);bad.add(getBody);
        var getTransfer=new CountingRequest("GET",IMPORT_PATH,null,bytes("private"),-1);getTransfer.addHeader("Transfer-Encoding","chunked");bad.add(getTransfer);
        for(String alias:List.of(BASE+"lighthouse%2Dreport-import-previews",BASE+"./"+LighthouseUploadFilter.PREVIEWS,
            BASE+"/"+LighthouseUploadFilter.PREVIEWS,BASE+LighthouseUploadFilter.PREVIEWS+"/",BASE+LighthouseUploadFilter.PREVIEWS+";x=y"))
            bad.add(new CountingRequest("POST",alias,"application/x-www-form-urlencoded",bytes("private"),-1));
        for(var req:bad){
            var response=new MockHttpServletResponse();
            new LighthouseUploadFilter().doFilter(req,response,(r,s)->fail("Malformed upload reached security/dispatcher"));
            assertEquals(400,response.getStatus(),req.getRequestURI());assertEquals("no-store",response.getHeader("Cache-Control"));
            assertEquals(0,req.opens);assertEquals(0,req.read);assertFalse(response.getContentAsString().contains("private"));
        }
        for(String type:List.of("application/json","application/json;charset=UTF-8","application/json; charset=\"UTF-8\"")){
            var req=new CountingRequest("POST",PREVIEW_PATH,type,bytes(valid()),-1);var response=new MockHttpServletResponse();
            boolean[] chained={false};new LighthouseUploadFilter().doFilter(req,response,(r,s)->chained[0]=true);
            assertTrue(chained[0]);assertEquals(0,req.opens);assertEquals("no-store",response.getHeader("Cache-Control"));
        }
        var chunked=request(valid());chunked.addHeader("Transfer-Encoding","chunked");var chunkedResponse=new MockHttpServletResponse();
        boolean[] chunkedReached={false};new LighthouseUploadFilter().doFilter(chunked,chunkedResponse,(r,s)->chunkedReached[0]=true);
        assertTrue(chunkedReached[0]);assertEquals(0,chunked.opens);
        var known=new CountingRequest("POST",PREVIEW_PATH,"application/json",bytes(valid()),bytes(valid()).length);known.lengthHeaders=List.of(Integer.toString(bytes(valid()).length));
        var knownResponse=new MockHttpServletResponse();boolean[] knownReached={false};new LighthouseUploadFilter().doFilter(known,knownResponse,(r,s)->knownReached[0]=true);
        assertTrue(knownReached[0]);assertEquals(0,known.opens);
        var old=new CountingRequest("POST",BASE+"gsc-query-page-day-import-previews","text/plain",bytes("legacy"),-1);var oldResponse=new MockHttpServletResponse();
        boolean[] chained={false};new LighthouseUploadFilter().doFilter(old,oldResponse,(r,s)->chained[0]=true);
        assertTrue(chained[0]);assertNull(oldResponse.getHeader("Cache-Control"));
    }
    @Test void confirmIsBoundedAndDelegatesReplayWithoutCurrentConfigQuery(){
        Fixture f=new Fixture();String hash="a".repeat(64);
        String confirmed="{\"previewId\":\""+PREVIEW+"\",\"previewHash\":\""+hash+"\",\"confirmOwnerUpload\":true}";
        CountingRequest req=new CountingRequest("POST",IMPORT_PATH,"application/json",bytes(confirmed),-1);
        f.service.confirm(WS,P,ACTOR,KEY,req);verify(f.repo).confirm(WS,P,ACTOR,PREVIEW,hash,KEY);
        verifyNoInteractions(f.db);
        for(String body:List.of(confirmed.replace("true","false"),confirmed.replace("true","\"true\""),confirmed.replace("true","true,\"fileBase64\":\"private\"")))
            assertThrows(PlanOnlyProblem.class,()->f.service.confirm(WS,P,ACTOR,KEY,new CountingRequest("POST",IMPORT_PATH,"application/json",bytes(body),-1)));
        CountingRequest huge=new CountingRequest("POST",IMPORT_PATH,"application/json",new byte[4200],-1);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.confirm(WS,P,ACTOR,KEY,huge)).status.value());
        assertEquals(LighthouseUploadBody.MAX_CONFIRM_BYTES+1,huge.read);
        verifyNoMoreInteractions(f.repo);verifyNoInteractions(f.db);
    }
}
