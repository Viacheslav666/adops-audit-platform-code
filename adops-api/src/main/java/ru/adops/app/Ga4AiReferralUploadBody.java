package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.Arrays;
import java.util.Collections;

/** Bounded JSON and canonical Base64 decoder for a single owner-declared CSV upload family. */
final class Ga4AiReferralUploadBody {
    static final int MAX_REQUEST_BYTES=1_450_000, MAX_CONFIRM_BYTES=4096, MAX_FILE_BYTES=1_048_576;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(MAX_REQUEST_BYTES)
            .maxNestingDepth(4).maxNumberLength(32).maxTokenCount(128).maxNameLength(64).maxDocumentLength(MAX_REQUEST_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
        .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private Ga4AiReferralUploadBody(){}
    static boolean supportedMedia(HttpServletRequest request){
        var encodings=Collections.list(request.getHeaders("Content-Encoding"));
        var types=Collections.list(request.getHeaders("Content-Type"));
        // This family deliberately rejects any Content-Encoding header, including identity.
        if(!encodings.isEmpty()||types.size()!=1||!validFraming(request))return false;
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
            if(request.getContentLengthLong()>=0&&request.getContentLengthLong()!=length)throw invalid();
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
    // Linear canonical standard Base64 validation: padded only when necessary, no whitespace or
    // alternate alphabet, and unused low bits of the final sextet must be zero.
    static byte[] decodeFile(String value){
        int n=value.length(),max=4*((MAX_FILE_BYTES+2)/3);
        if(n>max)throw new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_FILE_LIMIT);
        if(n%4!=0)throw invalid();
        int padding=n==0?0:value.charAt(n-1)=='='?(n>1&&value.charAt(n-2)=='='?2:1):0;
        int data=n-padding;
        for(int i=0;i<data;i++)if(sextet(value.charAt(i))<0)throw invalid();
        if(padding!=0&&(data==0||(sextet(value.charAt(data-1))&(padding==2?15:3))!=0))throw invalid();
        int decoded=(n/4)*3-padding;
        if(decoded>MAX_FILE_BYTES)throw new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_FILE_LIMIT);
        try{
            byte[] raw=java.util.Base64.getDecoder().decode(value);
            if(raw.length!=decoded){Arrays.fill(raw,(byte)0);throw invalid();}
            return raw;
        }catch(IllegalArgumentException ex){throw invalid();}
    }
    private static int sextet(char c){
        if(c>='A'&&c<='Z')return c-'A';
        if(c>='a'&&c<='z')return c-'a'+26;
        if(c>='0'&&c<='9')return c-'0'+52;
        if(c=='+')return 62;if(c=='/')return 63;return -1;
    }
    static Ga4AiReferralProblem invalid(){return new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.INVALID_GA4_AI_REFERRAL_REQUEST);}
    static Ga4AiReferralProblem tooLarge(){return new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_REQUEST_LIMIT);}
}
