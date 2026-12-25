package ru.adops.app;

import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import ru.adops.domain.scope.ScopeValidator;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import static ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;

/** Bounded V8 observations over one exact committed owner report. No new acquisition or parent metric verdict. */
final class LighthouseStoredEvaluator {
    static final String SOURCE="LIGHTHOUSE_REPORT",DECLARATION_REVISION="lighthouse-owner-declaration-v1",
        AGE_BASIS="OWNER_DECLARED_LIGHTHOUSE_FETCH_TIME",RESOURCE_KIND="LIGHTHOUSE_RESOURCE",AUDIT_KIND="LIGHTHOUSE_AUDIT",CATALOG="2026-12-23-v1";
    static final Set<String> SUPPORTED=Set.of("M-13","M-14","M-17","S-04");
    private static final Instant EARLIEST=Instant.parse("1970-01-01T00:00:00Z"),LATEST=Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final DateTimeFormatter DIGEST_TIME=new DateTimeFormatterBuilder().appendInstant(6).toFormatter(Locale.ROOT);
    private static final Map<String,List<String>> MISSING=Map.of(
        "M-13",List.of("ACTUAL_TRANSFER_BYTES","INTERACTION_COVERAGE","TEMPLATE_BUDGET"),
        "M-14",List.of("ACTUAL_TRANSFER_BYTES","INTERACTION_COVERAGE","RENDER_BLOCKING_DIAGNOSTICS","TEMPLATE_BUDGET"),
        "M-17",List.of("ACTUAL_DISPLAYED_IMAGE_DIMENSIONS","ACTUAL_IMAGE_FORMAT","ACTUAL_NATURAL_IMAGE_DIMENSIONS","GALLERY_VIEWPORT_REVIEW","IMAGE_QUALITY_REVIEW"),
        "S-04",List.of("EXPECTED_TEMPLATE_DEVICE_INVENTORY","INDEPENDENT_TRANSFER_VALIDATION","UNCOVERED_TEMPLATE_DEVICE_MEASUREMENTS"));

