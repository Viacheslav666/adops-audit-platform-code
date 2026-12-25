package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.elmo.ElmoConnector.Receipt;
import ru.adops.app.ElmoLocalGeoSample.*;
import ru.adops.app.GeoSampleModels.*;

import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

/** A bounded, tenant-scoped local sample over immutable V016 imports. No HTTP, credentials or worker. */
@Repository
class ElmoGeoSampleRepository {
    static final class Problem extends RuntimeException {
        private final int status;private final String code;
        Problem(int status,String code){super(code,null,false,false);this.status=status;this.code=code;}
        int status(){return status;}String code(){return code;}
    }
    private static final String CATALOG="2026-12-23-v1",TRUST="STORED_GEO_SAMPLE_ONLY";
    private static final String SOURCE_COLUMNS="r.id,r.config_version_id,r.binding_sha256,r.expected_domain,r.status,v.normalized_sha256,v.recorded_at,r.provider_run_id,v.receipt::text";
    private static final String SOURCE_JOIN="""
       FROM s3_elmo_import r JOIN s3_elmo_result v ON (v.workspace_id,v.project_id,v.import_id)=(r.workspace_id,r.project_id,r.id)
       JOIN s3_elmo_event e ON (e.workspace_id,e.project_id,e.import_id,e.event,e.attempt)=(r.workspace_id,r.project_id,r.id,'COMPLETED',1)
       WHERE r.workspace_id=? AND r.project_id=? AND r.status='COMPLETED' AND r.attempt=1 AND v.attempt=1 AND r.source_version='v0.8.2'
         AND v.connector_id=r.connector_id AND v.binding_sha256=r.binding_sha256 AND NOT v.authorizes_metric_pass
         AND v.normalized_sha256=s6_geo_sha(jsonb_build_object('bindingSha256',v.binding_sha256,'receipt',v.receipt,'authorizesMetricPass',false)::text)
       """;
    private static final String PLAN_COLUMNS="id,owner_principal,config_version_id,catalog_version_id,connector_id,binding_sha256,provider_organization_id,provider_brand_id,provider_prompt_id,expected_domain,window_start,window_end,planned_at,expires_at,declarations::text,cells::text,preview_result::text,plan_sha256";
    private static final String SAMPLE_SUMMARY_COLUMNS="id,plan_id,owner_principal,plan_sha256,created_at,result_sha256,NULL::text";
    private static final String SAMPLE_COLUMNS="id,plan_id,owner_principal,plan_sha256,created_at,result_sha256,result::text";
    private record PlanRow(UUID id,String owner,Binding binding,Instant start,Instant end,Instant created,Instant expires,Declarations declarations,List<CellPlan> cells,JsonNode result,String sha){}
    private record SampleRow(UUID id,UUID planId,String owner,String planSha,Instant created,String sha,JsonNode result){}
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    ElmoGeoSampleRepository(JdbcTemplate db,ObjectMapper mapper,PlatformTransactionManager manager){
        this.db=db;json=mapper.copy().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);tx=new TransactionTemplate(manager);tx.setTimeout(10);
    }
    void requireOwner(UUID ws,UUID p,String actor){in(ws,()->{owner(ws,p,actor);return true;});}

    JsonNode candidates(UUID ws,UUID p,String actor,UUID afterId,int limit,CurrentBinding descriptor){
        if(limit<1||limit>100)throw bad(400,"INVALID_SELECTION");
        return in(ws,()->{
            owner(ws,p,actor);var out=json.createObjectNode();var items=out.putArray("items");var blockers=out.putArray("blockers");out.putNull("binding");out.putNull("nextAfterId");out.put("available",false);
            String blocker=blocker(ws,p,descriptor);if(blocker!=null){blockers.add(blocker);return out;}
            Binding binding=binding(ws,p,descriptor);
            out.set("binding",bindingProjection(binding));out.put("available",true);
            // Keyset only over exact current binding, never scans provider or guesses unknown cells.
            var rows=db.query("""
                SELECT r.id,v.normalized_sha256,r.provider_run_id,v.receipt->'observation'->>'observedAt',v.receipt->'sources'->2->>'fetchedAt',
                jsonb_build_object('model',v.receipt->'observation'->'model','provider',v.receipt->'observation'->'provider','country',v.receipt->'observation'->'country','webSearchEnabled',v.receipt->'observation'->'webSearchEnabled')::text,
                v.receipt->'observation'->>'answerState',coalesce(v.receipt->'observation'->>'answerState'='TEXT_RETAINED' AND (v.receipt->'observation'->>'answerChars')::int>0,false)
                """+SOURCE_JOIN+"""
                AND r.config_version_id=? AND r.connector_id=? AND r.binding_sha256=? AND r.provider_organization_id=? AND r.provider_brand_id=? AND r.provider_prompt_id=? AND r.expected_domain=?
                AND s6_geo_key_valid(jsonb_build_object('model',v.receipt->'observation'->'model','provider',v.receipt->'observation'->'provider','country',v.receipt->'observation'->'country','webSearchEnabled',v.receipt->'observation'->'webSearchEnabled'))
                AND (?::uuid IS NULL OR r.id>?::uuid) ORDER BY r.id LIMIT ?
                """,(r,n)->{
                try{
                    ObjectNode item=json.createObjectNode().put("importId",r.getObject(1,UUID.class).toString()).put("normalizedSha256",r.getString(2)).put("providerRunId",r.getObject(3,UUID.class).toString()).put("observedAt",r.getString(4)).put("fetchedAt",r.getString(5));
                    item.set("key",json.readTree(r.getString(6)));item.put("answerState",r.getString(7)).put("eligible",r.getBoolean(8));return item;
                }catch(Exception ex){throw bad(409,"SOURCE_STALE");}
            },ws,p,binding.configVersionId(),binding.connectorId(),binding.bindingRevision(),binding.providerOrganizationId(),binding.providerBrandId(),binding.providerPromptId(),binding.expectedDomain(),afterId,afterId,limit+1);
            for(var item:rows.stream().limit(limit).toList())items.add(item);
            if(rows.size()>limit)out.put("nextAfterId",rows.get(limit-1).get("importId").textValue());return out;
        });
    }
    JsonNode createPlan(UUID ws,UUID p,String actor,Selection selection,CurrentBinding descriptor){
        if(selection==null)throw bad(400,"INVALID_SELECTION");
        try{return in(ws,()->{
            owner(ws,p,actor);String block=blocker(ws,p,descriptor);if(block!=null)throw bad(409,block);
            Binding b=binding(ws,p,descriptor);
            if(!b.configVersionId().equals(selection.configVersionId())||!b.connectorId().equals(selection.connectorId())||!b.bindingRevision().equals(selection.bindingRevision()))throw bad(409,"PLAN_STALE");
            if(selection.windowStart()==null||selection.windowEnd()==null||selection.windowStart().getNano()%1000!=0||selection.windowEnd().getNano()%1000!=0)throw bad(400,"INVALID_SELECTION");
            if(count("SELECT count(*)::int FROM s6_geo_sample_plan WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw bad(409,"HISTORY_LIMIT");
            if(count("SELECT count(*)::int FROM s6_geo_sample_plan WHERE workspace_id=? AND project_id=? AND planned_at>=clock_timestamp()-interval '1 hour'",ws,p)>=20)throw bad(429,"RATE_LIMIT");
            Instant created=now();Plan pl=new Plan(b,selection.windowStart(),selection.windowEnd(),created,selection.declarations(),selection.cells());var result=ElmoLocalGeoSample.evaluate(pl,sources(pl));JsonNode j=json.valueToTree(result);
            UUID id=UUID.randomUUID();context(actor,descriptor);
            db.update("""
               INSERT INTO s6_geo_sample_plan(workspace_id,project_id,id,owner_principal,config_version_id,catalog_version_id,connector_id,binding_sha256,provider_organization_id,provider_brand_id,provider_prompt_id,expected_domain,window_start,window_end,planned_at,expires_at,declarations,cells,preview_result,plan_sha256)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?)
               """,ws,p,id,actor,b.configVersionId(),b.catalogVersionId(),b.connectorId(),b.bindingRevision(),b.providerOrganizationId(),b.providerBrandId(),b.providerPromptId(),b.expectedDomain(),utc(pl.windowStart()),utc(pl.windowEnd()),utc(pl.plannedAt()),utc(pl.plannedAt().plusSeconds(900)),encode(pl.declarations()),encode(pl.cells()),encode(j),"0".repeat(64));
            return planProjection(requiredPlan(ws,p,id));
        });}catch(IllegalArgumentException ex){throw bad(400,"INVALID_SELECTION");}catch(DataAccessException ex){throw bad(409,"SOURCE_STALE");}
    }
    JsonNode plan(UUID ws,UUID p,String actor,UUID planId){return in(ws,()->{owner(ws,p,actor);PlanRow pl=requiredPlan(ws,p,planId);if(!pl.owner.equals(actor))throw bad(404,"PLAN_NOT_FOUND");return planProjection(pl);});}
    JsonNode register(UUID ws,UUID p,String actor,UUID planId,String planSha,String idemKey,CurrentBinding descriptor){
        if(planId==null||planSha==null||!planSha.matches("[0-9a-f]{64}")||idemKey==null||!idemKey.matches("[A-Za-z0-9._:-]{16,128}"))throw bad(400,"INVALID_CONFIRMATION");
        try{return in(ws,()->{
            owner(ws,p,actor);
            // Historical exact same-actor replay precedes every current binding/config/catalog/expiry gate.
            var old=db.query("SELECT "+SAMPLE_SUMMARY_COLUMNS+" FROM s6_geo_sample WHERE workspace_id=? AND project_id=? AND idem_key=?",this::mapSample,ws,p,idemKey).stream().findFirst();
            if(old.isPresent()){
                SampleRow x=old.get();if(!x.owner.equals(actor)||!x.planId.equals(planId)||!x.planSha.equals(planSha))throw bad(409,"IDEMPOTENCY_CONFLICT");return summary(x,false);
            }
            PlanRow frozen=requiredPlan(ws,p,planId);
            if(!frozen.owner.equals(actor)||!frozen.sha.equals(planSha))throw bad(409,"PLAN_MISMATCH");
            if(!frozen.expires.isAfter(now()))throw bad(409,"PLAN_EXPIRED");
            String block=blocker(ws,p,descriptor);if(block!=null)throw bad(409,block);
            if(!frozen.binding.equals(binding(ws,p,descriptor)))throw bad(409,"PLAN_STALE");
            if(count("SELECT count(*)::int FROM s6_geo_sample WHERE workspace_id=? AND project_id=? AND plan_id=?",ws,p,planId)>0)throw bad(409,"PLAN_ALREADY_REGISTERED");
            if(count("SELECT count(*)::int FROM s6_geo_sample WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw bad(409,"HISTORY_LIMIT");
            if(count("SELECT count(*)::int FROM s6_geo_sample WHERE workspace_id=? AND project_id=? AND created_at>=clock_timestamp()-interval '1 hour'",ws,p)>=10)throw bad(429,"RATE_LIMIT");
            Plan pl=new Plan(frozen.binding,frozen.start,frozen.end,frozen.created,frozen.declarations,frozen.cells);
            JsonNode result=json.valueToTree(ElmoLocalGeoSample.evaluate(pl,sources(pl)));
            if(!result.equals(frozen.result))throw bad(409,"SOURCE_STALE");
            UUID id=UUID.randomUUID();context(actor,descriptor);
            db.update("INSERT INTO s6_geo_sample(workspace_id,project_id,id,plan_id,owner_principal,plan_sha256,idem_key,result,result_sha256) VALUES(?,?,?,?,?,?,?,?::jsonb,?)",ws,p,id,planId,actor,planSha,idemKey,encode(result),"0".repeat(64));
            return summary(requiredSample(ws,p,id),false);
        });}catch(IllegalArgumentException ex){throw bad(409,"SOURCE_STALE");}catch(DataAccessException ex){throw bad(409,"SOURCE_STALE");}
    }
    JsonNode history(UUID ws,UUID p,String actor){return in(ws,()->{member(ws,p,actor,false);var out=json.createObjectNode();out.put("total",count("SELECT count(*)::int FROM s6_geo_sample WHERE workspace_id=? AND project_id=?",ws,p));var items=out.putArray("items");for(var r:db.query("SELECT "+SAMPLE_SUMMARY_COLUMNS+" FROM s6_geo_sample WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id LIMIT 100",this::mapSample,ws,p))items.add(summary(r,false));return out;});}
    JsonNode detail(UUID ws,UUID p,String actor,UUID sampleId){return in(ws,()->{member(ws,p,actor,false);return summary(requiredSample(ws,p,sampleId),true);});}

    JsonNode compare(UUID ws,UUID p,String actor,UUID sampleId,ElmoGeoModelComparison.Selection selection){
        return in(ws,()->{
            member(ws,p,actor,false);
            final String raw;
            try{raw=db.queryForObject("SELECT s6u_geo_comparison_proof(?,?,?,?::jsonb)::text",String.class,ws,p,sampleId,selection.json().toString());}
            catch(DataAccessException e){
                for(Throwable x=e;x!=null;x=x.getCause())if(x instanceof SQLException sql){
                    String state=sql.getSQLState();
                    if("P0002".equals(state))throw bad(404,"GEO_SAMPLE_NOT_FOUND");
                    if("22023".equals(state))throw bad(400,"INVALID_GEO_COMPARISON_SELECTION");
                    if("XX000".equals(state))throw bad(500,"INVALID_STORED_GEO_COMPARISON_SOURCE");
                }
                throw bad(503,"SERVICE_UNAVAILABLE");
            }
            try{return ElmoGeoModelComparison.verify(ws,p,sampleId,selection,json.readTree(raw));}
            catch(Exception e){throw bad(500,"INVALID_STORED_GEO_COMPARISON_SOURCE");}
        });
    }

    private List<StoredSource> sources(Plan p){
        var b=p.binding();var ids=p.cells().stream().flatMap(c->c.selectedImportIds().stream()).toList();
        if(ids.isEmpty()||ids.size()>120)throw bad(400,"INVALID_SELECTION");
        var args=new ArrayList<Object>(List.of(b.workspaceId(),b.projectId()));args.addAll(ids);args.add(utc(p.plannedAt()));
        var all=db.query("SELECT "+SOURCE_COLUMNS+" "+SOURCE_JOIN+" AND r.id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+") AND r.finished_at<=?",this::mapSource,args.toArray());
        if(all.size()!=ids.size())throw bad(409,"SOURCE_STALE");return all;
    }
    private StoredSource mapSource(ResultSet r,int n)throws SQLException{
        try{return new StoredSource(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),r.getString(5),r.getString(6),time(r,7),r.getObject(8,UUID.class),json.readValue(r.getString(9),Receipt.class));}
        catch(Exception ex){throw bad(409,"SOURCE_STALE");}
    }
    private PlanRow requiredPlan(UUID ws,UUID p,UUID id){
        return db.query("SELECT "+PLAN_COLUMNS+" FROM s6_geo_sample_plan WHERE workspace_id=? AND project_id=? AND id=?",(r,n)->{
            try{
                var b=new Binding(ws,p,r.getObject(3,UUID.class),r.getString(4),r.getObject(5,UUID.class),r.getString(6),r.getString(7),r.getString(8),r.getObject(9,UUID.class),r.getString(10));
                return new PlanRow(r.getObject(1,UUID.class),r.getString(2),b,time(r,11),time(r,12),time(r,13),time(r,14),json.readValue(r.getString(15),Declarations.class),List.of(json.readValue(r.getString(16),CellPlan[].class)),json.readTree(r.getString(17)),r.getString(18));
            }catch(Exception ex){throw bad(409,"SOURCE_STALE");}
        },ws,p,id).stream().findFirst().orElseThrow(()->bad(404,"PLAN_NOT_FOUND"));
    }
    private SampleRow requiredSample(UUID ws,UUID p,UUID id){return db.query("SELECT "+SAMPLE_COLUMNS+" FROM s6_geo_sample WHERE workspace_id=? AND project_id=? AND id=?",this::mapSample,ws,p,id).stream().findFirst().orElseThrow(()->bad(404,"SAMPLE_NOT_FOUND"));}
    private SampleRow mapSample(ResultSet r,int n)throws SQLException{
        try{return new SampleRow(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),time(r,5),r.getString(6),r.getString(7)==null?null:json.readTree(r.getString(7)));}catch(Exception ex){throw bad(409,"SOURCE_STALE");}
    }
    private JsonNode planProjection(PlanRow p){
        ObjectNode out=base().put("planId",p.id.toString()).put("planSha256",p.sha).put("createdAt",p.created.toString()).put("expiresAt",p.expires.toString());
        var selection=out.putObject("selection").put("configVersionId",p.binding.configVersionId().toString()).put("connectorId",p.binding.connectorId().toString()).put("bindingRevision",p.binding.bindingRevision()).put("windowStart",p.start.toString()).put("windowEnd",p.end.toString());
        selection.set("declarations",json.valueToTree(p.declarations));selection.set("cells",json.valueToTree(p.cells));out.set("result",p.result);return out;
    }
    private ObjectNode base(){return json.createObjectNode().put("sourceTrust",TRUST).put("authorizesMetricPass",false);}
    private ObjectNode summary(SampleRow s,boolean detail){
        var out=base().put("sampleId",s.id.toString()).put("planId",s.planId.toString()).put("planSha256",s.planSha).put("createdAt",s.created.toString()).put("resultSha256",s.sha);
        if(detail)out.set("result",s.result);return out;
    }
    private ObjectNode bindingProjection(Binding b){return json.createObjectNode().put("workspaceId",b.workspaceId().toString()).put("projectId",b.projectId().toString()).put("configVersionId",b.configVersionId().toString()).put("catalogVersionId",b.catalogVersionId()).put("connectorId",b.connectorId().toString()).put("bindingRevision",b.bindingRevision()).put("providerOrganizationId",b.providerOrganizationId()).put("providerBrandId",b.providerBrandId()).put("providerPromptId",b.providerPromptId().toString()).put("expectedDomainSha256",db.queryForObject("SELECT s6_geo_sha(?)",String.class,b.expectedDomain()));}
    private String blocker(UUID ws,UUID p,CurrentBinding d){
        if(d==null)return "BINDING_UNAVAILABLE";
        UUID config=config(ws,p);if(config==null)return "CONFIG_UNAVAILABLE";
        String domain=db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,config);
        if(!Objects.equals(domain,d.expectedDomain()))return "CONFIG_DOMAIN_MISMATCH";
        if(count("SELECT count(*)::int FROM catalog_version WHERE version=?",CATALOG)!=1)return "CATALOG_UNAVAILABLE";
        return null;
    }
    private UUID config(UUID ws,UUID p){return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);}
    private Binding binding(UUID ws,UUID p,CurrentBinding d){return new Binding(ws,p,config(ws,p),CATALOG,d.connectorId(),d.bindingRevision(),d.providerOrganizationId(),d.providerBrandId(),d.providerPromptId(),d.expectedDomain());}
    private void context(String actor,CurrentBinding d){set("adops.geo_actor",actor);set("adops.geo_binding",json.createObjectNode().put("connectorId",d.connectorId().toString()).put("bindingRevision",d.bindingRevision()).put("providerOrganizationId",d.providerOrganizationId()).put("providerBrandId",d.providerBrandId()).put("providerPromptId",d.providerPromptId().toString()).put("expectedDomain",d.expectedDomain()).toString());}
    private void owner(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){
        var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);
        if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw bad(404,"PROJECT_NOT_FOUND");
        if(owner&&!roles.getFirst().equals("OWNER"))throw bad(403,"OWNER_REQUIRED");
    }
    private <T>T in(UUID ws,Supplier<T> work){
        if(ws==null)throw bad(400,"INVALID_SELECTION");if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("GEO sample repository owns short transactions");
        return Objects.requireNonNull(tx.execute(t->{set("adops.workspace_id",ws.toString());set("lock_timeout","3000ms");return work.get();}));
    }
    private void set(String key,String v){db.queryForObject("SELECT set_config(?,?,true)",String.class,key,v);}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return Objects.requireNonNull(db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class)).toInstant().truncatedTo(ChronoUnit.MICROS);}
    private String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw bad(400,"INVALID_SELECTION");}}
    private static Instant time(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private static OffsetDateTime utc(Instant i){return i.atOffset(ZoneOffset.UTC);}
    private static Problem bad(int status,String code){return new Problem(status,code);}
}
