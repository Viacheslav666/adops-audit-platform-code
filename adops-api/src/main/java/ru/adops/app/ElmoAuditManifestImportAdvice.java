package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=ElmoAuditManifestImportController.class)
class ElmoAuditManifestImportAdvice {
    @ExceptionHandler(ElmoAuditManifestProblem.class)
    ResponseEntity<?> problem(ElmoAuditManifestProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return ElmoAuditManifestProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new ElmoAuditManifestProblem(ElmoAuditManifestProblem.Code.PROJECT_NOT_FOUND).response();
        return ElmoAuditManifestProblem.unavailable().response();
    }
    @ExceptionHandler(ElmoAuditManifestImportRepository.Problem.class)
    ResponseEntity<?> repository(ElmoAuditManifestImportRepository.Problem e){
        if(e.status()==403)return ElmoAuditManifestProblem.ownerDenied();
        return ElmoAuditManifestProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(ElmoAuditManifestReportParser.Problem.class)
    ResponseEntity<?> parse(ElmoAuditManifestReportParser.Problem e){
        try{
            var code=ElmoAuditManifestProblem.Code.valueOf(e.code());
            return new ElmoAuditManifestProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return ElmoAuditManifestProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return ElmoAuditManifestUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return ElmoAuditManifestProblem.unavailable().response();}
}
