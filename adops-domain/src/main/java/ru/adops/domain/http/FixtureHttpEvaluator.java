package ru.adops.domain.http;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import static ru.adops.domain.http.HttpEvidenceModel.*;

/** Pure deterministic evaluation of recorded evidence. Not an HTTP or TLS client. */
public final class FixtureHttpEvaluator {
    public static final String REVISION="http-fixtures-v2";

    public Result evaluate(Plan plan,List<? extends Observation> observations) {
        if(!REVISION.equals(plan.evaluatorRevision())) throw new IllegalArgumentException("Unsupported evaluator revision");
        var byId=new HashMap<String,Observation>();
        var ids=plan.probes().stream().map(Probe::id).collect(java.util.stream.Collectors.toSet());
        for(Observation o:observations) {
            if(!ids.contains(o.probeId())) throw new IllegalArgumentException("Unplanned evidence");
            if(byId.put(o.probeId(),o)!=null) throw new IllegalArgumentException("Duplicate evidence for planned probe");
        }
        if(plan.notApplicableReason()!=null)
            return result(plan,Verdict.NOT_APPLICABLE,true,0,List.of("EXPLICIT_NOT_APPLICABLE"),List.of());
        // Missing plan scope or required canonical baselines invalidates the entire local determination.
        if(!plan.policyDefined() || plan.probes().isEmpty()) {
            var skipped=plan.probes().stream().map(p->missing(p,"SCOPE_POLICY_MISSING")).toList();
            return result(plan,Verdict.NO_DATA,false,0,List.of("SCOPE_POLICY_MISSING"),skipped);
        }
        var results=new ArrayList<ProbeResult>();
        for(Probe probe:plan.probes()) {
            Observation o=byId.get(probe.id());
            if(o==null) results.add(missing(probe,"OBSERVATION_MISSING"));
            else if(!plan.binding().equals(o.binding().plan())) results.add(missing(probe,"OBSERVATION_PLAN_MISMATCH"));
            else if(!sameUrl(probe.request(),o.requested())) results.add(missing(probe,"OBSERVATION_SCOPE_MISMATCH"));
            else if(plan.rule()!=Rule.M_10 && o instanceof HttpObservation http) {
                ProbeResult trace=fresh(plan,o.observedAt())?http(plan,probe,http):missing(probe,"OBSERVATION_STALE_OR_FUTURE");
                results.add(withCompletion(plan.rule()==Rule.M_03?metadata(plan,probe,http,trace):trace,http.completion()));
            }
            else if(!fresh(plan,o.observedAt())) results.add(missing(probe,"OBSERVATION_STALE_OR_FUTURE"));
            else if(plan.rule()==Rule.M_10 && o instanceof TlsObservation tls) results.add(tls(probe,tls));
            else results.add(missing(probe,"OBSERVATION_TYPE_MISMATCH"));
        }
        int complete=(int)results.stream().filter(ProbeResult::complete).count();
        boolean inventoryComplete=hasCanonicalBaseline(plan);
        boolean all=complete==results.size() && !plan.canonryRequired() && plan.scopeComplete() && inventoryComplete;
        var reasons=new ArrayList<String>();
        if(plan.canonryRequired()) reasons.add("REQUIRED_CANONRY_EVIDENCE_UNAVAILABLE");
        if(!inventoryComplete) reasons.add("MIRROR_INVENTORY_INCOMPLETE");
        if(!plan.scopeComplete() || complete<results.size()) reasons.add("LOCAL_SCOPE_INCOMPLETE");
        Verdict parent;
        if(results.stream().anyMatch(x->x.verdict()==Verdict.FAIL)) parent=Verdict.FAIL;
        else if(all && results.stream().allMatch(x->x.verdict()==Verdict.PASS)) parent=Verdict.PASS;
        else if(results.stream().anyMatch(x->x.verdict()!=Verdict.NO_DATA)) parent=Verdict.PARTIAL;
        else parent=Verdict.NO_DATA;
        return result(plan,parent,all,complete,reasons,results);
    }
    private static boolean hasCanonicalBaseline(Plan p) {
        if(p.rule()!=Rule.M_01) return true;
        var direct=p.probes().stream().filter(x->x.kind()==ProbeKind.CANONICAL).toList();
        var redirects=p.probes().stream().filter(x->x.kind()==ProbeKind.REDIRECT).toList();
        var inventory=p.expectedMirrorOrigins();
        if(direct.isEmpty() || redirects.isEmpty() || inventory.size()!=4) return false;
        URI canonical=direct.getFirst().request();
        String host=canonical.getHost().toLowerCase(java.util.Locale.ROOT);
        String alternate=host.startsWith("www.")?host.substring(4):"www."+host;
        if(!direct.stream().allMatch(d->sameOrigin(d.request(),canonical))) return false;
        // Exact explicitly approved origins: both schemes for canonical and its www counterpart.
        for(String h:List.of(host,alternate))
            for(String scheme:List.of("http","https"))
                if(inventory.stream().noneMatch(o->o.getHost().equalsIgnoreCase(h) && o.getScheme().equalsIgnoreCase(scheme))) return false;
        if(inventory.stream().noneMatch(o->sameOrigin(o,canonical))) return false;
        if(!redirects.stream().allMatch(x->inventory.stream().anyMatch(o->sameOrigin(o,x.request())) &&
            direct.stream().anyMatch(d->sameUrl(d.request(),x.expectedCanonical())))) return false;
        return direct.stream().allMatch(d->inventory.stream().filter(o->!sameOrigin(o,d.request())).allMatch(o->
            redirects.stream().anyMatch(x->sameOrigin(o,x.request()) && sameUrl(x.expectedCanonical(),d.request()))));
    }

