package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.*;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParserTest;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.LighthouseDeliveryStoredEvaluator.*;

/** All fixtures are local synthetic V048 masked bytes, not actual delivery measurements. */
class LighthouseDeliveryStoredEvaluatorTest {
    private static final ObjectMapper J=new ObjectMapper();
    private static final UUID WS=LighthouseDeliveryReportParserTest.WS,PROJECT=LighthouseDeliveryReportParserTest.PROJECT,CONFIG=LighthouseDeliveryReportParserTest.CONFIG,
        PREVIEW=LighthouseDeliveryReportParserTest.RECEIPT_ID,IMPORT=new UUID(0,5);
    private static final Instant PARSED=LighthouseDeliveryReportParserTest.PARSED,PREVIEW_AT=PARSED.plusSeconds(5),IMPORTED=PREVIEW_AT.plusSeconds(60),PLAN=Instant.parse("2026-01-31T00:00:00.123456Z");
    private static final String ORIGIN="https://example.com",ORIGIN_HASH=LighthouseDeliveryReportParser.shaUtf8(ORIGIN),A="a".repeat(64),B="b".repeat(64);
    private static final Binding BINDING=new Binding(WS,PROJECT,CONFIG,LighthouseDeliveryReportParser.CATALOG,ORIGIN);
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(LighthouseDeliveryReportParserTest.fixtureBytes());}
    private static Context context(Instant planAt,int maxAge){return new Context(WS,PROJECT,CONFIG,LighthouseDeliveryReportParser.CATALOG,IMPORT,planAt,maxAge,ORIGIN_HASH);}
    private static Receipt receipt(ObjectNode raw)throws Exception{return receipt(raw,PARSED);}
    private static Receipt receipt(ObjectNode raw,Instant at)throws Exception{return LighthouseDeliveryReportParser.parse(BINDING,PREVIEW,at,J.writeValueAsBytes(raw));}
    private static String stamp(Instant at){return LighthouseDeliveryReportParser.timestamp(at);}
    private static ObjectNode envelope(Receipt r,Context c){
        ObjectNode env=J.createObjectNode();ObjectNode s=env.putObject("source");
        s.put("source",SOURCE);s.put("importId",c.importId().toString());s.put("configVersionId",c.configVersionId().toString());
        s.put("sourceVersion",r.sourceVersion());s.put("normalizerRevision",r.normalizerRevision());s.put("bindingRevision",r.bindingRevision());
        s.put("normalizedSha256",r.normalizedSha256());s.put("importedAt",stamp(IMPORTED));s.put("observationAt",r.observedAt());s.put("ageBasis",AGE_BASIS);
        s.put("freshness",Instant.parse(r.observedAt()).isBefore(c.threshold())?"STALE":"FRESH");s.put("sourceTrust",r.sourceTrust());s.put("populationCoverageKnown",false);s.put("authorizesMetricPass",false);
        s.set("receiptSummary",LighthouseDeliveryReportParser.summary(r));env.set("receipt",J.valueToTree(r));
        ObjectNode proof=env.putObject("proof");proof.put("previewId",r.receiptId().toString());proof.put("previewCreatedAt",stamp(PREVIEW_AT));proof.put("previewExpiresAt",stamp(PREVIEW_AT.plusSeconds(900)));
        String hash=LighthouseDeliveryReportParser.previewHash(r,"owner-é",PREVIEW_AT,PREVIEW_AT.plusSeconds(900));
        proof.put("previewHash",hash);proof.put("importCreatedAt",stamp(IMPORTED));proof.put("requestSha256",LighthouseDeliveryReportParser.confirmHash(WS,PROJECT,"owner-é","fixture-key-12345678",PREVIEW,hash));
        return env;
    }
    private static Verified verified(ObjectNode raw,Context c)throws Exception{return LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(receipt(raw),c));}
    private static Verified verified(ObjectNode raw)throws Exception{return verified(raw,context(PLAN,90));}
    private static List<Integer> ordinals(Outcome o){return o.evidence().stream().map(Ref::ordinal).toList();}
    private static ObjectNode audit(ObjectNode raw,int ordinal){return (ObjectNode)raw.get("audits").get(ordinal);}
    private static void noData(Outcome o,String reason){
        assertEquals("NO_DATA",o.verdict());assertEquals(List.of(reason),o.reasonCodes());assertEquals(0,o.matchedEvidenceCount());assertEquals(0,o.omittedEvidenceCount());
        assertTrue(o.evidence().isEmpty());assertFalse(o.complete());assertFalse(o.authorizesMetricPass());assertEquals("COMPLETED",o.status());
    }
    @Test void exactSourceAndDirectRowsPreserveOccurrencesAndTtl(){
        var c=context(PLAN,90);var r=LighthouseDeliveryReportParserTest.fixedReceipt();var v=LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(r,c));
        assertEquals(15,J.valueToTree(v.snapshot()).size());assertEquals(28,v.snapshot().receiptSummary().size());
        for(var a:v.snapshot().receiptSummary().get("audits"))assertFalse(a.has("items"));
        assertEquals(v.snapshot(),LighthouseDeliveryStoredReceiptDecoder.snapshot(J.valueToTree(v.snapshot())));
        var result=evaluate(RULE,v);
        assertEquals("PARTIAL",result.verdict());assertEquals("COMPLETED",result.status());assertFalse(result.complete());assertFalse(result.authorizesMetricPass());
        assertEquals(List.of(POSITIVE),result.reasonCodes());assertEquals(List.of("AMP_VALIDATION","BACKUP_OWNER_EVIDENCE","CACHE_POLICY_AND_EFFECTIVENESS","COMPRESSION_HEADERS_AND_ACTUAL_SAVINGS","INDEPENDENT_REPORT_VERIFICATION","MALWARE_OWNER_EVIDENCE","REPRESENTATIVE_COVERAGE"),result.missingSources());
        assertEquals(List.of(1,4,501,502),ordinals(result));assertEquals(4,result.matchedEvidenceCount());assertEquals(0,result.omittedEvidenceCount());
        var a=evidence(v,1);var b=evidence(v,4);assertEquals(a.resourceUrlSha256(),b.resourceUrlSha256());assertNull(a.cacheLifetimeMs());
        var ttl=evidence(v,501);assertEquals(1,ttl.ordinal());assertEquals("CACHE_TTL",ttl.auditKind());assertEquals(Long.valueOf(0),ttl.cacheLifetimeMs());assertEquals(Long.valueOf(315360000000L),evidence(v,502).cacheLifetimeMs());
        for(int slot:ordinals(result)){var row=evidence(v,slot);assertEquals(6,J.valueToTree(row).size());assertEquals(row,parseRow(J.valueToTree(row)));}
        assertThrows(IllegalArgumentException.class,()->evidence(v,2));assertThrows(IllegalArgumentException.class,()->evidence(v,500));assertThrows(IllegalArgumentException.class,()->evidence(v,503));
        assertThrows(IllegalArgumentException.class,()->evaluate("M-13",v));assertThrows(IllegalArgumentException.class,()->evidence(null,1));
        var s=v.snapshot().receiptSummary();((ObjectNode)s).put("pageUrlSha256",B);assertEquals(r.pageUrlSha256(),v.snapshot().receiptSummary().get("pageUrlSha256").textValue());
    }
    private static ObjectNode many(int nText,int nCache)throws Exception{
        var raw=fixture();int[] counts={nText,nCache};
        for(int a=0;a<2;a++){
            var audit=audit(raw,a);var template=((ObjectNode)audit.get("items").get(0)).deepCopy();
            int n=counts[a];audit.put("reportedItemCount",500).put("retainedItemCount",n).put("omittedZeroCount",0).put("omittedUnsupportedCount",500-n).put("omittedLimitCount",0);
            if(n==100)audit.put("omittedUnsupportedCount",200).put("omittedLimitCount",200);
            var items=audit.putArray("items");for(int i=1;i<=n;i++)items.add(template.deepCopy().put("ordinal",i*3).put("resourceUrlSha256",A));
        }
        return raw;
    }
    @Test void fairAlternatingCapAndStableSlotOrderAllRetainedCount()throws Exception{
        var all=verified(many(100,100));var outcome=evaluate(RULE,all);assertEquals(200,outcome.matchedEvidenceCount());assertEquals(100,outcome.evidence().size());assertEquals(100,outcome.omittedEvidenceCount());
        assertEquals(java.util.stream.IntStream.concat(java.util.stream.IntStream.rangeClosed(1,50).map(i->i*3),java.util.stream.IntStream.rangeClosed(1,50).map(i->500+i*3)).boxed().toList(),ordinals(outcome));
        assertEquals(A,evidence(all,3).resourceUrlSha256());assertEquals(A,evidence(all,503).resourceUrlSha256());
        for(int[] sizes:List.of(new int[]{99,1},new int[]{100,0},new int[]{0,100},new int[]{100,1},new int[]{1,100},new int[]{72,60})){
            var v=verified(many(sizes[0],sizes[1]));var o=evaluate(RULE,v);
            assertEquals(sizes[0]+sizes[1],o.matchedEvidenceCount());assertEquals(Math.min(100,sizes[0]+sizes[1]),o.evidence().size());assertEquals(Math.max(0,sizes[0]+sizes[1]-100),o.omittedEvidenceCount());
            int expectedText=Math.min(sizes[0],Math.max(50,100-sizes[1]));
            assertEquals(expectedText,(int)o.evidence().stream().filter(x->x.ordinal()<=500).count());
            assertEquals(o,evaluate(RULE,v));assertEquals(ordinals(o).stream().sorted().toList(),ordinals(o));
        }
        assertThrows(IllegalArgumentException.class,()->new Outcome("PARTIAL",outcome.reasonCodes(),outcome.missingSources(),List.of(new Ref(KIND,3)),200,199));
    }
    @Test void exactAbsentStaleAndMeasuredEmptyUnavailableMissing()throws Exception{
        var missing=evaluate(RULE,null);noData(missing,SOURCE_MISSING);assertTrue(missing.missingSources().contains("FRESH_COMPATIBLE_IMPORT"));
        var stale=verified(fixture(),context(PLAN.plusNanos(1000),90));assertEquals(missing,evaluate(RULE,stale));
        assertEquals(missing,evaluate(RULE,verified(fixture(),context(PLAN,29))));assertThrows(IllegalArgumentException.class,()->evidence(stale,1));
        assertEquals("PARTIAL",evaluate(RULE,verified(fixture(),context(PLAN,30))).verdict()); // Inclusive exact microsecond cutoff.
        var raw=many(0,0);var empty=evaluate(RULE,verified(raw));noData(empty,NO_WITNESS);assertTrue(empty.missingSources().contains("RETAINED_POSITIVE_DELIVERY_DIAGNOSTIC"));
        for(int i=0;i<2;i++)audit(raw,i).put("reportedItemCount",0).put("omittedUnsupportedCount",0);
        assertEquals(empty,evaluate(RULE,verified(raw))); // Actual MEASURED-empty, distinct from all omitted.
        for(int i=0;i<2;i++){
            ObjectNode a=audit(raw,i);a.put("state",i==0?"MISSING":"UNAVAILABLE");
            for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))a.putNull(k);
        }
        var absentAudits=verified(raw);assertEquals(empty,evaluate(RULE,absentAudits));assertEquals("MISSING",absentAudits.receipt().audits().getFirst().state());assertEquals("UNAVAILABLE",absentAudits.receipt().audits().getLast().state());
    }
    @Test void authoritativeChronologyIndependentObservationAndParsingAndExpiry()throws Exception{
        var c=context(PLAN,90);var raw=fixture();raw.put("observedAt",stamp(PARSED.plusSeconds(1)));var r=receipt(raw);
        assertEquals("PARTIAL",evaluate(RULE,LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(r,c))).verdict());
        var exact=fixture();exact.put("observedAt",stamp(PREVIEW_AT));assertEquals("PARTIAL",evaluate(RULE,LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(receipt(exact,PREVIEW_AT),c))).verdict());
        var tooLate=fixture();tooLate.put("observedAt",stamp(PREVIEW_AT.plusNanos(1000)));
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(receipt(tooLate),c)));
        var parsedLate=receipt(fixture(),PREVIEW_AT.plusNanos(1000));assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,envelope(parsedLate,c)));
        var env=envelope(r,c);var bad=env.deepCopy();((ObjectNode)bad.get("proof")).put("previewExpiresAt",stamp(PREVIEW_AT.plusSeconds(901)));
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,bad));
        var badImport=env.deepCopy();((ObjectNode)badImport.get("source")).put("importedAt",stamp(PREVIEW_AT.plusSeconds(900)));((ObjectNode)badImport.get("proof")).put("importCreatedAt",stamp(PREVIEW_AT.plusSeconds(900)));
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,badImport));
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(context(IMPORTED.minusNanos(1000),90),env));
        assertThrows(IllegalArgumentException.class,()->context(PLAN.plusNanos(1),90));
    }
    @Test void strictSourceSummaryFullReceiptAndPrivateProofNoForgedSnapshot()throws Exception{
        var c=context(PLAN,90);var env=envelope(receipt(fixture()),c);
        var wrongScope=new Context(UUID.randomUUID(),PROJECT,CONFIG,LighthouseDeliveryReportParser.CATALOG,IMPORT,PLAN,90,ORIGIN_HASH);
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(wrongScope,env));
        var wrongOrigin=new Context(WS,PROJECT,CONFIG,LighthouseDeliveryReportParser.CATALOG,IMPORT,PLAN,90,B);
        assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(wrongOrigin,env));
        var source=(ObjectNode)env.get("source");
        for(String field:List.of("sourceTrust","normalizedSha256","freshness","receiptSummary","populationCoverageKnown","authorizesMetricPass","importId","configVersionId")){
            var forged=env.deepCopy();var f=(ObjectNode)forged.get("source");
            switch(field){
                case "sourceTrust"->f.put(field,"VERIFIED");case "normalizedSha256"->f.put(field,B);case "freshness"->f.put(field,"STALE");
                case "receiptSummary"->f.set(field,env.get("receipt"));case "populationCoverageKnown","authorizesMetricPass"->f.put(field,true);
                case "importId"->f.put(field,PREVIEW.toString());case "configVersionId"->f.put(field,UUID.randomUUID().toString());default->throw new AssertionError();
            }
            assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,forged));
        }
        var extra=source.deepCopy();extra.putNull("declaredProjectHostSha256");assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.snapshot(extra));
        var partial=env.deepCopy();partial.set("receipt",source.get("receiptSummary"));assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,partial));
        var hash=env.deepCopy();((ObjectNode)hash.get("receipt")).put("fileSha256",B);assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,hash));
        var viewport=env.deepCopy();((ObjectNode)viewport.get("source").get("receiptSummary").get("configuredViewport")).put("width",413);assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,viewport));
        var count=env.deepCopy();((ObjectNode)count.get("source").get("receiptSummary").get("audits").get(0)).put("retainedItemCount",3);assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,count));
        var proof=env.deepCopy();((ObjectNode)proof.get("proof")).put("actor","PRIVATE");assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,proof));
        var wrongPreview=env.deepCopy();((ObjectNode)wrongPreview.get("proof")).put("previewId",IMPORT.toString());assertThrows(IllegalArgumentException.class,()->LighthouseDeliveryStoredReceiptDecoder.decode(c,wrongPreview));
        var row=(ObjectNode)J.valueToTree(evidence(LighthouseDeliveryStoredReceiptDecoder.decode(c,env),501));row.putNull("cacheLifetimeMs");assertThrows(IllegalArgumentException.class,()->parseRow(row));
        var extraRow=(ObjectNode)J.valueToTree(evidence(LighthouseDeliveryStoredReceiptDecoder.decode(c,env),1));extraRow.put("rawUrl","PRIVATE");assertThrows(IllegalArgumentException.class,()->parseRow(extraRow));
    }
}
