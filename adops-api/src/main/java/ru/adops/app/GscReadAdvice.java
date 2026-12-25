package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes=GscReadController.class)
final class GscReadAdvice {
    @ExceptionHandler(PlanOnlyProblem.class) ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code);}
    @ExceptionHandler(GscReadRepository.Problem.class) ResponseEntity<ProblemDetail> repository(GscReadRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code());}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GSC_READ_REQUEST");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class,ru.adops.app.connector.gsc.GscOAuthSafety.Rejected.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"GSC_READ_FIXTURE_UNAVAILABLE");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code){
        var p=ProblemDetail.forStatusAndDetail(status,"GSC read fixture request unavailable or rejected");
        p.setProperty("code",code);return ResponseEntity.status(status).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(p);
    }
}
