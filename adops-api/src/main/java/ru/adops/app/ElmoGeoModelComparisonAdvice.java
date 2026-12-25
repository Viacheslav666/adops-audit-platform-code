package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes=ElmoGeoModelComparisonController.class)
final class ElmoGeoModelComparisonAdvice {
    @ExceptionHandler(PlanOnlyProblem.class) ResponseEntity<ProblemDetail> auth(PlanOnlyProblem e){return make(e.status,e.code);}
    @ExceptionHandler(ElmoGeoSampleRepository.Problem.class) ResponseEntity<ProblemDetail> repository(ElmoGeoSampleRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code());}
    @ExceptionHandler({MethodArgumentTypeMismatchException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GEO_COMPARISON_SELECTION");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_UNAVAILABLE");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code){
        var p=ProblemDetail.forStatusAndDetail(status,"Stored GEO comparison unavailable or rejected");
        p.setInstance(java.net.URI.create("/api/v1/geo-model-comparison/v1"));p.setProperty("code",code);return ResponseEntity.status(status).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(p);
    }
}
