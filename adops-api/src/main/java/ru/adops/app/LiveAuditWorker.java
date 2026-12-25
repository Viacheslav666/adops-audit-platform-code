package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.slf4j.*;
import ru.adops.domain.audit.*;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.http.transport.*;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** v2 shared acquisition worker. Every physical I/O phase has a committed authorized intent. */
@Component
class LiveAuditWorker {
    private static final Logger log=LoggerFactory.getLogger(LiveAuditWorker.class);
    private final LivePilotGate gate;private final ScopeSetupGate setup;private final LiveAuditRepository repo;
    private final ObjectMapper json;private final StaticLiveEvidenceRepository staticEvidence;private final StaticContentLiveEvidenceRepository contentEvidence;private final StaticStructureLiveEvidenceRepository structureEvidence;
    private final AiRobotsLiveEvidenceRepository aiEvidence;
    private final String username,role;
    LiveAuditWorker(LivePilotGate gate,ScopeSetupGate setup,LiveAuditRepository repo,ObjectMapper json,
        @org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_USERNAME:}") String username,@org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_ROLE:OWNER}") String role){
        this(gate,setup,repo,json,username,role,null);
    }
    LiveAuditWorker(LivePilotGate gate,ScopeSetupGate setup,LiveAuditRepository repo,ObjectMapper json,
        @org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_USERNAME:}") String username,@org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_ROLE:OWNER}") String role,StaticLiveEvidenceRepository staticEvidence){
        this(gate,setup,repo,json,username,role,staticEvidence,null);
    }
    LiveAuditWorker(LivePilotGate gate,ScopeSetupGate setup,LiveAuditRepository repo,ObjectMapper json,
        @org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_USERNAME:}") String username,@org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_ROLE:OWNER}") String role,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence){
        this(gate,setup,repo,json,username,role,staticEvidence,contentEvidence,null);
    }
    LiveAuditWorker(LivePilotGate gate,ScopeSetupGate setup,LiveAuditRepository repo,ObjectMapper json,
        String username,String role,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence,StaticStructureLiveEvidenceRepository structureEvidence){
        this(gate,setup,repo,json,username,role,staticEvidence,contentEvidence,structureEvidence,null);
    }
    @org.springframework.beans.factory.annotation.Autowired
    LiveAuditWorker(LivePilotGate gate,ScopeSetupGate setup,LiveAuditRepository repo,ObjectMapper json,
        @org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_USERNAME:}") String username,@org.springframework.beans.factory.annotation.Value("${ADOPS_DEV_ROLE:OWNER}") String role,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence,StaticStructureLiveEvidenceRepository structureEvidence,AiRobotsLiveEvidenceRepository aiEvidence){
        this.aiEvidence=aiEvidence;this.structureEvidence=structureEvidence;this.contentEvidence=contentEvidence;this.staticEvidence=staticEvidence;this.gate=gate;this.setup=setup;this.repo=repo;this.json=json.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS);this.username=username;this.role=role;
    }
    private final java.util.concurrent.atomic.AtomicInteger pilotCursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_V2_WORKER_DELAY_MS:200}")
    public void tick(){
        if(gate.controlledStage()){
            var pairs=gate.liveProjects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(pilotCursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{repo.claim(ws,p).ifPresent(c->{
                java.util.function.BooleanSupplier available=()->gate.boundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Pilot authorization denied");gate.requireBound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging live pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }

        if(username.isBlank()||!"OWNER".equals(role))return;
        UUID ws=PlanOnlyService.workspaceFor(username);BooleanSupplier available=()->gate.liveAvailable(ws)&&setup.enabled(ws);
        if(!available.getAsBoolean())return;
        try{repo.claim(ws).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),available));}
        catch(RuntimeException denied){log.warn("Live audit v2 queue unavailable ({})",denied.getClass().getSimpleName());}
    }
    private final java.util.concurrent.atomic.AtomicInteger v3Cursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_V3_WORKER_DELAY_MS:200}")
    public void tickV3(){
        if(staticEvidence==null)return;
        if(gate.controlledStage()){
            var pairs=gate.v3Projects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(v3Cursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{repo.claim(ws,p,LiveV3Policy.REVISION).ifPresent(c->{
                BooleanSupplier available=()->gate.v3BoundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Static pilot authorization denied");gate.requireV3Bound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging static pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }
        if(username.isBlank()||!"OWNER".equals(role))return;
        UUID ws=PlanOnlyService.workspaceFor(username);BooleanSupplier available=()->gate.v3Available(ws)&&setup.enabled(ws);
        if(!available.getAsBoolean())return;
        try{repo.claim(ws,LiveV3Policy.REVISION).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),available));}
        catch(RuntimeException denied){log.warn("Live audit v3 queue unavailable ({})",denied.getClass().getSimpleName());}
    }
    private final java.util.concurrent.atomic.AtomicInteger v4Cursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_V4_WORKER_DELAY_MS:200}")
    public void tickV4(){
        if(staticEvidence==null||contentEvidence==null)return;
        if(gate.controlledStage()){
            var pairs=gate.v4Projects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(v4Cursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{repo.claim(ws,p,LiveV4Policy.REVISION).ifPresent(c->{
                BooleanSupplier available=()->gate.v4BoundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Content pilot authorization denied");gate.requireV4Bound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging content pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }
        if(username.isBlank()||!"OWNER".equals(role))return;
        UUID ws=PlanOnlyService.workspaceFor(username);BooleanSupplier available=()->gate.v4Available(ws)&&setup.enabled(ws);
        if(!available.getAsBoolean())return;
        try{repo.claim(ws,LiveV4Policy.REVISION).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),available));}
        catch(RuntimeException denied){log.warn("Live audit v4 queue unavailable ({})",denied.getClass().getSimpleName());}
    }
    private final java.util.concurrent.atomic.AtomicInteger v5Cursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_V5_WORKER_DELAY_MS:200}")
    public void tickV5(){
        if(staticEvidence==null||contentEvidence==null||structureEvidence==null)return;
        if(gate.controlledStage()){
            var pairs=gate.v5Projects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(v5Cursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{repo.claim(ws,p,LiveV5Policy.REVISION).ifPresent(c->{
                BooleanSupplier available=()->gate.v5BoundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("Structure pilot authorization denied");gate.requireV5Bound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging structure pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }
        if(username.isBlank()||!"OWNER".equals(role))return;
        UUID ws=PlanOnlyService.workspaceFor(username);BooleanSupplier available=()->gate.v5Available(ws)&&setup.enabled(ws);
        if(!available.getAsBoolean())return;
        try{repo.claim(ws,LiveV5Policy.REVISION).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),available));}
        catch(RuntimeException denied){log.warn("Live audit v5 queue unavailable ({})",denied.getClass().getSimpleName());}
    }
    private final java.util.concurrent.atomic.AtomicInteger v6Cursor=new java.util.concurrent.atomic.AtomicInteger();
    @Scheduled(fixedDelayString="${ADOPS_LIVE_V6_WORKER_DELAY_MS:200}")
    public void tickV6(){
        if(staticEvidence==null||contentEvidence==null||structureEvidence==null||aiEvidence==null)return;
        if(gate.controlledStage()){
            var pairs=gate.v6Projects();if(pairs.isEmpty())return;
            var pair=pairs.get(Math.floorMod(v6Cursor.getAndIncrement(),pairs.size()));UUID ws=pair.workspaceId(),p=pair.projectId();
            if(!setup.pairEnabled(ws,p))return;
            try{repo.claim(ws,p,LiveV6Policy.REVISION).ifPresent(c->{
                BooleanSupplier available=()->gate.v6BoundAvailable(ws,p,c.runId())&&setup.pairEnabled(ws,p);
                Runnable hook=()->{if(!available.getAsBoolean())throw new IllegalStateException("AI robots pilot authorization denied");gate.requireV6Bound(ws,p,c.runId());};
                process(c,gate.resolver(ws,hook),gate.connector(ws,hook),available);
            });}catch(RuntimeException denied){log.warn("Staging AI robots pilot queue unavailable ({})",denied.getClass().getSimpleName());}
            return;
        }
        if(username.isBlank()||!"OWNER".equals(role))return;
        UUID ws=PlanOnlyService.workspaceFor(username);BooleanSupplier available=()->gate.v6Available(ws)&&setup.enabled(ws);
        if(!available.getAsBoolean())return;
        try{repo.claim(ws,LiveV6Policy.REVISION).ifPresent(c->process(c,gate.resolver(ws),gate.connector(ws),available));}
        catch(RuntimeException denied){log.warn("Live audit v6 queue unavailable ({})",denied.getClass().getSimpleName());}
    }
    private record AiObservation(UUID evidenceId,AiRobotsDeclarationEvidence.Result facts){}
    private record FirstDial(UUID id,LiveAuditRepository.DialReceipt receipt){}
    private record StaticObservation(UUID evidenceId,StaticHtmlEvidence.Result facts){}
    private record ContentObservation(UUID evidenceId,StaticContentEvidence.Result facts){}
    private record StructureObservation(UUID evidenceId,StaticStructureEvidence.Result facts){}
    /** Test-only seam is supplied fake or loopback adapters in test code; no request payload can select it. */
    void process(LiveAuditRepository.Claim claim,Resolver resolver,PinnedConnector connector,BooleanSupplier available){
        try{
            var compiler=new LiveV2PolicyCompiler();
            boolean v6=LiveV6Policy.REVISION.equals(claim.quotaRevision());
            if(v6&&aiEvidence==null)throw new IllegalStateException("AI robots repository missing");
            boolean v5=v6||LiveV5Policy.REVISION.equals(claim.quotaRevision());
            boolean v4=v5||LiveV4Policy.REVISION.equals(claim.quotaRevision());
            if(v5&&structureEvidence==null)throw new IllegalStateException("Structure repository missing");
            boolean v3=v4||LiveV3Policy.REVISION.equals(claim.quotaRevision());
            if(v4&&contentEvidence==null)throw new IllegalStateException("Content repository missing");
            if(v3&&staticEvidence==null)throw new IllegalStateException("Static repository missing");
            var allRows=json.readTree(claim.rulePolicyJson());
            List<RootRow> roots=json.readValue(claim.acquisitionRootsJson(),new TypeReference<>(){});
            var baseRows=new ArrayList<RuleRow>();
            for(var r:allRows)if((!v6||!LiveV6Policy.NEW.contains(r.path("ruleId").asText()))&&(!v3||!LiveV3Policy.STATIC.contains(r.path("ruleId").asText()))&&(!v4||!LiveV4Policy.CONTENT.contains(r.path("ruleId").asText()))&&(!v5||!LiveV5Policy.STRUCTURE.contains(r.path("ruleId").asText())))baseRows.add(json.treeToValue(r,RuleRow.class));
            var input=new Input(claim.workspaceId(),claim.projectId(),claim.scopeVersionId(),claim.scopeSha256(),claim.configVersionId(),claim.catalogVersion(),
                Set.copyOf(claim.scopeUrls()),Set.copyOf(claim.selectedRuleIds()),baseRows.stream().map(RuleRow::policy).filter(Objects::nonNull).toList());
            final LiveV6Policy.Frozen aiPlan=v6?new LiveV6Policy(json).restore(input,allRows,roots,aiEvidence.frozenPreviewCreatedAt(claim)):null;
            final LiveV5Policy.Frozen structurePlan=v6?aiPlan.base():v5?new LiveV5Policy(json).restore(input,allRows,roots):null;
            final LiveV4Policy.Frozen contentPlan=v5?structurePlan.base():v4?new LiveV4Policy(json).restore(input,allRows,roots):null;
            final LiveV3Policy.Frozen staticPlan=v4?contentPlan.base():v3?new LiveV3Policy(json).restore(input,allRows,roots):null;
            Frozen frozen=v3?staticPlan.base():compiler.restore(input,baseRows,roots);
            List<RuleRow> rows=frozen.rules();
            var aiResults=new HashMap<String,AiObservation>();
            var staticResults=new HashMap<String,StaticObservation>();var contentResults=new HashMap<String,ContentObservation>();var structureResults=new HashMap<String,StructureObservation>();
            var v2Roots=frozen.acquisitionRoots().stream().map(RootRow::rootUrl).collect(java.util.stream.Collectors.toSet());
            var acquisitions=new ArrayList<AcquiredAuditEvaluator.Acquisition>();
            var planBinding=new PlanBinding(claim.workspaceId().toString(),claim.projectId().toString(),claim.runId().toString(),claim.previewSha256());
            long start=System.nanoTime();
            for(var root:roots){
                int remaining=(int)Math.min(LiveV2PolicyCompiler.MAX_RUN_TIMEOUT_MS,Math.max(0,
                    Math.min(Duration.between(Instant.now(),claim.leaseUntil()).toMillis(),LiveV2PolicyCompiler.MAX_RUN_TIMEOUT_MS-(System.nanoTime()-start)/1_000_000)));
                if(!available.getAsBoolean()||remaining<=0)break;
                int body=repo.remainingBodyBudget(claim);if(body<=0)break;
                var approved=v5?LiveV5Policy.guardFor(structurePlan,claim.runId(),claim.previewSha256(),root.ordinal(),body,remaining):v4?LiveV4Policy.guardFor(contentPlan,claim.runId(),claim.previewSha256(),root.ordinal(),body,remaining):v3?LiveV3Policy.guardFor(staticPlan,claim.runId(),claim.previewSha256(),root.ordinal(),body,remaining):compiler.guardFor(frozen,claim.runId(),claim.previewSha256(),root.ordinal(),body,remaining);
                var walk=repo.openWalk(claim,root.ordinal());
                if(walk==null||!root.rootUrl().equals(walk.rootUrl())||!root.allowedUrls().equals(walk.allowedUrls())||root.maxRedirects()!=walk.maxRedirects())throw new IllegalStateException("Frozen walk mismatch");
                var state=new IntentState(approved.limits().maxBodyBytes());
                AdmissionGate durable=(id,uri,phase,budget)->{
                    if(!available.getAsBoolean()||budget<=0||!approved.identity().equals(id)||!approved.targets().contains(uri))return false;
                    if(phase==Phase.DNS){state.next(uri);if(state.hop>root.maxRedirects())return false;}
                    else if(!uri.equals(state.target)||!state.dnsComplete||state.dns==null||state.remainingBody<=0)return false;
                    String key=walk.id()+":"+state.hop+":"+phase.name();
                    var admission=repo.reserve(claim,walk.id(),state.hop,phase.name(),uri.toString(),key,phase==Phase.DIAL?state.dns:null,phase==Phase.DIAL?state.remainingBody:0);
                    if(!admission.allowed()||!admission.newlyIssued()||admission.intentId()==null)return false;
                    if(phase==Phase.DNS)state.dns=admission.intentId();else state.dial=admission.intentId();return true;
                };
                Resolver fencedDns=(name,timeout,cap)->{
                    if(state.dns==null||!available.getAsBoolean()||!name.equals(state.target.getHost()+"."))throw new Unavailable();
                    try{
                        var addresses=resolver.resolveAll(name,timeout,cap);var pin=PublicAddress.choose(addresses,cap);
                        String digest=sha(String.join("\n",addresses.stream().map(PublicAddress::toString).sorted().toList()));
                        state.dnsComplete=repo.completeDns(claim,state.dns,true,digest,pin.toString());
                        if(!state.dnsComplete)throw new Unavailable();return addresses;
                    }catch(Unavailable|RuntimeException ex){if(!state.dnsComplete)state.dnsSettled=repo.failIntent(claim,state.dns,"UNAVAILABLE");throw new Unavailable();}
                };
                PinnedConnector fencedHttp=request->{
                    if(state.dial==null||!state.dnsComplete||!available.getAsBoolean()||!request.url().equals(state.target)||request.maxBodyBytes()>state.remainingBody)throw new Unavailable();
                    try{
                        Exchange ex=connector.get(request);Instant observed=Instant.now();
                        if(ex==null||!request.pin().equals(ex.actualPeer())||ex.bodySize()>state.remainingBody||ex.status()<200||ex.status()>599||
                            ex.tlsVerified()!=request.url().getScheme().equals("https")||(ex.tlsVerified()&&!request.url().getHost().equals(ex.verifiedTlsName())))throw new Unavailable();
                        String redirectTarget=null,redirectHash=null;
                        if(Set.of(301,302,303,307,308).contains(ex.status())){
                            var locations=ex.headers().stream().filter(h->h.name().equalsIgnoreCase("Location")).map(Header::value).toList();
                            if(!locations.isEmpty())redirectHash=sha(String.join("\n",locations));
                            if(locations.size()==1)try{
                                URI destination=ApprovedTargets.resolveRedirect(request.url(),locations.getFirst());
                                if(approved.targets().contains(destination))redirectTarget=destination.toString();
                            }catch(RuntimeException ignored){}
                        }
                        var receipt=new LiveAuditRepository.DialReceipt(ex.status(),ex.completeBody(),ex.tlsVerified(),ex.bodySize(),FixtureRegistry.sha(ex.body()),
                            request.pin().toString(),redirectTarget,redirectHash,observed);
                        state.dialComplete=repo.completeDial(claim,state.dial,receipt);
                        if(!state.dialComplete)throw new Unavailable();
                        state.observedAt=observed;state.remainingBody-=ex.bodySize();
                        if(v6&&state.hop==0&&request.url().toString().equals(root.rootUrl())&&aiPlan.byUrl().containsKey(root.rootUrl()))
                            state.firstDial=new FirstDial(state.dial,receipt);
                        if(v3&&state.hop==0&&staticPlan.byUrl().containsKey(root.rootUrl())){
                            try{
                                var selected=staticPlan.byUrl().get(root.rootUrl());
                                var response=new StaticHtmlEvidence.Response(request.url().getScheme().equals("https"),ex.tlsVerified(),ex.status(),true,ex.completeBody(),
                                    ex.headers().stream().map(h->new StaticHtmlEvidence.Header(h.name(),h.value())).toList(),ex.body());
                                var facts=LiveV3Policy.filtered(StaticHtmlEvidence.extract(response,LiveV3Policy.extractionPolicy(selected)),selected.keySet());
                                if(!receipt.responseBodySha256().equals(facts.bodySha256()))throw new IllegalStateException("Static body hash mismatch");
                                UUID eid=staticEvidence.append(claim,state.dial,facts);
                                if(eid!=null)staticResults.put(root.rootUrl(),new StaticObservation(eid,facts));
                            }catch(RuntimeException rejected){log.warn("Static normalization unavailable ({})",rejected.getClass().getSimpleName());}
                        }
                        if(v4&&state.hop==0&&contentPlan.byUrl().containsKey(root.rootUrl())){
                            try{
                                var selected=contentPlan.byUrl().get(root.rootUrl());
                                var response=new StaticContentEvidence.Response(request.url().toString(),request.url().getScheme().equals("https"),ex.tlsVerified(),ex.status(),true,ex.completeBody(),
                                    ex.headers().stream().map(h->new StaticHtmlEvidence.Header(h.name(),h.value())).toList(),ex.body());
                                var facts=LiveV4Policy.filtered(StaticContentEvidence.extract(response,LiveV4Policy.extractionPolicy(selected)),selected.keySet());
                                if(!receipt.responseBodySha256().equals(facts.bodySha256()))throw new IllegalStateException("Content body hash mismatch");
                                UUID eid=contentEvidence.append(claim,state.dial,facts);
                                if(eid!=null)contentResults.put(root.rootUrl(),new ContentObservation(eid,facts));
                            }catch(RuntimeException rejected){log.warn("Content normalization unavailable ({})",rejected.getClass().getSimpleName());}
                        }
                        if(v5&&state.hop==0&&structurePlan.byUrl().containsKey(root.rootUrl())){
                            try{
                                var selected=structurePlan.byUrl().get(root.rootUrl());
                                var response=new StaticContentEvidence.Response(request.url().toString(),request.url().getScheme().equals("https"),ex.tlsVerified(),ex.status(),true,ex.completeBody(),
                                    ex.headers().stream().map(h->new StaticHtmlEvidence.Header(h.name(),h.value())).toList(),ex.body());
                                var r=StaticStructureEvidence.extract(response,LiveV5Policy.extractionPolicy(selected));
                                var findings=new TreeMap<String,StaticStructureEvidence.Finding>();for(String id:selected.keySet())findings.put(id,Objects.requireNonNull(r.findings().get(id)));
                                var facts=new StaticStructureEvidence.Result(r.revision(),r.bodyState(),r.bodySha256(),r.relative(),r.htmlSitemap(),r.urlPath(),r.anchors(),r.breadcrumbs(),r.imageAttributes(),r.hidden(),r.external(),r.hreflang(),r.snippets(),r.contentSignals(),findings,false);
                                if(!receipt.responseBodySha256().equals(facts.bodySha256()))throw new IllegalStateException("Structure body hash mismatch");
                                UUID eid=structureEvidence.append(claim,state.dial,facts);
                                if(eid!=null)structureResults.put(root.rootUrl(),new StructureObservation(eid,facts));
                            }catch(RuntimeException rejected){log.warn("Structure normalization unavailable ({})",rejected.getClass().getSimpleName());}
                        }
                        return ex;
                    }catch(Unavailable|RuntimeException ex){if(!state.dialComplete)state.dialSettled=repo.failIntent(claim,state.dial,"UNAVAILABLE");throw new Unavailable();}
                };
                var result=new GuardedHttpWalk(fencedDns,fencedHttp,durable).get(approved,URI.create(root.rootUrl()));
                // Admission may commit immediately before guard timeout; settle unknown without refund or I/O.
                if(state.dns!=null&&!state.dnsComplete&&!state.dnsSettled)repo.failIntent(claim,state.dns,"UNKNOWN");
                if(state.dial!=null&&!state.dialComplete&&!state.dialSettled)repo.failIntent(claim,state.dial,"UNKNOWN");
                // The committed DIAL alone is insufficient: guard header/peer/TLS/body validation must
                // have produced a first hop of this exact root. A rejected or redirected-only response
                // cannot become affirmative evidence by observing a later hop.
                if(v6&&state.firstDial!=null&&aiPlan.byUrl().containsKey(root.rootUrl())&&!result.hops().isEmpty()
                    &&withinRun(claim,start)&&available.getAsBoolean()){
                    try{
                        GuardedHttpWalk.Hop hop=result.hops().getFirst();var first=state.firstDial;var receipt=first.receipt();
                        byte[] bodyBytes=hop.body();
                        if(!URI.create(root.rootUrl()).equals(hop.request())||hop.status()!=receipt.status()||hop.completeBody()!=receipt.completeBody()
                            ||hop.tlsVerified()!=receipt.tlsVerified()||hop.tlsVerified()!=hop.request().getScheme().equals("https")
                            ||!hop.pin().toString().equals(receipt.publicPinHex())||bodyBytes.length!=receipt.bodyBytes()
                            ||!receipt.responseBodySha256().equals(FixtureRegistry.sha(bodyBytes)))throw new IllegalStateException("AI first-hop receipt mismatch");
                        var selected=aiPlan.byUrl().get(root.rootUrl());
                        // A guard-visible hop has a complete, validated bounded header block. Pass every
                        // content-type/encoding occurrence, never pick a first or normalize invalid media.
                        var observation=new AiRobotsDeclarationEvidence.Observation(hop.status(),true,true,hop.completeBody(),
                            hop.values("content-type"),hop.values("content-encoding"),bodyBytes,receipt.responseBodySha256());
                        var facts=AiRobotsDeclarationEvidence.evaluate(root.rootUrl(),observation,selected.cells(),selected.pairs(),selected.selected(),
                            ()->!withinRun(claim,start)); // pure monotonic+lease predicate; no per-character DB query
                        // Recheck the mutable gate once after the bounded pure parser, then DB append fence.
                        if(facts.bodyState()!=null&&withinRun(claim,start)&&available.getAsBoolean()){
                            UUID eid=aiEvidence.append(claim,first.id(),facts);
                            if(eid!=null)aiResults.put(root.rootUrl(),new AiObservation(eid,facts));
                        }
                    }catch(RuntimeException rejected){log.warn("AI robots normalization unavailable ({})",rejected.getClass().getSimpleName());}
                }
                // The evidence guard accepts append only while this committed walk remains open.
                // Finalize after the one V6 normalization, never reopen or retry a finalized walk.
                var observed=state.observedAt==null?Instant.now():state.observedAt;
                var e=repo.finishWalk(claim,walk.id(),result.end().name(),observed);
                if(e==null)throw new IllegalStateException("Live evidence fence lost");
                if(v2Roots.contains(root.rootUrl()))acquisitions.add(new AcquiredAuditEvaluator.Acquisition(URI.create(root.rootUrl()),observed,
                    new EvidenceBinding(planBinding,"HTTP",e.id().toString()),e.artifactSha256(),result));
            }
            var plan=compiler.materialize(frozen,claim.runId(),claim.previewSha256(),claim.startedAt(),Instant.now());
            var result=new AcquiredAuditEvaluator().evaluate(plan,acquisitions);
            var outcomes=new ArrayList<LiveAuditRepository.RuleOutcome>();
            for(var row:rows){
                if(row.policy()==null)continue; // unsupported jobs already explicitly skipped at launch
                var reasons=new LinkedHashSet<String>();var missing=new TreeSet<String>();var ids=new LinkedHashSet<UUID>();
                Verdict verdict;boolean complete;
                if(row.ruleId().equals("M-26")||row.ruleId().equals("M-27")||row.ruleId().equals("M-28")){
                    var r=result.indexing().get(AcquiredAuditEvaluator.IndexRule.valueOf(row.ruleId().replace('-','_')));
                    verdict=r.parentVerdict();complete=r.localComplete()&&r.missingSources().isEmpty();missing.addAll(r.missingSources());
                    r.findings().forEach(f->{reasons.addAll(f.reasons());f.artifacts().forEach(a->ids.add(UUID.fromString(a)));});
                }else {
                    var r=result.http().get(Rule.valueOf(row.ruleId().replace('-','_')));
                    verdict=r.verdict();complete=r.complete();reasons.addAll(r.reasonCodes());
                    r.probes().forEach(p->{reasons.addAll(p.reasonCodes());p.evidenceIds().forEach(a->ids.add(UUID.fromString(a)));});
                }
                // Provider and certificate/canonical metadata aren't acquired by this transport.
                row.requiredSources().stream().filter(x->!"HTTP".equals(x)).forEach(missing::add);
                if(!complete&&row.requiredSources().contains("HTTP")&&ids.isEmpty())missing.add("HTTP");
                if(!missing.isEmpty()){complete=false;if(verdict==Verdict.PASS)verdict=Verdict.PARTIAL;}
                if(verdict==Verdict.NOT_APPLICABLE){
                    if(!row.ruleId().equals("M-04")||row.policy().pairs()==null||!row.policy().pairs().isEmpty()||!complete||!ids.isEmpty()||!missing.isEmpty())throw new IllegalStateException("Invalid applicability");
                    reasons.clear();reasons.add("NO_LEGACY_ALIAS_POLICY");reasons.add("EXPLICIT_NOT_APPLICABLE");
                }
                if(verdict==Verdict.NO_DATA||verdict==Verdict.PARTIAL)complete=false;
                if((verdict==Verdict.PASS||verdict==Verdict.FAIL||verdict==Verdict.PARTIAL)&&ids.isEmpty()){verdict=Verdict.NO_DATA;complete=false;}
                if(reasons.isEmpty())reasons.add("OBSERVATION_MISSING");
                outcomes.add(new LiveAuditRepository.RuleOutcome(row.ruleId(),verdict.name(),complete,reasons.stream().limit(32).toList(),List.copyOf(missing),List.copyOf(ids)));
            }
            if(v3)for(var row:staticPlan.rules()){
                String id=row.path("ruleId").asText();if(!LiveV3Policy.STATIC.contains(id)||row.path("policy").isNull())continue;
                var reasons=new LinkedHashSet<String>();var failureReasons=new LinkedHashSet<String>();var missing=new TreeSet<String>(LiveV3Policy.sources(id));missing.remove("HTTP");var links=new LinkedHashSet<UUID>();
                StaticHtmlEvidence.LocalVerdict verdict=StaticHtmlEvidence.LocalVerdict.NO_DATA;
                for(var target:row.path("targetUrls")){
                    var obs=staticResults.get(target.asText());
                    if(obs==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    var f=obs.facts().findings().get(id);
                    if(f==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    f.reasons().forEach(x->reasons.add(x.name()));f.missingSources().forEach(x->missing.add(x.name()));
                    if(f.verdict()==StaticHtmlEvidence.LocalVerdict.FAIL){verdict=f.verdict();f.reasons().forEach(x->failureReasons.add(x.name()));links.add(obs.evidenceId());}
                    else if(f.verdict()==StaticHtmlEvidence.LocalVerdict.PARTIAL){if(verdict!=StaticHtmlEvidence.LocalVerdict.FAIL)verdict=f.verdict();links.add(obs.evidenceId());}
                    else missing.add("HTTP");
                }
                if(reasons.isEmpty())reasons.add("SOURCE_UNAVAILABLE");
                failureReasons.addAll(reasons);
                outcomes.add(new LiveAuditRepository.RuleOutcome(id,verdict.name(),false,List.copyOf(failureReasons),List.copyOf(missing),List.copyOf(links)));
            }
            if(v4)for(var row:contentPlan.rules()){
                String id=row.path("ruleId").asText();if(!LiveV4Policy.CONTENT.contains(id)||row.path("policy").isNull())continue;
                var reasons=new LinkedHashSet<String>();var failureReasons=new LinkedHashSet<String>();var missing=new TreeSet<String>(LiveV4Policy.sources(id));missing.remove("HTTP");var links=new LinkedHashSet<UUID>();
                StaticContentEvidence.LocalVerdict verdict=StaticContentEvidence.LocalVerdict.NO_DATA;
                for(var target:row.path("targetUrls")){
                    var obs=contentResults.get(target.asText());
                    if(obs==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    var f=obs.facts().findings().get(id);
                    if(f==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    f.reasons().forEach(x->reasons.add(x.name()));f.missingSources().forEach(x->missing.add(x.name()));
                    if(f.verdict()==StaticContentEvidence.LocalVerdict.FAIL){verdict=f.verdict();f.reasons().forEach(x->failureReasons.add(x.name()));links.add(obs.evidenceId());}
                    else if(f.verdict()==StaticContentEvidence.LocalVerdict.PARTIAL){if(verdict!=StaticContentEvidence.LocalVerdict.FAIL)verdict=f.verdict();links.add(obs.evidenceId());}
                    else missing.add("HTTP");
                }
                if(reasons.isEmpty())reasons.add("SOURCE_UNAVAILABLE");
                failureReasons.addAll(reasons);
                outcomes.add(new LiveAuditRepository.RuleOutcome(id,verdict.name(),false,List.copyOf(failureReasons),List.copyOf(missing),List.copyOf(links)));
            }
            if(v5)for(var row:structurePlan.rules()){
                String id=row.path("ruleId").asText();if(!LiveV5Policy.STRUCTURE.contains(id)||row.path("policy").isNull())continue;
                var reasons=new LinkedHashSet<String>();var failureReasons=new LinkedHashSet<String>();var missing=new TreeSet<String>(LiveV5Policy.sources(id));missing.remove("HTTP");var links=new LinkedHashSet<UUID>();
                StaticStructureEvidence.LocalVerdict verdict=StaticStructureEvidence.LocalVerdict.NO_DATA;
                for(var target:row.path("targetUrls")){
                    var obs=structureResults.get(target.asText());
                    if(obs==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    var f=obs.facts().findings().get(id);
                    if(f==null){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
                    f.reasons().forEach(x->reasons.add(x.name()));f.missingSources().forEach(x->missing.add(x.name()));
                    if(f.verdict()==StaticStructureEvidence.LocalVerdict.FAIL){verdict=f.verdict();f.reasons().forEach(x->failureReasons.add(x.name()));links.add(obs.evidenceId());}
                    else if(f.verdict()==StaticStructureEvidence.LocalVerdict.PARTIAL){if(verdict!=StaticStructureEvidence.LocalVerdict.FAIL)verdict=f.verdict();links.add(obs.evidenceId());}
                    else missing.add("HTTP");
                }
                if(reasons.isEmpty())reasons.add("SOURCE_UNAVAILABLE");
                failureReasons.addAll(reasons);
                outcomes.add(new LiveAuditRepository.RuleOutcome(id,verdict.name(),false,List.copyOf(failureReasons),List.copyOf(missing),List.copyOf(links)));
            }
            if(v6)for(var row:aiPlan.rules()){
                String id=row.path("ruleId").asText();if(!LiveV6Policy.NEW.contains(id)||row.path("policy").isNull())continue;
                var rootsForRule=new ArrayList<String>();row.path("targetUrls").forEach(target->rootsForRule.add(target.asText()));
                outcomes.add(aiOutcome(id,rootsForRule,aiResults));
            }
            // V6 authorization and lease/run deadline checked immediately before final durable fence.
            if(v6&&(!withinRun(claim,start)||!available.getAsBoolean()))return;
            if(!repo.finishRun(claim,outcomes))log.warn("Live audit v2 finalization rejected (fence or evidence policy)");
        }catch(Exception invalid){
            // Do not fabricate outcomes or repeat I/O after an unexpected loss of fence/invalid frozen policy.
            log.warn("Live audit v2 attempt incomplete ({})",invalid.getClass().getSimpleName());
        }
    }
    private static boolean withinRun(LiveAuditRepository.Claim claim,long started){
        long elapsed=System.nanoTime()-started;
        return elapsed>=0&&elapsed<java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(LiveV2PolicyCompiler.MAX_RUN_TIMEOUT_MS)
            &&Instant.now().isBefore(claim.leaseUntil())&&!Thread.currentThread().isInterrupted();
    }
    private static LiveAuditRepository.RuleOutcome aiOutcome(String id,List<String> roots,Map<String,AiObservation> results){
        var missing=new TreeSet<String>(LiveV6Policy.sources(id));missing.remove("HTTP");
        var links=new LinkedHashSet<UUID>();var unavailable=new TreeSet<String>();
        String prefix=switch(id){case "M-61"->"AI_SEARCH_DECLARATION";case "M-62"->"AI_TRAINING_DECLARATION";case "F-01"->"AI_SEARCH_TRAINING_SEPARATION";default->throw new IllegalArgumentException("Invalid AI rule");};
        String conflict=prefix+"_CONFLICT_CANDIDATE",match=prefix+"_MATCH";boolean hasConflict=false,hasMatch=false;
        for(String root:roots){
            var obs=results.get(root);
            if(obs==null){unavailable.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
            var assessment=obs.facts().assessments().stream().filter(a->a.rule().ruleId.equals(id)).findFirst().orElse(null);
            if(assessment==null){unavailable.add("SOURCE_UNAVAILABLE");missing.add("HTTP");continue;}
            if(assessment.verdict()==AiRobotsDeclarationEvidence.Verdict.PARTIAL){
                hasConflict|=assessment.reasons().contains(conflict);hasMatch|=assessment.reasons().contains(match);
                links.add(obs.evidenceId());
            }else{
                unavailable.addAll(assessment.reasons());missing.add("HTTP");
            }
        }
        var reasons=new ArrayList<String>();if(hasConflict)reasons.add(conflict);if(hasMatch)reasons.add(match);reasons.addAll(unavailable);
        if(reasons.isEmpty()){reasons.add("SOURCE_UNAVAILABLE");missing.add("HTTP");}
        return new LiveAuditRepository.RuleOutcome(id,links.isEmpty()?"NO_DATA":"PARTIAL",false,reasons,List.copyOf(missing),List.copyOf(links));
    }
    private static String sha(String value){return FixtureRegistry.sha(value.getBytes(StandardCharsets.UTF_8));}
    private static final class IntentState{
        int hop=-1,remainingBody;URI target;UUID dns,dial;boolean dnsComplete,dialComplete,dnsSettled,dialSettled;Instant observedAt;FirstDial firstDial;
        IntentState(int bytes){remainingBody=bytes;}
        void next(URI uri){hop++;target=uri;dns=null;dial=null;dnsComplete=false;dialComplete=false;dnsSettled=false;dialSettled=false;}
    }
}
