package ru.adops.app;

import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
import static ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
import ru.adops.domain.scope.ScopeValidator;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/** S6i bounded positive observations over a single confirmed owner-declared joint receipt. No acquisition. */
final class GscJointStoredEvaluator {
    static final String SOURCE="GSC_QUERY_PAGE_DAY_CSV", DECLARATION_REVISION="gsc-joint-owner-declaration-v1",
        AGE_BASIS="OWNER_DECLARED_REPORT_END", CATALOG="2026-12-23-v1", KIND="QUERY_PAGE_DAY";
    static final Set<String> SUPPORTED=Set.of("N-05","F-08");
    private static final Set<String> ISO3=Arrays.stream(Locale.getISOCountries())
        .map(c->new Locale.Builder().setRegion(c).build().getISO3Country()).collect(Collectors.toUnmodifiableSet());
    private static final Map<String,List<String>> MISSING=Map.of(
        "N-05",List.of("FULL_QUERY_PAGE_COVERAGE","INTENT_REVIEW","SEMANTIC_CLUSTER_MAP_VALIDATION"),
        "F-08",List.of("FULL_QUERY_PAGE_COVERAGE","LANGUAGE_REVIEW","SITE_MIGRATION_HISTORY","TOPIC_INTENT_MAP"));
    record Mapping(String querySha256,String country,Device device,String expectedUrlSha256,List<String> allowedAlternativeUrlSha256){
        Mapping{
            policy(hash(querySha256)&&market(country,device)&&hash(expectedUrlSha256)&&allowedAlternativeUrlSha256!=null&&allowedAlternativeUrlSha256.size()<=4);
            var alternatives=new TreeSet<String>();
            for(String h:allowedAlternativeUrlSha256)policy(hash(h)&&!h.equals(expectedUrlSha256)&&alternatives.add(h));
            allowedAlternativeUrlSha256=List.copyOf(alternatives);
        }
    }
    record Pair(String querySha256,String country,Device device,String urlASha256,String urlBSha256){
        Pair{
            policy(hash(querySha256)&&market(country,device)&&hash(urlASha256)&&hash(urlBSha256)&&!urlASha256.equals(urlBSha256));
            if(urlASha256.compareTo(urlBSha256)>0){String tmp=urlASha256;urlASha256=urlBSha256;urlBSha256=tmp;}
        }
    }
    private static final Comparator<Mapping> MAPPING_ORDER=Comparator.comparing(Mapping::querySha256)
        .thenComparing(Mapping::country).thenComparing(x->x.device().name());
    private static final Comparator<Pair> PAIR_ORDER=Comparator.comparing(Pair::querySha256)
        .thenComparing(Pair::country).thenComparing(x->x.device().name()).thenComparing(Pair::urlASha256).thenComparing(Pair::urlBSha256);
    record Policy(String ruleId,List<Mapping> mappings,List<Pair> pairs){
        Policy{
            policy(ruleId!=null&&SUPPORTED.contains(ruleId));
            if("N-05".equals(ruleId)){
                policy(mappings!=null&&!mappings.isEmpty()&&mappings.size()<=20&&pairs==null);
                var ordered=new TreeSet<Mapping>(MAPPING_ORDER);
                for(Mapping m:mappings)policy(m!=null&&ordered.add(m));
                mappings=List.copyOf(ordered);
            }else{
                policy(mappings==null&&pairs!=null&&!pairs.isEmpty()&&pairs.size()<=10);
                var ordered=new TreeSet<Pair>(PAIR_ORDER);
                for(Pair p:pairs)policy(p!=null&&ordered.add(p));
                pairs=List.copyOf(ordered);
            }
        }
        @Override public String toString(){return "GscJointPolicy[redacted]";}
    }
    record Ref(String kind,int ordinal){
        Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>MAX_ROWS)throw invalid();}
    }
    sealed interface Group permits MismatchGroup,RepeatedGroup {}
    record MismatchGroup(String querySha256,String country,Device device,String expectedUrlSha256,
                         List<String> allowedAlternativeUrlSha256,String actualUrlSha256,List<Ref> refs) implements Group{
        MismatchGroup{allowedAlternativeUrlSha256=List.copyOf(allowedAlternativeUrlSha256);refs=List.copyOf(refs);}
    }
    record Week(int weekIndex,List<Ref> refs){Week{refs=List.copyOf(refs);}}
    record RepeatedGroup(String querySha256,String country,Device device,String urlASha256,String urlBSha256,List<Week> weeks) implements Group{
        RepeatedGroup{weeks=List.copyOf(weeks);}
    }
    record Outcome(String ruleId,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,
                   List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<Group> jointWitnessGroups){
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);jointWitnessGroups=List.copyOf(jointWitnessGroups);}
        public boolean authorizesMetricPass(){return false;}
    }
    /** Server-frozen selected identity, historical config, and elapsed-time freshness boundary. */
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedDomain,
                   Instant plannedAt,int maxAgeDays,UUID selectedImportId){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||selectedImportId==null||
                !CATALOG.equals(catalogVersionId)||!host(expectedDomain)||plannedAt==null||maxAgeDays<1||maxAgeDays>90)throw invalid();
        }
    }
    /** All joint-only source fields plus common stored source metadata. No admin/provider binding. */
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,
                    String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,
                    String sourceTrust,String propertySha256,String expectedDomain,String propertyKind,String searchType,String scope,
                    LocalDate startDate,LocalDate endDate,String country,String device,Boolean ownerDeclaredFinal,String sourceTimeZone,
                    String grain,String dataStateDeclared,Boolean confirmOnlyDeclaredFilters,String csvFormatRevision,
                    Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass){
        @Override public String toString(){return "GscJointSourceSnapshot[redacted]";}
    }
    /** Internal SQL join proof; not caller input, public DTO or separately persisted receipt. */
    record Confirmed(UUID importId,String previewHash,boolean confirmOwnerUpload,Instant previewCreatedAt,Instant importedAt,Receipt receipt){
        @Override public String toString(){return "GscJointConfirmation[redacted]";}
    }
    /** Only verify() can construct. Does not mean provider authentication or verified population. */
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;
        private Verified(Context context,Snapshot snapshot,Receipt receipt){this.context=context;this.snapshot=snapshot;this.receipt=receipt;}
        Context context(){return context;}
        Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;}
        boolean fresh(){return "FRESH".equals(snapshot.freshness());}
        @Override public String toString(){return "GscJointVerifiedSource[redacted]";}
    }

    /** Reject malformed/forged metadata even if stale or all rows would be non-witnesses. */
    static Verified verify(Context c,Snapshot snapshot,Confirmed confirmation){
        if(c==null||snapshot==null||confirmation==null||confirmation.receipt()==null)throw invalid();
        Receipt r=confirmation.receipt();
        if(!c.selectedImportId().equals(confirmation.importId())||!confirmation.confirmOwnerUpload()||
            !hash(confirmation.previewHash())||confirmation.previewCreatedAt()==null||confirmation.importedAt()==null||
            confirmation.importedAt().isBefore(confirmation.previewCreatedAt())||
            !confirmation.importedAt().isBefore(confirmation.previewCreatedAt().plusSeconds(900))||
            confirmation.importedAt().isAfter(c.plannedAt()))throw invalid();
        validateReceipt(c,r,confirmation.previewCreatedAt());
        if(!confirmation.previewHash().equals(r.normalizedSha256())||
            !GscQueryPageDayCsvParser.normalizedSha(r).equals(r.normalizedSha256()))throw invalid();
        Instant observation=r.observationAt();
        if(observation.isAfter(c.plannedAt())||observation.isAfter(confirmation.previewCreatedAt()))throw invalid();
        String freshness=Duration.between(observation,c.plannedAt()).compareTo(Duration.ofDays(c.maxAgeDays()))<=0?"FRESH":"STALE";
        Snapshot expected=new Snapshot(SOURCE,confirmation.importId(),c.configVersionId(),r.sourceVersion(),r.revision(),declarationSha(r),
            r.normalizedSha256(),confirmation.importedAt(),observation,AGE_BASIS,freshness,r.sourceTrust(),r.sitePropertySha256(),
            r.expectedDomain(),r.propertyKind().name(),r.searchType(),r.scope(),r.dateStart(),r.dateEnd(),r.country(),r.device().name(),
            true,r.sourceTimeZone(),r.grain(),r.dataStateDeclared(),true,r.csvFormatRevision(),false,false,false);
        if(!expected.equals(snapshot))throw invalid();
        return new Verified(c,snapshot,r);
    }

    private record RowKey(LocalDate date,String query,String url){}
    private static void validateReceipt(Context c,Receipt r,Instant recorded){
        if(!REVISION.equals(r.revision())||!SOURCE_VERSION.equals(r.sourceVersion())||!SOURCE_TRUST.equals(r.sourceTrust())||
            !c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
            !c.catalogVersionId().equals(r.catalogVersionId())||!c.expectedDomain().equals(r.expectedDomain())||
            r.propertyKind()==null||!hash(r.sitePropertySha256())||!hash(r.rawFileSha256())||!hash(r.normalizedSha256())||
            r.propertyKind()==PropertyKind.DOMAIN&&!sha("sc-domain:"+r.expectedDomain()).equals(r.sitePropertySha256())||
            !PACIFIC.getId().equals(r.sourceTimeZone())||!"WEB".equals(r.searchType())||!"OVERALL".equals(r.scope())||
            !"FINAL".equals(r.dataStateDeclared())||!market(r.country(),r.device())||!GRAIN.equals(r.grain())||!r.confirmOnlyDeclaredFilters()||
            !CSV_FORMAT_REVISION.equals(r.csvFormatRevision())||r.reportedCtrConsistencyVerified()||!COVERAGE.equals(r.coverage())||
            r.populationCoverageKnown()||r.authorizesMetricPass()||r.rawFileBytes()<62||r.rawFileBytes()>MAX_FILE_BYTES||
            r.rowCount()<0||r.rowCount()>MAX_ROWS||r.retainedRowCount()!=r.rowCount()||r.rows().size()!=r.rowCount())throw invalid();
        LocalDate today=LocalDate.ofInstant(recorded,PACIFIC);
        if(!date(r.dateStart())||!date(r.dateEnd())||ChronoUnit.DAYS.between(r.dateStart(),r.dateEnd())!=55||
            !r.dateEnd().isBefore(today)||r.dateStart().isBefore(today.minusMonths(16)))throw invalid();
        var seen=new HashSet<RowKey>();int ordinal=0;
        for(Row row:r.rows()){
            if(row==null||row.ordinal()!=++ordinal||!date(row.date())||row.date().isBefore(r.dateStart())||row.date().isAfter(r.dateEnd())||
                !hash(row.querySha256())||!hash(row.urlSha256())||!r.country().equals(row.country())||r.device()!=row.device()||
                !seen.add(new RowKey(row.date(),row.querySha256(),row.urlSha256())))throw invalid();
            int prev=-1;var zero=EnumSet.noneOf(Metric.class);
            for(Metric metric:row.zeroEncoded()){
                if(metric==null||metric.ordinal()<=prev||!zero.add(metric))throw invalid();
                prev=metric.ordinal();
            }
            if(!positiveCount(row.clicks())||!positiveCount(row.impressions())||
                !positiveDecimal(row.ctr(),BigDecimal.ZERO,BigDecimal.ONE)||!positiveDecimal(row.position(),BigDecimal.ONE,BigDecimal.valueOf(1_000_000))||
                row.clicks()!=null&&zero.contains(Metric.CLICKS)||row.impressions()!=null&&zero.contains(Metric.IMPRESSIONS)||
                row.ctr()!=null&&zero.contains(Metric.CTR)||row.position()!=null&&zero.contains(Metric.POSITION))throw invalid();
            Long clicks=row.clicks(),impressions=row.impressions();
            if(zero.contains(Metric.CLICKS))clicks=0L;
            if(zero.contains(Metric.IMPRESSIONS))impressions=0L;
            if(clicks!=null&&impressions!=null&&clicks>impressions||
                row.ctr()!=null&&(Long.valueOf(0).equals(clicks)||Long.valueOf(0).equals(impressions)))throw invalid();
        }
    }
    private static boolean positiveCount(Long n){return n==null||n>0&&n<=MAX_INTEGER;}
    private static boolean positiveDecimal(BigDecimal n,BigDecimal low,BigDecimal high){
        return n==null||n.signum()>0&&n.compareTo(low)>=0&&n.compareTo(high)<=0&&n.scale()<=8;
    }
    private static boolean date(LocalDate d){return d!=null&&d.getYear()>=1&&d.getYear()<=9999;}
    private static boolean host(String raw){try{return raw!=null&&raw.equals(ScopeValidator.canonicalClaimHost(raw));}catch(RuntimeException e){return false;}}
    private static boolean market(String country,Device device){return country!=null&&ISO3.contains(country)&&device!=null;}
    private static boolean hash(String h){return h!=null&&h.matches("[0-9a-f]{64}");}

    /** Exact canonical declaration digest; normalized receipt digest separately binds all original rows/raw hash. */
    static String declarationSha(Receipt r){
        MessageDigest d=digest();
        for(Object value:new Object[]{DECLARATION_REVISION,r.workspaceId(),r.projectId(),r.configVersionId(),r.catalogVersionId(),
            r.expectedDomain(),r.propertyKind(),r.sitePropertySha256(),r.dateStart(),r.dateEnd(),r.sourceTimeZone(),r.searchType(),r.scope(),
            r.dataStateDeclared(),r.country(),r.device(),r.grain(),r.confirmOnlyDeclaredFilters(),r.csvFormatRevision(),r.reportedCtrConsistencyVerified()}){
            if(value==null)throw invalid();
            byte[] data=value.toString().getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(data.length).array());d.update(data);
        }
        return HexFormat.of().formatHex(d.digest());
    }

    /** Canonical policy set for selected IDs; enforce known selected receipt's market even when stale. */
    static List<Policy> canonicalPolicies(Collection<String> selected,List<Policy> input,Verified source){
        policy(selected!=null&&input!=null&&input.size()<=2);
        var ordered=new TreeMap<String,Policy>();
        for(Policy p:input){
            policy(p!=null&&selected.contains(p.ruleId())&&ordered.putIfAbsent(p.ruleId(),p)==null);
            requireMarket(p,source);
        }
        return List.copyOf(ordered.values());
    }
    private static void requireMarket(Policy p,Verified source){
        if(source==null)return;
        Receipt r=source.receipt();
        if(p.mappings()!=null)for(Mapping m:p.mappings())policy(r.country().equals(m.country())&&r.device()==m.device());
        if(p.pairs()!=null)for(Pair pair:p.pairs())policy(r.country().equals(pair.country())&&r.device()==pair.device());
    }

    static Outcome evaluate(String ruleId,Policy policy,Verified source){
        if(ruleId==null||!SUPPORTED.contains(ruleId))throw invalid();
        if(policy==null)return noData(ruleId,"JOINT_POLICY_REQUIRED");
        GscJointStoredEvaluator.policy(ruleId.equals(policy.ruleId()));requireMarket(policy,source);
        if(source==null||!source.fresh())return noData(ruleId,"FRESH_COMPATIBLE_JOINT_REQUIRED");
        Receipt r=source.receipt();
        Set<String> inventory=r.rows().stream().map(Row::urlSha256).collect(Collectors.toUnmodifiableSet());
        List<Group> groups=new ArrayList<>();boolean inventoryAvailable=false;
        if("N-05".equals(ruleId)){
            Comparator<Row> order=Comparator.comparing(Row::date).thenComparing(Row::urlSha256).thenComparingInt(Row::ordinal);
            for(Mapping m:policy.mappings()){
                if(!inventory.contains(m.expectedUrlSha256())||!inventory.containsAll(m.allowedAlternativeUrlSha256()))continue;
                inventoryAvailable=true;
                var first=r.rows().stream().filter(x->matches(x,m.querySha256(),m.country(),m.device())&&
                    !m.expectedUrlSha256().equals(x.urlSha256())&&!m.allowedAlternativeUrlSha256().contains(x.urlSha256())).min(order);
                first.ifPresent(x->groups.add(new MismatchGroup(m.querySha256(),m.country(),m.device(),m.expectedUrlSha256(),
                    m.allowedAlternativeUrlSha256(),x.urlSha256(),List.of(ref(x)))));
            }
        }else{
            Comparator<Row> order=Comparator.comparing(Row::date).thenComparingInt(Row::ordinal);
            for(Pair p:policy.pairs()){
                if(!inventory.contains(p.urlASha256())||!inventory.contains(p.urlBSha256()))continue;
                inventoryAvailable=true;
                List<Week> weeks=new ArrayList<>(3);
                for(int index=0;index<8&&weeks.size()<3;index++){
                    LocalDate start=r.dateStart().plusDays(7L*index),end=start.plusDays(6);
                    var candidates=r.rows().stream().filter(x->matches(x,p.querySha256(),p.country(),p.device())&&
                        !x.date().isBefore(start)&&!x.date().isAfter(end)).toList();
                    var a=candidates.stream().filter(x->p.urlASha256().equals(x.urlSha256())).min(order);
                    var b=candidates.stream().filter(x->p.urlBSha256().equals(x.urlSha256())).min(order);
                    if(a.isPresent()&&b.isPresent())weeks.add(new Week(index,List.of(ref(a.get()),ref(b.get()))));
                }
                if(weeks.size()==3)groups.add(new RepeatedGroup(p.querySha256(),p.country(),p.device(),p.urlASha256(),p.urlBSha256(),weeks));
            }
        }
        if(!inventoryAvailable)return noData(ruleId,"JOINT_POLICY_INVENTORY_UNAVAILABLE");
        if(groups.isEmpty())return noData(ruleId,"NO_RETAINED_JOINT_WITNESS");
        var refs=new TreeSet<>(Comparator.comparingInt(Ref::ordinal));
        for(Group group:groups){
            if(group instanceof MismatchGroup m)refs.addAll(m.refs());
            else for(Week week:((RepeatedGroup)group).weeks())refs.addAll(week.refs());
        }
        int max="N-05".equals(ruleId)?20:60;
        if(refs.size()>max||groups.size()>("N-05".equals(ruleId)?20:10))throw invalid();
        String reason="N-05".equals(ruleId)?"RETAINED_QUERY_PAGE_PLAN_MISMATCH_CANDIDATE":"RETAINED_QUERY_MULTI_PAGE_REPEATED_VISIBILITY_CANDIDATE";
        return new Outcome(ruleId,"PARTIAL",false,List.of(reason),MISSING.get(ruleId),List.copyOf(refs),refs.size(),0,groups);
    }
    private static boolean matches(Row row,String query,String country,Device device){
        return row.impressions()!=null&&row.impressions()>0&&query.equals(row.querySha256())&&country.equals(row.country())&&device==row.device();
    }
    private static Ref ref(Row row){return new Ref(KIND,row.ordinal());}
    private static Outcome noData(String id,String reason){
        var missing=new TreeSet<>(MISSING.get(id));if("FRESH_COMPATIBLE_JOINT_REQUIRED".equals(reason))missing.add("FRESH_COMPATIBLE_IMPORT");
        return new Outcome(id,"NO_DATA",false,List.of(reason),List.copyOf(missing),List.of(),0,0,List.of());
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static String sha(String value){return HexFormat.of().formatHex(digest().digest(value.getBytes(StandardCharsets.UTF_8)));}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored joint GSC source");}
    private static void policy(boolean valid){if(!valid)throw new IllegalArgumentException("Invalid joint GSC policy");}
}
