package ru.adops.domain.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.http.HttpEvidenceModel.*;

class FixtureHttpEvaluatorTest {
    private static final FixtureHttpEvaluator E=new FixtureHttpEvaluator();
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final PlanBinding B=new PlanBinding("tenant","project","run","a".repeat(64));
    private static final EvidenceBinding EB=new EvidenceBinding(B,"fixture","artifact");
    private static final List<URI> MIRRORS=List.of(u("http://www.example.test/"),u("https://www.example.test/"),u("http://example.test/"),u("https://example.test/"));
    private static URI u(String s){return URI.create(s);}
    private static Probe pair(String id,String source,String expected){return new Probe(id,ProbeKind.REDIRECT,u(source),u(expected));}
    private static Probe single(String id,ProbeKind kind,String source){return new Probe(id,kind,u(source),null);}
    private static Plan plan(Rule r,boolean complete,boolean legacy308,boolean canonry,Probe... probes){
        return new Plan(r,"cfg-1","profile-1",FixtureHttpEvaluator.REVISION,NOW.minusSeconds(3600),NOW,complete,legacy308,canonry,null,List.of(probes),B,true,r==Rule.M_01?MIRRORS:List.of());
    }
    private static Hop hop(String url,int status,String... loc){return new Hop(u(url),status,List.of(loc),true);}
    private static HttpObservation http(Probe p,Completion completion,CanonicalEvidence meta,Hop... hops){
        return new HttpObservation(p.id(),p.request(),NOW,"fixture-"+p.id(),completion,List.of(hops),meta,EB);
    }
    private static HttpObservation direct(Probe p,int status){return http(p,Completion.COMPLETE,null,hop(p.request().toString(),status));}
    private static HttpObservation good(Probe p,int status,CanonicalEvidence meta){
        return http(p,Completion.COMPLETE,meta,hop(p.request().toString(),status,p.expectedCanonical().toString()),hop(p.expectedCanonical().toString(),200));
    }
    private static void verdict(Verdict expected,boolean complete,Result r){
        assertEquals(expected,r.verdict());assertEquals(complete,r.complete());assertTrue(r.completeProbes()<=r.planned());
    }

    @Test void m01ExplicitMirrorPairsAndCanonicalBaseline() {
        var a=pair("www-http","http://www.example.test/p?q=1","https://example.test/p?q=1");
        var b=pair("www-https","https://www.example.test/p?q=1","https://example.test/p?q=1");
        var c=pair("canonical-http","http://example.test/p?q=1","https://example.test/p?q=1");
        var d=single("canonical",ProbeKind.CANONICAL,"https://example.test/p?q=1");
        var p=plan(Rule.M_01,true,false,false,a,b,c,d);
        verdict(Verdict.PASS,true,E.evaluate(p,List.of(good(a,301,null),good(b,308,null),good(c,301,null),direct(d,200))));
        var partial=E.evaluate(p,List.of(good(a,301,null),good(c,301,null),direct(d,200)));
        verdict(Verdict.PARTIAL,false,partial);assertEquals(3,partial.completeProbes());
        var failed=E.evaluate(p,List.of(direct(a,200),good(b,308,null),direct(d,200)));
        verdict(Verdict.FAIL,false,failed);assertEquals(Verdict.FAIL,failed.probes().getFirst().verdict());
        verdict(Verdict.PARTIAL,false,E.evaluate(plan(Rule.M_01,true,false,false,a),List.of(good(a,301,null))));
    }

