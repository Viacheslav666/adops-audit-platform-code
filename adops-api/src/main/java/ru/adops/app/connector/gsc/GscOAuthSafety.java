package ru.adops.app.connector.gsc;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.annotation.JsonIgnoreType;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** Offline cryptographic primitives only; no OAuth transport, grants, or persistence. */
public final class GscOAuthSafety {
    public static final String SCOPE = "https://www.googleapis.com/auth/webmasters.readonly";
    public static final String REVISION = "gsc-aes256-gcm-v1";
    public static final Duration STATE_TTL = Duration.ofMinutes(5);
    public static final int MAX_SECRET = 8192, MAX_CIPHERTEXT = 16384, MAX_TOKEN_RESPONSE = 16384;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8)
            .maxNameLength(128).maxStringLength(MAX_SECRET).maxNumberLength(12).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private GscOAuthSafety() {}

    public enum Purpose { ATTEMPT_PKCE, GRANT_REFRESH }
    public enum Exchange { NEW_GRANT, REFRESH }
    public enum Reason { INVALID_INPUT, INVALID_STATE, INVALID_TOKEN_RESPONSE, MISSING_REFRESH, SCOPE_DENIED,
        TOKEN_EXPIRED, CRYPTO_REJECTED }
    public static final class Rejected extends RuntimeException {
        private final Reason reason;
        private Rejected(Reason reason) { super(reason.name(), null, false, false); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    private static Rejected reject(Reason reason) { return new Rejected(reason); }
    private static void require(boolean valid, Reason reason) { if (!valid) throw reject(reason); }
    private static boolean sha(String value) { return value != null && value.matches("[0-9a-f]{64}"); }
    private static byte[] hash(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (GeneralSecurityException e) { throw reject(Reason.CRYPTO_REJECTED); }
    }
    private static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    private static boolean equalSha(String a, String b) {
        return sha(a) && sha(b) && MessageDigest.isEqual(HexFormat.of().parseHex(a), HexFormat.of().parseHex(b));
    }
    private static boolean token43(String s) {
        if (s == null || !s.matches("[A-Za-z0-9_-]{43}")) return false;
        byte[] decoded = Base64.getUrlDecoder().decode(s);
        try { return decoded.length == 32 && B64.encodeToString(decoded).equals(s); }
        finally { Arrays.fill(decoded, (byte)0); }
    }
    private static String random43() {
        byte[] random = new byte[32]; RANDOM.nextBytes(random);
        try { return B64.encodeToString(random); } finally { Arrays.fill(random,(byte)0); }
    }
    private enum MaterialKind { STATE, PKCE, ACCESS, REFRESH }
    private static MaterialKind kind(Purpose p) { return p==Purpose.ATTEMPT_PKCE?MaterialKind.PKCE:MaterialKind.REFRESH; }
    /** Secret of purpose-defined canonical ASCII form; caller owns close, copies must be wiped. */
    @JsonIgnoreType
    public static final class Secret implements AutoCloseable {
        private final MaterialKind kind;
        private byte[] bytes;
        private Secret(MaterialKind kind, byte[] bytes) { this.kind=kind;this.bytes = bytes.clone(); }
        public synchronized byte[] copy() {
            require(bytes != null, Reason.INVALID_INPUT);
            return bytes.clone();
        }
        @Override public synchronized void close() {
            if (bytes != null) { Arrays.fill(bytes, (byte)0); bytes = null; }
        }
        @Override public String toString() { return "[REDACTED]"; }
    }
    public record Binding(UUID workspaceId, UUID projectId, UUID id, UUID configVersionId,
                          UUID scopeVersionId, String propertySha256, String descriptorSha256) {
        public Binding {
            require(workspaceId != null && projectId != null && id != null && configVersionId != null
                && scopeVersionId != null && sha(propertySha256) && sha(descriptorSha256), Reason.INVALID_INPUT);
        }
    }
    public record StateBinding(Binding binding, String ownerPrincipal, String sessionBindingSha256) {
        public StateBinding {
            require(binding != null && ownerPrincipal != null && ownerPrincipal.matches("oidc:[0-9a-f]{64}")
                && sha(sessionBindingSha256), Reason.INVALID_INPUT);
        }
        @Override public String toString() { return "StateBinding[REDACTED]"; }
    }
    public record Pending(StateBinding binding, String stateSha256, Instant createdAt, Instant expiresAt) {
        public Pending {
            require(binding != null && sha(stateSha256) && createdAt != null && expiresAt != null
                && expiresAt.isAfter(createdAt) && Duration.between(createdAt,expiresAt).equals(STATE_TTL), Reason.INVALID_INPUT);
        }
        @Override public String toString() { return "Pending[REDACTED]"; }
    }
    @JsonIgnoreType
    public static final class AuthorizeMaterial implements AutoCloseable {
        private final Pending pending;
        private final Secret state, verifier;
        private final String challenge;
        private AuthorizeMaterial(Pending p, Secret s, Secret v, String c) {
            pending=p;state=s;verifier=v;challenge=c;
        }
        public Pending pending() { return pending; }
        public Secret state() { return state; }
        public Secret verifier() { return verifier; }
        public String challenge() { return challenge; }
        @Override public void close() { state.close(); verifier.close(); }
        @Override public String toString() { return "AuthorizeMaterial[REDACTED]"; }
    }
    /** HMAC with distinct server session key; no raw session identifier retained. */
    public static String sessionBinding(byte[] hmacKey, byte[] sessionId) {
        require(hmacKey != null && hmacKey.length == 32 && sessionId != null
            && sessionId.length > 0 && sessionId.length <= 2048, Reason.INVALID_INPUT);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey,"HmacSHA256"));
            mac.update(ascii("gsc-session-v1\0"));
            return hex(mac.doFinal(sessionId));
        } catch (GeneralSecurityException e) { throw reject(Reason.CRYPTO_REJECTED); }
    }
    public static AuthorizeMaterial issue(StateBinding binding, Instant now) {
        require(binding != null && now != null, Reason.INVALID_INPUT);
        byte[] state=ascii(random43()), verifier=ascii(random43());
        try {
            return new AuthorizeMaterial(new Pending(binding,hex(hash(state)),now,now.plus(STATE_TTL)),
                new Secret(MaterialKind.STATE,state),new Secret(MaterialKind.PKCE,verifier), B64.encodeToString(hash(verifier)));
        } finally { Arrays.fill(state,(byte)0); Arrays.fill(verifier,(byte)0); }
    }
    /** Validation is not consumption. The DB must atomically change PENDING -> EXCHANGING
     * with the same bound session/user/config and expiry before any outbound call. */
    public static void verifyState(Pending pending, StateBinding current, String state, Instant now) {
        require(pending != null && current != null && token43(state) && now != null
            && !now.isBefore(pending.createdAt()) && now.isBefore(pending.expiresAt()), Reason.INVALID_STATE);
        StateBinding frozen=pending.binding();
        require(frozen.binding().equals(current.binding()) && frozen.ownerPrincipal().equals(current.ownerPrincipal())
            && equalSha(frozen.sessionBindingSha256(),current.sessionBindingSha256())
            && equalSha(pending.stateSha256(),hex(hash(ascii(state)))), Reason.INVALID_STATE);
    }
    public record SecretContext(Binding binding, Purpose purpose, String keyId, long secretVersion) {
        public SecretContext {
            require(binding != null && purpose != null && keyId != null && keyId.matches("[A-Za-z0-9._:-]{1,128}")
                && secretVersion >= 1, Reason.INVALID_INPUT);
        }
    }
    @JsonIgnoreType
    public record Envelope(String revision, byte[] nonce, byte[] ciphertext) {
        public Envelope {
            require(REVISION.equals(revision) && nonce != null && nonce.length == 12 && ciphertext != null
                && ciphertext.length >= 17 && ciphertext.length <= MAX_CIPHERTEXT, Reason.INVALID_INPUT);
            nonce=nonce.clone(); ciphertext=ciphertext.clone();
        }
        @Override public byte[] nonce(){return nonce.clone();}
        @Override public byte[] ciphertext(){return ciphertext.clone();}
        @Override public String toString(){return "Envelope[REDACTED]";}
    }
    private static byte[] aad(SecretContext c) {
        Binding b=c.binding();
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            DataOutputStream d = new DataOutputStream(buf);
            for (String part : List.of(REVISION,c.purpose().name(),b.workspaceId().toString(),b.projectId().toString(),
                    b.id().toString(),b.configVersionId().toString(),b.scopeVersionId().toString(),
                    b.propertySha256(),b.descriptorSha256(),SCOPE,c.keyId(),Long.toString(c.secretVersion()))) {
                byte[] p=part.getBytes(StandardCharsets.UTF_8); d.writeInt(p.length); d.write(p);
            }
            return buf.toByteArray();
        } catch (IOException e) { throw reject(Reason.CRYPTO_REJECTED); }
    }
    private static void validateSecret(byte[] secret, Purpose purpose) {
        require(secret != null && secret.length > 0 && secret.length <= MAX_SECRET, Reason.INVALID_INPUT);
        for (byte b : secret) require(b >= 33 && b <= 126, Reason.INVALID_INPUT);
        if (purpose == Purpose.ATTEMPT_PKCE) require(token43(new String(secret,StandardCharsets.US_ASCII)),Reason.INVALID_INPUT);
    }
    public static Envelope seal(SecretContext context, byte[] key, Secret value) {
        require(context != null && key != null && key.length==32 && value != null && value.kind==kind(context.purpose()), Reason.INVALID_INPUT);
        byte[] secret=value.copy(), nonce=new byte[12]; RANDOM.nextBytes(nonce);
        try {
            validateSecret(secret,context.purpose());
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
            cipher.updateAAD(aad(context));
            return new Envelope(REVISION,nonce,cipher.doFinal(secret));
        } catch (GeneralSecurityException e) { throw reject(Reason.CRYPTO_REJECTED); }
        finally { Arrays.fill(secret,(byte)0); }
    }
    public static Secret open(SecretContext context, byte[] key, Envelope envelope) {
        require(context != null && key != null && key.length==32 && envelope != null, Reason.INVALID_INPUT);
        byte[] plain=null;
        try {
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,envelope.nonce()));
            cipher.updateAAD(aad(context));
            plain=cipher.doFinal(envelope.ciphertext());
            validateSecret(plain,context.purpose());
            return new Secret(kind(context.purpose()),plain);
        } catch (GeneralSecurityException e) { throw reject(Reason.CRYPTO_REJECTED); }
        finally { if (plain!=null) Arrays.fill(plain,(byte)0); }
    }
    /** Rewrap only same entity and purpose, next version; DB CAS still mandatory. */
    public static Envelope rotate(SecretContext previous, byte[] previousKey, Envelope envelope,
                                  SecretContext next, byte[] nextKey) {
        require(previous != null && next != null && previous.binding().equals(next.binding())
            && previous.purpose()==next.purpose() && previous.secretVersion()<Long.MAX_VALUE
            && next.secretVersion()==previous.secretVersion()+1,Reason.INVALID_INPUT);
        try (Secret value=open(previous,previousKey,envelope)) { return seal(next,nextKey,value); }
    }
    @JsonIgnoreType
    public static final class TokenMaterial implements AutoCloseable {
        private final Secret access, refresh;
        private final Instant accessExpiresAt, refreshExpiresAt;
        private TokenMaterial(Secret access, Secret refresh, Instant accessExpiresAt, Instant refreshExpiresAt) {
            this.access=access;this.refresh=refresh;this.accessExpiresAt=accessExpiresAt;this.refreshExpiresAt=refreshExpiresAt;
        }
        public Secret access() { return access; }
        public Optional<Secret> refresh() { return Optional.ofNullable(refresh); }
        public Instant accessExpiresAt() { return accessExpiresAt; }
        public Optional<Instant> refreshExpiresAt() { return Optional.ofNullable(refreshExpiresAt); }
        public void requireLifetime(Instant now, Instant jobDeadline) {
            require(now!=null && jobDeadline!=null && !jobDeadline.isBefore(now)
                && accessExpiresAt.isAfter(jobDeadline.plusSeconds(30)),Reason.TOKEN_EXPIRED);
        }
        @Override public void close() { access.close();if(refresh!=null)refresh.close(); }
        @Override public String toString() { return "TokenMaterial[REDACTED]"; }
    }
    private static byte[] token(JsonNode json, String field, boolean required) {
        JsonNode node=json.get(field);
        if (node==null && !required)return null;
        require(node!=null && node.isTextual(), Reason.INVALID_TOKEN_RESPONSE);
        String s=node.textValue();
        require(!s.isEmpty() && s.length()<=MAX_SECRET,Reason.INVALID_TOKEN_RESPONSE);
        for(int i=0;i<s.length();i++)require(s.charAt(i)>=33 && s.charAt(i)<=126,Reason.INVALID_TOKEN_RESPONSE);
        if ("access_token".equals(field)) require(s.matches("[A-Za-z0-9._~+/-]+=*"),Reason.INVALID_TOKEN_RESPONSE);
        return ascii(s);
    }
    private static long duration(JsonNode node,long max) {
        require(node!=null && node.isIntegralNumber() && node.canConvertToLong()
            && node.longValue()>0 && node.longValue()<=max,Reason.INVALID_TOKEN_RESPONSE);
        return node.longValue();
    }
    /** Decode bounded synthetic responses, not an actual provider transport. Never expose parser errors. */
    public static TokenMaterial parseTokenResponse(byte[] response, Exchange exchange, Instant requestStartedAt) {
        require(response!=null && response.length>0 && response.length<=MAX_TOKEN_RESPONSE
            && exchange!=null && requestStartedAt!=null,Reason.INVALID_INPUT);
        byte[] access=null,refresh=null;
        try {
            // Jackson may auto-detect UTF-16/BOM. Force strict UTF-8 before parsing.
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(response)).toString();
            require(!utf8.startsWith("\uFEFF"),Reason.INVALID_TOKEN_RESPONSE);
            JsonNode n=JSON.readTree(utf8);
            require(n!=null && n.isObject() && !n.has("error") && !n.has("id_token")
                && n.path("token_type").isTextual() && "Bearer".equals(n.path("token_type").textValue()), Reason.INVALID_TOKEN_RESPONSE);
            require(n.path("scope").isTextual() && SCOPE.equals(n.path("scope").textValue()),Reason.SCOPE_DENIED);
            long seconds=duration(n.get("expires_in"),86400);
            access=token(n,"access_token",true);
            refresh=token(n,"refresh_token",false);
            require(exchange!=Exchange.NEW_GRANT || refresh!=null,Reason.MISSING_REFRESH);
            Instant refreshExpires=null;
            if(n.has("refresh_token_expires_in")){
                require(refresh!=null,Reason.INVALID_TOKEN_RESPONSE);
                refreshExpires=requestStartedAt.plusSeconds(duration(n.get("refresh_token_expires_in"),315360000));
            }
            return new TokenMaterial(new Secret(MaterialKind.ACCESS,access),refresh==null?null:new Secret(MaterialKind.REFRESH,refresh),
                requestStartedAt.plusSeconds(seconds),refreshExpires);
        } catch (IOException | DateTimeException e) { throw reject(Reason.INVALID_TOKEN_RESPONSE); }
        finally { if(access!=null)Arrays.fill(access,(byte)0);if(refresh!=null)Arrays.fill(refresh,(byte)0); }
    }
}
