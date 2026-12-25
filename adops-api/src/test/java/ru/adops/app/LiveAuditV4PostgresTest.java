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
class LiveAuditV4PostgresTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcTemplate db;private static TransactionTemplate tx;private static DataSourceTransactionManager manager;
    private static PlanOnlyService projects;private static DomainScopeRepository scopes;private static FutureAuditDraftRepository drafts;
    private static ControlledTxtVerificationRepository proofs;private static LiveConsentRepository consents;private static LiveRunRepository runs;
    private static LiveAdmissionRepository admission;private static LiveEvidenceResultRepository evidence;
    private static LiveService enabled,disabled;private static LiveAuditWorker worker;private static LiveAuditRepository v2;private static ObjectMapper json;
    private static final String OWNER="live-v4-owner",VIEWER="live-v4-viewer";
    private static final UUID WS=PlanOnlyService.workspaceFor(OWNER);
    private static final String TARGET="https://example.com/__adops_missing_fixture";
    private static final ResolverIdentity TEST_IDENTITY=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"test-only-configured-resolver","test-v1");
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2g.v4.pg.url"),adminUser,adminPassword;
        if(url==null){
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
            pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();
            url=pg.getJdbcUrl();adminUser=pg.getUsername();adminPassword=pg.getPassword();
        }else{
            if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2g_v4_test"))throw new IllegalArgumentException("Dedicated loopback disposable fixture database required");
            adminUser=System.getProperty("adops.s2g.v4.pg.user","postgres");adminPassword=System.getProperty("adops.s2g.v4.pg.password","");
        }
        var adminSource=source(url,adminUser,adminPassword);var admin=new JdbcTemplate(adminSource);
        assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();
        String catalogue=ru.adops.domain.CatalogSnapshot.BASELINE;admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES(?,?,184)",catalogue,"a".repeat(64));
        int i=0;for(String id:List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28","X-01","M-X1","M-15","M-21","M-37","M-48a","M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02"))admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",catalogue,id,++i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");
        admin.execute("CREATE ROLE s2g_v4_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");
        admin.execute("GRANT USAGE ON SCHEMA public TO s2g_v4_runtime");
        admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA public TO s2g_v4_runtime");
        var runtime=source(url,"s2g_v4_runtime","fixture-only-test-password");
        db=new JdbcTemplate(runtime);manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);json=new ObjectMapper();
        projects=new PlanOnlyService(db,json);scopes=new DomainScopeRepository(db,json);drafts=new FutureAuditDraftRepository(db,json,manager);
        proofs=new ControlledTxtVerificationRepository(db,manager);consents=new LiveConsentRepository(db,json,manager);runs=new LiveRunRepository(db,manager);
        admission=new LiveAdmissionRepository(db,manager);evidence=new LiveEvidenceResultRepository(db,manager);v2=new LiveAuditRepository(db,json,manager,consents);
        var setupGate=new ScopeSetupGate(true,Set.of(WS),"test");
        var off=new MockEnvironment();off.setActiveProfiles("test");
        var on=new MockEnvironment().withProperty("ADOPS_LIVE_V4_ENABLED","true").withProperty("ADOPS_REAL_PROOF_ENABLED","true").withProperty("ADOPS_LIVE_HTTP_ENABLED","true")
            .withProperty("ADOPS_LIVE_EGRESS_APPROVED","true").withProperty("ADOPS_LIVE_HTTP_WORKER_ENABLED","true")
            .withProperty("ADOPS_LIVE_HTTP_WORKSPACE_IDS",WS.toString()).withProperty("ADOPS_DEV_USERNAME",OWNER).withProperty("ADOPS_DEV_ROLE","OWNER").withProperty("ADOPS_CONTROLLED_DNS_PIN","8.8.8.8")
            .withProperty("ADOPS_CONTROLLED_DNS_TLS_HOST","dns.google").withProperty("ADOPS_CONTROLLED_DNS_ID",TEST_IDENTITY.resolverId())
            .withProperty("ADOPS_CONTROLLED_DNS_REVISION",TEST_IDENTITY.resolverRevision());
        on.setActiveProfiles("test");
        // Construct TLS contexts only. NEVER invoke the concrete network adapters in these integration tests.
        var offGate=new LivePilotGate(off);var onGate=new LivePilotGate(on);
        var statics=new StaticLiveEvidenceRepository(db,json,manager);var content=new StaticContentLiveEvidenceRepository(db,json,manager);
        enabled=new LiveService(new OwnershipAccess(db),setupGate,onGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager,v2,json,statics,content);
        disabled=new LiveService(new OwnershipAccess(db),setupGate,offGate,drafts,scopes,proofs,consents,runs,evidence,projects,manager,v2,json,statics,content);
        worker=new LiveAuditWorker(offGate,setupGate,v2,json,"","OWNER",statics,content); // scheduled tick disabled; direct in-memory harness only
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
        var p=call(()->projects.createProject(WS,OWNER,new PlanOnlyModels.CreateProject("Live v4 isolated fixture",new PlanOnlyModels.Config(CANONICAL,"US","en","DESKTOP","UTC",100,4))));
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
    private static V4PreviewRequest policies(String value,String statics,String content){try{return new V4PreviewRequest(json.readTree(value),json.readTree(statics),json.readTree(content));}catch(Exception e){throw new AssertionError(e);}}
    @Test void allThreePolicyFamiliesShareFirstHopWithoutResourceRequests(){
        String llms="https://example.com/llms.txt";
        var x=setup(List.of("M-30","M-36","M-44","M-48b","M-54","M-55","M-72","M-73","X-02","M-10","M-15","M-01"),List.of(CANONICAL,llms),true);
        var req=policies("""
            [{"ruleId":"M-10","tlsUrl":"https://example.com/"}]
            ""","""
            [{"ruleId":"M-15","targets":[{"url":"https://example.com/","maxCommentBytes":0,"maxCommentBasisPoints":0}]}]
            ""","""
            [{"ruleId":"M-30","targets":[{"url":"https://example.com/","expectedRawInternalHrefHashes":["%s"]}]},
             {"ruleId":"M-36","targets":[{"url":"https://example.com/"}]},
             {"ruleId":"M-44","targets":[{"url":"https://example.com/"}]},
             {"ruleId":"M-48b","targets":[{"url":"https://example.com/","expectedType":"Article","requiredProperties":["HEADLINE"]}]},
             {"ruleId":"M-54","targets":[{"url":"https://example.com/","approvedCanonicalHashes":["%s"]}]},
             {"ruleId":"M-55","targets":[{"url":"https://example.com/","approvedCanonicalHashes":["%s"]}]},
             {"ruleId":"M-72","targets":[{"url":"https://example.com/","type":"Organization","idSha256":"%s","expectedHashes":{"NAME":"%s"}}]},
             {"ruleId":"M-73","targets":[{"url":"https://example.com/llms.txt","llmsRequired":true}]},
             {"ruleId":"X-02","targets":[{"url":"https://example.com/","allowedOrigins":["https://example.com/"]}]}]
            """.formatted(ru.adops.domain.audit.StaticContentEvidence.sha256("/bad%GG"),"b".repeat(64),"c".repeat(64),
                ru.adops.domain.audit.StaticContentEvidence.canonicalCompanyIdentitySha256("https://example.com/#org"),
                ru.adops.domain.audit.StaticContentEvidence.canonicalCompanyFactSha256(ru.adops.domain.audit.StaticContentEvidence.CompanyField.NAME,"Expected Ltd")));
        assertFalse(disabled.previewV4(WS,x.project(),x.draft().id(),OWNER,req).eligible());
        var preview=enabled.previewV4(WS,x.project(),x.draft().id(),OWNER,req);assertTrue(preview.eligible(),preview.blockers().toString());
        assertEquals(2,preview.expectedMaxRequests());assertEquals(4,preview.expectedMaxDnsQueries());assertEquals("live-http-audit-v4",preview.quotaRevision());
        var consent=enabled.approve(WS,x.project(),OWNER,new Approve(preview.previewId(),preview.previewSha256()));
        var run=enabled.launch(WS,x.project(),OWNER,UUID.randomUUID().toString(),new Launch(consent.consentId(),consent.consentSha256()));
        assertTrue(v2.claim(WS).isEmpty());assertTrue(v2.claim(WS,"live-http-audit-v3").isEmpty());var claim=v2.claim(WS,"live-http-audit-v4").orElseThrow();
        var dns=new AtomicInteger();var requests=new ArrayList<String>();
        String page="""
            <!doctype html><html><head><script type='application/ld+json'>{"@context":"https://schema.org","@type":"Article","headline":"private article"}</script><script type='application/ld+json'>{"@context":"https://schema.org","@type":"Organization","@id":"https://example.com/#org","name":"Actual Ltd"}</script></head><body><!--private-comment--><h1>H1</h1><p><strong>Private emphasis</strong></p><a href='/bad%GG'>Bad</a><a href='tel:+12025550101'>Phone</a><a href='mailto:private@example.com'>Mail</a><img src='https://unapproved.invalid/resource'></body></html>
            """;
        worker.process(claim,(n,t,m)->{dns.incrementAndGet();return List.of(new PublicAddress(new byte[]{8,8,8,8}));},
            q->{String u=q.url().toString();requests.add(u);assertTrue(Set.of(CANONICAL,llms).contains(u));boolean missing=u.equals(llms);return new Exchange(q.pin(),q.tlsServerName(),true,missing?404:200,
                List.of(new Header("Content-Type",missing?"text/plain":"text/html; charset=utf-8")),(missing?"missing":page).getBytes(StandardCharsets.UTF_8),true);},()->true);
        assertEquals(2,dns.get());assertEquals(List.of(CANONICAL,llms),requests);
        var done=enabled.run(WS,x.project(),run.runId(),VIEWER);assertEquals("COMPLETED_PARTIAL",done.status());assertEquals(0,done.informative());assertEquals(0,done.verdictCounts().get("PASS"));
        var rows=enabled.rules(WS,x.project(),run.runId(),VIEWER).items().stream().collect(java.util.stream.Collectors.toMap(RuleState::ruleId,q->q));
        for(String id:List.of("M-30","M-72","M-73","M-15")){assertEquals("FAIL",rows.get(id).verdict(),id);assertFalse(rows.get(id).complete());}
        for(String id:List.of("M-36","M-44","M-48b","M-54","M-55","X-02","M-10")){assertEquals("PARTIAL",rows.get(id).verdict(),id);assertFalse(rows.get(id).complete());}
        assertEquals("SKIPPED",rows.get("M-01").status());
        var ev=enabled.evidence(WS,x.project(),run.runId(),VIEWER).items();assertEquals(5,ev.size());
        var contentRows=ev.stream().filter(z->z.source().equals("HTTP_STATIC_CONTENT")).toList();assertEquals(2,contentRows.size());
        var html=contentRows.stream().filter(z->z.contentFacts().targetUrl().equals(CANONICAL)).findFirst().orElseThrow();assertEquals(8,html.ruleIds().size());
        assertEquals(FixtureRegistry.sha(page.getBytes(StandardCharsets.UTF_8)),html.contentFacts().bodySha256());assertEquals(0,html.contentFacts().hopIndex());
        String rendered=ev.toString();for(String raw:List.of("private article","Actual Ltd","private-comment","Private emphasis","bad%GG","private@example.com","unapproved.invalid/resource"))assertFalse(rendered.contains(raw));
        assertTrue(v2.claim(WS,"live-http-audit-v4").isEmpty());
    }
    @Test void actualMappedTlsContentOnlySingleRoot(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)throws Exception{
        var x=setup(List.of("M-36"),List.of(CANONICAL),true);
        var preview=enabled.previewV4(WS,x.project(),x.draft().id(),OWNER,policies("[]","[]","[{\"ruleId\":\"M-36\",\"targets\":[{\"url\":\"https://example.com/\"}]}]"));
        assertTrue(preview.eligible(),preview.blockers().toString());var c=enabled.approve(WS,x.project(),OWNER,new Approve(preview.previewId(),preview.previewSha256()));
        var run=enabled.launch(WS,x.project(),OWNER,UUID.randomUUID().toString(),new Launch(c.consentId(),c.consentSha256()));
        var claim=v2.claim(WS,"live-http-audit-v4").orElseThrow();
        try(var lab=new LiveAuditLoopbackLab(temp)){
            worker.process(claim,(n,t,m)->List.of(new PublicAddress(new byte[]{8,8,8,8})),lab.connector(),()->true);
            assertEquals(1,lab.dials());assertTrue(lab.secure().startsWith("GET / HTTP/1.1\r\nHost: example.com\r\n"));
        }
        var rs=enabled.rules(WS,x.project(),run.runId(),VIEWER).items().getFirst();assertEquals("PARTIAL",rs.verdict());assertFalse(rs.complete());
        assertTrue(enabled.evidence(WS,x.project(),run.runId(),OWNER).items().stream().anyMatch(e->e.source().equals("HTTP_STATIC_CONTENT")));
    }
}
