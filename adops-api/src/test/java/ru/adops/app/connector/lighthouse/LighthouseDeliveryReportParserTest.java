package ru.adops.app.connector.lighthouse;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.*;

/** Synthetic canonical masked vectors only; native golden adapter tests are in scripts. */
public class LighthouseDeliveryReportParserTest {
    private static final ObjectMapper J=new ObjectMapper();
    public static final UUID WS=new UUID(0,1),PROJECT=new UUID(0,2),CONFIG=new UUID(0,3),RECEIPT_ID=new UUID(0,4);
    public static final Instant PARSED=Instant.parse("2026-01-02T00:00:00Z");
    public static final String ORIGIN="https://example.com";
    private static final Binding BINDING=new Binding(WS,PROJECT,CONFIG,CATALOG,ORIGIN);
    private static final String FIXTURE="{\"schema\":\"lighthouse-delivery-owner-file-v1\",\"adapterRevision\":\"lighthouse-delivery-offline-v1\",\"nativeFileSha256\":\"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc\",\"nativeFileBytes\":1000,\"nativeVersion\":\"12.8.2\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"pageUrlSha256\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"observedAt\":\"2026-01-01T00:00:00.123456Z\",\"formFactor\":\"MOBILE\",\"configuredViewport\":{\"width\":412,\"height\":823,\"dprMilli\":1750},\"audits\":[{\"auditKind\":\"TEXT_COMPRESSION\",\"state\":\"MEASURED\",\"reportedItemCount\":4,\"retainedItemCount\":2,\"omittedZeroCount\":1,\"omittedUnsupportedCount\":1,\"omittedLimitCount\":0,\"items\":[{\"ordinal\":1,\"resourceUrlSha256\":\"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\",\"totalBytes\":166320,\"wastedBytes\":134831,\"cacheLifetimeMs\":null},{\"ordinal\":4,\"resourceUrlSha256\":\"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\",\"totalBytes\":17769,\"wastedBytes\":11935,\"cacheLifetimeMs\":null}]},{\"auditKind\":\"CACHE_TTL\",\"state\":\"MEASURED\",\"reportedItemCount\":2,\"retainedItemCount\":2,\"omittedZeroCount\":0,\"omittedUnsupportedCount\":0,\"omittedLimitCount\":0,\"items\":[{\"ordinal\":1,\"resourceUrlSha256\":\"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd\",\"totalBytes\":934513,\"wastedBytes\":934513,\"cacheLifetimeMs\":0},{\"ordinal\":2,\"resourceUrlSha256\":\"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee\",\"totalBytes\":300,\"wastedBytes\":1,\"cacheLifetimeMs\":315360000000}]}]}";
    public static byte[] fixtureBytes(){return FIXTURE.getBytes(StandardCharsets.US_ASCII);}
    public static Receipt fixedReceipt(){return parse(BINDING,RECEIPT_ID,PARSED,fixtureBytes());}
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(fixtureBytes());}
    private static Receipt parseFile(ObjectNode raw)throws Exception{return parse(BINDING,RECEIPT_ID,PARSED,J.writeValueAsBytes(raw));}
    private static ObjectNode audit(ObjectNode raw,int ordinal){return (ObjectNode)raw.get("audits").get(ordinal);}
    private static ObjectNode item(ObjectNode raw,int a,int i){return (ObjectNode)audit(raw,a).get("items").get(i);}
    @Test void exactIndependentTokenVectorsAndTtlZeroMax(){
        var r=fixedReceipt();assertFalse(r.authorizesMetricPass());assertFalse(r.populationCoverageKnown());
        assertEquals(28,J.valueToTree(r).size());assertEquals(1546,r.fileBytes());
        assertEquals("34b5c316f9bd86642c0317e31654dd8e1b9164761096f9c38900fa9aa2b1372f",r.fileSha256());
        assertEquals("b9e5de79bc7fbde0dd732406aed55188973f1b555ccf8f0160ca09e0604c7739",r.bindingSha256());
        assertEquals("096eba9948bff40076938693f866aaf138558427944163dc8d4b88297cbe36e2",r.declarationSha256());
        assertEquals("c6d1763ba52bb4693b477f2af233a28f9420fe80c53566d3b1c39eda7fd6de85",r.normalizedSha256());
        String preview=previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900));
        assertEquals("5e0f9ade8b34a22415978c8cf7017c70f54d95647a1d10f8900ec46612adaec5",preview);
        assertEquals("ceb0c14ffe6dfa5fb3a3158969343c69ff60bc289908ceda41444781c8dcf4cc",confirmHash(WS,PROJECT,"owner-é","fixture-key-12345678",RECEIPT_ID,preview));
        assertEquals(List.of(1,4),r.audits().getFirst().items().stream().map(Item::ordinal).toList());
        assertEquals(r.audits().getFirst().items().getFirst().resourceUrlSha256(),r.audits().getFirst().items().getLast().resourceUrlSha256());
        assertNull(r.audits().getFirst().items().getFirst().cacheLifetimeMs());
        assertEquals(Long.valueOf(0),r.audits().getLast().items().getFirst().cacheLifetimeMs());assertEquals(Long.valueOf(315360000000L),r.audits().getLast().items().getLast().cacheLifetimeMs());
        assertEquals(r,decodeReceipt(J.valueToTree(r)));var summary=summary(r);assertEquals(28,summary.size());
        for(var a:summary.get("audits")){assertEquals(7,a.size());assertFalse(a.has("items"));}
        assertEquals(8,J.valueToTree(r).get("audits").get(0).size());assertEquals(2,r.audits().getFirst().retainedItemCount().intValue());
    }
    @Test void strictCanonicalBytesBase64ScopeAndDates()throws Exception{
        assertArrayEquals(fixtureBytes(),decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String bad:List.of("","Zg","Zh==","Zg= ","Zg===","Zg==\n"))assertThrows(Problem.class,()->decodeFile(bad));
        assertEquals("LIGHTHOUSE_DELIVERY_FILE_LIMIT",assertThrows(Problem.class,()->decodeFile("A".repeat(MAX_BASE64_CHARS+4))).code());
        for(String bad:List.of(" "+FIXTURE,FIXTURE+"\n",FIXTURE.replace("\\"," "),FIXTURE.replace("\"schema\":","\"unknown\":"))){
            if(bad.equals(FIXTURE))continue;
            assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,bad.getBytes(StandardCharsets.UTF_8)));
        }
        var reordered=FIXTURE.replaceFirst("\\{\"schema\":\"[^\"]+\",\"adapterRevision\":\"[^\"]+\",","{\"adapterRevision\":\"lighthouse-delivery-offline-v1\",\"schema\":\"lighthouse-delivery-owner-file-v1\",");
        assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,reordered.getBytes(StandardCharsets.UTF_8)));
        String duplicate=FIXTURE.replaceFirst("\\{","{\"schema\":\"lighthouse-delivery-owner-file-v1\",");assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,duplicate.getBytes(StandardCharsets.UTF_8)));
        String noncanonical=FIXTURE.replace("\"nativeFileBytes\":1000","\"nativeFileBytes\":1e3");assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,noncanonical.getBytes(StandardCharsets.UTF_8)));
        var raw=fixture();raw.put("expectedOriginSha256","f".repeat(64));assertEquals("INVALID_LIGHTHOUSE_DELIVERY_SCOPE",assertThrows(Problem.class,()->parseFile(raw)).code());
        assertEquals(ORIGIN,expectedOrigin("https://example.com:443/fixture"));
        var future=fixture();future.put("observedAt","9999-12-31T23:59:59.999999Z");assertEquals("9999-12-31T23:59:59.999999Z",parseFile(future).observedAt()); // DB preview time is authoritative.
        for(String date:List.of("2026-02-30T00:00:00.000000Z","2026-01-01T00:00:60.000000Z","2026-01-01T00:00:00Z")){var n=fixture();n.put("observedAt",date);assertThrows(Problem.class,()->parseFile(n));}
    }
    @Test void nullableStatesAndAllHundredNoTruncationInParser()throws Exception{
        var raw=fixture();ObjectNode a=audit(raw,0);
        a.put("state","MISSING");for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))a.putNull(k);a.putArray("items");
        assertEquals("MISSING",parseFile(raw).audits().getFirst().state());a.put("state","UNAVAILABLE");assertEquals("UNAVAILABLE",parseFile(raw).audits().getFirst().state());
        a.put("state","MEASURED");for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))a.put(k,0);
        assertEquals(0,parseFile(raw).audits().getFirst().retainedItemCount().intValue());
        raw=fixture();a=audit(raw,0);var template=item(raw,0,0).deepCopy();var rows=a.putArray("items");
        a.put("reportedItemCount",500).put("retainedItemCount",100).put("omittedZeroCount",0).put("omittedUnsupportedCount",2).put("omittedLimitCount",398);
        for(int i=3;i<=102;i++)rows.add(template.deepCopy().put("ordinal",i));
        assertEquals(100,parseFile(raw).audits().getFirst().items().size());
        var bad=raw.deepCopy();item(bad,0,99).put("ordinal",103);
        var ex=assertThrows(Problem.class,()->parseFile(bad));assertEquals("TEXT_COMPRESSION",ex.auditKind());assertEquals(Integer.valueOf(103),ex.ordinal());
    }
    @Test void malformedTypedFieldsAndForgedRehashedReceiptFailClosed()throws Exception{
        for(long ttl:List.of(-1L,315360000001L)){var raw=fixture();item(raw,1,0).put("cacheLifetimeMs",ttl);var ex=assertThrows(Problem.class,()->parseFile(raw));assertEquals("CACHE_TTL",ex.auditKind());assertEquals(Integer.valueOf(1),ex.ordinal());}
        var raw=fixture();item(raw,0,0).put("cacheLifetimeMs",0);assertThrows(Problem.class,()->parseFile(raw));
        var zero=fixture();item(zero,0,0).put("wastedBytes",0);assertThrows(Problem.class,()->parseFile(zero));
        var dup=fixture();item(dup,0,1).put("ordinal",1);assertThrows(Problem.class,()->parseFile(dup));
        var count=fixture();audit(count,0).put("retainedItemCount",3);assertThrows(Problem.class,()->parseFile(count));
        var extra=fixture();item(extra,0,0).put("rawUrl","PRIVATE");assertThrows(Problem.class,()->parseFile(extra));
        var forged=(ObjectNode)J.valueToTree(fixedReceipt());forged.put("fileSha256","f".repeat(64));recomputeNormalized(forged);
        assertEquals("INVALID_STORED_LIGHTHOUSE_DELIVERY_SOURCE",assertThrows(Problem.class,()->decodeReceipt(forged)).code());
        var flag=(ObjectNode)J.valueToTree(fixedReceipt());flag.put("authorizesMetricPass",true);recomputeNormalized(flag);assertThrows(Problem.class,()->decodeReceipt(flag));
        var swapped=(ObjectNode)J.valueToTree(fixedReceipt());((ObjectNode)swapped.get("audits").get(0)).put("state","UNAVAILABLE");recomputeNormalized(swapped);assertThrows(Problem.class,()->decodeReceipt(swapped));
    }
    private static void recomputeNormalized(ObjectNode r){
        var fields=new ArrayList<String>();fields.add("lighthouse-delivery-receipt-v1");
        r.fields().forEachRemaining(e->{if(!"normalizedSha256".equals(e.getKey()))collect(fields,e.getValue());});
        r.put("normalizedSha256",digest(fields.toArray(String[]::new)));
    }
    private static void collect(List<String> fields,JsonNode n){
        if(n.isNull())fields.add(null);
        else if(n.isObject()){fields.add("1");n.elements().forEachRemaining(x->collect(fields,x));}
        else if(n.isArray()){fields.add(Integer.toString(n.size()));n.elements().forEachRemaining(x->collect(fields,x));}
        else if(n.isBoolean())fields.add(n.booleanValue()?"1":"0");
        else fields.add(n.asText());
    }
}
