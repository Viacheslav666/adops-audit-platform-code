package ru.adops.app.connector.crawlseo;

import ru.adops.domain.http.transport.CrawlSeoPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import static ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;

/** Trusted server transport factory for exactly one configured provider/site binding. Not a Spring bean. */
public final class CrawlSeoPinnedTransport implements ReadOnlyTransport {
    /** Server secret lookup must be scoped, deadline-bounded, local/trusted, and return a fresh owned char[]. */
    @FunctionalInterface public interface SecretProvider {
        char[] resolve(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,Duration budget);
    }
    private final Binding binding;
    private final SecretProvider secrets;
    private final CrawlSeoPinnedHttp11 client;
    private final Pattern path;
    private CrawlSeoPinnedTransport(Binding binding,SecretProvider secrets,CrawlSeoPinnedHttp11 client){
        this.binding=Objects.requireNonNull(binding);this.secrets=Objects.requireNonNull(secrets);this.client=Objects.requireNonNull(client);
        path=Pattern.compile("/api/v1/sites/"+Pattern.quote(binding.siteId())+"/crawls/([A-Za-z0-9_-]{1,128})/issues");
    }
    /** Address is a separately approved raw admin pin, NOT an arbitrary user-supplied target. */
    public static CrawlSeoPinnedTransport systemTrust(Binding binding,PublicAddress pin,SecretProvider secrets)throws GeneralSecurityException{return systemTrust(binding,pin,secrets,()->{});}
    public static CrawlSeoPinnedTransport systemTrust(Binding binding,PublicAddress pin,SecretProvider secrets,Runnable beforeDial)throws GeneralSecurityException{
        return new CrawlSeoPinnedTransport(binding,secrets,CrawlSeoPinnedHttp11.systemTrust(new CrawlSeoPinnedHttp11.Config(binding.origin(),pin,binding.siteId()),beforeDial));
    }
    @Override public Reply get(Get request){return get(request,()->{});}
    /** A server-owned per-import hook, evaluated after credential resolution at the physical socket. */
    public Reply get(Get request,Runnable beforeDial){
        if(request==null||!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||
            !binding.connectorId().equals(request.connectorId())||!binding.credentialRef().equals(request.credentialRef())||request.uri()==null||
            request.timeout()==null||request.timeout().isNegative()||request.timeout().isZero()||request.timeout().compareTo(TIMEOUT)>0||
            request.maxBytes()<1||request.maxBytes()>MAX_BYTES)throw new Failure(Reason.SCOPE_MISMATCH);
        var matcher=path.matcher(Objects.toString(request.uri().getRawPath(),""));
        if(!matcher.matches()||request.uri().getRawQuery()==null||!request.uri().getRawQuery().matches("limit=[1-9][0-9]{0,2}"))
            throw new Failure(Reason.SCOPE_MISMATCH);
        String crawl=matcher.group(1);int limit=Integer.parseInt(request.uri().getRawQuery().substring(6));
        try{if(!client.exactUri(crawl,limit).toString().equals(request.uri().toString()))throw new Failure(Reason.SCOPE_MISMATCH);}
        catch(IllegalArgumentException e){throw new Failure(Reason.SCOPE_MISMATCH);}
        long deadline=System.nanoTime()+request.timeout().toNanos();char[] key=null;
        try{
            key=secrets.resolve(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),request.timeout());
            long left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(key==null||key.length==0)throw new Failure(Reason.AUTH_DENIED);
            var reply=client.get(crawl,limit,key,(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)),request.maxBytes(),Objects.requireNonNull(beforeDial));
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            return new Reply(reply.status(),reply.mediaType(),reply.contentEncoding(),reply.body());
        }catch(Failure e){throw e;}
        catch(CrawlSeoPinnedHttp11.Failure e){throw new Failure(switch(e.reason()){
            case BODY_LIMIT->Reason.BODY_LIMIT;case DEADLINE_EXCEEDED->Reason.DEADLINE_EXCEEDED;
            case INVALID_REQUEST->Reason.AUTH_DENIED;case UNAVAILABLE->Reason.SOURCE_UNAVAILABLE;
        });}
        catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
        finally{if(key!=null)Arrays.fill(key,'\0');}
    }
}
