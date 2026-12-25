package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.ga4.Ga4LandingCsvParser;

@RestControllerAdvice(assignableTypes=Ga4LandingImportController.class)
class Ga4LandingImportAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(Ga4LandingImportRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(Ga4LandingImportRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Manual GA4 landing import rejected");}
    @ExceptionHandler(Ga4LandingCsvParser.Failure.class)
    ResponseEntity<ProblemDetail> parse(Ga4LandingCsvParser.Failure e){
        HttpStatus status=e.reason()==Ga4LandingCsvParser.Reason.FILE_LIMIT?HttpStatus.PAYLOAD_TOO_LARGE:HttpStatus.BAD_REQUEST;
        var p=ProblemDetail.forStatusAndDetail(status,"Invalid CSV upload");p.setProperty("code","GA4_LANDING_"+e.reason().name());
        if(e.row()!=null)p.setProperty("row",e.row());return ResponseEntity.status(status).body(p);
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GSC_UPLOAD","Malformed request");}
    @ExceptionHandler({DataAccessException.class,TransactionException.class,IllegalStateException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"GA4_LANDING_UPLOAD_SERVICE_UNAVAILABLE","Manual GA4 landing import temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);}
}
