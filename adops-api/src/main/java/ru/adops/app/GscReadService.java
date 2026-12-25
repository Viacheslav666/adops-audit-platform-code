package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Binding;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.GscReadModels.*;

/** Masked read-only capability/history, OWNER-only exact plan/registration/cancel. No I/O transport here. */
@Service
final class GscReadService {
    static final String TRUST="FIXTURE_ONLY";
    static final Map<String,Integer> CAPS=Map.ofEntries(
        Map.entry("maxApprovedTargets",100),Map.entry("maxInspectionTargets",20),Map.entry("maxSitemapDetails",5),Map.entry("maxLogicalReads",28),
        Map.entry("maxRefreshCalls",1),Map.entry("maxPhysicalCalls",29),Map.entry("maxTotalBytes",4194304),Map.entry("maxReadBytes",1048576),
        Map.entry("maxRefreshBytes",16384),Map.entry("maxRunSeconds",120),Map.entry("maxCallSeconds",10),
        Map.entry("inspectionReservationsPerPropertyClientUtcDay",100),Map.entry("maxJobsPerHour",10),Map.entry("maxJobHistory",1000),Map.entry("planTtlSeconds",900));
    private static final ObjectMapper JSON=new ObjectMapper();
    private final GscReadFixtureGate gate;
    private final GscReadRepository repo;
    GscReadService(GscReadFixtureGate gate,GscReadRepository repo){this.gate=gate;this.repo=repo;}
    record Target(int scopeOrdinal,String urlSha256){}
    record Capability(boolean available,String sourceTrust,boolean productionEligible,boolean authorizesMetricPass,
        UUID configVersionId,UUID scopeVersionId,String scopeSha256,String propertyType,String propertySha256,
        UUID grantId,Long grantGeneration,String grantStatus,String grantPermissionLevel,Instant grantVerifiedAt,Instant grantEffectiveExpiresAt,
        String grantBindingRevision,String readBindingRevision,List<Target> approvedTargets,List<String> blockers,Map<String,Integer> caps){}
    record Selection(UUID configVersionId,UUID scopeVersionId,String scopeSha256,UUID grantId,long grantGeneration,String propertySha256,
        String grantBindingRevision,String readBindingRevision,List<Integer> inspectionTargetOrdinals,boolean includeSitemapList,List<Integer> sitemapDetailTargetOrdinals){
        Selection{inspectionTargetOrdinals=List.copyOf(inspectionTargetOrdinals);sitemapDetailTargetOrdinals=List.copyOf(sitemapDetailTargetOrdinals);}
    }

