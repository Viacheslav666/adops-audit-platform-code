package ru.adops.app.connector.openseo;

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

/** Fixed stored-read MCP adapter for every-app/open-seo v0.1.37. Never calls arbitrary tool names. */
public final class OpenSeoConnector {
    public static final String VERSION="v0.1.37",REVISION="openseo-stored-audit-v1";
    public static final int MAX_BYTES=1_048_576,MAX_TOTAL_BYTES=4_194_304,MAX_AUDITS=1000,LIMIT=100,MAX_BATCHES=5,MAX_CALLS=12;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10),TOTAL_TIMEOUT=Duration.ofSeconds(60);
    private static final Set<String> CRAWL_STOPS=Set.of("crawl-rate-limited","crawl-time-limit","crawl-credits-exhausted","crawl-page-limit");
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
        .maxNestingDepth(24).maxStringLength(40_001).maxNameLength(256).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public enum Tool{LIST_SITE_AUDITS("list_site_audits"),GET_AUDIT_PAGES("get_audit_pages"),GET_AUDIT_ISSUES("get_audit_issues");
        private final String wire;Tool(String wire){this.wire=wire;}public String wire(){return wire;}}
    public enum Phase{LIST, PAGES, ISSUES, RECHECK}
    public record Binding(UUID workspaceId,UUID projectId,UUID connectorId,URI mcpOrigin,URI dashboardOrigin,
                          String credentialRef,String sourceVersion,String providerProjectId,String expectedDomain){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);origin(mcpOrigin);origin(dashboardOrigin);
            id(credentialRef);id(providerProjectId);if(!VERSION.equals(sourceVersion)||!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid provider binding");
        }
        @Override public String toString(){return "OpenSeoBinding[connectorId="+connectorId+"]";}
    }
    public record Request(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String providerAuditId){
        public Request{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(runId);id(providerAuditId);if("latest".equalsIgnoreCase(providerAuditId))throw new IllegalArgumentException("Explicit audit ID required");}
    }
    /** Single fixed MCP tools/call. Server dispatcher verifies this immutable route/args/bytes before dispatch. */
    public record Call(UUID workspaceId,UUID projectId,UUID connectorId,URI endpoint,String credentialRef,Phase phase,Tool tool,
                       String providerProjectId,String providerAuditId,int ordinal,Integer page,Integer limit,Duration timeout,int maxBytes,byte[] requestBytes){
        public Call{requestBytes=requestBytes.clone();}
        @Override public byte[] requestBytes(){return requestBytes.clone();}
        @Override public String toString(){return "OpenSeoCall[redacted]";}
    }
    /** Trusted authenticated stateless JSON-RPC MCP dispatcher, only exact three tool names above, no SSE/sampling/elicitation, redirects or tool-list discovery. */
    @FunctionalInterface public interface ReadOnlyMcpTransport{Reply call(Call request);}
    public record Reply(int httpStatus,String mediaType,String contentEncoding,byte[] rawJsonRpc,Instant fetchedAt){
        public Reply{if(rawJsonRpc==null||rawJsonRpc.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);rawJsonRpc=rawJsonRpc.clone();Objects.requireNonNull(fetchedAt);}
        @Override public byte[] rawJsonRpc(){return rawJsonRpc.clone();}
        @Override public String toString(){return "OpenSeoReply[status="+httpStatus+"]";}
    }
    public enum Reason{SCOPE_MISMATCH,SOURCE_UNAVAILABLE,AUTH_DENIED,NOT_FOUND,RATE_LIMITED,REDIRECT_DENIED,HTTP_ERROR,BODY_LIMIT,INVALID_RESPONSE,DEADLINE_EXCEEDED,INCONSISTENT_PAGINATION,MCP_ERROR,AUDIT_CHANGED,AUDIT_NOT_COMPLETED}
    public static final class Failure extends RuntimeException{private final Reason reason;public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}public Reason reason(){return reason;}}
    public enum AuditStatus{RUNNING,COMPLETED,REFUSED,FAILED}
    public enum FetchClass{OK,BLOCKED,RATE_LIMITED,ERROR}
    public enum Severity{CRITICAL,WARNING,INFO}
    public enum CoverageState{COMPLETE_RETAINED,PARTIAL_LIMIT,UNAVAILABLE}
    public enum AuditCoverage{RUNNING_NO_RESULTS,FAILED_PARTIAL,REFUSED,COMPLETED_CRAWL_STOP,COMPLETED_SITE_COVERAGE_UNKNOWN}
    public record Metadata(String auditId,String startUrlSha256,AuditStatus status,String trigger,Instant scheduledFor,Instant startedAt,Instant completedAt,
                           long pagesCrawled,long pagesTotal,boolean ranLighthouse,boolean renderedJavaScript){}
    public record Page(String idSha256,String urlSha256,boolean sameDomain,Integer statusCode,FetchClass fetchClass,boolean indexable,
                       Integer crawlDepth,boolean inSitemap,long wordCount,long h1Count,long imagesTotal,long imagesMissingAlt,long internalLinks,Integer responseTimeMs,boolean missingTitle,Boolean hasTitle,Boolean hasMetaDescription){}
    public record IssueSummary(String issueType,Severity severity,long count){}
    /** Provider issue rows deliberately have no stable issue ID; identical occurrences are preserved. */
    public record Issue(String issueType,Severity severity,String urlSha256,boolean sameDomain){}
    public record ListCoverage(CoverageState state,Long total,int returned){}
    public record SourceEvidence(Phase phase,Tool tool,int ordinal,String requestSha256,String rawResponseSha256,int rawResponseBytes,Instant fetchedAt){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String sourceVersion,String revision,String providerProjectId,
                          String providerAuditId,Metadata metadata,AuditCoverage auditCoverage,Set<String> crawlStopTypes,ListCoverage pagesCoverage,
                          List<Page> pages,ListCoverage issuesCoverage,List<IssueSummary> summary,List<Issue> issues,List<SourceEvidence> sources){
        public Receipt{crawlStopTypes=Set.copyOf(crawlStopTypes);pages=List.copyOf(pages);summary=List.copyOf(summary);issues=List.copyOf(issues);sources=List.copyOf(sources);}
        /** Retained historical data is not evidence that local rule or full site passes. */
        public boolean authorizesMetricPass(){return false;}
    }
    private record PagesResult(ListCoverage coverage,List<Page> rows){}
    private record IssuesResult(ListCoverage coverage,List<IssueSummary> summary,List<Issue> rows){}
    private final Binding binding;private final ReadOnlyMcpTransport transport;private final Clock clock;
    public OpenSeoConnector(Binding binding,ReadOnlyMcpTransport transport,Clock clock){this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.clock=Objects.requireNonNull(clock);}
    public Receipt importExisting(Request request){return importExisting(request,false);}
    public Receipt importCompletedExisting(Request request){return importExisting(request,true);}
    private Receipt importExisting(Request request,boolean completedOnly){
        Objects.requireNonNull(request);if(!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||!binding.connectorId().equals(request.connectorId()))fail(Reason.SCOPE_MISMATCH);
        var session=new Session(request);Metadata m=selected(session.read(Phase.LIST,null),request);if(completedOnly&&m.status()!=AuditStatus.COMPLETED)fail(Reason.AUDIT_NOT_COMPLETED);
        PagesResult pages;IssuesResult issues;
        if(m.status()==AuditStatus.RUNNING){pages=new PagesResult(new ListCoverage(CoverageState.UNAVAILABLE,null,0),List.of());issues=new IssuesResult(new ListCoverage(CoverageState.UNAVAILABLE,null,0),List.of(),List.of());}
        else{pages=readPages(session);issues=readIssues(session);}
        if(!m.equals(selected(session.read(Phase.RECHECK,null),request)))fail(Reason.AUDIT_CHANGED);
        var stops=issues.summary().stream().map(IssueSummary::issueType).filter(CRAWL_STOPS::contains).collect(java.util.stream.Collectors.toUnmodifiableSet());
        AuditCoverage auditCoverage=switch(m.status()){
            case RUNNING->AuditCoverage.RUNNING_NO_RESULTS;case REFUSED->AuditCoverage.REFUSED;case FAILED->AuditCoverage.FAILED_PARTIAL;
            case COMPLETED->stops.isEmpty()?AuditCoverage.COMPLETED_SITE_COVERAGE_UNKNOWN:AuditCoverage.COMPLETED_CRAWL_STOP;};
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,REVISION,binding.providerProjectId(),request.providerAuditId(),m,auditCoverage,stops,pages.coverage(),pages.rows(),issues.coverage(),issues.summary(),issues.rows(),session.sources);
    }
    private Metadata selected(JsonNode n,Request r){
        JsonNode rows=array(n,"audits",MAX_AUDITS);JsonNode match=null;Set<String> ids=new HashSet<>();
        for(var row:rows){String id=text(row,"id",128);if(!ids.add(id))fail(Reason.INVALID_RESPONSE);if(id.equals(r.providerAuditId()))match=row;}
        if(match==null)fail(Reason.NOT_FOUND);
        String url=text(match,"startUrl",8192);if(!sameDomain(url))fail(Reason.SCOPE_MISMATCH);
        AuditStatus status=value(AuditStatus.class,text(match,"status",16));Instant started=time(match,"startedAt",false),completed=time(match,"completedAt",true),scheduled=time(match,"scheduledFor",true);
        if(completed!=null&&completed.isBefore(started)||status==AuditStatus.RUNNING&&completed!=null||status!=AuditStatus.RUNNING&&completed==null)invalid();
        return new Metadata(r.providerAuditId(),sha(url),status,token(match,"trigger",64),scheduled,started,completed,count(match,"pagesCrawled"),count(match,"pagesTotal"),bool(match,"ranLighthouse"),bool(match,"renderedJavaScript"));
    }
    private PagesResult readPages(Session session){
        List<Page> rows=new ArrayList<>();Set<String> ids=new HashSet<>();Long total=null;
        for(int p=1;p<=MAX_BATCHES;p++){
            var n=session.read(Phase.PAGES,p);long current=count(n,"total");if(count(n,"page")!=p||total!=null&&total!=current)fail(Reason.INCONSISTENT_PAGINATION);total=current;
            var batch=array(n,"pages",LIMIT);checkRows(p,total,batch.size());
            for(var row:batch){String id=text(row,"id",128);if(!ids.add(id))fail(Reason.INCONSISTENT_PAGINATION);String url=text(row,"url",8192);long images=count(row,"imagesTotal"),missing=count(row,"imagesMissingAlt");if(missing>images)invalid();
                // Provider may return true isIndexable/default values on failed fetches; preserve provider field, do not infer local PASS.
                rows.add(new Page(sha(id),sha(url),sameDomain(url),statusCode(row),value(FetchClass.class,text(row,"fetchClass",32)),bool(row,"isIndexable"),nullableInt(row,"crawlDepth"),bool(row,"inSitemap"),count(row,"wordCount"),count(row,"h1Count"),images,missing,count(row,"internalLinkCount"),nullableInt(row,"responseTimeMs"),bool(row,"missingTitle"),hasText(row,"title"),hasText(row,"metaDescription")));
            }
            if(rows.size()==total)return new PagesResult(new ListCoverage(CoverageState.COMPLETE_RETAINED,total,rows.size()),rows);
        }
        return new PagesResult(new ListCoverage(CoverageState.PARTIAL_LIMIT,total,rows.size()),rows);
    }
    private IssuesResult readIssues(Session session){
        List<Issue> rows=new ArrayList<>();List<IssueSummary> summary=null;Long total=null;Map<String,Long> observed=new HashMap<>();
        for(int p=1;p<=MAX_BATCHES;p++){
            var n=session.read(Phase.ISSUES,p);long current=count(n,"total");if(count(n,"page")!=p||total!=null&&total!=current)fail(Reason.INCONSISTENT_PAGINATION);total=current;
            var currentSummary=new ArrayList<IssueSummary>();Set<String> types=new HashSet<>();long sum=0;
            for(var x:array(n,"summary",1000)){String type=token(x,"issueType",128);if(!types.add(type))invalid();long count=count(x,"count");if(count==0)invalid();sum+=count;currentSummary.add(new IssueSummary(type,value(Severity.class,text(x,"severity",16)),count));}
            if(sum!=current)fail(Reason.INCONSISTENT_PAGINATION);currentSummary.sort(Comparator.comparing(IssueSummary::issueType));
            if(summary!=null&&!summary.equals(currentSummary))fail(Reason.INCONSISTENT_PAGINATION);summary=currentSummary;
            var batch=array(n,"issues",LIMIT);checkRows(p,total,batch.size());
            for(var row:batch){String type=token(row,"issueType",128),url=text(row,"url",8192);Severity sev=value(Severity.class,text(row,"severity",16));if(!types.contains(type))invalid();
                // No issue ID in tagged tool projection: do not infer unique row identity or deduplicate identical occurrences.
                rows.add(new Issue(type,sev,sha(url),sameDomain(url)));observed.merge(type,1L,Long::sum);
            }
            for(var group:summary)if(observed.getOrDefault(group.issueType(),0L)>group.count())fail(Reason.INCONSISTENT_PAGINATION);
            if(rows.size()==total){for(var group:summary)if(observed.getOrDefault(group.issueType(),0L)!=group.count())fail(Reason.INCONSISTENT_PAGINATION);
                return new IssuesResult(new ListCoverage(CoverageState.COMPLETE_RETAINED,total,rows.size()),summary,rows);}
        }
        return new IssuesResult(new ListCoverage(CoverageState.PARTIAL_LIMIT,total,rows.size()),summary,rows);
    }
    private static void checkRows(int page,long total,int count){long offset=(long)(page-1)*LIMIT;if(offset>total||count!=Math.min(LIMIT,total-offset))fail(Reason.INCONSISTENT_PAGINATION);}
    private void meta(JsonNode result,Phase phase,Request request){
        var m=object(result,"meta");if(!binding.providerProjectId().equals(text(m,"projectId",128)))fail(Reason.SCOPE_MISMATCH);
        String path="/p/"+binding.providerProjectId()+"/audit"+(phase==Phase.PAGES||phase==Phase.ISSUES?"?auditId="+request.providerAuditId():"");
        String expected=binding.dashboardOrigin().resolve(path).toString();if(!expected.equals(text(m,"url",8192)))fail(Reason.SCOPE_MISMATCH);
        // Metadata link is asserted identity only; never followed. Ignore _meta/content/free-form instructions.
    }
    /** Canonical fixed tools/call wire. Dispatcher must rederive and compare exact bytes/route/args before actual sends. */
    public static byte[] canonicalRequest(Tool tool,String projectId,String auditId,int ordinal,Integer page,Integer limit){
        Objects.requireNonNull(tool);id(projectId);if(ordinal<1||ordinal>MAX_CALLS)throw new IllegalArgumentException("Invalid call ordinal");
        var args=new LinkedHashMap<String,Object>();args.put("projectId",projectId);
        if(tool==Tool.LIST_SITE_AUDITS){if(page!=null||limit!=null||auditId!=null)throw new IllegalArgumentException("List accepts only project ID");}
        else{id(auditId);if("latest".equalsIgnoreCase(auditId)||page==null||page<1||page>MAX_BATCHES||limit==null||limit!=LIMIT)throw new IllegalArgumentException("Invalid explicit page/audit");args.put("auditId",auditId);args.put("page",page);args.put("limit",limit);if(tool==Tool.GET_AUDIT_PAGES){args.put("sort","url");args.put("order","asc");}}
        var params=new LinkedHashMap<String,Object>();params.put("name",tool.wire());params.put("arguments",args);
        var obj=new LinkedHashMap<String,Object>();obj.put("jsonrpc","2.0");obj.put("id",ordinal);obj.put("method","tools/call");obj.put("params",params);
        try{return JSON.writeValueAsBytes(obj);}catch(Exception e){throw new IllegalStateException("MCP serialization unavailable");}
    }
    private final class Session{
        final Request request;final long started=System.nanoTime();int bytes,ordinal;final List<SourceEvidence> sources=new ArrayList<>();
        Session(Request request){this.request=request;}
        JsonNode read(Phase phase,Integer page){
            Tool tool=switch(phase){case LIST,RECHECK->Tool.LIST_SITE_AUDITS;case PAGES->Tool.GET_AUDIT_PAGES;case ISSUES->Tool.GET_AUDIT_ISSUES;};
            Integer limit=page==null?null:LIMIT;String audit=tool==Tool.LIST_SITE_AUDITS?null:request.providerAuditId();byte[] wire=canonicalRequest(tool,binding.providerProjectId(),audit,++ordinal,page,limit);
            long left=TOTAL_TIMEOUT.toNanos()-(System.nanoTime()-started);if(left<=0)fail(Reason.DEADLINE_EXCEEDED);int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<1)fail(Reason.BODY_LIMIT);
            Duration timeout=Duration.ofNanos(Math.min(READ_TIMEOUT.toNanos(),left));long before=System.nanoTime();Instant callStartedAt=clock.instant();Reply reply;
            try{reply=transport.call(new Call(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.mcpOrigin().resolve("/mcp"),binding.credentialRef(),phase,tool,binding.providerProjectId(),audit,ordinal,page,limit,timeout,cap,wire));}
            catch(Failure e){throw e;}catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
            if(System.nanoTime()-before>=timeout.toNanos()||System.nanoTime()-started>=TOTAL_TIMEOUT.toNanos())fail(Reason.DEADLINE_EXCEEDED);if(reply==null)fail(Reason.SOURCE_UNAVAILABLE);
            switch(reply.httpStatus()){case 200->{}case 401,403->fail(Reason.AUTH_DENIED);case 404->fail(Reason.NOT_FOUND);case 429->fail(Reason.RATE_LIMITED);default->fail(reply.httpStatus()>=300&&reply.httpStatus()<400?Reason.REDIRECT_DENIED:Reason.HTTP_ERROR);}
            if(reply.mediaType()==null||!reply.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||(reply.contentEncoding()!=null&&!reply.contentEncoding().equalsIgnoreCase("identity")))invalid();
            byte[] raw=reply.rawJsonRpc();if(raw.length>cap)fail(Reason.BODY_LIMIT);bytes+=raw.length;
            if(reply.fetchedAt().isBefore(callStartedAt)||reply.fetchedAt().isAfter(clock.instant()))invalid();
            try{var envelope=JSON.readTree(raw);if(!"2.0".equals(text(envelope,"jsonrpc",8))||count(envelope,"id")!=ordinal)invalid();
                if(envelope.has("error"))fail(Reason.MCP_ERROR);var result=object(envelope,"result");if(result.has("isError")&&(bool(result,"isError")))fail(Reason.MCP_ERROR);
                var payload=object(result,"structuredContent");meta(payload,phase,request);
                sources.add(new SourceEvidence(phase,tool,ordinal,sha(wire),sha(raw),raw.length,reply.fetchedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS)));return payload;
            }catch(Failure e){throw e;}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
        }
    }
    private boolean sameDomain(String url){try{URI u=URI.create(url);return ("http".equals(u.getScheme())||"https".equals(u.getScheme()))&&binding.expectedDomain().equals(u.getHost())&&u.getRawUserInfo()==null&&(u.getPort()==-1||("https".equals(u.getScheme())&&u.getPort()==443)||("http".equals(u.getScheme())&&u.getPort()==80));}catch(RuntimeException e){return false;}}
    private Instant time(JsonNode n,String k,boolean optional){String s=nullableText(n,k,64);if(s==null&&optional)return null;try{Instant at=s.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")?LocalDateTime.parse(s.replace(' ','T')).toInstant(ZoneOffset.UTC):Instant.parse(s);if(at.isAfter(clock.instant()))invalid();return at;}catch(RuntimeException e){invalid();return null;}}
    private static JsonNode field(JsonNode n,String k){if(n==null||!n.isObject()||!n.has(k))invalid();return n.get(k);}
    private static JsonNode object(JsonNode n,String k){var v=field(n,k);if(!v.isObject())invalid();return v;}
    private static JsonNode array(JsonNode n,String k,int max){var v=field(n,k);if(!v.isArray()||v.size()>max)invalid();return v;}
    private static String nullableText(JsonNode n,String k,int max){var v=field(n,k);if(v.isNull())return null;if(!v.isTextual()||v.textValue().length()>max)invalid();return v.textValue();}
    private static String text(JsonNode n,String k,int max){String v=nullableText(n,k,max);if(v==null||v.isEmpty())invalid();return v;}
    private static boolean bool(JsonNode n,String k){var v=field(n,k);if(!v.isBoolean())invalid();return v.booleanValue();}
    private static Integer nullableInt(JsonNode n,String k){var v=field(n,k);if(v.isNull())return null;if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<0)invalid();return v.intValue();}
    private static long count(JsonNode n,String k){Integer v=nullableInt(n,k);if(v==null)invalid();return v;}
    private static Integer statusCode(JsonNode n){Integer v=nullableInt(n,"statusCode");if(v!=null&&(v<100||v>599))invalid();return v;}
    private static Boolean hasText(JsonNode n,String k){String v=nullableText(n,k,8192);return v==null?null:!v.isBlank();}
    private static String token(JsonNode n,String k,int max){String v=text(n,k,max);if(!v.matches("[A-Za-z0-9._:-]+"))invalid();return v;}
    private static <E extends Enum<E>> E value(Class<E> type,String s){try{return Enum.valueOf(type,s.toUpperCase(Locale.ROOT));}catch(RuntimeException e){invalid();return null;}}
    private static String sha(String s){return sha(s.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
    private static void invalid(){fail(Reason.INVALID_RESPONSE);}private static void fail(Reason r){throw new Failure(r);}
    private static void id(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid identifier");}
    private static void origin(URI u){if(u==null||!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||!("".equals(u.getRawPath())||"/".equals(u.getRawPath()))||u.getHost()==null||!u.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")||u.getHost().length()>253||u.getPort()==0||u.getPort()>65535||!u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))throw new IllegalArgumentException("Invalid HTTPS origin");}
}
