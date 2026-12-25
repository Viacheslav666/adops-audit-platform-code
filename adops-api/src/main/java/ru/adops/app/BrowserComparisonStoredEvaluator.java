package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParser.*;
import java.time.*;
import java.util.*;
import java.util.function.IntFunction;

/** Offline-only positive owner-declared witnesses, never browser acquisition or a site verdict. */
final class BrowserComparisonStoredEvaluator {
    static final String SOURCE=BrowserComparisonReportParser.SOURCE_KIND,KIND="BROWSER_PROFILE",SOURCE_VERSION="owner-upload-v1",
        AGE_BASIS="OWNER_DECLARED_BROWSER_CAPTURE_END",SOURCE_MISSING="BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE",
        NO_WITNESS="NO_ELIGIBLE_RETAINED_BROWSER_WITNESS";
    static final Set<String> SUPPORTED=Set.of("M-18","M-19","M-25");
    static final Set<String> SUPPORTED_V12=Set.of("M-18","M-19","M-23","M-25");
    static final String M18_REASON="OWNER_DECLARED_MOBILE_HORIZONTAL_OVERFLOW_CANDIDATE",
        M19_REASON="OWNER_DECLARED_DESKTOP_MOBILE_MEASURED_SIGNAL_MISMATCH",M25_REASON="OWNER_DECLARED_JS_TOGGLE_MAIN_TEXT_EMPTY_NONEMPTY",
        M23_REASON="OWNER_DECLARED_EQUAL_MAIN_TEXT_FINGERPRINT_CANDIDATE";
    private static final Map<String,List<String>> MISSING=Map.of(
        "M-18",List.of("MANUAL_MOBILE_USABILITY","PRIMARY_CONTROL_VISIBILITY","TEMPLATE_DEVICE_INVENTORY","VERIFIED_BROWSER_CAPTURE"),
        "M-19",List.of("CRITICAL_CONTENT_SEMANTIC_REVIEW","FULL_RENDERED_DOM_AND_LINKS","ROBOTS_SCHEMA_PARITY","TEMPLATE_DEVICE_INVENTORY","VERIFIED_BROWSER_CAPTURE","VERIFIED_RELEASE_CONTEXT"),
        "M-23",List.of("CANONICAL_INTENT_REVIEW","COMPLETE_TEMPLATE_LANGUAGE_INVENTORY","NEAR_DUPLICATE_SIMILARITY","VERIFIED_BROWSER_CAPTURE","VERIFIED_CONTENT_EXTRACTION","VERIFIED_RELEASE_CONTEXT"),
        "M-25",List.of("GSC_URL_INSPECTION","IMPORTANT_FACTS_REVIEW","SOURCE_HTML_COMPARISON","TEMPLATE_URL_INVENTORY","VERIFIED_BROWSER_CAPTURE","VERIFIED_RELEASE_CONTEXT"));
    private static final Map<String,String> POSITIVE=Map.of("M-18",M18_REASON,"M-19",M19_REASON,"M-25",M25_REASON,"M-23",M23_REASON);
    private static final ObjectMapper JSON=new ObjectMapper();
    private BrowserComparisonStoredEvaluator(){}

    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOriginSha256){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!BrowserComparisonReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||!nonemptySha(expectedOriginSha256))throw invalid();
            try{BrowserComparisonReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    /** Public source snapshot only: the summary has no groups or raw material. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,JsonNode receipt){
        Snapshot{if(receipt==null)throw invalid();receipt=receipt.deepCopy();}
        @Override public JsonNode receipt(){return receipt.deepCopy();}
        @Override public String toString(){return "BrowserComparisonStoredSource[importId="+importId+",freshness="+freshness+",receipt=<redacted>]";}
    }
    /** Hidden SQL-authoritative proof metadata. Actor and idempotency key aren't returned. */
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "BrowserComparisonImportProof[redacted]";}
    }
    record Verified(Context context,Snapshot snapshot,Receipt receipt,Proof proof){
        Verified{
            try{
                if(context==null||snapshot==null||receipt==null||proof==null)throw invalid();
                Receipt checked=BrowserComparisonReportParser.decodeReceipt(JSON.valueToTree(receipt));
                if(!checked.equals(receipt))throw invalid();
                BrowserComparisonStoredReceiptDecoder.validateSnapshot(snapshot);
                if(!SOURCE.equals(snapshot.source())||!context.workspaceId().equals(receipt.workspaceId())||!context.projectId().equals(receipt.projectId())||
                    !context.configVersionId().equals(receipt.configVersionId())||!context.catalogVersionId().equals(receipt.catalogVersionId())||!context.importId().equals(snapshot.importId())||
                    !context.expectedOriginSha256().equals(receipt.expectedOriginSha256())||!snapshot.configVersionId().equals(receipt.configVersionId())||
                    !snapshot.normalizedSha256().equals(receipt.normalizedSha256())||!snapshot.observationAt().equals(receipt.capturedEndAt())||
                    !BrowserComparisonReportParser.summary(receipt).equals(snapshot.receipt())||!receipt.receiptId().equals(proof.previewId())||
                    snapshot.importId().equals(proof.previewId())||!snapshot.importedAt().equals(proof.importCreatedAt())||
                    !sha(proof.previewHash())||!sha(proof.requestSha256()))throw invalid();
                Instant start=time(receipt.capturedStartAt()),end=time(receipt.capturedEndAt()),parsed=time(receipt.parsedAt()),
                    preview=time(proof.previewCreatedAt()),expiry=time(proof.previewExpiresAt()),imported=time(proof.importCreatedAt());
                if(start.isAfter(end)||end.isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                    imported.isAfter(context.planAt())||!expiry.equals(preview.plusSeconds(900))||
                    !(end.isBefore(context.threshold())?"STALE":"FRESH").equals(snapshot.freshness()))throw invalid();
            }catch(RuntimeException e){throw invalid();}
        }
        @Override public String toString(){return "VerifiedBrowserComparison[redacted]";}
    }
    record Ref(String kind,int ordinal){
        Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>200)throw invalid();}
    }
    sealed interface WitnessGroup permits MobileOverflow,DesktopMobileSignalMismatch,JsToggleMainTextGap,CrossPageMainTextEqual{
        int groupOrdinal();List<Integer> ordinals();
    }
    record MobileOverflow(int groupOrdinal,int profileOrdinal,int clientWidthCssPx,int scrollWidthCssPx,int deltaCssPx) implements WitnessGroup{
        MobileOverflow{
            if(groupOrdinal<1||groupOrdinal>50||(profileOrdinal!=2&&profileOrdinal!=3)||clientWidthCssPx<1||clientWidthCssPx>10000000||scrollWidthCssPx<1||scrollWidthCssPx>10000000||
                deltaCssPx<2||deltaCssPx>9999999||(long)scrollWidthCssPx-clientWidthCssPx!=deltaCssPx)throw invalid();
        }
        public List<Integer> ordinals(){return List.of(flat(groupOrdinal,profileOrdinal));}
    }
    record DesktopMobileSignalMismatch(int groupOrdinal,int desktopProfileOrdinal,int mobileProfileOrdinal,List<String> differingFields) implements WitnessGroup{
        DesktopMobileSignalMismatch{
            if(groupOrdinal<1||groupOrdinal>50||desktopProfileOrdinal!=1||(mobileProfileOrdinal!=2&&mobileProfileOrdinal!=3)||
                differingFields==null||differingFields.isEmpty()||!Set.of("CANONICAL","H1_COUNT","MAIN_TEXT","TITLE").containsAll(differingFields)||
                !differingFields.equals(differingFields.stream().distinct().sorted().toList()))throw invalid();
            differingFields=List.copyOf(differingFields);
        }
        public List<Integer> ordinals(){return List.of(flat(groupOrdinal,desktopProfileOrdinal),flat(groupOrdinal,mobileProfileOrdinal));}
    }
    record JsToggleMainTextGap(int groupOrdinal,int jsOffProfileOrdinal,int jsOnProfileOrdinal) implements WitnessGroup{
        JsToggleMainTextGap{if(groupOrdinal<1||groupOrdinal>50||jsOffProfileOrdinal!=4||jsOnProfileOrdinal!=1)throw invalid();}
        public List<Integer> ordinals(){return List.of(flat(groupOrdinal,jsOnProfileOrdinal),flat(groupOrdinal,jsOffProfileOrdinal));}
    }
    record CrossPageMainTextEqual(int leftGroupOrdinal,int rightGroupOrdinal,int leftProfileOrdinal,int rightProfileOrdinal,int codePointCount) implements WitnessGroup{
        CrossPageMainTextEqual{if(leftGroupOrdinal<1||rightGroupOrdinal>50||leftGroupOrdinal>=rightGroupOrdinal||leftProfileOrdinal!=1||rightProfileOrdinal!=1||codePointCount<1||codePointCount>1000000)throw invalid();}
        public int groupOrdinal(){return leftGroupOrdinal;}
        public List<Integer> ordinals(){return List.of(flat(leftGroupOrdinal,1),flat(rightGroupOrdinal,1));}
    }
    /** New-only public groups resolve transactional evidence UUIDs; never project internal ref lists. */
    sealed interface PublicGroup permits MobileOverflowView,DesktopMobileSignalMismatchView,JsToggleMainTextGapView,CrossPageMainTextEqualView{}
    record MobileOverflowView(String kind,int groupOrdinal,int profileOrdinal,UUID evidenceId,int clientWidthCssPx,int scrollWidthCssPx,int deltaCssPx) implements PublicGroup{}
    record DesktopMobileSignalMismatchView(String kind,int groupOrdinal,int desktopProfileOrdinal,int mobileProfileOrdinal,UUID desktopEvidenceId,UUID mobileEvidenceId,List<String> differingFields) implements PublicGroup{
        DesktopMobileSignalMismatchView{differingFields=List.copyOf(differingFields);}
    }
    record JsToggleMainTextGapView(String kind,int groupOrdinal,int jsOffProfileOrdinal,int jsOnProfileOrdinal,UUID jsOffEvidenceId,UUID jsOnEvidenceId) implements PublicGroup{}
    record CrossPageMainTextEqualView(String kind,int leftGroupOrdinal,int rightGroupOrdinal,int leftProfileOrdinal,int rightProfileOrdinal,UUID leftEvidenceId,UUID rightEvidenceId,int codePointCount) implements PublicGroup{}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record BrowserProfile(int groupOrdinal,String pageUrlSha256,String mainSelectorSha256,boolean pairDesktopMobile360Eligible,
                          boolean pairDesktopMobile390Eligible,boolean pairDesktopJsToggleEligible,Profile profile){}
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,
                   int omittedEvidenceCount,List<WitnessGroup> groups){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);groups=List.copyOf(groups);
            if(!Set.of("PARTIAL","NO_DATA").contains(verdict)||reasonCodes.size()!=1||evidence.size()>100||groups.size()>100||
                !evidence.equals(evidence.stream().distinct().sorted(Comparator.comparingInt(Ref::ordinal)).toList())||
                matchedEvidenceCount<evidence.size()||matchedEvidenceCount>150||omittedEvidenceCount!=matchedEvidenceCount-evidence.size()||
                ("PARTIAL".equals(verdict)?evidence.isEmpty()||groups.isEmpty():!evidence.isEmpty()||!groups.isEmpty()||matchedEvidenceCount!=0))throw invalid();
            var referenced=new TreeSet<Integer>();for(var g:groups)referenced.addAll(g.ordinals());
            if(!referenced.equals(new TreeSet<>(evidence.stream().map(Ref::ordinal).toList())))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static int flat(int groupOrdinal,int profileOrdinal){
        if(groupOrdinal<1||groupOrdinal>50||profileOrdinal<1||profileOrdinal>4)throw invalid();return (groupOrdinal-1)*4+profileOrdinal;
    }
    static BrowserProfile evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>200)throw invalid();
        int group=(ordinal-1)/4+1,profile=(ordinal-1)%4+1;
        if(group>source.receipt().groups().size())throw invalid();
        var g=source.receipt().groups().get(group-1);var p=g.profiles().get(profile-1);
        if(g.groupOrdinal()!=group||p.profileOrdinal()!=profile||!fresh(source,p))throw invalid();
        return new BrowserProfile(group,g.pageUrlSha256(),g.mainSelectorSha256(),g.pairDesktopMobile360Eligible(),g.pairDesktopMobile390Eligible(),g.pairDesktopJsToggleEligible(),p);
    }
    static List<PublicGroup> projectGroups(Outcome outcome,IntFunction<UUID> evidenceIdResolver){
        if(outcome==null||evidenceIdResolver==null)throw invalid();
        var ids=new HashMap<Integer,UUID>();var seen=new HashSet<UUID>();
        for(var ref:outcome.evidence()){UUID id=evidenceIdResolver.apply(ref.ordinal());if(id==null||!seen.add(id))throw invalid();ids.put(ref.ordinal(),id);}
        var projected=new ArrayList<PublicGroup>();
        for(var group:outcome.groups())switch(group){
            case MobileOverflow g -> projected.add(new MobileOverflowView("MOBILE_OVERFLOW",g.groupOrdinal(),g.profileOrdinal(),
                bound(ids,flat(g.groupOrdinal(),g.profileOrdinal())),g.clientWidthCssPx(),g.scrollWidthCssPx(),g.deltaCssPx()));
            case DesktopMobileSignalMismatch g -> projected.add(new DesktopMobileSignalMismatchView("DESKTOP_MOBILE_SIGNAL_MISMATCH",g.groupOrdinal(),g.desktopProfileOrdinal(),g.mobileProfileOrdinal(),
                bound(ids,flat(g.groupOrdinal(),g.desktopProfileOrdinal())),bound(ids,flat(g.groupOrdinal(),g.mobileProfileOrdinal())),g.differingFields()));
            case JsToggleMainTextGap g -> projected.add(new JsToggleMainTextGapView("JS_TOGGLE_MAIN_TEXT_GAP",g.groupOrdinal(),g.jsOffProfileOrdinal(),g.jsOnProfileOrdinal(),
                bound(ids,flat(g.groupOrdinal(),g.jsOffProfileOrdinal())),bound(ids,flat(g.groupOrdinal(),g.jsOnProfileOrdinal()))));
            case CrossPageMainTextEqual g -> projected.add(new CrossPageMainTextEqualView("CROSS_PAGE_MAIN_TEXT_EQUAL",g.leftGroupOrdinal(),g.rightGroupOrdinal(),g.leftProfileOrdinal(),g.rightProfileOrdinal(),bound(ids,flat(g.leftGroupOrdinal(),1)),bound(ids,flat(g.rightGroupOrdinal(),1)),g.codePointCount()));
        }
        return List.copyOf(projected);
    }

    /** Strict read-side public group decode; repository still compares the complete expected typed prefix. */
    static List<PublicGroup> parsePublicGroups(JsonNode raw){
        try{
            if(raw==null||!raw.isArray()||raw.size()>100)throw invalid();
            var out=new ArrayList<PublicGroup>();
            for(var item:raw){
                if(!item.isObject()||!item.hasNonNull("kind")||!item.get("kind").isTextual())throw invalid();
                PublicGroup view=switch(item.get("kind").textValue()){
                    case "MOBILE_OVERFLOW" -> {
                        var g=JSON.treeToValue(item,MobileOverflowView.class);
                        new MobileOverflow(g.groupOrdinal(),g.profileOrdinal(),g.clientWidthCssPx(),g.scrollWidthCssPx(),g.deltaCssPx());
                        if(g.evidenceId()==null)throw invalid();yield g;
                    }
                    case "DESKTOP_MOBILE_SIGNAL_MISMATCH" -> {
                        var g=JSON.treeToValue(item,DesktopMobileSignalMismatchView.class);
                        new DesktopMobileSignalMismatch(g.groupOrdinal(),g.desktopProfileOrdinal(),g.mobileProfileOrdinal(),g.differingFields());
                        if(g.desktopEvidenceId()==null||g.mobileEvidenceId()==null||g.desktopEvidenceId().equals(g.mobileEvidenceId()))throw invalid();yield g;
                    }
                    case "JS_TOGGLE_MAIN_TEXT_GAP" -> {
                        var g=JSON.treeToValue(item,JsToggleMainTextGapView.class);
                        new JsToggleMainTextGap(g.groupOrdinal(),g.jsOffProfileOrdinal(),g.jsOnProfileOrdinal());
                        if(g.jsOffEvidenceId()==null||g.jsOnEvidenceId()==null||g.jsOffEvidenceId().equals(g.jsOnEvidenceId()))throw invalid();yield g;
                    }
                    case "CROSS_PAGE_MAIN_TEXT_EQUAL" -> {
                        var g=JSON.treeToValue(item,CrossPageMainTextEqualView.class);
                        new CrossPageMainTextEqual(g.leftGroupOrdinal(),g.rightGroupOrdinal(),g.leftProfileOrdinal(),g.rightProfileOrdinal(),g.codePointCount());
                        if(g.leftEvidenceId()==null||g.rightEvidenceId()==null||g.leftEvidenceId().equals(g.rightEvidenceId()))throw invalid();yield g;
                    }
                    default -> throw invalid();
                };
                if(!JSON.valueToTree(view).equals(item))throw invalid();out.add(view);
            }
            return List.copyOf(out);
        }catch(Exception e){throw invalid();}
    }
    private static UUID bound(Map<Integer,UUID> ids,int ordinal){UUID value=ids.get(ordinal);if(value==null)throw invalid();return value;}
    static Outcome evaluate(String ruleId,Verified source){
        if(ruleId==null||!SUPPORTED.contains(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(ruleId,SOURCE_MISSING,"FRESH_COMPATIBLE_BROWSER_REPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        var all=new ArrayList<WitnessGroup>();
        for(var g:source.receipt().groups()){
            var desktop=g.profiles().get(0);var mobile360=g.profiles().get(1);var mobile390=g.profiles().get(2);var off=g.profiles().get(3);
            switch(ruleId){
                case "M-18" -> {overflow(source,g,mobile360,all);overflow(source,g,mobile390,all);}
                case "M-19" -> {mismatch(source,g,desktop,mobile360,g.pairDesktopMobile360Eligible(),all);mismatch(source,g,desktop,mobile390,g.pairDesktopMobile390Eligible(),all);}
                case "M-25" -> {
                    if(g.pairDesktopJsToggleEligible()&&fresh(source,off)&&fresh(source,desktop)&&
                        "MEASURED_EMPTY".equals(off.mainText().state())&&"MEASURED_NONEMPTY".equals(desktop.mainText().state()))
                        all.add(new JsToggleMainTextGap(g.groupOrdinal(),4,1));
                }
                default -> throw invalid();
            }
        }
        if(all.isEmpty())return noData(ruleId,NO_WITNESS,"FRESH_COMPATIBLE_POSITIVE_OBSERVATION");
        return retain(ruleId,all);
    }
    /** Recorded V12 only; historical V11 accepts exactly its original three rules. */
    static Outcome evaluateV12(String ruleId,Verified source){
        if(ruleId==null||!SUPPORTED_V12.contains(ruleId))throw invalid();
        if(source!=null){BrowserComparisonStoredReceiptDecoder.validateSnapshotV12(source.snapshot());if(!nonemptySha(source.context().expectedOriginSha256()))throw invalid();}
        if(!"M-23".equals(ruleId))return evaluate(ruleId,source);
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(ruleId,SOURCE_MISSING,"FRESH_COMPATIBLE_BROWSER_REPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        var all=crossPageGroups(source);
        if(all.isEmpty())return noData(ruleId,NO_WITNESS,"FRESH_COMPATIBLE_POSITIVE_OBSERVATION");
        var refs=new TreeSet<Integer>();for(var g:all)refs.addAll(g.ordinals());
        if(all.size()>49||refs.size()<2||refs.size()>50)throw invalid();
        return new Outcome("PARTIAL",List.of(M23_REASON),MISSING.get(ruleId),refs.stream().map(x->new Ref(KIND,x)).toList(),refs.size(),0,all);
    }
    private record Fingerprint(String selector,String userAgent,String mainTextSha256,int codePointCount){}
    private record Candidate(int groupOrdinal,Instant capturedAt){}
    private static List<WitnessGroup> crossPageGroups(Verified source){
        var r=source.receipt();
        if(r.browserVersion()==null||r.releaseSha256()==null||r.locale()==null||r.region()==null||r.contextSha256()==null)return List.of();
        var classes=new HashMap<Fingerprint,List<Candidate>>();
        // Eligibility is evaluated before adjacency: stale/noneligible rows never bridge or break a class.
        for(var g:r.groups()){
            var p=g.profiles().getFirst();var t=p.mainText();
            if(p.profileOrdinal()!=1||!"DESKTOP_JS_ON".equals(p.profile())||!fresh(source,p)||!Boolean.TRUE.equals(p.finalMatchesTarget())||!Integer.valueOf(200).equals(p.httpStatus())||
                !nonemptySha(g.mainSelectorSha256())||!nonemptySha(g.pageUrlSha256())||!nonemptySha(p.userAgentSha256())||t==null||!"MEASURED_NONEMPTY".equals(t.state()))continue;
            if(t.codePointCount()==null||t.codePointCount()<1||t.codePointCount()>1000000||!nonemptySha(t.sha256()))throw invalid();
            var key=new Fingerprint(g.mainSelectorSha256(),p.userAgentSha256(),t.sha256(),t.codePointCount());
            classes.computeIfAbsent(key,k->new ArrayList<>()).add(new Candidate(g.groupOrdinal(),time(p.capturedAt())));
        }
        var out=new ArrayList<CrossPageMainTextEqual>();
        for(var entry:classes.entrySet()){
            var rows=entry.getValue();rows.sort(Comparator.comparing(Candidate::capturedAt).thenComparingInt(Candidate::groupOrdinal));
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1);var b=rows.get(i);
                if(Duration.between(a.capturedAt(),b.capturedAt()).compareTo(Duration.ofSeconds(600))<=0)
                    out.add(new CrossPageMainTextEqual(Math.min(a.groupOrdinal(),b.groupOrdinal()),Math.max(a.groupOrdinal(),b.groupOrdinal()),1,1,entry.getKey().codePointCount()));
            }
        }
        out.sort(Comparator.comparingInt(CrossPageMainTextEqual::leftGroupOrdinal).thenComparingInt(CrossPageMainTextEqual::rightGroupOrdinal));
        return List.copyOf(out);
    }
    /** All matches counted; retain whole ordered prefix, stop rather than skip on first union overflow. */
    private static Outcome retain(String ruleId,List<WitnessGroup> all){
        var matched=new TreeSet<Integer>();for(var g:all)matched.addAll(g.ordinals());
        if(matched.size()>("M-19".equals(ruleId)?150:100))throw invalid();
        var retained=new TreeSet<Integer>();var groups=new ArrayList<WitnessGroup>();
        for(var g:all){var next=new TreeSet<>(retained);next.addAll(g.ordinals());if(next.size()>100)break;retained=next;groups.add(g);}
        if(groups.isEmpty())throw invalid();
        return new Outcome("PARTIAL",List.of(POSITIVE.get(ruleId)),MISSING.get(ruleId),retained.stream().map(x->new Ref(KIND,x)).toList(),matched.size(),matched.size()-retained.size(),groups);
    }
    private static Outcome noData(String id,String reason,String missing){
        var list=new TreeSet<>(MISSING.get(id));list.add(missing);return new Outcome("NO_DATA",List.of(reason),List.copyOf(list),List.of(),0,0,List.of());
    }
    private static boolean fresh(Verified source,Profile p){
        if(!"CAPTURED".equals(p.state()))return false;Instant at=time(p.capturedAt());
        if(at.isAfter(source.context().planAt()))throw invalid();return !at.isBefore(source.context().threshold());
    }
    private static void overflow(Verified source,Group g,Profile p,List<WitnessGroup> out){
        if(fresh(source,p)&&p.documentClientWidthCssPx()!=null&&p.documentScrollWidthCssPx()!=null){
            int client=p.documentClientWidthCssPx(),scroll=p.documentScrollWidthCssPx();if(scroll-client>=2)
                out.add(new MobileOverflow(g.groupOrdinal(),p.profileOrdinal(),client,scroll,scroll-client));
        }
    }
    private static void mismatch(Verified source,Group g,Profile desktop,Profile mobile,boolean eligible,List<WitnessGroup> out){
        if(!eligible||!fresh(source,desktop)||!fresh(source,mobile))return;
        var fields=new ArrayList<String>();
        if(canonicalDiff(desktop.canonical(),mobile.canonical()))fields.add("CANONICAL");
        if(desktop.h1Count()!=null&&mobile.h1Count()!=null&&!desktop.h1Count().equals(mobile.h1Count()))fields.add("H1_COUNT");
        if(textDiff(desktop.mainText(),mobile.mainText()))fields.add("MAIN_TEXT");
        if(textDiff(desktop.title(),mobile.title()))fields.add("TITLE");
        if(!fields.isEmpty())out.add(new DesktopMobileSignalMismatch(g.groupOrdinal(),desktop.profileOrdinal(),mobile.profileOrdinal(),fields));
    }
    private static boolean textDiff(TextMeasurement a,TextMeasurement b){
        return a!=null&&b!=null&&Set.of("MEASURED_EMPTY","MEASURED_NONEMPTY").contains(a.state())&&Set.of("MEASURED_EMPTY","MEASURED_NONEMPTY").contains(b.state())&&!a.sha256().equals(b.sha256());
    }
    private static boolean canonicalDiff(CanonicalMeasurement a,CanonicalMeasurement b){
        if(a==null||b==null)return false;
        boolean sa="SINGLE".equals(a.state()),sb="SINGLE".equals(b.state());
        return sa&&sb&&!a.hrefSha256().equals(b.hrefSha256())||sa&&"ABSENT".equals(b.state())||sb&&"ABSENT".equals(a.state());
    }
    static Instant time(String value){
        try{Instant t=Instant.parse(value);if(!BrowserComparisonReportParser.timestamp(t).equals(value))throw invalid();return t;}catch(RuntimeException e){throw invalid();}
    }
    static boolean sha(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String value){return sha(value)&&!BrowserComparisonReportParser.EMPTY_SHA.equals(value);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
