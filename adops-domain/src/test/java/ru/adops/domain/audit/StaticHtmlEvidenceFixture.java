package ru.adops.domain.audit;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static ru.adops.domain.audit.StaticHtmlEvidence.*;

/** Deterministic local fixture cases; runnable without Maven/JUnit and wrapped by JUnit in CI. */
public final class StaticHtmlEvidenceFixture{
    private static final Policy POLICY=new Policy(31_536_000L,true,128,1000,true,Set.of(SchemaType.Organization));
    private static final Header HTML=new Header("Content-Type","text/html; charset=UTF-8");
    private static final Header STS=new Header("Strict-Transport-Security","max-age=31536000; includeSubDomains; preload");
    static Response response(String html,Header... extra){var h=new ArrayList<Header>();h.add(HTML);h.addAll(List.of(extra));return response(200,true,true,true,h,html.getBytes(StandardCharsets.UTF_8));}
    static Response response(int code,boolean https,boolean headers,boolean complete,List<Header> fields,byte[] body){return new Response(https,https,code,headers,complete,fields,body);}
    static Result result(String html){return extract(response(html,STS),POLICY);}
    static void same(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError("Expected "+expected+" got "+actual);}
    static void yes(boolean condition){if(!condition)throw new AssertionError("Failed fixture assertion");}
    static void no(boolean condition){yes(!condition);}
    static LocalVerdict verdict(Result r,String rule){return r.findings().get(rule).verdict();}
    static void noParentPass(Result r){no(r.parentMetricPassAuthorized());same(6,r.findings().size());for(var f:r.findings().values()){no(f.complete());no(f.verdict()==LocalVerdict.PASS);}}
    static void hsts(){
        var r=result("<html><body></body></html>");same(HstsReason.HSTS_OBSERVED,r.hsts().reason());same(31_536_000L,r.hsts().maxAgeSeconds());yes(r.hsts().includeSubdomains());same(LocalVerdict.PARTIAL,verdict(r,"X-01"));
        for(String field:List.of("max-age=0","max-age=12","max-age=31536000","max-age=31536000;max-age=1","max-age=31536000;includeSubDomains;includeSubDomains","max-age=31536000;includeSubDomains=x","max-age=-1","max-age=1, max-age=2")){
            var x=extract(response("<html></html>",new Header("Strict-Transport-Security",field)),POLICY);same(LocalVerdict.FAIL,verdict(x,"X-01"));
        }
        same(HstsReason.HSTS_INVALID,extract(response("",STS,STS),POLICY).hsts().reason());
        var huge=extract(response("",new Header("Strict-Transport-Security","max-age=9223372036854775808;includeSubDomains")),POLICY);same(State.UNSUPPORTED,huge.hsts().state());same(null,huge.hsts().maxAgeSeconds());same(LocalVerdict.PARTIAL,verdict(huge,"X-01"));same(HstsReason.PARSER_LIMIT,huge.hsts().reason());
        var safe=extract(response("",new Header("Strict-Transport-Security","max-age=000000000000000031536000;includeSubDomains")),POLICY);same(31536000L,safe.hsts().maxAgeSeconds());
        same(HstsReason.HSTS_MISSING,extract(response(""),POLICY).hsts().reason());
        var x=extract(response("",new Header("strict-transport-security","MAX-AGE=\"31536000\"; INCLUDEsubdomains; ext=\"a;b\"")),POLICY);same(HstsReason.HSTS_OBSERVED,x.hsts().reason());
        var redirect=extract(response(301,true,true,false,List.of(STS),new byte[0]),POLICY);same(LocalVerdict.PARTIAL,verdict(redirect,"X-01"));same(LocalVerdict.NO_DATA,verdict(redirect,"M-X1"));
        var http=extract(response(200,false,true,true,List.of(STS,HTML),new byte[0]),POLICY);same(LocalVerdict.NO_DATA,verdict(http,"X-01"));
        noParentPass(r);
    }
    static void bytesAndIcons(){
        String s="<link rel=\"shortcut icon\" href=\"/hidden-private-icon\"><link rel=\"apple-touch-icon\" href=\"/also-private\">";
        var r=result(s);same(s.getBytes(StandardCharsets.UTF_8).length,r.sizeIcons().identityHtmlBytes());same(1,r.sizeIcons().iconDeclarations());same(1,r.sizeIcons().appleIconDeclarations());no(r.sizeIcons().iconAvailabilityKnown());no(r.toString().contains("hidden-private"));same(LocalVerdict.PARTIAL,verdict(r,"M-X1"));
        same(LocalVerdict.PARTIAL,verdict(result("a".repeat(200000)),"M-X1"));same(LocalVerdict.FAIL,verdict(result("a".repeat(200001)),"M-X1"));
        var encoded=extract(response(200,true,true,true,List.of(HTML,new Header("Content-Encoding","gzip")),new byte[]{1,2}),POLICY);same(BodyState.NON_IDENTITY,encoded.bodyState());same(LocalVerdict.NO_DATA,verdict(encoded,"M-X1"));
        var truncated=extract(response(200,true,true,false,List.of(HTML),s.getBytes(StandardCharsets.UTF_8)),POLICY);same(BodyState.INCOMPLETE,truncated.bodyState());same(null,truncated.sizeIcons().identityHtmlBytes());
        var status=extract(response(404,true,true,true,List.of(HTML),s.getBytes(StandardCharsets.UTF_8)),POLICY);same(BodyState.NON_SUCCESS,status.bodyState());same(LocalVerdict.NO_DATA,verdict(status,"M-X1"));
    }
    static void comments(){
        String comment="<!--Привет 😀 -->";String s="<html>"+comment+"<script>let x=\"<!--not real-->\";</script><style>/*<!--not real-->*/</style><p>text</p>"+"a".repeat(300)+"</html>";
        var r=result(s);same(1,r.comments().observedComments());same(comment.getBytes(StandardCharsets.UTF_8).length,r.comments().commentBytes());
        same(comment.getBytes(StandardCharsets.UTF_8).length*10000/s.getBytes(StandardCharsets.UTF_8).length,r.comments().basisPoints());same(LocalVerdict.PARTIAL,verdict(r,"M-15"));
        same(LocalVerdict.FAIL,verdict(result("<!--"+"x".repeat(129)+"-->"),"M-15"));
        same(LocalVerdict.NO_DATA,verdict(result("<div a=x' > <!--hidden--></div>"),"M-15"));
        same(LocalVerdict.NO_DATA,verdict(result("<script><!--<script>double escape</script><!--fake--></script>"),"M-15"));
        same(null,result("<!--bad--!>").comments().commentBytes());
    }
    static void encoding(){
        var r=result("<meta charset=\"utf-8\">");same(CharsetClaim.UTF8,r.encoding().meta());yes(r.encoding().first1024());same(LocalVerdict.PARTIAL,verdict(r,"M-21"));no(r.encoding().nuValidationAvailable());
        same(LocalVerdict.FAIL,verdict(result("<meta charset=windows-1251>"),"M-21"));
        same(LocalVerdict.FAIL,verdict(result("<meta charset=utf-8><meta charset=windows-1251>"),"M-21"));
        var invalid=extract(response(200,true,true,true,List.of(HTML),new byte[]{(byte)0xc3,(byte)0x28}),POLICY);same(LocalVerdict.FAIL,verdict(invalid,"M-21"));same(Reason.HTML_UTF8_INVALID,invalid.findings().get("M-21").reasons().getFirst());
        var other=extract(response(200,true,true,true,List.of(new Header("Content-Type","text/html; charset=windows-1251")),"text".getBytes(StandardCharsets.UTF_8)),POLICY);same(LocalVerdict.FAIL,verdict(other,"M-21"));
        var missing=extract(response(200,true,true,true,List.of(new Header("Content-Type","text/html")),"text".getBytes(StandardCharsets.UTF_8)),POLICY);same(LocalVerdict.PARTIAL,verdict(missing,"M-21"));
        no(result("a".repeat(1024)+"<meta charset=utf-8>").encoding().first1024());
    }
    static void keywords(){
        var r=result("<meta name=\"KEYWORDS\" content=\"secret,  Alpha, alpha,\"><meta name=keywords content=single>");
        same(2,r.keywords().tags());same(4,r.keywords().phrases());same(1,r.keywords().repeatedPhrases());same(3,r.keywords().largestList());same(LocalVerdict.FAIL,verdict(r,"M-37"));no(r.keywords().manualSpamJudgmentAvailable());no(r.toString().contains("secret"));
        same(LocalVerdict.PARTIAL,verdict(result("<meta name=keywords content=one>"),"M-37"));same(LocalVerdict.PARTIAL,verdict(result("<meta name=keywords content=\" , \">"),"M-37"));
        var r2=extract(response("<meta name=keywords content=\"a,b\">",STS),new Policy(null,null,null,null,null,Set.of()));same(LocalVerdict.PARTIAL,verdict(r2,"M-37"));
        same(LocalVerdict.NO_DATA,verdict(result("<meta name=\"key&#119;ords\" content=\"a,b\">"),"M-37"));
        var whitespace=result("<meta name=keywords content=\"\u00a0,\u2003\">");same(0,whitespace.keywords().phrases());same(LocalVerdict.PARTIAL,verdict(whitespace,"M-37"));
        var irrelevant=result("<meta name=description content=\"A &amp; B\"><link rel=stylesheet href=\"/css?a=1&amp;b=2\"><meta name=keywords content=\"alpha,beta\">");same(LocalVerdict.FAIL,verdict(irrelevant,"M-37"));
    }
    static String json(String text){return "<script type=\"application/ld+json\">"+text+"</script>";}
    static void schema(){
        var r=result(json("{\"@context\":\"https://schema.org\",\"@graph\":[{\"@type\":[\"Organization\",\"Thing\"],\"name\":\"private label\"}]}"));
        same(1,r.jsonLd().validBlocks());same(Set.of(SchemaType.Organization),r.jsonLd().matchedExpectedTypes());same(LocalVerdict.PARTIAL,verdict(r,"M-48a"));no(r.toString().contains("private label"));
        var absent=result(json("{\"@context\":\"https://schema.org\",\"@type\":\"WebSite\"}"));same(LocalVerdict.PARTIAL,verdict(absent,"M-48a"));same(Reason.EXPECTED_SCHEMA_TYPE_UNCONFIRMED,absent.findings().get("M-48a").reasons().getFirst());
        for(String invalid:List.of("{","{\"x\":null,\"x\":1}","{\"a\":01}","{\"a\":1.}","{\"a\":\"\\uD800\"}"))same(LocalVerdict.FAIL,verdict(result(json(invalid)),"M-48a"));
        var unsupported=result(json("{\"@context\":\"https://unapproved.invalid/context\",\"@type\":\"Organization\"}"));same(1,unsupported.jsonLd().unsupportedContexts());same(Set.of(),unsupported.jsonLd().matchedExpectedTypes());same(LocalVerdict.PARTIAL,verdict(unsupported,"M-48a"));
        var literal=result(json("{\"@context\":\"https://schema.org\",\"x\":{\"@value\":\"foo\",\"@type\":\"Organization\"}}"));same(Set.of(),literal.jsonLd().matchedExpectedTypes());
        var depth=result(json("[".repeat(65)+"0"+"]".repeat(65)));same(Reason.PARSER_LIMIT,depth.findings().get("M-48a").reasons().getFirst());
        var cap=result(json("{\"x\":\""+"a".repeat(65536)+"\"}"));same(Reason.PARSER_LIMIT,cap.findings().get("M-48a").reasons().getFirst());
        var count=result(json("["+("0,").repeat(10000)+"0]"));same(Reason.PARSER_LIMIT,count.findings().get("M-48a").reasons().getFirst());
        noParentPass(r);
    }
    static void parserCaps(){
        var r=result("<div>".repeat(10001));same(LocalVerdict.NO_DATA,verdict(r,"M-15"));same(Reason.PARSER_LIMIT,r.findings().get("M-15").reasons().getFirst());
        same(LocalVerdict.NO_DATA,verdict(result("<template><meta name=keywords content=\"a,b\"></template>"),"M-37"));
        for(String context:List.of("select","option","optgroup","button","frameset")){
            same(LocalVerdict.NO_DATA,verdict(result("<"+context+"><meta name=keywords content='a,b'></"+context+">"),"M-37"));
            same(LocalVerdict.NO_DATA,verdict(result("<"+context+">"+json("{broken}")+"</"+context+">"),"M-48a"));
        }
        var phraseLimit=result(("<meta name=keywords content=\""+("a,").repeat(3500)+"\">").repeat(3));same(10000,phraseLimit.keywords().phrases());same(LocalVerdict.NO_DATA,verdict(phraseLimit,"M-37"));
        var input=new byte[]{65};var q=response(200,true,true,true,List.of(HTML),input);input[0]=66;same((byte)65,q.body()[0]);q.body()[0]=67;same((byte)65,q.body()[0]);
    }
    public static void verify(){hsts();bytesAndIcons();comments();encoding();keywords();schema();parserCaps();}
    public static void main(String[] args){verify();System.out.println("7 deterministic static evidence fixture groups passed");}
}
