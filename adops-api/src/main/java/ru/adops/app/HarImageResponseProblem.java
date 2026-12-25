package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The route-only closed error DTO; no untrusted raw data or hidden proof in errors. */
final class HarImageResponseProblem extends RuntimeException {
    enum Code {
        INVALID_HAR_IMAGE_RESPONSE_REPORT(400), INVALID_HAR_IMAGE_RESPONSE_SCOPE(400), INVALID_HAR_IMAGE_RESPONSE_FORMAT(400),
        INVALID_HAR_IMAGE_RESPONSE_CONFIRMATION(400), INVALID_HAR_IMAGE_RESPONSE_HEADERS(400),
        HAR_IMAGE_RESPONSE_PREVIEW_NOT_FOUND(404), HAR_IMAGE_RESPONSE_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        HAR_IMAGE_RESPONSE_CONFIG_STALE(409), HAR_IMAGE_RESPONSE_PREVIEW_EXPIRED(409), HAR_IMAGE_RESPONSE_PREVIEW_MISMATCH(409),
        HAR_IMAGE_RESPONSE_PREVIEW_USED(409), HAR_IMAGE_RESPONSE_DUPLICATE_REPORT(409), HAR_IMAGE_RESPONSE_PREVIEW_LIMIT(409),
        HAR_IMAGE_RESPONSE_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409), HAR_IMAGE_RESPONSE_FILE_LIMIT(413),
        HAR_IMAGE_RESPONSE_MEDIA_UNSUPPORTED(415), HAR_IMAGE_RESPONSE_PREVIEW_RATE_LIMIT(429), INVALID_STORED_HAR_IMAGE_RESPONSE_SOURCE(500),
        SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer ordinal;
    HarImageResponseProblem(Code code){this(code,null);}
    HarImageResponseProblem(Code code,Integer ordinal){
        super(code.name(),null,false,false);this.code=code;
        this.ordinal=(code==Code.INVALID_HAR_IMAGE_RESPONSE_REPORT||code==Code.INVALID_HAR_IMAGE_RESPONSE_FORMAT)&&ordinal!=null&&ordinal>=1&&ordinal<=2000?ordinal:null;
    }
    Code code(){return code;}
    int status(){return code.status;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Dto(String type,String title,int status,String detail,String code,Integer ordinal){}
    Dto dto(){
        String title=switch(status()){
            case 400->"Bad Request";case 404->"Not Found";case 409->"Conflict";
            case 413->"Payload Too Large";case 415->"Unsupported Media Type";case 429->"Too Many Requests";
            case 500->"Internal Server Error";case 503->"Service Unavailable";default->throw new IllegalStateException();
        };
        String detail=switch(status()){
            case 400->"HAR image response import request rejected";
            case 404->"HAR image response import resource not found";
            case 409->"HAR image response import conflict";
            case 413->"HAR image response file size limit exceeded";
            case 415->"HAR image response import media unsupported";
            case 429->"HAR image response preview rate limit exceeded";
            case 500->"HAR image response import integrity error";
            case 503->"HAR image response import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),ordinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();}
    static HarImageResponseProblem unavailable(){return new HarImageResponseProblem(Code.SERVICE_UNAVAILABLE);}
    static HarImageResponseProblem allowed(int status,String code){
        try{Code known=Code.valueOf(code);if(known.status==status)return new HarImageResponseProblem(known);}
        catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
