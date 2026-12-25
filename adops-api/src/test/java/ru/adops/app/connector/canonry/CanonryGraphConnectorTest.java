package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.canonry.CanonryGraphConnector.*;

final class CanonryGraphConnectorTest {
    static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z"),OBSERVED=Instant.parse("2026-12-01T04:05:06Z");
    static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
    static final String DOMAIN="www.example.com",SITE="example.com",ROOT="https://"+DOMAIN+"/";
    static final String SELECTION=Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
    static Binding binding(){return new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"secret_ref",VERSION,"project1","provider_id",DOMAIN,SITE,UUID.randomUUID());}
    static Request request(Binding b){return new Request(b.workspaceId(),b.projectId(),b.connectorId(),UUID.randomUUID(),"run1");}
    static ObjectNode obj(){return JSON.createObjectNode();}
    static byte[] bytes(JsonNode n){try{return JSON.writeValueAsBytes(n);}catch(Exception e){throw new AssertionError(e);}}
    static ObjectNode selection(int pageCount,boolean complete){var v=obj().put("reason","explicit-run").put("date","2026-12-01").put("sameDateRunCount",1).put("ambiguousDate",false).put("candidatesTruncated",false);
        v.putArray("candidates").add(obj().put("runId","run1").put("createdAt",OBSERVED.toString()).put("complete",complete).put("pages",pageCount));return v;}
    static String cursor(int offset,boolean pages,String key){ObjectNode n=obj().put("offset",offset);if(pages)n.put("selectionKey",key);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(n));}
    static final class Fixture implements ReadOnlyTransport {
        final Binding b;final Request r;final int pageCount,edgeCount;final boolean complete;
        final List<Get> requests=new ArrayList<>();final Map<Endpoint,Integer> calls=new EnumMap<>(Endpoint.class);
        BiFunction<Get,ObjectNode,ObjectNode> mutate=(q,n)->n;
        Fixture(Binding b,Request r,int pages,int edges,boolean complete){this.b=b;this.r=r;this.pageCount=pages;this.edgeCount=edges;this.complete=complete;}
        ObjectNode inventory(){
            var v=obj().put("scope","selected-snapshot").put("total",pageCount+1).put("eligible",pageCount).put("excluded",1).put("urlVersions",1).put("urlVersionsNotFetched",7);
            v.putArray("excludedReasons").add(obj().put("healthReason","canonical-to-other").put("pages",1).put("exampleUrl",ROOT+"private-example"));return v;
        }
        ObjectNode common(){return obj().put("project",b.providerProjectName()).put("hasCrawlData",true).put("runId",r.providerRunId()).put("complete",complete)
            .put("termination",complete?"complete":"max-pages").set("runSelection",selection(pageCount,complete));}
        ObjectNode project(){return obj().put("id",b.providerProjectId()).put("name",b.providerProjectName()).put("canonicalDomain",b.expectedDomain()).put("configRevision",3);}
        ObjectNode crawl(){
            var v=common();v.put("legacyAuditAvailable",false).put("runStatus",complete?"completed":"partial").put("requestedRootUrl",ROOT).put("rootUrl",ROOT).put("detailsAvailable",true)
                .put("crawlSchemaVersion","private-schema-v1").put("engineVersion","engine1").put("normalizationVersion","norm1").put("indexabilityVersion","index1").put("linkScoreVersion","links1");
            v.set("effectiveOptions",obj().put("maxPages",999).put("privateSourceHint","private-option"));v.set("inventorySummary",inventory());
            v.set("counts",obj().put("pagesDiscovered",pageCount+7).put("pagesFetched",pageCount).put("pagesEligible",pageCount).put("edges",edgeCount+2).put("internalLinks",edgeCount).put("findings",0));
            v.set("deadLinks",obj().put("state","disabled"));v.putArray("sites").add(obj().put("host",SITE).put("main",true).put("rootUrl",ROOT).put("pages",pageCount).put("pagesEligible",pageCount).put("pagesAudited",pageCount).putNull("aggregateScore").putNull("error"));return v;
        }
        static String node(int i){return String.format(Locale.ROOT,"n%04d",i);}
        static String url(int i){return i==0?ROOT:ROOT+String.format(Locale.ROOT,"p%04d",i)+(i==1?"?private=query":"");}
        static ObjectNode page(int i){
            var v=obj().put("nodeKey",node(i)).put("url",url(i)).put("site",SITE).put("path",i==0?"/":"/private-p"+i).put("parentPath","/")
                .put("discoverySource",i==0?"root":i==1?"link":"future-source").put("fetchState","html").put("httpStatus",200)
                .put("indexabilityState","indexable").put("inventoryEligible",true).put("depth",i==0?0:1).put("inboundUniqueEdges",1).put("outboundUniqueEdges",2).put("inboundOccurrences",2).put("outboundOccurrences",3);
            v.putNull("canonicalUrl").putNull("urlVersionOf").putNull("finalUrl");
            if(i==1)v.put("canonicalUrl","https://foreign.example/private-canonical").put("finalUrl",url(i)).put("urlVersionOf",ROOT+"p0001");return v;
        }
        static ObjectNode edge(int i){
            var v=obj().put("edgeKey",String.format(Locale.ROOT,"e%04d",i)).put("sourceNodeKey",node(0)).put("sourceUrl",url(0))
                .put("targetNodeKey",node(1)).put("targetUrl",url(1)).put("relation",i==0?"anchor":i==1?"link":"future-relation")
                .put("internal",true).put("followable",true).put("occurrences",2).put("followableOccurrences",1).put("nofollowOccurrences",1)
                .put("isTemplate",false).put("templateRatio",0.5).put("templateSource","placement");
            v.putArray("anchors").add("private anchor text");v.set("placementOccurrences",obj().put("navigation",0).put("content",1).put("unknown",1));return v;
        }
        ObjectNode pages(int offset){
            var v=common();v.put("total",pageCount).put("site",SITE).putNull("healthStateFilter");v.set("inventorySummary",inventory());var rows=v.putArray("pages");
            int end=Math.min(pageCount,offset+PAGE_LIMIT);for(int i=offset;i<end;i++)rows.add(page(i));
            if(end<pageCount)v.put("nextCursor",cursor(end,true,SELECTION));else v.putNull("nextCursor");return v;
        }
        ObjectNode edges(int offset){
            var v=common();v.put("total",edgeCount).put("linkKind","all").put("templateDetection","applied-placement");var rows=v.putArray("edges");
            int end=Math.min(edgeCount,offset+EDGE_LIMIT);for(int i=offset;i<end;i++)rows.add(edge(i));
            if(end<edgeCount)v.put("nextCursor",cursor(end,false,null));else v.putNull("nextCursor");return v;
        }
        int offset(Get q){String query=q.uri().getRawQuery();if(query==null||!query.contains("&cursor="))return 0;
            String value=query.substring(query.indexOf("&cursor=")+8);return readJson(Base64.getUrlDecoder().decode(value)).get("offset").intValue();}
        ObjectNode response(Get q){
            return switch(q.endpoint()){case PROJECT,PROJECT_RECHECK->project();case CRAWL,CRAWL_RECHECK->crawl();case PAGES->pages(offset(q));case EDGES->edges(offset(q));};
        }
        @Override public Reply get(Get q){requests.add(q);calls.merge(q.endpoint(),1,Integer::sum);
            return new Reply(200,"application/json; charset=UTF-8","identity",bytes(mutate.apply(q,response(q))),NOW);}
        Receipt run(){return new CanonryGraphConnector(b,this,CLOCK).importExisting(r);}
    }
    static Fixture fixture(int pages,int edges,boolean complete){Binding b=binding();return new Fixture(b,request(b),pages,edges,complete);}
    static String seq(Fixture f){return f.requests.stream().map(g->g.endpoint().name()).reduce((a,b)->a+","+b).orElse("");}
    static void denied(Reason why,Fixture f){assertEquals(why,assertThrows(Failure.class,f::run).reason());}
    @Test void sixExactReadsAndRedactedGraph(){
        Fixture f=fixture(2,1,true);Receipt r=f.run();
        assertEquals("PROJECT,CRAWL,PAGES,EDGES,CRAWL_RECHECK,PROJECT_RECHECK",seq(f));
        assertEquals("/api/v1/projects/project1/agent-readiness/crawl/pages?runId=run1&site=example.com&urlVersions=include&sort=url&limit=100",f.requests.get(2).uri().getRawPath()+"?"+f.requests.get(2).uri().getRawQuery());
        assertEquals("runId=run1&followable=true&linkKind=all&limit=200",f.requests.get(3).uri().getRawQuery());
        assertEquals(new ListCoverage(CoverageState.COMPLETE_RETAINED,2,2),r.pagesCoverage());
        assertEquals(new ListCoverage(CoverageState.COMPLETE_RETAINED,1,1),r.edgesCoverage());assertTrue(r.crawl().complete());
        assertEquals(3L,r.crawl().inventory().total());assertEquals(7L,r.crawl().inventory().urlVersionsNotFetched());assertEquals(OBSERVED,r.observedAt());
        assertEquals(ObservationBasis.SELECTED_RUN_CREATED_AT,r.observationBasis());assertEquals(f.b.configVersionId(),r.configVersionId());
        assertEquals(hash("n0000"),r.crawl().rootNodeSha256());assertEquals(hash(Fixture.url(1)),r.pages().get(1).urlSha256());assertTrue(r.pages().get(1).hasQuery());
        assertFalse(r.pages().get(1).canonicalSameDomain());assertEquals(hash("https://foreign.example/private-canonical"),r.pages().get(1).canonicalUrlSha256());
        assertEquals(1,r.edges().getFirst().anchorSamplesCount());assertEquals(Relation.ANCHOR,r.edges().getFirst().relation());assertFalse(r.authorizesMetricPass());
        assertEquals(hash("private-schema-v1"),r.crawl().versions().crawlSchemaSha256());
        for(int i=0;i<6;i++){SourceEvidence e=r.sources().get(i);assertEquals(hash(f.requests.get(i).uri().toASCIIString()),e.requestSha256());assertEquals(NOW,e.fetchedAt());}
        String rendered=r.toString();for(String privateValue:List.of("private=query","private anchor text","private-canonical","private-p1","private-option","private-schema-v1",ROOT,"secret_ref",SELECTION))assertFalse(rendered.contains(privateValue),privateValue);
    }
    @Test void independentCapsAndCrawlCompleteness(){
        Fixture f=fixture(501,1001,true);Receipt r=f.run();
        assertEquals(14,f.requests.size());assertEquals(new ListCoverage(CoverageState.PARTIAL_LIMIT,501,500),r.pagesCoverage());assertEquals(new ListCoverage(CoverageState.PARTIAL_LIMIT,1001,1000),r.edgesCoverage());
        assertTrue(r.crawl().complete());assertEquals(500,r.pages().getLast().ordinal());assertEquals(1000,r.edges().getLast().ordinal());
        var partial=fixture(2,1,false).run();assertFalse(partial.crawl().complete());assertEquals(RunStatus.PARTIAL,partial.runStatus());assertEquals(CoverageState.COMPLETE_RETAINED,partial.pagesCoverage().state());
    }
    @Test void identitySiteScopeAndMissingDetails(){
        Fixture project=fixture(2,1,true);project.mutate=(q,n)->{if(q.endpoint()==Endpoint.PROJECT)n.put("id","foreign");return n;};denied(Reason.SCOPE_MISMATCH,project);assertEquals(1,project.requests.size());
        Fixture root=fixture(2,1,true);root.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL)n.put("rootUrl","https://example.com/");return n;};denied(Reason.SCOPE_MISMATCH,root);assertEquals(2,root.requests.size());
        Fixture multi=fixture(2,1,true);multi.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL)((ArrayNode)n.get("sites")).add(obj().put("host","other.example"));return n;};assertThrows(Failure.class,multi::run);
        Fixture missing=fixture(2,1,true);missing.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL)n.put("detailsAvailable",false);return n;};denied(Reason.SOURCE_UNAVAILABLE,missing);
        Fixture latest=fixture(2,1,true);latest.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL)((ObjectNode)n.get("runSelection")).put("reason","latest-date-complete");return n;};denied(Reason.SCOPE_MISMATCH,latest);
        Fixture page=fixture(2,1,true);page.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)((ObjectNode)n.get("pages").get(1)).put("url","https://example.com/p0001");return n;};denied(Reason.SCOPE_MISMATCH,page);
        Fixture edge=fixture(2,1,true);edge.mutate=(q,n)->{if(q.endpoint()==Endpoint.EDGES)((ObjectNode)n.get("edges").get(0)).put("targetUrl","https://other.example/");return n;};denied(Reason.SCOPE_MISMATCH,edge);
        assertThrows(IllegalArgumentException.class,()->new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),URI.create("https://canonry.internal"),"ref",VERSION,"p","id",DOMAIN,DOMAIN,UUID.randomUUID()));
    }
    @Test void offsetSelectionAndTotalsStrict(){
        Fixture badOffset=fixture(101,1,true);badOffset.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)n.put("nextCursor",cursor(99,true,SELECTION));return n;};denied(Reason.INCONSISTENT_PAGINATION,badOffset);assertEquals(3,badOffset.requests.size());
        Fixture legacy=fixture(101,1,true);legacy.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)n.put("nextCursor",cursor(100,false,null));return n;};denied(Reason.INCONSISTENT_PAGINATION,legacy);
        Fixture key=fixture(201,1,true);key.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES&&key.offset(q)==100){byte[] other=new byte[32];other[0]=1;n.put("nextCursor",cursor(200,true,Base64.getUrlEncoder().withoutPadding().encodeToString(other)));}return n;};denied(Reason.INCONSISTENT_PAGINATION,key);
        Fixture total=fixture(101,1,true);total.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES&&total.offset(q)==100)n.put("total",102);return n;};denied(Reason.INCONSISTENT_PAGINATION,total);
        Fixture edge=fixture(2,201,true);edge.mutate=(q,n)->{if(q.endpoint()==Endpoint.EDGES)n.put("nextCursor",cursor(199,false,null));return n;};denied(Reason.INCONSISTENT_PAGINATION,edge);
        Fixture shortBatch=fixture(101,1,true);shortBatch.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES){((ArrayNode)n.get("pages")).remove(99);n.put("nextCursor",cursor(99,true,SELECTION));}return n;};denied(Reason.INCONSISTENT_PAGINATION,shortBatch);
        Fixture empty=fixture(101,1,true);empty.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)n.putArray("pages");return n;};denied(Reason.INCONSISTENT_PAGINATION,empty);
    }
    @Test void exactNodeAndEdgeCrossBindingAndUnknowns(){
        Fixture nodes=fixture(2,1,true);nodes.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)((ObjectNode)n.get("pages").get(1)).put("nodeKey","n0000");return n;};denied(Reason.INCONSISTENT_PAGINATION,nodes);
        Fixture duplicateUrl=fixture(2,0,true);duplicateUrl.mutate=(q,n)->{if(q.endpoint()==Endpoint.PAGES)((ObjectNode)n.get("pages").get(1)).put("url",ROOT);return n;};Receipt d=duplicateUrl.run();assertNull(d.crawl().rootNodeSha256());assertEquals(2,d.pages().size());
        Fixture zero=fixture(2,1,true);zero.mutate=(q,n)->{if(q.endpoint()==Endpoint.EDGES)((ObjectNode)n.get("edges").get(0)).put("occurrences",0).put("followableOccurrences",0).put("nofollowOccurrences",0);return n;};denied(Reason.INVALID_RESPONSE,zero);
        Fixture cross=fixture(2,1,true);cross.mutate=(q,n)->{if(q.endpoint()==Endpoint.EDGES)((ObjectNode)n.get("edges").get(0)).put("targetUrl",ROOT+"wrong");return n;};denied(Reason.SCOPE_MISMATCH,cross);
        Fixture unknown=fixture(2,3,true);unknown.mutate=(q,n)->{if(q.endpoint()==Endpoint.EDGES){var row=(ObjectNode)n.get("edges").get(0);row.remove("targetNodeKey");row.putNull("isTemplate").putNull("templateRatio").put("templateSource","unmeasured").putNull("placementOccurrences");}return n;};
        Receipt r=unknown.run();assertNull(r.edges().getFirst().targetNodeKeySha256());assertNull(r.edges().getFirst().isTemplate());assertEquals(Relation.LEGACY_LINK,r.edges().get(1).relation());assertEquals(Relation.UNKNOWN,r.edges().get(2).relation());
    }
    @Test void recheckImmutableMetadataAndProjectRevision(){
        Fixture options=fixture(2,1,true);options.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL_RECHECK)((ObjectNode)n.get("effectiveOptions")).put("maxPages",1000);return n;};denied(Reason.INCONSISTENT_PAGINATION,options);
        Fixture project=fixture(2,1,true);project.mutate=(q,n)->{if(q.endpoint()==Endpoint.PROJECT_RECHECK)n.put("configRevision",4);return n;};denied(Reason.SCOPE_MISMATCH,project);
        Fixture candidates=fixture(2,1,true);candidates.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL_RECHECK){var v=(ObjectNode)n.get("runSelection");v.put("sameDateRunCount",2).put("ambiguousDate",true);((ArrayNode)v.get("candidates")).add(obj().put("runId","other").put("createdAt","2026-12-01T05:06:07Z").put("complete",true).put("pages",1));}return n;};assertEquals(OBSERVED,candidates.run().observedAt());
        Fixture legacy=fixture(2,1,true);legacy.mutate=(q,n)->{if(q.endpoint()==Endpoint.CRAWL||q.endpoint()==Endpoint.CRAWL_RECHECK)n.remove("sites");return n;};assertFalse(legacy.run().crawl().siteRecorded());
    }
    @Test void jsonBodyAndHttpFailureNoRetry(){
        Binding b=binding();Request request=request(b);int[] calls={0};
        var c=new CanonryGraphConnector(b,q->{calls[0]++;return new Reply(302,"application/json",null,new byte[0],NOW);},CLOCK);
        assertEquals(Reason.REDIRECT_DENIED,assertThrows(Failure.class,()->c.importExisting(request)).reason());assertEquals(1,calls[0]);
        for(byte[] malformed:List.of(new byte[]{(byte)0xff}, "{\"a\":1,\"a\":2}".getBytes(StandardCharsets.UTF_8), "{\"a\":\"\\uD800\"}".getBytes(StandardCharsets.UTF_8))){
            var bad=new CanonryGraphConnector(b,q->new Reply(200,"application/json",null,malformed,NOW),CLOCK);assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->bad.importExisting(request)).reason());
        }
        Fixture fat=fixture(2,1,true);fat.mutate=(q,n)->{var extra=n.putArray("padding");for(int i=0;i<100;i++)extra.add("x".repeat(8190));return n;};denied(Reason.BODY_LIMIT,fat);assertTrue(fat.requests.size()<=6);assertTrue(fat.requests.getLast().maxBytes()<MAX_BYTES);
    }
    @Test void pinnedDispatchExactSequenceAndCredentialRotation(){
        Binding b=binding();Request r=request(b);Fixture f=new Fixture(b,r,2,1,true);List<char[]> arrays=new ArrayList<>();int[] reads={0};
        CanonryGraphPinnedTransport.ReadClient fake=(route,cursor,key,timeout,cap)->{
            reads[0]++;assertTrue(timeout>0&&timeout<=10000);assertTrue(cap<=MAX_BYTES);
            var endpoint=Endpoint.valueOf(route.name());var uri=exactUri(b,r.providerRunId(),endpoint,cursor);var q=new Get(b.workspaceId(),b.projectId(),b.connectorId(),uri,b.credentialRef(),endpoint,Duration.ofMillis(timeout),cap);
            return new ru.adops.domain.http.transport.CanonryGraphPinnedHttp11.Reply(200,"application/json",null,bytes(f.response(q)));
        };
        // Use the real clock for trusted completion stamps in this local pure transport harness.
        var transport=new CanonryGraphPinnedTransport(b,r.providerRunId(),(w,p,c,ref,left)->{char[] k="fixture_key-123".toCharArray();arrays.add(k);return k;},fake);
        Receipt done=new CanonryGraphConnector(b,transport,Clock.systemUTC()).importExisting(r);assertEquals(6,reads[0]);assertEquals(6,done.sources().size());
        for(char[] k:arrays)for(char ch:k)assertEquals('\0',ch);
        var invalid=new CanonryGraphPinnedTransport(b,r.providerRunId(),(w,p,c,ref,left)->{throw new AssertionError("no secret");},fake);
        Get wrong=new Get(b.workspaceId(),b.projectId(),b.connectorId(),exactUri(b,r.providerRunId(),Endpoint.PAGES,null),b.credentialRef(),Endpoint.PAGES,READ_TIMEOUT,MAX_BYTES);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->invalid.get(wrong)).reason());
        int[] rotation={0};var rotated=new CanonryGraphPinnedTransport(b,r.providerRunId(),(w,p,c,ref,left)->(++rotation[0]==1?"first-key":"new-key").toCharArray(),fake);
        assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->new CanonryGraphConnector(b,rotated,Clock.systemUTC()).importExisting(r)).reason());assertEquals(7,reads[0]);
        var pureRejected=new CanonryGraphPinnedTransport(b,r.providerRunId(),(w,p,c,ref,left)->"fixture_key".toCharArray(),(route,cur,key,timeout,cap)->new ru.adops.domain.http.transport.CanonryGraphPinnedHttp11.Reply(200,"application/json",null,bytes(obj().put("id","foreign").put("name","project1").put("canonicalDomain",DOMAIN).put("configRevision",3))));
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->new CanonryGraphConnector(b,pureRejected,Clock.systemUTC()).importExisting(r)).reason());
        Get wouldBeNext=new Get(b.workspaceId(),b.projectId(),b.connectorId(),exactUri(b,r.providerRunId(),Endpoint.CRAWL,null),b.credentialRef(),Endpoint.CRAWL,READ_TIMEOUT,MAX_BYTES);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->pureRejected.get(wouldBeNext)).reason());
    }
}

