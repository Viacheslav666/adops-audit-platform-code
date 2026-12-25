package ru.adops.app;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.scope.TrustedDnsTxtResolver;
import ru.adops.domain.scope.OwnershipVerificationPolicy;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import static ru.adops.app.OwnershipModels.*;
import static ru.adops.app.ScopeModels.Items;

/** Separates committed reservation, resolver invocation, and fenced result finalization. */
@Service
class OwnershipService {
    private static final int TIMEOUT_MS=10_000, MAX_BYTES=65_536;
    private final OwnershipAccess access;
    private final ScopeSetupGate setupGate;
    private final OwnershipVerificationGate verificationGate;
    private final TxtVerificationRepository verification;
    private final FutureAuditDraftRepository drafts;
    private final ObjectProvider<TrustedDnsTxtResolver> resolverProvider;
    private final TransactionTemplate authTx;
    private final LivePilotGate liveGate;
    private final ControlledTxtVerificationRepository controlled;
    OwnershipService(OwnershipAccess access,ScopeSetupGate setupGate,OwnershipVerificationGate verificationGate,
        TxtVerificationRepository verification,FutureAuditDraftRepository drafts,ObjectProvider<TrustedDnsTxtResolver> resolverProvider,
        PlatformTransactionManager txManager){
        this(access,setupGate,verificationGate,verification,drafts,resolverProvider,txManager,null,null);
    }
    @Autowired OwnershipService(OwnershipAccess access,ScopeSetupGate setupGate,OwnershipVerificationGate verificationGate,
        TxtVerificationRepository verification,FutureAuditDraftRepository drafts,ObjectProvider<TrustedDnsTxtResolver> resolverProvider,
        PlatformTransactionManager txManager,LivePilotGate liveGate,ControlledTxtVerificationRepository controlled){
        this.access=access;this.setupGate=setupGate;this.verificationGate=verificationGate;this.verification=verification;this.drafts=drafts;
        this.resolverProvider=resolverProvider;this.authTx=new TransactionTemplate(txManager);this.authTx.setReadOnly(true);this.authTx.setTimeout(5);
        this.liveGate=liveGate;this.controlled=controlled;
    }
    private void authorize(UUID ws,UUID p,String actor,boolean write){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Ownership operations require independent transactions");
        authTx.executeWithoutResult(s->access.authorize(ws,p,actor,write));
    }
    private void setupEnabled(UUID ws,UUID p,String actor){setupGate.require(ws,p,actor);}
    private static String key(String s){
        if(s==null||!s.matches("[A-Za-z0-9._:-]{16,128}"))throw PlanOnlyProblem.bad("INVALID_IDEMPOTENCY_KEY","Idempotency-Key required (16–128 ASCII)");
        return s;
    }
    public AttemptView verify(UUID ws,UUID p,UUID claim,String actor,String idem){
        authorize(ws,p,actor,true);String intent=key(idem);
        // Read exact pre-existing key before capability gate: a lost response must remain
        // recoverable after a restart/disable, with no second resolver call or reservation.
        for(var state:verification.list(ws,p,claim,actor)){
            var a=state.attempt();
            if(intent.equals(a.intentKey())){
                if(!"CONTROLLED_DNS_TXT".equals(a.source())||!actor.equals(a.requestedBy()))
                    throw PlanOnlyProblem.conflict("IDEMPOTENCY_CONFLICT","Verification key already used with different source or owner");
                var result=state.result();
                if(result==null&&controlled!=null)result=controlled.recoverExpired(ws,p,claim,actor,intent).orElse(null);
                return mapAttempt(a,result);
            }
        }
        if(!verificationGate.enabled())throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"REAL_PROOF_DISABLED","Controlled ownership verification disabled");
        setupEnabled(ws,p,actor);
        // Only a concrete adapter created from explicit server numeric-pin/TLS config is trusted.
        // ObjectProvider remains solely for the test fixture method; arbitrary beans cannot gate this path.
        if(liveGate==null||controlled==null)throw unavailable();
        liveGate.requireProof(ws,p,actor);
        if(!liveGate.proofAvailable(ws,p,actor))throw unavailable();
        var resolver=liveGate.dns(ws,p,actor);ResolverIdentity identity=identity(resolver);
        if(identity==null||identity.source()!=Source.CONTROLLED_DNS_TXT)throw unavailable();
        var attempt=controlled.reserve(ws,p,claim,actor,intent,identity);
        if(attempt.replayed())return mapAttempt(attempt,controlled.recoverExpired(ws,p,claim,actor,intent).orElse(null));
        TrustedDnsTxtResolver guarded;
        try{guarded=liveGate.proofAttempt(ws,p,actor,claim,attempt.id());}
        catch(RuntimeException denied){return mapAttempt(attempt,controlled.finalize(attempt,null,Decision.TRANSIENT,identity));}
        return resolveAndFinalize(attempt,guarded,identity,true);
    }
    /** Internal test-only fixture seam; deliberately absent from all controllers/routes. */
    AttemptView verifyFixtureForTest(UUID ws,UUID p,UUID claim,String actor,String idem){
        authorize(ws,p,actor,true);setupEnabled(ws,p,actor);
        if(!verificationGate.testOnlyFixtureEnabled())throw unavailable();
        var resolver=resolverProvider.getIfUnique();ResolverIdentity identity=identity(resolver);
        if(identity==null||identity.source()!=Source.FIXTURE_ONLY)throw unavailable();
        return execute(ws,p,claim,actor,key(idem),resolver,identity);
    }
    private static ResolverIdentity identity(TrustedDnsTxtResolver resolver){
        if(resolver==null)return null;
        try{return resolver.identity();}catch(RuntimeException invalid){return null;}
    }
    private static PlanOnlyProblem unavailable(){
        return new PlanOnlyProblem(HttpStatus.SERVICE_UNAVAILABLE,"REAL_PROOF_RESOLVER_UNAVAILABLE","No trusted controlled resolver configured");
    }
    private AttemptView execute(UUID ws,UUID p,UUID claim,String actor,String intent,TrustedDnsTxtResolver resolver,ResolverIdentity identity){
        var attempt=verification.reserve(ws,p,claim,actor,identity.source().name(),intent);
        if(attempt.replayed())return mapAttempt(attempt,verification.find(ws,p,claim,attempt.id(),actor).orElse(null));
        return resolveAndFinalize(attempt,resolver,identity,false);
    }
    private AttemptView resolveAndFinalize(TxtVerificationRepository.Attempt attempt,TrustedDnsTxtResolver resolver,ResolverIdentity identity,boolean controlledPath){
        // Reservation returned only after DB commit. No transaction or connection held over resolver call.
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Resolver not permitted in transaction");
        var snapshot=attempt.snapshot(false);
        TxtQuestion question=OwnershipVerificationPolicy.question(snapshot);
        if(!Objects.equals(question.absoluteQuestion(),attempt.question()))return mapAttempt(attempt,finalizeReceipt(attempt,null,Decision.INVALID_RECEIPT,identity,controlledPath));
        TxtReceipt receipt=null;Decision decision;
        try{
            receipt=resolver.resolve(question,TIMEOUT_MS,MAX_BYTES);
            if(receipt==null){decision=Decision.TRANSIENT;}
            else if(!OwnershipVerificationPolicy.matchesIdentity(receipt,identity)||!OwnershipVerificationPolicy.matchesQuestion(receipt,question)){
                receipt=null;decision=Decision.INVALID_RECEIPT;
            }else{
                decision=OwnershipVerificationPolicy.evaluate(snapshot,receipt,Instant.now());
                if(decision==Decision.INVALID_RECEIPT){receipt=null;}
                // Source pinning: no controlled/prod match accepted from fixture source.
                if(identity.source()==Source.FIXTURE_ONLY&&decision==Decision.MATCHED_CONTROLLED){receipt=null;decision=Decision.INVALID_RECEIPT;}
            }
        }catch(IllegalArgumentException ex){receipt=null;decision=Decision.INVALID_RECEIPT;}
        catch(RuntimeException ex){receipt=null;decision=Decision.TRANSIENT;}
        return mapAttempt(attempt,finalizeReceipt(attempt,receipt,decision,identity,controlledPath));
    }
    private TxtVerificationRepository.Result finalizeReceipt(TxtVerificationRepository.Attempt attempt,TxtReceipt receipt,Decision decision,ResolverIdentity identity,boolean controlledPath){
        return controlledPath?controlled.finalize(attempt,receipt,decision,identity):verification.finalize(attempt,receipt,decision);
    }
    public Items<AttemptView> attempts(UUID ws,UUID p,UUID claim,String actor){
        authorize(ws,p,actor,false);
        return new Items<>(verification.list(ws,p,claim,actor).stream().map(s->mapAttempt(s.attempt(),s.result())).toList());
    }
    public Items<DraftView> drafts(UUID ws,UUID p,String actor){
        authorize(ws,p,actor,false);return new Items<>(drafts.list(ws,p,actor).stream().map(s->mapDraft(s.draft(),s.status())).toList());
    }
    public DraftView createDraft(UUID ws,UUID p,String actor,CreateDraft body){
        authorize(ws,p,actor,true);setupEnabled(ws,p,actor);
        if(body==null||body.scopeVersionId()==null||body.configVersionId()==null)throw PlanOnlyProblem.bad("INVALID_DRAFT","Scope and config version required");
        var ids=PlanOnlyValidation.ids(body.ruleIds());
        return mapDraft(drafts.create(ws,p,actor,body.scopeVersionId(),body.configVersionId(),ids),"PREPARED");
    }
    public DraftView revokeDraft(UUID ws,UUID p,UUID id,String actor){
        authorize(ws,p,actor,true);if(!setupGate.pilot())setupEnabled(ws,p,actor);var s=drafts.revoke(ws,p,id,actor);return mapDraft(s.draft(),s.status());
    }
    private static AttemptView mapAttempt(TxtVerificationRepository.Attempt a,TxtVerificationRepository.Result r){
        return new AttemptView(a.id(),a.claimId(),a.source(),a.question(),a.requestedAt(),a.deadlineAt(),
            r==null?"PENDING":"COMPLETED",r==null?null:r.decision().name(),r==null?null:r.observedAt(),r==null?null:r.responseSha256(),false);
    }
    private static DraftView mapDraft(FutureAuditDraftRepository.Draft d,String status){
        return new DraftView(d.id(),d.scopeVersionId(),d.scopeSha256(),d.configVersionId(),d.catalogVersion(),d.selectedRuleIds(),
            d.mode(),status,d.draftSha256(),d.createdAt(),d.expiresAt(),new ScopeModels.Limits(d.maxRequests(),d.maxDnsQueries(),d.maxBodyBytes(),d.maxHeaderBytes(),d.maxRedirects(),d.maxConcurrency(),d.totalTimeoutMs()),d.costMinor(),d.currency(),false);
    }
}
