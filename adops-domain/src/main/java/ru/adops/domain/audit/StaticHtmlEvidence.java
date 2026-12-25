package ru.adops.domain.audit;

import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;

/** Bounded, conservative static observation of one approved identity HTTP response. No network, DOM, rendering or external context. */
public final class StaticHtmlEvidence {
    private StaticHtmlEvidence(){}
    public static final String REVISION="static-html-evidence-v1";
    public static final int MAX_BODY=1_048_576,MAX_HTML_TOKENS=10_000,MAX_JSON_BYTES=65_536,MAX_JSON_DEPTH=64,MAX_JSON_NODES=10_000;
    private static final int MAX_HEADER_BYTES=32768,MAX_HEADERS=128,MAX_ATTR=128;
    private static final Set<String> RAW_TEXT=Set.of("script","style","title","textarea","xmp","iframe","noembed","noframes");
    private static final Set<String> UNSUPPORTED_CONTEXT=Set.of("template","noscript","svg","math","plaintext","select","option","optgroup","button","frameset","frame");
    public enum State{OBSERVED,ABSENT,INVALID,PARTIAL,UNSUPPORTED,NO_DATA}
    public enum LocalVerdict{PASS,FAIL,PARTIAL,NO_DATA}
    public enum BodyState{COMPLETE_UTF8_HTML,INCOMPLETE,NON_HTML,NON_IDENTITY,INVALID_UTF8,UNSUPPORTED_CHARSET,INVALID_HEADERS,NON_SUCCESS}
    public enum HstsReason{HSTS_OBSERVED,HSTS_MISSING,HSTS_MAX_AGE_BELOW_POLICY,HSTS_SUBDOMAINS_REQUIRED,HSTS_INVALID,SOURCE_UNAVAILABLE,BODY_INCOMPLETE,POLICY_MISSING,PARSER_LIMIT}
    public enum Reason{HSTS_MISSING,HSTS_INVALID,HSTS_MAX_AGE_BELOW_POLICY,HSTS_SUBDOMAINS_REQUIRED,HSTS_OBSERVED,HTML_BYTES_OVER_LIMIT,ICON_DECLARATIONS_OBSERVED,HTML_SIZE_OBSERVED,COMMENT_BUDGET_EXCEEDED,COMMENT_METRICS_OBSERVED,HTML_UTF8_INVALID,CHARSET_CONFLICT,CHARSET_OBSERVED,META_KEYWORD_LIST,META_KEYWORDS_OBSERVED,JSON_LD_INVALID,EXPECTED_SCHEMA_TYPE_UNCONFIRMED,SCHEMA_TYPE_OBSERVED,SOURCE_UNAVAILABLE,BODY_INCOMPLETE,UNSUPPORTED_MEDIA,PARSER_LIMIT,POLICY_MISSING}
    public enum MissingSource{TEMPLATE_INVENTORY,RENDERED_DOM,NU_VALIDATOR,SCHEMA_VALIDATOR,ICON_HTTP_TARGETS,PRIOR_RELEASE,EXPLICIT_HSTS_SCOPE}
    public record Finding(LocalVerdict verdict,boolean complete,List<Reason> reasons,Set<MissingSource> missingSources){
        public Finding{reasons=List.copyOf(reasons);missingSources=enumSet(MissingSource.class,missingSources);if(complete||verdict==LocalVerdict.PASS)throw new IllegalArgumentException("Static receipt cannot establish parent completeness");}
    }
    public enum CharsetClaim{UTF8,OTHER,ABSENT,INVALID,CONFLICT}
    public enum SchemaType{Organization,BreadcrumbList}
    public record Header(String name,String value){}
    /** Server-owned per-target policy, frozen before acquisition. No defaults invent missing policy. */
    public record Policy(Long minHstsSeconds,Boolean requireIncludeSubdomains,Integer maxCommentBytes,
                         Integer maxCommentBasisPoints,Boolean prohibitKeywordLists,Set<SchemaType> expectedTypes){
        public Policy{
            if(minHstsSeconds!=null&&(minHstsSeconds<1||minHstsSeconds>315_360_000L)||(requireIncludeSubdomains==null)!=(minHstsSeconds==null)||
                maxCommentBytes!=null&&(maxCommentBytes<0||maxCommentBytes>MAX_BODY)||
                maxCommentBasisPoints!=null&&(maxCommentBasisPoints<0||maxCommentBasisPoints>10000))throw new IllegalArgumentException("Invalid bounded policy");
            expectedTypes=expectedTypes==null?Set.of():enumSet(SchemaType.class,expectedTypes);
        }
    }
    /** Data from trusted transport receipt; callers must preserve exact root/hop binding independently. */
    public record Response(boolean https,boolean tlsVerified,int status,boolean headersComplete,boolean bodyComplete,List<Header> headers,byte[] body){
        public Response{headers=List.copyOf(headers);if(headers.size()>MAX_HEADERS||body==null||body.length>MAX_BODY||status<200||status>599)throw new IllegalArgumentException("Response limit");body=body.clone();}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "StaticResponse[redacted]";}
    }
    public record Hsts(State state,LocalVerdict localVerdict,HstsReason reason,int fieldCount,Long maxAgeSeconds,boolean includeSubdomains){}
    public record SizeIcons(State state,LocalVerdict localVerdict,Integer identityHtmlBytes,int iconDeclarations,int appleIconDeclarations,
                            boolean iconAvailabilityKnown){}
    public record Comments(State state,LocalVerdict localVerdict,int observedComments,Integer commentBytes,Integer bodyBytes,Integer basisPoints){}
    public record Encoding(State state,LocalVerdict localVerdict,CharsetClaim header,CharsetClaim meta,boolean utf8Bom,Boolean strictUtf8,
                           int charsetDeclarations,boolean first1024,boolean nuValidationAvailable){}
    public record Keywords(State state,int tags,int phrases,int repeatedPhrases,int largestList,LocalVerdict localVerdict,boolean manualSpamJudgmentAvailable){}
    public record JsonLd(State state,LocalVerdict localVerdict,int blocks,int validBlocks,int invalidBlocks,int unsupportedContexts,
                         int jsonBytes,int nodes,Set<SchemaType> matchedExpectedTypes,boolean externalValidationAvailable){
        public JsonLd{matchedExpectedTypes=enumSet(SchemaType.class,matchedExpectedTypes);}
    }
    public record Result(String revision,BodyState bodyState,String bodySha256,Hsts hsts,SizeIcons sizeIcons,Comments comments,Encoding encoding,Keywords keywords,JsonLd jsonLd,
                         Map<String,Finding> findings,boolean parentMetricPassAuthorized){public Result{findings=Collections.unmodifiableMap(new TreeMap<>(findings));if(parentMetricPassAuthorized)throw new IllegalArgumentException("No parent PASS");}}
    private static <E extends Enum<E>> Set<E> enumSet(Class<E> type,Collection<E> values){
        var sorted=new TreeSet<E>(Comparator.comparing(Enum::name));sorted.addAll(values);return Collections.unmodifiableSet(sorted);
    }
    private record Headers(boolean valid,Map<String,List<String>> values){}
    private record Media(boolean html,CharsetClaim charset){}
    private static Headers headers(List<Header> hs){
        Map<String,List<String>> out=new HashMap<>();int bytes=0;
        for(var h:hs){
            if(h==null||h.name()==null||h.value()==null||!h.name().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")||h.value().length()>8192||
                h.value().chars().anyMatch(c->(c<32&&c!='\t')||c==127||c>255))return new Headers(false,Map.of());
            bytes+=h.name().length()+h.value().length()+4;if(bytes>MAX_HEADER_BYTES)return new Headers(false,Map.of());
            out.computeIfAbsent(lower(h.name()),k->new ArrayList<>()).add(h.value());
        }
        return new Headers(true,out);
    }
    private static List<String> values(Headers h,String name){return h.values().getOrDefault(name,List.of());}
    private static Media media(Headers h){
        var v=values(h,"content-type");if(v.size()!=1)return new Media(false,v.isEmpty()?CharsetClaim.ABSENT:CharsetClaim.INVALID);
        List<String> parts=directives(v.getFirst());boolean html=lower(v.getFirst().split(";",2)[0].strip()).equals("text/html");CharsetClaim charset=CharsetClaim.ABSENT;
        if(parts==null)return new Media(html,CharsetClaim.INVALID);
        for(int i=1;i<parts.size();i++){
            String p=parts.get(i).strip();int eq=p.indexOf('=');
            if(eq<1)return new Media(html,CharsetClaim.INVALID);
            String key=lower(p.substring(0,eq).strip()),value=p.substring(eq+1).strip();
            if(!httpToken(key)||!validValue(value))return new Media(html,CharsetClaim.INVALID);
            if(key.equals("charset")){
                if(charset!=CharsetClaim.ABSENT)return new Media(html,CharsetClaim.CONFLICT);
                charset=charset(value);
            }
        }
        return new Media(html,charset);
    }
    private static CharsetClaim charset(String raw){
        String x=raw.strip();if(x.length()>=2&&x.startsWith("\"")&&x.endsWith("\""))x=x.substring(1,x.length()-1);
        if(!x.matches("[A-Za-z0-9_-]{1,64}"))return CharsetClaim.INVALID;
        return lower(x).equals("utf-8")?CharsetClaim.UTF8:CharsetClaim.OTHER;
    }
    private static List<String> directives(String value){
        List<String> parts=new ArrayList<>();int start=0;boolean quoted=false,escaped=false;
        for(int i=0;i<value.length();i++){char c=value.charAt(i);
            if(escaped){escaped=false;continue;}
            if(quoted&&c=='\\'){escaped=true;continue;}
            if(c=='"'){quoted=!quoted;continue;}
            if(c==';'&&!quoted){parts.add(value.substring(start,i));start=i+1;}
        }
        if(quoted||escaped)return null;parts.add(value.substring(start));return parts;
    }
    private static boolean httpToken(String v){return v!=null&&v.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+");}
    private static boolean validValue(String v){
        if(httpToken(v))return true;if(v==null||v.length()<2||v.charAt(0)!='"'||v.charAt(v.length()-1)!='"')return false;
        for(int i=1;i<v.length()-1;i++){char c=v.charAt(i);if(c=='"')return false;if(c=='\\'){if(++i>=v.length()-1)return false;}}
        return true;
    }
    private static String lower(String s){return s.toLowerCase(Locale.ROOT);}
    private static boolean identity(Headers h){var v=values(h,"content-encoding");return v.isEmpty()||v.size()==1&&v.getFirst().strip().equalsIgnoreCase("identity");}
    private static Hsts hsts(Response r,Headers h,Policy p){
        var fields=values(h,"strict-transport-security");
        if(!r.headersComplete()||!h.valid())return new Hsts(State.NO_DATA,LocalVerdict.NO_DATA,HstsReason.BODY_INCOMPLETE,0,null,false);
        if(!r.https()||!r.tlsVerified())return new Hsts(State.NO_DATA,LocalVerdict.NO_DATA,HstsReason.SOURCE_UNAVAILABLE,fields.size(),null,false);
        if(fields.isEmpty())return new Hsts(State.ABSENT,LocalVerdict.FAIL,HstsReason.HSTS_MISSING,0,null,false);
        if(fields.size()!=1)return badHsts(fields.size());
        Long age=null;boolean sub=false,ageOverflow=false;Set<String> seen=new HashSet<>();
        var directives=directives(fields.getFirst());if(directives==null)return badHsts(fields.size());
        for(String directive:directives){
            String d=directive.strip();if(d.isEmpty())continue;int eq=d.indexOf('=');
            String name=lower((eq<0?d:d.substring(0,eq)).strip()),value=eq<0?null:d.substring(eq+1).strip();
            if(!httpToken(name)||name.length()>128||!seen.add(name))return badHsts(fields.size());
            if(name.equals("max-age")){
                if(value==null)return badHsts(fields.size());
                if(value.length()>=2&&value.startsWith("\"")&&value.endsWith("\""))value=value.substring(1,value.length()-1);
                if(!value.matches("[0-9]+"))return badHsts(fields.size());
                int first=0;while(first+1<value.length()&&value.charAt(first)=='0')first++;
                String digits=value.substring(first),maxSafe="9007199254740991";
                if(digits.length()>maxSafe.length()||digits.length()==maxSafe.length()&&digits.compareTo(maxSafe)>0)ageOverflow=true;
                else age=Long.parseLong(digits);
            }else if(name.equals("includesubdomains")){if(value!=null)return badHsts(fields.size());sub=true;}
            else if(value!=null&&!validValue(value))return badHsts(fields.size());
        }
        if(ageOverflow)return new Hsts(State.UNSUPPORTED,LocalVerdict.PARTIAL,HstsReason.PARSER_LIMIT,1,null,sub);
        if(age==null)return badHsts(fields.size());
        if(age==0)return new Hsts(State.OBSERVED,LocalVerdict.FAIL,HstsReason.HSTS_MAX_AGE_BELOW_POLICY,1,age,sub);
        if(p.minHstsSeconds()==null||p.requireIncludeSubdomains()==null)return new Hsts(State.OBSERVED,LocalVerdict.PARTIAL,HstsReason.POLICY_MISSING,1,age,sub);
        if(age<p.minHstsSeconds())return new Hsts(State.OBSERVED,LocalVerdict.FAIL,HstsReason.HSTS_MAX_AGE_BELOW_POLICY,1,age,sub);
        if(p.requireIncludeSubdomains()&&!sub)return new Hsts(State.OBSERVED,LocalVerdict.FAIL,HstsReason.HSTS_SUBDOMAINS_REQUIRED,1,age,sub);
        return new Hsts(State.OBSERVED,LocalVerdict.PARTIAL,HstsReason.HSTS_OBSERVED,1,age,sub);
    }
    private static Hsts badHsts(int count){return new Hsts(State.INVALID,LocalVerdict.FAIL,HstsReason.HSTS_INVALID,count,null,false);}
    public static Result extract(Response r,Policy p){
        Objects.requireNonNull(r);Objects.requireNonNull(p);var h=headers(r.headers());Hsts hsts=hsts(r,h,p);var m=media(h);
        byte[] body=r.body();String sha=sha(body);BodyState state;boolean bom=body.length>=3&&(body[0]&255)==239&&(body[1]&255)==187&&(body[2]&255)==191;
        String html=null;Boolean decoded=null;
        if(!h.valid()||!r.headersComplete())state=BodyState.INVALID_HEADERS;
        else if(r.status()!=200)state=BodyState.NON_SUCCESS;
        else if(!r.bodyComplete())state=BodyState.INCOMPLETE;
        else if(!identity(h))state=BodyState.NON_IDENTITY;
        else if(!m.html())state=BodyState.NON_HTML;
        else{
            try{html=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();decoded=true;state=BodyState.COMPLETE_UTF8_HTML;}
            catch(CharacterCodingException invalid){decoded=false;state=BodyState.INVALID_UTF8;}
            if(m.charset()!=CharsetClaim.ABSENT&&m.charset()!=CharsetClaim.UTF8&&Boolean.TRUE.equals(decoded))state=BodyState.UNSUPPORTED_CHARSET;
        }
        boolean identityHtml=h.valid()&&r.headersComplete()&&r.bodyComplete()&&r.status()==200&&identity(h)&&m.html();
        Integer htmlBytes=identityHtml&&state==BodyState.COMPLETE_UTF8_HTML?body.length:null;
        Scan scan=new Scan();
        if(state==BodyState.COMPLETE_UTF8_HTML)try{scanHtml(html,p,scan);}catch(ParseFailure bad){scan.complete=false;}
        boolean complete=state==BodyState.COMPLETE_UTF8_HTML&&scan.complete&&!scan.charsetConflict&&(scan.metaCharset==CharsetClaim.ABSENT||scan.metaCharset==CharsetClaim.UTF8);State parsed=complete?State.OBSERVED:state==BodyState.COMPLETE_UTF8_HTML?State.PARTIAL:state==BodyState.UNSUPPORTED_CHARSET?State.UNSUPPORTED:State.NO_DATA;
        LocalVerdict size=htmlBytes==null?LocalVerdict.NO_DATA:htmlBytes>200_000?LocalVerdict.FAIL:LocalVerdict.PARTIAL;
        var icons=new SizeIcons(parsed,size,htmlBytes,scan.icons,scan.apple,false);
        Integer basis=complete&&body.length>0?(int)((long)scan.commentBytes*10000/body.length):null;
        LocalVerdict comment=complete?LocalVerdict.PARTIAL:LocalVerdict.NO_DATA;
        if(complete&&p.maxCommentBytes()!=null&&p.maxCommentBasisPoints()!=null&&basis!=null)
            comment=scan.commentBytes>p.maxCommentBytes()||(long)scan.commentBytes*10000>(long)p.maxCommentBasisPoints()*body.length?LocalVerdict.FAIL:LocalVerdict.PARTIAL;
        var comments=new Comments(parsed,comment,scan.comments,complete?scan.commentBytes:null,htmlBytes,basis);
        CharsetClaim meta=scan.charsetConflict?CharsetClaim.CONFLICT:scan.metaCharset;
        LocalVerdict encoding=LocalVerdict.NO_DATA;State encState=parsed;
        if(identityHtml&&(Boolean.FALSE.equals(decoded)||m.charset()==CharsetClaim.OTHER||m.charset()==CharsetClaim.INVALID||m.charset()==CharsetClaim.CONFLICT||meta==CharsetClaim.OTHER||meta==CharsetClaim.INVALID||meta==CharsetClaim.CONFLICT)){encoding=LocalVerdict.FAIL;encState=State.INVALID;}
        else if(complete){encoding=LocalVerdict.PARTIAL;}
        var enc=new Encoding(encState,encoding,m.charset(),meta,bom,decoded,scan.charsetDeclarations,scan.first1024,false);
        var keys=new Keywords(complete&&scan.keyTags==0?State.ABSENT:parsed,scan.keyTags,scan.phrases,scan.repeated,scan.largestList,complete?(Boolean.TRUE.equals(p.prohibitKeywordLists())&&scan.largestList>=2?LocalVerdict.FAIL:LocalVerdict.PARTIAL):LocalVerdict.NO_DATA,false);
        State jsonState=parsed;LocalVerdict jsonVerdict=LocalVerdict.NO_DATA;
        if(complete){jsonState=scan.invalidJson>0?State.INVALID:scan.unsupportedJson>0||scan.jsonCapped?State.PARTIAL:scan.blocks==0?State.ABSENT:State.OBSERVED;
            if(scan.invalidJson>0)jsonVerdict=LocalVerdict.FAIL;
            else if(scan.unsupportedJson>0||scan.jsonCapped||p.expectedTypes().isEmpty())jsonVerdict=LocalVerdict.PARTIAL;
            else jsonVerdict=LocalVerdict.PARTIAL;}
        var json=new JsonLd(jsonState,jsonVerdict,scan.blocks,scan.validJson,scan.invalidJson,scan.unsupportedJson,scan.jsonBytes,scan.jsonNodes,scan.matched,false);
        Map<String,Finding> findings=new LinkedHashMap<>();
        Reason unavailable=state==BodyState.INCOMPLETE?Reason.BODY_INCOMPLETE:state==BodyState.NON_HTML||state==BodyState.NON_IDENTITY||state==BodyState.UNSUPPORTED_CHARSET?Reason.UNSUPPORTED_MEDIA:state==BodyState.COMPLETE_UTF8_HTML&&!complete?Reason.PARSER_LIMIT:Reason.SOURCE_UNAVAILABLE;
        findings.put("X-01",finding(hsts.localVerdict(),Reason.valueOf(hsts.reason().name()),Set.of(MissingSource.EXPLICIT_HSTS_SCOPE,MissingSource.PRIOR_RELEASE)));
        findings.put("M-X1",finding(size,size==LocalVerdict.FAIL?Reason.HTML_BYTES_OVER_LIMIT:htmlBytes==null?unavailable:scan.icons+scan.apple>0?Reason.ICON_DECLARATIONS_OBSERVED:Reason.HTML_SIZE_OBSERVED,Set.of(MissingSource.ICON_HTTP_TARGETS,MissingSource.TEMPLATE_INVENTORY)));
        findings.put("M-15",finding(comment,comment==LocalVerdict.FAIL?Reason.COMMENT_BUDGET_EXCEEDED:!complete?unavailable:p.maxCommentBytes()==null||p.maxCommentBasisPoints()==null?Reason.POLICY_MISSING:Reason.COMMENT_METRICS_OBSERVED,Set.of(MissingSource.TEMPLATE_INVENTORY,MissingSource.PRIOR_RELEASE)));
        findings.put("M-21",finding(encoding,encoding==LocalVerdict.FAIL?Boolean.FALSE.equals(decoded)?Reason.HTML_UTF8_INVALID:Reason.CHARSET_CONFLICT:!complete?unavailable:Reason.CHARSET_OBSERVED,Set.of(MissingSource.TEMPLATE_INVENTORY,MissingSource.NU_VALIDATOR)));
        findings.put("M-37",finding(keys.localVerdict(),keys.localVerdict()==LocalVerdict.FAIL?Reason.META_KEYWORD_LIST:!complete?unavailable:p.prohibitKeywordLists()==null?Reason.POLICY_MISSING:Reason.META_KEYWORDS_OBSERVED,Set.of(MissingSource.TEMPLATE_INVENTORY)));
        findings.put("M-48a",finding(jsonVerdict,scan.invalidJson>0&&complete?Reason.JSON_LD_INVALID:!complete?unavailable:scan.jsonCapped?Reason.PARSER_LIMIT:p.expectedTypes().isEmpty()?Reason.POLICY_MISSING:scan.matched.containsAll(p.expectedTypes())?Reason.SCHEMA_TYPE_OBSERVED:Reason.EXPECTED_SCHEMA_TYPE_UNCONFIRMED,Set.of(MissingSource.TEMPLATE_INVENTORY,MissingSource.RENDERED_DOM,MissingSource.SCHEMA_VALIDATOR)));
        return new Result(REVISION,state,sha,hsts,icons,comments,enc,keys,json,findings,false);
    }
    private static Finding finding(LocalVerdict verdict,Reason reason,Set<MissingSource> missing){return new Finding(verdict,false,List.of(reason),missing);}
    private static final class ParseFailure extends RuntimeException{ParseFailure(){super(null,null,false,false);}}
    private static void fail(){throw new ParseFailure();}
    private static final class Scan{
        boolean complete,charsetConflict,first1024,jsonCapped;
        int comments,commentBytes,icons,apple,charsetDeclarations,keyTags,phrases,repeated,largestList,blocks,validJson,invalidJson,unsupportedJson,jsonBytes,jsonNodes;
        CharsetClaim metaCharset=CharsetClaim.ABSENT;final Set<String> keywordSeen=new HashSet<>();final Set<SchemaType> matched=EnumSet.noneOf(SchemaType.class);
    }
    private record Tag(String name,boolean closing,boolean selfClosing,Map<String,String> attrs,int end){}
    private static boolean space(char c){return c==' '||c=='\t'||c=='\r'||c=='\n'||c=='\f';}
    private static boolean asciiName(char c){return c>='A'&&c<='Z'||c>='a'&&c<='z';}
    private static boolean nameChar(char c){return asciiName(c)||c>='0'&&c<='9'||c=='-'||c==':'||c=='_';}
    private static int[] offsets(String s){
        int[] out=new int[s.length()+1];int bytes=0;
        for(int i=0;i<s.length();){int cp=s.codePointAt(i),n=Character.charCount(cp);out[i]=bytes;if(n==2)out[i+1]=bytes;bytes+=cp<=0x7f?1:cp<=0x7ff?2:cp<=0xffff?3:4;i+=n;out[i]=bytes;}
        return out;
    }
    private static Tag tag(String s,int start){
        int i=start+1,n=s.length();boolean end=false,self=false;if(i<n&&s.charAt(i)=='/'){end=true;i++;}
        if(i>=n||!asciiName(s.charAt(i)))fail();int begin=i;while(i<n&&nameChar(s.charAt(i)))i++;String name=lower(s.substring(begin,i));
        Map<String,String> attrs=new HashMap<>();
        while(i<n){
            if(s.charAt(i)=='>')return new Tag(name,end,self,attrs,i+1);
            if(s.charAt(i)=='/'&&i+1<n&&s.charAt(i+1)=='>'){if(end)fail();self=true;return new Tag(name,false,self,attrs,i+2);}
            if(!space(s.charAt(i)))fail();while(i<n&&space(s.charAt(i)))i++;if(i>=n)fail();
            if(s.charAt(i)=='>'||s.charAt(i)=='/'&&i+1<n&&s.charAt(i+1)=='>')continue;
            if(end||attrs.size()>=MAX_ATTR)fail();begin=i;
            while(i<n&&!space(s.charAt(i))&&s.charAt(i)!='='&&s.charAt(i)!='>'&&s.charAt(i)!='/'){
                char c=s.charAt(i);if(c=='<'||c=='\''||c=='"'||c=='`'||c<32||c>126)fail();i++;
            }
            if(begin==i)fail();String key=lower(s.substring(begin,i));int afterName=i;while(i<n&&space(s.charAt(i)))i++;
            String value="";
            if(i<n&&s.charAt(i)=='='){
                i++;while(i<n&&space(s.charAt(i)))i++;if(i>=n)fail();char c=s.charAt(i);
                if(c=='\''||c=='"'){int close=s.indexOf(c,i+1);if(close<0)fail();value=s.substring(i+1,close);i=close+1;}
                else{begin=i;while(i<n&&!space(s.charAt(i))&&s.charAt(i)!='>'){char x=s.charAt(i);if(x=='<'||x=='"'||x=='\''||x=='='||x=='`'||x<32)fail();i++;}if(begin==i)fail();value=s.substring(begin,i);}
            }else i=afterName;
            if(value.length()>8192||attrs.putIfAbsent(key,value)!=null)fail();
        }
        fail();return null;
    }
    private static String attr(Tag t,String name){
        String v=t.attrs().get(name);
        // No entity decoding or HTML parser recovery. An entity in a relevant value could conceal a declaration.
        if(v!=null&&(v.indexOf('&')>=0||v.indexOf(0)>=0))fail();return v;
    }
    private static boolean eq(String a,String b){return a!=null&&a.equalsIgnoreCase(b);}
    private static Set<String> tokens(String value){return value==null?Set.of():new HashSet<>(Arrays.asList(lower(value.strip()).split("[ \\t\\r\\n\\f]+")));}
    private static boolean startsIgnoreCase(String s,int pos,String value){return pos+value.length()<=s.length()&&s.regionMatches(true,pos,value,0,value.length());}
    private static int rawEnd(String s,int from,String name){
        String start="</"+name;boolean script=name.equals("script"),escaped=false;
        for(int i=from;i<s.length();i++){
            if(script&&escaped&&s.startsWith("-->",i)){escaped=false;i+=2;continue;}
            if(s.charAt(i)!='<')continue;
            if(startsIgnoreCase(s,i,start)){
                int e=i+start.length();if(e>=s.length())fail();char c=s.charAt(e);
                if(c=='/')fail();if(c=='>'||space(c)){Tag t=tag(s,i);if(!t.closing()||!t.name().equals(name))fail();return i;}
            }
            if(script&&s.startsWith("<!--",i)){if(escaped)fail();escaped=true;i+=3;continue;}
            if(script&&escaped&&startsIgnoreCase(s,i,"<script"))fail(); // double-escaped script state not interpreted
        }
        fail();return -1;
    }
    private static void scanHtml(String s,Policy p,Scan scan){
        if(s.indexOf(0)>=0)fail();int[] byteAt=offsets(s);int count=0;
        for(int i=0;i<s.length();){
            int start=s.indexOf('<',i);if(start<0)break;if(++count>MAX_HTML_TOKENS)fail();
            if(s.startsWith("<!--",start)){
                int close=s.indexOf("-->",start+4);if(close<0)fail();String value=s.substring(start+4,close);
                if(value.startsWith(">")||value.startsWith("->")||value.contains("<!--")||value.contains("--!>")||value.endsWith("<!-"))fail();
                scan.comments++;scan.commentBytes+=byteAt[close+3]-byteAt[start];i=close+3;continue;
            }
            if(startsIgnoreCase(s,start,"<!doctype")){
                int close=s.indexOf('>',start+2);if(close<0||!s.substring(start,close+1).matches("(?i)<!doctype[ \\t\\r\\n\\f]+html[ \\t\\r\\n\\f]*>"))fail();i=close+1;continue;
            }
            if(start+1>=s.length())fail();
            char next=s.charAt(start+1);
            if(next=='!'||next=='?')fail();
            if(next!='/'&&!asciiName(next)){i=start+1;continue;}
            Tag t=tag(s,start);i=t.end();if(UNSUPPORTED_CONTEXT.contains(t.name()))fail();if(t.closing())continue;
            if(t.name().equals("meta")){
                String direct=attr(t,"charset"),equiv=attr(t,"http-equiv"),name=attr(t,"name");
                String content=eq(name,"keywords")||eq(equiv,"content-type")?attr(t,"content"):null;
                if(direct!=null||eq(equiv,"content-type")){
                    CharsetClaim c=direct!=null?charset(direct):media(new Headers(true,Map.of("content-type",List.of(content==null?"":content)))).charset();
                    if(c==CharsetClaim.ABSENT)c=CharsetClaim.INVALID;
                    if(direct!=null&&eq(equiv,"content-type"))c=CharsetClaim.CONFLICT;
                    scan.charsetDeclarations++;if(scan.metaCharset!=CharsetClaim.ABSENT&&scan.metaCharset!=c||c==CharsetClaim.CONFLICT)scan.charsetConflict=true;
                    scan.metaCharset=c;if(byteAt[t.end()]<=1024)scan.first1024=true;
                }
                if(eq(name,"keywords")){scan.keyTags++;int thisList=0;if(content!=null)for(String part:content.split(",",-1)){
                    String normalized=lower(part.replaceAll("(?U)\\s+"," ").strip());if(normalized.isEmpty())continue;if(scan.phrases>=MAX_HTML_TOKENS)fail();scan.phrases++;thisList++;if(!scan.keywordSeen.add(normalized))scan.repeated++;
                }scan.largestList=Math.max(scan.largestList,thisList);}
            }else if(t.name().equals("link")){
                Set<String> rel=tokens(attr(t,"rel"));String href=rel.contains("icon")||rel.contains("apple-touch-icon")||rel.contains("apple-touch-icon-precomposed")?attr(t,"href"):null;
                if(href!=null&&!href.isBlank()){if(rel.contains("icon"))scan.icons++;if(rel.contains("apple-touch-icon")||rel.contains("apple-touch-icon-precomposed"))scan.apple++;}
            }
            if(RAW_TEXT.contains(t.name())){
                if(t.selfClosing())fail();int close=rawEnd(s,i,t.name());
                if(t.name().equals("script")&&eq(attr(t,"type"),"application/ld+json")){
                    scan.blocks++;if(attr(t,"src")!=null){scan.unsupportedJson++;i=tag(s,close).end();continue;}int bytes=byteAt[close]-byteAt[i];
                    if(bytes>MAX_JSON_BYTES-scan.jsonBytes){scan.jsonCapped=true;}
                    else{scan.jsonBytes+=bytes;parseJsonLd(s.substring(i,close),p,scan);}
                }
                i=tag(s,close).end();
            }
        }
        scan.complete=true;
    }
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static final class JsonLimit extends RuntimeException{JsonLimit(){super(null,null,false,false);}}
    private static final class JsonUnsupported extends RuntimeException{JsonUnsupported(){super(null,null,false,false);}}
    private enum Scalar{NUMBER,TRUE,FALSE}
    /** Strict bounded JSON syntax only; never loads a context or runs a JSON-LD expansion algorithm. */
    private static final class JsonParser{
        final String text;final Scan scan;int i;
        JsonParser(String text,Scan scan){this.text=text;this.scan=scan;}
        void ws(){while(i<text.length()&&(text.charAt(i)==' '||text.charAt(i)=='\t'||text.charAt(i)=='\r'||text.charAt(i)=='\n'))i++;}
        boolean consume(char x){ws();if(i<text.length()&&text.charAt(i)==x){i++;return true;}return false;}
        void require(char x){if(!consume(x))fail();}
        Object parse(){Object result=value(1);ws();if(i!=text.length())fail();return result;}
        Object value(int depth){
            if(depth>MAX_JSON_DEPTH||scan.jsonNodes>=MAX_JSON_NODES)throw new JsonLimit();
            scan.jsonNodes++;ws();if(i>=text.length())fail();char c=text.charAt(i);
            if(c=='{'){
                i++;Map<String,Object> map=new LinkedHashMap<>();if(consume('}'))return map;
                do{ws();if(i>=text.length()||text.charAt(i)!='"')fail();String key=string();require(':');if(map.containsKey(key))fail();map.put(key,value(depth+1));}while(consume(','));
                require('}');return map;
            }
            if(c=='['){i++;List<Object> list=new ArrayList<>();if(consume(']'))return list;do{list.add(value(depth+1));}while(consume(','));require(']');return list;}
            if(c=='"')return string();
            if(take("true"))return Scalar.TRUE;if(take("false"))return Scalar.FALSE;if(take("null"))return null;
            number();return Scalar.NUMBER;
        }
        boolean take(String token){if(text.startsWith(token,i)){i+=token.length();return true;}return false;}
        String string(){
            if(text.charAt(i++)!='"')fail();var b=new StringBuilder();
            while(i<text.length()){
                char c=text.charAt(i++);
                if(c=='"'){String s=b.toString();for(int j=0;j<s.length();j++)if(Character.isSurrogate(s.charAt(j))){
                    if(!Character.isHighSurrogate(s.charAt(j))||j+1>=s.length()||!Character.isLowSurrogate(s.charAt(j+1)))fail();j++;
                }return s;}
                if(c<32)fail();
                if(c=='\\'){
                    if(i>=text.length())fail();char e=text.charAt(i++);
                    switch(e){
                        case '"','\\','/'->b.append(e);case 'b'->b.append('\b');case 'f'->b.append('\f');case 'n'->b.append('\n');case 'r'->b.append('\r');case 't'->b.append('\t');
                        case 'u'->{if(i+4>text.length())fail();int value=0;for(int j=0;j<4;j++){char digit=text.charAt(i++);int h=digit>='0'&&digit<='9'?digit-'0':digit>='a'&&digit<='f'?digit-'a'+10:digit>='A'&&digit<='F'?digit-'A'+10:-1;if(h<0)fail();value=value*16+h;}b.append((char)value);}
                        default->fail();
                    }
                }else b.append(c);
            }
            fail();return null;
        }
        boolean digit(){return i<text.length()&&text.charAt(i)>='0'&&text.charAt(i)<='9';}
        void number(){
            if(i<text.length()&&text.charAt(i)=='-')i++;if(!digit())fail();
            if(text.charAt(i)=='0')i++;else while(digit())i++;
            if(i<text.length()&&text.charAt(i)=='.'){i++;if(!digit())fail();while(digit())i++;}
            if(i<text.length()&&(text.charAt(i)=='e'||text.charAt(i)=='E')){i++;if(i<text.length()&&(text.charAt(i)=='+'||text.charAt(i)=='-'))i++;if(!digit())fail();while(digit())i++;}
        }
    }
    private static boolean schemaContext(Object v){return v instanceof String s&&Set.of("https://schema.org","https://schema.org/","http://schema.org","http://schema.org/").contains(s);}
    private static void collectTypes(Object value,boolean context,Set<SchemaType> matched){
        if(value instanceof Map<?,?> map){
            if(map.containsKey("@context")){if(!schemaContext(map.get("@context")))throw new JsonUnsupported();context=true;}
            if(map.containsKey("@type")&&!map.containsKey("@value")){
                Object t=map.get("@type");if(t instanceof String s)collectType(s,context,matched);
                else if(t instanceof List<?> list){for(Object item:list){if(!(item instanceof String))throw new JsonUnsupported();collectType((String)item,context,matched);}}
                else throw new JsonUnsupported();
            }
            for(var entry:map.entrySet())if(!Set.of("@context","@type","@value").contains(entry.getKey()))collectTypes(entry.getValue(),context,matched);
        }else if(value instanceof List<?> list)for(Object item:list)collectTypes(item,context,matched);
    }
    private static void collectType(String t,boolean context,Set<SchemaType> matched){
        for(SchemaType type:SchemaType.values()){
            String name=type.name();if(t.equals("https://schema.org/"+name)||t.equals("http://schema.org/"+name)||context&&t.equals(name))matched.add(type);
        }
        // Unexpanded compact/relative identifiers may refer to another vocabulary: do not infer missing expected types.
        if(!context&&!t.startsWith("https://schema.org/")&&!t.startsWith("http://schema.org/"))throw new JsonUnsupported();
    }
    private static void parseJsonLd(String text,Policy p,Scan scan){
        if(scan.jsonCapped)return;
        final Object parsed;
        try{parsed=new JsonParser(text,scan).parse();}
        catch(JsonLimit exceeded){scan.jsonCapped=true;return;}
        catch(ParseFailure invalid){scan.invalidJson++;return;}
        if(!(parsed instanceof Map<?,?>||parsed instanceof List<?>)){scan.unsupportedJson++;return;}
        scan.validJson++;
        try{Set<SchemaType> matched=EnumSet.noneOf(SchemaType.class);collectTypes(parsed,false,matched);matched.retainAll(p.expectedTypes());scan.matched.addAll(matched);}
        catch(JsonUnsupported unsupported){scan.unsupportedJson++;}
    }
}
