package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.stereotype.Service;
import java.util.UUID;

/** Local-only facade. Repository independently rechecks membership, owner and current binding in every short transaction. */
@Service
final class ElmoGeoSampleService {
    private final ElmoGeoSampleRepository repo;private final ElmoGeoSampleBinding descriptor;
    ElmoGeoSampleService(ElmoGeoSampleRepository repo,ElmoGeoSampleBinding descriptor){this.repo=repo;this.descriptor=descriptor;}
    void requireOwner(UUID ws,UUID p,Authentication auth){repo.requireOwner(ws,p,actor(auth));}
    JsonNode candidates(UUID ws,UUID p,Authentication auth,UUID afterId,int limit){return repo.candidates(ws,p,actor(auth),afterId,limit,descriptor.current(ws,p));}
    JsonNode preview(UUID ws,UUID p,Authentication auth,GeoSampleModels.Selection selection){return repo.createPlan(ws,p,actor(auth),selection,descriptor.current(ws,p));}
    JsonNode plan(UUID ws,UUID p,Authentication auth,UUID planId){return repo.plan(ws,p,actor(auth),planId);}
    JsonNode register(UUID ws,UUID p,Authentication auth,UUID planId,String planSha,String idemKey){
        // No local gate rejecting stale/unavailable prior to DB's actor-bound exact historical replay.
        return repo.register(ws,p,actor(auth),planId,planSha,idemKey,descriptor.current(ws,p));
    }
    JsonNode history(UUID ws,UUID p,Authentication auth){return repo.history(ws,p,actor(auth));}
    JsonNode detail(UUID ws,UUID p,Authentication auth,UUID sampleId){return repo.detail(ws,p,actor(auth),sampleId);}
    JsonNode compare(UUID ws,UUID p,Authentication auth,UUID sampleId,ElmoGeoModelComparison.Selection selection){return repo.compare(ws,p,actor(auth),sampleId,selection);}
    private static String actor(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||auth.getName()==null||auth.getName().isBlank())
            throw new PlanOnlyProblem(HttpStatus.UNAUTHORIZED,"GEO_SAMPLE_AUTH_REQUIRED","Stored GEO sample unavailable or rejected");
        return auth.getName();
    }
    static PlanOnlyProblem bad(){return new PlanOnlyProblem(HttpStatus.BAD_REQUEST,"INVALID_GEO_SAMPLE_REQUEST","Stored GEO sample unavailable or rejected");}
}
