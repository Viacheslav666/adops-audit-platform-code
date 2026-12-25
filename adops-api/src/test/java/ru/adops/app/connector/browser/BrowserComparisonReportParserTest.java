package ru.adops.app.connector.browser;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.browser.BrowserComparisonReportParser.*;

/** Synthetic local format fixtures only; never site captures. */
public class BrowserComparisonReportParserTest {
    private static final ObjectMapper J=new ObjectMapper();
    public static final UUID WS=UUID.fromString("00000000-0000-0000-0000-000000000001"),PROJECT=UUID.fromString("00000000-0000-0000-0000-000000000002"),
        CONFIG=UUID.fromString("00000000-0000-0000-0000-000000000003"),RECEIPT_ID=UUID.fromString("00000000-0000-0000-0000-000000000004");
    public static final Instant PARSED=Instant.parse("2026-01-02T00:00:00Z");
    private static final Binding BINDING=new Binding(WS,PROJECT,CONFIG,CATALOG,"https://audit.example.com");
    private static final String FIXTURE="{\"schema\":\"browser-comparison-file-v1\",\"capturedStartAt\":\"2026-01-01T00:00:00Z\",\"capturedEndAt\":\"2026-01-01T00:00:00Z\",\"browserFamily\":\"CHROMIUM\",\"browserVersion\":\"132.0.1\",\"runSha256\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"releaseSha256\":\"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb\",\"locale\":\"ru-RU\",\"region\":\"RU\",\"contextSha256\":\"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc\",\"groups\":[{\"targetUrl\":\"https://audit.example.com/\",\"mainSelectorSha256\":\"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd\",\"profiles\":[{\"profile\":\"DESKTOP_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"9999999999999999999999999999999999999999999999999999999999999999\",\"documentClientWidthCssPx\":1280,\"documentScrollWidthCssPx\":1280,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"MOBILE_360_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee\",\"documentClientWidthCssPx\":360,\"documentScrollWidthCssPx\":365,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"8888888888888888888888888888888888888888888888888888888888888888\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"MOBILE_390_JS_ON\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff\",\"documentClientWidthCssPx\":390,\"documentScrollWidthCssPx\":390,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":10,\"sha256\":\"6666666666666666666666666666666666666666666666666666666666666666\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}},{\"profile\":\"DESKTOP_JS_OFF\",\"state\":\"CAPTURED\",\"capturedAt\":\"2026-01-01T00:00:00Z\",\"finalUrl\":\"https://audit.example.com/\",\"httpStatus\":200,\"userAgentSha256\":\"9999999999999999999999999999999999999999999999999999999999999999\",\"documentClientWidthCssPx\":1280,\"documentScrollWidthCssPx\":1280,\"title\":{\"state\":\"MEASURED_NONEMPTY\",\"codePointCount\":3,\"sha256\":\"7777777777777777777777777777777777777777777777777777777777777777\"},\"mainText\":{\"state\":\"MEASURED_EMPTY\",\"codePointCount\":0,\"sha256\":\"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855\"},\"h1Count\":1,\"canonical\":{\"state\":\"SINGLE\",\"hrefSha256\":\"5555555555555555555555555555555555555555555555555555555555555555\"}}]}]}";
    public static byte[] fixtureBytes(){return FIXTURE.getBytes(StandardCharsets.UTF_8);}
    private static ObjectNode fixture()throws Exception{return (ObjectNode)J.readTree(fixtureBytes());}
    private static Profile profile(Receipt r,int ordinal){return r.groups().getFirst().profiles().get(ordinal-1);}
    private static ObjectNode group(ObjectNode n){return (ObjectNode)n.get("groups").get(0);}
    private static ObjectNode profile(ObjectNode n,int ordinal){return (ObjectNode)group(n).get("profiles").get(ordinal-1);}
    private static Receipt parse(ObjectNode n)throws Exception{return BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,J.writeValueAsBytes(n));}
    public static Receipt fixedReceipt(){return BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,fixtureBytes());}
    private static void rejected(String code,org.junit.jupiter.api.function.Executable action){assertEquals(code,assertThrows(Problem.class,action).code());}
    @Test void fixedIndependentDigestVectorsAndExactMasking()throws Exception{
        var r=fixedReceipt();assertEquals("10f49731744c960fdb142be9f5dffb9ec7f7bee3d9e861f79016bfa9253b75e0",r.rawFileSha256());assertEquals(3331,r.rawFileBytes());
        assertEquals("69d5e94eeacbfb06781003963fad5d6cde206848335eba5e1c0d9577c55642a9",r.expectedOriginSha256());assertEquals("f45c2873f9af11b36b9ac687aa433b0b718dd6a79bf886e8cc50a14aad076ba4",r.bindingSha256());
        assertEquals("7f088c591fa2f0547f750dc57197e49e1f1d3d6adc8fcb1baa9f5faa32446985",r.declarationSha256());assertEquals("4af34c78a422c423edc6353c59668b61d6d0d7cb26515c11a49077a98e9db084",r.normalizedSha256());
        var preview=previewHash(r,"owner-é",PARSED,PARSED.plusSeconds(900));assertEquals("1f547bef9bbf50e3c718ce00719c93f42a834b10fa25a4f78eb161f0512afcc8",preview);
        assertEquals("75c4d281cf9c48b79e3644d5f5890101ed211f9473aa04f077194b1f50f86d89",confirmHash(WS,PROJECT,"owner-é","test-key-12345678",RECEIPT_ID,preview));
        assertEquals("bbf00a3db40bedfadaa6756cd8a060b30badc64c9ca3391e941375c532ffa36d",digest("V041",null,"","é","2026-01-01T00:00:00.000000Z"));
        assertEquals("2026-01-01T00:00:00.000000Z",r.capturedStartAt());assertEquals(1,r.groupsReturned());assertEquals(4,r.capturedProfiles());
        assertEquals(2,r.mobileWidthMeasuredProfiles());assertEquals(1,r.pairDesktopMobile360Eligible());assertEquals(1,r.pairDesktopMobile390Eligible());assertEquals(1,r.pairDesktopJsToggleEligible());
        assertEquals(4,r.titleMeasuredProfiles());assertEquals(4,r.mainTextMeasuredProfiles());assertEquals(4,r.h1MeasuredProfiles());assertEquals(4,r.canonicalMeasuredProfiles());
        assertEquals("MEASURED_EMPTY",profile(r,4).mainText().state());assertEquals(365,profile(r,2).documentScrollWidthCssPx().intValue());
        assertFalse(r.populationCoverageKnown());assertFalse(r.authorizesMetricPass());assertFalse(r.historicalReleaseVerified());assertFalse(r.captureProvenanceVerified());
        JsonNode node=J.valueToTree(r);assertEquals(r,decodeReceipt(node));assertFalse(summary(r).has("groups"));assertEquals(node.size()-1,summary(r).size());
        String masked=node.toString();assertFalse(masked.contains("audit.example.com"));assertFalse(masked.contains("targetUrl"));assertFalse(masked.contains("finalUrl"));assertFalse(masked.contains("userAgent\""));
        assertEquals(249,regions().size());assertFalse(regions().contains("ZZ"));assertFalse(regions().contains("XK"));assertTrue(regions().containsAll(Set.of("AQ","BV","HM","UM")));
    }
    @Test void explicitNullsFailuresAndUnknownComparability()throws Exception{
        var n=fixture();n.putNull("locale");var p2=profile(n,2);p2.put("state","TIMEOUT");
        for(String k:List.of("finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))p2.putNull(k);
        var p3=profile(n,3);p3.put("state","NOT_CAPTURED");
        for(String k:List.of("capturedAt","finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical"))p3.putNull(k);
        var r=parse(n);assertEquals(2,r.capturedProfiles());assertEquals(1,r.failedProfiles());assertEquals(1,r.timeoutProfiles());assertEquals(1,r.notCapturedProfiles());
        assertEquals(0,r.mobileWidthMeasuredProfiles());assertEquals(0,r.pairDesktopJsToggleEligible());assertNull(profile(r,2).title());assertNull(profile(r,3).capturedAt());
        assertFalse(r.groups().getFirst().pairDesktopMobile360Eligible());assertEquals(r,decodeReceipt(J.valueToTree(r)));
    }
    @Test void rejectsBadScopeAndNeverEchoesRawUrl()throws Exception{
        for(String target:List.of("http://audit.example.com/","https://AUDIT.example.com/","https://audit.example.com:443/","https://audit.example.com","https://other.example.com/","https://audit.example.com/%2f","https://audit.example.com/a/../b","https://audit.example.com/a?token=secret","https://audit.example.com/a#secret","https://audit.example.com/admin/page","https://audit.example.com/a;b")){
            var n=fixture();group(n).put("targetUrl",target);var e=assertThrows(Problem.class,()->parse(n));assertEquals("BROWSER_COMPARISON_INVALID_TARGET",e.code());assertFalse(e.toString().contains(target));assertEquals(1,e.groupOrdinal().intValue());
        }
        var n=fixture();profile(n,1).put("finalUrl","https://audit.example.com/different");rejected("BROWSER_COMPARISON_INVALID_TARGET",()->parse(n));
        assertEquals("https://audit.example.com",expectedOrigin("https://audit.example.com:443/path"));rejected("BROWSER_COMPARISON_INVALID_TARGET",()->expectedOrigin("http://audit.example.com/"));
    }
    @Test void rejectsShapeUnicodeDuplicateProfilesAndInvalidStateCombinations()throws Exception{
        var extra=fixture();extra.put("rawHtml","<p>secret</p>");rejected("BROWSER_COMPARISON_INVALID_REPORT",()->parse(extra));
        var n=fixture();profile(n,2).put("profile","DESKTOP_JS_ON");rejected("BROWSER_COMPARISON_DUPLICATE_PROFILE",()->parse(n));
        var wrong=fixture();profile(wrong,2).put("documentScrollWidthCssPx",359);rejected("BROWSER_COMPARISON_INVALID_MEASUREMENT",()->parse(wrong));
        var bad=fixture();((ObjectNode)profile(bad,4).get("mainText")).put("codePointCount",1);rejected("BROWSER_COMPARISON_INVALID_MEASUREMENT",()->parse(bad));
        var badEmpty=fixture();((ObjectNode)profile(badEmpty,1).get("title")).put("sha256",EMPTY_SHA);rejected("BROWSER_COMPARISON_INVALID_MEASUREMENT",()->parse(badEmpty));
        var status=fixture();profile(status,1).put("httpStatus",200.0);rejected("BROWSER_COMPARISON_INVALID_PROFILE",()->parse(status));
        var failed=fixture();profile(failed,1).put("state","BLOCKED");rejected("BROWSER_COMPARISON_INVALID_PROFILE",()->parse(failed));
        rejected("BROWSER_COMPARISON_INVALID_REPORT",()->BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,FIXTURE.replace("\"browserFamily\":","\"schema\":\"browser-comparison-file-v1\",\"browserFamily\":").getBytes(StandardCharsets.UTF_8)));
        var unicode=FIXTURE.replace("\"132.0.1\"","\"\\uD800\"");rejected("BROWSER_COMPARISON_INVALID_ENCODING",()->BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,unicode.getBytes(StandardCharsets.UTF_8)));
        var badRegion=fixture();badRegion.put("region","ZZ");rejected("BROWSER_COMPARISON_INVALID_METADATA",()->parse(badRegion));
    }
    @Test void timestampsBoundsAndTypedStateAreExact()throws Exception{
        for(String bad:List.of("2026-01-01T24:00:00Z","2026-01-01T00:00:60Z","2026-02-30T00:00:00Z","2026-01-01T00:00:00.0000001Z","2026-01-01T00:00:00+00:00")){
            var n=fixture();n.put("capturedStartAt",bad);rejected("BROWSER_COMPARISON_INVALID_TIMESTAMP",()->parse(n));
        }
        var wide=fixture();wide.put("capturedStartAt","2025-12-31T23:59:59Z");rejected("BROWSER_COMPARISON_INVALID_TIMESTAMP",()->parse(wide));
        var future=fixture();future.put("capturedEndAt","2026-01-03T00:00:00Z");rejected("BROWSER_COMPARISON_INVALID_TIMESTAMP",()->parse(future));
        var pair=fixture();profile(pair,2).put("capturedAt","2026-01-01T00:10:00.000001Z");pair.put("capturedEndAt","2026-01-01T00:10:00.000001Z");assertFalse(parse(pair).groups().getFirst().pairDesktopMobile360Eligible());
        profile(pair,2).put("capturedAt","2026-01-01T00:10:00Z");pair.put("capturedEndAt","2026-01-01T00:10:00Z");assertTrue(parse(pair).groups().getFirst().pairDesktopMobile360Eligible());
    }
    @Test void parsedAtIsNotTheAuthoritativePreviewCreationTime()throws Exception{
        var n=fixture();String when="2026-01-02T00:00:00.000001Z";n.put("capturedStartAt",when);n.put("capturedEndAt",when);
        for(int p=1;p<=4;p++)profile(n,p).put("capturedAt",when);
        var r=parse(n);assertEquals(when,r.capturedEndAt());assertEquals(r,decodeReceipt(J.valueToTree(r)));
        // DB/service preview proof must enforce end <= authoritative preview.createdAt, which parser cannot know.
    }
    @Test void exactSizeGroupsAndBase64Boundaries()throws Exception{
        byte[] raw=fixtureBytes();var max=Arrays.copyOf(raw,MAX_FILE_BYTES);Arrays.fill(max,raw.length,max.length,(byte)' ');assertEquals(MAX_FILE_BYTES,BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,max).rawFileBytes());
        rejected("BROWSER_COMPARISON_FILE_LIMIT",()->BrowserComparisonReportParser.parse(BINDING,RECEIPT_ID,PARSED,new byte[MAX_FILE_BYTES+1]));
        assertArrayEquals(raw,decodeFile(Base64.getEncoder().encodeToString(raw)));assertEquals(MAX_FILE_BYTES,decodeFile(Base64.getEncoder().encodeToString(max)).length);
        rejected("BROWSER_COMPARISON_FILE_LIMIT",()->decodeFile(Base64.getEncoder().encodeToString(new byte[MAX_FILE_BYTES+1])));
        rejected("BROWSER_COMPARISON_INVALID_BASE64",()->decodeFile("AB=="));rejected("BROWSER_COMPARISON_INVALID_BASE64",()->decodeFile("AAAA\n"));
        var n=fixture();var rows=(ArrayNode)n.get("groups");for(int i=1;i<50;i++){ObjectNode g=group(n).deepCopy();String url="https://audit.example.com/page-"+i;g.put("targetUrl",url);for(JsonNode p:g.get("profiles"))((ObjectNode)p).put("finalUrl",url);rows.add(g);}
        assertEquals(50,parse(n).groupsReturned());rows.add(group(n).deepCopy());rejected("BROWSER_COMPARISON_GROUP_LIMIT",()->parse(n));
        var duplicate=fixture();((ArrayNode)duplicate.get("groups")).add(group(duplicate).deepCopy());rejected("BROWSER_COMPARISON_DUPLICATE_TARGET",()->parse(duplicate));
    }
    @Test void frozenNormalizedIntegrityRejectsForgedCountersOrTypes()throws Exception{
        ObjectNode n=J.valueToTree(fixedReceipt());n.put("capturedProfiles",3);rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(n));
        ObjectNode extra=J.valueToTree(fixedReceipt());extra.put("rawUrl","secret");rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(extra));
        ObjectNode type=J.valueToTree(fixedReceipt());type.put("rawFileBytes","3331");rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(type));
        ObjectNode flags=J.valueToTree(fixedReceipt());flags.put("authorizesMetricPass",true);rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(flags));
        ObjectNode file=J.valueToTree(fixedReceipt());file.put("rawFileSha256",EMPTY_SHA);file.put("normalizedSha256",normalizedHash(J.treeToValue(file,Receipt.class)));rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(file));
        ObjectNode page=J.valueToTree(fixedReceipt());((ObjectNode)page.get("groups").get(0)).put("pageUrlSha256",EMPTY_SHA);page.put("normalizedSha256",normalizedHash(J.treeToValue(page,Receipt.class)));rejected("INVALID_BROWSER_COMPARISON_RECEIPT",()->decodeReceipt(page));
    }
}
