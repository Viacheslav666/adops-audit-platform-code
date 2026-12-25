package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.adops.app.connector.gsc.*;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;
import ru.adops.app.GscIndexSitemapsFixtureProvider.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.GscIndexSitemapsFixtureProvider.TRANSPORT_REVISION;
import static ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;

class GscIndexSitemapsLabProviderTest {
    @TempDir Path temp;
    private static final Instant NOW=Instant.parse("2026-03-01T10:00:00Z");
    private static final String PROPERTY="https://example.com/";
    private static final String ARTICLE=PROPERTY+"a+b";
    private static final String SITEMAP=PROPERTY+"sitemap.xml";
    private static final URI CALLBACK=URI.create("http://127.0.0.1:9443/oauth/gsc/callback");
    private static final Clock CLOCK=Clock.fixed(NOW,ZoneOffset.UTC);
    private static final CallBudget REFRESH=new CallBudget(16_384,Duration.ofSeconds(10));
    private static final CallBudget READ=new CallBudget(MAX_BYTES,Duration.ofSeconds(10));

    private GscOAuthIssuerLab lab()throws Exception{return new GscOAuthIssuerLab(temp,CALLBACK,PROPERTY,CLOCK);}
    private static Binding binding(){
        return new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "example.com",PROPERTY,List.of(SITEMAP,ARTICLE),List.of(ARTICLE),true,List.of(SITEMAP));
    }
    private static Binding maximum(){
        List<String> inspections=new ArrayList<>(),details=new ArrayList<>();
        for(int i=1;i<=20;i++)inspections.add(PROPERTY+"page-"+i);
        for(int i=1;i<=5;i++)details.add(PROPERTY+"sitemap-"+i+".xml");
        List<String> all=new ArrayList<>(inspections);all.addAll(details);
        return new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "example.com",PROPERTY,all,inspections,true,details);
    }
    private static GscOAuthSafety.TokenMaterial mint(GscOAuthIssuerLab lab)throws Exception{
        var b=new GscOAuthSafety.Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "a".repeat(64),"b".repeat(64));
        try(var state=GscOAuthSafety.issue(new GscOAuthSafety.StateBinding(b,"oidc:"+"c".repeat(64),"d".repeat(64)),NOW);
            var browser=lab.client()){
            byte[] rawState=state.state().copy();String text;
            try{text=new String(rawState,StandardCharsets.US_ASCII);}finally{Arrays.fill(rawState,(byte)0);}
            var auth=browser.send(HttpRequest.newBuilder(lab.authorizeUri(text,state.challenge())).GET().build(),HttpResponse.BodyHandlers.discarding());
            assertEquals(303,auth.statusCode());
            URI target=URI.create(auth.headers().firstValue("location").orElseThrow());
            String code=Arrays.stream(target.getRawQuery().split("&")).filter(q->q.startsWith("code=")).findFirst().orElseThrow().substring(5);
            byte[] raw=new GscOAuthLabProvider(lab,PROPERTY).exchange(code,state.verifier(),CALLBACK,()->{});
            try{return GscOAuthSafety.parseTokenResponse(raw,GscOAuthSafety.Exchange.NEW_GRANT,NOW);}
            finally{Arrays.fill(raw,(byte)0);}
        }
    }
    private static GscOAuthSafety.TokenMaterial refresh(Session session,GscOAuthSafety.Secret secret,AtomicInteger fences){
        try(RefreshReply reply=session.refresh(secret,REFRESH,()->{fences.incrementAndGet();})){
            assertEquals(200,reply.status());
            byte[] body=reply.body();try{return GscOAuthSafety.parseTokenResponse(body,GscOAuthSafety.Exchange.REFRESH,NOW);}
            finally{Arrays.fill(body,(byte)0);}
        }
    }
    private static List<Request> plan(Binding b){return GscIndexSitemapsFixtureProvider.exactPlan(b);}
    private static GscIndexSitemapsLabProvider provider(GscOAuthIssuerLab lab,Binding b){
        lab.configureGscReads(b);return new GscIndexSitemapsLabProvider(lab);
    }

    @Test void exactMappedLocalTlsAndPureReceiptWithAllFiveReadKinds()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var plan=plan(b);
            assertEquals(List.of(Endpoint.PROPERTY,Endpoint.INSPECT,Endpoint.SITEMAPS_LIST,Endpoint.SITEMAP_GET,Endpoint.PROPERTY_RECHECK),
                plan.stream().map(Request::endpoint).toList());
            assertTrue(new String(plan.get(1).body(),StandardCharsets.UTF_8).contains("a+b"));
            assertEquals(1,lab.tokenCalls());assertEquals(0,lab.gscReadCalls());
            AtomicInteger fences=new AtomicInteger();
            try(var s=p.open(b,plan);var material=refresh(s,grant.refresh().orElseThrow(),fences)){
                var receipt=new GscIndexSitemapsConnector(b,q->s.read(q,material.access(),
                    new CallBudget(q.maxResponseBytes(),q.timeout()),()->{fences.incrementAndGet();}),CLOCK).importExisting();
                assertEquals(5,receipt.sources().size());assertEquals(5,lab.gscReadCalls());assertEquals(2,lab.tokenCalls());
                assertEquals(6,fences.get());assertEquals(Mode.FIXTURE_ONLY,receipt.mode());assertFalse(receipt.productionEligible());
                assertFalse(receipt.authorizesMetricPass());assertEquals(PermissionLevel.SITE_OWNER,receipt.permissionLevel());
                assertEquals(GscIndexSitemapsFixtureProvider.inventoryDigest(b),receipt.approvedInventorySha256());
                assertEquals(GscIndexSitemapsFixtureProvider.selectionDigest(b),receipt.selectionSha256());
                for(int i=0;i<plan.size();i++)assertEquals(requestDigest(plan.get(i)),receipt.sources().get(i).requestSha256());
                assertEquals(1,receipt.inspectionRows().size());assertEquals(1,receipt.sitemapDetails().size());
                assertThrows(Failure.class,()->s.read(plan.getLast(),material.access(),READ,fences::incrementAndGet));
                assertEquals(6,fences.get());
            }
        }
    }

    @Test void maxPlanHasExactlyOneRefreshAndTwentyEightReads()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=maximum();var p=provider(lab,b);AtomicInteger fences=new AtomicInteger();
            assertEquals(28,plan(b).size());
            try(var s=p.open(b,plan(b));var material=refresh(s,grant.refresh().orElseThrow(),fences)){
                var receipt=new GscIndexSitemapsConnector(b,q->s.read(q,material.access(),
                    new CallBudget(q.maxResponseBytes(),q.timeout()),fences::incrementAndGet),CLOCK).importExisting();
                assertEquals(28,receipt.sources().size());assertEquals(20,receipt.inspectionRows().size());
                assertEquals(5,receipt.sitemapDetails().size());assertEquals(29,fences.get());
                assertEquals(28,lab.gscReadCalls());assertEquals(2,lab.tokenCalls());
            }
        }
    }

    @Test void rejectsForgedPlanOrderAndPreDialDenialWithoutAnyPhysicalRead()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);
            var wrong=new ArrayList<>(expected);Collections.swap(wrong,1,2);
            assertThrows(IllegalArgumentException.class,()->p.open(b,wrong));
            var changed=new ArrayList<>(expected);
            var q=expected.get(1);
            changed.set(1,new Request(q.endpoint(),q.method(),q.uri(),
                "{\"inspectionUrl\":\"https://unapproved.example.com/\"}".getBytes(StandardCharsets.UTF_8),MAX_BYTES,READ_TIMEOUT));
            assertThrows(IllegalArgumentException.class,()->p.open(b,changed));
            assertEquals(1,lab.tokenCalls());assertEquals(0,lab.gscReadCalls());
            AtomicInteger fences=new AtomicInteger();
            try(var s=p.open(b,expected)){
                assertThrows(Failure.class,()->s.refresh(grant.refresh().orElseThrow(),REFRESH,()->{
                    fences.incrementAndGet();throw new IllegalStateException("Fixture fence revoked");
                }));
                assertThrows(Failure.class,()->s.refresh(grant.refresh().orElseThrow(),REFRESH,fences::incrementAndGet));
                assertEquals(1,fences.get());assertEquals(1,lab.tokenCalls());assertEquals(0,lab.gscReadCalls());
            }
            try(var s=p.open(b,expected)){
                assertThrows(Failure.class,()->s.read(expected.getFirst(),grant.access(),READ,fences::incrementAndGet));
                assertEquals(1,fences.get());
            }
        }
    }

    @Test void currentJobTokenAndExactLogicalOrderCannotBeReplayedOrReplaced()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            try(var s=p.open(b,expected);var token=refresh(s,grant.refresh().orElseThrow(),fences)){
                assertEquals(Reason.AUTH_OR_QUOTA_DENIED,assertThrows(Failure.class,
                    ()->s.read(expected.getFirst(),grant.access(),READ,fences::incrementAndGet)).reason());
                assertEquals(1,fences.get());assertEquals(0,lab.gscReadCalls());
            }
            try(var s=p.open(b,expected);var token=refresh(s,grant.refresh().orElseThrow(),fences)){
                assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,
                    ()->s.read(expected.get(1),token.access(),READ,fences::incrementAndGet)).reason());
                assertEquals(2,fences.get());assertEquals(0,lab.gscReadCalls());
            }
            try(var s=p.open(b,expected);var token=refresh(s,grant.refresh().orElseThrow(),fences)){
                assertEquals(200,s.read(expected.getFirst(),token.access(),READ,fences::incrementAndGet).status());
                assertThrows(Failure.class,()->s.read(expected.getFirst(),token.access(),READ,fences::incrementAndGet));
                assertEquals(1,lab.gscReadCalls());assertEquals(4,fences.get());
            }
        }
    }

    @Test void readFenceDenialAfterRefreshHasZeroReadDialsAndNoRetry()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            try(var s=p.open(b,expected);var tokens=refresh(s,grant.refresh().orElseThrow(),fences)){
                assertThrows(Failure.class,()->s.read(expected.getFirst(),tokens.access(),READ,()->{fences.incrementAndGet();throw new IllegalStateException("Denied");}));
                assertThrows(Failure.class,()->s.read(expected.getFirst(),tokens.access(),READ,fences::incrementAndGet));
                assertEquals(2,fences.get());assertEquals(0,lab.gscReadCalls());
            }
        }
    }

    @Test void localReadRedirectQuotaAndUnauthorizedAreTerminalNoRedirectOrRetry()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            var b=binding();var p=new GscIndexSitemapsLabProvider(lab);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            for(var item:Map.of(GscOAuthIssuerLab.ReadFault.REDIRECT,302,GscOAuthIssuerLab.ReadFault.QUOTA,429,
                GscOAuthIssuerLab.ReadFault.UNAUTHORIZED,401,GscOAuthIssuerLab.ReadFault.FORBIDDEN,403).entrySet()){
                lab.configureGscReads(b);lab.gscReadFault(1,item.getKey());int prior=lab.gscReadCalls();
                try(var s=p.open(b,expected);var token=refresh(s,grant.refresh().orElseThrow(),fences)){
                    assertEquals(item.getValue().intValue(),s.read(expected.getFirst(),token.access(),READ,fences::incrementAndGet).status());
                    assertThrows(Failure.class,()->s.read(expected.getFirst(),token.access(),READ,fences::incrementAndGet));
                    assertEquals(prior+1,lab.gscReadCalls());
                }
            }
            assertEquals(8,fences.get());
        }
    }

    @Test void exactPropertyAndLastPermissionRemainIndependentNormalizerChecks()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            lab.gscReadFault(1,GscOAuthIssuerLab.ReadFault.WRONG_PROPERTY);
            try(var s=p.open(b,expected);var t=refresh(s,grant.refresh().orElseThrow(),fences)){
                var error=assertThrows(Failure.class,()->new GscIndexSitemapsConnector(b,
                    q->s.read(q,t.access(),new CallBudget(q.maxResponseBytes(),q.timeout()),fences::incrementAndGet),CLOCK).importExisting());
                assertEquals(Reason.PROPERTY_MISMATCH,error.reason());assertEquals(1,lab.gscReadCalls());
            }
            lab.configureGscReads(b);lab.gscReadFault(expected.size(),GscOAuthIssuerLab.ReadFault.PERMISSION_CHANGED);
            try(var s=p.open(b,expected);var t=refresh(s,grant.refresh().orElseThrow(),fences)){
                var error=assertThrows(Failure.class,()->new GscIndexSitemapsConnector(b,
                    q->s.read(q,t.access(),new CallBudget(q.maxResponseBytes(),q.timeout()),fences::incrementAndGet),CLOCK).importExisting());
                assertEquals(Reason.PERMISSION_CHANGED,error.reason());assertEquals(6,lab.gscReadCalls());
            }
        }
    }

    @Test void sharedByteBudgetIncludesRefreshAndNeverTruncatesIntoSuccess()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            for(int i=1;i<=4;i++)lab.gscReadFault(i,GscOAuthIssuerLab.ReadFault.LARGE_VALID);
            try(var s=p.open(b,expected);var token=refresh(s,grant.refresh().orElseThrow(),fences)){
                for(int i=0;i<3;i++)assertEquals(MAX_BYTES,s.read(expected.get(i),token.access(),READ,fences::incrementAndGet).body().length);
                assertEquals(Reason.LIMIT,assertThrows(Failure.class,()->s.read(expected.get(3),token.access(),READ,fences::incrementAndGet)).reason());
                assertThrows(Failure.class,()->s.read(expected.get(4),token.access(),READ,fences::incrementAndGet));
                assertEquals(5,fences.get());assertEquals(4,lab.gscReadCalls());
            }
        }
    }

    @Test void refreshOverCapAndAmbiguousRotatedTruncatedResponseCannotLeadToReads()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            lab.tokenMode(GscOAuthIssuerLab.TokenMode.REFRESH_OVERSIZED);
            try(var s=p.open(b,expected)){
                assertEquals(Reason.LIMIT,assertThrows(Failure.class,()->s.refresh(grant.refresh().orElseThrow(),REFRESH,fences::incrementAndGet)).reason());
                assertThrows(Failure.class,()->s.read(expected.getFirst(),grant.access(),READ,fences::incrementAndGet));
                assertEquals(0,lab.gscReadCalls());
            }
            lab.tokenMode(GscOAuthIssuerLab.TokenMode.ROTATE_DROP_BODY);
            try(var s=p.open(b,expected)){
                assertEquals(Reason.UNKNOWN_OUTCOME,assertThrows(Failure.class,()->s.refresh(grant.refresh().orElseThrow(),REFRESH,fences::incrementAndGet)).reason());
                assertThrows(Failure.class,()->s.read(expected.getFirst(),grant.access(),READ,fences::incrementAndGet));
            }
            lab.tokenMode(GscOAuthIssuerLab.TokenMode.NORMAL);
            try(var s=p.open(b,expected);var reply=s.refresh(grant.refresh().orElseThrow(),REFRESH,fences::incrementAndGet)){
                assertEquals(400,reply.status()); // issuer consumed old refresh during the ambiguous previous dispatch.
                assertThrows(Failure.class,()->s.read(expected.getFirst(),grant.access(),READ,fences::incrementAndGet));
            }
            assertEquals(0,lab.gscReadCalls());assertEquals(3,fences.get());assertEquals(4,lab.tokenCalls());
        }
    }

    @Test void responseBodyDeadlineIncludesSlowBodyAndForbidsSecondDial()throws Exception{
        try(var lab=lab();var grant=mint(lab)){
            Binding b=binding();var p=provider(lab,b);var expected=plan(b);AtomicInteger fences=new AtomicInteger();
            lab.gscReadFault(1,GscOAuthIssuerLab.ReadFault.SLOW_BODY);
            try(var s=p.open(b,expected);var t=refresh(s,grant.refresh().orElseThrow(),fences)){
                long before=System.nanoTime();
                assertEquals(Reason.UNKNOWN_OUTCOME,assertThrows(Failure.class,()->s.read(expected.getFirst(),t.access(),
                    new CallBudget(MAX_BYTES,Duration.ofSeconds(2)),fences::incrementAndGet)).reason());
                assertTrue(Duration.ofNanos(System.nanoTime()-before).compareTo(Duration.ofSeconds(4))<0);
                assertThrows(Failure.class,()->s.read(expected.getFirst(),t.access(),READ,fences::incrementAndGet));
                assertEquals(2,fences.get());
            }
        }
    }

    @Test void descriptorAndEphemeralResponseAreRedactedAndStrict(){
        assertThrows(IllegalArgumentException.class,()->new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "example.test","https://example.test/",List.of("https://example.test/a"),List.of("https://example.test/a"),false,List.of()));
        assertThrows(IllegalArgumentException.class,()->new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),
            "example.com",PROPERTY,List.of(PROPERTY+"a%2Fb"),List.of(PROPERTY+"a%2Fb"),false,List.of()));
        assertThrows(IllegalArgumentException.class,()->new FixtureTransportDescriptor(URI.create("https://www.googleapis.com"),
            "a".repeat(64),"b".repeat(64),"c".repeat(64),TRANSPORT_REVISION));
        assertThrows(IllegalArgumentException.class,()->new FixtureTransportDescriptor(URI.create("https://127.0.0.1:443/other"),
            "a".repeat(64),"b".repeat(64),"c".repeat(64),TRANSPORT_REVISION));
        byte[] source={1,2,3};var reply=new RefreshReply(200,source,NOW);source[0]=42;
        assertArrayEquals(new byte[]{1,2,3},reply.body());assertEquals("RefreshReply[redacted]",reply.toString());
        reply.close();assertThrows(IllegalStateException.class,reply::body);
    }
}
