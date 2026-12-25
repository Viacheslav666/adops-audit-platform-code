package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Receipt;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.ManifestUsage;
import java.time.Instant;
import java.util.*;

/** V18 retained owner-reported verified crawler-event candidates only; no actual identity, completeness or metric PASS assertion. */
final class CanonryTrafficEventsStoredEvaluator {
    static final String SOURCE=CanonryTrafficEventsReportParser.SOURCE_KIND,KIND="CANONRY_TRAFFIC_ROW",RULE="M-65",AGE_BASIS="SOURCE_OBSERVED_AT";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_CANONRY_TRAFFIC_EVENTS_REQUIRED",NO_WITNESS="NO_RETAINED_CANONRY_TRAFFIC_EVENT",POSITIVE="RETAINED_CANONRY_TRAFFIC_EVENT_CANDIDATE";
    private static final List<String> MISSING=List.of("ACTUAL_CRAWLER_IDENTITY","COMPLETE_TRAFFIC_COVERAGE","INDEPENDENT_MANIFEST_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_TIME_WINDOW");
    private CanonryTrafficEventsStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOriginSha256){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!CanonryTrafficEventsReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||!nonemptySha(expectedOriginSha256))throw invalid();
            try{CanonryTrafficEventsReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "CanonryTrafficEventsStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "CanonryTrafficEventsStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<Row> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            CanonryTrafficEventsStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<Row> rows(){return rows;}
        @Override public String toString(){return "VerifiedCanonryTrafficEventsStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>2000)throw invalid();}}
    private record RowKey(String time,String bot,String status,String path,int http){}
    private static List<Row> index(Receipt r){
        var rows=List.copyOf(r.rows());int previous=0;Instant last=null;
        if(rows.size()>100||rows.size()!=r.counts().retainedCount())throw invalid();
        var seen=new HashSet<RowKey>();
        for(var row:rows){
            validateRow(row);Instant hour=nativeTime(row.tsHour());
            if(row.ordinal()<=previous||row.ordinal()>r.counts().nativeEventRowsCount()||last!=null&&hour.isAfter(last)||
                !seen.add(new RowKey(row.tsHour(),row.botId(),row.verificationStatus(),row.pathSha256(),row.status())))throw invalid();
            previous=row.ordinal();last=hour;
        }
        return rows;
    }
    private static Row validateRow(Row r){
        if(r==null||r.ordinal()<1||r.ordinal()>2000||!nonemptySha(r.pathSha256())||
            !Set.of("openai-gptbot","openai-searchbot","anthropic-claudebot","claude-searchbot","perplexity-bot","parallel-shapbot").contains(r.botId())||
            !"verified".equals(r.verificationStatus())||!Set.of("content","sitemap","robots","asset","other").contains(r.pathClass())||
            r.status()<100||r.status()>599||r.hits()<1||r.hits()>1_000_000_000||r.verificationUnattributedHits()!=0||
            r.manifestUsages()==null||r.manifestUsages().isEmpty()||r.manifestUsages().size()>8)throw invalid();
        long sum=0;var seen=new HashSet<String>();
        for(var usage:r.manifestUsages()){
            if(usage==null||!nonemptySha(usage.manifestSha256())||usage.hits()<1||usage.hits()>1_000_000_000||!seen.add(usage.manifestSha256()))throw invalid();
            sum+=usage.hits();
        }
        if(sum!=r.hits())throw invalid();
        nativeTime(r.tsHour());return r;
    }
    /** Lookup only a real retained positive original occurrence, not an omitted row or count. */
    static Row evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>2000||!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return source.rows().stream().filter(r->r.ordinal()==ordinal).findFirst().orElseThrow(CanonryTrafficEventsStoredEvaluator::invalid);
    }
    /** Exact public ten-field typed row; repository additionally compares authoritative lookup. */
    static Row parseRow(JsonNode n){
        try{
            shape(n,"ordinal","tsHour","botId","verificationStatus","pathSha256","pathClass","status","hits","verificationUnattributedHits","manifestUsages");
            var list=n.get("manifestUsages");if(list==null||!list.isArray()||list.size()<1||list.size()>8)throw invalid();
            var usages=new ArrayList<ManifestUsage>();
            for(var item:list){shape(item,"manifestSha256","hits");usages.add(new ManifestUsage(text(item,"manifestSha256"),integer(item,"hits")));}
            return validateRow(new Row(integer(n,"ordinal"),text(n,"tsHour"),text(n,"botId"),text(n,"verificationStatus"),text(n,"pathSha256"),text(n,"pathClass"),integer(n,"status"),integer(n,"hits"),integer(n,"verificationUnattributedHits"),usages));
        }catch(RuntimeException e){throw invalid();}
    }
    private static void shape(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||Arrays.stream(fields).anyMatch(k->!n.has(k)))throw invalid();}
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);
            if("PARTIAL".equals(verdict)){
                if(!reasonCodes.equals(List.of(POSITIVE))||!missingSources.equals(MISSING)||matchedEvidenceCount<1||matchedEvidenceCount>100||
                    evidence.size()!=matchedEvidenceCount||omittedEvidenceCount!=0||
                    !evidence.equals(evidence.stream().distinct().sorted(Comparator.comparingInt(Ref::ordinal)).toList()))throw invalid();
            }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(missing("FRESH_COMPATIBLE_IMPORT"))||
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("RETAINED_POSITIVE_CANONRY_TRAFFIC_EVENT"))))throw invalid();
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
        if(matched==0)return noData(NO_WITNESS,"RETAINED_POSITIVE_CANONRY_TRAFFIC_EVENT");
        var refs=rows.stream().map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,matched,0);
    }
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!CanonryTrafficEventsReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant nativeTime(String s){var at=time(s);if(at.getNano()!=0||at.getEpochSecond()%3600!=0)throw invalid();return at;}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!CanonryTrafficEventsReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
