package ru.adops.app;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.FixtureResultRepository.Outcome;

class FixtureResultRepositoryValidationTest {
    @Test void constrainsOutcomesAndProof() {
        var proof=List.of(UUID.randomUUID());
        assertDoesNotThrow(()->new Outcome("COMPLETED","PASS",true,List.of("FIXTURE_PASS"),List.of(),proof));
        assertDoesNotThrow(()->new Outcome("COMPLETED","FAIL",false,List.of("FIXTURE_FAIL"),List.of("GSC"),proof));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","PASS",false,List.of("FIXTURE_PASS"),List.of(),proof));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","PASS",true,List.of("FIXTURE_PASS"),List.of(),List.of()));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","FAIL",true,List.of("FIXTURE_FAIL"),List.of("GSC"),proof));
        assertThrows(IllegalArgumentException.class,()->new Outcome("SKIPPED","NO_DATA",false,List.of("OTHER_CODE"),List.of(),List.of()));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","PASS",true,List.of("SECRET:foo"),List.of(),proof));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","PASS",true,List.of("A","A"),List.of(),proof));
        assertThrows(IllegalArgumentException.class,()->new Outcome("COMPLETED","PARTIAL",true,List.of("PARTIAL"),List.of(),proof));
    }
}
