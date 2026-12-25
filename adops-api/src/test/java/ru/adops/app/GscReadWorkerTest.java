package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.gsc.*;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Endpoint;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.Response;
import ru.adops.app.connector.gsc.GscOAuthSafety.*;
import java.util.*;
import java.time.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static ru.adops.app.GscReadModels.*;

class GscReadWorkerTest {
    private static final Instant NOW=Instant.parse("2026-12-24T05:30:00Z");
    private static final String PROPERTY="sc-domain:example.com",ACTOR="oidc:"+"a".repeat(64),SCOPE="b".repeat(64),DESC="c".repeat(64),READ="d".repeat(64),CLIENT="e".repeat(64);
    private static byte[] bytes(String x){return x.getBytes(StandardCharsets.UTF_8);}
    private static String token(String refresh,String scope,int seconds){
        return "{\"token_type\":\"Bearer\",\"scope\":\""+scope+"\",\"access_token\":\"fixture-access\",\"expires_in\":"+seconds+
            (refresh==null?"":",\"refresh_token\":\""+refresh+"\"")+"}";
    }
    private static String property(String permission){return "{\"siteUrl\":\""+PROPERTY+"\",\"permissionLevel\":\""+permission+"\"}";}
    private static final class Fixture {
        final UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),cfg=UUID.randomUUID(),scope=UUID.randomUUID(),grant=UUID.randomUUID(),job=UUID.randomUUID(),lease=UUID.randomUUID();
        final GscReadFixtureGate gate=mock(GscReadFixtureGate.class);final GscReadRepository.Worker db=mock(GscReadRepository.Worker.class);
        final GscIndexSitemapsFixtureProvider provider=mock(GscIndexSitemapsFixtureProvider.class);final GscIndexSitemapsFixtureProvider.Session session=mock(GscIndexSitemapsFixtureProvider.Session.class);
        final List<String> scopeUrls=List.of("https://example.com/");final List<String> trace=new ArrayList<>();
        final List<RefreshCompletion> refreshes=new ArrayList<>();final List<ReadCompletion> reads=new ArrayList<>();
        final GscReadFixtureGate.Ready ready;final Claim claim;final WorkerBinding bound;
        String terminal=null,reason=null;com.fasterxml.jackson.databind.JsonNode receipt;
        Fixture(){
            String propertySha=GscIndexSitemapsConnector.sha(PROPERTY);
            var config=new GscOAuthFixtureGate.Configuration(ws,p,cfg,scope,"example.com",PROPERTY,propertySha,"DOMAIN","fixture-key",
                URI.create("https://127.0.0.1:19090/fixture/authorize"),URI.create("http://127.0.0.1:19091/oauth/gsc/callback"),"fixture-gsc");
            ready=new GscReadFixtureGate.Ready(config,SCOPE,DESC,READ,CLIENT);
            Grant grantRecord=new Grant(grant,1L,ACTOR,cfg,scope,propertySha,DESC,"SITE_OWNER",NOW.minusSeconds(30),NOW.plusSeconds(3600),"ACTIVE");
            var current=new Current(cfg,scope,SCOPE,"example.com",scopeUrls,true,grantRecord);
            FrozenPlan plan=GscReadService.freeze(ws,p,current,ready,new GscReadService.Selection(cfg,scope,SCOPE,grant,1,propertySha,DESC,READ,List.of(1),false,List.of()));
            claim=new Claim(ws,p,job,lease,NOW,NOW.plusSeconds(120),plan,scopeUrls,null,1L);
            bound=new WorkerBinding(ws,p,READ,DESC,propertySha,CLIENT);
            when(gate.workerConfig(bound)).thenReturn(config);when(gate.ready(ws,p,cfg,scope,SCOPE,"example.com",scopeUrls)).thenReturn(Optional.of(ready));
            when(gate.provider()).thenReturn(provider);when(provider.open(any(),anyList())).thenReturn(session);when(db.claim(bound,PROPERTY)).thenReturn(Optional.of(claim));
            when(db.active(claim)).thenReturn(true);
            byte[] key=new byte[32];Arrays.fill(key,(byte)7);when(gate.encryptionKey()).thenAnswer(x->key.clone());
            try(var t=GscOAuthSafety.parseTokenResponse(bytes(token("fixture-initial-refresh",GscOAuthSafety.SCOPE,180)),Exchange.NEW_GRANT,NOW)){
                var binding=new GscOAuthSafety.Binding(ws,p,grant,cfg,scope,propertySha,DESC);
                var envelope=GscOAuthSafety.seal(new SecretContext(binding,Purpose.GRANT_REFRESH,"fixture-key",1),key,t.refresh().orElseThrow());
                when(db.secret(eq(claim),any(Intent.class))).thenReturn(new RefreshSecret("fixture-key",1,envelope));
            }
            when(db.reserve(eq(claim),anyInt(),anyString(),anyString())).thenAnswer(x->{int i=x.getArgument(1);trace.add("reserve:"+i);return new Intent(UUID.randomUUID(),i);});
            doAnswer(x->{Intent i=x.getArgument(1);trace.add("dial:"+i.position());return null;}).when(db).preDial(eq(claim),any());
            doAnswer(x->{RefreshCompletion c=x.getArgument(2);refreshes.add(c);trace.add("refresh:"+c.outcome());return null;}).when(db).completeRefresh(eq(claim),any(),any());
            doAnswer(x->{Intent i=x.getArgument(1);ReadCompletion c=x.getArgument(2);reads.add(c);trace.add("read:"+i.position()+":"+c.outcome());return null;}).when(db).completeRead(eq(claim),any(),any());
            doAnswer(x->{receipt=x.getArgument(1);trace.add("finish");return null;}).when(db).finish(eq(claim),any());
            doAnswer(x->{terminal=x.getArgument(1);reason=x.getArgument(2);trace.add("fail:"+reason);return null;}).when(db).fail(eq(claim),anyString(),anyString());
            refresh(token(null,GscOAuthSafety.SCOPE,3600));
            when(session.read(any(),any(),any(),any())).thenAnswer(x->{
                var request=(GscIndexSitemapsConnector.Request)x.getArgument(0);GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(3);fence.beforeConnect();
                return new Response(200,"application/json",bytes(request.endpoint()==Endpoint.INSPECT?"{\"inspectionResult\":{}}":property("siteOwner")),NOW);
            });
        }
        void refresh(String response){doAnswer(x->{
            GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(2);fence.beforeConnect();return new GscIndexSitemapsFixtureProvider.RefreshReply(200,bytes(response),NOW);
        }).when(session).refresh(any(),any(),any());}
        void run(){assertTrue(new GscReadWorker(gate,db,Clock.fixed(NOW,ZoneOffset.UTC),()->1_000L).runOnce(bound));}
    }
    @Test void exactOneRefreshAndThreeReadsCommittedOnlyAfterNormalization(){
        Fixture f=new Fixture();f.run();
        assertNull(f.terminal);assertNotNull(f.receipt);assertEquals("FIXTURE_ONLY",f.receipt.path("mode").asText());assertFalse(f.receipt.path("authorizesMetricPass").asBoolean());
        assertEquals(List.of("reserve:0","dial:0","refresh:VALID_UNCHANGED","reserve:1","dial:1","read:1:VALID",
            "reserve:2","dial:2","read:2:VALID","reserve:3","dial:3","read:3:VALID","finish"),f.trace);
        assertEquals(1L,f.refreshes.getFirst().beforeVersion());assertEquals(1L,f.refreshes.getFirst().afterVersion());
        assertEquals(3,f.receipt.path("sources").size());verify(f.session,times(1)).refresh(any(),any(),any());verify(f.session,times(3)).read(any(),any(),any(),any());
        assertFalse(f.receipt.toString().contains(PROPERTY));assertFalse(f.receipt.toString().contains("fixture-initial-refresh"));
    }
    @Test void explicitRotationIsCommittedBeforeAnyRead(){
        Fixture f=new Fixture();f.refresh(token("fixture-new-refresh",GscOAuthSafety.SCOPE,3600));f.run();
        var c=f.refreshes.getFirst();assertEquals("VALID_ROTATED",c.outcome());assertEquals(2L,c.afterVersion());assertNotNull(c.rotated());
        assertTrue(f.trace.indexOf("refresh:VALID_ROTATED")<f.trace.indexOf("reserve:1"));assertNotNull(f.receipt);
    }
    @Test void broadenedScopeFailsBeforeReadAndNoSecretResponseDigest(){
        Fixture f=new Fixture();f.refresh(token(null,"other-scope",3600));f.run();
        assertEquals("FAILED",f.terminal);assertEquals("REFRESH_SCOPE_DENIED",f.reason);assertEquals("REFRESH_SCOPE_DENIED",f.refreshes.getFirst().outcome());
        assertNull(f.refreshes.getFirst().rotated());assertNull(f.receipt);verify(f.session,never()).read(any(),any(),any(),any());
    }
    @Test void firstPropertyPermissionMustEqualFrozenGrant(){
        Fixture f=new Fixture();doAnswer(x->{
            GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(3);fence.beforeConnect();
            return new Response(200,"application/json",bytes(property("siteFullUser")),NOW);
        }).when(f.session).read(any(),any(),any(),any());f.run();
        assertEquals("FAILED",f.terminal);assertEquals("PERMISSION_CHANGED",f.reason);assertEquals("SITE_FULL_USER",f.reads.getFirst().propertyPermission());
        assertNull(f.receipt);verify(f.session,times(1)).read(any(),any(),any(),any());
    }
    @Test void malformedInspectionNeverMarksValidOrDispatchesFinalProperty(){
        Fixture f=new Fixture();doAnswer(x->{
            var request=(GscIndexSitemapsConnector.Request)x.getArgument(0);GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(3);fence.beforeConnect();
            return new Response(200,"application/json",bytes(request.endpoint()==Endpoint.INSPECT?"{}":property("siteOwner")),NOW);
        }).when(f.session).read(any(),any(),any(),any());f.run();assertEquals("INVALID_RESPONSE",f.reason);assertEquals(List.of("VALID","INVALID_RESPONSE"),f.reads.stream().map(ReadCompletion::outcome).toList());
        assertNull(f.receipt);verify(f.session,times(2)).read(any(),any(),any(),any());
    }
    @Test void repeatFenceCannotAuthorizeSecondRefreshOrUseReturnedToken(){
        Fixture f=new Fixture();doAnswer(x->{
            GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(2);fence.beforeConnect();
            try{fence.beforeConnect();}catch(RuntimeException ignored){}
            return new GscIndexSitemapsFixtureProvider.RefreshReply(200,bytes(token(null,GscOAuthSafety.SCOPE,3600)),NOW);
        }).when(f.session).refresh(any(),any(),any());f.run();assertEquals("UNKNOWN_OUTCOME",f.terminal);assertEquals("REFRESH_UNKNOWN_OUTCOME",f.reason);
        verify(f.db,times(1)).preDial(eq(f.claim),any());verify(f.session,never()).read(any(),any(),any(),any());assertNull(f.receipt);
    }
    @Test void noFenceMeansNoAdmittedResponseAndNoRead(){
        Fixture f=new Fixture();doReturn(new GscIndexSitemapsFixtureProvider.RefreshReply(200,bytes(token(null,GscOAuthSafety.SCOPE,3600)),NOW)).when(f.session).refresh(any(),any(),any());
        f.run();assertEquals("DISPATCH_NOT_STARTED",f.reason);verify(f.db,never()).preDial(any(),any());verify(f.session,never()).read(any(),any(),any(),any());assertTrue(f.refreshes.isEmpty());assertNull(f.receipt);
    }
    @Test void wrappedPreDialRejectionRemainsKnownNoDispatch(){
        Fixture f=new Fixture();doThrow(new GscReadRepository.Problem(409,"GRANT_STALE")).when(f.db).preDial(eq(f.claim),any());
        doAnswer(x->{GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(2);
            try{fence.beforeConnect();}catch(RuntimeException denied){throw new GscIndexSitemapsConnector.Failure(GscIndexSitemapsConnector.Reason.UNKNOWN_OUTCOME);}
            throw new AssertionError("Denied fence cannot dispatch");
        }).when(f.session).refresh(any(),any(),any());
        f.run();assertEquals("FAILED",f.terminal);assertEquals("GRANT_STALE",f.reason);assertTrue(f.refreshes.isEmpty());verify(f.session,never()).read(any(),any(),any(),any());
    }
    @Test void readUnauthorizedIsSpecificKnownProviderStatus(){
        Fixture f=new Fixture();doAnswer(x->{GscIndexSitemapsFixtureProvider.PreDial fence=x.getArgument(3);fence.beforeConnect();
            return new Response(401,"application/json",bytes("{}"),NOW);
        }).when(f.session).read(any(),any(),any(),any());
        f.run();assertEquals("FAILED",f.terminal);assertEquals("HTTP_401",f.reason);assertEquals(401,f.reads.getFirst().status());assertNull(f.receipt);
        verify(f.session,times(1)).read(any(),any(),any(),any());
    }
}
