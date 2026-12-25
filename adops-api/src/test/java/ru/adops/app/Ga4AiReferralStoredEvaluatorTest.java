package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluator.*;

class Ga4AiReferralStoredEvaluatorTest {
    static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002");
    static final UUID CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003");
    static final UUID PREVIEW=UUID.fromString("00000000-0000-0000-0000-000000000004");
    static final UUID IMPORT=UUID.fromString("00000000-0000-0000-0000-000000000005");
    static final String ORIGIN="https://example.com/", HASH="d".repeat(64);
    static final Instant PARSED=Instant.parse("2026-11-29T06:00:00.123456Z"), CREATED=PARSED.plusSeconds(1),
        IMPORTED=CREATED.plusSeconds(1), PLANNED=IMPORTED.plusSeconds(1);
    static final Instant EXPORTED=Instant.parse("2026-11-28T05:00:00.123456Z"), END=Instant.parse("2026-11-26T05:00:00Z");
    static Receipt receipt(String rows){
        var parser=new Ga4AiReferralCsvParser(new Binding(WORKSPACE,PROJECT,CONFIG,CATALOG_VERSION,ORIGIN),Clock.fixed(PARSED,ZoneOffset.UTC));
        return parser.parse(PREVIEW,new Metadata("123456789","America/New_York",ORIGIN,LocalDate.parse("2026-10-29"),
            LocalDate.parse("2026-11-25"),LocalDate.parse("2026-10-01"),LocalDate.parse("2026-10-28"),EXPORTED,SourceSelection.OWNER_SELECTED_ROWS,
            QualityDeclaration.UNKNOWN,QualityDeclaration.YES,QualityDeclaration.NO,null,true,true,true,true),
            (HEADER+"\n"+rows).getBytes(StandardCharsets.UTF_8));
    }
    static Context context(Instant t,int maxAge){return new Context(WORKSPACE,PROJECT,CONFIG,CATALOG_VERSION,ORIGIN,t,maxAge,IMPORT);}
    static Confirmed proof(Receipt r){return new Confirmed(IMPORT,HASH,true,CREATED,CREATED.plusSeconds(900),IMPORTED,r);}
    static Verified verified(String rows,Instant now,int maxAge){return verified(receipt(rows),now,maxAge);}
    static Verified verified(Receipt r,Instant now,int maxAge){var c=context(now,maxAge);var p=proof(r);return verify(c,snapshot(c,p),p);}
    static String mixed(){return "20261001,CHATGPT.COM,referral,/p%C3%A9,3\n"+
        "20261115,claude.ai,referral,/alpha,0\n"+
        "20261115,claude.ai,referral,/beta,~\n"+
        "20261115,chat.openai.com,referral,(not set),10\n"+
        "20261115,copilot.microsoft.com,Referral,/hidden,123\n"+
        "20261115,team.chatgpt.com,referral,/other,10\n"+
        "20261115,claude.ai,referral,/gamma,7\n";}

