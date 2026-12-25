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
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.domain.CatalogSnapshot;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GscJointImportServiceTest {
    private static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CFG=UUID.fromString("00000000-0000-0000-0000-000000000003"),
        PREVIEW=UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final String ACTOR="synthetic-owner",KEY="synthetic-idem-123456",BASE="/api/v1/projects/"+P+"/",
        PREVIEW_PATH=BASE+GscJointUploadFilter.PREVIEWS, IMPORT_PATH=BASE+GscJointUploadFilter.IMPORTS;
    private static final Instant NOW=Instant.parse("2026-04-26T07:00:00Z");
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static final String CSV="date,query,page,country,device,clicks,impressions,ctr,position\n2026-03-01,=private-query,https://example.com/private-page?p=1,USA,DESKTOP,0,1,0,2";
    private static String valid(){
        return """
            {"configVersionId":"%s","propertyType":"DOMAIN","siteProperty":"sc-domain:example.com","expectedDomain":"example.com",
            "dateStart":"2026-03-01","dateEnd":"2026-04-25","searchType":"WEB","scope":"OVERALL","dataStateDeclared":"FINAL",
            "country":"USA","device":"DESKTOP","sourceTimeZone":"America/Los_Angeles","grain":"QUERY_PAGE_DAY_COUNTRY_DEVICE",
            "confirmOnlyDeclaredFilters":true,"fileBase64":"%s"}
            """.formatted(CFG,Base64.getEncoder().encodeToString(bytes(CSV)));
    }
    private static final class CountingRequest extends MockHttpServletRequest{
        private final byte[] body;private final long declared;int opens,read;private int position;
        List<String> typeHeaders;
        @Override public Enumeration<String> getHeaders(String name){return typeHeaders!=null&&name.equalsIgnoreCase("Content-Type")?Collections.enumeration(typeHeaders):super.getHeaders(name);}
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
        final GscJointImportRepository repo=mock(GscJointImportRepository.class);
        final JdbcTemplate db=mock(JdbcTemplate.class);
        final PlatformTransactionManager tx=mock(PlatformTransactionManager.class);
        final GscJointImportService service;
        Fixture(){
            when(tx.getTransaction(any())).thenAnswer(i->new SimpleTransactionStatus());
            service=new GscJointImportService(access,repo,db,tx,Clock.fixed(NOW,ZoneOffset.UTC));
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
        when(f.repo.preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("example.com"),any(GscQueryPageDayCsvParser.Receipt.class)))
            .thenAnswer(i->{
                var receipt=i.getArgument(5,GscQueryPageDayCsvParser.Receipt.class);
                assertEquals(WS,receipt.workspaceId());assertEquals(P,receipt.projectId());assertEquals(CFG,receipt.configVersionId());
                assertEquals(CatalogSnapshot.BASELINE,receipt.catalogVersionId());assertEquals(1,receipt.rowCount());
                assertFalse(receipt.reportedCtrConsistencyVerified());assertFalse(receipt.authorizesMetricPass());assertFalse(receipt.populationCoverageKnown());
                assertEquals(receipt.normalizedSha256(),GscQueryPageDayCsvParser.normalizedSha(receipt));
                assertFalse(receipt.toString().contains("private-query"));assertFalse(receipt.toString().contains("private-page"));
                return new GscJointImportRepository.Preview(PREVIEW,receipt.normalizedSha256(),P,CFG,NOW,NOW.plusSeconds(900),receipt);
            });
        CountingRequest req=request(valid());var p=f.service.preview(WS,P,ACTOR,req);
        assertEquals(PREVIEW,p.previewId());assertEquals(1,req.opens);assertEquals(bytes(valid()).length,req.read);
        var order=inOrder(f.access,f.repo);order.verify(f.access).authorize(WS,P,ACTOR,true);
        order.verify(f.repo).preview(eq(WS),eq(P),eq(ACTOR),eq(CFG),eq("example.com"),any());
    }
    @Test void strictJsonAndMetadataFailClosedNoRepo(){
        Fixture f=new Fixture();f.current();
        String v=valid();
        for(String bad:List.of(v.replace("\"country\":\"USA\"","\"country\":\"USA\",\"country\":\"USA\""),v+"{}",
            v.replace("\"country\":\"USA\"","\"country\":\"USA\",\"extra\":true"),v.replace("\"country\":\"USA\"","\"country\":null"),
            v.replace("\"confirmOnlyDeclaredFilters\":true","\"confirmOnlyDeclaredFilters\":false"),v.replace("2026-04-25","2026-04-26"),
            v.replace("\"expectedDomain\":\"example.com\"","\"expectedDomain\":\"other.com\""),v.replace("DOMAIN","URL_PREFIX"),
            v.replace("\"fileBase64\":\"","\"fileBase64\":\"!"))){
            RuntimeException problem=assertThrows(RuntimeException.class,()->f.service.preview(WS,P,ACTOR,request(bad)));
            assertTrue(problem instanceof PlanOnlyProblem||problem instanceof GscQueryPageDayCsvParser.Failure);
        }
        verifyNoInteractions(f.repo);
    }
    @Test void hostileUnknownJsonTokenAndFieldNameCapsAreRedacted(){
        String tokenFlood="{\"privateArray\":["+"0,".repeat(130)+"0]}";
        String longName="{\"private"+"x".repeat(65)+"\":true}";
        for(String body:List.of(tokenFlood,longName)){
            var e=assertThrows(PlanOnlyProblem.class,()->GscJointUploadBody.read(request(body),GscJointUploadBody.MAX_REQUEST_BYTES));
            assertEquals(400,e.status.value());assertEquals("INVALID_GSC_JOINT_UPLOAD",e.code);
            assertFalse(e.getMessage().contains("private"));assertNull(e.getCause());
        }
    }
    @Test void actualRawBoundDeclaredAndUnknownLength(){
        Fixture f=new Fixture();f.current();int cap=GscJointUploadBody.MAX_REQUEST_BYTES;
        CountingRequest declared=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[1],cap+1L);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,declared)).status.value());
        assertEquals(0,declared.opens);assertEquals(0,declared.read);
        CountingRequest chunked=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[cap+20],-1);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,chunked)).status.value());
        assertEquals(cap+1,chunked.read);
        CountingRequest lied=new CountingRequest("POST",PREVIEW_PATH,"application/json",new byte[cap+20],1);
        assertEquals(413,assertThrows(PlanOnlyProblem.class,()->f.service.preview(WS,P,ACTOR,lied)).status.value());
        assertEquals(cap+1,lied.read);
        verifyNoInteractions(f.repo);
        CountingRequest malformed=request("{}");assertTrue(GscJointUploadBody.read(malformed,cap).isObject());
        byte[] bad={(byte)0x7b,(byte)0xc0,(byte)0x7d};CountingRequest invalidEncoding=new CountingRequest("POST",PREVIEW_PATH,"application/json",bad,-1);
        assertEquals("INVALID_GSC_JOINT_UPLOAD",assertThrows(PlanOnlyProblem.class,()->GscJointUploadBody.read(invalidEncoding,cap)).code);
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
        for(String alias:List.of(BASE+"gsc%2Dquery-page-day-import-previews",BASE+"./"+GscJointUploadFilter.PREVIEWS,
            BASE+"/"+GscJointUploadFilter.PREVIEWS,BASE+GscJointUploadFilter.PREVIEWS+"/",BASE+GscJointUploadFilter.PREVIEWS+";x=y"))
            bad.add(new CountingRequest("POST",alias,"application/x-www-form-urlencoded",bytes("private"),-1));
        for(var req:bad){
            var response=new MockHttpServletResponse();
            new GscJointUploadFilter().doFilter(req,response,(r,s)->fail("Malformed upload reached security/dispatcher"));
            assertEquals(400,response.getStatus(),req.getRequestURI());assertEquals("no-store",response.getHeader("Cache-Control"));
            assertEquals(0,req.opens);assertEquals(0,req.read);assertFalse(response.getContentAsString().contains("private"));
        }
        for(String type:List.of("application/json","application/json;charset=UTF-8","application/json; charset=\"UTF-8\"")){
            var req=new CountingRequest("POST",PREVIEW_PATH,type,bytes(valid()),-1);var response=new MockHttpServletResponse();
            boolean[] chained={false};new GscJointUploadFilter().doFilter(req,response,(r,s)->chained[0]=true);
            assertTrue(chained[0]);assertEquals(0,req.opens);assertEquals("no-store",response.getHeader("Cache-Control"));
        }
        var old=new CountingRequest("POST",BASE+"gsc-query-import-previews","text/plain",bytes("legacy"),-1);var oldResponse=new MockHttpServletResponse();
        boolean[] chained={false};new GscJointUploadFilter().doFilter(old,oldResponse,(r,s)->chained[0]=true);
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
        assertEquals(GscJointUploadBody.MAX_CONFIRM_BYTES+1,huge.read);
        verifyNoMoreInteractions(f.repo);verifyNoInteractions(f.db);
    }
}
