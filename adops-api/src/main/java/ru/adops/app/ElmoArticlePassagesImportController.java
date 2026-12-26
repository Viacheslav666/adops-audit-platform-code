package ru.adops.app;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.Collections;
import java.util.UUID;
import static ru.adops.app.ElmoArticlePassagesImportRepository.*;

/** Existing project and tenant authorization; offline only; never a browser or external API connector. */
@RestController
@RequestMapping("/api/v1/projects/{id}")
class ElmoArticlePassagesImportController {
    private static final String W="X-Workspace-Id";
    private final ElmoArticlePassagesImportService service;
    ElmoArticlePassagesImportController(ElmoArticlePassagesImportService service){this.service=service;}
    private static UUID ws(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders(W));
        if(headers.isEmpty()||headers.size()==1&&headers.getFirst().isBlank())throw new ElmoArticlePassagesProblem(ElmoArticlePassagesProblem.Code.INVALID_ELMO_ARTICLE_PASSAGES_HEADERS);
        if(headers.size()!=1)throw new ElmoArticlePassagesProblem(ElmoArticlePassagesProblem.Code.INVALID_ELMO_ARTICLE_PASSAGES_HEADERS);
        try{
            String raw=headers.getFirst();UUID u=UUID.fromString(raw);
            if(!u.toString().equals(raw))throw new IllegalArgumentException();return u;
        }catch(IllegalArgumentException ex){throw new ElmoArticlePassagesProblem(ElmoArticlePassagesProblem.Code.INVALID_ELMO_ARTICLE_PASSAGES_HEADERS);}
    }
    private static String key(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders("Idempotency-Key"));
        // Service validates after actual OWNER authorization, even when the header is ambiguous.
        return headers.size()==1?headers.getFirst():null;
    }
    // No @RequestBody allocation; the service proves actual current tenant OWNER before reading.
    @PostMapping("/elmo-article-passages-import-previews") @ResponseStatus(HttpStatus.CREATED)
    Preview preview(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoArticlePassagesUploadFilter.requireCanonicalPost(request,id,ElmoArticlePassagesUploadFilter.PREVIEWS);
        return service.preview(ws(request),id,auth.getName(),request);
    }
    @GetMapping("/elmo-article-passages-import-previews/{previewId}")
    Preview getPreview(@PathVariable UUID id,@PathVariable UUID previewId,Authentication auth,HttpServletRequest request){
        ElmoArticlePassagesUploadFilter.requireCanonicalGet(request,id,ElmoArticlePassagesUploadFilter.PREVIEWS,previewId);
        return service.getPreview(ws(request),id,auth.getName(),previewId);
    }
    @PostMapping("/elmo-article-passages-imports") @ResponseStatus(HttpStatus.CREATED)
    Import confirm(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoArticlePassagesUploadFilter.requireCanonicalPost(request,id,ElmoArticlePassagesUploadFilter.IMPORTS);
        return service.confirm(ws(request),id,auth.getName(),key(request),request);
    }
    @GetMapping("/elmo-article-passages-imports")
    ScopeModels.Items<ImportSummary> history(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoArticlePassagesUploadFilter.requireCanonicalGet(request,id,ElmoArticlePassagesUploadFilter.IMPORTS,null);
        return service.history(ws(request),id,auth.getName());
    }
    @GetMapping("/elmo-article-passages-imports/{importId}")
    Import get(@PathVariable UUID id,@PathVariable UUID importId,Authentication auth,HttpServletRequest request){
        ElmoArticlePassagesUploadFilter.requireCanonicalGet(request,id,ElmoArticlePassagesUploadFilter.IMPORTS,importId);
        return service.get(ws(request),id,auth.getName(),importId);
    }
}
