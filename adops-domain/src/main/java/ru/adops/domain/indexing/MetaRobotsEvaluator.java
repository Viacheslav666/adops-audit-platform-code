package ru.adops.domain.indexing;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import static ru.adops.domain.http.HttpEvidenceModel.Verdict;
import static ru.adops.domain.indexing.IndexingEvidence.*;

/** Conservative static HTML and repeated X-Robots-Tag fixture evaluator. No DOM execution. */
public final class MetaRobotsEvaluator {
    public record PagePolicy(URI page,Set<String> agents,boolean renderedRequired,boolean canonryRequired){
        public PagePolicy{
            url(page);agents=Set.copyOf(agents);
            if(agents.isEmpty()||agents.stream().anyMatch(a->!a.matches("[A-Za-z_-][A-Za-z0-9_-]*")))throw new IllegalArgumentException("Explicit agents required");
        }
    }
    private record Check(boolean restrictive,boolean complete){}
    private static final Set<String> RAW=Set.of("script","style","textarea","title","xmp","iframe","noembed","noframes","plaintext","noscript");
    private static final Set<String> KNOWN=Set.of("index","follow","all","none","noindex","nofollow","noarchive","nosnippet","notranslate","noimageindex","indexifembedded","max-snippet","max-video-preview","max-image-preview","unavailable_after");
    public Result evaluate(Scope scope,List<PagePolicy> policy,List<Response> observations){
        if(!scope.policyDefined())return combine(scope,List.of(),List.of());
        if(policy.size()>10000)throw new IllegalArgumentException("Policy cap");
        var map=responses(observations);var findings=new ArrayList<Finding>();var missing=new TreeSet<String>();
        for(var p:policy){
            if(p.renderedRequired())missing.add("RENDERED_HTML");if(p.canonryRequired())missing.add("CANONRY");
            Response r=map.get(p.page());
            for(String agent:p.agents().stream().sorted().toList()){
                String id=p.page()+" "+agent;
                if(!scope.accepts(r)||r.status()!=200){findings.add(finding(id,Verdict.NO_DATA,false,"HTML_UNAVAILABLE",null));continue;}
                var header=header(r.values("X-Robots-Tag"),agent);
                Check html=new Check(false,false);
                if(r.values("Content-Type").size()==1&&r.values("Content-Type").getFirst().toLowerCase(Locale.ROOT).matches("text/html(?:\\s*;.*)?")){
                    String body;
                    try{
                        String ct=r.values("Content-Type").getFirst().toLowerCase(Locale.ROOT);
                        if(ct.contains("charset")&&!ct.matches(".*charset\\s*=\\s*[\"']?utf-8[\"']?(?:\\s*;.*)?"))throw new CharacterCodingException();
                        body=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(r.body())).toString();
                        html=html(body,agent);
                    }catch(CharacterCodingException ex){/* unsupported encoding remains unknown */}
                }
                boolean complete=header.complete&&r.headersComplete()&&html.complete&&r.bodyComplete();
                boolean fail=header.restrictive||html.restrictive;
                boolean partial=(header.complete&&r.headersComplete())||(html.complete&&r.bodyComplete())||
                    !r.values("X-Robots-Tag").isEmpty();
                findings.add(finding(id,fail?Verdict.FAIL:complete?Verdict.PASS:partial?Verdict.PARTIAL:Verdict.NO_DATA,complete,
                    fail?"RESTRICTIVE_INDEX_DIRECTIVE":complete?"NO_RESTRICTIVE_DIRECTIVE":"STATIC_EVIDENCE_INCOMPLETE",r));
            }
        }
        // Missing rendered/Canonry sources cannot green parent; no external evidence accepted by this fixture.
        return combine(scope,findings,List.copyOf(missing));
    }
    private static boolean applies(String scope,String agent){return scope.equals("robots")||scope.equals("*")||scope.equalsIgnoreCase(agent);}
    private static Check header(List<String> values,String wanted){
        boolean restrictive=false,complete=true;
        for(String value:values){
            String scope="*";
            for(String raw:value.split(",",-1)){
                String token=raw.strip().toLowerCase(Locale.ROOT);if(token.isEmpty())continue;
                int colon=token.indexOf(':');
                if(colon>=0){
                    String prefix=token.substring(0,colon).strip();
                    if(!KNOWN.contains(prefix)){
                        if(!prefix.matches("[a-z_*-][a-z0-9_*-]*")){complete=false;continue;}
                        scope=prefix;token=token.substring(colon+1).strip();
                    }
                }
                if(applies(scope,wanted)){Check d=directives(token);restrictive|=d.restrictive;complete&=d.complete;}
            }
        }
        return new Check(restrictive,complete);
    }
    private static Check directives(String raw){
        boolean restrictive=false,complete=true;
        for(String token:raw.toLowerCase(Locale.ROOT).split(",")){
            String v=token.strip();if(v.isEmpty())continue;
            if(v.matches("(?s)(max-snippet|max-video-preview|max-image-preview|unavailable_after)\\s*:.*"))continue;
            for(String word:v.split("\\s+")){
                if(word.equals("none")||word.equals("noindex"))restrictive=true;
                else if(!KNOWN.contains(word))complete=false;
            }
        }
        return new Check(restrictive,complete);
    }
    private static final Pattern NAME=Pattern.compile("[A-Za-z][A-Za-z0-9:_-]*");
    private static final Pattern ATTR=Pattern.compile("\\s+([^\\s=<>/]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s<>]+)))?");
    private static Check html(String text,String agent){
        boolean restrictive=false,complete=true;int cursor=0,tokens=0,templateDepth=0;
        String rawMode=null;
        while(cursor<text.length()){
            if(++tokens>100000)return new Check(restrictive,false);
            int start=text.indexOf('<',cursor);if(start<0)break;
            if(rawMode!=null){
                // Detect the first HTML-like end-tag candidate; noncanonical forms or escaped
                // script state are not safely supported by this restricted scanner.
                Pattern end=Pattern.compile("(?i)</"+Pattern.quote(rawMode)+"(?=[\\s/>])");
                Matcher matcher=end.matcher(text);if(!matcher.find(start))return new Check(restrictive,false);
                String raw=text.substring(cursor,matcher.start());
                if(rawMode.equals("script")&&(raw.contains("<!--")||raw.toLowerCase(Locale.ROOT).contains("<script")))
                    return new Check(restrictive,false);
                int closingEnd=closingTailEnd(text,matcher.end());
                if(closingEnd<0||!text.substring(matcher.end(),closingEnd).isBlank())return new Check(restrictive,false);
                cursor=closingEnd+1;rawMode=null;continue;
            }
            if(text.startsWith("<!--",start)){
                int end=text.indexOf("-->",start+4);if(end<0)return new Check(restrictive,false);
                String content=text.substring(start+4,end);
                if(content.startsWith(">")||content.startsWith("->")||content.contains("--!>")||content.contains("<!--"))
                    return new Check(restrictive,false);
                cursor=end+3;continue;
            }
            int end=tagEnd(text,start+1);if(end<0)return new Check(restrictive,false);
            String tag=text.substring(start+1,end);cursor=end+1;
            if(tag.startsWith("!")){if(!tag.regionMatches(true,0,"!doctype html",0,13))complete=false;continue;}
            if(tag.startsWith("?")){complete=false;continue;}
            boolean closing=tag.startsWith("/");String inner=closing?tag.substring(1):tag;
            Matcher name=NAME.matcher(inner);if(!name.lookingAt()){complete=false;continue;}
            String lower=name.group().toLowerCase(Locale.ROOT);
            if(lower.equals("svg")||lower.equals("math")){complete=false;if(!closing)rawMode=lower;continue;}
            if(lower.equals("template")){if(closing)templateDepth--;else templateDepth++;if(templateDepth<0)return new Check(restrictive,false);continue;}
            if(templateDepth>0){if(!closing&&RAW.contains(lower))rawMode=lower;continue;}
            if(!closing&&RAW.contains(lower)){rawMode=lower;continue;}
            if(closing||!lower.equals("meta"))continue;
            String rest=inner.substring(name.end());var attrs=new HashMap<String,String>();Matcher a=ATTR.matcher(rest);int pos=0;boolean good=true;
            while(a.find()){
                if(a.start()!=pos){good=false;break;}pos=a.end();
                String key=a.group(1).toLowerCase(Locale.ROOT);
                String value=Optional.ofNullable(a.group(2)).orElse(Optional.ofNullable(a.group(3)).orElse(Optional.ofNullable(a.group(4)).orElse("")));
                if(attrs.putIfAbsent(key,value)!=null){good=false;break;}
            }
            if(!rest.substring(pos).strip().matches("/?")||!good){complete=false;continue;}
            String target=decode(attrs.getOrDefault("name",""));
            if(target==null){complete=false;continue;}
            if(!applies(target.toLowerCase(Locale.ROOT),agent))continue;
            String content=decode(attrs.getOrDefault("content",""));
            if(content==null){complete=false;continue;}
            Check d=directives(content);restrictive|=d.restrictive;complete&=d.complete;
        }
        return new Check(restrictive,complete&&templateDepth==0&&rawMode==null);
    }
    private static int tagEnd(String s,int start){
        // A quote can start a quoted value ONLY in the before-attribute-value state.
        // In HTML, a quote in an unquoted value is a parse error but is a literal,
        // not a delimiter; interpreting it as a quote could swallow a later meta tag.
        // Unsupported/malformed tag states fail closed, never skip past later '>'.
        int limit=Math.min(s.length(),start+16385);
        if(start>=limit)return -1;
        if(s.charAt(start)=='!'){
            int end=s.indexOf('>',start);
            return end>=0&&end<limit&&s.substring(start,end).matches("(?i)!doctype[ \\t\\n\\r\\f]+html[ \\t\\n\\r\\f]*")?end:-1;
        }
        boolean closing=s.charAt(start)=='/';
        int i=closing?start+1:start;
        Matcher name=NAME.matcher(s).region(i,limit);
        if(!name.lookingAt())return -1;
        i=name.end();
        if(closing)return closingTailEnd(s,i,limit);
        while(i<limit){
            int before=i;
            while(i<limit&&htmlSpace(s.charAt(i)))i++;
            if(i>=limit)return -1;
            char c=s.charAt(i);
            if(c=='>')return i;
            if(c=='/')return i+1<limit&&s.charAt(i+1)=='>'?i+1:-1;
            if(i==before)return -1; // attribute separator required after name/value
            int attrStart=i;
            while(i<limit&&attrNameChar(s.charAt(i)))i++;
            if(i==attrStart)return -1;
            int attrEnd=i;
            while(i<limit&&htmlSpace(s.charAt(i)))i++;
            if(i>=limit)return -1;
            if(s.charAt(i)!='='){
                // Boolean attribute; reprocess whitespace before the next attribute.
                i=attrEnd;
                continue;
            }
            i++;
            while(i<limit&&htmlSpace(s.charAt(i)))i++;
            if(i>=limit)return -1;
            c=s.charAt(i);
            if(c=='\''||c=='"'){
                char quote=c;
                i++;
                while(i<limit&&s.charAt(i)!=quote){
                    char v=s.charAt(i++);
                    if(v<32&&!htmlSpace(v))return -1;
                }
                if(i>=limit)return -1;
                i++;
            }else{
                int valueStart=i;
                while(i<limit&&!htmlSpace(s.charAt(i))&&s.charAt(i)!='>'){
                    char v=s.charAt(i++);
                    if(v=='\''||v=='"'||v=='`'||v=='='||v=='<'||v<32)return -1;
                }
                if(i==valueStart)return -1;
            }
        }
        return -1;
    }
    private static int closingTailEnd(String s,int start){return closingTailEnd(s,start,Math.min(s.length(),start+16385));}
    private static int closingTailEnd(String s,int start,int limit){
        int i=start;
        while(i<limit&&htmlSpace(s.charAt(i)))i++;
        return i<limit&&s.charAt(i)=='>'?i:-1;
    }
    private static boolean htmlSpace(char c){return c==' '||c=='\t'||c=='\n'||c=='\r'||c=='\f';}
    private static boolean attrNameChar(char c){
        return c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'||c=='-'||c==':'||c=='.';
    }
    private static String decode(String value){
        // Unsupported named entities are conservative unknown, not silently decoded or ignored.
        var out=new StringBuilder();int i=0;
        while(i<value.length()){
            char c=value.charAt(i++);if(c!='&'){out.append(c);continue;}
            int end=value.indexOf(';',i);if(end<0||end-i>12)return null;
            String name=value.substring(i,end);i=end+1;
            try{
                if(name.startsWith("#x")||name.startsWith("#X"))out.appendCodePoint(Integer.parseInt(name.substring(2),16));
                else if(name.startsWith("#"))out.appendCodePoint(Integer.parseInt(name.substring(1)));
                else switch(name){case "amp"->out.append('&');case "quot"->out.append('"');case "apos"->out.append('\'');case "lt"->out.append('<');case "gt"->out.append('>');default->{return null;}}
            }catch(IllegalArgumentException ex){return null;}
        }return out.toString();
    }
}
