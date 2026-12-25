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
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static ru.adops.app.LiveModels.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/** Controlled HTTP vertical on disposable DB + in-memory transport only. No target or DNS contacted. */
class LivePilotPostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static DomainScopeRepository scopes;private static FutureAuditDraftRepository drafts;
    private static ControlledTxtVerificationRepository proofs;private static LiveConsentRepository consents;private static LiveRunRepository runs;
    private static LiveAdmissionRepository admission;private static LiveEvidenceResultRepository evidence;
    private static LiveService enabled,disabled;private static LiveWorker worker;
    private static final String OWNER="live-pilot-owner",VIEWER="live-pilot-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final String TARGET="https://example.com/__adops_missing_fixture";
    private static final ResolverIdentity TEST_IDENTITY=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"test-only-configured-resolver","test-v1");
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2d.pilot.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2d_pilot_test"))throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.s2d.pilot.pg.user","postgres");adminPassword=System.getProperty("adops.s2d.pilot.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        String catalogue=ru.adops.domain.CatalogSnapshot.BASELINE;admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalogue,"a".repeat(64));
        int i=0;for(String id:List.of("M-01","M-08"))admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",catalogue,id,++i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE s2d_pilot_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2d_pilot_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2d_pilot_runtime");
        var runtime=source(url,"s2d_pilot_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);var json=new ObjectMapper();
        projects=new PlanOnlyService(db,json);scopes=new DomainScopeRepository(db,json);drafts=new FutureAuditDraftRepository(db,json,manager);
        proofs=new ControlledTxtVerificationRepository(db,manager);consents=new LiveConsentRepository(db,json,manager);runs=new LiveRunRepository(db,manager);
        admission=new LiveAdmissionRepository(db,manager);evidence=new LiveEvidenceResultRepository(db,manager);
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
        enabled=new LiveService(new OwnershipAccess(db),setupGate,onGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager);
        disabled=new LiveService(new OwnershipAccess(db),setupGate,offGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager);
        worker=new LiveWorker(offGate,setupGate,runs,admission,evidence,"","OWNER"); // scheduled tick disabled; direct in-memory harness only
        call(()->{projects.seed(OWNER,"OWNER");db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());
            db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,'VIEWER')",WS,VIEWER);return null;});
    }
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static <T>T call(Supplier<T>s){return tx.execute(t->s.get());}
    private static <T>T scoped(Supplier<T>s){return call(()->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,WS.toString());return s.get();});}
    private record Setup(UUID project,DomainScopeRepository.Claim claim,FutureAuditDraftRepository.Draft draft){}
    private static Setup setup(boolean controlled,List<String> ids){
        var p=call(()->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("Pilot fixture setup",new PlanOnlyModels.Config("https://unused.example.com/","US","en","DESKTOP","UTC",100,4))));
        var c=scoped(()->scopes.createClaim(WS,p.id(),OWNER,"example.com"));
        var scope=scoped(()->scopes.createScope(WS,p.id(),OWNER,List.of(new DomainScopeRepository.Target(TARGET,c.id(),null))));
        if(controlled){
            // Deliberate internal disposable-DB fixture receipt, NOT a public fake resolver or proof of actual domain ownership.
            var a=proofs.reserve(WS,p.id(),c.id(),OWNER,UUID.randomUUID().toString(),TEST_IDENTITY);
            byte[] chunks=c.challengeValue().getBytes(StandardCharsets.US_ASCII);
            var receipt=new TxtReceipt(WS,p.id(),c.id(),a.id(),a.question(),Source.CONTROLLED_DNS_TXT,TEST_IDENTITY.resolverId(),TEST_IDENTITY.resolverRevision(),
                "test-only-trace",Instant.now(),0,true,false,false,List.of(new TxtRecord(a.question(),List.of(chunks))),FixtureRegistry.sha(chunks),chunks.length);
            assertEquals(Decision.MATCHED_CONTROLLED,proofs.finalize(a,receipt,Decision.MATCHED_CONTROLLED,TEST_IDENTITY).decision());
        }
        return new Setup(p.id(),c,drafts.create(WS,p.id(),OWNER,scope.id(),p.configVersionId(),ids));
    }
    private static Consent approved(Setup x){
        var preview=enabled.preview(WS,x.project(),x.draft().id(),OWNER,new PreviewRequest(TARGET,true));
        assertTrue(preview.eligible(),preview.blockers().toString());assertEquals(TARGET,preview.missingUrl());assertEquals(1,preview.expectedMaxRequests());assertEquals(2,preview.expectedMaxDnsQueries());
        return enabled.approve(WS,x.project(),OWNER,new Approve(preview.previewId(),preview.previewSha256()));
    }
    private static Exchange exchange(PinnedGet req,int status,boolean complete){
        byte[] bytes="fixture-only-observed-body".getBytes(StandardCharsets.UTF_8);
        var headers=new ArrayList<Header>();headers.add(new Header("Content-Type","text/plain"));
        if(status>=300&&status<400)headers.add(new Header("Location","https://unapproved.example.com/never-follow"));
        return new Exchange(req.pin(),req.tlsServerName(),true,status,headers,bytes,complete);
    }
    @Test void disabledControlledVerificationRecoversExactPriorAttemptWithoutResolver(){
        var x=setup(false,List.of("M-08"));String idem=UUID.randomUUID().toString();
        var attempt=proofs.reserve(WS,x.project(),x.claim().id(),OWNER,idem,TEST_IDENTITY);
        var factory=new org.springframework.beans.factory.support.StaticListableBeanFactory();
        var svc=new OwnershipService(new OwnershipAccess(db),new ScopeSetupGate(true,Set.of(WS),"test"),
            new OwnershipVerificationGate(false,"test"),new TxtVerificationRepository(db,manager),drafts,
            factory.getBeanProvider(ru.adops.domain.scope.TrustedDnsTxtResolver.class),manager);
        var replay=svc.verify(WS,x.project(),x.claim().id(),OWNER,idem);
        assertEquals(attempt.id(),replay.attemptId());assertEquals("PENDING",replay.status());
        assertEquals("REAL_PROOF_DISABLED",assertThrows(PlanOnlyProblem.class,()->svc.verify(WS,x.project(),x.claim().id(),OWNER,UUID.randomUUID().toString())).code);
        assertEquals(1,svc.attempts(WS,x.project(),x.claim().id(),OWNER).total());
    }
    @Test void defaultDisabledAndUnverifiedPreviewNoReservation(){
        var x=setup(false,List.of("M-08"));assertFalse(disabled.capability(WS,x.project(),VIEWER).liveHttpAvailable());
        var blocked=disabled.preview(WS,x.project(),x.draft().id(),OWNER,new PreviewRequest(TARGET,true));
        assertFalse(blocked.eligible());assertNull(blocked.previewId());assertNull(blocked.previewSha256());
        var noProof=enabled.preview(WS,x.project(),x.draft().id(),OWNER,new PreviewRequest(TARGET,true));
        assertFalse(noProof.eligible());assertTrue(noProof.blockers().contains("CONTROLLED_PROOF_REQUIRED"));
        assertEquals(0,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_live_preview WHERE workspace_id=? AND project_id=?",Integer.class,WS,x.project())));
        assertThrows(PlanOnlyProblem.class,()->enabled.preview(WS,x.project(),x.draft().id(),VIEWER,new PreviewRequest(TARGET,true)));
    }
    @Test void realVerticalStatusFromActualGuardFixtureAndDurableIntents(){
        var x=setup(true,List.of("M-08","M-01"));var consent=approved(x);String key=UUID.randomUUID().toString();
        var run=enabled.launch(WS,x.project(),OWNER,key,new Launch(consent.consentId(),consent.consentSha256()));
        assertEquals("QUEUED",run.status());assertEquals(List.of("M-08"),run.supportedRuleIds());assertEquals(List.of("M-01"),run.unsupportedRuleIds());
        var claim=runs.claim(WS).orElseThrow();assertEquals(run.runId(),claim.runId());var resolverCalls=new AtomicInteger();var connectorCalls=new AtomicInteger();
        worker.process(claim,(name,timeout,max)->{assertEquals("example.com.",name);resolverCalls.incrementAndGet();return List.of(new PublicAddress(new byte[]{8,8,8,8}));},
            req->{assertEquals(TARGET,req.url().toString());connectorCalls.incrementAndGet();return exchange(req,404,true);},()->true);
        assertEquals(1,resolverCalls.get());assertEquals(1,connectorCalls.get());
        var finalRun=enabled.run(WS,x.project(),run.runId(),OWNER);assertEquals("COMPLETED_PARTIAL",finalRun.status());assertEquals(1,finalRun.informative());assertEquals(.5,finalRun.coverage().value());assertEquals(1d,finalRun.quality());
        var rules=enabled.rules(WS,x.project(),run.runId(),VIEWER).items();
        assertEquals("PASS",rules.stream().filter(r->r.ruleId().equals("M-08")).findFirst().orElseThrow().verdict());
        assertEquals("NO_DATA",rules.stream().filter(r->r.ruleId().equals("M-01")).findFirst().orElseThrow().verdict());
        assertEquals(1,enabled.evidence(WS,x.project(),run.runId(),OWNER).total());
        var ev=enabled.evidence(WS,x.project(),run.runId(),OWNER).items().getFirst();assertEquals("HTTP",ev.source());assertTrue(ev.artifactSha256().matches("[a-f0-9]{64}"));assertTrue(ev.artifactBytes()>0);
        // Same idem key recovers existing run even when runtime gate subsequently disabled.
        assertEquals(run.runId(),disabled.launch(WS,x.project(),OWNER,key,new Launch(consent.consentId(),consent.consentSha256())).runId());
        assertEquals(2,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent WHERE workspace_id=? AND run_id=?",Integer.class,WS,run.runId())));
        assertEquals(2,scoped(()->db.queryForObject("SELECT sum(reserved_dns_questions)::int FROM s2_live_intent WHERE workspace_id=? AND run_id=?",Integer.class,WS,run.runId())));
        assertEquals(1,scoped(()->db.queryForObject("SELECT sum(reserved_http_requests)::int FROM s2_live_intent WHERE workspace_id=? AND run_id=?",Integer.class,WS,run.runId())));
    }
    @Test void redirectNeverFollowedKnownFailAndBlockedDnsNoFakeVerdict(){
        var x=setup(true,List.of("M-08"));var c=approved(x);var r=enabled.launch(WS,x.project(),OWNER,UUID.randomUUID().toString(),new Launch(c.consentId(),c.consentSha256()));
        var claim=runs.claim(WS).orElseThrow();var calls=new AtomicInteger();
        worker.process(claim,(n,t,m)->List.of(new PublicAddress(new byte[]{8,8,8,8})),req->{calls.incrementAndGet();return exchange(req,301,true);},()->true);
        assertEquals(1,calls.get());assertEquals("FAIL",enabled.rules(WS,x.project(),r.runId(),OWNER).items().getFirst().verdict());
        var y=setup(true,List.of("M-08"));var c2=approved(y);var r2=enabled.launch(WS,y.project(),OWNER,UUID.randomUUID().toString(),new Launch(c2.consentId(),c2.consentSha256()));
        var claim2=runs.claim(WS).orElseThrow();
        worker.process(claim2,(n,t,m)->{throw new Unavailable();},req->{fail("No DIAL after unavailable DNS");return null;},()->true);
        assertEquals("NO_DATA",enabled.rules(WS,y.project(),r2.runId(),OWNER).items().getFirst().verdict());assertEquals(0,enabled.evidence(WS,y.project(),r2.runId(),OWNER).total());
        assertEquals(1,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent WHERE workspace_id=? AND run_id=?",Integer.class,WS,r2.runId())));
        assertEquals(0,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent_completion WHERE workspace_id=? AND run_id=? AND actual_dns_questions IS NOT NULL",Integer.class,WS,r2.runId())));
    }
    @Test void cancellationAfterDnsIntentPreventsDial(){
        var x=setup(true,List.of("M-08"));var c=approved(x);var r=enabled.launch(WS,x.project(),OWNER,UUID.randomUUID().toString(),new Launch(c.consentId(),c.consentSha256()));
        var claim=runs.claim(WS).orElseThrow();
        worker.process(claim,(n,t,m)->{enabled.cancel(WS,x.project(),r.runId(),OWNER);return List.of(new PublicAddress(new byte[]{8,8,8,8}));},
            req->{fail("No DIAL after cancellation");return null;},()->true);
        assertEquals("CANCELLED",enabled.run(WS,x.project(),r.runId(),OWNER).status());
        assertEquals(1,scoped(()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent WHERE workspace_id=? AND run_id=?",Integer.class,WS,r.runId())));
    }
}