    @ParameterizedTest @ValueSource(ints={301,308}) void m02HttpsPreservesExactPathQuery(int status){
        var p=pair("https","http://example.test/p?a=%2F&b=2","https://example.test/p?a=%2F&b=2");
        verdict(Verdict.PASS,true,E.evaluate(plan(Rule.M_02,true,false,false,p),List.of(good(p,status,null))));
        verdict(Verdict.PARTIAL,false,E.evaluate(plan(Rule.M_02,true,false,true,p),List.of(good(p,status,null))));
    }
    @ParameterizedTest @ValueSource(ints={200,302,307,304,404}) void wrongHttpsStatusFails(int status){
        var p=pair("https","http://example.test/p","https://example.test/p");
        verdict(Verdict.FAIL,true,E.evaluate(plan(Rule.M_02,true,false,false,p),List.of(direct(p,status))));
    }
    @ParameterizedTest @ValueSource(ints={401,403,429,503}) void blockedOrServerErrorIsNotFalseDefect(int status) {
        var p=pair("https","http://example.test/p","https://example.test/p");
        verdict(Verdict.NO_DATA,false,E.evaluate(plan(Rule.M_02,true,false,false,p),List.of(direct(p,status))));
    }
    @Test void exactWrongDestinationSurvivesMissingOrBlockedFetch() {
        var p=pair("https","http://example.test/p?q=1","https://example.test/p?q=1");
        var ph=plan(Rule.M_02,true,false,false,p);
        for(String wrong:List.of("https://example.test/p","https://example.test/x?q=1","http://example.test/p?q=1","https://unapproved.test/p?q=1","file:///etc/passwd"," ")) {
            var r=E.evaluate(ph,List.of(http(p,Completion.POLICY_BLOCKED,null,hop(p.request().toString(),301,wrong))));
            verdict(Verdict.FAIL,false,r);assertTrue(r.probes().getFirst().reasonCodes().contains("POLICY_BLOCKED"));
        }
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(http(p,Completion.TRANSPORT_ERROR,null,
            hop(p.request().toString(),301,p.expectedCanonical().toString())))));
    }
    @Test void chainLoopFinalFailureAndInconsistentTrace() {
        var p=pair("p","http://example.test/p","https://example.test/p");
        var ph=plan(Rule.M_02,true,false,false,p);
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,
            hop(p.request().toString(),301,p.expectedCanonical().toString()),hop(p.expectedCanonical().toString(),301,p.request().toString())))));
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,
            hop(p.request().toString(),301,p.expectedCanonical().toString()),hop(p.expectedCanonical().toString(),503)))));
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,
            hop(p.request().toString(),301,p.expectedCanonical().toString()),hop(p.expectedCanonical().toString(),404)))));
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,
            hop(p.request().toString(),301,p.expectedCanonical().toString()),hop("https://other.test/p",200)))));
    }

    @Test void m03RequiresMetadataAndVersioned308Policy() {
        var p=pair("slash","https://example.test/p","https://example.test/p/");
        var meta=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.expectedCanonical()),p.expectedCanonical(),p.request(),NOW,true,false,true,"metadata",true,EB);
        var ph=plan(Rule.M_03,true,false,false,p);
        verdict(Verdict.PASS,true,E.evaluate(ph,List.of(good(p,301,meta))));
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(good(p,308,meta))));
        verdict(Verdict.PASS,true,E.evaluate(plan(Rule.M_03,true,true,false,p),List.of(good(p,308,meta))));
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(good(p,301,null))));
        var wrong=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.request()),p.expectedCanonical(),p.request(),NOW,true,false,true,"wrong-canonical",true,EB);
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(good(p,301,wrong))));
        var duplicate=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.expectedCanonical()),p.expectedCanonical(),p.request(),NOW,null,true,false,"partial-sitemap",true,EB);
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(good(p,301,duplicate))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(direct(p,200))));
        verdict(Verdict.PARTIAL,false,E.evaluate(plan(Rule.M_03,false,false,false,p),List.of(good(p,301,meta))));
        assertThrows(IllegalArgumentException.class,()->plan(Rule.M_03,true,false,false,pair("root","https://example.test//","https://example.test/")));
    }

    @Test void m04ExplicitLegacyPolicyRequired() {
        var p=pair("index","https://example.test/index.php","https://example.test/");
        var q=pair("nested-index","https://example.test/catalog/index.php","https://example.test/catalog/");
        var ph=plan(Rule.M_04,true,false,false,p,q);
        verdict(Verdict.PASS,true,E.evaluate(ph,List.of(good(p,301,null),good(q,301,null))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(direct(p,404))));
        verdict(Verdict.NO_DATA,false,E.evaluate(plan(Rule.M_04,false,false,false),List.of()));
        var na=new Plan(Rule.M_04,"cfg","profile",FixtureHttpEvaluator.REVISION,NOW,NOW,true,false,false,"Explicit alias policy: none",List.of(),B,true,List.of());
        verdict(Verdict.NOT_APPLICABLE,true,E.evaluate(na,List.of()));
        assertThrows(IllegalArgumentException.class,()->new Plan(Rule.M_04,"cfg","profile",FixtureHttpEvaluator.REVISION,NOW,NOW,false,false,false,"not authorized",List.of(),B,true,List.of()));
    }

    @ParameterizedTest @ValueSource(ints={404,410}) void m08MissingUrisExpected(int status){
        var p=single("missing",ProbeKind.MISSING,"https://example.test/__missing_fixture__");
        verdict(Verdict.PASS,true,E.evaluate(plan(Rule.M_08,true,false,false,p),List.of(direct(p,status))));
    }
    @Test void m08MissingScopeAndSoft404() {
        var p=single("missing",ProbeKind.MISSING,"https://example.test/__missing_fixture__");
        var q=single("other",ProbeKind.MISSING,"https://example.test/catalog/__missing_fixture__");
        var ph=plan(Rule.M_08,true,false,false,p,q);
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(direct(p,200))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(http(p,Completion.POLICY_BLOCKED,null,hop(p.request().toString(),302,"/")))));
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(direct(p,404),direct(q,503))));
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(direct(p,401),direct(q,429))));
    }

    @Test void m10TlsRequiresTrustNameDatesAndHandshake() {
        var p=single("tls",ProbeKind.TLS,"https://example.test/");
        var ph=plan(Rule.M_10,true,false,false,p);
        verdict(Verdict.PASS,true,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",true,true,true,NOW.minusSeconds(10),NOW,EB))));
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",false,true,true,NOW.minusSeconds(20),NOW.minusSeconds(1),EB))));
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",false,true,true,NOW.plusSeconds(1),NOW.plusSeconds(20),EB))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",false,false,null,null,null,EB))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",false,null,false,null,null,EB))));
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",false,null,null,null,null,EB))));
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",true,true,null,null,null,EB))));
    }

    @Test void missingStaleDuplicateAndMismatchedProvenanceNeverPass() {
        var p=single("missing",ProbeKind.MISSING,"https://example.test/missing");
        var ph=plan(Rule.M_08,true,false,false,p);
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of()));
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(new HttpObservation(p.id(),p.request(),NOW.minusSeconds(3601),"stale",Completion.COMPLETE,List.of(hop(p.request().toString(),404)),null,EB))));
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(new HttpObservation(p.id(),u("https://other.test/missing"),NOW,"wrong",Completion.COMPLETE,List.of(hop("https://other.test/missing",404)),null,EB))));
        assertThrows(IllegalArgumentException.class,()->E.evaluate(ph,List.of(direct(p,404),direct(p,404))));
        assertThrows(IllegalArgumentException.class,()->E.evaluate(ph,List.of(direct(single("extra",ProbeKind.MISSING,"https://example.test/else"),404))));
        assertThrows(IllegalArgumentException.class,()->plan(Rule.M_02,true,false,false,pair("drop","http://example.test/p?q=1","https://example.test/p")));
    }

    @Test void metadataFreshnessAndScopeAreSeparateFromTraceFreshness() {
        var p=pair("slash","https://example.test/p","https://example.test/p/");
        var ph=plan(Rule.M_03,true,false,false,p);
        var stale=new CanonicalEvidence(p.expectedCanonical(),NOW.minusSeconds(7200),List.of(p.request()),
            p.expectedCanonical(),p.request(),NOW.minusSeconds(7200),false,true,true,"stale-metadata",true,EB);
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(good(p,301,stale))));
        var other=new CanonicalEvidence(u("https://other.test/p/"),NOW,List.of(p.request()),
            u("https://other.test/p/"),u("https://other.test/p"),NOW,false,true,true,"other-metadata",true,EB);
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(good(p,301,other))));
    }
    @Test void m01MissingApprovedMirrorsNeverPassAndKnownFailureSurvivesIncompleteScope() {
        var c=pair("same-host","http://example.test/p","https://example.test/p");
        var d=single("canonical",ProbeKind.CANONICAL,"https://example.test/p");
        var p=plan(Rule.M_01,true,false,false,c,d);
        verdict(Verdict.PARTIAL,false,E.evaluate(p,List.of(good(c,301,null),direct(d,200))));
        verdict(Verdict.FAIL,false,E.evaluate(plan(Rule.M_01,false,false,false,c,d),List.of(direct(c,200))));
        var absent=new Plan(Rule.M_01,"cfg","profile",FixtureHttpEvaluator.REVISION,NOW,NOW,false,false,false,null,List.of(c,d),B,false,List.of());
        verdict(Verdict.NO_DATA,false,E.evaluate(absent,List.of(direct(c,200))));
    }

    @Test void m03TruncatedCanonicalAndIndependentSitemapFailure() {
        var p=pair("slash","https://example.test/p","https://example.test/p/");
        var ph=plan(Rule.M_03,true,false,false,p);
        var truncated=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.expectedCanonical()),p.expectedCanonical(),p.request(),NOW,true,false,true,"truncated",false,EB);
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(good(p,301,truncated))));
        var conflict=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.request()),p.expectedCanonical(),p.request(),NOW,true,false,true,"conflict",false,EB);
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(good(p,301,conflict))));
        var sitemap=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.expectedCanonical()),p.expectedCanonical(),p.request(),NOW,true,true,true,"bad-sitemap",true,EB);
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(http(p,Completion.TRANSPORT_ERROR,sitemap,hop(p.request().toString(),301,p.expectedCanonical().toString())))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(new HttpObservation(p.id(),p.request(),NOW.minusSeconds(7200),"old-http",Completion.COMPLETE,List.of(),sitemap,EB))));
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,sitemap,hop(p.request().toString(),301,p.expectedCanonical().toString()),hop(p.expectedCanonical().toString(),503)))));
    }

    @Test void foreignPlanObservationAndMetadataCannotSupplyVerdicts() {
        var p=pair("slash","https://example.test/p","https://example.test/p/");
        var ph=plan(Rule.M_03,true,false,false,p);
        for(PlanBinding foreign:List.of(new PlanBinding("other","project","run",B.planHash()),
            new PlanBinding("tenant","other","run",B.planHash()),
            new PlanBinding("tenant","project","other",B.planHash()),
            new PlanBinding("tenant","project","run","b".repeat(64)))) {
            var foreignEvidence=new EvidenceBinding(foreign,"fixture","artifact");
            var meta=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(p.expectedCanonical()),p.expectedCanonical(),p.request(),NOW,true,false,true,"foreign",true,foreignEvidence);
            var o=good(p,301,meta);
            verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(o)));
            verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(new HttpObservation(p.id(),p.request(),NOW,"foreign",Completion.COMPLETE,o.hops(),null,foreignEvidence))));
        }
    }

    @Test void metadataEnvelopeWithoutUsableFactsIsNoData() {
        var p=pair("slash","https://example.test/p","https://example.test/p/");
        var ph=plan(Rule.M_03,true,false,false,p);
        var envelope=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(),p.expectedCanonical(),p.request(),NOW,null,null,false,"empty",false,EB);
        var result=E.evaluate(ph,List.of(http(p,Completion.TRANSPORT_ERROR,envelope)));
        verdict(Verdict.NO_DATA,false,result);
        assertFalse(result.probes().getFirst().evidenceIds().contains("empty"));
        var partialAbsence=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(),p.expectedCanonical(),p.request(),NOW,false,false,false,"incomplete-absence",false,EB);
        verdict(Verdict.NO_DATA,false,E.evaluate(ph,List.of(http(p,Completion.TRANSPORT_ERROR,partialAbsence))));
        var observedPresence=new CanonicalEvidence(p.expectedCanonical(),NOW,List.of(),p.expectedCanonical(),p.request(),NOW,true,null,false,"observed",false,EB);
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(http(p,Completion.TRANSPORT_ERROR,observedPresence))));
    }
    @Test void tlsContradictionNeverPasses() {
        var p=single("tls",ProbeKind.TLS,"https://example.test/");
        var ph=plan(Rule.M_10,true,false,false,p);
        var r=E.evaluate(ph,List.of(new TlsObservation(p.id(),p.request(),NOW,"tls",true,false,true,NOW.minusSeconds(1),NOW.plusSeconds(1),EB)));
        verdict(Verdict.FAIL,false,r);
        assertTrue(r.probes().getFirst().reasonCodes().contains("TLS_VERIFIED_FACTS_CONTRADICT_HANDSHAKE"));
    }
    @Test void incompleteHeadersWrongDestinationAndEmptyLocation() {
        var p=pair("https","http://example.test/p","https://example.test/p");
        var ph=plan(Rule.M_02,true,false,false,p);
        var wrong=new Hop(p.request(),301,List.of("https://other.test/p"),false);
        verdict(Verdict.FAIL,false,E.evaluate(ph,List.of(http(p,Completion.LIMIT_REACHED,null,wrong))));
        verdict(Verdict.FAIL,true,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,hop(p.request().toString(),301,"")))));
        var incomplete=new Hop(p.request(),301,List.of(p.expectedCanonical().toString()),false);
        verdict(Verdict.PARTIAL,false,E.evaluate(ph,List.of(http(p,Completion.COMPLETE,null,incomplete,hop(p.expectedCanonical().toString(),200)))));
    }
}
