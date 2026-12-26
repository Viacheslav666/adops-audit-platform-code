package ru.adops.app;

import org.springframework.http.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser;

/** Route-only redacted errors; no raw request, report, URI, SQL or exception messages. */
@RestControllerAdvice(assignableTypes=ElmoArticlePassagesImportController.class)
class ElmoArticlePassagesImportAdvice {
    @ExceptionHandler(ElmoArticlePassagesProblem.class)
    ResponseEntity<?> problem(ElmoArticlePassagesProblem e){return e.response();}
    @ExceptionHandler(PlanOnlyProblem.class)
    ResponseEntity<?> access(PlanOnlyProblem e){
        if(e.status==HttpStatus.FORBIDDEN)return ElmoArticlePassagesProblem.ownerDenied();
        if(e.status==HttpStatus.NOT_FOUND)return new ElmoArticlePassagesProblem(ElmoArticlePassagesProblem.Code.PROJECT_NOT_FOUND).response();
        return ElmoArticlePassagesProblem.unavailable().response();
    }
    @ExceptionHandler(ElmoArticlePassagesImportRepository.Problem.class)
    ResponseEntity<?> repository(ElmoArticlePassagesImportRepository.Problem e){
        if(e.status()==403)return ElmoArticlePassagesProblem.ownerDenied();
        return ElmoArticlePassagesProblem.allowed(e.status(),e.code()).response();
    }
    @ExceptionHandler(ElmoArticlePassagesReportParser.Problem.class)
    ResponseEntity<?> parse(ElmoArticlePassagesReportParser.Problem e){
        try{
            var code=ElmoArticlePassagesProblem.Code.valueOf(e.code());
            return new ElmoArticlePassagesProblem(code,e.ordinal()).response();
        }catch(IllegalArgumentException ex){return ElmoArticlePassagesProblem.unavailable().response();}
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid(){return ElmoArticlePassagesUploadBody.invalid().response();}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unavailable(){return ElmoArticlePassagesProblem.unavailable().response();}
}