    @Test void retainedPositiveRowsOnlyAndOriginalOrdinalPeriod(){
        Verified v=verified(mixed(),PLANNED,10);
        Outcome o=evaluate(SUPPORTED_RULE,v);
        assertEquals("PARTIAL",o.verdict());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
        assertEquals(List.of("REPORTED_AI_HOST_REFERRAL_SESSION_ROW"),o.reasonCodes());
        assertEquals(List.of(new Ref(KIND,1),new Ref(KIND,7)),o.evidence());
        assertEquals(2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertEquals(END,v.snapshot().observationAt());assertEquals(AGE_BASIS,v.snapshot().ageBasis());assertEquals("FRESH",v.snapshot().freshness());
        EvidenceRow prior=evidence(v,1),current=evidence(v,7);
        assertEquals(Period.PRIOR,prior.period());assertEquals(LocalDate.parse("2026-10-01"),prior.date());
        assertEquals("chatgpt.com",prior.sourceHost());assertEquals(3L,prior.reportedSessions());
        assertEquals(sha256("/p%C3%A9".getBytes(StandardCharsets.UTF_8)),prior.landingPathSha256());
        assertEquals(Period.CURRENT,current.period());assertEquals(7L,current.reportedSessions());
        for(int ordinal=2;ordinal<=6;ordinal++){int n=ordinal;assertThrows(IllegalArgumentException.class,()->evidence(v,n));}
    }
    @Test void allMissingAndNoPositiveDifferentReasons(){
        Outcome missing=evaluate(SUPPORTED_RULE,null);
        assertEquals("NO_DATA",missing.verdict());assertEquals(List.of("SOURCE_MISSING_OR_STALE"),missing.reasonCodes());
        assertTrue(missing.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));
        Verified v=verified("20261115,claude.ai,referral,/x,0\n20261115,chatgpt.com,referral,/y,~\n",PLANNED,30);
        Outcome noPositive=evaluate(SUPPORTED_RULE,v);
        assertEquals("NO_DATA",noPositive.verdict());assertEquals(List.of("NO_RETAINED_POSITIVE_REPORTED_REFERRAL_ROW"),noPositive.reasonCodes());
        assertFalse(noPositive.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));assertTrue(noPositive.evidence().isEmpty());
        assertEquals(0,noPositive.matchedEvidenceCount());assertEquals(0,noPositive.omittedEvidenceCount());
        assertEquals("NO_DATA",evaluate(SUPPORTED_RULE,verified("",PLANNED,30)).verdict());
        assertThrows(IllegalArgumentException.class,()->evaluate("X-99999",v));
    }
    @Test void hardThirtyDayAndConfiguredBoundsInclusiveMicroseconds(){
        Receipt r=receipt(mixed());
        assertEquals("PARTIAL",evaluate(SUPPORTED_RULE,verified(r,END.plus(Duration.ofDays(30)),90)).verdict());
        Verified stale=verified(r,END.plus(Duration.ofDays(30)).plusNanos(1000),90);
        assertEquals("STALE",stale.snapshot().freshness());assertEquals("NO_DATA",evaluate(SUPPORTED_RULE,stale).verdict());
        assertThrows(IllegalArgumentException.class,()->evidence(stale,1));
        assertEquals("PARTIAL",evaluate(SUPPORTED_RULE,verified(r,END.plus(Duration.ofDays(5)),5)).verdict());
        assertEquals("NO_DATA",evaluate(SUPPORTED_RULE,verified(r,END.plus(Duration.ofDays(5)).plusNanos(1000),5)).verdict());
        assertEquals("STALE",verified(r,PLANNED,1).snapshot().freshness());
    }
    @Test void positiveCapPriorOnlyLinkedWithCurrentOmitted(){
        StringBuilder rows=new StringBuilder();
        for(int i=1;i<=100;i++)rows.append("20261001,chatgpt.com,referral,/p").append(i).append(",1\n");
        rows.append("20261115,claude.ai,referral,/current,2\n");
        Verified v=verified(rows.toString(),PLANNED,30);Outcome o=evaluate(SUPPORTED_RULE,v);
        assertEquals("PARTIAL",o.verdict());assertEquals(101,o.matchedEvidenceCount());assertEquals(100,o.evidence().size());assertEquals(1,o.omittedEvidenceCount());
        assertEquals(new Ref(KIND,100),o.evidence().getLast());
        assertTrue(o.evidence().stream().allMatch(ref->evidence(v,ref.ordinal()).period()==Period.PRIOR));
        assertThrows(IllegalArgumentException.class,()->evidence(v,101));
    }
    @Test void wrongImmutableScopeAndFutureTimeAreIntegrityFailuresNotStale(){
        Receipt r=receipt(mixed());Confirmed p=proof(r);
        assertThrows(IllegalArgumentException.class,()->snapshot(context(IMPORTED.minusNanos(1000),30),p));
        assertThrows(IllegalArgumentException.class,()->snapshot(new Context(WORKSPACE,PROJECT,UUID.randomUUID(),CATALOG_VERSION,ORIGIN,PLANNED,30,IMPORT),p));
        assertThrows(IllegalArgumentException.class,()->snapshot(new Context(WORKSPACE,PROJECT,CONFIG,CATALOG_VERSION,"https://other.example/",PLANNED,30,IMPORT),p));
        assertThrows(IllegalArgumentException.class,()->snapshot(new Context(WORKSPACE,PROJECT,CONFIG,CATALOG_VERSION,ORIGIN,PLANNED,30,UUID.randomUUID()),p));
    }
    @Test void originalConfirmationTtlAndConsentCannotBeForged(){
        Receipt r=receipt(mixed());Context c=context(PLANNED.plusSeconds(1000),30);
        assertThrows(IllegalArgumentException.class,()->snapshot(c,new Confirmed(IMPORT,HASH,false,CREATED,CREATED.plusSeconds(900),IMPORTED,r)));
        assertThrows(IllegalArgumentException.class,()->snapshot(c,new Confirmed(IMPORT,HASH,true,CREATED,CREATED.plusSeconds(901),IMPORTED,r)));
        assertThrows(IllegalArgumentException.class,()->snapshot(c,new Confirmed(IMPORT,HASH,true,CREATED,CREATED.plusSeconds(900),CREATED.plusSeconds(900),r)));
        assertThrows(IllegalArgumentException.class,()->snapshot(c,new Confirmed(IMPORT,HASH,true,PARSED.minusNanos(1000),PARSED.minusNanos(1000).plusSeconds(900),IMPORTED,r)));
        assertEquals("FRESH",snapshot(c,new Confirmed(IMPORT,HASH,true,CREATED,CREATED.plusSeconds(900),CREATED.plusSeconds(900).minusNanos(1000),r)).freshness());
    }
    /** Rehash a tampered receipt to ensure row checks do not merely trust its digest. */
    private static Receipt replaceRows(Receipt r,List<Row> rows,String digest){
        return new Receipt(r.workspaceId(),r.projectId(),r.configVersionId(),r.catalogVersionId(),r.receiptId(),r.sourceTrust(),
            r.normalizerRevision(),r.bindingRevision(),r.hostListRevision(),r.expectedOriginSha256(),r.propertyIdSha256(),r.propertyTimezone(),
            r.currentStartDate(),r.currentEndDate(),r.priorStartDate(),r.priorEndDate(),r.declaredExportedAt(),r.currentEndExclusiveAt(),
            r.sourceSelection(),r.thresholding(),r.sampling(),r.dataLossFromOtherRow(),r.declaredProviderRowCount(),r.confirmSingleWebHostname(),
            r.confirmSamePropertySessionScopeAndFilters(),r.confirmLandingPathWithoutQueryAndNoSensitiveData(),r.confirmExistingExportNoJoinedRows(),
            r.parsedAt(),r.rawFileSha256(),r.rawFileBytes(),r.declarationSha256(),digest,r.returnedRows(),r.knownReferralPathRows(),
            r.knownReferralNoPathRows(),r.knownNonReferralRows(),r.unrecognizedSourceRows(),r.coverage(),r.populationCoverageKnown(),r.authorizesMetricPass(),rows);
    }
    private static Receipt rehashed(Receipt original,List<Row> rows){
        var draft=replaceRows(original,rows,HASH);return replaceRows(original,rows,normalizedSha256(draft));
    }
    @Test void corruptionAndRehashedDuplicateAcrossAllRetainedStatesRejectedEvenStale(){
        Receipt r=receipt("20261001,chatgpt.com,referral,/a,1\n20261001,chatgpt.com,referral,/b,0\n");
        Context c=context(END.plus(Duration.ofDays(31)),90);
        assertThrows(IllegalArgumentException.class,()->snapshot(c,proof(replaceRows(r,r.rows(),HASH))));
        Row a=r.rows().getFirst();
        assertThrows(IllegalArgumentException.class,()->snapshot(c,proof(rehashed(r,List.of(a,
            new Row(2,a.date(),Classification.KNOWN_REFERRAL_PATH,a.sourceHost(),LandingKind.PATH,a.landingPathSha256(),SessionsState.EXPLICIT_ZERO,0L))))));
        assertThrows(IllegalArgumentException.class,()->snapshot(c,proof(rehashed(r,List.of(a,
            new Row(2,a.date(),Classification.KNOWN_REFERRAL_PATH,a.sourceHost(),LandingKind.PATH,sha256("/other".getBytes(StandardCharsets.UTF_8)),SessionsState.POSITIVE,0L))))));
        assertThrows(IllegalArgumentException.class,()->snapshot(c,proof(rehashed(r,List.of(
            new Row(3,a.date(),a.classification(),a.sourceHost(),a.landingKind(),a.landingPathSha256(),a.sessionsState(),a.reportedSessions()),r.rows().getLast())))));
    }
}
