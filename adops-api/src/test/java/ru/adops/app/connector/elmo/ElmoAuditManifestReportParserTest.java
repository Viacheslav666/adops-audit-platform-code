package ru.adops.app.connector.elmo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class ElmoAuditManifestReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final ElmoAuditManifestReportParser.Binding BINDING=new ElmoAuditManifestReportParser.Binding(WORKSPACE,PROJECT,CONFIG,ElmoAuditManifestReportParser.CATALOG,"https://example.com");
    // Independently computed exact sealed readiness WARN mask; checked against actual adapter resource.
    private static final String MASKED="{\"schema\":\"elmo-audit-manifest-owner-file-v1\",\"adapterRevision\":\"elmo-audit-manifest-offline-v1\",\"nativeFileSha256\":\"2f3b1320a23efd2d7ceff96a19b17d06d5466f9a1eb3b4e74b17ea38f536193e\",\"nativeFileBytes\":14109,\"nativeRelease\":\"v0.8.2\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"auditedAt\":\"2026-01-02T11:00:00.000000Z\",\"reportedRequestUsed\":19,\"reportedRequestLimit\":75,\"reportedBudgetExhausted\":false,\"sampledPageCount\":3,\"pages\":[{\"ordinal\":1,\"pageUrlSha256\":\"0f115db062b7c0dd030b16878c99dea5c354b49dc37b38eb8846179c7783e9d7\"},{\"ordinal\":2,\"pageUrlSha256\":\"3344f21781bec2d0a3dda95ffa14306f00e7d1c476c48d984ecd96a4a4d7367f\"},{\"ordinal\":3,\"pageUrlSha256\":\"d1607626321b0de82dec390650f9720970973af07901e7adde3f95c63ce7cc27\"}],\"checks\":[{\"ordinal\":1,\"checkId\":\"robots-valid\",\"group\":\"reach\",\"reportedStatus\":\"fail\"},{\"ordinal\":2,\"checkId\":\"robots-ai-search\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":3,\"checkId\":\"robots-ai-user\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":4,\"checkId\":\"robots-ai-training\",\"group\":\"reach\",\"reportedStatus\":\"info\"},{\"ordinal\":5,\"checkId\":\"content-signals\",\"group\":\"reach\",\"reportedStatus\":\"warn\"},{\"ordinal\":6,\"checkId\":\"bot-reachability\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":7,\"checkId\":\"noindex\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":8,\"checkId\":\"snippet-directives\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":9,\"checkId\":\"content-public\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":10,\"checkId\":\"redirect-hygiene\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":11,\"checkId\":\"not-found\",\"group\":\"reach\",\"reportedStatus\":\"pass\"},{\"ordinal\":12,\"checkId\":\"content-no-js\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":13,\"checkId\":\"page-token-budget\",\"group\":\"read\",\"reportedStatus\":\"pass\"},{\"ordinal\":14,\"checkId\":\"markdown-accept\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":15,\"checkId\":\"markdown-suffix\",\"group\":\"read\",\"reportedStatus\":\"fail\"},{\"ordinal\":16,\"checkId\":\"markdown-alternate\",\"group\":\"read\",\"reportedStatus\":\"info\"},{\"ordinal\":17,\"checkId\":\"markdown-bot-ua\",\"group\":\"read\",\"reportedStatus\":\"info\"},{\"ordinal\":18,\"checkId\":\"markdown-quality\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":19,\"checkId\":\"llms-txt\",\"group\":\"read\",\"reportedStatus\":\"fail\"},{\"ordinal\":20,\"checkId\":\"llms-txt-links\",\"group\":\"read\",\"reportedStatus\":\"not_checked\"},{\"ordinal\":21,\"checkId\":\"llms-full-txt\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":22,\"checkId\":\"llms-txt-sections\",\"group\":\"read\",\"reportedStatus\":\"not_checked\"},{\"ordinal\":23,\"checkId\":\"sitemap\",\"group\":\"read\",\"reportedStatus\":\"pass\"},{\"ordinal\":24,\"checkId\":\"sitemap-lastmod\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":25,\"checkId\":\"link-headers\",\"group\":\"read\",\"reportedStatus\":\"warn\"},{\"ordinal\":26,\"checkId\":\"agent-view\",\"group\":\"read\",\"reportedStatus\":\"pass\"},{\"ordinal\":27,\"checkId\":\"json-ld-organization\",\"group\":\"understand\",\"reportedStatus\":\"fail\"},{\"ordinal\":28,\"checkId\":\"json-ld-sameas\",\"group\":\"understand\",\"reportedStatus\":\"fail\"},{\"ordinal\":29,\"checkId\":\"schema-breadth\",\"group\":\"understand\",\"reportedStatus\":\"fail\"},{\"ordinal\":30,\"checkId\":\"metadata\",\"group\":\"understand\",\"reportedStatus\":\"fail\"},{\"ordinal\":31,\"checkId\":\"content-freshness\",\"group\":\"understand\",\"reportedStatus\":\"warn\"},{\"ordinal\":32,\"checkId\":\"citable-passages\",\"group\":\"understand\",\"reportedStatus\":\"not_checked\"},{\"ordinal\":33,\"checkId\":\"authorship\",\"group\":\"understand\",\"reportedStatus\":\"not_checked\"},{\"ordinal\":34,\"checkId\":\"trust-pages\",\"group\":\"understand\",\"reportedStatus\":\"fail\"},{\"ordinal\":35,\"checkId\":\"pricing\",\"group\":\"understand\",\"reportedStatus\":\"info\"},{\"ordinal\":36,\"checkId\":\"document-structure\",\"group\":\"understand\",\"reportedStatus\":\"warn\"},{\"ordinal\":37,\"checkId\":\"accessible-controls\",\"group\":\"understand\",\"reportedStatus\":\"pass\"},{\"ordinal\":38,\"checkId\":\"hidden-instructions\",\"group\":\"understand\",\"reportedStatus\":\"pass\"},{\"ordinal\":39,\"checkId\":\"schema-feeds\",\"group\":\"understand\",\"reportedStatus\":\"not_checked\"}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static ElmoAuditManifestReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static ElmoAuditManifestReportParser.Receipt parse(byte[] bytes){return ElmoAuditManifestReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(ElmoAuditManifestReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void sealedProducerVectorAndIndependentFullReceiptProof() throws Exception {
        try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-agent-readiness-warn.audit-manifest.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(4053,r.fileBytes());
        assertEquals("d2dd74033ffa60e00d34290e0c1f008bf5c1d1f55c10ef7605d7dd29b8bccea1",r.fileSha256());
        assertEquals("f79e01609e33cfda18d6ea493a20de532fc90aa5770faef8b44ba14b238b48ef",r.bindingSha256());
        assertEquals("ad243df9ddacda659f89e7229de56656fe1a65756ecd8ffb6d025f92d775ac5a",r.declarationSha256());
        assertEquals("0cab9971be8120f17b6a7c4a0eea882d791b2f8551afd101f1b5599c00cc7e14",r.normalizedSha256());
        assertEquals("9f776573d097431fae706ec134ef66798c4caf79a5cc7f12ed281a5bc6dbfd6c",ElmoAuditManifestReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("942b9916fc86c6e3bd11e25ea5183140cc71d6f37936b7ea4d81a24b36c33baa",ElmoAuditManifestReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"9f776573d097431fae706ec134ef66798c4caf79a5cc7f12ed281a5bc6dbfd6c"));
        assertEquals(39,r.checks().size());assertEquals(3,r.pages().size());assertEquals(19,r.reportedRequestUsed());assertEquals(75,r.reportedRequestLimit());assertFalse(r.reportedBudgetExhausted());
        assertEquals("content-no-js",r.checks().get(11).checkId());assertEquals("warn",r.checks().get(11).reportedStatus());assertEquals("citable-passages",r.checks().get(31).checkId());
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(30,full.size());assertEquals(r,ElmoAuditManifestReportParser.decodeReceipt(full));
        var summary=ElmoAuditManifestReportParser.summary(r);assertEquals(28,summary.size());assertFalse(summary.has("checks"));assertFalse(summary.has("pages"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.decodeReceipt(changed));
        var changedFlag=(ObjectNode)full.deepCopy();changedFlag.put("authorizesMetricPass",true);assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.decodeReceipt(changedFlag));
    }
    @Test void canonicalAsciiIntegerLexemeAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"ordinal\":2","\"ordinal\":2.0"),MASKED.replace("\"reportedRequestUsed\":19","\"reportedRequestUsed\":19e0"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"nativeRelease\":"," \"nativeRelease\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),ElmoAuditManifestReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(5091)))assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.decodeFile(malformed));
        assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.decodeFile("A".repeat(87388)));
        assertThrows(ElmoAuditManifestReportParser.Problem.class,()->parse(new byte[65537]));
    }
    @Test void timeScopeAndProfile(){
        for(String forged:List.of(MASKED.replace("11:00:00.000000Z","11:00:00.000001Z"),MASKED.replace("11:00:00.000000Z","24:00:00.000000Z"),MASKED.replace("2026-01-02","2026-02-30"),
            MASKED.replace("\"reportedRequestUsed\":19","\"reportedRequestUsed\":76"),MASKED.replace("\"reportedRequestLimit\":75","\"reportedRequestLimit\":0"),MASKED.replace("\"reportedBudgetExhausted\":false","\"reportedBudgetExhausted\":true"),
            MASKED.replace("\"sampledPageCount\":3","\"sampledPageCount\":4"),MASKED.replace(fixedReceipt().expectedOriginSha256(),"a".repeat(64)),MASKED.replace(fixedReceipt().pages().getFirst().pageUrlSha256(),"a".repeat(64))))rejects(forged);
        assertEquals("2099-01-02T11:00:00.000000Z",parse(MASKED.replace("2026-01-02","2099-01-02").getBytes(StandardCharsets.US_ASCII)).auditedAt());
    }
    private static ObjectNode file()throws Exception{return (ObjectNode)JSON.readTree(MASKED);}
    @Test void inventoryAndFullCheckMatrixEvenWhenRehashed()throws Exception{
        var duplicate=file();((ObjectNode)duplicate.get("pages").get(2)).put("pageUrlSha256",duplicate.get("pages").get(1).get("pageUrlSha256").asText());rejectFileAndRehashedReceipt(duplicate);
        var gap=file();((ObjectNode)gap.get("pages").get(1)).put("ordinal",3);rejectFileAndRehashedReceipt(gap);
        var wrongId=file();((ObjectNode)wrongId.get("checks").get(11)).put("checkId","unknown-check");rejectFileAndRehashedReceipt(wrongId);
        var wrongGroup=file();((ObjectNode)wrongGroup.get("checks").get(11)).put("group","reach");rejectFileAndRehashedReceipt(wrongGroup);
        var wrongStatus=file();((ObjectNode)wrongStatus.get("checks").get(11)).put("reportedStatus","PASS");rejectFileAndRehashedReceipt(wrongStatus);
        var missing=file();((com.fasterxml.jackson.databind.node.ArrayNode)missing.get("checks")).remove(38);rejectFileAndRehashedReceipt(missing);
        var extra=file();((com.fasterxml.jackson.databind.node.ArrayNode)extra.get("checks")).add(extra.get("checks").get(0));rejectFileAndRehashedReceipt(extra);
        var reorder=file();var arr=(com.fasterxml.jackson.databind.node.ArrayNode)reorder.get("checks");var first=arr.get(0);var second=arr.get(1);arr.set(0,second);arr.set(1,first);rejectFileAndRehashedReceipt(reorder);
        var root=file();((ObjectNode)root.get("pages").get(0)).put("pageUrlSha256","a".repeat(64));rejects(JSON.writeValueAsString(root));
        var decoded=ElmoAuditManifestReportParser.decodeReceipt(rehashedReceipt(root));
        assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.verifyOrigin(decoded,"https://example.com"));
    }
    @Test void allEightActualMaskedProducerVariants()throws Exception{
        for(String family:List.of("agent-readiness","article-passages"))for(String status:List.of("warn","fail","pass","not_checked")){
            try(var in=getClass().getResourceAsStream("/elmo-v0.8.2/synthetic-"+family+"-"+status+".audit-manifest.masked.json")){
                assertNotNull(in);var r=parse(in.readAllBytes());assertEquals(39,r.checks().size());assertEquals(family.equals("agent-readiness")?3:4,r.sampledPageCount());
                assertEquals(status,r.checks().get(family.equals("agent-readiness")?11:31).reportedStatus());assertEquals(family.equals("agent-readiness")?19:22,r.reportedRequestUsed());
                assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
            }
        }
    }
    @Test void fiveFiniteStatesAndDensePageBound()throws Exception{
        for(String status:List.of("pass","warn","fail","not_checked","info")){var n=file();((ObjectNode)n.get("checks").get(11)).put("reportedStatus",status);assertEquals(status,parse(JSON.writeValueAsBytes(n)).checks().get(11).reportedStatus());}
        var capped=file();capped.put("sampledPageCount",100);var inventory=capped.putArray("pages");
        for(int i=1;i<=100;i++)inventory.add(JSON.createObjectNode().put("ordinal",i).put("pageUrlSha256",ElmoAuditManifestReportParser.shaUtf8(i==1?"https://example.com/":"https://example.com/synthetic-"+i)));
        assertEquals(100,parse(JSON.writeValueAsBytes(capped)).pages().size());((ObjectNode)inventory.get(99)).put("ordinal",101);rejectFileAndRehashedReceipt(capped);
    }
    @Test void exactMinimumCanonicalFileIs3818Bytes()throws Exception{
        var minimal=file();minimal.put("nativeFileSha256",ElmoAuditManifestReportParser.shaUtf8("x")).put("nativeFileBytes",1).put("auditedAt","1970-01-01T00:00:00.000000Z").put("reportedRequestUsed",0).put("reportedRequestLimit",1).put("sampledPageCount",1);
        minimal.putArray("pages").add(file().get("pages").get(0));
        for(var check:minimal.get("checks"))((ObjectNode)check).put("reportedStatus","fail");
        byte[] raw=JSON.writeValueAsBytes(minimal);assertEquals(3818,raw.length);assertEquals("e88280d2cc295d0042e0e4950505116433e8794b7be303aa76f6569b064937c0",ElmoAuditManifestReportParser.shaUtf8(new String(raw,StandardCharsets.US_ASCII)));
        assertEquals(5092,Base64.getEncoder().encodeToString(raw).length());
        assertEquals(1,parse(raw).sampledPageCount());assertEquals(39,parse(raw).checks().size());
    }
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String key:List.of("nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","auditedAt","reportedRequestUsed","reportedRequestLimit","reportedBudgetExhausted","sampledPageCount","pages","checks"))r.set(key,forged.get(key));
        byte[] file=JSON.writeValueAsBytes(forged);
        r.put("fileBytes",file.length);r.put("fileSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)));
        r.put("declarationSha256",ElmoAuditManifestReportParser.digest("elmo-audit-manifest-declaration-v1","1","1","1","1",r.get("nativeRelease").asText(),r.get("nativeFileSha256").asText(),r.get("nativeFileBytes").asText(),r.get("adapterRevision").asText(),r.get("auditedAt").asText(),r.get("reportedRequestUsed").asText(),r.get("reportedRequestLimit").asText(),r.get("reportedBudgetExhausted").booleanValue()?"1":"0",r.get("sampledPageCount").asText()));
        var fields=new ArrayList<String>();fields.add("elmo-audit-manifest-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",ElmoAuditManifestReportParser.digest(fields.toArray(String[]::new)));return r;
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
        assertThrows(ElmoAuditManifestReportParser.Problem.class,()->ElmoAuditManifestReportParser.decodeReceipt(receipt));
    }
}