    private Optional<GscReadFixtureGate.Ready> ready(UUID ws,UUID p,Current c){
        if(!c.eligible())return Optional.empty();
        return gate.ready(ws,p,c.configVersionId(),c.scopeVersionId(),c.scopeSha256(),c.expectedDomain(),c.scopeUrls());
    }
    private static String currentStatus(Grant g,GscReadFixtureGate.Ready ready,Current c){
        if(g==null)return "NOT_CONNECTED";
        if(!"ACTIVE".equals(g.status()))return g.status();
        if(g.effectiveExpiresAt()==null||!g.effectiveExpiresAt().isAfter(Instant.now()))return "EXPIRED";
        if(!c.eligible()||ready!=null&&!matches(g,ready))return "BLOCKED_STALE";
        return "ACTIVE";
    }
    private static boolean matches(Grant g,GscReadFixtureGate.Ready ready){
        var config=ready.config();
        return g!=null&&Objects.equals(g.configVersionId(),config.configVersionId())&&Objects.equals(g.scopeVersionId(),config.scopeVersionId())&&
            Objects.equals(g.descriptorSha256(),ready.grantBindingRevision())&&Objects.equals(g.propertySha256(),config.propertySha256())&&
            g.permissionLevel()!=null&&Set.of("SITE_OWNER","SITE_FULL_USER","SITE_RESTRICTED_USER").contains(g.permissionLevel());
    }
    Capability capability(UUID ws,UUID p,Authentication authentication){
        String actor=principal(authentication,false);Current c=repo.current(ws,p,actor,false);
        var r=ready(ws,p,c).orElse(null);Grant g=c.grant();String status=currentStatus(g,r,c);
        var blockers=new ArrayList<String>();
        if(!gate.enabled())blockers.add("GSC_READ_FIXTURE_DISABLED");
        else if(!c.eligible())blockers.add("GSC_SCOPE_INELIGIBLE");
        else if(r==null)blockers.add("GSC_READ_BINDING_STALE");
        if(!"ACTIVE".equals(status))blockers.add("GSC_GRANT_NOT_ACTIVE");
        else if(g==null||!actor.equals(g.owner()))blockers.add("GSC_GRANT_OWNER_MISMATCH");
        // Current member may read the masked grant/history; available means registration eligibility, not ownership disclosure.
        return new Capability(blockers.isEmpty(),TRUST,false,false,c.configVersionId(),c.scopeVersionId(),c.scopeSha256(),
            r==null?null:r.config().propertyType(),r==null?(g==null?null:g.propertySha256()):r.config().propertySha256(),
            g==null?null:g.id(),g==null?null:g.generation(),status,g==null?null:g.permissionLevel(),g==null?null:g.verifiedAt(),
            g==null?null:g.effectiveExpiresAt(),r==null?null:r.grantBindingRevision(),r==null?null:r.readBindingRevision(),
            r==null?List.of():targets(c.scopeUrls()),List.copyOf(blockers),CAPS);
    }
    void requireOwner(UUID ws,UUID p,Authentication auth){repo.current(ws,p,principal(auth,true),true);}
    JsonNode preview(UUID ws,UUID p,Authentication authentication,Selection s){
        String actor=principal(authentication,true);Current c=repo.current(ws,p,actor,true);
        var r=ready(ws,p,c).orElseThrow(()->problem(HttpStatus.FORBIDDEN,"GSC_READ_FIXTURE_UNAVAILABLE"));Grant g=c.grant();
        if(!"ACTIVE".equals(currentStatus(g,r,c))||!actor.equals(g.owner()))throw problem(HttpStatus.CONFLICT,"GSC_READ_GRANT_STALE");
        if(!s.configVersionId.equals(c.configVersionId())||!s.scopeVersionId.equals(c.scopeVersionId())||!s.scopeSha256.equals(c.scopeSha256())||
            !s.grantId.equals(g.id())||s.grantGeneration!=g.generation()||!s.propertySha256.equals(g.propertySha256())||
            !s.grantBindingRevision.equals(r.grantBindingRevision())||!s.readBindingRevision.equals(r.readBindingRevision()))
            throw problem(HttpStatus.CONFLICT,"GSC_READ_BINDING_STALE");
        FrozenPlan plan=freeze(ws,p,c,r,s);
        return repo.preview(actor,plan,r.config().propertyId());
    }
    JsonNode register(UUID ws,UUID p,Authentication authentication,UUID planId,String planSha,String idemKey){
        String actor=principal(authentication,true);Current c=repo.current(ws,p,actor,true);
        var ready=ready(ws,p,c).orElse(null);
        // Do not reject stale/off here: DB must return exact historical authorized replay before checking current gate.
        return repo.register(ws,p,actor,planId,planSha,idemKey,ready==null?null:ready.readBindingRevision(),ready==null?null:ready.grantBindingRevision());
    }
    JsonNode history(UUID ws,UUID p,Authentication auth){return repo.history(ws,p,principal(auth,false));}
    JsonNode detail(UUID ws,UUID p,UUID id,Authentication auth){return repo.detail(ws,p,principal(auth,false),id);}
    JsonNode cancel(UUID ws,UUID p,UUID id,Authentication auth){return repo.cancel(ws,p,principal(auth,true),id);}

