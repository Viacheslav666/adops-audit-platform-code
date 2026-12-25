package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The route-only closed error DTO; no untrusted raw data or hidden proof in errors. */
final class CanonryTrafficEventsProblem extends RuntimeException {
    enum Code {
        INVALID_CANONRY_TRAFFIC_EVENTS_REPORT(400), INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE(400), INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT(400),
        INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION(400), INVALID_CANONRY_TRAFFIC_EVENTS_HEADERS(400),
        CANONRY_TRAFFIC_EVENTS_PREVIEW_NOT_FOUND(404), CANONRY_TRAFFIC_EVENTS_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        CANONRY_TRAFFIC_EVENTS_CONFIG_STALE(409), CANONRY_TRAFFIC_EVENTS_PREVIEW_EXPIRED(409), CANONRY_TRAFFIC_EVENTS_PREVIEW_MISMATCH(409),
        CANONRY_TRAFFIC_EVENTS_PREVIEW_USED(409), CANONRY_TRAFFIC_EVENTS_DUPLICATE_REPORT(409), CANONRY_TRAFFIC_EVENTS_PREVIEW_LIMIT(409),
        CANONRY_TRAFFIC_EVENTS_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409), CANONRY_TRAFFIC_EVENTS_FILE_LIMIT(413),
        CANONRY_TRAFFIC_EVENTS_MEDIA_UNSUPPORTED(415), CANONRY_TRAFFIC_EVENTS_PREVIEW_RATE_LIMIT(429), INVALID_STORED_CANONRY_TRAFFIC_EVENTS_SOURCE(500),
        SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer ordinal;
    CanonryTrafficEventsProblem(Code code){this(code,null);}
    CanonryTrafficEventsProblem(Code code,Integer ordinal){
        super(code.name(),null,false,false);this.code=code;
        this.ordinal=(code==Code.INVALID_CANONRY_TRAFFIC_EVENTS_REPORT||code==Code.INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT)&&ordinal!=null&&ordinal>=1&&ordinal<=2000?ordinal:null;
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
            case 400->"Canonry traffic events import request rejected";
            case 404->"Canonry traffic events import resource not found";
            case 409->"Canonry traffic events import conflict";
            case 413->"Canonry traffic events file size limit exceeded";
            case 415->"Canonry traffic events import media unsupported";
            case 429->"Canonry traffic events preview rate limit exceeded";
            case 500->"Canonry traffic events import integrity error";
            case 503->"Canonry traffic events import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),ordinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();}
    static CanonryTrafficEventsProblem unavailable(){return new CanonryTrafficEventsProblem(Code.SERVICE_UNAVAILABLE);}
    static CanonryTrafficEventsProblem allowed(int status,String code){
        try{Code known=Code.valueOf(code);if(known.status==status)return new CanonryTrafficEventsProblem(known);}
        catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
