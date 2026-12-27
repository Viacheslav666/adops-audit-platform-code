package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.Arrays;
import java.util.Collections;

/** Bounded JSON and canonical Base64 decoder for an offline owner-declared normalized report. */
final class CanonryAgentJourneyUploadBody {
    static final int MAX_REQUEST_BYTES=100_000, MAX_CONFIRM_BYTES=4096, MAX_BASE64_CHARS=87_384;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(MAX_REQUEST_BYTES)
            .maxNestingDepth(4).maxNumberLength(12).maxTokenCount(64).maxNameLength(64).maxDocumentLength(MAX_REQUEST_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
        .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private CanonryAgentJourneyUploadBody(){}
    static boolean supportedMedia(HttpServletRequest request){
        var types=Collections.list(request.getHeaders("Content-Type"));
        // This family deliberately rejects any Content-Encoding header, including identity.
        if(types.size()!=1)return false;
        String type=request.getContentType();
        if(type==null||!type.equals(types.getFirst())||type.indexOf(',')>=0)return false;
        return type.matches("(?i)[ \\t]*application/json(?:[ \\t]*;[ \\t]*charset[ \\t]*=[ \\t]*(?:UTF-8|\\\"UTF-8\\\"))?[ \\t]*");
    }
    static boolean validFraming(HttpServletRequest request){
        var transfers=Collections.list(request.getHeaders("Transfer-Encoding"));
        var lengths=Collections.list(request.getHeaders("Content-Length"));
        if(!transfers.isEmpty()||lengths.size()>1||!Collections.list(request.getHeaders("Content-Encoding")).isEmpty()||Collections.list(request.getHeaders("Content-Type")).size()>1)return false;
        if(!lengths.isEmpty()){
            String length=lengths.getFirst();
            if(!length.matches("(?:0|[1-9][0-9]{0,18})"))return false;
            try{if(Long.parseLong(length)!=request.getContentLengthLong())return false;}catch(NumberFormatException e){return false;}
        }
        return true;
    }
    static JsonNode read(HttpServletRequest request,int maxBytes){
        if(maxBytes!=MAX_REQUEST_BYTES&&maxBytes!=MAX_CONFIRM_BYTES)throw new IllegalStateException("Unsupported body limit");
        if(!validFraming(request))throw headers();
        if(!supportedMedia(request))throw media();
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
            if(request.getContentLengthLong()>=0&&request.getContentLengthLong()!=length)throw headers();
            // Strict UTF-8 only; no BOM, alternate UTF encodings, or parser source-bearing errors.
            if(length>=3&&(raw[0]&255)==0xef&&(raw[1]&255)==0xbb&&(raw[2]&255)==0xbf)throw encoding();
            chars=new char[length];
            CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer decoded=CharBuffer.wrap(chars);
            CoderResult result=decoder.decode(ByteBuffer.wrap(raw,0,length),decoded,true);
            if(!result.isUnderflow())throw encoding();
            if(!decoder.flush(decoded).isUnderflow())throw encoding();
            try(JsonParser parser=JSON.getFactory().createParser(chars,0,decoded.position())){
                JsonNode root=JSON.readTree(parser);
                if(root==null||!root.isObject())throw invalid();
                validateUnicode(root,true);
                return root;
            }
        }catch(IOException ex){throw invalid();}
        finally{Arrays.fill(raw,(byte)0);if(chars!=null)Arrays.fill(chars,'\0');}
    }
    private static void validateUnicode(JsonNode node,boolean root){
        if(node.isTextual()){
            String value=node.textValue();validText(value);if(value.getBytes(StandardCharsets.UTF_8).length>128)throw invalid();
        }else if(node.isObject()){
            var fields=node.fields();
            while(fields.hasNext()){
                var field=fields.next();validText(field.getKey());
                if(field.getKey().getBytes(StandardCharsets.UTF_8).length>64)throw invalid();
                if(root&&"fileBase64".equals(field.getKey())&&field.getValue().isTextual()){
                    String encoded=field.getValue().textValue();validText(encoded);
                    if(encoded.length()>MAX_BASE64_CHARS)throw tooLarge();
                }else validateUnicode(field.getValue(),false);
            }
        }else if(node.isArray())for(JsonNode value:node)validateUnicode(value,false);
    }
    private static void validText(String value){
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(Character.isISOControl(c))throw invalid();
            if(Character.isHighSurrogate(c)){if(++i>=value.length()||!Character.isLowSurrogate(value.charAt(i)))throw invalid();}
            else if(Character.isLowSurrogate(c))throw invalid();
        }
    }
    static CanonryAgentJourneyProblem headers(){return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.INVALID_CANONRY_AGENT_JOURNEY_HEADERS);}
    static CanonryAgentJourneyProblem media(){return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.CANONRY_AGENT_JOURNEY_MEDIA_UNSUPPORTED);}
    static CanonryAgentJourneyProblem encoding(){return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.INVALID_CANONRY_AGENT_JOURNEY_FORMAT);}
    static CanonryAgentJourneyProblem invalid(){return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.INVALID_CANONRY_AGENT_JOURNEY_FORMAT);}
    static CanonryAgentJourneyProblem tooLarge(){return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.CANONRY_AGENT_JOURNEY_FILE_LIMIT);}
}
