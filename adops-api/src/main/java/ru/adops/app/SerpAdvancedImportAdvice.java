package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=SerpAdvancedImportController.class)
class SerpAdvancedImportAdvice {
    @ExceptionHandler(SerpAdvancedProblem.class)
    ResponseEntity<?> problem(SerpAdvancedProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return SerpAdvancedProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new SerpAdvancedProblem(SerpAdvancedProblem.Code.PROJECT_NOT_FOUND).response();
        return SerpAdvancedProblem.unavailable().response();
    }
    @ExceptionHandler(SerpAdvancedImportRepository.Problem.class)
    ResponseEntity<?> repository(SerpAdvancedImportRepository.Problem e){
        if(e.status()==403)return SerpAdvancedProblem.ownerDenied();
        return SerpAdvancedProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(SerpAdvancedReportParser.Problem.class)
    ResponseEntity<?> parse(SerpAdvancedReportParser.Problem e){
        try{
            var code=SerpAdvancedProblem.Code.valueOf(e.code());
            return new SerpAdvancedProblem(code,e.itemOrdinal()).response();
        }catch(IllegalArgumentException ex){return SerpAdvancedProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return SerpAdvancedUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return SerpAdvancedProblem.unavailable().response();}
}
