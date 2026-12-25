package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.canonry.CanonryGraphConnector;
import ru.adops.app.connector.canonry.CanonryGraphWorkflowFixture;
import ru.adops.domain.CatalogSnapshot;

import javax.sql.DataSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual restricted staging PostgreSQL. S3i fixture uses only synthetic in-memory response bodies in this disposable DB. */
class StoredOwnGraphPostgresTest {
    private static final String PW="own-graph-fixture-only",HASH="a".repeat(64),OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private CanonryGraphImportRepository imports;private StoredImportRepository stored;private CanonryGraphConnector.Binding binding;
    private record Imported(UUID id,CanonryGraphConnector.Receipt receipt){}
    @BeforeEach void setup()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());var admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        String stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString());
        migrator=source(stage,"adops_migrator",PW);execute(migrator,read("grants.sql"));
        provision(ws,OWNER,"OWNER");provision(ws,VIEWER,"VIEWER");provision(ws,OTHER,"OWNER");provision(ws2,OWNER,"OWNER");
        var runtime=source(stage,"adops_runtime",PW);db=new JdbcTemplate(runtime);tm=new DataSourceTransactionManager(runtime);tx=new TransactionTemplate(tm);
        new StagingDatabaseRoleGuard(db).verify();
        scoped(ws,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Own graph fixture')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;});
        imports=new CanonryGraphImportRepository(db,json,tm);stored=new StoredImportRepository(db,json,tm);
        binding=new CanonryGraphConnector.Binding(ws,p,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"fixture-ref",CanonryGraphConnector.VERSION,"project1","provider-project","example.com","example.com",cfg);
    }
    @AfterEach void stop(){if(pg!=null)pg.stop();}
    @Test void boundedOwnPathAndEarliestReciprocalWitnessesAreExactAndImmutable(){
        // Two separate stored imports. No cross-import halves, no new requests during evaluation.
        Imported reciprocal=store("reciprocal",2,List.of(new int[]{0,1},new int[]{1,0},new int[]{0,1}));
        Imported chain=store("chain",10,java.util.stream.IntStream.range(0,9).mapToObj(i->new int[]{i,i+1}).toList());
        var root=page(reciprocal,0);var child=page(reciprocal,1);
        var own=new CanonryWitnessEvaluator.Policy("N-17",List.of(child.urlSha256()),null);
        var pairs=new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(root.urlSha256(),child.urlSha256()),new CanonryWitnessEvaluator.ReciprocalPair(child.urlSha256(),root.urlSha256())));
        var rules=List.of("N-17","F-07");
        var plan=plan(reciprocal,rules,90,List.of(own,pairs));assertEquals("stored-import-evaluator-v6",plan.evaluatorRevision());
        var evaluator=new StoredImportEvaluator();String key=UUID.randomUUID().toString();
        // Keep valid group kinds/bounds, forge a different target identity; independent SQL must reject.
        var forgedTarget=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-17");var old=results.get(n);
            var original=(CanonryWitnessEvaluator.NavigationWitness)old.witnessGroups().getFirst();
            results.set(n,copy(old,List.of(new CanonryWitnessEvaluator.NavigationWitness("f".repeat(64),original.refs())),old.reasonCodes(),old.evidence(),old.matchedEvidenceCount()));
            return results;
        }));assertTrue(forgedTarget.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));
        var forgedPair=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"F-07");var old=results.get(n);
            var groups=new ArrayList<>(old.witnessGroups());var a=(CanonryWitnessEvaluator.ReciprocalWitness)groups.getFirst();var r=a.refs();
            groups.set(0,new CanonryWitnessEvaluator.ReciprocalWitness(a.hubUrlSha256(),a.childUrlSha256(),List.of(r.get(0),r.get(3),r.get(2),r.get(1))));
            results.set(n,copy(old,groups,old.reasonCodes(),old.evidence(),old.matchedEvidenceCount()));return results;
        }));assertTrue(forgedPair.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));
        var omitted=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),UUID.randomUUID().toString(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-17");var old=results.get(n);
            results.set(n,copy(old,old.witnessGroups(),old.reasonCodes(),old.evidence().subList(0,old.evidence().size()-1),old.matchedEvidenceCount()-1));return results;
        }));assertTrue(omitted.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));
        // Direct SQL can neither introduce another import/ordinal/hash nor give a new witness a PASS.
        var frozenSource=plan.sources().getFirst();
        assertThrows(DataAccessException.class,()->scoped(ws,()->{
            UUID r=rawRun(plan);
            return db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,r,UUID.randomUUID(),"CANONRY_GRAPH",chain.id,frozenSource.normalizedSha256(),"PAGE",1);
        }));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{
            UUID r=rawRun(plan);
            return db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,r,UUID.randomUUID(),"CANONRY_GRAPH",reciprocal.id,frozenSource.normalizedSha256(),"EDGE",999);
        }));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{
            UUID r=rawRun(plan);
            return db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,r,UUID.randomUUID(),"CANONRY_GRAPH",reciprocal.id,"0".repeat(64),"PAGE",1);
        }));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{
            UUID r=rawRun(plan);
            return db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,witness_groups) VALUES(?,?,?,?,?,'COMPLETED','PASS',false,'[\"RETAINED_OWN_NAVIGATION_PATH\"]','[]','[]',0,0,'[]')",ws,p,r,"N-17",CatalogSnapshot.BASELINE);
        }));
        assertEquals(0,count(ws,"s6_stored_run"));
        var run=stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v6",run.evaluatorRevision());assertEquals("COMPLETED_PARTIAL",run.status());
        var rows=rows(run.runId());var n17=rows.get("N-17");var f07=rows.get("F-07");
        assertEquals("PARTIAL",n17.verdict());assertEquals("PARTIAL",f07.verdict());assertFalse(n17.complete());assertFalse(f07.complete());
        assertFalse(n17.authorizesMetricPass());assertEquals(List.of("RETAINED_OWN_NAVIGATION_PATH"),n17.reasonCodes());assertEquals(List.of("RETAINED_RECIPROCAL_ANCHOR_PAIR"),f07.reasonCodes());
        assertEquals(3,n17.matchedEvidenceCount());assertEquals(4,f07.matchedEvidenceCount());assertEquals(0,f07.omittedEvidenceCount());assertEquals(2,f07.witnessGroups().size());
        int forward=edge(reciprocal,root,child),reverse=edge(reciprocal,child,root);
        var path=n17.witnessGroups().get(0).get("refs");assertRef(path.get(0),"PAGE",root.ordinal());assertRef(path.get(1),"EDGE",forward);assertRef(path.get(2),"PAGE",child.ordinal());
        for(var group:f07.witnessGroups()) {
            var a=group.get("hubUrlSha256").textValue().equals(root.urlSha256())?root:child;
            var b=a==root?child:root;
            var r=group.get("refs");assertRef(r.get(0),"PAGE",a.ordinal());assertRef(r.get(1),"EDGE",edge(reciprocal,a,b));assertRef(r.get(2),"PAGE",b.ordinal());assertRef(r.get(3),"EDGE",edge(reciprocal,b,a));
        }
        var evidence=stored.evidence(ws,p,VIEWER,run.runId());assertEquals(4,evidence.size());
        for(var e:evidence)assertEquals(reciprocal.id,e.importId());assertFalse(n17.witnessGroups().toString().contains("https://"));
        assertEquals(run,stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("Replay must not reevaluate");}));
        assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws,p,VIEWER,plan.planId(),plan.planHash(),key,evaluator::evaluate));
        assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws,p,OTHER,plan.planId(),plan.planHash(),key,evaluator::evaluate));
        assertThrows(StoredImportRepository.Problem.class,()->stored.getRun(ws2,p,OWNER,run.runId()));

        // Exactly 8 hops retained; 9th target, root itself, and one-way reciprocal pair cannot witness.
        var depth8=page(chain,8);var depth9=page(chain,9);var chainRoot=page(chain,0);var chainChild=page(chain,1);
        var chainPlan=plan(chain,rules,90,List.of(new CanonryWitnessEvaluator.Policy("N-17",List.of(depth8.urlSha256(),depth9.urlSha256(),chainRoot.urlSha256()),null),
            new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(chainRoot.urlSha256(),chainChild.urlSha256())))));
        var chainRun=stored.launch(ws,p,OWNER,chainPlan.planId(),chainPlan.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        var chainRows=rows(chainRun.runId());var chainN=chainRows.get("N-17");var chainF=chainRows.get("F-07");
        assertEquals("PARTIAL",chainN.verdict());assertEquals(17,chainN.matchedEvidenceCount());assertEquals(1,chainN.witnessGroups().size());
        assertEquals(depth8.urlSha256(),chainN.witnessGroups().get(0).get("targetUrlSha256").textValue());
        assertEquals("NO_DATA",chainF.verdict());assertEquals(List.of("NO_RETAINED_GRAPH_WITNESS"),chainF.reasonCodes());assertEquals(0,chainF.witnessGroups().size());
        var chainRefs=chainN.witnessGroups().get(0).get("refs");
        for(int i=0;i<=8;i++){assertRef(chainRefs.get(i*2),"PAGE",page(chain,i).ordinal());if(i<8)assertRef(chainRefs.get(i*2+1),"EDGE",edge(chain,page(chain,i),page(chain,i+1)));}
        // Separate source, stale receipt has no actual positive group even if exact target/labels exist.
        var stale=plan(reciprocal,rules,1,List.of(own,pairs));var staleRun=stored.launch(ws,p,OWNER,stale.planId(),stale.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        for(var z:rows(staleRun.runId()).values()){assertEquals("NO_DATA",z.verdict());assertEquals(List.of("FRESH_COMPATIBLE_GRAPH_REQUIRED"),z.reasonCodes());assertTrue(z.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));assertEquals(0,z.witnessGroups().size());}
        var omittedPolicy=plan(reciprocal,rules,90,List.of());var missingRun=stored.launch(ws,p,OWNER,omittedPolicy.planId(),omittedPolicy.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        for(var z:rows(missingRun.runId()).values()){assertEquals(List.of("GRAPH_POLICY_REQUIRED"),z.reasonCodes());assertFalse(z.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));assertEquals(0,z.witnessGroups().size());}
        // Existing graph-only evaluation stays v5, nullable witness field never populated.
        var legacy=stored.createPlan(ws,p,OWNER,cfg,CatalogSnapshot.BASELINE,List.of("M-38"),List.of(new StoredImportRepository.SourceSelection("CANONRY_GRAPH",reciprocal.id)),90,List.of(),List.of(new CanonryGraphEvaluator.Policy("M-38",null,List.of(child.urlSha256()),null)));
        assertEquals("stored-import-evaluator-v5",legacy.evaluatorRevision());
        var legacyRun=stored.launch(ws,p,OWNER,legacy.planId(),legacy.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        assertNull(rows(legacyRun.runId()).get("M-38").witnessGroups());
        // Mixed V6 with no graph source must delegate old rules to exact prior V1 semantics:
        // M-X7 is unsupported without the old manual-source trigger, while N-17 is selected and NO_DATA.
        UUID crawlId=storeCrawlSeo();
        var noGraph=stored.createPlan(ws,p,OWNER,cfg,CatalogSnapshot.BASELINE,List.of("N-17","M-X7"),
            List.of(new StoredImportRepository.SourceSelection("CRAWLSEO",crawlId)),90,List.of(),List.of(),List.of(own));
        assertEquals("stored-import-evaluator-v6",noGraph.evaluatorRevision());assertEquals(List.of("N-17"),noGraph.supportedRuleIds());assertEquals(List.of("M-X7"),noGraph.unsupportedRuleIds());
        var noGraphRun=stored.launch(ws,p,OWNER,noGraph.planId(),noGraph.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        var noGraphRows=rows(noGraphRun.runId());assertEquals("SKIPPED",noGraphRows.get("M-X7").status());assertNull(noGraphRows.get("M-X7").witnessGroups());
        assertEquals("COMPLETED",noGraphRows.get("N-17").status());assertEquals("NO_DATA",noGraphRows.get("N-17").verdict());
        assertEquals(List.of("FRESH_COMPATIBLE_GRAPH_REQUIRED"),noGraphRows.get("N-17").reasonCodes());
        // Mixed V6 and prior V5 graph rule keeps prior behavior and omits new fields on M-38.
        var mixed=stored.createPlan(ws,p,OWNER,cfg,CatalogSnapshot.BASELINE,List.of("N-17","M-38"),
            List.of(new StoredImportRepository.SourceSelection("CANONRY_GRAPH",reciprocal.id)),90,List.of(),
            List.of(new CanonryGraphEvaluator.Policy("M-38",null,List.of(child.urlSha256()),null)),List.of(own));
        var mixedRun=stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        var mixedRows=rows(mixedRun.runId());assertEquals("PARTIAL",mixedRows.get("N-17").verdict());assertEquals("PARTIAL",mixedRows.get("M-38").verdict());
        assertEquals(List.of("RETAINED_FOLLOWABLE_PATH"),mixedRows.get("M-38").reasonCodes());assertNull(mixedRows.get("M-38").witnessGroups());
        // Upper-bound groups are never split or truncated. Five 8-hop paths share exactly one root.
        var starEdges=new ArrayList<int[]>();for(int g=0;g<5;g++)for(int h=1;h<=8;h++){int node=g*8+h;starEdges.add(new int[]{h==1?0:node-1,node});}
        Imported star=store("fivepaths",41,starEdges);var targets=new ArrayList<String>();for(int g=1;g<=5;g++)targets.add(page(star,g*8).urlSha256());
        var starPlan=plan(star,List.of("N-17"),90,List.of(new CanonryWitnessEvaluator.Policy("N-17",targets,null)));
        var starRun=stored.launch(ws,p,OWNER,starPlan.planId(),starPlan.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        var starResult=rows(starRun.runId()).get("N-17");assertEquals(5,starResult.witnessGroups().size());assertEquals(81,starResult.matchedEvidenceCount());assertEquals(0,starResult.omittedEvidenceCount());
        for(var group:starResult.witnessGroups()){
            var r=group.get("refs");assertEquals(17,r.size());
            int end=0;for(int g=1;g<=5;g++)if(page(star,g*8).urlSha256().equals(group.get("targetUrlSha256").textValue()))end=g*8;
            assertTrue(end>0);int branch=end-7;var from=page(star,0);assertRef(r.get(0),"PAGE",from.ordinal());
            for(int h=0;h<8;h++){var to=page(star,branch+h);assertRef(r.get(2*h+1),"EDGE",edge(star,from,to));assertRef(r.get(2*h+2),"PAGE",to.ordinal());from=to;}
        }
        var starEvidence=stored.evidence(ws,p,VIEWER,starRun.runId());assertEquals(81,starEvidence.size());
        assertEquals(new HashSet<>(starResult.evidenceIds()),starEvidence.stream().map(StoredImportRepository.Evidence::evidenceId).collect(java.util.stream.Collectors.toSet()));
        assertTrue(starEvidence.stream().allMatch(e->e.importId().equals(star.id)));
        // Twenty disjoint reciprocal pairs produce exactly 80 different PAGE/EDGE refs.
        var manyEdges=new ArrayList<int[]>();for(int i=0;i<20;i++){manyEdges.add(new int[]{2*i,2*i+1});manyEdges.add(new int[]{2*i+1,2*i});}
        Imported many=store("twentypairs",40,manyEdges);var manyPairs=new ArrayList<CanonryWitnessEvaluator.ReciprocalPair>();
        for(int i=0;i<20;i++)manyPairs.add(new CanonryWitnessEvaluator.ReciprocalPair(page(many,2*i).urlSha256(),page(many,2*i+1).urlSha256()));
        var manyPlan=plan(many,List.of("F-07"),90,List.of(new CanonryWitnessEvaluator.Policy("F-07",null,manyPairs)));
        var manyRun=stored.launch(ws,p,OWNER,manyPlan.planId(),manyPlan.planHash(),UUID.randomUUID().toString(),evaluator::evaluate);
        var manyResult=rows(manyRun.runId()).get("F-07");assertEquals(20,manyResult.witnessGroups().size());assertEquals(80,manyResult.matchedEvidenceCount());assertEquals(0,manyResult.omittedEvidenceCount());
        for(var group:manyResult.witnessGroups()){
            int k=-1;for(int i=0;i<20;i++)if(page(many,2*i).urlSha256().equals(group.get("hubUrlSha256").textValue()))k=i;
            assertTrue(k>=0);var a=page(many,2*k);var b=page(many,2*k+1);assertEquals(b.urlSha256(),group.get("childUrlSha256").textValue());var r=group.get("refs");assertEquals(4,r.size());
            assertRef(r.get(0),"PAGE",a.ordinal());assertRef(r.get(1),"EDGE",edge(many,a,b));assertRef(r.get(2),"PAGE",b.ordinal());assertRef(r.get(3),"EDGE",edge(many,b,a));
        }
        var manyEvidence=stored.evidence(ws,p,VIEWER,manyRun.runId());assertEquals(80,manyEvidence.size());
        assertEquals(new HashSet<>(manyResult.evidenceIds()),manyEvidence.stream().map(StoredImportRepository.Evidence::evidenceId).collect(java.util.stream.Collectors.toSet()));
        assertTrue(manyEvidence.stream().allMatch(e->e.importId().equals(many.id)));
        // Direct SQL shape/policy forgery cannot rely on Java input validation.
        var raw=json.createArrayNode().addObject().put("ruleId","N-17").put("url","https://example.com/private");
        assertThrows(DataAccessException.class,()->scoped(ws,()->insertPlanRaw(reciprocal,"[\"N-17\"]","["+raw.toString()+"]")));
        assertThrows(DataAccessException.class,()->scoped(ws,()->insertPlanRaw(reciprocal,"[\"N-17\"]","[{\"ruleId\":\"N-17\",\"ownTargetUrlSha256\":[\""+child.urlSha256()+"\",\""+child.urlSha256()+"\"]}]")));
        assertThrows(DataAccessException.class,()->scoped(ws,()->insertPlanRaw(reciprocal,"[\"M-38\"]","[{\"ruleId\":\"N-17\",\"ownTargetUrlSha256\":[\""+child.urlSha256()+"\"]}]")));
        for(String table:List.of("s6_stored_plan","s6_stored_rule_result","s6_stored_evidence")){
            assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("UPDATE "+table+" SET workspace_id=workspace_id")));assertThrows(DataAccessException.class,()->scoped(ws,()->db.update("DELETE FROM "+table)));
        }
        assertEquals(4,count(ws,"s3_canonry_graph_import"));assertEquals(24,count(ws,"s3_canonry_graph_intent"));assertEquals(24,count(ws,"s3_canonry_graph_response"));assertEquals(4,count(ws,"s3_canonry_graph_result"));
        assertEquals(0,count(ws2,"s6_stored_run"));
        // Freeze an unexecuted plan, then change current config. Historical exact-key replay still returns the
        // completed run, but no new execution or stale source selection can use the prior config.
        var unexecuted=plan(reciprocal,rules,90,List.of(own,pairs));UUID newCfg=UUID.randomUUID();
        scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,newCfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",newCfg,ws,p);return true;});
        assertEquals(run,stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key,(a,b)->{throw new AssertionError("Replay before stale gate");}));
        assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws,p,OWNER,unexecuted.planId(),unexecuted.planHash(),UUID.randomUUID().toString(),evaluator::evaluate));
        assertThrows(StoredImportRepository.Problem.class,()->stored.createPlan(ws,p,OWNER,newCfg,CatalogSnapshot.BASELINE,rules,List.of(new StoredImportRepository.SourceSelection("CANONRY_GRAPH",reciprocal.id)),90,List.of(),List.of(),List.of(own,pairs)));
    }
    private StoredImportRepository.Plan plan(Imported src,List<String> rules,int age,List<CanonryWitnessEvaluator.Policy> policies){
        return stored.createPlan(ws,p,OWNER,cfg,CatalogSnapshot.BASELINE,rules,List.of(new StoredImportRepository.SourceSelection("CANONRY_GRAPH",src.id)),age,List.of(),List.of(),policies);
    }
    private UUID rawRun(StoredImportRepository.Plan plan){
        UUID id=UUID.randomUUID();db.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws,p,id,plan.planId(),OWNER,plan.planHash(),UUID.randomUUID().toString(),"0".repeat(64));return id;
    }
    private int insertPlanRaw(Imported src,String rules,String policies){
        return db.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,90,'[]',?::jsonb,clock_timestamp(),?)",ws,p,UUID.randomUUID(),cfg,CatalogSnapshot.BASELINE,OWNER,rules,"[{\"source\":\"CANONRY_GRAPH\",\"importId\":\""+src.id+"\"}]",policies,"0".repeat(64));
    }
    private Map<String,StoredImportRepository.RuleView> rows(UUID run){var m=new HashMap<String,StoredImportRepository.RuleView>();for(var r:stored.rules(ws,p,VIEWER,run))m.put(r.ruleId(),r);return m;}
    private static StoredImportRepository.Outcome copy(StoredImportRepository.Outcome o,List<CanonryWitnessEvaluator.Group> groups,List<String> reasons,List<StoredImportRepository.EvidenceRef> refs,int count){
        return new StoredImportRepository.Outcome(o.ruleId(),o.status(),o.verdict(),o.complete(),reasons,o.missingSources(),refs,count,o.omittedEvidenceCount(),groups);
    }
    private static int index(List<StoredImportRepository.Outcome> os,String rule){for(int i=0;i<os.size();i++)if(os.get(i).ruleId().equals(rule))return i;throw new AssertionError(rule);}
    private static void assertRef(JsonNode n,String k,int ord){assertEquals(k,n.get("kind").textValue());assertEquals(ord,n.get("ordinal").intValue());}
    private static CanonryGraphConnector.Page page(Imported src,int depth){return src.receipt.pages().stream().filter(x->x.depth()!=null&&x.depth()==depth).findFirst().orElseThrow();}
    private static int edge(Imported src,CanonryGraphConnector.Page a,CanonryGraphConnector.Page b){return src.receipt.edges().stream().filter(e->a.nodeKeySha256().equals(e.sourceNodeKeySha256())&&b.nodeKeySha256().equals(e.targetNodeKeySha256())).mapToInt(CanonryGraphConnector.Edge::ordinal).min().orElseThrow();}
    private UUID storeCrawlSeo(){
        var repo=new CrawlSeoImportRepository(db,json,tm);
        var b=new ru.adops.app.connector.crawlseo.CrawlSeoConnector.Binding(ws,p,UUID.randomUUID(),URI.create("https://provider.example.com"),"fixture-ref",ru.adops.app.connector.crawlseo.CrawlSeoConnector.VERSION,"site1","example.com");
        var queued=repo.create(b,HASH,OWNER,"crawl1",UUID.randomUUID().toString(),cfg,b.siteId(),b.expectedDomain(),HASH);
        var claim=repo.claim(b,HASH).orElseThrow();var intent=repo.reserveRead(claim,b,HASH);assertTrue(intent.allowed());
        Instant now=Instant.now().minusSeconds(1);var receipt=new ru.adops.app.connector.crawlseo.CrawlSeoConnector.Receipt(ws,p,b.connectorId(),queued.id(),ru.adops.app.connector.crawlseo.CrawlSeoConnector.VERSION,ru.adops.app.connector.crawlseo.CrawlSeoConnector.REVISION,b.siteId(),"crawl1",b.origin().resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=500"),Instant.now(),now.minusSeconds(10),now,1,1,80,1,Map.of(ru.adops.app.connector.crawlseo.CrawlSeoConnector.Severity.CRITICAL,0L,ru.adops.app.connector.crawlseo.CrawlSeoConnector.Severity.WARNING,1L,ru.adops.app.connector.crawlseo.CrawlSeoConnector.Severity.INFO,0L),0,null,500,ru.adops.app.connector.crawlseo.CrawlSeoConnector.Coverage.COMPLETE_VISIBLE_ISSUE_LIST,List.of(new ru.adops.app.connector.crawlseo.CrawlSeoConnector.Issue(ru.adops.app.connector.crawlseo.CrawlSeoConnector.Severity.WARNING,ru.adops.app.connector.crawlseo.CrawlSeoConnector.IssueType.REDIRECT,HASH,true)),HASH,123);
        assertTrue(repo.complete(claim,intent.intentId(),b,HASH,receipt));return queued.id();
    }
    private Imported store(String run,int n,List<int[]> edges){
        var queued=imports.create(binding,HASH,OWNER,run,UUID.randomUUID().toString(),cfg,binding.providerProjectId(),binding.providerProjectName(),binding.expectedDomain(),binding.providerSiteKey(),HASH);
        var claim=imports.claim(binding,HASH).orElseThrow();
        Instant observed=Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.SECONDS);
        var connector=new CanonryGraphConnector(binding,req->{
            var intent=imports.reserveRead(claim,binding,HASH,req);assertTrue(intent.allowed()&&intent.newlyIssued());
            ObjectNode fixture=CanonryGraphWorkflowFixture.body(binding,run,req.endpoint());
            if(fixture.has("runSelection")) {
                var selection=(ObjectNode)fixture.get("runSelection");selection.put("date",observed.atZone(ZoneOffset.UTC).toLocalDate().toString());
                ((ObjectNode)selection.get("candidates").get(0)).put("createdAt",observed.toString()).put("pages",n);
            }
            if(fixture.has("inventorySummary"))((ObjectNode)fixture.get("inventorySummary")).put("total",n).put("eligible",n).put("excluded",0).put("urlVersionsNotFetched",0);
            if(fixture.has("counts")){
                ((ObjectNode)fixture.get("counts")).put("pagesDiscovered",n).put("pagesFetched",n).put("pagesEligible",n).put("edges",edges.size()).put("internalLinks",edges.size());
                ((ObjectNode)fixture.get("sites").get(0)).put("pages",n).put("pagesEligible",n).put("pagesAudited",n);
            }
            if(req.endpoint()==CanonryGraphConnector.Endpoint.PAGES){
                // Connector requires raw URL byte order, not numeric depth order.
                for(int i=1;i<n;i++)assertTrue(url(i-1).compareTo(url(i))<0,"Fixture URL order");
                var template=(ObjectNode)fixture.get("pages").get(0);fixture.put("total",n);var list=fixture.putArray("pages");
                for(int i=0;i<n;i++){
                    int out=0,in=0;for(int[] e:edges){if(e[0]==i)out++;if(e[1]==i)in++;}
                    String url=url(i);list.add(template.deepCopy().put("nodeKey",node(i)).put("url",url).put("path",path(i)).put("parentPath","/")
                        .put("finalUrl",url).put("discoverySource",i==0?"root":"link").put("depth",i).put("inboundUniqueEdges",in).put("outboundUniqueEdges",out).put("inboundOccurrences",2*in).put("outboundOccurrences",2*out));
                }
            }
            if(req.endpoint()==CanonryGraphConnector.Endpoint.EDGES){
                var template=(ObjectNode)fixture.get("edges").get(0);fixture.put("total",edges.size());var list=fixture.putArray("edges");int i=0;
                for(int[] e:edges)list.add(template.deepCopy().put("edgeKey",String.format(Locale.ROOT,"fixture-edge-%03d",i++)).put("sourceNodeKey",node(e[0])).put("sourceUrl",url(e[0])).put("targetNodeKey",node(e[1])).put("targetUrl",url(e[1])));
            }
            byte[] raw=fixture.toString().getBytes(StandardCharsets.UTF_8);Instant fetched=Instant.now().truncatedTo(ChronoUnit.MICROS);
            assertTrue(imports.completeRead(claim,intent.intentId(),binding,HASH,"COMPLETE",FixtureRegistry.sha(raw),raw.length,fetched));return new CanonryGraphConnector.Reply(200,"application/json",null,raw,fetched);
        },Clock.systemUTC());
        var receipt=connector.importExisting(new CanonryGraphConnector.Request(ws,p,binding.connectorId(),queued.id(),run));
        assertTrue(imports.finish(claim,binding,HASH,receipt));assertEquals(n,receipt.pages().size());assertEquals(edges.size(),receipt.edges().size());return new Imported(queued.id(),receipt);
    }
    private static String node(int i){return String.format(Locale.ROOT,"fixture-node-%03d",i);}
    private static String path(int i){return i==0?"/":String.format(Locale.ROOT,"/fixture-%03d",i);}
    private static String url(int i){return "https://example.com"+path(i);}
    private <T>T scoped(UUID w,Supplier<T> action){return tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,w.toString());return action.get();});}
    private int count(UUID w,String table){return scoped(w,()->db.queryForObject("SELECT count(*)::int FROM "+table,Integer.class));}
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Own graph fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
