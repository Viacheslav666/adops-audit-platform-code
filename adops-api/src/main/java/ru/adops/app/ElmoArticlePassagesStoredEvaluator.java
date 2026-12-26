package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Receipt;
import ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Row;
import java.time.Instant;
import java.util.*;

/** V20 retained owner-reported weak reference candidates only; no actual answer, semantic passage, severity, completeness, score or site assertion. */
final class ElmoArticlePassagesStoredEvaluator {
    static final String SOURCE=ElmoArticlePassagesReportParser.SOURCE_KIND,KIND="ELMO_ARTICLE_PASSAGE_ROW",RULE="F-06",AGE_BASIS="OWNER_DECLARED_REPORT_END";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_ELMO_ARTICLE_PASSAGES_REQUIRED",NO_WITNESS="NO_RETAINED_ELMO_ARTICLE_PASSAGE_PAGE",POSITIVE="RETAINED_ELMO_ARTICLE_PASSAGE_PAGE_CANDIDATE";
    private static final List<String> MISSING=List.of("ACTUAL_ANSWER_CONTENT","EDITORIAL_ACCEPTANCE","EXPECTED_QUESTION_INTENT","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_EDITORIAL_COVERAGE","REQUIRED_FACTS_AND_CONDITIONS");
    private ElmoArticlePassagesStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOrigin){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!ElmoArticlePassagesReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||expectedOrigin==null)throw invalid();
            try{ElmoArticlePassagesReportParser.timestamp(planAt);if(!expectedOrigin.equals(ElmoArticlePassagesReportParser.expectedOrigin(expectedOrigin)))throw invalid();}catch(RuntimeException e){throw invalid();}
        }
        @Override public String toString(){return "ElmoArticlePassagesStoredContext[redacted]";}
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "ElmoArticlePassagesStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "ElmoArticlePassagesStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<Row> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            ElmoArticlePassagesStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<Row> rows(){return rows;}
        @Override public String toString(){return "VerifiedElmoArticlePassagesStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>100)throw invalid();}}
    private static List<Row> index(Receipt r){
        var pages=List.copyOf(r.pages());var rows=List.copyOf(r.rows());
        if(pages.isEmpty()||pages.size()>100||pages.size()!=r.sampledPageCount()||rows.size()>pages.size()||rows.size()!=r.affectedPageCount()||
            !Set.of("warn","fail","pass","not_checked").contains(r.reportedCheckStatus())||
            (r.reportedCheckStatus().equals("warn")||r.reportedCheckStatus().equals("fail"))!=(!rows.isEmpty()))throw invalid();
        var hashes=new HashSet<String>();int ordinal=0;
        for(var page:pages){validateRow(page);if(page.ordinal()!=++ordinal||!hashes.add(page.pageUrlSha256()))throw invalid();}
        int previous=0;
        for(var row:rows){validateRow(row);if(row.ordinal()<=previous||row.ordinal()>pages.size()||!row.equals(pages.get(row.ordinal()-1)))throw invalid();previous=row.ordinal();}
        return rows;
    }
    private static Row validateRow(Row r){if(r==null||r.ordinal()<1||r.ordinal()>100||!nonemptySha(r.pageUrlSha256()))throw invalid();return r;}
    /** Original affected inventory member only; never link inventory-only pages or infer severity. */
    static Row evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>100||!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        return source.rows().stream().filter(r->r.ordinal()==ordinal).findFirst().orElseThrow(ElmoArticlePassagesStoredEvaluator::invalid);
    }
    /** Exact public Row2; repository additionally compares authoritative lookup. */
    static Row parseRow(JsonNode n){
        try{shape(n,"ordinal","pageUrlSha256");return validateRow(new Row(integer(n,"ordinal"),text(n,"pageUrlSha256")));}catch(RuntimeException e){throw invalid();}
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
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("RETAINED_REPORTED_WEAK_PAGE_REFERENCE"))))throw invalid();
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
        if(matched==0)return noData(NO_WITNESS,"RETAINED_REPORTED_WEAK_PAGE_REFERENCE");
        var refs=rows.stream().map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,matched,0);
    }
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!ElmoArticlePassagesReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant nativeTime(String s){var at=time(s);if(at.getNano()%1_000_000!=0)throw invalid();return at;}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!ElmoArticlePassagesReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
