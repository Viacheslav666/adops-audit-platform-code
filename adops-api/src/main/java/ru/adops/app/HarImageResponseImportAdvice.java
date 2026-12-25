package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.har.HarImageResponseReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=HarImageResponseImportController.class)
class HarImageResponseImportAdvice {
    @ExceptionHandler(HarImageResponseProblem.class)
    ResponseEntity<?> problem(HarImageResponseProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return HarImageResponseProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new HarImageResponseProblem(HarImageResponseProblem.Code.PROJECT_NOT_FOUND).response();
        return HarImageResponseProblem.unavailable().response();
    }
    @ExceptionHandler(HarImageResponseImportRepository.Problem.class)
    ResponseEntity<?> repository(HarImageResponseImportRepository.Problem e){
        if(e.status()==403)return HarImageResponseProblem.ownerDenied();
        return HarImageResponseProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(HarImageResponseReportParser.Problem.class)
    ResponseEntity<?> parse(HarImageResponseReportParser.Problem e){
        try{
            var code=HarImageResponseProblem.Code.valueOf(e.code());
            return new HarImageResponseProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return HarImageResponseProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return HarImageResponseUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return HarImageResponseProblem.unavailable().response();}
}
