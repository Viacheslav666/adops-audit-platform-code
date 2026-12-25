package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import ru.adops.domain.http.transport.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.LiveModels.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Controlled HTTP vertical on disposable DB + in-memory transport only. No target or DNS contacted. */
class LiveAuditV2PostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static DomainScopeRepository scopes;private static FutureAuditDraftRepository drafts;
    private static ControlledTxtVerificationRepository proofs;private static LiveConsentRepository consents;private static LiveRunRepository runs;
    private static LiveAdmissionRepository admission;private static LiveEvidenceResultRepository evidence;
    private static LiveService enabled,disabled;private static LiveAuditWorker worker;private static LiveAuditRepository v2;private static ObjectMapper json;
    private static final String OWNER="live-v2-owner",VIEWER="live-v2-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final String TARGET="https://example.com/__adops_missing_fixture";
    private static final ResolverIdentity TEST_IDENTITY=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"test-only-configured-resolver","test-v1");
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2e.v2.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2e_v2_test"))throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.s2e.v2.pg.user","postgres");adminPassword=System.getProperty("adops.s2e.v2.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        String catalogue=ru.adops.domain.CatalogSnapshot.BASELINE;admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalogue,"a".repeat(64));
        int i=0;for(String id:List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28"))admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",catalogue,id,++i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE s2e_v2_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2e_v2_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2e_v2_runtime");
        var runtime=source(url,"s2e_v2_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);json=new ObjectMapper();
        projects=new PlanOnlyService(db,json);scopes=new DomainScopeRepository(db,json);drafts=new FutureAuditDraftRepository(db,json,manager);
        proofs=new ControlledTxtVerificationRepository(db,manager);consents=new LiveConsentRepository(db,json,manager);runs=new LiveRunRepository(db,manager);
        admission=new LiveAdmissionRepository(db,manager);evidence=new LiveEvidenceResultRepository(db,manager);v2=new LiveAuditRepository(db,json,manager,consents);
        var setupGate=new ScopeSetupGate(true,Set.of(WS),"test");
        var off=new MockEnvironment();off.setActiveProfiles("test");
        var on=new MockEnvironment().withProperty("ADOPS_REAL_PROOF_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_ENABLED","true")
            .withProperty("ADOPS_LIVE_EGRESS_APPROVED","true").withProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED","true")
            .withProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",WS.toString()).withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_DEV_ROLE","OWNER").withProperty("ADOPS_CONTROLLED_DNS_PIN","8.8.8.8")
            .withProperty("ADOPS_CONTROLLED_DNS_TLS_HOST","dns.google").withProperty("ADOPS_CONTROLLED_DNS_ID",TEST_IDENTITY.resolverId())
            .withProperty("ADOPS_CONTROLLED_DNS_REVISION",TEST_IDENTITY.resolverRevision());
        on.setActiveProfiles("test");
        // Construct TLS contexts only. NEVER invoke the concrete network adapters in these integration tests.
        var offGate=new LivePilotGate(off);var onGate=new LivePilotGate(on);
        enabled=new LiveService(new OwnershipAccess(db),setupGate,onGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager,v2,json);
        disabled=new LiveService(new OwnershipAccess(db),setupGate,offGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager,v2,json);
        worker=new LiveAuditWorker(offGate,setupGate,v2,json,"","OWNER"); // scheduled tick disabled; direct in-memory harness only
        call(()->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T>s){return tx.execute(t->s.get());}
    private static <T>T scoped(Supplier<T>s){return call(()->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return s.get();});}

    private static final String CANONICAL="https://example.com/", HTTP="http://example.com/",WWW_HTTP="http://www.example.com/",WWW_HTTPS="https://www.example.com/", ALIAS="https://example.com/index.php",ROBOTS="https://example.com/robots.txt";
    private record Setup(UUID project,FutureAuditDraftRepository.Draft draft){}
    private static Setup setup(List<String> ids,List<String> urls,boolean controlled){
        var p=call(()->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("Live v2 isolated fixture",new PlanOnlyModels.Config(CANONICAL,"US","en","DESKTOP","UTC",100,4))));
        Map<String,UUID> claims=new HashMap<>();
        for(String host:urls.stream().map(u->java.net.URI.create(u).getHost()).distinct().toList()){
            var c=scoped(()->scopes.createClaim(WS,p.id(),OWNER,host));claims.put(host,c.id());
            if(controlled){
                var a=proofs.reserve(WS,p.id(),c.id(),OWNER,UUID.randomUUID().toString(),TEST_IDENTITY);
                byte[] chunks=c.challengeValue().getBytes(StandardCharsets.US_ASCII);
                var receipt=new TxtReceipt(WS,p.id(),c.id(),a.id(),a.question(),Source.CONTROLLED_DNS_TXT,TEST_IDENTITY.resolverId(),TEST_IDENTITY.resolverRevision(),
                    "test-only-trace",Instant.now(),0,true,false,false,List.of(new TxtRecord(a.question(),List.of(chunks))),FixtureRegistry.sha(chunks),chunks.length);
                assertEquals(Decision.MATCHED_CONTROLLED,proofs.finalize(a,receipt,Decision.MATCHED_CONTROLLED,TEST_IDENTITY).decision());
            }
        }
        var scope=scoped(()->scopes.createScope(WS,p.id(),OWNER,urls.stream().map(u->new DomainScopeRepository.Target(u,claims.get(java.net.URI.create(u).getHost()),null)).toList()));
        return new Setup(p.id(),drafts.create(WS,p.id(),OWNER,scope.id(),p.configVersionId(),ids));
    }
    private static V2PreviewRequest policies(String value){try{return new V2PreviewRequest(json.readTree(value));}catch(Exception e){throw new AssertionError(e);}}
    private static Run launch(Setup x,V2PreviewRequest request){
        var preview=enabled.previewV2(WS,x.project(),x.draft().id(),OWNER,request);assertTrue(preview.eligible(),preview.blockers().toString());
        assertEquals("live-http-audit-v2",preview.quotaRevision());var consent=enabled.approve(WS,x.project(),OWNER,new Approve(preview.previewId(),preview.previewSha256()));
        return enabled.launch(WS,x.project(),OWNER,UUID.randomUUID().toString(),new Launch(consent.consentId(),consent.consentSha256()));
    }
    private static Exchange exchange(PinnedGet q,int status,String location,String body,String contentType){
        var headers=new ArrayList<Header>();headers.add(new Header("Content-Type",contentType));if(location!=null)headers.add(new Header("Location",location));
        boolean tls=q.url().getScheme().equals("https");return new Exchange(q.pin(),tls?q.tlsServerName():null,tls,status,headers,body.getBytes(StandardCharsets.UTF_8),true);
    }
    @Test void sharedRealGuardAcquisitionsAcrossNineTypedPolicies(){
        var x=setup(List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28"),List.of(CANONICAL,HTTP,WWW_HTTP,WWW_HTTPS,ALIAS,TARGET,ROBOTS),true);
        var req=policies("""
            [{"ruleId":"M-01","canonicalUrl":"https://example.com/","mirrorUrls":["http://example.com/","http://www.example.com/","https://www.example.com/"]},
             {"ruleId":"M-02","pairs":[{"from":"http://example.com/","to":"https://example.com/"}]},
             {"ruleId":"M-04","pairs":[{"from":"https://example.com/index.php","to":"https://example.com/"}]},
             {"ruleId":"M-08","missingUrl":"https://example.com/__adops_missing_fixture","confirmKnownMissing":true},
             {"ruleId":"M-10","tlsUrl":"https://example.com/"},
             {"ruleId":"M-26","robotsPaths":[{"robotsUrl":"https://example.com/robots.txt","targetUrl":"https://example.com/","agent":"Googlebot","shouldAllow":true,"fileRequired":true}]},
             {"ruleId":"M-28","metaPages":[{"url":"https://example.com/","agents":["Googlebot"]}]}]
            """);
        var r=launch(x,req);assertEquals(7,r.supportedRuleIds().size());assertEquals(List.of("M-03","M-27"),r.unsupportedRuleIds());
        var claim=v2.claim(WS).orElseThrow();assertEquals(r.runId(),claim.runId());var resolverCalls=new AtomicInteger();var requests=new ArrayList<String>();
        worker.process(claim,(n,t,m)->{resolverCalls.incrementAndGet();return List.of(new PublicAddress(new byte[]{8,8,8,8}));},
            q->{String u=q.url().toString();requests.add(u);
                if(List.of(HTTP,WWW_HTTP,WWW_HTTPS,ALIAS).contains(u))return exchange(q,301,CANONICAL,"","text/plain");
                if(u.equals(TARGET))return exchange(q,404,null,"missing","text/plain");
                if(u.equals(ROBOTS))return exchange(q,200,null,"User-agent: *\nAllow: /\n","text/plain");
                if(u.equals(CANONICAL))return exchange(q,200,null,"<!doctype html><html><head><title>ok</title></head><body>ok</body></html>","text/html");
                fail("No unapproved request");return null;
            },()->true);
        assertEquals(11,requests.size());assertEquals(11,resolverCalls.get());assertEquals(1,Collections.frequency(requests,HTTP));assertEquals(1,Collections.frequency(requests,ROBOTS));
        var done=enabled.run(WS,x.project(),r.runId(),OWNER);assertEquals("COMPLETED_PARTIAL",done.status());assertEquals(3,done.informative());assertEquals(3,done.verdictCounts().get("PASS"));
        var byRule=enabled.rules(WS,x.project(),r.runId(),VIEWER).items().stream().collect(java.util.stream.Collectors.toMap(RuleState::ruleId,q->q));
        for(String id:List.of("M-01","M-04","M-08"))assertEquals("PASS",byRule.get(id).verdict(),id);
        for(String id:List.of("M-02","M-10","M-26","M-28")){assertEquals("PARTIAL",byRule.get(id).verdict(),id);assertFalse(byRule.get(id).complete());}
        for(String id:List.of("M-03","M-27")){assertEquals("NO_DATA",byRule.get(id).verdict(),id);assertEquals("SKIPPED",byRule.get(id).status(),id);}
        assertEquals(2,done.executionCounts().get("SKIPPED"));assertEquals(7,done.executionCounts().get("COMPLETED"));
        assertStatusCountsMatch(done,byRule.values());
        assertFalse(Collections.disjoint(byRule.get("M-01").evidenceIds(),byRule.get("M-02").evidenceIds()));
        var ev=enabled.evidence(WS,x.project(),r.runId(),OWNER);assertEquals(7,ev.total());assertTrue(ev.items().stream().anyMatch(e->e.ruleIds().containsAll(List.of("M-01","M-02"))));
        assertTrue(v2.claim(WS).isEmpty());assertEquals(11,requests.size());
    }
    @Test void slashAndSitemapPartialAndExplicitLegacyNotApplicable(){
        String page="https://example.com/a/",variant="https://example.com/a",xml="https://example.com/sitemap.xml";
        var x=setup(List.of("M-03","M-04","M-27"),List.of(page,variant,xml),true);
        var r=launch(x,policies("""
            [{"ruleId":"M-03","pairs":[{"from":"https://example.com/a","to":"https://example.com/a/"}]},
             {"ruleId":"M-04","pairs":[]},
             {"ruleId":"M-27","sitemap":{"rootUrls":["https://example.com/sitemap.xml"],"documentUrls":["https://example.com/sitemap.xml"],"pageUrls":["https://example.com/a/"],"requiredPageUrls":["https://example.com/a/"]}}]
            """));
        var claim=v2.claim(WS).orElseThrow();var calls=new ArrayList<String>();
        worker.process(claim,(n,t,m)->List.of(new PublicAddress(new byte[]{8,8,8,8})),q->{String u=q.url().toString();calls.add(u);
            if(u.equals(variant))return exchange(q,301,page,"","text/plain");
            if(u.equals(xml))return exchange(q,200,null,"<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"><url><loc>"+page+"</loc></url><url><loc>https://unapproved.example.com/secret</loc></url></urlset>","application/xml");
            if(u.equals(page))return exchange(q,200,null,"<html><head></head><body>ok</body></html>","text/html");
            fail("No sitemap-discovered targets may be dialed");return null;
        },()->true);
        assertEquals(4,calls.size());var done=enabled.run(WS,x.project(),r.runId(),OWNER);
        assertEquals("COMPLETED_PARTIAL",done.status());assertEquals(1,done.verdictCounts().get("NOT_APPLICABLE"));assertEquals(2,done.coverage().denominator());
        var rules=enabled.rules(WS,x.project(),r.runId(),OWNER).items().stream().collect(java.util.stream.Collectors.toMap(RuleState::ruleId,q->q));
        assertEquals("PARTIAL",rules.get("M-03").verdict());assertEquals("NOT_APPLICABLE",rules.get("M-04").verdict());assertEquals("PARTIAL",rules.get("M-27").verdict());
        assertFalse(enabled.evidence(WS,x.project(),r.runId(),OWNER).toString().contains("unapproved.example.com"));
    }
    @Test void actualLocalHttpToTlsWorkerPersistedPartialForMissingCanonry(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)throws Exception{
        var x=setup(List.of("M-02"),List.of(HTTP,CANONICAL),true);
        var r=launch(x,policies("[{\"ruleId\":\"M-02\",\"pairs\":[{\"from\":\"http://example.com/\",\"to\":\"https://example.com/\"}]}]"));
        var claim=v2.claim(WS).orElseThrow();try(var lab=new LiveAuditLoopbackLab(temp)){
            worker.process(claim,(n,t,m)->List.of(new PublicAddress(new byte[]{8,8,8,8})),lab.connector(),()->true);
            assertEquals(2,lab.dials());assertTrue(lab.plain().startsWith("GET / HTTP/1.1\r\nHost: example.com\r\n"));assertTrue(lab.secure().startsWith("GET / HTTP/1.1\r\nHost: example.com\r\n"));
        }
        var rs=enabled.rules(WS,x.project(),r.runId(),VIEWER).items().getFirst();assertEquals("PARTIAL",rs.verdict());assertFalse(rs.complete());assertTrue(rs.missingSources().contains("CANONRY"));
        assertEquals(1,enabled.evidence(WS,x.project(),r.runId(),OWNER).total());
    }
    private static void assertStatusCountsMatch(Run r,Collection<RuleState> rows){
        for(var e:r.executionCounts().entrySet())assertEquals(e.getValue().longValue(),rows.stream().filter(x->x.status().equals(e.getKey())).count(),e.getKey());
    }
    @Test void cancelledRunRetainsActualSkippedAndCancelledRows(){
        var x=setup(List.of("M-02","M-01"),List.of(HTTP,CANONICAL),true);
        var r=launch(x,policies("[{\"ruleId\":\"M-02\",\"pairs\":[{\"from\":\"http://example.com/\",\"to\":\"https://example.com/\"}]}]"));
        var claim=v2.claim(WS).orElseThrow();assertEquals(r.runId(),claim.runId());
        var cancelled=enabled.cancel(WS,x.project(),r.runId(),OWNER);assertEquals("CANCELLED",cancelled.status());
        var rows=enabled.rules(WS,x.project(),r.runId(),VIEWER).items();assertStatusCountsMatch(cancelled,rows);
        assertEquals("CANCELLED",rows.stream().filter(q->q.ruleId().equals("M-02")).findFirst().orElseThrow().status());
        assertEquals("SKIPPED",rows.stream().filter(q->q.ruleId().equals("M-01")).findFirst().orElseThrow().status());
        assertEquals(0,enabled.evidence(WS,x.project(),r.runId(),OWNER).total());
    }
    @Test void staleConfigTerminatesWithErrorAndActualSkippedCountsWithoutClaim(){
        var x=setup(List.of("M-02","M-01"),List.of(HTTP,CANONICAL),true);
        var r=launch(x,policies("[{\"ruleId\":\"M-02\",\"pairs\":[{\"from\":\"http://example.com/\",\"to\":\"https://example.com/\"}]}]"));
        call(()->projects.changeConfig(WS,OWNER,x.project(),new PlanOnlyModels.ChangeConfig(r.configVersionId(),new PlanOnlyModels.Config(CANONICAL,"US","en","DESKTOP","UTC",101,4))));
        assertTrue(v2.claim(WS).isEmpty());var done=enabled.run(WS,x.project(),r.runId(),VIEWER);
        assertEquals("COMPLETED_PARTIAL",done.status());assertEquals(1,done.executionCounts().get("ERROR"));assertEquals(1,done.executionCounts().get("SKIPPED"));
        var rows=enabled.rules(WS,x.project(),r.runId(),VIEWER).items();assertStatusCountsMatch(done,rows);
        var error=rows.stream().filter(q->q.ruleId().equals("M-02")).findFirst().orElseThrow();assertEquals("ERROR",error.status());assertEquals("CONSENT_STALE",error.reason());
        assertEquals(0,enabled.evidence(WS,x.project(),r.runId(),OWNER).total());
    }
    @Test void expiredSameTxtKeyRecoversStaleWithoutAnyResolver()throws InterruptedException {
        var p=call(()->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("TXT stale fixture",new PlanOnlyModels.Config(CANONICAL,"US","en","DESKTOP","UTC",100,4))));
        var c=scoped(()->scopes.createClaim(WS,p.id(),OWNER,"example.com"));String key=UUID.randomUUID().toString();
        var attempt=proofs.reserve(WS,p.id(),c.id(),OWNER,key,TEST_IDENTITY);
        var factory=new org.springframework.beans.factory.support.StaticListableBeanFactory();
        var env=new MockEnvironment();env.setActiveProfiles("test");
        var svc=new OwnershipService(new OwnershipAccess(db),new ScopeSetupGate(true,Set.of(WS),"test"),
            new OwnershipVerificationGate(false,"test"),new TxtVerificationRepository(db,manager),drafts,
            factory.getBeanProvider(ru.adops.domain.scope.TrustedDnsTxtResolver.class),manager,new LivePilotGate(env),proofs);
        assertEquals("PENDING",svc.verify(WS,p.id(),c.id(),OWNER,key).status());
        long wait=Math.max(1,Duration.between(Instant.now(),attempt.deadlineAt()).toMillis()+100);
        Thread.sleep(wait);
        var stale=svc.verify(WS,p.id(),c.id(),OWNER,key);assertEquals("COMPLETED",stale.status());assertEquals("STALE",stale.decision());
        assertNull(stale.observedAt());assertNull(stale.responseSha256());assertEquals(stale,svc.verify(WS,p.id(),c.id(),OWNER,key));
        assertEquals(1,svc.attempts(WS,p.id(),c.id(),OWNER).total());
    }
    @Test void badPolicyAndOutOfScopeRedirectNeverDialsDestination(){
        var x=setup(List.of("M-02"),List.of(HTTP,CANONICAL),true);
        assertThrows(PlanOnlyProblem.class,()->enabled.previewV2(WS,x.project(),x.draft().id(),OWNER,policies("[{\"ruleId\":\"M-02\",\"pairs\":[{\"from\":\"http://example.com/\",\"to\":\"https://outside.example.com/\"}]}]")));
        var r=launch(x,policies("[{\"ruleId\":\"M-02\",\"pairs\":[{\"from\":\"http://example.com/\",\"to\":\"https://example.com/\"}]}]"));
        var claim=v2.claim(WS).orElseThrow();var calls=new AtomicInteger();
        worker.process(claim,(n,t,m)->List.of(new PublicAddress(new byte[]{8,8,8,8})),q->{calls.incrementAndGet();return exchange(q,301,"https://outside.example.com/secret","","text/plain");},()->true);
        assertEquals(1,calls.get());var outcome=enabled.rules(WS,x.project(),r.runId(),OWNER).items().getFirst();assertEquals("FAIL",outcome.verdict());assertFalse(outcome.complete());
        assertFalse(enabled.evidence(WS,x.project(),r.runId(),OWNER).toString().contains("outside.example.com"));
    }
}