    private static Result result(Plan p,Verdict verdict,boolean complete,int n,List<String> reasons,List<ProbeResult> probes) {
        return new Result(p.rule(),p.configRevision(),p.profileRevision(),p.evaluatorRevision(),verdict,complete,p.probes().size(),n,p.notApplicableReason(),reasons,probes,p.binding());
    }
    private static ProbeResult missing(Probe p,String reason) {
        return new ProbeResult(p.id(),Verdict.NO_DATA,false,List.of(reason),List.of());
    }
    private static ProbeResult outcome(Probe p,Verdict v,boolean complete,String reason,List<String> evidence) {
        return new ProbeResult(p.id(),v,complete,List.of(reason),evidence);
    }
    private static ProbeResult withCompletion(ProbeResult result,Completion completion) {
        if(completion==Completion.COMPLETE) return result;
        var reasons=new ArrayList<>(result.reasonCodes());
        reasons.add(completion.name());
        return new ProbeResult(result.probeId(),result.verdict(),false,reasons,result.evidenceIds());
    }
    private static boolean unavailable(int s) { return s==401 || s==403 || s==429 || s>=500; }
    private static boolean redirect(int s) {return s==301||s==302||s==303||s==307||s==308;}
    private static boolean permitted(Plan p,int s) {
        return s==301 || (s==308 && (p.rule()==Rule.M_01 || p.rule()==Rule.M_02 || p.allowLegacy308()));
    }
    private static ProbeResult http(Plan plan,Probe p,HttpObservation o) {
        var evidence=new ArrayList<String>(); evidence.add(o.evidenceId());
        boolean finished=o.completion()==Completion.COMPLETE;
        List<Hop> hops=o.hops();
        if(hops.isEmpty()) return outcome(p,Verdict.NO_DATA,false,"HTTP_NO_RESPONSE",evidence);
        Hop first=hops.getFirst();
        if(!sameUrl(first.url(),p.request())) return outcome(p,Verdict.NO_DATA,false,"HTTP_TRACE_SCOPE_MISMATCH",evidence);
        int status=first.status();
        if(unavailable(status)) return outcome(p,Verdict.NO_DATA,false,"HTTP_RESPONSE_UNAVAILABLE",evidence);

        if(p.kind()==ProbeKind.MISSING) {
            if(status==404 || status==410) {
                if(hops.size()!=1) return outcome(p,Verdict.NO_DATA,false,"HTTP_TRACE_INCONSISTENT",evidence);
                return outcome(p,finished?Verdict.PASS:Verdict.PARTIAL,finished,finished?"MISSING_STATUS_CORRECT":"HTTP_TRACE_INCOMPLETE",evidence);
            }
            return outcome(p,Verdict.FAIL,finished,"MISSING_STATUS_WRONG",evidence);
        }
        if(p.kind()==ProbeKind.CANONICAL) {
            if(status!=200) return outcome(p,Verdict.FAIL,finished,"CANONICAL_STATUS_WRONG",evidence);
            if(hops.size()!=1) return outcome(p,Verdict.NO_DATA,false,"HTTP_TRACE_INCONSISTENT",evidence);
            return outcome(p,finished?Verdict.PASS:Verdict.PARTIAL,finished,finished?"CANONICAL_STATUS_CORRECT":"HTTP_TRACE_INCOMPLETE",evidence);
        }
        if(!permitted(plan,status)) return outcome(p,Verdict.FAIL,finished,"REDIRECT_STATUS_WRONG",evidence);
        if(first.locations().isEmpty() && !first.headersComplete())
            return outcome(p,Verdict.PARTIAL,false,"REDIRECT_HEADERS_INCOMPLETE",evidence);
        boolean locationComplete=finished&&first.headersComplete();
        if(first.locations().size()!=1 || first.locations().getFirst().isBlank())
            return outcome(p,Verdict.FAIL,locationComplete,"LOCATION_MISSING_OR_AMBIGUOUS",evidence);
        URI destination;
        try {
            destination=first.url().resolve(first.locations().getFirst());
            validateUri(destination);
        } catch(IllegalArgumentException ex) { return outcome(p,Verdict.FAIL,locationComplete,"LOCATION_INVALID",evidence); }
        if(!sameUrl(destination,p.expectedCanonical()))
            return outcome(p,Verdict.FAIL,locationComplete,"REDIRECT_DESTINATION_WRONG",evidence);
        if(hops.size()==1) return outcome(p,Verdict.PARTIAL,false,"REDIRECT_FINAL_RESPONSE_MISSING",evidence);
        Hop finalHop=hops.get(1);
        if(!sameUrl(finalHop.url(),destination)) return outcome(p,Verdict.NO_DATA,false,"HTTP_TRACE_INCONSISTENT",evidence);
        if(redirect(finalHop.status())) return outcome(p,Verdict.FAIL,finished,"REDIRECT_CHAIN_OR_LOOP",evidence);
        if(hops.size()>2) return outcome(p,Verdict.NO_DATA,false,"HTTP_TRACE_INCONSISTENT",evidence);
        if(unavailable(finalHop.status())) return outcome(p,Verdict.PARTIAL,false,"REDIRECT_FINAL_UNAVAILABLE",evidence);
        if(finalHop.status()!=200) return outcome(p,Verdict.FAIL,finished,"REDIRECT_FINAL_STATUS_WRONG",evidence);
        if(!locationComplete) return outcome(p,Verdict.PARTIAL,false,"HTTP_TRACE_OR_HEADERS_INCOMPLETE",evidence);
        return outcome(p,Verdict.PASS,true,"REDIRECT_CORRECT",evidence);
    }
    /** Metadata is independently observed and can prove a defect despite a missing HTTP trace. */
    private static ProbeResult metadata(Plan plan,Probe p,HttpObservation o,ProbeResult base) {
        var c=o.canonicalEvidence();
        var evidence=new ArrayList<>(base.evidenceIds());
        var reasons=new ArrayList<>(base.reasonCodes());
        if(c==null || !plan.binding().equals(c.binding().plan())) {
            reasons.add(c==null?"CANONICAL_SITEMAP_EVIDENCE_MISSING":"METADATA_PLAN_MISMATCH");
            return new ProbeResult(p.id(),base.verdict()==Verdict.PASS?Verdict.PARTIAL:base.verdict(),false,reasons,evidence);
        }
        boolean canonicalApplicable=c.canonicalUrls()!=null && sameUrl(c.canonicalPage(),p.expectedCanonical()) && fresh(plan,c.canonicalObservedAt());
        boolean canonicalKnown=canonicalApplicable && c.canonicalComplete();
        boolean sitemapApplicable=c.sitemapCanonical()!=null && c.sitemapVariant()!=null &&
            sameUrl(c.sitemapCanonical(),p.expectedCanonical()) && sameUrl(c.sitemapVariant(),p.request()) && fresh(plan,c.sitemapObservedAt());
        boolean sitemapKnown=sitemapApplicable && c.sitemapComplete() && c.sitemapHasCanonical()!=null && c.sitemapHasVariant()!=null;
        boolean canonicalUsable=canonicalApplicable && (c.canonicalComplete() || !c.canonicalUrls().isEmpty());
        boolean sitemapUsable=sitemapApplicable && (Boolean.TRUE.equals(c.sitemapHasCanonical()) ||
            Boolean.TRUE.equals(c.sitemapHasVariant()) || (c.sitemapComplete() &&
            (c.sitemapHasCanonical()!=null || c.sitemapHasVariant()!=null)));
        if(canonicalUsable || sitemapUsable) evidence.add(c.evidenceId());
        var failures=new ArrayList<String>();
        if(canonicalApplicable && (c.canonicalUrls().size()>1 || c.canonicalUrls().stream().anyMatch(u->!sameUrl(u,p.expectedCanonical())) ||
            (canonicalKnown && c.canonicalUrls().isEmpty()))) failures.add("CANONICAL_MISMATCH");
        if(sitemapApplicable && Boolean.TRUE.equals(c.sitemapHasVariant())) failures.add("SITEMAP_VARIANT_LISTED");
        if(sitemapApplicable && c.sitemapComplete() && Boolean.FALSE.equals(c.sitemapHasCanonical())) failures.add("SITEMAP_CANONICAL_MISSING");
        boolean complete=base.complete() && canonicalKnown && sitemapKnown;
        reasons.addAll(failures);
        if(!canonicalKnown || !sitemapKnown) reasons.add("CANONICAL_SITEMAP_EVIDENCE_INCOMPLETE");
        Verdict verdict;
        if(base.verdict()==Verdict.FAIL || !failures.isEmpty()) verdict=Verdict.FAIL;
        else if(complete && base.verdict()==Verdict.PASS) verdict=Verdict.PASS;
        else if(base.verdict()!=Verdict.NO_DATA || canonicalUsable || sitemapUsable) verdict=Verdict.PARTIAL;
        else verdict=Verdict.NO_DATA;
        return new ProbeResult(p.id(),verdict,complete,reasons,evidence);
    }
    private static boolean fresh(Plan p,java.time.Instant at) {
        return at!=null && !at.isBefore(p.notBefore()) && !at.isAfter(p.asOf());
    }
    private static ProbeResult tls(Probe p,TlsObservation t) {
        var evidence=List.of(t.evidenceId());
        var failures=new ArrayList<String>();
        if(Boolean.FALSE.equals(t.chainTrusted())) failures.add("TLS_UNTRUSTED_CHAIN");
        if(Boolean.FALSE.equals(t.hostnameMatches())) failures.add("TLS_HOSTNAME_MISMATCH");
        if(t.notBefore()!=null && t.observedAt().isBefore(t.notBefore())) failures.add("TLS_NOT_YET_VALID");
        if(t.notAfter()!=null && t.observedAt().isAfter(t.notAfter())) failures.add("TLS_EXPIRED");
        boolean facts=t.chainTrusted()!=null && t.hostnameMatches()!=null && t.notBefore()!=null && t.notAfter()!=null;
        if(!failures.isEmpty()) {
            boolean contradictory=Boolean.TRUE.equals(t.handshakeSucceeded());
            if(contradictory) failures.add("TLS_VERIFIED_FACTS_CONTRADICT_HANDSHAKE");
            return new ProbeResult(p.id(),Verdict.FAIL,facts&&t.handshakeSucceeded()!=null&&!contradictory,failures,evidence);
        }
        if(facts && Boolean.TRUE.equals(t.handshakeSucceeded()))
            return outcome(p,Verdict.PASS,true,"TLS_VALID",evidence);
        boolean observed=Boolean.TRUE.equals(t.chainTrusted()) || Boolean.TRUE.equals(t.hostnameMatches()) ||
            t.notBefore()!=null || t.notAfter()!=null;
        return outcome(p,observed?Verdict.PARTIAL:Verdict.NO_DATA,false,"TLS_EVIDENCE_INCOMPLETE",evidence);
    }
}
