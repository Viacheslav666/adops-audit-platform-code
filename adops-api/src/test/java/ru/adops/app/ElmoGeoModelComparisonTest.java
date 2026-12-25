package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ElmoGeoModelComparisonTest {
    private static final ObjectMapper J=new ObjectMapper();
    private static UUID id(int n){return UUID.fromString("00000000-0000-0000-0000-"+String.format("%012d",n));}
    private static String h="a".repeat(64),time="2026-01-02T10:00:00.123456789Z";
    private static ElmoGeoModelComparison.Selection s(){return ElmoGeoModelComparison.query("leftModel=chatgpt&rightModel=claude&provider=searchapi&country=US&webSearchEnabled=true&utcDay=2026-01-02&metric=REPORTED_BRAND_MENTION");}
    private static ObjectNode ratio(int n,int d){return J.createObjectNode().put("numerator",n).put("denominator",d);}
    static ObjectNode original(){
        var original=J.createObjectNode().put("sampleId",id(3).toString()).put("planId",id(4).toString()).put("planSha256",h).put("resultSha256",h).put("sampleCreatedAt","2026-01-04T00:16:00Z");
        var r=original.putObject("result").put("normalizerRevision","elmo-local-observed-sample-v1").put("sourceTrust","STORED_GEO_SAMPLE_ONLY")
            .put("windowStart","2026-01-02T00:00:00Z").put("windowEnd","2026-01-03T00:00:00Z").put("plannedAt","2026-01-04T00:00:00Z").put("declarationTrust","OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED");
        for(var f:new String[]{"authorizesMetricPass","sampleCoverageKnown","historicalBrandDomainVerified","historicalPromptVersionVerified","historicalLanguageVerified","modelVersionVerified"})r.put(f,false);
        r.putObject("binding").put("workspaceId",id(1).toString()).put("projectId",id(2).toString()).put("configVersionId",id(5).toString()).put("catalogVersionId","2026-12-23-v1").put("connectorId",id(6).toString()).put("bindingRevision",h).put("providerOrganizationId","synthetic-org").put("providerBrandId","synthetic-brand").put("providerPromptId",id(7).toString()).put("expectedDomainSha256",h);
        r.putObject("declarations").put("expectedPromptId",id(7).toString()).put("declaredPromptTextSha256",h).put("declaredLanguage","en").put("declaredBrandDictionarySha256",h);
        var cells=r.putArray("cells");var metric=r.putObject("metric").put("ruleId","M-V1").put("verdict","PARTIAL").put("reason","REPEATED_OBSERVED_LABEL_SAMPLE").put("complete",false);var qual=metric.putArray("qualifyingCells");var refs=metric.putArray("eligibleSourceImportIds");
        for(int side=0;side<2;side++){
            int n=side==0?2:4,sel=side==0?3:4,pos=side==0?1:3;
            var c=cells.addObject().put("expectedCount",sel).put("selectedCount",sel).put("eligibleCount",n).put("noExtractedTextCount",sel-n).put("unselectedExpectedCount",0).put("reportedBrandMentions",pos).put("withOwnDomainCitation",pos);
            var key=c.putObject("key").put("model",side==0?"chatgpt":"claude").put("provider","searchapi").put("country","US").put("webSearchEnabled",true);qual.add(key);
            c.set("selectionCoverage",ratio(sel,sel));c.set("observedMentionRate",ratio(pos,n));c.set("observedOwnDomainCitationRate",ratio(pos,n));
            var selected=c.putArray("selected");
            for(int i=0;i<sel;i++){
                var ref=selected.addObject().put("importId",id(10+side*10+i).toString()).put("normalizedSha256",h).put("providerRunId",id(40+side*10+i).toString()).put("observedAt",time).put("fetchedAt","2026-01-02T11:00:00Z").put("answerState","TEXT_RETAINED").put("eligible",i<n);
                if(i<n){ref.put("reportedBrandMentioned",i<pos).put("withOwnDomainCitation",i<pos);refs.add(id(10+side*10+i).toString());}else ref.putNull("reportedBrandMentioned").putNull("withOwnDomainCitation");
            }
        }
        return original;
    }
    private static ObjectNode derive(ObjectNode o){return ElmoGeoModelComparison.derive(id(1),id(2),id(3),s(),o);}
    @Test void positiveUnequalUnreducedAllEligibleAndFrozenExpiry(){
        var o=original();var c=derive(o);assertEquals(26,c.size());assertEquals("fedd1badabbd87cd2a53dba07b67f0eec5e81ebeeeef2f93f5206edbba9160fc",c.path("comparisonSha256").asText());assertEquals("PARTIAL",c.path("verdict").asText());assertEquals(ratio(2,8),c.path("absoluteDifference"));assertEquals(3,c.path("sides").get(0).path("selectedCountInDay").intValue());assertEquals(2,c.path("sides").get(0).path("refs").size());assertEquals(4,c.path("sides").get(1).path("refs").size());assertFalse(c.path("sides").get(0).path("refs").get(1).path("reportedLabel").booleanValue());assertEquals(time,c.path("sides").get(0).path("refs").get(0).path("observedAt").asText());
        assertFalse(c.path("complete").booleanValue());assertFalse(c.path("authorizesMetricPass").booleanValue());assertFalse(c.toString().contains("providerRunId"));assertFalse(c.toString().contains("synthetic-org"));
        var proof=J.createObjectNode();proof.set("original",o);proof.set("comparison",c);assertEquals(c,ElmoGeoModelComparison.verify(id(1),id(2),id(3),s(),proof));c.put("comparisonSha256","b".repeat(64));assertThrows(IllegalArgumentException.class,()->ElmoGeoModelComparison.verify(id(1),id(2),id(3),s(),proof));
    }
    @Test void absentMetadataPrecedesOtherConditions(){
        var o=original();((ObjectNode)o.path("result").path("declarations")).put("declaredPromptTextSha256","e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");var c=derive(o);assertEquals("GEO_COMPARISON_DECLARATIONS_REQUIRED",c.path("reason").asText());assertTrue(c.path("sides").isEmpty());assertTrue(c.path("absoluteDifference").isNull());
    }
    @Test void malformedOriginalFailsClosed(){
        for(String bad:new String[]{"2026-01-02T24:00:00Z","2026-01-02T10:00:60Z","2026-02-30T00:00:00Z"}){
            var o=original();((ObjectNode)o.path("result").path("cells").get(0).path("selected").get(0)).put("observedAt",bad);assertThrows(RuntimeException.class,()->derive(o));
        }
        var o=original();((ObjectNode)o.path("result").path("cells").get(0).path("selected").get(0)).put("reportedBrandMentioned","true");assertThrows(RuntimeException.class,()->derive(o));
    }
    @Test void reasonsAndExactDayBoundaries(){
        var o=original();var sel=s();
        var missing=new ElmoGeoModelComparison.Selection(sel.leftModel(),sel.rightModel(),sel.provider(),"GB",true,sel.utcDay(),sel.metric());
        assertEquals("GEO_COMPARISON_MATCHED_CELLS_REQUIRED",ElmoGeoModelComparison.derive(id(1),id(2),id(3),missing,o).path("reason").asText());
        var day=new ElmoGeoModelComparison.Selection(sel.leftModel(),sel.rightModel(),sel.provider(),sel.country(),true,"2026-01-03",sel.metric());
        assertEquals("GEO_COMPARISON_DAY_UNAVAILABLE",ElmoGeoModelComparison.derive(id(1),id(2),id(3),day,o).path("reason").asText());
        // Retained source may be outside selected full day but inside original wider window.
        ((ObjectNode)o.path("result")).put("windowEnd","2026-01-04T00:00:00Z");
        var first=(ObjectNode)o.path("result").path("cells").get(0).path("selected").get(0);
        first.put("observedAt","2026-01-03T00:00:00Z").put("fetchedAt","2026-01-03T00:00:00.000000001Z");
        assertEquals("GEO_COMPARISON_REPEATS_REQUIRED",derive(o).path("reason").asText());
        first.put("observedAt","2026-01-02T23:59:59.999999999Z");
        assertEquals("PARTIAL",derive(o).path("verdict").asText());
    }
    @Test void equalOrZeroNotNegativeAndOtherMetricExplicit(){
        for(int positive:new int[]{0,2}){
            var o=original();var c=(ObjectNode)o.path("result").path("cells").get(1);
            c.put("reportedBrandMentions",positive);c.set("observedMentionRate",ratio(positive,4));
            for(int i=0;i<4;i++)((ObjectNode)c.path("selected").get(i)).put("reportedBrandMentioned",i<positive);
            var result=derive(o);assertEquals("NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST",result.path("reason").asText());assertTrue(result.path("sides").isEmpty());assertTrue(result.path("absoluteDifference").isNull());
            var sel=s();var own=new ElmoGeoModelComparison.Selection(sel.leftModel(),sel.rightModel(),sel.provider(),sel.country(),true,sel.utcDay(),"REPORTED_OWN_DOMAIN_CITATION");
            assertEquals("PARTIAL",ElmoGeoModelComparison.derive(id(1),id(2),id(3),own,o).path("verdict").asText());
        }
    }
    @Test void selectorCanonicalAndCalendar(){
        assertThrows(RuntimeException.class,()->ElmoGeoModelComparison.query("leftModel=claude&rightModel=chatgpt&provider=searchapi&country=US&webSearchEnabled=true&utcDay=2026-01-02&metric=REPORTED_BRAND_MENTION"));
        assertThrows(RuntimeException.class,()->ElmoGeoModelComparison.query("leftModel=chatgpt&rightModel=claude&provider=searchapi&country=US&webSearchEnabled=true&utcDay=9999-12-31&metric=REPORTED_BRAND_MENTION"));
        assertThrows(RuntimeException.class,()->ElmoGeoModelComparison.query("leftModel=chatgpt&rightModel=claude&provider=searchapi&country=US&webSearchEnabled=true&utcDay=2026-01-02&metric=REPORTED_BRAND_MENTION&metric=REPORTED_BRAND_MENTION"));
        assertThrows(RuntimeException.class,()->ElmoGeoModelComparison.query("leftModel=chatgpt&rightModel=claude&provider=searchapi&country=%55S&webSearchEnabled=true&utcDay=2026-01-02&metric=REPORTED_BRAND_MENTION"));
    }
}
