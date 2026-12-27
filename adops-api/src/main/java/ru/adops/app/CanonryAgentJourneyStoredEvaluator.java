package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.Receipt;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser.Row;
import java.time.Instant;
import java.util.*;

/** V23 owner-reported selected sequence only; no actual identity, response or continuity assertion. */
final class CanonryAgentJourneyStoredEvaluator {
    static final String SOURCE=CanonryAgentJourneyReportParser.SOURCE_KIND,KIND="CANONRY_AGENT_EVENT_ROW",RULE="S-02",AGE_BASIS="OWNER_DECLARED_JOURNEY_WINDOW_START";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_CANONRY_AGENT_JOURNEY_REQUIRED",NO_WITNESS="RETAINED_CANONRY_AGENT_JOURNEY_SEQUENCE_INSUFFICIENT",POSITIVE="RETAINED_CANONRY_AGENT_JOURNEY_ERROR_SEQUENCE";
    static final String NO_ERROR="NO_REPORTED_CANONRY_AGENT_JOURNEY_HTTP_ERROR";
    private static final List<String> MISSING=List.of("ACTUAL_AGENT_AUTHENTICATION","ACTUAL_HTTP_RESPONSE_VERIFICATION","ACTUAL_TASK_SESSION_CONTINUITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_SEQUENCE_COVERAGE");
    private CanonryAgentJourneyStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOrigin){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!CanonryAgentJourneyReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||expectedOrigin==null||!expectedOrigin.equals(CanonryAgentJourneyReportParser.expectedOrigin(expectedOrigin)))throw invalid();
            try{CanonryAgentJourneyReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        @Override public String toString(){return "CanonryAgentJourneyStoredContext[redacted]";}
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "CanonryAgentJourneyStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "CanonryAgentJourneyStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<Row> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            CanonryAgentJourneyStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<Row> rows(){return rows;}
        @Override public String toString(){return "VerifiedCanonryAgentJourneyStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>100)throw invalid();}}
    private static final List<String> REQUIRED_REASONS=List.of("ip-in-published-list","documented-user-agent");
    private static List<Row> index(Receipt r){
        var rows=List.copyOf(r.rows());if(rows.size()<1||rows.size()>100)throw invalid();
        for(int i=0;i<rows.size();i++)if(rows.get(i).ordinal()!=i+1)throw invalid();
        return rows;
    }
    private static boolean qualifyingRow(Row r){
        return r!=null&&"GET".equals(r.reportedMethod())&&"verified".equals(r.reportedVerificationStatus())&&
            "verified".equals(r.reportedTrust())&&r.reportedTrustReasons().equals(REQUIRED_REASONS)&&nonemptySha(r.verificationManifestSha256());
    }
    private static boolean verifiedSequence(Verified source){
        return source.rows().size()>=2&&source.rows().stream().allMatch(CanonryAgentJourneyStoredEvaluator::qualifyingRow);
    }
    private static boolean error(Row row){return row.reportedStatus()>=400&&row.reportedStatus()<=599;}
    static boolean eligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&verifiedSequence(source)&&source.rows().stream().anyMatch(CanonryAgentJourneyStoredEvaluator::error);
    }
    /** First reported error inside the complete retained qualifying sequence only. */
    static int firstErrorOrdinal(Verified source){
        if(!eligible(source))throw invalid();return source.rows().stream().filter(CanonryAgentJourneyStoredEvaluator::error).findFirst().orElseThrow().ordinal();
    }
    /** Exact original row only after the entire selected sequence eligibility gate. */
    static Row evidence(Verified source,int ordinal){
        if(!eligible(source)||ordinal<1||ordinal>source.rows().size())throw invalid();
        return source.rows().get(ordinal-1);
    }
    static Row parseRow(JsonNode n){
        try{
            var fields=Set.of("ordinal","observedAt","pathSha256","reportedMethod","reportedStatus","reportedVerificationStatus","reportedTrust","reportedTrustReasons","verificationManifestSha256");
            if(n==null||!n.isObject()||n.size()!=fields.size()||fields.stream().anyMatch(k->!n.has(k)))throw invalid();
            int ordinal=integer(n,"ordinal"),status=integer(n,"reportedStatus");String at=text(n,"observedAt"),path=text(n,"pathSha256"),manifest=text(n,"verificationManifestSha256");
            nativeTime(at);
            var reasonNode=n.get("reportedTrustReasons");if(!reasonNode.isArray())throw invalid();
            var reasons=new ArrayList<String>();for(var reason:reasonNode){if(!reason.isTextual())throw invalid();reasons.add(reason.textValue());}
            var row=new Row(ordinal,at,path,text(n,"reportedMethod"),status,text(n,"reportedVerificationStatus"),text(n,"reportedTrust"),reasons,manifest);
            if(ordinal<1||ordinal>100||status<100||status>599||!nonemptySha(path)||!qualifyingRow(row))throw invalid();
            return row;
        }catch(RuntimeException e){throw invalid();}
    }
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);
            if("PARTIAL".equals(verdict)){
                if(!reasonCodes.equals(List.of(POSITIVE))||!missingSources.equals(MISSING)||(matchedEvidenceCount<2||matchedEvidenceCount>100)||
                    evidence.size()!=matchedEvidenceCount||omittedEvidenceCount!=0||
                    !evidence.equals(java.util.stream.IntStream.rangeClosed(1,matchedEvidenceCount).mapToObj(i->new Ref(KIND,i)).toList()))throw invalid();
            }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(missing("FRESH_COMPATIBLE_IMPORT"))||
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("REPORTED_VERIFIED_SEQUENCE"))||
                  reasonCodes.equals(List.of(NO_ERROR))&&missingSources.equals(missing("RETAINED_REPORTED_HTTP_ERROR"))))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Verified source){
        if(!RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!verifiedSequence(source))return noData(NO_WITNESS,"REPORTED_VERIFIED_SEQUENCE");
        if(!eligible(source))return noData(NO_ERROR,"RETAINED_REPORTED_HTTP_ERROR");
        var refs=source.rows().stream().map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,refs.size(),0);
    }
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!CanonryAgentJourneyReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant nativeTime(String s){var at=time(s);if(at.getNano()%1_000_000!=0)throw invalid();return at;}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!CanonryAgentJourneyReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
