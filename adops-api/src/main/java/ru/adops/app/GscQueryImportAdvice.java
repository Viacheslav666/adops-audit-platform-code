package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.gsc.GscQueryCsvParser;

@RestControllerAdvice(assignableTypes=GscQueryImportController.class)
class GscQueryImportAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(GscQueryImportRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(GscQueryImportRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Manual GSC query import rejected");}
    @ExceptionHandler(GscQueryCsvParser.Failure.class)
    ResponseEntity<ProblemDetail> parse(GscQueryCsvParser.Failure e){
        HttpStatus status=e.reason()==GscQueryCsvParser.Reason.FILE_LIMIT?HttpStatus.PAYLOAD_TOO_LARGE:HttpStatus.BAD_REQUEST;
        var p=ProblemDetail.forStatusAndDetail(status,"Invalid CSV upload");p.setProperty("code","GSC_QUERY_"+e.reason().name());
        if(e.row()!=null)p.setProperty("row",e.row());return ResponseEntity.status(status).body(p);
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_GSC_UPLOAD","Malformed request");}
    @ExceptionHandler({DataAccessException.class,TransactionException.class,IllegalStateException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"GSC_QUERY_UPLOAD_SERVICE_UNAVAILABLE","Manual GSC query import temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);}
}
