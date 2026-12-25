package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=BrowserComparisonImportController.class)
class BrowserComparisonImportAdvice {
    @ExceptionHandler(BrowserComparisonProblem.class)
    ResponseEntity<?> problem(BrowserComparisonProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return BrowserComparisonProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new BrowserComparisonProblem(BrowserComparisonProblem.Code.PROJECT_NOT_FOUND).response();
        return BrowserComparisonProblem.unavailable().response();
    }
    @ExceptionHandler(BrowserComparisonImportRepository.Problem.class)
    ResponseEntity<?> repository(BrowserComparisonImportRepository.Problem e){
        if(e.status()==403)return BrowserComparisonProblem.ownerDenied();
        return BrowserComparisonProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(BrowserComparisonReportParser.Problem.class)
    ResponseEntity<?> parse(BrowserComparisonReportParser.Problem e){
        try{
            var code=BrowserComparisonProblem.Code.valueOf(e.code());
            return new BrowserComparisonProblem(code,e.groupOrdinal(),e.profileOrdinal()).response();
        }catch(IllegalArgumentException ex){return BrowserComparisonProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return BrowserComparisonUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return BrowserComparisonProblem.unavailable().response();}
}
