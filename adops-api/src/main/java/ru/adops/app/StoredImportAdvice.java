package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes=StoredImportController.class)
class StoredImportAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(StoredImportRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(StoredImportRepository.Problem e){return make(HttpStatus.valueOf(e.status()),e.code(),"Stored import evaluation rejected");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","Malformed request");}
    @ExceptionHandler({DataAccessException.class,IllegalStateException.class,IllegalArgumentException.class,TransactionException.class})
    ResponseEntity<ProblemDetail> unavailable(){return make(HttpStatus.SERVICE_UNAVAILABLE,"STORED_IMPORT_SERVICE_UNAVAILABLE","Stored import evaluation temporarily unavailable");}
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);return ResponseEntity.status(status).body(p);}
}
