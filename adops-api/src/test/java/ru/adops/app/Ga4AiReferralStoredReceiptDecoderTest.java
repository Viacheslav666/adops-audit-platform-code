package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluator.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluatorTest.*;

class Ga4AiReferralStoredReceiptDecoderTest {
    private static final ObjectMapper JSON=new ObjectMapper().registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static ObjectNode envelope(){
        var r=receipt(mixed());var c=context(PLANNED,10);var p=proof(r);
        ObjectNode n=JSON.createObjectNode();
        n.set("source",JSON.valueToTree(snapshot(c,p)));
        n.set("receipt",JSON.valueToTree(r));
        ObjectNode confirm=JSON.createObjectNode();
        confirm.put("importId",p.importId().toString());confirm.put("previewHash",p.previewHash());confirm.put("confirmOwnerUpload",p.confirmOwnerUpload());
        confirm.put("previewCreatedAt",p.previewCreatedAt().toString());confirm.put("previewExpiresAt",p.previewExpiresAt().toString());
        confirm.put("importedAt",p.importedAt().toString());n.set("confirmation",confirm);return n;
    }
    private static void rejects(ObjectNode n){
        assertThrows(IllegalArgumentException.class,()->Ga4AiReferralStoredReceiptDecoder.decode(context(PLANNED,10),n));
    }
    @Test void strictRealJacksonRoundtripNoLegacyOrRawFields(){
        ObjectNode n=envelope();
        assertEquals(39,n.get("source").size());assertEquals(41,n.get("receipt").size());assertEquals(6,n.get("confirmation").size());
        assertTrue(n.get("source").has("declaredProviderRowCount")&&n.get("source").get("declaredProviderRowCount").isNull());
        assertTrue(n.get("receipt").has("declaredProviderRowCount")&&n.get("receipt").get("declaredProviderRowCount").isNull());
        assertEquals(8,n.get("receipt").get("rows").get(0).size());
        assertFalse(n.get("source").has("expectedOrigin"));assertFalse(n.get("source").has("propertyId"));assertFalse(n.get("receipt").has("propertyId"));
        Verified v=Ga4AiReferralStoredReceiptDecoder.decode(context(PLANNED,10),n);
        assertEquals("PARTIAL",evaluate(SUPPORTED_RULE,v).verdict());assertEquals(2,evaluate(SUPPORTED_RULE,v).matchedEvidenceCount());
        assertEquals(6,JSON.valueToTree(evidence(v,1)).size());assertEquals(Period.PRIOR,evidence(v,1).period());
    }
    @Test void rejectsMissingNullExtraMalformedLexicalAndCoercedProof(){
        ObjectNode n=envelope();((ObjectNode)n.get("source")).remove("declaredProviderRowCount");rejects(n);
        n=envelope();((ObjectNode)n.get("source")).put("propertyId","123456789");rejects(n);
        n=envelope();((ObjectNode)n.get("receipt")).put("workspaceId",UUID.randomUUID().toString());rejects(n);
        n=envelope();((ObjectNode)n.get("receipt")).put("parsedAt","2026-11-29T06:00:00.123456000Z");rejects(n);
        n=envelope();((ObjectNode)n.get("source")).put("importedAt","2026-11-29T06:00:02.1234560Z");rejects(n);
        n=envelope();((ObjectNode)n.get("confirmation")).put("confirmOwnerUpload","true");rejects(n);
        n=envelope();((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedSessions",3.0);rejects(n);
        n=envelope();((ObjectNode)n.get("receipt").get("rows").get(1)).remove("sourceHost");rejects(n);
        n=envelope();((ObjectNode)n.get("receipt").get("rows").get(0)).put("date","2026-10-99");rejects(n);
        n=envelope();((ObjectNode)n.get("receipt").get("rows").get(0)).put("sourceHost","chatgpt.com.example");rejects(n);
    }
    @Test void rejectsFrozenSnapshotMismatchAndEvidenceTampering(){
        ObjectNode n=envelope();((ObjectNode)n.get("source")).put("freshness","STALE");rejects(n);
        n=envelope();((ObjectNode)n.get("source")).put("normalizedSha256","f".repeat(64));rejects(n);
        n=envelope();((ObjectNode)n.get("receipt").get("rows").get(0)).put("reportedSessions",4L);rejects(n);
        n=envelope();((ObjectNode)n.get("confirmation")).put("previewExpiresAt",IMPORTED.toString());rejects(n);
    }
}
