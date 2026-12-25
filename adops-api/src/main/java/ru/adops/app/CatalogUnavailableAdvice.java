package ru.adops.app;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = CatalogController.class)
class CatalogUnavailableAdvice {
    @ExceptionHandler({DataAccessException.class, IllegalStateException.class})
    ResponseEntity<ProblemDetail> unavailable() {
        var detail=ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,"Catalog service is temporarily unavailable");
        detail.setTitle("Catalog unavailable");
        detail.setProperty("code","CATALOG_UNAVAILABLE");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(detail);
    }
}
