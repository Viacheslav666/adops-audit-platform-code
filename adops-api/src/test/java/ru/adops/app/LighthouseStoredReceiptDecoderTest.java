package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.LighthouseStoredEvaluator.*;
import static ru.adops.app.LighthouseStoredEvaluatorTest.*;

class LighthouseStoredReceiptDecoderTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private static ObjectNode projection()throws Exception{
        // Actual pure importer of synthetic saved native LHR bytes; no fixture mode, site or provider acquisition.
        String nativeJson="""
            {"lighthouseVersion":"12.8.2","gatherMode":"navigation","runWarnings":[],
             "requestedUrl":"https://example.com/a","mainDocumentUrl":"https://example.com/a","finalDisplayedUrl":"https://example.com/a",
             "fetchTime":"2026-04-25T07:00:00.123456Z",
             "configSettings":{"formFactor":"mobile","screenEmulation":{"disabled":false,"mobile":true,"width":412,"height":823,"deviceScaleFactor":1.75}},
             "audits":{"unused-javascript":{"id":"unused-javascript","scoreDisplayMode":"metricSavings","score":0.5,
              "details":{"type":"opportunity","items":[{"url":"https://cdn.example.com/a.js","totalBytes":10,"wastedBytes":2}]}},
              "unused-css-rules":{"id":"unused-css-rules","scoreDisplayMode":"metricSavings","score":1,"details":{"type":"opportunity","items":[]}}}}
            """;
        var binding=new LighthouseNativeReportParser.Binding(WS,P,CFG,CATALOG,"example.com");
        var metadata=new LighthouseNativeReportParser.Metadata(DeclaredOrigin.NATIVE_LOCAL,true);
        Receipt r=new LighthouseNativeReportParser(binding,Clock.fixed(PREVIEW,ZoneOffset.UTC)).parse(metadata,nativeJson.getBytes(StandardCharsets.UTF_8));
        ObjectNode o=JSON.createObjectNode();
        o.set("source",JSON.valueToTree(snapshot(r,context(PLAN,90))));
        o.set("receipt",JSON.valueToTree(r));
        o.putObject("confirmation").put("importId",IMPORT.toString()).put("previewHash",r.normalizedSha256()).put("confirmOwnerUpload",true)
            .put("confirmExistingOwnerReport",true).put("previewCreatedAt",PREVIEW.toString()).put("previewExpiresAt",EXPIRES.toString())
            .put("importedAt",IMPORTED.toString());
        return (ObjectNode)JSON.readTree(JSON.writeValueAsString(o));
    }
    private static ObjectNode source(ObjectNode p){return (ObjectNode)p.get("source");}
    private static ObjectNode retained(ObjectNode p){return (ObjectNode)p.get("receipt");}
    private static ObjectNode row(ObjectNode p){return (ObjectNode)retained(p).path("audits").get(0).path("items").get(0);}
    private static ObjectNode confirm(ObjectNode p){return (ObjectNode)p.get("confirmation");}
    private static Set<String> keys(JsonNode n){var result=new HashSet<String>();n.fieldNames().forEachRemaining(result::add);return result;}
    @Test void actualNativeReceiptStrictProjectionExactFieldsAndEvidence(){
        try{
            ObjectNode p=projection();Verified v=LighthouseStoredReceiptDecoder.decode(context(PLAN,90),p);
            assertTrue(v.fresh());assertEquals("PARTIAL",evaluate("M-13",v).verdict());assertEquals("NO_DATA",evaluate("M-14",v).verdict());
            assertEquals("NO_DATA",evaluate("S-04",v).verdict());assertEquals(1,evaluate("M-13",v).matchedEvidenceCount());
            assertEquals(new Resource(AuditKind.JS_UNUSED,1,h("https://cdn.example.com/a.js"),10,2),resourceEvidence(v,1));
            assertEquals(Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt",
                "observationAt","ageBasis","freshness","sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256","rawFileSha256","rawFileBytes",
                "formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass"),keys(source(p)));
            JsonNode missing=source(p).path("lighthouseAudits").get(2);
            assertEquals(Set.of("auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"),keys(missing));
            assertTrue(missing.get("retainedItemCount").isNull());assertFalse(missing.has("items"));
        }catch(Exception e){throw new AssertionError(e);}
    }
    @Test void strictNoLegacyNullOrRawExtraOrScalarCoercion()throws Exception{
        ObjectNode p=projection();
        var a=p.deepCopy();source(a).putNull("propertyKind");reject(a); // known legacy-only null is not admitted
        var b=p.deepCopy();source(b).put("rawURL","private");reject(b);
        var c=p.deepCopy();retained(c).put("rawFileBase64","private");reject(c);
        var d=p.deepCopy();row(d).put("url","https://example.com/private");reject(d);
        var e=p.deepCopy();row(e).put("totalBytes","10");reject(e);
        var f=p.deepCopy();row(f).put("ordinal",1.0);reject(f);
        var g=p.deepCopy();retained(g).put("authorizesMetricPass","false");reject(g);
        var i=p.deepCopy();((ObjectNode)retained(i).path("audits").get(2)).remove("retainedItemCount");reject(i);
        var j=p.deepCopy();((ObjectNode)retained(j).path("audits").get(2)).put("retainedItemCount",0);reject(j);
        var k=p.deepCopy();((ObjectNode)source(k).path("lighthouseAudits").get(0)).put("retainedItemCount",0);reject(k);
        var l=p.deepCopy();((ObjectNode)source(l).path("lighthouseAudits").get(2)).putArray("items");reject(l);
        var m=p.deepCopy();confirm(m).put("confirmExistingOwnerReport",false);reject(m);
        var n=p.deepCopy();confirm(n).put("previewExpiresAt",EXPIRES.plusSeconds(1).toString());reject(n);
        var o=p.deepCopy();confirm(o).putNull("actor");reject(o);
        var q=p.deepCopy();retained(q).put("observedAt","2026-04-25T07:00:00.123456+00:00");reject(q);
        var r=p.deepCopy();source(r).put("rawFileBytes","300");reject(r);
        var s=p.deepCopy();((ObjectNode)source(s).get("configuredViewport")).put("width",412.0);reject(s);
        var t=p.deepCopy();((ObjectNode)retained(t).path("audits").get(0)).put("auditKind","CSS_UNUSED");reject(t);
        var u=p.deepCopy();retained(u).put("sourceTrust","FIXTURE_ONLY");reject(u);
    }
    private static void reject(ObjectNode projected){
        var e=assertThrows(IllegalArgumentException.class,()->LighthouseStoredReceiptDecoder.decode(context(PLAN,90),projected));
        assertFalse(e.getMessage().contains("private"));assertNull(e.getCause());
    }
}