    /** Server-frozen selected identity, historical scope, and UTC elapsed-duration freshness bound. */
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedDomain,
                   Instant plannedAt,int maxAgeDays,UUID selectedImportId){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||selectedImportId==null||
                !CATALOG.equals(catalogVersionId)||!host(expectedDomain)||!timestamp(plannedAt)||maxAgeDays<1||maxAgeDays>90)throw invalid();
        }
    }
    /** Exact summary, not an item array and not site-wide diagnostic coverage. */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    record AuditMeta(AuditKind auditKind,State state,Integer reportedItemCount,Integer retainedItemCount,Integer omittedZeroCount,
                     Integer omittedUnsupportedCount,Integer omittedLimitCount){
        AuditMeta{
            validateCounts(auditKind,state,reportedItemCount,retainedItemCount,omittedZeroCount,omittedUnsupportedCount,omittedLimitCount);
        }
        @Override public String toString(){return "LighthouseStoredAudit[redacted]";}
    }
    /** Exact new-only source fields. Do not serialize a wide legacy SourceSnapshot as this projection. */
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,
                    String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,
                    String sourceTrust,String expectedDomain,DeclaredOrigin declaredOrigin,String pageUrlSha256,String rawFileSha256,
                    int rawFileBytes,String formFactor,ConfiguredViewport configuredViewport,List<AuditMeta> lighthouseAudits,
                    Boolean populationCoverageKnown,Boolean authorizesMetricPass){
        Snapshot{lighthouseAudits=List.copyOf(lighthouseAudits);}
        @Override public String toString(){return "LighthouseStoredSource[redacted]";}
    }
    /** Internal SQL join proof only. SQL, not Java, separately verifies original actor/request hash and composite raw-file FK. */
    record Confirmed(UUID importId,String previewHash,boolean confirmOwnerUpload,boolean confirmExistingOwnerReport,
                     Instant previewCreatedAt,Instant previewExpiresAt,Instant importedAt,Receipt receipt){
        @Override public String toString(){return "LighthouseStoredConfirmation[redacted]";}
    }
    static final class Verified{
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;
        private Verified(Context context,Snapshot snapshot,Receipt receipt){this.context=context;this.snapshot=snapshot;this.receipt=receipt;}
        Context context(){return context;}Snapshot snapshot(){return snapshot;}Receipt receipt(){return receipt;}
        boolean fresh(){return "FRESH".equals(snapshot.freshness());}
        @Override public String toString(){return "LighthouseVerifiedSource[redacted]";}
    }
    /** Resource ordinal is original report ordinal; the outer evidence ref ordinal is a stable audit+ordinal slot. */
    record Resource(AuditKind auditKind,int ordinal,String resourceUrlSha256,int totalBytes,int wastedBytes){
        Resource{if(auditKind==null)throw invalid();validateItem(ordinal,resourceUrlSha256,totalBytes,wastedBytes);}
        @Override public String toString(){return "LighthouseStoredResource[redacted]";}
    }
    record Ref(String kind,int ordinal){
        Ref{if(RESOURCE_KIND.equals(kind)){if(ordinal<1||ordinal>3*MAX_REPORTED_ITEMS)throw invalid();}
            else if(AUDIT_KIND.equals(kind)){if(ordinal<1||ordinal>AuditKind.values().length)throw invalid();}
            else throw invalid();}
    }
    record Outcome(String ruleId,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,
                   List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);}
        public boolean authorizesMetricPass(){return false;}
    }

    /** Structural receipt, scope, confirmation TTL, exact metadata and two independent digests, even if stale. */
    static Verified verify(Context c,Snapshot snapshot,Confirmed proof){
        if(c==null||snapshot==null||proof==null||proof.receipt()==null)throw invalid();
        validateSnapshot(snapshot);
        Receipt r=proof.receipt();
        if(!c.selectedImportId().equals(proof.importId())||!proof.confirmOwnerUpload()||!proof.confirmExistingOwnerReport()||
            !hash(proof.previewHash())||!timestamp(proof.previewCreatedAt())||!timestamp(proof.previewExpiresAt())||!timestamp(proof.importedAt())||
            !proof.previewExpiresAt().equals(proof.previewCreatedAt().plusSeconds(900))||proof.importedAt().isBefore(proof.previewCreatedAt())||
            !proof.importedAt().isBefore(proof.previewExpiresAt())||proof.importedAt().isAfter(c.plannedAt()))throw invalid();
        validateReceipt(c,r,proof.previewCreatedAt());
        if(!proof.previewHash().equals(r.normalizedSha256())||
            !LighthouseNativeReportParser.normalizedSha(r).equals(r.normalizedSha256()))throw invalid();
        Instant observation=r.observedAt();
        String freshness=Duration.between(observation,c.plannedAt()).compareTo(Duration.ofDays(c.maxAgeDays()))<=0?"FRESH":"STALE";
        Snapshot expected=new Snapshot(SOURCE,proof.importId(),c.configVersionId(),r.sourceVersion(),r.normalizerRevision(),declarationSha(r),
            r.normalizedSha256(),proof.importedAt(),observation,AGE_BASIS,freshness,r.sourceTrust(),r.expectedDomain(),r.declaredOrigin(),
            r.pageUrlSha256(),r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport(),summaries(r),false,false);
        if(!expected.equals(snapshot))throw invalid();
        return new Verified(c,snapshot,r);
    }

    /** Exact new-only persisted source snapshot shape/semantics even before its receipt is read. */
    static void validateSnapshot(Snapshot s){
        if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!SOURCE_VERSION.equals(s.sourceVersion())||
            !REVISION.equals(s.normalizerRevision())||!hash(s.bindingRevision())||!hash(s.normalizedSha256())||!timestamp(s.importedAt())||
            !timestamp(s.observationAt())||s.observationAt().isAfter(s.importedAt())||!AGE_BASIS.equals(s.ageBasis())||
            !("FRESH".equals(s.freshness())||"STALE".equals(s.freshness()))||!SOURCE_TRUST.equals(s.sourceTrust())||!host(s.expectedDomain())||
            s.declaredOrigin()==null||!hash(s.pageUrlSha256())||!hash(s.rawFileSha256())||!in(s.rawFileBytes(),1,MAX_FILE_BYTES)||
            !("mobile".equals(s.formFactor())||"desktop".equals(s.formFactor()))||s.configuredViewport()==null||
            !Boolean.FALSE.equals(s.populationCoverageKnown())||!Boolean.FALSE.equals(s.authorizesMetricPass())||
            s.lighthouseAudits()==null||s.lighthouseAudits().size()!=AuditKind.values().length)throw invalid();
        for(int i=0;i<AuditKind.values().length;i++){
            AuditMeta a=s.lighthouseAudits().get(i);if(a==null||a.auditKind()!=AuditKind.values()[i])throw invalid();
            validateCounts(a.auditKind(),a.state(),a.reportedItemCount(),a.retainedItemCount(),a.omittedZeroCount(),a.omittedUnsupportedCount(),a.omittedLimitCount());
        }
    }
    private static void validateReceipt(Context c,Receipt r,Instant preview){
        if(!REVISION.equals(r.normalizerRevision())||!SOURCE_VERSION.equals(r.sourceVersion())||!SOURCE_TRUST.equals(r.sourceTrust())||
            !c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
            !c.catalogVersionId().equals(r.catalogVersionId())||!c.expectedDomain().equals(r.expectedDomain())||r.declaredOrigin()==null||
            !hash(r.pageUrlSha256())||!hash(r.rawFileSha256())||!hash(r.normalizedSha256())||r.rawFileBytes()<1||r.rawFileBytes()>MAX_FILE_BYTES||
            !timestamp(r.observedAt())||r.observedAt().isAfter(preview)||!("mobile".equals(r.formFactor())||"desktop".equals(r.formFactor()))||
            r.configuredViewport()==null||!in(r.configuredViewport().width(),1,10_000)||!in(r.configuredViewport().height(),1,10_000)||
            !in(r.configuredViewport().dprMilli(),1,10_000)||r.populationCoverageKnown()||r.authorizesMetricPass()||
            r.audits()==null||r.audits().size()!=AuditKind.values().length)throw invalid();
        for(int i=0;i<AuditKind.values().length;i++){
            AuditSummary a=r.audits().get(i);
            if(a==null||a.auditKind()!=AuditKind.values()[i]||a.items()==null)throw invalid();
            validateCounts(a.auditKind(),a.state(),a.reportedItemCount(),a.retainedItemCount(),a.omittedZeroCount(),a.omittedUnsupportedCount(),a.omittedLimitCount());
            if(a.state()!=State.MEASURED){if(!a.items().isEmpty())throw invalid();continue;}
            if(a.items().size()!=a.retainedItemCount())throw invalid();
            int previous=0;
            for(Item item:a.items()){
                if(item==null||item.ordinal()<=previous||item.ordinal()>a.reportedItemCount()-a.omittedLimitCount())throw invalid();
                validateItem(item.ordinal(),item.resourceUrlSha256(),item.totalBytes(),item.wastedBytes());previous=item.ordinal();
            }
        }
    }
    private static void validateCounts(AuditKind kind,State state,Integer reported,Integer retained,Integer zero,Integer unsupported,Integer limit){
        if(kind==null||state==null)throw invalid();
        if(state!=State.MEASURED){
            if(reported!=null||retained!=null||zero!=null||unsupported!=null||limit!=null)throw invalid();
        }else if(!in(reported,0,MAX_REPORTED_ITEMS)||!in(retained,0,MAX_RETAINED_ITEMS)||!in(zero,0,MAX_REPORTED_ITEMS)||
            !in(unsupported,0,MAX_REPORTED_ITEMS)||!in(limit,0,MAX_REPORTED_ITEMS)||
            reported!=retained+zero+unsupported+limit||limit>0&&retained!=MAX_RETAINED_ITEMS)throw invalid();
    }
    private static void validateItem(int ordinal,String resourceHash,int total,int wasted){
        if(!in(ordinal,1,MAX_REPORTED_ITEMS)||!hash(resourceHash)||!in(total,1,MAX_REPORTED_BYTES)||!in(wasted,1,total))throw invalid();
    }
    private static boolean in(Integer n,int minimum,int maximum){return n!=null&&n>=minimum&&n<=maximum;}
    private static boolean timestamp(Instant at){return at!=null&&!at.isBefore(EARLIEST)&&!at.isAfter(LATEST)&&at.getNano()%1000==0;}
    private static boolean hash(String h){return h!=null&&h.matches("[0-9a-f]{64}");}
    private static boolean host(String raw){try{return raw!=null&&raw.equals(ScopeValidator.canonicalClaimHost(raw));}catch(RuntimeException e){return false;}}

    static List<AuditMeta> summaries(Receipt r){return r.audits().stream().map(LighthouseStoredEvaluator::summary).toList();}
    static AuditMeta summary(AuditSummary a){
        return new AuditMeta(a.auditKind(),a.state(),a.reportedItemCount(),a.retainedItemCount(),a.omittedZeroCount(),a.omittedUnsupportedCount(),a.omittedLimitCount());
    }
    /** Same primitive token grammar as V036, but a separate owner-declaration domain. */
    static String declarationSha(Receipt r){
        MessageDigest d=digest();
        for(Object value:new Object[]{DECLARATION_REVISION,r.workspaceId(),r.projectId(),r.configVersionId(),r.catalogVersionId(),r.expectedDomain(),
            r.normalizerRevision(),r.sourceVersion(),r.sourceTrust(),r.declaredOrigin(),r.pageUrlSha256(),DIGEST_TIME.format(r.observedAt()),
            r.rawFileSha256(),r.rawFileBytes(),r.formFactor(),r.configuredViewport().width(),r.configuredViewport().height(),
            r.configuredViewport().dprMilli(),r.populationCoverageKnown(),r.authorizesMetricPass()}){
            if(value==null)throw invalid();
            byte[] data=value.toString().getBytes(StandardCharsets.UTF_8);d.update(("V"+data.length+":").getBytes(StandardCharsets.US_ASCII));
            d.update(data);d.update((byte)';');
        }
        return HexFormat.of().formatHex(d.digest());
    }

    static Outcome evaluate(String ruleId,Verified source){
        if(ruleId==null||!SUPPORTED.contains(ruleId))throw invalid();
        if(source==null||!source.fresh())return noData(ruleId,"FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED");
        Receipt r=source.receipt();
        if("S-04".equals(ruleId)){
            if(r.audits().stream().anyMatch(a->a.state()!=State.MEASURED))return noData(ruleId,"LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE");
            List<Ref> refs=List.of(new Ref(AUDIT_KIND,1),new Ref(AUDIT_KIND,2),new Ref(AUDIT_KIND,3));
            return partial(ruleId,"RETAINED_LIGHTHOUSE_DIAGNOSTIC_AVAILABILITY",refs);
        }
        AuditKind kind=switch(ruleId){case "M-13"->AuditKind.JS_UNUSED;case "M-14"->AuditKind.CSS_UNUSED;case "M-17"->AuditKind.IMAGE_RESPONSIVE;default->throw invalid();};
        AuditSummary a=r.audits().get(kind.ordinal());
        if(a.state()!=State.MEASURED)return noData(ruleId,"LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE");
        if(a.items().isEmpty())return noData(ruleId,"NO_RETAINED_LIGHTHOUSE_RESOURCE");
        var refs=a.items().stream().map(x->new Ref(RESOURCE_KIND,slot(kind,x.ordinal()))).toList();
        String reason=switch(ruleId){case "M-13"->"RETAINED_UNUSED_JS_DIAGNOSTIC_CANDIDATE";case "M-14"->"RETAINED_UNUSED_CSS_DIAGNOSTIC_CANDIDATE";
            case "M-17"->"RETAINED_RESPONSIVE_IMAGE_SIZE_CANDIDATE";default->throw invalid();};
        return partial(ruleId,reason,refs);
    }
    static int slot(AuditKind kind,int originalOrdinal){
        if(kind==null||!in(originalOrdinal,1,MAX_REPORTED_ITEMS))throw invalid();
        return kind.ordinal()*MAX_REPORTED_ITEMS+originalOrdinal;
    }
    /** Historical projection uses original ordinal, never an array index or sorted rank. */
    static Resource resourceEvidence(Verified source,int evidenceSlot){
        if(source==null||!source.fresh()||!in(evidenceSlot,1,3*MAX_REPORTED_ITEMS))throw invalid();
        AuditKind kind=AuditKind.values()[(evidenceSlot-1)/MAX_REPORTED_ITEMS];
        int original=(evidenceSlot-1)%MAX_REPORTED_ITEMS+1;
        AuditSummary a=source.receipt().audits().get(kind.ordinal());
        if(a.state()!=State.MEASURED)throw invalid();
        Item x=a.items().stream().filter(item->item.ordinal()==original).findFirst().orElseThrow(LighthouseStoredEvaluator::invalid);
        return new Resource(kind,x.ordinal(),x.resourceUrlSha256(),x.totalBytes(),x.wastedBytes());
    }
    static AuditMeta auditEvidence(Verified source,int ordinal){
        if(source==null||!source.fresh()||!in(ordinal,1,AuditKind.values().length))throw invalid();
        AuditSummary a=source.receipt().audits().get(ordinal-1);
        // S-04 is the only audit metadata witness: verify all three measured, not just this individual state.
        if(a.state()!=State.MEASURED||source.receipt().audits().stream().anyMatch(x->x.state()!=State.MEASURED))throw invalid();
        return summary(a);
    }
    private static Outcome partial(String id,String reason,List<Ref> refs){
        if(refs.isEmpty()||refs.size()>MAX_RETAINED_ITEMS||new HashSet<>(refs).size()!=refs.size())throw invalid();
        return new Outcome(id,"PARTIAL",false,List.of(reason),MISSING.get(id),refs,refs.size(),0);
    }
    private static Outcome noData(String id,String reason){
        var missing=new TreeSet<>(MISSING.get(id));if("FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED".equals(reason))missing.add("FRESH_COMPATIBLE_IMPORT");
        return new Outcome(id,"NO_DATA",false,List.of(reason),List.copyOf(missing),List.of(),0,0);
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored Lighthouse report");}
}
