package ru.adops.app.connector.crawlseo;

import org.junit.jupiter.api.Test;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;

class CrawlSeoConnectorTest {
    private static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID(),R=UUID.randomUUID();
    private static final Clock NOW=Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"),ZoneOffset.UTC);
    private static final String ONE="""
      {"site":{"id":"site1","domain":"example.com","gscProperty":null},
       "crawl":{"id":"crawl1","status":"COMPLETED","startedAt":"2026-12-23T10:00:00Z",
                "finishedAt":"2026-12-23T10:01:00Z","pagesFound":12,"issuesFound":8,"healthScore":80,"error":null},
       "total":1,"bySeverity":{"CRITICAL":0,"WARNING":1,"INFO":0},"noindexPages":0,"noindexWarning":null,
       "issues":[{"type":"MISSING_TITLE","severity":"WARNING","url":"https://example.com/a?token=SECRET","message":"UPSTREAM_SECRET"}]}
      """;
    private static Binding binding() { return new Binding(W,P,C,URI.create("https://crawlseo.internal:8443"),"credential1",VERSION,"site1","example.com"); }
    private static Request request(int limit) { return new Request(W,P,C,R,"crawl1",limit); }
    private static Reply reply(String json) { return new Reply(200,"application/json; charset=utf-8",null,json.getBytes(StandardCharsets.UTF_8)); }
    private static Receipt parse(String json,int limit) { return new CrawlSeoConnector(binding(),g->reply(json),NOW).importExisting(request(limit)); }
    private static void fail(Reason reason,String json) {
        assertEquals(reason,assertThrows(Failure.class,()->parse(json,500)).reason());
    }
    @Test void exactOneGetAndNormalizedReceipt() throws Exception {
        AtomicInteger calls=new AtomicInteger();
        Receipt receipt=new CrawlSeoConnector(binding(),g->{
            calls.incrementAndGet(); assertEquals("https://crawlseo.internal:8443/api/v1/sites/site1/crawls/crawl1/issues?limit=500",g.uri().toString());
            assertEquals("credential1",g.credentialRef()); assertEquals(MAX_BYTES,g.maxBytes()); assertEquals(TIMEOUT,g.timeout());
            assertFalse(g.toString().contains("credential1")); return reply(ONE);
        },NOW).importExisting(request(500));
        assertEquals(1,calls.get()); assertEquals(R,receipt.runId()); assertEquals(VERSION,receipt.sourceVersion());
        assertEquals(Coverage.COMPLETE_VISIBLE_ISSUE_LIST,receipt.coverage()); assertEquals(8,receipt.providerIssuesFound());
        assertEquals(1,receipt.visibleTotal()); assertEquals(IssueType.MISSING_TITLE,receipt.issues().getFirst().type());
        assertTrue(receipt.issues().getFirst().sameDomain()); assertFalse(receipt.authorizesMetricPass());
        assertFalse(receipt.toString().contains("SECRET"));
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ONE.getBytes(StandardCharsets.UTF_8))),receipt.rawResponseSha256());
        assertThrows(UnsupportedOperationException.class,()->receipt.issues().clear());
    }
    @Test void scopeAndExplicitIdsBeforeTransport() {
        CrawlSeoConnector connector=new CrawlSeoConnector(binding(),g->{ org.junit.jupiter.api.Assertions.fail("Transport must not be called"); return null; },NOW);
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->connector.importExisting(new Request(UUID.randomUUID(),P,C,R,"crawl1",1))).reason());
        for(String bad:new String[]{"latest","../x","%2e","a/b","a?x","a#x","//evil.test",""})
            assertThrows(IllegalArgumentException.class,()->new Request(W,P,C,R,bad,1));
        assertThrows(IllegalArgumentException.class,()->request(501));
        assertThrows(IllegalArgumentException.class,()->request(0));
    }
    @Test void invalidAdminOriginAndVersion() {
        for(String bad:new String[]{"http://crawlseo.internal","https://user@crawlseo.internal","https://crawlseo.internal/a","https://crawlseo.internal?x","https://crawlseo.internal#x","https://127.0.0.1","https://crawlseo.internal:0"})
            assertThrows(IllegalArgumentException.class,()->new Binding(W,P,C,URI.create(bad),"ref",VERSION,"site1","example.com"));
        assertThrows(IllegalArgumentException.class,()->new Binding(W,P,C,binding().origin(),"ref","main","site1","example.com"));
    }
    @Test void siteAndCrawlMismatch() {
        fail(Reason.SCOPE_MISMATCH,ONE.replace("\"site1\"","\"site2\""));
        fail(Reason.SCOPE_MISMATCH,ONE.replace("\"crawl1\"","\"crawl2\""));
        fail(Reason.SCOPE_MISMATCH,ONE.replace("\"example.com\"","\"www.example.com\""));
        fail(Reason.CRAWL_NOT_COMPLETED,ONE.replace("COMPLETED","RUNNING"));
    }
    @Test void partialLimitAndInconsistentProviderRowCounts() {
        String two=ONE.replace("\"total\":1","\"total\":2").replace("\"WARNING\":1","\"WARNING\":2");
        assertEquals(Coverage.PARTIAL_LIMIT,parse(two,1).coverage());
        assertEquals(Coverage.PARTIAL_INCONSISTENT_COUNTS,parse(two,500).coverage());
        fail(Reason.INVALID_RESPONSE,ONE.replace("\"total\":1","\"total\":2"));
        fail(Reason.INVALID_RESPONSE,ONE.replace("\"healthScore\":80","\"healthScore\":101"));
    }
    @Test void noindexSummaryPreservedNeverPass() {
        Receipt r=parse(ONE.replace("\"noindexPages\":0,\"noindexWarning\":null",
                "\"noindexPages\":10,\"noindexWarning\":{\"noindexPages\":9,\"fetchedPages\":10,\"message\":\"secret\"}"),500);
        assertEquals(10,r.noindexPages()); assertEquals(new NoindexWarning(9,10),r.noindexWarning()); assertFalse(r.authorizesMetricPass());
        assertFalse(r.toString().contains("secret"));
    }
    @Test void foreignOrMalformedIssueUrlIsNeverFollowedOrExposed() {
        Receipt r=parse(ONE.replace("https://example.com/a?token=SECRET","https://other.invalid/private?token=SECRET"),500);
        assertFalse(r.issues().getFirst().sameDomain()); assertFalse(r.toString().contains("other.invalid"));
    }
    @Test void badJsonAndBoundsFailClosed() {
        fail(Reason.INVALID_RESPONSE,ONE+" {}");
        fail(Reason.INVALID_RESPONSE,ONE.replace("\"total\":1","\"total\":0,\"total\":1"));
        fail(Reason.INVALID_RESPONSE,ONE.replace("MISSING_TITLE","FUTURE_TYPE"));
        fail(Reason.INVALID_RESPONSE,ONE.replace("UPSTREAM_SECRET","x".repeat(9000)));
        fail(Reason.INVALID_RESPONSE,ONE.replace("2026-12-23T10:01:00Z","2026-12-24T10:01:00Z"));
        assertEquals(Reason.BODY_LIMIT,assertThrows(Failure.class,()->new Reply(200,"application/json",null,new byte[MAX_BYTES+1])).reason());
    }
    @Test void safeFailuresNoUpstreamBodyOrTransportExceptionLeak() {
        for(int status:new int[]{301,401,403,404,429,500}) {
            Failure f=assertThrows(Failure.class,()->new CrawlSeoConnector(binding(),g->new Reply(status,"application/json",null,"SECRET".getBytes()),NOW).importExisting(request(1)));
            assertFalse(f.toString().contains("SECRET"));
            assertEquals(switch(status){case 301->Reason.REDIRECT_DENIED;case 401,403->Reason.AUTH_DENIED;case 404->Reason.NOT_FOUND;case 429->Reason.RATE_LIMITED;default->Reason.HTTP_ERROR;},f.reason());
        }
        Failure f=assertThrows(Failure.class,()->new CrawlSeoConnector(binding(),g->{throw new IllegalStateException("SECRET");},NOW).importExisting(request(1)));
        assertEquals(Reason.SOURCE_UNAVAILABLE,f.reason()); assertNull(f.getCause());
    }
    @Test void unsupportedMediaOrCompressionDenied() {
        for(Reply bad:new Reply[]{new Reply(200,"text/html",null,new byte[0]),new Reply(200,"application/json","gzip",new byte[0])})
            assertEquals(Reason.INVALID_RESPONSE,assertThrows(Failure.class,()->new CrawlSeoConnector(binding(),g->bad,NOW).importExisting(request(1))).reason());
    }
}
