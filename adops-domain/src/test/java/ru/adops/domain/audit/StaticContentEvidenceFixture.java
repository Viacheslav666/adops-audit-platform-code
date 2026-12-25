package ru.adops.domain.audit;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static ru.adops.domain.audit.StaticContentEvidence.*;

public final class StaticContentEvidenceFixture {
    private static final String ROOT="https://audit.example/";
    static Policy policy(Set<String> hrefs,boolean headings,boolean emphasis,SchemaTemplate schema,ContactPolicy tel,ContactPolicy mail,CompanyPolicy company,Boolean llms,ResourcePolicy resources){
        return new Policy(hrefs,headings,emphasis,schema,tel,mail,company,llms,resources);
    }
    static Response response(String url,int status,String type,String body,boolean complete){
        return new Response(url,true,true,status,true,complete,List.of(new StaticHtmlEvidence.Header("content-type",type)),body.getBytes(StandardCharsets.UTF_8));
    }
    static Result html(String html,Policy p){return extract(response(ROOT,200,"text/html; charset=UTF-8",html,true),p);}
    static void check(boolean yes){if(!yes)throw new AssertionError();}
    static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected "+expected+", got "+actual);}
    static void verdict(Result r,String id,LocalVerdict expected){eq(expected,r.findings().get(id).verdict());check(!r.findings().get(id).complete());check(!r.parentMetricPassAuthorized());}
    static void throwsIllegal(Runnable f){try{f.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException ok){}}
    static void links(){
        var p=policy(Set.of(sha256("/bad%GG"),sha256("/caf%C3%28"),sha256("/a%2520"),sha256("https://else.example/%GG"),sha256("/ok?foo=bar")),false,false,null,null,null,null,null,null);
        var r=html("<a href='/bad%GG'>a</a><a href='/caf%C3%28'>b</a><a href='/a%2520'>c</a><a href='https://else.example/%GG'>d</a><a href='/ok?foo=bar'>e</a><a href='/unlisted%ZZ'>f</a>",p);
        eq(new LinkFacts(6,5,2,2,1),r.links());verdict(r,"M-30",LocalVerdict.FAIL);
        var a=html("<base href='https://else.example/'><a href='/bad%GG'>a</a>",p);verdict(a,"M-30",LocalVerdict.PARTIAL);
        var b=html("<a href='/a%2520'>a</a>",p);verdict(b,"M-30",LocalVerdict.PARTIAL);
        var suspicious=policy(Set.of(sha256("/a\\b"),sha256("/nul%00"),sha256("/encoded%5Cslash")),false,false,null,null,null,null,null,null);
        var suspiciousResult=html("<a href='/a\\b'>x</a><a href='/nul%00'>y</a><a href='/encoded%5Cslash'>z</a>",suspicious);
        eq(0,suspiciousResult.links().malformedExpected());eq(3,suspiciousResult.links().unsupportedExpected());verdict(suspiciousResult,"M-30",LocalVerdict.PARTIAL);
        check(!r.toString().contains("bad%GG"));check(!r.toString().contains("else.example"));
    }
    static void headings(){
        var p=policy(null,true,false,null,null,null,null,null,null);
        var r=html("<h1>A</h1><h3><span></span></h3><h2>B</h2><h6>C</h6>",p);
        eq(List.of(1,1,1,0,0,1),r.headings().levelCounts());eq(1,r.headings().emptyHeadings());eq(2,r.headings().downwardLevelSkips());verdict(r,"M-36",LocalVerdict.PARTIAL);
        verdict(html("<select><h1>A</h1></select>",p),"M-36",LocalVerdict.NO_DATA);
        verdict(html("<h1>A<h2>B</h2></h1>",p),"M-36",LocalVerdict.NO_DATA);
    }
    static void emphasis(){
        var p=policy(null,false,true,null,null,null,null,null,null);
        var r=html("<p><strong>A <em>B</em></strong></p><p><b>Part</b>ial <em>C</em> D</p><p>Normal</p>",p);
        eq(new EmphasisFacts(3,2,1,6,3),r.emphasis());verdict(r,"M-44",LocalVerdict.PARTIAL);
        verdict(html("<p>A &nbsp; B</p>",p),"M-44",LocalVerdict.NO_DATA);
        verdict(html("<p><b>A</p></b>",p),"M-44",LocalVerdict.NO_DATA);
    }
    static String script(String json){return "<script type='application/ld+json'>"+json+"</script>";}
    static void schema(){
        var p=policy(null,false,false,new SchemaTemplate(SchemaType.Article,Set.of(Property.HEADLINE)),null,null,null,null,null);
        var r=html(script("{\"@context\":\"https://schema.org\",\"@type\":\"Article\",\"headline\":true}"),p);
        eq(1,r.schema().applicableItems());eq(1,r.schema().wrongTypeProperties());verdict(r,"M-48b",LocalVerdict.PARTIAL);
        var a=html(script("{\"@context\":\"https://schema.org\",\"@type\":\"Article\",\"headline\":\"private value\"}"),p);
        eq(0,a.schema().wrongTypeProperties());check(!a.toString().contains("private value"));verdict(a,"M-48b",LocalVerdict.PARTIAL);
        verdict(html(script("{bad json}"),p),"M-48b",LocalVerdict.FAIL);
        var duplicate=html(script("{\"@context\":\"https://schema.org\",\"@type\":\"Article\",\"headline\":\"one\",\"headline\":\"two\"}"),p);
        eq(0,duplicate.schema().invalidJson());eq(1,duplicate.schema().unsupportedJson());verdict(duplicate,"M-48b",LocalVerdict.PARTIAL);
        verdict(html(script("{bad json}"),policy(null,false,false,null,null,null,null,null,null)),"M-48b",LocalVerdict.NO_DATA);
        throwsIllegal(()->new SchemaTemplate(SchemaType.Event,Set.of(Property.HEADLINE)));
        var q=policy(null,false,false,new SchemaTemplate(SchemaType.Product,Set.of(Property.OFFER_PRICE)),null,null,null,null,null);
        eq(0,html(script("{\"@context\":\"https://schema.org\",\"@type\":\"Product\",\"offers\":{\"@type\":\"Offer\",\"price\":1.25}}"),q).schema().wrongTypeProperties());
        var wrong=html(script("{\"@context\":\"https://schema.org\",\"@type\":\"Product\",\"offers\":{\"@type\":\"Offer\",\"price\":-1}}"),q);
        eq(1,wrong.schema().wrongTypeProperties());verdict(wrong,"M-48b",LocalVerdict.PARTIAL);
        String deep="[".repeat(65)+"0"+"]".repeat(65);var oversized=html(script(deep),p);verdict(oversized,"M-48b",LocalVerdict.PARTIAL);check(oversized.schema().jsonNodes()<=MAX_JSON_NODES);check(oversized.schema().jsonCapped());
    }
    static void contacts(){
        var tp=new ContactPolicy(Set.of(canonicalTelephoneSha256("tel:+1-202-555-0101;ext=42")));
        var mp=new ContactPolicy(Set.of(canonicalMailtoSha256("mailto:Case+tag@EXAMPLE.COM")));
        var p=policy(null,false,false,null,tp,mp,null,null,null);
        var r=html("<a href='tel:+1(202)555.0101;ext=42'>A</a><a href='tel:+12025550102'>B</a><a href='tel:1234'>C</a><a href='tel:+0'>D</a>"
            +"<a href='mailto:Case%2Btag@example.com'> E</a><a href='mailto:case+tag@example.com'>F</a><a href='mailto:Case+tag@example.com?subject=x'>G</a><a href='mailto:no-at'>H</a>",p);
        eq(new ContactFacts(4,1,1,1,1),r.telephone());eq(new ContactFacts(4,1,1,1,1),r.mailto());verdict(r,"M-54",LocalVerdict.PARTIAL);verdict(r,"M-55",LocalVerdict.PARTIAL);
        check(!r.toString().contains("202555"));check(!r.toString().contains("example.com"));
        throwsIllegal(()->canonicalMailtoSha256("mailto:a@\u212A.example"));throwsIllegal(()->canonicalMailtoSha256("mailto:a@%E2%84%AA.example"));
        throwsIllegal(()->canonicalMailtoSha256("mailto:a@example.com/path"));throwsIllegal(()->canonicalMailtoSha256("mailto:a@example.com:443"));
        throwsIllegal(()->canonicalMailtoSha256("mailto:a@example.com%3Fquery"));throwsIllegal(()->canonicalMailtoSha256("mailto:a@example.com%23fragment"));
        throwsIllegal(()->canonicalTelephoneSha256("tel:5551234"));throwsIllegal(()->canonicalMailtoSha256("mailto:test@example.com?body=private"));
    }
    static void company(){
        var cp=new CompanyPolicy(SchemaType.Organization,canonicalCompanyIdentitySha256("https://audit.example/#org"),
            Map.of(CompanyField.NAME,canonicalCompanyFactSha256(CompanyField.NAME,"Expected Ltd"),CompanyField.EMAIL,canonicalCompanyFactSha256(CompanyField.EMAIL,"a@example.com")));
        var p=policy(null,false,false,null,null,null,cp,null,null);
        String item="{\"@context\":\"https://schema.org\",\"@type\":\"Organization\",\"@id\":\"https://audit.example/#org\",\"name\":\"Actual Ltd\",\"email\":\"a@example.com\"}";
        var r=html(script(item),p);eq(new CompanyFacts(1,1,2,1,1,0,0,true,true),r.company());verdict(r,"M-72",LocalVerdict.FAIL);
        var a=html(script(item)+script(item),p);eq(2,a.company().identityMatches());check(!a.company().uniqueIdentityComparable());verdict(a,"M-72",LocalVerdict.PARTIAL);
        var b=html(script(item.replace("https://schema.org","https://untrusted.example/context")),p);verdict(b,"M-72",LocalVerdict.PARTIAL);
        var c=html(script(item.replace("\"Actual Ltd\"","{\"@value\":\"Actual Ltd\"}")),p);verdict(c,"M-72",LocalVerdict.PARTIAL);
        var merged=html(script(item)+script("{\"@context\":\"https://schema.org\",\"@id\":\"https://audit.example/#org\",\"name\":\"Expected Ltd\"}"),p);verdict(merged,"M-72",LocalVerdict.PARTIAL);
        var relative=html(script(item)+script("{\"@context\":\"https://schema.org\",\"@id\":\"/#org\",\"name\":\"Expected Ltd\"}"),p);check(!relative.company().allIdsCanonicalAbsolute());verdict(relative,"M-72",LocalVerdict.PARTIAL);
        check(!r.toString().contains("Actual Ltd"));check(!r.toString().contains("a@example.com"));
    }
    static void llms(){
        var p=policy(null,false,false,null,null,null,null,true,null);
        verdict(extract(response(ROOT+"llms.txt",404,"text/plain","missing",false),p),"M-73",LocalVerdict.FAIL);
        verdict(extract(response(ROOT+"llms.txt",200,"text/html","<!doctype html><html></html>",true),p),"M-73",LocalVerdict.FAIL);
        var r=extract(response(ROOT+"llms.txt",200,"text/plain","# Example\n- [Guide](/guide)",true),p);
        eq(new LlmsFacts(200,true,false,true,1,1,false),r.llms());verdict(r,"M-73",LocalVerdict.PARTIAL);
        verdict(extract(response(ROOT+"llms.txt",200,"text/html","<!doctype html><html></html>",false),p),"M-73",LocalVerdict.PARTIAL);
        verdict(extract(response(ROOT,404,"text/plain","missing",true),p),"M-73",LocalVerdict.NO_DATA);
        verdict(extract(response(ROOT+"llms.txt",404,"text/plain","missing",true),policy(null,false,false,null,null,null,null,false,null)),"M-73",LocalVerdict.PARTIAL);
    }
    static void resources(){
        var p=policy(null,false,false,null,null,null,null,null,new ResourcePolicy(Set.of(ROOT,"https://cdn.example/")));
        var r=html("<script src='/app.js'></script><img srcset='https://cdn.example/img 1x, https://other.example/img 2x' src='/img'>"
            +"<iframe src='https://other.example/embed'></iframe><link rel='stylesheet' href='https://cdn.example/main.css'>",p);
        eq(new ResourceFacts(6,6,4,2,0,false),r.resources());verdict(r,"X-02",LocalVerdict.PARTIAL);
        var a=html("<base href='https://other.example/'><img src='/img'>",p);check(a.resources().unsupportedBase());eq(0,a.resources().classified());
        var b=html("<img src='https://user:pass@other.example/x'><img srcset='data:image/png;base64,abc 1x'><img src='https://other.example/#fragment'>",p);
        eq(0,b.resources().classified());eq(3,b.resources().unsupported());
        throwsIllegal(()->new ResourcePolicy(Set.of("null/")));throwsIllegal(()->new ResourcePolicy(Set.of("https://other.example:444/")));
        check(!r.toString().contains("other.example"));
    }
    static void boundaries(){
        var p=policy(Set.of(sha256("/bad%GG")),true,true,new SchemaTemplate(SchemaType.Article,Set.of(Property.HEADLINE)),null,null,null,null,null);
        var r=html("<a href='/bad%GG'>x</a><template><a href='/x'>y</a></template>",p);
        verdict(r,"M-30",LocalVerdict.NO_DATA);eq(9,r.findings().size());
        var tooMany=html("<a href='/x'>x</a>".repeat(MAX_REFS+1),p);check(tooMany.links().declarations()<=MAX_REFS);verdict(tooMany,"M-30",LocalVerdict.NO_DATA);
        var deep=html("<div>".repeat(65)+"</div>".repeat(65),p);verdict(deep,"M-36",LocalVerdict.NO_DATA);
        var huge=html(script("\""+"x".repeat(MAX_JSON_BYTES)+"\""),p);check(huge.schema().jsonBytes()<=MAX_JSON_BYTES);
        var raw=new byte[]{(byte)0xff};var invalid=extract(new Response(ROOT,true,true,200,true,true,List.of(new StaticHtmlEvidence.Header("content-type","text/html")),raw),p);
        verdict(invalid,"M-30",LocalVerdict.NO_DATA);eq(BodyState.INVALID_UTF8,invalid.bodyState());
        throwsIllegal(()->new Response(ROOT,true,true,200,true,true,List.of(),new byte[MAX_BODY+1]));
        throwsIllegal(()->new Response(ROOT+"?query=x",true,true,200,true,true,List.of(),new byte[0]));
        var incomplete=extract(response(ROOT,200,"text/html","<a href='/bad%GG'>x</a>",false),p);verdict(incomplete,"M-30",LocalVerdict.NO_DATA);
    }
    public static void main(String[] args){links();headings();emphasis();schema();contacts();company();llms();resources();boundaries();System.out.println("9 static-content fixture groups passed");}
}

