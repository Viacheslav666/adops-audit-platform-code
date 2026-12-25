package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

/** Exact new bodyless route; the original V031 controller is untouched. */
@RestController
final class ElmoGeoModelComparisonController {
    private final ElmoGeoSampleService service;
    ElmoGeoModelComparisonController(ElmoGeoSampleService service){this.service=service;}
    @GetMapping({"/api/v1/projects/{projectId}/geo-samples/{sampleId}/model-comparison/v1","/api/v1/projects/{projectId}/geo-samples/{sampleId}/model-comparison/v1/"})
    ResponseEntity<JsonNode> compare(@RequestHeader(name="X-Workspace-Id",required=false) String workspace,
        @PathVariable String projectId,@PathVariable String sampleId,Authentication auth,HttpServletRequest request){
        final UUID ws,p,id;final ElmoGeoModelComparison.Selection selection;
        try{
            ws=ElmoGeoModelComparison.uuid(workspace);p=ElmoGeoModelComparison.uuid(projectId);id=ElmoGeoModelComparison.uuid(sampleId);
            String exact=request.getContextPath()+"/api/v1/projects/"+p+"/geo-samples/"+id+"/model-comparison/v1";
            if(!"GET".equals(request.getMethod())||!exact.equals(request.getRequestURI())||request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null||request.getHeader("Content-Encoding")!=null||request.getInputStream().read()!=-1)throw new IllegalArgumentException();
            selection=ElmoGeoModelComparison.query(request.getQueryString());
        }catch(Exception invalid){throw new ElmoGeoSampleRepository.Problem(400,"INVALID_GEO_COMPARISON_SELECTION");}
        return ResponseEntity.ok().header("Cache-Control","no-store").header("Referrer-Policy","no-referrer").body(service.compare(ws,p,auth,id,selection));
    }
}
