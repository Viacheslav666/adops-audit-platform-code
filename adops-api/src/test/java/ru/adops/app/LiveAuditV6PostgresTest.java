package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence.*;
import ru.adops.domain.scope.OwnershipVerificationPolicy.ResolverIdentity;
import ru.adops.domain.scope.OwnershipVerificationPolicy.Source;
import ru.adops.domain.scope.OwnershipVerificationPolicy.TxtReceipt;
import ru.adops.domain.scope.OwnershipVerificationPolicy.TxtRecord;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

/** Actual disposable staging PostgreSQL exact restricted role; synthetic proof/DIAL only, no DNS/HTTP. */
class LiveAuditV6PostgresTest {
    private static final String PW="ai-robots-fixture-only",OWNER="oidc:"+"a".repeat(64),VIEWER="oidc:"+"b".repeat(64),HASH="c".repeat(64);
    private static final String ROOT="https://example.com/robots.txt",TARGET="https://example.com/private-comparison";
    private static final ResolverIdentity RESOLVER=new ResolverIdentity(Source.CONTROLLED_DNS_TXT,"fixture-only-resolver","test-v1");
    private static final List<String> IDS=List.of("F-01","M-26","M-61","M-62");
    private final UUID ws=UUID.randomUUID(),other=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper();
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private PlanOnlyService projects;private DomainScopeRepository scopes;private FutureAuditDraftRepository drafts;private ControlledTxtVerificationRepository proofs;
    private LiveAuditRepository repo;private LiveConsentRepository consents;private LiveRunRepository runs;private AiRobotsLiveEvidenceRepository ai;private LivePilotGate gate;
    @BeforeEach void setup()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        String stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");
        execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString());
        migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        provision(ws,OWNER,"OWNER");provision(ws,VIEWER,"VIEWER");provision(other,OWNER,"OWNER");
        var runtime=source(stage,"adops_runtime",PW);db=new JdbcTemplate(runtime);tm=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(tm);
        new StagingDatabaseRoleGuard(db).verify();
        projects=new PlanOnlyService(db,json);scopes=new DomainScopeRepository(db,json);drafts=new FutureAuditDraftRepository(db,json,tm);proofs=new ControlledTxtVerificationRepository(db,tm);
        gate=mock(LivePilotGate.class);consents=new LiveConsentRepository(db,json,tm);repo=new LiveAuditRepository(db,json,tm,consents,gate);runs=new LiveRunRepository(db,tm,gate);ai=new AiRobotsLiveEvidenceRepository(db,json,tm,gate);
    }
    @AfterEach void stop(){if(pg!=null)pg.stop();}
    private record Setup(UUID project,FutureAuditDraftRepository.Draft draft,LiveV6Policy.Frozen frozen){}
    private Setup plan()throws Exception{
        var project=scoped(ws,()->projects.createProject(ws,OWNER,new PlanOnlyModels.CreateProject("AI robots fixture",new PlanOnlyModels.Config("https://example.com/","US","en","DESKTOP","UTC",100,4))));
        when(gate.v6Available(ws,project.id(),OWNER)).thenReturn(true);
        var dc=scoped(ws,()->scopes.createClaim(ws,project.id(),OWNER,"example.com"));
        var attempt=proofs.reserve(ws,project.id(),dc.id(),OWNER,UUID.randomUUID().toString(),RESOLVER);
        byte[] proof=dc.challengeValue().getBytes(StandardCharsets.US_ASCII);
        var receipt=new TxtReceipt(ws,project.id(),dc.id(),attempt.id(),attempt.question(),Source.CONTROLLED_DNS_TXT,RESOLVER.resolverId(),RESOLVER.resolverRevision(),
            "fixture-only-trace",Instant.now(),0,true,false,false,List.of(new TxtRecord(attempt.question(),List.of(proof))),FixtureRegistry.sha(proof),proof.length);
        assertEquals(ru.adops.domain.scope.OwnershipVerificationPolicy.Decision.MATCHED_CONTROLLED,proofs.finalize(attempt,receipt,ru.adops.domain.scope.OwnershipVerificationPolicy.Decision.MATCHED_CONTROLLED,RESOLVER).decision());
        var scope=scoped(ws,()->scopes.createScope(ws,project.id(),OWNER,List.of(new DomainScopeRepository.Target(ROOT,dc.id(),null),new DomainScopeRepository.Target(TARGET,dc.id(),null))));
        var draft=drafts.create(ws,project.id(),OWNER,scope.id(),project.configVersionId(),IDS);
        var input=new Input(ws,project.id(),scope.id(),draft.scopeSha256(),project.configVersionId(),CatalogSnapshot.BASELINE,Set.of(ROOT,TARGET),Set.copyOf(IDS),
            List.of(new PolicyInput("M-26",null,null,null,null,null,null,List.of(new RobotsPath(ROOT,TARGET,"Googlebot",true,true)),null,null)));
        Instant stamp=Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS);
        var ownerPolicy=json.readTree("""
          {"ownerDecisionVersion":"fixture-v6","ownerDeclaredAt":"%s","confirmOwnerPolicy":true,"cells":[
           {"robotsUrl":"%s","targetUrl":"%s","purpose":"SEARCH","agent":"oai-searchbot","expectedDecision":"ALLOW"},
           {"robotsUrl":"%s","targetUrl":"%s","purpose":"TRAINING","agent":"gptbot","expectedDecision":"DISALLOW"}],
           "separationPairs":[{"robotsUrl":"%s","targetUrl":"%s","searchAgent":"oai-searchbot","trainingAgent":"gptbot"}]}
          """.formatted(stamp,ROOT,TARGET,ROOT,TARGET,ROOT,TARGET));
        var empty=json.createArrayNode();
        var frozen=new LiveV6Policy(json).freeze(input,empty,empty,empty,ownerPolicy,Instant.now());
        assertEquals(1,frozen.roots().size());assertEquals(List.of(ROOT),frozen.roots().getFirst().allowedUrls());assertEquals(0,frozen.roots().getFirst().maxRedirects());
        return new Setup(project.id(),draft,frozen);
    }
    @Test void exactRootTypedFirstHopIndependentContrastAndRestrictedRole()throws Exception{
        Setup x=plan();String rows=json.writeValueAsString(x.frozen.rules()),roots=json.writeValueAsString(x.frozen.roots());
        // M26 lists comparison target among its targetUrls; V6 must not allow it as extra root or redirect.
        String extra=json.writeValueAsString(List.of(new RootRow(1,TARGET,List.of(TARGET),0),new RootRow(2,ROOT,List.of(ROOT),0)));
        assertThrows(LiveAuditRepository.Problem.class,()->repo.preview(ws,x.project,OWNER,x.draft.id(),rows,extra,LiveV6Policy.REVISION));
        String redirect=json.writeValueAsString(List.of(new RootRow(1,ROOT,List.of(TARGET,ROOT),3)));
        assertThrows(LiveAuditRepository.Problem.class,()->repo.preview(ws,x.project,OWNER,x.draft.id(),rows,redirect,LiveV6Policy.REVISION));
        var tampered=(ArrayNode)json.readTree(rows);
        for(JsonNode r:tampered)if(r.get("ruleId").textValue().equals("F-01"))for(JsonNode c:r.get("policy").get("cells"))
            if(c.get("purpose").textValue().equals("TRAINING"))((ObjectNode)c).put("expectedDecision","ALLOW");
        assertThrows(LiveAuditRepository.Problem.class,()->repo.preview(ws,x.project,OWNER,x.draft.id(),tampered.toString(),roots,LiveV6Policy.REVISION));
        assertThrows(LiveAuditRepository.Problem.class,()->repo.preview(ws,x.project,VIEWER,x.draft.id(),rows,roots,LiveV6Policy.REVISION));
        var preview=repo.preview(ws,x.project,OWNER,x.draft.id(),rows,roots,LiveV6Policy.REVISION);
        var consent=consents.approve(ws,x.project,OWNER,preview.base().id(),preview.base().previewSha256());
        String key=UUID.randomUUID().toString();
        assertThrows(RuntimeException.class,()->new LiveRunRepository(db,tm).launch(ws,x.project,OWNER,consent.id(),consent.consentSha256(),key));
        var run=runs.launch(ws,x.project,OWNER,consent.id(),consent.consentSha256(),key);
        assertEquals(run.id(),runs.launch(ws,x.project,OWNER,consent.id(),consent.consentSha256(),key).id());
        var claim=repo.claim(ws,x.project,LiveV6Policy.REVISION).orElseThrow();
        assertEquals(preview.base().createdAt(),ai.frozenPreviewCreatedAt(claim));
        var walk=repo.openWalk(claim,1);assertEquals(ROOT,walk.rootUrl());assertEquals(List.of(ROOT),walk.allowedUrls());
        var dns=repo.reserve(claim,walk.id(),0,"DNS",ROOT,walk.id()+":0:DNS",null,0);assertTrue(dns.allowed());
        assertTrue(repo.completeDns(claim,dns.intentId(),true,HASH,"08080808"));
        var dial=repo.reserve(claim,walk.id(),0,"DIAL",ROOT,walk.id()+":0:DIAL",dns.intentId(),1048576);assertTrue(dial.allowed());
        byte[] body="User-agent: oai-searchbot\nAllow: /private-comparison\nUser-agent: gptbot\nDisallow: /private-comparison\n".getBytes(StandardCharsets.UTF_8);
        var fact=AiRobotsDeclarationEvidence.evaluate(ROOT,new Observation(200,true,true,true,List.of("text/plain"),List.of(),body,FixtureRegistry.sha(body)),
            List.of(new Cell(TARGET,Purpose.SEARCH,"oai-searchbot",Decision.ALLOW),new Cell(TARGET,Purpose.TRAINING,"gptbot",Decision.DISALLOW)),
            List.of(new SeparationPair(TARGET,"oai-searchbot","gptbot")),Set.of(Rule.M_61,Rule.M_62,Rule.F_01),()->false);
        Instant observed=Instant.now().truncatedTo(ChronoUnit.MICROS);
        assertTrue(repo.completeDial(claim,dial.intentId(),new LiveAuditRepository.DialReceipt(200,true,true,body.length,FixtureRegistry.sha(body),"08080808",null,null,observed)));
        assertFalse(repo.reserve(claim,walk.id(),1,"DNS",TARGET,walk.id()+":1:DNS",null,0).allowed());
        var normalized=json.createObjectNode().put("bodyState",fact.bodyState().name());normalized.set("cells",json.valueToTree(fact.cells()));normalized.set("pairs",json.valueToTree(fact.pairs()));
        var wrong=normalized.deepCopy();((ObjectNode)wrong.get("pairs").get(0)).put("comparison","SEPARATION_CONFLICT");
        assertThrows(DataAccessException.class,()->direct(claim,()->insertEvidence(claim,walk.id(),dial.intentId(),wrong,null,null)));
        var wrongCell=normalized.deepCopy();((ObjectNode)wrongCell.get("cells").get(0)).put("observedDecision","DISALLOW");
        assertThrows(DataAccessException.class,()->direct(claim,()->insertEvidence(claim,walk.id(),dial.intentId(),wrongCell,null,null)));
        assertThrows(DataAccessException.class,()->direct(claim,()->insertEvidence(claim,walk.id(),dns.intentId(),normalized,null,null)));
        assertThrows(DataAccessException.class,()->direct(claim,()->insertEvidence(claim,walk.id(),dial.intentId(),normalized,"0".repeat(64),null)));
        assertThrows(DataAccessException.class,()->direct(claim,()->insertEvidence(claim,walk.id(),dial.intentId(),normalized,null,"0".repeat(64))));
        UUID eid=ai.append(claim,dial.intentId(),fact);assertEquals(eid,ai.append(claim,dial.intentId(),fact));
        var walkEvidence=repo.finishWalk(claim,walk.id(),"COMPLETE",observed);
        assertNotNull(walkEvidence);
        var aiJob=claim.jobs().stream().filter(j->j.ruleId().equals("M-61")).findFirst().orElseThrow();
        // Direct attempted legacy walk reference for an AI evaluator must not escape the family fence.
        assertThrows(DataAccessException.class,()->direct(claim,()->{
            db.update("INSERT INTO s2_live_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason,result_revision,reason_codes,missing_sources) VALUES(?,?,?,?,1,'COMPLETED','PARTIAL',false,'AI_SEARCH_DECLARATION_MATCH','ai-robots-declaration-http-v6','[\"AI_SEARCH_DECLARATION_MATCH\"]','[\"AGENT_READINESS\",\"BOT_PURPOSE_VERIFICATION\",\"SERVER_ACCESS\",\"VERIFIED_TRAFFIC\"]')",ws,x.project,claim.runId(),aiJob.jobId());
            return db.update("INSERT INTO s2_live_v2_rule_evidence(workspace_id,project_id,run_id,job_id,evidence_id) VALUES(?,?,?,?,?)",ws,x.project,claim.runId(),aiJob.jobId(),walkEvidence.id());
        }));
        var correct=List.of(
            new LiveAuditRepository.RuleOutcome("F-01","PARTIAL",false,List.of("AI_SEARCH_TRAINING_SEPARATION_MATCH"),List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","CDN_WAF_POLICY","SERVER_ACCESS","TRAINING_COMPLIANCE","USER_REQUEST_AGENT_POLICY","VERIFIED_TRAFFIC"),List.of(eid)),
            new LiveAuditRepository.RuleOutcome("M-26","NO_DATA",false,List.of("SOURCE_UNAVAILABLE"),List.of("CRAWLSEO","GSC_INSPECTIONS","HTTP"),List.of()),
            new LiveAuditRepository.RuleOutcome("M-61","PARTIAL",false,List.of("AI_SEARCH_DECLARATION_MATCH"),List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","SERVER_ACCESS","VERIFIED_TRAFFIC"),List.of(eid)),
            new LiveAuditRepository.RuleOutcome("M-62","PARTIAL",false,List.of("AI_TRAINING_DECLARATION_MATCH"),List.of("AGENT_READINESS","BOT_PURPOSE_VERIFICATION","OWNER_POLICY_INDEPENDENT_VERIFICATION","TRAINING_COMPLIANCE"),List.of(eid)));
        var forged=new ArrayList<>(correct);var original=correct.get(2);
        forged.set(2,new LiveAuditRepository.RuleOutcome("M-61","PARTIAL",false,List.of("AI_SEARCH_DECLARATION_CONFLICT_CANDIDATE"),original.missingSources(),List.of(eid)));
        assertFalse(repo.finishRun(claim,forged),"deferred exact typed comparison must roll back forged result");
        forged.set(2,new LiveAuditRepository.RuleOutcome("M-61","PARTIAL",false,original.reasonCodes(),original.missingSources(),List.of()));
        assertFalse(repo.finishRun(claim,forged),"deferred required evidence link may not be omitted");
        forged.set(2,new LiveAuditRepository.RuleOutcome("M-61","PASS",true,original.reasonCodes(),List.of(),List.of(eid)));
        assertFalse(repo.finishRun(claim,forged),"new declaration result cannot pass");
        assertTrue(repo.finishRun(claim,correct));
        var result=repo.ruleResults(ws,x.project,claim.runId(),VIEWER).stream().filter(z->Set.of("M-61","M-62","F-01").contains(z.ruleId())).toList();
        assertEquals(3,result.size());for(var r:result){assertEquals("PARTIAL",r.verdict());assertFalse(r.complete());assertEquals(List.of(eid),r.evidenceIds());}
        var evidence=ai.evidence(ws,x.project,claim.runId(),VIEWER).getFirst();assertEquals(eid,evidence.id());assertEquals(FixtureRegistry.sha(body),evidence.bodySha256());assertEquals(hash(ROOT),evidence.targetSha256());assertFalse(evidence.authorizesMetricPass());
        assertFalse(json.writeValueAsString(evidence.facts()).contains("private-comparison"));assertEquals("OWNER_DECLARED_POLICY",evidence.ownerPolicyTrust());
        assertEquals(1,count(ws,"s2_live_v6_ai_robots_evidence"));assertEquals(3,count(ws,"s2_live_v6_rule_evidence"));assertEquals(0,count(other,"s2_live_v6_ai_robots_evidence"));
        assertEquals(1,count(ws,"s2_live_v2_walk"));assertEquals(2,count(ws,"s2_live_v2_intent"));
        for(String table:List.of("s2_live_v6_ai_robots_evidence","s2_live_v6_rule_evidence")){
            assertFalse(db.queryForObject("SELECT has_any_column_privilege('adops_gsc_fixture_worker',?,'SELECT,INSERT,UPDATE,REFERENCES')",Boolean.class,table));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("UPDATE "+table+" SET workspace_id=workspace_id")));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("TRUNCATE "+table)));
        }
        assertThrows(RuntimeException.class,()->ai.append(claim,dial.intentId(),fact)); // terminal attempt cannot append/replay
    }
    private int insertEvidence(LiveAuditRepository.Claim c,UUID walk,UUID dial,JsonNode facts,String bodySha,String artifactSha){
        return db.update("INSERT INTO s2_live_v6_ai_robots_evidence(workspace_id,project_id,run_id,walk_id,dial_intent_id,id,normalized_payload,body_sha256,artifact_sha256) VALUES(?,?,?,?,?,?,?::jsonb,?,?)",ws,c.projectId(),c.runId(),walk,dial,UUID.randomUUID(),facts.toString(),bodySha,artifactSha);
    }
    private <T>T direct(LiveAuditRepository.Claim c,Supplier<T> action){return scoped(ws,()->{
        db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);
        db.queryForObject("SELECT set_config('adops.live_v6_enabled','on',true)",String.class);return action.get();
    });}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private static String hash(String x){return FixtureRegistry.sha(x.getBytes(StandardCharsets.UTF_8));}
    private void provision(UUID workspace,String actor,String role)throws Exception{
        var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'AI robots fixture'").replace("\\gset",";");
        execute(migrator,pre);
    }
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
