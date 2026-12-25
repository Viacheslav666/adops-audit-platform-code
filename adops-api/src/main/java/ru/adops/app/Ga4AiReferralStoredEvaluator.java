package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;

/** Bounded V9 observations over one explicitly selected, confirmed owner upload. Never a provider attribution or total. */
final class Ga4AiReferralStoredEvaluator {
    static final String SOURCE="GA4_AI_REFERRAL_CSV", KIND="GA4_AI_REFERRAL_ROW",
        AGE_BASIS="OWNER_DECLARED_CURRENT_PERIOD_END", SUPPORTED_RULE="M-V7";
    static final int EVIDENCE_LIMIT=100;
    private static final String TIME_FORMAT="uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'";
    private static final Instant EARLIEST=Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant LATEST=Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final LocalDate MIN_DATE=LocalDate.of(1970,1,1), MAX_DATE=LocalDate.of(9999,12,30);
    private static final List<String> MISSING=List.of("CAMPAIGN_PROVENANCE","COMPARABLE_PERIOD_TOTALS","FULL_SESSION_SCOPE_COVERAGE",
        "KEY_EVENTS_AND_REVENUE","SUBDOMAIN_AND_QUERY_GRANULARITY","VERIFIED_PROVIDER_ATTRIBUTION");

    /** Server-frozen identities, immutable configured canonical origin and elapsed-duration freshness bound. */
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOrigin,
                   Instant plannedAt,int maxAgeDays,UUID selectedImportId){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||selectedImportId==null||
                !CATALOG_VERSION.equals(catalogVersionId)||!validOrigin(expectedOrigin)||!timestamp(plannedAt)||maxAgeDays<1||maxAgeDays>90)throw invalid();
        }
        @Override public String toString(){return "Ga4AiReferralStoredContext[redacted]";}
    }
    /** Exact new-only persisted source projection, no original property, origin, source labels, path, or actor. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,
                    String bindingRevision,String hostListRevision,String normalizedSha256,String declarationSha256,
                    @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_FORMAT,timezone="UTC") Instant importedAt,
                    @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_FORMAT,timezone="UTC") Instant observationAt,
                    String ageBasis,String freshness,SourceTrust sourceTrust,UUID receiptId,String expectedOriginSha256,
                    String propertyIdSha256,String propertyTimezone,LocalDate currentStartDate,LocalDate currentEndDate,
                    LocalDate priorStartDate,LocalDate priorEndDate,
                    @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_FORMAT,timezone="UTC") Instant declaredExportedAt,
                    @JsonFormat(shape=JsonFormat.Shape.STRING,pattern=TIME_FORMAT,timezone="UTC") Instant parsedAt,
                    SourceSelection sourceSelection,QualityDeclaration thresholding,QualityDeclaration sampling,
                    QualityDeclaration dataLossFromOtherRow,Long declaredProviderRowCount,String rawFileSha256,int rawFileBytes,
                    int returnedRows,int knownReferralPathRows,int knownReferralNoPathRows,int knownNonReferralRows,
                    int unrecognizedSourceRows,Coverage coverage,Boolean populationCoverageKnown,Boolean authorizesMetricPass){
        @Override public String toString(){return "Ga4AiReferralStoredSource[redacted]";}
    }
    /** Internal SQL join proof only; SQL independently verifies actor, original preview and request digest and composite FK. */
    record Confirmed(UUID importId,String previewHash,boolean confirmOwnerUpload,Instant previewCreatedAt,
                     Instant previewExpiresAt,Instant importedAt,Receipt receipt){
        @Override public String toString(){return "Ga4AiReferralStoredConfirmation[redacted]";}
    }
    static final class Verified{
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;
        private Verified(Context context,Snapshot snapshot,Receipt receipt){this.context=context;this.snapshot=snapshot;this.receipt=receipt;}
        Context context(){return context;}Snapshot snapshot(){return snapshot;}Receipt receipt(){return receipt;}
        boolean fresh(){return "FRESH".equals(snapshot.freshness());}
        @Override public String toString(){return "Ga4AiReferralVerifiedSource[redacted]";}
    }
    record Ref(String kind,int ordinal){
        Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>MAX_ROWS)throw invalid();}
    }
    enum Period { PRIOR, CURRENT }
    /** Exact positive witness projection; each sessions count belongs only to its reported row. */
    record EvidenceRow(int ordinal,LocalDate date,Period period,String sourceHost,String landingPathSha256,long reportedSessions){
        EvidenceRow{
            if(ordinal<1||ordinal>MAX_ROWS||date==null||period==null||sourceHost==null||!HOSTS.contains(sourceHost)||
                !hash(landingPathSha256)||reportedSessions<1||reportedSessions>MAX_INTEGER)throw invalid();
        }
        @Override public String toString(){return "Ga4AiReferralEvidenceRow[redacted]";}
    }
    record Outcome(String ruleId,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,
                   List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount){
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);}
        public boolean authorizesMetricPass(){return false;}
    }
    private record ReferralKey(LocalDate date,String sourceHost,String landingPathSha256){}

    /** Validate receipt, original confirmation TTL, exact scope and digests before evaluation, even when stale. */
    static Verified verify(Context c,Snapshot frozen,Confirmed proof){
        Snapshot expected=snapshot(c,proof);
        validateSnapshot(frozen);
        if(!expected.equals(frozen))throw invalid();
        return new Verified(c,frozen,proof.receipt());
    }
    /** Compute the exact selected source snapshot at frozen plan time, never from latest/history/current time. */
    static Snapshot snapshot(Context c,Confirmed p){
        if(c==null||p==null||p.receipt()==null)throw invalid();
        Receipt r=p.receipt();
        if(!c.selectedImportId().equals(p.importId())||!p.confirmOwnerUpload()||!hash(p.previewHash())||
            !timestamp(p.previewCreatedAt())||!timestamp(p.previewExpiresAt())||!timestamp(p.importedAt())||
            !p.previewCreatedAt().plusSeconds(900).equals(p.previewExpiresAt())||
            p.importedAt().isBefore(p.previewCreatedAt())||!p.importedAt().isBefore(p.previewExpiresAt())||
            p.importedAt().isAfter(c.plannedAt())||p.importId().equals(r.receiptId()))throw invalid();
        validateReceipt(c,r,p.previewCreatedAt());
        if(r.declaredExportedAt().isAfter(c.plannedAt())||r.currentEndExclusiveAt().isAfter(c.plannedAt()))throw invalid();
        String freshness=Duration.between(r.currentEndExclusiveAt(),c.plannedAt()).compareTo(Duration.ofDays(Math.min(c.maxAgeDays(),30)))<=0
            ?"FRESH":"STALE";
        Snapshot s=new Snapshot(SOURCE,p.importId(),c.configVersionId(),REVISION,r.normalizerRevision(),r.bindingRevision(),
            r.hostListRevision(),r.normalizedSha256(),r.declarationSha256(),p.importedAt(),r.currentEndExclusiveAt(),AGE_BASIS,
            freshness,r.sourceTrust(),r.receiptId(),r.expectedOriginSha256(),r.propertyIdSha256(),r.propertyTimezone(),
            r.currentStartDate(),r.currentEndDate(),r.priorStartDate(),r.priorEndDate(),r.declaredExportedAt(),r.parsedAt(),
            r.sourceSelection(),r.thresholding(),r.sampling(),r.dataLossFromOtherRow(),r.declaredProviderRowCount(),
            r.rawFileSha256(),r.rawFileBytes(),r.returnedRows(),r.knownReferralPathRows(),r.knownReferralNoPathRows(),
            r.knownNonReferralRows(),r.unrecognizedSourceRows(),r.coverage(),false,false);
        validateSnapshot(s);return s;
    }

    /** Structural and semantic validation even when reading the frozen projection before the receipt. */
    static void validateSnapshot(Snapshot s){
        if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||s.receiptId()==null||
            s.importId().equals(s.receiptId())||!REVISION.equals(s.sourceVersion())||!AGE_BASIS.equals(s.ageBasis())||
            !("FRESH".equals(s.freshness())||"STALE".equals(s.freshness()))||!timestamp(s.importedAt())||!timestamp(s.parsedAt())||
            s.parsedAt().isAfter(s.importedAt())||!Boolean.FALSE.equals(s.populationCoverageKnown())||!Boolean.FALSE.equals(s.authorizesMetricPass()))
            throw invalid();
        validateCommon(s.normalizerRevision(),s.bindingRevision(),s.hostListRevision(),s.sourceTrust(),s.coverage(),s.normalizedSha256(),
            s.declarationSha256(),s.expectedOriginSha256(),s.propertyIdSha256(),s.propertyTimezone(),s.priorStartDate(),s.priorEndDate(),
            s.currentStartDate(),s.currentEndDate(),s.observationAt(),s.declaredExportedAt(),s.parsedAt(),s.sourceSelection(),s.thresholding(),
            s.sampling(),s.dataLossFromOtherRow(),s.declaredProviderRowCount(),s.rawFileSha256(),s.rawFileBytes(),s.returnedRows(),
            s.knownReferralPathRows(),s.knownReferralNoPathRows(),s.knownNonReferralRows(),s.unrecognizedSourceRows());
    }
    private static void validateReceipt(Context c,Receipt r,Instant previewCreatedAt){
        if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
            !c.catalogVersionId().equals(r.catalogVersionId())||r.receiptId()==null||!sha256(c.expectedOrigin().getBytes(StandardCharsets.UTF_8)).equals(r.expectedOriginSha256())||
            !timestamp(r.parsedAt())||r.parsedAt().isAfter(previewCreatedAt)||r.populationCoverageKnown()||r.authorizesMetricPass()||
            !r.confirmSingleWebHostname()||!r.confirmSamePropertySessionScopeAndFilters()||!r.confirmLandingPathWithoutQueryAndNoSensitiveData()||
            !r.confirmExistingExportNoJoinedRows()||r.rows()==null||r.rows().size()!=r.returnedRows())throw invalid();
        validateCommon(r.normalizerRevision(),r.bindingRevision(),r.hostListRevision(),r.sourceTrust(),r.coverage(),r.normalizedSha256(),
            r.declarationSha256(),r.expectedOriginSha256(),r.propertyIdSha256(),r.propertyTimezone(),r.priorStartDate(),r.priorEndDate(),
            r.currentStartDate(),r.currentEndDate(),r.currentEndExclusiveAt(),r.declaredExportedAt(),r.parsedAt(),r.sourceSelection(),r.thresholding(),
            r.sampling(),r.dataLossFromOtherRow(),r.declaredProviderRowCount(),r.rawFileSha256(),r.rawFileBytes(),r.returnedRows(),
            r.knownReferralPathRows(),r.knownReferralNoPathRows(),r.knownNonReferralRows(),r.unrecognizedSourceRows());
        int[] counts=new int[Classification.values().length];
        Set<ReferralKey> distinct=new HashSet<>();
        for(int i=0;i<r.rows().size();i++){
            Row row=r.rows().get(i);
            if(row==null||row.ordinal()!=i+1||row.classification()==null||row.sessionsState()==null||row.date()==null||
                row.date().isBefore(r.priorStartDate())||row.date().isAfter(r.currentEndDate()))throw invalid();
            counts[row.classification().ordinal()]++;
            boolean known=row.classification()!=Classification.UNRECOGNIZED_SOURCE;
            if(known?(row.sourceHost()==null||!HOSTS.contains(row.sourceHost())):row.sourceHost()!=null)throw invalid();
            if(row.classification()==Classification.KNOWN_REFERRAL_PATH){
                if(row.landingKind()!=LandingKind.PATH||!hash(row.landingPathSha256())||
                    !distinct.add(new ReferralKey(row.date(),row.sourceHost(),row.landingPathSha256())))throw invalid();
                Long count=row.reportedSessions();
                if(!switch(row.sessionsState()){
                    case POSITIVE -> count!=null&&count>=1&&count<=MAX_INTEGER;
                    case EXPLICIT_ZERO -> Long.valueOf(0).equals(count);
                    case UNAVAILABLE -> count==null;
                    case NOT_RETAINED -> false;
                })throw invalid();
            }else{
                if(row.landingPathSha256()!=null||row.reportedSessions()!=null||row.sessionsState()!=SessionsState.NOT_RETAINED)throw invalid();
                if(row.classification()==Classification.KNOWN_REFERRAL_NO_PATH){
                    if(row.landingKind()==null||row.landingKind()==LandingKind.PATH)throw invalid();
                }else if(row.landingKind()!=null)throw invalid();
            }
        }
        if(counts[Classification.KNOWN_REFERRAL_PATH.ordinal()]!=r.knownReferralPathRows()||
            counts[Classification.KNOWN_REFERRAL_NO_PATH.ordinal()]!=r.knownReferralNoPathRows()||
            counts[Classification.KNOWN_NON_REFERRAL.ordinal()]!=r.knownNonReferralRows()||
            counts[Classification.UNRECOGNIZED_SOURCE.ordinal()]!=r.unrecognizedSourceRows()||
            !Ga4AiReferralCsvParser.declarationSha256(r).equals(r.declarationSha256())||
            !Ga4AiReferralCsvParser.normalizedSha256(r).equals(r.normalizedSha256()))throw invalid();
    }
    private static void validateCommon(String revision,String binding,String hosts,SourceTrust trust,Coverage coverage,
        String normalized,String declaration,String origin,String property,String zone,LocalDate priorStart,LocalDate priorEnd,
        LocalDate currentStart,LocalDate currentEnd,Instant observation,Instant exported,Instant parsed,SourceSelection selection,
        QualityDeclaration thresholding,QualityDeclaration sampling,QualityDeclaration loss,Long declared,String rawHash,
        int rawBytes,int rows,int path,int noPath,int nonReferral,int unrecognized){
        if(!REVISION.equals(revision)||!BINDING_REVISION.equals(binding)||!HOST_LIST_REVISION.equals(hosts)||
            trust!=SourceTrust.OWNER_UPLOADED_UNVERIFIED||coverage!=Coverage.OWNER_EXPORTED_ROWS_UNKNOWN||
            !hash(normalized)||!hash(declaration)||!hash(origin)||!hash(property)||!hash(rawHash)||rawBytes<1||rawBytes>MAX_FILE_BYTES||
            !count(rows)||!count(path)||!count(noPath)||!count(nonReferral)||!count(unrecognized)||rows!=path+noPath+nonReferral+unrecognized||
            selection==null||thresholding==null||sampling==null||loss==null||
            (declared!=null&&(declared<rows||declared>MAX_INTEGER||(selection==SourceSelection.OWNER_EXPORTED_ALL_AVAILABLE_ROWS&&declared!=rows)))||
            zone==null||zone.length()>128||!ZoneId.getAvailableZoneIds().contains(zone)||
            priorStart==null||priorEnd==null||currentStart==null||currentEnd==null||
            !timestamp(observation)||!timestamp(exported)||!timestamp(parsed)||exported.isAfter(parsed))throw invalid();
        try{
            if(priorStart.isBefore(MIN_DATE)||currentEnd.isAfter(MAX_DATE)||ChronoUnit.DAYS.between(priorStart,priorEnd)!=27||
                ChronoUnit.DAYS.between(currentStart,currentEnd)!=27||!priorEnd.plusDays(1).equals(currentStart))throw invalid();
            ZoneId tz=ZoneId.of(zone);
            if(ChronoUnit.DAYS.between(currentEnd,LocalDate.ofInstant(exported,tz))<3||
                !currentEnd.plusDays(1).atStartOfDay(tz).toInstant().equals(observation)||observation.isAfter(exported))throw invalid();
        }catch(DateTimeException|ArithmeticException e){throw invalid();}
    }
    private static boolean count(int n){return n>=0&&n<=MAX_ROWS;}
    private static boolean timestamp(Instant x){return x!=null&&!x.isBefore(EARLIEST)&&!x.isAfter(LATEST)&&x.getNano()%1000==0;}
    private static boolean hash(String x){return x!=null&&x.matches("[0-9a-f]{64}");}
    private static boolean positive(Row r){return r.classification()==Classification.KNOWN_REFERRAL_PATH&&r.sessionsState()==SessionsState.POSITIVE;}
    static Outcome evaluate(String ruleId,Verified source){
        if(!SUPPORTED_RULE.equals(ruleId))throw invalid();
        if(source==null||!source.fresh()){
            var missing=new TreeSet<>(MISSING);missing.add("FRESH_COMPATIBLE_IMPORT");
            return new Outcome(ruleId,"NO_DATA",false,List.of("SOURCE_MISSING_OR_STALE"),List.copyOf(missing),List.of(),0,0);
        }
        List<Row> matches=source.receipt().rows().stream().filter(Ga4AiReferralStoredEvaluator::positive).toList();
        if(matches.isEmpty())return new Outcome(ruleId,"NO_DATA",false,List.of("NO_RETAINED_POSITIVE_REPORTED_REFERRAL_ROW"),MISSING,List.of(),0,0);
        List<Ref> refs=matches.stream().limit(EVIDENCE_LIMIT).map(r->new Ref(KIND,r.ordinal())).toList();
        return new Outcome(ruleId,"PARTIAL",false,List.of("REPORTED_AI_HOST_REFERRAL_SESSION_ROW"),MISSING,refs,matches.size(),matches.size()-refs.size());
    }

    /** Only the first 100 qualifying original ordinals are evidence; no witness from omitted, zero or stale rows. */
    static EvidenceRow evidence(Verified source,int ordinal){
        if(source==null||!source.fresh()||ordinal<1||ordinal>MAX_ROWS)throw invalid();
        Receipt r=source.receipt();
        Row x=r.rows().stream().filter(Ga4AiReferralStoredEvaluator::positive).limit(EVIDENCE_LIMIT)
            .filter(row->row.ordinal()==ordinal).findFirst().orElseThrow(Ga4AiReferralStoredEvaluator::invalid);
        return new EvidenceRow(x.ordinal(),x.date(),x.date().isBefore(r.currentStartDate())?Period.PRIOR:Period.CURRENT,
            x.sourceHost(),x.landingPathSha256(),x.reportedSessions());
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored GA4 AI referral source");}
}
