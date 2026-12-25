package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=LighthouseDeliveryImportController.class)
class LighthouseDeliveryImportAdvice {
    @ExceptionHandler(LighthouseDeliveryProblem.class)
    ResponseEntity<?> problem(LighthouseDeliveryProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return LighthouseDeliveryProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.PROJECT_NOT_FOUND).response();
        return LighthouseDeliveryProblem.unavailable().response();
    }
    @ExceptionHandler(LighthouseDeliveryImportRepository.Problem.class)
    ResponseEntity<?> repository(LighthouseDeliveryImportRepository.Problem e){
        if(e.status()==403)return LighthouseDeliveryProblem.ownerDenied();
        return LighthouseDeliveryProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(LighthouseDeliveryReportParser.Problem.class)
    ResponseEntity<?> parse(LighthouseDeliveryReportParser.Problem e){
        try{
            var code=LighthouseDeliveryProblem.Code.valueOf(e.code());
            return new LighthouseDeliveryProblem(code,java.util.Objects.toString(e.auditKind(),null),e.ordinal()).response();
        }catch(IllegalArgumentException ex){return LighthouseDeliveryProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return LighthouseDeliveryUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return LighthouseDeliveryProblem.unavailable().response();}
}
