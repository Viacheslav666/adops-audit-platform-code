package ru.adops.app;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import java.util.Collections;
import java.util.UUID;
import static ru.adops.app.LighthouseDeliveryImportRepository.*;

/** Existing project and tenant authorization; offline only; never a browser or external API connector. */
@RestController
@RequestMapping("/api/v1/projects/{id}")
class LighthouseDeliveryImportController {
    private static final String W="X-Workspace-Id";
    private final LighthouseDeliveryImportService service;
    LighthouseDeliveryImportController(LighthouseDeliveryImportService service){this.service=service;}
    private static UUID ws(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders(W));
        if(headers.isEmpty()||headers.size()==1&&headers.getFirst().isBlank())throw new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.INVALID_LIGHTHOUSE_DELIVERY_HEADERS);
        if(headers.size()!=1)throw new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.INVALID_LIGHTHOUSE_DELIVERY_HEADERS);
        try{
            String raw=headers.getFirst();UUID u=UUID.fromString(raw);
            if(!u.toString().equals(raw))throw new IllegalArgumentException();return u;
        }catch(IllegalArgumentException ex){throw new LighthouseDeliveryProblem(LighthouseDeliveryProblem.Code.INVALID_LIGHTHOUSE_DELIVERY_HEADERS);}
    }
    private static String key(HttpServletRequest request){
        var headers=Collections.list(request.getHeaders("Idempotency-Key"));
        // Service validates after actual OWNER authorization, even when the header is ambiguous.
        return headers.size()==1?headers.getFirst():null;
    }
    // No @RequestBody allocation; the service proves actual current tenant OWNER before reading.
    @PostMapping("/lighthouse-delivery-import-previews") @ResponseStatus(HttpStatus.CREATED)
    Preview preview(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        LighthouseDeliveryUploadFilter.requireCanonicalPost(request,id,LighthouseDeliveryUploadFilter.PREVIEWS);
        return service.preview(ws(request),id,auth.getName(),request);
    }
    @GetMapping("/lighthouse-delivery-import-previews/{previewId}")
    Preview getPreview(@PathVariable UUID id,@PathVariable UUID previewId,Authentication auth,HttpServletRequest request){
        LighthouseDeliveryUploadFilter.requireCanonicalGet(request,id,LighthouseDeliveryUploadFilter.PREVIEWS,previewId);
        return service.getPreview(ws(request),id,auth.getName(),previewId);
    }
    @PostMapping("/lighthouse-delivery-imports") @ResponseStatus(HttpStatus.CREATED)
    Import confirm(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        LighthouseDeliveryUploadFilter.requireCanonicalPost(request,id,LighthouseDeliveryUploadFilter.IMPORTS);
        return service.confirm(ws(request),id,auth.getName(),key(request),request);
    }
    @GetMapping("/lighthouse-delivery-imports")
    ScopeModels.Items<ImportSummary> history(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        LighthouseDeliveryUploadFilter.requireCanonicalGet(request,id,LighthouseDeliveryUploadFilter.IMPORTS,null);
        return service.history(ws(request),id,auth.getName());
    }
    @GetMapping("/lighthouse-delivery-imports/{importId}")
    Import get(@PathVariable UUID id,@PathVariable UUID importId,Authentication auth,HttpServletRequest request){
        LighthouseDeliveryUploadFilter.requireCanonicalGet(request,id,LighthouseDeliveryUploadFilter.IMPORTS,importId);
        return service.get(ws(request),id,auth.getName(),importId);
    }
}
