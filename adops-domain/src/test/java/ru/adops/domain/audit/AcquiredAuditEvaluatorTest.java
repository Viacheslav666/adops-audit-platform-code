package ru.adops.domain.audit;

import org.junit.jupiter.api.Test;
import ru.adops.domain.http.FixtureHttpEvaluator;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.http.transport.*;
import ru.adops.domain.indexing.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.audit.AcquiredAuditEvaluator.*;

class AcquiredAuditEvaluatorTest {
    static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    static final PlanBinding B=new PlanBinding("tenant","project","run","a".repeat(64));
    static final PublicAddress PIN=new PublicAddress(new byte[]{8,8,8,8});
    static final URI HOME=u("https://example.com/"), HTTP=u("http://example.com/"), WWW=u("https://www.example.com/"), WWW_HTTP=u("http://www.example.com/"),
        PAGE=u("https://example.com/page"), SLASH=u("https://example.com/page/"), INDEX=u("https://example.com/index.php"), ROBOTS=u("https://example.com/robots.txt"),
        SITEMAP=u("https://example.com/sitemap.xml"), CHILD=u("https://example.com/child.xml"), MISSING=u("https://example.com/missing");
    static URI u(String s){return URI.create(s);}
    static IndexingEvidence.Scope scope(){return new IndexingEvidence.Scope(B,NOW.minusSeconds(60),NOW,true,true);}
    static ApprovedTargets approved(Set<URI> urls,int redirects){return new ApprovedTargets(identity(B),urls,new ApprovedTargets.Limits(4,redirects,8,100000,32768,32,1000,1000,1000,5000));}
    static Plan rule(Rule rule,List<Probe> probes,boolean canonry,List<URI> mirror){
        return new Plan(rule,"config","profile",FixtureHttpEvaluator.REVISION,NOW.minusSeconds(60),NOW,true,false,canonry,null,probes,B,true,mirror);
    }
    static Probe redirect(String id,URI from,URI to){return new Probe(id,ProbeKind.REDIRECT,from,to);}
    static Probe direct(String id,URI url,ProbeKind kind){return new Probe(id,kind,url,null);}
    static GuardedHttpWalk.Exchange response(URI uri,int status,String location,String media,String body){
        var headers=new ArrayList<GuardedHttpWalk.Header>();if(location!=null)headers.add(new GuardedHttpWalk.Header("Location",location));
        if(media!=null)headers.add(new GuardedHttpWalk.Header("Content-Type",media));
        boolean tls=uri.getScheme().equals("https");return new GuardedHttpWalk.Exchange(PIN,tls?uri.getHost():null,tls,status,headers,body.getBytes(StandardCharsets.UTF_8),true);
    }
    static Acquisition acquire(ApprovedTargets approved,URI root,Map<URI,GuardedHttpWalk.Exchange> exchanges){
        var guard=new GuardedHttpWalk((h,t,n)->List.of(PIN),req->{var value=exchanges.get(req.url());if(value==null)throw new GuardedHttpWalk.Unavailable();return value;},(id,url,phase,budget)->true);
        return envelope(root,guard.get(approved,root));
    }
    static Acquisition envelope(URI root,GuardedHttpWalk.Result result){return new Acquisition(root,NOW,new EvidenceBinding(B,"guard-v1",UUID.randomUUID().toString()),"b".repeat(64),result);}
    static AuditPlan plan(ApprovedTargets approved,Set<URI> roots,List<Plan> rules){return new AuditPlan(B,approved,roots,rules,null,null,null);}
    static AuditResult evaluate(AuditPlan p,List<Acquisition> acquisitions){return new AcquiredAuditEvaluator().evaluate(p,acquisitions);}

