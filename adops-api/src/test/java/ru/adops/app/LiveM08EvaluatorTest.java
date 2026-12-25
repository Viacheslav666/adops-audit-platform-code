package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import ru.adops.domain.http.transport.*;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

class LiveM08EvaluatorTest {
    private static final URI U=URI.create("https://example.com/known-missing");
    private static final PlanBinding B=new PlanBinding("tenant","project","run","a".repeat(64));
    private static final ApprovedTargets.PlanIdentity ID=new ApprovedTargets.PlanIdentity("tenant","project","run","a".repeat(64));
    private static LiveM08Evaluator.Outcome status(int status,boolean complete,End end){
        var hop=new Hop(U,new PublicAddress(new byte[]{8,8,8,8}),status,List.of(),new byte[0],true,complete);
        var now=Instant.now();return new LiveM08Evaluator().evaluate(B,U,UUID.randomUUID(),now.minusSeconds(1),now,new Result(ID,end,List.of(hop),1,1));
    }
    @Test void actualStatusPredicateNeverPromotesMissingEvidence(){
        assertEquals("PASS",status(404,true,End.COMPLETE).verdict());
        assertEquals("PASS",status(410,true,End.COMPLETE).verdict());
        assertEquals("PARTIAL",status(404,false,End.BODY_LIMIT).verdict());
        assertEquals("FAIL",status(200,true,End.COMPLETE).verdict());
        var redirect=status(302,true,End.REDIRECT_LIMIT);assertEquals("FAIL",redirect.verdict());assertTrue(redirect.complete());
        assertEquals("NO_DATA",status(503,true,End.COMPLETE).verdict());
        var now=Instant.now();var unavailable=new LiveM08Evaluator().evaluate(B,U,UUID.randomUUID(),now.minusSeconds(1),now,new Result(ID,End.DNS_UNAVAILABLE,List.of(),1,0));
        assertEquals("NO_DATA",unavailable.verdict());assertFalse(unavailable.observationAccepted());
    }
}
