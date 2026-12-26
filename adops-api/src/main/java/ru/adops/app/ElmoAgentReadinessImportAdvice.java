package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=ElmoAgentReadinessImportController.class)
class ElmoAgentReadinessImportAdvice {
    @ExceptionHandler(ElmoAgentReadinessProblem.class)
    ResponseEntity<?> problem(ElmoAgentReadinessProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return ElmoAgentReadinessProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new ElmoAgentReadinessProblem(ElmoAgentReadinessProblem.Code.PROJECT_NOT_FOUND).response();
        return ElmoAgentReadinessProblem.unavailable().response();
    }
    @ExceptionHandler(ElmoAgentReadinessImportRepository.Problem.class)
    ResponseEntity<?> repository(ElmoAgentReadinessImportRepository.Problem e){
        if(e.status()==403)return ElmoAgentReadinessProblem.ownerDenied();
        return ElmoAgentReadinessProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(ElmoAgentReadinessReportParser.Problem.class)
    ResponseEntity<?> parse(ElmoAgentReadinessReportParser.Problem e){
        try{
            var code=ElmoAgentReadinessProblem.Code.valueOf(e.code());
            return new ElmoAgentReadinessProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return ElmoAgentReadinessProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return ElmoAgentReadinessUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return ElmoAgentReadinessProblem.unavailable().response();}
}
