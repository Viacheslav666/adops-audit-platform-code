package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** Strict, bounded request body for manual-upload routes only. No raw file/name is persisted or logged. */
final class GscUploadBody {
    static final int MAX_FILE_BYTES=1_048_576;
    static final int MAX_BASE64_CHARS=1_398_104;
    static final int MAX_REQUEST_BYTES=1_572_864;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(MAX_REQUEST_BYTES).maxNestingDepth(12).maxNumberLength(32).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private GscUploadBody(){}
    static JsonNode read(HttpServletRequest request,int maxBytes){
        String encoding=request.getHeader("Content-Encoding");
        if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw invalid();
        if(request.getContentType()==null)throw invalid();
        try{
            MediaType content=MediaType.parseMediaType(request.getContentType());
            if(!"application".equalsIgnoreCase(content.getType())||!"json".equalsIgnoreCase(content.getSubtype())||
              content.getCharset()!=null&&!StandardCharsets.UTF_8.equals(content.getCharset()))throw invalid();
        }catch(IllegalArgumentException ex){throw invalid();}
        long len=request.getContentLengthLong();if(len>maxBytes)throw tooLarge();
        byte[] raw=null;
        try(InputStream in=request.getInputStream()){
            raw=in.readNBytes(maxBytes+1);if(raw.length>maxBytes)throw tooLarge();
            // Require UTF-8 rather than Jackson auto-detecting arbitrary JSON encodings.
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            JsonNode result=JSON.readTree(text);if(result==null||!result.isObject())throw invalid();return result;
        }catch(IOException ex){throw invalid();}
        finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    static byte[] decodeFile(String encoded){
        if(encoded==null||encoded.isEmpty()||encoded.length()%4!=0)throw invalid();
        if(encoded.length()>MAX_BASE64_CHARS)throw tooLarge();
        int n=encoded.length(),pad=(encoded.charAt(n-1)=='='?1:0)+(encoded.charAt(n-2)=='='?1:0);
        long bytes=(long)n/4*3-pad;if(bytes>MAX_FILE_BYTES)throw tooLarge();if(bytes<=0)throw invalid();
        for(int i=0;i<n;i++){char c=encoded.charAt(i);if(i>=n-pad){if(c!='=')throw invalid();}
            else if(!(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='+'||c=='/'))throw invalid();}
        byte[] file;
        try{file=Base64.getDecoder().decode(encoded);}catch(IllegalArgumentException ex){throw invalid();}
        // Canonical padded encoding only, rejects alternate trailing-bit encodings of identical bytes.
        if(file.length!=bytes||!encoded.equals(Base64.getEncoder().encodeToString(file))){Arrays.fill(file,(byte)0);throw invalid();}
        return file;
    }
    static PlanOnlyProblem invalid(){return PlanOnlyProblem.bad("INVALID_GSC_UPLOAD","Malformed or unsupported manual upload request");}
    static PlanOnlyProblem tooLarge(){return new PlanOnlyProblem(HttpStatus.PAYLOAD_TOO_LARGE,"GSC_UPLOAD_TOO_LARGE","CSV must be no larger than 1 MiB");}
}
