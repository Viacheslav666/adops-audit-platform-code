package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes=OwnershipController.class)
class OwnershipAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(TxtVerificationRepository.Problem.class)
    ResponseEntity<ProblemDetail> verification(TxtVerificationRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Verification request rejected");}
    @ExceptionHandler(ControlledTxtVerificationRepository.Problem.class)
    ResponseEntity<ProblemDetail> controlled(ControlledTxtVerificationRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Controlled verification request rejected");}
    @ExceptionHandler(FutureAuditDraftRepository.Problem.class)
    ResponseEntity<ProblemDetail> draft(FutureAuditDraftRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Audit preparation request rejected");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Malformed request");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"OWNERSHIP_SERVICE_UNAVAILABLE","Ownership preparation temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);
    }
}
