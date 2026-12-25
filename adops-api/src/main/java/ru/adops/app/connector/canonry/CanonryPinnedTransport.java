package ru.adops.app.connector.canonry;

import ru.adops.domain.http.transport.CanonryPinnedHttp11;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import static ru.adops.app.connector.canonry.CanonryConnector.*;

/** Single-import admin-pinned stored-read channel. Never register globally as a shared arbitrary-URI HTTP client. */
public final class CanonryPinnedTransport implements ReadOnlyTransport {
    public static final int MAX_CALLS=14;
    private static final ObjectMapper CURSOR_JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).maxStringLength(8192).maxNameLength(256).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    /** Trusted server storage; returns fresh owned char[] for exactly this project/read-only credential. */
    @FunctionalInterface public interface SecretProvider{char[] resolve(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,Duration budget);}
    @FunctionalInterface interface ReadClient{CanonryPinnedHttp11.Reply get(CanonryPinnedHttp11.Route route,String cursor,char[] key,int timeoutMs,int maxBytes);}
    private final Binding binding;private final String providerRunId;private final SecretProvider secrets;private final ReadClient client;
    private final String base;private final Set<String> pageCursors=new HashSet<>(),issueCursors=new HashSet<>();
    private long started;private int calls,bodyBytes,pages,issues;private Endpoint last;private boolean finished;private String expectedPageCursor,expectedIssueCursor;
    /** Explicit single-import binding and authorized provider pin. No default instance/bean. */
    public static CanonryPinnedTransport systemTrust(Binding binding,PublicAddress pin,String providerRunId,SecretProvider secrets)throws GeneralSecurityException{return systemTrust(binding,pin,providerRunId,secrets,()->{});}
    public static CanonryPinnedTransport systemTrust(Binding binding,PublicAddress pin,String providerRunId,SecretProvider secrets,Runnable beforeDial)throws GeneralSecurityException{
        var c=CanonryPinnedHttp11.systemTrust(new CanonryPinnedHttp11.Config(binding.origin(),pin,binding.providerProjectName(),providerRunId),beforeDial);
        return new CanonryPinnedTransport(binding,providerRunId,secrets,c::get);
    }
    // Package-private test fixture seam only. No user request can choose client implementation.
    CanonryPinnedTransport(Binding binding,String providerRunId,SecretProvider secrets,ReadClient client){
        this.binding=Objects.requireNonNull(binding);this.secrets=Objects.requireNonNull(secrets);this.client=Objects.requireNonNull(client);
        if(providerRunId==null||!providerRunId.matches("[A-Za-z0-9_-]{1,128}")||providerRunId.equalsIgnoreCase("latest"))throw new IllegalArgumentException("Explicit stored run required");
        this.providerRunId=providerRunId;this.base="/api/v1/projects/"+binding.providerProjectName();
    }
    @Override public synchronized Reply get(Get request){
        // Invariant: any rejected/ambiguous attempt closes this import permanently, never silently retries.
        try{return perform(request);}catch(Failure e){finished=true;throw e;}catch(RuntimeException e){finished=true;throw new Failure(Reason.SOURCE_UNAVAILABLE);}
    }
    private Reply perform(Get r){
        if(finished||calls>=MAX_CALLS||r==null||!binding.workspaceId().equals(r.workspaceId())||!binding.projectId().equals(r.projectId())||
            !binding.connectorId().equals(r.connectorId())||!binding.credentialRef().equals(r.credentialRef())||r.uri()==null||r.endpoint()==null||
            r.timeout()==null||r.timeout().isNegative()||r.timeout().isZero()||r.timeout().compareTo(READ_TIMEOUT)>0||r.maxBytes()<1||r.maxBytes()>MAX_BYTES)
            throw new Failure(Reason.SCOPE_MISMATCH);
        Endpoint endpoint=r.endpoint();String path=switch(endpoint){case PROJECT,PROJECT_RECHECK->base;case SCORE->base+"/agent-readiness";case CRAWL->base+"/agent-readiness/crawl";case PAGES->base+"/agent-readiness/crawl/pages";case ISSUES->base+"/agent-readiness/issues";};
        String query=switch(endpoint){case PROJECT,PROJECT_RECHECK->"";case SCORE,CRAWL->"?runId="+providerRunId;case PAGES->"?runId="+providerRunId+"&limit="+PAGE_LIMIT+"&sort=url";case ISSUES->"?runId="+providerRunId+"&limit="+ISSUE_LIMIT;};
        String cursor=null;String asked=r.uri().toASCIIString();String exact=binding.origin().resolve(path+query).toASCIIString();
        if(!asked.equals(exact)){
            if((endpoint!=Endpoint.PAGES&&endpoint!=Endpoint.ISSUES)||!asked.startsWith(exact+"&cursor="))throw new Failure(Reason.SCOPE_MISMATCH);
            cursor=asked.substring((exact+"&cursor=").length());if(cursor.length()>(endpoint==Endpoint.PAGES?256:2048)||!cursor.matches("[A-Za-z0-9_-]+"))throw new Failure(Reason.SCOPE_MISMATCH);
        }
        switch(endpoint){
            case PROJECT->{if(last!=null)deny();}
            case SCORE->{if(last!=Endpoint.PROJECT)deny();}
            case CRAWL->{if(last!=Endpoint.SCORE)deny();}
            case PAGES->{if((last!=Endpoint.CRAWL&&last!=Endpoint.PAGES)||pages>=MAX_BATCHES||(pages==0)!=(cursor==null)||(cursor!=null&&!pageCursors.add(cursor))||(pages>0&&(expectedPageCursor==null||!expectedPageCursor.equals(cursor))))deny();pages++;}
            case ISSUES->{if((last!=Endpoint.CRAWL&&last!=Endpoint.PAGES&&last!=Endpoint.ISSUES)||issues>=MAX_BATCHES||(issues==0)!=(cursor==null)||(cursor!=null&&!issueCursors.add(cursor))||(issues>0&&(expectedIssueCursor==null||!expectedIssueCursor.equals(cursor)))||(last==Endpoint.PAGES&&expectedPageCursor!=null&&pages<MAX_BATCHES))deny();issues++;}
            case PROJECT_RECHECK->{if((last!=Endpoint.CRAWL&&last!=Endpoint.PAGES&&last!=Endpoint.ISSUES)||(last==Endpoint.PAGES&&expectedPageCursor!=null&&pages<MAX_BATCHES)||(last==Endpoint.ISSUES&&expectedIssueCursor!=null&&issues<MAX_BATCHES))deny();}
        }
        if(calls==0)started=System.nanoTime();long deadline=Math.min(started+TOTAL_TIMEOUT.toNanos(),System.nanoTime()+r.timeout().toNanos());
        int cap=Math.min(r.maxBytes(),MAX_TOTAL_BYTES-bodyBytes);if(cap<1)throw new Failure(Reason.BODY_LIMIT);
        char[] key=null;calls++;last=endpoint;
        try{
            long left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            key=secrets.resolve(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),Duration.ofNanos(left));
            left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);if(key==null||key.length==0)throw new Failure(Reason.AUTH_DENIED);
            var response=client.get(CanonryPinnedHttp11.Route.valueOf(endpoint.name()),cursor,key,(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)),cap);
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(response==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);byte[] body=response.body();if(body.length>cap)throw new Failure(Reason.BODY_LIMIT);bodyBytes+=body.length;
            if(response.status()==200&&(response.mediaType()==null||!response.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||(response.contentEncoding()!=null&&!response.contentEncoding().equalsIgnoreCase("identity"))))throw new Failure(Reason.INVALID_RESPONSE);
            if(response.status()==200&&endpoint==Endpoint.PAGES)expectedPageCursor=nextCursor(body,256);
            if(response.status()==200&&endpoint==Endpoint.ISSUES)expectedIssueCursor=nextCursor(body,2048);
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(response.status()!=200||endpoint==Endpoint.PROJECT_RECHECK)finished=true;
            return new Reply(response.status(),response.mediaType(),response.contentEncoding(),body);
        }catch(CanonryPinnedHttp11.Failure e){throw new Failure(switch(e.reason()){
            case BODY_LIMIT->Reason.BODY_LIMIT;case DEADLINE_EXCEEDED->Reason.DEADLINE_EXCEEDED;case INVALID_REQUEST->Reason.AUTH_DENIED;case UNAVAILABLE->Reason.SOURCE_UNAVAILABLE;});}
        finally{if(key!=null)Arrays.fill(key,'\0');}
    }
    private static String nextCursor(byte[] body,int cap){
        try{var n=CURSOR_JSON.readTree(body);if(n==null||!n.isObject()||!n.has("nextCursor"))throw new Failure(Reason.INVALID_RESPONSE);
            var v=n.get("nextCursor");if(v.isNull())return null;
            if(!v.isTextual()||v.textValue().length()>cap||!v.textValue().matches("[A-Za-z0-9_-]+"))throw new Failure(Reason.INVALID_RESPONSE);return v.textValue();
        }catch(Failure e){throw e;}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
    }
    private static void deny(){throw new Failure(Reason.SCOPE_MISMATCH);}
}
