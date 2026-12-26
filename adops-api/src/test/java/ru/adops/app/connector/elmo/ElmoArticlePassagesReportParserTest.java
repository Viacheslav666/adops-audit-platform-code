package ru.adops.app.connector.elmo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class ElmoArticlePassagesReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final ElmoArticlePassagesReportParser.Binding BINDING=new ElmoArticlePassagesReportParser.Binding(WORKSPACE,PROJECT,CONFIG,ElmoArticlePassagesReportParser.CATALOG,"https://example.com");
    private static final String MASKED="{\"schema\":\"elmo-article-passages-owner-file-v1\",\"adapterRevision\":\"elmo-article-passages-offline-v1\",\"nativeFileSha256\":\"2c007c22abdc6c435c6125cff597389917ea6164a95f6142fd5f256442653d49\",\"nativeFileBytes\":14505,\"nativeRelease\":\"v0.8.2\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"auditedAt\":\"2026-01-02T11:00:00.000000Z\",\"reportedBudgetExhausted\":false,\"reportedCheckOrdinal\":32,\"reportedCheckStatus\":\"warn\",\"sampledPageCount\":4,\"affectedPageCount\":2,\"pages\":[{\"ordinal\":1,\"pageUrlSha256\":\"0f115db062b7c0dd030b16878c99dea5c354b49dc37b38eb8846179c7783e9d7\"},{\"ordinal\":2,\"pageUrlSha256\":\"3344f21781bec2d0a3dda95ffa14306f00e7d1c476c48d984ecd96a4a4d7367f\"},{\"ordinal\":3,\"pageUrlSha256\":\"98cee16514ca75d3547cb62a17ccf22a6dd72037fe6bc5340c233fb2d52fc013\"},{\"ordinal\":4,\"pageUrlSha256\":\"d1607626321b0de82dec390650f9720970973af07901e7adde3f95c63ce7cc27\"}],\"rows\":[{\"ordinal\":2,\"pageUrlSha256\":\"3344f21781bec2d0a3dda95ffa14306f00e7d1c476c48d984ecd96a4a4d7367f\"},{\"ordinal\":4,\"pageUrlSha256\":\"d1607626321b0de82dec390650f9720970973af07901e7adde3f95c63ce7cc27\"}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static ElmoArticlePassagesReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static ElmoArticlePassagesReportParser.Receipt parse(byte[] bytes){return ElmoArticlePassagesReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void sealedProducerVectorAndIndependentFullReceiptProof() throws Exception {
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-article-passages-warn.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(1099,r.fileBytes());
        assertEquals("8acb4cb791209fd5aadfda236320f349f94a6ef2058bf831d5ff46bd3ce66ad4",r.fileSha256());
        assertEquals("7d48eeb72642f0a9782405d4742e526aa350a2b49abdff3bb5b49c30143d085b",r.bindingSha256());
        assertEquals("988a3ce5003bd655b640b7291d82fc8760bd3f8c61d6ca04490754e40c94a6b7",r.declarationSha256());
        assertEquals("8277bfaea89d4d0f1384eb477ee3bcd2a4dd500c45b6784f7fb114387f9035fb",r.normalizedSha256());
        assertEquals("ef6883ed4d41475555aa01eef77a5df75f6c5eac2ac43897ef938591265cd46a",ElmoArticlePassagesReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("9811165b190e5769597d92f44ca5dde4f0f634ec1ddf0514b1e3c8da3e448b20",ElmoArticlePassagesReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"ef6883ed4d41475555aa01eef77a5df75f6c5eac2ac43897ef938591265cd46a"));
        assertEquals(2,r.rows().size());assertEquals(4,r.pages().size());assertEquals(32,r.reportedCheckOrdinal());assertEquals("warn",r.reportedCheckStatus());
        assertEquals(List.of(2,4),r.rows().stream().map(ElmoArticlePassagesReportParser.Row::ordinal).toList());
        assertEquals(List.of(r.pages().get(1),r.pages().get(3)),r.rows());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(31,full.size());assertEquals(r,ElmoArticlePassagesReportParser.decodeReceipt(full));
        var summary=ElmoArticlePassagesReportParser.summary(r);assertEquals(29,summary.size());assertFalse(summary.has("rows"));assertFalse(summary.has("pages"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.decodeReceipt(changed));
        var changedFlag=(ObjectNode)full.deepCopy();changedFlag.put("authorizesMetricPass",true);assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.decodeReceipt(changedFlag));
    }
    @Test void canonicalAsciiIntegerLexemeAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"ordinal\":2","\"ordinal\":2.0"),MASKED.replace("\"reportedCheckOrdinal\":32","\"reportedCheckOrdinal\":32e0"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"nativeRelease\":"," \"nativeRelease\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),ElmoArticlePassagesReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(815)))assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.decodeFile(malformed));
        assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.decodeFile("A".repeat(87388)));
        assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->parse(new byte[65537]));
    }
    @Test void timeScopeAndStatus(){
        for(String forged:List.of(MASKED.replace("11:00:00.000000Z","11:00:00.000001Z"),MASKED.replace("11:00:00.000000Z","24:00:00.000000Z"),
            MASKED.replace("2026-01-02","2026-02-30"),MASKED.replace("\"reportedCheckOrdinal\":32","\"reportedCheckOrdinal\":33"),
            MASKED.replace("\"reportedCheckStatus\":\"warn\"","\"reportedCheckStatus\":\"info\""),MASKED.replace("\"reportedCheckStatus\":\"warn\"","\"reportedCheckStatus\":\"pass\""),
            MASKED.replace("\"sampledPageCount\":4","\"sampledPageCount\":5"),MASKED.replace("\"affectedPageCount\":2","\"affectedPageCount\":3"),
            MASKED.replace(fixedReceipt().expectedOriginSha256(),"a".repeat(64)),MASKED.replace(fixedReceipt().pages().getFirst().pageUrlSha256(),"a".repeat(64))))rejects(forged);
        assertEquals("2099-01-02T11:00:00.000000Z",parse(MASKED.replace("2026-01-02","2099-01-02").getBytes(StandardCharsets.US_ASCII)).auditedAt());
    }
    private static ObjectNode file()throws Exception{return (ObjectNode)JSON.readTree(MASKED);}
    @Test void inventoryAndAffectedMembershipEvenWhenRehashed()throws Exception{
        var duplicate=file();((ObjectNode)duplicate.get("pages").get(2)).put("pageUrlSha256",duplicate.get("pages").get(1).get("pageUrlSha256").asText());rejectFileAndRehashedReceipt(duplicate);
        var gap=file();((ObjectNode)gap.get("pages").get(1)).put("ordinal",3);rejectFileAndRehashedReceipt(gap);
        var mismatch=file();((ObjectNode)mismatch.get("rows").get(0)).put("pageUrlSha256","a".repeat(64));rejectFileAndRehashedReceipt(mismatch);
        var repeated=file();((ObjectNode)repeated.get("rows").get(1)).put("ordinal",2).put("pageUrlSha256",repeated.get("rows").get(0).get("pageUrlSha256").asText());rejectFileAndRehashedReceipt(repeated);
        var reordered=file();var rows=reordered.putArray("rows");rows.add(file().get("rows").get(1)).add(file().get("rows").get(0));rejectFileAndRehashedReceipt(reordered);
        // Original root preimage is not in the file; the scoped configured origin must prove it independently.
        var root=file();((ObjectNode)root.get("pages").get(0)).put("pageUrlSha256","a".repeat(64));rejects(JSON.writeValueAsString(root));
        var decoded=ElmoArticlePassagesReportParser.decodeReceipt(rehashedReceipt(root));
        assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.verifyOrigin(decoded,"https://example.com"));
    }
    @Test void allFourActualMaskedProducerVariants()throws Exception{
        for(String status:List.of("warn","fail","pass","not_checked")){
            try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-article-passages-"+status+".masked.json")){
                assertNotNull(in);var r=parse(in.readAllBytes());assertEquals(status,r.reportedCheckStatus());assertEquals(4,r.sampledPageCount());
                assertEquals(status.equals("warn")?2:status.equals("fail")?3:0,r.affectedPageCount());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
            }
        }
    }
    @Test void finiteStatesAndDenseBound()throws Exception{
        for(String status:List.of("pass","not_checked")){var empty=file();empty.put("reportedCheckStatus",status).put("affectedPageCount",0);empty.putArray("rows");var r=parse(JSON.writeValueAsBytes(empty));assertTrue(r.rows().isEmpty());assertEquals(4,r.pages().size());}
        var fail=file();fail.put("reportedCheckStatus","fail");assertEquals(2,parse(JSON.writeValueAsBytes(fail)).rows().size());
        var capped=file();capped.put("sampledPageCount",100).put("affectedPageCount",100);var inventory=capped.putArray("pages");var rows=capped.putArray("rows");
        for(int i=1;i<=100;i++){var r=JSON.createObjectNode().put("ordinal",i).put("pageUrlSha256",ElmoArticlePassagesReportParser.shaUtf8(i==1?"https://example.com/":"https://example.com/synthetic-"+i));inventory.add(r);rows.add(r);}
        assertEquals(100,parse(JSON.writeValueAsBytes(capped)).rows().size());
        ((ObjectNode)rows.get(99)).put("ordinal",101);rejectFileAndRehashedReceipt(capped);
    }
    @Test void exactMinimumCanonicalFileIs610Bytes()throws Exception{
        var minimal=file();minimal.put("nativeFileBytes",1).put("reportedBudgetExhausted",true).put("reportedCheckStatus","pass").put("sampledPageCount",1).put("affectedPageCount",0);
        minimal.putArray("pages").add(file().get("pages").get(0));minimal.putArray("rows");
        byte[] raw=JSON.writeValueAsBytes(minimal);assertEquals(610,raw.length);
        assertEquals(816,Base64.getEncoder().encodeToString(raw).length());
        assertEquals(1,parse(raw).sampledPageCount());assertTrue(parse(raw).rows().isEmpty());
    }
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String key:List.of("nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","auditedAt","reportedBudgetExhausted","reportedCheckOrdinal","reportedCheckStatus","sampledPageCount","affectedPageCount","pages","rows"))r.set(key,forged.get(key));
        byte[] file=JSON.writeValueAsBytes(forged);
        r.put("fileBytes",file.length);r.put("fileSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)));
        r.put("declarationSha256",ElmoArticlePassagesReportParser.digest("elmo-article-passages-declaration-v1","1","1","1","1",r.get("nativeRelease").asText(),r.get("nativeFileSha256").asText(),r.get("nativeFileBytes").asText(),r.get("adapterRevision").asText(),r.get("auditedAt").asText(),r.get("reportedBudgetExhausted").booleanValue()?"1":"0",r.get("reportedCheckOrdinal").asText(),r.get("reportedCheckStatus").asText(),r.get("sampledPageCount").asText(),r.get("affectedPageCount").asText()));
        var fields=new ArrayList<String>();fields.add("elmo-article-passages-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",ElmoArticlePassagesReportParser.digest(fields.toArray(String[]::new)));return r;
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
        assertThrows(ElmoArticlePassagesReportParser.Problem.class,()->ElmoArticlePassagesReportParser.decodeReceipt(receipt));
    }
}
