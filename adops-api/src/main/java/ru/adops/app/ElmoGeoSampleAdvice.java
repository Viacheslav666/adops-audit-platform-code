package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes=ElmoGeoSampleController.class)
final class ElmoGeoSampleAdvice {
    @ExceptionHandler(PlanOnlyProblem.class) ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code);}
    @ExceptionHandler(ElmoGeoSampleRepository.Problem.class) ResponseEntity<ProblemDetail> repository(ElmoGeoSampleRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code());}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GEO_SAMPLE_REQUEST");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"GEO_SAMPLE_UNAVAILABLE");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code){
        var p=ProblemDetail.forStatusAndDetail(status,"Stored GEO sample unavailable or rejected");
        p.setProperty("code",code);return ResponseEntity.status(status).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(p);
    }
}
