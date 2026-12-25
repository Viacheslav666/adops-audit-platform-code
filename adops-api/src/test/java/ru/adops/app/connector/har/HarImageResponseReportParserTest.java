package ru.adops.app.connector.har;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class HarImageResponseReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-02T00:00:00.123456Z");
    public static final HarImageResponseReportParser.Binding BINDING=new HarImageResponseReportParser.Binding(WORKSPACE,PROJECT,CONFIG,HarImageResponseReportParser.CATALOG,"https://example.com");
    // Exact bytes produced by Python adapter from sealed pinned synthetic Writer output.
    private static final String MASKED="{\"schema\":\"har-image-response-owner-file-v1\",\"adapterRevision\":\"har-image-response-offline-v1\",\"nativeFileSha256\":\"84da9d48e4871cf634fa72b19dad7715b043985944a4bd67aadf074ba7caa0a9\",\"nativeFileBytes\":16053,\"nativeHarVersion\":\"1.2\",\"creatorProduct\":\"WEBINSPECTOR_WEBKIT_537_36\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"pageUrlSha256\":\"02ff6bd24191cf5fc09414b08857d07fb27a6c6473de41e85d7a82bdc81ffd32\",\"pageStartedAt\":\"2026-01-01T00:00:00.001000Z\",\"documentOrdinal\":1,\"documentStartedAt\":\"2026-01-01T00:00:00.000000Z\",\"counts\":{\"nativeEntriesCount\":12,\"retainedCount\":2,\"omittedUnknownCount\":5,\"omittedUnsupportedCount\":1,\"omittedNoneligibleCount\":3,\"omittedLimitCount\":0},\"rows\":[{\"ordinal\":2,\"resourceUrlSha256\":\"2d6a4d4475be1d34259736fa79b0a4bcec3da1cacd4053990fc61a549fc6b339\",\"startedAt\":\"2026-01-01T00:00:00.010000Z\",\"reportedStatus\":404},{\"ordinal\":3,\"resourceUrlSha256\":\"7f3abdbdef0a2eb564783ffd64030fe4812b132958dddc75a299d15db461f0ae\",\"startedAt\":\"2026-01-01T00:00:00.020000Z\",\"reportedStatus\":410}]}";
    public static byte[] writerMaskedFixture(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static byte[] fixtureBytes(){return writerMaskedFixture();}
    public static HarImageResponseReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static HarImageResponseReportParser.Receipt parse(byte[] bytes){return HarImageResponseReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(HarImageResponseReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void fixedWriterVectorAndFullReceiptProof() throws Exception {
        var r=fixedReceipt();assertEquals(1057,r.fileBytes());
        assertEquals("10c374e42c92493bdf89f33f0be8003ee67aefbf6473c707cd1bfbd7ad219733",r.fileSha256());
        assertEquals("cead6e1864854426f5e5c45a5843bfdc0db87ad66c03983d85989a6968dc0a25",r.bindingSha256());
        assertEquals("718dc017e2916058328313543bb0b58fcfcc3bf51a0108f7db1271da8f282003",r.declarationSha256());
        assertEquals("313f6adeb83f52e56d88369ac15047e14851d52c0c0223b105e63790e561c115",r.normalizedSha256());
        assertEquals("b754fe65a6a5715b9715d11d412a1d2fd746118a1120e420ccf6e292773d03ab",HarImageResponseReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("00ffc592ba245328feea3dfcbfe95f4db94d33e598c968f03aa95fed6deb663f",HarImageResponseReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"b754fe65a6a5715b9715d11d412a1d2fd746118a1120e420ccf6e292773d03ab"));
        assertEquals(List.of(404,410),r.rows().stream().map(HarImageResponseReportParser.Row::reportedStatus).toList());
        assertEquals(List.of(2,3),r.rows().stream().map(HarImageResponseReportParser.Row::ordinal).toList());
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(30,full.size());assertEquals(r,HarImageResponseReportParser.decodeReceipt(full));
        var summary=HarImageResponseReportParser.summary(r);assertEquals(29,summary.size());assertFalse(summary.has("rows"));
        assertEquals(full.get("counts"),summary.get("counts"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(HarImageResponseReportParser.Problem.class,()->HarImageResponseReportParser.decodeReceipt(changed));
        var forged=(ObjectNode)full.deepCopy();forged.put("authorizesMetricPass",true);assertThrows(HarImageResponseReportParser.Problem.class,()->HarImageResponseReportParser.decodeReceipt(forged));
    }
    @Test void exactCanonicalAsciiAndIntegerLexemes(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"documentOrdinal\":1","\"documentOrdinal\":1.0"),MASKED.replace("\"reportedStatus\":404","\"reportedStatus\":4.04e2"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"creatorProduct\":"," \"creatorProduct\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),HarImageResponseReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA",""))assertThrows(HarImageResponseReportParser.Problem.class,()->HarImageResponseReportParser.decodeFile(malformed));
        assertThrows(HarImageResponseReportParser.Problem.class,()->HarImageResponseReportParser.decodeFile("A".repeat(87388)));
        assertThrows(HarImageResponseReportParser.Problem.class,()->parse(new byte[65537]));
    }
    @Test void timeScopeAndCounts(){
        for(String forged:List.of(MASKED.replace(".010000Z",".010001Z"),MASKED.replace(".001000Z",".001001Z"),MASKED.replace("00:00:00.020000Z","01:00:00.001000Z"),MASKED.replace("00:00:00.001000Z","01:00:00.001000Z"),MASKED.replace("\"nativeEntriesCount\":12","\"nativeEntriesCount\":11"),MASKED.replace("\"ordinal\":2","\"ordinal\":1"),MASKED.replace("\"ordinal\":3","\"ordinal\":2"),MASKED.replace("\"ordinal\":3","\"ordinal\":13"),MASKED.replace("\"reportedStatus\":410","\"reportedStatus\":409"),MASKED.replace("100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9","a".repeat(64))))rejects(forged);
        // Parser is not the authoritative DB clock: future native dates do not disappear offline.
        assertEquals("2099-01-01T00:00:00.000000Z",parse(MASKED.replace("2026-01-01","2099-01-01").getBytes(StandardCharsets.US_ASCII)).documentStartedAt());
    }
    @Test void trailingAnchorReservesSlotForOmittedPositive() throws Exception {
        var node=(ObjectNode)JSON.readTree(MASKED);
        var rows=JSON.createArrayNode();
        for(int i=1;i<=100;i++){var r=(ObjectNode)node.get("rows").get(0).deepCopy();r.put("ordinal",i);rows.add(r);}
        node.set("rows",rows);node.put("documentOrdinal",102);
        ObjectNode c=(ObjectNode)node.get("counts");c.put("nativeEntriesCount",102);c.put("retainedCount",100);c.put("omittedUnknownCount",0);c.put("omittedUnsupportedCount",0);c.put("omittedNoneligibleCount",0);c.put("omittedLimitCount",1);
        assertEquals(100,parse(JSON.writeValueAsBytes(node)).rows().size());
        ((ObjectNode)rows.get(99)).put("ordinal",101);rejects(JSON.writeValueAsString(node));
    }
}
