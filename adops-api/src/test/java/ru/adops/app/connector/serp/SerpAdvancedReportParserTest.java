package ru.adops.app.connector.serp;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.serp.SerpAdvancedReportParser.*;

/** Synthetic normalized bytes generated from the independent stdlib fixture, no real provider report. */
public class SerpAdvancedReportParserTest {
    private static final ObjectMapper J=new ObjectMapper();
    public static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT_ID=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-02T00:00:00Z");
    private static final Binding BINDING=new Binding(WS,PROJECT,CONFIG,CATALOG,"https://example.com");
    private static final String FIXTURE="{\"schema\":\"serp-advanced-owner-file-v1\",\"adapterRevision\":\"serp-advanced-offline-v1\",\"nativeFileSha256\":\"50b4f5432cb8e5d8b2c17287ce58a738cb5e1dc43f7744b7c71982b7b8540c6a\",\"nativeFileBytes\":2417,\"nativeApiVersion\":\"0.1.20260101\",\"expectedOriginSha256\":\"100680ad546ce6a577f42f52df33b4cfdca756859e664b8d7de329b150d09ce9\",\"querySha256\":\"8a588e173ce012e76e5d60fa6974d411fa01449b2da75eb44e1b0be6345454d5\",\"searchDomainSha256\":\"d4c9d9027326271a89ce51fcaf328ed673f17be33469ff979e8ab8dd501e664f\",\"locationCode\":2840,\"languageCode\":\"en\",\"device\":\"DESKTOP\",\"os\":\"WINDOWS\",\"observedAt\":\"2026-01-01T00:00:00Z\",\"spellState\":\"NONE_REPORTED\",\"correctionType\":null,\"correctedQuerySha256\":null,\"nativeItemsState\":\"ARRAY_RETAINED\",\"nativeItemsCount\":5,\"typeSummary\":[{\"type\":\"ORGANIC\",\"listed\":true},{\"type\":\"FEATURED_SNIPPET\",\"listed\":true},{\"type\":\"PEOPLE_ALSO_ASK\",\"listed\":true},{\"type\":\"AI_OVERVIEW\",\"listed\":true}],\"items\":[{\"itemOrdinal\":1,\"type\":\"ORGANIC\",\"rankGroup\":1,\"rankAbsolute\":1,\"page\":1,\"position\":\"LEFT\",\"url\":{\"state\":\"USABLE\",\"urlSha256\":\"2dce0a4c50441bfccfa9caf4b58c3cba6e06c420505dd829f0436de1aa44baac\",\"hostSha256\":\"a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947\"},\"details\":null},{\"itemOrdinal\":3,\"type\":\"FEATURED_SNIPPET\",\"rankGroup\":1,\"rankAbsolute\":3,\"page\":1,\"position\":\"LEFT\",\"url\":{\"state\":\"UNSAFE_OR_UNSUPPORTED\",\"urlSha256\":null,\"hostSha256\":null},\"details\":null},{\"itemOrdinal\":4,\"type\":\"PEOPLE_ALSO_ASK\",\"rankGroup\":1,\"rankAbsolute\":4,\"page\":1,\"position\":\"LEFT\",\"url\":null,\"details\":{\"questionsState\":\"ARRAY_RETAINED\",\"questions\":[{\"questionOrdinal\":2,\"questionSha256\":\"c09d7b1a01bef9878f572b6f4dcf2c8f66aa779a28fb466ef82cf5b0fc1e7d92\",\"expandedState\":\"ARRAY_RETAINED\",\"answers\":[{\"answerOrdinal\":2,\"url\":{\"state\":\"UNAVAILABLE\",\"urlSha256\":null,\"hostSha256\":null},\"textState\":\"EMPTY\"},{\"answerOrdinal\":3,\"url\":{\"state\":\"USABLE\",\"urlSha256\":\"2dce0a4c50441bfccfa9caf4b58c3cba6e06c420505dd829f0436de1aa44baac\",\"hostSha256\":\"a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947\"},\"textState\":\"NONEMPTY\"}],\"otherExpandedCount\":1}],\"otherChildCount\":1}},{\"itemOrdinal\":5,\"type\":\"AI_OVERVIEW\",\"rankGroup\":1,\"rankAbsolute\":5,\"page\":1,\"position\":\"LEFT\",\"url\":null,\"details\":{\"asynchronous\":true,\"markdownState\":\"UNAVAILABLE\",\"elementsState\":\"ARRAY_RETAINED\",\"elements\":[{\"elementOrdinal\":2,\"textState\":\"NONEMPTY\",\"referencesState\":\"ARRAY_RETAINED\",\"references\":[{\"referenceOrdinal\":1,\"url\":{\"state\":\"USABLE\",\"urlSha256\":\"2dce0a4c50441bfccfa9caf4b58c3cba6e06c420505dd829f0436de1aa44baac\",\"hostSha256\":\"a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947\"}},{\"referenceOrdinal\":3,\"url\":{\"state\":\"USABLE\",\"urlSha256\":\"2dce0a4c50441bfccfa9caf4b58c3cba6e06c420505dd829f0436de1aa44baac\",\"hostSha256\":\"a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947\"}}],\"otherReferenceCount\":1}],\"otherElementCount\":1,\"referencesState\":\"ARRAY_RETAINED\",\"references\":[{\"referenceOrdinal\":1,\"url\":{\"state\":\"USABLE\",\"urlSha256\":\"2dce0a4c50441bfccfa9caf4b58c3cba6e06c420505dd829f0436de1aa44baac\",\"hostSha256\":\"a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947\"}}],\"otherReferenceCount\":0}}]}";
    public static byte[] fixtureBytes(){return FIXTURE.getBytes(StandardCharsets.US_ASCII);}
    public static Receipt fixedReceipt(){return parse(BINDING,RECEIPT_ID,PARSED,fixtureBytes());}
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(fixtureBytes());}
    private static Receipt parseNode(ObjectNode node)throws Exception{return parse(BINDING,RECEIPT_ID,PARSED,J.writeValueAsBytes(node));}
    @Test void independentPythonDigestVectorsAndExactReceipt(){
        var r=fixedReceipt();assertEquals(3145,r.fileBytes());assertEquals("3ce6ee2a615429c7c057316b19154a3ac56eb8cdf2ff240d04734844f15825fe",r.fileSha256());
        assertEquals("cffad14ce58e4aec0afd96137163b930eb7860194f3e3720a1a11203006a7a90",r.bindingSha256());
        assertEquals("3dcc91af7323f5112aab1ea77bd0315074a7948ae740b4a8870ae1c0236a75c6",r.declarationSha256());
        assertEquals("daac3fe9fb85e3c5f80d6ba54f35e4199afff3c3b1a46847204a0b5531703b25",r.normalizedSha256());
        var preview=previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900));assertEquals("14fa02175f3ccaaa8a9ea7b0543e00d32363ba7217ffc6cb98b0bd5555bff9d6",preview);
        assertEquals("f63099e8ae15d7b97545a15071abef438014f2f31beacf930765a5014c54411b",confirmHash(WS,PROJECT,"owner-é","fixture-key-12345678",RECEIPT_ID,preview));
        assertEquals("996fb039787cc631a785798473b79bae75c734238df405ba38dae66881ab176d",digest("V045",null,"","é"));
        assertEquals(new Counts(4,1,1,1,1,1,1,2,1,3,5,1,1),r.counts());
        assertFalse(r.populationCoverageKnown());assertFalse(r.authorizesMetricPass());
        assertEquals(List.of(1,3,4,5),r.items().stream().map(Item::itemOrdinal).toList());
        assertEquals("UNSAFE_OR_UNSUPPORTED",r.items().get(1).url().state());
        var paa=(PaaDetails)r.items().get(2).details();assertEquals(2,paa.questions().getFirst().questionOrdinal());
        assertEquals(List.of(2,3),paa.questions().getFirst().answers().stream().map(Answer::answerOrdinal).toList());
        var aio=(AioDetails)r.items().get(3).details();assertTrue(aio.asynchronous());assertEquals(2,aio.elements().getFirst().elementOrdinal());
        assertEquals(List.of(1,3),aio.elements().getFirst().references().stream().map(Reference::referenceOrdinal).toList());
        JsonNode node=J.valueToTree(r);assertEquals(38,node.size());assertEquals(r,decodeReceipt(node));assertEquals(37,summary(r).size());assertFalse(summary(r).has("items"));
        assertFalse(node.toString().contains("example.com"));assertFalse(node.toString().contains("synthetic fixture literal"));assertFalse(node.has("taskId"));
    }
    @Test void canonicalBytesOnlyAndBase64(){
        assertArrayEquals(fixtureBytes(),decodeFile(Base64.getEncoder().encodeToString(fixtureBytes())));
        for(String malformed:List.of(FIXTURE+"\n",FIXTURE.replaceFirst("\\{","{ "),FIXTURE.replace("\"locationCode\":2840","\"locationCode\":2840.0"),FIXTURE.replace("\"locationCode\":2840","\"locationCode\":2.84e3"),
            FIXTURE.replace("\"schema\":","\"schema\":\"serp-advanced-owner-file-v1\",\"schema\":"),FIXTURE.replace("\"device\":\"DESKTOP\"","\"device\":\"DE\\u0053KTOP\""),
            FIXTURE.replace("\"device\":\"DESKTOP\",\"os\":\"WINDOWS\"","\"os\":\"WINDOWS\",\"device\":\"DESKTOP\""))){
            var p=assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,malformed.getBytes(StandardCharsets.UTF_8)));assertFalse(p.toString().contains("DESKTOP"));
        }
        for(String bad:List.of("AB==","AAB=","AQ==\n","AAAA=",""))assertThrows(Problem.class,()->decodeFile(bad));
        assertEquals("SERP_FILE_LIMIT",assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,new byte[MAX_FILE_BYTES+1])).code());
        assertThrows(Problem.class,()->parse(BINDING,RECEIPT_ID,PARSED,new byte[]{(byte)0xef,(byte)0xbb,(byte)0xbf,123,125}));
    }
    @Test void strictNestedOrdinalsStatesAndMetadata()throws Exception{
        var raw=fixture();var items=raw.get("items");((ObjectNode)items.get(0)).put("itemOrdinal",6);
        assertThrows(Problem.class,()->parseNode(raw));
        var dup=fixture();((ObjectNode)dup.get("items").get(1)).put("itemOrdinal",1);assertThrows(Problem.class,()->parseNode(dup));
        var bad=fixture();((ObjectNode)bad.get("items").get(0).get("url")).put("state","UNAVAILABLE");assertThrows(Problem.class,()->parseNode(bad));
        var paa=fixture();((ObjectNode)paa.get("items").get(2).get("details").get("questions").get(0)).put("questionOrdinal",3);assertThrows(Problem.class,()->parseNode(paa));
        var aio=fixture();((ObjectNode)aio.get("items").get(3).get("details").get("elements").get(0)).put("referencesState","NOT_AVAILABLE");assertThrows(Problem.class,()->parseNode(aio));
        var summary=fixture();((ObjectNode)summary.get("typeSummary").get(0)).put("listed",false);assertThrows(Problem.class,()->parseNode(summary));
        var scope=fixture();scope.put("expectedOriginSha256","a".repeat(64));assertEquals("INVALID_SERP_SCOPE",assertThrows(Problem.class,()->parseNode(scope)).code());
        var hash=fixture();hash.put("querySha256",EMPTY_SHA);assertThrows(Problem.class,()->parseNode(hash));
        var device=fixture();device.put("os","IOS");assertThrows(Problem.class,()->parseNode(device));
        var spell=fixture();spell.put("correctionType","DID_YOU_MEAN");assertThrows(Problem.class,()->parseNode(spell));
        var time=fixture();time.put("observedAt","2026-02-30T00:00:00Z");assertThrows(Problem.class,()->parseNode(time));
    }
    @Test void unavailableEmptyAndListedOnlyStayDistinct()throws Exception{
        var n=fixture();n.put("nativeItemsState","NOT_AVAILABLE").put("nativeItemsCount",0);n.putArray("items");
        var missing=parseNode(n);assertEquals("NOT_AVAILABLE",missing.nativeItemsState());assertEquals(new Counts(0,0,0,0,0,0,0,0,0,0,0,0,0),missing.counts());assertTrue(missing.typeSummary().stream().allMatch(TypeSummary::listed));
        n.put("nativeItemsState","ARRAY_RETAINED");var empty=parseNode(n);assertEquals("ARRAY_RETAINED",empty.nativeItemsState());assertNotEquals(missing.normalizedSha256(),empty.normalizedSha256());
        n.put("nativeItemsCount",8);var other=parseNode(n);assertEquals(8,other.counts().otherTopItems());assertEquals(0,other.counts().retainedItems());
    }
    @Test void storedReceiptRevalidatesTypedShapeAndDigest()throws Exception{
        var r=fixedReceipt();ObjectNode raw=J.valueToTree(r);
        var wrong=raw.deepCopy();wrong.put("normalizedSha256","b".repeat(64));assertEquals("INVALID_STORED_SERP_SOURCE",assertThrows(Problem.class,()->decodeReceipt(wrong)).code());
        var flag=raw.deepCopy();flag.put("populationCoverageKnown",true);assertThrows(Problem.class,()->decodeReceipt(flag));
        var count=raw.deepCopy();((ObjectNode)count.get("counts")).put("usableUrls",4);assertThrows(Problem.class,()->decodeReceipt(count));
        var unknown=raw.deepCopy();unknown.put("rawQuery","not retained");assertThrows(Problem.class,()->decodeReceipt(unknown));
        var time=fixture();time.put("observedAt","2026-01-02T00:00:01Z");
        // Source seconds are independently constrained by DB preview.createdAt, not earlier parser timestamp.
        assertEquals("2026-01-02T00:00:01Z",parseNode(time).observedAt());
        assertThrows(Problem.class,()->expectedOrigin("http://example.com/"));assertEquals("https://example.com",expectedOrigin("https://example.com:443/path"));
    }
}
