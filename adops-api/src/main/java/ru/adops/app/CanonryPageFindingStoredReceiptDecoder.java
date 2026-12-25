package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.canonry.CanonryConnector;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.time.*;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import static ru.adops.app.CanonryPageFindingStoredEvaluator.*;

/** Exact authoritative V13 envelope. SQL independently verifies original hidden event/intent/response and JSONB digests. */
final class CanonryPageFindingStoredReceiptDecoder {
    private static final java.time.format.DateTimeFormatter MICRO=new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    private CanonryPageFindingStoredReceiptDecoder(){}
    static Verified decode(Context context,JsonNode raw){
        try{
            shape(raw,"source","receipt","proof");
            var s=raw.get("source");shape(s,"source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness");
            var snapshot=new Snapshot(text(s,"source",12),uuid(s,"importId"),uuid(s,"configVersionId"),text(s,"sourceVersion",12),text(s,"normalizerRevision",64),digest(s,"bindingRevision",false),digest(s,"normalizedSha256",false),
                micro(s,"importedAt",false),micro(s,"observationAt",true),text(s,"ageBasis",64),text(s,"freshness",12));
            var p=raw.get("proof");shape(p,"connectorId","providerProjectId","providerProjectName","providerRunId","expectedDomain","bindingSha256","requestSha256","createdAt","startedAt","recordedAt","finishedAt","attempt");
            var proof=new Proof(uuid(p,"connectorId"),text(p,"providerProjectId",128),text(p,"providerProjectName",128),text(p,"providerRunId",128),text(p,"expectedDomain",253),digest(p,"bindingSha256",false),digest(p,"requestSha256",false),
                micro(p,"createdAt",false),micro(p,"startedAt",false),micro(p,"recordedAt",false),micro(p,"finishedAt",false),(int)count(p,"attempt"));
            return new Verified(context,snapshot,receipt(raw.get("receipt")),proof);
        }catch(RuntimeException e){throw invalid();}
    }
    private static Receipt receipt(JsonNode r){
        shape(r,"workspaceId","projectId","connectorId","runId","sourceVersion","revision","providerProjectId","providerProjectName","providerRunId","runStatus","fetchedAt","score","crawl","pageCoverage","pages","issueListCoverage","issueCoverage","issues","sources");
        var sc=r.get("score");shape(sc,"hasData","aggregateScore","auditedAt","pagesDiscovered","pagesAudited","pagesSkipped","pagesErrored","historicalDomainVerified");
        var score=new Score(bool(sc,"hasData"),score(sc,"aggregateScore"),time(sc,"auditedAt",true),count(sc,"pagesDiscovered"),count(sc,"pagesAudited"),count(sc,"pagesSkipped"),count(sc,"pagesErrored"),bool(sc,"historicalDomainVerified"));
        var cr=r.get("crawl");shape(cr,"hasCrawlData","complete","termination","detailsAvailable","schemaVersion","engineVersion","pagesDiscovered","pagesFetched","pagesEligible","findings","inventoryTotal");
        var crawl=new Crawl(bool(cr,"hasCrawlData"),bool(cr,"complete"),token(cr,"termination",64,true),bool(cr,"detailsAvailable"),token(cr,"schemaVersion",128,true),token(cr,"engineVersion",128,true),count(cr,"pagesDiscovered"),count(cr,"pagesFetched"),count(cr,"pagesEligible"),count(cr,"findings"),nullableCount(cr,"inventoryTotal"));
        var pages=new ArrayList<Page>();
        for(var p:array(r,"pages",500)){
            shape(p,"nodeKeySha256","urlSha256","sameDomain","fetchState","httpStatus","indexabilityState","auditState","auditScore","inventoryEligible","healthState","healthReason","canonicalSameUrl");
            Long status=nullableCount(p,"httpStatus");
            pages.add(new Page(digest(p,"nodeKeySha256",false),digest(p,"urlSha256",false),bool(p,"sameDomain"),token(p,"fetchState",64,false),status==null?null:status.intValue(),token(p,"indexabilityState",64,false),token(p,"auditState",64,false),score(p,"auditScore"),bool(p,"inventoryEligible"),token(p,"healthState",64,false),token(p,"healthReason",128,true),nullableBool(p,"canonicalSameUrl")));
        }
        var issues=new ArrayList<Issue>();
        for(var i:array(r,"issues",125)){
            shape(i,"idSha256","stableIdentity","code","source","severity","factorId","findingType","disposition","affectedPages","exampleUrlSha256","examplesTruncated");
            var examples=new ArrayList<String>();for(var x:array(i,"exampleUrlSha256",3)){if(!x.isTextual()||!nonemptySha(x.textValue()))throw invalid();examples.add(x.textValue());}
            issues.add(new Issue(digest(i,"idSha256",false),bool(i,"stableIdentity"),token(i,"code",256,false),en(IssueSource.class,i,"source",false),en(Severity.class,i,"severity",true),token(i,"factorId",256,true),en(FindingType.class,i,"findingType",false),en(Disposition.class,i,"disposition",false),count(i,"affectedPages"),examples,bool(i,"examplesTruncated")));
        }
        IssueCoverage ic=null;var c=r.get("issueCoverage");if(!c.isNull()){
            shape(c,"state","pageFindings","crossPage","auditedPages","pagesWithFindingEvidence","pagesWithoutFindingEvidence","omittedFindings","attemptIdSha256","observedAt");
            ic=new IssueCoverage(en(IssueState.class,c,"state",false),en(EvidenceState.class,c,"pageFindings",false),en(EvidenceState.class,c,"crossPage",false),count(c,"auditedPages"),count(c,"pagesWithFindingEvidence"),count(c,"pagesWithoutFindingEvidence"),count(c,"omittedFindings"),digest(c,"attemptIdSha256",true),time(c,"observedAt",true));
        }
        var sources=new ArrayList<SourceEvidence>();
        for(var x:array(r,"sources",14)){
            shape(x,"endpoint","requestSha256","rawResponseSha256","rawResponseBytes","fetchedAt");
            sources.add(new SourceEvidence(en(Endpoint.class,x,"endpoint",false),digest(x,"requestSha256",false),digest(x,"rawResponseSha256",false),(int)count(x,"rawResponseBytes"),time(x,"fetchedAt",false)));
        }
        return new Receipt(uuid(r,"workspaceId"),uuid(r,"projectId"),uuid(r,"connectorId"),uuid(r,"runId"),text(r,"sourceVersion",12),text(r,"revision",64),text(r,"providerProjectId",128),text(r,"providerProjectName",128),text(r,"providerRunId",128),en(RunStatus.class,r,"runStatus",false),time(r,"fetchedAt",false),score,crawl,coverage(r.get("pageCoverage")),pages,coverage(r.get("issueListCoverage")),ic,issues,sources);
    }
    private static ListCoverage coverage(JsonNode n){shape(n,"state","total","returned");return new ListCoverage(en(CoverageState.class,n,"state",false),nullableCount(n,"total"),(int)count(n,"returned"));}
    static void validate(Context c,Snapshot s,Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null||!SOURCE.equals(s.source())||!c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||
                !CanonryConnector.VERSION.equals(s.sourceVersion())||!CanonryConnector.REVISION.equals(s.normalizerRevision())||!sha(s.normalizedSha256())||
                !c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.importId().equals(r.runId())||
                !CanonryConnector.VERSION.equals(r.sourceVersion())||!CanonryConnector.REVISION.equals(r.revision())||!p.connectorId().equals(r.connectorId())||
                !p.providerProjectId().equals(r.providerProjectId())||!p.providerProjectName().equals(r.providerProjectName())||!p.providerRunId().equals(r.providerRunId())||
                !c.expectedDomain().equals(p.expectedDomain())||!sha(p.bindingSha256())||!p.bindingSha256().equals(s.bindingRevision())||!sha(p.requestSha256())||
                p.attempt()!=1||!p.finishedAt().equals(s.importedAt())||p.createdAt().isAfter(p.startedAt())||p.startedAt().isAfter(p.recordedAt())||
                p.recordedAt().isAfter(p.finishedAt())||p.finishedAt().isAfter(c.planAt())||r.runStatus()==null||
                beforePg(r.fetchedAt(),p.startedAt())||afterPg(r.fetchedAt(),p.recordedAt())||afterPg(r.fetchedAt(),p.startedAt().plusSeconds(60)))throw invalid();
            validateReceipt(r,p);validateAge(c,s,r);
        }catch(RuntimeException e){throw invalid();}
    }
    private static void validateReceipt(Receipt r,Proof proof){
        var source=r.sources();if(source.size()<4||source.size()>14||source.get(0).endpoint()!=Endpoint.PROJECT||source.get(1).endpoint()!=Endpoint.SCORE||
            source.get(2).endpoint()!=Endpoint.CRAWL||source.getLast().endpoint()!=Endpoint.PROJECT_RECHECK)throw invalid();
        int pages=0,issues=0;long bytes=0;Instant last=null,firstIssues=null;
        for(int i=0;i<source.size();i++){
            var x=source.get(i);if(x==null||!sha(x.requestSha256())||!sha(x.rawResponseSha256())||x.rawResponseBytes()<0||x.rawResponseBytes()>CanonryConnector.MAX_BYTES||
                x.fetchedAt()==null||last!=null&&x.fetchedAt().isBefore(last)||x.fetchedAt().isAfter(r.fetchedAt())||beforePg(x.fetchedAt(),proof.startedAt()))throw invalid();
            last=x.fetchedAt();bytes+=x.rawResponseBytes();
            if(i>=3&&i<source.size()-1){
                if(x.endpoint()==Endpoint.PAGES&&issues==0)pages++;
                else if(x.endpoint()==Endpoint.ISSUES){issues++;if(firstIssues==null)firstIssues=x.fetchedAt();}
                else throw invalid();
            }
        }
        if(pages>5||issues>5||bytes>CanonryConnector.MAX_TOTAL_BYTES)throw invalid();
        var sc=r.score();var cr=r.crawl();var ic=r.issueCoverage();
        if(sc==null||cr==null||(!sc.hasData()&&(sc.pagesAudited()!=0||sc.auditedAt()!=null||sc.aggregateScore()!=null))||
            sc.hasData()&&sc.historicalDomainVerified()&&(sc.pagesAudited()==0||sc.auditedAt()==null||sc.aggregateScore()==null)||!sc.historicalDomainVerified()&&sc.aggregateScore()!=null||
            sc.auditedAt()!=null&&sc.auditedAt().isAfter(r.fetchedAt()))throw invalid();
        if(!cr.hasCrawlData()&&(cr.complete()||cr.detailsAvailable()||cr.termination()!=null||cr.inventoryTotal()!=null||pages!=0||issues!=0)||
            cr.hasCrawlData()&&issues==0||cr.hasCrawlData()&&cr.detailsAvailable()&&pages==0||!cr.detailsAvailable()&&pages!=0||cr.inventoryTotal()!=null&&!cr.detailsAvailable()||
            cr.complete()&&(r.runStatus()==RunStatus.PARTIAL||!"complete".equals(cr.termination())))throw invalid();
        if(r.pages().size()>pages*100||r.issues().size()>issues*25)throw invalid();
        checkCoverage(r.pageCoverage(),r.pages().size(),pages);checkCoverage(r.issueListCoverage(),r.issues().size(),issues);
        if(r.pageCoverage().state()==CoverageState.COMPLETE_RETAINED&&!Objects.equals(cr.inventoryTotal(),r.pageCoverage().total()))throw invalid();
        var seen=new HashSet<String>();
        for(var page:r.pages()){
            if(!sha(page.nodeKeySha256())||!seen.add(page.nodeKeySha256())||!nonemptySha(page.urlSha256())||page.httpStatus()!=null&&(page.httpStatus()<100||page.httpStatus()>599))throw invalid();
        }
        seen.clear();
        for(var issue:r.issues()){
            if(!sha(issue.idSha256())||!seen.add(issue.idSha256())||issue.source()==null||issue.findingType()==null||issue.disposition()==null||
                issue.affectedPages()<0||issue.exampleUrlSha256().size()>Math.min(3,issue.affectedPages())||issue.exampleUrlSha256().stream().anyMatch(x->!nonemptySha(x)))throw invalid();
        }
        if(!cr.hasCrawlData()){if(ic!=null)throw invalid();}
        else if(ic==null||ic.state()==null||ic.state()==IssueState.NO_CRAWL||ic.pageFindings()==null||ic.crossPage()==null||ic.crossPage()==EvidenceState.PARTIAL||
            ic.pagesWithFindingEvidence()+ic.pagesWithoutFindingEvidence()>ic.auditedPages()||ic.observedAt()!=null&&(firstIssues==null||ic.observedAt().isAfter(firstIssues))||
            ic.state()==IssueState.AVAILABLE&&(!cr.complete()||ic.pageFindings()!=EvidenceState.AVAILABLE||ic.crossPage()!=EvidenceState.AVAILABLE||ic.omittedFindings()!=0||ic.pagesWithoutFindingEvidence()!=0||ic.observedAt()==null||ic.attemptIdSha256()==null))throw invalid();
    }
    private static void checkCoverage(ListCoverage c,int size,int batches){
        if(c==null||c.returned()!=size||c.total()!=null&&c.total()<size||c.total()==null&&size!=0||
            c.state()==CoverageState.COMPLETE_RETAINED&&!Objects.equals(c.total(),(long)size)||c.state()==CoverageState.PARTIAL_LIMIT&&(batches!=5||c.total()==null||c.total()<=size)||
            c.state()!=CoverageState.COMPLETE_RETAINED&&c.state()!=CoverageState.PARTIAL_LIMIT&&c.state()!=CoverageState.UNAVAILABLE)throw invalid();
    }
    private static void validateAge(Context c,Snapshot s,Receipt r){
        Instant score=r.score().historicalDomainVerified()?r.score().auditedAt():null,issue=r.issueCoverage()==null?null:r.issueCoverage().observedAt();
        Instant observation=s.observationAt(),selected;
        if(observation==null){
            if(!"UNKNOWN".equals(s.ageBasis())||!"UNKNOWN".equals(s.freshness())||
                score!=null&&score.isBefore(s.importedAt().plusNanos(500))||issue!=null&&issue.isBefore(s.importedAt().plusNanos(500)))throw invalid();
            return;
        }
        if(observation.isAfter(s.importedAt())||observation.getNano()%1000!=0)throw invalid();
        if("CANONRY_SCORE".equals(s.ageBasis())){selected=score;if(issue!=null&&beforePg(issue,observation))throw invalid();}
        else if("CANONRY_ISSUE_EVIDENCE".equals(s.ageBasis())){
            selected=issue;
            // SCORE wins on the database's rounded tie: if known score is micros-close to observed, SQL may be authoritative at the exact half-ns tie only.
            if(score!=null&&(beforePg(score,observation)||score.equals(observation)||Duration.between(score,observation).abs().compareTo(Duration.ofNanos(500))<0))throw invalid();
        }else throw invalid();
        if(selected==null||Duration.between(selected,observation).abs().compareTo(Duration.ofNanos(500))>0||
            !(observation.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
    }
    private static boolean beforePg(Instant raw,Instant rounded){return raw.isBefore(rounded.minusNanos(500));}
    private static boolean afterPg(Instant raw,Instant rounded){return raw.isAfter(rounded.plusNanos(500));}
    private static void shape(JsonNode n,String... keys){if(n==null||!n.isObject()||n.size()!=keys.length||Arrays.stream(keys).anyMatch(k->!n.has(k)))throw invalid();}
    private static String text(JsonNode n,String key,int max){var x=n.get(key);if(x==null||!x.isTextual()||x.textValue().isEmpty()||x.textValue().length()>max)throw invalid();return x.textValue();}
    private static String token(JsonNode n,String key,int max,boolean nullable){if(nullable&&n.get(key).isNull())return null;String x=text(n,key,max);if(!x.matches("[A-Za-z0-9._:+/-]+")||x.contains("://")||x.startsWith("/"))throw invalid();return x;}
    private static String digest(JsonNode n,String key,boolean nullable){if(nullable&&n.get(key).isNull())return null;String x=text(n,key,64);if(!sha(x))throw invalid();return x;}
    private static UUID uuid(JsonNode n,String key){String x=text(n,key,36);UUID id=UUID.fromString(x);if(!id.toString().equals(x))throw invalid();return id;}
    private static Long nullableCount(JsonNode n,String k){var x=n.get(k);if(x==null)throw invalid();if(x.isNull())return null;if(!x.isIntegralNumber()||!x.canConvertToInt()||x.intValue()<0)throw invalid();return x.longValue();}
    private static long count(JsonNode n,String key){Long x=nullableCount(n,key);if(x==null)throw invalid();return x;}
    private static Boolean nullableBool(JsonNode n,String key){var x=n.get(key);if(x==null)throw invalid();if(x.isNull())return null;if(!x.isBoolean())throw invalid();return x.booleanValue();}
    private static boolean bool(JsonNode n,String key){Boolean x=nullableBool(n,key);if(x==null)throw invalid();return x;}
    private static Double score(JsonNode n,String key){var x=n.get(key);if(x.isNull())return null;if(!x.isNumber()||!Double.isFinite(x.doubleValue())||x.doubleValue()<0||x.doubleValue()>100)throw invalid();return x.doubleValue();}
    private static <T extends Enum<T>> T en(Class<T> type,JsonNode n,String k,boolean nullable){if(nullable&&n.get(k).isNull())return null;return Enum.valueOf(type,text(n,k,32));}
    private static Instant micro(JsonNode n,String k,boolean nullable){if(nullable&&n.get(k).isNull())return null;String x=text(n,k,64);var at=Instant.parse(x);if(!MICRO.format(at).equals(x))throw invalid();return at;}
    private static Instant time(JsonNode n,String k,boolean nullable){if(nullable&&n.get(k).isNull())return null;return rawTime(text(n,k,64));}
    private static JsonNode array(JsonNode n,String key,int max){var x=n.get(key);if(x==null||!x.isArray()||x.size()>max)throw invalid();return x;}
}
