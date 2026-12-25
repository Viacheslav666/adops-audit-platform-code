package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class GscUploadBodyTest {
    private MockHttpServletRequest body(byte[] raw){
        var r=new MockHttpServletRequest();r.setContentType("application/json");r.setContent(raw);return r;
    }
    private MockHttpServletRequest body(String text){return body(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    @Test void boundedStrictJsonUtf8NoDuplicateOrTrailing(){
        assertEquals(1,GscUploadBody.read(body("{\"x\":1}"),100).path("x").intValue());
        for(String invalid:List.of("{\"x\":1,\"x\":2}","{\"x\":1} {}","[]","null")){
            assertEquals("INVALID_GSC_UPLOAD",assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(body(invalid),100)).code);
        }
        assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(body("{\"x\":1}".getBytes(java.nio.charset.StandardCharsets.UTF_16LE)),100));
        assertEquals("GSC_UPLOAD_TOO_LARGE",assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(body(new byte[101]),100)).code);
        var encoded=body("{}");encoded.addHeader("Content-Encoding","gzip");assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(encoded,100));
        var missing=body("{}");missing.setContentType(null);assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(missing,100));
    }
    @Test void unknownLengthBodyStillBounded(){
        var r=new MockHttpServletRequest(){@Override public long getContentLengthLong(){return -1;}};
        r.setContentType("application/json");r.setContent(new byte[101]);
        assertEquals("GSC_UPLOAD_TOO_LARGE",assertThrows(PlanOnlyProblem.class,()->GscUploadBody.read(r,100)).code);
    }
    @Test void strictCanonicalBase64AndDecodedLengthBeforeParsing(){
        assertArrayEquals(new byte[]{102},GscUploadBody.decodeFile("Zg=="));
        for(String invalid:List.of("Zh==","Zg","Zg= ","Zg__","Z===","","====","Zg==\n"))
            assertThrows(PlanOnlyProblem.class,()->GscUploadBody.decodeFile(invalid));
        String max=Base64.getEncoder().encodeToString(new byte[GscUploadBody.MAX_FILE_BYTES]);
        assertEquals(GscUploadBody.MAX_BASE64_CHARS,max.length());assertEquals(GscUploadBody.MAX_FILE_BYTES,GscUploadBody.decodeFile(max).length);
        String over=Base64.getEncoder().encodeToString(new byte[GscUploadBody.MAX_FILE_BYTES+1]);
        assertEquals(GscUploadBody.MAX_BASE64_CHARS,over.length());
        assertEquals("GSC_UPLOAD_TOO_LARGE",assertThrows(PlanOnlyProblem.class,()->GscUploadBody.decodeFile(over)).code);
    }
}