    @Test void fourExplicitMirrorsAndCanonicalPassOnlyWithFullTrace(){
        Set<URI> urls=Set.of(HOME,HTTP,WWW,WWW_HTTP);var approved=approved(urls,3);
        var p=plan(approved,urls,List.of(rule(Rule.M_01,List.of(direct("direct",HOME,ProbeKind.CANONICAL),redirect("http",HTTP,HOME),redirect("www",WWW,HOME),redirect("www-http",WWW_HTTP,HOME)),false,List.of(HOME,HTTP,WWW,WWW_HTTP))));
        var fixtures=Map.of(HOME,response(HOME,200,null,"text/html","<html/>"),HTTP,response(HTTP,301,HOME.toString(),null,""),WWW,response(WWW,301,HOME.toString(),null,""),WWW_HTTP,response(WWW_HTTP,308,HOME.toString(),null,""));
        var receipts=urls.stream().map(u->acquire(approved,u,fixtures)).toList();
        assertEquals(Verdict.PASS,evaluate(p,receipts).http().get(Rule.M_01).verdict());
        assertEquals(Verdict.PARTIAL,evaluate(p,receipts.stream().filter(a->!a.requested().equals(WWW)).toList()).http().get(Rule.M_01).verdict());
    }
    @Test void m02MissingCanonryAndM03MissingIndependentMetadataArePartial(){
        var approved=approved(Set.of(HOME,HTTP,PAGE,SLASH),3);
        var p=plan(approved,Set.of(HTTP,SLASH),List.of(rule(Rule.M_02,List.of(redirect("https",HTTP,HOME)),true,List.of()),rule(Rule.M_03,List.of(redirect("slash",SLASH,PAGE)),false,List.of())));
        var rows=Map.of(HTTP,response(HTTP,301,HOME.toString(),null,""),HOME,response(HOME,200,null,null,""),SLASH,response(SLASH,301,PAGE.toString(),null,""),PAGE,response(PAGE,200,null,"text/html","<html><head><link rel=canonical href=\"https://example.com/page\"></head></html>"));
        var r=evaluate(p,List.of(acquire(approved,HTTP,rows),acquire(approved,SLASH,rows)));
        assertEquals(Verdict.PARTIAL,r.http().get(Rule.M_02).verdict());assertEquals(Verdict.PARTIAL,r.http().get(Rule.M_03).verdict());
    }
    @Test void legacyIndexRedirectPassAndWrongDestinationFailEvenIfNotFollowed(){
        var approved=approved(Set.of(INDEX,HOME),3);var p=plan(approved,Set.of(INDEX),List.of(rule(Rule.M_04,List.of(redirect("legacy",INDEX,HOME)),false,List.of())));
        var good=Map.of(INDEX,response(INDEX,301,HOME.toString(),null,""),HOME,response(HOME,200,null,null,""));
        assertEquals(Verdict.PASS,evaluate(p,List.of(acquire(approved,INDEX,good))).http().get(Rule.M_04).verdict());
        var bad=Map.of(INDEX,response(INDEX,301,"https://other.invalid/",null,""));
        assertEquals(Verdict.FAIL,evaluate(p,List.of(acquire(approved,INDEX,bad))).http().get(Rule.M_04).verdict());
    }
    @Test void redirectLimitAndNoEvidenceNeverPass(){
        var approved=approved(Set.of(HTTP,HOME),0);var p=plan(approved,Set.of(HTTP),List.of(rule(Rule.M_02,List.of(redirect("https",HTTP,HOME)),false,List.of())));
        var rows=Map.of(HTTP,response(HTTP,301,HOME.toString(),null,""));
        assertEquals(Verdict.PARTIAL,evaluate(p,List.of(acquire(approved,HTTP,rows))).http().get(Rule.M_02).verdict());
        assertEquals(Verdict.NO_DATA,evaluate(p,List.of()).http().get(Rule.M_02).verdict());
    }
    @Test void positiveTlsOnlyPartialAndUnavailableUnknown(){
        var approved=approved(Set.of(HOME),0);var p=plan(approved,Set.of(HOME),List.of(rule(Rule.M_10,List.of(direct("tls",HOME,ProbeKind.TLS)),false,List.of())));
        assertEquals(Verdict.PARTIAL,evaluate(p,List.of(acquire(approved,HOME,Map.of(HOME,response(HOME,200,null,null,""))))).http().get(Rule.M_10).verdict());
        assertEquals(Verdict.NO_DATA,evaluate(p,List.of(acquire(approved,HOME,Map.of()))).http().get(Rule.M_10).verdict());
    }
    @Test void m08ParityKnownAndUnavailable(){
        var approved=approved(Set.of(MISSING),0);var p=plan(approved,Set.of(MISSING),List.of(rule(Rule.M_08,List.of(direct("missing",MISSING,ProbeKind.MISSING)),false,List.of())));
        assertEquals(Verdict.PASS,evaluate(p,List.of(acquire(approved,MISSING,Map.of(MISSING,response(MISSING,404,null,null,""))))).http().get(Rule.M_08).verdict());
        assertEquals(Verdict.NO_DATA,evaluate(p,List.of(acquire(approved,MISSING,Map.of(MISSING,response(MISSING,503,null,null,""))))).http().get(Rule.M_08).verdict());
    }
    @Test void indexingLocalVsParentAndKnownFailure(){
        var urls=Set.of(ROBOTS,SITEMAP,PAGE);var approved=approved(urls,0);
        var robots=new RobotsPlan(scope(),List.of(new RobotsEvaluator.PathPolicy(ROBOTS,"Googlebot",PAGE,true,true)));
        var sitemap=new SitemapEvaluator.Policy(scope(),Set.of(SITEMAP),Set.of(SITEMAP),Set.of(PAGE),Set.of(PAGE),2,3,100,10000);
        var meta=new MetaPlan(scope(),List.of(new MetaRobotsEvaluator.PagePolicy(PAGE,Set.of("Googlebot"),true,true)));
        var p=new AuditPlan(B,approved,urls,List.of(),robots,sitemap,meta);
        String xml="<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"><url><loc>"+PAGE+"</loc></url></urlset>";
        var rows=Map.of(ROBOTS,response(ROBOTS,200,null,"text/plain","User-agent: *\nAllow: /\n"),SITEMAP,response(SITEMAP,200,null,"application/xml",xml),PAGE,response(PAGE,200,null,"text/html","<html><head><title>ok</title></head><body></body></html>"));
        var r=evaluate(p,urls.stream().map(u->acquire(approved,u,rows)).toList());
        assertEquals(Verdict.PASS,r.indexing().get(IndexRule.M_26).localVerdict());assertEquals(Verdict.PARTIAL,r.indexing().get(IndexRule.M_26).parentVerdict());
        assertEquals(Verdict.PARTIAL,r.indexing().get(IndexRule.M_27).parentVerdict());assertEquals(Verdict.PARTIAL,r.indexing().get(IndexRule.M_28).parentVerdict());
        var bad=new HashMap<>(rows);bad.put(PAGE,response(PAGE,200,null,"text/html","<html><head><meta name=robots content=noindex></head><body></body></html>"));
        assertEquals(Verdict.FAIL,evaluate(p,urls.stream().map(u->acquire(approved,u,bad)).toList()).indexing().get(IndexRule.M_28).parentVerdict());
    }
    @Test void discoveredSitemapChildAndRedirectContentNeverInventAcquisition(){
        var approved=approved(Set.of(SITEMAP,PAGE,HOME),3);
        var sitemap=new SitemapEvaluator.Policy(scope(),Set.of(SITEMAP),Set.of(SITEMAP),Set.of(PAGE),Set.of(PAGE),2,3,100,10000);
        var meta=new MetaPlan(scope(),List.of(new MetaRobotsEvaluator.PagePolicy(PAGE,Set.of("Googlebot"),false,false)));
        var p=new AuditPlan(B,approved,Set.of(SITEMAP,PAGE),List.of(),null,sitemap,meta);
        String xml="<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"><sitemap><loc>"+CHILD+"?token=SECRET</loc></sitemap></sitemapindex>";
        var rows=Map.of(SITEMAP,response(SITEMAP,200,null,"application/xml",xml),PAGE,response(PAGE,301,HOME.toString(),null,""),HOME,response(HOME,200,null,"text/html","<html><head><meta name=robots content=noindex></head></html>"));
        var r=evaluate(p,List.of(acquire(approved,SITEMAP,rows),acquire(approved,PAGE,rows)));
        assertNotEquals(Verdict.PASS,r.indexing().get(IndexRule.M_27).parentVerdict());assertFalse(r.indexing().get(IndexRule.M_27).toString().contains("SECRET"));assertTrue(r.indexing().get(IndexRule.M_27).findings().stream().anyMatch(f->f.subject().startsWith("UNAPPROVED_LOC_SHA256:")));assertEquals(Verdict.NO_DATA,r.indexing().get(IndexRule.M_28).parentVerdict());
    }
    @Test void exactPolicyAndReceiptIdentityFailClosed(){
        var approved=approved(Set.of(HOME,PAGE),0);var p=plan(approved,Set.of(HOME),List.of(rule(Rule.M_10,List.of(direct("tls",HOME,ProbeKind.TLS)),false,List.of())));
        assertThrows(IllegalArgumentException.class,()->plan(approved,Set.of(HOME),List.of(rule(Rule.M_02,List.of(redirect("x",HTTP,HOME)),false,List.of()))));
        var a=acquire(approved,HOME,Map.of(HOME,response(HOME,200,null,null,"")));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(a,a)));
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(envelope(PAGE,a.walk()))));
        var bad=new Acquisition(HOME,NOW,new EvidenceBinding(new PlanBinding("other","project","run","a".repeat(64)),"guard","id"),"b".repeat(64),a.walk());
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(bad)));
        var stale=new Acquisition(HOME,NOW.minusSeconds(61),a.binding(),a.artifactSha256(),a.walk());
        assertEquals(Verdict.NO_DATA,evaluate(p,List.of(stale)).http().get(Rule.M_10).verdict());
    }
    @Test void rejectsFabricatedCompleteAndUnapprovedHop(){
        var approved=approved(Set.of(HTTP,HOME),3);var p=plan(approved,Set.of(HTTP),List.of(rule(Rule.M_02,List.of(redirect("https",HTTP,HOME)),false,List.of())));
        var first=new GuardedHttpWalk.Hop(HTTP,PIN,301,List.of(new GuardedHttpWalk.Header("Location",HOME.toString())),new byte[0],false,true);
        var fake=new GuardedHttpWalk.Result(approved.identity(),GuardedHttpWalk.End.COMPLETE,List.of(first),1,1);
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(envelope(HTTP,fake))));
        var foreign=new GuardedHttpWalk.Hop(WWW,PIN,200,List.of(),new byte[0],true,true);
        assertThrows(IllegalArgumentException.class,()->evaluate(p,List.of(envelope(HTTP,new GuardedHttpWalk.Result(approved.identity(),GuardedHttpWalk.End.COMPLETE,List.of(first,foreign),2,2)))));
    }
}
