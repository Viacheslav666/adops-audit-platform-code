package ru.adops.app;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.ElmoLocalGeoSample.*;
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.app.connector.elmo.ElmoConnector.*;

class ElmoLocalGeoSampleTest {
    private static UUID id(int i){return new UUID(0,i);}
    private static String h(int i){return String.format(Locale.ROOT,"%064x",i);}
    private static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new AssertionError(e);}}
    private static final Instant START=Instant.parse("2026-03-01T10:00:00Z"), END=START.plus(Duration.ofDays(10)), NOW=END.plusSeconds(600);
    private static final ElmoLocalGeoSample.Binding B=new ElmoLocalGeoSample.Binding(id(1),id(2),id(3),"2026-12-23-v1",id(4),h(5),"org","brand",id(6),"example.com");
    private static final Declarations D=new Declarations(B.providerPromptId(),h(6),"ru",h(7));
    private static final CellKey WEB=new CellKey("chatgpt","openai-api","RU",true),
        NO_MARKET=new CellKey("chatgpt","openai-api",null,true),
        OTHER=new CellKey("gemini","gemini-api","US",false);
    private static Plan plan(CellPlan... cells){return new Plan(B,START,END,NOW,D,List.of(cells));}
    private static CellPlan cell(CellKey key,int expected,int... ids){return new CellPlan(key,expected,Arrays.stream(ids).mapToObj(ElmoLocalGeoSampleTest::id).toList());}
    private static StoredSource source(int local,int provider,CellKey cell,AnswerState state,int chars,boolean brand,boolean own,Instant observed){
        List<Citation> citations=own?List.of(new Citation(h(400),h(401),true,1,true)):List.of(new Citation(h(402),h(403),false,1,false));
        Instant fetched=NOW.minusSeconds(10);
        Observation o=new Observation(id(provider),observed,Duration.between(observed,fetched).getSeconds(),cell.model(),hash(cell.model()),cell.provider(),hash(cell.provider()),
            cell.webSearchEnabled(),cell.country(),brand,List.of(h(600)),JudgeState.RETAINED_EXPERIMENTAL,
            new Assessment(!brand,0.9,Sentiment.POSITIVE,1,1),List.of(),state,
            state==AnswerState.TEXT_RETAINED?(chars==0?hash(""):h(900)):null,state==AnswerState.TEXT_RETAINED?chars:null,List.of(),citations);
        List<SourceEvidence> sources=Arrays.stream(Endpoint.values()).map(e->new SourceEvidence(e,h(700),h(701),500,fetched)).toList();
        return new StoredSource(id(local),B.configVersionId(),B.bindingRevision(),B.expectedDomain(),"COMPLETED",h(local+1000),NOW.minusSeconds(1),id(provider),
            new Receipt(B.workspaceId(),B.projectId(),B.connectorId(),id(local),ElmoConnector.VERSION,ElmoConnector.REVISION,B.providerOrganizationId(),B.providerBrandId(),B.providerPromptId(),o,sources));
    }
    private static StoredSource text(int local,int provider,CellKey cell,boolean brand,boolean own){
        return source(local,provider,cell,AnswerState.TEXT_RETAINED,12,brand,own,START.plusSeconds(1));
    }
    @Test void exactDenominatorAndIndependentNumerators() {
        var p=plan(cell(WEB,5,12,10,11));
        var s1=text(10,110,WEB,true,false);var s2=text(11,111,WEB,false,true);
        var s3=source(12,112,WEB,AnswerState.NO_EXTRACTED_TEXT,0,true,true,START);
        var result=evaluate(p,List.of(s3,s2,s1));var c=result.cells().getFirst();
        assertEquals(5,c.expectedCount());assertEquals(3,c.selectedCount());assertEquals(2,c.eligibleCount());
        assertEquals(1,c.noExtractedTextCount());assertEquals(2,c.unselectedExpectedCount());
        assertEquals(1,c.reportedBrandMentions());assertEquals(1,c.withOwnDomainCitation());
        assertEquals(new Ratio(3,5),c.selectionCoverage());assertEquals(new Ratio(1,2),c.observedMentionRate());
        assertEquals(new Ratio(1,2),c.observedOwnDomainCitationRate());
        assertEquals(List.of(id(10),id(11),id(12)),c.selected().stream().map(Selected::importId).toList());
        assertNull(c.selected().getLast().reportedBrandMentioned());assertNull(c.selected().getLast().withOwnDomainCitation());
        assertEquals(Verdict.PARTIAL,result.metric().verdict());assertEquals(List.of(id(10),id(11)),result.metric().eligibleSourceImportIds());
        assertFalse(result.metric().complete());assertFalse(result.authorizesMetricPass());assertFalse(result.sampleCoverageKnown());
        assertFalse(result.historicalBrandDomainVerified());assertFalse(result.historicalPromptVersionVerified());assertFalse(result.historicalLanguageVerified());assertFalse(result.modelVersionVerified());
        assertEquals(DeclarationTrust.OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED,result.declarationTrust());
        assertEquals(hash(B.expectedDomain()),result.binding().expectedDomainSha256());
        assertFalse(result.toString().contains(B.expectedDomain()));
        assertEquals(result,evaluate(p,List.of(s1,s2,s3)));
    }
    @Test void noEligibleAndEmptyCellNeverNegative() {
        var p=plan(cell(WEB,2,10,11),cell(OTHER,4));
        var empty=source(10,110,WEB,AnswerState.TEXT_RETAINED,0,true,true,START);
        var absent=source(11,111,WEB,AnswerState.NO_EXTRACTED_TEXT,0,true,true,START);
        var r=evaluate(p,List.of(empty,absent));
        for(var c:r.cells()){assertEquals(0,c.eligibleCount());assertNull(c.observedMentionRate());assertNull(c.observedOwnDomainCitationRate());}
        assertEquals(Verdict.NO_DATA,r.metric().verdict());assertTrue(r.metric().eligibleSourceImportIds().isEmpty());
        assertEquals(2,r.cells().getFirst().noExtractedTextCount());
        assertEquals(new Ratio(0,4),r.cells().getLast().selectionCoverage());
    }
    @Test void noPoolingAndNullMarketNonqualifying() {
        var p=plan(cell(WEB,2,10),cell(NO_MARKET,2,11,12),cell(OTHER,1,13));
        var r=evaluate(p,List.of(text(10,110,WEB,true,false),text(11,111,NO_MARKET,true,true),text(12,112,NO_MARKET,false,false),text(13,113,OTHER,true,true)));
        assertEquals(Verdict.NO_DATA,r.metric().verdict());
        var unknown=r.cells().stream().filter(c->c.key().country()==null).findFirst().orElseThrow();
        assertEquals(2,unknown.eligibleCount());assertEquals(1,unknown.reportedBrandMentions());assertEquals(1,unknown.withOwnDomainCitation());
        assertNull(unknown.observedMentionRate());assertNull(unknown.observedOwnDomainCitationRate());
        assertEquals(3,r.cells().size());
        var full=evaluate(plan(cell(WEB,2,10,14),cell(OTHER,1,13)),List.of(text(10,110,WEB,true,false),text(14,114,WEB,false,true),text(13,113,OTHER,true,true)));
        assertEquals(List.of(WEB),full.metric().qualifyingCells());assertEquals(List.of(id(10),id(14)),full.metric().eligibleSourceImportIds());
    }
    @Test void sameAnswerDistinctRunsButSameProviderRunRejected() {
        var p=plan(cell(WEB,2,10,11));
        assertEquals(2,evaluate(p,List.of(text(10,110,WEB,true,false),text(11,111,WEB,false,true))).cells().getFirst().eligibleCount());
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(text(10,110,WEB,true,false),text(11,110,WEB,false,true))));
        assertThrows(IllegalArgumentException.class,()->evaluate(plan(cell(WEB,1,10),cell(OTHER,1,11)),List.of(text(10,110,WEB,true,false),text(11,110,OTHER,false,true))));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(text(10,110,WEB,true,false))));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(text(10,110,WEB,true,false),text(11,111,WEB,false,true),text(12,112,WEB,false,true))));
    }
    @Test void explicitBoundsAndKnownRegistry() {
        assertThrows(IllegalArgumentException.class,()->new CellKey("unknown","openai-api","RU",true));
        assertThrows(IllegalArgumentException.class,()->new CellKey("chatgpt","stub","RU",true));
        assertThrows(IllegalArgumentException.class,()->new CellKey("chatgpt","openai-api","ZZ",true));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,1,10,11)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,2,10,10)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,1,10),cell(OTHER,1,10)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,1,10),cell(WEB,2,11)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,1)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,61,10)));
        assertThrows(IllegalArgumentException.class,()->plan(cell(WEB,60,10),cell(OTHER,60),cell(NO_MARKET,1)));
        int[] a=java.util.stream.IntStream.range(100,160).toArray(),b=java.util.stream.IntStream.range(160,220).toArray();
        var p=plan(cell(WEB,60,a),cell(OTHER,60,b));List<StoredSource> sources=new ArrayList<>();
        for(int i:a)sources.add(text(i,i+1000,WEB,false,false));for(int i:b)sources.add(text(i,i+1000,OTHER,false,false));
        var r=evaluate(p,sources);assertEquals(120,r.metric().eligibleSourceImportIds().size());
    }
    @Test void exactTimeWindowAndBinding() {
        var p=plan(cell(WEB,1,10));
        assertEquals(1,evaluate(p,List.of(source(10,110,WEB,AnswerState.TEXT_RETAINED,1,false,false,START))).cells().getFirst().eligibleCount());
        for(Instant t:List.of(START.minusNanos(1),END))assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(source(10,110,WEB,AnswerState.TEXT_RETAINED,1,false,false,t))));
        assertThrows(IllegalArgumentException.class,()->new Plan(B,START,START.plus(Duration.ofDays(91)),START.plus(Duration.ofDays(92)),D,List.of(cell(WEB,1,10))));
        assertThrows(IllegalArgumentException.class,()->new Plan(B,START,END,END.minusSeconds(1),D,List.of(cell(WEB,1,10))));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(text(10,110,OTHER,false,false))));
        var s=text(10,110,WEB,true,true);
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(new StoredSource(s.importId(),id(99),s.bindingRevision(),s.expectedDomain(),s.status(),s.normalizedSha256(),s.recordedAt(),s.providerRunId(),s.receipt()))));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(new StoredSource(s.importId(),s.configVersionId(),h(99),s.expectedDomain(),s.status(),s.normalizedSha256(),s.recordedAt(),s.providerRunId(),s.receipt()))));
        assertThrows(IllegalArgumentException.class,()->new StoredSource(s.importId(),s.configVersionId(),s.bindingRevision(),s.expectedDomain(),"RUNNING",s.normalizedSha256(),s.recordedAt(),s.providerRunId(),s.receipt()));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(new StoredSource(s.importId(),s.configVersionId(),s.bindingRevision(),s.expectedDomain(),s.status(),s.normalizedSha256(),s.recordedAt(),id(999),s.receipt()))));
        Receipt r=s.receipt();
        Receipt foreign=new Receipt(id(99),r.projectId(),r.connectorId(),r.runId(),r.sourceVersion(),r.revision(),r.providerOrganizationId(),r.providerBrandId(),r.providerPromptId(),r.observation(),r.sources());
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(new StoredSource(s.importId(),s.configVersionId(),s.bindingRevision(),s.expectedDomain(),s.status(),s.normalizedSha256(),s.recordedAt(),s.providerRunId(),foreign))));
    }
    @Test void exactSourceMetadataAndVersion() {
        var p=plan(cell(WEB,1,10));var s=text(10,110,WEB,true,true);Receipt r=s.receipt();
        for(Receipt bad:List.of(
            new Receipt(r.workspaceId(),r.projectId(),r.connectorId(),r.runId(),"v0.9",r.revision(),r.providerOrganizationId(),r.providerBrandId(),r.providerPromptId(),r.observation(),r.sources()),
            new Receipt(r.workspaceId(),r.projectId(),r.connectorId(),r.runId(),r.sourceVersion(),r.revision(),r.providerOrganizationId(),r.providerBrandId(),id(99),r.observation(),r.sources()),
            new Receipt(r.workspaceId(),r.projectId(),r.connectorId(),r.runId(),r.sourceVersion(),r.revision(),r.providerOrganizationId(),r.providerBrandId(),r.providerPromptId(),r.observation(),r.sources().subList(0,3)))){
            assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(new StoredSource(s.importId(),s.configVersionId(),s.bindingRevision(),s.expectedDomain(),s.status(),s.normalizedSha256(),s.recordedAt(),s.providerRunId(),bad))));
        }
    }
}