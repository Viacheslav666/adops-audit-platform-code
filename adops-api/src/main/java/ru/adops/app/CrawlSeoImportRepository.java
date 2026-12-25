package ru.adops.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.net.URI;

/** Internal, admin-bound read-existing import queue. Does not perform any network I/O. */
@Repository
class CrawlSeoImportRepository {
    record ImportRun(UUID id,UUID workspaceId,UUID projectId,UUID connectorId,String bindingSha256,UUID configVersionId,String siteId,String expectedDomain,String crawlId,String sourceVersion,int requestedLimit,String status,String reason,String createdBy,Instant createdAt,Instant startedAt,Instant finishedAt,long attempt,Instant leaseUntil,String requestSha256){}
    record Claim(UUID workspaceId,UUID projectId,UUID importId,UUID connectorId,String bindingSha256,UUID configVersionId,String siteId,String expectedDomain,String crawlId,long attempt,Instant leaseUntil){}
    record Admission(boolean allowed,boolean newlyIssued,String reason,UUID intentId){}
    record Result(UUID workspaceId,UUID projectId,UUID importId,UUID connectorId,String sourceVersion,String normalizerRevision,String siteId,String crawlId,Instant fetchedAt,Instant crawlStartedAt,Instant crawlFinishedAt,long pagesFound,long providerIssuesFound,Integer healthScore,long visibleTotal,Map<Severity,Long> bySeverity,long noindexPages,NoindexWarning noindexWarning,int requestedLimit,Coverage coverage,List<Issue> issues,String rawResponseSha256,int rawResponseBytes,String normalizedSha256,Instant recordedAt){
        Result{bySeverity=Map.copyOf(bySeverity);issues=List.copyOf(issues);}boolean authorizesMetricPass(){return false;}
    }
    record Snapshot(ImportRun run,Result result){}
    record History(List<Snapshot> items,int total){History{items=List.copyOf(items);}}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String RUN="id,workspace_id,project_id,connector_id,binding_sha256,config_version_id,site_id,expected_domain,crawl_id,source_version,requested_limit,status,reason,created_by,created_at,started_at,finished_at,attempt,lease_until,request_sha256";
    private static final String RESULT="workspace_id,project_id,import_id,connector_id,source_version,normalizer_revision,site_id,crawl_id,fetched_at,crawl_started_at,crawl_finished_at,pages_found,provider_issues_found,health_score,visible_total,by_severity::text,noindex_pages,noindex_warning::text,requested_limit,coverage,issues::text,raw_response_sha256,raw_response_bytes,normalized_sha256,recorded_at";
    private static final Set<String> FAILURES;
    static {var s=new HashSet<String>();for(var r:Reason.values())s.add(r.name());s.addAll(List.of("INTERNAL_ERROR","BINDING_STALE","CONFIG_STALE","OWNER_REVOKED","LEASE_EXPIRED"));FAILURES=Set.copyOf(s);}
    private final JdbcTemplate db;private final ObjectMapper json;private final TransactionTemplate tx;
    CrawlSeoImportRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this.db=db;this.json=json;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    ImportRun create(Binding b,String hash,String actor,String crawlId,String key,UUID expectedConfigId,String expectedSiteId,String expectedDomain,String expectedBindingRevision){
        validBinding(b,hash);validRequest(crawlId,key);validExpected(expectedConfigId,expectedSiteId,expectedDomain,expectedBindingRevision);return in(b.workspaceId(),hash,()->{
            UUID ws=b.workspaceId(),p=b.projectId();ownerLock(ws,p,actor);
            var old=byKey(ws,p,key);if(old.isPresent()){
                ImportRun r=old.get();if(!expectedMatches(r,b.connectorId(),crawlId,actor,expectedConfigId,expectedSiteId,expectedDomain,expectedBindingRevision))throw problem(409,"IDEMPOTENCY_CONFLICT");return r;
            }
            UUID config=db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);
            if(config==null||!config.equals(expectedConfigId)||!b.siteId().equals(expectedSiteId)||!b.expectedDomain().equals(expectedDomain)||!hash.equals(expectedBindingRevision))throw problem(409,"IMPORT_PREVIEW_STALE");
            String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,config);
            try{if(site==null||!b.expectedDomain().equals(URI.create(site).getHost()))throw problem(409,"CONFIG_DOMAIN_MISMATCH");}catch(IllegalArgumentException ex){throw problem(409,"CONFIG_DOMAIN_MISMATCH");}
            if(count("SELECT count(*)::int FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND status IN ('QUEUED','RUNNING')",ws,p)>0)throw problem(409,"IMPORT_ALREADY_ACTIVE");
            if(count("SELECT count(*)::int FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw problem(409,"IMPORT_HISTORY_LIMIT");
            if(count("SELECT count(*)::int FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND created_at>clock_timestamp()-interval '1 hour'",ws,p)>=10)throw problem(429,"IMPORT_RATE_LIMIT");
            return Objects.requireNonNull(db.queryForObject("""
              INSERT INTO s3_crawlseo_import(workspace_id,project_id,id,connector_id,binding_sha256,config_version_id,site_id,expected_domain,crawl_id,created_by,idem_key,request_sha256,status,attempt)
              VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'QUEUED',0) RETURNING
              """+RUN,this::mapRun,ws,p,UUID.randomUUID(),b.connectorId(),hash,config,b.siteId(),b.expectedDomain(),crawlId,actor,key,"0".repeat(64)));
        });
    }
    Optional<ImportRun> replay(UUID ws,UUID p,String actor,UUID connectorId,String crawlId,String key,UUID expectedConfigId,String expectedSiteId,String expectedDomain,String expectedBindingRevision){
        validRequest(crawlId,key);validExpected(expectedConfigId,expectedSiteId,expectedDomain,expectedBindingRevision);Objects.requireNonNull(connectorId);return in(ws,null,()->{member(ws,p,actor,true);var old=byKey(ws,p,key);if(old.isPresent()&&!expectedMatches(old.get(),connectorId,crawlId,actor,expectedConfigId,expectedSiteId,expectedDomain,expectedBindingRevision))throw problem(409,"IDEMPOTENCY_CONFLICT");return old;});
    }
    private static boolean expectedMatches(ImportRun r,UUID connectorId,String crawlId,String actor,UUID configId,String siteId,String domain,String revision){return r.connectorId().equals(connectorId)&&r.crawlId().equals(crawlId)&&r.createdBy().equals(actor)&&r.configVersionId().equals(configId)&&r.siteId().equals(siteId)&&r.expectedDomain().equals(domain)&&r.bindingSha256().equals(revision);}
    private static void validExpected(UUID configId,String siteId,String domain,String revision){if(configId==null||siteId==null||!siteId.matches("[A-Za-z0-9_-]{1,128}")||domain==null||domain.length()>253||revision==null||!revision.matches("[0-9a-f]{64}"))throw problem(400,"INVALID_IMPORT_PREVIEW");}
    Optional<Claim> claim(Binding b,String hash){
        validBinding(b,hash);return in(b.workspaceId(),hash,()->{
            UUID ws=b.workspaceId(),p=b.projectId();db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);
            var rows=db.query("SELECT "+RUN+" FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND connector_id=? AND status IN ('QUEUED','RUNNING') FOR UPDATE",this::mapRun,ws,p,b.connectorId());
            if(rows.isEmpty())return Optional.empty();ImportRun r=rows.getFirst();String stale=stale(r,b,hash);
            if(stale!=null){markFailed(r,stale);return Optional.empty();}
            if(r.status().equals("RUNNING")){
                if(!r.leaseUntil().isAfter(now()))markFailed(r,"LEASE_EXPIRED");return Optional.empty();
            }
            ImportRun claimed=Objects.requireNonNull(db.queryForObject("UPDATE s3_crawlseo_import SET status='RUNNING' WHERE workspace_id=? AND id=? RETURNING "+RUN,this::mapRun,ws,r.id()));
            return Optional.of(new Claim(ws,p,claimed.id(),claimed.connectorId(),claimed.bindingSha256(),claimed.configVersionId(),claimed.siteId(),claimed.expectedDomain(),claimed.crawlId(),claimed.attempt(),claimed.leaseUntil()));
        });
    }
    Admission reserveRead(Claim c,Binding b,String hash){
        if(!matches(c,b,hash))return deny("BINDING_STALE");
        try{return in(c.workspaceId(),hash,()->{
            ImportRun r=fence(c);if(!requestMatches(r,b,c.crawlId(),r.createdBy())||!r.bindingSha256().equals(hash))return deny("BINDING_STALE");
            var prior=db.queryForList("SELECT id FROM s3_crawlseo_intent WHERE workspace_id=? AND import_id=?",UUID.class,c.workspaceId(),c.importId());
            if(!prior.isEmpty())return new Admission(false,false,"REPLAY_NOT_DISPATCHABLE",prior.getFirst());
            UUID id=UUID.randomUUID();db.update("""
                INSERT INTO s3_crawlseo_intent(workspace_id,project_id,import_id,id,attempt,connector_id,binding_sha256,request_sha256,endpoint_path)
                VALUES(?,?,?,?,?,?,?,?,?)
                """,c.workspaceId(),c.projectId(),c.importId(),id,c.attempt(),c.connectorId(),hash,r.requestSha256(),path(c.siteId(),c.crawlId()));return new Admission(true,true,"ACCEPTED",id);
        });}catch(DataAccessException e){return deny("ADMISSION_BLOCKED");}
    }
    boolean complete(Claim c,UUID intentId,Binding b,String hash,Receipt receipt){
        if(!matches(c,b,hash)||intentId==null||!receiptMatches(c,b,receipt))return false;
        try{return in(c.workspaceId(),hash,()->{
            ImportRun r=fence(c);if(!requestMatches(r,b,c.crawlId(),r.createdBy())||!r.bindingSha256().equals(hash))return false;
            if(count("SELECT count(*)::int FROM s3_crawlseo_intent WHERE workspace_id=? AND project_id=? AND import_id=? AND id=? AND attempt=?",c.workspaceId(),c.projectId(),c.importId(),intentId,c.attempt())!=1)return false;
            db.update("""
               INSERT INTO s3_crawlseo_result(workspace_id,project_id,import_id,intent_id,attempt,connector_id,binding_sha256,site_id,crawl_id,source_version,normalizer_revision,fetched_at,crawl_started_at,crawl_finished_at,pages_found,provider_issues_found,health_score,visible_total,by_severity,noindex_pages,noindex_warning,requested_limit,coverage,issues,raw_response_sha256,raw_response_bytes,normalized_sha256)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?::jsonb,?,?,?::jsonb,?,?,?)
               """,c.workspaceId(),c.projectId(),c.importId(),intentId,c.attempt(),c.connectorId(),hash,receipt.siteId(),receipt.crawlId(),receipt.sourceVersion(),receipt.revision(),utc(receipt.fetchedAt()),utc(receipt.crawlStartedAt()),utc(receipt.crawlFinishedAt()),receipt.pagesFound(),receipt.providerIssuesFound(),receipt.healthScore(),receipt.visibleTotal(),encode(receipt.bySeverity()),receipt.noindexPages(),receipt.noindexWarning()==null?null:encode(receipt.noindexWarning()),receipt.requestedLimit(),receipt.coverage().name(),encode(receipt.issues()),receipt.rawResponseSha256(),receipt.rawResponseBytes(),"0".repeat(64));
            db.update("UPDATE s3_crawlseo_import SET status='COMPLETED' WHERE workspace_id=? AND id=?",c.workspaceId(),c.importId());return true;
        });}catch(DataAccessException|IllegalArgumentException e){return false;}
    }
    boolean fail(Claim c,String reason){
        if(c==null||!FAILURES.contains(reason)||reason.equals("BINDING_STALE"))return false;
        try{return in(c.workspaceId(),null,()->{
            db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,c.workspaceId(),c.projectId());ImportRun r=locked(c.workspaceId(),c.projectId(),c.importId());
            if(r==null||!claimMatches(c,r)||!r.status().equals("RUNNING"))return false;
            if(!r.leaseUntil().isAfter(now()))markFailed(r,"LEASE_EXPIRED");else markFailed(r,reason);return true;
        });}catch(DataAccessException e){return false;}
    }
    ImportRun cancel(UUID ws,UUID p,UUID id,String actor){return in(ws,null,()->{ownerLock(ws,p,actor);db.queryForObject("SELECT set_config('adops.crawlseo_actor',?,true)",String.class,actor);ImportRun r=locked(ws,p,id);if(r==null)throw problem(404,"IMPORT_NOT_FOUND");if(!List.of("QUEUED","RUNNING").contains(r.status()))return r;db.update("UPDATE s3_crawlseo_import SET status='CANCELLED' WHERE workspace_id=? AND id=?",ws,id);return Objects.requireNonNull(locked(ws,p,id));});}
    Optional<Snapshot> get(UUID ws,UUID p,UUID id,String actor){return in(ws,null,()->{member(ws,p,actor,false);db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);var rows=db.query("SELECT "+RUN+" FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND id=?",this::mapRun,ws,p,id);return rows.stream().findFirst().map(this::snapshot);});}
    List<Snapshot> list(UUID ws,UUID p,String actor){return listWithTotal(ws,p,actor).items();}
    History listWithTotal(UUID ws,UUID p,String actor){return in(ws,null,()->{member(ws,p,actor,false);db.queryForObject("SELECT s2_lock_project(?,?,NULL,false)",Object.class,ws,p);int total=count("SELECT count(*)::int FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=?",ws,p);var items=db.query("SELECT "+RUN+" FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id LIMIT 100",this::mapRun,ws,p).stream().map(this::snapshot).toList();return new History(items,total);});}
    private Snapshot snapshot(ImportRun r){var result=db.query("SELECT "+RESULT+" FROM s3_crawlseo_result WHERE workspace_id=? AND project_id=? AND import_id=?",this::mapResult,r.workspaceId(),r.projectId(),r.id()).stream().findFirst().orElse(null);return new Snapshot(r,result);}
    private String stale(ImportRun r,Binding b,String hash){if(!requestMatches(r,b,r.crawlId(),r.createdBy())||!r.bindingSha256().equals(hash))return "BINDING_STALE";if(count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=? AND role='OWNER'",r.workspaceId(),r.createdBy())!=1)return "OWNER_REVOKED";if(count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=? AND current_config_id=?",r.workspaceId(),r.projectId(),r.configVersionId())!=1)return "CONFIG_STALE";return null;}
    private void markFailed(ImportRun r,String reason){db.update("UPDATE s3_crawlseo_import SET status='FAILED',reason=? WHERE workspace_id=? AND id=?",reason,r.workspaceId(),r.id());}
    private ImportRun fence(Claim c){db.queryForObject("SELECT s3_crawlseo_claim(?,?,?,?)",Object.class,c.workspaceId(),c.projectId(),c.importId(),c.attempt());ImportRun r=locked(c.workspaceId(),c.projectId(),c.importId());if(r==null||!claimMatches(c,r))throw new IllegalArgumentException("Import claim mismatch");return r;}
    private static boolean claimMatches(Claim c,ImportRun r){return Objects.equals(c.workspaceId(),r.workspaceId())&&Objects.equals(c.projectId(),r.projectId())&&Objects.equals(c.importId(),r.id())&&Objects.equals(c.connectorId(),r.connectorId())&&Objects.equals(c.bindingSha256(),r.bindingSha256())&&Objects.equals(c.configVersionId(),r.configVersionId())&&Objects.equals(c.siteId(),r.siteId())&&Objects.equals(c.expectedDomain(),r.expectedDomain())&&Objects.equals(c.crawlId(),r.crawlId())&&c.attempt()==r.attempt()&&Objects.equals(c.leaseUntil(),r.leaseUntil());}
    private static boolean requestMatches(ImportRun r,Binding b,String crawl,String actor){return r.workspaceId().equals(b.workspaceId())&&r.projectId().equals(b.projectId())&&r.connectorId().equals(b.connectorId())&&r.siteId().equals(b.siteId())&&r.expectedDomain().equals(b.expectedDomain())&&r.sourceVersion().equals(b.sourceVersion())&&r.crawlId().equals(crawl)&&r.createdBy().equals(actor);}
    private static boolean matches(Claim c,Binding b,String hash){return c!=null&&b!=null&&hash!=null&&hash.matches("[0-9a-f]{64}")&&c.workspaceId().equals(b.workspaceId())&&c.projectId().equals(b.projectId())&&c.connectorId().equals(b.connectorId())&&c.bindingSha256().equals(hash)&&c.siteId().equals(b.siteId())&&c.expectedDomain().equals(b.expectedDomain())&&CrawlSeoConnector.VERSION.equals(b.sourceVersion())&&c.attempt()==1;}
    private static boolean receiptMatches(Claim c,Binding b,Receipt r){if(r==null||r.fetchedAt()==null||r.crawlStartedAt()==null||r.crawlFinishedAt()==null||r.coverage()==null||r.rawResponseSha256()==null)return false;URI expected=b.origin().resolve(path(c.siteId(),c.crawlId()));return c.workspaceId().equals(r.workspaceId())&&c.projectId().equals(r.projectId())&&c.connectorId().equals(r.connectorId())&&c.importId().equals(r.runId())&&CrawlSeoConnector.VERSION.equals(r.sourceVersion())&&CrawlSeoConnector.REVISION.equals(r.revision())&&c.siteId().equals(r.siteId())&&c.crawlId().equals(r.crawlId())&&expected.equals(r.sourceUri())&&r.requestedLimit()==500&&!r.authorizesMetricPass()&&r.rawResponseSha256().matches("[0-9a-f]{64}")&&r.rawResponseBytes()>0&&r.rawResponseBytes()<=CrawlSeoConnector.MAX_BYTES&&r.issues().size()<=500;}
    private static String path(String site,String crawl){return "/api/v1/sites/"+site+"/crawls/"+crawl+"/issues?limit=500";}
    private Optional<ImportRun> byKey(UUID ws,UUID p,String key){return db.query("SELECT "+RUN+" FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND idem_key=?",this::mapRun,ws,p,key).stream().findFirst();}
    private ImportRun locked(UUID ws,UUID p,UUID id){return db.query("SELECT "+RUN+" FROM s3_crawlseo_import WHERE workspace_id=? AND project_id=? AND id=? FOR UPDATE",this::mapRun,ws,p,id).stream().findFirst().orElse(null);}
    private ImportRun mapRun(ResultSet r,int n)throws SQLException{return new ImportRun(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getObject(6,UUID.class),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getInt(11),r.getString(12),r.getString(13),r.getString(14),time(r,15),time(r,16),time(r,17),r.getLong(18),time(r,19),r.getString(20));}
    private Result mapResult(ResultSet r,int n)throws SQLException{return new Result(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getString(6),r.getString(7),r.getString(8),time(r,9),time(r,10),time(r,11),r.getLong(12),r.getLong(13),r.getObject(14,Integer.class),r.getLong(15),decode(r.getString(16),new TypeReference<Map<Severity,Long>>(){}),r.getLong(17),r.getString(18)==null?null:decode(r.getString(18),new TypeReference<NoindexWarning>(){}),r.getInt(19),Coverage.valueOf(r.getString(20)),decode(r.getString(21),new TypeReference<List<Issue>>(){}),r.getString(22),r.getInt(23),r.getString(24),time(r,25));}
    private <T>T decode(String source,TypeReference<T> type){try{return json.readValue(source,type);}catch(Exception e){throw new IllegalStateException("Stored normalized receipt invalid",e);}}
    private String encode(Object o){try{return json.writeValueAsString(o);}catch(Exception e){throw new IllegalArgumentException("Receipt normalization failed",e);}}
    private void ownerLock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,ws,actor);if(roles.isEmpty()||count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)==0)throw problem(404,"PROJECT_NOT_FOUND");if(owner&&!roles.getFirst().equals("OWNER"))throw problem(403,"OWNER_REQUIRED");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private <T>T in(UUID ws,String hash,Supplier<T> operation){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("CrawlSEO repository owns short transactions");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);if(hash!=null){db.queryForObject("SELECT set_config('adops.crawlseo_enabled','on',true)",String.class);db.queryForObject("SELECT set_config('adops.crawlseo_binding_sha256',?,true)",String.class,hash);}return operation.get();}));}
    private static void validBinding(Binding b,String hash){if(b==null||hash==null||!hash.matches("[0-9a-f]{64}"))throw problem(400,"INVALID_BINDING");}
    private static void validRequest(String crawl,String key){if(crawl==null||!crawl.matches("[A-Za-z0-9_-]{1,128}")||crawl.equalsIgnoreCase("latest")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw problem(400,"INVALID_IMPORT_REQUEST");}
    private static Instant time(ResultSet r,int i)throws SQLException{var t=r.getObject(i,OffsetDateTime.class);return t==null?null:t.toInstant();}
    private static OffsetDateTime utc(Instant i){return i.atOffset(ZoneOffset.UTC);}
    private static Problem problem(int status,String code){return new Problem(status,code);}
    private static Admission deny(String reason){return new Admission(false,false,reason,null);}
}
