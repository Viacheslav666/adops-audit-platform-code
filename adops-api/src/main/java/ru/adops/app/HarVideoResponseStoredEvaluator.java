package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.har.HarVideoResponseReportParser;
import ru.adops.app.connector.har.HarVideoResponseReportParser.Receipt;
import ru.adops.app.connector.har.HarVideoResponseReportParser.Row;
import java.time.Instant;
import java.util.*;

/** V21 retained owner-reported selected video response candidates only; no wire, playback or current status assertion. */
final class HarVideoResponseStoredEvaluator {
    static final String SOURCE=HarVideoResponseReportParser.SOURCE_KIND,KIND="HAR_VIDEO_RESPONSE_ROW",RULE="M-68",AGE_BASIS="OWNER_DECLARED_HAR_CAPTURE_ANCHOR";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_HAR_VIDEO_RESPONSE_REQUIRED",NO_WITNESS="NO_RETAINED_HAR_VIDEO_RESPONSE_ROW",POSITIVE="RETAINED_HAR_VIDEO_RESPONSE_CANDIDATE";
    private static final List<String> MISSING=List.of("ACTUAL_BOT_ACCESS","ACTUAL_DOM_LINKS","ACTUAL_VIDEO_PLAYBACK","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_ASSET_COVERAGE","VERIFIED_WIRE_HTTP_AND_MIME");
    private HarVideoResponseStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOriginSha256){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!HarVideoResponseReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||!nonemptySha(expectedOriginSha256))throw invalid();
            try{HarVideoResponseReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "HarVideoResponseStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "HarVideoResponseStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<Row> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            HarVideoResponseStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<Row> rows(){return rows;}
        @Override public String toString(){return "VerifiedHarVideoResponseStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>2000)throw invalid();}}
    private static List<Row> index(Receipt r){
        var rows=List.copyOf(r.rows());int previous=0;
        if(rows.size()>100||rows.size()!=r.counts().retainedCount())throw invalid();
        for(var row:rows){
            validateRow(row);
            if(row.ordinal()<=previous||row.ordinal()>r.counts().nativeEntriesCount()||row.ordinal()==r.documentOrdinal())throw invalid();
            previous=row.ordinal();
        }
        return rows;
    }
    private static Row validateRow(Row r){
        if(r==null||r.ordinal()<1||r.ordinal()>2000||!nonemptySha(r.resourceUrlSha256())||
            !Set.of("video/mp4","video/webm","video/ogg").contains(r.declaredExpectedMime())||
            !Set.of("video/mp4","video/webm","video/ogg","text/html","application/json","UNRETAINED").contains(r.reportedMime())||
            !((r.reportedStatus()==404||r.reportedStatus()==410)&&"REPORTED_HTTP_NOT_FOUND".equals(r.candidateKind())||
              r.reportedStatus()==200&&Set.of("text/html","application/json").contains(r.reportedMime())&&"REPORTED_NONVIDEO_MIME_HTTP200".equals(r.candidateKind())))throw invalid();
        nativeTime(r.startedAt());return r;
    }
    /** Lookup only a real retained positive original occurrence, not a document/gap or count. */
    static Row evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>2000||!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return source.rows().stream().filter(r->r.ordinal()==ordinal).findFirst().orElseThrow(HarVideoResponseStoredEvaluator::invalid);
    }
    /** Exact public seven-field typed row; repository additionally compares authoritative lookup. */
    static Row parseRow(JsonNode n){
        try{
            if(n==null||!n.isObject()||n.size()!=7||!n.has("ordinal")||!n.has("resourceUrlSha256")||!n.has("startedAt")||!n.has("reportedStatus")||!n.has("declaredExpectedMime")||!n.has("reportedMime")||!n.has("candidateKind"))throw invalid();
            return validateRow(new Row(integer(n,"ordinal"),text(n,"resourceUrlSha256"),text(n,"startedAt"),integer(n,"reportedStatus"),text(n,"declaredExpectedMime"),text(n,"reportedMime"),text(n,"candidateKind")));
        }catch(RuntimeException e){throw invalid();}
    }
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);
            if("PARTIAL".equals(verdict)){
                if(!reasonCodes.equals(List.of(POSITIVE))||!missingSources.equals(MISSING)||matchedEvidenceCount<1||matchedEvidenceCount>100||
                    evidence.size()!=matchedEvidenceCount||omittedEvidenceCount!=0||
                    !evidence.equals(evidence.stream().distinct().sorted(Comparator.comparingInt(Ref::ordinal)).toList()))throw invalid();
            }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(missing("FRESH_COMPATIBLE_IMPORT"))||
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("RETAINED_REPORTED_VIDEO_RESPONSE"))))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Verified source){
        if(!RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return select(source.rows());
    }
    private static Outcome select(List<Row> rows){
        int matched=rows.size();
        if(matched>100)throw invalid();
        if(matched==0)return noData(NO_WITNESS,"RETAINED_REPORTED_VIDEO_RESPONSE");
        var refs=rows.stream().map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,matched,0);
    }
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!HarVideoResponseReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant nativeTime(String s){var at=time(s);if(at.getNano()%1_000_000!=0)throw invalid();return at;}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!HarVideoResponseReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
