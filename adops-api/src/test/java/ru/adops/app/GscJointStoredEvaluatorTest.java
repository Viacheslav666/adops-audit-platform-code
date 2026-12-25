package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
import static ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.GscJointStoredEvaluator.*;

class GscJointStoredEvaluatorTest {
    static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"), CFG=UUID.fromString("00000000-0000-0000-0000-000000000003"),
        IMPORT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    static final LocalDate START=LocalDate.of(2026,3,1),END=START.plusDays(55);
    static final Instant PREVIEW=Instant.parse("2026-04-26T07:00:00Z"), CONFIRMED=PREVIEW.plusSeconds(1), PLAN=PREVIEW.plusSeconds(3600);
    static final String HEADER="date,query,page,country,device,clicks,impressions,ctr,position", A="https://example.com/a",B="https://example.com/b",
        C="https://example.com/c?x=1",D="https://example.com/d",MISSING_URL="https://example.com/missing";
    static String h(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new AssertionError(e);}}
    static String row(int offset,String q,String u,String impressions){return START.plusDays(offset)+","+q+","+u+",USA,DESKTOP,,"+impressions+",,";}
    static Receipt receipt(String... rows){
        var binding=new Binding(WS,P,CFG,CATALOG,"example.com");
        var metadata=new Metadata(PropertyKind.DOMAIN,"sc-domain:example.com",START,END,PACIFIC.getId(),"WEB","OVERALL","FINAL","USA",Device.DESKTOP,GRAIN,true);
        return new GscQueryPageDayCsvParser(binding,Clock.fixed(PREVIEW,ZoneOffset.UTC)).parse(metadata,
            (HEADER+(rows.length==0?"":"\n"+String.join("\n",rows))).getBytes(StandardCharsets.UTF_8));
    }
    static Context context(Instant plan,int age){return new Context(WS,P,CFG,CATALOG,"example.com",plan,age,IMPORT);}
    static Confirmed confirmed(Receipt r){return new Confirmed(IMPORT,r.normalizedSha256(),true,PREVIEW,CONFIRMED,r);}
    static Snapshot snapshot(Receipt r,Context c){
        String freshness=Duration.between(r.observationAt(),c.plannedAt()).compareTo(Duration.ofDays(c.maxAgeDays()))<=0?"FRESH":"STALE";
        return snapshot(r,c,declarationSha(r),freshness,r.sourceTrust(),CONFIRMED,r.observationAt(),IMPORT,r.propertyKind().name(),r.country(),r.normalizedSha256());
    }
    static Snapshot snapshot(Receipt r,Context c,String declaration,String freshness,String trust,Instant importedAt,Instant observationAt,UUID importId,
                             String propertyKind,String country,String digest){
        return new Snapshot(SOURCE,importId,c.configVersionId(),r.sourceVersion(),r.revision(),declaration,digest,importedAt,observationAt,
            AGE_BASIS,freshness,trust,r.sitePropertySha256(),r.expectedDomain(),propertyKind,r.searchType(),r.scope(),r.dateStart(),r.dateEnd(),country,
            r.device().name(),true,r.sourceTimeZone(),r.grain(),r.dataStateDeclared(),true,r.csvFormatRevision(),false,false,false);
    }
    static Verified verified(Receipt r){Context c=context(PLAN,90);return verify(c,snapshot(r,c),confirmed(r));}
    static Mapping mapping(String q,String expected,String... alternatives){
        return new Mapping(h(q),"USA",Device.DESKTOP,h(expected),Arrays.stream(alternatives).map(GscJointStoredEvaluatorTest::h).toList());
    }
    static Pair pair(String q,String a,String b){return new Pair(h(q),"USA",Device.DESKTOP,h(a),h(b));}
    static Policy mappings(Mapping... m){return new Policy("N-05",List.of(m),null);}
    static Policy pairs(Pair... p){return new Policy("F-08",null,List.of(p));}
    private static void noData(Outcome result,String reason){
        assertEquals("NO_DATA",result.verdict());assertEquals(List.of(reason),result.reasonCodes());assertFalse(result.complete());assertFalse(result.authorizesMetricPass());
        assertTrue(result.jointWitnessGroups().isEmpty());assertTrue(result.evidence().isEmpty());assertEquals(0,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());
    }
    @Test void n05InventoryAlternativesAndDeterministicPositiveRow(){
        Receipt r=receipt(row(0,"other",A,""),row(0,"other",B,"0"),row(0,"q",C,"0"),row(0,"q",D,""),
            row(9,"q",C,"1"),row(4,"q",D,"1"),row(4,"q",C,"2"),row(3,"q",A,"9"),row(3,"q",B,"3"),row(4,"other",D,"8"));
        Policy p=mappings(mapping("q",A,B),mapping("other",MISSING_URL));
        Outcome result=evaluate("N-05",p,verified(r));
        assertEquals("PARTIAL",result.verdict());assertEquals(List.of("RETAINED_QUERY_PAGE_PLAN_MISMATCH_CANDIDATE"),result.reasonCodes());
        assertFalse(result.complete());assertFalse(result.authorizesMetricPass());assertEquals(1,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());
        int expected=h(C).compareTo(h(D))<0?7:6;
        MismatchGroup g=(MismatchGroup)result.jointWitnessGroups().getFirst();
        assertEquals(h("q"),g.querySha256());assertEquals(h(A),g.expectedUrlSha256());assertEquals(List.of(h(B)),g.allowedAlternativeUrlSha256());
        assertEquals(r.rows().get(expected-1).urlSha256(),g.actualUrlSha256());assertEquals(List.of(new Ref(KIND,expected)),result.evidence());
        assertEquals(result.evidence(),g.refs());
        // Known URL in another query establishes inventory only, not visibility/absence for the mapped query.
        noData(evaluate("N-05",mappings(mapping("q",A,B)),verified(receipt(row(0,"other",A,"1"),row(0,"other",B,"1"),row(2,"q",C,"0")))),"NO_RETAINED_JOINT_WITNESS");
        noData(evaluate("N-05",mappings(mapping("q",A,B)),verified(receipt(row(0,"other",A,"1"),row(2,"q",C,"9")))),"JOINT_POLICY_INVENTORY_UNAVAILABLE");
        noData(evaluate("N-05",mappings(mapping("absent",A)),verified(receipt(row(0,"other",A,"1"),row(2,"q",C,"9")))),"NO_RETAINED_JOINT_WITNESS");
    }
    @Test void f08ThreeDistinctWeeksEarliestRowsAndAThenB(){
        Receipt r=receipt(row(2,"q",A,"1"),row(1,"q",A,"3"),row(6,"q",B,"2"),row(5,"q",B,"1"),
            row(7,"q",A,"2"),row(8,"q",B,"0"),row(8,"other",B,"3"),row(15,"q",A,"1"),
            row(20,"q",B,"2"),row(30,"q",A,"1"),row(29,"q",B,"2"),row(50,"q",A,"1"),row(55,"q",B,"1"));
        Pair p=pair("q",B,A);var result=evaluate("F-08",pairs(p),verified(r));
        assertEquals("PARTIAL",result.verdict());assertEquals(List.of("RETAINED_QUERY_MULTI_PAGE_REPEATED_VISIBILITY_CANDIDATE"),result.reasonCodes());
        RepeatedGroup g=(RepeatedGroup)result.jointWitnessGroups().getFirst();
        assertEquals(List.of(0,2,4),g.weeks().stream().map(Week::weekIndex).toList());
        int[][] expected=h(A).compareTo(h(B))<0?new int[][]{{2,4},{8,9},{10,11}}:new int[][]{{4,2},{9,8},{11,10}};
        for(int i=0;i<3;i++)assertEquals(List.of(new Ref(KIND,expected[i][0]),new Ref(KIND,expected[i][1])),g.weeks().get(i).refs());
        assertEquals(List.of(2,4,8,9,10,11),result.evidence().stream().map(Ref::ordinal).toList());
        assertEquals(6,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());assertFalse(result.authorizesMetricPass());
        noData(evaluate("F-08",pairs(p),verified(receipt(row(0,"q",A,"1"),row(6,"q",B,"1"),row(7,"q",A,"1"),
            row(13,"q",B,"1"),row(14,"q",A,"1"),row(20,"q",B,""),row(21,"q",A,"1"),row(27,"other",B,"1")))),"NO_RETAINED_JOINT_WITNESS");
        noData(evaluate("F-08",pairs(p),verified(receipt(row(0,"q",A,"1"),row(7,"q",A,"1"),row(14,"q",A,"1")))),"JOINT_POLICY_INVENTORY_UNAVAILABLE");
    }
    @Test void completeWholeGroupsAtCapsAndDeduplicatedUnion(){
        List<String> rows=new ArrayList<>();List<Mapping> ms=new ArrayList<>();
        rows.add(row(0,"inventory",A,""));
        for(int i=0;i<20;i++){String q="mapping"+i;rows.add(row(i%56,q,C,"1"));ms.add(mapping(q,A));}
        var m=evaluate("N-05",new Policy("N-05",ms,null),verified(receipt(rows.toArray(String[]::new))));
        assertEquals(20,m.jointWitnessGroups().size());assertEquals(20,m.matchedEvidenceCount());assertEquals(0,m.omittedEvidenceCount());
        rows.clear();List<Pair> ps=new ArrayList<>();
        for(int i=0;i<10;i++){String q="pair"+i;ps.add(pair(q,A,B));for(int week=0;week<3;week++){rows.add(row(week*7,q,A,"1"));rows.add(row(week*7+6,q,B,"1"));}}
        var f=evaluate("F-08",new Policy("F-08",null,ps),verified(receipt(rows.toArray(String[]::new))));
        assertEquals(10,f.jointWitnessGroups().size());assertEquals(60,f.matchedEvidenceCount());assertEquals(0,f.omittedEvidenceCount());
        rows.clear();for(int week=0;week<3;week++)for(String u:List.of(A,B,C))rows.add(row(week*7,"q",u,"1"));
        var dedup=evaluate("F-08",pairs(pair("q",A,B),pair("q",A,C)),verified(receipt(rows.toArray(String[]::new))));
        assertEquals(2,dedup.jointWitnessGroups().size());assertEquals(9,dedup.matchedEvidenceCount());
        assertEquals(java.util.stream.IntStream.rangeClosed(1,9).boxed().toList(),dedup.evidence().stream().map(Ref::ordinal).toList());
        assertThrows(IllegalArgumentException.class,()->new Policy("N-05",Collections.nCopies(21,mapping("q",A)),null));
        assertThrows(IllegalArgumentException.class,()->new Policy("F-08",null,Collections.nCopies(11,pair("q",A,B))));
    }
    @Test void policyCanonicalizationAndMarketMismatchEvenStale(){
        var m=mapping("q",A,D,B);assertEquals(java.util.stream.Stream.of(h(B),h(D)).sorted().toList(),m.allowedAlternativeUrlSha256());
        var p=pair("q",B,A);assertTrue(p.urlASha256().compareTo(p.urlBSha256())<0);
        assertThrows(IllegalArgumentException.class,()->mappings(mapping("q",A),mapping("q",B)));
        assertThrows(IllegalArgumentException.class,()->pairs(pair("q",A,B),pair("q",B,A)));
        assertThrows(IllegalArgumentException.class,()->pair("q",A,A));
        assertThrows(IllegalArgumentException.class,()->mapping("q",A,A));
        assertThrows(IllegalArgumentException.class,()->new Mapping(h("q"),"ZZZ",Device.DESKTOP,h(A),List.of()));
        var ordered=canonicalPolicies(List.of("N-05","F-08"),List.of(mappings(m),pairs(p)),null);
        assertEquals(List.of("F-08","N-05"),ordered.stream().map(Policy::ruleId).toList());
        assertThrows(IllegalArgumentException.class,()->canonicalPolicies(List.of("N-05"),ordered,null));
        Receipt r=receipt();Context stale=context(PREVIEW.plusSeconds(86401),1);Verified verified=verify(stale,snapshot(r,stale),confirmed(r));
        Policy wrong=mappings(new Mapping(h("q"),"GBR",Device.DESKTOP,h(A),List.of()));
        assertEquals(List.of(wrong),canonicalPolicies(List.of("N-05"),List.of(wrong),null));
        assertThrows(IllegalArgumentException.class,()->canonicalPolicies(List.of("N-05"),List.of(wrong),verified));
        assertThrows(IllegalArgumentException.class,()->evaluate("N-05",wrong,verified));
        noData(evaluate("N-05",null,verified),"JOINT_POLICY_REQUIRED");
        noData(evaluate("N-05",mappings(mapping("q",A)),null),"FRESH_COMPATIBLE_JOINT_REQUIRED");
        Outcome staleResult=evaluate("N-05",mappings(mapping("q",A)),verified);
        noData(staleResult,"FRESH_COMPATIBLE_JOINT_REQUIRED");assertTrue(staleResult.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));
    }
    @Test void independentDeclarationDigestAndUtcAgeBoundary()throws Exception{
        Receipt r=receipt(row(0,"q",A,"1"));
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(String v:new String[]{"gsc-joint-owner-declaration-v1",WS.toString(),P.toString(),CFG.toString(),CATALOG,"example.com","DOMAIN",
            h("sc-domain:example.com"),"2026-03-01","2026-04-25","America/Los_Angeles","WEB","OVERALL","FINAL","USA","DESKTOP",
            "QUERY_PAGE_DAY_COUNTRY_DEVICE","true","gsc-query-page-day-fixed-nine-v1","false"}){
            byte[] data=v.getBytes(StandardCharsets.UTF_8);out.writeInt(data.length);out.write(data);
        }
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())),declarationSha(r));
        assertEquals(declarationSha(r),declarationSha(receipt(row(2,"different",B,"9"))));
        assertNotEquals(r.normalizedSha256(),receipt(row(2,"different",B,"9")).normalizedSha256());
        var at=context(PREVIEW.plusSeconds(86400),1);assertTrue(verify(at,snapshot(r,at),confirmed(r)).fresh());
        var late=context(PREVIEW.plusSeconds(86401),1);assertFalse(verify(late,snapshot(r,late),confirmed(r)).fresh());
        var nanos=context(PREVIEW.plusSeconds(86400).plusNanos(1),1);assertFalse(verify(nanos,snapshot(r,nanos),confirmed(r)).fresh());
        var historical=context(PREVIEW.plus(Duration.ofDays(700)),90);assertFalse(verify(historical,snapshot(r,historical),confirmed(r)).fresh());
        LocalDate fall=LocalDate.of(2026,9,13),fallEnd=fall.plusDays(55);Instant fallPreview=Instant.parse("2026-11-08T08:00:00Z");
        var binding=new Binding(WS,P,CFG,CATALOG,"example.com");
        var metadata=new Metadata(PropertyKind.DOMAIN,"sc-domain:example.com",fall,fallEnd,PACIFIC.getId(),"WEB","OVERALL","FINAL","USA",Device.DESKTOP,GRAIN,true);
        Receipt fallR=new GscQueryPageDayCsvParser(binding,Clock.fixed(fallPreview,ZoneOffset.UTC)).parse(metadata,HEADER.getBytes(StandardCharsets.UTF_8));
        assertEquals(fallPreview,fallR.observationAt());
        Context fallC=context(fallPreview.plusSeconds(86400),1);
        Snapshot fallS=snapshot(fallR,fallC,declarationSha(fallR),"FRESH",SOURCE_TRUST,fallPreview.plusSeconds(1),fallPreview,IMPORT,"DOMAIN","USA",fallR.normalizedSha256());
        assertTrue(verify(fallC,fallS,new Confirmed(IMPORT,fallR.normalizedSha256(),true,fallPreview,fallPreview.plusSeconds(1),fallR)).fresh());
    }
    @Test void forgedSnapshotAndConfirmationFailClosed(){
        Receipt r=receipt(row(0,"q",A,"1"));Context c=context(PLAN,90);Snapshot s=snapshot(r,c);Confirmed q=confirmed(r);
        assertTrue(verify(c,s,q).fresh());
        List<Snapshot> forged=List.of(
            snapshot(r,c,"f".repeat(64),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW,IMPORT,"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"STALE",SOURCE_TRUST,CONFIRMED,PREVIEW,IMPORT,"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH","FIXTURE_ONLY",CONFIRMED,PREVIEW,IMPORT,"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED.plusSeconds(2),PREVIEW,IMPORT,"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW.plusSeconds(1),IMPORT,"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW,UUID.randomUUID(),"DOMAIN","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW,IMPORT,"URL_PREFIX","USA",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW,IMPORT,"DOMAIN","GBR",r.normalizedSha256()),
            snapshot(r,c,declarationSha(r),"FRESH",SOURCE_TRUST,CONFIRMED,PREVIEW,IMPORT,"DOMAIN","USA","f".repeat(64)));
        for(Snapshot bad:forged)assertThrows(IllegalArgumentException.class,()->verify(c,bad,q));
        for(Confirmed bad:List.of(new Confirmed(IMPORT,r.normalizedSha256(),false,PREVIEW,CONFIRMED,r),
            new Confirmed(IMPORT,"f".repeat(64),true,PREVIEW,CONFIRMED,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,PREVIEW,PREVIEW.plusSeconds(900),r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,PREVIEW.minusSeconds(1),CONFIRMED,r),
            new Confirmed(UUID.randomUUID(),r.normalizedSha256(),true,PREVIEW,CONFIRMED,r)))
            assertThrows(IllegalArgumentException.class,()->verify(c,s,bad));
        Context foreign=new Context(UUID.randomUUID(),P,CFG,CATALOG,"example.com",PLAN,90,IMPORT);
        assertThrows(IllegalArgumentException.class,()->verify(foreign,s,q));
        Context wrongCfg=new Context(WS,P,UUID.randomUUID(),CATALOG,"example.com",PLAN,90,IMPORT);
        assertThrows(IllegalArgumentException.class,()->verify(wrongCfg,s,q));
    }
    private static Receipt copy(Receipt r,List<Row> rows,String digest){
        return new Receipt(r.revision(),r.sourceVersion(),r.sourceTrust(),r.workspaceId(),r.projectId(),r.configVersionId(),r.catalogVersionId(),
            r.expectedDomain(),r.propertyKind(),r.sitePropertySha256(),r.dateStart(),r.dateEnd(),r.sourceTimeZone(),r.searchType(),r.scope(),
            r.dataStateDeclared(),r.country(),r.device(),r.grain(),r.confirmOnlyDeclaredFilters(),r.csvFormatRevision(),r.reportedCtrConsistencyVerified(),
            r.coverage(),r.populationCoverageKnown(),r.authorizesMetricPass(),r.rawFileSha256(),r.rawFileBytes(),rows.size(),rows.size(),rows,digest);
    }
    @Test void forgedTypedReceiptRejectedEvenWithRecomputedDigest(){
        Receipt valid=receipt(row(0,"q",A,"1"));Row r=valid.rows().getFirst();Context c=context(PLAN,90);
        List<Row> invalid=List.of(
            new Row(2,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,null,null,List.of()),
            new Row(1,START.minusDays(1),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,null,null,List.of()),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),"GBR",r.device(),null,1L,null,null,List.of()),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),Device.MOBILE,null,1L,null,null,List.of()),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,0L,null,null,List.of()),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,null,null,List.of(Metric.IMPRESSIONS)),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,null,null,null,List.of(Metric.POSITION,Metric.CTR)),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),2L,1L,null,null,List.of()),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,new BigDecimal("0.1"),null,List.of(Metric.CLICKS)),
            new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,null,new BigDecimal("0.9"),List.of()));
        for(Row row:invalid){
            Receipt pre=copy(valid,List.of(row),null), forged=copy(valid,List.of(row),GscQueryPageDayCsvParser.normalizedSha(pre));
            assertThrows(IllegalArgumentException.class,()->verify(c,snapshot(forged,c),confirmed(forged)));
        }
        Row dup=new Row(2,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,1L,null,null,List.of());
        Receipt pre=copy(valid,List.of(r,dup),null),forged=copy(valid,List.of(r,dup),GscQueryPageDayCsvParser.normalizedSha(pre));
        assertThrows(IllegalArgumentException.class,()->verify(c,snapshot(forged,c),confirmed(forged)));
        Row changed=new Row(1,r.date(),r.querySha256(),r.urlSha256(),r.country(),r.device(),null,2L,null,null,List.of());
        Receipt wrongDigest=copy(valid,List.of(changed),valid.normalizedSha256());
        assertThrows(IllegalArgumentException.class,()->verify(c,snapshot(wrongDigest,c),confirmed(wrongDigest)));
    }
}
