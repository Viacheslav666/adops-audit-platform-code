package ru.adops.app.connector.canonry;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class CanonryAgentJourneyReportParserTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static final UUID WORKSPACE=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-03T00:00:00.123456Z");
    public static final CanonryAgentJourneyReportParser.Binding BINDING=new CanonryAgentJourneyReportParser.Binding(WORKSPACE,PROJECT,CONFIG,CanonryAgentJourneyReportParser.CATALOG,"https://example.com");
    // Independently computed exact sealed synthetic GET + CLI positive masked fixture.
    private static final String MASKED="{\"schema\":\"canonry-agent-journey-owner-file-v1\",\"adapterRevision\":\"canonry-agent-journey-offline-v1\",\"nativeFileSha256\":\"3cbbcc7964140446cc7ff3830bf380235d51b274813fcf00f49b8e2539f4e3d9\",\"nativeFileBytes\":4873,\"nativeRelease\":\"v7.200.0\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"declaredSourceSha256\":\"2bc6488a4b47a80ad0591ef89cf33c97e48fb6bedab648105b7ff5b1a10c93e3\",\"reportedAgentId\":\"openai-chatgpt-user\",\"reportedSourceType\":\"generic-log\",\"windowStart\":\"2026-01-02T10:00:00.000000Z\",\"windowEnd\":\"2026-01-02T11:00:00.000000Z\",\"reportedCorrelationBasis\":\"ip-ua\",\"reportedCorrelation\":\"inferred\",\"reportedStartedAt\":\"2026-01-02T10:00:00.000000Z\",\"reportedEndedAt\":\"2026-01-02T10:04:00.000000Z\",\"reportedEventCount\":4,\"reportedErrorCount\":2,\"rows\":[{\"ordinal\":1,\"observedAt\":\"2026-01-02T10:00:00.000000Z\",\"pathSha256\":\"934ce3cba8bd02a4ccba9b8fc016567eead9603f437e1f95b8188ccab761fef7\",\"reportedMethod\":\"GET\",\"reportedStatus\":200,\"reportedVerificationStatus\":\"verified\",\"reportedTrust\":\"verified\",\"reportedTrustReasons\":[\"ip-in-published-list\",\"documented-user-agent\"],\"verificationManifestSha256\":\"f1c42850b431e55204c192f24c36db5ef5cd288a168d224f114d38d6c5864377\"},{\"ordinal\":2,\"observedAt\":\"2026-01-02T10:01:00.000000Z\",\"pathSha256\":\"054f9e439254ae77420642b3202dfbd42927bbb7799209e6ca7de64ca816771b\",\"reportedMethod\":\"GET\",\"reportedStatus\":404,\"reportedVerificationStatus\":\"verified\",\"reportedTrust\":\"verified\",\"reportedTrustReasons\":[\"ip-in-published-list\",\"documented-user-agent\"],\"verificationManifestSha256\":\"f1c42850b431e55204c192f24c36db5ef5cd288a168d224f114d38d6c5864377\"},{\"ordinal\":3,\"observedAt\":\"2026-01-02T10:02:00.000000Z\",\"pathSha256\":\"934ce3cba8bd02a4ccba9b8fc016567eead9603f437e1f95b8188ccab761fef7\",\"reportedMethod\":\"GET\",\"reportedStatus\":200,\"reportedVerificationStatus\":\"verified\",\"reportedTrust\":\"verified\",\"reportedTrustReasons\":[\"ip-in-published-list\",\"documented-user-agent\"],\"verificationManifestSha256\":\"f1c42850b431e55204c192f24c36db5ef5cd288a168d224f114d38d6c5864377\"},{\"ordinal\":4,\"observedAt\":\"2026-01-02T10:04:00.000000Z\",\"pathSha256\":\"54528467d91735c7a5f00ca796b95b07ca0b62af826691982681af7af2cba649\",\"reportedMethod\":\"GET\",\"reportedStatus\":500,\"reportedVerificationStatus\":\"verified\",\"reportedTrust\":\"verified\",\"reportedTrustReasons\":[\"ip-in-published-list\",\"documented-user-agent\"],\"verificationManifestSha256\":\"f1c42850b431e55204c192f24c36db5ef5cd288a168d224f114d38d6c5864377\"}]}";
    public static byte[] fixtureBytes(){return MASKED.getBytes(StandardCharsets.US_ASCII);}
    public static CanonryAgentJourneyReportParser.Receipt fixedReceipt(){return parse(fixtureBytes());}
    private static CanonryAgentJourneyReportParser.Receipt parse(byte[] bytes){return CanonryAgentJourneyReportParser.parse(BINDING,RECEIPT,PARSED,bytes);}
    private static void rejects(String text){assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->parse(text.getBytes(StandardCharsets.US_ASCII)));}
    @Test void sealedProducerVectorAndIndependentFullReceiptProof() throws Exception {
        try(var in=getClass().getResourceAsStream("/canonry-v7.200.0/synthetic-agent-journey-positive.masked.json")){assertNotNull(in);assertArrayEquals(fixtureBytes(),in.readAllBytes());}
        var r=fixedReceipt();assertEquals(2463,r.fileBytes());
        assertEquals("2a1386e35fac80527e0d1c978c766656598b2bbb788b5b1105ab55b0da42841f",r.fileSha256());assertEquals("90521996c13f907fe6948f0e1149ecfc0fc23b1c39f08d48ff74d973ea5f4689",r.bindingSha256());
        assertEquals("203a063d894e930963bf01ce74ebcb39fbca790742dd4f4af0b68538dbff0e39",r.declarationSha256());assertEquals("4e8f3e35e2e65d956396b5b660b185433b2068a289bea5ae211c16c13f70efaa",r.normalizedSha256());
        assertEquals("ddfab1d07c6b1a938379f6bff0e54b0f4bc5ddbefa6754f257ab26715f15b415",CanonryAgentJourneyReportParser.previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900)));
        assertEquals("893b61ff5982c83d04ddb8042fbf4f370475f5d5f0040e7cd72d38ffea0ec318",CanonryAgentJourneyReportParser.confirmHash(WORKSPACE,PROJECT,"owner-é","fixture-key-12345678",RECEIPT,"ddfab1d07c6b1a938379f6bff0e54b0f4bc5ddbefa6754f257ab26715f15b415"));
        assertEquals(4,r.reportedEventCount());assertEquals(2,r.reportedErrorCount());assertEquals(List.of(200,404,200,500),r.rows().stream().map(CanonryAgentJourneyReportParser.Row::reportedStatus).toList());
        assertEquals(r.rows().get(0).pathSha256(),r.rows().get(2).pathSha256());assertEquals("ip-ua",r.reportedCorrelationBasis());assertEquals("inferred",r.reportedCorrelation());
        assertTrue(r.rows().stream().allMatch(row->row.reportedTrustReasons().equals(List.of("ip-in-published-list","documented-user-agent"))&&row.verificationManifestSha256()!=null));
        assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        JsonNode full=JSON.valueToTree(r);assertEquals(35,full.size());assertEquals(r,CanonryAgentJourneyReportParser.decodeReceipt(full));
        var summary=CanonryAgentJourneyReportParser.summary(r);assertEquals(34,summary.size());assertFalse(summary.has("rows"));
        var changed=(ObjectNode)full.deepCopy();changed.put("fileBytes",r.fileBytes()+1);
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.decodeReceipt(changed));
        var changedFlag=(ObjectNode)full.deepCopy();changedFlag.put("authorizesMetricPass",true);assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.decodeReceipt(changedFlag));
    }
    @Test void canonicalAsciiIntegerLexemeAndBase64(){
        for(String forged:List.of(MASKED+"\n",MASKED.replace("\"ordinal\":2","\"ordinal\":2.0"),MASKED.replace("\"reportedEventCount\":4","\"reportedEventCount\":4e0"),MASKED.replace("\"schema\":","\"extra\":1,\"schema\":"),MASKED.replace("\"schema\":","\"schema\":\"duplicate\",\"schema\":"),MASKED.replace("\"nativeRelease\":"," \"nativeRelease\":")))rejects(forged);
        assertArrayEquals(fixtureBytes(),CanonryAgentJourneyReportParser.decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of("AB==","A===","A A=","AA","", "A".repeat(1495)))assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.decodeFile(malformed));
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.decodeFile("A".repeat(87388)));
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->parse(new byte[65537]));
    }
    private static ObjectNode file()throws Exception{return (ObjectNode)JSON.readTree(MASKED);}
    private static ObjectNode row(ObjectNode n,int i){return (ObjectNode)n.get("rows").get(i);}
    @Test void originalDenseWindowAndSummaryEvenWhenRehashed()throws Exception{
        var invalid=file();invalid.put("windowEnd","2026-01-09T10:00:00.001000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();invalid.put("windowEnd","2026-01-02T10:00:00.000000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();invalid.put("windowStart","2026-02-30T10:00:00.000000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,1).put("observedAt","2026-01-02T10:01:00.000001Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,1).put("observedAt","2026-01-02T10:00:00.000000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,3).put("observedAt","2026-01-02T10:32:00.000000Z");invalid.put("reportedEndedAt","2026-01-02T10:32:00.000000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,0).put("observedAt","2026-01-02T09:59:59.999000Z");invalid.put("reportedStartedAt","2026-01-02T09:59:59.999000Z");rejectFileAndRehashedReceipt(invalid);
        invalid=file();invalid.put("reportedErrorCount",1);rejectFileAndRehashedReceipt(invalid);
        invalid=file();invalid.put("reportedEventCount",3);rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,1).put("ordinal",3);rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,0).put("reportedMethod","POST");rejectFileAndRehashedReceipt(invalid);
        invalid=file();row(invalid,0).put("reportedStatus",600);rejectFileAndRehashedReceipt(invalid);
        // Earlier parsed time than observed window is legal in the typed file; DB preview is authoritative.
        assertEquals("2099-01-02T11:00:00.000000Z",parse(MASKED.replace("2026-01-02","2099-01-02").getBytes(StandardCharsets.US_ASCII)).windowEnd());
        var boundary=file();boundary.put("windowEnd","2026-01-09T10:00:00.000000Z");assertEquals(4,parse(JSON.writeValueAsBytes(boundary)).reportedEventCount());
    }
    @Test void finiteReasonOrderAndTrustConsistencyEvenWhenRehashed()throws Exception{
        var n=file();row(n,0).putArray("reportedTrustReasons").add("documented-user-agent").add("ip-in-published-list");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).putArray("reportedTrustReasons").add("ip-in-published-list").add("ip-in-published-list");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).putArray("reportedTrustReasons").add("ip-in-published-list").add("no-ip");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).putArray("reportedTrustReasons").add("documented-user-agent");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).putArray("reportedTrustReasons").add("unusual-user-agent").add("ip-in-published-list").add("documented-user-agent");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).put("reportedVerificationStatus","claimed_unverified");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).put("reportedTrust","unknown");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","unknown");row(n,0).putArray("reportedTrustReasons").add("scanner-path").add("no-ip");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","unknown");row(n,0).putArray("reportedTrustReasons").add("no-ip").add("documented-user-agent");rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).put("verificationManifestSha256",CanonryAgentJourneyReportParser.EMPTY_SHA);rejectFileAndRehashedReceipt(n);
        n=file();row(n,0).putNull("verificationManifestSha256");assertNull(parse(JSON.writeValueAsBytes(n)).rows().getFirst().verificationManifestSha256());
        n=file();row(n,0).putArray("reportedTrustReasons").add("scanner-path").add("unusual-user-agent").add("ip-in-published-list");
        assertEquals("verified",parse(JSON.writeValueAsBytes(n)).rows().getFirst().reportedTrust()); // pinned IP-in reason wins, no authentication claim
    }
    @Test void currentAndFrozenOriginAuthorityAndThreeActualMaskVariants()throws Exception{
        var r=fixedReceipt();CanonryAgentJourneyReportParser.verifyOrigin(r,"https://example.com");
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.verifyOrigin(r,"https://example.org"));
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.parse(new CanonryAgentJourneyReportParser.Binding(WORKSPACE,PROJECT,CONFIG,CanonryAgentJourneyReportParser.CATALOG,"https://example.org"),RECEIPT,PARSED,fixtureBytes()));
        for(String variant:List.of("positive","ordinary","mixed")){
            try(var in=getClass().getResourceAsStream("/canonry-v7.200.0/synthetic-agent-journey-"+variant+".masked.json")){
                assertNotNull(in);var result=parse(in.readAllBytes());assertEquals(variant.equals("ordinary")?3:4,result.reportedEventCount());assertEquals(variant.equals("ordinary")?0:2,result.reportedErrorCount());
                assertFalse(result.authorizesMetricPass());assertFalse(result.populationCoverageKnown());
                if(variant.equals("mixed")){assertEquals(List.of("verified","likely_real","unknown","verified"),result.rows().stream().map(CanonryAgentJourneyReportParser.Row::reportedTrust).toList());assertNull(result.rows().getLast().verificationManifestSha256());}
            }
        }
    }
    @Test void exactMinimumCanonicalAndMaximumDenseRows()throws Exception{
        var n=file();n.put("nativeFileBytes",1).put("windowStart","1970-01-01T00:00:00.000000Z").put("windowEnd","1970-01-01T00:00:00.001000Z").put("reportedStartedAt","1970-01-01T00:00:00.000000Z").put("reportedEndedAt","1970-01-01T00:00:00.000000Z").put("reportedEventCount",1).put("reportedErrorCount",0);
        var item=row(n,0).deepCopy();item.put("observedAt","1970-01-01T00:00:00.000000Z").put("reportedStatus",100).put("reportedVerificationStatus","claimed_unverified").put("reportedTrust","unknown");item.putArray("reportedTrustReasons").add("no-ip");item.putNull("verificationManifestSha256");n.putArray("rows").add(item);
        byte[] raw=JSON.writeValueAsBytes(n);assertEquals(1120,raw.length);assertEquals(1496,Base64.getEncoder().encodeToString(raw).length());assertEquals(1,parse(raw).reportedEventCount());
        var max=file();var template=row(max,0).deepCopy();var rows=max.putArray("rows");max.put("reportedEventCount",100).put("reportedErrorCount",0).put("reportedEndedAt","2026-01-02T10:01:39.000000Z");
        Instant start=Instant.parse("2026-01-02T10:00:00Z");
        for(int i=1;i<=100;i++){var e=template.deepCopy();e.put("ordinal",i).put("observedAt",CanonryAgentJourneyReportParser.timestamp(start.plusSeconds(i-1)));rows.add(e);}
        assertEquals(100,parse(JSON.writeValueAsBytes(max)).rows().size());row(max,99).put("ordinal",101);rejectFileAndRehashedReceipt(max);
    }
    public static ObjectNode rehashedReceipt(ObjectNode forged)throws Exception{
        ObjectNode r=JSON.valueToTree(fixedReceipt());
        for(String key:List.of("nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","declaredSourceSha256","reportedAgentId","reportedSourceType","windowStart","windowEnd","reportedCorrelationBasis","reportedCorrelation","reportedStartedAt","reportedEndedAt","reportedEventCount","reportedErrorCount","rows"))r.set(key,forged.get(key));
        byte[] file=JSON.writeValueAsBytes(forged);r.put("fileBytes",file.length);r.put("fileSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)));
        r.put("declarationSha256",CanonryAgentJourneyReportParser.digest("canonry-agent-journey-declaration-v1","1","1","1","1",r.get("nativeRelease").asText(),r.get("nativeFileSha256").asText(),r.get("nativeFileBytes").asText(),r.get("adapterRevision").asText(),r.get("declaredSourceSha256").asText(),r.get("reportedAgentId").asText(),r.get("reportedSourceType").asText(),r.get("windowStart").asText(),r.get("windowEnd").asText(),r.get("reportedCorrelationBasis").asText(),r.get("reportedCorrelation").asText(),r.get("reportedStartedAt").asText(),r.get("reportedEndedAt").asText(),r.get("reportedEventCount").asText(),r.get("reportedErrorCount").asText()));
        var fields=new ArrayList<String>();fields.add("canonry-agent-journey-receipt-v1");
        r.fields().forEachRemaining(kv->{if(!kv.getKey().equals("normalizedSha256"))tokens(fields,kv.getValue());});
        r.put("normalizedSha256",CanonryAgentJourneyReportParser.digest(fields.toArray(String[]::new)));return r;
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
        assertThrows(CanonryAgentJourneyReportParser.Problem.class,()->CanonryAgentJourneyReportParser.decodeReceipt(receipt));
    }
}
