package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import ru.adops.app.connector.gsc.GscOAuthSafety.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Fixture-only grant orchestration; no transaction spans mock I/O, no access tokens persisted. */
@Service
final class GscOAuthGrantService {
    private static final String LOCATORS="adops.gsc.fixture.pending";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(8192).maxNameLength(128).maxNumberLength(12).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final GscOAuthFixtureGate gate;
    private final GscOAuthGrantRepository repo;
    GscOAuthGrantService(GscOAuthFixtureGate gate,GscOAuthGrantRepository repo){this.gate=gate;this.repo=repo;}
    record Connection(boolean available,UUID configVersionId,UUID scopeVersionId,String propertyType,String propertySha256,String bindingRevision,
        UUID grantId,String grantStatus,String permissionLevel,Instant verifiedAt,Instant expiresAt,List<String> blockers,String sourceTrust,boolean productionEligible){}
    private record Ready(GscOAuthFixtureGate.Configuration config,String descriptor){}
    private record Locator(UUID workspaceId,UUID projectId,UUID attemptId,Instant expiresAt){}
    Connection connection(UUID ws,UUID p,Authentication auth){
        String actor=principal(auth,false);var current=repo.current(ws,p,actor,false);var config=gate.configuration(ws,p).orElse(null);
        Ready ready=ready(config,current);var grant=repo.status(ws,p,actor,ready==null?null:ready.descriptor()).orElse(null);
        String status=grant==null?"NOT_CONNECTED":grant.status();
        if(grant!=null&&"ACTIVE".equals(status)){
            if(!grant.expiresAt().isAfter(Instant.now()))status="EXPIRED";
            else if(ready==null||!matches(grant.binding(),ready))status="BLOCKED_STALE";
        }
        List<String> blockers=ready!=null?List.of():List.of(config==null?"GSC_OAUTH_FIXTURE_DISABLED":"GSC_OAUTH_FIXTURE_BINDING_STALE");
        return new Connection(ready!=null,config==null?null:config.configVersionId(),config==null?null:config.scopeVersionId(),
            config==null?null:config.propertyType(),config==null?null:config.propertySha256(),ready==null?null:ready.descriptor(),
            grant==null?null:grant.id(),status,grant==null?null:grant.permissionLevel(),grant==null?null:grant.verifiedAt(),grant==null?null:grant.expiresAt(),
            blockers,"FIXTURE_ONLY",false);
    }
    URI authorize(UUID ws,UUID p,Authentication auth,HttpSession session,UUID cfg,UUID scope,String propertySha,String descriptor){
        String actor=principal(auth,true);requireSession(session);
        Ready ready=requireReady(ws,p,actor);
        var config=ready.config();
        if(!cfg.equals(config.configVersionId())||!scope.equals(config.scopeVersionId())||!propertySha.equals(config.propertySha256())||!descriptor.equals(ready.descriptor()))
            throw problem(HttpStatus.CONFLICT,"GSC_OAUTH_PREVIEW_STALE");
        String sessionSha=sessionBinding(session);
        Binding binding=new Binding(ws,p,UUID.randomUUID(),cfg,scope,propertySha,descriptor);
        Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
        try(var material=GscOAuthSafety.issue(new StateBinding(binding,actor,sessionSha),now)){
            byte[] key=null,state=null;
            try{
                key=gate.encryptionKey();
                Envelope envelope=GscOAuthSafety.seal(new SecretContext(binding,Purpose.ATTEMPT_PKCE,config.keyId(),1),key,material.verifier());
                repo.issue(material.pending(),config.keyId(),envelope);
                remember(session,material.pending());
                state=material.state().copy();
                String rawState=new String(state,StandardCharsets.US_ASCII);
                String query=String.join("&",param("client_id",config.clientId()),param("redirect_uri",config.callback().toASCIIString()),
                    param("response_type","code"),param("scope",GscOAuthSafety.SCOPE),param("access_type","offline"),param("state",rawState),
                    param("code_challenge",material.challenge()),param("code_challenge_method","S256"));
                return URI.create(config.authorizationEndpoint().toASCIIString()+"?"+query);
            }finally{wipe(key);wipe(state);}
        }
    }
    String callback(Authentication auth,HttpSession session,String state,String code,boolean denied){
        String actor=principal(auth,true);requireSession(session);
        if(state==null||!state.matches("[A-Za-z0-9_-]{43}")||denied==(code!=null))return "failed";
        String digest=FixtureRegistry.sha(state.getBytes(StandardCharsets.US_ASCII));Locator loc=locator(session,digest);
        if(loc==null)return "failed";
        var stored=repo.lookup(loc.workspaceId(),loc.projectId(),loc.attemptId(),actor).orElse(null);
        if(stored==null||!"PENDING".equals(stored.status()))return "failed";
        Pending pending=stored.pending();
        Ready ready;
        try{
            ready=requireReady(loc.workspaceId(),loc.projectId(),actor);
            if(!matches(pending.binding().binding(),ready)||!ready.config().keyId().equals(stored.keyId()))return "failed";
            GscOAuthSafety.verifyState(pending,new StateBinding(pending.binding().binding(),actor,sessionBinding(session)),state,Instant.now());
        }catch(RuntimeException invalid){return "failed";}
        var reserved=repo.reserve(pending,ready.config().keyId()).orElse(null);
        if(reserved==null)return "failed"; // only winning CAS dispatches
        byte[] key=null,tokenBytes=null,propertyBytes=null;
        try{
            forget(session,digest);
            if(denied){repo.fail(pending,"CANCELLED","DENIED");return "denied";}
            var config=ready.config();
            if(!pending.equals(reserved.pending())||!"EXCHANGING".equals(reserved.status())||!config.keyId().equals(reserved.keyId()))throw invalid();
            Runnable beforeDial=()->requireExchange(pending,actor,ready,session);
            key=gate.encryptionKey();
            try(var verifier=GscOAuthSafety.open(new SecretContext(pending.binding().binding(),Purpose.ATTEMPT_PKCE,config.keyId(),1),key,reserved.encryptedVerifier())){
                beforeDial.run();
                Instant sent=Instant.now();tokenBytes=gate.provider().exchange(code,verifier,config.callback(),beforeDial);
                try(var tokens=GscOAuthSafety.parseTokenResponse(tokenBytes,Exchange.NEW_GRANT,sent)){
                    Instant now=Instant.now();tokens.requireLifetime(now,now.plusSeconds(10));
                    beforeDial.run();propertyBytes=gate.provider().property(config.propertyId(),tokens.access(),beforeDial);
                    String permission=permission(propertyBytes,config.propertyId());
                    Instant verified=Instant.now().truncatedTo(ChronoUnit.MICROS);
                    Instant expires=verified.plus(Duration.ofDays(30));
                    if(tokens.refreshExpiresAt().isPresent()&&tokens.refreshExpiresAt().get().isBefore(expires))expires=tokens.refreshExpiresAt().get().truncatedTo(ChronoUnit.MICROS);
                    if(!expires.isAfter(verified))throw invalid();
                    UUID grantId=UUID.randomUUID();var b0=pending.binding().binding();
                    var grantBinding=new Binding(b0.workspaceId(),b0.projectId(),grantId,b0.configVersionId(),b0.scopeVersionId(),b0.propertySha256(),b0.descriptorSha256());
                    Envelope refresh=GscOAuthSafety.seal(new SecretContext(grantBinding,Purpose.GRANT_REFRESH,config.keyId(),1),key,tokens.refresh().orElseThrow());
                    beforeDial.run(); // same fence after all mock I/O, before atomic publication
                    if(!repo.finish(pending,grantId,permission,verified,expires,config.keyId(),refresh))throw invalid();
                    return "connected";
                }
            }
        }catch(RuntimeException failure){
            // no raw parser error, code, response, property or token in failure status/log
            try{repo.fail(pending,"FAILED",safeReason(failure));}catch(RuntimeException ignored){}
            return "failed";
        }finally{wipe(key);wipe(tokenBytes);wipe(propertyBytes);}
    }
    void requireDisconnectOwner(UUID ws,UUID p,Authentication auth){repo.current(ws,p,principal(auth,true),true);}
    Connection disconnect(UUID ws,UUID p,UUID grantId,Authentication auth){
        String actor=principal(auth,true);repo.current(ws,p,actor,true);
        if(!repo.disconnect(ws,p,actor,grantId))throw problem(HttpStatus.NOT_FOUND,"GSC_GRANT_NOT_FOUND");
        return connection(ws,p,auth);
    }
    private void requireExchange(Pending pending,String actor,Ready expected,HttpSession session){
        session.getCreationTime(); // invalidated session must fail before another physical call
        if(!java.security.MessageDigest.isEqual(pending.binding().sessionBindingSha256().getBytes(StandardCharsets.US_ASCII),sessionBinding(session).getBytes(StandardCharsets.US_ASCII)))throw new GrantFailure("SESSION_STALE");
        Binding b=pending.binding().binding();Ready actual=requireReady(b.workspaceId(),b.projectId(),actor);
        if(!matches(b,actual)||!expected.descriptor().equals(actual.descriptor())||!repo.currentExchange(pending))throw new GrantFailure("DESCRIPTOR_STALE");
    }
    private Ready requireReady(UUID ws,UUID p,String actor){
        var current=repo.current(ws,p,actor,true);var config=gate.configuration(ws,p).orElse(null);
        Ready r=ready(config,current);if(r==null)throw problem(HttpStatus.FORBIDDEN,"GSC_OAUTH_FIXTURE_UNAVAILABLE");return r;
    }
    private static Ready ready(GscOAuthFixtureGate.Configuration config,GscOAuthGrantRepository.Current current){
        if(config==null||current==null||!current.eligible()||!config.configVersionId().equals(current.configVersionId())||
            !config.scopeVersionId().equals(current.scopeVersionId())||!config.expectedDomain().equals(current.expectedDomain()))return null;
        try{config.checkInventory(current.scopeUrls());return new Ready(config,config.descriptor(current.scopeSha256()));}
        catch(RuntimeException invalid){return null;}
    }
    private static boolean matches(Binding b,Ready r){
        var c=r.config();return b.workspaceId().equals(c.workspaceId())&&b.projectId().equals(c.projectId())&&b.configVersionId().equals(c.configVersionId())&&
            b.scopeVersionId().equals(c.scopeVersionId())&&b.propertySha256().equals(c.propertySha256())&&b.descriptorSha256().equals(r.descriptor());
    }
    private String sessionBinding(HttpSession session){byte[] key=null,bytes=null;try{key=gate.sessionKey();bytes=session.getId().getBytes(StandardCharsets.UTF_8);return GscOAuthSafety.sessionBinding(key,bytes);}finally{wipe(key);wipe(bytes);}}
    private static String principal(Authentication auth,boolean owner){
        if(auth==null||!auth.isAuthenticated())throw invalid();
        // Metadata may be read by existing dev/test VIEWER/OWNER when fixture is OFF.
        if(owner&&(!(auth.getPrincipal() instanceof StagingSecurityConfig.StagingUser)||!auth.getName().matches("oidc:[0-9a-f]{64}")))throw problem(HttpStatus.FORBIDDEN,"GSC_OAUTH_FIXTURE_UNAVAILABLE");
        return auth.getName();
    }
    private static void requireSession(HttpSession s){if(s==null)throw invalid();}
    @SuppressWarnings("unchecked") private static Map<String,Locator> locators(HttpSession session){
        Object old=session.getAttribute(LOCATORS);return old==null?new HashMap<>():new HashMap<>((Map<String,Locator>)old);
    }
    private static void remember(HttpSession session,Pending p){
        synchronized(session){
            var map=locators(session);map.values().removeIf(x->!x.expiresAt().isAfter(Instant.now()));
            if(map.size()>=20)throw invalid();
            Binding b=p.binding().binding();map.put(p.stateSha256(),new Locator(b.workspaceId(),b.projectId(),b.id(),p.expiresAt()));
            session.setAttribute(LOCATORS,Map.copyOf(map));
        }
    }
    private static Locator locator(HttpSession s,String digest){synchronized(s){return locators(s).get(digest);}}
    private static void forget(HttpSession s,String digest){synchronized(s){var map=locators(s);map.remove(digest);s.setAttribute(LOCATORS,Map.copyOf(map));}}
    private static String permission(byte[] raw,String exactProperty){
        if(raw==null||raw.length<1||raw.length>16384)throw invalid();
        try{
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(utf8.startsWith("\uFEFF"))throw invalid();var n=JSON.readTree(utf8);
            if(n==null||!n.isObject()||n.size()!=2||!n.path("siteUrl").isTextual()||!exactProperty.equals(n.path("siteUrl").textValue()))throw new GrantFailure("PROPERTY_MISMATCH");
            if(!n.path("permissionLevel").isTextual())throw new GrantFailure("PROPERTY_DENIED");
            return switch(n.path("permissionLevel").asText()){
                case "siteOwner"->"SITE_OWNER";case "siteFullUser"->"SITE_FULL_USER";case "siteRestrictedUser"->"SITE_RESTRICTED_USER";default->throw new GrantFailure("PROPERTY_DENIED");
            };
        }catch(java.io.IOException e){throw invalid();}
    }
    private static final class GrantFailure extends RuntimeException{final String reason;GrantFailure(String reason){super(reason,null,false,false);this.reason=reason;}}
    private static String safeReason(RuntimeException failure){
        if(failure instanceof GrantFailure g)return g.reason;
        if(failure instanceof GscOAuthSafety.Rejected r)return switch(r.reason()){
            case INVALID_TOKEN_RESPONSE,MISSING_REFRESH,SCOPE_DENIED,TOKEN_EXPIRED,CRYPTO_REJECTED,INVALID_STATE->r.reason().name();
            default->"INTERNAL_ERROR";
        };
        return "INTERNAL_ERROR";
    }
    private static String param(String key,String value){return key+"="+URLEncoder.encode(value,StandardCharsets.UTF_8);}
    private static void wipe(byte[] bytes){if(bytes!=null)Arrays.fill(bytes,(byte)0);}
    private static PlanOnlyProblem invalid(){return problem(HttpStatus.BAD_REQUEST,"INVALID_GSC_GRANT_REQUEST");}
    private static PlanOnlyProblem problem(HttpStatus status,String code){return new PlanOnlyProblem(status,code,"GSC fixture grant unavailable or invalid");}
}
