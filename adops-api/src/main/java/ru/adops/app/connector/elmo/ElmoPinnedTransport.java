package ru.adops.app.connector.elmo;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import ru.adops.domain.http.transport.ElmoPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static ru.adops.app.connector.elmo.ElmoConnector.*;

/** Single import, exact four authenticated GETs and no generic URI or header API. */
public final class ElmoPinnedTransport implements ReadOnlyTransport,AutoCloseable {
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).maxStringLength(524288).maxNameLength(4096).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    @FunctionalInterface public interface SecretProvider { char[] resolve(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,Duration budget); }
    @FunctionalInterface interface ReadClient{ElmoPinnedHttp11.Reply get(ElmoPinnedHttp11.Route route,char[] key,int timeoutMs,int maxBytes);}
    private final Binding binding;private final Request request;private final SecretProvider secrets;private final ReadClient client;private final Clock clock;
    private final ElmoConnector verifier;private Brand brand;private byte[] keyDigest;private long started;private int calls,bytes;private boolean finished;
    public static ElmoPinnedTransport systemTrust(Binding b,PublicAddress pin,Request request,SecretProvider secrets,Clock clock)throws GeneralSecurityException{return systemTrust(b,pin,request,secrets,clock,()->{});}
    public static ElmoPinnedTransport systemTrust(Binding b,PublicAddress pin,Request request,SecretProvider secrets,Clock clock,Runnable beforeDial)throws GeneralSecurityException{
        var c=ElmoPinnedHttp11.systemTrust(new ElmoPinnedHttp11.Config(b.origin(),pin,b.providerBrandId(),b.providerPromptId(),request.providerRunId()),beforeDial);
        return new ElmoPinnedTransport(b,request,secrets,c::get,clock);
    }
    ElmoPinnedTransport(Binding b,Request request,SecretProvider secrets,ReadClient client,Clock clock){
        this.binding=Objects.requireNonNull(b);this.request=Objects.requireNonNull(request);this.secrets=Objects.requireNonNull(secrets);this.client=Objects.requireNonNull(client);this.clock=Objects.requireNonNull(clock);
        if(!b.workspaceId().equals(request.workspaceId())||!b.projectId().equals(request.projectId())||!b.connectorId().equals(request.connectorId()))throw new Failure(Reason.SCOPE_MISMATCH);
        verifier=new ElmoConnector(b,g->{throw new AssertionError("no recursive call");},clock);
    }
    @Override public synchronized Reply get(Get r){try{return perform(r);}catch(Failure e){close();throw e;}catch(RuntimeException e){close();throw new Failure(Reason.SOURCE_UNAVAILABLE);}}
    @Override public synchronized void close(){finished=true;if(keyDigest!=null){Arrays.fill(keyDigest,(byte)0);keyDigest=null;}}
    private Reply perform(Get r){
        if(finished||calls>=4||r==null||r.endpoint()!=Endpoint.values()[calls]||!binding.workspaceId().equals(r.workspaceId())||!binding.projectId().equals(r.projectId())||!binding.connectorId().equals(r.connectorId())||
            !binding.credentialRef().equals(r.credentialRef())||!exactUri(binding,request.providerRunId(),r.endpoint()).equals(r.uri())||r.timeout()==null||r.timeout().isNegative()||r.timeout().isZero()||r.timeout().compareTo(READ_TIMEOUT)>0||r.maxBytes()<1||r.maxBytes()>MAX_BYTES)
            throw new Failure(Reason.SCOPE_MISMATCH);
        if(calls==0)started=System.nanoTime();long deadline=Math.min(started+TOTAL_TIMEOUT.toNanos(),System.nanoTime()+r.timeout().toNanos());
        int cap=Math.min(r.maxBytes(),MAX_TOTAL_BYTES-bytes);if(cap<1)throw new Failure(Reason.BODY_LIMIT);char[] key=null;calls++;
        try{
            long left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            key=secrets.resolve(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),Duration.ofNanos(left));
            left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);verifyKey(key);
            var rsp=client.get(ElmoPinnedHttp11.Route.valueOf(r.endpoint().name()),key,(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)),cap);
            Instant fetchedAt=clock.instant();if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(rsp==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);byte[] body=rsp.body();if(body.length>cap)throw new Failure(Reason.BODY_LIMIT);bytes+=body.length;
            if(rsp.status()==200){if(rsp.mediaType()==null||!rsp.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||rsp.contentEncoding()!=null&&!rsp.contentEncoding().equalsIgnoreCase("identity"))throw new Failure(Reason.INVALID_RESPONSE);
                JsonNode payload;try{payload=JSON.readTree(body);}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
                switch(r.endpoint()){case ME->verifier.identity(payload);case BRAND->brand=verifier.brand(payload);case RUN->verifier.observation(payload,request,fetchedAt);case BRAND_RECHECK->{if(!brand.equals(verifier.brand(payload)))throw new Failure(Reason.BRAND_CHANGED);}}
            }
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);if(calls==4||rsp.status()!=200)close();
            return new Reply(rsp.status(),rsp.mediaType(),rsp.contentEncoding(),body,fetchedAt);
        }catch(ElmoPinnedHttp11.Failure e){throw new Failure(switch(e.reason()){case BODY_LIMIT->Reason.BODY_LIMIT;case DEADLINE_EXCEEDED->Reason.DEADLINE_EXCEEDED;case INVALID_REQUEST->Reason.AUTH_DENIED;case UNAVAILABLE->Reason.SOURCE_UNAVAILABLE;});}
        finally{if(key!=null)Arrays.fill(key,'\0');}
    }
    private void verifyKey(char[] key){
        if(key==null||key.length<6||key.length>1024||key[0]!='e'||key[1]!='l'||key[2]!='m'||key[3]!='o'||key[4]!='_')throw new Failure(Reason.AUTH_DENIED);
        // ME authenticates this exact credential. A changed secret reference/key between calls must not silently continue.
        byte[] raw=new byte[key.length];byte[] digest=null;
        try{
            for(int i=0;i<key.length;i++){char c=key[i];if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='-'||c=='_'))throw new Failure(Reason.AUTH_DENIED);raw[i]=(byte)c;}
            digest=MessageDigest.getInstance("SHA-256").digest(raw);if(keyDigest==null){keyDigest=digest;digest=null;}else if(!MessageDigest.isEqual(keyDigest,digest))throw new Failure(Reason.AUTH_DENIED);
        }catch(NoSuchAlgorithmException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}finally{Arrays.fill(raw,(byte)0);if(digest!=null)Arrays.fill(digest,(byte)0);}
    }
}