    static FrozenPlan freeze(UUID ws,UUID p,Current c,GscReadFixtureGate.Ready r,Selection s){
        List<String> inventory=c.scopeUrls(); List<Target> approved=targets(inventory);
        List<Integer> ins=ordinals(s.inspectionTargetOrdinals,20,inventory.size());
        List<Integer> detail=ordinals(s.sitemapDetailTargetOrdinals,5,inventory.size());
        if(ins.isEmpty()&&!s.includeSitemapList&&detail.isEmpty())throw bad();
        List<String> insUrls=ins.stream().map(i->inventory.get(i-1)).toList(),detailUrls=detail.stream().map(i->inventory.get(i-1)).toList();
        Binding binding;
        try{binding=new Binding(ws,p,c.configVersionId(),c.scopeVersionId(),c.expectedDomain(),r.config().propertyId(),inventory,insUrls,s.includeSitemapList,detailUrls);}
        catch(RuntimeException invalid){throw bad();}
        var reqs=GscIndexSitemapsFixtureProvider.exactPlan(binding);var rows=JSON.createArrayNode();int position=0,i=0,d=0;
        for(var q:reqs){
            var n=rows.addObject();n.put("position",++position);n.put("endpoint",q.endpoint().name());n.put("method",q.method().name());n.put("requestSha256",GscIndexSitemapsConnector.requestDigest(q));
            switch(q.endpoint()){
                case INSPECT->n.put("selectedUrlSha256",approved.get(ins.get(i++)-1).urlSha256());
                case SITEMAP_GET->n.put("selectedUrlSha256",approved.get(detail.get(d++)-1).urlSha256());
                default->n.putNull("selectedUrlSha256");
            }
        }
        if(position!=2+ins.size()+detail.size()+(s.includeSitemapList?1:0)||position>28||i!=ins.size()||d!=detail.size())throw bad();
        return new FrozenPlan(ws,p,c.configVersionId(),c.scopeVersionId(),c.scopeSha256(),c.grant(),r.config().propertyType(),r.readBindingRevision(),r.clientIdSha256(),
            GscIndexSitemapsFixtureProvider.inventoryDigest(binding),GscIndexSitemapsFixtureProvider.selectionDigest(binding),
            JSON.valueToTree(ins.stream().map(x->approved.get(x-1)).toList()),JSON.valueToTree(detail.stream().map(x->approved.get(x-1)).toList()),s.includeSitemapList,rows);
    }
    static List<Target> targets(List<String> urls){
        if(urls.isEmpty()||urls.size()>100||!urls.equals(urls.stream().distinct().sorted().toList()))throw bad();
        var out=new ArrayList<Target>();for(String url:urls)out.add(new Target(out.size()+1,GscIndexSitemapsConnector.sha(url)));return List.copyOf(out);
    }
    static List<Integer> ordinals(List<Integer> values,int cap,int max){
        if(values.size()>cap||values.stream().anyMatch(x->x==null||x<1||x>max)||new HashSet<>(values).size()!=values.size())throw bad();
        return values.stream().sorted().toList();
    }
    static String principal(Authentication auth,boolean owner){
        if(auth==null||!auth.isAuthenticated())throw problem(HttpStatus.UNAUTHORIZED,"GSC_READ_AUTH_REQUIRED");
        if(owner&&(!(auth.getPrincipal() instanceof StagingSecurityConfig.StagingUser)||!auth.getName().matches("oidc:[0-9a-f]{64}")))
            throw problem(HttpStatus.FORBIDDEN,"GSC_READ_OWNER_REQUIRED");
        return auth.getName();
    }
    static PlanOnlyProblem bad(){return problem(HttpStatus.BAD_REQUEST,"INVALID_GSC_READ_REQUEST");}
    static PlanOnlyProblem problem(HttpStatus status,String code){return new PlanOnlyProblem(status,code,"GSC read fixture unavailable or rejected");}
}
