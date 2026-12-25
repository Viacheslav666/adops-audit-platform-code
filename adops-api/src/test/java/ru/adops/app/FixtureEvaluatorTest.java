package ru.adops.app;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import static org.junit.jupiter.api.Assertions.*;

class FixtureEvaluatorTest {
    @Test void pinnedManifestContainsNineRealEvaluatedCases(){
        var ws=UUID.randomUUID();var registry=new FixtureRegistry(new ObjectMapper(),true,Set.of(ws));var e=new FixtureEvaluator(registry);
        var b=new PlanBinding(ws.toString(),"project","run","a".repeat(64));
        var expected=Map.of("M-01","PASS","M-02","PARTIAL","M-03","FAIL","M-04","PASS","M-08","FAIL","M-10","PASS","M-26","PARTIAL","M-27","PARTIAL","M-28","FAIL");
        assertEquals(9,registry.supported().size());
        for(String rule:registry.supported()){
            var r=e.evaluate(rule,b,UUID.randomUUID(),registry.caseData(rule));
            assertEquals(expected.get(rule),r.verdict().name(),rule);
            assertFalse(r.reasons().isEmpty(),rule);
            if(Set.of("M-02","M-26","M-27","M-28").contains(rule)){assertFalse(r.complete(),rule);assertFalse(r.missingSources().isEmpty(),rule);}
            else assertTrue(r.complete(),rule);
        }
        assertNull(registry.caseData("not-supported"));
    }
    @Test void normalizedFixtureRepresentationIsPinnedAndIndependentOfAppMapper() throws Exception {
        var mapper=new ObjectMapper().enable(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
        var registry=new FixtureRegistry(mapper,true,Set.of());
        var data=registry.caseData("M-01");
        assertEquals("0a321b9b3a546f0511595d8b01e5752f5dfb4fc1baaf9ee9f790673d6f291372",FixtureRegistry.sha(registry.artifact(data)));
        var reversed=mapper.createObjectNode();var keys=new ArrayList<String>();data.fieldNames().forEachRemaining(keys::add);
        Collections.reverse(keys);keys.forEach(k->reversed.set(k,data.get(k)));
        assertArrayEquals(registry.artifact(data),registry.artifact(reversed));
        assertEquals("fixture-case-json-v1",FixtureRegistry.NORMALIZER_REVISION);
    }
    @Test void enabledNonDevEnvironmentRejected() {
        var env=new org.springframework.mock.env.MockEnvironment().withProperty("ADOPS_FIXTURE_ENABLED","true");
        env.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class,()->new FixtureRegistry(new ObjectMapper(),env));
        env.setActiveProfiles("dev","prod");
        assertThrows(IllegalStateException.class,()->new FixtureRegistry(new ObjectMapper(),env));
        env.setActiveProfiles("test");
        assertDoesNotThrow(()->new FixtureRegistry(new ObjectMapper(),env));
    }
    @Test void registryDisabledForNonAllowlistedOrViewer(){
        UUID ws=UUID.randomUUID();var registry=new FixtureRegistry(new ObjectMapper(),true,Set.of(ws));
        assertEquals(1,registry.list(ws,true).total());
        assertEquals(0,registry.list(ws,false).total());
        assertEquals(0,registry.list(UUID.randomUUID(),true).total());
        assertEquals("FIXTURE_DISABLED",assertThrows(PlanOnlyProblem.class,()->registry.resolve(UUID.randomUUID(),"synthetic-mixed")).code);
        assertEquals("FIXTURE_NOT_FOUND",assertThrows(PlanOnlyProblem.class,()->registry.resolve(ws,"../file")).code);
        assertEquals("synthetic-mixed",registry.resolve(ws,"synthetic-mixed").id());
    }
}
