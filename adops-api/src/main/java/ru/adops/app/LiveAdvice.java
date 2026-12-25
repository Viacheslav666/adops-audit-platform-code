package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes=LiveController.class)
class LiveAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(LiveConsentRepository.Problem.class)
    ResponseEntity<ProblemDetail> consent(LiveConsentRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Live consent request rejected");}
    @ExceptionHandler(ControlledTxtVerificationRepository.Problem.class)
    ResponseEntity<ProblemDetail> proof(ControlledTxtVerificationRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Controlled proof unavailable");}
    @ExceptionHandler(FutureAuditDraftRepository.Problem.class)
    ResponseEntity<ProblemDetail> draft(FutureAuditDraftRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Live draft request rejected");}
    @ExceptionHandler(DomainScopeRepository.Problem.class)
    ResponseEntity<ProblemDetail> scope(DomainScopeRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Live scope request rejected");}
    @ExceptionHandler(LiveAuditRepository.Problem.class)
    ResponseEntity<ProblemDetail> audit(LiveAuditRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Live audit request rejected");}
    @ExceptionHandler(LiveRunRepository.Problem.class)
    ResponseEntity<ProblemDetail> run(LiveRunRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Live run request rejected");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Malformed request");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"LIVE_SERVICE_UNAVAILABLE","Live pilot temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);
    }
}
