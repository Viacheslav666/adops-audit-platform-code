package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import ru.adops.app.connector.serp.SerpAdvancedReportParser.*;
import java.time.*;
import java.util.*;
import java.util.function.IntFunction;

/** V14 retained feature witnesses; V15 adds direct reported organic observations, no acquisition or verified ranking claim. */
final class SerpAdvancedStoredEvaluator {
    static final String SOURCE=SerpAdvancedReportParser.SOURCE_KIND,KIND="SERP_ROW",AGE_BASIS="OWNER_DECLARED_SERP_OBSERVATION",
        SOURCE_MISSING="SERP_SOURCE_MISSING_OR_STALE",NO_WITNESS="NO_ELIGIBLE_RETAINED_SERP_FEATURE";
    static final Set<String> SUPPORTED=Set.of("N-44","N-45","N-46");
    static final Set<String> SUPPORTED_V15=Set.of("N-44","N-45","N-46","S-12");
    static final String S12_REASON="RETAINED_DECLARED_ORGANIC_POSITION",S12_FRESH="FRESH_COMPATIBLE_SERP_REQUIRED",
        S12_CORRECTED="SERP_QUERY_CORRECTION_REPORTED",S12_NO_POSITION="NO_RETAINED_PROJECT_ORGANIC_POSITION";
    private static final List<String> S12_MISSING=List.of("COMPETITOR_SET_AND_RANK_HISTORY","FIXED_CORE_AND_COMPARABLE_DEPTH","INDEPENDENT_QUERY_MARKET_VERIFICATION","MONITORING_CADENCE");
    static final String N44_REASON="SERP_RETAINED_FEATURED_SNIPPET_WITH_SOURCE",N45_REASON="SERP_RETAINED_PEOPLE_ALSO_ASK_QUESTION",N46_REASON="SERP_RETAINED_AI_OVERVIEW_REFERENCE";
    private static final Map<String,String> POSITIVE=Map.of("N-44",N44_REASON,"N-45",N45_REASON,"N-46",N46_REASON);
    private static final Map<String,String> NO_FEATURE=Map.of("N-44","RETAINED_FEATURED_SNIPPET_SOURCE","N-45","RETAINED_PAA_QUESTION","N-46","RETAINED_AI_OVERVIEW_REFERENCE");
    private static final Map<String,List<String>> MISSING=Map.of(
        "N-44",List.of("REPRESENTATIVE_SERP_COVERAGE","VERIFIED_OWNER_VISIBILITY","VERIFIED_QUERY_MARKET_CONTEXT","VERIFIED_SERP_SOURCE_IDENTITY"),
        "N-45",List.of("EDITORIAL_REVIEW","REPRESENTATIVE_SERP_COVERAGE","VERIFIED_QUERY_MARKET_CONTEXT","VERIFIED_QUESTION_AND_ANSWER_CONTENT"),
        "N-46",List.of("REPRESENTATIVE_SERP_COVERAGE","VERIFIED_AI_OVERVIEW_CONTENT","VERIFIED_OWNER_VISIBILITY","VERIFIED_QUERY_MARKET_CONTEXT","VERIFIED_REFERENCE_ATTRIBUTION"));
    private static final ObjectMapper JSON=new ObjectMapper();
    private SerpAdvancedStoredEvaluator(){}
    record Context(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,UUID importId,
                   Instant planAt,int maxAgeDays,String expectedOriginSha256,String declaredProjectHostSha256){
        Context{
            if(workspaceId==null||projectId==null||configVersionId==null||importId==null||!SerpAdvancedReportParser.CATALOG.equals(catalogVersionId)||
                planAt==null||maxAgeDays<1||maxAgeDays>90||!nonemptySha(expectedOriginSha256)||!nonemptySha(declaredProjectHostSha256))throw invalid();
            try{SerpAdvancedReportParser.timestamp(planAt);}catch(RuntimeException e){throw invalid();}
        }
        Instant threshold(){return planAt.minusSeconds(Math.min(maxAgeDays,30)*86400L);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Snapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,
                    String normalizedSha256,String importedAt,String observationAt,String ageBasis,String freshness,String sourceTrust,
                    String declaredProjectHostSha256,JsonNode receipt){
        Snapshot{if(receipt==null)throw invalid();receipt=receipt.deepCopy();}
        @Override public JsonNode receipt(){return receipt.deepCopy();}
        @Override public String toString(){return "SerpStoredSource[importId="+importId+",freshness="+freshness+",receipt=<redacted>]";}
    }
    record Proof(UUID previewId,String previewCreatedAt,String previewExpiresAt,String previewHash,String importCreatedAt,String requestSha256){
        @Override public String toString(){return "SerpStoredProof[redacted]";}
    }
    static final class Verified {
        private final Context context;private final Snapshot snapshot;private final Receipt receipt;private final Proof proof;private final List<SerpRow> rows;
        Verified(Context c,Snapshot s,Receipt r,Proof p){
            SerpAdvancedStoredReceiptDecoder.validate(c,s,r,p);context=c;snapshot=s;receipt=r;proof=p;rows=index(r);
        }
        Context context(){return context;} Snapshot snapshot(){return snapshot;} Receipt receipt(){return receipt;} Proof proof(){return proof;} List<SerpRow> rows(){return rows;}
        @Override public String toString(){return "VerifiedSerpStored[redacted]";}
    }
    record Ref(String kind,int ordinal){Ref{if(!KIND.equals(kind)||ordinal<1||ordinal>50000)throw invalid();}}
    sealed interface SerpRow permits BlockRow,QuestionRow,ReferenceRow {int flatOrdinal();int itemOrdinal();}
    sealed interface DetailsSummary permits PaaSummary,AioSummary{}
    record PaaSummary(String questionsState,int retainedQuestions,int otherChildCount) implements DetailsSummary{
        PaaSummary{listCount(questionsState,retainedQuestions,otherChildCount,30);}
    }
    record AioSummary(boolean asynchronous,String markdownState,String elementsState,int retainedElements,int otherElementCount,
                      String referencesState,int retainedTopReferences,int otherReferenceCount) implements DetailsSummary{
        AioSummary{textState(markdownState);listCount(elementsState,retainedElements,otherElementCount,30);listCount(referencesState,retainedTopReferences,otherReferenceCount,50);}
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Block(String type,int rankGroup,int rankAbsolute,int page,String position,Url url,DetailsSummary detailsSummary){
        Block{
            if(!Set.of("ORGANIC","FEATURED_SNIPPET","PEOPLE_ALSO_ASK","AI_OVERVIEW").contains(type)||rankGroup<1||rankGroup>1000||rankAbsolute<1||rankAbsolute>1000||page<1||page>100||!Set.of("LEFT","RIGHT").contains(position))throw invalid();
            switch(type){
                case "ORGANIC","FEATURED_SNIPPET"->{checkUrl(url);if(detailsSummary!=null)throw invalid();}
                case "PEOPLE_ALSO_ASK"->{if(url!=null||!(detailsSummary instanceof PaaSummary))throw invalid();}
                case "AI_OVERVIEW"->{if(url!=null||!(detailsSummary instanceof AioSummary))throw invalid();}
                default->throw invalid();
            }
        }
    }
    record BlockRow(String rowKind,int flatOrdinal,int itemOrdinal,Block block) implements SerpRow{
        BlockRow{row("BLOCK",rowKind,flatOrdinal,itemOrdinal);if(block==null)throw invalid();}
    }
    record QuestionRow(String rowKind,int flatOrdinal,int itemOrdinal,Question question) implements SerpRow{
        QuestionRow{
            row("QUESTION",rowKind,flatOrdinal,itemOrdinal);
            if(question==null||question.questionOrdinal()<1||question.questionOrdinal()>30||!nonemptySha(question.questionSha256()))throw invalid();
            int total=listCount(question.expandedState(),question.answers().size(),question.otherExpandedCount(),20),previous=0;
            for(var a:question.answers()){
                if(a.answerOrdinal()<=previous||a.answerOrdinal()>total)throw invalid();previous=a.answerOrdinal();checkUrl(a.url());textState(a.textState());
            }
        }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ReferenceRow(String rowKind,int flatOrdinal,int itemOrdinal,String referenceLocation,Integer elementOrdinal,String elementTextState,Reference reference) implements SerpRow{
        ReferenceRow{
            row("REFERENCE",rowKind,flatOrdinal,itemOrdinal);location(referenceLocation,elementOrdinal);
            if("TOP_LEVEL".equals(referenceLocation)){if(elementTextState!=null)throw invalid();}else textState(elementTextState);
            if(reference==null||reference.referenceOrdinal()<1||reference.referenceOrdinal()>50)throw invalid();checkUrl(reference.url());
        }
    }
    private static List<SerpRow> index(Receipt r){
        var rows=new ArrayList<SerpRow>();
        for(var item:r.items()){
            DetailsSummary summary=null;
            if(item.details() instanceof PaaDetails p)summary=new PaaSummary(p.questionsState(),p.questions().size(),p.otherChildCount());
            else if(item.details() instanceof AioDetails a)summary=new AioSummary(a.asynchronous(),a.markdownState(),a.elementsState(),a.elements().size(),a.otherElementCount(),a.referencesState(),a.references().size(),a.otherReferenceCount());
            rows.add(new BlockRow("BLOCK",rows.size()+1,item.itemOrdinal(),new Block(item.type(),item.rankGroup(),item.rankAbsolute(),item.page(),item.position(),item.url(),summary)));
            if(item.details() instanceof PaaDetails p){
                for(var q:p.questions())rows.add(new QuestionRow("QUESTION",rows.size()+1,item.itemOrdinal(),q));
            }else if(item.details() instanceof AioDetails a){
                for(var ref:a.references())rows.add(new ReferenceRow("REFERENCE",rows.size()+1,item.itemOrdinal(),"TOP_LEVEL",null,null,ref));
                for(var e:a.elements())for(var ref:e.references())rows.add(new ReferenceRow("REFERENCE",rows.size()+1,item.itemOrdinal(),"DIRECT_ELEMENT",e.elementOrdinal(),e.textState(),ref));
            }
        }
        if(rows.size()>50000)throw invalid();return List.copyOf(rows);
    }
    static SerpRow evidence(Verified source,int ordinal){
        if(source==null||ordinal<1||ordinal>source.rows().size()||!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        var row=source.rows().get(ordinal-1);if(row.flatOrdinal()!=ordinal)throw invalid();return row;
    }
    /** Parse exact public row shape; repository compares with the independently verified dense row. */
    static SerpRow parseRow(JsonNode raw){
        try{
            if(raw==null||!raw.isObject())throw invalid();String kind=str(raw,"rowKind");
            SerpRow row=switch(kind){
                case "BLOCK"->{
                    var n=raw.get("block");String type=str(n,"type");var url=n.get("url");var d=n.get("detailsSummary");DetailsSummary summary=null;
                    if(!d.isNull())summary=switch(type){case "PEOPLE_ALSO_ASK"->JSON.treeToValue(d,PaaSummary.class);case "AI_OVERVIEW"->JSON.treeToValue(d,AioSummary.class);default->throw invalid();};
                    yield new BlockRow(kind,intValue(raw,"flatOrdinal"),intValue(raw,"itemOrdinal"),new Block(type,intValue(n,"rankGroup"),intValue(n,"rankAbsolute"),intValue(n,"page"),str(n,"position"),url.isNull()?null:JSON.treeToValue(url,Url.class),summary));
                }
                case "QUESTION"->JSON.treeToValue(raw,QuestionRow.class);
                case "REFERENCE"->JSON.treeToValue(raw,ReferenceRow.class);
                default->throw invalid();
            };
            if(!JSON.valueToTree(row).equals(raw))throw invalid();return row;
        }catch(Exception e){throw invalid();}
    }
    sealed interface WitnessGroup permits FeaturedGroup,QuestionGroup,ReferenceGroup {int itemOrdinal();List<Integer> ordinals();}
    record FeaturedGroup(int itemOrdinal,int blockOrdinal,String observedAt,boolean declaredProjectHostHashMatch) implements WitnessGroup{
        FeaturedGroup{item(itemOrdinal);flat(blockOrdinal);seconds(observedAt);}
        public List<Integer> ordinals(){return List.of(blockOrdinal);}
    }
    record QuestionGroup(int itemOrdinal,int questionOrdinal,int blockOrdinal,int questionFlatOrdinal,String observedAt,int retainedAnswerCount,int usableAnswerCount,int declaredProjectHostMatchedAnswerCount) implements WitnessGroup{
        QuestionGroup{item(itemOrdinal);if(questionOrdinal<1||questionOrdinal>30)throw invalid();pair(blockOrdinal,questionFlatOrdinal);seconds(observedAt);answerCounts(retainedAnswerCount,usableAnswerCount,declaredProjectHostMatchedAnswerCount);}
        public List<Integer> ordinals(){return List.of(blockOrdinal,questionFlatOrdinal);}
    }
    record ReferenceGroup(int itemOrdinal,String referenceLocation,Integer elementOrdinal,int referenceOrdinal,int blockOrdinal,int referenceFlatOrdinal,String observedAt,boolean declaredProjectHostHashMatch) implements WitnessGroup{
        ReferenceGroup{item(itemOrdinal);location(referenceLocation,elementOrdinal);if(referenceOrdinal<1||referenceOrdinal>50)throw invalid();pair(blockOrdinal,referenceFlatOrdinal);seconds(observedAt);}
        public List<Integer> ordinals(){return List.of(blockOrdinal,referenceFlatOrdinal);}
    }
    sealed interface PublicGroup permits FeaturedView,QuestionView,ReferenceView {}
    record FeaturedView(String kind,int itemOrdinal,UUID blockEvidenceId,String observedAt,boolean declaredProjectHostHashMatch) implements PublicGroup{}
    record QuestionView(String kind,int itemOrdinal,int questionOrdinal,UUID blockEvidenceId,UUID questionEvidenceId,String observedAt,int retainedAnswerCount,int usableAnswerCount,int declaredProjectHostMatchedAnswerCount) implements PublicGroup{}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ReferenceView(String kind,int itemOrdinal,String referenceLocation,Integer elementOrdinal,int referenceOrdinal,UUID blockEvidenceId,UUID referenceEvidenceId,String observedAt,boolean declaredProjectHostHashMatch) implements PublicGroup{}
    record Outcome(String verdict,List<String> reasonCodes,List<String> missingSources,List<Ref> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<WitnessGroup> groups){
        Outcome{
            reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);groups=List.copyOf(groups);
            var union=new TreeSet<Integer>();for(var g:groups)union.addAll(g.ordinals());
            boolean direct=reasonCodes.equals(List.of(S12_REASON));
            if(direct){
                if(!"PARTIAL".equals(verdict)||!groups.isEmpty()||evidence.isEmpty()||evidence.size()>100||
                    !missingSources.equals(S12_MISSING)||matchedEvidenceCount!=evidence.size()||omittedEvidenceCount!=0||
                    !evidence.equals(evidence.stream().distinct().sorted(Comparator.comparingInt(Ref::ordinal)).toList()))throw invalid();
            }else if(!Set.of("PARTIAL","NO_DATA").contains(verdict)||groups.size()>100||evidence.size()>100||
                !evidence.equals(union.stream().map(x->new Ref(KIND,x)).toList())||matchedEvidenceCount<evidence.size()||matchedEvidenceCount>50000||
                omittedEvidenceCount!=matchedEvidenceCount-evidence.size()||reasonCodes.size()!=1||
                ("PARTIAL".equals(verdict)?groups.isEmpty():!groups.isEmpty()||matchedEvidenceCount!=0))throw invalid();
        }
        String status(){return "COMPLETED";}boolean complete(){return false;}boolean authorizesMetricPass(){return false;}
    }
    static Outcome evaluate(String ruleId,Verified source){
        if(ruleId==null||!SUPPORTED.contains(ruleId))throw invalid();
        if(source==null||"STALE".equals(source.snapshot().freshness()))return noData(ruleId,SOURCE_MISSING,"FRESH_COMPATIBLE_SERP_REPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        var groups=new ArrayList<WitnessGroup>();String observed=source.receipt().observedAt(),host=source.context().declaredProjectHostSha256();BlockRow parent=null;
        for(var row:source.rows()){
            switch(row){
                case BlockRow b->{
                    parent=b;
                    if("N-44".equals(ruleId)&&"FEATURED_SNIPPET".equals(b.block().type())&&usable(b.block().url()))groups.add(new FeaturedGroup(b.itemOrdinal(),b.flatOrdinal(),observed,host.equals(b.block().url().hostSha256())));
                }
                case QuestionRow q->{
                    if(parent==null||parent.itemOrdinal()!=q.itemOrdinal()||!"PEOPLE_ALSO_ASK".equals(parent.block().type()))throw invalid();
                    if("N-45".equals(ruleId)){
                        int usable=0,matched=0;for(var a:q.question().answers())if(usable(a.url())){usable++;if(host.equals(a.url().hostSha256()))matched++;}
                        groups.add(new QuestionGroup(q.itemOrdinal(),q.question().questionOrdinal(),parent.flatOrdinal(),q.flatOrdinal(),observed,q.question().answers().size(),usable,matched));
                    }
                }
                case ReferenceRow r->{
                    if(parent==null||parent.itemOrdinal()!=r.itemOrdinal()||!"AI_OVERVIEW".equals(parent.block().type()))throw invalid();
                    if("N-46".equals(ruleId)&&usable(r.reference().url()))groups.add(new ReferenceGroup(r.itemOrdinal(),r.referenceLocation(),r.elementOrdinal(),r.reference().referenceOrdinal(),parent.flatOrdinal(),r.flatOrdinal(),observed,host.equals(r.reference().url().hostSha256())));
                }
            }
        }
        if(groups.isEmpty())return noData(ruleId,NO_WITNESS,NO_FEATURE.get(ruleId));
        return retain(ruleId,groups);
    }
    /** V15 dispatch adds S-12 without widening the recorded V14 feature family. */
    static Outcome evaluateV15(String ruleId,Verified source){
        if(!"S-12".equals(ruleId))return evaluate(ruleId,source);
        if(source==null||"STALE".equals(source.snapshot().freshness()))return s12NoData(S12_FRESH,"FRESH_COMPATIBLE_SERP_REPORT");
        if(!"FRESH".equals(source.snapshot().freshness()))throw invalid();
        if("CORRECTION_REPORTED".equals(source.receipt().spellState()))return s12NoData(S12_CORRECTED,"UNCORRECTED_REPORTED_QUERY_CONTEXT");
        if(!"NONE_REPORTED".equals(source.receipt().spellState()))throw invalid();
        var refs=new ArrayList<Ref>();String host=source.context().declaredProjectHostSha256();
        for(var row:source.rows())if(row instanceof BlockRow b&&"ORGANIC".equals(b.block().type())&&usable(b.block().url())&&host.equals(b.block().url().hostSha256()))
            refs.add(new Ref(KIND,b.flatOrdinal()));
        if(refs.isEmpty())return s12NoData(S12_NO_POSITION,"RETAINED_DECLARED_PROJECT_ORGANIC_POSITION");
        return new Outcome("PARTIAL",List.of(S12_REASON),S12_MISSING,refs,refs.size(),0,List.of());
    }
    private static Outcome s12NoData(String reason,String missing){
        var m=new TreeSet<>(S12_MISSING);m.add(missing);return new Outcome("NO_DATA",List.of(reason),List.copyOf(m),List.of(),0,0,List.of());
    }
    private static Outcome retain(String ruleId,List<WitnessGroup> all){
        var matched=new TreeSet<Integer>();for(var g:all)matched.addAll(g.ordinals());
        if(matched.size()>50000)throw invalid();
        var kept=new TreeSet<Integer>();var groups=new ArrayList<WitnessGroup>();
        for(var g:all){var next=new TreeSet<>(kept);next.addAll(g.ordinals());if(next.size()>100)break;kept=next;groups.add(g);}
        if(groups.isEmpty())throw invalid();
        return new Outcome("PARTIAL",List.of(POSITIVE.get(ruleId)),MISSING.get(ruleId),kept.stream().map(x->new Ref(KIND,x)).toList(),matched.size(),matched.size()-kept.size(),groups);
    }
    private static Outcome noData(String id,String reason,String missing){var m=new TreeSet<>(MISSING.get(id));m.add(missing);return new Outcome("NO_DATA",List.of(reason),List.copyOf(m),List.of(),0,0,List.of());}
    static List<PublicGroup> projectGroups(Outcome outcome,IntFunction<UUID> resolver){
        var ids=new HashMap<Integer,UUID>();var seen=new HashSet<UUID>();
        for(var ref:outcome.evidence()){UUID id=resolver.apply(ref.ordinal());if(id==null||!seen.add(id))throw invalid();ids.put(ref.ordinal(),id);}
        var projected=new ArrayList<PublicGroup>();
        for(var g:outcome.groups())switch(g){
            case FeaturedGroup a -> projected.add(new FeaturedView("SERP_FEATURED_SNIPPET_SOURCE",a.itemOrdinal(),ids.get(a.blockOrdinal()),a.observedAt(),a.declaredProjectHostHashMatch()));
            case QuestionGroup q -> projected.add(new QuestionView("SERP_PAA_QUESTION",q.itemOrdinal(),q.questionOrdinal(),ids.get(q.blockOrdinal()),ids.get(q.questionFlatOrdinal()),q.observedAt(),q.retainedAnswerCount(),q.usableAnswerCount(),q.declaredProjectHostMatchedAnswerCount()));
            case ReferenceGroup r -> projected.add(new ReferenceView("SERP_AI_OVERVIEW_REFERENCE",r.itemOrdinal(),r.referenceLocation(),r.elementOrdinal(),r.referenceOrdinal(),ids.get(r.blockOrdinal()),ids.get(r.referenceFlatOrdinal()),r.observedAt(),r.declaredProjectHostHashMatch()));
        }
        return List.copyOf(projected);
    }
    /** Exact rule-specific public group decode; repository still compares full expected projection and IDs. */
    static List<PublicGroup> parsePublicGroups(JsonNode raw,String ruleId){
        try{
            if(raw==null||!raw.isArray()||!SUPPORTED.contains(ruleId)||raw.size()>("N-44".equals(ruleId)?100:99))throw invalid();
            var out=new ArrayList<PublicGroup>();var ids=new HashMap<String,UUID>();var reverse=new HashMap<UUID,String>();
            int prevItem=0,prevChild=0,prevElement=0;String observed=null;
            for(var n:raw){
                PublicGroup view;int i,child=0,element=0;String at;
                switch(ruleId){
                    case "N-44"->{
                        var g=JSON.treeToValue(n,FeaturedView.class);item(g.itemOrdinal());if(!"SERP_FEATURED_SNIPPET_SOURCE".equals(g.kind())||g.blockEvidenceId()==null)throw invalid();
                        i=g.itemOrdinal();at=g.observedAt();bind(ids,reverse,"B:"+i,g.blockEvidenceId());view=g;
                    }
                    case "N-45"->{
                        var g=JSON.treeToValue(n,QuestionView.class);item(g.itemOrdinal());if(!"SERP_PAA_QUESTION".equals(g.kind())||g.questionOrdinal()<1||g.questionOrdinal()>30)throw invalid();
                        i=g.itemOrdinal();child=g.questionOrdinal();at=g.observedAt();answerCounts(g.retainedAnswerCount(),g.usableAnswerCount(),g.declaredProjectHostMatchedAnswerCount());
                        bind(ids,reverse,"B:"+i,g.blockEvidenceId());bind(ids,reverse,"Q:"+i+":"+child,g.questionEvidenceId());view=g;
                    }
                    case "N-46"->{
                        var g=JSON.treeToValue(n,ReferenceView.class);item(g.itemOrdinal());location(g.referenceLocation(),g.elementOrdinal());
                        if(!"SERP_AI_OVERVIEW_REFERENCE".equals(g.kind())||g.referenceOrdinal()<1||g.referenceOrdinal()>50)throw invalid();
                        i=g.itemOrdinal();element=g.elementOrdinal()==null?0:g.elementOrdinal();child=g.referenceOrdinal();at=g.observedAt();
                        bind(ids,reverse,"B:"+i,g.blockEvidenceId());bind(ids,reverse,"R:"+i+":"+element+":"+child,g.referenceEvidenceId());view=g;
                    }
                    default->throw invalid();
                }
                seconds(at);if(observed!=null&&!observed.equals(at)||i<prevItem||i==prevItem&&(element<prevElement||element==prevElement&&child<=prevChild)||!JSON.valueToTree(view).equals(n))throw invalid();
                observed=at;prevItem=i;prevElement=element;prevChild=child;out.add(view);
            }
            if(ids.size()>100)throw invalid();return List.copyOf(out);
        }catch(Exception e){throw invalid();}
    }
    private static void bind(Map<String,UUID> keys,Map<UUID,String> refs,String k,UUID id){
        if(id==null)throw invalid();UUID old=keys.putIfAbsent(k,id);String other=refs.putIfAbsent(id,k);if(old!=null&&!old.equals(id)||other!=null&&!other.equals(k))throw invalid();
    }
    private static boolean usable(Url u){return u!=null&&"USABLE".equals(u.state());}
    private static void checkUrl(Url u){if(u==null||!Set.of("USABLE","UNAVAILABLE","UNSAFE_OR_UNSUPPORTED").contains(u.state())||
        (usable(u)?!nonemptySha(u.urlSha256())||!nonemptySha(u.hostSha256()):u.urlSha256()!=null||u.hostSha256()!=null))throw invalid();}
    private static int listCount(String state,int retained,int other,int max){if(!Set.of("NOT_AVAILABLE","ARRAY_RETAINED").contains(state)||retained<0||other<0||retained>max||other>max||retained+other>max||"NOT_AVAILABLE".equals(state)&&retained+other!=0)throw invalid();return retained+other;}
    private static void textState(String s){if(s==null||!Set.of("UNAVAILABLE","EMPTY","NONEMPTY").contains(s))throw invalid();}
    private static void location(String s,Integer e){if("TOP_LEVEL".equals(s)?e!=null:!"DIRECT_ELEMENT".equals(s)||e==null||e<1||e>30)throw invalid();}
    private static void answerCounts(int n,int u,int m){if(n<0||n>20||u<0||u>n||m<0||m>u)throw invalid();}
    private static void item(int x){if(x<1||x>500)throw invalid();}
    private static void flat(int x){if(x<1||x>50000)throw invalid();}
    private static void pair(int a,int b){flat(a);flat(b);if(a>=b)throw invalid();}
    private static void row(String expect,String actual,int f,int i){if(!expect.equals(actual))throw invalid();flat(f);item(i);}
    private static String str(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual())throw invalid();return v.textValue();}
    private static int intValue(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();}
    static Instant time(String s){try{var at=Instant.parse(s);if(!SerpAdvancedReportParser.timestamp(at).equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static Instant seconds(String s){try{var at=Instant.parse(s);if(at.getNano()!=0||at.isBefore(Instant.EPOCH)||at.isAfter(Instant.parse("9999-12-31T23:59:59Z"))||!at.toString().equals(s))throw invalid();return at;}catch(RuntimeException e){throw invalid();}}
    static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    static boolean nonemptySha(String s){return sha(s)&&!SerpAdvancedReportParser.EMPTY_SHA.equals(s);}
    static IllegalArgumentException invalid(){return new IllegalArgumentException("INVALID_STORED_SOURCE");}
}
