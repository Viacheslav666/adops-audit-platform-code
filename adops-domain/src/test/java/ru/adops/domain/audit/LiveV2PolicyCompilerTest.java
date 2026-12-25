package ru.adops.domain.audit;
import org.junit.jupiter.api.Test;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.http.HttpEvidenceModel.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.audit.LiveV2PolicyCompiler.*;

class LiveV2PolicyCompilerTest {
    static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),S=UUID.randomUUID(),C=UUID.randomUUID(),R=UUID.randomUUID();
    static final String H="https://example.com/", A="http://example.com/", WWW="https://www.example.com/", B="http://www.example.com/", M=H+"missing", I=H+"index.php", PAGE=H+"page", SLASH=PAGE+"/", ROBOTS=H+"robots.txt", SM=H+"sitemap.xml";
    static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    static final LiveV2PolicyCompiler COMPILER=new LiveV2PolicyCompiler();
    static Input input(Set<String> urls,Set<String> selected,PolicyInput... policies){return new Input(W,P,S,"a".repeat(64),C,CatalogSnapshot.BASELINE,urls,selected,List.of(policies));}
    static PolicyInput mirrors(List<String> rows){return new PolicyInput("M-01",H,rows,null,null,null,null,null,null,null);}
    static PolicyInput pairs(String id,Pair... pairs){return new PolicyInput(id,null,null,List.of(pairs),null,null,null,null,null,null);}
    static PolicyInput missing(String url,Boolean confirmed){return new PolicyInput("M-08",null,null,null,url,confirmed,null,null,null,null);}
    static PolicyInput tls(String url){return new PolicyInput("M-10",null,null,null,null,null,url,null,null,null);}
    static PolicyInput robots(){return new PolicyInput("M-26",null,null,null,null,null,null,List.of(new RobotsPath(ROBOTS,PAGE,"Googlebot",true,true)),null,null);}
    static PolicyInput sitemap(){return new PolicyInput("M-27",null,null,null,null,null,null,null,new SitemapInput(List.of(SM),List.of(SM),List.of(PAGE),List.of(PAGE)),null);}
    static PolicyInput meta(){return new PolicyInput("M-28",null,null,null,null,null,null,null,null,List.of(new MetaPage(PAGE,List.of("Googlebot"))));}
    static AcquiredAuditEvaluator.AuditPlan plan(Frozen f){return COMPILER.materialize(f,R,"b".repeat(64),NOW.minusSeconds(30),NOW);}
    @Test void freezeExactMirrorsAndStableDigest(){
        var f=COMPILER.freeze(input(Set.of(H,A,WWW,B),Set.of("M-01","M-02","M-99"),mirrors(List.of(B,A,WWW)),pairs("M-02",new Pair(A,H))));
        assertEquals(4,f.acquisitionRoots().size());assertEquals(List.of(1,2,3,4),f.acquisitionRoots().stream().map(RootRow::ordinal).toList());
        assertEquals("UNIMPLEMENTED",f.rules().getLast().evaluatorRevision());assertNull(f.rules().getLast().policy());
        var reordered=COMPILER.freeze(input(Set.of(B,WWW,A,H),Set.of("M-99","M-02","M-01"),pairs("M-02",new Pair(A,H)),mirrors(List.of(WWW,B,A))));
        assertEquals(f.policySha256(),reordered.policySha256());assertEquals(f.rules(),reordered.rules());assertEquals(f.acquisitionRoots(),reordered.acquisitionRoots());
        assertEquals(f.policySha256(),COMPILER.restore(f.input(),f.rules(),f.acquisitionRoots()).policySha256());
        var materialized=plan(f);assertEquals("b".repeat(64),materialized.binding().planHash());assertEquals(R.toString(),materialized.binding().runId());
        assertEquals(2,materialized.httpRules().size());assertTrue(materialized.httpRules().stream().filter(x->x.rule()==Rule.M_02).findFirst().orElseThrow().canonryRequired());
        assertEquals(4,materialized.httpRules().stream().filter(x->x.rule()==Rule.M_01).findFirst().orElseThrow().expectedMirrorOrigins().size());
    }
    @Test void rootGuardsOnlyExplicitPairNoGeneralScope(){
        var f=COMPILER.freeze(input(Set.of(H,A,PAGE),Set.of("M-02"),pairs("M-02",new Pair(A,H))));
        var root=f.acquisitionRoots().getFirst();assertEquals(A,root.rootUrl());assertEquals(3,root.maxRedirects());
        var g=COMPILER.guardFor(f,R,"b".repeat(64),1,1000,2000);assertTrue(g.permits(URI.create(A)));assertTrue(g.permits(URI.create(H)));assertFalse(g.permits(URI.create(PAGE)));
        assertEquals(1000,g.limits().maxBodyBytes());assertEquals(2000,g.limits().totalTimeoutMs());assertEquals(4,g.limits().maxRequests());assertEquals(64,MAX_DNS_WIRE);
    }
    @Test void wrongVariantUnselectedUnknownAndMissingConfirmationRejected(){
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(M),Set.of("M-08"),missing(M,false))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(M),Set.of("M-08"),missing(M,null))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(M),Set.of("M-01"),missing(M,true))));
        var malformed=new PolicyInput("M-08",null,List.of(),null,M,true,null,null,null,null);
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(M),Set.of("M-08"),malformed)));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(M),Set.of("M-08"),missing(M,true),missing(M,true))));
    }
    @Test void mirrorsAndPairsCannotInferHostsPathsOrQuery(){
        for(var rows:List.of(List.of(A,WWW),List.of(A,WWW,WWW),List.of(A,WWW,H)))assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(H,A,WWW,B),Set.of("M-01"),mirrors(rows))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(A,PAGE),Set.of("M-02"),pairs("M-02",new Pair(A,PAGE)))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(A,H+"?"),Set.of("M-02"),pairs("M-02",new Pair(A,H+"?")))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(A),Set.of("M-02"),pairs("M-02",new Pair(A,H)))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(PAGE),Set.of("M-10"),tls(PAGE))));
    }
    @Test void differentPoliciesForSharedRootRejectConflictAndKnownMissingCannotBeRedirectEndpoint(){
        // http://example.com/index.php can be a scheme redirect or same-directory alias, but not both to different destinations.
        String from=A+"index.php",to=H+"index.php";
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(from,to,A),Set.of("M-02","M-04"),pairs("M-02",new Pair(from,to)),pairs("M-04",new Pair(from,A)))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(A,H),Set.of("M-02","M-08"),pairs("M-02",new Pair(A,H)),missing(A,true))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(Set.of(A,H),Set.of("M-02","M-08"),pairs("M-02",new Pair(A,H)),missing(H,true))));
    }
    @Test void explicitNoAliasIsNAAndOmittedPolicyNotMaterialized(){
        var f=COMPILER.freeze(input(Set.of(M),Set.of("M-04","M-08","M-10"),pairs("M-04"),missing(M,true)));
        var p=plan(f);assertEquals(2,p.httpRules().size());var alias=p.httpRules().stream().filter(x->x.rule()==Rule.M_04).findFirst().orElseThrow();assertEquals("NO_LEGACY_ALIAS_POLICY",alias.notApplicableReason());
        var result=new AcquiredAuditEvaluator().evaluate(p,List.of());assertEquals(Verdict.NOT_APPLICABLE,result.http().get(Rule.M_04).verdict());assertNull(result.http().get(Rule.M_10));
        assertNull(f.rules().stream().filter(x->x.ruleId().equals("M-10")).findFirst().orElseThrow().policy());
    }
    @Test void explicitIndexingSourcesAndRootsDeduplicated(){
        var f=COMPILER.freeze(input(Set.of(ROBOTS,PAGE,SM),Set.of("M-26","M-27","M-28"),robots(),sitemap(),meta()));
        assertEquals(3,f.acquisitionRoots().size());var p=plan(f);assertNotNull(p.robots());assertNotNull(p.sitemap());assertNotNull(p.meta());
        assertTrue(p.meta().pages().getFirst().renderedRequired());assertTrue(p.meta().pages().getFirst().canonryRequired());
        assertTrue(f.rules().stream().filter(x->x.ruleId().equals("M-26")).findFirst().orElseThrow().requiredSources().contains("GSC_INSPECTIONS"));
        var r=new AcquiredAuditEvaluator().evaluate(p,List.of());assertEquals(Verdict.NO_DATA,r.indexing().get(AcquiredAuditEvaluator.IndexRule.M_28).parentVerdict());
    }
    @Test void capsAndRestoreTamper(){
        var urls=new HashSet<String>(Set.of(H,A,WWW,B,M,I,PAGE,SLASH,ROBOTS,SM));
        assertThrows(IllegalArgumentException.class,()->COMPILER.freeze(input(urls,Set.of("M-01","M-08","M-04","M-26","M-27","M-28"),mirrors(List.of(A,WWW,B)),missing(M,true),pairs("M-04",new Pair(I,H)),robots(),sitemap(),meta())));
        var f=COMPILER.freeze(input(Set.of(M),Set.of("M-08"),missing(M,true)));
        assertThrows(IllegalArgumentException.class,()->COMPILER.restore(f.input(),f.rules(),List.of(new RootRow(1,M,List.of(M),3))));
        assertThrows(IllegalArgumentException.class,()->COMPILER.guardFor(f,R,"b".repeat(64),2,100,100));
        assertThrows(IllegalArgumentException.class,()->COMPILER.guardFor(f,R,"b".repeat(64),1,0,100));
    }
    @Test void policyShaBindsScopeAndTypedBooleanSemantics(){
        var f=COMPILER.freeze(input(Set.of(ROBOTS,PAGE),Set.of("M-26"),robots()));
        var blocked=new PolicyInput("M-26",null,null,null,null,null,null,List.of(new RobotsPath(ROBOTS,PAGE,"Googlebot",false,true)),null,null);
        assertNotEquals(f.policySha256(),COMPILER.freeze(input(Set.of(ROBOTS,PAGE),Set.of("M-26"),blocked)).policySha256());
        assertNotEquals(f.policySha256(),COMPILER.freeze(input(Set.of(ROBOTS,PAGE,H),Set.of("M-26"),robots())).policySha256());
    }
}
