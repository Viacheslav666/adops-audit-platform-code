package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The new route-only closed error DTO. All strings below are fixed allowlist literals. */
final class Ga4AiReferralProblem extends RuntimeException {
    enum Code {
        WORKSPACE_REQUIRED(400),
        INVALID_WORKSPACE(400),
        INVALID_IDEMPOTENCY_KEY(400),
        INVALID_GA4_AI_REFERRAL_REQUEST(400),
        INVALID_GA4_AI_REFERRAL_RECEIPT(400),
        INVALID_GA4_AI_REFERRAL_CONFIRMATION(400),
        GA4_AI_REFERRAL_INVALID_METADATA(400),
        GA4_AI_REFERRAL_INVALID_ENCODING(400),
        GA4_AI_REFERRAL_INVALID_CSV(400),
        GA4_AI_REFERRAL_INVALID_HEADER(400),
        GA4_AI_REFERRAL_INVALID_ROW(400),
        GA4_AI_REFERRAL_INVALID_DATE(400),
        GA4_AI_REFERRAL_INVALID_SOURCE(400),
        GA4_AI_REFERRAL_INVALID_MEDIUM(400),
        GA4_AI_REFERRAL_INVALID_PATH(400),
        GA4_AI_REFERRAL_INVALID_SESSIONS(400),
        GA4_AI_REFERRAL_DUPLICATE_ROW(400),
        GA4_AI_REFERRAL_NOT_FOUND(404),
        GA4_AI_REFERRAL_PREVIEW_STALE(409),
        GA4_AI_REFERRAL_PREVIEW_MISMATCH(409),
        GA4_AI_REFERRAL_PREVIEW_ALREADY_CONFIRMED(409),
        GA4_AI_REFERRAL_FILE_ALREADY_IMPORTED(409),
        GA4_AI_REFERRAL_PREVIEW_LIMIT(409),
        IDEMPOTENCY_CONFLICT(409),
        GA4_AI_REFERRAL_REQUEST_LIMIT(413),
        GA4_AI_REFERRAL_FILE_LIMIT(413),
        GA4_AI_REFERRAL_ROW_LIMIT(413),
        GA4_AI_REFERRAL_PREVIEW_RATE_LIMIT(429),
        GA4_AI_REFERRAL_SERVICE_UNAVAILABLE(503);
        final int status;
        Code(int status){this.status=status;}
    }
    private final Code code;
    private final Integer row;
    Ga4AiReferralProblem(Code code){this(code,null);}
    Ga4AiReferralProblem(Code code,Integer row){
        super(code.name(),null,false,false);
        this.code=code;this.row=row!=null&&row>=0&&row<=1001?row:null;
    }
    Code code(){return code;}
    int status(){return code.status;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Dto(String type,String title,int status,String detail,String code,Integer row){}
    Dto dto(){
        String title=switch(status()){
            case 400->"Bad Request";case 404->"Not Found";case 409->"Conflict";
            case 413->"Payload Too Large";case 429->"Too Many Requests";
            case 503->"Service Unavailable";default->throw new IllegalStateException();
        };
        String detail=switch(status()){
            case 400->"GA4 AI referral request rejected";
            case 404->"GA4 AI referral resource not found";
            case 409->"GA4 AI referral import conflict";
            case 413->"GA4 AI referral size limit exceeded";
            case 429->"GA4 AI referral rate limit exceeded";
            case 503->"GA4 AI referral import temporarily unavailable";
            default->throw new IllegalStateException();
        };
        return new Dto("about:blank",title,status(),detail,code.name(),row);
    }
    ResponseEntity<Dto> response(){
        return ResponseEntity.status(status()).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(dto());
    }
    static ResponseEntity<?> ownerDenied(){
        // Match the existing security boundary; no new problem code or resource detail.
        return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
    }
    static Ga4AiReferralProblem unavailable(){return new Ga4AiReferralProblem(Code.GA4_AI_REFERRAL_SERVICE_UNAVAILABLE);}
    static Ga4AiReferralProblem allowed(int status,String code){
        try{
            Code known=Code.valueOf(code);
            if(known.status==status)return new Ga4AiReferralProblem(known);
        }catch(IllegalArgumentException|NullPointerException ignored){}
        return unavailable();
    }
}
