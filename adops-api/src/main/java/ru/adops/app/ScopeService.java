package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.adops.domain.scope.ScopeValidator;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.ScopeModels.*;

/** Setup only. Auth, RLS context, repository call and response mapping share the same transaction. */
@Service
class ScopeService {
    private final JdbcTemplate db;
    private final DomainScopeRepository repository;
    private final ScopeSetupGate gate;
    ScopeService(JdbcTemplate db,DomainScopeRepository repository,ScopeSetupGate gate){this.db=db;this.repository=repository;this.gate=gate;}
    private void authorize(UUID ws,UUID project,String principal,boolean write){authorize(ws,project,principal,write,true);}
    private void authorize(UUID ws,UUID project,String principal,boolean write,boolean requireGate){
        db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());
        var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,principal);
        if(roles.isEmpty())throw PlanOnlyProblem.missing();
        if(write&&!roles.getFirst().equals("OWNER"))throw PlanOnlyProblem.denied();
        if(db.queryForList("SELECT id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,project).isEmpty())throw PlanOnlyProblem.missing();
        if(write&&requireGate)gate.require(ws,project,principal);
    }
    @Transactional(readOnly=true)
    public Items<Claim> claims(UUID ws,UUID project,String principal){
        authorize(ws,project,principal,false);Instant at=Instant.now();
        return new Items<>(repository.claims(ws,project).stream().map(c->mapClaim(c,at)).toList());
    }
    @Transactional
    public Claim createClaim(UUID ws,UUID project,String principal,CreateClaim input){
        authorize(ws,project,principal,true);
        if(input==null||input.host()==null)throw PlanOnlyProblem.bad("INVALID_DOMAIN","Domain host required");
        String canonical;
        try{canonical=ScopeValidator.canonicalClaimHost(input.host());}
        catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_DOMAIN","Invalid exact domain host");}
        var created=repository.createClaim(ws,project,principal,canonical);
        return new Claim(created.id(),created.host(),created.method(),"_adops-verify."+created.host(),created.challengeValue(),"PENDING",created.createdAt(),created.expiresAt(),null,false);
    }
    @Transactional
    public Claim revoke(UUID ws,UUID project,String principal,UUID id){
        authorize(ws,project,principal,true,!gate.pilot());
        repository.revoke(ws,project,id,principal);
        return repository.claims(ws,project).stream().filter(c->c.claim().id().equals(id)).findFirst()
            .map(c->mapClaim(c,Instant.now())).orElseThrow(PlanOnlyProblem::missing);
    }
    @Transactional(readOnly=true)
    public Items<Scope> scopes(UUID ws,UUID project,String principal){
        authorize(ws,project,principal,false);
        return new Items<>(repository.scopes(ws,project).stream().map(ScopeService::mapScope).toList());
    }
    @Transactional
    public Scope createScope(UUID ws,UUID project,String principal,CreateScope input){
        authorize(ws,project,principal,true);
        if(input==null||input.targets()==null||input.targets().isEmpty()||input.targets().size()>100)
            throw PlanOnlyProblem.bad("INVALID_SCOPE","Select 1–100 exact targets");
        var claims=new HashMap<UUID,DomainScopeRepository.ClaimState>();
        repository.claims(ws,project).forEach(c->claims.put(c.claim().id(),c));
        var targets=new ArrayList<ScopeValidator.TargetInput>();
        for(TargetInput t:input.targets()){
            if(t==null||t.claimId()==null||t.url()==null)throw PlanOnlyProblem.bad("INVALID_SCOPE","Target URL and claim required");
            var c=claims.get(t.claimId());
            if(c==null)throw new PlanOnlyProblem(HttpStatus.NOT_FOUND,"DOMAIN_NOT_FOUND","Domain claim not found");
            targets.add(new ScopeValidator.TargetInput(t.claimId(),c.claim().host(),t.url()));
        }
        List<DomainScopeRepository.Target> canonical;
        try{
            canonical=ScopeValidator.canonicalTargets(targets).targets().stream()
                .map(t->new DomainScopeRepository.Target(t.url(),t.claimId(),null)).toList();
        }catch(IllegalArgumentException ex){throw PlanOnlyProblem.bad("INVALID_SCOPE","Invalid or duplicate exact target");}
        // Repository locks/revalidates ownership claim, current status and snapshot proof before insert.
        return mapScope(repository.createScope(ws,project,principal,canonical));
    }
    @Transactional(readOnly=true)
    public Readiness readiness(UUID ws,UUID project,String principal){
        authorize(ws,project,principal,false);
        var blockers=new ArrayList<String>();blockers.add("LIVE_MODE_UNAVAILABLE");blockers.add("PRODUCTION_OWNERSHIP_UNAVAILABLE");
        if(!gate.enabled(ws,project,principal))blockers.add("SCOPE_SETUP_DISABLED");
        var latest=repository.scopes(ws,project).stream().max(Comparator.comparingInt(DomainScopeRepository.Scope::version));
        if(latest.isEmpty()){blockers.add("SCOPE_VERSION_MISSING");blockers.add("OWNERSHIP_UNVERIFIED");return new Readiness(false,"UNVERIFIED",null,null,List.copyOf(blockers));}
        var scope=latest.get();var claims=new HashMap<UUID,DomainScopeRepository.ClaimState>();repository.claims(ws,project).forEach(c->claims.put(c.claim().id(),c));
        Instant now=Instant.now();boolean allFixture=!scope.targets().isEmpty(),stale=false;
        for(var target:scope.targets()){
            var c=claims.get(target.claimId());
            boolean current=c!=null&&"VERIFIED_FIXTURE".equals(status(c,now))&&target.proofId()!=null&&target.proofId().equals(c.proof().id());
            if(!current){allFixture=false;if(target.proofId()!=null||c==null||(c!=null&&("EXPIRED".equals(status(c,now))||"REVOKED".equals(status(c,now)))))stale=true;}
        }
        blockers.add(allFixture?"FIXTURE_PROOF_ONLY":"OWNERSHIP_UNVERIFIED");
        if(stale)blockers.add("SCOPE_PROOF_STALE");
        return new Readiness(false,allFixture?"FIXTURE_ONLY":"UNVERIFIED",scope.id(),scope.quotaPolicyRevision(),List.copyOf(blockers));
    }
    private static String status(DomainScopeRepository.ClaimState c,Instant now){
        if(c.revocation()!=null)return "REVOKED";
        if(!c.claim().expiresAt().isAfter(now))return "EXPIRED";
        if(c.proof()!=null&&"FIXTURE_ONLY".equals(c.proof().source())&&c.proof().validUntil().isAfter(now)&&!c.proof().observedAt().isAfter(now))return "VERIFIED_FIXTURE";
        return "PENDING";
    }
    private static Claim mapClaim(DomainScopeRepository.ClaimState state,Instant at){
        var c=state.claim();String s=status(state,at);
        return new Claim(c.id(),c.host(),c.method(),"_adops-verify."+c.host(),c.challengeValue(),s,c.createdAt(),c.expiresAt(),
            "VERIFIED_FIXTURE".equals(s)?state.proof().id():null,false);
    }
    private static Scope mapScope(DomainScopeRepository.Scope s){
        return new Scope(s.id(),s.version(),s.canonicalPolicyRevision(),s.scopeSha256(),s.quotaPolicyRevision(),
            new Limits(s.maxRequests(),s.maxDnsQueries(),s.maxBodyBytes(),s.maxHeaderBytes(),s.maxRedirects(),s.maxConcurrency(),s.totalTimeoutMs()),
            s.targets().stream().map(t->new Target(t.url(),t.claimId(),t.proofId())).toList(),s.createdAt(),false);
    }
}
