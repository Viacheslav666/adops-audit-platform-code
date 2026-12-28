package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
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
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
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

/** Actual restricted PostgreSQL; committed V034 owner upload feeds V035 stored evaluation, no provider transport. */
class StoredJointGscPostgresTest {
    private static final String PW="joint-witness-fixtures-only",HASH="a".repeat(64),OWNER="oidc:"+"b".repeat(64),VIEWER="oidc:"+"c".repeat(64),OTHER="oidc:"+"d".repeat(64);
    private static final String SRC="GSC_QUERY_PAGE_DAY_CSV",CAT=CatalogSnapshot.BASELINE,DOMAIN="example.com";
    private static final String HEADER="date,query,page,country,device,clicks,impressions,ctr,position\n";
    private final UUID ws=UUID.randomUUID(),ws2=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID();
    private final ObjectMapper json=new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private PostgreSQLContainer<?> pg;private PGSimpleDataSource migrator;private JdbcTemplate db;private TransactionTemplate tx;private DataSourceTransactionManager tm;
    private CanonryGraphImportRepository imports;private StoredImportRepository stored;private GscJointImportRepository joint;private CanonryGraphConnector.Binding binding;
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
        scoped(ws,()->{db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'V044 Synthetic Fixture joint witness')",ws,p);db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,cfg);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",cfg,ws,p);return true;});
        imports=new CanonryGraphImportRepository(db,json,tm);stored=new StoredImportRepository(db,json,tm);joint=new GscJointImportRepository(db,json,tm);
        binding=new CanonryGraphConnector.Binding(ws,p,UUID.randomUUID(),URI.create("https://canonry.internal:8443"),"fixture-ref",CanonryGraphConnector.VERSION,"project1","provider-project","example.com","example.com",cfg);
    }

    @AfterEach void stop(){if(pg!=null)pg.stop();}

    @Test void confirmedJointMaxGroupsAndMixedV6WitnessesExactAndImmutable()throws Exception{
        Receipt receipt=receipt(LocalDate.now(GscQueryPageDayCsvParser.PACIFIC).minusDays(1));
        var preview=joint.preview(ws,p,OWNER,cfg,DOMAIN,receipt);
        var confirmed=joint.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());
        assertEquals(receipt.normalizedSha256(),confirmed.receipt().normalizedSha256());
        var graph=store("reciprocal",2,List.of(new int[]{0,1},new int[]{1,0},new int[]{0,1}));
        var root=page(graph,0);var child=page(graph,1);
        var own=new CanonryWitnessEvaluator.Policy("N-17",List.of(child.urlSha256()),null);
        var reciprocal=new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(root.urlSha256(),child.urlSha256())));
        var graphPolicy=new CanonryGraphEvaluator.Policy("M-38",null,List.of(child.urlSha256()),null);
        var policies=maxPolicies();
        var selections=List.of(sel(SRC,confirmed.importId()),sel("CANONRY_GRAPH",graph.id()));
        var plan=plan(List.of("N-05","F-08","N-17","F-07","M-38","M-X7"),selections,90,List.of(graphPolicy),List.of(own,reciprocal),policies);
        assertEquals("stored-import-evaluator-v7",plan.evaluatorRevision());
        assertEquals("OWNER_UPLOADED_UNVERIFIED",plan.sources().stream().filter(x->SRC.equals(x.source())).findFirst().orElseThrow().sourceTrust());
        assertEquals(Set.of("N-05","F-08","N-17","F-07","M-38","M-X7"),new HashSet<>(plan.supportedRuleIds()));
        var evaluator=new StoredImportEvaluator();
        // Full group shape remains valid, but forged actual URL must be rejected independently by SQL.
        var forged=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-05");var old=results.get(n);
            var groups=new ArrayList<>(old.jointWitnessGroups());var a=(GscJointStoredEvaluator.MismatchGroup)groups.getFirst();
            groups.set(0,new GscJointStoredEvaluator.MismatchGroup(a.querySha256(),a.country(),a.device(),a.expectedUrlSha256(),a.allowedAlternativeUrlSha256(),"f".repeat(64),a.refs()));
            results.set(n,copy(old,groups,old.evidence(),old.matchedEvidenceCount()));return results;
        }));assertTrue(forged.getMostSpecificCause().getMessage().contains("S6i exact whole retained joint witness aggregate"));
        var swapped=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"F-08");var old=results.get(n);var groups=new ArrayList<>(old.jointWitnessGroups());
            var a=(GscJointStoredEvaluator.RepeatedGroup)groups.getFirst();var weeks=new ArrayList<>(a.weeks());var first=weeks.getFirst();
            weeks.set(0,new GscJointStoredEvaluator.Week(first.weekIndex(),List.of(first.refs().get(1),first.refs().get(0))));
            groups.set(0,new GscJointStoredEvaluator.RepeatedGroup(a.querySha256(),a.country(),a.device(),a.urlASha256(),a.urlBSha256(),weeks));
            results.set(n,copy(old,groups,old.evidence(),old.matchedEvidenceCount()));return results;
        }));assertTrue(swapped.getMostSpecificCause().getMessage().contains("S6i exact whole retained joint witness aggregate"));
        var omitted=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"F-08");var old=results.get(n);
            results.set(n,copy(old,old.jointWitnessGroups(),old.evidence().subList(0,old.evidence().size()-1),old.matchedEvidenceCount()-1));return results;
        }));assertTrue(omitted.getMostSpecificCause().getMessage().contains("S6i exact whole retained joint witness aggregate"));
        // Outer V7 must still enforce exact prior V6 graph-group result, not bypass it.
        var forgedGraph=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-17");var old=results.get(n);
            var group=(CanonryWitnessEvaluator.NavigationWitness)old.witnessGroups().getFirst();
            results.set(n,new StoredImportRepository.Outcome(old.ruleId(),old.status(),old.verdict(),old.complete(),old.reasonCodes(),old.missingSources(),old.evidence(),old.matchedEvidenceCount(),old.omittedEvidenceCount(),List.of(new CanonryWitnessEvaluator.NavigationWitness("f".repeat(64),group.refs())),null));return results;
        }));assertTrue(forgedGraph.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));
        for(int ordinal:List.of(0,1001))assertThrows(DataAccessException.class,()->scoped(ws,()->{
            UUID run=rawRun(plan);return rawEvidence(run,confirmed.importId(),receipt.normalizedSha256(),ordinal);
        }));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{UUID run=rawRun(plan);return rawEvidence(run,confirmed.importId(),"f".repeat(64),1);}));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{UUID run=rawRun(plan);return rawEvidence(run,preview.previewId(),receipt.normalizedSha256(),1);}));
        assertThrows(DataAccessException.class,()->scoped(ws,()->{UUID run=rawRun(plan);return db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,joint_witness_groups) VALUES(?,?,?,?,?,'COMPLETED','PASS',false,'[\"FAKE\"]','[]','[]',0,0,'[]')",ws,p,run,"N-05",CAT);}));
        String idem=key();var run=stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),idem,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v7",run.evaluatorRevision());
        var rows=rules(run.runId());
        var n05=rows.get("N-05");var f08=rows.get("F-08");
        assertEquals("PARTIAL",n05.verdict());assertEquals("PARTIAL",f08.verdict());
        assertEquals(20,n05.matchedEvidenceCount());assertEquals(60,f08.matchedEvidenceCount());assertEquals(0,n05.omittedEvidenceCount());assertEquals(0,f08.omittedEvidenceCount());
        assertEquals(20,n05.jointWitnessGroups().size());assertEquals(10,f08.jointWitnessGroups().size());
        assertNull(n05.witnessGroups());assertNull(f08.witnessGroups());assertEquals(Boolean.FALSE,n05.authorizesMetricPass());assertEquals(Boolean.FALSE,f08.authorizesMetricPass());
        assertEquals("PARTIAL",rows.get("N-17").verdict());assertEquals("PARTIAL",rows.get("F-07").verdict());assertEquals("PARTIAL",rows.get("M-38").verdict());
        assertEquals(1,rows.get("N-17").witnessGroups().size());assertEquals(1,rows.get("F-07").witnessGroups().size());assertNull(rows.get("N-17").jointWitnessGroups());
        assertNull(rows.get("M-38").jointWitnessGroups());assertEquals("NO_DATA",rows.get("M-X7").verdict());
        Map<UUID,JsonNode> evidence=new HashMap<>();
        for(var e:stored.evidence(ws,p,VIEWER,run.runId()))evidence.put(e.evidenceId(),json.valueToTree(e));
        assertEquals(80L,evidence.values().stream().filter(e->SRC.equals(e.path("source").asText())).count());
        for(JsonNode g:n05.jointWitnessGroups()){
            int ordinal=g.path("refs").get(0).path("ordinal").asInt();Row actual=receipt.rows().get(ordinal-1);
            assertEquals(actual.urlSha256(),g.path("actualUrlSha256").asText());assertEquals(actual.querySha256(),g.path("querySha256").asText());
            assertEquals(receipt.dateStart(),actual.date()); // earliest day; same-day candidate hash tie is resolved by lexical SHA
            String min=receipt.rows().stream().filter(r->r.querySha256().equals(actual.querySha256())&&r.date().equals(actual.date())&&r.impressions()!=null&&!g.path("expectedUrlSha256").asText().equals(r.urlSha256())&&!g.path("allowedAlternativeUrlSha256").get(0).asText().equals(r.urlSha256())).map(Row::urlSha256).min(String::compareTo).orElseThrow();
            assertEquals(min,actual.urlSha256());
        }
        for(JsonNode g:f08.jointWitnessGroups()){
            assertEquals(List.of(0,2,4),java.util.stream.IntStream.range(0,3).mapToObj(i->g.path("weeks").get(i).path("weekIndex").asInt()).toList());
            for(JsonNode w:g.path("weeks")){
                Row a=receipt.rows().get(w.path("refs").get(0).path("ordinal").asInt()-1),b=receipt.rows().get(w.path("refs").get(1).path("ordinal").asInt()-1);
                assertEquals(g.path("urlASha256").asText(),a.urlSha256());assertEquals(g.path("urlBSha256").asText(),b.urlSha256());
                assertNotEquals(a.date(),b.date());assertEquals((long)w.path("weekIndex").asInt(),ChronoUnit.DAYS.between(receipt.dateStart(),a.date())/7);
            }
        }
        for(var r:List.of(n05,f08)){
            int prior=0;for(UUID id:r.evidenceIds()){
                JsonNode e=evidence.get(id);int ordinal=e.path("ordinal").asInt();assertTrue(ordinal>prior);prior=ordinal;
                assertEquals(SRC,e.path("source").asText());assertEquals(confirmed.importId().toString(),e.path("importId").asText());assertEquals(receipt.normalizedSha256(),e.path("normalizedSha256").asText());
                assertEquals(ordinal,e.path("jointRow").path("ordinal").asInt());assertFalse(e.hasNonNull("graphRow"));assertFalse(e.hasNonNull("analyticsRow"));
            }
        }
        assertEquals(1,count(ws,"s6_stored_run"));assertEquals(0,count(ws2,"s6_stored_run"));assertThrows(StoredImportRepository.Problem.class,()->stored.getRun(ws2,p,OWNER,run.runId()));
        assertEquals(1,count(ws,"s3_gsc_joint_import"));assertEquals(6,count(ws,"s3_canonry_graph_intent"));assertEquals(6,count(ws,"s3_canonry_graph_response"));
        // Exact historic evidence is still readable after config changes; strict current source read and fresh launch refuse.
        var unused=plan(List.of("N-05"),List.of(sel(SRC,confirmed.importId())),90,List.of(),List.of(),List.of(policies.getFirst()));
        UUID next=UUID.randomUUID();scoped(ws,()->{db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,2,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,next);db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,p);return true;});
        assertEquals(run.runId(),stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),idem,evaluator::evaluate).runId());
        assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws,p,OWNER,unused.planId(),unused.planHash(),key(),evaluator::evaluate));
        assertThrows(DataAccessException.class,()->projection(confirmed.importId(),cfg,plan.createdAt(),90,true));
        assertEquals(receipt.normalizedSha256(),projection(confirmed.importId(),cfg,plan.createdAt(),90,false).path("source").path("normalizedSha256").asText());
        assertTrue(stored.evidence(ws,p,VIEWER,run.runId()).stream().anyMatch(e->SRC.equals(e.source())));
    }

    @Test void v8PositiveMixedJointGraphAndNativeLighthouseWitnessesCommitTogether()throws Exception{
        // Re-use the exact V7 owner CSV and connector workflow fixtures. All persisted source
        // receipts are acquired through their actual local import paths, not fabricated result rows.
        var jointReceipt=receipt(LocalDate.now(GscQueryPageDayCsvParser.PACIFIC).minusDays(1));
        var jointPreview=joint.preview(ws,p,OWNER,cfg,DOMAIN,jointReceipt);
        var jointImport=joint.confirm(ws,p,OWNER,jointPreview.previewId(),jointPreview.previewHash(),key());
        var graph=store("reciprocal",2,List.of(new int[]{0,1},new int[]{1,0},new int[]{0,1}));
        var root=page(graph,0);var child=page(graph,1);
        var own=new CanonryWitnessEvaluator.Policy("N-17",List.of(child.urlSha256()),null);
        var reciprocal=new CanonryWitnessEvaluator.Policy("F-07",null,List.of(new CanonryWitnessEvaluator.ReciprocalPair(root.urlSha256(),child.urlSha256())));
        var graphPolicy=new CanonryGraphEvaluator.Policy("M-38",null,List.of(child.urlSha256()),null);
        var policies=maxPolicies();
        List<String> oldRules=List.of("N-05","F-08","N-17","F-07","M-38","M-X7");
        var oldSources=List.of(sel(SRC,jointImport.importId()),sel("CANONRY_GRAPH",graph.id()));
        var evaluator=new StoredImportEvaluator();
        var legacy=plan(oldRules,oldSources,90,List.of(graphPolicy),List.of(own,reciprocal),policies);
        assertEquals("stored-import-evaluator-v7",legacy.evaluatorRevision());
        var legacyRun=stored.launch(ws,p,OWNER,legacy.planId(),legacy.planHash(),key(),evaluator::evaluate);
        var baseline=rules(legacyRun.runId());
        for(String rule:List.of("N-05","F-08","N-17","F-07","M-38"))assertEquals("PARTIAL",baseline.get(rule).verdict());

        var lhRepo=new LighthouseReportImportRepository(db,json,tm);
        var lhParser=new ru.adops.app.connector.lighthouse.LighthouseNativeReportParser(
            new ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.Binding(ws,p,cfg,CAT,DOMAIN),Clock.systemUTC());
        String page="https://example.com/synthetic-ci-lighthouse";
        ObjectNode file=json.createObjectNode().put("lighthouseVersion","12.8.2").put("gatherMode","navigation")
              .put("requestedUrl",page).put("mainDocumentUrl",page).put("finalDisplayedUrl",page).put("finalUrl",page)
              .put("fetchTime",Instant.now().minusSeconds(1).truncatedTo(ChronoUnit.MICROS).toString());
        file.putArray("runWarnings");file.putNull("runtimeError");
        file.putObject("configSettings").put("formFactor","mobile").putObject("screenEmulation")
            .put("disabled",false).put("mobile",true).put("width",412).put("height",823).put("deviceScaleFactor",1.75);
        ObjectNode nativeAudits=file.putObject("audits");
        for(String name:List.of("unused-javascript","unused-css-rules","uses-responsive-images")){
            var items=nativeAudits.putObject(name).put("id",name).put("scoreDisplayMode","metricSavings").put("score",0.5)
                .putObject("details").put("type","opportunity").putArray("items");
            if(name.equals("unused-javascript"))items.addObject().put("url","https://cdn.example.net/synthetic.js").put("totalBytes",2000).put("wastedBytes",100);
        }
        var lhReceipt=lhParser.parse(new ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.Metadata(
            ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.DeclaredOrigin.NATIVE_LOCAL,true),file.toString().getBytes(StandardCharsets.UTF_8));
        var lhPreview=lhRepo.preview(ws,p,OWNER,cfg,DOMAIN,lhReceipt);
        var lhImport=lhRepo.confirm(ws,p,OWNER,lhPreview.previewId(),lhPreview.previewHash(),key());
        assertEquals(lhReceipt.normalizedSha256(),lhImport.receipt().normalizedSha256());

        var mixedRules=new ArrayList<>(oldRules);mixedRules.addAll(List.of("M-13","S-04"));
        var mixedSources=new ArrayList<>(oldSources);mixedSources.add(sel("LIGHTHOUSE_REPORT",lhImport.importId()));
        var mixed=plan(mixedRules,mixedSources,90,List.of(graphPolicy),List.of(own,reciprocal),policies);
        assertEquals("stored-import-evaluator-v8",mixed.evaluatorRevision());
        assertEquals(new HashSet<>(mixedRules),new HashSet<>(mixed.supportedRuleIds()));

        // Outer V8 must not bypass either existing exact whole-witness SQL guard.
        var forgedJoint=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-05");var old=results.get(n);
            var groups=new ArrayList<>(old.jointWitnessGroups());var a=(GscJointStoredEvaluator.MismatchGroup)groups.getFirst();
            groups.set(0,new GscJointStoredEvaluator.MismatchGroup(a.querySha256(),a.country(),a.device(),a.expectedUrlSha256(),a.allowedAlternativeUrlSha256(),"f".repeat(64),a.refs()));
            results.set(n,copy(old,groups,old.evidence(),old.matchedEvidenceCount()));return results;
        }));
        assertTrue(forgedJoint.getMostSpecificCause().getMessage().contains("S6i exact whole retained joint witness aggregate"));
        var forgedGraph=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-17");var old=results.get(n);
            var group=(CanonryWitnessEvaluator.NavigationWitness)old.witnessGroups().getFirst();
            results.set(n,new StoredImportRepository.Outcome(old.ruleId(),old.status(),old.verdict(),old.complete(),old.reasonCodes(),old.missingSources(),old.evidence(),old.matchedEvidenceCount(),old.omittedEvidenceCount(),
                List.of(new CanonryWitnessEvaluator.NavigationWitness("f".repeat(64),group.refs())),null));return results;
        }));
        assertTrue(forgedGraph.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));

        String idem=key();var actual=stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),idem,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v8",actual.evaluatorRevision());
        var rows=rules(actual.runId());assertEquals(new HashSet<>(mixedRules),rows.keySet());
        // The SAME old inputs yield identical old result semantics and exact witness groups in V8.
        for(String rule:oldRules){
            var before=baseline.get(rule);var after=rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.complete(),after.complete(),rule);assertEquals(before.reasonCodes(),after.reasonCodes(),rule);
            assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);
            assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);
            assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        assertEquals(20,rows.get("N-05").jointWitnessGroups().size());
        assertEquals(10,rows.get("F-08").jointWitnessGroups().size());
        assertEquals(1,rows.get("N-17").witnessGroups().size());
        assertEquals(1,rows.get("F-07").witnessGroups().size());

        Map<UUID,JsonNode> evidence=new HashMap<>();
        for(var e:stored.evidence(ws,p,VIEWER,actual.runId()))evidence.put(e.evidenceId(),json.valueToTree(e));
        assertEquals(80L,evidence.values().stream().filter(e->SRC.equals(e.path("source").asText())).count());
        assertTrue(evidence.values().stream().anyMatch(e->"CANONRY_GRAPH".equals(e.path("source").asText())));
        assertEquals(4L,evidence.values().stream().filter(e->"LIGHTHOUSE_REPORT".equals(e.path("source").asText())).count());
        var resource=rows.get("M-13");var availability=rows.get("S-04");
        assertEquals("PARTIAL",resource.verdict());assertEquals(1,resource.matchedEvidenceCount());assertEquals(Boolean.FALSE,resource.authorizesMetricPass());
        assertEquals("PARTIAL",availability.verdict());assertEquals(3,availability.matchedEvidenceCount());assertEquals(Boolean.FALSE,availability.authorizesMetricPass());
        for(var r:List.of(resource,availability)){
            assertNull(r.witnessGroups());assertNull(r.jointWitnessGroups());assertEquals(0,r.omittedEvidenceCount());
            for(UUID id:r.evidenceIds()){
                JsonNode e=evidence.get(id);assertEquals("LIGHTHOUSE_REPORT",e.path("source").asText());assertEquals(lhReceipt.normalizedSha256(),e.path("normalizedSha256").asText());
                assertEquals(lhImport.importId().toString(),e.path("importId").asText());
                assertFalse(e.hasNonNull("jointRow"));assertFalse(e.hasNonNull("graphRow"));assertFalse(e.hasNonNull("analyticsRow"));
            }
        }
        JsonNode js=evidence.get(resource.evidenceIds().getFirst());
        assertEquals("LIGHTHOUSE_RESOURCE",js.path("kind").asText());assertEquals(1,js.path("ordinal").asInt());
        assertEquals(1,js.path("lighthouseResource").path("ordinal").asInt());
        assertEquals(List.of("JS_UNUSED","CSS_UNUSED","IMAGE_RESPONSIVE"),availability.evidenceIds().stream()
            .map(id->evidence.get(id).path("lighthouseAudit").path("auditKind").asText()).toList());
        // Exactly two runs committed; failed forged results rolled back atomically.
        assertEquals(2,count(ws,"s6_stored_run"));assertEquals(0,count(ws2,"s6_stored_run"));
        assertEquals(actual.runId(),stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),idem,(a,b)->{throw new AssertionError("Replay must not reevaluate");}).runId());

        // V9 adds one confirmed session-source observation, preserving the SAME positive
        // earlier witness groups and native diagnostic refs from the actual V8 run.
        var gaRepo=new Ga4AiReferralImportRepository(db,json,tm);
        Instant parsed=Instant.now().truncatedTo(ChronoUnit.MICROS);
        LocalDate currentEnd=LocalDate.ofInstant(parsed.minusSeconds(1),ZoneOffset.UTC).minusDays(3),currentStart=currentEnd.minusDays(27),priorEnd=currentStart.minusDays(1),priorStart=priorEnd.minusDays(27);
        String gaCsv="date,sessionSource,sessionMedium,landingPage,sessions\n"+
             currentEnd.toString().replace("-","")+",chatgpt.com,referral,/current-local-fixture,3\n"+
             priorStart.toString().replace("-","")+",claude.ai,referral,/prior-local-fixture,7\n";
        var gaParser=new ru.adops.app.connector.ga4.Ga4AiReferralCsvParser(new ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.Binding(ws,p,cfg,CAT,"https://example.com/"),Clock.fixed(parsed,ZoneOffset.UTC));
        var gaMeta=new ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.Metadata("123456789","UTC","https://example.com/",currentStart,currentEnd,priorStart,priorEnd,parsed.minusSeconds(1),
          ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.SourceSelection.OWNER_SELECTED_ROWS,
          ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.QualityDeclaration.UNKNOWN,
          ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.QualityDeclaration.UNKNOWN,
          ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.QualityDeclaration.UNKNOWN,null,true,true,true,true);
        var gaReceipt=gaParser.parse(UUID.randomUUID(),gaMeta,gaCsv.getBytes(StandardCharsets.UTF_8));
        var gaPreview=gaRepo.preview(ws,p,OWNER,cfg,"https://example.com/",gaReceipt);
        var gaImport=gaRepo.confirm(ws,p,OWNER,gaPreview.previewId(),gaPreview.previewHash(),key());
        var v9Rules=new ArrayList<>(mixedRules);v9Rules.add("M-V7");
        var v9Sources=new ArrayList<>(mixedSources);v9Sources.add(sel("GA4_AI_REFERRAL_CSV",gaImport.importId()));
        var v9=plan(v9Rules,v9Sources,90,List.of(graphPolicy),List.of(own,reciprocal),policies);
        assertEquals("stored-import-evaluator-v9",v9.evaluatorRevision());
        var v9ForgedJoint=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,v9.planId(),v9.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-05");var old=results.get(n);
            var groups=new ArrayList<>(old.jointWitnessGroups());var a=(GscJointStoredEvaluator.MismatchGroup)groups.getFirst();
            groups.set(0,new GscJointStoredEvaluator.MismatchGroup(a.querySha256(),a.country(),a.device(),a.expectedUrlSha256(),a.allowedAlternativeUrlSha256(),"f".repeat(64),a.refs()));
            results.set(n,copy(old,groups,old.evidence(),old.matchedEvidenceCount()));return results;
        }));
        assertTrue(v9ForgedJoint.getMostSpecificCause().getMessage().contains("S6i exact whole retained joint witness aggregate"));
        var v9ForgedGraph=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,v9.planId(),v9.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"N-17");var old=results.get(n);
            var group=(CanonryWitnessEvaluator.NavigationWitness)old.witnessGroups().getFirst();
            results.set(n,new StoredImportRepository.Outcome(old.ruleId(),old.status(),old.verdict(),old.complete(),old.reasonCodes(),old.missingSources(),old.evidence(),old.matchedEvidenceCount(),old.omittedEvidenceCount(),
                List.of(new CanonryWitnessEvaluator.NavigationWitness("f".repeat(64),group.refs())),null));return results;
        }));
        assertTrue(v9ForgedGraph.getMostSpecificCause().getMessage().contains("S6h exact whole retained graph witness aggregate"));
        String v9Key=key();var v9Run=stored.launch(ws,p,OWNER,v9.planId(),v9.planHash(),v9Key,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v9",v9Run.evaluatorRevision());
        var v9Rows=rules(v9Run.runId());assertEquals(new HashSet<>(v9Rules),v9Rows.keySet());
        for(String rule:mixedRules){
            var before=rows.get(rule);var after=v9Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.complete(),after.complete(),rule);assertEquals(before.reasonCodes(),after.reasonCodes(),rule);
            assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);
            assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);
            assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var ga=v9Rows.get("M-V7");assertEquals("PARTIAL",ga.verdict());assertEquals(2,ga.matchedEvidenceCount());assertFalse(ga.complete());assertEquals(Boolean.FALSE,ga.authorizesMetricPass());
        assertNull(ga.jointWitnessGroups());assertNull(ga.witnessGroups());
        Map<UUID,JsonNode> v9Evidence=new HashMap<>();
        for(var e:stored.evidence(ws,p,VIEWER,v9Run.runId()))v9Evidence.put(e.evidenceId(),json.valueToTree(e));
        assertEquals(80L,v9Evidence.values().stream().filter(e->SRC.equals(e.path("source").asText())).count());
        assertTrue(v9Evidence.values().stream().anyMatch(e->"CANONRY_GRAPH".equals(e.path("source").asText())));
        assertEquals(4L,v9Evidence.values().stream().filter(e->"LIGHTHOUSE_REPORT".equals(e.path("source").asText())).count());
        assertEquals(List.of("CURRENT","PRIOR"),ga.evidenceIds().stream().map(id->v9Evidence.get(id).path("ga4AiReferralRow").path("period").asText()).toList());
        for(UUID ev:ga.evidenceIds()){
            var e=v9Evidence.get(ev);assertEquals("GA4_AI_REFERRAL_ROW",e.path("kind").asText());
            assertEquals(gaReceipt.normalizedSha256(),e.path("normalizedSha256").asText());assertEquals(gaImport.importId().toString(),e.path("importId").asText());
            assertFalse(e.hasNonNull("lighthouseAudit"));assertFalse(e.hasNonNull("lighthouseResource"));assertFalse(e.hasNonNull("graphRow"));assertFalse(e.hasNonNull("jointRow"));assertFalse(e.hasNonNull("analyticsRow"));
        }
        assertEquals(3,count(ws,"s6_stored_run"));assertEquals(0,count(ws2,"s6_stored_run"));
        assertEquals(v9Run.runId(),stored.launch(ws,p,OWNER,v9.planId(),v9.planHash(),v9Key,(a,b)->{throw new AssertionError("Replay must not reevaluate");}).runId());
        // V10 reuses the actual V9/V8/V7/V6 source set; F17 has no ELMO source.
        // Every legacy witness and its group remains byte-for-byte identical apart from allocated evidence IDs.
        var v10Rules=new ArrayList<>(v9Rules);v10Rules.add("F-17");
        var leaderPolicy=new ElmoLeaderStoredEvaluator.Policy("F-17",List.of("e".repeat(64),"d".repeat(64)));
        var v10=stored.createPlan(ws,p,OWNER,cfg,CAT,v10Rules,v9Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v10",v10.evaluatorRevision());
        assertEquals(v9.sources().stream().map(StoredImportRepository.SourceSnapshot::importId).toList(),v10.sources().stream().map(StoredImportRepository.SourceSnapshot::importId).toList());
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v10.planId())));
        var v10Forged=assertThrows(StoredImportRepository.Problem.class,()->stored.launch(ws,p,OWNER,v10.planId(),v10.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(evaluator.evaluate(pl,src));int n=index(results,"F-17");var old=results.get(n);
            results.set(n,new StoredImportRepository.Outcome(old.ruleId(),old.status(),old.verdict(),old.complete(),List.of("OWNER_DECLARED_LEADER_SAME_RESPONSE_PROVIDER_LABEL_CANDIDATE"),old.missingSources(),old.evidence(),old.matchedEvidenceCount(),old.omittedEvidenceCount()));return results;
        }));
        assertEquals(500,v10Forged.status());assertEquals("INVALID_EVALUATOR_EVIDENCE",v10Forged.code());
        assertEquals(3,count(ws,"s6_stored_run"));
        String v10Key=key();var v10Run=stored.launch(ws,p,OWNER,v10.planId(),v10.planHash(),v10Key,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v10",v10Run.evaluatorRevision());
        var v10Rows=rules(v10Run.runId());assertEquals(new HashSet<>(v10Rules),v10Rows.keySet());
        for(String rule:v9Rules){
            var before=v9Rows.get(rule);var after=v10Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.complete(),after.complete(),rule);assertEquals(before.reasonCodes(),after.reasonCodes(),rule);
            assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);
            assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);
            assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var leader=v10Rows.get("F-17");assertEquals("NO_DATA",leader.verdict());assertEquals(List.of("NO_ELIGIBLE_RETAINED_CO_OCCURRENCE"),leader.reasonCodes());assertEquals(0,leader.matchedEvidenceCount());assertTrue(leader.evidenceIds().isEmpty());
        var oldEvidence=v9Evidence.values().stream().map(e->{ObjectNode row=e.deepCopy();row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var mixedEvidence=stored.evidence(ws,p,VIEWER,v10Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(oldEvidence,mixedEvidence);
        assertEquals(v10Run.runId(),stored.launch(ws,p,OWNER,v10.planId(),v10.planHash(),v10Key,(a,b)->{throw new AssertionError("Replay must not reevaluate");}).runId());
        // V11 no-browser path preserves exact nested V10 -> V9 -> V8 -> V7 -> V6 prior sources/policies/groups.
        var v11Rules=new ArrayList<>(v10Rules);v11Rules.add("M-18");
        var v11=stored.createPlan(ws,p,OWNER,cfg,CAT,v11Rules,v9Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v11",v11.evaluatorRevision());
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v11.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v11.planId())));
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_plan_proof(p0) FROM s6_stored_plan p0 WHERE id=?",Boolean.class,v11.planId())));
        String v11Key=key();var v11Run=stored.launch(ws,p,OWNER,v11.planId(),v11.planHash(),v11Key,evaluator::evaluate);
        assertEquals("stored-import-evaluator-v11",v11Run.evaluatorRevision());
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v11Run.runId())));
        var v11Rows=rules(v11Run.runId());assertEquals(new HashSet<>(v11Rules),v11Rows.keySet());
        for(String rule:v10Rules){
            var before=v10Rows.get(rule);var after=v11Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.complete(),after.complete(),rule);assertEquals(before.reasonCodes(),after.reasonCodes(),rule);
            assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);
            assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);
            assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
            assertFalse(json.valueToTree(after).has("browserWitnessGroups"),rule);
        }
        var missingBrowser=v11Rows.get("M-18");assertEquals("NO_DATA",missingBrowser.verdict());assertEquals(List.of("BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE"),missingBrowser.reasonCodes());assertEquals(0,missingBrowser.matchedEvidenceCount());
        assertTrue(json.valueToTree(missingBrowser).path("browserWitnessGroups").isArray());assertEquals(0,json.valueToTree(missingBrowser).path("browserWitnessGroups").size());
        var v11Evidence=stored.evidence(ws,p,VIEWER,v11Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(oldEvidence,v11Evidence);
        assertEquals(v11Run.runId(),stored.launch(ws,p,OWNER,v11.planId(),v11.planHash(),v11Key,(a,b)->{throw new AssertionError("Replay must not reevaluate");}).runId());
        // Actual positive browser source alongside same deepest residual V10 -> V9 -> V8 -> V7 -> V6.
        Instant browserParsed=scoped(ws,()->db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant());
        String observed=ru.adops.app.connector.browser.BrowserComparisonReportParser.timestamp(browserParsed.minusSeconds(30));
        var browserRaw=(ObjectNode)json.readTree(ru.adops.app.connector.browser.BrowserComparisonReportParserTest.fixtureBytes());
        browserRaw.put("capturedStartAt",observed);browserRaw.put("capturedEndAt",observed);browserRaw.put("runSha256",HASH);
        var browserGroups=(com.fasterxml.jackson.databind.node.ArrayNode)browserRaw.path("groups");
        browserGroups.add(browserGroups.get(0).deepCopy()); // second distinct synthetic page, same exact desktop fingerprint
        int targetIndex=0;
        for(var gr:browserRaw.path("groups")){
            String target="https://example.com/mixed-local-fixture-"+(++targetIndex);
            ((ObjectNode)gr).put("targetUrl",target);
            for(var prf:gr.path("profiles")){
                ObjectNode item=(ObjectNode)prf;
                if(!"NOT_CAPTURED".equals(item.path("state").asText()))item.put("capturedAt",observed);
                if("CAPTURED".equals(item.path("state").asText()))item.put("finalUrl",target);
                if("MOBILE_360_JS_ON".equals(item.path("profile").asText())&&"CAPTURED".equals(item.path("state").asText())){
                    item.put("documentClientWidthCssPx",360);item.put("documentScrollWidthCssPx",362);
                }
            }
        }
        var browserReceipt=ru.adops.app.connector.browser.BrowserComparisonReportParser.parse(new ru.adops.app.connector.browser.BrowserComparisonReportParser.Binding(ws,p,cfg,CAT,"https://example.com"),UUID.randomUUID(),browserParsed,json.writeValueAsBytes(browserRaw));
        String browserJson=json.writeValueAsString(browserReceipt);
        String browserPreviewHash=scoped(ws,()->db.queryForObject("INSERT INTO s3n_browser_comparison_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,created_by,receipt,expires_at,preview_hash) VALUES(?,?,?,?,?,?,?,?,?,?::jsonb,clock_timestamp(),?) RETURNING preview_hash",String.class,ws,p,browserReceipt.receiptId(),cfg,CAT,browserReceipt.rawFileSha256(),browserReceipt.declarationSha256(),browserReceipt.runSha256(),OWNER,browserJson,HASH));
        UUID browserImportId=UUID.randomUUID();
        scoped(ws,()->db.queryForObject("INSERT INTO s3n_browser_comparison_import(workspace_id,project_id,id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by,confirm_existing_report,idem_key,request_sha256) VALUES(?,?,?,?,?,?,?,?,?,?,?,true,?,?) RETURNING request_sha256",String.class,ws,p,browserImportId,browserReceipt.receiptId(),cfg,CAT,browserReceipt.rawFileSha256(),browserReceipt.declarationSha256(),browserReceipt.runSha256(),browserPreviewHash,OWNER,key(),HASH));
        var browserMixedSources=new ArrayList<>(v9Sources);browserMixedSources.add(sel("BROWSER_COMPARISON_REPORT",browserImportId));
        var browserMixed=stored.createPlan(ws,p,OWNER,cfg,CAT,v11Rules,browserMixedSources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v11",browserMixed.evaluatorRevision());
        var browserMixedRun=stored.launch(ws,p,OWNER,browserMixed.planId(),browserMixed.planHash(),key(),evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,browserMixedRun.runId())));
        var browserMixedRows=rules(browserMixedRun.runId());assertEquals(new HashSet<>(v11Rules),browserMixedRows.keySet());
        assertEquals("PARTIAL",browserMixedRows.get("M-18").verdict());
        for(String rule:v10Rules){
            var before=v10Rows.get(rule);var after=browserMixedRows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var retainedOld=stored.evidence(ws,p,VIEWER,browserMixedRun.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"BROWSER_COMPARISON_REPORT".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(oldEvidence,retainedOld);

        // V12 M23 positive adjacent pair + V11 mobile evidence + deepest prior groups.
        var v12Rules=new ArrayList<>(v11Rules);v12Rules.add("M-23");
        var v12=stored.createPlan(ws,p,OWNER,cfg,CAT,v12Rules,browserMixedSources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v12",v12.evaluatorRevision());
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v12.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v12.planId())));
        String v12Key=key();var v12Run=stored.launch(ws,p,OWNER,v12.planId(),v12.planHash(),v12Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v12Run.runId())));
        var v12Rows=rules(v12Run.runId());assertEquals(new HashSet<>(v12Rules),v12Rows.keySet());
        var m23=v12Rows.get("M-23");assertEquals("PARTIAL",m23.verdict());assertEquals(2,m23.matchedEvidenceCount());assertEquals(0,m23.omittedEvidenceCount());
        assertEquals("CROSS_PAGE_MAIN_TEXT_EQUAL",json.valueToTree(m23).path("browserWitnessGroups").get(0).path("kind").asText());
        for(String rule:v11Rules){
            var before=browserMixedRows.get(rule);var after=v12Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var retainedV12Old=stored.evidence(ws,p,VIEWER,v12Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"BROWSER_COMPARISON_REPORT".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(oldEvidence,retainedV12Old);

        // V13 strict CANONRY shared PAGE + true V12 positive browser and deepest prior V10→V9→V8→V7→V6.
        UUID canonryId=StagingDatabaseRolesPostgresTest.seedV044Fixture(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v13Sources=new ArrayList<>(browserMixedSources);v13Sources.add(sel("CANONRY",canonryId));
        var v13Rules=new ArrayList<>(v12Rules);v13Rules.addAll(List.of("M-76","F-12","N-43","M-12"));
        var v13=stored.createPlan(ws,p,OWNER,cfg,CAT,v13Rules,v13Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v13",v13.evaluatorRevision());
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6o_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v13.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v13.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v13.planId())));
        String v13Key=key();var v13Run=stored.launch(ws,p,OWNER,v13.planId(),v13.planHash(),v13Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v13Run.runId())));
        var v13Rows=rules(v13Run.runId());assertEquals(new HashSet<>(v13Rules),v13Rows.keySet());
        var retainedPage=stored.evidence(ws,p,VIEWER,v13Run.runId()).stream().filter(e->e.source().equals("CANONRY")&&e.kind().equals("PAGE")).findFirst().orElseThrow();
        for(String rule:List.of("M-76","F-12","N-43","M-12")){
            var row=v13Rows.get(rule);assertEquals("PARTIAL",row.verdict(),rule);assertTrue(row.evidenceIds().contains(retainedPage.evidenceId()),rule);
        }
        for(String rule:v12Rules){
            var before=v12Rows.get(rule);var after=v13Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var retainedV13Old=stored.evidence(ws,p,VIEWER,v13Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"BROWSER_COMPARISON_REPORT".equals(e.path("source").asText())&&!"CANONRY".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(oldEvidence,retainedV13Old);

        // V14 positive masked SERP source + true V13 shared Canonry, V12 browser and V10/V9/V8/V7/V6.
        UUID serpId=StagingDatabaseRolesPostgresTest.seedV046Serp(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v14Sources=new ArrayList<>(v13Sources);v14Sources.add(sel("SERP_ADVANCED_OWNER",serpId));
        var v14Rules=new ArrayList<>(v13Rules);v14Rules.addAll(List.of("N-44","N-45","N-46"));
        var v14=stored.createPlan(ws,p,OWNER,cfg,CAT,v14Rules,v14Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v14",v14.evaluatorRevision());
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v14.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v14.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v14.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v14.planId())));
        String v14Key=key();var v14Run=stored.launch(ws,p,OWNER,v14.planId(),v14.planHash(),v14Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v14Run.runId())));
        var v14Rows=rules(v14Run.runId());assertEquals(new HashSet<>(v14Rules),v14Rows.keySet());
        for(String rule:List.of("N-44","N-45","N-46"))assertEquals("PARTIAL",v14Rows.get(rule).verdict(),rule);
        for(String rule:v13Rules){
            var before=v13Rows.get(rule);var after=v14Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV13Evidence=stored.evidence(ws,p,VIEWER,v13Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV14Old=stored.evidence(ws,p,VIEWER,v14Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"SERP_ADVANCED_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV13Evidence,retainedV14Old);
        assertEquals(v14Run.runId(),stored.launch(ws,p,OWNER,v14.planId(),v14.planHash(),v14Key,(a,b)->{throw new AssertionError("V14 replay must not reevaluate");}).runId());


        // V15 shares the actual masked SERP source with V14 and preserves every earlier witness.
        var v15Rules=new ArrayList<>(v14Rules);v15Rules.add("S-12");
        var v15=stored.createPlan(ws,p,OWNER,cfg,CAT,v15Rules,v14Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v15",v15.evaluatorRevision());
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v15.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v15.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v15.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v15.planId())));
        assertEquals(1,scoped(ws,()->db.queryForObject("SELECT count(*)::int FROM s6_stored_plan p0 CROSS JOIN LATERAL jsonb_array_elements(p0.sources) j WHERE p0.id=? AND j->>'source'='SERP_ADVANCED_OWNER'",Integer.class,v15.planId())));
        String v15Key=key();var v15Run=stored.launch(ws,p,OWNER,v15.planId(),v15.planHash(),v15Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v15Run.runId())));
        var v15Rows=rules(v15Run.runId());assertEquals(new HashSet<>(v15Rules),v15Rows.keySet());
        var position=v15Rows.get("S-12");assertEquals("PARTIAL",position.verdict());assertEquals(1,position.matchedEvidenceCount());assertEquals(0,position.omittedEvidenceCount());assertEquals(List.of("RETAINED_DECLARED_ORGANIC_POSITION"),position.reasonCodes());assertFalse(position.authorizesMetricPass());
        for(String rule:v14Rules){
            var before=v14Rows.get(rule);var after=v15Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV14Evidence=stored.evidence(ws,p,VIEWER,v14Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV15Old=stored.evidence(ws,p,VIEWER,v15Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!("SERP_ADVANCED_OWNER".equals(e.path("source").asText())&&"ORGANIC".equals(e.path("serpRow").path("block").path("type").asText()))).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV14Evidence,retainedV15Old);
        assertEquals(v15Run.runId(),stored.launch(ws,p,OWNER,v15.planId(),v15.planHash(),v15Key,(a,b)->{throw new AssertionError("V15 replay must not reevaluate");}).runId());

        // V16 retains the actual delivery source in addition to the entire positive V15 mixed lineage.
        UUID delivery=StagingDatabaseRolesPostgresTest.seedV049Delivery(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v16Sources=new ArrayList<>(v14Sources);v16Sources.add(sel("LIGHTHOUSE_DELIVERY_OWNER",delivery));
        var v16Rules=new ArrayList<>(v15Rules);v16Rules.add("M-X8");
        var v16=stored.createPlan(ws,p,OWNER,cfg,CAT,v16Rules,v16Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v16",v16.evaluatorRevision());
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v16.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v16.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v16.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v16.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v16.planId())));
        String v16Key=key();var v16Run=stored.launch(ws,p,OWNER,v16.planId(),v16.planHash(),v16Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v16Run.runId())));
        var v16Rows=rules(v16Run.runId());assertEquals(new HashSet<>(v16Rules),v16Rows.keySet());
        var delivered=v16Rows.get("M-X8");assertEquals("PARTIAL",delivered.verdict());assertEquals(4,delivered.matchedEvidenceCount());assertEquals(0,delivered.omittedEvidenceCount());assertEquals(List.of("RETAINED_DELIVERY_DIAGNOSTIC_CANDIDATE"),delivered.reasonCodes());assertFalse(delivered.authorizesMetricPass());
        for(String rule:v15Rules){
            var before=v15Rows.get(rule);var after=v16Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV15Evidence=stored.evidence(ws,p,VIEWER,v15Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV16Old=stored.evidence(ws,p,VIEWER,v16Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"LIGHTHOUSE_DELIVERY_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV15Evidence,retainedV16Old);
        assertEquals(v16Run.runId(),stored.launch(ws,p,OWNER,v16.planId(),v16.planHash(),v16Key,(a,b)->{throw new AssertionError("V16 replay must not reevaluate");}).runId());

        // V17 adds the actual committed test-only shifted masked HAR source to the whole V16 lineage.
        UUID har=StagingDatabaseRolesPostgresTest.seedV051Har(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v17Sources=new ArrayList<>(v16Sources);v17Sources.add(sel("HAR_IMAGE_RESPONSE_OWNER",har));
        var v17Rules=new ArrayList<>(v16Rules);v17Rules.add("M-07");
        var v17=stored.createPlan(ws,p,OWNER,cfg,CAT,v17Rules,v17Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v17",v17.evaluatorRevision());
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v17.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v17.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v17.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v17.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v17.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v17.planId())));
        String v17Key=key();var v17Run=stored.launch(ws,p,OWNER,v17.planId(),v17.planHash(),v17Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v17Run.runId())));
        var v17Rows=rules(v17Run.runId());assertEquals(new HashSet<>(v17Rules),v17Rows.keySet());
        var harResult=v17Rows.get("M-07");assertEquals("PARTIAL",harResult.verdict());assertEquals(2,harResult.matchedEvidenceCount());assertEquals(0,harResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_HAR_IMAGE_RESPONSE_CANDIDATE"),harResult.reasonCodes());assertFalse(harResult.authorizesMetricPass());
        for(String rule:v16Rules){
            var before=v16Rows.get(rule);var after=v17Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV16Evidence=stored.evidence(ws,p,VIEWER,v16Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV17Old=stored.evidence(ws,p,VIEWER,v17Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"HAR_IMAGE_RESPONSE_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV16Evidence,retainedV17Old);
        assertEquals(v17Run.runId(),stored.launch(ws,p,OWNER,v17.planId(),v17.planHash(),v17Key,(a,b)->{throw new AssertionError("V17 replay must not reevaluate");}).runId());
        // V18 adds the actual committed test-only shifted masked traffic source to the whole V17 lineage.
        UUID traffic=StagingDatabaseRolesPostgresTest.seedV053Traffic(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v18Sources=new ArrayList<>(v17Sources);v18Sources.add(sel("CANONRY_TRAFFIC_EVENTS_OWNER",traffic));
        var v18Rules=new ArrayList<>(v17Rules);v18Rules.add("M-65");
        var v18=stored.createPlan(ws,p,OWNER,cfg,CAT,v18Rules,v18Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v18",v18.evaluatorRevision());
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v18.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v18.planId())));
        String v18Key=key();var v18Run=stored.launch(ws,p,OWNER,v18.planId(),v18.planHash(),v18Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v18Run.runId())));
        var v18Rows=rules(v18Run.runId());assertEquals(new HashSet<>(v18Rules),v18Rows.keySet());
        var trafficResult=v18Rows.get("M-65");assertEquals("PARTIAL",trafficResult.verdict());assertEquals(2,trafficResult.matchedEvidenceCount());assertEquals(0,trafficResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_CANONRY_TRAFFIC_EVENT_CANDIDATE"),trafficResult.reasonCodes());assertFalse(trafficResult.authorizesMetricPass());
        for(String rule:v17Rules){
            var before=v17Rows.get(rule);var after=v18Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV17Evidence=stored.evidence(ws,p,VIEWER,v17Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV18Old=stored.evidence(ws,p,VIEWER,v18Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"CANONRY_TRAFFIC_EVENTS_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV17Evidence,retainedV18Old);

        // V19 adds committed test-only retimed masked Elmo readiness to the entire V18 lineage.
        UUID readiness=StagingDatabaseRolesPostgresTest.seedV056Readiness(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v19Sources=new ArrayList<>(v18Sources);v19Sources.add(sel("ELMO_AGENT_READINESS_OWNER",readiness));
        var v19Rules=new ArrayList<>(v18Rules);v19Rules.add("M-66");
        var v19=stored.createPlan(ws,p,OWNER,cfg,CAT,v19Rules,v19Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v19",v19.evaluatorRevision());
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v19.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v19.planId())));
        String v19Key=key();var v19Run=stored.launch(ws,p,OWNER,v19.planId(),v19.planHash(),v19Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v19Run.runId())));
        var v19Rows=rules(v19Run.runId());assertEquals(new HashSet<>(v19Rules),v19Rows.keySet());
        var readinessResult=v19Rows.get("M-66");assertEquals("PARTIAL",readinessResult.verdict());assertEquals(2,readinessResult.matchedEvidenceCount());assertEquals(0,readinessResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_AGENT_READINESS_PAGE_CANDIDATE"),readinessResult.reasonCodes());assertFalse(readinessResult.authorizesMetricPass());
        for(String rule:v18Rules){
            var before=v18Rows.get(rule);var after=v19Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV18Evidence=stored.evidence(ws,p,VIEWER,v18Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV19Old=stored.evidence(ws,p,VIEWER,v19Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"ELMO_AGENT_READINESS_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV18Evidence,retainedV19Old);
        assertEquals(v19Run.runId(),stored.launch(ws,p,OWNER,v19.planId(),v19.planHash(),v19Key,(a,b)->{throw new AssertionError("V19 replay must not reevaluate");}).runId());

        // V20 adds committed test-only retimed masked Elmo passages to the entire V19 lineage.
        UUID passages=StagingDatabaseRolesPostgresTest.seedV058Passages(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v20Sources=new ArrayList<>(v19Sources);v20Sources.add(sel("ELMO_ARTICLE_PASSAGES_OWNER",passages));
        var v20Rules=new ArrayList<>(v19Rules);v20Rules.add("F-06");
        var v20=stored.createPlan(ws,p,OWNER,cfg,CAT,v20Rules,v20Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v20",v20.evaluatorRevision());
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v20.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v20.planId())));
        String v20Key=key();var v20Run=stored.launch(ws,p,OWNER,v20.planId(),v20.planHash(),v20Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v20Run.runId())));
        var v20Rows=rules(v20Run.runId());assertEquals(new HashSet<>(v20Rules),v20Rows.keySet());
        var passagesResult=v20Rows.get("F-06");assertEquals("PARTIAL",passagesResult.verdict());assertEquals(2,passagesResult.matchedEvidenceCount());assertEquals(0,passagesResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_ARTICLE_PASSAGE_PAGE_CANDIDATE"),passagesResult.reasonCodes());assertFalse(passagesResult.authorizesMetricPass());
        for(String rule:v19Rules){
            var before=v19Rows.get(rule);var after=v20Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV19Evidence=stored.evidence(ws,p,VIEWER,v19Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV20Old=stored.evidence(ws,p,VIEWER,v20Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"ELMO_ARTICLE_PASSAGES_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV19Evidence,retainedV20Old);
        assertEquals(v20Run.runId(),stored.launch(ws,p,OWNER,v20.planId(),v20.planHash(),v20Key,(a,b)->{throw new AssertionError("V20 replay must not reevaluate");}).runId());
        // V21 adds committed test-only retimed masked HAR video to the entire V20 lineage.
        UUID video=StagingDatabaseRolesPostgresTest.seedV060Video(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v21Sources=new ArrayList<>(v20Sources);v21Sources.add(sel("HAR_VIDEO_RESPONSE_OWNER",video));
        var v21Rules=new ArrayList<>(v20Rules);v21Rules.add("M-68");
        var v21=stored.createPlan(ws,p,OWNER,cfg,CAT,v21Rules,v21Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v21",v21.evaluatorRevision());
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v21.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v21.planId())));
        String v21Key=key();var v21Run=stored.launch(ws,p,OWNER,v21.planId(),v21.planHash(),v21Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v21Run.runId())));
        var v21Rows=rules(v21Run.runId());assertEquals(new HashSet<>(v21Rules),v21Rows.keySet());
        var videoResult=v21Rows.get("M-68");assertEquals("PARTIAL",videoResult.verdict());assertEquals(4,videoResult.matchedEvidenceCount());assertEquals(0,videoResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_HAR_VIDEO_RESPONSE_CANDIDATE"),videoResult.reasonCodes());assertFalse(videoResult.authorizesMetricPass());
        for(String rule:v20Rules){
            var before=v20Rows.get(rule);var after=v21Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV20Evidence=stored.evidence(ws,p,VIEWER,v20Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV21Old=stored.evidence(ws,p,VIEWER,v21Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"HAR_VIDEO_RESPONSE_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV20Evidence,retainedV21Old);
        assertEquals(v21Run.runId(),stored.launch(ws,p,OWNER,v21.planId(),v21.planHash(),v21Key,(a,b)->{throw new AssertionError("V21 replay must not reevaluate");}).runId());
        // V22 adds committed test-only retimed masked Elmo audit manifest to the entire V21 lineage.
        UUID manifest=StagingDatabaseRolesPostgresTest.seedV065Manifest(db.getDataSource(),ws,p,cfg,OWNER,"positive");
        var v22Sources=new ArrayList<>(v21Sources);v22Sources.add(sel("ELMO_AUDIT_MANIFEST_OWNER",manifest));
        var v22Rules=new ArrayList<>(v21Rules);v22Rules.add("S-01");
        var v22=stored.createPlan(ws,p,OWNER,cfg,CAT,v22Rules,v22Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v22",v22.evaluatorRevision());
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v22.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v22.planId())));
        String v22Key=key();var v22Run=stored.launch(ws,p,OWNER,v22.planId(),v22.planHash(),v22Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v22Run.runId())));
        var v22Rows=rules(v22Run.runId());assertEquals(new HashSet<>(v22Rules),v22Rows.keySet());
        var manifestResult=v22Rows.get("S-01");assertEquals("PARTIAL",manifestResult.verdict());assertEquals(39,manifestResult.matchedEvidenceCount());assertEquals(0,manifestResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_AUDIT_STATUS_MANIFEST"),manifestResult.reasonCodes());assertFalse(manifestResult.authorizesMetricPass());
        for(String rule:v21Rules){
            var before=v21Rows.get(rule);var after=v22Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV21Evidence=stored.evidence(ws,p,VIEWER,v21Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV22Old=stored.evidence(ws,p,VIEWER,v22Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"ELMO_AUDIT_MANIFEST_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV21Evidence,retainedV22Old);
        assertEquals(v22Run.runId(),stored.launch(ws,p,OWNER,v22.planId(),v22.planHash(),v22Key,(a,b)->{throw new AssertionError("V22 replay must not reevaluate");}).runId());
        // V23 adds committed test-only retimed masked Canonry agent journey to the entire V22 lineage.
        UUID agentJourney=StagingDatabaseRolesPostgresTest.seedV064Journey(db.getDataSource(),ws,p,cfg,OWNER,"fresh");
        var v23Sources=new ArrayList<>(v22Sources);v23Sources.add(sel("CANONRY_AGENT_JOURNEY_OWNER",agentJourney));
        var v23Rules=new ArrayList<>(v22Rules);v23Rules.add("S-02");
        var v23=stored.createPlan(ws,p,OWNER,cfg,CAT,v23Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v23",v23.evaluatorRevision());
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v23.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v23.planId())));
        String v23Key=key();var v23Run=stored.launch(ws,p,OWNER,v23.planId(),v23.planHash(),v23Key,evaluator::evaluate);
        assertEquals(Boolean.TRUE,scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v23Run.runId())));
        var v23Rows=rules(v23Run.runId());assertEquals(new HashSet<>(v23Rules),v23Rows.keySet());
        var journeyResult=v23Rows.get("S-02");assertEquals("PARTIAL",journeyResult.verdict());assertEquals(4,journeyResult.matchedEvidenceCount());assertEquals(0,journeyResult.omittedEvidenceCount());assertEquals(List.of("RETAINED_CANONRY_AGENT_JOURNEY_ERROR_SEQUENCE"),journeyResult.reasonCodes());assertFalse(journeyResult.authorizesMetricPass());
        for(String rule:v22Rules){
            var before=v22Rows.get(rule);var after=v23Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV22Evidence=stored.evidence(ws,p,VIEWER,v22Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var retainedV23Old=stored.evidence(ws,p,VIEWER,v23Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).filter(e->!"CANONRY_AGENT_JOURNEY_OWNER".equals(e.path("source").asText())).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV22Evidence,retainedV23Old);
        assertEquals(v23Run.runId(),stored.launch(ws,p,OWNER,v23.planId(),v23.planHash(),v23Key,(a,b)->{throw new AssertionError("V23 replay must not reevaluate");}).runId());
        // V24 adds a second interpretation of the same manifest, never another import or evidence partition.
        var v24Rules=new ArrayList<>(v23Rules);v24Rules.add("M-70");
        var v24=stored.createPlan(ws,p,OWNER,cfg,CAT,v24Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v24",v24.evaluatorRevision());
        assertEquals("stored-import-evaluator-v23",scoped(ws,()->db.queryForObject("SELECT s6aa_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v24.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v24.planId())));
        String v24Key=key();var v24Run=stored.launch(ws,p,OWNER,v24.planId(),v24.planHash(),v24Key,evaluator::evaluate);
        assertTrue(scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v24Run.runId())));
        var v24Rows=rules(v24Run.runId());assertEquals(new HashSet<>(v24Rules),v24Rows.keySet());
        var m70=v24Rows.get("M-70");assertEquals("PARTIAL",m70.verdict());assertEquals(1,m70.matchedEvidenceCount());assertEquals(0,m70.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_SITEMAP_LASTMOD_WARNING"),m70.reasonCodes());assertFalse(m70.authorizesMetricPass());
        assertEquals(v24Rows.get("S-01").evidenceIds().get(23),m70.evidenceIds().getFirst());
        for(String rule:v23Rules){
            var before=v23Rows.get(rule);var after=v24Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV23Evidence=stored.evidence(ws,p,VIEWER,v23Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var v24Evidence=stored.evidence(ws,p,VIEWER,v24Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV23Evidence,v24Evidence);
        assertEquals(priorV23Evidence.size(),stored.evidence(ws,p,VIEWER,v24Run.runId()).size());
        assertEquals(v24Run.runId(),stored.launch(ws,p,OWNER,v24.planId(),v24.planHash(),v24Key,(a,b)->{throw new AssertionError("V24 replay must not reevaluate");}).runId());
        // V25 adds the independent ordinal31 interpretation, reusing the exact V24 evidence union.
        var v25Rules=new ArrayList<>(v24Rules);v25Rules.add("N-10");
        var v25=stored.createPlan(ws,p,OWNER,cfg,CAT,v25Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v25",v25.evaluatorRevision());
        assertEquals("stored-import-evaluator-v24",scoped(ws,()->db.queryForObject("SELECT s6ab_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v23",scoped(ws,()->db.queryForObject("SELECT s6aa_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v25.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v25.planId())));
        String v25Key=key();var v25Run=stored.launch(ws,p,OWNER,v25.planId(),v25.planHash(),v25Key,evaluator::evaluate);
        assertTrue(scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v25Run.runId())));
        var v25Rows=rules(v25Run.runId());assertEquals(new HashSet<>(v25Rules),v25Rows.keySet());
        var n10=v25Rows.get("N-10");assertEquals("PARTIAL",n10.verdict());assertEquals(1,n10.matchedEvidenceCount());assertEquals(0,n10.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_CONTENT_FRESHNESS_WARNING"),n10.reasonCodes());assertFalse(n10.authorizesMetricPass());
        assertEquals(v25Rows.get("S-01").evidenceIds().get(30),n10.evidenceIds().getFirst());
        for(String rule:v24Rules){
            var before=v24Rows.get(rule);var after=v25Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV24Evidence=stored.evidence(ws,p,VIEWER,v24Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var v25Evidence=stored.evidence(ws,p,VIEWER,v25Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV24Evidence,v25Evidence);
        assertEquals(priorV24Evidence.size(),stored.evidence(ws,p,VIEWER,v25Run.runId()).size());
        assertEquals(v25Run.runId(),stored.launch(ws,p,OWNER,v25.planId(),v25.planHash(),v25Key,(a,b)->{throw new AssertionError("V25 replay must not reevaluate");}).runId());
        // V26 adds the independent ordinal28 interpretation, reusing the exact V25 evidence union.
        var v26Rules=new ArrayList<>(v25Rules);v26Rules.add("M-56");
        var v26=stored.createPlan(ws,p,OWNER,cfg,CAT,v26Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v26",v26.evaluatorRevision());
        assertEquals("stored-import-evaluator-v25",scoped(ws,()->db.queryForObject("SELECT s6ac_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v24",scoped(ws,()->db.queryForObject("SELECT s6ab_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v23",scoped(ws,()->db.queryForObject("SELECT s6aa_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v26.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v26.planId())));
        String v26Key=key();var v26Run=stored.launch(ws,p,OWNER,v26.planId(),v26.planHash(),v26Key,evaluator::evaluate);
        assertTrue(scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v26Run.runId())));
        var v26Rows=rules(v26Run.runId());assertEquals(new HashSet<>(v26Rules),v26Rows.keySet());
        var m56=v26Rows.get("M-56");assertEquals("PARTIAL",m56.verdict());assertEquals(1,m56.matchedEvidenceCount());assertEquals(0,m56.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE"),m56.reasonCodes());assertFalse(m56.authorizesMetricPass());
        assertEquals(v26Rows.get("S-01").evidenceIds().get(27),m56.evidenceIds().getFirst());
        for(String rule:v25Rules){
            var before=v25Rows.get(rule);var after=v26Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV25Evidence=stored.evidence(ws,p,VIEWER,v25Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var v26Evidence=stored.evidence(ws,p,VIEWER,v26Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV25Evidence,v26Evidence);
        assertEquals(priorV25Evidence.size(),stored.evidence(ws,p,VIEWER,v26Run.runId()).size());
        assertEquals(v26Run.runId(),stored.launch(ws,p,OWNER,v26.planId(),v26.planHash(),v26Key,(a,b)->{throw new AssertionError("V26 replay must not reevaluate");}).runId());
        // V27 adds the independent ordinal6 interpreted label, reusing the exact V26 evidence union.
        var v27Rules=new ArrayList<>(v26Rules);v27Rules.add("M-63");
        var v27=stored.createPlan(ws,p,OWNER,cfg,CAT,v27Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v27",v27.evaluatorRevision());
        assertEquals("stored-import-evaluator-v26",scoped(ws,()->db.queryForObject("SELECT s6ad_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v25",scoped(ws,()->db.queryForObject("SELECT s6ac_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v24",scoped(ws,()->db.queryForObject("SELECT s6ab_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v23",scoped(ws,()->db.queryForObject("SELECT s6aa_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v27.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v27.planId())));
        String v27Key=key();var v27Run=stored.launch(ws,p,OWNER,v27.planId(),v27.planHash(),v27Key,evaluator::evaluate);
        assertTrue(scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v27Run.runId())));
        var v27Rows=rules(v27Run.runId());assertEquals(new HashSet<>(v27Rules),v27Rows.keySet());
        var m63=v27Rows.get("M-63");assertEquals("PARTIAL",m63.verdict());assertEquals(1,m63.matchedEvidenceCount());assertEquals(0,m63.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_BOT_REACHABILITY_STATUS"),m63.reasonCodes());assertFalse(m63.authorizesMetricPass());
        assertEquals(v27Rows.get("S-01").evidenceIds().get(5),m63.evidenceIds().getFirst());
        for(String rule:v26Rules){
            var before=v26Rows.get(rule);var after=v27Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV26Evidence=stored.evidence(ws,p,VIEWER,v26Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var v27Evidence=stored.evidence(ws,p,VIEWER,v27Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV26Evidence,v27Evidence);
        assertEquals(priorV26Evidence.size(),stored.evidence(ws,p,VIEWER,v27Run.runId()).size());
        assertEquals(v27Run.runId(),stored.launch(ws,p,OWNER,v27.planId(),v27.planHash(),v27Key,(a,b)->{throw new AssertionError("V27 replay must not reevaluate");}).runId());
        // V28 adds the independent ordinal35 retained pricing-link label, reusing the exact V27 evidence union.
        var v28Rules=new ArrayList<>(v27Rules);v28Rules.add("N-26");
        var v28=stored.createPlan(ws,p,OWNER,cfg,CAT,v28Rules,v23Sources,90,List.of(),List.of(graphPolicy),List.of(own,reciprocal),policies,leaderPolicy);
        assertEquals("stored-import-evaluator-v28",v28.evaluatorRevision());
        assertEquals("stored-import-evaluator-v27",scoped(ws,()->db.queryForObject("SELECT s6ae_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v26",scoped(ws,()->db.queryForObject("SELECT s6ad_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v25",scoped(ws,()->db.queryForObject("SELECT s6ac_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v24",scoped(ws,()->db.queryForObject("SELECT s6ab_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v23",scoped(ws,()->db.queryForObject("SELECT s6aa_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v22",scoped(ws,()->db.queryForObject("SELECT s6z_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v21",scoped(ws,()->db.queryForObject("SELECT s6y_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v20",scoped(ws,()->db.queryForObject("SELECT s6x_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v19",scoped(ws,()->db.queryForObject("SELECT s6w_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v18",scoped(ws,()->db.queryForObject("SELECT s6v_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v17",scoped(ws,()->db.queryForObject("SELECT s6t_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v16",scoped(ws,()->db.queryForObject("SELECT s6s_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v15",scoped(ws,()->db.queryForObject("SELECT s6r_prior_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v13",scoped(ws,()->db.queryForObject("SELECT s6p_outer_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v12",scoped(ws,()->db.queryForObject("SELECT s6p_browser_revision(evaluator_revision,rule_ids) FROM s6_stored_plan WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v10",scoped(ws,()->db.queryForObject("SELECT s6m_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v28.planId())));
        assertEquals("stored-import-evaluator-v9",scoped(ws,()->db.queryForObject("SELECT s6l_prior_revision(p0) FROM s6_stored_plan p0 WHERE id=?",String.class,v28.planId())));
        String v28Key=key();var v28Run=stored.launch(ws,p,OWNER,v28.planId(),v28.planHash(),v28Key,evaluator::evaluate);
        assertTrue(scoped(ws,()->db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,v28Run.runId())));
        var v28Rows=rules(v28Run.runId());assertEquals(new HashSet<>(v28Rules),v28Rows.keySet());
        var n26=v28Rows.get("N-26");assertEquals("PARTIAL",n26.verdict());assertEquals(1,n26.matchedEvidenceCount());assertEquals(0,n26.omittedEvidenceCount());assertEquals(List.of("RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS"),n26.reasonCodes());assertFalse(n26.authorizesMetricPass());
        assertEquals(v28Rows.get("S-01").evidenceIds().get(34),n26.evidenceIds().getFirst());
        for(String rule:v27Rules){
            var before=v27Rows.get(rule);var after=v28Rows.get(rule);
            assertEquals(before.status(),after.status(),rule);assertEquals(before.verdict(),after.verdict(),rule);
            assertEquals(before.reasonCodes(),after.reasonCodes(),rule);assertEquals(before.missingSources(),after.missingSources(),rule);
            assertEquals(before.matchedEvidenceCount(),after.matchedEvidenceCount(),rule);assertEquals(before.omittedEvidenceCount(),after.omittedEvidenceCount(),rule);
            assertEquals(before.jointWitnessGroups(),after.jointWitnessGroups(),rule);assertEquals(before.witnessGroups(),after.witnessGroups(),rule);
            assertEquals(before.authorizesMetricPass(),after.authorizesMetricPass(),rule);
        }
        var priorV27Evidence=stored.evidence(ws,p,VIEWER,v27Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        var v28Evidence=stored.evidence(ws,p,VIEWER,v28Run.runId()).stream().map(e->{ObjectNode row=json.valueToTree(e);row.remove("evidenceId");return row;}).collect(java.util.stream.Collectors.toSet());
        assertEquals(priorV27Evidence,v28Evidence);
        assertEquals(priorV27Evidence.size(),stored.evidence(ws,p,VIEWER,v28Run.runId()).size());
        assertEquals(v28Run.runId(),stored.launch(ws,p,OWNER,v28.planId(),v28.planHash(),v28Key,(a,b)->{throw new AssertionError("V28 replay must not reevaluate");}).runId());
        assertEquals(v18Run.runId(),stored.launch(ws,p,OWNER,v18.planId(),v18.planHash(),v18Key,(a,b)->{throw new AssertionError("V18 replay must not reevaluate");}).runId());
        assertEquals(v13Run.runId(),stored.launch(ws,p,OWNER,v13.planId(),v13.planHash(),v13Key,(a,b)->{throw new AssertionError("V13 replay must not reevaluate");}).runId());

        assertEquals(v12Run.runId(),stored.launch(ws,p,OWNER,v12.planId(),v12.planHash(),v12Key,(a,b)->{throw new AssertionError("V12 replay must not reevaluate");}).runId());




        var absent=plan(v9Rules,mixedSources,90,List.of(graphPolicy),List.of(own,reciprocal),policies);
        var ar=stored.launch(ws,p,OWNER,absent.planId(),absent.planHash(),key(),evaluator::evaluate);
        var no=rules(ar.runId()).get("M-V7");assertEquals("NO_DATA",no.verdict());assertEquals(List.of("SOURCE_MISSING_OR_STALE"),no.reasonCodes());assertEquals(0,no.matchedEvidenceCount());
    }

    @Test void staleMissingInventoryMarketAndLegacyIsolationFailClosed()throws Exception{
        LocalDate today=LocalDate.now(GscQueryPageDayCsvParser.PACIFIC);
        var raw=receipt(today.minusDays(1));var preview=joint.preview(ws,p,OWNER,cfg,DOMAIN,raw);var committed=joint.confirm(ws,p,OWNER,preview.previewId(),preview.previewHash(),key());
        var policy=maxPolicies().getFirst();var selection=sel(SRC,committed.importId());
        Instant now=Instant.now();JsonNode proj=projection(committed.importId(),cfg,now,90,true);
        assertEquals(GscJointStoredEvaluator.declarationSha(raw),proj.path("source").path("bindingRevision").asText());
        var ctx=new GscJointStoredEvaluator.Context(ws,p,cfg,CAT,DOMAIN,now,90,committed.importId());
        assertNotNull(GscJointReceiptDecoder.decode(ctx,proj));
        for(String field:List.of("bindingRevision","normalizedSha256","sourceTrust","country","expectedDomain")){
            ObjectNode forged=proj.deepCopy();((ObjectNode)forged.path("source")).put(field,"f".repeat(64));assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(ctx,forged));
        }
        ObjectNode badReceipt=proj.deepCopy();((ObjectNode)badReceipt.path("receipt")).put("rawQuery","must-not-pass");assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(ctx,badReceipt));
        assertThrows(DataAccessException.class,()->projection(preview.previewId(),cfg,now,90,true));
        assertThrows(DataAccessException.class,()->projection(committed.importId(),UUID.randomUUID(),now,90,false));
        assertThrows(DataAccessException.class,()->scoped(ws2,()->db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,false)::text",String.class,ws,p,cfg,SRC,committed.importId(),OffsetDateTime.ofInstant(now,ZoneOffset.UTC),90)));
        assertThrows(DataAccessException.class,()->scoped(ws,()->db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,SRC,committed.importId(),OffsetDateTime.ofInstant(now,ZoneOffset.UTC),90)));
        Instant boundary=raw.observationAt().plusSeconds(172800);
        assertEquals("FRESH",projection(committed.importId(),cfg,boundary,2,false).path("source").path("freshness").asText());
        assertEquals("STALE",projection(committed.importId(),cfg,boundary.plusSeconds(1),2,false).path("source").path("freshness").asText());
        // DST-specific observation is PT next calendar midnight, not UTC date or +24h across transition.
        LocalDate transitionDay=GscQueryPageDayCsvParser.PACIFIC.getRules().previousTransition(now).getDateTimeAfter().toLocalDate();
        var oldReceipt=receipt(transitionDay.minusDays(1));var oldPreview=joint.preview(ws,p,OWNER,cfg,DOMAIN,oldReceipt);var oldImport=joint.confirm(ws,p,OWNER,oldPreview.previewId(),oldPreview.previewHash(),key());
        assertEquals(oldReceipt.observationAt(),Instant.parse(projection(oldImport.importId(),cfg,Instant.now(),90,false).path("source").path("observationAt").asText()));
        var staleReceipt=receipt(today.minusDays(101));var stalePreview=joint.preview(ws,p,OWNER,cfg,DOMAIN,staleReceipt);var staleImport=joint.confirm(ws,p,OWNER,stalePreview.previewId(),stalePreview.previewHash(),key());
        var staleSel=sel(SRC,staleImport.importId());
        // SQL policy guard does not hide known market mismatch merely because a receipt is stale.
        var wrong=new GscJointStoredEvaluator.Policy("N-05",List.of(new GscJointStoredEvaluator.Mapping(hash("q-map-0"),"CAN",Device.DESKTOP,hash(urlFor("expected")),List.of())),null);
        assertThrows(DataAccessException.class,()->rawPlan(List.of("N-05"),List.of(staleSel),polJson(List.of(wrong)),90));
        assertThrows(DataAccessException.class,()->rawPlan(List.of("M-X7"),List.of(selection),null,90));
        UUID crawl=storeCrawlSeo();var crawlSel=sel("CRAWLSEO",crawl);
        assertThrows(DataAccessException.class,()->rawPlan(List.of("M-X7"),List.of(crawlSel),"[]",90));
        ObjectNode forgedSel=json.valueToTree(selection);forgedSel.put("bindingRevision","f".repeat(64));
        assertThrows(DataAccessException.class,()->rawPlanSelections("[\"N-05\"]","["+forgedSel+"]","[]",90));
        var eval=new StoredImportEvaluator();
        // Joint-only new rule + old V6 policy dispatch + residual V1 skip; no old source is fabricated.
        var mixed=plan(List.of("N-05","N-17","M-X7"),List.of(selection),90,List.of(),List.of(new CanonryWitnessEvaluator.Policy("N-17",List.of(HASH),null)),List.of(policy));
        assertTrue(mixed.unsupportedRuleIds().contains("M-X7"));assertFalse(mixed.supportedRuleIds().contains("M-X7"));
        var forgedResidual=assertThrows(DataAccessException.class,()->stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),key(),(pl,src)->{
            var results=new ArrayList<>(eval.evaluate(pl,src));int n=index(results,"M-X7");var old=results.get(n);
            results.set(n,new StoredImportRepository.Outcome(old.ruleId(),"COMPLETED","NO_DATA",false,old.reasonCodes(),old.missingSources(),List.of(),0,0));return results;
        }));assertTrue(forgedResidual.getMostSpecificCause().getMessage().contains("S6 unsupported verdict"));
        var mixedRun=stored.launch(ws,p,OWNER,mixed.planId(),mixed.planHash(),key(),eval::evaluate);
        var m=rules(mixedRun.runId());assertEquals("SKIPPED",m.get("M-X7").status());assertEquals("NO_DATA",m.get("N-17").verdict());assertEquals("PARTIAL",m.get("N-05").verdict());
        assertTrue(m.get("N-17").witnessGroups().isEmpty());assertNull(m.get("M-X7").jointWitnessGroups());
        var stale=plan(List.of("N-05"),List.of(staleSel),90,List.of(),List.of(),List.of(policy));assertNoData(stale,"FRESH_COMPATIBLE_JOINT_REQUIRED");
        var absent=plan(List.of("N-05"),List.of(crawlSel),90,List.of(),List.of(),List.of(policy));assertNoData(absent,"FRESH_COMPATIBLE_JOINT_REQUIRED");
        var noPolicy=plan(List.of("N-05"),List.of(selection),90,List.of(),List.of(),List.of());assertNoData(noPolicy,"JOINT_POLICY_REQUIRED");
        var unverified=new GscJointStoredEvaluator.Policy("N-05",List.of(new GscJointStoredEvaluator.Mapping(hash("q-map-0"),"USA",Device.DESKTOP,HASH,List.of())),null);
        var inventory=plan(List.of("N-05"),List.of(selection),90,List.of(),List.of(),List.of(unverified));assertNoData(inventory,"JOINT_POLICY_INVENTORY_UNAVAILABLE");
        var expectedOnly=new GscJointStoredEvaluator.Policy("N-05",List.of(new GscJointStoredEvaluator.Mapping(hash("q-expected-only"),"USA",Device.DESKTOP,hash(urlFor("expected")),List.of(hash(urlFor("allowed"))))),null);
        assertNoData(plan(List.of("N-05"),List.of(selection),90,List.of(),List.of(),List.of(expectedOnly)),"NO_RETAINED_JOINT_WITNESS");
        var twoWeeks=new GscJointStoredEvaluator.Policy("F-08",null,List.of(new GscJointStoredEvaluator.Pair(hash("q-two-weeks"),"USA",Device.DESKTOP,hash(urlFor("two-a")),hash(urlFor("two-b")))));
        assertNoData(plan(List.of("F-08"),List.of(selection),90,List.of(),List.of(),List.of(twoWeeks)),"NO_RETAINED_JOINT_WITNESS");
    }

    private void assertNoData(StoredImportRepository.Plan plan,String reason){var run=stored.launch(ws,p,OWNER,plan.planId(),plan.planHash(),key(),new StoredImportEvaluator()::evaluate);var row=rules(run.runId()).values().iterator().next();assertEquals("COMPLETED",row.status());assertEquals("NO_DATA",row.verdict());assertEquals(List.of(reason),row.reasonCodes());assertTrue(row.jointWitnessGroups().isEmpty());assertEquals(0,row.matchedEvidenceCount());}
    private JsonNode projection(UUID id,UUID config,Instant planned,int age,boolean strict){
        return scoped(ws,()->{try{return json.readTree(db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,config,SRC,id,OffsetDateTime.ofInstant(planned,ZoneOffset.UTC),age,strict));}catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new AssertionError(e);}});
    }
    private int rawPlan(List<String> rules,List<StoredImportRepository.SourceSelection> src,String policy,int age){return rawPlanSelections(json.valueToTree(rules).toString(),json.valueToTree(src).toString(),policy,age);}
    private int rawPlanSelections(String rules,String src,String policy,int age){return scoped(ws,()->db.update("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,joint_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,'[]',?::jsonb,clock_timestamp(),?)",ws,p,UUID.randomUUID(),cfg,CAT,OWNER,rules,src,age,policy,"0".repeat(64)));}
    private String polJson(List<GscJointStoredEvaluator.Policy> policies){var a=json.createArrayNode();for(var p:policies){var o=a.addObject().put("ruleId",p.ruleId());if(p.mappings()!=null)o.set("mappings",json.valueToTree(p.mappings()));else o.set("pairs",json.valueToTree(p.pairs()));}return a.toString();}
    private StoredImportRepository.Plan plan(List<String> rules,List<StoredImportRepository.SourceSelection> sources,int age,List<CanonryGraphEvaluator.Policy> gp,List<CanonryWitnessEvaluator.Policy> wp,List<GscJointStoredEvaluator.Policy> jp){return stored.createPlan(ws,p,OWNER,cfg,CAT,rules,sources,age,List.of(),gp,wp,jp);}
    private static StoredImportRepository.SourceSelection sel(String source,UUID id){return new StoredImportRepository.SourceSelection(source,id);}
    private static StoredImportRepository.Outcome copy(StoredImportRepository.Outcome o,List<GscJointStoredEvaluator.Group> groups,List<StoredImportRepository.EvidenceRef> refs,int count){return new StoredImportRepository.Outcome(o.ruleId(),o.status(),o.verdict(),o.complete(),o.reasonCodes(),o.missingSources(),refs,count,o.omittedEvidenceCount(),o.witnessGroups(),groups);}
    private static int index(List<StoredImportRepository.Outcome> os,String rule){for(int i=0;i<os.size();i++)if(os.get(i).ruleId().equals(rule))return i;throw new AssertionError(rule);}
    private Map<String,StoredImportRepository.RuleView> rules(UUID run){var m=new HashMap<String,StoredImportRepository.RuleView>();for(var r:stored.rules(ws,p,VIEWER,run))m.put(r.ruleId(),r);return m;}
    private UUID rawRun(StoredImportRepository.Plan plan){UUID id=UUID.randomUUID();db.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws,p,id,plan.planId(),OWNER,plan.planHash(),key(),"0".repeat(64));return id;}
    private int rawEvidence(UUID run,UUID id,String sha,int ordinal){return db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,run,UUID.randomUUID(),SRC,id,sha,"QUERY_PAGE_DAY",ordinal);}
    private static String key(){return UUID.randomUUID().toString();}
    private static String hash(String s){return FixtureRegistry.sha(s.getBytes(StandardCharsets.UTF_8));}
    private static String urlFor(String suffix){return "https://example.com/"+suffix;}
    private static CanonryGraphConnector.Page page(Imported src,int depth){return src.receipt.pages().stream().filter(x->x.depth()!=null&&x.depth()==depth).findFirst().orElseThrow();}
    private static List<GscJointStoredEvaluator.Policy> maxPolicies(){
        var maps=new ArrayList<GscJointStoredEvaluator.Mapping>();var pairs=new ArrayList<GscJointStoredEvaluator.Pair>();
        for(int i=0;i<20;i++)maps.add(new GscJointStoredEvaluator.Mapping(hash("q-map-"+i),"USA",Device.DESKTOP,hash(urlFor("expected")),List.of(hash(urlFor("allowed")))));
        for(int i=0;i<10;i++)pairs.add(new GscJointStoredEvaluator.Pair(hash("q-pair-"+i),"USA",Device.DESKTOP,hash(urlFor("a-"+i)),hash(urlFor("b-"+i))));
        return List.of(new GscJointStoredEvaluator.Policy("N-05",maps,null),new GscJointStoredEvaluator.Policy("F-08",null,pairs));
    }
    private Receipt receipt(LocalDate end){LocalDate start=end.minusDays(55);StringBuilder c=new StringBuilder(HEADER);
        for(int i=0;i<20;i++){
            String q="q-map-"+i;row(c,start.plusDays(2),q,"late-"+i,"1");row(c,start,q,"wrong-a-"+i,"1");row(c,start,q,"wrong-b-"+i,"1");
            row(c,start,q,"expected","1");row(c,start,q,"allowed","1");row(c,start,q,"unknown-"+i,"");row(c,start,q,"zero-"+i,"0");
        }
        for(int i=0;i<10;i++)for(int w:List.of(0,2,4,6)){
            String q="q-pair-"+i;LocalDate d=start.plusDays(7*w);row(c,d.plusDays(3),q,"a-"+i,"1");row(c,d,q,"a-"+i,"1");row(c,d.plusDays(1),q,"b-"+i,"1");
        }
        row(c,start,"q-expected-only","expected","1");row(c,start,"q-expected-only","allowed","1");
        for(int w:List.of(0,2,4)){LocalDate d=start.plusDays(w*7);row(c,d,"q-two-weeks","two-a","1");row(c,d.plusDays(1),"q-two-weeks","two-b",w==4?"0":"1");}
        var m=new Metadata(PropertyKind.DOMAIN,"sc-domain:"+DOMAIN,start,end,"America/Los_Angeles","WEB","OVERALL","FINAL","USA",Device.DESKTOP,GscQueryPageDayCsvParser.GRAIN,true);
        return new GscQueryPageDayCsvParser(new GscQueryPageDayCsvParser.Binding(ws,p,cfg,CAT,DOMAIN),Clock.systemUTC()).parse(m,c.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static void row(StringBuilder c,LocalDate d,String q,String url,String impressions){c.append(d).append(',').append(q).append(',').append(urlFor(url)).append(",USA,DESKTOP,,").append(impressions).append(",,\n");}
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
    private void provision(UUID workspace,String actor,String role)throws Exception{var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+workspace+"'").replace(" :'principal'"," '"+actor+"'").replace(" :'role'"," '"+role+"'").replace(" :'workspace_name'"," 'Joint witness fixture'").replace("\\gset",";");execute(migrator,pre);}
    private static String read(String name)throws Exception{return Files.readString(Path.of("..","infra","staging",name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
}
