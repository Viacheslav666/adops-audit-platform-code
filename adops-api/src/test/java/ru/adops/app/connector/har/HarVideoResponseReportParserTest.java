package ru.adops.app.connector.har;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class HarVideoResponseReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final HarVideoResponseReportParser.Binding BINDING=new HarVideoResponseReportParser.Binding(WORKSPACE,PROJECT,CONFIG,HarVideoResponseReportParser.CATALOG,"https://example.com");
    // Actual canonical Python normalization of the sealed pinned synthetic Writer export + explicit synthetic manifest.
    private static final String MASKED="{\"schema\":\"har-video-response-owner-file-v1\",\"adapterRevision\":\"har-video-response-offline-v1\",\"nativeFileSha256\":\"e8c30809a6fefdad99532b1f1ad50c360d2624c2f9621ea3b6ab10186529f9e4\",\"nativeFileBytes\":30661,\"nativeHarVersion\":\"1.2\",\"creatorProduct\":\"WEBINSPECTOR_WEBKIT_537_36\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"pageUrlSha256\":\"02ff6bd24191cf5fc09414b08857d07fb27a6c6473de41e85d7a82bdc81ffd32\",\"pageStartedAt\":\"2026-01-01T00:00:00.001000Z\",\"documentOrdinal\":2,\"documentStartedAt\":\"2026-01-01T00:00:00.000000Z\",\"approvedInventoryFileSha256\":\"4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6\",\"approvedInventoryFileBytes\":1773,\"approvedMedia\":[{\"resourceUrlSha256\":\"0934120bdbe3f2b490977ce2a634cf88054a5d3aa51bf81130f6ab45914c7f15\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"0b71cc5a5a024649c993a0ec16023ba2ec71520cc48937216e73713747ad15ef\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"19247add133ae5cc70e91302678f56de08af7773b05b8cfe84f273da147a0bcf\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"26168a49d7327591fdfd4d63c9ed34918bea1eb1109d97e312d3f1b6ddf3b34b\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"37290a1fcc4b2e32e6a4411bcb2c9148b4dce7f532c8d8c5fcd2713de85826ad\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"41ba93a1765b43fadfc673d7581de2500d7b3ea8e77063670c6d28b663b4ae5d\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"592415e67ff6b887d271d050fd89d6c58085d779a86ffe968a54175decaa9860\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"60780eaa9fa9528c9819620081ae9e1f4b7c3f1fb8155d2726336dd8badfb741\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"6dfca99676520a015eeddf47db02f8b04bba0bf1bcb38fb636996fa4d4752580\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"724f5843c9bc83990343dbe884a7d77ef9f49a2d4183ef031a0310e283c41a20\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"8a9c9bb61d284fa4609a2eace773a6ebb5c43f86947007d1be0bb7d265b25eca\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"aee77d7d8b72106ffad1814c478b4c4002cb0c3351208681683083ae2ea0fb62\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"c4ada64e12c905ae098ff4f99231c83cc25ca7c303b9af931c4507775bdaa9fc\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"c762aaf9a9a33401981dbcda0347760a03739c0f700bc02b41bca43bf03a512c\",\"declaredExpectedMime\":\"video/webm\"},{\"resourceUrlSha256\":\"c9559def152dc672b028a25c761b2290e8cba680005e63704453636d0f033b7c\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"cb5e294bfbb964d27216023e43262184ac6815e862ce1e97fa4b6f1c5666dde6\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"ce859f93af07ac858b9b32c55ecb33a0236ea1b8babf846fcde4f404c82c604d\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"d54b9261a2d7ec2b451e846f814641809516c246ecee7dd4336ecf5ead71a077\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"d60be8c1e088d469b1d78f6ec7ea83f8f4d6dc35d6623ae012d9af75ab1890f4\",\"declaredExpectedMime\":\"video/ogg\"},{\"resourceUrlSha256\":\"dd0308471bc633fd432ab3bd96ef563a09d71b0a865df8c5b500472de9b8fb9f\",\"declaredExpectedMime\":\"video/mp4\"},{\"resourceUrlSha256\":\"e5f10fca3223e6493f78fad18eac018ec9d784880ed91139cdd32a0c51871a40\",\"declaredExpectedMime\":\"video/mp4\"}],\"counts\":{\"nativeEntriesCount\":23,\"approvedMediaCount\":21,\"retainedCount\":4,\"omittedUnknownCount\":7,\"omittedUnsupportedCount\":2,\"omittedUnselectedCount\":1,\"omittedNoneligibleCount\":8,\"omittedLimitCount\":0},\"rows\":[{\"ordinal\":3,\"resourceUrlSha256\":\"60780eaa9fa9528c9819620081ae9e1f4b7c3f1fb8155d2726336dd8badfb741\",\"startedAt\":\"2026-01-01T00:00:00.010000Z\",\"reportedStatus\":404,\"declaredExpectedMime\":\"video/mp4\",\"reportedMime\":\"video/mp4\",\"candidateKind\":\"REPORTED_HTTP_NOT_FOUND\"},{\"ordinal\":4,\"resourceUrlSha256\":\"c762aaf9a9a33401981dbcda0347760a03739c0f700bc02b41bca43bf03a512c\",\"startedAt\":\"2026-01-01T00:00:00.020000Z\",\"reportedStatus\":410,\"declaredExpectedMime\":\"video/webm\",\"reportedMime\":\"UNRETAINED\",\"candidateKind\":\"REPORTED_HTTP_NOT_FOUND\"},{\"ordinal\":5,\"resourceUrlSha256\":\"19247add133ae5cc70e91302678f56de08af7773b05b8cfe84f273da147a0bcf\",\"startedAt\":\"2026-01-01T00:00:00.030000Z\",\"reportedStatus\":200,\"declaredExpectedMime\":\"video/mp4\",\"reportedMime\":\"text/html\",\"candidateKind\":\"REPORTED_NONVIDEO_MIME_HTTP200\"},{\"ordinal\":6,\"resourceUrlSha256\":\"d60be8c1e088d469b1d78f6ec7ea83f8f4d6dc35d6623ae012d9af75ab1890f4\",\"startedAt\":\"2026-01-01T00:00:00.040000Z\",\"reportedStatus\":200,\"declaredExpectedMime\":\"video/ogg\",\"reportedMime\":\"application/json\",\"candidateKind\":\"REPORTED_NONVIDEO_MIME_HTTP200\"}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static byte[] writerMaskedFixture(){return fixtureBytes();}
    public static HarVideoResponseReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static HarVideoResponseReportParser.Receipt parse(byte[] bytes){return HarVideoResponseReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(HarVideoResponseReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    private static ObjectNode file()throws Exception{return (ObjectNode)JSON.readTree(MASKED);}
    @Test void fixedWriterAndManifestVectorAndFullReceiptProof()throws Exception{
        try(var in=getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-video-writer-output.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(4629,r.fileBytes());assertEquals("fe345cc1e59b46ada3dbc7d3f5db3074b76f6861fd31a19707f94b8549683376",r.fileSha256());
        assertEquals("8dfc691116245d5abd18204ba337586a825a39f9a585a375f47c1905f589f9a1",r.bindingSha256());
        assertEquals("0e6288ffaac161e9745284f415fb2516a9d8ec5ae20d700b92ba94571b36caab",r.declarationSha256());
        assertEquals("462d4f9a38e712c69f0d91e09272cab8533bd276a0a30bc03e8e0941dc06801c",r.normalizedSha256());
        assertEquals("96d3b2b8f0522540e441811865cd03e47503d7bb011b0e6ff4ac7a592adef8bd",HarVideoResponseReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("17db4a50ff0598fd8da3f16315069be7591e5397dc15c6fc63984a7ef95d7804",HarVideoResponseReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"96d3b2b8f0522540e441811865cd03e47503d7bb011b0e6ff4ac7a592adef8bd"));
        assertEquals("4d0ddec32fb2941d28fd5280474a66600b100bb870a713cc959ff73e891074b6",r.approvedInventoryFileSha256());assertEquals(1773,r.approvedInventoryFileBytes());
        assertEquals(21,r.approvedMedia().size());assertEquals(2,r.documentOrdinal());
        assertEquals(new HarVideoResponseReportParser.Counts(23,21,4,7,2,1,8,0),r.counts());
        assertEquals(List.of(3,4,5,6),r.rows().stream().map(HarVideoResponseReportParser.Row::ordinal).toList());
        assertEquals(List.of(404,410,200,200),r.rows().stream().map(HarVideoResponseReportParser.Row::reportedStatus).toList());
        assertEquals(List.of("video/mp4","UNRETAINED","text/html","application/json"),r.rows().stream().map(HarVideoResponseReportParser.Row::reportedMime).toList());
        assertEquals(List.of("video/mp4","video/webm","video/mp4","video/ogg"),r.rows().stream().map(HarVideoResponseReportParser.Row::declaredExpectedMime).toList());
        assertEquals(List.of("REPORTED_HTTP_NOT_FOUND","REPORTED_HTTP_NOT_FOUND","REPORTED_NONVIDEO_MIME_HTTP200","REPORTED_NONVIDEO_MIME_HTTP200"),r.rows().stream().map(HarVideoResponseReportParser.Row::candidateKind).toList());
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());HarVideoResponseReportParser.verifyOrigin(r,"https://example.com");
        assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.verifyOrigin(r,"https://example.org"));
        JsonNode full=JSON.valueToTree(r);assertEquals(33,full.size());assertEquals(r,HarVideoResponseReportParser.decodeReceipt(full));
        var summary=HarVideoResponseReportParser.summary(r);assertEquals(31,summary.size());assertFalse(summary.has("approvedMedia"));assertFalse(summary.has("rows"));assertEquals(full.get("counts"),summary.get("counts"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.decodeReceipt(changed));
        var forged=(ObjectNode)full.deepCopy();forged.put("authorizesMetricPass",true);assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.decodeReceipt(forged));
    }
    @Test void canonicalAsciiIntegerLexemeAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"documentOrdinal\":2","\"documentOrdinal\":2.0"),MASKED.replace("\"reportedStatus\":404","\"reportedStatus\":4.04e2"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"creatorProduct\":"," \"creatorProduct\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),HarVideoResponseReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(1395)))assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.decodeFile(malformed));
        assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.decodeFile("A".repeat(87388)));
        assertThrows(HarVideoResponseReportParser.Problem.class,()->parse(new byte[65537]));
    }
    @Test void chronologyAndScope(){
        for(String forged:List.of(MASKED.replace(".010000Z",".010001Z"),MASKED.replace(".001000Z",".001001Z"),MASKED.replace("00:00:00.020000Z","01:00:00.001000Z"),MASKED.replace("00:00:00.001000Z","01:00:00.001000Z"),MASKED.replace("2026-01-01","2026-02-30"),MASKED.replace("\"nativeEntriesCount\":23","\"nativeEntriesCount\":22"),MASKED.replace("\"ordinal\":3","\"ordinal\":2"),MASKED.replace("\"ordinal\":4","\"ordinal\":3"),MASKED.replace("\"ordinal\":6","\"ordinal\":24"),MASKED.replace("\"reportedStatus\":410","\"reportedStatus\":409"),MASKED.replace(fixedReceipt().expectedOriginSha256(),"a".repeat(64))))rejects(forged);
        assertEquals("2099-01-01T00:00:00.000000Z",parse(MASKED.replace("2026-01-01","2099-01-01").getBytes(StandardCharsets.US_ASCII)).documentStartedAt());
    }
    @Test void inventoryMembershipAndCandidateDiscriminantEvenWhenRehashed()throws Exception{
        var duplicate=file();((ObjectNode)duplicate.get("approvedMedia").get(1)).put("resourceUrlSha256",duplicate.get("approvedMedia").get(0).get("resourceUrlSha256").asText());rejectFileAndRehashedReceipt(duplicate);
        var reordered=file();var media=reordered.putArray("approvedMedia");var old=file().get("approvedMedia");media.add(old.get(1)).add(old.get(0));for(int i=2;i<old.size();i++)media.add(old.get(i));rejectFileAndRehashedReceipt(reordered);
        var missing=file();((ObjectNode)missing.get("rows").get(0)).put("resourceUrlSha256","a".repeat(64));rejectFileAndRehashedReceipt(missing);
        var wrongMime=file();((ObjectNode)wrongMime.get("rows").get(0)).put("declaredExpectedMime","video/webm");rejectFileAndRehashedReceipt(wrongMime);
        var wrongEnum=file();((ObjectNode)wrongEnum.get("rows").get(0)).put("reportedMime","x-unknown");rejectFileAndRehashedReceipt(wrongEnum);
        var wrongStatus=file();((ObjectNode)wrongStatus.get("rows").get(2)).put("reportedStatus",404);rejectFileAndRehashedReceipt(wrongStatus);
        var wrongKind=file();((ObjectNode)wrongKind.get("rows").get(0)).put("candidateKind","REPORTED_NONVIDEO_MIME_HTTP200");rejectFileAndRehashedReceipt(wrongKind);
        var noDiagnostic=file();((ObjectNode)noDiagnostic.get("rows").get(2)).put("reportedMime","video/mp4");rejectFileAndRehashedReceipt(noDiagnostic);
        var count=file();((ObjectNode)count.get("counts")).put("approvedMediaCount",20);rejectFileAndRehashedReceipt(count);
        var manifest=file();manifest.put("approvedInventoryFileSha256",HarVideoResponseReportParser.EMPTY_SHA);rejectFileAndRehashedReceipt(manifest);
    }
    @Test void ordinaryNativeAndMinimumCanonicalShapeNoNegative()throws Exception{
        try(var in=getClass().getResourceAsStream("/har/devtools-ea72e560/synthetic-video-ordinary-writer-output.masked.json")){assertNotNull(in);var r=parse(in.readAllBytes());assertEquals("44736c833d89aaf93a3398f4efbe57bd7a01bb8a95834990ab3547c23ce1695b",r.fileSha256());assertEquals(new HarVideoResponseReportParser.Counts(2,21,0,0,0,0,1,0),r.counts());assertTrue(r.rows().isEmpty());assertFalse(r.authorizesMetricPass());}
        var n=file();n.put("nativeFileBytes",1).put("approvedInventoryFileBytes",1).put("documentOrdinal",1);
        n.putArray("approvedMedia").add(file().get("approvedMedia").get(0));n.putArray("rows");
        n.putObject("counts").put("nativeEntriesCount",1).put("approvedMediaCount",1).put("retainedCount",0).put("omittedUnknownCount",0).put("omittedUnsupportedCount",0).put("omittedUnselectedCount",0).put("omittedNoneligibleCount",0).put("omittedLimitCount",0);
        byte[] raw=JSON.writeValueAsBytes(n);assertEquals(1045,raw.length);assertEquals(1396,Base64.getEncoder().encodeToString(raw).length());assertTrue(parse(raw).rows().isEmpty());
    }
    @Test void trailingDocumentAnchorReservesSlotForOmittedPositive()throws Exception{
        var node=file();var rows=JSON.createArrayNode();
        for(int i=1;i<=100;i++){var r=(ObjectNode)node.get("rows").get(0).deepCopy();r.put("ordinal",i);rows.add(r);}
        node.set("rows",rows);node.put("documentOrdinal",102);
        var c=(ObjectNode)node.get("counts");c.put("nativeEntriesCount",102);c.put("retainedCount",100);c.put("omittedUnknownCount",0);c.put("omittedUnsupportedCount",0);c.put("omittedUnselectedCount",0);c.put("omittedNoneligibleCount",0);c.put("omittedLimitCount",1);
        assertEquals(100,parse(JSON.writeValueAsBytes(node)).rows().size());((ObjectNode)rows.get(99)).put("ordinal",101);rejectFileAndRehashedReceipt(node);
    }
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String k:List.of("nativeHarVersion","nativeFileSha256","nativeFileBytes","adapterRevision","creatorProduct","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","approvedMedia","counts","rows"))r.set(k,forged.get(k));
        byte[] file=JSON.writeValueAsBytes(forged);r.put("fileBytes",file.length);r.put("fileSha256",HarVideoResponseReportParser.shaUtf8(new String(file,StandardCharsets.US_ASCII)));
        var declaration=new ArrayList<String>(List.of("har-video-response-declaration-v1","1","1","1","1"));
        for(String k:List.of("nativeHarVersion","nativeFileSha256","nativeFileBytes","adapterRevision","creatorProduct","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes"))declaration.add(r.get(k).asText());
        r.put("declarationSha256",HarVideoResponseReportParser.digest(declaration.toArray(String[]::new)));
        var fields=new ArrayList<String>();fields.add("har-video-response-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",HarVideoResponseReportParser.digest(fields.toArray(String[]::new)));return r;
    }
    private static void tokens(List<String> fields,JsonNode n){
        if(n.isNull())fields.add(null);else if(n.isArray()){fields.add(Integer.toString(n.size()));n.forEach(v->tokens(fields,v));}
        else if(n.isObject()){fields.add("1");n.elements().forEachRemaining(v->tokens(fields,v));}
        else if(n.isBoolean())fields.add(n.booleanValue()?"1":"0");else fields.add(n.asText());
    }
    private static void rejectFileAndRehashedReceipt(ObjectNode forged)throws Exception{
        rejects(JSON.writeValueAsString(forged));var receipt=rehashedReceipt(forged);
        assertThrows(HarVideoResponseReportParser.Problem.class,()->HarVideoResponseReportParser.decodeReceipt(receipt));
    }
}
