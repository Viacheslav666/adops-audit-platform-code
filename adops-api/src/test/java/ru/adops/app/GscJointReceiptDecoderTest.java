package ru.adops.app;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.GscJointStoredEvaluator.*;
import static ru.adops.app.GscJointStoredEvaluatorTest.*;

class GscJointReceiptDecoderTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static ObjectNode projection()throws Exception{
        var receipt=receipt(GscJointStoredEvaluatorTest.row(0,"q",A,"1"));
        ObjectNode outer=JSON.createObjectNode();
        outer.set("source",JSON.valueToTree(snapshot(receipt,context(PLAN,90))));
        outer.set("receipt",JSON.valueToTree(receipt));
        outer.putObject("confirmation").put("importId",IMPORT.toString()).put("previewHash",receipt.normalizedSha256())
            .put("confirmOwnerUpload",true).put("previewCreatedAt",PREVIEW.toString()).put("importedAt",CONFIRMED.toString());
        return (ObjectNode)JSON.readTree(JSON.writeValueAsString(outer));
    }
    private static ObjectNode source(ObjectNode p){return (ObjectNode)p.get("source");}
    private static ObjectNode retained(ObjectNode p){return (ObjectNode)p.get("receipt");}
    private static ObjectNode row(ObjectNode p){return (ObjectNode)retained(p).get("rows").get(0);}
    @Test void strictProjectionRoundTripAndLegacyNullRejected()throws Exception{
        var p=projection();var result=GscJointReceiptDecoder.decode(context(PLAN,90),p);
        assertTrue(result.fresh());assertEquals(1,result.receipt().rows().size());
        source(p).putNull("attribution");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),p));
        source(p).put("attribution","LAST_CLICK");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),p));
    }
    @Test void unknownAndRawFieldsOrWrongScalarTypesRejectedWithoutEcho()throws Exception{
        var p=projection();var q=p.deepCopy();retained(q).put("rawQuery","private-literal");
        var failure=assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),q));
        assertFalse(failure.getMessage().contains("private"));assertNull(failure.getCause());
        var r=p.deepCopy();row(r).put("page","https://example.com/private-url");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),r));
        var s=p.deepCopy();source(s).put("rawProperty","private");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),s));
        var t=p.deepCopy();row(t).put("impressions","1");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),t));
        var u=p.deepCopy();row(u).put("ordinal",1.0);
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),u));
        var v=p.deepCopy();row(v).put("ctr",0.125d); // reject binary FloatingPointNode outright
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),v));
        var w=p.deepCopy();retained(w).remove("reportedCtrConsistencyVerified");
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),w));
        var x=p.deepCopy();source(x).put("authorizesMetricPass",true);
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),x));
        var y=p.deepCopy();row(y).put("position",new BigDecimal("1.123456789"));
        assertThrows(IllegalArgumentException.class,()->GscJointReceiptDecoder.decode(context(PLAN,90),y));
    }
}
