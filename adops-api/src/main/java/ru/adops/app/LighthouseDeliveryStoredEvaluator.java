package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.Receipt;
import java.time.Instant;
import java.util.*;

/** V16 retained delivery diagnostic candidates only; no acquisition or metric pass. */
final class LighthouseDeliveryStoredEvaluator {
    static final String SOURCE=LighthouseDeliveryReportParser.SOURCE_KIND,KIND="LIGHTHOUSE_DELIVERY_ROW",RULE="M-X8",AGE_BASIS="SOURCE_OBSERVED_AT";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_LIGHTHOUSE_DELIVERY_REQUIRED",NO_WITNESS="NO_RETAINED_DELIVERY_DIAGNOSTIC",POSITIVE="RETAINED_DELIVERY_DIAGNOSTIC_CANDIDATE";
    private static final List<String> MISSING=List.of("AMP_VALIDATION","BACKUP_OWNER_EVIDENCE","CACHE_POLICY_AND_EFFECTIVENESS","COMPRESSION_HEADERS_AND_ACTUAL_SAVINGS","INDEPENDENT_REPORT_VERIFICATION","MALWARE_OWNER_EVIDENCE","REPRESENTATIVE_COVERAGE");
    private LighthouseDeliveryStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOriginSha256){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!LighthouseDeliveryReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||!nonemptySha(expectedOriginSha256))throw invalid();
            try{LighthouseDeliveryReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "LighthouseDeliveryStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "LighthouseDeliveryStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<DeliveryRow> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            LighthouseDeliveryStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<DeliveryRow> rows(){return rows;}
        @Override public String toString(){return "VerifiedLighthouseDeliveryStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>1000)throw invalid();}}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record DeliveryRow(String auditKind,int ordinal,String resourceUrlSha256,int totalBytes,int wastedBytes,Long cacheLifetimeMs){
        DeliveryRow{
            if(auditKind==null||!Set.of("TEXT_COMPRESSION","CACHE_TTL").contains(auditKind)||ordinal<1||ordinal>500||!nonemptySha(resourceUrlSha256)||totalBytes<1||totalBytes>1000000000||wastedBytes<1||wastedBytes>totalBytes||
                ("TEXT_COMPRESSION".equals(auditKind)?cacheLifetimeMs!=null:cacheLifetimeMs==null||cacheLifetimeMs<0||cacheLifetimeMs>315360000000L))throw invalid();
        }
        int slot(){return "TEXT_COMPRESSION".equals(auditKind)?ordinal:500+ordinal;}
    }
    private static List<DeliveryRow> index(Receipt r){
        var rows=new ArrayList<DeliveryRow>();
        for(var audit:r.audits()){
            if(!"MEASURED".equals(audit.state()))continue;
            for(var item:audit.items())rows.add(new DeliveryRow(audit.auditKind(),item.ordinal(),item.resourceUrlSha256(),item.totalBytes(),item.wastedBytes(),item.cacheLifetimeMs()));
        }
        int previous=0;for(var row:rows){if(row.slot()<=previous)throw invalid();previous=row.slot();}
        if(rows.size()>200)throw invalid();return List.copyOf(rows);
    }
    /** Lookup only a real retained positive original occurrence, not a gap or a report count. */
    static DeliveryRow evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>1000||!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return source.rows().stream().filter(r->r.slot()==ordinal).findFirst().orElseThrow(LighthouseDeliveryStoredEvaluator::invalid);
    }
    /** Exact public six-field typed row; repository additionally compares authoritative lookup. */
    static DeliveryRow parseRow(JsonNode n){
        try{
            if(n==null||!n.isObject()||n.size()!=6||!n.has("auditKind")||!n.has("ordinal")||!n.has("resourceUrlSha256")||!n.has("totalBytes")||!n.has("wastedBytes")||!n.has("cacheLifetimeMs"))throw invalid();
            var ttl=n.get("cacheLifetimeMs");Long value=null;
            if(!ttl.isNull()){if(!ttl.isIntegralNumber()||!ttl.canConvertToLong())throw invalid();value=ttl.longValue();}
            return new DeliveryRow(text(n,"auditKind"),integer(n,"ordinal"),text(n,"resourceUrlSha256"),integer(n,"totalBytes"),integer(n,"wastedBytes"),value);
        }catch(RuntimeException e){throw invalid();}
    }
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);
            if("PARTIAL".equals(verdict)){
                if(!reasonCodes.equals(List.of(POSITIVE))||!missingSources.equals(MISSING)||matchedEvidenceCount<1||matchedEvidenceCount>200||
                    evidence.size()!=Math.min(matchedEvidenceCount,100)||omittedEvidenceCount!=matchedEvidenceCount-evidence.size()||
                    !evidence.equals(evidence.stream().distinct().sorted(Comparator.comparingInt(Ref::ordinal)).toList()))throw invalid();
            }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(missing("FRESH_COMPATIBLE_IMPORT"))||
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("RETAINED_POSITIVE_DELIVERY_DIAGNOSTIC"))))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Verified source){
        if(!RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return select(source.rows());
    }
    private static Outcome select(List<DeliveryRow> rows){
        var text=new ArrayList<DeliveryRow>();var cache=new ArrayList<DeliveryRow>();
        for(var row:rows)("TEXT_COMPRESSION".equals(row.auditKind())?text:cache).add(row);
        int matched=rows.size();
        if(text.size()>100||cache.size()>100)throw invalid();
        if(matched==0)return noData(NO_WITNESS,"RETAINED_POSITIVE_DELIVERY_DIAGNOSTIC");
        var refs=new ArrayList<Ref>();int t=0,c=0;
        while(refs.size()<100&&(t<text.size()||c<cache.size())){
            if(t<text.size())refs.add(new Ref(KIND,text.get(t++).slot()));
            if(refs.size()<100&&c<cache.size())refs.add(new Ref(KIND,cache.get(c++).slot()));
        }
        refs.sort(Comparator.comparingInt(Ref::ordinal));
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,matched,matched-refs.size());
    }
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!LighthouseDeliveryReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!LighthouseDeliveryReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
