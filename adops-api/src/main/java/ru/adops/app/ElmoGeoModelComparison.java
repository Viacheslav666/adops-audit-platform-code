package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.*;
import java.time.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

/** Independent typed re-derivation of one SQL-proven frozen V031 sample. Never rehashes native JSONB or calls a provider. */
final class ElmoGeoModelComparison {
    private static final ObjectMapper JSON=new ObjectMapper();
    static final String REVISION="elmo-local-observed-model-comparison-v1", CAPABILITY_REVISION="elmo-local-observed-sample-v2";
    static final String RULE="N-49";
    private static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String[] FLAGS={"sampleCoverageKnown","historicalBrandDomainVerified","historicalPromptVersionVerified","historicalLanguageVerified","modelVersionVerified"};
    private static final List<String> BASE=List.of("ACTUAL_MODEL_VERSION_VERIFICATION","HISTORICAL_BRAND_DOMAIN_VERIFICATION","HISTORICAL_LANGUAGE_VERIFICATION","HISTORICAL_PROMPT_VERSION_VERIFICATION","INDEPENDENT_ACQUISITION_CHANNEL_VERIFICATION","RECOMMENDATION_LABEL_EVIDENCE","REPRESENTATIVE_SAMPLE_COVERAGE");
    private static final List<String> QUERY=List.of("leftModel","rightModel","provider","country","webSearchEnabled","utcDay","metric");
    record Selection(String leftModel,String rightModel,String provider,String country,boolean webSearchEnabled,String utcDay,String metric){
        Selection {
            require(leftModel!=null&&rightModel!=null&&leftModel.compareTo(rightModel)<0&&country!=null);
            new ElmoLocalGeoSample.CellKey(leftModel,provider,country,webSearchEnabled);
            new ElmoLocalGeoSample.CellKey(rightModel,provider,country,webSearchEnabled);
            require(utcDay!=null&&utcDay.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"));
            LocalDate d=LocalDate.parse(utcDay);require(d.getYear()>=1970&&d.plusDays(1).getYear()<=9999);
            require("REPORTED_BRAND_MENTION".equals(metric)||"REPORTED_OWN_DOMAIN_CITATION".equals(metric));
        }
        ObjectNode json(){return JSON.createObjectNode().put("leftModel",leftModel).put("rightModel",rightModel).put("provider",provider).put("country",country).put("webSearchEnabled",webSearchEnabled).put("utcDay",utcDay).put("metric",metric);}
        Instant start(){return LocalDate.parse(utcDay).atStartOfDay(ZoneOffset.UTC).toInstant();}
        String label(){return metric.equals("REPORTED_BRAND_MENTION")?"reportedBrandMentioned":"withOwnDomainCitation";}
    }
    static Selection query(String raw){
        require(raw!=null&&raw.length()<=1024&&raw.matches("[A-Za-z0-9_-]+=[A-Za-z0-9_-]+(?:&[A-Za-z0-9_-]+=[A-Za-z0-9_-]+){6}"));
        Map<String,String> m=new HashMap<>();
        for(String pair:raw.split("&")){String[] a=pair.split("=");require(QUERY.contains(a[0])&&m.put(a[0],a[1])==null);}
        require(m.size()==7&&Set.of("true","false").contains(m.get("webSearchEnabled")));
        return new Selection(m.get("leftModel"),m.get("rightModel"),m.get("provider"),m.get("country"),Boolean.parseBoolean(m.get("webSearchEnabled")),m.get("utcDay"),m.get("metric"));
    }
    static UUID uuid(String s){require(s!=null&&s.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));return UUID.fromString(s);}
    private static void require(boolean b){if(!b)throw new IllegalArgumentException("Invalid stored GEO comparison");}
    private static void fields(JsonNode n,String... f){require(n!=null&&n.isObject()&&n.size()==f.length);for(String k:f)require(n.has(k));}
    private static String str(JsonNode n,String k){require(n.path(k).isTextual());return n.path(k).textValue();}
    private static String nullable(JsonNode n,String k){return n.path(k).isNull()?null:str(n,k);}
    private static String sha(JsonNode n,String k){String s=str(n,k);require(s.matches("[0-9a-f]{64}"));return s;}
    private static boolean bool(JsonNode n,String k){require(n.path(k).isBoolean());return n.path(k).booleanValue();}
    private static int number(JsonNode n,String k,int min,int max){JsonNode v=n.path(k);require(v.isIntegralNumber()&&v.canConvertToInt()&&v.intValue()>=min&&v.intValue()<=max);return v.intValue();}
    private static JsonNode array(JsonNode n,String k,int min,int max){JsonNode a=n.path(k);require(a.isArray()&&a.size()>=min&&a.size()<=max);return a;}
    static Instant instant(String s){require(s!=null&&s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\\.[0-9]{1,9})?Z")&&!s.startsWith("0000"));LocalDate.parse(s.substring(0,10));return Instant.parse(s);}
    private static ObjectNode ratio(int n,int d){return JSON.createObjectNode().put("numerator",n).put("denominator",d);}
    private static void checkRatio(JsonNode x,int n,int d){require(d==0?x.isNull():ratio(n,d).equals(x));}
    private static ElmoLocalGeoSample.CellKey key(JsonNode k){fields(k,"model","provider","country","webSearchEnabled");return new ElmoLocalGeoSample.CellKey(str(k,"model"),str(k,"provider"),nullable(k,"country"),bool(k,"webSearchEnabled"));}
    private static String order(ElmoLocalGeoSample.CellKey k){return k.model()+"\u0001"+k.provider()+"\u0001"+Objects.toString(k.country(),"")+"\u0001"+k.webSearchEnabled();}
    private static boolean matches(ElmoLocalGeoSample.CellKey k,Selection s,String model){return k.model().equals(model)&&k.provider().equals(s.provider)&&Objects.equals(k.country(),s.country)&&k.webSearchEnabled()==s.webSearchEnabled;}
    static ObjectNode verify(UUID ws,UUID p,UUID sample,Selection s,JsonNode proof){
        fields(proof,"original","comparison");ObjectNode actual=derive(ws,p,sample,s,proof.path("original"));
        require(actual.equals(proof.path("comparison")));return actual;
    }
    static ObjectNode derive(UUID ws,UUID p,UUID sample,Selection s,JsonNode original){
        fields(original,"sampleId","planId","planSha256","resultSha256","sampleCreatedAt","result");
        require(sample.equals(uuid(str(original,"sampleId"))));uuid(str(original,"planId"));
        String planSha=sha(original,"planSha256"),resultSha=sha(original,"resultSha256");Instant created=instant(str(original,"sampleCreatedAt"));
        JsonNode r=original.path("result");
        fields(r,"normalizerRevision","sourceTrust","binding","windowStart","windowEnd","plannedAt","declarations","declarationTrust","cells","metric","authorizesMetricPass","sampleCoverageKnown","historicalBrandDomainVerified","historicalPromptVersionVerified","historicalLanguageVerified","modelVersionVerified");
        require(ElmoLocalGeoSample.REVISION.equals(str(r,"normalizerRevision"))&&"STORED_GEO_SAMPLE_ONLY".equals(str(r,"sourceTrust"))&&"OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED".equals(str(r,"declarationTrust"))&&!bool(r,"authorizesMetricPass"));
        for(String f:FLAGS)require(!bool(r,f));
        JsonNode b=r.path("binding");fields(b,"workspaceId","projectId","configVersionId","catalogVersionId","connectorId","bindingRevision","providerOrganizationId","providerBrandId","providerPromptId","expectedDomainSha256");
        require(ws.equals(uuid(str(b,"workspaceId")))&&p.equals(uuid(str(b,"projectId")))&&"2026-12-23-v1".equals(str(b,"catalogVersionId")));
        uuid(str(b,"configVersionId"));uuid(str(b,"connectorId"));sha(b,"bindingRevision");sha(b,"expectedDomainSha256");UUID prompt=uuid(str(b,"providerPromptId"));for(String f:List.of("providerOrganizationId","providerBrandId"))require(str(b,f).matches("[A-Za-z0-9_-]{1,128}"));
        Instant start=instant(str(r,"windowStart")),end=instant(str(r,"windowEnd")),planned=instant(str(r,"plannedAt"));
        require(start.isBefore(end)&&!end.isAfter(planned)&&!planned.isAfter(created)&&Duration.between(start,end).compareTo(Duration.ofDays(90))<=0);
        JsonNode d=r.path("declarations");fields(d,"expectedPromptId","declaredPromptTextSha256","declaredLanguage","declaredBrandDictionarySha256");
        require(prompt.equals(uuid(str(d,"expectedPromptId"))));
        String text=nullable(d,"declaredPromptTextSha256"),language=nullable(d,"declaredLanguage"),dictionary=nullable(d,"declaredBrandDictionarySha256");
        new ElmoLocalGeoSample.Declarations(prompt,text,language,dictionary);
        ObjectNode metadata=JSON.createObjectNode().put("promptText",text!=null&&!EMPTY_SHA.equals(text)).put("language",language!=null).put("brandDictionary",dictionary!=null&&!EMPTY_SHA.equals(dictionary));
        ArrayNode qual=JSON.createArrayNode(),metricRefs=JSON.createArrayNode();
        Set<UUID> ids=new HashSet<>(),runs=new HashSet<>();int expected=0,selected=0;String prior=null;ObjectNode left=null,right=null;
        for(JsonNode c:array(r,"cells",1,8)){
            fields(c,"key","expectedCount","selectedCount","eligibleCount","noExtractedTextCount","unselectedExpectedCount","reportedBrandMentions","withOwnDomainCitation","selectionCoverage","observedMentionRate","observedOwnDomainCitationRate","selected");
            var k=key(c.path("key"));String ord=order(k);require(prior==null||prior.compareTo(ord)<0);prior=ord;
            int exp=number(c,"expectedCount",1,60),sel=number(c,"selectedCount",0,exp),eligible=0,mentions=0,cited=0,dayCount=0,dayPositive=0;expected+=exp;selected+=sel;
            require(expected<=120&&selected<=120);
            ArrayNode dayRefs=JSON.createArrayNode(),cellEligible=JSON.createArrayNode();String prevId=null;
            for(JsonNode x:array(c,"selected",sel,sel)){
                fields(x,"importId","normalizedSha256","providerRunId","observedAt","fetchedAt","answerState","eligible","reportedBrandMentioned","withOwnDomainCitation");
                String id=str(x,"importId");require(ids.add(uuid(id))&&runs.add(uuid(str(x,"providerRunId")))&&(prevId==null||prevId.compareTo(id)<0));prevId=id;sha(x,"normalizedSha256");
                Instant obs=instant(str(x,"observedAt")),fetch=instant(str(x,"fetchedAt"));require(!obs.isBefore(start)&&obs.isBefore(end)&&!obs.isAfter(fetch)&&!fetch.isAfter(planned));
                String state=str(x,"answerState");ru.adops.app.connector.elmo.ElmoConnector.AnswerState.valueOf(state);
                boolean e=bool(x,"eligible"),inDay=!obs.isBefore(s.start())&&obs.isBefore(s.start().plusSeconds(86400));
                if(inDay)dayCount++;
                if(e){require("TEXT_RETAINED".equals(state));eligible++;cellEligible.add(id);if(bool(x,"reportedBrandMentioned"))mentions++;if(bool(x,"withOwnDomainCitation"))cited++;
                    if(inDay){boolean label=bool(x,s.label());if(label)dayPositive++;dayRefs.add(JSON.createObjectNode().put("importId",id).put("normalizedSha256",str(x,"normalizedSha256")).put("observedAt",str(x,"observedAt")).put("fetchedAt",str(x,"fetchedAt")).put("reportedLabel",label));}
                }else require(x.path("reportedBrandMentioned").isNull()&&x.path("withOwnDomainCitation").isNull());
            }
            require(number(c,"eligibleCount",0,sel)==eligible&&number(c,"noExtractedTextCount",0,sel)==sel-eligible&&number(c,"unselectedExpectedCount",0,exp)==exp-sel&&number(c,"reportedBrandMentions",0,eligible)==mentions&&number(c,"withOwnDomainCitation",0,eligible)==cited);
            checkRatio(c.path("selectionCoverage"),sel,exp);checkRatio(c.path("observedMentionRate"),mentions,k.country()==null?0:eligible);checkRatio(c.path("observedOwnDomainCitationRate"),cited,k.country()==null?0:eligible);
            if(k.country()!=null&&eligible>=2){qual.add(c.path("key"));metricRefs.addAll(cellEligible);}
            ObjectNode side=JSON.createObjectNode().put("model",k.model()).put("selectedCountInDay",dayCount).put("eligibleCount",dayRefs.size()).put("ineligibleCount",dayCount-dayRefs.size()).put("reportedPositiveCount",dayPositive);
            side.set("observedRate",ratio(dayPositive,dayRefs.size()));side.set("refs",dayRefs);
            if(matches(k,s,s.leftModel))left=side;if(matches(k,s,s.rightModel))right=side;
        }
        require(selected>0);JsonNode metric=r.path("metric");fields(metric,"ruleId","verdict","reason","qualifyingCells","eligibleSourceImportIds","complete");
        require("M-V1".equals(str(metric,"ruleId"))&&!bool(metric,"complete")&&qual.equals(metric.path("qualifyingCells"))&&metricRefs.equals(metric.path("eligibleSourceImportIds"))&&(qual.isEmpty()?"NO_DATA":"PARTIAL").equals(str(metric,"verdict"))&&(qual.isEmpty()?"NO_REPEATED_KNOWN_CELL":"REPEATED_OBSERVED_LABEL_SAMPLE").equals(str(metric,"reason")));
        String reason,extra=null;int nl=0,nr=0,pl=0,pr=0;
        if(!metadata.path("promptText").booleanValue()||!metadata.path("language").booleanValue()||!metadata.path("brandDictionary").booleanValue()){reason="GEO_COMPARISON_DECLARATIONS_REQUIRED";extra="GEO_COMPARISON_DECLARED_PROMPT_LANGUAGE_DICTIONARY";}
        else if(s.start().isBefore(start)||s.start().plusSeconds(86400).isAfter(end)){reason="GEO_COMPARISON_DAY_UNAVAILABLE";extra="FULL_DECLARED_DAY_WINDOW";}
        else if(left==null||right==null){reason="GEO_COMPARISON_MATCHED_CELLS_REQUIRED";extra="MATCHED_REPORTED_MODEL_CELLS";}
        else if((nl=left.path("eligibleCount").intValue())<2||(nr=right.path("eligibleCount").intValue())<2){reason="GEO_COMPARISON_REPEATS_REQUIRED";extra="TWO_ELIGIBLE_REPEATS_PER_CELL";}
        else if((pl=left.path("reportedPositiveCount").intValue())==0||(pr=right.path("reportedPositiveCount").intValue())==0||pl*nr==pr*nl){reason="NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST";extra="BOTH_POSITIVE_UNEQUAL_REPORTED_LABEL_FRACTIONS";}
        else reason="RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE";
        ObjectNode out=JSON.createObjectNode().put("comparisonRevision",REVISION).put("ruleId",RULE).put("sampleId",sample.toString()).put("planId",str(original,"planId")).put("planSha256",planSha).put("resultSha256",resultSha)
            .put("configVersionId",str(b,"configVersionId")).put("catalogVersionId",str(b,"catalogVersionId")).put("bindingRevision",str(b,"bindingRevision")).put("sourceTrust",str(r,"sourceTrust")).put("declarationTrust",str(r,"declarationTrust"));
        out.set("declaredMetadataPresent",metadata);out.put("windowStart",str(r,"windowStart")).put("windowEnd",str(r,"windowEnd")).put("sampleCreatedAt",str(original,"sampleCreatedAt")).put("plannedAt",str(r,"plannedAt"));out.set("selection",s.json());
        ObjectNode limits=out.putObject("limitations");for(String f:FLAGS)limits.put(f,false);
        out.put("verdict",extra==null?"PARTIAL":"NO_DATA").put("reason",reason);TreeSet<String> missing=new TreeSet<>(BASE);if(extra!=null)missing.add(extra);ArrayNode missingRows=out.putArray("missingSources");missing.forEach(missingRows::add);
        ArrayNode sides=out.putArray("sides");if(extra==null){sides.add(left).add(right);out.set("absoluteDifference",ratio(Math.abs(pl*nr-pr*nl),nl*nr));}else out.putNull("absoluteDifference");
        out.put("complete",false).put("authorizesMetricPass",false);
        out.put("comparisonSha256",digest(ws,p,out));return out;
    }
    private static String digest(UUID ws,UUID p,ObjectNode out){
        try{MessageDigest md=MessageDigest.getInstance("SHA-256");token(md,"elmo-local-observed-model-comparison-proof-v1");token(md,ws.toString());token(md,p.toString());out.elements().forEachRemaining(n->feed(md,n));return HexFormat.of().formatHex(md.digest());}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA unavailable");}
    }
    private static void feed(MessageDigest md,JsonNode n){if(n.isNull()){token(md,null);}else if(n.isArray()){token(md,Integer.toString(n.size()));for(JsonNode x:n)feed(md,x);}else if(n.isObject()){token(md,"1");n.elements().forEachRemaining(x->feed(md,x));}else if(n.isBoolean()){token(md,n.booleanValue()?"1":"0");}else if(n.isIntegralNumber()||n.isTextual()){token(md,n.asText());}else throw new IllegalArgumentException("Invalid digest value");}
    private static void token(MessageDigest md,String value){if(value==null){md.update((byte)'N');return;}byte[] b=value.getBytes(StandardCharsets.UTF_8);md.update(("V"+b.length+":").getBytes(StandardCharsets.US_ASCII));md.update(b);}
}
