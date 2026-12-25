package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.domain.CatalogSnapshot;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class Ga4AiReferralImportServiceTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CFG=UUID.fromString("00000000-0000-0000-0000-000000000003"),
        PREVIEW=UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final String ACTOR="synthetic-owner",KEY="synthetic-idem-123456",BASE="/api/v1/projects/"+P+"/",
        PREVIEW_PATH=BASE+Ga4AiReferralUploadFilter.PREVIEWS, IMPORT_PATH=BASE+Ga4AiReferralUploadFilter.IMPORTS;
    private static final Instant NOW=Instant.parse("2026-12-10T07:00:00Z");
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static final String CSV="""
        date,sessionSource,sessionMedium,landingPage,sessions
        20261120,chatgpt.com,referral,/synthetic-private-path,5
        20261121,synthetic-unknown-source,referral,/synthetic-discarded-path,2
        """;
    private static String valid(){return upload(Base64.getEncoder().encodeToString(bytes(CSV)));}
    private static String upload(String encoded){
        return """
            {"configVersionId":"%s","catalogVersionId":"%s","propertyId":"123456789012345","propertyTimezone":"UTC",
            "declaredOrigin":"https://example.com/","currentStartDate":"2026-10-29","currentEndDate":"2026-11-25",
            "priorStartDate":"2026-10-01","priorEndDate":"2026-10-28","declaredExportedAt":"2026-11-29T10:00:00.123456Z",
            "sourceSelection":"OWNER_SELECTED_ROWS","thresholding":"UNKNOWN","sampling":"UNKNOWN","dataLossFromOtherRow":"UNKNOWN",
            "declaredProviderRowCount":null,"confirmSingleWebHostname":true,"confirmSamePropertySessionScopeAndFilters":true,
            "confirmLandingPathWithoutQueryAndNoSensitiveData":true,"confirmExistingExportNoJoinedRows":true,
            "fileBase64":"%s"}
            """.formatted(CFG,CatalogSnapshot.BASELINE,encoded);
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
        final Ga4AiReferralImportRepository repo=mock(Ga4AiReferralImportRepository.class);
        final JdbcTemplate db=mock(JdbcTemplate.class);
        final PlatformTransactionManager tx=mock(PlatformTransactionManager.class);
        final Ga4AiReferralImportService service;
        Fixture(){
            when(tx.getTransaction(any())).thenAnswer(i->new SimpleTransactionStatus());
            service=new Ga4AiReferralImportService(access,repo,db,tx,Clock.fixed(NOW,ZoneOffset.UTC));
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
        when(f.repo.preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("https://example.com/"),any(Ga4AiReferralCsvParser.Receipt.class)))
            .thenAnswer(i->{
                var receipt=i.getArgument(5,Ga4AiReferralCsvParser.Receipt.class);
                assertEquals(WS,receipt.workspaceId());assertEquals(P,receipt.projectId());assertEquals(CFG,receipt.configVersionId());
                assertEquals(CatalogSnapshot.BASELINE,receipt.catalogVersionId());
                assertEquals(2,receipt.returnedRows());assertEquals(1,receipt.knownReferralPathRows());assertEquals(1,receipt.unrecognizedSourceRows());
                assertFalse(receipt.authorizesMetricPass());assertFalse(receipt.populationCoverageKnown());
                assertEquals(receipt.normalizedSha256(),Ga4AiReferralCsvParser.normalizedSha256(receipt));
                assertEquals(receipt.declarationSha256(),Ga4AiReferralCsvParser.declarationSha256(receipt));
                assertNotNull(receipt.receiptId());assertEquals(NOW,receipt.parsedAt());
                var preview=new Ga4AiReferralImportRepository.Preview(receipt.receiptId(),"a".repeat(64),P,CFG,CatalogSnapshot.BASELINE,NOW,NOW.plusSeconds(900),receipt);
                String response=JSON.writeValueAsString(preview);
                for(String forbidden:List.of("123456789012345","https://example.com/","synthetic-private-path","synthetic-discarded-path",
                    "synthetic-unknown-source","fileBase64",Base64.getEncoder().encodeToString(bytes(CSV))))
                    assertFalse(response.contains(forbidden));
                var json=JSON.readTree(response);
                assertEquals(8,json.size());assertEquals(41,json.get("receipt").size());assertEquals(2,json.get("receipt").get("rows").size());
                assertTrue(json.get("receipt").has("declaredProviderRowCount"));assertTrue(json.get("receipt").get("declaredProviderRowCount").isNull());
                assertEquals(json.get("previewId").asText(),json.get("receipt").get("receiptId").asText());
                return preview;
            });
        CountingRequest req=request(valid());var p=f.service.preview(WS,P,ACTOR,req);
        assertEquals(p.receipt().receiptId(),p.previewId());assertEquals(1,req.opens);assertEquals(bytes(valid()).length,req.read);
        var order=inOrder(f.access,f.repo);order.verify(f.access).authorize(WS,P,ACTOR,true);
        order.verify(f.repo).preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("https://example.com/"),any());
    }
    @Test void strictShapeAndMetadataRejectBeforeFileAllocationOrRepo(){
        Fixture f=new Fixture();f.current();
        String v=valid();
        for(String bad:List.of(
            v.replace("\"propertyId\":","\"propertyId\":\"123\",\"propertyId\":"),v+"{}",
            v.replace("\"propertyId\":","\"unknownField\":true,\"propertyId\":"),
            v.replace("\"declaredProviderRowCount\":null","\"declaredProviderRowCount\":1.0"),
            v.replace("\"declaredProviderRowCount\":null","\"declaredProviderRowCount\":9007199254740992"),
            v.replace("\"declaredProviderRowCount\":null,",""),v.replace("\"thresholding\":\"UNKNOWN\"","\"thresholding\":null"),
            v.replace("2026-11-29T10:00:00.123456Z","2026-11-29T10:00:00.1234560Z"),
            v.replace("2026-11-29T10:00:00.123456Z","2026-11-29T10:00:60Z"),
            v.replace("2026-11-25","2026-11-31"),v.replace(CFG.toString(),UUID.randomUUID().toString()),
            v.replace(CatalogSnapshot.BASELINE,"unsupported-catalog"))){
            assertThrows(Ga4AiReferralProblem.class,()->f.service.preview(WS,P,ACTOR,request(bad)));
        }
        // File bytes are deliberately malformed: metadata must win first.
        for(String bad:List.of(upload("!").replace("123456789012345","0123"),upload("!").replace("https://example.com/","https://example.invalid/"),
            upload("!").replace("2026-11-25","2026-11-24"),upload("!").replace("\"confirmExistingExportNoJoinedRows\":true","\"confirmExistingExportNoJoinedRows\":false"),
            upload("!").replace("2026-11-29T10:00:00.123456Z","2026-12-11T00:00:00Z"))){
            assertEquals(Ga4AiReferralCsvParser.Reason.INVALID_METADATA,
                assertThrows(Ga4AiReferralCsvParser.Failure.class,()->f.service.preview(WS,P,ACTOR,request(bad))).reason());
        }
        verifyNoInteractions(f.repo);
    }
    @Test void strictBoundedBodyAndCanonicalBase64(){
        int cap=Ga4AiReferralUploadBody.MAX_REQUEST_BYTES;
        CountingRequest declared=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[1],cap+1L);
        assertEquals(413,assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.read(declared,cap)).status());
        assertEquals(0,declared.opens);
        CountingRequest chunked=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[cap+20],-1);chunked.addHeader("Transfer-Encoding","chunked");
        assertEquals(413,assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.read(chunked,cap)).status());
        assertEquals(cap+1,chunked.read);
        CountingRequest lied=new CountingRequest("POST",PREVIEW_PATH,"application/json",bytes("{}"),1);
        assertEquals(400,assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.read(lied,cap)).status());
        for(String body:List.of("{\"private\":\"\\uD800\"}","{\"\\uDC00\":true}", "{\"private\":0,\"private\":1}", "{}{}",
            "{\"privateArray\":["+"0,".repeat(130)+"0]}","{\"private"+"x".repeat(65)+"\":true}")){
            var e=assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.read(request(body),cap));
            assertEquals(400,e.status());assertFalse(e.toString().contains("private"));assertNull(e.getCause());
        }
        byte[] bad={(byte)0x7b,(byte)0xc0,(byte)0x7d};CountingRequest invalidEncoding=new CountingRequest("POST",PREVIEW_PATH,"application/json",bad,-1);
        assertEquals(400,assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.read(invalidEncoding,cap)).status());
        assertArrayEquals(bytes("M"),Ga4AiReferralUploadBody.decodeFile("TQ=="));
        assertArrayEquals(bytes("Ma"),Ga4AiReferralUploadBody.decodeFile("TWE="));
        assertArrayEquals(bytes("Man"),Ga4AiReferralUploadBody.decodeFile("TWFu"));
        for(String encoded:List.of("TR==","TWF=","TQ","TQ==\n","____","T=Q=","===="))
            assertEquals(400,assertThrows(Ga4AiReferralProblem.class,()->Ga4AiReferralUploadBody.decodeFile(encoded)).status());
        int max=Ga4AiReferralUploadBody.MAX_FILE_BYTES;
        byte[] exact=Ga4AiReferralUploadBody.decodeFile(Base64.getEncoder().encodeToString(new byte[max]));assertEquals(max,exact.length);Arrays.fill(exact,(byte)0);
        String over=Base64.getEncoder().encodeToString(new byte[max+1]);
        assertTrue(bytes(upload(over)).length<cap);
        assertEquals(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_FILE_LIMIT,assertThrows(Ga4AiReferralProblem.class,
            ()->Ga4AiReferralUploadBody.decodeFile(over)).code());
    }
    @Test void filterRejectsUncanonicalRoutesAndFramingWithoutRead()throws Exception{
        List<CountingRequest> bad=new ArrayList<>();
        for(String type:List.of("application/x-www-form-urlencoded","multipart/form-data; boundary=a","text/plain","application/json; charset=UTF-16",
            "application/json; charset=UTF-8; charset=UTF-8","application/json; x=y","application/json, application/json"))
            bad.add(new CountingRequest("POST",PREVIEW_PATH,type,bytes("private"),-1));
        var compressed=request(valid());compressed.addHeader("Content-Encoding","gzip");bad.add(compressed);
        var identity=request(valid());identity.addHeader("Content-Encoding","identity");bad.add(identity);
        var duplicateEncoding=request(valid());duplicateEncoding.addHeader("Content-Encoding","identity");duplicateEncoding.addHeader("Content-Encoding","identity");bad.add(duplicateEncoding);
        var typeTwice=request(valid());typeTwice.typeHeaders=List.of("application/json","application/json");bad.add(typeTwice);
        var query=request(valid());query.setQueryString("csrf=private");bad.add(query);
        var ambiguous=request(valid());ambiguous.transferHeaders=List.of("chunked");ambiguous.lengthHeaders=List.of("1");bad.add(ambiguous);
        var duplicateLength=request(valid());duplicateLength.lengthHeaders=List.of("1","1");bad.add(duplicateLength);
        var getBody=new CountingRequest("GET",IMPORT_PATH,"application/json",bytes("private"),7);bad.add(getBody);
        var getTransfer=new CountingRequest("GET",IMPORT_PATH,null,bytes("private"),-1);getTransfer.addHeader("Transfer-Encoding","chunked");bad.add(getTransfer);
        bad.add(new CountingRequest("GET",PREVIEW_PATH,null,new byte[0],0));
        bad.add(new CountingRequest("POST",PREVIEW_PATH+"/"+PREVIEW,"application/json",bytes("{}"),-1));
        for(String alias:List.of(BASE+"ga4%2Dai-referral-import-previews",BASE+"./"+Ga4AiReferralUploadFilter.PREVIEWS,
            BASE+"/"+Ga4AiReferralUploadFilter.PREVIEWS,BASE+Ga4AiReferralUploadFilter.PREVIEWS+"/",BASE+Ga4AiReferralUploadFilter.PREVIEWS+";x=y"))
            bad.add(new CountingRequest("POST",alias,"application/x-www-form-urlencoded",bytes("private"),-1));
        for(var req:bad){
            var response=new MockHttpServletResponse();
            new Ga4AiReferralUploadFilter().doFilter(req,response,(r,s)->fail("Malformed upload reached security/dispatcher"));
            assertEquals(400,response.getStatus(),req.getRequestURI());assertEquals("no-store",response.getHeader("Cache-Control"));
            assertEquals(0,req.opens);assertEquals(0,req.read);
            var problem=JSON.readTree(response.getContentAsString());assertEquals(6,problem.size());assertTrue(problem.get("row").isNull());
            assertEquals("INVALID_GA4_AI_REFERRAL_REQUEST",problem.get("code").asText());assertFalse(response.getContentAsString().contains("private"));
        }
        for(String path:List.of(PREVIEW_PATH,IMPORT_PATH)){
            var req=new CountingRequest("POST",path,"application/json",new byte[1],
                (path.equals(PREVIEW_PATH)?Ga4AiReferralUploadBody.MAX_REQUEST_BYTES:Ga4AiReferralUploadBody.MAX_CONFIRM_BYTES)+1L);
            var response=new MockHttpServletResponse();
            new Ga4AiReferralUploadFilter().doFilter(req,response,(r,s)->fail("Oversized upload reached chain"));
            assertEquals(413,response.getStatus());assertEquals(0,req.opens);assertEquals("no-store",response.getHeader("Cache-Control"));
            assertEquals("GA4_AI_REFERRAL_REQUEST_LIMIT",JSON.readTree(response.getContentAsString()).get("code").asText());
        }
        for(String type:List.of("application/json","application/json;charset=UTF-8","application/json; charset=\"UTF-8\"")){
            var req=new CountingRequest("POST",PREVIEW_PATH,type,bytes(valid()),-1);var response=new MockHttpServletResponse();
            boolean[] chained={false};new Ga4AiReferralUploadFilter().doFilter(req,response,(r,s)->chained[0]=true);
            assertTrue(chained[0]);assertEquals(0,req.opens);assertEquals("no-store",response.getHeader("Cache-Control"));
        }
        var old=new CountingRequest("POST",BASE+"ga4-landing-import-previews","text/plain",bytes("legacy"),-1);var oldResponse=new MockHttpServletResponse();
        boolean[] chained={false};new Ga4AiReferralUploadFilter().doFilter(old,oldResponse,(r,s)->chained[0]=true);
        assertTrue(chained[0]);assertNull(oldResponse.getHeader("Cache-Control"));
    }
    @Test void exactConfirmDelegatesReplayBeforeCurrentConfigGate(){
        Fixture f=new Fixture();String hash="a".repeat(64);
        String confirmed="{\"previewId\":\""+PREVIEW+"\",\"previewHash\":\""+hash+"\",\"confirmOwnerUpload\":true}";
        CountingRequest req=new CountingRequest("POST",IMPORT_PATH,"application/json",bytes(confirmed),-1);
        f.service.confirm(WS,P,ACTOR,KEY,req);verify(f.repo).confirm(WS,P,ACTOR,PREVIEW,hash,KEY);
        verifyNoInteractions(f.db);
        for(String body:List.of(confirmed.replace("true","false"),confirmed.replace("true","\"true\""),confirmed.replace("true","true,\"fileBase64\":\"private\"")))
            assertEquals(Ga4AiReferralProblem.Code.INVALID_GA4_AI_REFERRAL_CONFIRMATION,assertThrows(Ga4AiReferralProblem.class,
                ()->f.service.confirm(WS,P,ACTOR,KEY,new CountingRequest("POST",IMPORT_PATH,"application/json",bytes(body),-1))).code());
        CountingRequest invalidKey=new CountingRequest("POST",IMPORT_PATH,"application/json",bytes(confirmed),-1);
        assertEquals(Ga4AiReferralProblem.Code.INVALID_IDEMPOTENCY_KEY,assertThrows(Ga4AiReferralProblem.class,
            ()->f.service.confirm(WS,P,ACTOR,"invalid key",invalidKey)).code());assertEquals(0,invalidKey.opens);
        CountingRequest huge=new CountingRequest("POST",IMPORT_PATH,"application/json",new byte[4200],-1);
        assertEquals(413,assertThrows(Ga4AiReferralProblem.class,()->f.service.confirm(WS,P,ACTOR,KEY,huge)).status());
        assertEquals(Ga4AiReferralUploadBody.MAX_CONFIRM_BYTES+1,huge.read);
        verifyNoMoreInteractions(f.repo);verifyNoInteractions(f.db);
    }
}
