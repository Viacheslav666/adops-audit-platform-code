package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.domain.http.transport.CanonryGraphPinnedHttp11;
import ru.adops.domain.http.transport.CanonryGraphWorkflowTlsLab;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;

import static ru.adops.app.connector.canonry.CanonryGraphConnector.*;

/** Test-only synthetic provider JSON, exact six read requests, no real provider or user data. */
public final class CanonryGraphWorkflowFixture {
    private CanonryGraphWorkflowFixture(){}
    public static final List<Endpoint> ORDER=List.of(Endpoint.PROJECT,Endpoint.CRAWL,Endpoint.PAGES,Endpoint.EDGES,Endpoint.CRAWL_RECHECK,Endpoint.PROJECT_RECHECK);
    public static List<String> paths(Binding b,String providerRunId){
        return ORDER.stream().map(endpoint->{URI uri=exactUri(b,providerRunId,endpoint,null);return uri.getRawPath()+(uri.getRawQuery()==null?"":"?"+uri.getRawQuery());}).toList();
    }
    public static List<String> bodies(Binding b,String providerRunId){
        return ORDER.stream().map(endpoint->body(b,providerRunId,endpoint).toString()).toList();
    }
    public static Reply response(Binding b,Request request,Get get){return response(b,request.providerRunId(),get);}
    public static Reply response(Binding b,String providerRunId,Get get){return response(b,providerRunId,get,Instant.parse("2026-01-01T04:05:06Z"));}
    public static Reply response(Binding b,Request request,Get get,Instant observedAt){return response(b,request.providerRunId(),get,observedAt);}
    private static Reply response(Binding b,String providerRunId,Get get,Instant observedAt){
        if(!b.workspaceId().equals(get.workspaceId())||!b.projectId().equals(get.projectId())||!b.connectorId().equals(get.connectorId())||
            !b.credentialRef().equals(get.credentialRef())||!exactUri(b,providerRunId,get.endpoint(),null).equals(get.uri()))throw new Failure(Reason.SCOPE_MISMATCH);
        byte[] raw=body(b,providerRunId,get.endpoint(),observedAt).toString().getBytes(StandardCharsets.UTF_8);
        if(raw.length>get.maxBytes())throw new Failure(Reason.BODY_LIMIT);return new Reply(200,"application/json",null,raw,Instant.now());
    }
    public static ReadOnlyTransport transport(Binding b,String providerRunId,CanonryGraphWorkflowTlsLab lab,Runnable beforeDial){
        if(!b.origin().equals(URI.create("https://canonry.internal:8443"))&&!b.origin().equals(URI.create("https://canonry.internal:8443/")))throw new IllegalArgumentException("Dedicated TLS lab origin");
        var adapter=lab.adapter(new CanonryGraphPinnedHttp11.Config(b.origin(),new PublicAddress(new byte[]{10,1,2,3}),b.providerProjectName(),providerRunId,b.providerSiteKey()),beforeDial);
        return new CanonryGraphPinnedTransport(b,providerRunId,(w,p,c,ref,left)->"fixture_key-123".toCharArray(),adapter::get);
    }
    private static ObjectNode obj(){return JSON.createObjectNode();}
    private static ObjectNode inventory(String root){
        var v=obj().put("scope","selected-snapshot").put("total",2).put("eligible",2).put("excluded",0).put("urlVersions",0).put("urlVersionsNotFetched",3);
        v.putArray("excludedReasons");return v;
    }
    private static ObjectNode common(Binding b,String run,Instant observedAt){
        var v=obj().put("project",b.providerProjectName()).put("hasCrawlData",true).put("runId",run).put("complete",true).put("termination","complete");
        var selection=obj().put("reason","explicit-run").put("date",observedAt.atZone(ZoneOffset.UTC).toLocalDate().toString()).put("sameDateRunCount",1).put("ambiguousDate",false).put("candidatesTruncated",false);
        selection.putArray("candidates").add(obj().put("runId",run).put("createdAt",observedAt.toString()).put("complete",true).put("pages",2));v.set("runSelection",selection);return v;
    }
    private static ObjectNode page(Binding b,boolean root,String rootUrl,String childUrl){
        var v=obj().put("nodeKey",root?"fixture-root":"fixture-item").put("url",root?rootUrl:childUrl).put("site",b.providerSiteKey())
            .put("path",root?"/":"/catalog/item").put("parentPath",root?"/":"/catalog").put("discoverySource",root?"root":"link")
            .put("fetchState","html").put("httpStatus",200).put("indexabilityState","indexable").put("inventoryEligible",true).put("depth",root?0:1)
            .put("inboundUniqueEdges",root?0:1).put("outboundUniqueEdges",root?1:0).put("inboundOccurrences",root?0:2).put("outboundOccurrences",root?2:0);
        v.put("finalUrl",root?rootUrl:childUrl).putNull("canonicalUrl").putNull("urlVersionOf");return v;
    }
    public static ObjectNode body(Binding b,String providerRunId,Endpoint endpoint){return body(b,providerRunId,endpoint,Instant.parse("2026-01-01T04:05:06Z"));}
    private static ObjectNode body(Binding b,String providerRunId,Endpoint endpoint,Instant observedAt){
        String root="https://"+b.expectedDomain()+"/",child=root+"catalog/item?private=query";
        if(endpoint==Endpoint.PROJECT||endpoint==Endpoint.PROJECT_RECHECK)
            return obj().put("id",b.providerProjectId()).put("name",b.providerProjectName()).put("canonicalDomain",b.expectedDomain()).put("configRevision",3);
        ObjectNode v=common(b,providerRunId,observedAt);
        if(endpoint==Endpoint.CRAWL||endpoint==Endpoint.CRAWL_RECHECK){
            v.put("legacyAuditAvailable",false).put("runStatus","completed").put("requestedRootUrl",root).put("rootUrl",root).put("detailsAvailable",true)
                .put("crawlSchemaVersion","fixture-schema").put("engineVersion","fixture-engine").put("normalizationVersion","fixture-normalization")
                .put("indexabilityVersion","fixture-indexability").put("linkScoreVersion","fixture-linkscore");
            v.set("effectiveOptions",obj().put("maxPages",50));v.set("counts",obj().put("pagesDiscovered",2).put("pagesFetched",2).put("pagesEligible",2).put("edges",1).put("internalLinks",1).put("findings",0));
            v.set("inventorySummary",inventory(root));v.set("deadLinks",obj().put("state","disabled"));
            v.putArray("sites").add(obj().put("host",b.providerSiteKey()).put("main",true).put("rootUrl",root).put("pages",2).put("pagesEligible",2).put("pagesAudited",2).putNull("aggregateScore").putNull("error"));return v;
        }
        if(endpoint==Endpoint.PAGES){
            v.put("total",2).putNull("nextCursor").put("site",b.providerSiteKey()).putNull("healthStateFilter");v.set("inventorySummary",inventory(root));
            v.putArray("pages").add(page(b,true,root,child)).add(page(b,false,root,child));return v;
        }
        v.put("total",1).putNull("nextCursor").put("linkKind","all").put("templateDetection","applied-placement");
        var edge=obj().put("edgeKey","fixture-edge").put("sourceNodeKey","fixture-root").put("sourceUrl",root).put("targetNodeKey","fixture-item").put("targetUrl",child)
            .put("relation","anchor").put("internal",true).put("followable",true).put("occurrences",2).put("followableOccurrences",1).put("nofollowOccurrences",1)
            .put("isTemplate",false).put("templateRatio",0.5).put("templateSource","placement");
        edge.putArray("anchors").add("private anchor text");edge.set("placementOccurrences",obj().put("navigation",0).put("content",1).put("unknown",1));
        v.putArray("edges").add(edge);return v;
    }
}

