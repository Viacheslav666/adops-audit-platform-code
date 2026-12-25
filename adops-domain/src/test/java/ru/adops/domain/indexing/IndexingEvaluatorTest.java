package ru.adops.domain.indexing;

import org.junit.jupiter.api.Test;
import java.net.URI;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import java.io.ByteArrayOutputStream;
import static org.junit.jupiter.api.Assertions.*;
import ru.adops.domain.http.HttpEvidenceModel.PlanBinding;
import ru.adops.domain.http.HttpEvidenceModel.EvidenceBinding;
import ru.adops.domain.http.HttpEvidenceModel.Verdict;
import static ru.adops.domain.indexing.IndexingEvidence.*;

class IndexingEvaluatorTest {
    private static final Instant NOW=Instant.parse("2026-12-23T12:00:00Z");
    private static final PlanBinding B=new PlanBinding("tenant","project","run","a".repeat(64));
    private static final EvidenceBinding E=new EvidenceBinding(B,"fixture","artifact");
    private static final Scope S=new Scope(B,NOW.minusSeconds(1),NOW,true,true);
    private static URI u(String s){return URI.create("https://example.test"+s);}
    private static Response r(URI uri,int status,String text){return new Response(uri,NOW,E,status,true,true,List.of(new Header("Content-Type","text/plain; charset=UTF-8")),text.getBytes(StandardCharsets.UTF_8));}
    private static Response html(String body,boolean complete,String...headers){
        var h=new ArrayList<Header>();h.add(new Header("Content-Type","text/html; charset=UTF-8"));for(String x:headers)h.add(new Header("X-Robots-Tag",x));
        return new Response(u("/p"),NOW,E,200,true,complete,h,body.getBytes(StandardCharsets.UTF_8));
    }
    private static final String NS=" xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\"";
    private static String map(String...urls){return "<urlset"+NS+">"+String.join("",Arrays.stream(urls).map(x->"<url><loc>"+x+"</loc></url>").toList())+"</urlset>";}
    private static String index(String...urls){return "<sitemapindex"+NS+">"+String.join("",Arrays.stream(urls).map(x->"<sitemap><loc>"+x+"</loc></sitemap>").toList())+"</sitemapindex>";}
    private static void v(Result r,Verdict local,Verdict parent,boolean complete){assertEquals(local,r.localVerdict());assertEquals(parent,r.parentVerdict());assertEquals(complete,r.localComplete());}
    private static RobotsEvaluator.PathPolicy path(String ua,String target,boolean allow,boolean required){return new RobotsEvaluator.PathPolicy(u("/robots.txt"),ua,u(target),allow,required);}
    @Test void robotsGroupsSpecificLongestTieWildcardAndParentGate(){
        var e=new RobotsEvaluator();var policies=List.of(path("Googlebot","/private/ok",true,true),path("googlebot","/private/x",false,true),path("other","/private/x",true,true),path("googlebot","/fish.php",false,true));
        var input="User-agent: *\nAllow: /\nUser-agent: Googlebot\nDisallow: /private/\nDisallow: /*.php$\nUser-agent: googlebot\nAllow: /private/ok\nDisallow: /private/ok\n";
        v(e.evaluate(S,policies,List.of(r(u("/robots.txt"),200,input))),Verdict.PASS,Verdict.PARTIAL,true);
        v(e.evaluate(S,List.of(path("Googlebot","/private/x",true,true)),List.of(r(u("/robots.txt"),200,input))),Verdict.FAIL,Verdict.FAIL,true);
    }
    @Test void robotsOptionalMissingVsRequiredAndUnknown(){
        var e=new RobotsEvaluator();var policy=List.of(path("googlebot","/p",true,false));
        v(e.evaluate(S,policy,List.of(r(u("/robots.txt"),404,""))),Verdict.PASS,Verdict.PARTIAL,true);
        v(e.evaluate(S,List.of(path("googlebot","/p",true,true)),List.of(r(u("/robots.txt"),404,""))),Verdict.FAIL,Verdict.FAIL,true);
        v(e.evaluate(S,policy,List.of(r(u("/robots.txt"),503,""))),Verdict.NO_DATA,Verdict.NO_DATA,false);
    }
    @Test void robotsEncodedOctetsAndTruncated(){
        var e=new RobotsEvaluator();var p=List.of(path("googlebot","/a%62?q=1",false,true));
        v(e.evaluate(S,p,List.of(r(u("/robots.txt"),200,"User-agent: *\nDisallow: /ab?q=1$"))),Verdict.PASS,Verdict.PARTIAL,true);
        var truncated=new Response(u("/robots.txt"),NOW,E,200,true,false,List.of(),"User-agent: *\nDisallow: /".getBytes());
        v(e.evaluate(S,p,List.of(truncated)),Verdict.NO_DATA,Verdict.NO_DATA,false);
    }
    private static SitemapEvaluator.Policy policy(int depth,int cap){
        return new SitemapEvaluator.Policy(S,Set.of(u("/sitemap.xml")),Set.of(u("/sitemap.xml"),u("/child.xml")),Set.of(u("/p"),u("/q")),Set.of(u("/p")),depth,4,10,cap);
    }
    private static SitemapEvaluator.PageFacts page(URI p,int status,Boolean noindex,URI canonical){
        return new SitemapEvaluator.PageFacts(p,NOW,E,status,canonical==null?null:List.of(canonical),canonical!=null,noindex);
    }
    @Test void robotsPlainErrorWrongMimeAndExplicitEmpty() {
        var e=new RobotsEvaluator();var p=List.of(path("googlebot","/p",true,true));
        v(e.evaluate(S,p,List.of(r(u("/robots.txt"),200,"Access denied"))),Verdict.NO_DATA,Verdict.NO_DATA,false);
        v(e.evaluate(S,p,List.of(r(u("/robots.txt"),200,"Error: denied"))),Verdict.NO_DATA,Verdict.NO_DATA,false);
        var wrongMime=new Response(u("/robots.txt"),NOW,E,200,true,true,List.of(new Header("Content-Type","text/html")),"User-agent: *\nAllow: /".getBytes());
        v(e.evaluate(S,p,List.of(wrongMime)),Verdict.NO_DATA,Verdict.NO_DATA,false);
        v(e.evaluate(S,p,List.of(r(u("/robots.txt"),200,""))),Verdict.PASS,Verdict.PARTIAL,true);
    }
    @Test void sitemapValidNestedGzipStillParentPartial()throws Exception{
        var e=new SitemapEvaluator();var gzip=new ByteArrayOutputStream();
        try(var out=new GZIPOutputStream(gzip)){out.write(map(u("/p").toString()).getBytes(StandardCharsets.UTF_8));}
        var child=new Response(u("/child.xml"),NOW,E,200,true,true,List.of(),gzip.toByteArray());
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,index(u("/child.xml").toString())),child),List.of(page(u("/p"),200,false,u("/p")))),Verdict.PASS,Verdict.PARTIAL,true);
        v(e.evaluate(policy(0,10000),List.of(r(u("/sitemap.xml"),200,index(u("/child.xml").toString())),child),List.of(page(u("/p"),200,false,u("/p")))),Verdict.PARTIAL,Verdict.PARTIAL,false);
    }
    @Test void sitemapDuplicatesMissingAndNoindex(){
        var e=new SitemapEvaluator();
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,map(u("/p").toString(),u("/p").toString()))),List.of(page(u("/p"),200,false,u("/p")))),Verdict.FAIL,Verdict.FAIL,true);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,map(u("/q").toString()))),List.of(page(u("/q"),200,false,u("/q")))),Verdict.FAIL,Verdict.FAIL,true);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,map(u("/p").toString()))),List.of(page(u("/p"),200,true,u("/q")))),Verdict.FAIL,Verdict.FAIL,true);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,map(u("/p").toString()))),List.of()),Verdict.PARTIAL,Verdict.PARTIAL,false);
    }
    @Test void sitemapRejectDtdMalformedCycleAndPrunesUnapproved(){
        var e=new SitemapEvaluator();
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,"<!DOCTYPE urlset [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><urlset"+NS+"><url><loc>&x;</loc></url></urlset>")),List.of()),Verdict.FAIL,Verdict.FAIL,false);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,"<broken")),List.of()),Verdict.FAIL,Verdict.FAIL,false);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,index(u("/sitemap.xml").toString()))),List.of()),Verdict.FAIL,Verdict.FAIL,false);
        v(e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,index("https://unapproved.test/child.xml")),r(URI.create("https://unapproved.test/child.xml"),200,map(u("/p").toString()))),List.of(page(u("/p"),200,false,u("/p")))),Verdict.PARTIAL,Verdict.PARTIAL,false);
    }
    @Test void sitemapEmptyInventoryAndReferringArtifacts(){
        var e=new SitemapEvaluator();
        for(String empty:List.of(map(),index())){
            var result=e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,empty)),List.of());
            v(result,Verdict.FAIL,Verdict.FAIL,true);
            assertTrue(result.findings().stream().anyMatch(f->f.reasons().contains("SITEMAP_EMPTY_REQUIRED_INVENTORY")));
        }
        var root=r(u("/sitemap.xml"),200,index(u("/child.xml").toString(),u("/child.xml").toString()));
        var child=r(u("/child.xml"),200,map(u("/p").toString()));
        var dup=e.evaluate(policy(2,10000),List.of(root,child),List.of(page(u("/p"),200,false,u("/p"))));
        assertTrue(dup.findings().stream().anyMatch(f->f.reasons().contains("DUPLICATE_SITEMAP_LOC")&&f.artifacts().contains("artifact")));
        var cycle=e.evaluate(policy(2,10000),List.of(r(u("/sitemap.xml"),200,index(u("/sitemap.xml").toString()))),List.of());
        assertTrue(cycle.findings().stream().anyMatch(f->f.reasons().contains("SITEMAP_CYCLE")&&f.artifacts().contains("artifact")));
    }
    @Test void sitemapGzipBoundAndForeignEvidence()throws Exception{
        var e=new SitemapEvaluator();var gzip=new ByteArrayOutputStream();
        try(var out=new GZIPOutputStream(gzip)){out.write((" ".repeat(10000)+map(u("/p").toString())).getBytes());}
        var compressed=new Response(u("/sitemap.xml"),NOW,E,200,true,true,List.of(),gzip.toByteArray());
        v(e.evaluate(policy(2,1000),List.of(compressed),List.of()),Verdict.NO_DATA,Verdict.NO_DATA,false);
        var foreign=new Response(u("/sitemap.xml"),NOW,new EvidenceBinding(new PlanBinding("other","project","run",B.planHash()),"fixture","foreign"),200,true,true,List.of(),map(u("/p").toString()).getBytes());
        v(e.evaluate(policy(2,10000),List.of(foreign),List.of()),Verdict.NO_DATA,Verdict.NO_DATA,false);
    }
    private static MetaRobotsEvaluator.PagePolicy meta(boolean external){return new MetaRobotsEvaluator.PagePolicy(u("/p"),Set.of("googlebot"),external,external);}
    @Test void metaStaticCleanAndProviderGate(){
        var e=new MetaRobotsEvaluator();var response=html("<!doctype html><html><head><meta name='robots' content='index, follow'></head></html>",true);
        v(e.evaluate(S,List.of(meta(false)),List.of(response)),Verdict.PASS,Verdict.PASS,true);
        v(e.evaluate(S,List.of(meta(true)),List.of(response)),Verdict.PASS,Verdict.PARTIAL,true);
    }
    @Test void metaCommentsScriptsTemplateAndAgentScopes(){
        var e=new MetaRobotsEvaluator();
        var response=html("<html><head><!-- <meta name='robots' content='noindex'> --><script>var x=\"<meta name='robots' content='noindex'>\";</script><template><meta name='robots' content='noindex'></template><meta name='bingbot' content='noindex'></head></html>",true,"bingbot: noindex","Googlebot: index");
        v(e.evaluate(S,List.of(meta(false)),List.of(response)),Verdict.PASS,Verdict.PASS,true);
        var conflict=html("<meta NAME='RoBoTs' CONTENT='none'>",true,"index","Googlebot: follow");
        v(e.evaluate(S,List.of(meta(false)),List.of(conflict)),Verdict.FAIL,Verdict.FAIL,true);
    }
    @Test void metaAmbiguousHtmlTokenizerNeverPasses(){
        var e=new MetaRobotsEvaluator();
        for(String tricky:List.of("<script>x</script foo><meta name=robots content=noindex><script></script>",
            "<!--><meta name=robots content=noindex><!-- -->","<!---><meta name=robots content=noindex><!-- -->",
            "<!-- hi --!><meta name=robots content=noindex><!-- -->",
            "<script><!--<script>x</script><meta name=robots content=noindex></script>")){
            v(e.evaluate(S,List.of(meta(false)),List.of(html(tricky,true))),Verdict.PARTIAL,Verdict.PARTIAL,false);
        }
    }
    @Test void metaMalformedAttributeQuoteCannotHideNoindex(){
        var e=new MetaRobotsEvaluator();
        for(String tricky:List.of("<div a=x' > <meta name=robots content=noindex> '>",
            "<div a=x\" > <meta name=robots content=noindex> \">",
            "<div a=x` > <meta name=robots content=noindex> `>",
            "<div a=x= > <meta name=robots content=noindex> >",
            "<div a'x > <meta name=robots content=noindex> '>",
            "<div a='x'b=y > <meta name=robots content=noindex> >",
            "<div a= > <meta name=robots content=noindex>")) {
            v(e.evaluate(S,List.of(meta(false)),List.of(html(tricky,true))),Verdict.PARTIAL,Verdict.PARTIAL,false);
        }
        var legitimate=html("<div a=\"x > <meta name=robots content=noindex> y\"><meta name=robots content=index></div>",true);
        v(e.evaluate(S,List.of(meta(false)),List.of(legitimate)),Verdict.PASS,Verdict.PASS,true);
        var known=html("<meta name=robots content=noindex><div a=x' > <meta name=robots content=index> '>",true);
        v(e.evaluate(S,List.of(meta(false)),List.of(known)),Verdict.FAIL,Verdict.FAIL,false);
    }
    @Test void metaKnownFailSurvivesTruncationAndRepeatedHeader(){
        var e=new MetaRobotsEvaluator();
        v(e.evaluate(S,List.of(meta(false)),List.of(html("<html><head>",false,"googlebot: noindex","index"))),Verdict.FAIL,Verdict.FAIL,false);
        v(e.evaluate(S,List.of(meta(false)),List.of(html("<html><head>",false))),Verdict.PARTIAL,Verdict.PARTIAL,false);
    }
}
