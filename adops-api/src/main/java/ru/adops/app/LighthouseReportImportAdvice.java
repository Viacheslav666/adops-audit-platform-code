package ru.adops.app;

import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;

/** Allowlisted, redacted errors; no raw request, report, URL or SQL exception text. */
@RestControllerAdvice(assignableTypes=LighthouseReportImportController.class)
class LighthouseReportImportAdvice {
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<ProblemDetail> problem(PlanOnlyProblem e){return make(e.status,e.code,e.getMessage());}
    @ExceptionHandler(LighthouseReportImportRepository.Problem.class)
    ResponseEntity<ProblemDetail> repository(LighthouseReportImportRepository.Problem e){
        return make(HttpStatus.valueOf(e.status()),e.code(),"Manual Lighthouse report import rejected");
    }
    @ExceptionHandler(LighthouseNativeReportParser.Failure.class)
    ResponseEntity<ProblemDetail> parse(LighthouseNativeReportParser.Failure e){
        HttpStatus status=(e.reason()==LighthouseNativeReportParser.Reason.FILE_LIMIT||e.reason()==LighthouseNativeReportParser.Reason.REPORT_LIMIT)?HttpStatus.PAYLOAD_TOO_LARGE:HttpStatus.BAD_REQUEST;
        var p=ProblemDetail.forStatusAndDetail(status,"Invalid saved Lighthouse report");p.setProperty("code","LIGHTHOUSE_"+e.reason().name());
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(p);
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> invalid(){return make(HttpStatus.BAD_REQUEST,"INVALID_LIGHTHOUSE_UPLOAD","Malformed request");}
    @ExceptionHandler({DataAccessException.class,TransactionException.class,IllegalStateException.class,IllegalArgumentException.class})
    ResponseEntity<ProblemDetail> unavailable(){
        return make(HttpStatus.SERVICE_UNAVAILABLE,"LIGHTHOUSE_UPLOAD_SERVICE_UNAVAILABLE","Manual Lighthouse report import temporarily unavailable");
    }
    private ResponseEntity<ProblemDetail> make(HttpStatus status,String code,String message){
        var p=ProblemDetail.forStatusAndDetail(status,message);p.setProperty("code",code);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(p);
    }
}
