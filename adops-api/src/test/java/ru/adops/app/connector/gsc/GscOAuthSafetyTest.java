package ru.adops.app.connector.gsc;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.GscOAuthSafety.*;

class GscOAuthSafetyTest {
    private static final Instant NOW=Instant.parse("2026-03-01T10:00:00Z");
    private static final byte[] KEY=new byte[32], KEY2=new byte[32];
    static {Arrays.fill(KEY,(byte)1); Arrays.fill(KEY2,(byte)2);}
    private static UUID id(int i){return new UUID(0,i);}
    private static Binding binding(){return new Binding(id(1),id(2),id(3),id(4),id(5),"a".repeat(64),"b".repeat(64));}
    private static StateBinding stateBinding(){return new StateBinding(binding(),"oidc:"+"c".repeat(64),sessionBinding(KEY,"synthetic session".getBytes(StandardCharsets.UTF_8)));}
    private static String text(Secret s){byte[] b=s.copy();try{return new String(b,StandardCharsets.US_ASCII);}finally{Arrays.fill(b,(byte)0);}}
    private static String json(String add){return "{\"token_type\":\"Bearer\",\"scope\":\""+SCOPE+"\",\"expires_in\":3600,\"access_token\":\"synthetic-access\""+add+"}";}
    private static TokenMaterial parse(String s,Exchange ex){return parseTokenResponse(s.getBytes(StandardCharsets.UTF_8),ex,NOW);}
    private static void rejected(Reason reason,org.junit.jupiter.api.function.Executable action){Rejected e=assertThrows(Rejected.class,action); assertEquals(reason,e.reason());assertEquals(reason.name(),e.getMessage());assertNull(e.getCause());}
    @Test void stateAndPkceChallenge() throws Exception {
        try(var a=issue(stateBinding(),NOW);var b=issue(stateBinding(),NOW)){
            String state=text(a.state()),verifier=text(a.verifier());
            assertEquals(43,state.length());assertEquals(43,verifier.length());
            assertNotEquals(state,text(b.state()));assertNotEquals(state,verifier);
            assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))),a.challenge());
            assertEquals(NOW.plusSeconds(300),a.pending().expiresAt());
            verifyState(a.pending(),stateBinding(),state,NOW.plusSeconds(299));
            assertFalse(a.toString().contains(state));assertFalse(a.verifier().toString().contains(verifier));
            assertFalse(a.pending().toString().contains(a.pending().stateSha256()));
        }
    }
    @Test void stateBindingAndExpiration() {
        try(var a=issue(stateBinding(),NOW);var b=issue(stateBinding(),NOW)){
            String state=text(a.state());
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),stateBinding(),state,NOW.plusSeconds(300)));
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),stateBinding(),state,NOW.minusSeconds(1)));
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),stateBinding(),text(b.state()),NOW));
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),stateBinding(),state+"=",NOW));
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),new StateBinding(binding(),"oidc:"+"d".repeat(64),stateBinding().sessionBindingSha256()),state,NOW));
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),new StateBinding(binding(),stateBinding().ownerPrincipal(),sessionBinding(KEY2,new byte[]{1})),state,NOW));
            Binding old=binding(), changed=new Binding(old.workspaceId(),old.projectId(),old.id(),id(6),old.scopeVersionId(),old.propertySha256(),old.descriptorSha256());
            rejected(Reason.INVALID_STATE,()->verifyState(a.pending(),new StateBinding(changed,stateBinding().ownerPrincipal(),stateBinding().sessionBindingSha256()),state,NOW));
        }
    }
    @Test void newGrantAndRefreshRules() {
        try(var m=parse(json(",\"refresh_token\":\"synthetic-refresh\",\"refresh_token_expires_in\":7200"),Exchange.NEW_GRANT)){
            assertEquals("synthetic-access",text(m.access()));
            assertEquals("synthetic-refresh",text(m.refresh().orElseThrow()));
            assertEquals(NOW.plusSeconds(3600),m.accessExpiresAt());
            assertEquals(NOW.plusSeconds(7200),m.refreshExpiresAt().orElseThrow());
            m.requireLifetime(NOW,NOW.plusSeconds(3569));
            rejected(Reason.TOKEN_EXPIRED,()->m.requireLifetime(NOW,NOW.plusSeconds(3570)));
            assertFalse(m.toString().contains("synthetic"));
        }
        rejected(Reason.MISSING_REFRESH,()->parse(json(""),Exchange.NEW_GRANT));
        try(var m=parse(json(""),Exchange.REFRESH)){assertTrue(m.refresh().isEmpty());}
        try(var m=parse(json(",\"refresh_token\":\"rotated-refresh\""),Exchange.REFRESH)){
            assertEquals("rotated-refresh",text(m.refresh().orElseThrow()));
        }
    }
    @Test void rejectScopeAndMalformedResponses() {
        String valid=json("");
        for(String scope:List.of("",SCOPE+" openid",SCOPE+" "+SCOPE,"https://www.googleapis.com/auth/webmasters",SCOPE+" "))
            rejected(Reason.SCOPE_DENIED,()->parse(valid.replace(SCOPE,scope),Exchange.REFRESH));
        rejected(Reason.SCOPE_DENIED,()->parse(valid.replace("\"scope\":\""+SCOPE+"\",",""),Exchange.REFRESH));
        for(String bad:List.of(valid.replace("3600","0"),valid.replace("3600","1.5"),valid.replace("3600","86401"),
            valid.replace("Bearer","Basic"),valid.replace("synthetic-access","x y"),valid.replace("synthetic-access","x:y"),
            valid.replace("synthetic-access","x\\n"),json(",\"id_token\":\"synthetic-id\""),
            json(",\"error\":null"),json(",\"access_token\":\"duplicate\""),valid+"{}",json(",\"refresh_token\":null"),
            json(",\"refresh_token_expires_in\":7200")))
            rejected(Reason.INVALID_TOKEN_RESPONSE,()->parse(bad,Exchange.REFRESH));
        rejected(Reason.INVALID_TOKEN_RESPONSE,()->parseTokenResponse(new byte[]{(byte)0xc3,0x28},Exchange.REFRESH,NOW));
        rejected(Reason.INVALID_INPUT,()->parseTokenResponse(new byte[MAX_TOKEN_RESPONSE+1],Exchange.REFRESH,NOW));
    }
    @Test void envelopeAadAndTamper() {
        try(var m=parse(json(",\"refresh_token\":\"synthetic-refresh\""),Exchange.NEW_GRANT)) {
            var c=new SecretContext(binding(),Purpose.GRANT_REFRESH,"key-v1",1);
            rejected(Reason.INVALID_INPUT,()->seal(c,KEY,m.access()));
            var e=seal(c,KEY,m.refresh().orElseThrow());
            var e2=seal(c,KEY,m.refresh().orElseThrow());
            assertFalse(Arrays.equals(e.nonce(),e2.nonce()));
            try(var x=open(c,KEY,e)){assertEquals("synthetic-refresh",text(x));byte[] copy=x.copy();copy[0]=0;assertEquals("synthetic-refresh",text(x));}
            byte[] altered=e.ciphertext(); altered[0]^=1;
            rejected(Reason.CRYPTO_REJECTED,()->open(c,KEY,new Envelope(REVISION,e.nonce(),altered)));
            rejected(Reason.CRYPTO_REJECTED,()->open(c,KEY2,e));
            rejected(Reason.CRYPTO_REJECTED,()->open(new SecretContext(binding(),Purpose.ATTEMPT_PKCE,"key-v1",1),KEY,e));
            rejected(Reason.CRYPTO_REJECTED,()->open(new SecretContext(binding(),Purpose.GRANT_REFRESH,"key-v2",1),KEY,e));
            rejected(Reason.CRYPTO_REJECTED,()->open(new SecretContext(binding(),Purpose.GRANT_REFRESH,"key-v1",2),KEY,e));
            Binding b=binding();
            List<Binding> changed=List.of(
                new Binding(id(9),b.projectId(),b.id(),b.configVersionId(),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256()),
                new Binding(b.workspaceId(),id(9),b.id(),b.configVersionId(),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256()),
                new Binding(b.workspaceId(),b.projectId(),id(9),b.configVersionId(),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256()),
                new Binding(b.workspaceId(),b.projectId(),b.id(),id(9),b.scopeVersionId(),b.propertySha256(),b.descriptorSha256()),
                new Binding(b.workspaceId(),b.projectId(),b.id(),b.configVersionId(),id(9),b.propertySha256(),b.descriptorSha256()),
                new Binding(b.workspaceId(),b.projectId(),b.id(),b.configVersionId(),b.scopeVersionId(),"d".repeat(64),b.descriptorSha256()),
                new Binding(b.workspaceId(),b.projectId(),b.id(),b.configVersionId(),b.scopeVersionId(),b.propertySha256(),"d".repeat(64)));
            for(Binding v:changed)rejected(Reason.CRYPTO_REJECTED,()->open(new SecretContext(v,Purpose.GRANT_REFRESH,"key-v1",1),KEY,e));
            assertFalse(e.toString().contains("synthetic"));
            e.nonce()[0]^=1;e.ciphertext()[0]^=1;
            try(var x=open(c,KEY,e)){assertEquals("synthetic-refresh",text(x));}
        }
    }
    @Test void pkceAndRotationWipe() {
        try(var a=issue(stateBinding(),NOW)){
            var c1=new SecretContext(binding(),Purpose.ATTEMPT_PKCE,"key-v1",1);
            var c2=new SecretContext(binding(),Purpose.ATTEMPT_PKCE,"key-v2",2);
            rejected(Reason.INVALID_INPUT,()->seal(c1,KEY,a.state()));
            var e1=seal(c1,KEY,a.verifier());
            var e2=rotate(c1,KEY,e1,c2,KEY2);
            try(var x=open(c2,KEY2,e2)){assertEquals(text(a.verifier()),text(x));}
            rejected(Reason.CRYPTO_REJECTED,()->open(c1,KEY,e2));
            rejected(Reason.INVALID_INPUT,()->rotate(c1,KEY,e1,c1,KEY));
            rejected(Reason.INVALID_INPUT,()->rotate(c1,KEY,e1,new SecretContext(binding(),Purpose.GRANT_REFRESH,"key-v2",2),KEY2));
            a.close();rejected(Reason.INVALID_INPUT,()->a.verifier().copy());
        }
    }
}
