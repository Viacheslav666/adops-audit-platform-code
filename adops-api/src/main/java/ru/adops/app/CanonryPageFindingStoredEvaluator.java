package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.canonry.CanonryConnector;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Function;

/** V13 only: bounded retained provider-labelled structural review candidates, never acquisition or a site verdict. */
final class CanonryPageFindingStoredEvaluator {
    static final String SOURCE="CANONRY", KIND="CANONRY_RETAINED_PAGE_FINDING",
        SOURCE_MISSING="CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED", NO_WITNESS="NO_ELIGIBLE_RETAINED_CANONRY_PAGE_FINDING";
    static final Set<String> SUPPORTED=Set.of("M-76","F-12","N-43");
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final String EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final Map<String,String> POSITIVE=Map.of("M-76","CANONRY_RETAINED_AGENT_EXPOSURE_STRUCTURAL_FINDING",
        "F-12","CANONRY_RETAINED_AUTHORSHIP_TRUST_MARKUP_FINDING","N-43","CANONRY_RETAINED_DIRECT_ANSWER_HEURISTIC_FINDING");
    private static final Map<String,List<String>> MISSING=Map.of(
        "M-76",List.of("OWNER_APPROVED_ACTION_REGISTRY","PAGE_LEVEL_DECLARATION_REVIEW","VERIFIED_INTERFACE_BEHAVIOR","VERIFIED_INTERFACE_DESTINATION"),
        "F-12",List.of("BUSINESS_PRIMARY_DOCUMENTS","EDITORIAL_APPLICABILITY_REVIEW","VERIFIED_AUTHOR_IDENTITY_CREDENTIALS","VERIFIED_MEDIA_FACTS","VERIFIED_TRUST_PAGE_CONTENT"),
        "N-43",List.of("EDITORIAL_REVIEW","EXACT_CONTENT_FRAGMENT_CONTEXT","SEMANTIC_ANSWER_VALIDATION","VERIFIED_QUERY_INTENT"));
    private static final Map<String,Integer> PAIR_CAP=Map.of("M-76",9,"F-12",12,"N-43",3),REF_CAP=Map.of("M-76",12,"F-12",16,"N-43",4);
    record Label(String ruleId,String factorId,String code,FindingType findingType,Disposition disposition){}
    private static Label label(String rule,String code,FindingType type){
        return new Label(rule,code.substring(0,code.indexOf('.')),code,type,type==FindingType.MISSING?Disposition.ACTIONABLE:Disposition.INFORMATIONAL);
    }
    private static final Map<String,Label> LABELS;
    static{
        var labels=List.of(label("M-76","agent-skill-exposure.schema-action.partial",FindingType.INFO),
            label("M-76","agent-skill-exposure.forms.partial",FindingType.INFO),label("M-76","agent-skill-exposure.forms.weak",FindingType.MISSING),
            label("F-12","eeat-signals.author.missing",FindingType.MISSING),label("F-12","eeat-signals.author.no-credentials",FindingType.INFO),
            label("F-12","eeat-signals.author-meta.missing",FindingType.MISSING),label("F-12","eeat-signals.trust-links.missing",FindingType.MISSING),
            label("N-43","content-extractability.direct-answer.none",FindingType.INFO));
        var index=new HashMap<String,Label>();for(var l:labels)index.put(l.code(),l);LABELS=Map.copyOf(index);
    }
    private CanonryPageFindingStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,UUID importId,Instant planAt,int maxAgeDays,String expectedDomain){
        Context{if(workspaceId==null||projectId==null||configVersionId==null||importId==null||planAt==null||planAt.getNano()%1000!=0||
            maxAgeDays<1||maxAgeDays>90||expectedDomain==null||expectedDomain.isBlank())throw invalid();}
        Instant threshold(){return planAt.minusSeconds(maxAgeDays*86400L);}
        Instant findingThreshold(){return planAt.minusSeconds(Math.min(30,maxAgeDays)*86400L);}
    }
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,
                    Instant importedAt,Instant observationAt,String ageBasis,String freshness){}
    record Proof(UUID connectorId,String providerProjectId,String providerProjectName,String providerRunId,String expectedDomain,String bindingSha256,String requestSha256,
                 Instant createdAt,Instant startedAt,Instant recordedAt,Instant finishedAt,int attempt){
        @Override public String toString(){return "CanonryStoredProof[redacted]";}
    }
    record Verified(Context context,Snapshot snapshot,Receipt receipt,Proof proof){
        Verified{CanonryPageFindingStoredReceiptDecoder.validate(context,snapshot,receipt,proof);validateLabels(receipt);}
        @Override public String toString(){return "VerifiedCanonryPageFinding[redacted]";}
    }
    record Ref(String kind,int ordinal){
        Ref{if(!"ISSUE".equals(kind)&&!"PAGE".equals(kind)||ordinal<1||ordinal>("ISSUE".equals(kind)?125:500))throw invalid();}
    }
    private static final Comparator<Ref> REF_ORDER=Comparator.comparing(Ref::kind).thenComparingInt(Ref::ordinal);
    record Group(int issueOrdinal,int exampleOrdinal,int pageOrdinal,String factorId,String code,String findingType,String disposition,String observedAt){
        Group{
            if(issueOrdinal<1||issueOrdinal>125||exampleOrdinal<1||exampleOrdinal>3||pageOrdinal<1||pageOrdinal>500)throw invalid();
            var label=LABELS.get(code);if(label==null||!label.factorId().equals(factorId)||!label.findingType().name().equals(findingType)||!label.disposition().name().equals(disposition))throw invalid();
            rawTime(observedAt);
        }
        List<Ref> refs(){return List.of(new Ref("ISSUE",issueOrdinal),new Ref("PAGE",pageOrdinal));}
    }
    record PublicGroup(String kind,int issueOrdinal,int exampleOrdinal,int pageOrdinal,UUID issueEvidenceId,UUID pageEvidenceId,
                       String factorId,String code,String findingType,String disposition,String observedAt){}
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<Group> groups){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);groups=List.copyOf(groups);
            var union=new TreeSet<>(REF_ORDER);for(var g:groups)union.addAll(g.refs());
            if(!Set.of("PARTIAL","NO_DATA").contains(verdict)||groups.size()>12||!groups.equals(groups.stream().distinct().sorted(Comparator.comparingInt(Group::issueOrdinal).thenComparingInt(Group::exampleOrdinal).thenComparingInt(Group::pageOrdinal)).toList())||
                !evidence.equals(List.copyOf(union))||evidence.size()>16||matchedEvidenceCount!=evidence.size()||omittedEvidenceCount!=0||
                reasonCodes.size()!=1||("PARTIAL".equals(verdict)?groups.isEmpty():!groups.isEmpty()))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static boolean supportedEngine(Receipt r){return r.crawl()!=null&&"2.0".equals(r.crawl().schemaVersion())&&"8.2.0".equals(r.crawl().engineVersion());}
    static void validateLabels(Receipt r){
        if(!supportedEngine(r))return;
        for(var i:r.issues()){
            if(i.source()!=IssueSource.PAGE_FINDING)continue;var l=LABELS.get(i.code());if(l==null)continue;
            if(!i.stableIdentity()||i.severity()!=null||!l.factorId().equals(i.factorId())||i.findingType()!=l.findingType()||i.disposition()!=l.disposition()||
                !stableId(l).equals(i.idSha256())||i.examplesTruncated()!=(i.affectedPages()>i.exampleUrlSha256().size()))throw invalid();
        }
    }
    static String stableId(Label l){return sha256("page-issue:"+sha256("[\"page-finding-v1\",\""+l.factorId()+"\",\""+l.code()+"\",\""+l.findingType().name().toLowerCase(Locale.ROOT)+"\"]"));}
    static String stableId(String code){var l=LABELS.get(code);if(l==null)throw invalid();return stableId(l);}
    static Outcome evaluate(String ruleId,Verified source){
        if(ruleId==null||!SUPPORTED.contains(ruleId))throw invalid();
        if(source==null)return noData(ruleId,SOURCE_MISSING,"FRESH_COMPATIBLE_CANONRY_FINDINGS");
        var r=source.receipt();var c=r.issueCoverage();
        if(!"FRESH".equals(source.snapshot().freshness())||!supportedEngine(r)||!r.score().historicalDomainVerified()||!r.crawl().hasCrawlData()||
            !r.crawl().detailsAvailable()||c==null||!Set.of(IssueState.AVAILABLE,IssueState.PARTIAL).contains(c.state())||
            !Set.of(EvidenceState.AVAILABLE,EvidenceState.PARTIAL).contains(c.pageFindings())||!nonemptySha(c.attemptIdSha256())||c.observedAt()==null||
            c.auditedPages()<1||c.pagesWithFindingEvidence()<1||!Set.of(CoverageState.COMPLETE_RETAINED,CoverageState.PARTIAL_LIMIT).contains(r.issueListCoverage().state())||
            c.observedAt().isBefore(source.context().findingThreshold()))return noData(ruleId,SOURCE_MISSING,"FRESH_COMPATIBLE_CANONRY_FINDINGS");
        var pageIndex=new HashMap<String,List<Integer>>();
        for(int p=0;p<r.pages().size();p++)pageIndex.computeIfAbsent(r.pages().get(p).urlSha256(),k->new ArrayList<>()).add(p+1);
        var groups=new ArrayList<Group>();
        for(int j=0;j<r.issues().size();j++){
            var i=r.issues().get(j);var label=LABELS.get(i.code());
            if(i.source()!=IssueSource.PAGE_FINDING||label==null||!ruleId.equals(label.ruleId())||i.affectedPages()<1)continue;
            var examples=i.exampleUrlSha256();
            for(int e=0;e<examples.size();e++){
                String hash=examples.get(e);var matches=pageIndex.get(hash);
                if(matches==null||matches.size()!=1||Collections.frequency(examples,hash)!=1)continue;
                int ordinal=matches.getFirst();var p=r.pages().get(ordinal-1);
                if(p.sameDomain()&&"html".equals(p.fetchState())&&Integer.valueOf(200).equals(p.httpStatus())&&"success".equals(p.auditState()))
                    groups.add(new Group(j+1,e+1,ordinal,label.factorId(),label.code(),label.findingType().name(),label.disposition().name(),c.observedAt().toString()));
            }
        }
        if(groups.isEmpty())return noData(ruleId,NO_WITNESS,"RETAINED_SCOPED_PAGE_FINDING");
        var refs=new TreeSet<>(REF_ORDER);for(var g:groups)refs.addAll(g.refs());
        if(groups.size()>PAIR_CAP.get(ruleId)||refs.size()>REF_CAP.get(ruleId))throw invalid();
        return new Outcome("PARTIAL",List.of(POSITIVE.get(ruleId)),MISSING.get(ruleId),List.copyOf(refs),refs.size(),0,groups);
    }
    private static Outcome noData(String id,String reason,String missing){
        var m=new TreeSet<>(MISSING.get(id));m.add(missing);return new Outcome("NO_DATA",List.of(reason),List.copyOf(m),List.of(),0,0,List.of());
    }
    static List<PublicGroup> projectGroups(Outcome outcome,Function<Ref,UUID> resolver){
        var ids=new HashMap<Ref,UUID>();var seen=new HashSet<UUID>();
        for(var ref:outcome.evidence()){UUID id=resolver.apply(ref);if(id==null||!seen.add(id))throw invalid();ids.put(ref,id);}
        var out=new ArrayList<PublicGroup>();
        for(var g:outcome.groups())out.add(new PublicGroup(KIND,g.issueOrdinal(),g.exampleOrdinal(),g.pageOrdinal(),ids.get(new Ref("ISSUE",g.issueOrdinal())),ids.get(new Ref("PAGE",g.pageOrdinal())),g.factorId(),g.code(),g.findingType(),g.disposition(),g.observedAt()));
        return List.copyOf(out);
    }
    static List<PublicGroup> parsePublicGroups(JsonNode raw,String ruleId){
        try{
            if(!SUPPORTED.contains(ruleId)||raw==null||!raw.isArray()||raw.size()>PAIR_CAP.get(ruleId))throw invalid();
            var result=new ArrayList<PublicGroup>();var refs=new HashMap<Ref,UUID>();var usedIds=new HashMap<UUID,Ref>();Group last=null;
            for(var item:raw){
                if(!item.isObject()||item.size()!=11)throw invalid();
                var g=JSON.treeToValue(item,PublicGroup.class);
                if(!KIND.equals(g.kind())||g.issueEvidenceId()==null||g.pageEvidenceId()==null||g.issueEvidenceId().equals(g.pageEvidenceId())||!JSON.valueToTree(g).equals(item))throw invalid();
                var row=new Group(g.issueOrdinal(),g.exampleOrdinal(),g.pageOrdinal(),g.factorId(),g.code(),g.findingType(),g.disposition(),g.observedAt());
                if(!ruleId.equals(LABELS.get(row.code()).ruleId())||last!=null&&Comparator.comparingInt(Group::issueOrdinal).thenComparingInt(Group::exampleOrdinal).thenComparingInt(Group::pageOrdinal).compare(last,row)>=0)throw invalid();
                last=row;bind(refs,usedIds,new Ref("ISSUE",g.issueOrdinal()),g.issueEvidenceId());bind(refs,usedIds,new Ref("PAGE",g.pageOrdinal()),g.pageEvidenceId());result.add(g);
            }
            if(refs.size()>REF_CAP.get(ruleId))throw invalid();return List.copyOf(result);
        }catch(Exception e){throw invalid();}
    }
    private static void bind(Map<Ref,UUID> refs,Map<UUID,Ref> ids,Ref ref,UUID id){
        UUID old=refs.putIfAbsent(ref,id);Ref prev=ids.putIfAbsent(id,ref);if(old!=null&&!old.equals(id)||prev!=null&&!prev.equals(ref))throw invalid();
    }
    static Instant rawTime(String s){
        try{if(s==null||!s.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{3}|\\.\\d{6}|\\.\\d{9})?Z"))throw invalid();var at=Instant.parse(s);if(!at.toString().equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}
    }
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!EMPTY_SHA.equals(s);}
    private static String sha256(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw invalid();}}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
