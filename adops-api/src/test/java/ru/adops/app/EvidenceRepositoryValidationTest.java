package ru.adops.app;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.EvidenceRepository.*;

class EvidenceRepositoryValidationTest {
    private static final String HASH="a".repeat(64);
    private static Draft draft(String hash,String revision,long bytes,Instant observed,Instant fetched) {
        return new Draft(UUID.randomUUID(),UUID.randomUUID(),Source.FIXTURE_HTTP,observed,fetched,
                HASH,HASH,HASH,revision,hash,ArtifactType.JSON,bytes);
    }
    @Test void boundedStrictDigestsAndRevision() {
        Instant now=Instant.now();
        assertThrows(IllegalArgumentException.class,()->draft("a".repeat(63),"v1",123,now,now));
        assertThrows(IllegalArgumentException.class,()->draft("A".repeat(64),"v1",123,now,now));
        assertThrows(IllegalArgumentException.class,()->draft(HASH,"header: secret",123,now,now));
        assertThrows(IllegalArgumentException.class,()->draft(HASH,"v1",MAX_ARTIFACT_BYTES+1,now,now));
        assertThrows(IllegalArgumentException.class,()->draft(HASH,"v1",-1,now,now));
        assertThrows(IllegalArgumentException.class,()->draft(HASH,"v1",0,now.plusSeconds(1),now));
        assertEquals(MAX_ARTIFACT_BYTES,draft(HASH,"http-v1",MAX_ARTIFACT_BYTES,now,now).artifactBytes());
        assertEquals(2,Source.values().length); // no live mode in this slice
    }
    @Test void timestampCanonicalization() {
        Instant at=Instant.parse("2026-01-01T10:00:00.123456789Z");
        assertEquals(Instant.parse("2026-01-01T10:00:00.123456Z"),draft(HASH,"v1",0,at,at).observedAt());
    }
}
