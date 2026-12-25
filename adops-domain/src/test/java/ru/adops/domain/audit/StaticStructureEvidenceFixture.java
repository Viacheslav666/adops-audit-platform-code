package ru.adops.domain.audit;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static ru.adops.domain.audit.StaticStructureEvidence.*;

public final class StaticStructureEvidenceFixture {
    private static final String ROOT="https://audit.example/";
    static Policy policy(Map<String,String> rel,Set<String> sitemap,PathPolicy path,Set<String> anchors,List<BreadcrumbItem> items,ImagePolicy image,boolean hidden,Map<String,Set<RelToken>> external,Map<String,String> alternates,SnippetPolicy snippet,Map<String,Map<SignalCategory,SignalValue>> signals){
        return new Policy(rel,sitemap,path,anchors,items,image,hidden,external,alternates,snippet,signals);
    }
    static StaticContentEvidence.Response response(String url,String media,String body,boolean complete,StaticHtmlEvidence.Header... extra){
        var headers=new ArrayList<StaticHtmlEvidence.Header>();headers.add(new StaticHtmlEvidence.Header("Content-Type",media));headers.addAll(List.of(extra));
        return new StaticContentEvidence.Response(url,true,true,200,true,complete,headers,body.getBytes(StandardCharsets.UTF_8));
    }
    static Result html(String html,Policy p){return extract(response(ROOT,"text/html; charset=utf-8",html,true),p);}
    static void check(boolean yes){if(!yes)throw new AssertionError();}
    static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected "+expected+", got "+actual);}
    static void verdict(Result r,String id,LocalVerdict expected){eq(expected,r.findings().get(id).verdict());check(!r.findings().get(id).complete());check(!r.parentMetricPassAuthorized());}
    static void invalid(Runnable f){try{f.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException ok){}}
    static String script(String text){return "<script type='application/ld+json'>"+text+"</script>";}
    static void relative(){
        var p=policy(Map.of(sha256("../wrong"),sha256(ROOT+"right"),sha256("/ok"),sha256(ROOT+"ok"),sha256("relative%2F"),sha256(ROOT+"ok")),null,null,null,null,null,false,null,null,null,null);
        var r=extract(response(ROOT+"section/page","text/html","<a href='../wrong'>One</a><a href='/ok'>Two</a><a href='relative%2F'>Three</a><a href='https://other.example/x'>Four</a>",true),p);
        eq(new RelativeFacts(3,3,1,1,1,false),r.relative());verdict(r,"M-22",LocalVerdict.FAIL);check(!r.toString().contains("../wrong"));
        var base=html("<head><base href='/catalog/'></head><a href='../wrong'>One</a>",p);
        eq(1,base.relative().mismatchedTarget());verdict(base,"M-22",LocalVerdict.FAIL);
        var cross=html("<head><base href='https://other.example/'></head><a href='../wrong'>One</a>",p);eq(0,cross.relative().mismatchedTarget());check(cross.relative().baseAmbiguous());verdict(cross,"M-22",LocalVerdict.PARTIAL);
        var multiple=html("<head><base href='/a/'><base href='/b/'></head><a href='/ok'>One</a>",p);eq(1,multiple.relative().unsupportedExpected());verdict(multiple,"M-22",LocalVerdict.PARTIAL);
        var wrongHash=html("<a href='/not-listed'>No</a>",p);eq(0,wrongHash.relative().matchedExpected());verdict(wrongHash,"M-22",LocalVerdict.PARTIAL);
        var duplicate=html("<a href='/ok'>One</a><a href='/ok'>Two</a>",p);eq(2,duplicate.relative().unsupportedExpected());eq(0,duplicate.relative().mismatchedTarget());verdict(duplicate,"M-22",LocalVerdict.PARTIAL);
        var malformedHead=html("<body></body><head><base href='/catalog/'></head><a href='../wrong'>X</a>",p);verdict(malformedHead,"M-22",LocalVerdict.NO_DATA);
        var implicitBody=html("<html>text<head><base href='/catalog/'></head><a href='../wrong'>X</a></html>",p);verdict(implicitBody,"M-22",LocalVerdict.NO_DATA);
        var rootEscape=html("<a href='../wrong'>One</a>",p);eq(0,rootEscape.relative().mismatchedTarget());verdict(rootEscape,"M-22",LocalVerdict.PARTIAL);
    }
    static void sitemap(){
        var p=policy(null,Set.of(sha256(ROOT+"a"),sha256(ROOT+"b")),null,null,null,null,false,null,null,null,null);
        var r=html("<a href='/a'>A</a><a href='a'>A2</a><a href='https://audit.example/b'>B</a><a href='https://other.example/c'>C</a><a href='/frag#x'>X</a>",p);
        eq(new HtmlSitemapFacts(5,3,2,2,2),r.htmlSitemap());verdict(r,"M-29",LocalVerdict.PARTIAL);
        var missing=html("<p>No links</p>",p);eq(0,missing.htmlSitemap().distinctMatchedSections());verdict(missing,"M-29",LocalVerdict.PARTIAL);
    }
    static void path(){
        var p=policy(null,null,new PathPolicy(1,10,Set.of(sha256("brand"))),null,null,null,false,null,null,null,null);
        var r=extract(response(ROOT+"brand-brand/green_green","text/html","<p>Text</p>",true),p);
        eq(new UrlPathFacts(24,2,1,2,true,true,2),r.urlPath());verdict(r,"M-32",LocalVerdict.PARTIAL);
        var unknown=extract(response(ROOT+"bad+path","text/html","<p>Text</p>",true),p);
        verdict(unknown,"M-32",LocalVerdict.NO_DATA);
    }
    static void anchors(){
        var p=policy(null,null,null,Set.of(normalizedAnchorHash("  MORE\t details  ")),null,null,false,null,null,null,null);
        var r=html("<a href='/x'>More <span>details</span></a><a href='/y' aria-label='private'><img alt='private alt' src='/x.png'></a>"
            +"<a href='/z' aria-labelledby='ref'>X &amp; Y</a><a href='https://other.example/'>Other</a>",p);
        eq(new AnchorFacts(3,1,1,1,1,1,1),r.anchors());verdict(r,"M-39",LocalVerdict.PARTIAL);check(!r.toString().contains("private alt"));
        verdict(html("<a href='/x'><select><option>More</option></select></a>",p),"M-39",LocalVerdict.NO_DATA);
    }
    static void breadcrumbs(){
        var p=policy(null,null,null,null,List.of(new BreadcrumbItem(1,sha256(ROOT),sha256("Home")),new BreadcrumbItem(2,sha256(ROOT+"section"),sha256("Section"))),null,false,null,null,null,null);
        String payload="{\"@context\":\"https://schema.org\",\"@graph\":[{\"@type\":\"BreadcrumbList\",\"itemListElement\":[{\"@type\":\"ListItem\",\"position\":1,\"name\":\"Home\",\"item\":\"https://audit.example/\"},{\"@type\":\"ListItem\",\"position\":2,\"name\":\"Private mismatch\",\"item\":\"https://audit.example/section\"}]}]}";
        var r=html(script(payload),p);eq(new BreadcrumbFacts(1,1,2,2,1,1,0,0,false),r.breadcrumbs());verdict(r,"M-40",LocalVerdict.PARTIAL);
        check(!r.toString().contains("Private mismatch"));var d=html(script(payload)+script(payload),p);eq(2,d.breadcrumbs().applicableLists());eq(0,d.breadcrumbs().comparableItems());verdict(d,"M-40",LocalVerdict.PARTIAL);
        var invalid=html(script("{bad json}"),p);eq(1,invalid.breadcrumbs().invalidJson());verdict(invalid,"M-40",LocalVerdict.PARTIAL);
        var deep=html(script("[".repeat(65)+"0"+"]".repeat(65)),p);check(deep.breadcrumbs().jsonCapped());verdict(deep,"M-40",LocalVerdict.PARTIAL);
        invalid(()->policy(null,null,null,null,List.of(new BreadcrumbItem(2,sha256(ROOT),sha256("x"))),null,false,null,null,null,null));
    }
    static void images(){
        var p=policy(null,null,null,null,null,new ImagePolicy(1,2,Set.of(sha256("/logo.svg"))),false,null,null,null,null);
        var r=html("<img src='/logo.svg' alt='logo'><img src='/product' alt='green green, red, blue' title='Title'><img src='/other' alt='&amp;' title='private'>",p);
        eq(new ImageAttributeFacts(3,1,3,1,1,1),r.imageAttributes());verdict(r,"M-42",LocalVerdict.PARTIAL);check(!r.toString().contains("green"));
    }
    static void hidden(){
        var p=policy(null,null,null,null,null,null,true,null,null,null,null);
        var r=html("<div hidden style='display: none; visibility: hidden;display:none' aria-hidden='true'>Private content</div><span style='display:none!important'>X</span><p style='background: url(x)'>Y</p>",p);
        eq(new HiddenFacts(1,2,1,1,2),r.hidden());verdict(r,"M-43",LocalVerdict.PARTIAL);check(!r.toString().contains("Private content"));
        verdict(html("<template><div hidden>X</div></template>",p),"M-43",LocalVerdict.NO_DATA);
    }
    static void external(){
        var p=policy(null,null,null,null,null,null,false,Map.of(sha256("https://partner.example/item"),Set.of(RelToken.SPONSORED,RelToken.NOFOLLOW)),null,null,null);
        var r=html("<a href='https://partner.example/item' rel='SPONSORED NoFollow'>One</a><a href='https://partner.example/item' rel='ugc'>Two</a>"
            +"<a href='https://partner.example/item' rel='&amp;'>Three</a><a href='https://unregistered.example/'>Other</a><a href='/x'>Local</a>",p);
        eq(new ExternalFacts(4,3,1,1,1),r.external());verdict(r,"M-45",LocalVerdict.PARTIAL);check(!r.toString().contains("partner.example"));
    }
    static void hreflang(){
        var p=policy(null,null,null,null,null,null,false,null,Map.of("en",sha256(ROOT+"en"),"el",sha256(ROOT+"el")),null,null);
        var r=extract(response(ROOT,"text/html","<head><link rel='alternate' hreflang='en' href='https://audit.example/en'><link rel='alternate' hreflang='el' href='https://audit.example/wrong'></head>",true,
            new StaticHtmlEvidence.Header("Link","<https://audit.example/en>; rel=\"alternate\"; hreflang=en, <https://audit.example/el>; rel=alternate; hreflang=\"el\""),
            new StaticHtmlEvidence.Header("Link","<https://audit.example/x>; rel=\"alternate, next\"; hreflang=en")),p);
        eq(new HreflangFacts(2,2,4,3,1,2,1),r.hreflang());verdict(r,"M-49",LocalVerdict.PARTIAL);
        var anchor=extract(response(ROOT,"text/html","<p>Text</p>",true,new StaticHtmlEvidence.Header("Link","<https://audit.example/en>; rel=alternate; hreflang=en; anchor=other")),p);eq(0,anchor.hreflang().matchedLanguage());eq(1,anchor.hreflang().unsupported());
        invalid(()->policy(null,null,null,null,null,null,false,null,Map.of("EN-us",sha256(ROOT)),null,null));
    }
    static void snippet(){
        var p=policy(null,null,null,null,null,null,false,null,null,new SnippetPolicy(true,true,20,true),null);
        var r=extract(response(ROOT,"text/html","<head><meta name='robots' content='max-snippet:50'><meta name='googlebot' content='max-snippet:-1'></head>"
            +"<div data-nosnippet='false'>Private</div><span data-nosnippet>Private</span><p data-nosnippet>Not supported</p>",true,
            new StaticHtmlEvidence.Header("X-Robots-Tag","googlebot: max-snippet:0, noindex"),new StaticHtmlEvidence.Header("X-Robots-Tag","otherbot: noindex"),
            new StaticHtmlEvidence.Header("X-Robots-Tag","googlebot: max-snippet:20, otherbot:nosnippet")),p);
        eq(new SnippetFacts(2,1,true,true,0,true,2,1,true),r.snippets());verdict(r,"M-67",LocalVerdict.PARTIAL);
        var onlyMin=policy(null,null,null,null,null,null,false,null,null,new SnippetPolicy(false,false,1,false),null);
        check(html("<head><meta name='robots' content='nosnippet'></head>",onlyMin).snippets().policyMismatchCandidate());
        var empty=html("<p>Text</p>",p);check(!empty.snippets().policyMismatchCandidate());eq(null,empty.snippets().minMaxSnippet());verdict(empty,"M-67",LocalVerdict.PARTIAL);
        var scoped=extract(response(ROOT,"text/html","<p>Text</p>",true,new StaticHtmlEvidence.Header("X-Robots-Tag","otherbot: noindex, nosnippet")),p);
        check(!scoped.snippets().nosnippetObserved());check(!scoped.snippets().noindexObserved());
    }
    static void signals(){
        var p=policy(null,null,null,null,null,null,false,null,null,null,Map.of("*",Map.of(SignalCategory.SEARCH,SignalValue.YES,SignalCategory.AI_INPUT,SignalValue.NO,SignalCategory.AI_TRAIN,SignalValue.NO),
            "googlebot",Map.of(SignalCategory.SEARCH,SignalValue.YES)));
        var r=extract(response(ROOT+"robots.txt","text/plain; charset=UTF-8","User-Agent: *\nContent-Signal: search=yes, ai-train=no, use=reference\nAllow: /\n"
            +"Content-Signal: ai-train=yes, search=yes, unknown=value\nUser-Agent: Googlebot\nContent-Signal: search=no\n",true),p);
        eq(new ContentSignalFacts(2,3,5,1,1,1,1,1,2),r.contentSignals());verdict(r,"M-71",LocalVerdict.PARTIAL);
        var missing=extract(response(ROOT+"robots.txt","text/plain","User-agent: *\nDisallow: /",true),p);
        eq(4,missing.contentSignals().unspecifiedExpected());verdict(missing,"M-71",LocalVerdict.PARTIAL);
        var wrong=extract(response(ROOT,"text/plain","User-agent: *\nContent-Signal: search=yes",true),p);verdict(wrong,"M-71",LocalVerdict.NO_DATA);eq(0,wrong.contentSignals().unspecifiedExpected());
        var capped=extract(response(ROOT+"robots.txt","text/plain","#x\n".repeat(MAX_ROBOTS_LINES+1),true),p);verdict(capped,"M-71",LocalVerdict.NO_DATA);eq(0,capped.contentSignals().unspecifiedExpected());
    }
    static void limits(){
        var p=policy(Map.of(sha256("/wrong"),sha256(ROOT+"right")),Set.of(sha256(ROOT)),null,null,null,null,false,null,null,null,null);
        var r=html("<a href='/wrong'>Local</a><template><a href='/wrong'>No</a></template>",p);
        verdict(r,"M-22",LocalVerdict.NO_DATA);eq(11,r.findings().size());check(r.findings().values().stream().noneMatch(Finding::complete));
        var incomplete=extract(response(ROOT,"text/html","<a href='/wrong'>Local</a>",false),p);verdict(incomplete,"M-22",LocalVerdict.NO_DATA);
        var cap=html("<a href='/wrong'>X</a>".repeat(MAX_REFS+1),p);check(cap.relative().relativeDeclarations()<=MAX_REFS);verdict(cap,"M-22",LocalVerdict.NO_DATA);
        var deep=html("<div>".repeat(65)+"</div>".repeat(65),p);verdict(deep,"M-29",LocalVerdict.NO_DATA);
        var invalid=extract(new StaticContentEvidence.Response(ROOT,true,true,200,true,true,List.of(new StaticHtmlEvidence.Header("Content-Type","text/html")),new byte[]{(byte)0xff}),p);
        eq(BodyState.INVALID_UTF8,invalid.bodyState());verdict(invalid,"M-22",LocalVerdict.NO_DATA);
        check(supportsTarget(ROOT));check(!supportsTarget(ROOT+"x&y"));check(!supportsTarget(ROOT+"x%20y"));
        var raw=html("<a href='/wrong'>Local</a>",policy(null,null,null,null,null,null,false,null,null,null,null));verdict(raw,"M-22",LocalVerdict.NO_DATA);
    }
    public static void main(String[] args){relative();sitemap();path();anchors();breadcrumbs();images();hidden();external();hreflang();snippet();signals();limits();System.out.println("12 static-structure fixture groups passed");}
}

