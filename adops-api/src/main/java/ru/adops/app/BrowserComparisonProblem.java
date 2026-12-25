package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The new route-only closed error DTO. All strings below are fixed allowlist literals. */
final class BrowserComparisonProblem extends RuntimeException {
    enum Code {
        WORKSPACE_REQUIRED(400), INVALID_WORKSPACE(400), INVALID_IDEMPOTENCY_KEY(400),
        INVALID_BROWSER_COMPARISON_REQUEST(400), INVALID_BROWSER_COMPARISON_CONFIRMATION(400),
        BROWSER_COMPARISON_INVALID_ENCODING(400), BROWSER_COMPARISON_INVALID_BASE64(400),
        BROWSER_COMPARISON_INVALID_REPORT(400), BROWSER_COMPARISON_INVALID_METADATA(400),
        BROWSER_COMPARISON_INVALID_TARGET(400), BROWSER_COMPARISON_INVALID_TIMESTAMP(400),
        BROWSER_COMPARISON_INVALID_PROFILE(400), BROWSER_COMPARISON_INVALID_MEASUREMENT(400),
        BROWSER_COMPARISON_DUPLICATE_TARGET(400), BROWSER_COMPARISON_DUPLICATE_PROFILE(400),
        BROWSER_COMPARISON_PREVIEW_NOT_FOUND(404), BROWSER_COMPARISON_IMPORT_NOT_FOUND(404), PROJECT_NOT_FOUND(404),
        BROWSER_COMPARISON_SCOPE_UNAVAILABLE(409), BROWSER_COMPARISON_PREVIEW_STALE(409),
        BROWSER_COMPARISON_PREVIEW_MISMATCH(409), BROWSER_COMPARISON_PREVIEW_ALREADY_CONFIRMED(409),
        BROWSER_COMPARISON_FILE_ALREADY_IMPORTED(409), BROWSER_COMPARISON_RUN_ALREADY_IMPORTED(409),
        BROWSER_COMPARISON_PREVIEW_LIMIT(409), BROWSER_COMPARISON_IMPORT_LIMIT(409), IDEMPOTENCY_CONFLICT(409),
        BROWSER_COMPARISON_REQUEST_LIMIT(413), BROWSER_COMPARISON_FILE_LIMIT(413), BROWSER_COMPARISON_GROUP_LIMIT(413),
        BROWSER_COMPARISON_PREVIEW_RATE_LIMIT(429), INVALID_BROWSER_COMPARISON_RECEIPT(500),
        BROWSER_COMPARISON_SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer groupOrdinal,profileOrdinal;
    BrowserComparisonProblem(Code code){this(code,null,null);}
    BrowserComparisonProblem(Code code,Integer groupOrdinal,Integer profileOrdinal){
        super(code.name(),null,false,false);
        this.code=code;
        this.groupOrdinal=groupOrdinal!=null&&groupOrdinal>=1&&groupOrdinal<=50?groupOrdinal:null;
        this.profileOrdinal=this.groupOrdinal!=null&&profileOrdinal!=null&&profileOrdinal>=1&&profileOrdinal<=4?profileOrdinal:null;
    }
    Code code(){return code;}
    int status(){return code.status;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Dto(String type,String title,int status,String detail,String code,Integer groupOrdinal,Integer profileOrdinal){}
    Dto dto(){
        String title=switch(status()){
            case 400->"Bad Request";case 404->"Not Found";case 409->"Conflict";
            case 413->"Payload Too Large";case 429->"Too Many Requests";
            case 500->"Internal Server Error";case 503->"Service Unavailable";default->throw new IllegalStateException();
        };
        String detail=switch(status()){
            case 400->"Browser comparison request rejected";
            case 404->"Browser comparison resource not found";
            case 409->"Browser comparison import conflict";
            case 413->"Browser comparison size limit exceeded";
            case 429->"Browser comparison rate limit exceeded";
            case 500->"Browser comparison integrity error";
            case 503->"Browser comparison import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),groupOrdinal,profileOrdinal);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){
        // Match the existing security boundary; no new problem code or resource detail.
        return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
    }
    static BrowserComparisonProblem unavailable(){return new BrowserComparisonProblem(Code.BROWSER_COMPARISON_SERVICE_UNAVAILABLE);}
    static BrowserComparisonProblem allowed(int status,String code){
        try{
            Code known=Code.valueOf(code);
            if(known.status==status)return new BrowserComparisonProblem(known);
        }catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
