package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.har.HarVideoResponseReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=HarVideoResponseImportController.class)
class HarVideoResponseImportAdvice {
    @ExceptionHandler(HarVideoResponseProblem.class)
    ResponseEntity<?> problem(HarVideoResponseProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return HarVideoResponseProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new HarVideoResponseProblem(HarVideoResponseProblem.Code.PROJECT_NOT_FOUND).response();
        return HarVideoResponseProblem.unavailable().response();
    }
    @ExceptionHandler(HarVideoResponseImportRepository.Problem.class)
    ResponseEntity<?> repository(HarVideoResponseImportRepository.Problem e){
        if(e.status()==403)return HarVideoResponseProblem.ownerDenied();
        return HarVideoResponseProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(HarVideoResponseReportParser.Problem.class)
    ResponseEntity<?> parse(HarVideoResponseReportParser.Problem e){
        try{
            var code=HarVideoResponseProblem.Code.valueOf(e.code());
            return new HarVideoResponseProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return HarVideoResponseProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return HarVideoResponseUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return HarVideoResponseProblem.unavailable().response();}
}
