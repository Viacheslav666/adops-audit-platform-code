package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=CanonryTrafficEventsImportController.class)
class CanonryTrafficEventsImportAdvice {
    @ExceptionHandler(CanonryTrafficEventsProblem.class)
    ResponseEntity<?> problem(CanonryTrafficEventsProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return CanonryTrafficEventsProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new CanonryTrafficEventsProblem(CanonryTrafficEventsProblem.Code.PROJECT_NOT_FOUND).response();
        return CanonryTrafficEventsProblem.unavailable().response();
    }
    @ExceptionHandler(CanonryTrafficEventsImportRepository.Problem.class)
    ResponseEntity<?> repository(CanonryTrafficEventsImportRepository.Problem e){
        if(e.status()==403)return CanonryTrafficEventsProblem.ownerDenied();
        return CanonryTrafficEventsProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(CanonryTrafficEventsReportParser.Problem.class)
    ResponseEntity<?> parse(CanonryTrafficEventsReportParser.Problem e){
        try{
            var code=CanonryTrafficEventsProblem.Code.valueOf(e.code());
            return new CanonryTrafficEventsProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return CanonryTrafficEventsProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return CanonryTrafficEventsUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return CanonryTrafficEventsProblem.unavailable().response();}
}
