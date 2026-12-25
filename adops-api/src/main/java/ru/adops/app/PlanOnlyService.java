package ru.adops.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import ru.adops.domain.CatalogSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static ru.adops.app.PlanOnlyModels.*;

@Service
public class PlanOnlyService {
    static final String MODE="PLAN_ONLY";
    static final String FIXTURE_MODE="FIXTURE_ONLY";
    static final String UNIMPLEMENTED="AUDIT_EXECUTION_NOT_IMPLEMENTED";
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final FixtureRegistry fixtures;
    private final AdopsRuntimeMode runtimeMode;
    @Autowired public PlanOnlyService(JdbcTemplate db,ObjectMapper json,FixtureRegistry fixtures,AdopsRuntimeMode runtimeMode) { this.db=db; this.json=json; this.fixtures=fixtures; this.runtimeMode=runtimeMode; }
    public PlanOnlyService(JdbcTemplate db,ObjectMapper json,FixtureRegistry fixtures) {this(db,json,fixtures,null);}
    public PlanOnlyService(JdbcTemplate db,ObjectMapper json) { this(db,json,new FixtureRegistry(json,false,java.util.Set.of())); }

    static UUID workspaceFor(String principal) {
        return UUID.nameUUIDFromBytes(("adops-dev:"+principal).getBytes(StandardCharsets.UTF_8));
    }
    private void tenant(UUID workspace) {
        db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
    }
    @Transactional
    public void seed(String principal,String role) {
        if(runtimeMode!=null&&runtimeMode.staging())throw new IllegalStateException("Staging membership is administrator provisioned");
        UUID workspace=workspaceFor(principal);
        tenant(workspace);
        db.update("INSERT INTO s1_workspace(workspace_id,name) VALUES(?,'Dev workspace') ON CONFLICT DO NOTHING",workspace);
        // Only trusted dev/test environment role may change bootstrap membership. No API accepts role updates.
        db.update("INSERT INTO s1_member(workspace_id,principal,role) VALUES(?,?,?) ON CONFLICT(workspace_id,principal) DO UPDATE SET role=excluded.role",workspace,principal,role);
    }
    @Transactional(readOnly=true)
    public Items<Workspace> workspaces(String principal) {
        List<UUID> scope=runtimeMode!=null&&runtimeMode.staging()?runtimeMode.workspaces():List.of(workspaceFor(principal));
        var result=new ArrayList<Workspace>();
        for(UUID workspace:scope){
            tenant(workspace);
            result.addAll(db.query("SELECT w.workspace_id,w.name,m.role FROM s1_workspace w JOIN s1_member m USING(workspace_id) WHERE w.workspace_id=? AND m.principal=?",
                (r,n)->new Workspace(r.getObject(1,UUID.class),r.getString(2),r.getString(3)),workspace,principal));
        }
        return new Items<>(List.copyOf(result));
    }
    private String authorized(UUID workspace,String principal,boolean write) {
        if(runtimeMode!=null&&!runtimeMode.allows(workspace))throw PlanOnlyProblem.missing();
        tenant(workspace);
        var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,workspace,principal);
        if(roles.isEmpty()) throw PlanOnlyProblem.missing();
        if(write && !roles.getFirst().equals("OWNER")) throw PlanOnlyProblem.denied();
        return roles.getFirst();
    }
    @Transactional(readOnly=true)
    public Items<FixtureSummary> fixtures(UUID ws,String principal){
        return fixtures.list(ws,authorized(ws,principal,false).equals("OWNER"));
    }
    @Transactional
    public Project createProject(UUID ws,String principal,CreateProject body) {
        authorized(ws,principal,true);
        if(body==null) throw PlanOnlyProblem.bad("INVALID_PROJECT","Project required");
        var name=PlanOnlyValidation.name(body.name());var c=PlanOnlyValidation.config(body.config());
        UUID id=UUID.randomUUID(); UUID configId=UUID.randomUUID();
        db.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,?)",ws,id,name);
        db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,?::jsonb)",ws,id,configId,write(c));
        db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",configId,ws,id);
        return project(ws,id);
    }
    @Transactional
    public Project changeConfig(UUID ws,String principal,UUID id,ChangeConfig body) {
        authorized(ws,principal,true);lockProject(ws,id);
        var prev=project(ws,id);
        if(body==null || body.expectedVersionId()==null || !body.expectedVersionId().equals(prev.configVersionId()))
            throw PlanOnlyProblem.conflict("CONFIG_VERSION_CONFLICT","Configuration changed; reload");
        var c=PlanOnlyValidation.config(body.config());UUID next=UUID.randomUUID();
        db.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,?,?::jsonb)",ws,id,next,prev.configVersion()+1,write(c));
        db.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",next,ws,id);
        return project(ws,id);
    }
    @Transactional(readOnly=true)
    public Project getProject(UUID ws,String principal,UUID id) {
        authorized(ws,principal,false);return project(ws,id);
    }
    @Transactional(readOnly=true)
    public Items<Project> projects(UUID ws,String principal) {
        authorized(ws,principal,false);
        var items=db.query(PROJECT_SQL+" WHERE p.workspace_id=? ORDER BY p.created_at DESC,p.id LIMIT 100",this::mapProject,ws);
        return new Items<>(items,db.queryForObject("SELECT count(*)::int FROM s1_project WHERE workspace_id=?",Integer.class,ws));
    }
    private static final String PROJECT_SQL="SELECT p.id,p.workspace_id,p.name,p.created_at,c.id,c.version,c.payload::text FROM s1_project p JOIN s1_config c ON c.workspace_id=p.workspace_id AND c.project_id=p.id AND c.id=p.current_config_id";
    private Project mapProject(java.sql.ResultSet r,int row) throws java.sql.SQLException {
        return new Project(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),time(r,4),r.getObject(5,UUID.class),r.getInt(6),read(r.getString(7),Config.class));
    }
    private Project project(UUID ws,UUID id) {
        var result=db.query(PROJECT_SQL+" WHERE p.workspace_id=? AND p.id=?",this::mapProject,ws,id);
        return one(result);
    }
    private void lockProject(UUID ws,UUID id) {
        one(db.queryForList("SELECT id FROM s1_project WHERE workspace_id=? AND id=? FOR UPDATE",UUID.class,ws,id));
    }

    @Transactional
    public Plan plan(UUID ws,String principal,UUID projectId,CreatePlan body) {
        authorized(ws,principal,true);lockProject(ws,projectId);
        Project p=project(ws,projectId);
        if(body==null || body.configVersionId()==null || !body.configVersionId().equals(p.configVersionId()))
            throw PlanOnlyProblem.conflict("CONFIG_VERSION_CONFLICT","Configuration changed; reload");
        var ids=PlanOnlyValidation.ids(body.ruleIds());
        var known=db.queryForList("SELECT rule_id FROM catalog_rule WHERE version=?",String.class,CatalogSnapshot.BASELINE);
        if(!known.containsAll(ids)) throw PlanOnlyProblem.bad("INVALID_RULES","Unknown catalog rule");
        String mode=body.executionMode()==null?MODE:body.executionMode();
        Fixture fixture=null;
        if(mode.equals(MODE)&&body.fixtureId()!=null || mode.equals(FIXTURE_MODE)&&(body.fixtureId()==null||body.fixtureId().isBlank()) || (!mode.equals(MODE)&&!mode.equals(FIXTURE_MODE)))
            throw PlanOnlyProblem.bad("INVALID_EXECUTION_MODE","Invalid execution mode or fixture");
        if(mode.equals(FIXTURE_MODE)){if(runtimeMode!=null&&runtimeMode.staging())throw PlanOnlyProblem.bad("INVALID_EXECUTION_MODE","Staging supports PLAN_ONLY only");fixture=fixtures.resolve(ws,body.fixtureId());}
        UUID planId=UUID.randomUUID();
        Instant expires=Instant.now().plusSeconds(600);
        var supported=supported(ids,fixture);var unsupported=unsupported(ids,supported);
        String planHash=hash(write(java.util.Arrays.asList(ws,projectId,planId,p.configVersionId(),CatalogSnapshot.BASELINE,p.config(),ids,expires.toString(),mode,0,fixture,supported,unsupported)));
        db.update("""
            INSERT INTO s1_plan(workspace_id,project_id,id,config_id,catalog_version,plan_hash,expires_at,rule_ids,
              execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label)
            VALUES(?,?,?,?,?,?,?,?::jsonb,?,?,?,?,?)
            """,ws,projectId,planId,p.configVersionId(),CatalogSnapshot.BASELINE,planHash,OffsetDateTime.ofInstant(expires,ZoneOffset.UTC),write(ids),
            mode,fixture==null?null:fixture.id(),fixture==null?null:fixture.revision(),fixture==null?null:fixture.sha256(),fixture==null?null:fixture.label());
        Config c=p.config();
        return new Plan(planId,planHash,new Versions(p.configVersionId(),CatalogSnapshot.BASELINE),expires,ids.size(),
             new Scope(c.siteUrl(),c.maxPages(),c.maxDepth(),c.market(),c.language(),c.device()),0,
             fixture==null?List.of(UNIMPLEMENTED):List.of("LIVE_SOURCES_NOT_ACQUIRED"),ids.size(),0,"USD","USD_MICROS",List.of(),mode,fixture,supported,unsupported);
    }
    private List<String> supported(List<String> ids,Fixture f){return f==null?List.of():ids.stream().filter(fixtures.supported()::contains).toList();}
    private static List<String> unsupported(List<String> ids,List<String> supported){return ids.stream().filter(x->!supported.contains(x)).toList();}
    private static Fixture readFixture(java.sql.ResultSet r,int i)throws java.sql.SQLException{
        String id=r.getString(i);return id==null?null:new Fixture(id,r.getString(i+1),r.getString(i+2),r.getString(i+3));
    }
    private record SavedPlan(UUID configId,String catalog,String hash,Instant expires,List<String> ids,String mode,Fixture fixture) {}
    @Transactional
    public Run launch(UUID ws,String principal,UUID projectId,String idem,Launch body) {
        authorized(ws,principal,true);lockProject(ws,projectId);
        String key=PlanOnlyValidation.key(idem);
        if(body==null || body.planId()==null || body.planHash()==null || !body.planHash().matches("[0-9a-f]{64}"))
            throw PlanOnlyProblem.bad("INVALID_PLAN","Plan id and hash required");
        String bodyHash=hash(write(body));
        record Replay(UUID id,String hash) {}
        var replays=db.query("SELECT id,body_hash FROM s1_run WHERE workspace_id=? AND project_id=? AND idem_key=?",(r,n)->new Replay(r.getObject(1,UUID.class),r.getString(2)),ws,projectId,key);
        if(!replays.isEmpty()) {
            var replay=replays.getFirst();
            if(!replay.hash().equals(bodyHash)) throw PlanOnlyProblem.conflict("IDEMPOTENCY_CONFLICT","Idempotency key already used with different request");
            return initial(run(ws,projectId,replay.id()));
        }
        var p=one(db.query("SELECT config_id,catalog_version,plan_hash,expires_at,rule_ids::text,execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label FROM s1_plan WHERE workspace_id=? AND project_id=? AND id=?",
            (r,n)->new SavedPlan(r.getObject(1,UUID.class),r.getString(2),r.getString(3),time(r,4),readIds(r.getString(5)),r.getString(6),readFixture(r,7)),ws,projectId,body.planId()));
        if(!db.queryForList("SELECT id FROM s1_run WHERE workspace_id=? AND project_id=? AND plan_id=?",UUID.class,ws,projectId,body.planId()).isEmpty())
            throw PlanOnlyProblem.conflict("PLAN_USED","Plan already launched");
        if(!p.hash().equals(body.planHash()) || !p.expires().isAfter(Instant.now()) ||
           !p.configId().equals(project(ws,projectId).configVersionId()) || !p.catalog().equals(CatalogSnapshot.BASELINE))
            throw PlanOnlyProblem.conflict("PLAN_STALE","Plan expired, changed or invalid; create a new plan");
        Fixture fixture=p.fixture();
        if(p.mode().equals(FIXTURE_MODE)){
            if(runtimeMode!=null&&runtimeMode.staging())throw PlanOnlyProblem.conflict("FIXTURE_DISABLED","Staging supports PLAN_ONLY only");
            Fixture current=fixtures.resolve(ws,fixture.id());
            if(!current.equals(fixture))throw PlanOnlyProblem.conflict("FIXTURE_CHANGED","Offline fixture changed; create a new plan");
        }
        UUID runId=UUID.randomUUID();
        db.update("""
            INSERT INTO s1_run(workspace_id,project_id,id,plan_id,config_id,catalog_version,idem_key,body_hash,status,selected,
              execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label) VALUES(?,?,?,?,?,?,?,?,'QUEUED',?,?,?,?,?,?)
            """,ws,projectId,runId,body.planId(),p.configId(),p.catalog(),key,bodyHash,p.ids().size(),
            p.mode(),fixture==null?null:fixture.id(),fixture==null?null:fixture.revision(),fixture==null?null:fixture.sha256(),fixture==null?null:fixture.label());
        int ordinal=0;
        for(String rule:p.ids())
            db.update("INSERT INTO s1_job(workspace_id,project_id,run_id,id,catalog_version,rule_id,ordinal,status) VALUES(?,?,?,?,?,?,?,'QUEUED')",
                ws,projectId,runId,UUID.randomUUID(),p.catalog(),rule,++ordinal);
        return initial(run(ws,projectId,runId));
    }
    private Run initial(Run current) {
        var execution=execution();execution.put("QUEUED",current.selected());
        return new Run(current.runId(),current.projectId(),"QUEUED",current.createdAt(),current.configVersionId(),current.catalogVersionId(),
                       current.selected(),execution,verdicts(),current.executionMode(),0,new Coverage(0,current.selected(),0d),null,current.fixture(),current.supportedRuleIds(),current.unsupportedRuleIds());
    }

    @Transactional
    public Items<Run> runs(UUID ws,String principal,UUID projectId) {
        authorized(ws,principal,false);project(ws,projectId);
        var ids=db.queryForList("SELECT id FROM s1_run WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id LIMIT 100",UUID.class,ws,projectId);
        var items=ids.stream().map(id->run(ws,projectId,id)).toList();
        return new Items<>(items,db.queryForObject("SELECT count(*)::int FROM s1_run WHERE workspace_id=? AND project_id=?",Integer.class,ws,projectId));
    }
    @Transactional
    public Run getRun(UUID ws,String principal,UUID projectId,UUID runId) {
        authorized(ws,principal,false);return run(ws,projectId,runId);
    }
    private record RunRow(UUID id,UUID project,String status,Instant created,UUID config,String catalog,int selected,String mode,Fixture fixture) {}
    private Run run(UUID ws,UUID projectId,UUID runId) {
        // Worker and cancel also lock run first. This read observes one consistent set of counts.
        var r=one(db.query("SELECT id,project_id,status,created_at,config_id,catalog_version,selected,execution_mode,fixture_id,fixture_revision,fixture_sha256,fixture_label FROM s1_run WHERE workspace_id=? AND project_id=? AND id=? FOR SHARE",
            (rs,n)->new RunRow(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),time(rs,4),rs.getObject(5,UUID.class),rs.getString(6),rs.getInt(7),rs.getString(8),readFixture(rs,9)),ws,projectId,runId));
        var execution=execution();var verdicts=verdicts();
        db.query("SELECT status,verdict,count(*)::int FROM s1_job WHERE workspace_id=? AND project_id=? AND run_id=? GROUP BY status,verdict",
            rs->{execution.merge(rs.getString(1),rs.getInt(3),Integer::sum);if(rs.getString(2)!=null) verdicts.merge(rs.getString(2),rs.getInt(3),Integer::sum);},ws,projectId,runId);
        if(execution.values().stream().mapToInt(Integer::intValue).sum()!=r.selected()) throw new IllegalStateException("Plan queue count inconsistent");
        var ids=db.queryForList("SELECT rule_id FROM s1_job WHERE workspace_id=? AND run_id=? ORDER BY ordinal",String.class,ws,runId);
        var supported=supported(ids,r.fixture());var unsupported=unsupported(ids,supported);
        int informative=db.queryForObject("SELECT count(*)::int FROM s1_fixture_result WHERE workspace_id=? AND run_id=? AND complete AND verdict IN ('PASS','FAIL')",Integer.class,ws,runId);
        int passed=db.queryForObject("SELECT count(*)::int FROM s1_fixture_result WHERE workspace_id=? AND run_id=? AND complete AND verdict='PASS'",Integer.class,ws,runId);
        int eligible=r.selected()-verdicts.get("NOT_APPLICABLE");
        return new Run(r.id(),r.project(),r.status(),r.created(),r.config(),r.catalog(),r.selected(),execution,verdicts,r.mode(),informative,
            new Coverage(informative,eligible,eligible==0?null:(double)informative/eligible),informative==0?null:(double)passed/informative,
            r.fixture(),supported,unsupported);
    }
    @Transactional
    public Items<RuleState> rules(UUID ws,String principal,UUID projectId,UUID runId) {
        authorized(ws,principal,false);run(ws,projectId,runId);
        return new Items<>(db.query("""
            SELECT j.rule_id,j.status,j.verdict,j.reason,r.complete,r.reason_codes::text,r.missing_sources::text,
              COALESCE((SELECT jsonb_agg(l.evidence_id ORDER BY l.evidence_id) FROM s1_fixture_result_evidence l
                 WHERE l.workspace_id=j.workspace_id AND l.job_id=j.id),'[]'::jsonb)::text
            FROM s1_job j LEFT JOIN s1_fixture_result r ON r.workspace_id=j.workspace_id AND r.job_id=j.id
            WHERE j.workspace_id=? AND j.project_id=? AND j.run_id=? ORDER BY j.ordinal
            """,(r,n)->{
                String status=r.getString(2),reason=r.getString(4);Boolean complete=(Boolean)r.getObject(5);
                if(complete==null&&!status.equals("QUEUED")&&!status.equals("RUNNING"))complete=false;
                return new RuleState(r.getString(1),status,r.getString(3),reason,complete,
                    r.getString(6)==null?(reason==null?List.of():List.of(reason)):readIds(r.getString(6)),
                    readIds(r.getString(8)),r.getString(7)==null?List.of():readIds(r.getString(7)));
            },ws,projectId,runId));
    }
    @Transactional
    public Items<EvidenceState> evidence(UUID ws,String principal,UUID projectId,UUID runId){
        authorized(ws,principal,false);run(ws,projectId,runId);
        return new Items<>(db.query("""
            SELECT e.evidence_id,e.rule_id,e.probe_id,e.source,e.observed_at,e.fetched_at,e.artifact_sha256,e.artifact_type,e.artifact_bytes,e.normalizer_revision
            FROM s1_fixture_result_evidence l JOIN s1_evidence e ON e.workspace_id=l.workspace_id AND e.evidence_id=l.evidence_id
            WHERE e.workspace_id=? AND e.project_id=? AND e.run_id=? ORDER BY e.rule_id,e.evidence_id
            """,(r,n)->new EvidenceState(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getString(4),time(r,5),time(r,6),r.getString(7),r.getString(8),r.getLong(9),r.getString(10)),ws,projectId,runId));
    }
    @Transactional
    public Run cancel(UUID ws,String principal,UUID runId) {
        authorized(ws,principal,true);
        record State(UUID project,String status) {}
        var s=one(db.query("SELECT project_id,status FROM s1_run WHERE workspace_id=? AND id=? FOR UPDATE",
            (r,n)->new State(r.getObject(1,UUID.class),r.getString(2)),ws,runId));
        if(s.status().equals("QUEUED") || s.status().equals("RUNNING")) {
            db.update("INSERT INTO s1_job_attempt(workspace_id,job_id,attempt,event) SELECT workspace_id,id,attempt,'CANCELLED' FROM s1_job WHERE workspace_id=? AND run_id=? AND status='RUNNING' AND attempt>0",ws,runId);
            db.update("UPDATE s1_job SET status='CANCELLED',verdict='NO_DATA',reason='RUN_CANCELLED',lease_until=NULL,attempt=attempt+1 WHERE workspace_id=? AND run_id=? AND status IN ('QUEUED','RUNNING')",ws,runId);
            db.update("UPDATE s1_run SET status='CANCELLED' WHERE workspace_id=? AND id=?",ws,runId);
        }
        return run(ws,s.project(),runId);
    }
    private static LinkedHashMap<String,Integer> execution() {
        var m=new LinkedHashMap<String,Integer>();
        for(String s:List.of("QUEUED","RUNNING","COMPLETED","ERROR","SKIPPED","CANCELLED")) m.put(s,0);
        return m;
    }
    private static LinkedHashMap<String,Integer> verdicts() {
        var m=new LinkedHashMap<String,Integer>();
        for(String s:List.of("PASS","FAIL","PARTIAL","NO_DATA","NOT_APPLICABLE","MANUAL_REVIEW")) m.put(s,0);
        return m;
    }
    private String write(Object v) {
        try{return json.writeValueAsString(v);}catch(Exception e){throw new IllegalStateException("Plan encoding failed",e);}
    }
    private <T> T read(String v,Class<T> cls) {
        try{return json.readValue(v,cls);}catch(Exception e){throw new IllegalStateException("Plan decoding failed",e);}
    }
    private List<String> readIds(String v) {
        try{return json.readValue(v,new TypeReference<List<String>>(){});}catch(Exception e){throw new IllegalStateException("Plan decoding failed",e);}
    }
    private static String hash(String s) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }
    private static Instant time(java.sql.ResultSet r,int i) throws java.sql.SQLException { return r.getObject(i,OffsetDateTime.class).toInstant(); }
    private static <T> T one(List<T> found) {
        if(found.isEmpty()) throw PlanOnlyProblem.missing();
        if(found.size()!=1) throw new IllegalStateException("Unexpected duplicate");
        return found.getFirst();
    }
}
