package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The route-only closed error DTO; no untrusted raw data or hidden proof in errors. */
final class LighthouseDeliveryProblem extends RuntimeException {
    enum Code {
        INVALID_LIGHTHOUSE_DELIVERY_REPORT(400), INVALID_LIGHTHOUSE_DELIVERY_SCOPE(400), INVALID_LIGHTHOUSE_DELIVERY_FORMAT(400),
        INVALID_LIGHTHOUSE_DELIVERY_CONFIRMATION(400), INVALID_LIGHTHOUSE_DELIVERY_HEADERS(400),
        LIGHTHOUSE_DELIVERY_PREVIEW_NOT_FOUND(404), LIGHTHOUSE_DELIVERY_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        LIGHTHOUSE_DELIVERY_CONFIG_STALE(409), LIGHTHOUSE_DELIVERY_PREVIEW_EXPIRED(409), LIGHTHOUSE_DELIVERY_PREVIEW_MISMATCH(409),
        LIGHTHOUSE_DELIVERY_PREVIEW_USED(409), LIGHTHOUSE_DELIVERY_DUPLICATE_REPORT(409), LIGHTHOUSE_DELIVERY_PREVIEW_LIMIT(409),
        LIGHTHOUSE_DELIVERY_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409), LIGHTHOUSE_DELIVERY_FILE_LIMIT(413),
        LIGHTHOUSE_DELIVERY_MEDIA_UNSUPPORTED(415), LIGHTHOUSE_DELIVERY_PREVIEW_RATE_LIMIT(429), INVALID_STORED_LIGHTHOUSE_DELIVERY_SOURCE(500),
        SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final String auditKind;
    private final Integer ordinal;
    LighthouseDeliveryProblem(Code code){this(code,null,null);}
    LighthouseDeliveryProblem(Code code,String auditKind,Integer ordinal){
        super(code.name(),null,false,false);this.code=code;
        this.auditKind="TEXT_COMPRESSION".equals(auditKind)||"CACHE_TTL".equals(auditKind)?auditKind:null;
        this.ordinal=this.auditKind!=null&&ordinal!=null&&ordinal>=1&&ordinal<=500?ordinal:null;
    }
    Code code(){return code;}
    int status(){return code.status;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Dto(String type,String title,int status,String detail,String code,String auditKind,Integer ordinal){}
    Dto dto(){
        String title=switch(status()){
            case 400->"Bad Request";case 404->"Not Found";case 409->"Conflict";
            case 413->"Payload Too Large";case 415->"Unsupported Media Type";case 429->"Too Many Requests";
            case 500->"Internal Server Error";case 503->"Service Unavailable";default->throw new IllegalStateException();
        };
        String detail=switch(status()){
            case 400->"Lighthouse delivery import request rejected";
            case 404->"Lighthouse delivery import resource not found";
            case 409->"Lighthouse delivery import conflict";
            case 413->"Lighthouse delivery file size limit exceeded";
            case 415->"Lighthouse delivery import media unsupported";
            case 429->"Lighthouse delivery preview rate limit exceeded";
            case 500->"Lighthouse delivery import integrity error";
            case 503->"Lighthouse delivery import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),auditKind,ordinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();}
    static LighthouseDeliveryProblem unavailable(){return new LighthouseDeliveryProblem(Code.SERVICE_UNAVAILABLE);}
    static LighthouseDeliveryProblem allowed(int status,String code){
        try{Code known=Code.valueOf(code);if(known.status==status)return new LighthouseDeliveryProblem(known);}
        catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
