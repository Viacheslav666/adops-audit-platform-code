package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=CanonryAgentJourneyImportController.class)
class CanonryAgentJourneyImportAdvice {
    @ExceptionHandler(CanonryAgentJourneyProblem.class)
    ResponseEntity<?> problem(CanonryAgentJourneyProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return CanonryAgentJourneyProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new CanonryAgentJourneyProblem(CanonryAgentJourneyProblem.Code.PROJECT_NOT_FOUND).response();
        return CanonryAgentJourneyProblem.unavailable().response();
    }
    @ExceptionHandler(CanonryAgentJourneyImportRepository.Problem.class)
    ResponseEntity<?> repository(CanonryAgentJourneyImportRepository.Problem e){
        if(e.status()==403)return CanonryAgentJourneyProblem.ownerDenied();
        return CanonryAgentJourneyProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(CanonryAgentJourneyReportParser.Problem.class)
    ResponseEntity<?> parse(CanonryAgentJourneyReportParser.Problem e){
        try{
            var code=CanonryAgentJourneyProblem.Code.valueOf(e.code());
            return new CanonryAgentJourneyProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return CanonryAgentJourneyProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return CanonryAgentJourneyUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return CanonryAgentJourneyProblem.unavailable().response();}
}
