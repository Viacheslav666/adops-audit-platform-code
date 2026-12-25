package ru.adops.app.connector.canonry;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.canonry.CanonryConnector.*;

class CanonryConnectorTest {
    static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),R=UUID.randomUUID();
    static final Clock NOW=Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"),ZoneOffset.UTC);
    static final String PROJECT="{\"id\":\"provider-project\",\"name\":\"site1\",\"canonicalDomain\":\"example.com\",\"configRevision\":3,\"displayName\":\"SECRET\"}";
    static final String SCORE="""
       {"project":"site1","runId":"run1","runStatus":"completed","runSelection":{"reason":"explicit-run"},"hasData":true,"aggregateScore":83,
        "auditedAt":"2026-12-23T10:00:00Z","pagesDiscovered":2,"pagesAudited":2,"pagesSkipped":0,"pagesErrored":0,"sites":[{"host":"example.com","main":true}]}
       """;
    static final String CRAWL="""
       {"project":"site1","runId":"run1","runStatus":"completed","hasCrawlData":true,"complete":true,"termination":"complete","detailsAvailable":true,
       "requestedRootUrl":"https://example.com/","rootUrl":"https://example.com/","crawlSchemaVersion":"1.0","engineVersion":"8.0.0","inventorySummary":{"total":2},
       "counts":{"pagesDiscovered":2,"pagesFetched":2,"pagesEligible":2,"findings":2},"sites":[{"host":"example.com","main":true}]}
       """;
    static final String PAGE="""
       {"nodeKey":"NODE","url":"https://example.com/PAGE?token=SECRET","canonicalUrl":"https://example.com/PAGE?token=SECRET","fetchState":"fetched",
        "httpStatus":200,"indexabilityState":"indexable","auditState":"audited","auditScore":83,"inventoryEligible":true,"healthState":"healthy","healthReason":"ok"}
       """;
    static final String ISSUE="""
       {"id":"ID","stableIdentity":true,"code":"robots.noindex","source":"page-finding","severity":null,"factorId":"robots","findingType":"missing",
       "disposition":"actionable","message":"UPSTREAM_SECRET","affectedPages":1,"examples":[{"url":"https://example.com/sensitive?token=SECRET"}],"examplesTruncated":false}
       """;
    static String pages(String rows,String cursor,int total){return "{\"project\":\"site1\",\"runId\":\"run1\",\"hasCrawlData\":true,\"complete\":true,\"termination\":\"complete\",\"inventorySummary\":{\"total\":"+total+"},\"total\":"+total+",\"nextCursor\":"+cursor+",\"pages\":["+rows+"]}";}
    static String issues(String rows,String cursor,int total){return "{\"project\":\"site1\",\"runId\":\"run1\",\"runStatus\":\"completed\",\"complete\":true,\"termination\":\"complete\",\"attemptId\":\"attempt1\",\"auditedAt\":\"2026-12-23T10:00:00Z\",\"state\":\"available\",\"coverage\":{\"pageFindings\":\"available\",\"crossPage\":\"available\",\"auditedPages\":2,\"pagesWithFindingEvidence\":2,\"pagesWithoutFindingEvidence\":0,\"omittedFindings\":0},\"total\":"+total+",\"nextCursor\":"+cursor+",\"issues\":["+rows+"]}";}
    static Binding binding(){return new Binding(W,P,C,URI.create("https://canonry.internal:8443"),"ref1",VERSION,"site1","provider-project","example.com");}
    static Request request(){return new Request(W,P,C,R,"run1");}
    static Reply reply(String json){return new Reply(200,"application/json; charset=utf-8",null,json.getBytes(StandardCharsets.UTF_8));}
    static String page(int n){return PAGE.replace("NODE","node"+n).replace("PAGE","page"+n);}
    static String issue(int n){return ISSUE.replace("ID","issue"+n);}
    static String data(Get g){return switch(g.endpoint()){
        case PROJECT,PROJECT_RECHECK->PROJECT;case SCORE->SCORE;case CRAWL->CRAWL;
        case PAGES->g.uri().getRawQuery().contains("cursor=")?pages(page(2),"null",2):pages(page(1),"\"pagecursor\"",2);
        case ISSUES->g.uri().getRawQuery().contains("cursor=")?issues(issue(2),"null",2):issues(issue(1),"\"issuecursor\"",2);};}
    static Receipt run(ReadOnlyTransport t){return new CanonryConnector(binding(),t,NOW).importExisting(request());}
    @Test void exactStoredRoutesAndCursorPagination(){
        var calls=new ArrayList<Get>();var r=run(g->{calls.add(g);assertEquals("ref1",g.credentialRef());assertFalse(g.toString().contains("ref1"));assertEquals("canonry.internal",g.uri().getHost());return reply(data(g));});
        assertEquals(8,calls.size());assertEquals("/api/v1/projects/site1",calls.getFirst().uri().getRawPath());
        assertEquals("/api/v1/projects/site1/agent-readiness",calls.get(1).uri().getRawPath());assertEquals("runId=run1",calls.get(1).uri().getRawQuery());
        assertEquals("/api/v1/projects/site1/agent-readiness/crawl",calls.get(2).uri().getRawPath());assertEquals("runId=run1&limit=100&sort=url&cursor=pagecursor",calls.get(4).uri().getRawQuery());
        assertEquals("runId=run1&limit=25&cursor=issuecursor",calls.get(6).uri().getRawQuery());
        assertEquals(83.0,r.score().aggregateScore());assertTrue(r.crawl().complete());assertEquals(2,r.pages().size());assertEquals(2,r.issues().size());
        assertEquals(CoverageState.COMPLETE_RETAINED,r.pageCoverage().state());assertEquals(IssueState.AVAILABLE,r.issueCoverage().state());assertFalse(r.authorizesMetricPass());
        assertEquals(8,r.sources().size());assertTrue(r.sources().stream().allMatch(s->s.rawResponseSha256().matches("[a-f0-9]{64}")));assertFalse(r.toString().contains("SECRET"));assertFalse(r.toString().contains("pagecursor"));
    }
    @Test void absentScoreIsNeverZeroAndPartialCrawlStillRead(){
        var r=run(g->{String value=data(g);if(g.endpoint()==Endpoint.SCORE)value=value.replace("\"hasData\":true","\"hasData\":false").replace("\"aggregateScore\":83","\"aggregateScore\":0").replace("\"auditedAt\":\"2026-12-23T10:00:00Z\"","\"auditedAt\":null").replace("\"pagesAudited\":2","\"pagesAudited\":0");
            value=value.replace("\"runStatus\":\"completed\"","\"runStatus\":\"partial\"").replace("\"complete\":true","\"complete\":false").replace("\"termination\":\"complete\"","\"termination\":\"max-pages\"").replace("\"state\":\"available\"","\"state\":\"partial\"");return reply(value);});
        assertFalse(r.score().hasData());assertNull(r.score().aggregateScore());assertEquals(RunStatus.PARTIAL,r.runStatus());assertFalse(r.crawl().complete());assertEquals("max-pages",r.crawl().termination());assertEquals(2,r.issues().size());
    }
    @Test void nonstandardPortIsNotSameDomainAndRootRejected(){
        var r=run(g->reply(g.endpoint()==Endpoint.PAGES?data(g).replace("https://example.com/","https://example.com:8443/"):data(g)));
        assertTrue(r.pages().stream().noneMatch(Page::sameDomain));
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.CRAWL?data(g).replace("https://example.com/","https://example.com:8443/"):data(g)))).reason());
    }
    @Test void scopeAndExplicitRunBeforeAnyTransport(){
        var c=new CanonryConnector(binding(),g->{fail("unexpected request");return null;},NOW);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->c.importExisting(new Request(UUID.randomUUID(),P,C,R,"run1"))).reason());
        for(String invalid:List.of("latest","../run","a?x","a/b","a%2fb"))assertThrows(IllegalArgumentException.class,()->new Request(W,P,C,R,invalid));
    }
    @Test void mismatchedProviderProjectAndRunOrDomainRejected(){
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(data(g).replace("provider-project","other-project")))).reason());
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(data(g).replace("\"run1\"","\"run2\"")))).reason());
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(data(g).replace("https://example.com/","https://foreign.invalid/")))).reason());
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.PROJECT_RECHECK?PROJECT.replace("\"configRevision\":3","\"configRevision\":4"):data(g)))).reason());
    }
    @Test void repeatedCursorDuplicateRowsChangingTotalAndMissingPageRejected(){
        assertEquals(Reason.INCONSISTENT_PAGINATION,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.PAGES?pages(page(1),"\"pagecursor\"",2):data(g)))).reason());
        assertEquals(Reason.INCONSISTENT_PAGINATION,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.PAGES?pages(page(1),"null",2):data(g)))).reason());
        assertEquals(Reason.INCONSISTENT_PAGINATION,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.ISSUES?issues(issue(1),"\"bad&param\"",2):data(g)))).reason());
        assertEquals(Reason.INCONSISTENT_PAGINATION,assertThrows(Failure.class,()->run(g->reply(g.endpoint()==Endpoint.PAGES&&g.uri().getRawQuery().contains("cursor")?pages(page(2),"null",3):data(g)))).reason());
    }
    @Test void boundedBatchesReturnHonestPartial(){
        AtomicInteger p=new AtomicInteger();var r=run(g->{if(g.endpoint()==Endpoint.CRAWL)return reply(CRAWL.replace("\"total\":2","\"total\":1000"));if(g.endpoint()==Endpoint.PAGES){int n=p.incrementAndGet();return reply(pages(page(n),"\"cursor"+n+"\"",1000));}return reply(data(g));});
        assertEquals(MAX_BATCHES,p.get());assertEquals(CoverageState.PARTIAL_LIMIT,r.pageCoverage().state());assertEquals(1000L,r.pageCoverage().total());assertEquals(MAX_BATCHES,r.pageCoverage().returned());
    }
    @Test void unavailableIssueCoverageNullIsNotCleanZero(){
        var unavailable=issues("","null",0).replace("\"state\":\"available\"","\"state\":\"unavailable\"").replace("\"pageFindings\":\"available\"","\"pageFindings\":\"unavailable\"").replace("\"crossPage\":\"available\"","\"crossPage\":\"unavailable\"").replace("\"total\":0","\"total\":null");
        var r=run(g->reply(g.endpoint()==Endpoint.ISSUES?unavailable:data(g)));assertEquals(CoverageState.UNAVAILABLE,r.issueListCoverage().state());assertNull(r.issueListCoverage().total());assertFalse(r.authorizesMetricPass());
    }
    @Test void statusAndJsonErrorsSafe(){
        for(int code:List.of(302,401,403,404,429,500)){
            Failure f=assertThrows(Failure.class,()->run(g->new Reply(code,"application/json",null,"SECRET".getBytes())));assertFalse(f.toString().contains("SECRET"));
            assertEquals(switch(code){case 302->Reason.REDIRECT_DENIED;case 401,403->Reason.AUTH_DENIED;case 404->Reason.NOT_FOUND;case 429->Reason.RATE_LIMITED;default->Reason.HTTP_ERROR;},f.reason());}
        assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->run(g->reply(data(g)+" {}"))).reason());
        assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->run(g->reply(PROJECT.replace("\"configRevision\":3","\"configRevision\":3,\"configRevision\":3")))).reason());
        assertEquals(Reason.BODY_LIMIT,assertThrows(Failure.class,()->new Reply(200,"application/json",null,new byte[MAX_BYTES+1])).reason());
    }
}
