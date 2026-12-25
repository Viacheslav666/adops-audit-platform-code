package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import ru.adops.app.connector.gsc.*;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;
import ru.adops.app.connector.gsc.GscOAuthSafety.Secret;
import ru.adops.app.connector.gsc.GscOAuthSafety.SecretContext;
import ru.adops.app.connector.gsc.GscOAuthSafety.Purpose;
import ru.adops.app.connector.gsc.GscOAuthSafety.TokenMaterial;
import ru.adops.app.connector.gsc.GscOAuthSafety.Envelope;
import ru.adops.app.connector.gsc.GscOAuthSafety.Exchange;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.function.LongSupplier;
import java.nio.charset.StandardCharsets;
import static ru.adops.app.GscReadModels.*;

/**
 * Explicit local fixture runner only. Not a Spring bean, scheduler or HTTP handler.
 * Construct in a separate disposable lab worker role/datasource, never with the API repository.
 * Every reserved intent has a one-use durable pre-connect fence. No retry or requeue.
 */
final class GscReadWorker {
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(8192)
            .maxNameLength(256).maxNumberLength(64).maxDocumentLength(1048576).maxTokenCount(50_000).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final Set<String> REASONS=Set.of("USER_CANCELLED","GRANT_REVOKED","GRANT_EXPIRED","GRANT_STALE","GRANT_REAUTH_REQUIRED",
        "OWNER_STALE","READ_DESCRIPTOR_STALE","QUEUE_EXPIRED","LEASE_EXPIRED_BEFORE_DISPATCH","DISPATCH_NOT_STARTED","REFRESH_UNKNOWN_OUTCOME",
        "REFRESH_INVALID_GRANT","REFRESH_INVALID_RESPONSE","REFRESH_SCOPE_DENIED","REFRESH_CRYPTO_REJECTED","TOKEN_LIFETIME_INSUFFICIENT",
        "PROPERTY_MISMATCH","PROPERTY_DENIED","PERMISSION_CHANGED","AUTH_OR_QUOTA_DENIED","HTTP_401","QUOTA_LIMIT","HTTP_429",
        "REDIRECT_DENIED","PROVIDER_ERROR","INVALID_RESPONSE","BODY_LIMIT","DEADLINE","READ_UNKNOWN_OUTCOME","INTERNAL_ERROR");
    private final GscReadFixtureGate gate;
    private final GscReadRepository.Worker db;
    private final Clock clock;
    private final LongSupplier nanos;
    GscReadWorker(GscReadFixtureGate gate,GscReadRepository.Worker db){this(gate,db,Clock.systemUTC(),System::nanoTime);}
    GscReadWorker(GscReadFixtureGate gate,GscReadRepository.Worker db,Clock clock,LongSupplier nanos){
        this.gate=Objects.requireNonNull(gate);this.db=Objects.requireNonNull(db);this.clock=Objects.requireNonNull(clock);this.nanos=Objects.requireNonNull(nanos);
    }
    /** Returns whether one job was claimed, not whether it succeeded. Inspect durable history for outcome. */
    boolean runOnce(WorkerBinding bound){
        var config=gate.workerConfig(bound);db.verify(bound);db.reap(bound);
        var claimed=db.claim(bound,config.propertyId());
        if(claimed.isEmpty())return false;
        Claim claim=claimed.get();Run run=null;
        try{
            if(!claim.workspaceId().equals(bound.workspaceId())||!claim.projectId().equals(bound.projectId()))throw stop("READ_DESCRIPTOR_STALE",false);
            run=new Run(claim,bound,config);
            run.execute();
        }catch(RuntimeException failure){
            String reason=run==null?reason(failure):run.failureReason(failure);
            boolean unknown=run==null?unknown(failure):run.failureUnknown(failure);
            // No second attempt; failure/reauth derived from durable markers under the same exact lease.
            // If already cancelled/revoked/expired, no stale write. If DB unavailable, lease reaper closes.
            try{db.fail(claim,unknown?"UNKNOWN_OUTCOME":"FAILED",reason);}catch(RuntimeException ignored){}
        }
        return true;
    }
    private final class Run {
        final Claim claim;final WorkerBinding bound;final GscOAuthFixtureGate.Configuration config;final FrozenPlan plan;
        final Binding binding;final List<Request> requests;final long startedNanos,totalNanos;
        Instant hardDeadline,lastFetched;int totalBytes,position;Pending pending;Stop selectedFailure;
        Run(Claim claim,WorkerBinding bound,GscOAuthFixtureGate.Configuration config){
            this.claim=claim;this.bound=bound;this.config=config;plan=claim.plan();
            hardDeadline=earlier(claim.deadline(),claim.startedAt().plusSeconds(120));
            Instant now=clock.instant();startedNanos=nanos.getAsLong();
            if(!hardDeadline.isAfter(now)||now.isBefore(claim.startedAt()))throw stop("DEADLINE",false);
            totalNanos=Duration.between(now,hardDeadline).toNanos();
            requireCurrent();
            List<String> urls=claim.scopeUrls();var ins=selected(plan.inspectionTargets(),urls,20);var details=selected(plan.sitemapDetailTargets(),urls,5);
            binding=new Binding(claim.workspaceId(),claim.projectId(),plan.configVersionId(),plan.scopeVersionId(),config.expectedDomain(),config.propertyId(),urls,ins,plan.includeSitemapList(),details);
            requests=GscIndexSitemapsFixtureProvider.exactPlan(binding);
            if(!plan.approvedInventorySha256().equals(GscIndexSitemapsFixtureProvider.inventoryDigest(binding))||
                !plan.selectionSha256().equals(GscIndexSitemapsFixtureProvider.selectionDigest(binding)))throw stop("READ_DESCRIPTOR_STALE",false);
            var expected=JSON.createArrayNode();int p=0,i=0,d=0;
            for(var q:requests){
                var row=expected.addObject();row.put("position",++p);row.put("endpoint",q.endpoint().name());row.put("method",q.method().name());row.put("requestSha256",GscIndexSitemapsConnector.requestDigest(q));
                switch(q.endpoint()){
                    case INSPECT->row.put("selectedUrlSha256",GscIndexSitemapsConnector.sha(ins.get(i++)));
                    case SITEMAP_GET->row.put("selectedUrlSha256",GscIndexSitemapsConnector.sha(details.get(d++)));
                    default->row.putNull("selectedUrlSha256");
                }
            }
            if(requests.size()<3||requests.size()>28||!expected.equals(plan.requests()))throw stop("READ_DESCRIPTOR_STALE",false);
        }
        void requireCurrent(){
            var ready=gate.ready(claim.workspaceId(),claim.projectId(),plan.configVersionId(),plan.scopeVersionId(),
                plan.scopeSha256(),config.expectedDomain(),claim.scopeUrls()).orElseThrow(()->stop("READ_DESCRIPTOR_STALE",false));
            Grant g=plan.grant();
            if(!plan.workspaceId().equals(claim.workspaceId())||!plan.projectId().equals(claim.projectId())||
                !ready.readBindingRevision().equals(plan.readBindingRevision())||!ready.readBindingRevision().equals(bound.readBindingRevision())||
                !ready.grantBindingRevision().equals(bound.grantBindingRevision())||!ready.grantBindingRevision().equals(g.descriptorSha256())||
                !ready.clientIdSha256().equals(bound.clientIdSha256())||!ready.clientIdSha256().equals(plan.clientIdSha256())||
                !config.propertySha256().equals(bound.propertySha256())||!config.propertySha256().equals(g.propertySha256())||
                !config.propertyType().equals(plan.propertyType())||!g.configVersionId().equals(plan.configVersionId())||
                !g.scopeVersionId().equals(plan.scopeVersionId())||!db.active(claim))throw stop("GRANT_STALE",false);
            remaining();
        }
        long remaining(){
            long elapsed=nanos.getAsLong()-startedNanos;
            long wall=Duration.between(clock.instant(),hardDeadline).toNanos();
            long left=Math.min(totalNanos-elapsed,wall);
            if(elapsed<0||left<=0)throw stop("DEADLINE",false);
            return left;
        }
        GscIndexSitemapsFixtureProvider.CallBudget budget(int desired,Duration timeout){
            int size=Math.min(desired,4_194_304-totalBytes);if(size<1)throw stop("BODY_LIMIT",false);
            return new GscIndexSitemapsFixtureProvider.CallBudget(size,Duration.ofNanos(Math.min(timeout.toNanos(),Math.min(10_000_000_000L,remaining()))));
        }
        void execute(){
            requireCurrent();
            byte[] key=null,body=null;
            Intent refresh=null;Fence fence=null;GscIndexSitemapsFixtureProvider.RefreshReply reply=null;
            TokenMaterial tokens=null;boolean committed=false,completionAttempted=false;
            try(var transport=gate.provider().open(binding,requests)){
                requireCurrent();
                refresh=db.reserve(claim,0,"REFRESH",refreshDigest(claim));
                if(refresh.position()!=0)throw stop("INTERNAL_ERROR",false);
                RefreshSecret secret=db.secret(claim,refresh);
                if(!config.keyId().equals(secret.keyId())||claim.secretVersion()!=secret.version())throw stop("REFRESH_CRYPTO_REJECTED",false);
                var b=new GscOAuthSafety.Binding(claim.workspaceId(),claim.projectId(),plan.grant().id(),plan.configVersionId(),plan.scopeVersionId(),
                    plan.grant().propertySha256(),plan.grant().descriptorSha256());
                key=gate.encryptionKey();
                try(var raw=GscOAuthSafety.open(new SecretContext(b,Purpose.GRANT_REFRESH,secret.keyId(),secret.version()),key,secret.envelope())){
                    var cap=budget(16_384,Duration.ofSeconds(10));fence=new Fence(refresh);
                    Instant sent=clock.instant();long callStart=nanos.getAsLong();
                    reply=transport.refresh(raw,cap,fence::connect);
                    fence.requireConnected();if(reply==null)throw stop("REFRESH_UNKNOWN_OUTCOME",true);
                    body=reply.body();checkResponse(reply.status(),body.length,reply.receivedAt(),sent,callStart,cap);
                    totalBytes+=body.length;lastFetched=reply.receivedAt();
                    if(reply.status()!=200)throw stop(refreshError(body,reply.status()),false);
                    tokens=GscOAuthSafety.parseTokenResponse(body,Exchange.REFRESH,sent);
                    tokens.requireLifetime(clock.instant(),hardDeadline);
                    Envelope rotated=null;long after=secret.version();Instant shorten=null;
                    if(tokens.refresh().isPresent()){
                        after=Math.addExact(secret.version(),1);
                        rotated=GscOAuthSafety.seal(new SecretContext(b,Purpose.GRANT_REFRESH,secret.keyId(),after),key,tokens.refresh().orElseThrow());
                        if(tokens.refreshExpiresAt().isPresent()){
                            shorten=earlier(plan.grant().effectiveExpiresAt(),tokens.refreshExpiresAt().get()).truncatedTo(ChronoUnit.MICROS);
                            if(!shorten.isAfter(clock.instant()))throw stop("REFRESH_INVALID_RESPONSE",false);
                        }
                    }
                    requireCurrent();
                    completionAttempted=true;
                    db.completeRefresh(claim,refresh,new RefreshCompletion(reply.status(),body.length,reply.receivedAt(),
                        rotated==null?"VALID_UNCHANGED":"VALID_ROTATED",secret.version(),after,rotated,shorten));
                    committed=true;
                    if(shorten!=null)hardDeadline=earlier(hardDeadline,shorten);
                }catch(RuntimeException e){
                    String why=fence!=null&&fence.rejection!=null?fence.rejection.reason:refreshReason(e,fence);
                    boolean uncertain=fence!=null&&fence.rejection!=null?fence.rejection.unknown:refreshUnknown(e,fence,reply,completionAttempted);
                    if(reply!=null&&fence!=null&&fence.connected&&body!=null&&!completionAttempted&&!committed&&
                        body.length<=16_384&&reply.status()>=100&&reply.status()<=599){
                        // Known safe response metadata, no token-derived digest. Failure cannot authorize reads.
                        try{requireCurrent();db.completeRefresh(claim,refresh,new RefreshCompletion(reply.status(),body.length,reply.receivedAt(),
                            why,claim.secretVersion(),null,null,null));}catch(RuntimeException ignored){}
                    }
                    selectedFailure=stop(why,uncertain);throw selectedFailure;
                }finally{
                    wipe(key);key=null;wipe(body);body=null;if(reply!=null){reply.close();reply=null;}
                }
                if(!committed||tokens==null)throw stop("REFRESH_UNKNOWN_OUTCOME",true);
                final Secret access=tokens.access();
                Receipt receipt;
                try{
                    receipt=new GscIndexSitemapsConnector(binding,q->read(transport,access,q),clock,nanos).importExisting();
                    flushValid();
                    if(position!=requests.size()||receipt.sources().size()!=requests.size()||!receipt.permissionLevel().name().equals(plan.grant().permissionLevel())||
                        !receipt.approvedInventorySha256().equals(plan.approvedInventorySha256())||!receipt.selectionSha256().equals(plan.selectionSha256()))
                        throw stop("INVALID_RESPONSE",false);
                    requireCurrent();db.finish(claim,JSON.valueToTree(receipt));
                }catch(RuntimeException e){
                    if(pending!=null){String why=failureReason(e);try{recordPending(why);}catch(RuntimeException ignored){}}
                    throw e;
                }
            }finally{
                wipe(key);wipe(body);if(reply!=null)reply.close();if(tokens!=null)tokens.close();
            }
        }
        Response read(GscIndexSitemapsFixtureProvider.Session transport,Secret access,Request q){
            Fence fence=null;Response response=null;byte[] raw=null;
            try{
                flushValid();requireCurrent();
                if(position>=requests.size())throw stop("INVALID_RESPONSE",false);
                Request exact=requests.get(position);String digest=GscIndexSitemapsConnector.requestDigest(q);
                if(!GscIndexSitemapsFixtureProvider.sameLogicalRequest(exact,q))throw stop("READ_DESCRIPTOR_STALE",false);
                int next=position+1;Intent intent=db.reserve(claim,next,q.endpoint().name(),digest);
                if(intent.position()!=next)throw stop("INTERNAL_ERROR",false);
                var cap=budget(Math.min(q.maxResponseBytes(),1_048_576),q.timeout());fence=new Fence(intent);
                Instant sent=clock.instant();long callStart=nanos.getAsLong();
                response=transport.read(q,access,cap,fence::connect);fence.requireConnected();
                if(response==null)throw stop("READ_UNKNOWN_OUTCOME",true);
                raw=response.body();checkResponse(response.status(),raw.length,response.receivedAt(),sent,callStart,cap);
                totalBytes+=raw.length;lastFetched=response.receivedAt();position=next;
                pending=new Pending(intent,response.status(),raw.length,GscIndexSitemapsConnector.sha(raw),response.receivedAt(),null);
                if(response.status()!=200)throw stop(httpReason(response.status()),false);
                if(response.contentType()==null||response.contentType().length()>128||!response.contentType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?"))
                    throw stop("INVALID_RESPONSE",false);
                if(q.endpoint()==Endpoint.PROPERTY||q.endpoint()==Endpoint.PROPERTY_RECHECK){
                    String permission=propertyPermission(raw,config.propertyId());
                    pending=new Pending(intent,response.status(),raw.length,pending.sha,response.receivedAt(),permission);
                    if(!permission.equals(plan.grant().permissionLevel()))throw stop("PERMISSION_CHANGED",false);
                }
                // Do not commit VALID until the pure normalizer has accepted this response.
                // Its next exchange call is proof the prior response normalized successfully.
                return response;
            }catch(RuntimeException e){
                String why=fence!=null&&fence.rejection!=null?fence.rejection.reason:reason(e);
                boolean uncertain=fence!=null&&fence.rejection!=null?fence.rejection.unknown:unknown(e);
                if(fence!=null&&fence.rejection==null&&fence.connected&&response==null&&!(e instanceof Stop)){
                    why=e instanceof Failure f&&f.reason()==Reason.LIMIT?"BODY_LIMIT":"READ_UNKNOWN_OUTCOME";uncertain=true;
                }
                if(pending!=null){try{recordPending(why);}catch(RuntimeException ignored){}}
                selectedFailure=stop(why,uncertain);throw new Failure(mapFailure(why));
            }finally{wipe(raw);}
        }
        void flushValid(){if(pending!=null)recordPending("VALID");}
        void recordPending(String outcome){
            Pending p=pending;pending=null;
            requireCurrent();db.completeRead(claim,p.intent,new ReadCompletion(p.status,p.bytes,p.sha,p.at,outcome,p.permission));
        }
        void checkResponse(int status,int bytes,Instant at,Instant sent,long before,GscIndexSitemapsFixtureProvider.CallBudget cap){
            if(status<100||status>599||at==null||at.isBefore(sent.truncatedTo(ChronoUnit.MICROS))||at.isAfter(clock.instant())||
                lastFetched!=null&&at.isBefore(lastFetched))throw stop("INVALID_RESPONSE",false);
            if(bytes<0||bytes>cap.maxResponseBytes())throw stop("BODY_LIMIT",false);
            long elapsed=nanos.getAsLong()-before;if(elapsed<0||elapsed>=cap.timeout().toNanos())throw stop("DEADLINE",true);
            remaining();requireCurrent();
        }
        private final class Fence {
            final Intent intent;final AtomicBoolean entered=new AtomicBoolean(),violated=new AtomicBoolean();volatile boolean connected;volatile Stop rejection;
            Fence(Intent intent){this.intent=intent;}
            void connect(){
                if(!entered.compareAndSet(false,true)){violated.set(true);rejection=stop(intent.position()==0?"REFRESH_UNKNOWN_OUTCOME":"READ_UNKNOWN_OUTCOME",true);throw rejection;}
                try{requireCurrent();db.preDial(claim,intent);connected=true;}
                catch(RuntimeException denied){String code=reason(denied);rejection=stop("INTERNAL_ERROR".equals(code)?"DISPATCH_NOT_STARTED":code,false);throw rejection;}
            }
            void requireConnected(){if(violated.get())throw stop(intent.position()==0?"REFRESH_UNKNOWN_OUTCOME":"READ_UNKNOWN_OUTCOME",true);if(rejection!=null)throw rejection;if(!connected)throw stop("DISPATCH_NOT_STARTED",false);}
        }
        String failureReason(RuntimeException e){return selectedFailure==null?reason(e):selectedFailure.reason;}
        boolean failureUnknown(RuntimeException e){return selectedFailure==null?unknown(e):selectedFailure.unknown;}
    }
    private record Pending(Intent intent,int status,int bytes,String sha,Instant at,String permission){}
    private static String refreshDigest(Claim c){
        return GscReadFixtureGate.recordsDigest(List.of("gsc-s3j-fixture-refresh-v1",c.workspaceId().toString(),c.projectId().toString(),c.jobId().toString(),c.leaseId().toString(),
            c.plan().grant().id().toString(),Long.toString(c.plan().grant().generation()),c.plan().readBindingRevision(),Long.toString(c.secretVersion())));
    }
    private static List<String> selected(JsonNode rows,List<String> scope,int max){
        if(!rows.isArray()||rows.size()>max||scope.isEmpty()||scope.size()>100||!scope.equals(scope.stream().distinct().sorted().toList()))throw stop("READ_DESCRIPTOR_STALE",false);
        var result=new ArrayList<String>();int last=0;
        for(var row:rows){if(!row.isObject()||row.size()!=2||!row.path("scopeOrdinal").isIntegralNumber()||!row.path("scopeOrdinal").canConvertToInt())throw stop("READ_DESCRIPTOR_STALE",false);
            int i=row.path("scopeOrdinal").intValue();if(i<=last||i>scope.size())throw stop("READ_DESCRIPTOR_STALE",false);last=i;
            String value=scope.get(i-1);if(!GscIndexSitemapsConnector.sha(value).equals(row.path("urlSha256").textValue()))throw stop("READ_DESCRIPTOR_STALE",false);result.add(value);}
        return List.copyOf(result);
    }
    private static JsonNode strictJson(byte[] raw){
        try{
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(utf8.startsWith("\uFEFF"))throw stop("INVALID_RESPONSE",false);
            JsonNode n=JSON.readTree(utf8);if(n==null||!n.isObject())throw stop("INVALID_RESPONSE",false);return n;
        }catch(java.io.IOException e){throw stop("INVALID_RESPONSE",false);}
    }
    private static String propertyPermission(byte[] raw,String exact){
        JsonNode n=strictJson(raw);
        if(n.size()!=2||!n.path("siteUrl").isTextual()||!n.has("permissionLevel"))throw stop("INVALID_RESPONSE",false);
        if(!exact.equals(n.path("siteUrl").textValue()))throw stop("PROPERTY_MISMATCH",false);
        if(!n.path("permissionLevel").isTextual())throw stop("PROPERTY_DENIED",false);
        return switch(n.path("permissionLevel").textValue()){
            case "siteOwner"->"SITE_OWNER";case "siteFullUser"->"SITE_FULL_USER";case "siteRestrictedUser"->"SITE_RESTRICTED_USER";default->throw stop("PROPERTY_DENIED",false);
        };
    }
    private static String refreshError(byte[] raw,int status){
        if(status==400||status==401){
            try{if("invalid_grant".equals(strictJson(raw).path("error").textValue()))return "REFRESH_INVALID_GRANT";}catch(RuntimeException ignored){}
        }
        return "REFRESH_INVALID_RESPONSE";
    }
    private static String httpReason(int status){
        return switch(status){case 401->"HTTP_401";case 403->"AUTH_OR_QUOTA_DENIED";case 429->"HTTP_429";default->status>=300&&status<400?"REDIRECT_DENIED":"PROVIDER_ERROR";};
    }
    private static String refreshReason(RuntimeException e,Run.Fence fence){
        if(e instanceof GscOAuthSafety.Rejected r)return switch(r.reason()){
            case SCOPE_DENIED->"REFRESH_SCOPE_DENIED";case TOKEN_EXPIRED->"TOKEN_LIFETIME_INSUFFICIENT";case CRYPTO_REJECTED->"REFRESH_CRYPTO_REJECTED";
            default->"REFRESH_INVALID_RESPONSE";
        };
        if(e instanceof Stop s)return "INVALID_RESPONSE".equals(s.reason)?"REFRESH_INVALID_RESPONSE":s.reason;
        if(e instanceof GscReadRepository.Problem p&&REASONS.contains(p.code()))return p.code();
        if(e instanceof Failure f&&f.reason()==Reason.LIMIT)return "BODY_LIMIT";
        return fence!=null&&fence.connected?"REFRESH_UNKNOWN_OUTCOME":"DISPATCH_NOT_STARTED";
    }
    private static boolean refreshUnknown(RuntimeException e,Run.Fence fence,GscIndexSitemapsFixtureProvider.RefreshReply reply,boolean completionAttempted){
        return completionAttempted||unknown(e)||fence!=null&&fence.connected&&reply==null;
    }
    private static String reason(RuntimeException e){
        if(e instanceof Stop s)return s.reason;
        if(e instanceof GscReadRepository.Problem p&&REASONS.contains(p.code()))return p.code();
        if(e instanceof Failure f)return switch(f.reason()){
            case SCOPE_MISMATCH->"READ_DESCRIPTOR_STALE";case PROPERTY_MISMATCH->"PROPERTY_MISMATCH";case PERMISSION_DENIED->"PROPERTY_DENIED";
            case PERMISSION_CHANGED->"PERMISSION_CHANGED";case AUTH_OR_QUOTA_DENIED->"AUTH_OR_QUOTA_DENIED";case QUOTA->"QUOTA_LIMIT";
            case REDIRECT_DENIED->"REDIRECT_DENIED";case PROVIDER_ERROR->"PROVIDER_ERROR";case UNKNOWN_OUTCOME->"READ_UNKNOWN_OUTCOME";
            case INVALID_RESPONSE->"INVALID_RESPONSE";case LIMIT->"BODY_LIMIT";
        };
        return "INTERNAL_ERROR";
    }
    private static Reason mapFailure(String reason){return switch(reason){
        case "PROPERTY_MISMATCH"->Reason.PROPERTY_MISMATCH;case "PROPERTY_DENIED"->Reason.PERMISSION_DENIED;case "PERMISSION_CHANGED"->Reason.PERMISSION_CHANGED;
        case "HTTP_401","AUTH_OR_QUOTA_DENIED"->Reason.AUTH_OR_QUOTA_DENIED;case "HTTP_429","QUOTA_LIMIT"->Reason.QUOTA;
        case "REDIRECT_DENIED"->Reason.REDIRECT_DENIED;case "PROVIDER_ERROR"->Reason.PROVIDER_ERROR;case "BODY_LIMIT"->Reason.LIMIT;
        case "READ_UNKNOWN_OUTCOME","DEADLINE"->Reason.UNKNOWN_OUTCOME;default->Reason.INVALID_RESPONSE;
    };}
    private static boolean unknown(RuntimeException e){return e instanceof Stop s&&s.unknown||e instanceof Failure f&&f.reason()==Reason.UNKNOWN_OUTCOME;}
    private static final class Stop extends RuntimeException{final String reason;final boolean unknown;Stop(String r,boolean u){super(r,null,false,false);reason=r;unknown=u;}}
    private static Stop stop(String reason,boolean unknown){return new Stop(REASONS.contains(reason)?reason:"INTERNAL_ERROR",unknown);}
    private static Instant earlier(Instant a,Instant b){return a.isBefore(b)?a:b;}
    private static void wipe(byte[] bytes){if(bytes!=null)Arrays.fill(bytes,(byte)0);}
}
