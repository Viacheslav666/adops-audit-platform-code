package ru.adops.app;

import org.junit.jupiter.api.Test;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import static ru.adops.app.LighthouseStoredEvaluator.*;

class LighthouseStoredEvaluatorTest {
    static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),
        P=UUID.fromString("00000000-0000-0000-0000-000000000002"),CFG=UUID.fromString("00000000-0000-0000-0000-000000000003"),
        IMPORT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    static final Instant OBSERVED=Instant.parse("2026-04-25T07:00:00.123456Z"),
        PREVIEW=OBSERVED.plusSeconds(3600),EXPIRES=PREVIEW.plusSeconds(900),IMPORTED=PREVIEW.plusSeconds(30),PLAN=OBSERVED.plusSeconds(7200);
    static String h(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new AssertionError(e);}}
    static Item item(int ordinal,String literal){return new Item(ordinal,h(literal),100,1);}
    static AuditSummary empty(AuditKind kind){return new AuditSummary(kind,State.MEASURED,0,0,0,0,0,List.of());}
    static AuditSummary unknown(AuditKind kind,State state){return new AuditSummary(kind,state,null,null,null,null,null,List.of());}
    static AuditSummary measured(AuditKind kind,int reported,int zero,int unsupported,int limited,Item... items){
        return new AuditSummary(kind,State.MEASURED,reported,items.length,zero,unsupported,limited,List.of(items));
    }
    static Receipt receipt(AuditSummary... audits){
        return receiptAt(OBSERVED,List.of(audits));
    }
    static Receipt receiptAt(Instant observed,List<AuditSummary> audits){
        Receipt r=new Receipt(REVISION,SOURCE_VERSION,SOURCE_TRUST,WS,P,CFG,CATALOG,"example.com",DeclaredOrigin.NATIVE_LOCAL,h("page"),
            observed,h("raw"),300,"mobile",new ConfiguredViewport(412,823,1750),false,false,audits,null);
        return copy(r,r.audits(),LighthouseNativeReportParser.normalizedSha(r));
    }
    static Receipt copy(Receipt r,List<AuditSummary> audits,String digest){
        return new Receipt(r.normalizerRevision(),r.sourceVersion(),r.sourceTrust(),r.workspaceId(),r.projectId(),r.configVersionId(),r.catalogVersionId(),
            r.expectedDomain(),r.declaredOrigin(),r.pageUrlSha256(),r.observedAt(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),
            r.populationCoverageKnown(),r.authorizesMetricPass(),audits,digest);
    }
    static Context context(Instant plan,int age){return new Context(WS,P,CFG,CATALOG,"example.com",plan,age,IMPORT);}
    static Confirmed proof(Receipt r){return new Confirmed(IMPORT,r.normalizedSha256(),true,true,PREVIEW,EXPIRES,IMPORTED,r);}
    static Snapshot snapshot(Receipt r,Context c){
        return snapshot(r,c,declarationSha(r),r.normalizedSha256(),freshness(r,c),SOURCE_TRUST,IMPORTED,r.observedAt(),IMPORT,r.declaredOrigin(),
            r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),summaries(r),false,false);
    }
    private static String freshness(Receipt r,Context c){return Duration.between(r.observedAt(),c.plannedAt()).compareTo(Duration.ofDays(c.maxAgeDays()))<=0?"FRESH":"STALE";}
    static Snapshot snapshot(Receipt r,Context c,String binding,String normalized,String fresh,String trust,Instant importedAt,Instant observedAt,UUID importId,
                             DeclaredOrigin origin,String page,String raw,int rawBytes,String factor,ConfiguredViewport viewport,List<AuditMeta> audits,boolean population,boolean pass){
        return new Snapshot(SOURCE,importId,c.configVersionId(),r.sourceVersion(),r.normalizerRevision(),binding,normalized,importedAt,observedAt,AGE_BASIS,fresh,
            trust,r.expectedDomain(),origin,page,raw,rawBytes,factor,viewport,audits,population,pass);
    }
    static Verified verified(Receipt r){Context c=context(PLAN,90);return verify(c,snapshot(r,c),proof(r));}
    static Receipt emptyReport(){return receipt(empty(AuditKind.JS_UNUSED),empty(AuditKind.CSS_UNUSED),empty(AuditKind.IMAGE_RESPONSIVE));}
    private static void noData(Outcome result,String reason){
        assertEquals("NO_DATA",result.verdict());assertEquals(List.of(reason),result.reasonCodes());assertFalse(result.complete());assertFalse(result.authorizesMetricPass());
        assertTrue(result.evidence().isEmpty());assertEquals(0,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());
        assertEquals(result.missingSources().stream().sorted().toList(),result.missingSources());
    }
    @Test void allThreeMeasuredEmptyOnlyDiagnosticAvailabilityNotPositiveBytes(){
        Verified v=verified(emptyReport());
        for(String id:List.of("M-13","M-14","M-17"))noData(evaluate(id,v),"NO_RETAINED_LIGHTHOUSE_RESOURCE");
        Outcome s=evaluate("S-04",v);
        assertEquals("PARTIAL",s.verdict());assertEquals(List.of("RETAINED_LIGHTHOUSE_DIAGNOSTIC_AVAILABILITY"),s.reasonCodes());
        assertEquals(List.of(new Ref(AUDIT_KIND,1),new Ref(AUDIT_KIND,2),new Ref(AUDIT_KIND,3)),s.evidence());
        assertEquals(3,s.matchedEvidenceCount());assertEquals(0,s.omittedEvidenceCount());assertFalse(s.complete());assertFalse(s.authorizesMetricPass());
        assertEquals(List.of("EXPECTED_TEMPLATE_DEVICE_INVENTORY","INDEPENDENT_TRANSFER_VALIDATION","UNCOVERED_TEMPLATE_DEVICE_MEASUREMENTS"),s.missingSources());
        for(int ordinal=1;ordinal<=3;ordinal++){
            AuditMeta metadata=auditEvidence(v,ordinal);
            assertEquals(AuditKind.values()[ordinal-1],metadata.auditKind());assertEquals(State.MEASURED,metadata.state());
            assertEquals(0,metadata.retainedItemCount().intValue());
        }
        assertThrows(IllegalArgumentException.class,()->resourceEvidence(v,1));
        assertThrows(IllegalArgumentException.class,()->auditEvidence(v,0));
    }
    @Test void unavailableOrMissingNeverCreatesZeroOrFabricatedMetadata(){
        for(State state:List.of(State.MISSING,State.UNAVAILABLE)){
            Verified v=verified(receipt(empty(AuditKind.JS_UNUSED),unknown(AuditKind.CSS_UNUSED,state),empty(AuditKind.IMAGE_RESPONSIVE)));
            noData(evaluate("M-14",v),"LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE");noData(evaluate("M-13",v),"NO_RETAINED_LIGHTHOUSE_RESOURCE");
            noData(evaluate("S-04",v),"LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE");
            assertNull(v.snapshot().lighthouseAudits().get(1).reportedItemCount());assertNull(v.snapshot().lighthouseAudits().get(1).retainedItemCount());
            assertThrows(IllegalArgumentException.class,()->auditEvidence(v,1));assertThrows(IllegalArgumentException.class,()->resourceEvidence(v,501));
        }
        for(String id:SUPPORTED){
            Outcome missing=evaluate(id,null);noData(missing,"FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED");
            assertTrue(missing.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));
        }
        assertThrows(IllegalArgumentException.class,()->evaluate("S-07",null));
    }
    @Test void originalSlotsBoundariesHolesDuplicatesAndNoByteAggregation(){
        Receipt r=receipt(measured(AuditKind.JS_UNUSED,500,498,0,0,item(1,"duplicate"),item(500,"duplicate")),
            measured(AuditKind.CSS_UNUSED,500,0,498,0,item(1,"duplicate"),item(500,"other")),
            measured(AuditKind.IMAGE_RESPONSIVE,500,498,0,0,item(1,"image"),item(500,"image")));
        Verified v=verified(r);
        int[][] expected={{1,500},{501,1000},{1001,1500}};
        String[] ids={"M-13","M-14","M-17"};
        String[] reasons={"RETAINED_UNUSED_JS_DIAGNOSTIC_CANDIDATE","RETAINED_UNUSED_CSS_DIAGNOSTIC_CANDIDATE","RETAINED_RESPONSIVE_IMAGE_SIZE_CANDIDATE"};
        for(int index=0;index<3;index++){
            var o=evaluate(ids[index],v);assertEquals("PARTIAL",o.verdict());assertEquals(List.of(reasons[index]),o.reasonCodes());
            assertEquals(List.of(new Ref(RESOURCE_KIND,expected[index][0]),new Ref(RESOURCE_KIND,expected[index][1])),o.evidence());
            assertEquals(2,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());
            for(int j=0;j<2;j++){
                Resource row=resourceEvidence(v,expected[index][j]);
                assertEquals(AuditKind.values()[index],row.auditKind());assertEquals(j==0?1:500,row.ordinal());assertEquals(100,row.totalBytes());assertEquals(1,row.wastedBytes());
                assertEquals(r.audits().get(index).items().get(j).resourceUrlSha256(),row.resourceUrlSha256());
            }
        }
        assertEquals(resourceEvidence(v,1).resourceUrlSha256(),resourceEvidence(v,500).resourceUrlSha256());
        assertNotEquals(new Ref(RESOURCE_KIND,1),new Ref(RESOURCE_KIND,500));
        for(int slot:List.of(0,2,499,502,999,1002,1499,1501))
            assertThrows(IllegalArgumentException.class,()->resourceEvidence(v,slot));
        assertThrows(IllegalArgumentException.class,()->slot(AuditKind.JS_UNUSED,501));
        assertThrows(IllegalArgumentException.class,()->new Ref("QUERY_PAGE_DAY",1));
        assertEquals(3,evaluate("S-04",v).matchedEvidenceCount());
    }
    @Test void fullHundredOriginalRowsNoTruncationOrReordering(){
        Item[] rows=new Item[100];for(int i=0;i<100;i++)rows[i]=new Item(i*4+1,h("same"),100,100-i);
        var a=measured(AuditKind.JS_UNUSED,500,300,50,50,rows);
        Verified v=verified(receipt(a,empty(AuditKind.CSS_UNUSED),empty(AuditKind.IMAGE_RESPONSIVE)));
        Outcome result=evaluate("M-13",v);
        assertEquals(100,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());
        assertEquals(Arrays.stream(rows).map(x->new Ref(RESOURCE_KIND,x.ordinal())).toList(),result.evidence());
        assertEquals(50,v.snapshot().lighthouseAudits().getFirst().omittedLimitCount().intValue());
        assertEquals(397,result.evidence().getLast().ordinal());assertEquals(1,resourceEvidence(v,397).wastedBytes());
        assertThrows(IllegalArgumentException.class,()->resourceEvidence(v,400));
    }
    @Test void freshnessFromObservedNotImportAndStrictUtcMicrosecondBoundary(){
        Receipt r=receipt(measured(AuditKind.JS_UNUSED,1,0,0,0,item(1,"a")),empty(AuditKind.CSS_UNUSED),empty(AuditKind.IMAGE_RESPONSIVE));
        Context exact=context(OBSERVED.plusSeconds(86400),1);assertTrue(verify(exact,snapshot(r,exact),proof(r)).fresh());
        Context late=context(OBSERVED.plusSeconds(86400).plusNanos(1000),1);Verified stale=verify(late,snapshot(r,late),proof(r));assertFalse(stale.fresh());
        for(String id:SUPPORTED)noData(evaluate(id,stale),"FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED");
        assertThrows(IllegalArgumentException.class,()->resourceEvidence(stale,1));assertThrows(IllegalArgumentException.class,()->auditEvidence(stale,1));
        Context afterDay=context(OBSERVED.plusSeconds(86401),1);assertFalse(verify(afterDay,snapshot(r,afterDay),proof(r)).fresh());
        Context old=context(OBSERVED.plus(Duration.ofDays(700)),90);assertFalse(verify(old,snapshot(r,old),proof(r)).fresh());
        assertThrows(IllegalArgumentException.class,()->context(PLAN.plusNanos(1),90));
        assertThrows(IllegalArgumentException.class,()->context(PLAN,0));assertThrows(IllegalArgumentException.class,()->context(PLAN,91));
    }
    private static void token(ByteArrayOutputStream out,String value)throws Exception{
        byte[] raw=value.getBytes(StandardCharsets.UTF_8);out.write(("V"+raw.length+":").getBytes(StandardCharsets.US_ASCII));out.write(raw);out.write(';');
    }
    @Test void independentDeclarationDigestAndNormalizedSeparateAuditBinding()throws Exception{
        Receipt r=emptyReport();var out=new ByteArrayOutputStream();
        for(String value:new String[]{"lighthouse-owner-declaration-v1",WS.toString(),P.toString(),CFG.toString(),CATALOG,"example.com",
            "lighthouse-native-report-v1","12.8.2","OWNER_UPLOADED_UNVERIFIED","NATIVE_LOCAL",h("page"),"2026-04-25T07:00:00.123456Z",
            h("raw"),"300","mobile","412","823","1750","false","false"})token(out,value);
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toByteArray())),declarationSha(r));
        Receipt changed=receipt(measured(AuditKind.JS_UNUSED,1,0,0,0,item(1,"new")),empty(AuditKind.CSS_UNUSED),empty(AuditKind.IMAGE_RESPONSIVE));
        // Typed synthetic fixtures intentionally keep raw hash identical to test separation of declaration/retained normalized content.
        assertEquals(declarationSha(r),declarationSha(changed));assertNotEquals(r.normalizedSha256(),changed.normalizedSha256());
        assertFalse(r.toString().contains(r.pageUrlSha256()));assertFalse(verified(r).toString().contains(r.normalizedSha256()));
    }
    @Test void forgedSnapshotEvenWithValidReceiptDigestFails(){
        Receipt r=emptyReport();Context c=context(PLAN,90);Snapshot s=snapshot(r,c);assertTrue(verify(c,s,proof(r)).fresh());
        var metas=summaries(r);var differentMetas=List.of(new AuditMeta(AuditKind.JS_UNUSED,State.MISSING,null,null,null,null,null),metas.get(1),metas.get(2));
        List<Snapshot> forged=List.of(
            snapshot(r,c,h("bad"),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),h("bad"),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"STALE",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH","FIXTURE_ONLY",IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED.plusSeconds(1),OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED.plusSeconds(1),IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,UUID.randomUUID(),r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,DeclaredOrigin.PSI_NATIVE_LHR_EXPORT,h("different-page"),h("different-raw"),1,"desktop",new ConfiguredViewport(1,1,1),metas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),differentMetas,false,false),
            snapshot(r,c,declarationSha(r),r.normalizedSha256(),"FRESH",SOURCE_TRUST,IMPORTED,OBSERVED,IMPORT,r.declaredOrigin(),r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),metas,true,true));
        for(Snapshot bad:forged)assertThrows(IllegalArgumentException.class,()->verify(c,bad,proof(r)));
        for(Context wrong:List.of(new Context(UUID.randomUUID(),P,CFG,CATALOG,"example.com",PLAN,90,IMPORT),
            new Context(WS,UUID.randomUUID(),CFG,CATALOG,"example.com",PLAN,90,IMPORT),new Context(WS,P,UUID.randomUUID(),CATALOG,"example.com",PLAN,90,IMPORT),
            new Context(WS,P,CFG,CATALOG,"other.example.com",PLAN,90,IMPORT),new Context(WS,P,CFG,CATALOG,"example.com",PLAN,90,UUID.randomUUID())))
            assertThrows(IllegalArgumentException.class,()->verify(wrong,s,proof(r)));
        assertThrows(IllegalArgumentException.class,()->new Context(WS,P,CFG,"wrong-catalog","example.com",PLAN,90,IMPORT));
    }
    @Test void incorrectConfirmationTtlScopeAndForgedNormalizedRowsFail(){
        Receipt r=emptyReport();Context c=context(PLAN,90);Snapshot s=snapshot(r,c);
        List<Confirmed> bad=List.of(
            new Confirmed(IMPORT,r.normalizedSha256(),false,true,PREVIEW,EXPIRES,IMPORTED,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,false,PREVIEW,EXPIRES,IMPORTED,r),
            new Confirmed(IMPORT,h("bad"),true,true,PREVIEW,EXPIRES,IMPORTED,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,true,PREVIEW,EXPIRES.plusSeconds(1),IMPORTED,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,true,PREVIEW,EXPIRES.minusSeconds(1),IMPORTED,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,true,PREVIEW,EXPIRES,EXPIRES,r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,true,PREVIEW,EXPIRES,PREVIEW.minusSeconds(1),r),
            new Confirmed(IMPORT,r.normalizedSha256(),true,true,PLAN.plusSeconds(1),PLAN.plusSeconds(901),PLAN.plusSeconds(2),r),
            new Confirmed(UUID.randomUUID(),r.normalizedSha256(),true,true,PREVIEW,EXPIRES,IMPORTED,r));
        for(Confirmed p:bad)assertThrows(IllegalArgumentException.class,()->verify(c,s,p));
        Receipt future=receiptAt(PREVIEW.plusSeconds(1),r.audits());
        assertThrows(IllegalArgumentException.class,()->verify(c,snapshot(future,c),proof(future)));
        var changed=List.of(measured(AuditKind.JS_UNUSED,1,0,0,0,item(1,"forged")),r.audits().get(1),r.audits().get(2));
        Receipt staleDigest=copy(r,changed,r.normalizedSha256());
        assertThrows(IllegalArgumentException.class,()->verify(c,snapshot(staleDigest,c),proof(staleDigest)));
        assertThrows(RuntimeException.class,()->new AuditSummary(AuditKind.JS_UNUSED,State.MISSING,0,0,0,0,0,List.of()));
        assertThrows(RuntimeException.class,()->new Item(1,h("a"),1,2));
    }
}
