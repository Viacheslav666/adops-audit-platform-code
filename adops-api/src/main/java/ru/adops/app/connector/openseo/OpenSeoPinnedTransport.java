package ru.adops.app.connector.openseo;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import ru.adops.domain.http.transport.OpenSeoPinnedHttp11;
import ru.adops.domain.http.transport.PublicAddress;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static ru.adops.app.connector.openseo.OpenSeoConnector.*;

/** One authenticated hosted API-key import. No generic MCP dispatcher, default bean, or session fallback. */
public final class OpenSeoPinnedTransport implements ReadOnlyMcpTransport,AutoCloseable {
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).maxStringLength(40_001).maxNameLength(256).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    @FunctionalInterface public interface SecretProvider { char[] resolve(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,Duration budget); }
    @FunctionalInterface interface ReadClient { OpenSeoPinnedHttp11.Reply post(OpenSeoPinnedHttp11.Route phase,int ordinal,Integer page,char[] key,int timeoutMs,int maxBytes); }
    private final Binding binding;private final String auditId;private final SecretProvider secrets;private final ReadClient client;private final Clock clock;
    private byte[] keyDigest;private int calls,bytes,pages,issues;private long started;private Phase last;private boolean finished,running,pageDone,issueDone;private Long pageTotal,issueTotal;
    public static OpenSeoPinnedTransport systemTrust(Binding binding,PublicAddress pin,String explicitAuditId,SecretProvider secrets,Clock clock)throws GeneralSecurityException{return systemTrust(binding,pin,explicitAuditId,secrets,clock,()->{});}
    public static OpenSeoPinnedTransport systemTrust(Binding binding,PublicAddress pin,String explicitAuditId,SecretProvider secrets,Clock clock,Runnable beforeDial)throws GeneralSecurityException{
        var c=OpenSeoPinnedHttp11.systemTrust(new OpenSeoPinnedHttp11.Config(binding.mcpOrigin(),pin,binding.providerProjectId(),explicitAuditId),beforeDial);
        return new OpenSeoPinnedTransport(binding,explicitAuditId,secrets,c::post,clock);
    }
    OpenSeoPinnedTransport(Binding binding,String auditId,SecretProvider secrets,ReadClient client,Clock clock){
        this.binding=Objects.requireNonNull(binding);this.secrets=Objects.requireNonNull(secrets);this.client=Objects.requireNonNull(client);this.clock=Objects.requireNonNull(clock);
        if(auditId==null||!auditId.matches("[A-Za-z0-9_-]{1,128}")||auditId.equalsIgnoreCase("latest"))throw new IllegalArgumentException("Explicit audit required");this.auditId=auditId;
    }
    @Override public synchronized Reply call(Call r){
        try{return perform(r);}catch(Failure e){close();throw e;}catch(RuntimeException e){close();throw new Failure(Reason.SOURCE_UNAVAILABLE);}
    }
    private Reply perform(Call r){
        if(finished||calls>=MAX_CALLS||r==null||!binding.workspaceId().equals(r.workspaceId())||!binding.projectId().equals(r.projectId())||!binding.connectorId().equals(r.connectorId())||
            !binding.credentialRef().equals(r.credentialRef())||!binding.providerProjectId().equals(r.providerProjectId())||!binding.mcpOrigin().resolve("/mcp").equals(r.endpoint())||
            r.phase()==null||r.ordinal()!=calls+1||r.timeout()==null||r.timeout().isNegative()||r.timeout().isZero()||r.timeout().compareTo(READ_TIMEOUT)>0||r.maxBytes()<1||r.maxBytes()>MAX_BYTES)deny();
        Tool tool=switch(r.phase()){case LIST,RECHECK->Tool.LIST_SITE_AUDITS;case PAGES->Tool.GET_AUDIT_PAGES;case ISSUES->Tool.GET_AUDIT_ISSUES;};
        String expectedAudit=tool==Tool.LIST_SITE_AUDITS?null:auditId;
        if(tool!=r.tool()||!Objects.equals(expectedAudit,r.providerAuditId())||!Arrays.equals(canonicalRequest(tool,binding.providerProjectId(),expectedAudit,r.ordinal(),r.page(),r.limit()),r.requestBytes()))deny();
        switch(r.phase()){
            case LIST->{if(last!=null)deny();}
            case PAGES->{if(running||(last!=Phase.LIST&&last!=Phase.PAGES)||pageDone||pages>=MAX_BATCHES||r.page()!=pages+1)deny();pages++;}
            case ISSUES->{if(running||(last!=Phase.PAGES&&last!=Phase.ISSUES)||!pageDone||issueDone||issues>=MAX_BATCHES||r.page()!=issues+1)deny();issues++;}
            case RECHECK->{if(!(last==Phase.LIST&&running)&&!(last==Phase.ISSUES&&issueDone))deny();}
        }
        if(calls==0)started=System.nanoTime();long deadline=Math.min(started+TOTAL_TIMEOUT.toNanos(),System.nanoTime()+r.timeout().toNanos());
        int cap=Math.min(r.maxBytes(),MAX_TOTAL_BYTES-bytes);if(cap<1)throw new Failure(Reason.BODY_LIMIT);
        char[] key=null;calls++;last=r.phase();
        try{
            long left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            key=secrets.resolve(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),Duration.ofNanos(left));
            left=deadline-System.nanoTime();if(left<=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            verifyKey(key);
            var rsp=client.post(OpenSeoPinnedHttp11.Route.valueOf(r.phase().name()),r.ordinal(),r.page(),key,(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)),cap);
            Instant fetchedAt=clock.instant();if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(rsp==null)throw new Failure(Reason.SOURCE_UNAVAILABLE);byte[] raw=rsp.body();if(raw.length>cap)throw new Failure(Reason.BODY_LIMIT);bytes+=raw.length;
            if(rsp.status()==200)advance(r,raw,rsp);else close();
            if(System.nanoTime()-deadline>=0)throw new Failure(Reason.DEADLINE_EXCEEDED);
            if(last==Phase.RECHECK)close();
            return new Reply(rsp.status(),rsp.mediaType(),rsp.contentEncoding(),raw,fetchedAt);
        }catch(OpenSeoPinnedHttp11.Failure e){throw new Failure(switch(e.reason()){case BODY_LIMIT->Reason.BODY_LIMIT;case DEADLINE_EXCEEDED->Reason.DEADLINE_EXCEEDED;case INVALID_REQUEST->Reason.AUTH_DENIED;case UNAVAILABLE->Reason.SOURCE_UNAVAILABLE;});}
        finally{if(key!=null)Arrays.fill(key,'\0');}
    }
    private void advance(Call r,byte[] raw,OpenSeoPinnedHttp11.Reply rsp){
        if(rsp.mediaType()==null||!rsp.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||(rsp.contentEncoding()!=null&&!rsp.contentEncoding().equalsIgnoreCase("identity")))invalid();
        try{
            JsonNode env=JSON.readTree(raw);if(!env.isObject()||!"2.0".equals(env.path("jsonrpc").asText())||!env.path("id").isIntegralNumber()||!env.path("id").canConvertToInt()||env.path("id").asInt()!=r.ordinal())invalid();
            if(env.has("error"))throw new Failure(Reason.MCP_ERROR);var result=env.path("result");if(result.has("isError")&&(!result.path("isError").isBoolean()||result.path("isError").booleanValue()))throw new Failure(Reason.MCP_ERROR);
            var payload=result.path("structuredContent");var meta=payload.path("meta");if(!binding.providerProjectId().equals(meta.path("projectId").asText())||
                !binding.dashboardOrigin().resolve("/p/"+binding.providerProjectId()+"/audit"+(r.providerAuditId()==null?"":"?auditId="+auditId)).toString().equals(meta.path("url").asText()))deny();
            if(r.phase()==Phase.LIST||r.phase()==Phase.RECHECK){
                var audits=payload.path("audits");if(!audits.isArray()||audits.size()>MAX_AUDITS)invalid();JsonNode match=null;Set<String> ids=new HashSet<>();
                for(var row:audits){String id=row.path("id").asText();if(!id.matches("[A-Za-z0-9_-]{1,128}")||!ids.add(id))invalid();if(auditId.equals(id))match=row;}
                if(match==null)throw new Failure(Reason.NOT_FOUND);
                var start=java.net.URI.create(match.path("startUrl").asText());if(!binding.expectedDomain().equalsIgnoreCase(start.getHost())||start.getRawUserInfo()!=null||!("https".equals(start.getScheme())&&(start.getPort()==-1||start.getPort()==443)||"http".equals(start.getScheme())&&(start.getPort()==-1||start.getPort()==80)))deny();
                String status=match.path("status").asText();if(!Set.of("running","completed","failed","refused").contains(status))invalid();running=status.equals("running");
            }else{
                boolean isPage=r.phase()==Phase.PAGES;var t=payload.path("total");var p=payload.path("page");var rows=payload.path(isPage?"pages":"issues");int index=r.page();
                if(!t.isIntegralNumber()||!t.canConvertToLong()||t.longValue()<0||!p.isIntegralNumber()||!p.canConvertToInt()||p.intValue()!=index||!rows.isArray())invalid();
                long total=t.longValue(),offset=(long)(index-1)*LIMIT;Long previous=isPage?pageTotal:issueTotal;
                if(previous!=null&&previous!=total||offset>total||rows.size()!=Math.min(LIMIT,total-offset))throw new Failure(Reason.INCONSISTENT_PAGINATION);
                boolean done=index==MAX_BATCHES||offset+rows.size()==total;
                if(isPage){pageTotal=total;pageDone=done;}else{issueTotal=total;issueDone=done;}
            }
        }catch(Failure e){throw e;}catch(Exception e){invalid();}
    }
    @Override public synchronized void close(){finished=true;if(keyDigest!=null){Arrays.fill(keyDigest,(byte)0);keyDigest=null;}}
    private void verifyKey(char[] key){
        if(key==null||key.length<6||key.length>1024||key[0]!='o'||key[1]!='s'||key[2]!='e'||key[3]!='o'||key[4]!='_')throw new Failure(Reason.AUTH_DENIED);
        byte[] raw=new byte[key.length];byte[] digest=null;
        try{
            for(int i=0;i<key.length;i++){char c=key[i];if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='-'||c=='_'))throw new Failure(Reason.AUTH_DENIED);raw[i]=(byte)c;}
            digest=MessageDigest.getInstance("SHA-256").digest(raw);if(keyDigest==null){keyDigest=digest;digest=null;}else if(!MessageDigest.isEqual(keyDigest,digest))throw new Failure(Reason.AUTH_DENIED);
        }catch(NoSuchAlgorithmException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}finally{Arrays.fill(raw,(byte)0);if(digest!=null)Arrays.fill(digest,(byte)0);}
    }
    private static void deny(){throw new Failure(Reason.SCOPE_MISMATCH);}
    private static void invalid(){throw new Failure(Reason.INVALID_RESPONSE);}
}
