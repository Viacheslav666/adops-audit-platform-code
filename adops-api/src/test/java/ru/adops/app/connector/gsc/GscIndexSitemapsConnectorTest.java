package ru.adops.app.connector.gsc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;

final class GscIndexSitemapsConnectorTest {
    static final Instant NOW=Instant.parse("2026-12-23T12:00:00.123456789Z"),MICROS=Instant.parse("2026-12-23T12:00:00.123456Z");
    static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
    static final String DOMAIN="example.com",PREFIX="https://example.com/shop/",A=PREFIX+"a",B=PREFIX+"b",MAP=PREFIX+"map.xml",LIST=PREFIX+"list.xml";
    static final ObjectMapper J=new ObjectMapper();
    static Binding binding(String property,List<String> approved,List<String> inspect,boolean list,List<String> details){
        return new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),DOMAIN,property,approved,inspect,list,details);
    }
    static Binding all(){return binding(PREFIX,List.of(B,MAP,A,LIST),List.of(B,A),true,List.of(MAP));}
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static ObjectNode obj(){return J.createObjectNode();}
    static Response response(String raw){return new Response(200,"application/json; charset=UTF-8",bytes(raw),NOW);}
    static Response response(ObjectNode raw){return response(raw.toString());}
    static Failure failed(Reason reason,Runnable r){Failure f=assertThrows(Failure.class,r::run);assertEquals(reason,f.reason());return f;}
    static String detailPath(Request q){String path=q.uri().getRawPath();return URLDecoder.decode(path.substring(path.lastIndexOf('/')+1),StandardCharsets.UTF_8);}
    static String inspected(Request q){
        try{return J.readTree(q.body()).get("inspectionUrl").textValue();}catch(Exception e){throw new AssertionError();}
    }
    static ObjectNode property(Binding b){return obj().put("siteUrl",b.propertyId()).put("permissionLevel","siteFullUser");}
    static ObjectNode sitemap(String path){
        var out=obj().put("path",path).put("lastSubmitted","2026-12-01T04:05:06.123456789Z").put("lastDownloaded","2026-12-02T00:00:00+02:00")
            .put("isPending",false).put("isSitemapsIndex",true).put("type","sitemap").put("errors",0).put("warnings","9007199254740993");
        out.putArray("contents").add(obj().put("type","web").put("submitted","9223372036854775807").put("indexed",-99));return out;
    }
    static final class Fixture implements ReadOnlyTransport{
        final Binding binding;final List<Request> calls=new ArrayList<>();Function<Request,Response> override;
        Fixture(Binding b){binding=b;override=this::standard;}
        @Override public Response exchange(Request q){calls.add(q);return override.apply(q);}
        Response standard(Request q){
            return switch(q.endpoint()){
                case PROPERTY,PROPERTY_RECHECK->response(property(binding));
                case INSPECT->{
                    if(!inspected(q).equals(A))yield response("{\"inspectionResult\":{\"mobileUsabilityResult\":{\"verdict\":\"PASS\"}}}");
                    var status=obj().put("verdict","PASS").put("coverageState","Private provider coverage").put("robotsTxtState","ALLOWED")
                        .put("indexingState","INDEXING_ALLOWED").put("pageFetchState","SUCCESSFUL").put("lastCrawlTime","2026-12-10T01:02:03.123456789Z")
                        .put("googleCanonical","https://else.example/private?token=secret").put("userCanonical",A).put("crawledAs","MOBILE");
                    status.putArray("sitemap").add(MAP).add(MAP).add("malformed private ref").add("https://else.example/sitemap.xml");
                    var result=obj().put("inspectionResultLink","https://search.google.com/private-result");
                    result.set("indexStatusResult",status);result.set("richResultsResult",obj().put("verdict","FAIL").put("privateName","raw rich title"));
                    yield response((ObjectNode)obj().set("inspectionResult",result));
                }
                case SITEMAPS_LIST->{
                    var n=obj();var rows=n.putArray("sitemap");
                    rows.add(obj().put("path","https://foreign.example/private-map").put("errors","BAD_FOREIGN_METADATA"));
                    rows.add(sitemap(MAP).put("type","unknown private type"));
                    rows.add(obj().put("path",PREFIX+"unapproved.xml").put("warnings","bad"));
                    rows.add(sitemap(LIST));yield response(n);
                }
                case SITEMAP_GET->response(sitemap(detailPath(q)).put("isPending",true).putNull("errors").put("warnings","0").putNull("lastDownloaded"));
            };
        }
        Receipt run(){return new GscIndexSitemapsConnector(binding,this,CLOCK).importExisting();}
    }
    static List<Endpoint> endpoints(Fixture f){return f.calls.stream().map(Request::endpoint).toList();}
    @Test void exactScheduleEncodingAndRedactedReceipt(){
        Fixture f=new Fixture(all());Receipt r=f.run();
        assertEquals(List.of(Endpoint.PROPERTY,Endpoint.INSPECT,Endpoint.INSPECT,Endpoint.SITEMAPS_LIST,Endpoint.SITEMAP_GET,Endpoint.PROPERTY_RECHECK),endpoints(f));
        assertEquals("https://www.googleapis.com/webmasters/v3/sites/https%3A%2F%2Fexample.com%2Fshop%2F",f.calls.get(0).uri().toASCIIString());
        assertEquals("https://searchconsole.googleapis.com/v1/urlInspection/index:inspect",f.calls.get(1).uri().toASCIIString());
        assertEquals(Method.POST,f.calls.get(1).method());
        assertEquals("{\"inspectionUrl\":\""+A+"\",\"siteUrl\":\""+PREFIX+"\",\"languageCode\":\"en-US\"}",new String(f.calls.get(1).body(),StandardCharsets.UTF_8));
        assertEquals(B,inspected(f.calls.get(2)));
        assertEquals("https://www.googleapis.com/webmasters/v3/sites/https%3A%2F%2Fexample.com%2Fshop%2F/sitemaps/https%3A%2F%2Fexample.com%2Fshop%2Fmap.xml",f.calls.get(4).uri().toASCIIString());
        f.calls.stream().filter(q->q.method()==Method.GET).forEach(q->assertEquals(0,q.body().length));
        assertEquals(Mode.FIXTURE_ONLY,r.mode());assertFalse(r.productionEligible());assertFalse(r.authorizesMetricPass());assertEquals(PropertyType.URL_PREFIX,r.propertyType());
        assertEquals(sha(PREFIX),r.propertySha256());assertEquals(PermissionLevel.SITE_FULL_USER,r.permissionLevel());assertEquals(MICROS,r.startedAt());assertEquals(MICROS,r.finishedAt());
        assertEquals(2,r.inspectionRows().size());var a=r.inspectionRows().getFirst();assertEquals(sha(A),a.inspectionUrlSha256());assertEquals(2,a.sourceOrdinal());
        assertEquals(ProviderVerdict.PASS,a.providerVerdict().known());assertEquals(IndexingState.INDEXING_ALLOWED,a.indexingState().known());assertEquals(Instant.parse("2026-12-10T01:02:03.123456789Z"),a.lastCrawlTime());
        assertEquals(sha("Private provider coverage"),a.coverageStateSha256());assertFalse(a.googleCanonical().sameDomain());assertFalse(a.googleCanonical().sameApprovedUrl());assertTrue(a.userCanonical().sameApprovedUrl());assertTrue(a.userCanonical().equalInspectedUrl());
        assertEquals(4,a.sitemaps().reportedCount());assertEquals(a.sitemaps().retained().getFirst(),a.sitemaps().retained().get(1));assertNull(a.sitemaps().retained().get(2).sameDomain());assertFalse(a.sitemaps().exhaustive());
        assertFalse(a.referrers().present());assertNull(a.referrers().reportedCount());assertTrue(a.richResultsPresent());assertEquals(ProviderVerdict.FAIL,a.richResultsProviderVerdict().known());
        var b=r.inspectionRows().getLast();assertTrue(b.inspectionResultPresent());assertFalse(b.indexStatusPresent());assertNull(b.providerVerdict());assertNull(b.sitemaps());assertFalse(b.richResultsPresent());
        var list=r.sitemapList();assertTrue(list.present());assertEquals(4,list.reportedCount());assertEquals(2,list.retainedCount());assertEquals(2,list.omittedUnapprovedCount());assertEquals(0,list.omittedLocalCapCount());assertFalse(list.contentCoverageKnown());
        var lm=list.rows().getFirst();assertEquals(2,lm.ordinal());assertEquals(4,list.rows().getLast().ordinal());assertEquals(sha(MAP),lm.pathSha256());assertEquals("0",lm.errors());assertEquals("9007199254740993",lm.warnings());assertEquals("9223372036854775807",lm.contents().getFirst().submitted());assertEquals(sha("unknown private type"),lm.type().unknownSha256());
        var d=r.sitemapDetails().getFirst();assertNull(d.errors());assertEquals("0",d.warnings());assertTrue(d.isPending());assertNull(d.lastDownloaded());assertEquals(5,d.sourceOrdinal());
        for(int i=0;i<r.sources().size();i++){var q=f.calls.get(i);var e=r.sources().get(i);assertEquals(i+1,e.position());assertEquals(sha(q.method().name()+"\n"+q.uri().toASCIIString()+"\n"+sha(q.body())),e.requestSha256());assertEquals(MICROS,e.fetchedAt());}
        String normalized=r.toString();for(String privateValue:List.of("https://","Private provider coverage","private-result","malformed private ref","raw rich title","unknown private type","private-map","token=secret",PREFIX))assertFalse(normalized.contains(privateValue),privateValue);
        assertFalse(f.calls.get(1).toString().contains(A));assertFalse(f.binding.toString().contains(PREFIX));
    }
    @Test void scopePrefixDomainAndExactInventoryBeforeDispatch(){
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of("https://example.com/shopping/x"),List.of(),true,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding("sc-domain:example.com",List.of("https://sub.example.com/x"),List.of(),true,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of("http://example.com/shop/x"),List.of(),true,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding("sc-creator-profile:tiktok.com/user/xyz",List.of(),List.of(),true,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of(A,A),List.of(A),false,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of(A),List.of(B),false,List.of()));
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of(A),List.of(),false,List.of(MAP)));
        assertThrows(IllegalArgumentException.class,()->binding(PREFIX,List.of(A),List.of(),false,List.of()));
        var d=new Fixture(binding("sc-domain:example.com",List.of(A),List.of(A),false,List.of()));
        assertEquals(PropertyType.DOMAIN,d.run().propertyType());assertEquals("https://www.googleapis.com/webmasters/v3/sites/sc-domain%3Aexample.com",d.calls.getFirst().uri().toASCIIString());
        assertThrows(IllegalArgumentException.class,()->new Request(Endpoint.PROPERTY,Method.GET,URI.create("https://evil.example/"),new byte[0],100,READ_TIMEOUT));
    }
    @Test void permissionPropertyRecheckAndErrorsStopWithoutReplay(){
        Fixture unverified=new Fixture(all());unverified.override=q->response(property(unverified.binding).put("permissionLevel","siteUnverifiedUser"));
        failed(Reason.PERMISSION_DENIED,unverified::run);assertEquals(1,unverified.calls.size());
        Fixture missing=new Fixture(all());missing.override=q->response(obj().put("siteUrl",PREFIX));failed(Reason.PERMISSION_DENIED,missing::run);
        Fixture platform=new Fixture(all());platform.override=q->response(property(platform.binding).put("platformProperty","private-platform"));failed(Reason.PROPERTY_MISMATCH,platform::run);
        Fixture wrong=new Fixture(all());wrong.override=q->response(property(wrong.binding).put("siteUrl","https://other.example/"));failed(Reason.PROPERTY_MISMATCH,wrong::run);
        Fixture change=new Fixture(all());change.override=q->q.endpoint()==Endpoint.PROPERTY_RECHECK?response(property(change.binding).put("permissionLevel","siteRestrictedUser")):change.standard(q);
        Failure changed=failed(Reason.PERMISSION_CHANGED,change::run);assertEquals(6,changed.diagnostic().attemptedReads().size());
        for(var pair:Map.of(401,Reason.AUTH_OR_QUOTA_DENIED,403,Reason.AUTH_OR_QUOTA_DENIED,429,Reason.QUOTA,302,Reason.REDIRECT_DENIED,500,Reason.PROVIDER_ERROR).entrySet()){
            Fixture denied=new Fixture(all());denied.override=q->new Response(pair.getKey(),"application/json",bytes("{\"error\":\"private error\"}"),NOW);
            Failure e=failed(pair.getValue(),denied::run);assertEquals(1,denied.calls.size());assertEquals(pair.getKey(),e.diagnostic().attemptedReads().getFirst().status());assertFalse(e.toString().contains("private error"));assertFalse(e.diagnostic().toString().contains("private error"));
        }
    }
    @Test void indexedUnknownAndNonexhaustiveLists(){
        Binding b=binding(PREFIX,List.of(A),List.of(A),false,List.of());Fixture f=new Fixture(b);
        f.override=q->{if(q.endpoint()!=Endpoint.INSPECT)return f.standard(q);var status=obj().put("verdict","unexpected private enum").put("robotsTxtState","ROBOTS_TXT_STATE_UNSPECIFIED")
                .put("indexingState","BLOCKED_BY_ROBOTS_TXT").put("pageFetchState","NOT_FOUND").put("googleCanonical","https://EXAMPLE.com/shop/a")
                .put("userCanonical","mailto:private@example.com");
            var list=status.putArray("referringUrls");for(int i=0;i<101;i++)list.add("https://foreign.example/r"+i);status.putArray("sitemap");
            return response((ObjectNode)obj().set("inspectionResult",obj().set("indexStatusResult",status)));};
        var r=f.run().inspectionRows().getFirst();
        assertNull(r.providerVerdict().known());assertEquals(sha("unexpected private enum"),r.providerVerdict().unknownSha256());
        assertEquals(RobotsTxtState.ROBOTS_TXT_STATE_UNSPECIFIED,r.robotsTxtState().known());assertEquals(IndexingState.BLOCKED_BY_ROBOTS_TXT,r.indexingState().known());assertEquals(PageFetchState.NOT_FOUND,r.pageFetchState().known());
        assertNull(r.googleCanonical().sameDomain());assertNull(r.userCanonical().sameApprovedUrl());assertEquals(sha("mailto:private@example.com"),r.userCanonical().urlSha256());
        assertTrue(r.sitemaps().present());assertEquals(0,r.sitemaps().reportedCount());assertFalse(r.sitemaps().exhaustive());
        assertEquals(101,r.referrers().reportedCount());assertEquals(100,r.referrers().retained().size());assertEquals(1,r.referrers().omittedCount());assertFalse(r.referrers().exhaustive());
        assertNull(r.lastCrawlTime());assertNull(r.crawledAs().known());assertNull(r.crawledAs().unknownSha256());
    }
    @Test void sitemapAbsentEmptyDetailAndDuplicatePaths(){
        Binding b=binding(PREFIX,List.of(MAP),List.of(),true,List.of());Fixture f=new Fixture(b);f.override=q->q.endpoint()==Endpoint.SITEMAPS_LIST?response("{}"):f.standard(q);
        ListReceipt absent=f.run().sitemapList();assertFalse(absent.present());assertNull(absent.reportedCount());assertTrue(absent.rows().isEmpty());
        Fixture e=new Fixture(b);e.override=q->q.endpoint()==Endpoint.SITEMAPS_LIST?response("{\"sitemap\":[]}"):e.standard(q);
        assertTrue(e.run().sitemapList().present());assertEquals(0,e.run().sitemapList().reportedCount());
        Fixture duplicate=new Fixture(b);duplicate.override=q->q.endpoint()==Endpoint.SITEMAPS_LIST?response("{\"sitemap\":[{\"path\":\""+MAP+"\"},{\"path\":\""+MAP+"\"}]}"):duplicate.standard(q);
        failed(Reason.INVALID_RESPONSE,duplicate::run);assertEquals(2,duplicate.calls.size());
        Fixture malformed=new Fixture(b);malformed.override=q->q.endpoint()==Endpoint.SITEMAPS_LIST?response("{\"sitemap\":[{\"path\":\"mailto:private@example.com\"}]}"):malformed.standard(q);failed(Reason.INVALID_RESPONSE,malformed::run);
        Binding detail=binding(PREFIX,List.of(MAP),List.of(),false,List.of(MAP));Fixture mismatch=new Fixture(detail);
        mismatch.override=q->q.endpoint()==Endpoint.SITEMAP_GET?response(sitemap(LIST)):mismatch.standard(q);
        failed(Reason.PROPERTY_MISMATCH,mismatch::run);assertEquals(2,mismatch.calls.size());
    }
    @Test void strictDecimalLexemesAndDeprecatedIndexedIgnored(){
        Binding b=binding(PREFIX,List.of(MAP),List.of(),false,List.of(MAP));
        for(String bad:List.of("-0","-1","1e2","0.0","\"01\"","\"+1\"","\"9223372036854775808\"","true")){
            Fixture f=new Fixture(b);f.override=q->q.endpoint()==Endpoint.SITEMAP_GET?response("{\"path\":\""+MAP+"\",\"errors\":"+bad+"}"):f.standard(q);
            failed(Reason.INVALID_RESPONSE,f::run);
        }
        Fixture valid=new Fixture(b);valid.override=q->q.endpoint()==Endpoint.SITEMAP_GET?response("{\"path\":\""+MAP+"\",\"errors\":9223372036854775807,\"warnings\":\"0\",\"contents\":[{\"type\":\"web\",\"submitted\":0,\"indexed\":{\"ignored\":\"private\"}}]}"):valid.standard(q);
        var row=valid.run().sitemapDetails().getFirst();assertEquals("9223372036854775807",row.errors());assertEquals("0",row.warnings());assertEquals("0",row.contents().getFirst().submitted());
        Fixture nested=new Fixture(b);nested.override=q->q.endpoint()==Endpoint.SITEMAP_GET?response("{\"path\":\""+MAP+"\",\"contents\":[{\"type\":\"web\",\"submitted\":-0}]}"):nested.standard(q);failed(Reason.INVALID_RESPONSE,nested::run);
        Fixture duplicated=new Fixture(b);duplicated.override=q->q.endpoint()==Endpoint.SITEMAP_GET?response("{\"path\":\""+MAP+"\",\"contents\":[{\"type\":\"web\"},{\"type\":\"web\"}]}"):duplicated.standard(q);failed(Reason.INVALID_RESPONSE,duplicated::run);
        Fixture list=new Fixture(binding(PREFIX,List.of(MAP),List.of(),true,List.of()));
        list.override=q->q.endpoint()==Endpoint.SITEMAPS_LIST?response("{\"sitemap\":[{\"path\":\"https://else.example/x\",\"errors\":-0},{\"path\":\""+MAP+"\",\"errors\":-0}]}"):list.standard(q);failed(Reason.INVALID_RESPONSE,list::run);
    }
    @Test void malformedJsonTimestampTypesAndLimits(){
        Binding b=binding(PREFIX,List.of(A),List.of(A),false,List.of());
        for(String raw:List.of("{\"inspectionResult\":true}","{\"inspectionResult\":{},\"inspectionResult\":{}}","{\"inspectionResult\":{}} {}","{\"error\":{}}",
            "{\"inspectionResult\":{\"indexStatusResult\":{\"lastCrawlTime\":\"2027-01-01T00:00:00Z\"}}}",
            "{\"inspectionResult\":{\"indexStatusResult\":{\"lastCrawlTime\":\"2026-01-01\"}}}",
            "{\"inspectionResult\":{\"indexStatusResult\":{\"coverageState\":42}}}","{\"inspectionResult\":{\"indexStatusResult\":{\"sitemap\":[1]}}}",
            "{\"inspectionResult\":{\"indexStatusResult\":{\"coverageState\":\"\\uD800\"}}}")){
            Fixture f=new Fixture(b);f.override=q->q.endpoint()==Endpoint.INSPECT?response(raw):f.standard(q);failed(Reason.INVALID_RESPONSE,f::run);assertEquals(2,f.calls.size());
        }
        Fixture invalidUtf8=new Fixture(b);invalidUtf8.override=q->q.endpoint()==Endpoint.INSPECT?new Response(200,"application/json",new byte[]{(byte)0xff},NOW):invalidUtf8.standard(q);failed(Reason.INVALID_RESPONSE,invalidUtf8::run);
        Fixture future=new Fixture(b);future.override=q->new Response(200,"application/json",bytes(property(b).toString()),NOW.plusSeconds(1));failed(Reason.INVALID_RESPONSE,future::run);
        Fixture over=new Fixture(b);over.override=q->new Response(200,"application/json",new byte[MAX_BYTES+1],NOW);failed(Reason.LIMIT,over::run);assertEquals(1,over.calls.size());
        Fixture array=new Fixture(b);array.override=q->{if(q.endpoint()!=Endpoint.INSPECT)return array.standard(q);var status=obj();var links=status.putArray("sitemap");
            for(int i=0;i<1001;i++)links.add(MAP);return response((ObjectNode)obj().set("inspectionResult",obj().set("indexStatusResult",status)));};failed(Reason.INVALID_RESPONSE,array::run);
    }
    @Test void maximumCallsAggregateAndMonotonicNoRetry(){
        List<String> inspect=new ArrayList<>(),details=new ArrayList<>(),approved=new ArrayList<>();
        for(int i=0;i<20;i++)inspect.add(PREFIX+"i"+i);for(int i=0;i<5;i++)details.add(PREFIX+"s"+i+".xml");approved.addAll(inspect);approved.addAll(details);
        Binding b=binding(PREFIX,approved,inspect,true,details);Fixture full=new Fixture(b);full.override=q->switch(q.endpoint()){
            case PROPERTY,PROPERTY_RECHECK->response(property(b));case INSPECT->response("{\"inspectionResult\":{}}");case SITEMAPS_LIST->response("{\"sitemap\":[]}");case SITEMAP_GET->response(obj().put("path",detailPath(q)));};
        Receipt r=full.run();assertEquals(28,r.sources().size());assertEquals(20,r.inspectionRows().size());assertEquals(5,r.sitemapDetails().size());
        Fixture fat=new Fixture(b);fat.override=q->{ObjectNode out=q.endpoint()==Endpoint.PROPERTY||q.endpoint()==Endpoint.PROPERTY_RECHECK?property(b):(ObjectNode)obj().set("inspectionResult",obj());
            var pad=out.putArray("padding");for(int i=0;i<220;i++)pad.add("x".repeat(4090));return response(out);};
        failed(Reason.LIMIT,fat::run);assertTrue(fat.calls.size()<28);assertTrue(fat.calls.getLast().maxResponseBytes()<MAX_BYTES);
        AtomicLong nano=new AtomicLong();Fixture slow=new Fixture(b);slow.override=q->{nano.addAndGet(READ_TIMEOUT.toNanos());return slow.standard(q);};
        var timed=new GscIndexSitemapsConnector(b,slow,CLOCK,nano::get);
        failed(Reason.UNKNOWN_OUTCOME,timed::importExisting);assertEquals(1,slow.calls.size());
        AtomicLong total=new AtomicLong();Fixture many=new Fixture(b);many.override=q->{total.addAndGet(Duration.ofSeconds(9).toNanos());return q.endpoint()==Endpoint.PROPERTY?response(property(b)):response("{\"inspectionResult\":{}}");};
        failed(Reason.UNKNOWN_OUTCOME,()->new GscIndexSitemapsConnector(b,many,CLOCK,total::get).importExisting());assertTrue(many.calls.size()<=14);assertTrue(many.calls.getLast().timeout().compareTo(READ_TIMEOUT)<0);
    }
    @Test void immutableOrderingAndHashes(){
        Binding x=binding(PREFIX,List.of(A,B,MAP),List.of(B,A),true,List.of(MAP)),y=binding(PREFIX,List.of(MAP,B,A),List.of(A,B),true,List.of(MAP));
        var rx=new Fixture(x).run();var ry=new Fixture(y).run();assertEquals(rx.approvedInventorySha256(),ry.approvedInventorySha256());assertEquals(rx.selectionSha256(),ry.selectionSha256());
        var z=binding(PREFIX,List.of(A,B,MAP),List.of(A,B),false,List.of(MAP));assertNotEquals(rx.selectionSha256(),new Fixture(z).run().selectionSha256());
        assertEquals(List.of(A,B),x.inspectionUrls());assertThrows(UnsupportedOperationException.class,()->x.approvedUrls().add("x"));
    }
}

