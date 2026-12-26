package ru.adops.app.connector.elmo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class ElmoAgentReadinessReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final ElmoAgentReadinessReportParser.Binding BINDING=new ElmoAgentReadinessReportParser.Binding(WORKSPACE,PROJECT,CONFIG,ElmoAgentReadinessReportParser.CATALOG,"https://example.com");
    private static final String MASKED="{\"schema\":\"elmo-agent-readiness-owner-file-v1\",\"adapterRevision\":\"elmo-agent-readiness-offline-v1\",\"nativeFileSha256\":\"2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e\",\"nativeFileBytes\":14109,\"nativeRelease\":\"v0.8.2\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"auditedAt\":\"2026-01-02T11:00:00.000000Z\",\"reportedBudgetExhausted\":false,\"reportedCheckOrdinal\":12,\"reportedCheckStatus\":\"warn\",\"sampledPageCount\":3,\"affectedPageCount\":2,\"pages\":[{\"ordinal\":1,\"pageUrlSha256\":\"0f115db062b7c0dd030b16878c99dea5c354b49dc37b38eb8846179c7783e9d7\"},{\"ordinal\":2,\"pageUrlSha256\":\"3344f21781bec2d0a3dda95ffa14306f00e7d1c476c48d984ecd96a4a4d7367f\"},{\"ordinal\":3,\"pageUrlSha256\":\"d1607626321b0de82dec390650f9720970973af07901e7adde3f95c63ce7cc27\"}],\"rows\":[{\"ordinal\":2,\"pageUrlSha256\":\"3344f21781bec2d0a3dda95ffa14306f00e7d1c476c48d984ecd96a4a4d7367f\"},{\"ordinal\":3,\"pageUrlSha256\":\"d1607626321b0de82dec390650f9720970973af07901e7adde3f95c63ce7cc27\"}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static ElmoAgentReadinessReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static ElmoAgentReadinessReportParser.Receipt parse(byte[] bytes){return ElmoAgentReadinessReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void sealedProducerVectorAndIndependentFullReceiptProof() throws Exception {
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-warn.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(1000,r.fileBytes());
        assertEquals("4cd576bfc8849761c14568aaa5b52b405aae52f23d6e7198e667ea54d962a4a8",r.fileSha256());
        assertEquals("f7545ac3da7edf1bae5af8b1add86900175fb717bdbe6b2c5eb17aee980d20b2",r.bindingSha256());
        assertEquals("45cceacc1656e9b932e4e83e2ccd855f7c5afc8e501b27aef82b4d045f17976f",r.declarationSha256());
        assertEquals("7245bdccf0b8ec5c0ea3fb4214451fdabc0635c9b4ef9c722b63f748397ea174",r.normalizedSha256());
        assertEquals("026151b2db5155623ca251453beddb4baaed7775cb216031eed3d98b78de26c7",ElmoAgentReadinessReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("4cb4afbfd670e0c123025a6c09a0285e8b13380028cff65bb39dd7aeed644f53",ElmoAgentReadinessReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"026151b2db5155623ca251453beddb4baaed7775cb216031eed3d98b78de26c7"));
        assertEquals(2,r.rows().size());assertEquals(3,r.pages().size());assertEquals(12,r.reportedCheckOrdinal());assertEquals("warn",r.reportedCheckStatus());
        assertEquals(List.of(2,3),r.rows().stream().map(ElmoAgentReadinessReportParser.Row::ordinal).toList());
        assertEquals(r.pages().subList(1,3),r.rows());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(31,full.size());assertEquals(r,ElmoAgentReadinessReportParser.decodeReceipt(full));
        var summary=ElmoAgentReadinessReportParser.summary(r);assertEquals(29,summary.size());assertFalse(summary.has("rows"));assertFalse(summary.has("pages"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.decodeReceipt(changed));
        var changedFlag=(ObjectNode)full.deepCopy();changedFlag.put("authorizesMetricPass",true);assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.decodeReceipt(changedFlag));
    }
    @Test void canonicalAsciiIntegerLexemeAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"ordinal\":2","\"ordinal\":2.0"),MASKED.replace("\"reportedCheckOrdinal\":12","\"reportedCheckOrdinal\":12e0"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"nativeRelease\":"," \"nativeRelease\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),ElmoAgentReadinessReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(811)))assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.decodeFile(malformed));
        assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.decodeFile("A".repeat(87388)));
        assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->parse(new byte[65537]));
    }
    @Test void timeScopeAndStatus(){
        for(String forged:List.of(MASKED.replace("11:00:00.000000Z","11:00:00.000001Z"),MASKED.replace("11:00:00.000000Z","24:00:00.000000Z"),
            MASKED.replace("2026-01-02","2026-02-30"),MASKED.replace("\"reportedCheckOrdinal\":12","\"reportedCheckOrdinal\":13"),
            MASKED.replace("\"reportedCheckStatus\":\"warn\"","\"reportedCheckStatus\":\"info\""),MASKED.replace("\"reportedCheckStatus\":\"warn\"","\"reportedCheckStatus\":\"pass\""),
            MASKED.replace("\"sampledPageCount\":3","\"sampledPageCount\":4"),MASKED.replace("\"affectedPageCount\":2","\"affectedPageCount\":3"),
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
        var decoded=ElmoAgentReadinessReportParser.decodeReceipt(rehashedReceipt(root));
        assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.verifyOrigin(decoded,"https://example.com"));
    }
    @Test void allFourActualMaskedProducerVariants()throws Exception{
        for(String status:List.of("warn","fail","pass","not_checked")){
            try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-"+status+".masked.json")){
                assertNotNull(in);var r=parse(in.readAllBytes());assertEquals(status,r.reportedCheckStatus());assertEquals(3,r.sampledPageCount());
                assertEquals(status.equals("warn")||status.equals("fail")?2:0,r.affectedPageCount());assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
            }
        }
    }
    @Test void finiteStatesAndDenseBound()throws Exception{
        for(String status:List.of("pass","not_checked")){var empty=file();empty.put("reportedCheckStatus",status).put("affectedPageCount",0);empty.putArray("rows");var r=parse(JSON.writeValueAsBytes(empty));assertTrue(r.rows().isEmpty());assertEquals(3,r.pages().size());}
        var fail=file();fail.put("reportedCheckStatus","fail");assertEquals(2,parse(JSON.writeValueAsBytes(fail)).rows().size());
        var capped=file();capped.put("sampledPageCount",100).put("affectedPageCount",100);var inventory=capped.putArray("pages");var rows=capped.putArray("rows");
        for(int i=1;i<=100;i++){var r=JSON.createObjectNode().put("ordinal",i).put("pageUrlSha256",ElmoAgentReadinessReportParser.shaUtf8(i==1?"https://example.com/":"https://example.com/synthetic-"+i));inventory.add(r);rows.add(r);}
        assertEquals(100,parse(JSON.writeValueAsBytes(capped)).rows().size());
        ((ObjectNode)rows.get(99)).put("ordinal",101);rejectFileAndRehashedReceipt(capped);
    }
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String key:List.of("nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","auditedAt","reportedBudgetExhausted","reportedCheckOrdinal","reportedCheckStatus","sampledPageCount","affectedPageCount","pages","rows"))r.set(key,forged.get(key));
        byte[] file=JSON.writeValueAsBytes(forged);
        r.put("fileBytes",file.length);r.put("fileSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)));
        r.put("declarationSha256",ElmoAgentReadinessReportParser.digest("elmo-agent-readiness-declaration-v1","1","1","1","1",r.get("nativeRelease").asText(),r.get("nativeFileSha256").asText(),r.get("nativeFileBytes").asText(),r.get("adapterRevision").asText(),r.get("auditedAt").asText(),r.get("reportedBudgetExhausted").booleanValue()?"1":"0",r.get("reportedCheckOrdinal").asText(),r.get("reportedCheckStatus").asText(),r.get("sampledPageCount").asText(),r.get("affectedPageCount").asText()));
        var fields=new ArrayList<String>();fields.add("elmo-agent-readiness-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",ElmoAgentReadinessReportParser.digest(fields.toArray(String[]::new)));return r;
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
        assertThrows(ElmoAgentReadinessReportParser.Problem.class,()->ElmoAgentReadinessReportParser.decodeReceipt(receipt));
    }
}
