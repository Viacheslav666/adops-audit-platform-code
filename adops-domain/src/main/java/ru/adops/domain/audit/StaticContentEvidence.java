package ru.adops.domain.audit;

import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;

/**
 * Independent S2g static-source evidence. No network, renderer, DOM, schema context loading,
 * credential use, or execution. Only one already-authorized first-hop response.
 * Every outcome is local and incomplete; no parent metric PASS.
 */
public final class StaticContentEvidence {
    private StaticContentEvidence(){}
    public static final String REVISION="static-content-evidence-v1",TEL_REVISION="canonical-tel-v1",MAILTO_REVISION="canonical-mailto-v1";
    public static final int MAX_BODY=1_048_576,MAX_HTML_TOKENS=10_000,MAX_JSON_BYTES=65_536,
        MAX_JSON_DEPTH=64,MAX_JSON_NODES=10_000,MAX_REFS=1000,MAX_POLICY=100;
    private static final int MAX_HEADER_BYTES=32768,MAX_HEADERS=128,MAX_ATTR=128,MAX_STACK=64;
    private static final Set<String> RAW_TEXT=Set.of("script","style","title","textarea","xmp","iframe","noembed","noframes");
    private static final Set<String> VOID=Set.of("area","base","br","col","embed","hr","img","input","link","meta","param","source","track","wbr");
    // Parse a restrictive lexical subset, not HTML5 tree construction or recovery.
    private static final Set<String> UNSUPPORTED_CONTEXT=Set.of("template","noscript","svg","math","plaintext","select","option","optgroup","button","frameset","frame",
        "table","thead","tbody","tfoot","tr","td","th","caption","colgroup","form","object","applet","listing","ruby","rt","rp","details","dialog");
    private static final Set<String> EMPHASIS=Set.of("strong","b","em");
    private static final Set<String> RESOURCE_SRC=Set.of("script","img","iframe","source","audio","video","track","embed","input");
    public enum LocalVerdict {FAIL,PARTIAL,NO_DATA}
    public enum BodyState {COMPLETE_UTF8_HTML,COMPLETE_UTF8_TEXT,NON_SUCCESS,BODY_INCOMPLETE,NON_IDENTITY,UNSUPPORTED_MEDIA,INVALID_UTF8,UNSUPPORTED_CHARSET,INVALID_HEADERS,PARSER_LIMIT}
    public enum Reason {POLICY_MISSING,SOURCE_UNAVAILABLE,BODY_INCOMPLETE,UNSUPPORTED_MEDIA,PARSER_LIMIT,
        EXPECTED_LINK_ENCODING_INVALID,LINK_ENCODING_OBSERVED,HEADINGS_OBSERVED,PARAGRAPH_EMPHASIS_OBSERVED,
        JSON_LD_INVALID,SCHEMA_PROPERTIES_OBSERVED,CONTACT_DECLARATIONS_OBSERVED,
        COMPANY_FACT_MISMATCH,COMPANY_FACTS_OBSERVED,LLMS_REQUIRED_MISSING,LLMS_HTML_IMITATION,LLMS_TEXT_OBSERVED,LLMS_OPTIONAL_OR_UNAVAILABLE,
        RESOURCE_DECLARATIONS_OBSERVED,DISALLOWED_STATIC_ORIGIN}
    public enum MissingSource {LINK_INVENTORY,SITEMAP_XML,RENDERED_DOM,EDITOR_REVIEW,TEMPLATE_INVENTORY,
        SCHEMA_VALIDATOR,RICH_RESULTS,VISIBLE_CONTENT,CONTACT_REGISTRY,COMPANY_REGISTRY,LLMS_SEMANTIC_REVIEW,RESOURCE_HAR}
    public enum SchemaType {Article,Event,Product,FAQPage,Review,Organization,LocalBusiness,Service}
    public enum Property {HEADLINE,START_DATE,MAIN_ENTITY,ITEM_REVIEWED,OFFER_PRICE}
    private enum CharsetClaim{UTF8,OTHER,ABSENT,INVALID,CONFLICT}
    public enum CompanyField {NAME,URL,TELEPHONE,EMAIL}
    public record Finding(LocalVerdict verdict,boolean complete,List<Reason> reasons,Set<MissingSource> missingSources){
        public Finding{
            Objects.requireNonNull(verdict);if(complete)throw new IllegalArgumentException("Only local observations");
            reasons=List.copyOf(reasons);missingSources=ordered(missingSources);
        }
    }
    public record SchemaTemplate(SchemaType expectedType,Set<Property> requiredProperties){
        public SchemaTemplate{
            Objects.requireNonNull(expectedType);requiredProperties=ordered(requiredProperties);
            if(!Set.of(SchemaType.Article,SchemaType.Event,SchemaType.Product,SchemaType.FAQPage,SchemaType.Review).contains(expectedType)
                ||requiredProperties.isEmpty()||!Set.of(requiredProperty(expectedType)).containsAll(requiredProperties))throw new IllegalArgumentException("Invalid template");
        }
    }
    public record ContactPolicy(Set<String> approvedCanonicalHashes){
        public ContactPolicy{approvedCanonicalHashes=hashes(approvedCanonicalHashes,false);}
    }
    public record CompanyPolicy(SchemaType type,String idSha256,Map<CompanyField,String> expectedHashes){
        public CompanyPolicy{
            if(!Set.of(SchemaType.Organization,SchemaType.LocalBusiness,SchemaType.Service).contains(type)||!validHash(idSha256)
                ||expectedHashes==null||expectedHashes.isEmpty()||expectedHashes.size()>CompanyField.values().length)
                throw new IllegalArgumentException("Invalid company policy");
            var out=new TreeMap<CompanyField,String>(Comparator.comparing(Enum::name));for(var e:expectedHashes.entrySet()){
                if(e.getKey()==null||!validHash(e.getValue()))throw new IllegalArgumentException("Invalid company hash");out.put(e.getKey(),e.getValue());}
            expectedHashes=Collections.unmodifiableMap(out);
        }
    }
    public record ResourcePolicy(Set<String> allowedOrigins){
        public ResourcePolicy{
            if(allowedOrigins==null||allowedOrigins.size()>MAX_POLICY)throw new IllegalArgumentException("Invalid resource policy");
            var out=new TreeSet<String>();for(String s:allowedOrigins){URI u=parseUri(s);String o=origin(u);if(o==null||!s.equals(o+"/")||u.getPort()!=-1)throw new IllegalArgumentException("Expected exact canonical HTTP origin");out.add(s);}
            allowedOrigins=Collections.unmodifiableSet(out);
        }
    }
    /** null means no rule selected; explicit owner inputs only, no implicit defaults. */
    public record Policy(Set<String> expectedRawInternalHrefHashes,boolean headings,boolean emphasis,
        SchemaTemplate schema,ContactPolicy telephone,ContactPolicy mailto,CompanyPolicy company,Boolean llmsRequired,ResourcePolicy resources){
        public Policy{expectedRawInternalHrefHashes=expectedRawInternalHrefHashes==null?null:hashes(expectedRawInternalHrefHashes,false);}
    }
    public record Response(String exactTargetUrl,boolean https,boolean tlsVerified,int status,boolean headersComplete,boolean bodyComplete,
                           List<StaticHtmlEvidence.Header> headers,byte[] body){
        public Response{
            URI u=parseUri(exactTargetUrl);String o=origin(u);
            if(o==null||u.getRawFragment()!=null||u.getRawQuery()!=null||!exactTargetUrl.equals(o+u.getRawPath())||!u.getRawPath().startsWith("/")||
                u.getRawPath().contains("//")||u.getRawPath().contains("%")||!u.normalize().equals(u)||https!=u.getScheme().equals("https")
                ||u.getPort()!=-1||body==null||body.length>MAX_BODY||headers==null||headers.size()>MAX_HEADERS||status<200||status>599)
                throw new IllegalArgumentException("Invalid exact response binding");
            headers=List.copyOf(headers);body=body.clone();
        }
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "StaticContentResponse[redacted]";}
    }
    public record LinkFacts(int declarations,int matchedExpected,int malformedExpected,int ambiguousExpected,int unsupportedExpected){}
    public record HeadingFacts(List<Integer> levelCounts,int emptyHeadings,int downwardLevelSkips){
        public HeadingFacts{levelCounts=List.copyOf(levelCounts);}
    }
    public record EmphasisFacts(int paragraphs,int paragraphsWithEmphasis,int fullyEmphasizedParagraphs,int paragraphWords,int emphasizedWords){}
    public record SchemaFacts(int jsonBlocks,int invalidJson,int unsupportedJson,int jsonBytes,int jsonNodes,int applicableItems,
                              int expectedProperties,int presentProperties,int wrongTypeProperties,int missingProperties,boolean jsonCapped){}
    public record ContactFacts(int declarations,int canonicalMatches,int canonicalUnmatched,int malformed,int unsupported){}
    public record CompanyFacts(int applicableItems,int identityMatches,int expectedFields,int matchingFields,int mismatchingFields,int missingFields,int unsupportedFields,boolean uniqueIdentityComparable,boolean allIdsCanonicalAbsolute){}
    public record LlmsFacts(int status,boolean exactPath,boolean htmlImitation,boolean textObserved,int markdownHeadings,int markdownLinks,boolean markdownCountCapped){}
    public record ResourceFacts(int declarations,int classified,int allowed,int disallowed,int unsupported,boolean unsupportedBase){}
    public record Result(String revision,BodyState bodyState,String bodySha256,LinkFacts links,HeadingFacts headings,EmphasisFacts emphasis,
                         SchemaFacts schema,ContactFacts telephone,ContactFacts mailto,CompanyFacts company,LlmsFacts llms,ResourceFacts resources,
                         Map<String,Finding> findings,boolean parentMetricPassAuthorized){
        public Result{findings=Collections.unmodifiableMap(new TreeMap<>(findings));if(parentMetricPassAuthorized)throw new IllegalArgumentException("No parent PASS");}
    }
    private static <E extends Enum<E>> Set<E> ordered(Collection<E> input){
        var out=new TreeSet<E>(Comparator.comparing(Enum::name));out.addAll(Objects.requireNonNull(input));return Collections.unmodifiableSet(out);
    }
    private static boolean validHash(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static Set<String> hashes(Set<String> values,boolean emptyAllowed){
        if(values==null||values.size()>MAX_POLICY||!emptyAllowed&&values.isEmpty()||values.stream().anyMatch(x->!validHash(x)))throw new IllegalArgumentException("Invalid hashes");
        return Collections.unmodifiableSet(new TreeSet<>(values));
    }
    public static String sha256(String s){return sha(s.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static URI parseUri(String s){try{return s==null||s.length()>8192?null:new URI(s);}catch(Exception bad){return null;}}
    private static String origin(URI u){
        if(u==null||!u.isAbsolute()||u.isOpaque()||u.getRawUserInfo()!=null||u.getHost()==null||u.getRawAuthority()==null||
            !Set.of("http","https").contains(u.getScheme())||u.getHost().length()>253||u.getHost().endsWith(".")||
            !u.getHost().matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+")||u.getHost().matches("[0-9.]+"))
            return null;
        int port=u.getPort(),defaultPort=u.getScheme().equals("https")?443:80;
        if(port==0||port>65535)return null;
        String suffix=port==-1||port==defaultPort?"":":"+port;
        if(!u.getRawAuthority().equals(u.getHost()+suffix)&&!u.getRawAuthority().equals(u.getHost()+":"+defaultPort))return null;
        return u.getScheme()+"://"+u.getHost()+suffix;
    }
    private static String utf8(byte[] b){try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();}catch(CharacterCodingException bad){return null;}}
    private static final class ParseFailure extends RuntimeException{ParseFailure(){super(null,null,false,false);}}
    private static void fail(){throw new ParseFailure();}
    private static final class Scan {
        boolean complete,nonUtf8Meta,jsonCapped,unsupportedBase;
        int tokens,refs,jsonBytes,jsonNodes,blocks,invalidJson,unsupportedJson,emptyHeadings,levelSkips,priorHeading;
        final int[] levels=new int[6];int paragraphs,withEmphasis,fullyEmphasized,words,emphasizedWords;
        final List<String> hrefs=new ArrayList<>(),resourceRefs=new ArrayList<>();
        final List<SchemaNode> nodes=new ArrayList<>();final Map<String,Integer> idOccurrences=new HashMap<>();
        String base;
    }
    private record SchemaNode(Set<SchemaType> types,Map<?,?> data){}
    private static final class Frame {
        final String name;boolean nonBlank,word;
        int words,emphasizedWords;boolean currentWordEmphasized;
        Frame(String name){this.name=name;}
    }
    private static boolean heading(String n){return n.length()==2&&n.charAt(0)=='h'&&n.charAt(1)>='1'&&n.charAt(1)<='6';}
    private static boolean pOrHeading(Frame f){return f.name.equals("p")||heading(f.name);}
    private static Frame currentText(Deque<Frame> stack){for(Frame f:stack)if(pOrHeading(f))return f;return null;}
    private static void countText(String text,Deque<Frame> stack){
        Frame frame=currentText(stack);if(frame==null)return;
        // No guessed entity decoding for word counts; references could alter whitespace or visibility.
        if(text.indexOf('&')>=0||text.indexOf('\0')>=0)fail();
        boolean emphasized=stack.stream().anyMatch(f->EMPHASIS.contains(f.name));
        text.codePoints().forEach(cp->{
            if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp))frame.nonBlank=true;
            if(Character.isLetterOrDigit(cp)){
                if(!frame.word){frame.word=true;frame.words++;frame.currentWordEmphasized=emphasized;if(emphasized)frame.emphasizedWords++;}
                else if(frame.currentWordEmphasized&&!emphasized){frame.emphasizedWords--;frame.currentWordEmphasized=false;}
            }else if(Character.getType(cp)!=Character.NON_SPACING_MARK&&Character.getType(cp)!=Character.COMBINING_SPACING_MARK&&Character.getType(cp)!=Character.ENCLOSING_MARK){frame.word=false;frame.currentWordEmphasized=false;}
        });
    }
    private static void endFrame(Frame f,Scan s){
        if(heading(f.name)){int n=f.name.charAt(1)-'1';s.levels[n]++;if(!f.nonBlank)s.emptyHeadings++;
            if(s.priorHeading>0&&n+1>s.priorHeading+1)s.levelSkips++;s.priorHeading=n+1;}
        if(f.name.equals("p")){s.paragraphs++;s.words+=f.words;s.emphasizedWords+=f.emphasizedWords;if(f.emphasizedWords>0)s.withEmphasis++;
            if(f.words>0&&f.words==f.emphasizedWords)s.fullyEmphasized++;}
    }
    private static void addRef(List<String> list,String raw,Scan s){
        if(raw==null)return;if(s.refs>=MAX_REFS)fail();s.refs++;list.add(raw);
    }
    private static void addResource(String raw,Scan s){addRef(s.resourceRefs,raw,s);}
    private static void consumeSrcset(String raw,Scan s){
        if(raw==null)return;
        // Only a narrow whitespace-separated candidate syntax; do not identify data URLs or ambiguous commas as hosts.
        if(raw.contains("&")||raw.toLowerCase(Locale.ROOT).contains("data:")){addResource("",s);return;}
        for(String candidate:raw.split(",",-1)){
            String x=candidate.strip();String[] parts=x.split("[ \\t\\r\\n\\f]+",-1);
            if(parts.length<1||parts.length>2||parts[0].isEmpty()||parts.length==2&&!parts[1].matches("(?:[1-9][0-9]{0,8}w|(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)x)")){addResource("",s);continue;}
            addResource(parts[0],s);
        }
    }
    private static void scanHtml(String html,Scan s){
        if(html.indexOf(0)>=0)fail();
        var stack=new ArrayDeque<Frame>();int[] byteAt=offsets(html);
        for(int i=html.startsWith("\uFEFF")?1:0;i<html.length();){
            int start=html.indexOf('<',i);
            if(start<0){countText(html.substring(i),stack);break;}
            countText(html.substring(i,start),stack);
            if(s.tokens>=MAX_HTML_TOKENS)fail();s.tokens++;
            if(html.startsWith("<!--",start)){
                int close=html.indexOf("-->",start+4);if(close<0)fail();String c=html.substring(start+4,close);
                if(c.startsWith(">")||c.startsWith("->")||c.contains("<!--")||c.contains("--!>")||c.endsWith("<!-"))fail();i=close+3;continue;
            }
            if(startsIgnoreCase(html,start,"<!doctype")){
                int close=html.indexOf('>',start+2);if(close<0||!html.substring(start,close+1).matches("(?i)<!doctype[ \\t\\r\\n\\f]+html[ \\t\\r\\n\\f]*>")||!stack.isEmpty())fail();i=close+1;continue;
            }
            if(start+1>=html.length())fail();char next=html.charAt(start+1);
            if(next=='!'||next=='?')fail();
            if(next!='/'&&!asciiName(next)){countText("<",stack);i=start+1;continue;}
            Tag t=tag(html,start);i=t.end();String n=t.name();
            if(UNSUPPORTED_CONTEXT.contains(n))fail();
            if(t.closing()){
                if(stack.isEmpty()||!stack.peek().name.equals(n)||VOID.contains(n))fail();
                endFrame(stack.pop(),s);continue;
            }
            if(t.selfClosing()&&!VOID.contains(n))fail();
            // Reject constructs requiring implicit p/heading closure or HTML insertion mode correction.
            Frame text=currentText(stack);
            if(text!=null&&!Set.of("a","span","strong","b","em","i","u","s","small","sub","sup","br","wbr","img","mark","code","abbr").contains(n))fail();
            if(n.equals("a")&&stack.stream().anyMatch(f->f.name.equals("a")))fail();
            if(Set.of("html","head","body").contains(n)&&stack.stream().anyMatch(f->!f.name.equals("html")))fail();
            if(n.equals("html")&&!stack.isEmpty())fail();
            if(n.equals("meta")){
                String direct=attr(t,"charset"),equiv=attr(t,"http-equiv");
                if(direct!=null&&!direct.equalsIgnoreCase("utf-8")||eq(equiv,"content-type"))s.nonUtf8Meta=true;
            }
            if(n.equals("base")){
                String candidate=attr(t,"href");if(candidate==null||s.base!=null)s.unsupportedBase=true;else s.base=candidate;
            }
            if(n.equals("a"))addRef(s.hrefs,t.attrs().get("href"),s);
            if(RESOURCE_SRC.contains(n))addResource(t.attrs().get("src"),s);
            if(n.equals("img")||n.equals("source"))consumeSrcset(t.attrs().get("srcset"),s);
            if(n.equals("link")){
                Set<String> rel=tokens(attr(t,"rel"));if(rel.contains("stylesheet")||rel.contains("preload")||rel.contains("modulepreload"))addResource(t.attrs().get("href"),s);
            }
            if(n.equals("br")&&text!=null){text.word=false;text.currentWordEmphasized=false;}
            if(RAW_TEXT.contains(n)){
                int close=rawEnd(html,i,n);
                if(n.equals("script")&&eq(attr(t,"type"),"application/ld+json")){
                    if(s.blocks>=MAX_REFS)fail();s.blocks++;int bytes=byteAt[close]-byteAt[i];
                    if(attr(t,"src")!=null)s.unsupportedJson++;
                    else if(bytes>MAX_JSON_BYTES-s.jsonBytes)s.jsonCapped=true;
                    else if(!s.jsonCapped){s.jsonBytes+=bytes;parseJson(html.substring(i,close),s);}
                }
                i=tag(html,close).end();continue;
            }
            if(!VOID.contains(n)){if(stack.size()>=MAX_STACK)fail();stack.push(new Frame(n));}
        }
        if(!stack.isEmpty())fail();s.complete=true;
    }
    private record Headers(boolean valid,Map<String,List<String>> values){}
    private record Media(boolean html,CharsetClaim charset){}
    private static Headers headers(List<StaticHtmlEvidence.Header> hs){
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
    private static final class JsonLimit extends RuntimeException{JsonLimit(){super(null,null,false,false);}}
    private static final class JsonUnsupported extends RuntimeException{JsonUnsupported(){super(null,null,false,false);}}
    private enum Scalar{TRUE,FALSE}
    private record Num(String lexeme){}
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
                do{ws();if(i>=text.length()||text.charAt(i)!='"')fail();String key=string();require(':');if(map.containsKey(key))throw new JsonUnsupported();map.put(key,value(depth+1));}while(consume(','));
                require('}');return map;
            }
            if(c=='['){i++;List<Object> list=new ArrayList<>();if(consume(']'))return list;do{list.add(value(depth+1));}while(consume(','));require(']');return list;}
            if(c=='"')return string();
            if(take("true"))return Scalar.TRUE;if(take("false"))return Scalar.FALSE;if(take("null"))return null;
            int start=i;number();return new Num(text.substring(start,i));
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
    private static void collectNodes(Object value,boolean context,List<SchemaNode> nodes,Map<String,Integer> ids){
        if(value instanceof Map<?,?> m){
            if(m.containsKey("@context")){if(!schemaContext(m.get("@context")))throw new JsonUnsupported();context=true;}
            if(m.containsKey("@value")||m.containsKey("@reverse")||m.containsKey("@nest")||m.containsKey("@included"))throw new JsonUnsupported();
            if(m.containsKey("@id")){Object id=m.get("@id");if(!(id instanceof String raw)||exactCompanyString(raw)==null)throw new JsonUnsupported();if(ids.size()>=MAX_REFS&&!ids.containsKey(raw))throw new JsonLimit();ids.merge(raw,1,Integer::sum);}
            if(m.containsKey("@type")){
                var types=EnumSet.noneOf(SchemaType.class);Object t=m.get("@type");
                if(t instanceof String x)type(x,context,types);
                else if(t instanceof List<?> list){for(Object x:list){if(!(x instanceof String a))throw new JsonUnsupported();type(a,context,types);}}
                else throw new JsonUnsupported();
                if(!types.isEmpty()){
                    if(!context)throw new JsonUnsupported();
                    if(nodes.size()>=MAX_REFS)throw new JsonLimit();
                    nodes.add(new SchemaNode(types,m));
                }
            }
            for(var e:m.entrySet())if(!Set.of("@context","@type","@id").contains(e.getKey()))collectNodes(e.getValue(),context,nodes,ids);
        }else if(value instanceof List<?> list)for(Object x:list)collectNodes(x,context,nodes,ids);
    }
    private static void type(String t,boolean context,Set<SchemaType> types){
        for(SchemaType v:SchemaType.values()){String n=v.name();if(t.equals("https://schema.org/"+n)||t.equals("http://schema.org/"+n)||context&&t.equals(n))types.add(v);}
        if(!context&&!t.startsWith("https://schema.org/")&&!t.startsWith("http://schema.org/"))throw new JsonUnsupported();
    }
    private static void parseJson(String text,Scan s){
        Object result;try{result=new JsonParser(text,s).parse();}
        catch(JsonLimit exceeded){s.jsonCapped=true;return;}catch(JsonUnsupported ambiguous){s.unsupportedJson++;return;}catch(ParseFailure bad){s.invalidJson++;return;}
        if(!(result instanceof Map<?,?>||result instanceof List<?>)){s.unsupportedJson++;return;}
        var available=new ArrayList<SchemaNode>();var ids=new HashMap<String,Integer>();try{collectNodes(result,false,available,ids);if(available.size()>MAX_REFS-s.nodes.size()||ids.keySet().stream().filter(x->!s.idOccurrences.containsKey(x)).count()>MAX_REFS-s.idOccurrences.size())throw new JsonLimit();s.nodes.addAll(available);ids.forEach((id,n)->s.idOccurrences.merge(id,n,Integer::sum));}
        catch(JsonUnsupported bad){s.unsupportedJson++;}catch(JsonLimit exceeded){s.jsonCapped=true;}
    }
    private enum RefState{VALID,INVALID,AMBIGUOUS,UNSUPPORTED}
    private record Decoded(RefState state,String text){}
    private static int hex(char c){return c>='0'&&c<='9'?c-'0':c>='A'&&c<='F'?c-'A'+10:c>='a'&&c<='f'?c-'a'+10:-1;}
    private static Decoded percent(String raw){
        if(raw==null||raw.length()>8192)return new Decoded(RefState.UNSUPPORTED,null);
        StringBuilder out=new StringBuilder();boolean doubleEncode=false;
        for(int i=0;i<raw.length();){
            char c=raw.charAt(i);
            if(c!='%'){if(Character.isISOControl(c)||c=='\\'||c=='\u007f')return new Decoded(RefState.UNSUPPORTED,null);out.append(c);i++;continue;}
            var bytes=new java.io.ByteArrayOutputStream();
            while(i<raw.length()&&raw.charAt(i)=='%'){
                if(i+2>=raw.length())return new Decoded(RefState.INVALID,null);
                int a=hex(raw.charAt(i+1)),b=hex(raw.charAt(i+2));if(a<0||b<0)return new Decoded(RefState.INVALID,null);
                int octet=a*16+b;if(octet==37)doubleEncode=true;bytes.write(octet);i+=3;
            }
            String text=utf8(bytes.toByteArray());if(text==null)return new Decoded(RefState.INVALID,null);if(text.codePoints().anyMatch(x->Character.isISOControl(x)||x=='\\'))return new Decoded(RefState.UNSUPPORTED,null);
            out.append(text);
        }
        return new Decoded(doubleEncode?RefState.AMBIGUOUS:RefState.VALID,out.toString());
    }
    private static boolean exactInternalLexical(String raw,String o,boolean noBase){
        if(raw.startsWith(o+"/"))return true;
        return noBase&&!raw.isEmpty()&&!raw.startsWith("//")&&!raw.startsWith("/\\")&&!raw.startsWith("\\")&&!raw.split("[/?#]",2)[0].contains(":");
    }
    private static LinkFacts links(Scan s,Policy p,String o){
        int n=0,matched=0,bad=0,ambiguous=0,unsupported=0;
        for(String href:s.hrefs){
            n++;if(p.expectedRawInternalHrefHashes()==null||!p.expectedRawInternalHrefHashes().contains(sha256(href)))continue;matched++;
            if(!exactInternalLexical(href,o,s.base==null&&!s.unsupportedBase)||href.contains("&")||href.indexOf('#')>=0||href.codePoints().anyMatch(x->Character.isISOControl(x)||Character.isWhitespace(x))){unsupported++;continue;}
            Decoded d=percent(href);
            if(d.state()==RefState.INVALID)bad++;
            else if(d.state()==RefState.AMBIGUOUS||href.contains("?"))ambiguous++;
            else if(d.state()!=RefState.VALID||parseUri(href)==null)unsupported++;
        }
        return new LinkFacts(n,matched,bad,ambiguous,unsupported);
    }

    private static Property requiredProperty(SchemaType t){return switch(t){
        case Article->Property.HEADLINE;case Event->Property.START_DATE;case FAQPage->Property.MAIN_ENTITY;
        case Review->Property.ITEM_REVIEWED;case Product->Property.OFFER_PRICE;default->throw new IllegalArgumentException("Invalid template type");};}
    private static String propertyName(Property p){return switch(p){
        case HEADLINE->"headline";case START_DATE->"startDate";case MAIN_ENTITY->"mainEntity";case ITEM_REVIEWED->"itemReviewed";case OFFER_PRICE->"offers";};}
    private static boolean date(String value){
        try{java.time.LocalDate.parse(value);return true;}catch(java.time.format.DateTimeParseException ex){}
        try{java.time.OffsetDateTime.parse(value);return true;}catch(java.time.format.DateTimeParseException ex){}
        try{java.time.LocalDateTime.parse(value);return true;}catch(java.time.format.DateTimeParseException ex){return false;}
    }
    private static boolean price(Object value){
        if(!(value instanceof Map<?,?> m))return false;
        if(m.containsKey("priceSpecification")||"AggregateOffer".equals(m.get("@type")))return false;
        if(m.containsKey("@type")&&!(m.get("@type") instanceof String t&&Set.of("Offer","https://schema.org/Offer","http://schema.org/Offer").contains(t)))return false;
        Object p=m.get("price");String raw=p instanceof Num n?n.lexeme():p instanceof String st?st:null;
        return raw!=null&&raw.length()<=64&&raw.matches("[0-9]+(?:\\.[0-9]+)?");
    }
    private static boolean wrongProperty(Property p,Object value){return !switch(p){
        case HEADLINE->value instanceof String text&&!text.isBlank();
        case START_DATE->value instanceof String text&&date(text);
        case MAIN_ENTITY->value instanceof Map<?,?>||value instanceof List<?> list&&!list.isEmpty();
        case ITEM_REVIEWED->value instanceof Map<?,?>||value instanceof String str&&origin(parseUri(str))!=null;
        case OFFER_PRICE->price(value)||value instanceof List<?> list&&!list.isEmpty()&&list.stream().allMatch(StaticContentEvidence::price);
    };}
    private static SchemaFacts schema(Scan s,SchemaTemplate template){
        int applicable=0,present=0,wrong=0,missing=0;
        if(template!=null){
            List<SchemaNode> nodes=s.nodes.stream().filter(n->n.types().contains(template.expectedType())).toList();applicable=nodes.size();
            if(applicable==1){Map<?,?> node=nodes.getFirst().data();
                for(Property prop:template.requiredProperties()){
                    String name=propertyName(prop);if(!node.containsKey(name)||node.get(name)==null){missing++;continue;}
                    present++;if(wrongProperty(prop,node.get(name)))wrong++;
                }
            }
        }
        return new SchemaFacts(s.blocks,s.invalidJson,s.unsupportedJson,s.jsonBytes,s.jsonNodes,applicable,
            template==null?0:template.requiredProperties().size(),present,wrong,missing,s.jsonCapped);
    }
    private record ContactValue(RefState state,String canonical){}
    private static ContactValue tel(String raw){
        if(raw==null||raw.contains("&"))return new ContactValue(RefState.UNSUPPORTED,null);
        Decoded d=percent(raw);if(d.state()!=RefState.VALID)return new ContactValue(d.state(),null);
        String v=d.text();if(!v.startsWith("+"))return new ContactValue(RefState.UNSUPPORTED,null);
        if(!v.matches("\\+[0-9().-]+(?:;ext=[0-9]{1,20})?"))return new ContactValue(v.contains(";")?RefState.UNSUPPORTED:RefState.INVALID,null);
        String[] parts=v.split(";ext=",-1);String digits=parts[0].replaceAll("[().-]","");
        if(!digits.matches("\\+[1-9][0-9]{1,14}"))return new ContactValue(RefState.INVALID,null);
        return new ContactValue(RefState.VALID,"tel:"+digits+(parts.length==2?";ext="+parts[1]:""));
    }
    private static ContactValue mail(String raw){
        if(raw==null||raw.contains("?")||raw.contains("&")||raw.contains(",")||raw.contains(";"))return new ContactValue(RefState.UNSUPPORTED,null);
        Decoded d=percent(raw);if(d.state()!=RefState.VALID)return new ContactValue(d.state(),null);
        String v=d.text();int at=v.lastIndexOf('@');if(at<1||at!=v.indexOf('@'))return new ContactValue(RefState.INVALID,null);
        String local=v.substring(0,at),rawDomain=v.substring(at+1);if(rawDomain.chars().anyMatch(c->c>127))return new ContactValue(RefState.UNSUPPORTED,null);String domain=rawDomain.toLowerCase(Locale.ROOT);
        if(local.length()>64||!local.matches("[A-Za-z0-9!#$%&'*+/=^_{|}~.-]+")||local.startsWith(".")||local.endsWith(".")||local.contains("..")
            ||!Objects.equals("https://"+domain,origin(parseUri("https://"+domain))))return new ContactValue(RefState.UNSUPPORTED,null);
        return new ContactValue(RefState.VALID,"mailto:"+local+"@"+domain);
    }
    public static String canonicalTelephoneSha256(String uri){
        if(uri==null||!uri.regionMatches(true,0,"tel:",0,4))throw new IllegalArgumentException("Expected tel URI");
        var c=tel(uri.substring(4));if(c.state()!=RefState.VALID)throw new IllegalArgumentException("Unsupported canonical tel");return sha256(c.canonical());
    }
    public static String canonicalMailtoSha256(String uri){
        if(uri==null||!uri.regionMatches(true,0,"mailto:",0,7))throw new IllegalArgumentException("Expected mailto URI");
        var c=mail(uri.substring(7));if(c.state()!=RefState.VALID)throw new IllegalArgumentException("Unsupported canonical mailto");return sha256(c.canonical());
    }
    private static ContactFacts contacts(Scan s,ContactPolicy policy,boolean phone){
        int n=0,matched=0,unmatched=0,bad=0,unsupported=0;String scheme=phone?"tel:":"mailto:";
        for(String raw:s.hrefs){
            if(!raw.regionMatches(true,0,scheme,0,scheme.length()))continue;n++;
            ContactValue v=phone?tel(raw.substring(scheme.length())):mail(raw.substring(scheme.length()));
            if(v.state()==RefState.INVALID)bad++;
            else if(v.state()!=RefState.VALID||policy==null)unsupported++;
            else if(policy.approvedCanonicalHashes().contains(sha256(v.canonical())))matched++;else unmatched++;
        }
        return new ContactFacts(n,matched,unmatched,bad,unsupported);
    }

    private static String exactCompanyString(Object raw){
        return raw instanceof String value&&!value.isBlank()&&value.length()<=8192&&!value.codePoints().anyMatch(Character::isISOControl)?value:null;
    }
    private static String canonicalIdentity(String raw){return exactCompanyString(raw);}
    private static boolean supportedAbsoluteIdentity(String raw){
        URI u=parseUri(raw);String o=origin(u);
        return o!=null&&u.getPort()==-1&&u.getRawQuery()==null&&u.getRawPath()!=null&&!u.getRawPath().isEmpty()&&
            !u.getRawPath().contains("%")&&!u.getRawPath().contains("//")&&Arrays.stream(u.getRawPath().split("/",-1)).noneMatch(s->s.equals(".")||s.equals(".."))&&raw.chars().allMatch(c->c>=33&&c<=126)&&(u.getRawFragment()==null||!u.getRawFragment().contains("%"))&&u.normalize().equals(u)&&
            raw.equals(o+u.getRawPath()+(u.getRawFragment()==null?"":"#"+u.getRawFragment()));
    }
    private static String companyValue(CompanyField field,Object raw){return exactCompanyString(raw);}
    public static String canonicalCompanyIdentitySha256(String identity){
        String c=canonicalIdentity(identity);if(c==null)throw new IllegalArgumentException("Unsupported company identity");return sha256(c);
    }
    public static String canonicalCompanyFactSha256(CompanyField field,String value){
        String c=companyValue(Objects.requireNonNull(field),value);if(c==null)throw new IllegalArgumentException("Unsupported company fact");return sha256(c);
    }
    private static String companyProperty(CompanyField f){return switch(f){case NAME->"name";case URL->"url";case TELEPHONE->"telephone";case EMAIL->"email";};}
    private static CompanyFacts company(Scan s,CompanyPolicy p){
        if(p==null)return new CompanyFacts(0,0,0,0,0,0,0,false,false);
        List<SchemaNode> applicable=s.nodes.stream().filter(n->n.types().contains(p.type())).toList();
        List<SchemaNode> matched=applicable.stream().filter(n->n.data().get("@id") instanceof String id&&canonicalIdentity(id)!=null&&sha256(id).equals(p.idSha256())).toList();
        int expected=p.expectedHashes().size(),same=0,wrong=0,missing=0,unsupported=0;
        boolean unique=applicable.size()==1&&matched.size()==1&&s.idOccurrences.getOrDefault(matched.getFirst().data().get("@id"),0)==1;
        boolean allAbsolute=!s.idOccurrences.isEmpty()&&s.idOccurrences.keySet().stream().allMatch(StaticContentEvidence::supportedAbsoluteIdentity);
        if(unique){var node=matched.getFirst().data();
            for(var e:p.expectedHashes().entrySet()){
                Object raw=node.get(companyProperty(e.getKey()));if(raw==null){missing++;continue;}
                String canonical=companyValue(e.getKey(),raw);if(canonical==null){unsupported++;continue;}
                if(sha256(canonical).equals(e.getValue()))same++;else wrong++;
            }
        }
        return new CompanyFacts(applicable.size(),matched.size(),expected,same,wrong,missing,unsupported,unique,allAbsolute);
    }

    private static ResourceFacts resources(Scan s,ResourcePolicy p,URI request){
        int classified=0,allowed=0,denied=0,unsupported=0;URI base=request;boolean badBase=s.unsupportedBase;
        if(s.base!=null){
            URI declared=parseUri(s.base);
            if(declared==null||declared.getRawUserInfo()!=null||declared.getRawFragment()!=null||declared.getRawQuery()!=null)badBase=true;
            else{
                try{URI candidate=request.resolve(declared);if(!Objects.equals(origin(candidate),origin(request))||!candidate.normalize().equals(candidate))badBase=true;else base=candidate;}
                catch(IllegalArgumentException ex){badBase=true;}
            }
        }
        for(String raw:s.resourceRefs){
            if(badBase||raw.isEmpty()||raw.contains("&")||raw.contains("\\")||raw.codePoints().anyMatch(Character::isWhitespace)){unsupported++;continue;}
            URI ref=parseUri(raw);if(ref==null||ref.getRawUserInfo()!=null||ref.getRawFragment()!=null){unsupported++;continue;}
            URI resolved;try{resolved=base.resolve(ref);}catch(IllegalArgumentException ex){unsupported++;continue;}
            String o=origin(resolved);if(o==null||p==null){unsupported++;continue;}classified++;
            if(p.allowedOrigins().contains(o+"/"))allowed++;else denied++;
        }
        return new ResourceFacts(s.resourceRefs.size(),classified,allowed,denied,unsupported,badBase);
    }
    private static LlmsFacts llms(Response r,URI u,Headers h,String decoded){
        boolean exact=u.getRawPath().equals("/llms.txt");int headings=0,links=0;boolean imitation=false,observed=false,capped=false;
        if(exact&&r.status()==200&&decoded!=null){
            String trim=decoded.stripLeading();if(trim.startsWith("\uFEFF"))trim=trim.substring(1).stripLeading();
            String media=values(h,"content-type").getFirst().split(";",2)[0].strip().toLowerCase(Locale.ROOT);
            imitation=media.equals("text/html")&&(trim.matches("(?is)^<!doctype\\s+html\\s*>.*")||trim.matches("(?is)^<html(?:\\s[^>]*|)>.*"));
            observed=media.equals("text/plain")||media.equals("text/markdown");
            if(observed){int lineCount=0;for(String line:decoded.split("\\r?\\n",-1)){
                if(lineCount++>=MAX_HTML_TOKENS){capped=true;break;}
                if(line.matches("^#{1,6}[ \\t]+\\S.*")){if(headings<MAX_REFS)headings++;else capped=true;}
                if(line.matches("^\\s*[-*][ \\t]+\\[[^\\]\\r\\n]{1,512}\\]\\([^\\)\\r\\n]{1,8192}\\).*$")){if(links<MAX_REFS)links++;else capped=true;}
            }}
        }
        return new LlmsFacts(r.status(),exact,imitation,observed,headings,links,capped);
    }
    private static Finding finding(LocalVerdict verdict,Reason reason,MissingSource... missing){return new Finding(verdict,false,List.of(reason),Set.of(missing));}
    private static LocalVerdict available(boolean selected,boolean complete){return selected&&complete?LocalVerdict.PARTIAL:LocalVerdict.NO_DATA;}
    private static Reason observation(boolean selected,boolean complete,Reason success,Reason unavailable){return !selected?Reason.POLICY_MISSING:complete?success:unavailable;}
    public static Result extract(Response r,Policy p){
        Objects.requireNonNull(r);Objects.requireNonNull(p);var h=headers(r.headers());URI u=parseUri(r.exactTargetUrl());byte[] body=r.body();String decoded=null;
        BodyState state;boolean html=false;
        if(!h.valid()||!r.headersComplete()||r.https()&&!r.tlsVerified())state=BodyState.INVALID_HEADERS;
        else if(r.status()!=200)state=BodyState.NON_SUCCESS;
        else if(!r.bodyComplete())state=BodyState.BODY_INCOMPLETE;
        else if(!identity(h))state=BodyState.NON_IDENTITY;
        else if(values(h,"content-type").size()!=1)state=BodyState.UNSUPPORTED_MEDIA;
        else{
            String ct=values(h,"content-type").getFirst().split(";",2)[0].strip().toLowerCase(Locale.ROOT);var m=media(h);html=m.html();
            if(!html&&!Set.of("text/plain","text/markdown").contains(ct))state=BodyState.UNSUPPORTED_MEDIA;
            else if(m.charset()!=CharsetClaim.UTF8&&m.charset()!=CharsetClaim.ABSENT)state=BodyState.UNSUPPORTED_CHARSET;
            else if((decoded=utf8(body))==null)state=BodyState.INVALID_UTF8;
            else state=html?BodyState.COMPLETE_UTF8_HTML:BodyState.COMPLETE_UTF8_TEXT;
        }
        Scan s=new Scan();
        if(state==BodyState.COMPLETE_UTF8_HTML)try{scanHtml(decoded,s);}catch(ParseFailure ex){s.complete=false;}
        boolean complete=state==BodyState.COMPLETE_UTF8_HTML&&s.complete&&!s.nonUtf8Meta;
        boolean jsonComplete=complete&&!s.jsonCapped&&s.unsupportedJson==0;
        if(state==BodyState.COMPLETE_UTF8_HTML&&!complete)state=s.nonUtf8Meta?BodyState.UNSUPPORTED_CHARSET:BodyState.PARSER_LIMIT;
        Reason unavailable=state==BodyState.BODY_INCOMPLETE?Reason.BODY_INCOMPLETE:state==BodyState.PARSER_LIMIT?Reason.PARSER_LIMIT:
            Set.of(BodyState.UNSUPPORTED_MEDIA,BodyState.NON_IDENTITY,BodyState.UNSUPPORTED_CHARSET).contains(state)?Reason.UNSUPPORTED_MEDIA:Reason.SOURCE_UNAVAILABLE;
        var link=links(s,p,origin(u));var headings=new HeadingFacts(Arrays.stream(s.levels).boxed().toList(),s.emptyHeadings,s.levelSkips);
        var emphasis=new EmphasisFacts(s.paragraphs,s.withEmphasis,s.fullyEmphasized,s.words,s.emphasizedWords);
        var schema=schema(s,p.schema());var telephone=contacts(s,p.telephone(),true);var mailto=contacts(s,p.mailto(),false);
        var company=company(s,p.company());var llms=llms(r,u,h,decoded);var resource=resources(s,p.resources(),u);
        var f=new TreeMap<String,Finding>();
        boolean linkSelected=p.expectedRawInternalHrefHashes()!=null,linkFail=linkSelected&&complete&&link.malformedExpected()>0;
        f.put("M-30",finding(linkFail?LocalVerdict.FAIL:available(linkSelected,complete),linkFail?Reason.EXPECTED_LINK_ENCODING_INVALID:observation(linkSelected,complete,Reason.LINK_ENCODING_OBSERVED,unavailable),MissingSource.LINK_INVENTORY,MissingSource.SITEMAP_XML));
        f.put("M-36",finding(available(p.headings(),complete),observation(p.headings(),complete,Reason.HEADINGS_OBSERVED,unavailable),MissingSource.RENDERED_DOM,MissingSource.EDITOR_REVIEW));
        f.put("M-44",finding(available(p.emphasis(),complete),observation(p.emphasis(),complete,Reason.PARAGRAPH_EMPHASIS_OBSERVED,unavailable),MissingSource.RENDERED_DOM,MissingSource.EDITOR_REVIEW));
        boolean schemaInvalid=p.schema()!=null&&complete&&s.invalidJson>0;
        f.put("M-48b",finding(schemaInvalid?LocalVerdict.FAIL:available(p.schema()!=null,complete),schemaInvalid?Reason.JSON_LD_INVALID:observation(p.schema()!=null,complete,Reason.SCHEMA_PROPERTIES_OBSERVED,unavailable),
            MissingSource.SCHEMA_VALIDATOR,MissingSource.RICH_RESULTS,MissingSource.VISIBLE_CONTENT,MissingSource.TEMPLATE_INVENTORY));
        f.put("M-54",finding(available(p.telephone()!=null,complete),observation(p.telephone()!=null,complete,Reason.CONTACT_DECLARATIONS_OBSERVED,unavailable),MissingSource.CONTACT_REGISTRY,MissingSource.RENDERED_DOM));
        f.put("M-55",finding(available(p.mailto()!=null,complete),observation(p.mailto()!=null,complete,Reason.CONTACT_DECLARATIONS_OBSERVED,unavailable),MissingSource.CONTACT_REGISTRY,MissingSource.RENDERED_DOM));
        boolean companyFail=p.company()!=null&&jsonComplete&&s.invalidJson==0&&company.mismatchingFields()>0&&company.uniqueIdentityComparable()&&company.allIdsCanonicalAbsolute();
        f.put("M-72",finding(companyFail?LocalVerdict.FAIL:available(p.company()!=null,complete),companyFail?Reason.COMPANY_FACT_MISMATCH:observation(p.company()!=null,complete,Reason.COMPANY_FACTS_OBSERVED,unavailable),MissingSource.COMPANY_REGISTRY,MissingSource.RENDERED_DOM,MissingSource.VISIBLE_CONTENT));
        boolean llmsBound=p.llmsRequired()!=null&&llms.exactPath(),trustedHeaders=h.valid()&&r.headersComplete()&&(!r.https()||r.tlsVerified());
        boolean llms404=llmsBound&&Boolean.TRUE.equals(p.llmsRequired())&&trustedHeaders&&r.status()==404;
        boolean llmsHtml=llmsBound&&Boolean.TRUE.equals(p.llmsRequired())&&llms.htmlImitation();
        f.put("M-73",finding(llms404||llmsHtml?LocalVerdict.FAIL:!llmsBound||!trustedHeaders?LocalVerdict.NO_DATA:LocalVerdict.PARTIAL,
            llms404?Reason.LLMS_REQUIRED_MISSING:llmsHtml?Reason.LLMS_HTML_IMITATION:!llmsBound?Reason.POLICY_MISSING:llms.textObserved()?Reason.LLMS_TEXT_OBSERVED:Reason.LLMS_OPTIONAL_OR_UNAVAILABLE,MissingSource.LLMS_SEMANTIC_REVIEW));
        f.put("X-02",finding(available(p.resources()!=null,complete),observation(p.resources()!=null,complete,resource.disallowed()>0?Reason.DISALLOWED_STATIC_ORIGIN:Reason.RESOURCE_DECLARATIONS_OBSERVED,unavailable),MissingSource.RESOURCE_HAR,MissingSource.RENDERED_DOM));
        return new Result(REVISION,state,sha(body),link,headings,emphasis,schema,telephone,mailto,company,llms,resource,f,false);
    }
}

