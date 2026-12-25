package ru.adops.app.connector.canonry;

import ru.adops.domain.http.transport.CanonryGraphPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static ru.adops.app.connector.canonry.CanonryGraphConnector.*;

/** Single dispatch, admin-pinned stored graph channel. Never registered as a generic HTTP client. */
public final class CanonryGraphPinnedTransport implements ReadOnlyTransport {
    /** Server-owned exact project-scoped read-only secret reference; array ownership transfers to caller. */
    @FunctionalInterface public interface SecretProvider{char[] resolve(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,Duration budget);}
    @FunctionalInterface interface ReadClient{CanonryGraphPinnedHttp11.Reply get(CanonryGraphPinnedHttp11.Route route,String cursor,char[] key,int timeoutMs,int maxBytes);}
    private final Binding binding;private final String providerRunId;private final SecretProvider secrets;private final ReadClient client;
    private final CursorTracker pageTracker=new CursorTracker(true),edgeTracker=new CursorTracker(false);
    private long started;private int calls,bodyBytes,pages,edges;private Endpoint last;private boolean finished;
    private byte[] credentialFingerprint;
    public static CanonryGraphPinnedTransport systemTrust(Binding binding,PublicAddress pin,String providerRunId,SecretProvider secrets,Runnable beforeDial)throws GeneralSecurityException{
        Objects.requireNonNull(beforeDial);
        var c=CanonryGraphPinnedHttp11.systemTrust(new CanonryGraphPinnedHttp11.Config(binding.origin(),pin,binding.providerProjectName(),providerRunId,binding.providerSiteKey()),beforeDial);
        return new CanonryGraphPinnedTransport(binding,providerRunId,secrets,c::get);
    }
    // Package-private local fixture seam only. Production factory above uses exact PKIX and numeric pin.
    CanonryGraphPinnedTransport(Binding binding,String providerRunId,SecretProvider secrets,ReadClient client){
        this.binding=Objects.requireNonNull(binding);this.secrets=Objects.requireNonNull(secrets);this.client=Objects.requireNonNull(client);
        if(providerRunId==null||!providerRunId.matches("[A-Za-z0-9_-]{1,128}")||providerRunId.equalsIgnoreCase("latest"))throw new IllegalArgumentException("Explicit stored graph run required");
        this.providerRunId=providerRunId;
    }
    @Override public synchronized Reply get(Get request){
        try{return perform(request);}catch(Failure e){close();throw e;}catch(RuntimeException e){close();throw new Failure(Reason.SOURCE_UNAVAILABLE);}
    }
    private Reply perform(Get r){
        if(finished||calls>=MAX_CALLS||r==null||!binding.workspaceId().equals(r.workspaceId())||!binding.projectId().equals(r.projectId())||
            !binding.connectorId().equals(r.connectorId())||!binding.credentialRef().equals(r.credentialRef())||r.uri()==null||r.endpoint()==null||
            r.timeout()==null||r.timeout().isNegative()||r.timeout().isZero()||r.timeout().compareTo(READ_TIMEOUT)>0||r.maxBytes()<1||r.maxBytes()>MAX_BYTES)
            deny();
        Endpoint endpoint=r.endpoint();String cursor=null;
        String asked=r.uri().toASCIIString(),exact=CanonryGraphConnector.exactUri(binding,providerRunId,endpoint,null).toASCIIString();
        if(!asked.equals(exact)){
            if((endpoint!=Endpoint.PAGES&&endpoint!=Endpoint.EDGES)||!asked.startsWith(exact+"&cursor="))deny();
            cursor=asked.substring((exact+"&cursor=").length());if(cursor.length()>256||!cursor.matches("[A-Za-z0-9_-]+"))deny();
            if(!asked.equals(CanonryGraphConnector.exactUri(binding,providerRunId,endpoint,cursor).toASCIIString()))deny();
        }
        switch(endpoint){
            case PROJECT->{if(last!=null)deny();}
            case CRAWL->{if(last!=Endpoint.PROJECT)deny();}
            case PAGES->{
                if((last!=Endpoint.CRAWL&&last!=Endpoint.PAGES)||pages>=MAX_BATCHES||(pages==0)!=(cursor==null)||
                    pages>0&&(pageTracker.next()==null||!pageTracker.next().equals(cursor)))deny();pages++;
            }
            case EDGES->{
                if((last!=Endpoint.PAGES&&last!=Endpoint.EDGES)||pages==0||pageTracker.next()!=null&&pages<MAX_BATCHES||edges>=MAX_BATCHES||
                    (edges==0)!=(cursor==null)||edges>0&&(edgeTracker.next()==null||!edgeTracker.next().equals(cursor)))deny();edges++;
            }
            case CRAWL_RECHECK->{if(last!=Endpoint.EDGES||edges==0||edgeTracker.next()!=null&&edges<MAX_BATCHES)deny();}
            case PROJECT_RECHECK->{if(last!=Endpoint.CRAWL_RECHECK)deny();}
        }
        if(calls==0)started=System.nanoTime();long deadline=Math.min(started+TOTAL_TIMEOUT.toNanos(),System.nanoTime()+r.timeout().toNanos());
        int cap=Math.min(r.maxBytes(),MAX_TOTAL_BYTES-bodyBytes);if(cap<1)throw new Failure(Reason.BODY_LIMIT);
        char[] key=null;calls++;last=endpoint;
        try{
            long left=deadline-System.nanoTime();if(left<1_000_000)throw new Failure(Reason.DEADLINE_EXCEEDED);
            key=secrets.resolve(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),Duration.ofNanos(left));
            bindCredential(key);
            left=deadline-System.nanoTime();if(left<1_000_000)throw new Failure(Reason.DEADLINE_EXCEEDED);
            var response=client.get(CanonryGraphPinnedHttp11.Route.valueOf(endpoint.name()),cursor,key,(int)TimeUnit.NANOSECONDS.toMillis(left),cap);
            Instant observed=Instant.now(); // trusted exact completion stamp before parser/persistence
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(response==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);byte[] body=response.body();if(body.length>cap)throw new Failure(Reason.BODY_LIMIT);bodyBytes+=body.length;
            if(response.status()==200&&!jsonMedia(response.mediaType(),response.contentEncoding()))throw new Failure(Reason.INVALID_RESPONSE);
            if(response.status()==200&&endpoint==Endpoint.PAGES)pageTracker.accept(readJson(body));
            if(response.status()==200&&endpoint==Endpoint.EDGES)edgeTracker.accept(readJson(body));
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(response.status()!=200||endpoint==Endpoint.PROJECT_RECHECK)close();
            return new Reply(response.status(),response.mediaType(),response.contentEncoding(),body,observed);
        }catch(CanonryGraphPinnedHttp11.Failure e){throw new Failure(switch(e.reason()){
            case BODY_LIMIT->Reason.BODY_LIMIT;case DEADLINE_EXCEEDED->Reason.DEADLINE_EXCEEDED;case INVALID_REQUEST->Reason.AUTH_DENIED;case UNAVAILABLE->Reason.SOURCE_UNAVAILABLE;});}
        finally{if(key!=null)Arrays.fill(key,'\0');}
    }
    private void bindCredential(char[] key){
        if(key==null||key.length<1||key.length>1024)throw new Failure(Reason.AUTH_DENIED);
        byte[] raw=new byte[key.length],fingerprint=null;
        try{
            for(int i=0;i<key.length;i++){char c=key[i];if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='-'||c=='_'||c=='.'||c=='~'||c=='+'||c=='/'||c=='='))throw new Failure(Reason.AUTH_DENIED);raw[i]=(byte)c;}
            fingerprint=MessageDigest.getInstance("SHA-256").digest(raw);
            if(credentialFingerprint==null)credentialFingerprint=fingerprint.clone();
            else if(!MessageDigest.isEqual(credentialFingerprint,fingerprint))throw new Failure(Reason.AUTH_DENIED);
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}
        finally{Arrays.fill(raw,(byte)0);if(fingerprint!=null)Arrays.fill(fingerprint,(byte)0);}
    }
    @Override public synchronized void close(){finished=true;if(credentialFingerprint!=null){Arrays.fill(credentialFingerprint,(byte)0);credentialFingerprint=null;}}
    private static void deny(){throw new Failure(Reason.SCOPE_MISMATCH);}
}

