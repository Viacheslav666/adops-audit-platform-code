package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The route-only closed error DTO; no untrusted raw data or hidden proof in errors. */
final class SerpAdvancedProblem extends RuntimeException {
    enum Code {
        INVALID_SERP_REPORT(400), INVALID_SERP_SCOPE(400), INVALID_SERP_FORMAT(400),
        INVALID_SERP_CONFIRMATION(400), INVALID_SERP_HEADERS(400),
        SERP_PREVIEW_NOT_FOUND(404), SERP_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        SERP_CONFIG_STALE(409), SERP_PREVIEW_EXPIRED(409), SERP_PREVIEW_MISMATCH(409),
        SERP_PREVIEW_USED(409), SERP_DUPLICATE_REPORT(409), SERP_PREVIEW_LIMIT(409),
        SERP_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409), SERP_FILE_LIMIT(413),
        SERP_MEDIA_UNSUPPORTED(415), SERP_PREVIEW_RATE_LIMIT(429), INVALID_STORED_SERP_SOURCE(500),
        SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer itemOrdinal;
    SerpAdvancedProblem(Code code){this(code,null);}
    SerpAdvancedProblem(Code code,Integer itemOrdinal){
        super(code.name(),null,false,false);this.code=code;
        this.itemOrdinal=itemOrdinal!=null&&itemOrdinal>=1&&itemOrdinal<=500?itemOrdinal:null;
    }
    Code code(){return code;}
    int status(){return code.status;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Dto(String type,String title,int status,String detail,String code,Integer itemOrdinal){}
    Dto dto(){
        String title=switch(status()){
            case 400->"Bad Request";case 404->"Not Found";case 409->"Conflict";
            case 413->"Payload Too Large";case 415->"Unsupported Media Type";case 429->"Too Many Requests";
            case 500->"Internal Server Error";case 503->"Service Unavailable";default->throw new IllegalStateException();
        };
        String detail=switch(status()){
            case 400->"SERP import request rejected";
            case 404->"SERP import resource not found";
            case 409->"SERP import conflict";
            case 413->"SERP file size limit exceeded";
            case 415->"SERP import media unsupported";
            case 429->"SERP preview rate limit exceeded";
            case 500->"SERP import integrity error";
            case 503->"SERP import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),itemOrdinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();}
    static SerpAdvancedProblem unavailable(){return new SerpAdvancedProblem(Code.SERVICE_UNAVAILABLE);}
    static SerpAdvancedProblem allowed(int status,String code){
        try{Code known=Code.valueOf(code);if(known.status==status)return new SerpAdvancedProblem(known);}
        catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
