package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class CanonryTrafficEventsReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final CanonryTrafficEventsReportParser.Binding BINDING=new CanonryTrafficEventsReportParser.Binding(WORKSPACE,PROJECT,CONFIG,CanonryTrafficEventsReportParser.CATALOG,"https://example.com");
    // Exact bytes from the offline adapter of the pinned synthetic producer fixture.
    private static final String MASKED="{\"schema\":\"canonry-traffic-events-owner-file-v1\",\"adapterRevision\":\"canonry-traffic-events-offline-v1\",\"nativeFileSha256\":\"7ca2fdfd284d4adafaaf6fa6e7a07cf6beabd13bf8f1a6f8f511e1ee4c5868c3\",\"nativeFileBytes\":2433,\"nativeRelease\":\"v7.200.0\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"sourceIdSha256\":\"270c0d536da1e328c882cda409fc95a131d86851b817f538836313cad3b9ed03\",\"windowStart\":\"2026-01-02T10:00:00.000000Z\",\"windowEnd\":\"2026-01-02T11:00:00.000000Z\",\"counts\":{\"nativeEventRowsCount\":3,\"retainedCount\":1,\"omittedUnknownBotCount\":0,\"omittedUnknownVerificationCount\":0,\"omittedClaimedUnverifiedCount\":1,\"omittedNoneligibleCount\":0,\"omittedUnsupportedPathCount\":0,\"omittedIncompleteManifestCount\":1,\"omittedLimitCount\":0},\"rows\":[{\"ordinal\":2,\"tsHour\":\"2026-01-02T10:00:00.000000Z\",\"botId\":\"openai-gptbot\",\"verificationStatus\":\"verified\",\"pathSha256\":\"ffbf95c897c21c28d3506e0306f0f500a6ee3add08495c1d6794d7eb4f83de20\",\"pathClass\":\"content\",\"status\":200,\"hits\":5,\"verificationUnattributedHits\":0,\"manifestUsages\":[{\"manifestSha256\":\"2a66ead4526a2220fa5fe67b19f188d4c2a903a0cd673b957b1c11fc749d1164\",\"hits\":2},{\"manifestSha256\":\"87a7eecafa061f7c227fd85cdbff15a7ee82dcae79f98abbfa4a8f6c03055af7\",\"hits\":3}]}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static CanonryTrafficEventsReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static CanonryTrafficEventsReportParser.Receipt parse(byte[] bytes){return CanonryTrafficEventsReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void sealedProducerVectorAndIndependentFullReceiptProof() throws Exception {
        try(var in=getClass().getResourceAsStream("/canonry-v7.200.0/synthetic-traffic-events.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(1251,r.fileBytes());
        assertEquals("9cda0898d07febd5968062230b876d6d644441f70dcec7758d1727f9b6a406bf",r.fileSha256());
        assertEquals("f60f7b736007c6dfd07baab7258d19c379b4523ce9ee4e3de06b15bf47abb0b6",r.bindingSha256());
        assertEquals("8ee557fec6a506fc371ee8cdc54aecd971745276e3f7ce8c6d4804bd9cbc9460",r.declarationSha256());
        assertEquals("4893316e2a59b8b370cbe7c27c65e7a19c609004a137c761cc12bf22db57252c",r.normalizedSha256());
        assertEquals("78ee0804b70f26ca803176ddca5bd346111767e347f4504b9270e31cb5016bf9",CanonryTrafficEventsReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("b09c7a9c8902b2bc4588e46bd92a0a3fa01a8f1b7d443185a117d527766fd614",CanonryTrafficEventsReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"78ee0804b70f26ca803176ddca5bd346111767e347f4504b9270e31cb5016bf9"));
        assertEquals(1,r.rows().size());var row=r.rows().getFirst();assertEquals(2,row.ordinal());assertEquals(200,row.status());assertEquals(5,row.hits());
        assertEquals(List.of(2,3),row.manifestUsages().stream().map(CanonryTrafficEventsReportParser.ManifestUsage::hits).toList());
        assertEquals(1,r.counts().omittedClaimedUnverifiedCount());assertEquals(1,r.counts().omittedIncompleteManifestCount());
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(28,full.size());assertEquals(r,CanonryTrafficEventsReportParser.decodeReceipt(full));
        var summary=CanonryTrafficEventsReportParser.summary(r);assertEquals(27,summary.size());assertFalse(summary.has("rows"));assertEquals(full.get("counts"),summary.get("counts"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->CanonryTrafficEventsReportParser.decodeReceipt(changed));
        var changedFlag=(ObjectNode)full.deepCopy();changedFlag.put("authorizesMetricPass",true);assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->CanonryTrafficEventsReportParser.decodeReceipt(changedFlag));
    }
    @Test void exactCanonicalAsciiAndIntegerLexemesAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"ordinal\":2","\"ordinal\":2.0"),MASKED.replace("\"status\":200","\"status\":2e2"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"nativeRelease\":"," \"nativeRelease\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),CanonryTrafficEventsReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(1031)))assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->CanonryTrafficEventsReportParser.decodeFile(malformed));
        assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->CanonryTrafficEventsReportParser.decodeFile("A".repeat(174768)));
        assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->parse(new byte[131073]));
    }
    @Test void windowScopeCountsAndManifestValidity(){
        for(String forged:List.of(MASKED.replace("10:00:00.000000Z","10:00:00.000001Z"),
            MASKED.replace("\"tsHour\":\"2026-01-02T10:00:00.000000Z\"","\"tsHour\":\"2026-01-02T11:00:00.000000Z\""),
            MASKED.replace("2026-01-02T11:00:00.000000Z","2026-01-09T11:00:00.000000Z"),
            MASKED.replace("\"nativeEventRowsCount\":3","\"nativeEventRowsCount\":2"),
            MASKED.replace("\"ordinal\":2","\"ordinal\":4"),
            MASKED.replace("\"status\":200","\"status\":0"),
            MASKED.replace("\"verificationStatus\":\"verified\"","\"verificationStatus\":\"claimed_unverified\""),
            MASKED.replace("\"verificationUnattributedHits\":0","\"verificationUnattributedHits\":1"),
            MASKED.replace("\"botId\":\"openai-gptbot\"","\"botId\":\"OpenAI-GPTBot\""),
            MASKED.replace("\"pathClass\":\"content\"","\"pathClass\":\"unknown\""),
            MASKED.replace("\"hits\":3","\"hits\":4"),
            MASKED.replace("87a7eecafa061f7c227fd85cdbff15a7ee82dcae79f98abbfa4a8f6c03055af7","2a66ead4526a2220fa5fe67b19f188d4c2a903a0cd673b957b1c11fc749d1164"),
            MASKED.replace("100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9","a".repeat(64))))rejects(forged);
        // Only authoritative preview creation (SQL) rejects future window end, not local parsedAt.
        assertEquals("2099-01-02T11:00:00.000000Z",parse(MASKED.replace("2026-01-02","2099-01-02").getBytes(StandardCharsets.US_ASCII)).windowEnd());
    }
    private static ObjectNode file()throws Exception{return (ObjectNode)JSON.readTree(MASKED);}
    private static ObjectNode row(ObjectNode file){return (ObjectNode)file.get("rows").get(0);}
    @Test void retainedOrderAndCompositeUniquenessAndLongSum()throws Exception{
        var duplicate=file();var copy=(ObjectNode)row(duplicate).deepCopy();copy.put("ordinal",3);
        ((com.fasterxml.jackson.databind.node.ArrayNode)duplicate.get("rows")).add(copy);
        var c=(ObjectNode)duplicate.get("counts");c.put("retainedCount",2);c.put("omittedIncompleteManifestCount",0);
        rejectFileAndRehashedReceipt(duplicate);
        // Distinct valid rows with later timestamp first pass; same rows ascending reject.
        var asc=file();asc.put("windowEnd","2026-01-02T12:00:00.000000Z");
        var later=(ObjectNode)row(asc).deepCopy();later.put("ordinal",3).put("tsHour","2026-01-02T11:00:00.000000Z");
        ((com.fasterxml.jackson.databind.node.ArrayNode)asc.get("rows")).add(later);
        c=(ObjectNode)asc.get("counts");c.put("retainedCount",2);c.put("omittedIncompleteManifestCount",0);
        rejectFileAndRehashedReceipt(asc);
        row(asc).put("tsHour","2026-01-02T11:00:00.000000Z");later.put("tsHour","2026-01-02T10:00:00.000000Z");
        assertEquals(2,parse(JSON.writeValueAsBytes(asc)).rows().size());
        // Long arithmetic: 5 * 1e9 + 1 wraps int to 705032705, not valid attribution.
        var overflow=file();var ro=row(overflow);ro.put("hits",705032705);
        var usages=ro.putArray("manifestUsages");
        for(int i=1;i<=5;i++)usages.addObject().put("manifestSha256",CanonryTrafficEventsReportParser.shaUtf8("synthetic-"+i)).put("hits",1_000_000_000);
        usages.addObject().put("manifestSha256",CanonryTrafficEventsReportParser.shaUtf8("synthetic-tail")).put("hits",1);
        rejectFileAndRehashedReceipt(overflow);
    }
    @Test void emptyAndCapAndTrailingOrdinal()throws Exception{
        var empty=file();var ec=(ObjectNode)empty.get("counts");ec.fieldNames().forEachRemaining(k->ec.put(k,0));empty.putArray("rows");
        assertTrue(parse(JSON.writeValueAsBytes(empty)).rows().isEmpty());
        var capped=file();var original=(ObjectNode)row(capped).deepCopy();var rows=capped.putArray("rows");
        for(int i=1;i<=100;i++){var r=(ObjectNode)original.deepCopy();r.put("ordinal",i);r.put("pathSha256",CanonryTrafficEventsReportParser.shaUtf8("synthetic-"+i));rows.add(r);}
        var c=(ObjectNode)capped.get("counts");c.fieldNames().forEachRemaining(k->c.put(k,0));c.put("nativeEventRowsCount",101).put("retainedCount",100).put("omittedLimitCount",1);
        assertEquals(100,parse(JSON.writeValueAsBytes(capped)).rows().size());
        ((ObjectNode)rows.get(99)).put("ordinal",101);rejectFileAndRehashedReceipt(capped);
    }
    // Independently rebuild all dependent digests for a structurally canonical forged file.
    // Rejection cannot be attributed merely to a stale digest or opaque JSONB encoding.
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String key:List.of("nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","sourceIdSha256","windowStart","windowEnd","counts","rows"))r.set(key,forged.get(key));
        byte[] file=JSON.writeValueAsBytes(forged);
        r.put("fileBytes",file.length);r.put("fileSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)));
        r.put("declarationSha256",CanonryTrafficEventsReportParser.digest("canonry-traffic-events-declaration-v1","1","1","1","1",r.get("nativeRelease").asText(),r.get("nativeFileSha256").asText(),r.get("nativeFileBytes").asText(),r.get("adapterRevision").asText(),r.get("sourceIdSha256").asText(),r.get("windowStart").asText(),r.get("windowEnd").asText()));
        var fields=new ArrayList<String>();fields.add("canonry-traffic-events-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",CanonryTrafficEventsReportParser.digest(fields.toArray(String[]::new)));return r;
    }
    private static void tokens(List<String> fields,JsonNode n){
        if(n.isNull())fields.add(null);
        else if(n.isArray()){fields.add(Integer.toString(n.size()));n.forEach(v->tokens(fields,v));}
        else if(n.isObject()){fields.add("1");n.elements().forEachRemaining(v->tokens(fields,v));}
        else if(n.isBoolean())fields.add(n.booleanValue()?"1":"0");
        else fields.add(n.asText());
    }
    private static void rejectFileAndRehashedReceipt(ObjectNode forged)throws Exception{
        rejects(JSON.writeValueAsString(forged));
        var receipt=rehashedReceipt(forged);
        assertThrows(CanonryTrafficEventsReportParser.Problem.class,()->CanonryTrafficEventsReportParser.decodeReceipt(receipt));
    }
}
