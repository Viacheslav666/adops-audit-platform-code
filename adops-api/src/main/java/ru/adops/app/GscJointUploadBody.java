package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.Arrays;
import java.util.Collections;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;

/** Separate bounded JSON decoder. Only approved preview route receives CSV bytes. */
final class GscJointUploadBody {
    static final int MAX_REQUEST_BYTES=GscQueryPageDayCsvParser.MAX_REQUEST_BYTES, MAX_CONFIRM_BYTES=4096;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(MAX_REQUEST_BYTES)
            .maxNestingDepth(4).maxNumberLength(32).maxTokenCount(128).maxNameLength(64).maxDocumentLength(MAX_REQUEST_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
        .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private GscJointUploadBody(){}
    static boolean supportedMedia(HttpServletRequest request){
        var encodings=Collections.list(request.getHeaders("Content-Encoding"));
        var types=Collections.list(request.getHeaders("Content-Type"));
        if(encodings.size()>1||types.size()!=1)return false;
        String encoding=encodings.isEmpty()?null:encodings.getFirst();
        if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))return false;
        String type=request.getContentType();
        if(type==null||!type.equals(types.getFirst())||type.indexOf(',')>=0)return false;
        return type.matches("(?i)[ \\t]*application/json(?:[ \\t]*;[ \\t]*charset[ \\t]*=[ \\t]*(?:UTF-8|\\\"UTF-8\\\"))?[ \\t]*");
    }
    static JsonNode read(HttpServletRequest request,int maxBytes){
        if(maxBytes!=MAX_REQUEST_BYTES&&maxBytes!=MAX_CONFIRM_BYTES)throw new IllegalStateException("Unsupported body limit");
        if(!supportedMedia(request))throw invalid();
        if(request.getContentLengthLong()>maxBytes)throw tooLarge();
        byte[] raw=new byte[maxBytes+1];char[] chars=null;
        try(InputStream in=request.getInputStream()){
            int length=0;
            while(length<raw.length){
                int n=in.read(raw,length,raw.length-length);
                if(n<0)break;
                if(n==0){int one=in.read();if(one<0)break;raw[length++]=(byte)one;}else length+=n;
            }
            if(length>maxBytes)throw tooLarge();
            // Strict UTF-8 only; no BOM, alternate UTF encodings, or parser source-bearing errors.
            if(length>=3&&(raw[0]&255)==0xef&&(raw[1]&255)==0xbb&&(raw[2]&255)==0xbf)throw invalid();
            chars=new char[length];
            CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer decoded=CharBuffer.wrap(chars);
            CoderResult result=decoder.decode(ByteBuffer.wrap(raw,0,length),decoded,true);
            if(!result.isUnderflow())throw invalid();
            if(!decoder.flush(decoded).isUnderflow())throw invalid();
            try(JsonParser parser=JSON.getFactory().createParser(chars,0,decoded.position())){
                JsonNode root=JSON.readTree(parser);
                if(root==null||!root.isObject())throw invalid();
                return root;
            }
        }catch(IOException ex){throw invalid();}
        finally{Arrays.fill(raw,(byte)0);if(chars!=null)Arrays.fill(chars,'\0');}
    }
    static PlanOnlyProblem invalid(){return PlanOnlyProblem.bad("INVALID_GSC_JOINT_UPLOAD","Malformed or unsupported joint GSC upload request");}
    static PlanOnlyProblem tooLarge(){return new PlanOnlyProblem(HttpStatus.PAYLOAD_TOO_LARGE,"GSC_JOINT_UPLOAD_TOO_LARGE","Joint GSC request exceeds the byte limit");}
}
