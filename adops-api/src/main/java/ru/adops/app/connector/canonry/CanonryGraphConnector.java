package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Version-pinned read-existing graph. Never creates a run, follows an observed URL or imports a live target. */
public final class CanonryGraphConnector {
    public static final String VERSION="v7.200.0",REVISION="canonry-stored-graph-v1";
    public static final int MAX_BYTES=1_048_576,MAX_TOTAL_BYTES=4_194_304,PAGE_LIMIT=100,EDGE_LIMIT=200,MAX_BATCHES=5,MAX_CALLS=14;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10),TOTAL_TIMEOUT=Duration.ofSeconds(60);
    static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
        .maxNestingDepth(24).maxStringLength(8192).maxNameLength(256).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    public record Binding(UUID workspaceId,UUID projectId,UUID connectorId,URI origin,String credentialRef,String sourceVersion,
        String providerProjectName,String providerProjectId,String expectedDomain,String providerSiteKey,UUID configVersionId){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(configVersionId);CanonryGraphConnector.origin(origin);
            id(credentialRef);id(providerProjectName);id(providerProjectId);
            if(!VERSION.equals(sourceVersion)||!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain)||
                !siteKey(expectedDomain).equals(providerSiteKey)||!ScopeValidator.canonicalClaimHost(providerSiteKey).equals(providerSiteKey))throw new IllegalArgumentException("Invalid graph binding");
        }
        @Override public String toString(){return "CanonryGraphBinding[connectorId="+connectorId+"]";}
    }
    public record Request(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String providerRunId){
        public Request{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(runId);storedRun(providerRunId);}
    }
    public enum Endpoint{PROJECT,CRAWL,PAGES,EDGES,CRAWL_RECHECK,PROJECT_RECHECK}
    public record Get(UUID workspaceId,UUID projectId,UUID connectorId,URI uri,String credentialRef,Endpoint endpoint,Duration timeout,int maxBytes){
        @Override public String toString(){return "CanonryGraphGet[redacted]";}
    }
    @FunctionalInterface public interface ReadOnlyTransport extends AutoCloseable{Reply get(Get request);@Override default void close(){}}
    /** Trusted server receipt. Source timestamps match the durable completion witness at microsecond precision. */
    public record Reply(int status,String mediaType,String contentEncoding,byte[] body,Instant fetchedAt){
        public Reply{
            if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);
            if(fetchedAt==null)throw new Failure(Reason.INVALID_RESPONSE);fetchedAt=fetchedAt.truncatedTo(ChronoUnit.MICROS);body=body.clone();
        }
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "CanonryGraphReply[status="+status+"]";}
    }
    public enum Reason{SCOPE_MISMATCH,SOURCE_UNAVAILABLE,AUTH_DENIED,NOT_FOUND,RATE_LIMITED,REDIRECT_DENIED,HTTP_ERROR,BODY_LIMIT,INVALID_RESPONSE,DEADLINE_EXCEEDED,INCONSISTENT_PAGINATION}
    public static final class Failure extends RuntimeException{
        private final Reason reason;public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}public Reason reason(){return reason;}
    }
    public enum RunStatus{COMPLETED,PARTIAL}
    public enum ObservationBasis{SELECTED_RUN_CREATED_AT,UNKNOWN}
    public enum CoverageState{COMPLETE_RETAINED,PARTIAL_LIMIT}
    public enum Termination{COMPLETE,UNKNOWN,MAX_PAGES,MAX_EDGES,MAX_FETCHES,MAX_DURATION,MAX_BYTES,MAX_PAGE_BYTES,MAX_DEPTH,MAX_LINKS_PER_PAGE,MAX_QUERY_VARIANTS,MAX_SITEMAP_FANOUT,MAX_SITEMAP_URLS,ROOT_HOST_REDIRECT}
    public enum TemplateDetection{APPLIED,APPLIED_PLACEMENT,APPLIED_PLACEMENT_WITH_UBIQUITY,APPLIED_PLACEMENT_PARTIAL,UNAVAILABLE_TOO_FEW_PAGES,UNAVAILABLE_LEGACY_SCAN}
    public enum DiscoverySource{ROOT,SITEMAP,LINK,CRAWL}
    public enum FetchState{DISCOVERED,ROBOTS_BLOCKED,HTML,REDIRECT,NON_HTML,FETCH_ERROR}
    public enum IndexabilityState{INDEXABLE,NOINDEX,BLOCKED,UNKNOWN}
    public enum Relation{ANCHOR,REDIRECT,CANONICAL,LEGACY_LINK,UNKNOWN}
    public enum TemplateSource{PLACEMENT,UBIQUITY,UNMEASURED}
    public record Versions(String crawlSchemaSha256,String engineSha256,String normalizationSha256,String indexabilitySha256,String linkScoreSha256){}
    public record Counts(long pagesDiscovered,long pagesFetched,long pagesEligible,long edges,Long internalLinks,long findings){}
    public record Inventory(long total,long eligible,long excluded,Long urlVersions,Long urlVersionsNotFetched){}
    public record Site(String rootUrlSha256,long pages,long pagesEligible,long pagesAudited){}
    public record Crawl(boolean complete,boolean detailsAvailable,Termination termination,String rootUrlSha256,String requestedRootUrlSha256,String rootNodeSha256,
                        Versions versions,String effectiveOptionsSha256,Counts counts,Inventory inventory,boolean siteRecorded,Site site,String selectedDate){}
    public record ListCoverage(CoverageState state,long total,int returned){}
    public record Page(int ordinal,String nodeKeySha256,String urlSha256,String pathSha256,String parentPathSha256,Integer pathDepth,boolean hasQuery,
        String finalUrlSha256,Boolean finalUrlSameDomain,String canonicalUrlSha256,Boolean canonicalSameDomain,String urlVersionOfSha256,Boolean urlVersionOfSameDomain,
        DiscoverySource discoverySourceKnown,FetchState fetchStateKnown,Integer httpStatus,IndexabilityState indexabilityStateKnown,boolean inventoryEligible,Integer depth,
        long inboundUniqueEdges,long outboundUniqueEdges,long inboundOccurrences,long outboundOccurrences){}
    public record PlacementCounts(long navigation,long content,long unknown){}
    public record Edge(int ordinal,String edgeKeySha256,String sourceNodeKeySha256,String sourceUrlSha256,String targetNodeKeySha256,String targetUrlSha256,
        Relation relation,boolean internal,boolean followable,long occurrences,long followableOccurrences,long nofollowOccurrences,int anchorSamplesCount,
        Boolean isTemplate,Double templateRatio,TemplateSource templateSource,PlacementCounts placementCounts){}
    public record SourceEvidence(Endpoint endpoint,String requestSha256,String rawResponseSha256,int rawResponseBytes,Instant fetchedAt){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String sourceVersion,String revision,String providerProjectId,String providerProjectName,
        String expectedDomain,String providerSiteKey,String providerRunId,UUID configVersionId,long providerConfigRevision,RunStatus runStatus,Instant fetchedAt,Instant observedAt,ObservationBasis observationBasis,
        Crawl crawl,ListCoverage pagesCoverage,List<Page> pages,ListCoverage edgesCoverage,TemplateDetection templateDetection,List<Edge> edges,List<SourceEvidence> sources){
        public Receipt{pages=List.copyOf(pages);edges=List.copyOf(edges);sources=List.copyOf(sources);}
        public boolean authorizesMetricPass(){return false;}
    }
    private record Selection(String date,Instant selectedAt,Boolean selectedComplete,Long selectedPages){}
    private record Snapshot(RunStatus status,Crawl crawl,String immutableDigest,String rawTermination,String inventoryDigest,Instant selectedAt){}
    private record PagesRead(ListCoverage coverage,List<Page> rows){}
    private record EdgesRead(ListCoverage coverage,TemplateDetection detection,List<Edge> rows){}
    private record UrlValue(String digest,boolean sameDomain,URI uri){}
    private final Binding binding;private final ReadOnlyTransport transport;private final Clock clock;
    public CanonryGraphConnector(Binding binding,ReadOnlyTransport transport,Clock clock){
        this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.clock=Objects.requireNonNull(clock);
    }
    public Receipt importExisting(Request request){try{return importChecked(request);}finally{transport.close();}}
    private Receipt importChecked(Request request){
        Objects.requireNonNull(request);
        if(!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||!binding.connectorId().equals(request.connectorId()))fail(Reason.SCOPE_MISMATCH);
        Session session=new Session(request);
        long providerConfig=project(session.read(Endpoint.PROJECT,null));
        Snapshot initial=snapshot(session.read(Endpoint.CRAWL,null),request);
        PagesRead pages=readPages(session,initial);
        EdgesRead edges=readEdges(session,initial,pages.rows());
        Snapshot again=snapshot(session.read(Endpoint.CRAWL_RECHECK,null),request);
        if(!initial.immutableDigest().equals(again.immutableDigest())||!initial.crawl().equals(again.crawl())||initial.status()!=again.status())fail(Reason.INCONSISTENT_PAGINATION);
        if(initial.selectedAt()!=null&&again.selectedAt()!=null&&!initial.selectedAt().equals(again.selectedAt()))fail(Reason.INCONSISTENT_PAGINATION);
        if(project(session.read(Endpoint.PROJECT_RECHECK,null))!=providerConfig)fail(Reason.SCOPE_MISMATCH);
        session.checkDeadline();
        Instant observed=initial.selectedAt()!=null?initial.selectedAt():again.selectedAt();
        String rootHash=initial.crawl().rootUrlSha256();List<Page> rootMatches=pages.rows().stream().filter(p->p.urlSha256().equals(rootHash)).toList();
        String rootNode=rootMatches.size()==1?rootMatches.getFirst().nodeKeySha256():null;
        Crawl c=initial.crawl();
        Crawl finalCrawl=new Crawl(c.complete(),c.detailsAvailable(),c.termination(),c.rootUrlSha256(),c.requestedRootUrlSha256(),rootNode,c.versions(),
            c.effectiveOptionsSha256(),c.counts(),c.inventory(),c.siteRecorded(),c.site(),c.selectedDate());
        Instant fetched=session.sources.getLast().fetchedAt();
        if(observed!=null&&observed.isAfter(fetched))invalid();
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,REVISION,binding.providerProjectId(),binding.providerProjectName(),
            binding.expectedDomain(),binding.providerSiteKey(),request.providerRunId(),binding.configVersionId(),providerConfig,initial.status(),fetched,observed,
            observed==null?ObservationBasis.UNKNOWN:ObservationBasis.SELECTED_RUN_CREATED_AT,finalCrawl,pages.coverage(),pages.rows(),edges.coverage(),edges.detection(),edges.rows(),session.sources);
    }
    private long project(JsonNode n){
        if(!binding.providerProjectId().equals(text(n,"id",128))||!binding.providerProjectName().equals(text(n,"name",128))||!binding.expectedDomain().equals(text(n,"canonicalDomain",253)))fail(Reason.SCOPE_MISMATCH);
        return count(n,"configRevision");
    }
    private Selection selection(JsonNode n,Request request){
        if(!binding.providerProjectName().equals(text(n,"project",128))||!request.providerRunId().equals(text(n,"runId",128))||!bool(n,"hasCrawlData"))fail(Reason.SCOPE_MISMATCH);
        if(n.hasNonNull("requestedDate"))fail(Reason.SCOPE_MISMATCH); // explicit stored run, never date selection
        JsonNode v=object(n,"runSelection");if(!"explicit-run".equals(text(v,"reason",64)))fail(Reason.SCOPE_MISMATCH);
        String date=text(v,"date",10);LocalDate local;
        try{local=LocalDate.parse(date);if(!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))invalid();}catch(RuntimeException e){invalid();return null;}
        long total=count(v,"sameDateRunCount");boolean ambiguous=bool(v,"ambiguousDate"),truncated=bool(v,"candidatesTruncated");
        JsonNode candidates=array(v,"candidates",10);if(total<1||candidates.size()!=Math.min(total,10)||truncated!=(total>candidates.size())||ambiguous!=(total>1))invalid();
        var ids=new HashSet<String>();Instant selected=null;Boolean selectedComplete=null;Long selectedPages=null;
        for(JsonNode row:candidates){
            String run=text(row,"runId",128);if(!ids.add(run))invalid();Instant at=instant(row,"createdAt");if(!at.atZone(ZoneOffset.UTC).toLocalDate().equals(local))invalid();
            boolean candidateComplete=bool(row,"complete");long candidatePages=count(row,"pages");
            if(request.providerRunId().equals(run)){selected=at;selectedComplete=candidateComplete;selectedPages=candidatePages;}
        }
        // A bounded candidate list need not contain the explicit historical run. Never synthesize a timestamp from the date.
        if(selected==null&&!truncated)invalid();
        return new Selection(date,selected,selectedComplete,selectedPages);
    }
    private Snapshot snapshot(JsonNode n,Request request){
        Selection sel=selection(n,request);boolean complete=bool(n,"complete"),details=bool(n,"detailsAvailable");
        if(!details)fail(Reason.SOURCE_UNAVAILABLE);
        RunStatus status=switch(text(n,"runStatus",32)){case "completed"->RunStatus.COMPLETED;case "partial"->RunStatus.PARTIAL;default->throw new Failure(Reason.INVALID_RESPONSE);};
        String rawTermination=nullableText(n,"termination",128);
        Termination term=rawTermination==null?null:known(Termination.class,rawTermination);if(rawTermination!=null&&term==null)term=Termination.UNKNOWN;
        if(status==RunStatus.PARTIAL&&complete||complete&&term!=Termination.COMPLETE)invalid();
        String requested=text(n,"requestedRootUrl",8192),root=text(n,"rootUrl",8192);UrlValue requestedValue=url(requested,true),rootValue=url(root,true);
        JsonNode counts=object(n,"counts");Counts observedCounts=new Counts(count(counts,"pagesDiscovered"),count(counts,"pagesFetched"),count(counts,"pagesEligible"),count(counts,"edges"),optionalCount(counts,"internalLinks"),count(counts,"findings"));
        if(sel.selectedComplete()!=null&&(sel.selectedComplete()!=complete||!Objects.equals(sel.selectedPages(),observedCounts.pagesFetched())))invalid();
        Inventory inventory=inventory(n);String inventoryDigest=optionalDigest(n,"inventorySummary",MAX_BYTES);
        Site site=null;boolean recorded=n.has("sites");
        if(recorded){
            JsonNode sites=array(n,"sites",1);if(sites.size()!=1)fail(Reason.SCOPE_MISMATCH);
            JsonNode entry=sites.get(0);
            if(!binding.providerSiteKey().equals(text(entry,"host",253))||!bool(entry,"main")||!field(entry,"error").isNull())fail(Reason.SCOPE_MISMATCH);
            String siteRoot=text(entry,"rootUrl",8192);UrlValue siteValue=url(siteRoot,true);
            if(!siteValue.digest().equals(rootValue.digest()))fail(Reason.SCOPE_MISMATCH);
            site=new Site(siteValue.digest(),count(entry,"pages"),count(entry,"pagesEligible"),count(entry,"pagesAudited"));
        }
        Versions versions=new Versions(optionalTextHash(n,"crawlSchemaVersion",128),optionalTextHash(n,"engineVersion",128),optionalTextHash(n,"normalizationVersion",128),
            optionalTextHash(n,"indexabilityVersion",128),optionalTextHash(n,"linkScoreVersion",128));
        JsonNode options=object(n,"effectiveOptions");String optionsHash=digest(options,65_536);
        Crawl crawl=new Crawl(complete,true,term,rootValue.digest(),requestedValue.digest(),null,versions,optionsHash,observedCounts,inventory,recorded,site,sel.date());
        var immutable=JSON.createObjectNode();
        for(String key:List.of("project","runId","runStatus","hasCrawlData","complete","termination","detailsAvailable","requestedRootUrl","rootUrl",
            "crawlSchemaVersion","engineVersion","normalizationVersion","indexabilityVersion","linkScoreVersion","effectiveOptions","counts","inventorySummary","sites","deadLinks"))
            if(n.has(key))immutable.set(key,n.get(key));
        immutable.put("selectedDate",sel.date());
        return new Snapshot(status,crawl,digest(immutable,MAX_BYTES),rawTermination,inventoryDigest,sel.selectedAt());
    }
    private Inventory inventory(JsonNode n){
        JsonNode v=n.get("inventorySummary");if(v==null||v.isNull())return null;
        if(!"selected-snapshot".equals(text(v,"scope",64)))invalid();
        long total=count(v,"total"),eligible=count(v,"eligible"),excluded=count(v,"excluded");Long uv=optionalCount(v,"urlVersions"),unfetched=optionalCount(v,"urlVersionsNotFetched");
        if(eligible+excluded!=total||uv!=null&&uv>excluded)invalid();
        long sum=0;Set<String> reasons=new HashSet<>();
        for(JsonNode row:array(v,"excludedReasons",32)){String key=text(row,"healthReason",128);if(!reasons.add(key))invalid();sum+=count(row,"pages");text(row,"exampleUrl",8192);}
        if(sum!=excluded)invalid();return new Inventory(total,eligible,excluded,uv,unfetched);
    }
    private void listIdentity(JsonNode n,Snapshot expected,Request request){
        Selection sel=selection(n,request);
        if(!sel.date().equals(expected.crawl().selectedDate())||sel.selectedAt()!=null&&expected.selectedAt()!=null&&!sel.selectedAt().equals(expected.selectedAt())||
            sel.selectedComplete()!=null&&(sel.selectedComplete()!=expected.crawl().complete()||!Objects.equals(sel.selectedPages(),expected.crawl().counts().pagesFetched()))||bool(n,"complete")!=expected.crawl().complete()||!Objects.equals(nullableText(n,"termination",128),expected.rawTermination()))fail(Reason.INCONSISTENT_PAGINATION);
    }
    private PagesRead readPages(Session session,Snapshot snapshot){
        var rows=new ArrayList<Page>();var keys=new HashSet<String>();var tracker=new CursorTracker(true);String cursor=null,previousUrl=null,previousKey=null;
        for(int batch=0;batch<MAX_BATCHES;batch++){
            JsonNode n=session.read(Endpoint.PAGES,cursor);listIdentity(n,snapshot,session.request);
            if(!binding.providerSiteKey().equals(text(n,"site",253))||!field(n,"healthStateFilter").isNull())fail(Reason.SCOPE_MISMATCH);
            if(!Objects.equals(snapshot.inventoryDigest(),optionalDigest(n,"inventorySummary",MAX_BYTES)))fail(Reason.INCONSISTENT_PAGINATION);
            for(JsonNode row:array(n,"pages",PAGE_LIMIT)){
                String node=text(row,"nodeKey",2048),rawUrl=text(row,"url",8192);UrlValue self=url(rawUrl,true);
                if(!keys.add(node)||previousUrl!=null&&(binaryCompare(previousUrl,rawUrl)>0||previousUrl.equals(rawUrl)&&binaryCompare(previousKey,node)>=0))fail(Reason.INCONSISTENT_PAGINATION);
                previousUrl=rawUrl;previousKey=node;
                if(row.has("site")&&!binding.providerSiteKey().equals(text(row,"site",253)))fail(Reason.SCOPE_MISMATCH);
                UrlValue finalUrl=reference(row,"finalUrl"),canonical=reference(row,"canonicalUrl"),version=optionalReference(row,"urlVersionOf");
                rows.add(new Page(rows.size()+1,hash(node),self.digest(),hash(rawString(row,"path",8192,true)),hash(rawString(row,"parentPath",8192,true)),pathDepth(self.uri()),self.uri().getRawQuery()!=null,
                    digestOf(finalUrl),sameOf(finalUrl),digestOf(canonical),sameOf(canonical),digestOf(version),sameOf(version),
                    known(DiscoverySource.class,text(row,"discoverySource",128)),known(FetchState.class,text(row,"fetchState",128)),status(row),known(IndexabilityState.class,text(row,"indexabilityState",128)),
                    bool(row,"inventoryEligible"),nullableInt(row,"depth"),count(row,"inboundUniqueEdges"),count(row,"outboundUniqueEdges"),count(row,"inboundOccurrences"),count(row,"outboundOccurrences")));
            }
            cursor=tracker.accept(n);if(cursor==null)return new PagesRead(new ListCoverage(CoverageState.COMPLETE_RETAINED,tracker.total(),rows.size()),rows);
        }
        return new PagesRead(new ListCoverage(CoverageState.PARTIAL_LIMIT,tracker.total(),rows.size()),rows);
    }
    private EdgesRead readEdges(Session session,Snapshot snapshot,List<Page> pages){
        var rows=new ArrayList<Edge>();var keys=new HashSet<String>();var tracker=new CursorTracker(false);String cursor=null,previousKey=null;TemplateDetection detection=null;
        Map<String,String> retained=new HashMap<>();for(Page p:pages)retained.put(p.nodeKeySha256(),p.urlSha256());
        for(int batch=0;batch<MAX_BATCHES;batch++){
            JsonNode n=session.read(Endpoint.EDGES,cursor);listIdentity(n,snapshot,session.request);
            if(!"all".equals(text(n,"linkKind",32)))fail(Reason.SCOPE_MISMATCH);
            TemplateDetection next=known(TemplateDetection.class,text(n,"templateDetection",128));if(next==null)invalid();
            if(detection!=null&&next!=detection)fail(Reason.INCONSISTENT_PAGINATION);detection=next;
            for(JsonNode row:array(n,"edges",EDGE_LIMIT)){
                String edge=text(row,"edgeKey",2048);if(!keys.add(edge)||previousKey!=null&&binaryCompare(previousKey,edge)>=0)fail(Reason.INCONSISTENT_PAGINATION);previousKey=edge;
                String sourceNode=hash(text(row,"sourceNodeKey",2048)),sourceUrl=url(text(row,"sourceUrl",8192),true).digest();
                String targetNode=row.has("targetNodeKey")?nullableText(row,"targetNodeKey",2048):null;if(targetNode!=null)targetNode=hash(targetNode);
                String targetUrl=url(text(row,"targetUrl",8192),true).digest();
                if(retained.containsKey(sourceNode)&&!sourceUrl.equals(retained.get(sourceNode))||targetNode!=null&&retained.containsKey(targetNode)&&!targetUrl.equals(retained.get(targetNode)))fail(Reason.SCOPE_MISMATCH);
                if(!bool(row,"internal")||!bool(row,"followable"))fail(Reason.SCOPE_MISMATCH);
                Relation relation=switch(text(row,"relation",128)){case "anchor"->Relation.ANCHOR;case "redirect"->Relation.REDIRECT;case "canonical"->Relation.CANONICAL;case "link"->Relation.LEGACY_LINK;default->Relation.UNKNOWN;};
                long occurrences=count(row,"occurrences"),follow=count(row,"followableOccurrences"),nofollow=count(row,"nofollowOccurrences");
                if(occurrences<=0||follow+nofollow>occurrences)invalid();
                JsonNode anchors=array(row,"anchors",1000);for(JsonNode a:anchors)if(!a.isTextual()||a.textValue().length()>8192)invalid(); // count only; no hashes of anchor samples
                Boolean template=nullableBool(row,"isTemplate");Double ratio=nullableFraction(row,"templateRatio");TemplateSource source=known(TemplateSource.class,text(row,"templateSource",32));if(source==null)invalid();
                PlacementCounts placement=null;JsonNode pc=field(row,"placementOccurrences");
                if(!pc.isNull()){if(!pc.isObject())invalid();placement=new PlacementCounts(count(pc,"navigation"),count(pc,"content"),count(pc,"unknown"));}
                if(source==TemplateSource.PLACEMENT&&(template==null||placement==null)||source==TemplateSource.UBIQUITY&&(template==null||ratio==null))invalid();
                rows.add(new Edge(rows.size()+1,hash(edge),sourceNode,sourceUrl,targetNode,targetUrl,relation,true,true,occurrences,follow,nofollow,anchors.size(),template,ratio,source,placement));
            }
            cursor=tracker.accept(n);if(cursor==null)return new EdgesRead(new ListCoverage(CoverageState.COMPLETE_RETAINED,tracker.total(),rows.size()),detection,rows);
        }
        return new EdgesRead(new ListCoverage(CoverageState.PARTIAL_LIMIT,tracker.total(),rows.size()),detection,rows);
    }

    /** Independent per-list monotone server cursor guard. No raw cursor enters any Result/Receipt. */
    static final class CursorTracker{
        private final boolean pages;private final Set<String> seen=new HashSet<>();private Long total;private int returned;private String selectionKey,next;
        CursorTracker(boolean pages){this.pages=pages;}
        long total(){if(total==null)throw new Failure(Reason.INCONSISTENT_PAGINATION);return total;}
        String next(){return next;}
        String accept(JsonNode n){
            long reported=count(n,"total");if(total!=null&&total!=reported)fail(Reason.INCONSISTENT_PAGINATION);total=reported;
            int batch=array(n,pages?"pages":"edges",pages?PAGE_LIMIT:EDGE_LIMIT).size();
            returned+=batch;String cursor=nullableText(n,"nextCursor",256);
            if(returned>reported||cursor==null&&returned!=reported||cursor!=null&&(batch!=(pages?PAGE_LIMIT:EDGE_LIMIT)||returned>=reported||!seen.add(cursor)))fail(Reason.INCONSISTENT_PAGINATION);
            if(cursor!=null){
                try{
                    byte[] decoded=base64(cursor,256);JsonNode state=readJson(decoded);
                    if(state.size()!=(pages?2:1)||count(state,"offset")!=returned)fail(Reason.INCONSISTENT_PAGINATION);
                    if(pages){
                        String key=text(state,"selectionKey",43);if(key.length()!=43||base64(key,43).length!=32)fail(Reason.INCONSISTENT_PAGINATION);
                        if(selectionKey!=null&&!selectionKey.equals(key))fail(Reason.INCONSISTENT_PAGINATION);selectionKey=key;
                    }
                }catch(Failure e){throw new Failure(Reason.INCONSISTENT_PAGINATION);}catch(RuntimeException e){throw new Failure(Reason.INCONSISTENT_PAGINATION);}
            }
            next=cursor;return cursor;
        }
    }
    private static byte[] base64(String s,int cap){
        if(s==null||s.length()>cap||!s.matches("[A-Za-z0-9_-]+"))invalid();
        try{byte[] bytes=Base64.getUrlDecoder().decode(s);if(!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(s))invalid();return bytes;}catch(IllegalArgumentException ex){invalid();return null;}
    }
    /** Exact fixed admin route construction is shared by the pure connector and independent pinned transport gate. */
    public static URI exactUri(Binding b,String providerRunId,Endpoint endpoint,String cursor){
        Objects.requireNonNull(b);Objects.requireNonNull(endpoint);storedRun(providerRunId);
        if(cursor!=null&&(!(endpoint==Endpoint.PAGES||endpoint==Endpoint.EDGES)||cursor.length()>256||!cursor.matches("[A-Za-z0-9_-]+")))throw new IllegalArgumentException("Invalid graph cursor");
        String base="/api/v1/projects/"+b.providerProjectName();
        String route=switch(endpoint){case PROJECT,PROJECT_RECHECK->base;case CRAWL,CRAWL_RECHECK->base+"/agent-readiness/crawl";case PAGES->base+"/agent-readiness/crawl/pages";case EDGES->base+"/agent-readiness/internal-links";};
        String q=switch(endpoint){
            case PROJECT,PROJECT_RECHECK->"";
            case CRAWL,CRAWL_RECHECK->"?runId="+providerRunId;
            case PAGES->"?runId="+providerRunId+"&site="+b.providerSiteKey()+"&urlVersions=include&sort=url&limit="+PAGE_LIMIT;
            case EDGES->"?runId="+providerRunId+"&followable=true&linkKind=all&limit="+EDGE_LIMIT;
        };
        if(cursor!=null)q+="&cursor="+cursor;return b.origin().resolve(route+q);
    }
    private final class Session{
        final Request request;final long started=System.nanoTime();final Instant wallStarted=clock.instant().truncatedTo(ChronoUnit.MICROS);
        int bytes;final List<SourceEvidence> sources=new ArrayList<>();
        Session(Request request){this.request=request;}
        void checkDeadline(){if(System.nanoTime()-started>=TOTAL_TIMEOUT.toNanos())fail(Reason.DEADLINE_EXCEEDED);}
        JsonNode read(Endpoint endpoint,String cursor){
            URI u=exactUri(binding,request.providerRunId(),endpoint,cursor);long left=TOTAL_TIMEOUT.toNanos()-(System.nanoTime()-started);
            if(left<=0)fail(Reason.DEADLINE_EXCEEDED);
            int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<=0||sources.size()>=MAX_CALLS)fail(Reason.BODY_LIMIT);
            Duration timeout=Duration.ofNanos(Math.min(READ_TIMEOUT.toNanos(),left));long before=System.nanoTime();Reply reply;
            try{reply=transport.get(new Get(binding.workspaceId(),binding.projectId(),binding.connectorId(),u,binding.credentialRef(),endpoint,timeout,cap));}
            catch(Failure e){throw e;}catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
            if(System.nanoTime()-before>=timeout.toNanos())fail(Reason.DEADLINE_EXCEEDED);checkDeadline();
            if(reply==null)fail(Reason.SOURCE_UNAVAILABLE);
            switch(reply.status()){case 200->{}case 401,403->fail(Reason.AUTH_DENIED);case 404->fail(Reason.NOT_FOUND);case 429->fail(Reason.RATE_LIMITED);
                default->fail(reply.status()>=300&&reply.status()<400?Reason.REDIRECT_DENIED:Reason.HTTP_ERROR);}
            if(!jsonMedia(reply.mediaType(),reply.contentEncoding()))invalid();
            byte[] raw=reply.body();if(raw.length>cap)fail(Reason.BODY_LIMIT);if(raw.length==0)invalid();bytes+=raw.length;
            Instant fetched=reply.fetchedAt();if(fetched.isBefore(wallStarted)||fetched.isAfter(clock.instant())||!sources.isEmpty()&&fetched.isBefore(sources.getLast().fetchedAt()))invalid();
            JsonNode n=readJson(raw);if(System.nanoTime()-before>=timeout.toNanos())fail(Reason.DEADLINE_EXCEEDED);checkDeadline();
            sources.add(new SourceEvidence(endpoint,hash(u.toASCIIString()),hash(raw),raw.length,fetched));return n;
        }
    }
    static boolean jsonMedia(String media,String encoding){
        return media!=null&&media.matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")&&(encoding==null||encoding.equalsIgnoreCase("identity"));
    }
    static JsonNode readJson(byte[] raw){
        if(raw==null||raw.length==0||raw.length>MAX_BYTES)invalid();
        try{
            // The wire profile is exact UTF-8. Never permit Jackson byte auto-detection of UTF-16/32 or replacement.
            String value=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            if(value.startsWith("\uFEFF"))value=value.substring(1);
            JsonNode n=JSON.readTree(value);if(n==null||!n.isObject())invalid();validateUnicode(n);return n;
        }catch(Failure e){throw e;}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
    }
    private static void validateUnicode(JsonNode n){
        if(n.isTextual())validUnicode(n.textValue());
        else if(n.isArray())for(JsonNode x:n)validateUnicode(x);
        else if(n.isObject()){var fields=n.fields();while(fields.hasNext()){var field=fields.next();validUnicode(field.getKey());validateUnicode(field.getValue());}}
    }
    private static void validUnicode(String s){
        for(int i=0;i<s.length();i++)if(Character.isSurrogate(s.charAt(i))){
            if(!Character.isHighSurrogate(s.charAt(i))||i+1>=s.length()||!Character.isLowSurrogate(s.charAt(i+1)))invalid();i++;
        }
    }
    private static JsonNode canonical(JsonNode n){
        if(n.isObject()){
            ObjectNode out=JSON.createObjectNode();var keys=new TreeSet<String>();n.fieldNames().forEachRemaining(keys::add);
            for(String key:keys)out.set(key,canonical(n.get(key)));return out;
        }
        if(n.isArray()){ArrayNode out=JSON.createArrayNode();for(JsonNode x:n)out.add(canonical(x));return out;}
        return n;
    }
    private static String digest(JsonNode n,int cap){
        try{byte[] raw=JSON.writeValueAsBytes(canonical(n));if(raw.length>cap)fail(Reason.BODY_LIMIT);return hash(raw);}
        catch(Failure e){throw e;}catch(Exception e){throw new Failure(Reason.INVALID_RESPONSE);}
    }
    private static String optionalDigest(JsonNode n,String key,int cap){JsonNode v=n.get(key);return v==null||v.isNull()?null:digest(v,cap);}
    private static String optionalTextHash(JsonNode n,String key,int max){String v=n.has(key)?nullableText(n,key,max):null;return v==null?null:hash(v);}
    private static JsonNode field(JsonNode n,String k){if(n==null||!n.isObject()||!n.has(k))invalid();return n.get(k);}
    private static JsonNode object(JsonNode n,String k){JsonNode v=field(n,k);if(!v.isObject())invalid();return v;}
    private static JsonNode array(JsonNode n,String k,int max){JsonNode v=field(n,k);if(!v.isArray()||v.size()>max)invalid();return v;}
    private static String rawString(JsonNode n,String k,int max,boolean emptyAllowed){
        JsonNode v=field(n,k);if(!v.isTextual())invalid();String s=v.textValue();
        if(s.length()>max||!emptyAllowed&&s.isEmpty()||s.codePoints().anyMatch(Character::isISOControl))invalid();return s;
    }
    private static String nullableText(JsonNode n,String k,int max){return field(n,k).isNull()?null:rawString(n,k,max,false);}
    private static String text(JsonNode n,String k,int max){String v=nullableText(n,k,max);if(v==null)invalid();return v;}
    private static Long nullableCount(JsonNode n,String k){JsonNode v=field(n,k);if(v.isNull())return null;if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<0)invalid();return v.longValue();}
    private static Long optionalCount(JsonNode n,String k){return n.has(k)?nullableCount(n,k):null;}
    private static long count(JsonNode n,String k){Long v=nullableCount(n,k);if(v==null)invalid();return v;}
    private static Integer nullableInt(JsonNode n,String k){Long v=nullableCount(n,k);return v==null?null:v.intValue();}
    private static Integer status(JsonNode n){Integer v=nullableInt(n,"httpStatus");if(v!=null&&(v<200||v>599))invalid();return v;}
    private static boolean bool(JsonNode n,String k){JsonNode v=field(n,k);if(!v.isBoolean())invalid();return v.booleanValue();}
    private static Boolean nullableBool(JsonNode n,String k){return field(n,k).isNull()?null:bool(n,k);}
    private static Double nullableFraction(JsonNode n,String k){
        JsonNode v=field(n,k);if(v.isNull())return null;if(!v.isNumber()||!Double.isFinite(v.doubleValue())||v.doubleValue()<0||v.doubleValue()>1)invalid();return v.doubleValue();
    }
    private static <E extends Enum<E>> E known(Class<E> type,String raw){
        for(E v:type.getEnumConstants())if(v.name().toLowerCase(Locale.ROOT).replace('_','-').equals(raw))return v;
        return null;
    }
    private Instant instant(JsonNode n,String k){
        try{Instant at=Instant.parse(text(n,k,64));if(at.isAfter(clock.instant()))invalid();return at.truncatedTo(ChronoUnit.MICROS);}
        catch(Failure e){throw e;}catch(RuntimeException e){invalid();return null;}
    }
    private UrlValue reference(JsonNode n,String k){String raw=nullableText(n,k,8192);return raw==null?null:url(raw,false);}
    private UrlValue optionalReference(JsonNode n,String k){return n.has(k)?reference(n,k):null;}
    private static String digestOf(UrlValue v){return v==null?null:v.digest();}
    private static Boolean sameOf(UrlValue v){return v==null?null:v.sameDomain();}
    private UrlValue url(String raw,boolean boundHost){
        try{
            URI u=URI.create(raw);if(!Set.of("http","https").contains(u.getScheme())||u.isOpaque()||u.getHost()==null||u.getRawUserInfo()!=null||
                u.getRawFragment()!=null||raw.contains("\\")||raw.codePoints().anyMatch(c->Character.isISOControl(c)||Character.isWhitespace(c)))invalid();
            int port=u.getPort(),defaultPort=u.getScheme().equals("https")?443:80;
            if(port!=-1&&port!=defaultPort||!u.getRawAuthority().equals(u.getHost()+(port==-1?"":":"+port)))invalid();
            boolean same=binding.expectedDomain().equals(u.getHost());if(boundHost&&!same)fail(Reason.SCOPE_MISMATCH);
            return new UrlValue(hash(raw),same,u);
        }catch(Failure e){throw e;}catch(RuntimeException e){invalid();return null;}
    }
    private static Integer pathDepth(URI u){
        String p=u.getRawPath();if(p==null||p.contains("%")||p.contains("//")||!u.normalize().equals(u))return null;
        if(p.isEmpty()||p.equals("/"))return 0;
        if(!p.startsWith("/")||Arrays.stream(p.split("/",-1)).anyMatch(x->x.equals(".")||x.equals("..")))return null;
        return (int)Arrays.stream(p.split("/",-1)).filter(x->!x.isEmpty()).count();
    }
    private static int binaryCompare(String a,String b){return Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));}
    static String siteKey(String domain){return domain.startsWith("www.")?domain.substring(4):domain;}
    static String hash(String value){return hash(value.getBytes(StandardCharsets.UTF_8));}
    static String hash(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
    private static void invalid(){fail(Reason.INVALID_RESPONSE);}private static void fail(Reason r){throw new Failure(r);}
    private static void storedRun(String s){id(s);if("latest".equalsIgnoreCase(s))throw new IllegalArgumentException("Explicit stored run required");}
    private static void id(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid identifier");}
    private static void origin(URI u){
        if(u==null||!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            !("".equals(u.getRawPath())||"/".equals(u.getRawPath()))||u.getHost()==null||!u.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")||u.getHost().length()>253||
            u.getPort()==0||u.getPort()>65535||!u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))throw new IllegalArgumentException("Invalid HTTPS origin");
        for(String label:u.getHost().split("\\."))if(label.length()>63||label.endsWith("-"))throw new IllegalArgumentException("Invalid TLS host");
    }
}

