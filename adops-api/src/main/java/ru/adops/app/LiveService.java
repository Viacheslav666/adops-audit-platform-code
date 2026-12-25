package ru.adops.app;

import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import ru.adops.domain.audit.LiveV2PolicyCompiler;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.LiveModels.*;
import static ru.adops.app.ScopeModels.Items;

/** Control plane only: reads, previews, explicit consent and durable run requests never execute I/O. */
@Service
class LiveService {
    private static final List<String> SUPPORTED=List.of("M-08");
    private static final List<String> V2_SUPPORTED=List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28");
    private static final String V2="live-http-audit-v2";
    private static final ScopeModels.Limits LIMITS=new ScopeModels.Limits(32,64,4194304,32768,3,1,120000);
    private final OwnershipAccess access;
    private final ScopeSetupGate setup;
    private final LivePilotGate gate;
    private final FutureAuditDraftRepository drafts;
    private final DomainScopeRepository scopes;
    private final ControlledTxtVerificationRepository controlled;
    private final LiveConsentRepository consents;
    private final LiveRunRepository runs;
    private final LiveEvidenceResultRepository evidence;
    private final PlanOnlyService projects;
    private final TransactionTemplate readTx;
    private final LiveAuditRepository audit;private final ObjectMapper policyJson;private final StaticLiveEvidenceRepository staticEvidence;private final StaticContentLiveEvidenceRepository contentEvidence;private final StaticStructureLiveEvidenceRepository structureEvidence;private final AiRobotsLiveEvidenceRepository aiRobotsEvidence;
    LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx){
        this(access,setup,gate,drafts,scopes,controlled,consents,runs,evidence,projects,tx,null,new ObjectMapper());
    }
    LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx,
        LiveAuditRepository audit,ObjectMapper json){
        this(access,setup,gate,drafts,scopes,controlled,consents,runs,evidence,projects,tx,audit,json,null);
    }
    LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx,
        LiveAuditRepository audit,ObjectMapper json,StaticLiveEvidenceRepository staticEvidence){
        this(access,setup,gate,drafts,scopes,controlled,consents,runs,evidence,projects,tx,audit,json,staticEvidence,null);
    }
    LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx,
        LiveAuditRepository audit,ObjectMapper json,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence){
        this(access,setup,gate,drafts,scopes,controlled,consents,runs,evidence,projects,tx,audit,json,staticEvidence,contentEvidence,null);
    }
    LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx,
        LiveAuditRepository audit,ObjectMapper json,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence,StaticStructureLiveEvidenceRepository structureEvidence){
        this(access,setup,gate,drafts,scopes,controlled,consents,runs,evidence,projects,tx,audit,json,staticEvidence,contentEvidence,structureEvidence,null);
    }
    @Autowired LiveService(OwnershipAccess access,ScopeSetupGate setup,LivePilotGate gate,FutureAuditDraftRepository drafts,
        DomainScopeRepository scopes,ControlledTxtVerificationRepository controlled,LiveConsentRepository consents,
        LiveRunRepository runs,LiveEvidenceResultRepository evidence,PlanOnlyService projects,PlatformTransactionManager tx,
        LiveAuditRepository audit,ObjectMapper json,StaticLiveEvidenceRepository staticEvidence,StaticContentLiveEvidenceRepository contentEvidence,StaticStructureLiveEvidenceRepository structureEvidence,AiRobotsLiveEvidenceRepository aiRobotsEvidence){
        this.aiRobotsEvidence=aiRobotsEvidence;this.structureEvidence=structureEvidence;this.contentEvidence=contentEvidence;this.staticEvidence=staticEvidence;
        this.access=access;this.setup=setup;this.gate=gate;this.drafts=drafts;this.scopes=scopes;this.controlled=controlled;this.consents=consents;
        this.runs=runs;this.evidence=evidence;this.projects=projects;this.audit=audit;
        this.policyJson=json.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS);
        readTx=new TransactionTemplate(tx);readTx.setReadOnly(true);readTx.setTimeout(5);
    }
    private void authorize(UUID ws,UUID p,String actor,boolean write){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Live operation requires own transaction boundaries");
        readTx.executeWithoutResult(s->access.authorize(ws,p,actor,write));
    }
    private void requireAvailable(UUID ws,UUID p,String actor){
        setup.require(ws,p,actor);gate.requireLive(ws,p,actor);
        if(!gate.liveAvailable(ws,p,actor))throw new PlanOnlyProblem(HttpStatus.SERVICE_UNAVAILABLE,"LIVE_HTTP_UNAVAILABLE","Controlled live HTTP unavailable");
    }
    public Capability capability(UUID ws,UUID p,String actor){
        authorize(ws,p,actor,false);return capabilityFor(ws,p,actor);
    }
    private Capability capabilityFor(UUID ws,UUID p,String actor){
        var b=new ArrayList<>(gate.blockers(ws,p,actor));if(!setup.enabled(ws,p,actor))b.add("SCOPE_SETUP_DISABLED");
        return new Capability(setup.enabled(ws,p,actor)&&gate.proofAvailable(ws,p,actor),setup.enabled(ws,p,actor)&&gate.liveAvailable(ws,p,actor),List.copyOf(b),SUPPORTED,V2_SUPPORTED,LiveV3Policy.SUPPORTED,setup.enabled(ws,p,actor)&&gate.v3Available(ws,p,actor),LiveV4Policy.SUPPORTED,setup.enabled(ws,p,actor)&&gate.v4Available(ws,p,actor),LiveV5Policy.SUPPORTED,setup.enabled(ws,p,actor)&&gate.v5Available(ws,p,actor),LiveV6Policy.SUPPORTED,setup.enabled(ws,p,actor)&&gate.v6Available(ws,p,actor));
    }
    public Optional<ControlledProof> proof(UUID ws,UUID p,UUID claim,String actor){
        authorize(ws,p,actor,false);
        var state=readTx.execute(t->{access.authorize(ws,p,actor,false);return scopes.claims(ws,p).stream().filter(c->c.claim().id().equals(claim)).findFirst().orElseThrow(PlanOnlyProblem::missing);});
        return controlled.controlledProof(ws,p,claim,actor).map(proof->{
            String status=state.revocation()!=null?"REVOKED":!proof.validUntil().isAfter(Instant.now())||!state.claim().expiresAt().isAfter(Instant.now())?"EXPIRED":"VERIFIED";
            return new ControlledProof(proof.attemptId(),proof.observedAt(),proof.validUntil(),"CONTROLLED_DNS_TXT",proof.receiptSha256(),status,false);
        });
    }
    private record DraftScope(FutureAuditDraftRepository.DraftState draft,DomainScopeRepository.Scope scope,boolean current){}
    private DraftScope draftScope(UUID ws,UUID p,UUID id,String actor){
        var draft=drafts.list(ws,p,actor).stream().filter(d->d.draft().id().equals(id)).findFirst()
            .orElseThrow(()->new PlanOnlyProblem(HttpStatus.NOT_FOUND,"DRAFT_NOT_FOUND","Audit draft not found"));
        return readTx.execute(t->{
            access.authorize(ws,p,actor,false);
            var scope=scopes.getScope(ws,p,draft.draft().scopeVersionId()).orElseThrow(PlanOnlyProblem::missing);
            boolean current=scopes.scopes(ws,p).stream().max(Comparator.comparingInt(DomainScopeRepository.Scope::version)).map(s->s.id().equals(scope.id())).orElse(false);
            return new DraftScope(draft,scope,current);
        });
    }
    public Preview preview(UUID ws,UUID p,UUID draftId,String actor,PreviewRequest request){
        authorize(ws,p,actor,true);if(gate.controlledStage()){setup.require(ws,p,actor);gate.requireLive(ws,p,actor);}
        if(request==null||request.missingUrl()==null||!Boolean.TRUE.equals(request.confirmKnownMissing()))
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit known missing URL confirmation required");
        var ds=draftScope(ws,p,draftId,actor);var d=ds.draft().draft();var scope=ds.scope();
        String missing=request.missingUrl();var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        if(!targets.contains(missing)||!d.selectedRuleIds().contains("M-08"))throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Select exact scoped missing URL and M-08");
        var blockers=new ArrayList<>(capabilityFor(ws,p,actor).blockers());
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(!blockers.isEmpty())return previewView(null,null,d,scope,missing,proofs,null,false,blockers);
        try{
            var approved=consents.preview(ws,p,actor,draftId,missing,true);
            var bound=approved.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return previewView(approved.id(),approved.previewSha256(),d,scope,approved.missingUrl(),bound,approved.expiresAt(),true,List.of());
        }catch(LiveConsentRepository.Problem ex){
            // Preview state may change after the advisory preflight; repository never persists blocked state.
            if(ex.status()==409)return previewView(null,null,d,scope,missing,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    public V2Preview previewV2(UUID ws,UUID p,UUID actorDraft,String actor,V2PreviewRequest body){
        authorize(ws,p,actor,true);if(gate.controlledStage()){setup.require(ws,p,actor);gate.requireLive(ws,p,actor);}
        if(body==null||body.policies()==null||!body.policies().isArray()||body.policies().size()>9||body.policies().isEmpty())
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit typed rule policies required");
        var ds=draftScope(ws,p,actorDraft,actor);var d=ds.draft().draft();var scope=ds.scope();
        var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        Frozen frozen;
        try{
            validatePolicyShape(body.policies());
            List<PolicyInput> input=policyJson.convertValue(body.policies(),new TypeReference<List<PolicyInput>>(){});
            frozen=new LiveV2PolicyCompiler().freeze(new Input(ws,p,scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
                Set.copyOf(targets),Set.copyOf(d.selectedRuleIds()),input));
        }catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Invalid or conflicting exact scoped rule policies");}
        var blockers=new ArrayList<>(capabilityFor(ws,p,actor).blockers());
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(audit==null){blockers.add("LIVE_V2_UNAVAILABLE");}
        if(!blockers.isEmpty())return v2View(null,d,scope,frozen,proofs,null,false,blockers);
        try{
            var approved=audit.preview(ws,p,actor,actorDraft,policyJson.valueToTree(frozen.rules()).toString(),policyJson.valueToTree(frozen.acquisitionRoots()).toString());
            var b=approved.base();var bound=b.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return v2View(b,d,scope,frozen,bound,b.expiresAt(),true,List.of());
        }catch(LiveAuditRepository.Problem ex){
            if(ex.status()==409)return v2View(null,d,scope,frozen,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    public V2Preview previewV3(UUID ws,UUID p,UUID actorDraft,String actor,V3PreviewRequest body){
        authorize(ws,p,actor,true);
        if(body==null||body.policies()==null||!body.policies().isArray()||body.policies().size()>9||body.staticPolicies()==null||!body.staticPolicies().isArray())
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit v3 policy arrays required");
        var ds=draftScope(ws,p,actorDraft,actor);var d=ds.draft().draft();var scope=ds.scope();
        var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        LiveV3Policy.Frozen frozen;
        try{
            validatePolicyShape(body.policies());
            List<PolicyInput> input=policyJson.convertValue(body.policies(),new TypeReference<List<PolicyInput>>(){});
            frozen=new LiveV3Policy(policyJson).freeze(new Input(ws,p,scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
                Set.copyOf(targets),Set.copyOf(d.selectedRuleIds()),input),body.staticPolicies());
        }catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Invalid exact scoped v3 rule policies");}
        var blockers=new ArrayList<String>();
        if(!setup.enabled(ws,p,actor))blockers.add("SCOPE_SETUP_DISABLED");
        if(!gate.v3Available(ws,p,actor)||audit==null||staticEvidence==null)blockers.add("LIVE_V3_UNAVAILABLE");
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(!blockers.isEmpty())return v3View(null,d,scope,frozen,proofs,null,false,blockers);
        try{
            var approved=audit.preview(ws,p,actor,actorDraft,frozen.rules().toString(),policyJson.valueToTree(frozen.roots()).toString(),LiveV3Policy.REVISION);
            var b=approved.base();var bound=b.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return v3View(b,d,scope,frozen,bound,b.expiresAt(),true,List.of());
        }catch(LiveAuditRepository.Problem ex){
            if(ex.status()==409)return v3View(null,d,scope,frozen,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    private V2Preview v3View(LiveConsentRepository.Preview v,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,LiveV3Policy.Frozen frozen,List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();var supported=new ArrayList<String>();frozen.rules().forEach(x->{if(!x.path("policy").isNull())supported.add(x.path("ruleId").asText());});
        int max=frozen.roots().stream().mapToInt(r->1+r.maxRedirects()).sum();
        return new V2Preview(v==null?null:v.id(),v==null?null:v.previewSha256(),d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),ids,
            supported,ids.stream().filter(x->!supported.contains(x)).toList(),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),null,proofs,LIMITS,max,max*2,expires,eligible,List.copyOf(blockers),0,"USD",LiveV3Policy.REVISION,
            frozen.rules(),policyJson.valueToTree(frozen.roots()));
    }
    public V2Preview previewV4(UUID ws,UUID p,UUID actorDraft,String actor,V4PreviewRequest body){
        authorize(ws,p,actor,true);
        if(body==null||body.policies()==null||!body.policies().isArray()||body.policies().size()>9||body.staticPolicies()==null||!body.staticPolicies().isArray()||body.contentPolicies()==null||!body.contentPolicies().isArray())
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit v4 policy arrays required");
        var ds=draftScope(ws,p,actorDraft,actor);var d=ds.draft().draft();var scope=ds.scope();
        var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        LiveV4Policy.Frozen frozen;
        try{
            validatePolicyShape(body.policies());
            List<PolicyInput> input=policyJson.convertValue(body.policies(),new TypeReference<List<PolicyInput>>(){});
            frozen=new LiveV4Policy(policyJson).freeze(new Input(ws,p,scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
                Set.copyOf(targets),Set.copyOf(d.selectedRuleIds()),input),body.staticPolicies(),body.contentPolicies());
        }catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Invalid exact scoped v4 rule policies");}
        var blockers=new ArrayList<String>();
        if(!setup.enabled(ws,p,actor))blockers.add("SCOPE_SETUP_DISABLED");
        if(!gate.v4Available(ws,p,actor)||audit==null||staticEvidence==null||contentEvidence==null)blockers.add("LIVE_V4_UNAVAILABLE");
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(!blockers.isEmpty())return v4View(null,d,scope,frozen,proofs,null,false,blockers);
        try{
            var approved=audit.preview(ws,p,actor,actorDraft,frozen.rules().toString(),policyJson.valueToTree(frozen.roots()).toString(),LiveV4Policy.REVISION);
            var b=approved.base();var bound=b.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return v4View(b,d,scope,frozen,bound,b.expiresAt(),true,List.of());
        }catch(LiveAuditRepository.Problem ex){
            if(ex.status()==409)return v4View(null,d,scope,frozen,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    private V2Preview v4View(LiveConsentRepository.Preview v,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,LiveV4Policy.Frozen frozen,List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();var supported=new ArrayList<String>();frozen.rules().forEach(x->{if(!x.path("policy").isNull())supported.add(x.path("ruleId").asText());});
        int max=frozen.roots().stream().mapToInt(r->1+r.maxRedirects()).sum();
        return new V2Preview(v==null?null:v.id(),v==null?null:v.previewSha256(),d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),ids,
            supported,ids.stream().filter(x->!supported.contains(x)).toList(),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),null,proofs,LIMITS,max,max*2,expires,eligible,List.copyOf(blockers),0,"USD",LiveV4Policy.REVISION,
            frozen.rules(),policyJson.valueToTree(frozen.roots()));
    }
    public V2Preview previewV5(UUID ws,UUID p,UUID actorDraft,String actor,V5PreviewRequest body){
        authorize(ws,p,actor,true);
        if(body==null||body.policies()==null||!body.policies().isArray()||body.policies().size()>9||body.staticPolicies()==null||!body.staticPolicies().isArray()||body.contentPolicies()==null||!body.contentPolicies().isArray()||body.structurePolicies()==null||!body.structurePolicies().isArray())
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit v5 policy arrays required");
        var ds=draftScope(ws,p,actorDraft,actor);var d=ds.draft().draft();var scope=ds.scope();
        var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        LiveV5Policy.Frozen frozen;
        try{
            validatePolicyShape(body.policies());
            List<PolicyInput> input=policyJson.convertValue(body.policies(),new TypeReference<List<PolicyInput>>(){});
            frozen=new LiveV5Policy(policyJson).freeze(new Input(ws,p,scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
                Set.copyOf(targets),Set.copyOf(d.selectedRuleIds()),input),body.staticPolicies(),body.contentPolicies(),body.structurePolicies());
        }catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Invalid exact scoped v5 rule policies");}
        var blockers=new ArrayList<String>();
        if(!setup.enabled(ws,p,actor))blockers.add("SCOPE_SETUP_DISABLED");
        if(!gate.v5Available(ws,p,actor)||audit==null||staticEvidence==null||contentEvidence==null||structureEvidence==null)blockers.add("LIVE_V5_UNAVAILABLE");
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(!blockers.isEmpty())return v5View(null,d,scope,frozen,proofs,null,false,blockers);
        try{
            var approved=audit.preview(ws,p,actor,actorDraft,frozen.rules().toString(),policyJson.valueToTree(frozen.roots()).toString(),LiveV5Policy.REVISION);
            var b=approved.base();var bound=b.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return v5View(b,d,scope,frozen,bound,b.expiresAt(),true,List.of());
        }catch(LiveAuditRepository.Problem ex){
            if(ex.status()==409)return v5View(null,d,scope,frozen,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    private V2Preview v5View(LiveConsentRepository.Preview v,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,LiveV5Policy.Frozen frozen,List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();var supported=new ArrayList<String>();frozen.rules().forEach(x->{if(!x.path("policy").isNull())supported.add(x.path("ruleId").asText());});
        int max=frozen.roots().stream().mapToInt(r->1+r.maxRedirects()).sum();
        return new V2Preview(v==null?null:v.id(),v==null?null:v.previewSha256(),d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),ids,
            supported,ids.stream().filter(x->!supported.contains(x)).toList(),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),null,proofs,LIMITS,max,max*2,expires,eligible,List.copyOf(blockers),0,"USD",LiveV5Policy.REVISION,
            frozen.rules(),policyJson.valueToTree(frozen.roots()));
    }
    void requireV6Owner(UUID ws,UUID p,String actor){authorize(ws,p,actor,true);}
    public V2Preview previewV6(UUID ws,UUID p,UUID actorDraft,String actor,V6PreviewRequest body){
        authorize(ws,p,actor,true);
        if(body==null||body.policies()==null||!body.policies().isArray()||body.policies().size()>9||body.staticPolicies()==null||!body.staticPolicies().isArray()||body.contentPolicies()==null||!body.contentPolicies().isArray()||body.structurePolicies()==null||!body.structurePolicies().isArray()||body.aiRobotsPolicy()==null||!body.aiRobotsPolicy().isObject())
            throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Explicit v6 policy arrays required");
        var ds=draftScope(ws,p,actorDraft,actor);var d=ds.draft().draft();var scope=ds.scope();
        var targets=scope.targets().stream().map(DomainScopeRepository.Target::url).toList();
        LiveV6Policy.Frozen frozen;
        try{
            validatePolicyShape(body.policies());
            List<PolicyInput> input=policyJson.convertValue(body.policies(),new TypeReference<List<PolicyInput>>(){});
            frozen=new LiveV6Policy(policyJson).freeze(new Input(ws,p,scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
                Set.copyOf(targets),Set.copyOf(d.selectedRuleIds()),input),body.staticPolicies(),body.contentPolicies(),body.structurePolicies(),body.aiRobotsPolicy(),Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
            if(frozen.rules().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65536)throw new IllegalArgumentException("Policy inventory limit");
        }catch(RuntimeException invalid){throw PlanOnlyProblem.bad("INVALID_LIVE_PREVIEW","Invalid exact scoped v6 rule policies");}
        var blockers=new ArrayList<String>();
        if(!setup.enabled(ws,p,actor))blockers.add("SCOPE_SETUP_DISABLED");
        if(!gate.v6Available(ws,p,actor)||audit==null||staticEvidence==null||contentEvidence==null||structureEvidence==null||aiRobotsEvidence==null)blockers.add("LIVE_V6_UNAVAILABLE");
        if(!ds.draft().status().equals("PREPARED"))blockers.add("DRAFT_INACTIVE");
        if(!ds.current())blockers.add("SCOPE_STALE");
        if(!readTx.execute(t->projects.getProject(ws,actor,p)).configVersionId().equals(d.configVersionId()))blockers.add("CONFIG_STALE");
        var proofs=new ArrayList<Proof>();
        for(UUID claim:scope.targets().stream().map(DomainScopeRepository.Target::claimId).distinct().sorted().toList()){
            var proof=proof(ws,p,claim,actor);
            if(proof.isEmpty()||!proof.get().status().equals("VERIFIED")){if(!blockers.contains("CONTROLLED_PROOF_REQUIRED"))blockers.add("CONTROLLED_PROOF_REQUIRED");}
            else {var x=proof.get();proofs.add(new Proof(claim,x.attemptId(),x.validUntil(),x.receiptSha256()));}
        }
        if(!blockers.isEmpty())return v6View(null,d,scope,frozen,proofs,null,false,blockers);
        try{
            var approved=audit.preview(ws,p,actor,actorDraft,frozen.rules().toString(),policyJson.valueToTree(frozen.roots()).toString(),LiveV6Policy.REVISION);
            var b=approved.base();var bound=b.proofBindings().stream().map(x->new Proof(x.claimId(),x.attemptId(),x.validUntil(),x.receiptSha256())).toList();
            return v6View(b,d,scope,frozen,bound,b.expiresAt(),true,List.of());
        }catch(LiveAuditRepository.Problem ex){
            if(ex.status()==409)return v6View(null,d,scope,frozen,proofs,null,false,List.of(ex.code()));
            throw ex;
        }
    }
    private V2Preview v6View(LiveConsentRepository.Preview v,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,LiveV6Policy.Frozen frozen,List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();var supported=new ArrayList<String>();frozen.rules().forEach(x->{if(!x.path("policy").isNull())supported.add(x.path("ruleId").asText());});
        int max=frozen.roots().stream().mapToInt(r->1+r.maxRedirects()).sum();
        return new V2Preview(v==null?null:v.id(),v==null?null:v.previewSha256(),d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),ids,
            supported,ids.stream().filter(x->!supported.contains(x)).toList(),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),null,proofs,LIMITS,max,max*2,expires,eligible,List.copyOf(blockers),0,"USD",LiveV6Policy.REVISION,
            frozen.rules(),policyJson.valueToTree(frozen.roots()));
    }
    private boolean acquired(String revision){return V2.equals(revision)||LiveV3Policy.REVISION.equals(revision)||LiveV4Policy.REVISION.equals(revision)||LiveV5Policy.REVISION.equals(revision)||LiveV6Policy.REVISION.equals(revision);}
    private void requireRevision(UUID ws,UUID p,String actor,String revision){
        if(LiveV6Policy.REVISION.equals(revision)){setup.require(ws,p,actor);gate.requireV6(ws,p,actor);}else if(LiveV5Policy.REVISION.equals(revision)){setup.require(ws,p,actor);gate.requireV5(ws,p,actor);}else if(LiveV4Policy.REVISION.equals(revision)){setup.require(ws,p,actor);gate.requireV4(ws,p,actor);}else if(LiveV3Policy.REVISION.equals(revision)){setup.require(ws,p,actor);gate.requireV3(ws,p,actor);}else requireAvailable(ws,p,actor);
    }
    /** Reject scalar coercion and oversized nested input before materializing policy records. */
    private static void validatePolicyShape(JsonNode policies){
        for(JsonNode p:policies){
            if(!p.isObject()||!p.path("ruleId").isTextual())throw new IllegalArgumentException();
            for(String key:List.of("canonicalUrl","missingUrl","tlsUrl"))scalar(p,key,false);
            scalar(p,"confirmKnownMissing",true);strings(p,"mirrorUrls",3);
            arrayObjects(p,"pairs",8,List.of("from","to"),List.of());
            arrayObjects(p,"robotsPaths",100,List.of("robotsUrl","targetUrl","agent"),List.of("shouldAllow","fileRequired"));
            var sitemap=p.get("sitemap");if(sitemap!=null&&!sitemap.isNull()){
                if(!sitemap.isObject())throw new IllegalArgumentException();
                for(String key:List.of("rootUrls","documentUrls","pageUrls","requiredPageUrls"))strings(sitemap,key,8);
            }
            var meta=p.get("metaPages");if(meta!=null&&!meta.isNull()){
                if(!meta.isArray()||meta.size()>8)throw new IllegalArgumentException();
                for(JsonNode row:meta){if(!row.isObject())throw new IllegalArgumentException();scalar(row,"url",false);strings(row,"agents",16);}
            }
        }
    }
    private static void scalar(JsonNode p,String field,boolean bool){var x=p.get(field);if(x!=null&&!x.isNull()&&(bool?!x.isBoolean():!x.isTextual()||x.textValue().length()>4096))throw new IllegalArgumentException();}
    private static void strings(JsonNode p,String field,int max){var x=p.get(field);if(x==null||x.isNull())return;
        if(!x.isArray()||x.size()>max)throw new IllegalArgumentException();
        for(JsonNode item:x)if(!item.isTextual()||item.textValue().length()>4096)throw new IllegalArgumentException();
    }
    private static void arrayObjects(JsonNode p,String field,int max,List<String> textual,List<String> bools){
        var x=p.get(field);if(x==null||x.isNull())return;if(!x.isArray()||x.size()>max)throw new IllegalArgumentException();
        for(JsonNode item:x){if(!item.isObject())throw new IllegalArgumentException();textual.forEach(k->scalar(item,k,false));bools.forEach(k->scalar(item,k,true));}
    }
    private V2Preview v2View(LiveConsentRepository.Preview v,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,Frozen frozen,
        List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();var supported=frozen.rules().stream().filter(r->r.policy()!=null).map(RuleRow::ruleId).toList();
        int max=frozen.acquisitionRoots().stream().mapToInt(r->1+r.maxRedirects()).sum();
        return new V2Preview(v==null?null:v.id(),v==null?null:v.previewSha256(),d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),ids,
            supported,ids.stream().filter(x->!supported.contains(x)).toList(),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),null,proofs,LIMITS,max,max*2,expires,eligible,List.copyOf(blockers),0,"USD",V2,
            policyJson.valueToTree(frozen.rules()),policyJson.valueToTree(frozen.acquisitionRoots()));
    }
    private Preview previewView(UUID id,String digest,FutureAuditDraftRepository.Draft d,DomainScopeRepository.Scope scope,
        String missing,List<Proof> proofs,Instant expires,boolean eligible,List<String> blockers){
        var ids=d.selectedRuleIds();return new Preview(id,digest,d.id(),scope.id(),scope.scopeSha256(),d.configVersionId(),d.catalogVersion(),
            ids,supported(ids),unsupported(ids),scope.targets().stream().map(DomainScopeRepository.Target::url).toList(),missing,List.copyOf(proofs),
            LIMITS,1,2,expires,eligible,List.copyOf(blockers),0,"USD");
    }
    private static List<String> supported(List<String> ids){return ids.stream().filter(SUPPORTED::contains).toList();}
    private static List<String> unsupported(List<String> ids){return ids.stream().filter(x->!SUPPORTED.contains(x)).toList();}
    public Consent approve(UUID ws,UUID p,String actor,Approve body){
        authorize(ws,p,actor,true);
        if(body==null||body.previewId()==null||!hash(body.previewSha256()))throw PlanOnlyProblem.bad("INVALID_LIVE_CONSENT","Preview ID and SHA-256 required");
        var pv=consents.getPreview(ws,p,body.previewId(),actor);
        requireRevision(ws,p,actor,pv.map(LiveConsentRepository.Preview::quotaRevision).orElse(null));
        var approved=consents.approve(ws,p,actor,body.previewId(),body.previewSha256());
        var state=consents.listConsents(ws,p,actor).stream().filter(c->c.consent().id().equals(approved.id())).findFirst().orElseThrow();
        return consent(state.consent(),state.status());
    }
    public Items<Consent> consents(UUID ws,UUID p,String actor){
        authorize(ws,p,actor,false);var states=consents.listConsents(ws,p,actor);
        return new Items<>(states.stream().limit(100).map(s->consent(s.consent(),s.status())).toList(),states.size());
    }
    public Consent revoke(UUID ws,UUID p,String actor,UUID consent){
        authorize(ws,p,actor,true);var c=consents.revoke(ws,p,actor,consent);return consent(c.consent(),c.status());
    }
    private static Consent consent(LiveConsentRepository.Consent c,String status){return new Consent(c.id(),c.consentSha256(),c.previewId(),c.expiresAt(),status);}
    private static boolean hash(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    public Run launch(UUID ws,UUID p,String actor,String key,Launch body){
        authorize(ws,p,actor,true);
        if(body==null||body.consentId()==null||!hash(body.consentSha256())||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))
            throw PlanOnlyProblem.bad("INVALID_LAUNCH","Consent, hash and idempotency key required");
        var replay=runs.replay(ws,p,actor,body.consentId(),body.consentSha256(),key);
        if(replay.isPresent())return mapRun(ws,p,actor,replay.get().id());
        var c=consents.listConsents(ws,p,actor).stream().filter(x->x.consent().id().equals(body.consentId())).findFirst();
        var pv=c.flatMap(x->consents.getPreview(ws,p,x.consent().previewId(),actor));
        requireRevision(ws,p,actor,pv.map(LiveConsentRepository.Preview::quotaRevision).orElse(null));
        var r=runs.launch(ws,p,actor,body.consentId(),body.consentSha256(),key);
        return mapRun(ws,p,actor,r.id());
    }
    public Items<Run> runs(UUID ws,UUID p,String actor){
        authorize(ws,p,actor,false);var items=runs.list(ws,p,actor);
        return new Items<>(items.stream().limit(100).map(r->mapRun(ws,p,actor,r.id())).toList(),items.size());
    }
    public Run run(UUID ws,UUID p,UUID id,String actor){authorize(ws,p,actor,false);return mapRun(ws,p,actor,id);}
    public Items<RuleState> rules(UUID ws,UUID p,UUID id,String actor){
        authorize(ws,p,actor,false);var snapshot=runs.snapshot(ws,p,id,actor).orElseThrow(PlanOnlyProblem::missing);
        var pv=consents.getPreview(ws,p,snapshot.run().previewId(),actor).orElseThrow();
        Map<String,LiveAuditRepository.RuleView> outcomes=new HashMap<>();
        if(acquired(pv.quotaRevision())&&audit!=null)audit.ruleResults(ws,p,id,actor).forEach(o->outcomes.put(o.ruleId(),o));
        return new Items<>(snapshot.jobs().stream().map(j->{
            var o=outcomes.get(j.ruleId());
            if(o!=null)return new RuleState(j.ruleId(),o.status(),o.verdict(),o.reason(),o.complete(),o.reasonCodes().isEmpty()&&o.reason()!=null?List.of(o.reason()):o.reasonCodes(),o.evidenceIds().stream().map(UUID::toString).toList(),o.missingSources());
            Boolean complete=j.complete();
            if(complete==null&&!j.status().equals("QUEUED")&&!j.status().equals("RUNNING"))complete=false;
            return new RuleState(j.ruleId(),j.status(),j.verdict(),j.reason(),complete,j.reason()==null?List.of():List.of(j.reason()),
                j.evidenceId()==null?List.of():List.of(j.evidenceId().toString()),List.of());
        }).toList());
    }
    public Items<Evidence> evidence(UUID ws,UUID p,UUID id,String actor){
        authorize(ws,p,actor,false);var run=runs.get(ws,p,id,actor).orElseThrow(PlanOnlyProblem::missing);
        var pv=consents.getPreview(ws,p,run.previewId(),actor).orElseThrow();
        if(acquired(pv.quotaRevision())&&audit!=null){
            var walkHistory=audit.evidence(ws,p,id,actor);Map<UUID,List<String>> linked=new HashMap<>();
            for(var o:audit.ruleResults(ws,p,id,actor))for(UUID evidenceId:o.evidenceIds())linked.computeIfAbsent(evidenceId,k->new ArrayList<>()).add(o.ruleId());
            var out=new ArrayList<Evidence>(walkHistory.stream().map(e->{var rules=linked.getOrDefault(e.id(),List.of()).stream().distinct().sorted().toList();
                return new Evidence(e.id(),rules.isEmpty()?null:rules.getFirst(),"HTTP",e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),"acquired-audit-v1",rules);
            }).toList());
            if((LiveV3Policy.REVISION.equals(pv.quotaRevision())||LiveV4Policy.REVISION.equals(pv.quotaRevision())||LiveV5Policy.REVISION.equals(pv.quotaRevision())||LiveV6Policy.REVISION.equals(pv.quotaRevision()))&&staticEvidence!=null){for(var e:staticEvidence.evidence(ws,p,id,actor)){
                var rules=linked.getOrDefault(e.id(),List.of()).stream().distinct().sorted().toList();
                out.add(new Evidence(e.id(),rules.isEmpty()?null:rules.getFirst(),"HTTP_STATIC",e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),e.normalizerRevision(),rules,
                    new StaticFacts(e.rootOrdinal(),e.hopIndex(),e.walkId(),e.dialIntentId(),e.targetUrl(),e.bodySha256(),e.bodyBytes(),e.status(),e.tlsVerified(),e.bodyComplete(),e.facts())));
            }}
            if((LiveV4Policy.REVISION.equals(pv.quotaRevision())||LiveV5Policy.REVISION.equals(pv.quotaRevision())||LiveV6Policy.REVISION.equals(pv.quotaRevision()))&&contentEvidence!=null){for(var e:contentEvidence.evidence(ws,p,id,actor)){
                var rules=linked.getOrDefault(e.id(),List.of()).stream().distinct().sorted().toList();
                out.add(new Evidence(e.id(),rules.isEmpty()?null:rules.getFirst(),"HTTP_STATIC_CONTENT",e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),e.normalizerRevision(),rules,null,
                    new ContentFacts(e.rootOrdinal(),e.hopIndex(),e.walkId(),e.dialIntentId(),e.targetUrl(),e.bodySha256(),e.bodyBytes(),e.status(),e.tlsVerified(),e.bodyComplete(),e.facts())));
            }}
            if((LiveV5Policy.REVISION.equals(pv.quotaRevision())||LiveV6Policy.REVISION.equals(pv.quotaRevision()))&&structureEvidence!=null){for(var e:structureEvidence.evidence(ws,p,id,actor)){
                var rules=linked.getOrDefault(e.id(),List.of()).stream().distinct().sorted().toList();
                out.add(new Evidence(e.id(),rules.isEmpty()?null:rules.getFirst(),"HTTP_STATIC_STRUCTURE",e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),e.normalizerRevision(),rules,null,null,
                    new StructureFacts(e.rootOrdinal(),e.hopIndex(),e.walkId(),e.dialIntentId(),e.targetUrl(),e.bodySha256(),e.bodyBytes(),e.status(),e.tlsVerified(),e.bodyComplete(),e.facts())));
            }}
            if(LiveV6Policy.REVISION.equals(pv.quotaRevision())&&aiRobotsEvidence!=null){for(var e:aiRobotsEvidence.evidence(ws,p,id,actor)){
                var rules=linked.getOrDefault(e.id(),List.of()).stream().distinct().sorted().toList();
                out.add(new Evidence(e.id(),rules.isEmpty()?null:rules.getFirst(),"HTTP_AI_ROBOTS_DECLARATION",e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),e.normalizerRevision(),rules,null,null,null,
                    new AiRobotsFacts(e.rootOrdinal(),e.hopIndex(),e.walkId(),e.dialIntentId(),e.targetSha256(),e.bodySha256(),e.bodyBytes(),e.status(),e.tlsVerified(),e.bodyComplete(),
                        e.policySha256(),e.ownerDecisionVersion(),e.ownerDeclaredAt(),e.ownerPolicyTrust(),e.authorizesMetricPass(),e.facts())));
            }}return new Items<>(out);
        }
        return new Items<>(evidence.evidence(ws,p,id,actor).stream().map(e->new Evidence(e.id(),e.ruleId(),e.source(),e.observedAt(),e.observedAt(),e.artifactSha256(),"JSON",e.artifactBytes(),e.normalizerRevision())).toList());
    }
    public Run cancel(UUID ws,UUID p,UUID id,String actor){
        authorize(ws,p,actor,true);runs.cancel(ws,p,id,actor);return mapRun(ws,p,actor,id);
    }
    private Run mapRun(UUID ws,UUID p,String actor,UUID id){
        var snapshot=runs.snapshot(ws,p,id,actor).orElseThrow(PlanOnlyProblem::missing);
        var r=snapshot.run();var jobs=snapshot.jobs();
            var execution=new LinkedHashMap<String,Integer>();for(String s:List.of("QUEUED","RUNNING","COMPLETED","ERROR","SKIPPED","CANCELLED"))execution.put(s,0);
            var verdicts=new LinkedHashMap<String,Integer>();for(String s:List.of("PASS","FAIL","PARTIAL","NO_DATA","NOT_APPLICABLE","MANUAL_REVIEW"))verdicts.put(s,0);
            int informative=0,passed=0;var ids=new ArrayList<String>();
            for(var j:jobs){ids.add(j.ruleId());execution.merge(j.status(),1,Integer::sum);if(j.verdict()!=null)verdicts.merge(j.verdict(),1,Integer::sum);
                if(Boolean.TRUE.equals(j.complete())&&("PASS".equals(j.verdict())||"FAIL".equals(j.verdict()))){informative++;if("PASS".equals(j.verdict()))passed++;}}
            if(jobs.size()!=r.selected())throw new IllegalStateException("Live job count inconsistent");
            var pv=consents.getPreview(ws,p,r.previewId(),actor).orElseThrow();
            List<String> supported=acquired(pv.quotaRevision())?v2Supported(ws,p,r.previewId(),actor):supported(ids);
            int eligible=r.selected()-verdicts.get("NOT_APPLICABLE");
            return new Run(r.id(),r.projectId(),r.status(),r.createdAt(),pv.configVersionId(),pv.catalogVersion(),r.selected(),execution,verdicts,r.mode(),informative,
                new PlanOnlyModels.Coverage(informative,eligible,eligible==0?null:(double)informative/eligible),informative==0?null:(double)passed/informative,
                r.consentId(),r.previewId(),pv.scopeVersionId(),supported,ids.stream().filter(x->!supported.contains(x)).toList(),pv.quotaRevision());
    }
    private List<String> v2Supported(UUID ws,UUID p,UUID preview,String actor){
        if(audit==null)throw new IllegalStateException("Live v2 repository unavailable");
        try{var rows=policyJson.readTree(audit.getPreview(ws,p,preview,actor).orElseThrow().rulePolicyJson());var ids=new ArrayList<String>();rows.forEach(x->{if(!x.path("policy").isNull())ids.add(x.path("ruleId").asText());});return List.copyOf(ids);}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Stored live v2 policy invalid");}
    }
}
