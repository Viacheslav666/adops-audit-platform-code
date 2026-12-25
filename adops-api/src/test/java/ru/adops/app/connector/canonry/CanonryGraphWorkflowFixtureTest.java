package ru.adops.app.connector.canonry;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.adops.domain.http.transport.CanonryGraphWorkflowTlsLab;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.canonry.CanonryGraphConnector.*;

final class CanonryGraphWorkflowFixtureTest {
    @Test void selectedRunFixtureDateAndTimestampAreCoherentAcrossAllReads(){
        var b=CanonryGraphConnectorTest.binding();var r=CanonryGraphConnectorTest.request(b);
        var observedAt=Instant.now().minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.DAYS).plusSeconds(86399);
        var requests=new AtomicInteger();
        var out=new CanonryGraphConnector(b,get->{
            requests.incrementAndGet();
            var reply=CanonryGraphWorkflowFixture.response(b,r,get,observedAt);
            if(get.endpoint()!=Endpoint.PROJECT&&get.endpoint()!=Endpoint.PROJECT_RECHECK){
                var selection=readJson(reply.body()).path("runSelection");
                assertEquals(observedAt.atZone(ZoneOffset.UTC).toLocalDate().toString(),selection.path("date").asText());
                assertEquals(observedAt.toString(),selection.path("candidates").get(0).path("createdAt").asText());
            }
            return reply;
        },Clock.systemUTC()).importExisting(r);
        assertEquals(6,requests.get());assertEquals(observedAt,out.observedAt());
        assertEquals(ObservationBasis.SELECTED_RUN_CREATED_AT,out.observationBasis());
    }
    @Test void candidateDateMismatchFailsClosedBeforePages(){
        var fixture=CanonryGraphConnectorTest.fixture(2,1,true);
        fixture.mutate=(get,payload)->{
            if(get.endpoint()==Endpoint.CRAWL)
                ((com.fasterxml.jackson.databind.node.ObjectNode)payload.get("runSelection")).put("date","2026-11-30");
            return payload;
        };
        CanonryGraphConnectorTest.denied(Reason.INVALID_RESPONSE,fixture);
        assertEquals(2,fixture.requests.size());
    }
    @Test void allSixActualMappedTlsReads(@TempDir Path temp)throws Exception{
        var b=CanonryGraphConnectorTest.binding();var r=CanonryGraphConnectorTest.request(b);
        var paths=CanonryGraphWorkflowFixture.paths(b,r.providerRunId());var bodies=CanonryGraphWorkflowFixture.bodies(b,r.providerRunId());
        var hook=new AtomicInteger();
        try(var lab=new CanonryGraphWorkflowTlsLab(temp,paths,bodies);var pinned=CanonryGraphWorkflowFixture.transport(b,r.providerRunId(),lab,hook::incrementAndGet)){
            var out=new CanonryGraphConnector(b,pinned,Clock.systemUTC()).importExisting(r);
            assertEquals(6,hook.get());assertEquals(6,lab.dials());assertEquals(paths,lab.requests());
            assertEquals(2,out.pages().size());assertEquals(1,out.edges().size());assertFalse(out.authorizesMetricPass());
            assertEquals(out.pages().getFirst().nodeKeySha256(),out.crawl().rootNodeSha256());
            assertFalse(out.toString().contains("private anchor text"));assertFalse(out.toString().contains("private=query"));
        }
    }
}

