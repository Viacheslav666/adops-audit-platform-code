package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The route-only closed error DTO; no untrusted raw data or hidden proof in errors. */
final class ElmoAuditManifestProblem extends RuntimeException {
    enum Code {
        INVALID_ELMO_AUDIT_MANIFEST_REPORT(400), INVALID_ELMO_AUDIT_MANIFEST_SCOPE(400), INVALID_ELMO_AUDIT_MANIFEST_FORMAT(400),
        INVALID_ELMO_AUDIT_MANIFEST_CONFIRMATION(400), INVALID_ELMO_AUDIT_MANIFEST_HEADERS(400),
        ELMO_AUDIT_MANIFEST_PREVIEW_NOT_FOUND(404), ELMO_AUDIT_MANIFEST_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        ELMO_AUDIT_MANIFEST_CONFIG_STALE(409), ELMO_AUDIT_MANIFEST_PREVIEW_EXPIRED(409), ELMO_AUDIT_MANIFEST_PREVIEW_MISMATCH(409),
        ELMO_AUDIT_MANIFEST_PREVIEW_USED(409), ELMO_AUDIT_MANIFEST_DUPLICATE_REPORT(409), ELMO_AUDIT_MANIFEST_PREVIEW_LIMIT(409),
        ELMO_AUDIT_MANIFEST_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409), ELMO_AUDIT_MANIFEST_FILE_LIMIT(413),
        ELMO_AUDIT_MANIFEST_MEDIA_UNSUPPORTED(415), ELMO_AUDIT_MANIFEST_PREVIEW_RATE_LIMIT(429), INVALID_STORED_ELMO_AUDIT_MANIFEST_SOURCE(500),
        SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer ordinal;
    ElmoAuditManifestProblem(Code code){this(code,null);}
    ElmoAuditManifestProblem(Code code,Integer ordinal){
        super(code.name(),null,false,false);this.code=code;
        this.ordinal=(code==Code.INVALID_ELMO_AUDIT_MANIFEST_REPORT||code==Code.INVALID_ELMO_AUDIT_MANIFEST_FORMAT)&&ordinal!=null&&ordinal>=1&&ordinal<=100?ordinal:null;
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
            case 400->"Elmo audit manifest import request rejected";
            case 404->"Elmo audit manifest import resource not found";
            case 409->"Elmo audit manifest import conflict";
            case 413->"Elmo audit manifest file size limit exceeded";
            case 415->"Elmo audit manifest import media unsupported";
            case 429->"Elmo audit manifest preview rate limit exceeded";
            case 500->"Elmo audit manifest import integrity error";
            case 503->"Elmo audit manifest import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),ordinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();}
    static ElmoAuditManifestProblem unavailable(){return new ElmoAuditManifestProblem(Code.SERVICE_UNAVAILABLE);}
    static ElmoAuditManifestProblem allowed(int status,String code){
        try{Code known=Code.valueOf(code);if(known.status==status)return new ElmoAuditManifestProblem(known);}
        catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
