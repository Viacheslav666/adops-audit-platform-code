package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import ru.adops.app.GscReadModels.*;

import javax.sql.DataSource;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Disposable PostgreSQL, two isolated fixture worker identities, no network dispatch. The
 * synthetic dispatch markers and bounded completion metadata exercise durable quota admission only. */
class GscReadQuotaPostgresTest {
    private static final String PW="fixture-quota-role-password",PROPERTY="sc-domain:example.com";
    private static final String PROPERTY_SHA=GscIndexSitemapsConnector.sha(PROPERTY),CLIENT="d".repeat(64),ACTOR="oidc:"+"a".repeat(64);
    private static final ObjectMapper JSON=new ObjectMapper();
    private PostgreSQLContainer<?> pg;private JdbcTemplate admin,owner,runtime;private PGSimpleDataSource runtimeSource;private TransactionTemplate tx;
    private final Map<UUID,byte[]> fixtureKeys=new HashMap<>();
    private String stage;private final Path scripts=Path.of("..","infra","staging");
    private record Project(UUID ws,UUID p,UUID config,UUID scope,String descriptor,String readDescriptor,List<String> urls,WorkerBinding workerBinding,JdbcTemplate workerDb,TransactionTemplate workerTx,GscReadRepository.Worker worker){}
    @BeforeEach void setup()throws Exception{
        assumeTrue(DockerClientFactory.instance().isDockerAvailable(),"Docker unavailable");
        pg=new PostgreSQLContainer<>("postgres:17.7-alpine").withDatabaseName("postgres");pg.start();
        var cluster=source(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword());admin=new JdbcTemplate(cluster);
        execute(cluster,read("bootstrap-roles.sql"));admin.execute("CREATE ROLE adops_gsc_fixture_worker_test2 NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION");admin.execute("CREATE DATABASE adops_staging OWNER adops_owner");
        stage=pg.getJdbcUrl().replaceFirst("/postgres(?:\\?.*)?$","/adops_staging");execute(source(stage,pg.getUsername(),pg.getPassword()),read("bootstrap-schema.sql"));
        admin.execute("GRANT CONNECT ON DATABASE adops_staging TO adops_gsc_fixture_worker_test2");
        admin.execute("ALTER ROLE adops_gsc_fixture_worker_test2 IN DATABASE adops_staging SET search_path = pg_catalog, public");
        admin.execute("ALTER ROLE adops_gsc_fixture_worker_test2 IN DATABASE adops_staging SET lock_timeout = '3s'");
        admin.execute("ALTER ROLE adops_gsc_fixture_worker_test2 IN DATABASE adops_staging SET idle_in_transaction_session_timeout = '15s'");
        admin.execute("ALTER ROLE adops_migrator PASSWORD '"+PW+"'");admin.execute("ALTER ROLE adops_runtime PASSWORD '"+PW+"'");
        StagingMigration.migrate(stage,PW,Path.of("..","catalog","rules.json").toAbsolutePath().normalize().toString());
        var migrator=source(stage,"adops_migrator",PW);
        execute(migrator,read("grants.sql"));
        // Test-only second fixed role: exact same reviewed ACL set, still NOLOGIN during grants reconciliation.
        execute(migrator,read("grants.sql").replace("adops_gsc_fixture_worker","adops_gsc_fixture_worker_test2"));
        owner=new JdbcTemplate(new AbstractDataSource(){
            @Override public Connection getConnection()throws SQLException{return setOwner(migrator.getConnection());}
            @Override public Connection getConnection(String u,String p)throws SQLException{return setOwner(migrator.getConnection(u,p));}
        });
        runtimeSource=source(stage,"adops_runtime",PW);runtime=new JdbcTemplate(runtimeSource);tx=new TransactionTemplate(new DataSourceTransactionManager(runtimeSource));
    }
    @AfterEach void stop(){fixtureKeys.values().forEach(k->Arrays.fill(k,(byte)0));if(pg!=null)pg.stop();}
    @Test void exactHundredthReservationIsSharedAndNeverRefunded()throws Exception{
        Project a=provision("adops_gsc_fixture_worker","b".repeat(64),"c".repeat(64),20);
        Project b=provision("adops_gsc_fixture_worker_test2","e".repeat(64),"f".repeat(64),1);
        assertEquals(0,b.workerTx.<Integer>execute(t->{b.workerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,a.ws.toString());return b.workerDb.queryForObject("SELECT count(*)::int FROM s1_project",Integer.class);}).intValue());
        assertEquals(0,a.workerTx.<Integer>execute(t->{a.workerDb.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,a.ws.toString());return a.workerDb.queryForObject("SELECT count(*)::int FROM s3_gsc_fixture_inspection_quota_slot",Integer.class);}).intValue());
        assertThrows(DataAccessException.class,()->runtime.queryForObject("SELECT count(*) FROM s3_gsc_fixture_inspection_quota_slot",Long.class));
        // Reserve 99 exact inspection calls over five deliberate owner jobs, with one pre-dial marker each.
        for(int batch=0;batch<4;batch++){
            Claim c=start(a,batch==0);if(batch==0){var oauth=new GscOAuthGrantRepository(runtime,new DataSourceTransactionManager(runtimeSource));var shortened=oauth.status(a.ws,a.p,ACTOR,a.descriptor).orElseThrow();assertTrue(shortened.expiresAt().isBefore(c.plan().grant().effectiveExpiresAt()));assertEquals(shortened.expiresAt(),new GscReadRepository(runtime,new DataSourceTransactionManager(runtimeSource)).current(a.ws,a.p,ACTOR,true).grant().effectiveExpiresAt());}for(int n=0;n<20;n++)completeInspection(a,c,n);a.worker.fail(c,"FAILED","INTERNAL_ERROR");
        }
        Claim left=start(a);for(int n=0;n<19;n++)completeInspection(a,left,n);
        Claim right=start(b);
        var ready=new CountDownLatch(2);var go=new CountDownLatch(1);
        boolean l,r;
        try(var ex=Executors.newFixedThreadPool(2)){
            var x=ex.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return reserveLast(a,left,19);});
            var y=ex.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));return reserveLast(b,right,0);});
            assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();l=x.get(15,TimeUnit.SECONDS);r=y.get(15,TimeUnit.SECONDS);
        }
        assertTrue(l^r,"exactly one tenant-bound role may reserve slot 100");
        // Neither reservation sends a physical call. Even cancellation before the marker cannot refund it.
        var api=new GscReadRepository(runtime,new DataSourceTransactionManager(runtimeSource));
        api.cancel(a.ws,a.p,ACTOR,left.jobId());api.cancel(b.ws,b.p,ACTOR,right.jobId());
        Claim retry=start(b);assertFalse(reserveLast(b,retry,0),"slot 101 rejected before dispatch, no refund");
        b.worker.fail(retry,"FAILED","QUOTA_LIMIT");
        assertEquals("ACTIVE",api.current(a.ws,a.p,ACTOR,true).grant().status());
        assertEquals("ACTIVE",api.current(b.ws,b.p,ACTOR,true).grant().status());
        // Owner-visible counters are local and do not reveal another tenant's consumption.
        var last=api.detail(b.ws,b.p,ACTOR,retry.jobId()).get("job");
        assertEquals(1,last.get("readReservedCount").intValue());assertEquals(1,last.get("readDispatchCount").intValue());
        assertEquals("QUOTA_LIMIT",last.get("reason").textValue());
    }
    private boolean reserveLast(Project p,Claim c,int inspection){
        try{p.worker.reserve(c,inspection+2,"INSPECT",c.plan().requests().get(inspection+1).get("requestSha256").textValue());return true;}
        catch(GscReadRepository.Problem e){assertEquals("QUOTA_LIMIT",e.code());return false;}
    }
    private void completeInspection(Project p,Claim c,int inspection){
        Intent i=p.worker.reserve(c,inspection+2,"INSPECT",c.plan().requests().get(inspection+1).get("requestSha256").textValue());
        p.worker.preDial(c,i);p.worker.completeRead(c,i,new ReadCompletion(200,2,GscIndexSitemapsConnector.sha("{}"),Instant.now(),"VALID",null));
    }
    private Claim start(Project p){return start(p,false);}
    private Claim start(Project p,boolean rotate){
        var api=new GscReadRepository(runtime,new DataSourceTransactionManager(runtimeSource));var cur=api.current(p.ws,p.p,ACTOR,true);
        var inspections=JSON.createArrayNode();var requests=JSON.createArrayNode();String base="https://www.googleapis.com/webmasters/v3/sites/sc-domain%3Aexample.com";int pos=1;
        requests.add(request(pos++,"PROPERTY","GET",base,"",null));List<String> selection=new ArrayList<>(List.of("gsc-index-sitemaps-v1:selection","inspect",String.valueOf(p.urls.size())));
        for(int idx=0;idx<p.urls.size();idx++){String u=p.urls.get(idx),h=GscIndexSitemapsConnector.sha(u);inspections.add(JSON.createObjectNode().put("scopeOrdinal",idx+1).put("urlSha256",h));
            requests.add(request(pos++,"INSPECT","POST","https://searchconsole.googleapis.com/v1/urlInspection/index:inspect","{\"inspectionUrl\":\""+u+"\",\"siteUrl\":\""+PROPERTY+"\",\"languageCode\":\"en-US\"}",h));selection.add(u);}
        requests.add(request(pos,"PROPERTY_RECHECK","GET",base,"",null));selection.addAll(List.of("list","false","detail","0"));List<String> inventory=new ArrayList<>(List.of("gsc-index-sitemaps-v1:inventory",String.valueOf(p.urls.size())));inventory.addAll(p.urls);
        var frozen=new FrozenPlan(p.ws,p.p,p.config,p.scope,cur.scopeSha256(),cur.grant(),"DOMAIN",p.readDescriptor,CLIENT,records(inventory),records(selection),inspections,JSON.createArrayNode(),false,requests);
        var plan=api.preview(ACTOR,frozen,PROPERTY);api.register(p.ws,p.p,ACTOR,UUID.fromString(plan.get("planId").textValue()),plan.get("planSha256").textValue(),UUID.randomUUID().toString(),p.readDescriptor,p.descriptor);
        Claim c=p.worker.claim(p.workerBinding,PROPERTY).orElseThrow();
        String refresh=records(List.of("gsc-s3j-fixture-refresh-v1",p.ws.toString(),p.p.toString(),c.jobId().toString(),c.leaseId().toString(),c.plan().grant().id().toString(),Long.toString(c.plan().grant().generation()),p.readDescriptor,Long.toString(c.secretVersion())));
        Intent i=p.worker.reserve(c,0,"REFRESH",refresh);assertEquals(c.secretVersion(),p.worker.secret(c,i).version());
        p.worker.preDial(c,i);
        if(rotate){
            var g=c.plan().grant();var gb=new GscOAuthSafety.Binding(p.ws,p.p,g.id(),p.config,p.scope,PROPERTY_SHA,p.descriptor);
            try(var tokens=GscOAuthSafety.parseTokenResponse(("{\"token_type\":\"Bearer\",\"scope\":\""+GscOAuthSafety.SCOPE+"\",\"access_token\":\"fixture-access-rotated\",\"refresh_token\":\"fixture-refresh-rotated\",\"expires_in\":3600}").getBytes(StandardCharsets.UTF_8),GscOAuthSafety.Exchange.NEW_GRANT,Instant.now())){
                var rotated=GscOAuthSafety.seal(new GscOAuthSafety.SecretContext(gb,GscOAuthSafety.Purpose.GRANT_REFRESH,"fixture-quota-key",c.secretVersion()+1),fixtureKeys.get(p.ws),tokens.refresh().orElseThrow());
                Instant now=Instant.now();p.worker.completeRefresh(c,i,new RefreshCompletion(200,150,now,"VALID_ROTATED",c.secretVersion(),c.secretVersion()+1,rotated,now.plus(Duration.ofMinutes(20))));
            }
        }else p.worker.completeRefresh(c,i,new RefreshCompletion(200,2,Instant.now(),"VALID_UNCHANGED",c.secretVersion(),c.secretVersion(),null,null));
        Intent j=p.worker.reserve(c,1,"PROPERTY",requests.get(0).get("requestSha256").textValue());
        p.worker.preDial(c,j);p.worker.completeRead(c,j,new ReadCompletion(200,2,GscIndexSitemapsConnector.sha("{}"),Instant.now(),"VALID","SITE_OWNER"));return c;
    }
    private Project provision(String role,String descriptor,String readDescriptor,int count)throws Exception{
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),config=UUID.randomUUID(),proof=UUID.randomUUID();
        var pre=read("preprovision.sql").replace(" :'workspace_id'"," '"+ws+"'").replace(" :'principal'"," '"+ACTOR+"'").replace(" :'role'"," 'OWNER'").replace(" :'workspace_name'"," 'Fixture quota'").replace("\\gset",";");
        execute(source(stage,"adops_migrator",PW),pre);
        in(ws,()->{runtime.update("INSERT INTO s1_project(workspace_id,id,name) VALUES(?,?,'Fixture quota')",ws,p);runtime.update("INSERT INTO s1_config(workspace_id,project_id,id,version,payload) VALUES(?,?,?,1,'{\"siteUrl\":\"https://example.com/\"}')",ws,p,config);runtime.update("UPDATE s1_project SET current_config_id=? WHERE workspace_id=? AND id=?",config,ws,p);return null;});
        var scopes=new DomainScopeRepository(runtime,JSON);var claim=in(ws,()->scopes.createClaim(ws,p,ACTOR,"example.com"));
        in(ws,()->{runtime.update("INSERT INTO s2_domain_proof(workspace_id,project_id,claim_id,id,valid_until,evidence_sha256) VALUES(?,?,?,?,clock_timestamp()+interval '1 hour',?)",ws,p,claim.id(),proof,"a".repeat(64));return null;});
        var urls=new ArrayList<String>();var targets=new ArrayList<DomainScopeRepository.Target>();
        for(int i=0;i<count;i++){String u=String.format(Locale.ROOT,"https://example.com/p%02d",i);urls.add(u);targets.add(new DomainScopeRepository.Target(u,claim.id(),null));}
        UUID scope=in(ws,()->scopes.createScope(ws,p,ACTOR,targets)).id();
        var oauth=new GscOAuthGrantRepository(runtime,new DataSourceTransactionManager(runtimeSource));UUID grant=UUID.randomUUID();byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);fixtureKeys.put(ws,key.clone());String keyId="fixture-quota-key";
        try{
            var ab=new GscOAuthSafety.Binding(ws,p,UUID.randomUUID(),config,scope,PROPERTY_SHA,descriptor);var gb=new GscOAuthSafety.Binding(ws,p,grant,config,scope,PROPERTY_SHA,descriptor);
            try(var issued=GscOAuthSafety.issue(new GscOAuthSafety.StateBinding(ab,ACTOR,"a".repeat(64)),Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS))){
                var verifier=GscOAuthSafety.seal(new GscOAuthSafety.SecretContext(ab,GscOAuthSafety.Purpose.ATTEMPT_PKCE,keyId,1),key,issued.verifier());
                var pending=oauth.issue(issued.pending(),keyId,verifier);assertTrue(oauth.reserve(pending,keyId).isPresent());
                try(var tokens=GscOAuthSafety.parseTokenResponse(("{\"token_type\":\"Bearer\",\"scope\":\""+GscOAuthSafety.SCOPE+"\",\"access_token\":\"fixture-access\",\"refresh_token\":\"fixture-refresh\",\"expires_in\":3600}").getBytes(StandardCharsets.UTF_8),GscOAuthSafety.Exchange.NEW_GRANT,Instant.now())){
                    var refresh=GscOAuthSafety.seal(new GscOAuthSafety.SecretContext(gb,GscOAuthSafety.Purpose.GRANT_REFRESH,keyId,1),key,tokens.refresh().orElseThrow());
                    var now=Instant.now();assertTrue(oauth.finish(pending,grant,"SITE_OWNER",now,now.plus(Duration.ofHours(1)),keyId,refresh));
                }
            }
        }finally{Arrays.fill(key,(byte)0);}
        owner.update("INSERT INTO s3_gsc_fixture_worker_binding(role_name,workspace_id,project_id,read_descriptor_sha256,grant_descriptor_sha256,property_sha256,client_sha256) VALUES(?,?,?,?,?,?,?)",role,ws,p,readDescriptor,descriptor,PROPERTY_SHA,CLIENT);
        assertTrue(Set.of("adops_gsc_fixture_worker","adops_gsc_fixture_worker_test2").contains(role));admin.execute("ALTER ROLE "+role+" LOGIN PASSWORD '"+PW+"'");
        var ds=source(stage,role,PW);var workerDb=new JdbcTemplate(ds);var tm=new DataSourceTransactionManager(ds);var worker=GscReadRepository.worker(workerDb,tm);var wb=new WorkerBinding(ws,p,readDescriptor,descriptor,PROPERTY_SHA,CLIENT);worker.verify(wb);
        return new Project(ws,p,config,scope,descriptor,readDescriptor,List.copyOf(urls),wb,workerDb,new TransactionTemplate(tm),worker);
    }
    private <T>T in(UUID ws,java.util.function.Supplier<T> action){return tx.execute(t->{runtime.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return action.get();});}
    private static ObjectNode request(int pos,String endpoint,String method,String uri,String body,String selected){
        var o=JSON.createObjectNode().put("position",pos).put("endpoint",endpoint).put("method",method).put("requestSha256",GscIndexSitemapsConnector.sha(method+"\n"+uri+"\n"+GscIndexSitemapsConnector.sha(body)));
        if(selected==null)o.putNull("selectedUrlSha256");else o.put("selectedUrlSha256",selected);return o;
    }
    private static String records(List<String> values){try{var d=MessageDigest.getInstance("SHA-256");for(String x:values){byte[] b=x.getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(b.length).array());d.update(b);}return HexFormat.of().formatHex(d.digest());}catch(java.security.NoSuchAlgorithmException e){throw new AssertionError();}}
    private String read(String name)throws Exception{return Files.readString(scripts.resolve(name)).replaceAll("(?m)^\\\\set[^\n]*\n","");}
    private static PGSimpleDataSource source(String url,String u,String pw){var ds=new PGSimpleDataSource();ds.setURL(url);ds.setUser(u);ds.setPassword(pw);return ds;}
    private static void execute(DataSource ds,String sql)throws SQLException{try(Connection c=ds.getConnection();Statement s=c.createStatement()){s.execute(sql);}}
    private static Connection setOwner(Connection c)throws SQLException{try(Statement s=c.createStatement()){s.execute("SET ROLE adops_owner");return c;}catch(SQLException e){c.close();throw e;}}
}
