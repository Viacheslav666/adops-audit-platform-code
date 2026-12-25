package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes=CanonryController.class)
class CanonryAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(CanonryImportRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(CanonryImportRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Canonry request rejected");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Malformed request");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"CANONRY_SERVICE_UNAVAILABLE","Canonry temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);
    }
}
