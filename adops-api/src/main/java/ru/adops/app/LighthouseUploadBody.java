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
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;

/** Separate bounded JSON decoder. Only approved preview route receives native report bytes. */
final class LighthouseUploadBody {
    static final int MAX_REQUEST_BYTES=LighthouseNativeReportParser.MAX_REQUEST_BYTES, MAX_CONFIRM_BYTES=4096;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(LighthouseNativeReportParser.MAX_BASE64_CHARS)
            .maxNestingDepth(4).maxNumberLength(32).maxTokenCount(128).maxNameLength(64).maxDocumentLength(MAX_REQUEST_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
        .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private LighthouseUploadBody(){}
    static boolean supportedMedia(HttpServletRequest request){
        var encodings=Collections.list(request.getHeaders("Content-Encoding"));
        var types=Collections.list(request.getHeaders("Content-Type"));
        if(encodings.size()>1||types.size()!=1||!validFraming(request))return false;
        String encoding=encodings.isEmpty()?null:encodings.getFirst();
        if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))return false;
        String type=request.getContentType();
        if(type==null||!type.equals(types.getFirst())||type.indexOf(',')>=0)return false;
        return type.matches("(?i)[ \\t]*application/json(?:[ \\t]*;[ \\t]*charset[ \\t]*=[ \\t]*(?:UTF-8|\\\"UTF-8\\\"))?[ \\t]*");
    }
    static boolean validFraming(HttpServletRequest request){
        var transfers=Collections.list(request.getHeaders("Transfer-Encoding"));
        var lengths=Collections.list(request.getHeaders("Content-Length"));
        if(transfers.size()>1||lengths.size()>1)return false;
        // Ordinary chunked POSTs remain bounded; no alternate transfer coding, duplicate framing or CL+TE.
        if(!transfers.isEmpty()&&(!transfers.getFirst().equalsIgnoreCase("chunked")||!lengths.isEmpty()||
            request.getContentLengthLong()>=0))return false;
        if(!lengths.isEmpty()){
            String length=lengths.getFirst();
            if(!length.matches("(?:0|[1-9][0-9]{0,18})"))return false;
            try{if(Long.parseLong(length)!=request.getContentLengthLong())return false;}catch(NumberFormatException e){return false;}
        }
        return true;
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
                validateUnicode(root);
                return root;
            }
        }catch(IOException ex){throw invalid();}
        finally{Arrays.fill(raw,(byte)0);if(chars!=null)Arrays.fill(chars,'\0');}
    }
    private static void validateUnicode(JsonNode node){
        if(node.isTextual())validText(node.textValue());
        else if(node.isObject()){
            var fields=node.fields();
            while(fields.hasNext()){var field=fields.next();validText(field.getKey());validateUnicode(field.getValue());}
        }else if(node.isArray())for(JsonNode value:node)validateUnicode(value);
    }
    private static void validText(String value){
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(Character.isHighSurrogate(c)){if(++i>=value.length()||!Character.isLowSurrogate(value.charAt(i)))throw invalid();}
            else if(Character.isLowSurrogate(c))throw invalid();
        }
    }
    static PlanOnlyProblem invalid(){return PlanOnlyProblem.bad("INVALID_LIGHTHOUSE_UPLOAD","Malformed or unsupported Lighthouse upload request");}
    static PlanOnlyProblem tooLarge(){return new PlanOnlyProblem(HttpStatus.PAYLOAD_TOO_LARGE,"LIGHTHOUSE_UPLOAD_TOO_LARGE","Lighthouse request exceeds the byte limit");}
}
