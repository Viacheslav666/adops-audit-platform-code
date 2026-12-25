package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import static ru.adops.app.StoredImportRepository.*;

/** Evaluates only literal retained V016 provider labels; no provider access. SQL separately verifies provenance/digest. */
final class ElmoLeaderStoredEvaluator {
    static final String RULE="F-17",SOURCE="ELMO",POSITIVE="OWNER_DECLARED_LEADER_SAME_RESPONSE_PROVIDER_LABEL_CANDIDATE",NO_DATA="NO_ELIGIBLE_RETAINED_CO_OCCURRENCE";
    static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final Set<String> RECEIPT=Set.of("workspaceId","projectId","connectorId","runId","sourceVersion","revision","providerOrganizationId","providerBrandId","providerPromptId","observation","sources");
    private static final Set<String> OBSERVATION=Set.of("providerRunId","observedAt","ageSeconds","model","modelSha256","provider","providerSha256","webSearchEnabled","country","brandMentioned","competitorsMentionedSha256","judgeState","brandAssessment","competitorAssessments","answerState","answerSha256","answerChars","webQueriesSha256","citations");
    private static final Set<String> READ=Set.of("endpoint","requestSha256","rawResponseSha256","rawResponseBytes","fetchedAt");
    private static final List<String> ENDPOINTS=List.of("ME","BRAND","RUN","BRAND_RECHECK");
    static final List<String> MISSING=List.of("COMPETITOR_LEADERSHIP_VERIFICATION","HISTORICAL_PROMPT_INTENT","HISTORICAL_PROMPT_LANGUAGE_VERSION","MANUAL_CY_ARCHIVE","REPEATED_COMPARABLE_RESPONSES","RESPONSE_TEXT_CONTEXT","VERIFIED_ENTITY_DISAMBIGUATION");
    record Policy(String ruleId,List<String> leaderNameSha256) {
        Policy {
            if(!RULE.equals(ruleId)||leaderNameSha256==null||leaderNameSha256.isEmpty()||leaderNameSha256.size()>10||
                leaderNameSha256.stream().anyMatch(x->x==null||!x.matches("[0-9a-f]{64}"))||new HashSet<>(leaderNameSha256).size()!=leaderNameSha256.size())throw new IllegalArgumentException("Invalid leader policy");
            leaderNameSha256=leaderNameSha256.stream().sorted().toList();
        }
        @Override public String toString(){return "Policy[ruleId=F-17,leaderNameSha256=<redacted>]";}
    }
    static Policy policy(JsonNode n,boolean canonical){
        try {
            shape(n,Set.of("ruleId","leaderNameSha256"));
            var values=n.get("leaderNameSha256");if(!values.isArray())throw bad();
            var hashes=new ArrayList<String>();for(var v:values){if(!v.isTextual())throw bad();hashes.add(v.textValue());}
            var p=new Policy(text(n,"ruleId"),hashes);
            if(canonical&&!hashes.equals(p.leaderNameSha256()))throw bad();return p;
        }catch(RuntimeException e){throw new IllegalArgumentException("Invalid leader policy");}
    }
    static Outcome evaluate(Plan plan,SourceData selected){
        var policy=plan.elmoLeaderPolicy();if(policy==null)throw bad();
        boolean positive=false;
        if(selected!=null)positive=eligible(plan,selected)&&intersects(selected.receipt().get("observation"),policy);
        var missing=new TreeSet<>(MISSING);if(!positive)missing.add("FRESH_COMPATIBLE_POSITIVE_OBSERVATION");
        var refs=positive?List.of(new EvidenceRef(SOURCE,selected.source().importId(),"OBSERVATION",null)):List.<EvidenceRef>of();
        return new Outcome(RULE,"COMPLETED",positive?"PARTIAL":"NO_DATA",false,List.of(positive?POSITIVE:NO_DATA),List.copyOf(missing),refs,refs.size(),0);
    }
    static boolean eligible(Plan plan,SourceData selected){
        try {
            var s=selected.source();var r=selected.receipt();
            if(!SOURCE.equals(s.source())||!plan.sources().contains(s)||selected.workspaceId()==null||!s.configVersionId().equals(plan.configVersionId())||
               !"v0.8.2".equals(s.sourceVersion())||!"elmo-run-v2-relative-sha".equals(s.normalizerRevision())||!hash(s.bindingRevision())||!hash(s.normalizedSha256())||
               s.sourceTrust()!=null||s.authorizesMetricPass()!=null||s.populationCoverageKnown()!=null||!"ELMO_RUN".equals(s.ageBasis()))throw bad();
            shape(r,RECEIPT);
            if(!uuid(r,"workspaceId").equals(selected.workspaceId())||!uuid(r,"projectId").equals(plan.projectId())||!uuid(r,"runId").equals(s.importId())||
                !text(r,"sourceVersion").equals(s.sourceVersion())||!text(r,"revision").equals(s.normalizerRevision()))throw bad();
            uuid(r,"connectorId");uuid(r,"providerPromptId");if(!text(r,"providerOrganizationId").matches("[A-Za-z0-9_-]{1,128}")||!text(r,"providerBrandId").matches("[A-Za-z0-9_-]{1,128}"))throw bad();
            var o=r.get("observation");shape(o,OBSERVATION);uuid(o,"providerRunId");
            if(!o.get("brandMentioned").isBoolean()||!o.get("webSearchEnabled").isBoolean())throw bad();
            var competitors=o.get("competitorsMentionedSha256");if(!competitors.isArray()||competitors.size()>ru.adops.app.connector.elmo.ElmoConnector.MAX_COMPETITORS)throw bad();
            for(var c:competitors)if(!c.isTextual()||!hash(c.textValue()))throw bad();
            var reads=r.get("sources");if(!reads.isArray()||reads.size()!=4)throw bad();Instant fetched=null;
            for(int i=0;i<4;i++){var read=reads.get(i);shape(read,READ);if(!ENDPOINTS.get(i).equals(text(read,"endpoint"))||!hash(text(read,"requestSha256"))||!hash(text(read,"rawResponseSha256"))||number(read,"rawResponseBytes",1_048_576)<0)throw bad();var stamp=Instant.parse(text(read,"fetchedAt"));if(i==2)fetched=stamp;}
            var observed=Instant.parse(text(o,"observedAt"));var imported=s.importedAt();var age=o.get("ageSeconds");
            if(fetched==null||imported==null||observed.isAfter(fetched)||fetched.isAfter(imported)||imported.isAfter(plan.createdAt())||
                s.observationAt()==null||Duration.between(observed,s.observationAt()).abs().compareTo(Duration.ofNanos(500))>0||
                !age.isIntegralNumber()||!age.canConvertToLong()||age.longValue()<0||Math.abs(Duration.between(observed,fetched).getSeconds()-age.longValue())>1)throw bad();
            boolean fresh=!s.observationAt().isBefore(plan.createdAt().minus(Duration.ofDays(plan.maxAgeDays())));
            if(!(fresh?"FRESH":"STALE").equals(s.freshness()))throw bad();
            String state=text(o,"answerState");var ac=o.get("answerChars");var ah=o.get("answerSha256");
            if("NO_EXTRACTED_TEXT".equals(state)){if(!ac.isNull()||!ah.isNull())throw bad();return false;}
            if(!"TEXT_RETAINED".equals(state)||!ah.isTextual()||!hash(ah.textValue()))throw bad();
            int chars=number(o,"answerChars",524288);if((chars==0)!=EMPTY_SHA.equals(ah.textValue()))throw bad();
            return fresh&&chars>0;
        }catch(RuntimeException e){throw bad();}
    }
    private static boolean intersects(JsonNode o,Policy p){
        if(!o.get("brandMentioned").booleanValue())return false;
        for(var c:o.get("competitorsMentionedSha256"))if(p.leaderNameSha256().contains(c.textValue()))return true;
        return false;
    }
    private static void shape(JsonNode n,Set<String> keys){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw bad();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isBlank())throw bad();return v.textValue();}
    private static UUID uuid(JsonNode n,String k){String t=text(n,k);UUID u=UUID.fromString(t);if(!u.toString().equals(t))throw bad();return u;}
    private static int number(JsonNode n,String k,int cap){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<0||v.intValue()>cap)throw bad();return v.intValue();}
    private static boolean hash(String v){return v!=null&&v.matches("[0-9a-f]{64}");}
    private static Problem bad(){return new Problem(500,"INVALID_STORED_SOURCE");}
}
