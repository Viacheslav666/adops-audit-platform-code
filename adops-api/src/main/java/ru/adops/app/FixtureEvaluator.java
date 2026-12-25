package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.domain.http.FixtureHttpEvaluator;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.indexing.*;
import java.net.URI;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static ru.adops.app.FixtureRegistry.text;

/** Maps only pinned synthetic embedded case records to pure, deterministic evaluators. */
final class FixtureEvaluator {
    record Evaluation(Verdict verdict,boolean complete,List<String> reasons,List<String> missingSources) {}
    private final FixtureRegistry registry;
    FixtureEvaluator(FixtureRegistry registry){this.registry=registry;}
    Evaluation evaluate(String rule,PlanBinding binding,UUID evidenceId,JsonNode c){
        Instant now=registry.observed();String eid=evidenceId.toString();
        EvidenceBinding eb=new EvidenceBinding(binding,rule.equals("M-10")?"FIXTURE_TLS":"FIXTURE_HTTP",eid);
        if(rule.equals("M-26")||rule.equals("M-27")||rule.equals("M-28"))return indexing(rule,binding,eb,c,now);
        Rule r=Rule.valueOf(rule.replace('-','_'));
        var probes=new ArrayList<Probe>();var observations=new ArrayList<Observation>();var mirrors=new ArrayList<URI>();
        if(r==Rule.M_01){
            URI canonical=u(c,"canonical");int i=0;
            probes.add(new Probe("canonical",ProbeKind.CANONICAL,canonical,null));
            observations.add(new HttpObservation("canonical",canonical,now,eid,Completion.COMPLETE,List.of(new Hop(canonical,num(c,"finalStatus"),List.of(),true)),null,eb));
            mirrors.add(origin(canonical));
            for(JsonNode node:c.get("mirrors")){
                URI request=URI.create(node.textValue());mirrors.add(origin(request));String id="mirror-"+i;
                var p=new Probe(id,ProbeKind.REDIRECT,request,canonical);probes.add(p);
                observations.add(redirect(p,c.get("redirectStatuses").get(i++).intValue(),num(c,"finalStatus"),now,eb,eid,null));
            }
        }else if(r==Rule.M_08){
            URI request=u(c,"request");probes.add(new Probe("missing",ProbeKind.MISSING,request,null));
            observations.add(new HttpObservation("missing",request,now,eid,Completion.COMPLETE,List.of(new Hop(request,num(c,"status"),List.of(),true)),null,eb));
        }else if(r==Rule.M_10){
            URI request=u(c,"request");probes.add(new Probe("tls",ProbeKind.TLS,request,null));
            observations.add(new TlsObservation("tls",request,now,eid,bool(c,"handshake"),bool(c,"trusted"),bool(c,"hostname"),
                Instant.parse(text(c,"notBefore")),Instant.parse(text(c,"notAfter")),eb));
        }else{
            URI request=u(c,"request"),canonical=u(c,"canonical");
            var p=new Probe("redirect",ProbeKind.REDIRECT,request,canonical);probes.add(p);
            CanonicalEvidence metadata=r==Rule.M_03?new CanonicalEvidence(canonical,now,List.of(canonical),canonical,request,now,true,bool(c,"sitemapHasVariant"),true,eid,true,eb):null;
            observations.add(redirect(p,num(c,"status"),num(c,"finalStatus"),now,eb,eid,metadata));
        }
        boolean canonry=r==Rule.M_02&&bool(c,"canonryRequired");
        var plan=new Plan(r,"synthetic-config-v1","synthetic-policy-v1",FixtureHttpEvaluator.REVISION,now,now,true,false,canonry,null,probes,binding,true,mirrors);
        var result=new FixtureHttpEvaluator().evaluate(plan,observations);
        // Rule-level reason codes followed by bounded distinct per-probe reason codes.
        var reasons=new LinkedHashSet<>(result.reasonCodes());result.probes().forEach(p->reasons.addAll(p.reasonCodes()));
        return new Evaluation(result.verdict(),result.complete(),List.copyOf(reasons),canonry?List.of("CANONRY"):List.of());
    }
    private Evaluation indexing(String rule,PlanBinding b,EvidenceBinding eb,JsonNode c,Instant now){
        var s=new IndexingEvidence.Scope(b,now,now,true,true);IndexingEvidence.Result result;
        if(rule.equals("M-26")){
            URI robots=u(c,"robots"),target=u(c,"target");
            var policy=new RobotsEvaluator.PathPolicy(robots,text(c,"agent"),target,bool(c,"shouldAllow"),true);
            result=new RobotsEvaluator().evaluate(s,List.of(policy),List.of(response(robots,c,now,eb,"text/plain")));
        }else if(rule.equals("M-27")){
            URI sitemap=u(c,"sitemap"),page=u(c,"page");
            var policy=new SitemapEvaluator.Policy(s,Set.of(sitemap),Set.of(sitemap),Set.of(page),Set.of(page),2,3,10,10000);
            var facts=new SitemapEvaluator.PageFacts(page,now,eb,num(c,"pageStatus"),List.of(page),true,bool(c,"noindex"));
            result=new SitemapEvaluator().evaluate(policy,List.of(response(sitemap,c,now,eb,"application/xml")),List.of(facts));
        }else{
            URI page=u(c,"page");var policy=new MetaRobotsEvaluator.PagePolicy(page,Set.of(text(c,"agent")),false,bool(c,"canonryRequired"));
            result=new MetaRobotsEvaluator().evaluate(s,List.of(policy),List.of(response(page,c,now,eb,"text/html; charset=UTF-8")));
        }
        var codes=new LinkedHashSet<String>();result.findings().forEach(f->codes.addAll(f.reasons()));
        if(!result.missingSources().isEmpty())codes.add("REQUIRED_SOURCES_UNAVAILABLE");
        boolean complete=result.localComplete()&&result.missingSources().isEmpty()&&
            (result.parentVerdict()==Verdict.PASS||result.parentVerdict()==Verdict.FAIL);
        return new Evaluation(result.parentVerdict(),complete,List.copyOf(codes),result.missingSources());
    }
    private static IndexingEvidence.Response response(URI uri,JsonNode c,Instant at,EvidenceBinding b,String mime){
        return new IndexingEvidence.Response(uri,at,b,num(c,"status"),true,true,List.of(new IndexingEvidence.Header("Content-Type",mime)),text(c,"body").getBytes(StandardCharsets.UTF_8));
    }
    private static HttpObservation redirect(Probe p,int status,int finalStatus,Instant at,EvidenceBinding eb,String id,CanonicalEvidence data){
        return new HttpObservation(p.id(),p.request(),at,id,Completion.COMPLETE,List.of(new Hop(p.request(),status,List.of(p.expectedCanonical().toString()),true),new Hop(p.expectedCanonical(),finalStatus,List.of(),true)),data,eb);
    }
    private static URI u(JsonNode c,String field){return URI.create(text(c,field));}
    private static URI origin(URI u){return URI.create(u.getScheme()+"://"+u.getRawAuthority()+"/");}
    private static int num(JsonNode c,String field){var n=c.get(field);if(n==null||!n.isIntegralNumber())throw new IllegalArgumentException("Fixture integer");return n.intValue();}
    private static boolean bool(JsonNode c,String field){var n=c.get(field);if(n==null||!n.isBoolean())throw new IllegalArgumentException("Fixture boolean");return n.booleanValue();}
}
