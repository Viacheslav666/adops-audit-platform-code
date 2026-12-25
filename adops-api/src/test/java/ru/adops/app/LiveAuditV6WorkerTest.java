package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import ru.adops.domain.http.transport.*;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

class LiveAuditV6WorkerTest {
    private static final String ROOT="https://example.com/robots.txt",TARGET="https://example.com/private-comparison";
    private static final String HASH="a".repeat(64);
    private static final byte[] MATCH=("User-agent: oai-searchbot\nAllow: /private-comparison\nUser-agent: gptbot\nDisallow: /private-comparison\nContent-Signal: ai-train=no\n").getBytes(StandardCharsets.UTF_8);
    private static final String[] IDS={"F-01","M-61","M-62","M-71"};
    private static final class Harness {
        final ObjectMapper json=new ObjectMapper();
        final LiveAuditRepository repo=mock(LiveAuditRepository.class);
        final AiRobotsLiveEvidenceRepository ai=mock(AiRobotsLiveEvidenceRepository.class);
        final LivePilotGate gate=mock(LivePilotGate.class);
        final StaticStructureLiveEvidenceRepository structure=mock(StaticStructureLiveEvidenceRepository.class);
        final LiveAuditWorker worker=new LiveAuditWorker(gate,mock(ScopeSetupGate.class),repo,json,"fixture-owner","OWNER",
            mock(StaticLiveEvidenceRepository.class),mock(StaticContentLiveEvidenceRepository.class),structure,ai);
        final UUID walk=UUID.randomUUID(),dns=UUID.randomUUID(),dial=UUID.randomUUID(),artifact=UUID.randomUUID();
        final AtomicInteger resolves=new AtomicInteger();final AtomicBoolean committed=new AtomicBoolean(),available=new AtomicBoolean(true),walkFinalized=new AtomicBoolean();
        final AtomicReference<AiRobotsDeclarationEvidence.Result> facts=new AtomicReference<>();
        final AtomicReference<List<LiveAuditRepository.RuleOutcome>> finished=new AtomicReference<>();
        final LiveAuditRepository.Claim claim;
        Harness(int bodyBudget,boolean cancelAfterDial)throws Exception{this(bodyBudget,cancelAfterDial,false);}
        Harness(int bodyBudget,boolean cancelAfterDial,boolean extraSearchCell)throws Exception{
            UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),scope=UUID.randomUUID(),cfg=UUID.randomUUID();
            Instant created=Instant.now().minusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var input=new Input(ws,p,scope,HASH,cfg,CatalogSnapshot.BASELINE,Set.of(ROOT,TARGET),Set.of(IDS),List.of());
            var empty=json.readTree("[]");
            var structures=json.readTree("[{\"ruleId\":\"M-71\",\"targets\":[{\"url\":\""+ROOT+"\",\"expectedSignals\":{\"gptbot\":{\"ai-train\":\"NO\"}}}]}]");
            var policy=json.readTree("""
                {"ownerDecisionVersion":"fixture-v6","ownerDeclaredAt":"%s","confirmOwnerPolicy":true,"cells":[
                  {"robotsUrl":"%s","targetUrl":"%s","purpose":"SEARCH","agent":"oai-searchbot","expectedDecision":"ALLOW"},
                  {"robotsUrl":"%s","targetUrl":"%s","purpose":"TRAINING","agent":"gptbot","expectedDecision":"DISALLOW"}],
                 "separationPairs":[{"robotsUrl":"%s","targetUrl":"%s","searchAgent":"oai-searchbot","trainingAgent":"gptbot"}]}
                """.formatted(created.toString(),ROOT,TARGET,ROOT,TARGET,ROOT,TARGET));
            if(extraSearchCell)((com.fasterxml.jackson.databind.node.ArrayNode)policy.get("cells")).addObject().put("robotsUrl",ROOT).put("targetUrl",TARGET)
                .put("purpose","SEARCH").put("agent","search-extra").put("expectedDecision","ALLOW");
            var frozen=new LiveV6Policy(json).freeze(input,empty,empty,structures,policy,created);
            assertEquals(1,frozen.roots().size());assertEquals(ROOT,frozen.roots().getFirst().rootUrl());
            assertEquals(List.of(ROOT),frozen.roots().getFirst().allowedUrls());
            claim=new LiveAuditRepository.Claim(ws,p,UUID.randomUUID(),UUID.randomUUID(),HASH,UUID.randomUUID(),HASH,HASH,scope,cfg,CatalogSnapshot.BASELINE,
                List.of(ROOT,TARGET),List.of(IDS),Instant.now(),Instant.now().plusSeconds(120),json.writeValueAsString(frozen.rules()),json.writeValueAsString(frozen.roots()),
                Arrays.stream(IDS).map(id->new LiveAuditRepository.JobBinding(UUID.randomUUID(),id,1)).toList(),LiveV6Policy.REVISION);
            when(ai.frozenPreviewCreatedAt(claim)).thenReturn(created);
            when(repo.remainingBodyBudget(claim)).thenReturn(bodyBudget);
            when(repo.openWalk(claim,1)).thenReturn(new LiveAuditRepository.Walk(walk,1,ROOT,List.of(ROOT),0));
            when(repo.reserve(eq(claim),eq(walk),eq(0),eq("DNS"),eq(ROOT),anyString(),isNull(),eq(0)))
                .thenReturn(new LiveAuditRepository.Admission(true,true,"OK",dns));
            when(repo.reserve(eq(claim),eq(walk),eq(0),eq("DIAL"),eq(ROOT),anyString(),eq(dns),eq(bodyBudget)))
                .thenReturn(new LiveAuditRepository.Admission(true,true,"OK",dial));
            when(repo.completeDns(eq(claim),eq(dns),eq(true),anyString(),anyString())).thenReturn(true);
            when(repo.completeDial(eq(claim),eq(dial),any())).thenAnswer(inv->{
                committed.set(true);if(cancelAfterDial)available.set(false);return true;
            });
            when(repo.finishWalk(eq(claim),eq(walk),anyString(),any(Instant.class))).thenAnswer(inv->{assertTrue(walkFinalized.compareAndSet(false,true));return new LiveAuditRepository.WalkEvidence(UUID.randomUUID(),walk,ROOT,HASH,inv.getArgument(3),inv.getArgument(2),1,"{}");});
            when(structure.append(eq(claim),eq(dial),any())).thenReturn(UUID.randomUUID());
            when(ai.append(eq(claim),eq(dial),any())).thenAnswer(inv->{
                assertTrue(committed.get());assertTrue(available.get());assertFalse(walkFinalized.get(),"first-hop evidence append must precede durable walk finalization");assertTrue(facts.compareAndSet(null,inv.getArgument(2)));return artifact;
            });
            when(repo.finishRun(eq(claim),anyList())).thenAnswer(inv->{finished.set(List.copyOf(inv.getArgument(1)));return true;});
        }
        void run(PinnedConnector connector){
            worker.process(claim,(name,timeout,cap)->{assertEquals("example.com.",name);resolves.incrementAndGet();return List.of(new PublicAddress(new byte[]{8,8,8,8}));},connector,available::get);
            assertEquals(1,resolves.get());verify(repo,times(1)).openWalk(claim,1);verify(repo,never()).openWalk(claim,2);
        }
        LiveAuditRepository.RuleOutcome outcome(String id){assertNotNull(finished.get());return finished.get().stream().filter(o->o.ruleId().equals(id)).findFirst().orElseThrow();}
        void checkNoData(String reason,boolean persisted){
            for(String id:LiveV6Policy.NEW){var o=outcome(id);assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertFalse(o.complete());assertTrue(o.missingSources().contains("HTTP"));assertTrue(o.evidenceIds().isEmpty());}
            if(!persisted){assertNull(facts.get());verify(ai,never()).append(any(),any(),any());}
            else {assertNotNull(facts.get());assertTrue(facts.get().cells().stream().allMatch(c->c.observedDecision()==null&&c.comparison()==null));assertTrue(facts.get().pairs().stream().allMatch(p->p.comparison()==null));}
        }
    }
    private static byte[] response(int status,String extra,byte[] body){
        byte[] head=("HTTP/1.1 "+status+" Fixture\r\n"+extra+"Content-Length: "+body.length+"\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] result=Arrays.copyOf(head,head.length+body.length);System.arraycopy(body,0,result,head.length,body.length);return result;
    }
    private static void actualTls(Path temp,Harness h,byte[] response)throws Exception{
        try(var lab=new LiveAuditLoopbackLab(temp,response)){
            h.run(lab.connector());
            assertEquals(1,lab.dials());
            String req=lab.secure();assertTrue(req.startsWith("GET /robots.txt HTTP/1.1\r\nHost: example.com\r\n"));
            assertFalse(req.contains("private-comparison"));assertFalse(req.toLowerCase(Locale.ROOT).contains("oai-searchbot"));assertFalse(req.toLowerCase(Locale.ROOT).contains("gptbot"));
        }
    }
    @Test void exactSharedRootOneMappedTlsGetAndThreePartialWitnesses(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,false);
        actualTls(temp,h,response(200,"Content-Type: text/plain; charset=UTF-8\r\n",MATCH));
        var facts=h.facts.get();assertNotNull(facts);assertTrue(h.walkFinalized.get());assertEquals(AiRobotsDeclarationEvidence.BodyState.READY_200_UTF8_TEXT,facts.bodyState());assertEquals(2,facts.cells().size());assertEquals(1,facts.pairs().size());
        assertEquals(AiRobotsDeclarationEvidence.SeparationComparison.SEPARATION_MATCH,facts.pairs().getFirst().comparison());
        for(String id:LiveV6Policy.NEW){var o=h.outcome(id);assertEquals("PARTIAL",o.verdict());assertFalse(o.complete());assertTrue(o.reasonCodes().getFirst().endsWith("_MATCH"));assertEquals(List.of(h.artifact),o.evidenceIds());assertFalse(o.missingSources().contains("HTTP"));}
        assertFalse(h.json.writeValueAsString(facts).contains("private-comparison"));verify(h.ai,times(1)).append(eq(h.claim),eq(h.dial),any());
    }
    @Test void conflictBeforeMatchAndExplicitPairConflictAreIncompleteNotFailures(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,false,true);
        byte[] body="User-agent: oai-searchbot\nDisallow: /private-comparison\nUser-agent: gptbot\nDisallow: /private-comparison\n".getBytes(StandardCharsets.UTF_8);
        actualTls(temp,h,response(200,"Content-Type: text/plain\r\n",body));
        assertEquals(List.of("AI_SEARCH_DECLARATION_CONFLICT_CANDIDATE","AI_SEARCH_DECLARATION_MATCH"),h.outcome("M-61").reasonCodes());
        assertEquals(List.of("AI_TRAINING_DECLARATION_MATCH"),h.outcome("M-62").reasonCodes());
        assertEquals(List.of("AI_SEARCH_TRAINING_SEPARATION_CONFLICT_CANDIDATE"),h.outcome("F-01").reasonCodes());
        for(String id:LiveV6Policy.NEW){assertEquals("PARTIAL",h.outcome(id).verdict());assertFalse(h.outcome(id).complete());assertEquals(List.of(h.artifact),h.outcome(id).evidenceIds());}
    }
    @Test void duplicateMediaOccurrencesAreNotSilentlyDropped(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,false);actualTls(temp,h,response(200,"Content-Type: text/plain\r\nContent-Type: text/html\r\n",MATCH));
        h.checkNoData("UNSUPPORTED_MEDIA",true);
    }
    @Test void nonidentityRejectedByExistingTransportBeforeTrustedHop(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,false);actualTls(temp,h,response(200,"Content-Type: text/plain\r\nContent-Encoding: gzip\r\n",MATCH));
        h.checkNoData("SOURCE_UNAVAILABLE",false);assertFalse(h.committed.get());
    }
    @Test void redirectNeverTurnsLaterPageIntoOriginalRobotsEvidence(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,false);actualTls(temp,h,response(302,"Content-Type: text/plain\r\nLocation: "+TARGET+"\r\n",new byte[0]));
        h.checkNoData("NON_SUCCESS",true);
    }
    @Test void incompleteBudgetAndInvalidEncodingStayTypedNoData(@TempDir Path temp)throws Exception{
        Path a=java.nio.file.Files.createDirectory(temp.resolve("partial")),b=java.nio.file.Files.createDirectory(temp.resolve("invalid"));
        var h=new Harness(16,false);actualTls(a,h,response(200,"Content-Type: text/plain\r\n",MATCH));h.checkNoData("BODY_INCOMPLETE",true);
        var invalid=new Harness(1048576,false);actualTls(b,invalid,response(200,"Content-Type: text/plain\r\n",new byte[]{(byte)0xc3,0x28}));invalid.checkNoData("INVALID_ENCODING",true);
    }
    @Test void cancellationAfterDurableDialPreventsNewEvidenceAndFinalization(@TempDir Path temp)throws Exception{
        var h=new Harness(1048576,true);actualTls(temp,h,response(200,"Content-Type: text/plain\r\n",MATCH));
        assertTrue(h.committed.get());assertNull(h.facts.get());assertNull(h.finished.get());verify(h.ai,never()).append(any(),any(),any());verify(h.repo,never()).finishRun(any(),anyList());
    }
    @Test void independentDefaultOffTickNeverClaimsOrBuildsConnector()throws Exception{
        var h=new Harness(1048576,false);h.worker.tickV6();verify(h.repo,never()).claim(any(UUID.class),eq(LiveV6Policy.REVISION));verifyNoInteractions(h.ai);
    }
}
