package ru.adops.app.connector.ga4;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class Ga4AiReferralCsvParserTest {
    private static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final String ORIGIN="https://example.com/";
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-11-29T06:00:00.987654321Z"),ZoneOffset.UTC);
    private static final Instant EXPORTED=Instant.parse("2026-11-28T05:00:00.123456Z");
    private static final String H=Ga4AiReferralCsvParser.HEADER;
    private static final String GOLDEN=H+"\n"+
        "20261001,CHATGPT.COM,referral,/p%C3%A9,3\n"+
        "20261115,claude.ai,referral,/alpha,0\n"+
        "20261115,claude.ai,referral,/beta,~\n"+
        "20261115,chat.openai.com,referral,(not set),10\n"+
        "20261115,perplexity.ai,referral,(other),0\n"+
        "20261115,gemini.google.com,referral,,-\n"+
        "20261115,copilot.microsoft.com,Referral,/hidden,123\n"+
        "20261115,chatgpt.com,,/hidden2,4\n"+
        "20261115,(direct),(none),/no-ai,100\n"+
        "20261115,team.chatgpt.com,referral,/other,10\n"+
        "20261115,,referral,/misc,9\n";
    private static Ga4AiReferralCsvParser parser(){
        return new Ga4AiReferralCsvParser(new Binding(WORKSPACE,PROJECT,CONFIG,Ga4AiReferralCsvParser.CATALOG_VERSION,ORIGIN),CLOCK);
    }
    private static Metadata metadata(SourceSelection selection,Long count){
        return new Metadata("123456789","America/New_York",ORIGIN,LocalDate.parse("2026-10-29"),LocalDate.parse("2026-11-25"),
            LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-28"),EXPORTED,selection,
            QualityDeclaration.UNKNOWN,QualityDeclaration.NO,QualityDeclaration.YES,count,true,true,true,true);
    }
    private static Metadata metadata(){return metadata(SourceSelection.OWNER_SELECTED_ROWS,null);}
    private static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static Receipt parse(String s){return parser().parse(RECEIPT,metadata(),utf8(s));}
    private static String single(String row){return H+"\n"+row;}
    private static String row(String source,String medium,String path,String n){return "20261115,"+source+","+medium+","+path+","+n;}
    private static Failure rejects(Reason reason,Integer ordinal,String text){
        return rejects(reason,ordinal,metadata(),utf8(text));
    }
    private static Failure rejects(Reason reason,Integer ordinal,Metadata metadata,byte[] bytes){
        Failure f=assertThrows(Failure.class,()->parser().parse(RECEIPT,metadata,bytes));
        assertEquals(reason,f.reason());assertEquals(ordinal,f.row());
        assertEquals("GA4_AI_REFERRAL_"+reason.name()+(ordinal==null?"":" (row "+ordinal+")"),f.getMessage());
        return f;
    }
    @Test void allClassificationsAndIndependentCanonicalGolden(){
        Receipt r=parser().parse(RECEIPT,metadata(SourceSelection.OWNER_SELECTED_ROWS,12L),utf8(GOLDEN));
        assertEquals(11,r.returnedRows());assertEquals(3,r.knownReferralPathRows());assertEquals(3,r.knownReferralNoPathRows());
        assertEquals(2,r.knownNonReferralRows());assertEquals(3,r.unrecognizedSourceRows());
        assertEquals(SourceTrust.OWNER_UPLOADED_UNVERIFIED,r.sourceTrust());assertEquals(Coverage.OWNER_EXPORTED_ROWS_UNKNOWN,r.coverage());
        assertFalse(r.populationCoverageKnown());assertFalse(r.authorizesMetricPass());
        assertEquals(Instant.parse("2026-11-26T05:00:00Z"),r.currentEndExclusiveAt());
        assertEquals(Instant.parse("2026-11-29T06:00:00.987654Z"),r.parsedAt());
        assertEquals("2026-11-26T05:00:00.000000Z",Ga4AiReferralCsvParser.canonicalInstant(r.currentEndExclusiveAt()));
        assertEquals("30858f73d0a060c934a9ae476463d65be401abeb6ee88b0a94e34e70db4fb2db",r.declarationSha256());
        assertEquals("bfa86b3bf7c04129ede7fd204f75b570c8a5e3dc3e9892a5dd668c0e85f6bdd9",r.normalizedSha256());
        assertEquals("4ccc3842c5a3250e58c1b08ae74c0618d865e403a2f95183be44ac9a0ffca7ce",r.rawFileSha256());assertEquals(489,r.rawFileBytes());
        assertEquals(r.declarationSha256(),Ga4AiReferralCsvParser.declarationSha256(r));
        assertEquals(r.normalizedSha256(),Ga4AiReferralCsvParser.normalizedSha256(r));
        Row a=r.rows().get(0);assertEquals("chatgpt.com",a.sourceHost());assertEquals(1,a.ordinal());
        assertEquals(Classification.KNOWN_REFERRAL_PATH,a.classification());assertEquals(LandingKind.PATH,a.landingKind());
        assertEquals(Ga4AiReferralCsvParser.sha256(utf8("/p%C3%A9")),a.landingPathSha256());assertEquals(SessionsState.POSITIVE,a.sessionsState());assertEquals(3L,a.reportedSessions());
        assertEquals(SessionsState.EXPLICIT_ZERO,r.rows().get(1).sessionsState());assertEquals(0L,r.rows().get(1).reportedSessions());
        assertEquals(SessionsState.UNAVAILABLE,r.rows().get(2).sessionsState());assertNull(r.rows().get(2).reportedSessions());
        assertEquals(List.of(LandingKind.NOT_SET,LandingKind.OTHER,LandingKind.UNAVAILABLE),r.rows().subList(3,6).stream().map(Row::landingKind).toList());
        for(Row masked:r.rows().subList(3,11)){
            assertEquals(SessionsState.NOT_RETAINED,masked.sessionsState());assertNull(masked.reportedSessions());assertNull(masked.landingPathSha256());
        }
        for(Row unknown:r.rows().subList(8,11)){assertNull(unknown.sourceHost());assertNull(unknown.landingKind());}
        assertFalse(r.toString().contains("/p%C3%A9"));assertFalse(r.toString().contains("/hidden"));assertFalse(r.toString().contains("team.chatgpt.com"));
        assertFalse(r.toString().contains("123456789"));assertFalse(metadata().toString().contains("123456789"));
    }
    @Test void wireIsClosedExplicitNullAndMicrosecondFixed() throws Exception {
        ObjectMapper mapper=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        // Deliberately set a global null-omission default to exercise new-only receipt annotation.
        mapper.setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);
        Receipt r=parse(GOLDEN);byte[] encoded=mapper.writeValueAsBytes(r);JsonNode j=mapper.readTree(encoded);
        assertEquals(41,j.size());assertEquals(8,j.get("rows").get(0).size());
        assertTrue(j.has("declaredProviderRowCount"));assertTrue(j.get("declaredProviderRowCount").isNull());
        JsonNode hidden=j.get("rows").get(8);assertEquals(8,hidden.size());
        for(String key:List.of("sourceHost","landingKind","landingPathSha256","reportedSessions"))assertTrue(hidden.get(key).isNull());
        assertEquals("2026-11-26T05:00:00.000000Z",j.get("currentEndExclusiveAt").textValue());
        assertEquals("2026-11-28T05:00:00.123456Z",j.get("declaredExportedAt").textValue());
        assertEquals("2026-11-29T06:00:00.987654Z",j.get("parsedAt").textValue());
        assertTrue(encoded.length<Ga4AiReferralCsvParser.MAX_FILE_BYTES);
        Receipt restored=mapper.readValue(encoded,Receipt.class);assertEquals(r,restored);
        assertEquals(r.normalizedSha256(),Ga4AiReferralCsvParser.normalizedSha256(restored));
    }
    @Test void onlyExactKnownHostAndReferralLiteralRetainObservations(){
        for(String host:Ga4AiReferralCsvParser.HOSTS){
            assertEquals(Classification.KNOWN_REFERRAL_PATH,parse(single(row(host.toUpperCase(Locale.ROOT),"referral","/", "1"))).rows().getFirst().classification());
        }
        for(String label:List.of("notchatgpt.com","chatgpt.com.evil.example","team.chatgpt.com","chatgpt.com.","(direct)","(none)","(not set)","(other)","Chat GPT","")){
            Row r=parse(single(row(label,"referral","/","1"))).rows().getFirst();assertEquals(Classification.UNRECOGNIZED_SOURCE,r.classification());assertNull(r.sourceHost());assertNull(r.reportedSessions());
        }
        for(String medium:List.of("Referral","REFERRAL","referral-test","organic","(none)","(not set)","")){
            Row r=parse(single(row("chatgpt.com",medium,"/","1"))).rows().getFirst();assertEquals(Classification.KNOWN_NON_REFERRAL,r.classification());assertNull(r.reportedSessions());
        }
    }
    @Test void strictHeaderQuotedCellsAndEmptyTable(){
        for(String text:List.of(H,H+"\n",H+"\r\n","\uFEFF"+H,"\uFEFF"+H+"\r\n"))assertEquals(0,parse(text).returnedRows());
        assertEquals(1,parse(H+"\r\n\"20261115\",\"chatgpt.com\",\"referral\",\"/comma,path\",\"1\"").returnedRows());
        for(String text:List.of("\"date\",sessionSource,sessionMedium,landingPage,sessions",H+" ",H+",",H.replace("sessions","Sessions")," "+H,H+"\r",H+";"))rejects(Reason.INVALID_HEADER,0,text);
        rejects(Reason.INVALID_ROW,1,H+"\n\n");
        rejects(Reason.INVALID_CSV,1,single("20261115,chatgpt.com,referral,\"/unclosed,1"));
        rejects(Reason.INVALID_CSV,1,single("20261115,chatgpt.com,referral,\"/ok\"x,1"));
        rejects(Reason.INVALID_CSV,1,single("20261115,chatgpt.com,referral,/ok,1\r"));
        rejects(Reason.INVALID_ROW,1,single("20261115,chatgpt.com,referral,/ok,1,extra"));
        rejects(Reason.INVALID_ROW,1,single("20261115,chatgpt.com,referral,/ok"));
        rejects(Reason.INVALID_PATH,1,single("20261115,chatgpt.com,referral,\"/a\"\"b\",1"));
    }
    @Test void strictEncodingAndOpaqueErrors(){
        rejects(Reason.INVALID_ENCODING,null,metadata(),new byte[]{(byte)0xc3,0x28});
        for(String bad:List.of("\u0000","\u0009","\u0085","\u202e","\uFEFF","\u200d"))
            rejects(Reason.INVALID_ENCODING,null,single(row("chatgpt.com","referral","/x"+bad,"1")));
        Failure f=rejects(Reason.INVALID_SOURCE,1,single(row("private-placeholder@example.com","referral","/","1")));
        assertFalse(f.toString().contains("private-placeholder"));
    }
    @Test void labelsAndSessionsBoundedCanonical(){
        for(String bad:List.of("=FORMULA","+formula","-formula","@formula"," chatgpt.com","chatgpt.com ","https://chatgpt.com","chatgpt.com:443","a/b","a%20","пример","a?b","a@b", "x".repeat(254)))
            rejects(Reason.INVALID_SOURCE,1,single(row(bad,"referral","/","1")));
        rejects(Reason.INVALID_MEDIUM,1,single(row("chatgpt.com","m".repeat(129),"/","1")));
        assertEquals(Classification.UNRECOGNIZED_SOURCE,parse(single(row("x".repeat(253),"m".repeat(128),"/","1"))).rows().getFirst().classification());
        assertEquals(Ga4AiReferralCsvParser.MAX_INTEGER,parse(single(row("chatgpt.com","referral","/","9007199254740991"))).rows().getFirst().reportedSessions());
        for(String bad:List.of("00","01","-1","+1","1.0","1e1"," 1","1 ","9007199254740992","12345678901234567","=SUM(1)","null"))
            rejects(Reason.INVALID_SESSIONS,1,single(row("chatgpt.com","referral","/",bad)));
        for(String unavailable:List.of("","~","-"))assertEquals(SessionsState.UNAVAILABLE,parse(single(row("chatgpt.com","referral","/",unavailable))).rows().getFirst().sessionsState());
    }
    @Test void absolutePathsOnlyAndRawHashRatherThanNormalizedHash(){
        for(String bad:List.of("https://example.com/","//example.com/","/x//y","/x/..","/./x","/x?","/x?q=1","/x#","/x#fragment","/a\\b","/%2f","/%5C","/%2e","/%25","/%3F","/%23","/%00","/%7f","/%C2%85","/%E2%80%AE","/%FF","/a b","/x%20","/%zz","/"+"a".repeat(2048)))
            rejects(Reason.INVALID_PATH,1,single(row("chatgpt.com","referral",bad,"1")));
        for(String good:List.of("/","/a/","/café","/caf%C3%A9","/caf%c3%a9","/"+"a".repeat(2047))){
            Row r=parse(single(row("chatgpt.com","referral",good,"1"))).rows().getFirst();
            assertEquals(Ga4AiReferralCsvParser.sha256(utf8(good)),r.landingPathSha256());
        }
        assertNotEquals(parse(single(row("chatgpt.com","referral","/café","1"))).rows().getFirst().landingPathSha256(),
            parse(single(row("chatgpt.com","referral","/caf%C3%A9","1"))).rows().getFirst().landingPathSha256());
    }
    @Test void duplicateTupleRejectedAcrossRecognizedCaseAndMetricStates(){
        for(String n:List.of("1","0","~")){
            String first=row("CHATGPT.COM","referral","/x",n),second=row("chatgpt.com","referral","/x","2");
            rejects(Reason.DUPLICATE_ROW,2,single(first+"\n"+second));
        }
        String unknown=row("unknown.example","referral","/a","1");
        rejects(Reason.DUPLICATE_ROW,2,single(unknown+"\n"+unknown));
        assertEquals(2,parse(single(unknown+"\n"+row("Unknown.example","referral","/a","1"))).returnedRows());
        assertEquals(2,parse(single(row("chatgpt.com","referral","/a","1")+"\n"+row("chatgpt.com","Referral","/a","1"))).returnedRows());
        assertEquals(2,parse(single("20261001,chatgpt.com,referral,/a,1\n"+row("chatgpt.com","referral","/a","1"))).returnedRows());
    }
    @Test void metadataAndDayBoundaryValidation(){
        for(String bad:List.of("20260930","20261126","20261131","2026101","2026-11-15","202611150","00000101"))
            rejects(Reason.INVALID_DATE,1,single(bad+",chatgpt.com,referral,/,1"));
        assertEquals(2,parse(single("20261001,chatgpt.com,referral,/,1\n20261125,chatgpt.com,referral,/,1")).returnedRows());
        Metadata m=metadata();
        for(Instant instant:List.of(Instant.parse("2026-11-28T04:59:59.999999Z"),Instant.parse("2026-11-30T00:00:00Z"),Instant.parse("2026-11-28T05:00:00.123456001Z"))){
            Metadata bad=new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.currentStartDate(),m.currentEndDate(),m.priorStartDate(),m.priorEndDate(),instant,m.sourceSelection(),
                m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),null,true,true,true,true);
            rejects(Reason.INVALID_METADATA,null,bad,new byte[]{(byte)0xff}); // metadata before decode
        }
        Metadata gap=new Metadata(m.propertyId(),m.propertyTimezone(),m.declaredOrigin(),m.currentStartDate().plusDays(1),m.currentEndDate().plusDays(1),
            m.priorStartDate(),m.priorEndDate(),EXPORTED,m.sourceSelection(),m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),null,true,true,true,true);
        rejects(Reason.INVALID_METADATA,null,gap,utf8(H));
        Metadata wrong=new Metadata(m.propertyId(),"UTC+04:00",m.declaredOrigin(),m.currentStartDate(),m.currentEndDate(),m.priorStartDate(),m.priorEndDate(),EXPORTED,
            m.sourceSelection(),m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),null,true,true,true,true);
        rejects(Reason.INVALID_METADATA,null,wrong,utf8(H));
        Metadata flags=new Metadata(m.propertyId(),m.propertyTimezone(),"https://other.example.com/",m.currentStartDate(),m.currentEndDate(),m.priorStartDate(),m.priorEndDate(),EXPORTED,
            m.sourceSelection(),m.thresholding(),m.sampling(),m.dataLossFromOtherRow(),null,true,true,true,false);
        rejects(Reason.INVALID_METADATA,null,flags,utf8(H));
        assertEquals(Instant.parse("2026-11-26T05:00:00Z"),parser().validateMetadata(m));
    }
    @Test void selectionCountsAndLimits(){
        String one=single(row("chatgpt.com","referral","/","1"));
        assertEquals(1,parser().parse(RECEIPT,metadata(SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,1L),utf8(one)).returnedRows());
        rejects(Reason.INVALID_METADATA,null,metadata(SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,2L),utf8(one));
        rejects(Reason.INVALID_METADATA,null,metadata(SourceSelection.OWNER_SELECTED_ROWS,0L),utf8(one));
        assertEquals(1,parser().parse(RECEIPT,metadata(SourceSelection.OWNER_SELECTED_ROWS,999L),utf8(one)).returnedRows());
        assertEquals(0,parser().parse(RECEIPT,metadata(SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS,0L),utf8(H)).returnedRows());
        rejects(Reason.FILE_LIMIT,null,metadata(),new byte[0]);rejects(Reason.FILE_LIMIT,null,metadata(),new byte[Ga4AiReferralCsvParser.MAX_FILE_BYTES+1]);
        var b=new StringBuilder(H);
        for(int i=1;i<=1000;i++)b.append('\n').append(row("chatgpt.com","referral","/page-"+i,"1"));
        assertEquals(1000,parse(b.toString()).returnedRows());
        b.append('\n').append(row("chatgpt.com","referral","/extra","1"));
        rejects(Reason.ROW_LIMIT,1001,b.toString());
    }
}
