package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.domain.scope.OwnershipVerificationPolicy.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Lab metadata only. Actual authenticated DNS wire/HTTP adapters are independently loopback-tested. */
class S2dLivePersistencePostgresTest {
    private static PostgreSQLContainer<?> pg;private static JdbcTemplate db;private static TransactionTemplate tx;private static DomainScopeRepository scopes;private static FutureAuditDraftRepository drafts;
    private static ControlledTxtVerificationRepository controlled;private static TxtVerificationRepository fixture;private static LiveConsentRepository consents;private static LiveRunRepository runs;private static LiveAdmissionRepository admissions;private static LiveEvidenceResultRepository results;
    private static final String HASH="a".repeat(64),BODY="b".repeat(64);private static final ResolverIdentity LAB=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"lab-authenticated-dot","v1");
    private record F(UUID ws,UUID p,String owner,UUID config,DomainScopeRepository.Claim claim,DomainScopeRepository.Scope scope,FutureAuditDraftRepository.Draft draft){}
    private static F legacy;
    @BeforeAll static void start(){
        String url=System.getProperty("adops.s2d.fixture.pg.url"),user,password;
        if(url==null){assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");pg=new PostgreSQLContainer<>("postgres:17.7-alpine");pg.start();url=pg.getJdbcUrl();user=pg.getUsername();password=pg.getPassword();}
        else{if(!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/adops_s2d_test"))throw new IllegalArgumentException("Dedicated loopback synthetic DB required");user=System.getProperty("adops.s2d.fixture.pg.user","postgres");password=System.getProperty("adops.s2d.fixture.pg.password","");}
        var adminSource=source(url,user,password);var admin=new JdbcTemplate(adminSource);assertEquals(0,admin.queryForObject("SELECT count(*)::int FROM information_schema.tables WHERE table_schema='public'",Integer.class));
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").target("8").load().migrate();
        admin.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES('2026-12-23-v1',?,184)",HASH);
        for(int i:List.of(8,10)){String id="M-"+String.format("%02d",i);admin.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES('2026-12-23-v1',?,?,'AUTO','UNIMPLEMENTED',?::jsonb)",id,i,"{\"id\":\""+id+"\",\"mode\":\"AUTO\",\"readiness\":\"UNIMPLEMENTED\"}");}
        admin.execute("CREATE ROLE s2d_live_test_runtime LOGIN NOBYPASSRLS NOSUPERUSER PASSWORD 'fixture-only-test-password'");admin.execute("GRANT USAGE ON SCHEMA public TO s2d_live_test_runtime");admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s2d_live_test_runtime");
        var runtime=source(url,"s2d_live_test_runtime","fixture-only-test-password");db=new JdbcTemplate(runtime);var manager=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(manager);var json=new ObjectMapper();scopes=new DomainScopeRepository(db,json);drafts=new FutureAuditDraftRepository(db,json,manager);fixture=new TxtVerificationRepository(db,manager);
        legacy=create(List.of("M-08"));var a=fixture.reserve(legacy.ws,legacy.p,legacy.claim.id(),legacy.owner,"FIXTURE_ONLY",key());var r=fixture.finalize(a,receipt(legacy,a,Source.FIXTURE_ONLY,"fixture-adapter"),Decision.MATCHED_FIXTURE);assertEquals(Decision.MATCHED_FIXTURE,r.decision());
        Flyway.configure().dataSource(adminSource).locations("classpath:db/migration").load().migrate();admin.execute("GRANT SELECT,INSERT,UPDATE,DELETE,TRUNCATE ON ALL TABLES IN SCHEMA public TO s2d_live_test_runtime");
        controlled=new ControlledTxtVerificationRepository(db,manager);consents=new LiveConsentRepository(db,json,manager);runs=new LiveRunRepository(db,manager);admissions=new LiveAdmissionRepository(db,manager);results=new LiveEvidenceResultRepository(db,manager);
    }
    @AfterAll static void stop(){if(pg!=null)pg.stop();}
    private static PGSimpleDataSource source(String url,String user,String pass){var d=new PGSimpleDataSource();d.setURL(url);d.setUser(user);d.setPassword(pass);return d;}
    private static <T>T in(UUID ws,Supplier<T> operation){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return operation.get();});}
    private static F create(List<String> rules){UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID();String owner="s2d-"+UUID.randomUUID();
        record Seed(DomainScopeRepository.Claim c,DomainScopeRepository.Scope s){}
        Seed seed=in(ws,()->{
            db.update("INSERT INTO s1_workspace VALUES(?,'Lab')",ws);db.update("INSERT INTO s1_member VALUES(?,?,'OWNER')",ws,owner);db.update("INSERT INTO s1_member VALUES(?,'viewer','VIEWER')",ws);db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Lab')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{}')",ws,p,config);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws,p);
            var c=scopes.createClaim(ws,p,owner,"example.com");var s=scopes.createScope(ws,p,owner,List.of(new DomainScopeRepository.Target("https://example.com/known-missing",c.id(),null)));return new Seed(c,s);
        });
        var d=drafts.create(ws,p,owner,seed.s.id(),config,rules);return new F(ws,p,owner,config,seed.c,seed.s,d);
    }
    private static String key(){return UUID.randomUUID().toString();}
    private static TxtReceipt receipt(F f,TxtVerificationRepository.Attempt a,Source source,String resolver){return new TxtReceipt(f.ws,f.p,f.claim.id(),a.id(),a.question(),source,resolver,"v1","trace-lab",Instant.now(),0,true,false,false,List.of(new TxtRecord(a.question(),List.of(f.claim.challengeValue().getBytes(StandardCharsets.US_ASCII)))),HASH,128);}
    private static LiveConsentRepository.Preview preview(F f){var a=controlled.reserve(f.ws,f.p,f.claim.id(),f.owner,key(),LAB);var r=controlled.finalize(a,receipt(f,a,Source.CONTROLLED_DNS_TXT,LAB.resolverId()),Decision.MATCHED_CONTROLLED,LAB);assertEquals(Decision.MATCHED_CONTROLLED,r.decision());assertTrue(controlled.controlledProof(f.ws,f.p,f.claim.id(),f.owner).isPresent());return consents.preview(f.ws,f.p,f.owner,f.draft.id(),"https://example.com/known-missing",true);}
    private static LiveConsentRepository.Consent consent(F f,LiveConsentRepository.Preview v){return consents.approve(f.ws,f.p,f.owner,v.id(),v.previewSha256());}
    private static LiveRunRepository.Run launch(F f,LiveConsentRepository.Consent c,String k){return runs.launch(f.ws,f.p,f.owner,c.id(),c.consentSha256(),k);}
    private record Dial(LiveRunRepository.Claim claim,UUID intentId,Instant observedAt){}
    private static Dial acquire(F f){var c=runs.claim(f.ws).orElseThrow();String dnsKey=key();var dns=admissions.reserve(c,"DNS",c.targetUrl(),dnsKey,null,0);assertTrue(dns.allowed());assertTrue(dns.newlyIssued());assertFalse(admissions.reserve(c,"DNS",c.targetUrl(),dnsKey,null,0).allowed());assertFalse(admissions.reserve(c,"DIAL",c.targetUrl(),key(),dns.intentId(),1048576).allowed());assertTrue(admissions.complete(c,dns.intentId(),"COMPLETE",2,0,HASH));var dial=admissions.reserve(c,"DIAL",c.targetUrl(),key(),dns.intentId(),1048576);assertTrue(dial.allowed());assertFalse(admissions.reserve(c,"DIAL",c.targetUrl(),key(),dns.intentId(),1048576).allowed());Instant time=Instant.now();assertTrue(admissions.complete(c,dial.intentId(),"COMPLETE",0,23,BODY));return new Dial(c,dial.intentId(),time);}
    @Test void previousFixtureCannotCreateControlledProofAndGateIsExplicit(){
        assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_controlled_txt_proof",Integer.class)));assertEquals("CONTROLLED_PROOF_REQUIRED",assertThrows(LiveConsentRepository.Problem.class,()->consents.preview(legacy.ws,legacy.p,legacy.owner,legacy.draft.id(),"https://example.com/known-missing",true)).code());
        var a=fixture.list(legacy.ws,legacy.p,legacy.claim.id(),legacy.owner).getFirst().attempt();assertThrows(DataAccessException.class,()->in(legacy.ws,()->db.update("INSERT INTO s2_controlled_txt_proof(workspace_id,project_id,claim_id,attempt_id,source,resolver_id,resolver_revision,trace_id,receipt_sha256,observed_at,valid_until) VALUES(?,?,?,?,'CONTROLLED_DNS_TXT','lab','v1','trace',?,clock_timestamp(),clock_timestamp()+interval '1 minute')",legacy.ws,legacy.p,legacy.claim.id(),a.id(),HASH)));
    }
    @Test void controlledProofConsentAndLivePassWithUnsupportedRule(){F f=create(List.of("M-08","M-10"));var v=preview(f);assertEquals(2,v.rulePolicy().size());assertEquals("http-live-m08-v1",v.rulePolicy().getFirst().evaluatorRevision());assertEquals("UNIMPLEMENTED",v.rulePolicy().getLast().evaluatorRevision());assertEquals(1,v.proofBindings().size());var c=consent(f,v);assertEquals(c,consent(f,v));assertEquals(c,consents.validateCurrent(f.ws,f.p,c.id()));
        String k=key();var run=launch(f,c,k);assertEquals(run,launch(f,c,k));assertEquals(run,runs.replay(f.ws,f.p,f.owner,c.id(),c.consentSha256(),k).orElseThrow());assertThrows(LiveRunRepository.Problem.class,()->launch(f,c,key()));
        Dial d=acquire(f);assertTrue(results.finish(d.claim,d.intentId,new LiveEvidenceResultRepository.Observation(404,true,true,23,BODY,d.observedAt),null));var snap=runs.snapshot(f.ws,f.p,run.id(),f.owner).orElseThrow();assertEquals("COMPLETED_PARTIAL",snap.run().status());assertEquals("PASS",snap.jobs().getFirst().verdict());assertEquals("NO_DATA",snap.jobs().getLast().verdict());var evidence=results.evidence(f.ws,f.p,run.id(),"viewer").getFirst();assertEquals(404,evidence.httpStatus());assertEquals(BODY,evidence.responseBodySha256());assertTrue(evidence.artifactBytes()>0);assertFalse(results.finish(d.claim,d.intentId,new LiveEvidenceResultRepository.Observation(404,true,true,23,BODY,d.observedAt),null));
        assertEquals(2,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent",Integer.class)));assertEquals(1,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_evidence",Integer.class)));assertThrows(DataAccessException.class,()->in(f.ws,()->db.update("UPDATE s2_live_evidence SET http_status=200")));assertEquals(0,in(legacy.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_evidence WHERE workspace_id=?",Integer.class,f.ws)));
    }
    @Test void observedRedirectIsDefectNotFollowed(){F f=create(List.of("M-08"));var c=consent(f,preview(f));var run=launch(f,c,key());Dial d=acquire(f);assertTrue(results.finish(d.claim,d.intentId,new LiveEvidenceResultRepository.Observation(302,true,true,23,BODY,d.observedAt),null));var snap=runs.snapshot(f.ws,f.p,run.id(),f.owner).orElseThrow();assertEquals("COMPLETED",snap.run().status());assertEquals("FAIL",snap.jobs().getFirst().verdict());assertEquals("MISSING_STATUS_WRONG",snap.jobs().getFirst().reason());}
    @Test void revocationStopsFurtherIoAndCancellationNoFalseResult(){F f=create(List.of("M-08"));var c=consent(f,preview(f));var run=launch(f,c,key());var claim=runs.claim(f.ws).orElseThrow();var dns=admissions.reserve(claim,"DNS",claim.targetUrl(),key(),null,0);assertTrue(dns.allowed());assertEquals("REVOKED",consents.revoke(f.ws,f.p,f.owner,c.id()).status());assertFalse(admissions.complete(claim,dns.intentId(),"COMPLETE",2,0,HASH));assertFalse(admissions.reserve(claim,"DIAL",claim.targetUrl(),key(),dns.intentId(),1048576).allowed());assertFalse(results.finish(claim,null,null,"ADMISSION_DENIED"));assertTrue(runs.claim(f.ws).isEmpty());assertEquals("CONSENT_STALE",runs.jobs(f.ws,f.p,run.id(),f.owner).getFirst().reason());
        F other=create(List.of("M-08"));var cr=consent(other,preview(other));var rr=launch(other,cr,key());assertEquals("CANCELLED",runs.cancel(other.ws,other.p,rr.id(),other.owner).status());assertTrue(runs.claim(other.ws).isEmpty());assertEquals("NO_DATA",runs.jobs(other.ws,other.p,rr.id(),other.owner).getFirst().verdict());assertEquals(List.of(),results.evidence(other.ws,other.p,rr.id(),other.owner));
    }
    @Test void concurrentClaimAndIntentSingleDispatchWithAtomicEvidenceRollback(){F f=create(List.of("M-08"));var consent=consent(f,preview(f));var run=launch(f,consent,key());
        LiveRunRepository.Claim claim;
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
            var a=pool.submit(()->runs.claim(f.ws));var b=pool.submit(()->runs.claim(f.ws));try{var one=a.get(5,TimeUnit.SECONDS);var two=b.get(5,TimeUnit.SECONDS);assertNotEquals(one.isPresent(),two.isPresent());claim=one.orElseGet(two::orElseThrow);}catch(Exception e){throw new AssertionError(e);}
            assertFalse(admissions.reserve(claim,"DNS","https://example.com/not-approved",key(),null,0).allowed());
            String k=key();var d1=pool.submit(()->admissions.reserve(claim,"DNS",claim.targetUrl(),k,null,0));var d2=pool.submit(()->admissions.reserve(claim,"DNS",claim.targetUrl(),k,null,0));
            LiveAdmissionRepository.Admission dns;try{var x=d1.get(5,TimeUnit.SECONDS);var y=d2.get(5,TimeUnit.SECONDS);assertNotEquals(x.allowed(),y.allowed());assertEquals(x.intentId(),y.intentId());dns=x.allowed()?x:y;}catch(Exception e){throw new AssertionError(e);}
            assertTrue(admissions.complete(claim,dns.intentId(),"COMPLETE",2,0,HASH));var dial=admissions.reserve(claim,"DIAL",claim.targetUrl(),key(),dns.intentId(),1048576);assertTrue(dial.allowed());Instant observed=Instant.now();assertTrue(admissions.complete(claim,dial.intentId(),"COMPLETE",0,23,BODY));
            // Deliberately mismatch trusted body digest: evidence trigger must roll back blob and result.
            assertFalse(results.finish(claim,dial.intentId(),new LiveEvidenceResultRepository.Observation(404,true,true,23,"c".repeat(64),observed),null));
            assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_artifact",Integer.class)));assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_result",Integer.class)));assertEquals("RUNNING",runs.get(f.ws,f.p,run.id(),f.owner).orElseThrow().status());
            assertTrue(results.finish(claim,dial.intentId(),new LiveEvidenceResultRepository.Observation(404,true,true,23,BODY,observed),null));assertEquals("COMPLETED",runs.get(f.ws,f.p,run.id(),f.owner).orElseThrow().status());
        }
    }
    @Test void previewHashExactScopeAndCurrentConfigConsentFence(){F f=create(List.of("M-08"));var v=preview(f);
        assertEquals("TARGET_OUT_OF_SCOPE",assertThrows(LiveConsentRepository.Problem.class,()->consents.preview(f.ws,f.p,f.owner,f.draft.id(),"https://example.com/not-approved",true)).code());
        assertEquals("PREVIEW_HASH_MISMATCH",assertThrows(LiveConsentRepository.Problem.class,()->consents.approve(f.ws,f.p,f.owner,v.id(),"0".repeat(64))).code());
        assertEquals(403,assertThrows(LiveConsentRepository.Problem.class,()->consents.approve(f.ws,f.p,"viewer",v.id(),v.previewSha256())).status());
        var c=consent(f,v);var r=launch(f,c,key());in(f.ws,()->{UUID next=UUID.randomUUID();db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{}')",f.ws,f.p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,f.ws,f.p);return true;});
        assertThrows(LiveConsentRepository.Problem.class,()->consents.validateCurrent(f.ws,f.p,c.id()));assertTrue(runs.claim(f.ws).isEmpty());assertEquals("COMPLETED_PARTIAL",runs.get(f.ws,f.p,r.id(),f.owner).orElseThrow().status());assertEquals("CONSENT_STALE",runs.jobs(f.ws,f.p,r.id(),f.owner).getFirst().reason());assertEquals(0,in(f.ws,()->db.queryForObject("SELECT count(*)::int FROM s2_live_intent",Integer.class)));
    }

}
