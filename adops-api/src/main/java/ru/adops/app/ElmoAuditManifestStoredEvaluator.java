package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParser;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Receipt;
import ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check;
import java.time.Instant;
import java.util.*;

/** V22 owner-reported status inventory only; no actual execution, quality or concordance assertion. */
final class ElmoAuditManifestStoredEvaluator {
    static final String SOURCE=ElmoAuditManifestReportParser.SOURCE_KIND,KIND="ELMO_AUDIT_MANIFEST_ROW",RULE="S-01",AGE_BASIS="OWNER_DECLARED_REPORT_END";
    static final Set<String> SUPPORTED=Set.of(RULE);
    static final String LASTMOD_RULE="M-70",LASTMOD_POSITIVE="RETAINED_ELMO_SITEMAP_LASTMOD_WARNING",LASTMOD_NO_WITNESS="NO_RETAINED_ELMO_SITEMAP_LASTMOD_WARNING";
    private static final List<String> LASTMOD_MISSING=List.of("ACTUAL_SITEMAP_ENTRY_VERIFICATION","CMS_CONTENT_CHANGE_HISTORY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","LASTMOD_DATE_ACCURACY","REPRESENTATIVE_SITEMAP_COVERAGE");
    static final String FRESHNESS_RULE="N-10",FRESHNESS_POSITIVE="RETAINED_ELMO_CONTENT_FRESHNESS_WARNING",FRESHNESS_NO_WITNESS="NO_RETAINED_ELMO_CONTENT_FRESHNESS_WARNING";
    private static final List<String> FRESHNESS_MISSING=List.of("ACTUAL_CONTENT_FACT_VALIDITY","ACTUAL_PAGE_DATE_VERIFICATION","GSC_PAGE_TRAFFIC_PRIORITY","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_CONTENT_VALIDITY_REGISTRY","REPRESENTATIVE_CONTENT_COVERAGE");
    static final String SAMEAS_RULE="M-56",SAMEAS_POSITIVE="RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE",SAMEAS_NO_WITNESS="NO_RETAINED_ELMO_JSON_LD_SAMEAS_ISSUE";
    private static final List<String> SAMEAS_MISSING=List.of("ACTUAL_VISIBLE_SOCIAL_LINK_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","OWNER_SOCIAL_PROFILE_REGISTRY","PROFILE_OWNERSHIP_CONFIRMATION","PROFILE_STATUS_VERIFICATION","REPRESENTATIVE_MARKET_LANGUAGE_COVERAGE","SOCIAL_PROFILE_URL_CONCORDANCE");
    static final String REACHABILITY_RULE="M-63",REACHABILITY_POSITIVE="RETAINED_ELMO_BOT_REACHABILITY_STATUS",REACHABILITY_NO_WITNESS="NO_RETAINED_ELMO_BOT_REACHABILITY_STATUS";
    private static final List<String> REACHABILITY_MISSING=List.of("ACTUAL_AI_BOT_UA_RESPONSE_DETAILS","CURRENT_SITE_RESPONSE_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","PROBE_SCOPE_AND_COVERAGE_VERIFICATION","VERIFIED_REAL_BOT_AVAILABILITY");
    static final String PRICING_RULE="N-26",PRICING_POSITIVE="RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS",PRICING_NO_WITNESS="NO_RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS";
    private static final List<String> PRICING_MISSING=List.of("ACTUAL_VISIBLE_PRICE_AND_TERMS","APPROVED_BUSINESS_REFERENCE","CONTACT_GUARANTEE_RETURN_VERIFICATION","INDEPENDENT_NATIVE_REPORT_VERIFICATION","MARKET_CURRENCY_OFFER_CONCORDANCE","PRICING_LINK_AND_DESTINATION_VERIFICATION","REPRESENTATIVE_PAGE_COVERAGE");
    private static final Set<String> PRICING_ELIGIBLE=Set.of("info","pass","warn");
    static final String SOURCE_MISSING="FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED",NO_WITNESS="REPORTED_ELMO_AUDIT_STATUS_GROUPS_INSUFFICIENT",POSITIVE="RETAINED_ELMO_AUDIT_STATUS_MANIFEST";
    private static final List<String> MISSING=List.of("ACTUAL_AUDIT_EXECUTION","CROSS_TOOL_CONCORDANCE","INDEPENDENT_NATIVE_REPORT_VERIFICATION","REPRESENTATIVE_AUDIT_COVERAGE");
    private ElmoAuditManifestStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOrigin){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!ElmoAuditManifestReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||expectedOrigin==null||!expectedOrigin.equals(ElmoAuditManifestReportParser.expectedOrigin(expectedOrigin)))throw invalid();
            try{ElmoAuditManifestReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
        @Override public String toString(){return "ElmoAuditManifestStoredContext[redacted]";}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    boolean populationCoverageKnown,boolean authorizesMetricPass,JsonNode receiptSummary){
        Snapshot{if(receiptSummary==null)throw invalid();receiptSummary=receiptSummary.deepCopy();}
        @Override public JsonNode receiptSummary(){return receiptSummary.deepCopy();}
        @Override public String toString(){return "ElmoAuditManifestStoredSource[redacted]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "ElmoAuditManifestStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<Check> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            ElmoAuditManifestStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<Check> rows(){return rows;}
        @Override public String toString(){return "VerifiedElmoAuditManifestStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>39)throw invalid();}}
    private static final List<String> IDS=List.of("robots-valid","robots-ai-search","robots-ai-user","robots-ai-training","content-signals","bot-reachability","noindex","snippet-directives","content-public","redirect-hygiene","not-found","content-no-js","page-token-budget","markdown-accept","markdown-suffix","markdown-alternate","markdown-bot-ua","markdown-quality","llms-txt","llms-txt-links","llms-full-txt","llms-txt-sections","sitemap","sitemap-lastmod","link-headers","agent-view","json-ld-organization","json-ld-sameas","schema-breadth","metadata","content-freshness","citable-passages","authorship","trust-pages","pricing","document-structure","accessible-controls","hidden-instructions","schema-feeds");
    private static final Set<String> STATUSES=Set.of("pass","warn","fail","not_checked","info");
    private static final Set<String> REPORTED_EVALUATED=Set.of("pass","warn","fail");
    private static List<Check> index(Receipt r){
        var rows=List.copyOf(r.checks());if(rows.size()!=39)throw invalid();
        for(int i=0;i<39;i++)if(validateRow(rows.get(i)).ordinal()!=i+1)throw invalid();
        return rows;
    }
    private static Check validateRow(Check r){
        if(r==null||r.ordinal()<1||r.ordinal()>39||!IDS.get(r.ordinal()-1).equals(r.checkId())||
            !(r.ordinal()<=11?"reach":r.ordinal()<=26?"read":"understand").equals(r.group())||
            r.reportedStatus()==null||!STATUSES.contains(r.reportedStatus()))throw invalid();
        return r;
    }
    static boolean eligible(Verified source){
        if(source==null||!"FRESH".equals(source.snapshot().freshness()))return false;
        var groups=new HashSet<String>();
        for(var row:source.rows())if(REPORTED_EVALUATED.contains(row.reportedStatus()))groups.add(row.group());
        return groups.equals(Set.of("reach","read","understand"));
    }
    /** Exact retained status row only after the entire inventory eligibility gate. */
    static Check evidence(Verified source,int ordinal){
        if(!eligible(source)||ordinal<1||ordinal>39)throw invalid();
        return source.rows().get(ordinal-1);
    }
    /** V24 retains exactly the declared warning label, independently of S01 group eligibility. */
    static boolean lastmodEligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&"warn".equals(source.rows().get(23).reportedStatus());
    }
    static Check lastmodEvidence(Verified source,int ordinal){
        if(ordinal!=24||!lastmodEligible(source))throw invalid();
        return source.rows().get(23);
    }
    /** V25 retains exactly the declared warning label, independently of S01 group eligibility. */
    static boolean freshnessEligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&"warn".equals(source.rows().get(30).reportedStatus());
    }
    static Check freshnessEvidence(Verified source,int ordinal){
        if(ordinal!=31||!freshnessEligible(source))throw invalid();
        return source.rows().get(30);
    }
    /** V26 retains only the original declared adverse status label, not a profile or ownership claim. */
    static boolean sameasEligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&Set.of("warn","fail").contains(source.rows().get(27).reportedStatus());
    }
    static Check sameasEvidence(Verified source,int ordinal){
        if(ordinal!=28||!sameasEligible(source))throw invalid();
        return source.rows().get(27);
    }
    /** V27 retains only the original evaluated reachability label, not real bot availability. */
    static boolean reachabilityEligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&REPORTED_EVALUATED.contains(source.rows().get(5).reportedStatus());
    }
    static Check reachabilityEvidence(Verified source,int ordinal){
        if(ordinal!=6||!reachabilityEligible(source))throw invalid();
        return source.rows().get(5);
    }
    /** V28 retains only the original pricing-link label; INFO is not an evaluated group. */
    static boolean pricingEligible(Verified source){
        return source!=null&&"FRESH".equals(source.snapshot().freshness())&&PRICING_ELIGIBLE.contains(source.rows().get(34).reportedStatus());
    }
    static Check pricingEvidence(Verified source,int ordinal){
        if(ordinal!=35||!pricingEligible(source))throw invalid();
        return source.rows().get(34);
    }
    static Check parseRow(JsonNode n){
        try{
            if(n==null||!n.isObject()||n.size()!=4||!n.has("ordinal")||!n.has("checkId")||!n.has("group")||!n.has("reportedStatus"))throw invalid();
            return validateRow(new Check(integer(n,"ordinal"),text(n,"checkId"),text(n,"group"),text(n,"reportedStatus")));
        }catch(RuntimeException e){throw invalid();}
    }
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);
            if(pricingShape(reasonCodes,missingSources)){
                if("PARTIAL".equals(verdict)){
                    if(!reasonCodes.equals(List.of(PRICING_POSITIVE))||!missingSources.equals(PRICING_MISSING)||matchedEvidenceCount!=1||omittedEvidenceCount!=0||!evidence.equals(List.of(new Ref(KIND,35))))throw invalid();
                }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                    !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(pricingMissing("FRESH_COMPATIBLE_IMPORT"))||
                      reasonCodes.equals(List.of(PRICING_NO_WITNESS))&&missingSources.equals(pricingMissing("RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS"))))throw invalid();
            }else if(reachabilityShape(reasonCodes,missingSources)){
                if("PARTIAL".equals(verdict)){
                    if(!reasonCodes.equals(List.of(REACHABILITY_POSITIVE))||!missingSources.equals(REACHABILITY_MISSING)||matchedEvidenceCount!=1||omittedEvidenceCount!=0||!evidence.equals(List.of(new Ref(KIND,6))))throw invalid();
                }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                    !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(reachabilityMissing("FRESH_COMPATIBLE_IMPORT"))||
                      reasonCodes.equals(List.of(REACHABILITY_NO_WITNESS))&&missingSources.equals(reachabilityMissing("RETAINED_REPORTED_BOT_REACHABILITY_STATUS"))))throw invalid();
            }else if(sameasShape(reasonCodes,missingSources)){
                if("PARTIAL".equals(verdict)){
                    if(!reasonCodes.equals(List.of(SAMEAS_POSITIVE))||!missingSources.equals(SAMEAS_MISSING)||matchedEvidenceCount!=1||omittedEvidenceCount!=0||!evidence.equals(List.of(new Ref(KIND,28))))throw invalid();
                }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                    !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(sameasMissing("FRESH_COMPATIBLE_IMPORT"))||
                      reasonCodes.equals(List.of(SAMEAS_NO_WITNESS))&&missingSources.equals(sameasMissing("RETAINED_REPORTED_JSON_LD_SAMEAS_ISSUE"))))throw invalid();
            }else if(freshnessShape(reasonCodes,missingSources)){
                if("PARTIAL".equals(verdict)){
                    if(!reasonCodes.equals(List.of(FRESHNESS_POSITIVE))||!missingSources.equals(FRESHNESS_MISSING)||matchedEvidenceCount!=1||omittedEvidenceCount!=0||!evidence.equals(List.of(new Ref(KIND,31))))throw invalid();
                }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                    !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(freshnessMissing("FRESH_COMPATIBLE_IMPORT"))||
                      reasonCodes.equals(List.of(FRESHNESS_NO_WITNESS))&&missingSources.equals(freshnessMissing("RETAINED_REPORTED_CONTENT_FRESHNESS_WARNING"))))throw invalid();
            }else if(lastmodShape(reasonCodes,missingSources)){
                if("PARTIAL".equals(verdict)){
                    if(!reasonCodes.equals(List.of(LASTMOD_POSITIVE))||!missingSources.equals(LASTMOD_MISSING)||matchedEvidenceCount!=1||omittedEvidenceCount!=0||!evidence.equals(List.of(new Ref(KIND,24))))throw invalid();
                }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                    !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(lastmodMissing("FRESH_COMPATIBLE_IMPORT"))||
                      reasonCodes.equals(List.of(LASTMOD_NO_WITNESS))&&missingSources.equals(lastmodMissing("RETAINED_REPORTED_SITEMAP_LASTMOD_WARNING"))))throw invalid();
            }else if("PARTIAL".equals(verdict)){
                if(!reasonCodes.equals(List.of(POSITIVE))||!missingSources.equals(MISSING)||matchedEvidenceCount!=39||
                    evidence.size()!=matchedEvidenceCount||omittedEvidenceCount!=0||
                    !evidence.equals(java.util.stream.IntStream.rangeClosed(1,39).mapToObj(i->new Ref(KIND,i)).toList()))throw invalid();
            }else if(!"NO_DATA".equals(verdict)||!evidence.isEmpty()||matchedEvidenceCount!=0||omittedEvidenceCount!=0||
                !(reasonCodes.equals(List.of(SOURCE_MISSING))&&missingSources.equals(missing("FRESH_COMPATIBLE_IMPORT"))||
                  reasonCodes.equals(List.of(NO_WITNESS))&&missingSources.equals(missing("REPORTED_EVALUATED_STATUS_EACH_GROUP"))))throw invalid();
        }
        boolean pricing(){return pricingShape(reasonCodes,missingSources);}
        boolean reachability(){return reachabilityShape(reasonCodes,missingSources);}
        boolean sameas(){return sameasShape(reasonCodes,missingSources);}
        boolean freshness(){return freshnessShape(reasonCodes,missingSources);}
        boolean lastmod(){return lastmodShape(reasonCodes,missingSources);}
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Verified source){
        if(!RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!eligible(source))return noData(NO_WITNESS,"REPORTED_EVALUATED_STATUS_EACH_GROUP");
        var refs=source.rows().stream().map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome("PARTIAL",List.of(POSITIVE),MISSING,refs,39,0);
    }
    static Outcome evaluateLastmod(String ruleId,Verified source){
        if(!LASTMOD_RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return lastmodNoData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!lastmodEligible(source))return lastmodNoData(LASTMOD_NO_WITNESS,"RETAINED_REPORTED_SITEMAP_LASTMOD_WARNING");
        return new Outcome("PARTIAL",List.of(LASTMOD_POSITIVE),LASTMOD_MISSING,List.of(new Ref(KIND,24)),1,0);
    }
    private static Outcome lastmodNoData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),lastmodMissing(extra),List.of(),0,0);}
    private static List<String> lastmodMissing(String extra){var keys=new TreeSet<>(LASTMOD_MISSING);keys.add(extra);return List.copyOf(keys);}
    private static boolean lastmodShape(List<String> reason,List<String> missing){return reason.equals(List.of(LASTMOD_POSITIVE))||reason.equals(List.of(LASTMOD_NO_WITNESS))||reason.equals(List.of(SOURCE_MISSING))&&missing.equals(lastmodMissing("FRESH_COMPATIBLE_IMPORT"));}
    static Outcome evaluateFreshness(String ruleId,Verified source){
        if(!FRESHNESS_RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return freshnessNoData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!freshnessEligible(source))return freshnessNoData(FRESHNESS_NO_WITNESS,"RETAINED_REPORTED_CONTENT_FRESHNESS_WARNING");
        return new Outcome("PARTIAL",List.of(FRESHNESS_POSITIVE),FRESHNESS_MISSING,List.of(new Ref(KIND,31)),1,0);
    }
    private static Outcome freshnessNoData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),freshnessMissing(extra),List.of(),0,0);}
    private static List<String> freshnessMissing(String extra){var keys=new TreeSet<>(FRESHNESS_MISSING);keys.add(extra);return List.copyOf(keys);}
    private static boolean freshnessShape(List<String> reason,List<String> missing){return reason.equals(List.of(FRESHNESS_POSITIVE))||reason.equals(List.of(FRESHNESS_NO_WITNESS))||reason.equals(List.of(SOURCE_MISSING))&&missing.equals(freshnessMissing("FRESH_COMPATIBLE_IMPORT"));}
    static Outcome evaluateSameas(String ruleId,Verified source){
        if(!SAMEAS_RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return sameasNoData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!sameasEligible(source))return sameasNoData(SAMEAS_NO_WITNESS,"RETAINED_REPORTED_JSON_LD_SAMEAS_ISSUE");
        return new Outcome("PARTIAL",List.of(SAMEAS_POSITIVE),SAMEAS_MISSING,List.of(new Ref(KIND,28)),1,0);
    }
    private static Outcome sameasNoData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),sameasMissing(extra),List.of(),0,0);}
    private static List<String> sameasMissing(String extra){var keys=new TreeSet<>(SAMEAS_MISSING);keys.add(extra);return List.copyOf(keys);}
    private static boolean sameasShape(List<String> reason,List<String> missing){return reason.equals(List.of(SAMEAS_POSITIVE))||reason.equals(List.of(SAMEAS_NO_WITNESS))||reason.equals(List.of(SOURCE_MISSING))&&missing.equals(sameasMissing("FRESH_COMPATIBLE_IMPORT"));}
    static Outcome evaluateReachability(String ruleId,Verified source){
        if(!REACHABILITY_RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return reachabilityNoData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!reachabilityEligible(source))return reachabilityNoData(REACHABILITY_NO_WITNESS,"RETAINED_REPORTED_BOT_REACHABILITY_STATUS");
        return new Outcome("PARTIAL",List.of(REACHABILITY_POSITIVE),REACHABILITY_MISSING,List.of(new Ref(KIND,6)),1,0);
    }
    private static Outcome reachabilityNoData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),reachabilityMissing(extra),List.of(),0,0);}
    private static List<String> reachabilityMissing(String extra){var keys=new TreeSet<>(REACHABILITY_MISSING);keys.add(extra);return List.copyOf(keys);}
    private static boolean reachabilityShape(List<String> reason,List<String> missing){return reason.equals(List.of(REACHABILITY_POSITIVE))||reason.equals(List.of(REACHABILITY_NO_WITNESS))||reason.equals(List.of(SOURCE_MISSING))&&missing.equals(reachabilityMissing("FRESH_COMPATIBLE_IMPORT"));}
    static Outcome evaluatePricing(String ruleId,Verified source){
        if(!PRICING_RULE.equals(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return pricingNoData(SOURCE_MISSING,"FRESH_COMPATIBLE_IMPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if(!pricingEligible(source))return pricingNoData(PRICING_NO_WITNESS,"RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS");
        return new Outcome("PARTIAL",List.of(PRICING_POSITIVE),PRICING_MISSING,List.of(new Ref(KIND,35)),1,0);
    }
    private static Outcome pricingNoData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),pricingMissing(extra),List.of(),0,0);}
    private static List<String> pricingMissing(String extra){var keys=new TreeSet<>(PRICING_MISSING);keys.add(extra);return List.copyOf(keys);}
    private static boolean pricingShape(List<String> reason,List<String> missing){return reason.equals(List.of(PRICING_POSITIVE))||reason.equals(List.of(PRICING_NO_WITNESS))||reason.equals(List.of(SOURCE_MISSING))&&missing.equals(pricingMissing("FRESH_COMPATIBLE_IMPORT"));}
    private static Outcome noData(String reason,String extra){return new Outcome("NO_DATA",List.of(reason),missing(extra),List.of(),0,0);}
    private static List<String> missing(String extra){var keys=new TreeSet<>(MISSING);keys.add(extra);return List.copyOf(keys);}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int integer(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!ElmoAuditManifestReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant nativeTime(String s){var at=time(s);if(at.getNano()%1_000_000!=0)throw invalid();return at;}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!ElmoAuditManifestReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
