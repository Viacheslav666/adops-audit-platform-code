package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;

/** Route-only redacted errors; no raw request, CSV, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=Ga4AiReferralImportController.class)
class Ga4AiReferralImportAdvice {
    @ExceptionHandler(Ga4AiReferralProblem.class)
    ResponseEntity<?> problem(Ga4AiReferralProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return Ga4AiReferralProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_NOT_FOUND).response();
        return Ga4AiReferralProblem.unavailable().response();
    }
    @ExceptionHandler(Ga4AiReferralImportRepository.Problem.class)
    ResponseEntity<?> repository(Ga4AiReferralImportRepository.Problem e){
        if(e.status()==403)return Ga4AiReferralProblem.ownerDenied();
        if(e.status()==404)return new Ga4AiReferralProblem(Ga4AiReferralProblem.Code.GA4_AI_REFERRAL_NOT_FOUND).response();
        return Ga4AiReferralProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(Ga4AiReferralCsvParser.Failure.class)
    ResponseEntity<?> parse(Ga4AiReferralCsvParser.Failure e){
        try{
            var code=Ga4AiReferralProblem.Code.valueOf("GA4_AI_REFERRAL_"+e.reason().name());
            return new Ga4AiReferralProblem(code,e.row()).response();
        }catch(IllegalArgumentException ex){return Ga4AiReferralProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return Ga4AiReferralUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return Ga4AiReferralProblem.unavailable().response();}
}
