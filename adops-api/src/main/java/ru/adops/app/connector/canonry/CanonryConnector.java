package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;

/** Read-existing Canonry v7.200.0 Agent Readiness adapter, no run creation, live inspection or provider calls. */
public final class CanonryConnector {
    public static final String VERSION="v7.200.0",REVISION="canonry-readiness-v1";
    public static final int MAX_BYTES=1_048_576, MAX_TOTAL_BYTES=4_194_304, PAGE_LIMIT=100, ISSUE_LIMIT=25, MAX_BATCHES=5;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10), TOTAL_TIMEOUT=Duration.ofSeconds(60);
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
        .maxNestingDepth(24).maxStringLength(8192).maxNameLength(256).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public record Binding(UUID workspaceId,UUID projectId,UUID connectorId,URI origin,String credentialRef,String sourceVersion,
                          String providerProjectName,String providerProjectId,String expectedDomain){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);CanonryConnector.origin(origin);
            id(credentialRef);id(providerProjectName);id(providerProjectId);
            if(!VERSION.equals(sourceVersion)||!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid provider binding");
        }
        @Override public String toString(){return "CanonryBinding[connectorId="+connectorId+"]";}
    }
    public record Request(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String providerRunId){
        public Request{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(runId);id(providerRunId);if("latest".equalsIgnoreCase(providerRunId))throw new IllegalArgumentException("Explicit stored run required");}
    }
    public enum Endpoint{PROJECT,SCORE,CRAWL,PAGES,ISSUES,PROJECT_RECHECK}
    public record Get(UUID workspaceId,UUID projectId,UUID connectorId,URI uri,String credentialRef,Endpoint endpoint,Duration timeout,int maxBytes){
        @Override public String toString(){return "CanonryGet[redacted]";}
    }
    /** Trusted server fixture or future admin-pinned provider transport. Single bounded GET, project-scoped read-only Bearer, no redirects/proxy/cookies. */
    @FunctionalInterface public interface ReadOnlyTransport{Reply get(Get request);}
    public record Reply(int status,String mediaType,String contentEncoding,byte[] body){
        public Reply{if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);body=body.clone();}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "CanonryReply[status="+status+"]";}
    }
    public enum Reason { SCOPE_MISMATCH,SOURCE_UNAVAILABLE,AUTH_DENIED,NOT_FOUND,RATE_LIMITED,REDIRECT_DENIED,HTTP_ERROR,BODY_LIMIT,INVALID_RESPONSE,DEADLINE_EXCEEDED,INCONSISTENT_PAGINATION }
    public static final class Failure extends RuntimeException{
        private final Reason reason;public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}public Reason reason(){return reason;}
    }
    public enum RunStatus{COMPLETED,PARTIAL}
    public enum CoverageState{COMPLETE_RETAINED,PARTIAL_LIMIT,UNAVAILABLE,NOT_APPLICABLE}
    public enum IssueSource{PAGE_FINDING,CROSS_PAGE,CRITICAL_DEFECT}
    public enum Disposition{ACTIONABLE,ADVISORY,UNVERIFIED,INFORMATIONAL}
    public enum Severity{CRITICAL,WARNING}
    public enum FindingType{FOUND,MISSING,INFO,TIMEOUT,UNREACHABLE}
    public enum IssueState{NO_CRAWL,UNAVAILABLE,PARTIAL,AVAILABLE}
    public enum EvidenceState{AVAILABLE,PARTIAL,UNAVAILABLE}
    public record Score(boolean hasData,Double aggregateScore,Instant auditedAt,long pagesDiscovered,long pagesAudited,long pagesSkipped,long pagesErrored,boolean historicalDomainVerified){}
    public record Crawl(boolean hasCrawlData,boolean complete,String termination,boolean detailsAvailable,String schemaVersion,String engineVersion,
                        long pagesDiscovered,long pagesFetched,long pagesEligible,long findings,Long inventoryTotal){}
    public record Page(String nodeKeySha256,String urlSha256,boolean sameDomain,String fetchState,Integer httpStatus,String indexabilityState,
                       String auditState,Double auditScore,boolean inventoryEligible,String healthState,String healthReason,Boolean canonicalSameUrl){}
    public record Issue(String idSha256,boolean stableIdentity,String code,IssueSource source,Severity severity,String factorId,FindingType findingType,
                        Disposition disposition,long affectedPages,List<String> exampleUrlSha256,boolean examplesTruncated){public Issue{exampleUrlSha256=List.copyOf(exampleUrlSha256);}}
    public record IssueCoverage(IssueState state,EvidenceState pageFindings,EvidenceState crossPage,long auditedPages,long pagesWithFindingEvidence,
                                long pagesWithoutFindingEvidence,long omittedFindings,String attemptIdSha256,Instant observedAt){}
    public record ListCoverage(CoverageState state,Long total,int returned){}
    /** No raw cursor, body, API key, free-form message or arbitrary upstream URL survives normalization. */
    public record SourceEvidence(Endpoint endpoint,String requestSha256,String rawResponseSha256,int rawResponseBytes,Instant fetchedAt){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String sourceVersion,String revision,String providerProjectId,
                          String providerProjectName,String providerRunId,RunStatus runStatus,Instant fetchedAt,Score score,Crawl crawl,
                          ListCoverage pageCoverage,List<Page> pages,ListCoverage issueListCoverage,IssueCoverage issueCoverage,List<Issue> issues,
                          List<SourceEvidence> sources){
        public Receipt{pages=List.copyOf(pages);issues=List.copyOf(issues);sources=List.copyOf(sources);}
        public boolean authorizesMetricPass(){return false;}
    }
    private record PageRead(ListCoverage coverage,List<Page> rows){}
    private record IssueRead(ListCoverage coverage,IssueCoverage evidence,List<Issue> rows){}
    private final Binding binding;private final ReadOnlyTransport transport;private final Clock clock;
    public CanonryConnector(Binding binding,ReadOnlyTransport transport,Clock clock){this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.clock=Objects.requireNonNull(clock);}

    public Receipt importExisting(Request request){
        Objects.requireNonNull(request);
        if(!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||!binding.connectorId().equals(request.connectorId()))fail(Reason.SCOPE_MISMATCH);
        var session=new Session(request);
        long projectRevision=project(session.read(Endpoint.PROJECT,null));
        var scoreNode=session.read(Endpoint.SCORE,null);identity(scoreNode,request,true);RunStatus status=runStatus(scoreNode);
        Score score=score(scoreNode);
        var crawlNode=session.read(Endpoint.CRAWL,null);identity(crawlNode,request,false);
        Crawl crawl=crawl(crawlNode,status,request);
        // A legacy score-only run has no stored crawl domain identity. Current project identity was independently checked;
        // suppress score unless its retained sites independently identify the expected historical domain.
        if(!crawl.hasCrawlData()&&score.hasData()&&!sites(scoreNode,false))score=new Score(true,null,score.auditedAt(),0,0,0,0,false);
        else score=new Score(score.hasData(),score.aggregateScore(),score.auditedAt(),score.pagesDiscovered(),score.pagesAudited(),score.pagesSkipped(),score.pagesErrored(),crawl.hasCrawlData()||sites(scoreNode,false));
        if(crawl.hasCrawlData())sites(scoreNode,true);
        PageRead pages=crawl.hasCrawlData()&&crawl.detailsAvailable()?readPages(session,crawl):new PageRead(new ListCoverage(CoverageState.UNAVAILABLE,null,0),List.of());
        IssueRead issues=crawl.hasCrawlData()?readIssues(session,crawl,status):new IssueRead(new ListCoverage(CoverageState.UNAVAILABLE,null,0),null,List.of());
        // Name re-use/config changes must not silently cross provider project binding during a multi-read import.
        if(project(session.read(Endpoint.PROJECT_RECHECK,null))!=projectRevision)fail(Reason.SCOPE_MISMATCH);
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,REVISION,binding.providerProjectId(),binding.providerProjectName(),
            request.providerRunId(),status,clock.instant(),score,crawl,pages.coverage(),pages.rows(),issues.coverage(),issues.evidence(),issues.rows(),session.sources);
    }
    private long project(JsonNode n){
        if(!binding.providerProjectId().equals(text(n,"id",128))||!binding.providerProjectName().equals(text(n,"name",128))||!binding.expectedDomain().equals(text(n,"canonicalDomain",253)))fail(Reason.SCOPE_MISMATCH);
        return count(n,"configRevision");
    }
    private Score score(JsonNode n){
        boolean has=bool(n,"hasData");long discovered=count(n,"pagesDiscovered"),audited=count(n,"pagesAudited"),skipped=count(n,"pagesSkipped"),errored=count(n,"pagesErrored");
        Instant at=instant(n,"auditedAt",true);Double value=scoreValue(field(n,"aggregateScore"),false);
        if(has&&(audited==0||at==null))invalid();
        if(!has&&(audited!=0||at!=null))invalid();
        return new Score(has,has?value:null,at,discovered,audited,skipped,errored,false);
    }
    private Crawl crawl(JsonNode n,RunStatus status,Request request){
        boolean has=bool(n,"hasCrawlData"),complete=bool(n,"complete"),details=bool(n,"detailsAvailable");String termination=nullableToken(n,"termination",64);
        if(!has){if(complete||details||termination!=null||!field(n,"runId").isNull()||!field(n,"runStatus").isNull())invalid();return new Crawl(false,false,null,false,null,null,0,0,0,0,null);}
        if(runStatus(n)!=status||!request.providerRunId().equals(text(n,"runId",128)))fail(Reason.SCOPE_MISMATCH);
        if(status==RunStatus.PARTIAL&&complete)invalid();if(complete&&!"complete".equals(termination))invalid();
        requireDomain(text(n,"requestedRootUrl",8192));String finalRoot=nullableText(n,"rootUrl",8192);if(finalRoot!=null)requireDomain(finalRoot);else if(complete)invalid();sites(n,true);
        JsonNode counts=object(n,"counts");long discovered=count(counts,"pagesDiscovered"),fetched=count(counts,"pagesFetched"),eligible=count(counts,"pagesEligible"),findings=count(counts,"findings");
        Long inventory=inventory(n);if(inventory!=null&&!details)invalid();
        return new Crawl(true,complete,termination,details,optionalToken(n,"crawlSchemaVersion",128),optionalToken(n,"engineVersion",128),discovered,fetched,eligible,findings,inventory);
    }
    private PageRead readPages(Session session,Crawl crawl){
        List<Page> rows=new ArrayList<>();Set<String> ids=new HashSet<>(),cursors=new HashSet<>();String cursor=null;Long total=null;
        for(int batch=0;batch<MAX_BATCHES;batch++){
            JsonNode n=session.read(Endpoint.PAGES,cursor);identity(n,session.request,true);completeness(n,crawl);if(!bool(n,"hasCrawlData"))invalid();
            Long inventory=inventory(n);if(!Objects.equals(crawl.inventoryTotal(),inventory))fail(Reason.INCONSISTENT_PAGINATION);
            long current=count(n,"total");if(total!=null&&total!=current)fail(Reason.INCONSISTENT_PAGINATION);total=current;
            if(inventory!=null&&inventory!=current)fail(Reason.INCONSISTENT_PAGINATION);
            JsonNode values=array(n,"pages",PAGE_LIMIT);for(JsonNode row:values){
                String node=text(row,"nodeKey",2048);if(!ids.add(node))fail(Reason.INCONSISTENT_PAGINATION);
                String url=text(row,"url",8192);boolean same=sameDomain(url);
                // Provider may retain foreign URL rows (e.g. redirect targets); hash only, never infer ownership.
                String canonical=nullableText(row,"canonicalUrl",8192);
                int httpStatus=optionalHttpStatus(row);String fetch=tokenField(row,"fetchState",64),index=tokenField(row,"indexabilityState",64),audit=tokenField(row,"auditState",64);
                rows.add(new Page(hash(node),hash(url),same,fetch,httpStatus==0?null:httpStatus,index,audit,scoreValue(field(row,"auditScore"),true),bool(row,"inventoryEligible"),tokenField(row,"healthState",64),optionalToken(row,"healthReason",128),canonical==null?null:canonical.equals(url)));
            }
            cursor=next(n,cursors,values.size(),rows.size(),total,256);
            if(cursor==null)return new PageRead(new ListCoverage(inventory==null?CoverageState.UNAVAILABLE:CoverageState.COMPLETE_RETAINED,total,rows.size()),rows);
        }
        return new PageRead(new ListCoverage(CoverageState.PARTIAL_LIMIT,total,rows.size()),rows);
    }
    private IssueRead readIssues(Session session,Crawl crawl,RunStatus status){
        List<Issue> rows=new ArrayList<>();Set<String> ids=new HashSet<>(),cursors=new HashSet<>();String cursor=null;Long total=null;IssueCoverage coverage=null;
        for(int batch=0;batch<MAX_BATCHES;batch++){
            JsonNode n=session.read(Endpoint.ISSUES,cursor);identity(n,session.request,true);completeness(n,crawl);if(runStatus(n)!=status)fail(Reason.SCOPE_MISMATCH);
            IssueCoverage nextCoverage=issueCoverage(n);if(coverage!=null&&!coverage.equals(nextCoverage))fail(Reason.INCONSISTENT_PAGINATION);coverage=nextCoverage;
            Long current=nullableCount(n,"total");if(batch>0&&!Objects.equals(total,current))fail(Reason.INCONSISTENT_PAGINATION);total=current;
            var values=array(n,"issues",ISSUE_LIMIT);
            if(total==null&&(values.size()!=0||coverage.state()!=IssueState.UNAVAILABLE))invalid();
            for(var row:values){
                String id=text(row,"id",2048);if(!ids.add(id))fail(Reason.INCONSISTENT_PAGINATION);
                var examples=new ArrayList<String>();for(var x:array(row,"examples",3))examples.add(hash(text(x,"url",8192)));
                long affected=count(row,"affectedPages");if(examples.size()>affected)invalid();
                rows.add(new Issue(hash(id),bool(row,"stableIdentity"),tokenField(row,"code",256),enumValue(IssueSource.class,text(row,"source",32)),
                    nullableEnum(Severity.class,row,"severity"),nullableToken(row,"factorId",256),enumValue(FindingType.class,text(row,"findingType",32)),
                    enumValue(Disposition.class,text(row,"disposition",32)),affected,examples,bool(row,"examplesTruncated")));
            }
            cursor=next(n,cursors,values.size(),rows.size(),total,2048);
            if(cursor==null)return new IssueRead(new ListCoverage(total==null?CoverageState.UNAVAILABLE:CoverageState.COMPLETE_RETAINED,total,rows.size()),coverage,rows);
        }
        return new IssueRead(new ListCoverage(CoverageState.PARTIAL_LIMIT,total,rows.size()),coverage,rows);
    }
    private IssueCoverage issueCoverage(JsonNode n){
        var state=enumValue(IssueState.class,text(n,"state",32));var c=object(n,"coverage");var page=enumValue(EvidenceState.class,text(c,"pageFindings",32));var cross=enumValue(EvidenceState.class,text(c,"crossPage",32));
        long audited=count(c,"auditedPages"),with=count(c,"pagesWithFindingEvidence"),without=count(c,"pagesWithoutFindingEvidence"),omitted=count(c,"omittedFindings");
        if(with+without>audited||cross==EvidenceState.PARTIAL||state==IssueState.NO_CRAWL||state==IssueState.AVAILABLE&&(!bool(n,"complete")||page!=EvidenceState.AVAILABLE||cross!=EvidenceState.AVAILABLE||omitted>0||without>0))invalid();
        String attempt=nullableText(n,"attemptId",128);Instant observed=instant(n,"auditedAt",true);
        if(state==IssueState.AVAILABLE&&(attempt==null||observed==null))invalid();
        return new IssueCoverage(state,page,cross,audited,with,without,omitted,attempt==null?null:hash(attempt),observed);
    }
    private static String next(JsonNode n,Set<String> cursors,int batchSize,int returned,Long total,int max){
        String value=nullableText(n,"nextCursor",max);
        if(total==null){if(value!=null||returned!=0)fail(Reason.INCONSISTENT_PAGINATION);return null;}
        if(returned>total||(value==null&&returned!=total)||(value!=null&&(returned>=total||batchSize==0||!value.matches("[A-Za-z0-9_-]+")||!cursors.add(value))))fail(Reason.INCONSISTENT_PAGINATION);
        return value;
    }
    private void identity(JsonNode n,Request r,boolean runRequired){
        if(!binding.providerProjectName().equals(text(n,"project",128)))fail(Reason.SCOPE_MISMATCH);
        String run=nullableText(n,"runId",128);if((runRequired||run!=null)&&!r.providerRunId().equals(run))fail(Reason.SCOPE_MISMATCH);
        if(run!=null){var selection=n.get("runSelection");if(selection!=null&&!selection.isNull()&&!"explicit-run".equals(text(selection,"reason",64)))fail(Reason.SCOPE_MISMATCH);}
    }
    private static void completeness(JsonNode n,Crawl crawl){if(bool(n,"complete")!=crawl.complete()||!Objects.equals(nullableToken(n,"termination",64),crawl.termination()))fail(Reason.INCONSISTENT_PAGINATION);}
    private boolean sites(JsonNode n,boolean optional){
        JsonNode v=n.get("sites");if(v==null)return optional;if(!v.isArray()||v.size()!=1)fail(Reason.SCOPE_MISMATCH);
        if(!binding.expectedDomain().equals(text(v.get(0),"host",253))||!bool(v.get(0),"main"))fail(Reason.SCOPE_MISMATCH);return true;
    }
    private void requireDomain(String url){if(!sameDomain(url))fail(Reason.SCOPE_MISMATCH);}
    private boolean sameDomain(String url){try{URI u=URI.create(url);return ("http".equals(u.getScheme())||"https".equals(u.getScheme()))&&binding.expectedDomain().equals(u.getHost())&&u.getRawUserInfo()==null&&(u.getPort()==-1||("https".equals(u.getScheme())&&u.getPort()==443)||("http".equals(u.getScheme())&&u.getPort()==80));}catch(RuntimeException e){return false;}}
    private static Long inventory(JsonNode n){JsonNode v=n.get("inventorySummary");return v==null||v.isNull()?null:count(v,"total");}
    private static RunStatus runStatus(JsonNode n){return enumValue(RunStatus.class,text(n,"runStatus",32));}
    private Instant instant(JsonNode n,String k,boolean nullable){String value=nullableText(n,k,64);if(value==null&&nullable)return null;try{Instant at=Instant.parse(value);if(at.isAfter(clock.instant()))invalid();return at;}catch(RuntimeException e){invalid();return null;}}
    private final class Session{
        final Request request;final long started=System.nanoTime();int bytes;final List<SourceEvidence> sources=new ArrayList<>();
        Session(Request request){this.request=request;}
        JsonNode read(Endpoint endpoint,String cursor){
            String base="/api/v1/projects/"+binding.providerProjectName(),route=switch(endpoint){case PROJECT,PROJECT_RECHECK->base;case SCORE->base+"/agent-readiness";case CRAWL->base+"/agent-readiness/crawl";case PAGES->base+"/agent-readiness/crawl/pages";case ISSUES->base+"/agent-readiness/issues";};
            String q=switch(endpoint){case PROJECT,PROJECT_RECHECK->"";case SCORE,CRAWL->"?runId="+request.providerRunId();case PAGES->"?runId="+request.providerRunId()+"&limit="+PAGE_LIMIT+"&sort=url";case ISSUES->"?runId="+request.providerRunId()+"&limit="+ISSUE_LIMIT;};
            if(cursor!=null)q+="&cursor="+cursor;
            URI uri=binding.origin().resolve(route+q);long left=TOTAL_TIMEOUT.toNanos()-(System.nanoTime()-started);if(left<=0)fail(Reason.DEADLINE_EXCEEDED);
            int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<=0)fail(Reason.BODY_LIMIT);
            Duration timeout=Duration.ofNanos(Math.min(READ_TIMEOUT.toNanos(),left));long before=System.nanoTime();Reply reply;
            try{reply=transport.get(new Get(binding.workspaceId(),binding.projectId(),binding.connectorId(),uri,binding.credentialRef(),endpoint,timeout,cap));}catch(Failure e){throw e;}catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
            if(System.nanoTime()-before>=timeout.toNanos()||System.nanoTime()-started>=TOTAL_TIMEOUT.toNanos())fail(Reason.DEADLINE_EXCEEDED);
            if(reply==null)fail(Reason.SOURCE_UNAVAILABLE);switch(reply.status()){
                case 200->{}case 401,403->fail(Reason.AUTH_DENIED);case 404->fail(Reason.NOT_FOUND);case 429->fail(Reason.RATE_LIMITED);default->fail(reply.status()>=300&&reply.status()<400?Reason.REDIRECT_DENIED:Reason.HTTP_ERROR);
            }
            if(reply.mediaType()==null||!reply.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||(reply.contentEncoding()!=null&&!reply.contentEncoding().equalsIgnoreCase("identity")))invalid();
            byte[] raw=reply.body();if(raw.length>cap)fail(Reason.BODY_LIMIT);bytes+=raw.length;
            try{JsonNode n=JSON.readTree(raw);if(n==null||!n.isObject())invalid();sources.add(new SourceEvidence(endpoint,hash(uri.toASCIIString()),hash(raw),raw.length,clock.instant()));return n;}
            catch(Failure e){throw e;}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
        }
    }
    private static JsonNode field(JsonNode n,String k){if(n==null||!n.isObject()||!n.has(k))invalid();return n.get(k);}
    private static JsonNode object(JsonNode n,String k){var v=field(n,k);if(!v.isObject())invalid();return v;}
    private static JsonNode array(JsonNode n,String k,int max){var v=field(n,k);if(!v.isArray()||v.size()>max)invalid();return v;}
    private static String nullableText(JsonNode n,String k,int max){var v=field(n,k);if(v.isNull())return null;if(!v.isTextual()||v.textValue().isEmpty()||v.textValue().length()>max)invalid();return v.textValue();}
    private static String text(JsonNode n,String k,int max){String v=nullableText(n,k,max);if(v==null)invalid();return v;}
    private static boolean bool(JsonNode n,String k){var v=field(n,k);if(!v.isBoolean())invalid();return v.booleanValue();}
    private static Long nullableCount(JsonNode n,String k){var v=field(n,k);if(v.isNull())return null;if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<0)invalid();return v.longValue();}
    private static long count(JsonNode n,String k){Long v=nullableCount(n,k);if(v==null)invalid();return v;}
    private static Double scoreValue(JsonNode v,boolean nullable){if(v.isNull()&&nullable)return null;if(!v.isNumber()||!Double.isFinite(v.doubleValue())||v.doubleValue()<0||v.doubleValue()>100)invalid();return v.doubleValue();}
    private static int optionalHttpStatus(JsonNode n){Long v=nullableCount(n,"httpStatus");if(v==null)return 0;if(v<100||v>599)invalid();return v.intValue();}
    private static String tokenField(JsonNode n,String k,int max){String v=text(n,k,max);if(!v.matches("[A-Za-z0-9._:-]+"))invalid();return v;}
    private static String nullableToken(JsonNode n,String k,int max){String v=nullableText(n,k,max);if(v!=null&&!v.matches("[A-Za-z0-9._:+/-]+"))invalid();return v;}
    private static String optionalToken(JsonNode n,String k,int max){return n.has(k)?nullableToken(n,k,max):null;}
    private static <E extends Enum<E>> E enumValue(Class<E> type,String value){try{return Enum.valueOf(type,value.replace('-','_').toUpperCase(Locale.ROOT));}catch(RuntimeException e){invalid();return null;}}
    private static <E extends Enum<E>> E nullableEnum(Class<E> type,JsonNode n,String k){String v=nullableText(n,k,32);return v==null?null:enumValue(type,v);}
    private static String hash(String value){return hash(value.getBytes(StandardCharsets.UTF_8));}
    private static String hash(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
    private static void invalid(){fail(Reason.INVALID_RESPONSE);}private static void fail(Reason r){throw new Failure(r);}
    private static void id(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid identifier");}
    private static void origin(URI u){if(u==null||!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||!("".equals(u.getRawPath())||"/".equals(u.getRawPath()))||u.getHost()==null||!u.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")||u.getHost().length()>253||u.getPort()==0||u.getPort()>65535||!u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))throw new IllegalArgumentException("Invalid HTTPS origin");}
}
