package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes=GscOAuthGrantController.class)
final class GscOAuthGrantAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code);}
    @ExceptionHandler(GscOAuthGrantRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(GscOAuthGrantRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code());}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GSC_GRANT_REQUEST");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class,ru.adops.app.connector.gsc.GscOAuthSafety.Rejected.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"GSC_OAUTH_FIXTURE_UNAVAILABLE");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code){
        var p=ProblemDetail.forStatusAndDetail(status,"GSC fixture grant request unavailable or rejected");
        p.setProperty("code",code);return ResponseEntity.status(status).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(p);
    }
}
