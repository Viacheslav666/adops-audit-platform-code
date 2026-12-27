package ru.adops.app;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.Collections;
import java.util.UUID;
import static ru.adops.app.ElmoAuditManifestImportRepository.*;

/** Existing project and tenant authorization; offline only; never a browser or external API connector. */
@RestController
@RequestMapping("/api/v1/projects/{id}")
class ElmoAuditManifestImportController {
    private static final String W="X-Workspace-Id";
    private final ElmoAuditManifestImportService service;
    ElmoAuditManifestImportController(ElmoAuditManifestImportService service){this.service=service;}
    private static UUID ws(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders(W));
        if(headers.isEmpty()||headers.size()==1&&headers.getFirst().isBlank())throw new ElmoAuditManifestProblem(ElmoAuditManifestProblem.Code.INVALID_ELMO_AUDIT_MANIFEST_HEADERS);
        if(headers.size()!=1)throw new ElmoAuditManifestProblem(ElmoAuditManifestProblem.Code.INVALID_ELMO_AUDIT_MANIFEST_HEADERS);
        try{
            String raw=headers.getFirst();UUID u=UUID.fromString(raw);
            if(!u.toString().equals(raw))throw new IllegalArgumentException();return u;
        }catch(IllegalArgumentException ex){throw new ElmoAuditManifestProblem(ElmoAuditManifestProblem.Code.INVALID_ELMO_AUDIT_MANIFEST_HEADERS);}
    }
    private static String key(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders("Idempotency-Key"));
        // Service validates after actual OWNER authorization, even when the header is ambiguous.
        return headers.size()==1?headers.getFirst():null;
    }
    // No @RequestBody allocation; the service proves actual current tenant OWNER before reading.
    @PostMapping("/elmo-audit-manifest-import-previews") @ResponseStatus(HttpStatus.CREATED)
    Preview preview(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoAuditManifestUploadFilter.requireCanonicalPost(request,id,ElmoAuditManifestUploadFilter.PREVIEWS);
        return service.preview(ws(request),id,auth.getName(),request);
    }
    @GetMapping("/elmo-audit-manifest-import-previews/{previewId}")
    Preview getPreview(@PathVariable UUID id,@PathVariable UUID previewId,Authentication auth,HttpServletRequest request){
        ElmoAuditManifestUploadFilter.requireCanonicalGet(request,id,ElmoAuditManifestUploadFilter.PREVIEWS,previewId);
        return service.getPreview(ws(request),id,auth.getName(),previewId);
    }
    @PostMapping("/elmo-audit-manifest-imports") @ResponseStatus(HttpStatus.CREATED)
    Import confirm(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoAuditManifestUploadFilter.requireCanonicalPost(request,id,ElmoAuditManifestUploadFilter.IMPORTS);
        return service.confirm(ws(request),id,auth.getName(),key(request),request);
    }
    @GetMapping("/elmo-audit-manifest-imports")
    ScopeModels.Items<ImportSummary> history(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        ElmoAuditManifestUploadFilter.requireCanonicalGet(request,id,ElmoAuditManifestUploadFilter.IMPORTS,null);
        return service.history(ws(request),id,auth.getName());
    }
    @GetMapping("/elmo-audit-manifest-imports/{importId}")
    Import get(@PathVariable UUID id,@PathVariable UUID importId,Authentication auth,HttpServletRequest request){
        ElmoAuditManifestUploadFilter.requireCanonicalGet(request,id,ElmoAuditManifestUploadFilter.IMPORTS,importId);
        return service.get(ws(request),id,auth.getName(),importId);
    }
}
