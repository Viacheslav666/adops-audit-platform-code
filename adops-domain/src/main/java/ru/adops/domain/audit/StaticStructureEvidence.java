package ru.adops.domain.audit;

import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;

/** Independent bounded static-source facts only. No target access, DOM, browser or context expansion. */
public final class StaticStructureEvidence {
    private StaticStructureEvidence(){}
    public static final String REVISION="static-structure-evidence-v1";
    public static final int MAX_BODY=1_048_576,MAX_HTML_TOKENS=10_000,MAX_JSON_BYTES=65_536,
        MAX_JSON_DEPTH=64,MAX_JSON_NODES=10_000,MAX_REFS=1000,MAX_POLICY=100,MAX_ROBOTS_LINES=10_000;
    private static final int MAX_HEADER_BYTES=32768,MAX_HEADERS=128,MAX_ATTR=128,MAX_STACK=64;
    private static final Set<String> RAW_TEXT=Set.of("script","style","title","textarea","xmp","iframe","noembed","noframes");
    private static final Set<String> VOID=Set.of("area","base","br","col","embed","hr","img","input","link","meta","param","source","track","wbr");
    private static final Set<String> UNSUPPORTED_CONTEXT=Set.of("template","noscript","svg","math","plaintext","select","option","optgroup","button","frameset","frame",
        "table","thead","tbody","tfoot","tr","td","th","caption","colgroup","form","object","applet","listing","ruby","rt","rp","details","dialog");
    private enum CharsetClaim{UTF8,OTHER,ABSENT,INVALID,CONFLICT}
    public enum LocalVerdict{FAIL,PARTIAL,NO_DATA}
    public enum BodyState{COMPLETE_UTF8_HTML,COMPLETE_UTF8_TEXT,NON_SUCCESS,BODY_INCOMPLETE,NON_IDENTITY,UNSUPPORTED_MEDIA,INVALID_UTF8,UNSUPPORTED_CHARSET,INVALID_HEADERS,PARSER_LIMIT}
    public enum Reason{POLICY_MISSING,SOURCE_UNAVAILABLE,BODY_INCOMPLETE,UNSUPPORTED_MEDIA,PARSER_LIMIT,
        RELATIVE_TARGET_MISMATCH,RELATIVE_LINK_DECLARATIONS_OBSERVED,HTML_SITEMAP_DECLARATIONS_OBSERVED,
        URL_PATH_LEXICAL_CANDIDATE,URL_PATH_LEXICAL_OBSERVED,ANCHOR_DECLARATIONS_OBSERVED,BREADCRUMB_DECLARATIONS_OBSERVED,
        IMAGE_ATTRIBUTE_LEXICAL_CANDIDATE,IMAGE_ATTRIBUTE_LEXICAL_OBSERVED,HIDDEN_DECLARATIONS_OBSERVED,
        EXTERNAL_REL_DECLARATION_CANDIDATE,EXTERNAL_LINK_DECLARATIONS_OBSERVED,HREFLANG_DECLARATIONS_OBSERVED,
        SNIPPET_RESTRICTION_CANDIDATE,SNIPPET_DECLARATIONS_OBSERVED,CONTENT_SIGNAL_DECLARATION_CANDIDATE,CONTENT_SIGNAL_DECLARATIONS_OBSERVED}
    public enum MissingSource{LINK_INVENTORY,RENDERED_DOM,TARGET_HTTP,ANCHOR_VALIDATION,NAVIGATION_PATH,SECTION_INVENTORY,EDITOR_REVIEW,TEMPLATE_INVENTORY,LANGUAGE_CONTEXT,
        ACCESSIBLE_NAME,TARGET_CONTENT,RENDERED_NAVIGATION,SCHEMA_VALIDATOR,IMAGE_APPLICABILITY,COMPUTED_STYLE,INTERACTION_STATES,PLACEMENT_REGISTRY,
        RECIPROCAL_ALTERNATES,SITEMAP_XML,LANGUAGE_CONTENT,INDEXABILITY,BLOCK_APPLICABILITY,CRAWLER_ACCESS,AGENT_READINESS,CDN_POLICY,ENFORCEMENT_EVIDENCE,PATH_POLICY}
    public enum RelToken{SPONSORED,NOFOLLOW,UGC}
    public enum SignalCategory{SEARCH,AI_INPUT,AI_TRAIN}
    public enum SignalValue{YES,NO}
    public record Finding(LocalVerdict verdict,boolean complete,List<Reason> reasons,Set<MissingSource> missingSources){
        public Finding{Objects.requireNonNull(verdict);if(complete)throw new IllegalArgumentException("Only local observations");reasons=List.copyOf(reasons);missingSources=ordered(missingSources);}
    }
    public record PathPolicy(int maxPathTokenOccurrences,int maxPathChars,Set<String> excludedTokenHashes){
        public PathPolicy{bounded(maxPathTokenOccurrences,1,100);bounded(maxPathChars,1,8192);excludedTokenHashes=hashes(excludedTokenHashes,true);}
    }
    public record BreadcrumbItem(int position,String itemSha256,String nameSha256){
        public BreadcrumbItem{bounded(position,1,20);if(!hash(itemSha256)||!hash(nameSha256))throw new IllegalArgumentException("Invalid breadcrumb hashes");}
    }
    public record ImagePolicy(int maxTokenOccurrences,int maxCommaPhrases,Set<String> excludedImageSrcHashes){
        public ImagePolicy{bounded(maxTokenOccurrences,1,100);bounded(maxCommaPhrases,1,100);excludedImageSrcHashes=hashes(excludedImageSrcHashes,true);}
    }
    public record SnippetPolicy(boolean requireIndexableDeclaration,boolean requireSnippetAllowed,int minSnippetChars,boolean prohibitDataNosnippet){
        public SnippetPolicy{bounded(minSnippetChars,0,1_000_000);}
    }
    /** null means unselected (except hidden=false). Hashes bind explicit owner inputs, not authority to fetch URLs. */
    public record Policy(Map<String,String> expectedRelativeHrefTargets,Set<String> expectedSectionUrlHashes,PathPolicy path,
        Set<String> genericAnchorTextHashes,List<BreadcrumbItem> expectedItems,ImagePolicy image,boolean hidden,
        Map<String,Set<RelToken>> registeredExternalTargets,Map<String,String> expectedAlternates,SnippetPolicy snippet,
        Map<String,Map<SignalCategory,SignalValue>> expectedSignals){
        public Policy{
            expectedRelativeHrefTargets=hashMap(expectedRelativeHrefTargets,false);
            expectedSectionUrlHashes=expectedSectionUrlHashes==null?null:hashes(expectedSectionUrlHashes,false);
            genericAnchorTextHashes=genericAnchorTextHashes==null?null:hashes(genericAnchorTextHashes,true);
            if(expectedItems!=null){
                expectedItems=List.copyOf(expectedItems);bounded(expectedItems.size(),1,20);
                for(int i=0;i<expectedItems.size();i++)if(expectedItems.get(i).position()!=i+1)throw new IllegalArgumentException("Expected ordered unique positions");
            }
            if(registeredExternalTargets!=null){
                bounded(registeredExternalTargets.size(),1,MAX_POLICY);var out=new TreeMap<String,Set<RelToken>>();
                for(var e:registeredExternalTargets.entrySet()){if(!hash(e.getKey())||e.getValue()==null||e.getValue().isEmpty())throw new IllegalArgumentException("Invalid placement policy");
                    out.put(e.getKey(),ordered(e.getValue()));}
                registeredExternalTargets=Collections.unmodifiableMap(out);
            }
            if(expectedAlternates!=null){
                bounded(expectedAlternates.size(),1,MAX_POLICY);var out=new TreeMap<String,String>();
                for(var e:expectedAlternates.entrySet()){if(!language(e.getKey())||!hash(e.getValue()))throw new IllegalArgumentException("Invalid alternate");out.put(e.getKey(),e.getValue());}
                expectedAlternates=Collections.unmodifiableMap(out);
            }
            if(expectedSignals!=null){
                bounded(expectedSignals.size(),1,20);var out=new TreeMap<String,Map<SignalCategory,SignalValue>>();
                for(var e:expectedSignals.entrySet()){
                    if(!agent(e.getKey())||e.getValue()==null||e.getValue().isEmpty()||e.getValue().size()>3)throw new IllegalArgumentException("Invalid signal policy");
                    var values=new TreeMap<SignalCategory,SignalValue>(Comparator.comparing(Enum::name));for(var v:e.getValue().entrySet())values.put(Objects.requireNonNull(v.getKey()),Objects.requireNonNull(v.getValue()));
                    out.put(e.getKey(),Collections.unmodifiableMap(values));
                }expectedSignals=Collections.unmodifiableMap(out);
            }
        }
    }
    public record RelativeFacts(int relativeDeclarations,int matchedExpected,int matchedTarget,int mismatchedTarget,int unsupportedExpected,boolean baseAmbiguous){}
    public record HtmlSitemapFacts(int declarations,int classified,int distinctMatchedSections,int expectedSections,int unsupported){}
    public record UrlPathFacts(int pathChars,int tokenCount,int distinctTokens,int maxOccurrences,boolean repeatedOverPolicy,boolean longerThanPolicy,int excludedOccurrences){}
    public record AnchorFacts(int internalAnchors,int emptySourceText,int genericSourceText,int withAriaLabel,int withAriaLabelledby,int withImageAlt,int unsupported){}
    public record BreadcrumbFacts(int blocks,int applicableLists,int expectedItems,int comparableItems,int matchingItems,int mismatchingItems,int unsupportedItems,int invalidJson,boolean jsonCapped){}
    public record ImageAttributeFacts(int imageDeclarations,int excludedImages,int attributeSamples,int repeatCandidates,int listCandidates,int unsupportedAttributes){}
    public record HiddenFacts(int hiddenAttributeElements,int displayNoneDeclarations,int visibilityHiddenDeclarations,int ariaHiddenTrueElements,int unsupportedStyle){}
    public record ExternalFacts(int externalDeclarations,int registeredMatches,int matchingRel,int mismatchingRel,int unsupported){}
    public record HreflangFacts(int htmlDeclarations,int headerDeclarations,int matchedLanguage,int matchingTarget,int mismatchingTarget,int duplicateLanguage,int unsupported){}
    public record SnippetFacts(int metaDeclarations,int headerDeclarations,boolean noindexObserved,boolean nosnippetObserved,Integer minMaxSnippet,boolean unlimitedObserved,int dataNosnippetElements,int unsupported,boolean policyMismatchCandidate){}
    public record ContentSignalFacts(int groups,int signalLines,int knownFields,int matchingExpected,int mismatchingExpected,int conflictingExpected,int unspecifiedExpected,int experimentalUseFields,int unsupported){}
    public record Result(String revision,BodyState bodyState,String bodySha256,RelativeFacts relative,HtmlSitemapFacts htmlSitemap,UrlPathFacts urlPath,
        AnchorFacts anchors,BreadcrumbFacts breadcrumbs,ImageAttributeFacts imageAttributes,HiddenFacts hidden,ExternalFacts external,HreflangFacts hreflang,SnippetFacts snippets,
        ContentSignalFacts contentSignals,Map<String,Finding> findings,boolean parentMetricPassAuthorized){
        public Result{findings=Collections.unmodifiableMap(new TreeMap<>(findings));if(parentMetricPassAuthorized)throw new IllegalArgumentException("No parent PASS");}
    }
    private static void bounded(int n,int min,int max){if(n<min||n>max)throw new IllegalArgumentException("Policy bounds");}
    private static boolean hash(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static boolean agent(String s){return s!=null&&s.matches("(?:\\*|[a-z][a-z0-9_-]{0,127})");}
    private static boolean language(String s){return s!=null&&s.matches("(?:[a-z]{2,3}(?:-[A-Z]{2})?|x-default)");}
    private static <E extends Enum<E>> Set<E> ordered(Collection<E> input){var out=new TreeSet<E>(Comparator.comparing(Enum::name));out.addAll(Objects.requireNonNull(input));return Collections.unmodifiableSet(out);}
    private static Set<String> hashes(Set<String> values,boolean emptyAllowed){
        if(values==null||values.size()>MAX_POLICY||!emptyAllowed&&values.isEmpty()||values.stream().anyMatch(x->!hash(x)))throw new IllegalArgumentException("Invalid hashes");
        return Collections.unmodifiableSet(new TreeSet<>(values));
    }
    private static Map<String,String> hashMap(Map<String,String> input,boolean emptyAllowed){
        if(input==null)return null;if(input.size()>MAX_POLICY||!emptyAllowed&&input.isEmpty())throw new IllegalArgumentException("Invalid hashes");
        var out=new TreeMap<String,String>();for(var e:input.entrySet()){if(!hash(e.getKey())||!hash(e.getValue()))throw new IllegalArgumentException("Invalid hashes");out.put(e.getKey(),e.getValue());}return Collections.unmodifiableMap(out);
    }
    public static String sha256(String s){return sha(s.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] b){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static String utf8(byte[] b){try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();}catch(CharacterCodingException bad){return null;}}
    private static final class ParseFailure extends RuntimeException{ParseFailure(){super(null,null,false,false);}}
    private static void fail(){throw new ParseFailure();}
    private static URI uri(String raw){try{return raw==null||raw.length()>8192?null:new URI(raw);}catch(Exception bad){return null;}}
    private static String origin(URI u){
        if(u==null||!u.isAbsolute()||u.isOpaque()||u.getRawUserInfo()!=null||u.getHost()==null||u.getRawAuthority()==null||
            !Set.of("http","https").contains(u.getScheme())||u.getHost().length()>253||u.getPort()!=-1||u.getHost().endsWith(".")||
            !u.getHost().matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+")||u.getHost().matches("[0-9.]+")||!u.getRawAuthority().equals(u.getHost()))return null;
        return u.getScheme()+"://"+u.getHost();
    }
    private static boolean safeRef(String raw){return raw!=null&&!raw.isEmpty()&&raw.length()<=8192&&!raw.startsWith("//")&&raw.chars().allMatch(c->c>=33&&c<=126)&&!raw.contains("%")&&!raw.contains("?")&&!raw.contains("#")&&!raw.contains("&")&&!raw.contains("\\");}
    private static boolean canonicalTarget(URI u){
        if(u==null||origin(u)==null||u.getRawQuery()!=null||u.getRawFragment()!=null||!safeRef(u.toString())||!u.normalize().equals(u))return false;
        String p=u.getRawPath();return p!=null&&p.startsWith("/")&&!p.contains("//")&&Arrays.stream(p.split("/",-1)).noneMatch(s->s.equals(".")||s.equals(".."))&&u.toString().equals(origin(u)+p);
    }
    private static boolean lexicalRelative(String raw){URI u=uri(raw);return raw!=null&&!raw.isEmpty()&&!raw.startsWith("//")&&!raw.split("[/?#]",2)[0].contains(":")&&(u==null||!u.isAbsolute());}
    public static boolean supportsTarget(String exactUrl){return canonicalTarget(uri(exactUrl));}
    private record Resolved(String target,boolean internal){}
    private static Resolved resolve(String raw,URI root,URI base,boolean baseAmbiguous){
        if(!safeRef(raw))return null;URI ref=uri(raw);if(ref==null||ref.isOpaque()||ref.getRawUserInfo()!=null)return null;
        URI target;
        if(ref.isAbsolute()){if(!canonicalTarget(ref))return null;target=ref;}
        else{if(baseAmbiguous||ref.getRawAuthority()!=null)return null;
            // URI.resolve has different RFC edge cases from HTML URL parsing. Only slash-separated lexical paths
            // without duplicate slash or escaping above root are compared; normalization must remain canonical.
            if(ref.getRawPath()==null||ref.getRawPath().contains("//"))return null;
            try{target=base.resolve(ref).normalize();}catch(IllegalArgumentException ex){return null;}
            if(!canonicalTarget(target)||!Objects.equals(origin(root),origin(target)))return null;
        }
        return new Resolved(target.toString(),Objects.equals(origin(root),origin(target)));
    }
    private record Anchor(String href,String rel,String ariaLabel,String ariaLabelledby,boolean imageAlt,String text,boolean textUnsupported){}
    private record Img(String src,String alt,String title){}
    private record Alternate(String href,String language){}
    private static final class Frame{
        final String name;final Map<String,String> attrs;final StringBuilder anchorText;boolean imageAlt,textUnsupported;
        Frame(String name,Map<String,String> attrs){this.name=name;this.attrs=attrs;this.anchorText=name.equals("a")?new StringBuilder():null;}
    }
    private static final class Scan{
        boolean complete,nonUtf8Meta,baseAmbiguous,jsonCapped;
        int tokens,refs,jsonBytes,jsonNodes,blocks,invalidJson,unsupportedJson,hidden,displayNone,visibilityHidden,ariaHidden,unsupportedStyle,dataNosnippet;
        final List<Anchor> anchors=new ArrayList<>();final List<Img> images=new ArrayList<>();final List<Alternate> alternates=new ArrayList<>();
        final List<String> robotsMeta=new ArrayList<>();final List<Map<?,?>> breadcrumbLists=new ArrayList<>();String base;
    }
    private static Frame currentAnchor(Deque<Frame> stack){for(Frame f:stack)if(f.anchorText!=null)return f;return null;}
    private static void text(String raw,Deque<Frame> stack){
        Frame a=currentAnchor(stack);if(a==null)return;
        if(raw.contains("&")||raw.codePoints().anyMatch(c->Character.isISOControl(c)&&!space((char)c))||raw.length()>8192-a.anchorText.length())a.textUnsupported=true;
        else a.anchorText.append(raw);
    }
    private static void ref(Scan s){if(s.refs>=MAX_REFS)fail();s.refs++;}
    private static boolean head(Deque<Frame> stack){return !stack.isEmpty()&&stack.peek().name.equals("head");}
    private static void style(String raw,Scan s){
        if(raw==null)return;
        // Only a narrow sequence of simple CSS declarations; no comments, escapes,
        // quoted strings, nesting or !important. No inferred effective/computed style.
        if(raw.length()>8192||raw.contains("&")||raw.contains("\\")||raw.contains("/*")||raw.contains("'")||raw.contains("\"")||raw.contains("(")||raw.contains(")")||raw.contains("!")){s.unsupportedStyle++;return;}
        int none=0,hidden=0;
        for(String declaration:raw.split(";",-1)){
            String d=declaration.strip();if(d.isEmpty())continue;int c=d.indexOf(':');
            if(c<=0||c!=d.lastIndexOf(':')){s.unsupportedStyle++;return;}
            String key=lower(d.substring(0,c).strip()),value=lower(d.substring(c+1).strip());
            if(!key.matches("[a-z-]+")||value.isEmpty()||value.chars().anyMatch(x->Character.isISOControl(x)&&!space((char)x))){s.unsupportedStyle++;return;}
            if(key.equals("display")&&value.equals("none"))none++;
            if(key.equals("visibility")&&value.equals("hidden"))hidden++;
        }
        // Count lexical declarations only, including repeated ones; never the effective value.
        if(none>MAX_HTML_TOKENS-s.displayNone||hidden>MAX_HTML_TOKENS-s.visibilityHidden)fail();s.displayNone+=none;s.visibilityHidden+=hidden;
    }
    private static void end(Frame f,Scan s){
        if(f.anchorText!=null&&f.attrs.containsKey("href")){ref(s);s.anchors.add(new Anchor(f.attrs.get("href"),f.attrs.get("rel"),f.attrs.get("aria-label"),f.attrs.get("aria-labelledby"),f.imageAlt,f.anchorText.toString(),f.textUnsupported));}
    }
    private static void scanHtml(String html,Scan s){
        if(html.indexOf(0)>=0)fail();var stack=new ArrayDeque<Frame>();int[] byteAt=offsets(html);boolean headSeen=false,bodyStarted=false,htmlSeen=false;
        for(int i=html.startsWith("\uFEFF")?1:0;i<html.length();){
            int start=html.indexOf('<',i);if(start<0){String rest=html.substring(i);if(head(stack)&&!rest.chars().allMatch(c->space((char)c)))fail();text(rest,stack);break;}String run=html.substring(i,start);if(head(stack)&&!run.chars().allMatch(c->space((char)c)))fail();if((stack.isEmpty()||stack.size()==1&&stack.peek().name.equals("html"))&&!run.chars().allMatch(c->space((char)c)))bodyStarted=true;text(run,stack);
            if(s.tokens>=MAX_HTML_TOKENS)fail();s.tokens++;
            if(html.startsWith("<!--",start)){
                int close=html.indexOf("-->",start+4);if(close<0)fail();String c=html.substring(start+4,close);
                if(c.startsWith(">")||c.startsWith("->")||c.contains("<!--")||c.contains("--!>")||c.endsWith("<!-"))fail();i=close+3;continue;
            }
            if(startsIgnoreCase(html,start,"<!doctype")){
                int close=html.indexOf('>',start+2);if(close<0||!html.substring(start,close+1).matches("(?i)<!doctype[ \\t\\r\\n\\f]+html[ \\t\\r\\n\\f]*>")||!stack.isEmpty())fail();i=close+1;continue;
            }
            if(start+1>=html.length())fail();char next=html.charAt(start+1);
            if(next=='!'||next=='?')fail();if(next!='/'&&!asciiName(next)){if(head(stack))fail();if(stack.isEmpty()||stack.size()==1&&stack.peek().name.equals("html"))bodyStarted=true;text("<",stack);i=start+1;continue;}
            Tag t=tag(html,start);i=t.end();String n=t.name();
            if(UNSUPPORTED_CONTEXT.contains(n))fail();
            if(t.closing()){
                if(stack.isEmpty()||!stack.peek().name.equals(n)||VOID.contains(n))fail();end(stack.pop(),s);continue;
            }
            if(t.selfClosing()&&!VOID.contains(n))fail();
            Frame a=currentAnchor(stack);
            if(a!=null&&!Set.of("span","strong","b","em","i","u","s","small","sub","sup","br","wbr","img","mark","code","abbr").contains(n))fail();
            if(Set.of("html","head","body").contains(n)&&stack.stream().anyMatch(f->!f.name.equals("html")))fail();
            if(n.equals("html")){if(htmlSeen||bodyStarted||headSeen||!stack.isEmpty())fail();htmlSeen=true;}
            if(n.equals("head")){if(headSeen||bodyStarted)fail();headSeen=true;}
            else if(n.equals("body")){if(bodyStarted)fail();bodyStarted=true;}
            else if(head(stack)){if(!Set.of("base","link","meta","title","style","script").contains(n))fail();}
            else if(!n.equals("html"))bodyStarted=true;
            // The limited lexical profile must not apply implicit HTML paragraph/list closures.
            if(stack.stream().anyMatch(f->f.name.equals("p"))&&Set.of("p","div","section","article","ul","ol","li","h1","h2","h3","h4","h5","h6","header","footer","main","nav","aside").contains(n))fail();
            if(n.equals("li")&&!stack.isEmpty()&&stack.peek().name.equals("li"))fail();
            if(n.equals("meta")){
                String direct=attr(t,"charset"),equiv=attr(t,"http-equiv");
                if(direct!=null&&!direct.equalsIgnoreCase("utf-8")||eq(equiv,"content-type"))s.nonUtf8Meta=true;
                String name=attr(t,"name");if(head(stack)&&(eq(name,"robots")||eq(name,"googlebot"))){ref(s);s.robotsMeta.add(t.attrs().getOrDefault("content",""));}
            }
            if(n.equals("base")){
                String candidate=attr(t,"href");if(!head(stack)||candidate==null||s.base!=null)s.baseAmbiguous=true;else s.base=candidate;
            }
            if(n.equals("img")){ref(s);s.images.add(new Img(t.attrs().get("src"),t.attrs().get("alt"),t.attrs().get("title")));
                if(a!=null&&t.attrs().containsKey("alt")&&!t.attrs().get("alt").isBlank()&&!t.attrs().get("alt").contains("&"))a.imageAlt=true;}
            if(n.equals("br")&&a!=null)text(" ",stack);
            if(n.equals("link")&&head(stack)&&tokens(attr(t,"rel")).contains("alternate")&&t.attrs().containsKey("hreflang")){ref(s);s.alternates.add(new Alternate(t.attrs().get("href"),t.attrs().get("hreflang")));}
            if(t.attrs().containsKey("hidden"))s.hidden++;
            if(eq(t.attrs().get("aria-hidden"),"true"))s.ariaHidden++;
            style(t.attrs().get("style"),s);
            if(Set.of("div","span","section").contains(n)&&t.attrs().containsKey("data-nosnippet"))s.dataNosnippet++;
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
            if(!VOID.contains(n)){if(stack.size()>=MAX_STACK)fail();stack.push(new Frame(n,t.attrs()));}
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


    private record Base(URI uri,boolean ambiguous){}
    private static Base base(Scan s,URI request){
        if(s.baseAmbiguous)return new Base(request,true);if(s.base==null)return new Base(request,false);
        Resolved r=resolve(s.base,request,request,false);
        return r==null||!r.internal()?new Base(request,true):new Base(uri(r.target()),false);
    }
    private static RelativeFacts relative(Scan s,Policy p,URI request,Base base){
        int declared=0,matched=0,same=0,wrong=0,unsupported=0;var occurrences=new HashMap<String,Integer>();
        if(p.expectedRelativeHrefTargets()!=null)for(Anchor a:s.anchors)if(lexicalRelative(a.href())){String rawHash=sha256(a.href());if(p.expectedRelativeHrefTargets().containsKey(rawHash))occurrences.merge(rawHash,1,Integer::sum);}
        for(Anchor a:s.anchors){
            if(!lexicalRelative(a.href()))continue;declared++;
            if(p.expectedRelativeHrefTargets()==null)continue;String rawHash=sha256(a.href());String expected=p.expectedRelativeHrefTargets().get(rawHash);if(expected==null)continue;matched++;if(occurrences.getOrDefault(rawHash,0)!=1){unsupported++;continue;}
            Resolved actual=resolve(a.href(),request,base.uri(),base.ambiguous());
            if(actual==null||!actual.internal())unsupported++;else if(sha256(actual.target()).equals(expected))same++;else wrong++;
        }
        return new RelativeFacts(declared,matched,same,wrong,unsupported,base.ambiguous());
    }
    private static HtmlSitemapFacts sitemap(Scan s,Policy p,URI request,Base base){
        int n=0,classified=0,unsupported=0;var matches=new HashSet<String>();
        for(Anchor a:s.anchors){n++;Resolved r=resolve(a.href(),request,base.uri(),base.ambiguous());
            if(r==null||!r.internal()){unsupported++;continue;}classified++;
            if(p.expectedSectionUrlHashes()!=null){String h=sha256(r.target());if(p.expectedSectionUrlHashes().contains(h))matches.add(h);}
        }
        return new HtmlSitemapFacts(n,classified,matches.size(),p.expectedSectionUrlHashes()==null?0:p.expectedSectionUrlHashes().size(),unsupported);
    }
    private record Lexical(int count,int distinct,int max,int excluded,boolean supported){}
    private static Lexical tokensAscii(String raw,Set<String> excluded){
        if(raw==null||raw.length()>8192||raw.chars().anyMatch(c->c>126||Character.isISOControl(c)&&!space((char)c))||raw.contains("&"))return new Lexical(0,0,0,0,false);
        int n=0,skip=0,max=0;var counts=new HashMap<String,Integer>();for(String token:lower(raw).split("[^a-z0-9]+",-1)){
            if(token.isEmpty())continue;if(excluded.contains(sha256(token))){skip++;continue;}n++;int c=counts.merge(token,1,Integer::sum);max=Math.max(max,c);
        }
        return new Lexical(n,counts.size(),max,skip,true);
    }
    private static UrlPathFacts path(URI root,PathPolicy p){
        if(p==null)return new UrlPathFacts(0,0,0,0,false,false,0);
        String raw=root.getRawPath();if(raw==null||!raw.matches("[A-Za-z0-9/._-]*"))return new UrlPathFacts(0,0,0,0,false,false,0);
        Lexical lex=tokensAscii(raw,p.excludedTokenHashes());
        return new UrlPathFacts(raw.length(),lex.count(),lex.distinct(),lex.max(),lex.max()>p.maxPathTokenOccurrences(),raw.length()>p.maxPathChars(),lex.excluded());
    }
    public static String normalizedAnchorHash(String source){
        if(source==null||source.length()>8192||source.contains("&")||source.codePoints().anyMatch(c->Character.isISOControl(c)&&!space((char)c)))throw new IllegalArgumentException("Unsupported anchor lexical text");
        return sha256(lower(normalizedAnchorText(source)));
    }
    private static String normalizedAnchorText(String source){return source.replaceAll("[ \\t\\r\\n\\f]+"," ").replaceAll("^ | $","");}
    private static AnchorFacts anchors(Scan s,Policy p,URI root,Base base){
        int n=0,empty=0,generic=0,ariaLabel=0,ariaLabelledby=0,alt=0,unsupported=0;
        for(Anchor a:s.anchors){Resolved r=resolve(a.href(),root,base.uri(),base.ambiguous());if(r==null){unsupported++;continue;}if(!r.internal())continue;n++;
            if(a.ariaLabel()!=null&&!a.ariaLabel().isBlank()&&!a.ariaLabel().contains("&"))ariaLabel++;
            if(a.ariaLabelledby()!=null&&!a.ariaLabelledby().isBlank()&&!a.ariaLabelledby().contains("&"))ariaLabelledby++;
            if(a.imageAlt())alt++;
            if(a.textUnsupported()){unsupported++;continue;}
            if(normalizedAnchorText(a.text()).isEmpty())empty++;
            if(p.genericAnchorTextHashes()!=null&&p.genericAnchorTextHashes().contains(normalizedAnchorHash(a.text())))generic++;
        }
        return new AnchorFacts(n,empty,generic,ariaLabel,ariaLabelledby,alt,unsupported);
    }
    private static boolean schemaContext(Object v){return v instanceof String s&&Set.of("https://schema.org","https://schema.org/","http://schema.org","http://schema.org/").contains(s);}
    private static boolean type(Object v,String expected,boolean context){
        if(v instanceof String s)return context&&s.equals(expected)||s.equals("https://schema.org/"+expected)||s.equals("http://schema.org/"+expected);
        if(v instanceof List<?> list)return list.stream().anyMatch(t->t instanceof String&&type(t,expected,context));
        return false;
    }
    private static void collectBreadcrumbs(Object value,boolean context,List<Map<?,?>> out){
        if(value instanceof Map<?,?> m){
            if(m.containsKey("@context")){if(!schemaContext(m.get("@context")))throw new JsonUnsupported();context=true;}
            if(m.containsKey("@value")||m.containsKey("@reverse")||m.containsKey("@nest")||m.containsKey("@included"))throw new JsonUnsupported();
            if(type(m.get("@type"),"BreadcrumbList",context)){if(!context)throw new JsonUnsupported();if(out.size()>=MAX_REFS)throw new JsonLimit();out.add(m);}
            for(var e:m.entrySet())if(!Set.of("@context","@type","@id").contains(e.getKey()))collectBreadcrumbs(e.getValue(),context,out);
        }else if(value instanceof List<?> list)for(Object x:list)collectBreadcrumbs(x,context,out);
    }
    private static void parseJson(String text,Scan s){
        Object result;try{result=new JsonParser(text,s).parse();}
        catch(JsonLimit exceeded){s.jsonCapped=true;return;}catch(JsonUnsupported ambiguous){s.unsupportedJson++;return;}catch(ParseFailure bad){s.invalidJson++;return;}
        if(!(result instanceof Map<?,?>||result instanceof List<?>)){s.unsupportedJson++;return;}
        var out=new ArrayList<Map<?,?>>();try{collectBreadcrumbs(result,false,out);if(out.size()>MAX_REFS-s.breadcrumbLists.size())throw new JsonLimit();s.breadcrumbLists.addAll(out);}
        catch(JsonLimit exceeded){s.jsonCapped=true;}catch(JsonUnsupported unsupported){s.unsupportedJson++;}
    }
    private static BreadcrumbFacts breadcrumbs(Scan s,Policy p){
        int expected=p.expectedItems()==null?0:p.expectedItems().size(),comparable=0,same=0,wrong=0,unsupported=s.unsupportedJson;
        if(expected>0&&s.breadcrumbLists.size()==1&&!s.jsonCapped&&s.invalidJson==0&&s.unsupportedJson==0){
            Object elements=s.breadcrumbLists.getFirst().get("itemListElement");
            if(elements instanceof List<?> list&&list.size()<=MAX_REFS){
                Map<Integer,List<Map<?,?>>> byPos=new TreeMap<>();
                for(Object x:list){
                    if(!(x instanceof Map<?,?> m)||!type(m.get("@type"),"ListItem",true)||!(m.get("position") instanceof Num n)||!n.lexeme().matches("[1-9][0-9]?")){unsupported++;continue;}
                    int pos=Integer.parseInt(n.lexeme());if(pos>expected){unsupported++;continue;}byPos.computeIfAbsent(pos,k->new ArrayList<>()).add(m);
                }
                for(BreadcrumbItem want:p.expectedItems()){
                    var matches=byPos.get(want.position());if(matches==null)continue;
                    if(matches.size()!=1){unsupported+=matches.size();continue;}var actual=matches.getFirst();
                    if(!(actual.get("item") instanceof String url)||!canonicalTarget(uri(url))||!(actual.get("name") instanceof String name)||name.isBlank()||name.length()>8192||name.codePoints().anyMatch(Character::isISOControl)){unsupported++;continue;}
                    comparable++;if(sha256(url).equals(want.itemSha256())&&sha256(name).equals(want.nameSha256()))same++;else wrong++;
                }
            }else unsupported++;
        }
        return new BreadcrumbFacts(s.blocks,s.breadcrumbLists.size(),expected,comparable,same,wrong,unsupported,s.invalidJson,s.jsonCapped);
    }
    private static ImageAttributeFacts images(Scan s,ImagePolicy p){
        int excluded=0,samples=0,repeats=0,lists=0,unsupported=0;
        if(p!=null)for(Img img:s.images){
            if(img.src()!=null&&p.excludedImageSrcHashes().contains(sha256(img.src()))){excluded++;continue;}
            for(String attr:new String[]{img.alt(),img.title()}){
                if(attr==null)continue;Lexical lex=tokensAscii(attr,Set.of());if(!lex.supported()){unsupported++;continue;}samples++;
                if(lex.max()>p.maxTokenOccurrences())repeats++;
                long phrases=Arrays.stream(attr.split(",",-1)).filter(x->!x.isBlank()).count();if(phrases>p.maxCommaPhrases())lists++;
            }
        }
        return new ImageAttributeFacts(s.images.size(),excluded,samples,repeats,lists,unsupported);
    }
    private static ExternalFacts external(Scan s,Policy p,URI root,Base base){
        int n=0,registered=0,same=0,wrong=0,unsupported=0;
        for(Anchor a:s.anchors){
            URI u=uri(a.href());if(u==null){if(a.href()!=null&&(a.href().regionMatches(true,0,"https:",0,6)||a.href().regionMatches(true,0,"http:",0,5)))unsupported++;continue;}if(!u.isAbsolute()||!Set.of("http","https").contains(lower(u.getScheme())))continue;
            Resolved r=resolve(a.href(),root,base.uri(),base.ambiguous());if(r==null){unsupported++;continue;}if(r.internal())continue;n++;
            if(p.registeredExternalTargets()==null)continue;Set<RelToken> required=p.registeredExternalTargets().get(sha256(r.target()));if(required==null)continue;registered++;
            if(a.rel()!=null&&(a.rel().contains("&")||a.rel().chars().anyMatch(c->c>126||Character.isISOControl(c)&&!space((char)c)))){unsupported++;continue;}
            var provided=tokens(a.rel());if(required.stream().allMatch(t->provided.contains(lower(t.name()))))same++;else wrong++;
        }
        return new ExternalFacts(n,registered,same,wrong,unsupported);
    }
    private static final class AlternateScan{
        int html,header,matched,same,wrong,duplicate,unsupported;
        final Set<String> seen=new HashSet<>();
    }
    private static void alternate(Alternate a,Map<String,String> expected,AlternateScan s){
        if(!language(a.language())||!canonicalTarget(uri(a.href()))){s.unsupported++;return;}
        if(!s.seen.add(a.language()))s.duplicate++;
        if(expected==null||!expected.containsKey(a.language()))return;s.matched++;
        if(expected.get(a.language()).equals(sha256(a.href())))s.same++;else s.wrong++;
    }
    private record ParsedLink(String href,Map<String,String> parameters){}
    private static List<String> splitLinkHeader(String raw){
        boolean quoted=false,angle=false;int start=0;var pieces=new ArrayList<String>();
        for(int i=0;i<raw.length();i++){
            char c=raw.charAt(i);if(c=='\\')return null;if(c=='"'&&!angle)quoted=!quoted;
            else if(c=='<'&&!quoted){if(angle)return null;angle=true;}
            else if(c=='>'&&!quoted){if(!angle)return null;angle=false;}
            else if(c==','){if(quoted||angle)return null;pieces.add(raw.substring(start,i));start=i+1;if(pieces.size()>=MAX_REFS)return null;}
        }
        if(quoted||angle)return null;pieces.add(raw.substring(start));return pieces;
    }
    private static ParsedLink parseLink(String raw){
        String part=raw.strip();if(!part.startsWith("<"))return null;int end=part.indexOf('>');
        if(end<=1)return null;String href=part.substring(1,end);String tail=part.substring(end+1).strip();
        Map<String,String> params=new HashMap<>();if(!tail.isEmpty()){
            if(!tail.startsWith(";"))return null;
            // Delimiters in quoted values are deliberately unsupported.
            for(String item:tail.substring(1).split(";",-1)){
                String x=item.strip();int eq=x.indexOf('=');if(eq<1||eq!=x.lastIndexOf('='))return null;
                String key=lower(x.substring(0,eq).strip()),val=x.substring(eq+1).strip();
                if(!key.matches("[a-z][a-z0-9-]{0,63}")||key.equals("anchor"))return null;
                if(val.startsWith("\"")&&val.endsWith("\"")&&val.length()>=2)val=val.substring(1,val.length()-1);
                if(!val.matches("[A-Za-z0-9._ -]{1,128}")||params.putIfAbsent(key,val)!=null)return null;
            }
        }
        return new ParsedLink(href,params);
    }
    private static HreflangFacts hreflang(Scan scan,Policy policy,Headers headers){
        AlternateScan s=new AlternateScan();
        for(Alternate a:scan.alternates){s.html++;alternate(a,policy.expectedAlternates(),s);}
        for(String raw:values(headers,"link")){
            List<String> parts=splitLinkHeader(raw);if(parts==null){s.unsupported++;continue;}
            for(String item:parts){if(s.html+s.header>=MAX_REFS){s.unsupported++;break;}
                ParsedLink link=parseLink(item);if(link==null){s.unsupported++;continue;}
                if(!tokens(link.parameters().get("rel")).contains("alternate")||!link.parameters().containsKey("hreflang"))continue;
                s.header++;alternate(new Alternate(link.href(),link.parameters().get("hreflang")),policy.expectedAlternates(),s);
            }
        }
        return new HreflangFacts(s.html,s.header,s.matched,s.same,s.wrong,s.duplicate,Math.min(s.unsupported,MAX_HTML_TOKENS));
    }

    private static final class Snip{
        int meta,headers,unsupported;boolean noindex,nosnippet,unlimited;Integer min;
    }
    private static final Set<String> ROBOTS_SIMPLE=Set.of("all","index","follow","nofollow","noarchive","nocache","notranslate","noimageindex","indexifembedded","nositelinkssearchbox");
    private static void robotToken(String raw,Snip s){
        String x=lower(raw.strip());if(x.isEmpty()){s.unsupported++;return;}
        if(x.equals("noindex")||x.equals("none")){s.noindex=true;return;}
        if(x.equals("nosnippet")){s.nosnippet=true;return;}
        if(ROBOTS_SIMPLE.contains(x))return;
        if(x.startsWith("max-snippet:")){
            String n=x.substring("max-snippet:".length()).strip();
            if(n.equals("-1")){s.unlimited=true;return;}
            if(!n.matches("[0-9]{1,7}")){s.unsupported++;return;}
            int v=Integer.parseInt(n);if(v>1_000_000){s.unsupported++;return;}
            s.min=s.min==null?v:Math.min(s.min,v);if(v==0)s.nosnippet=true;return;
        }
        // Unknown/other directives may require a richer grammar. Do not equate any to unrestricted.
        s.unsupported++;
    }
    private static void robotValue(String raw,Snip s){
        if(raw==null||raw.length()>8192||raw.contains("&")||raw.contains("\"")||raw.contains("'")||raw.chars().anyMatch(c->c>126||Character.isISOControl(c)&&!space((char)c))){s.unsupported++;return;}
        for(String x:raw.split(",",-1))robotToken(x,s);
    }
    private static void robotHeader(String raw,Snip s){
        if(raw==null||raw.isBlank()){s.unsupported++;return;}
        String value=raw.strip();boolean unrelated=false;int colon=value.indexOf(':'),comma=value.indexOf(',');
        if(colon>=0&&(comma<0||colon<comma)){
            String first=lower(value.substring(0,colon).strip());
            if(!Set.of("max-snippet","max-video-preview","max-image-preview","unavailable_after").contains(first)){
                // Exact leading literal UA prefix. No mixed-agent scope in one field.
                if(!agent(first)||first.equals("*")){s.unsupported++;return;}
                unrelated=!first.equals("googlebot");
                value=value.substring(colon+1).strip();
            }
        }
        // Embedded agent prefixes may change interpretation of following directives;
        // fail closed for this whole field, never turn an ambiguous agent's noindex into Googlebot evidence.
        for(String token:value.split(",",-1)){int c=token.indexOf(':');if(c>=0){String prefix=lower(token.substring(0,c).strip());
            if(!Set.of("max-snippet","max-video-preview","max-image-preview","unavailable_after").contains(prefix)){s.unsupported++;return;}}}
        if(unrelated)return;s.headers++;robotValue(value,s);
    }
    private static SnippetFacts snippet(Scan scan,Policy p,Headers headers){
        Snip s=new Snip();for(String raw:scan.robotsMeta){s.meta++;robotValue(raw,s);}
        for(String raw:values(headers,"x-robots-tag"))robotHeader(raw,s);
        SnippetPolicy want=p.snippet();
        boolean mismatch=want!=null&&(want.requireIndexableDeclaration()&&s.noindex||(want.requireSnippetAllowed()||want.minSnippetChars()>0)&&s.nosnippet||
            s.min!=null&&s.min<want.minSnippetChars()||want.prohibitDataNosnippet()&&scan.dataNosnippet>0);
        return new SnippetFacts(s.meta,s.headers,s.noindex,s.nosnippet,s.min,s.unlimited,scan.dataNosnippet,Math.min(s.unsupported,MAX_HTML_TOKENS),mismatch);
    }
    private record SignalKey(String agent,SignalCategory category){}
    private static final class RobotScan{
        int groups,lines,signalLines,known,experimental,unsupported;boolean capped;
        final Map<SignalKey,Set<SignalValue>> observations=new HashMap<>();
    }
    private static SignalCategory category(String raw){return switch(lower(raw)){case "search"->SignalCategory.SEARCH;case "ai-input"->SignalCategory.AI_INPUT;case "ai-train"->SignalCategory.AI_TRAIN;default->null;};}
    private static void signalsLine(String value,List<String> group,boolean groupAmbiguous,Policy p,RobotScan s){
        s.signalLines++;
        if(group.isEmpty()||groupAmbiguous||value.chars().anyMatch(x->x>126)){s.unsupported++;return;}
        var lineKeys=new HashSet<String>();
        for(String piece:value.split(",",-1)){
            String item=piece.strip();int e=item.indexOf('=');if(e<1||e!=item.lastIndexOf('=')){s.unsupported++;continue;}
            String key=lower(item.substring(0,e).strip()),val=lower(item.substring(e+1).strip());boolean duplicateInLine=!lineKeys.add(key);if(duplicateInLine)s.unsupported++;
            if(key.equals("use")){
                if(Set.of("immediate","reference","full").contains(val))s.experimental++;else s.unsupported++;
                continue;
            }
            SignalCategory cat=category(key);if(cat==null||!Set.of("yes","no").contains(val)){s.unsupported++;continue;}
            s.known++;
            SignalValue v=val.equals("yes")?SignalValue.YES:SignalValue.NO;
            if(p.expectedSignals()!=null)for(String ua:group){
                if(!p.expectedSignals().containsKey(ua)||!p.expectedSignals().get(ua).containsKey(cat))continue;
                var values=s.observations.computeIfAbsent(new SignalKey(ua,cat),k->EnumSet.noneOf(SignalValue.class));
                if(!values.add(v)&&!duplicateInLine)s.unsupported++; // repeated exact pair is reported separately from contradictory values
            }
        }
    }
    private static RobotScan robots(String text,Policy p){
        RobotScan s=new RobotScan();var group=new ArrayList<String>();boolean directiveSeen=false,groupAmbiguous=false,groupStarted=false;
        if(text.startsWith("\uFEFF"))text=text.substring(1);
        // Iterate lines without a large unbounded split allocation. CRLF and LF only.
        int i=0;
        while(i<text.length()){
            if(s.lines>=MAX_ROBOTS_LINES){s.capped=true;break;}s.lines++;int end=text.indexOf('\n',i);if(end<0)end=text.length();
            String line=text.substring(i,end);i=end+1;if(line.endsWith("\r"))line=line.substring(0,line.length()-1);
            if(line.length()>8192||line.codePoints().anyMatch(c->Character.isISOControl(c)&&c!='\t')){s.capped=true;break;}
            int comment=line.indexOf('#');if(comment>=0)line=line.substring(0,comment);line=line.strip();if(line.isEmpty())continue;
            int colon=line.indexOf(':');if(colon<1){s.unsupported++;if(!group.isEmpty())directiveSeen=true;continue;}
            String key=lower(line.substring(0,colon).strip()),value=line.substring(colon+1).strip();
            if(key.equals("user-agent")){
                if(directiveSeen||!groupStarted){group=new ArrayList<>();directiveSeen=false;groupAmbiguous=false;groupStarted=true;s.groups++;}
                String ua=lower(value);
                if(!agent(ua)||!value.chars().allMatch(c->c<=127)||group.size()>=MAX_POLICY||group.contains(ua)){groupAmbiguous=true;s.unsupported++;}
                else group.add(ua);
            }else{
                directiveSeen=true;
                if(key.equals("content-signal"))signalsLine(value,group,groupAmbiguous,p,s);
                // Other robots directives (Allow/Disallow etc.) are not interpreted as Content-Signal.
            }
            // Bound every normalized counter even on malformed source.
            if(s.known>MAX_HTML_TOKENS||s.experimental>MAX_HTML_TOKENS||s.unsupported>MAX_HTML_TOKENS){s.capped=true;break;}
        }
        return s;
    }
    private static ContentSignalFacts signalFacts(RobotScan s,Policy p,boolean complete){
        int same=0,wrong=0,conflict=0,unspecified=0;
        if(complete&&p.expectedSignals()!=null)for(var e:p.expectedSignals().entrySet())for(var signal:e.getValue().entrySet()){
            Set<SignalValue> actual=s.observations.getOrDefault(new SignalKey(e.getKey(),signal.getKey()),Set.of());
            if(actual.isEmpty())unspecified++;else if(actual.size()>1)conflict++;else if(actual.contains(signal.getValue()))same++;else wrong++;
        }
        return new ContentSignalFacts(s.groups,s.signalLines,Math.min(s.known,MAX_HTML_TOKENS),same,wrong,conflict,unspecified,Math.min(s.experimental,MAX_HTML_TOKENS),Math.min(s.unsupported,MAX_HTML_TOKENS));
    }
    private static Finding finding(LocalVerdict verdict,Reason reason,MissingSource... missing){return new Finding(verdict,false,List.of(reason),Set.of(missing));}
    private static LocalVerdict available(boolean selected,boolean complete){return selected&&complete?LocalVerdict.PARTIAL:LocalVerdict.NO_DATA;}
    private static Reason observation(boolean selected,boolean complete,Reason success,Reason unavailable){return !selected?Reason.POLICY_MISSING:complete?success:unavailable;}
    public static Result extract(StaticContentEvidence.Response response,Policy p){
        Objects.requireNonNull(response);Objects.requireNonNull(p);var h=headers(response.headers());URI root=uri(response.exactTargetUrl());byte[] body=response.body();String decoded=null;
        BodyState state;boolean html=false;
        if(!h.valid()||!response.headersComplete()||response.https()&&!response.tlsVerified()||!canonicalTarget(root))state=BodyState.INVALID_HEADERS;
        else if(response.status()!=200)state=BodyState.NON_SUCCESS;
        else if(!response.bodyComplete())state=BodyState.BODY_INCOMPLETE;
        else if(!identity(h))state=BodyState.NON_IDENTITY;
        else if(values(h,"content-type").size()!=1)state=BodyState.UNSUPPORTED_MEDIA;
        else{
            String ct=values(h,"content-type").getFirst().split(";",2)[0].strip().toLowerCase(Locale.ROOT);var m=media(h);html=m.html();
            if(!html&&!ct.equals("text/plain"))state=BodyState.UNSUPPORTED_MEDIA;
            else if(m.charset()!=CharsetClaim.UTF8&&m.charset()!=CharsetClaim.ABSENT)state=BodyState.UNSUPPORTED_CHARSET;
            else if((decoded=utf8(body))==null)state=BodyState.INVALID_UTF8;
            else state=html?BodyState.COMPLETE_UTF8_HTML:BodyState.COMPLETE_UTF8_TEXT;
        }
        Scan s=new Scan();RobotScan robot=new RobotScan();
        if(state==BodyState.COMPLETE_UTF8_HTML)try{scanHtml(decoded,s);}catch(ParseFailure bad){s.complete=false;}
        boolean complete=state==BodyState.COMPLETE_UTF8_HTML&&s.complete&&!s.nonUtf8Meta;
        boolean robotBound=p.expectedSignals()!=null&&root!=null&&"/robots.txt".equals(root.getRawPath());
        if(state==BodyState.COMPLETE_UTF8_TEXT&&robotBound)robot=robots(decoded,p);
        boolean robotComplete=state==BodyState.COMPLETE_UTF8_TEXT&&robotBound&&!robot.capped;
        if(state==BodyState.COMPLETE_UTF8_HTML&&!complete)state=s.nonUtf8Meta?BodyState.UNSUPPORTED_CHARSET:BodyState.PARSER_LIMIT;
        if(robot.capped)state=BodyState.PARSER_LIMIT;
        Reason unavailable=state==BodyState.BODY_INCOMPLETE?Reason.BODY_INCOMPLETE:state==BodyState.PARSER_LIMIT?Reason.PARSER_LIMIT:
            Set.of(BodyState.UNSUPPORTED_MEDIA,BodyState.NON_IDENTITY,BodyState.UNSUPPORTED_CHARSET).contains(state)?Reason.UNSUPPORTED_MEDIA:Reason.SOURCE_UNAVAILABLE;
        Base base=base(s,root);
        var relative=relative(s,p,root,base);var sitemap=sitemap(s,p,root,base);var path=path(root,p.path());
        var anchors=anchors(s,p,root,base);var breadcrumbs=breadcrumbs(s,p);var images=images(s,p.image());
        var hidden=new HiddenFacts(s.hidden,s.displayNone,s.visibilityHidden,s.ariaHidden,s.unsupportedStyle);
        var external=external(s,p,root,base);var hreflang=hreflang(s,p,complete?h:new Headers(false,Map.of()));
        var snippet=snippet(s,p,complete?h:new Headers(false,Map.of()));var content=signalFacts(robot,p,robotComplete);
        var f=new TreeMap<String,Finding>();
        boolean relativeSelected=p.expectedRelativeHrefTargets()!=null,relativeFail=relativeSelected&&complete&&!relative.baseAmbiguous()&&relative.mismatchedTarget()>0;
        f.put("M-22",finding(relativeFail?LocalVerdict.FAIL:available(relativeSelected,complete),relativeFail?Reason.RELATIVE_TARGET_MISMATCH:observation(relativeSelected,complete,Reason.RELATIVE_LINK_DECLARATIONS_OBSERVED,unavailable),MissingSource.LINK_INVENTORY,MissingSource.RENDERED_DOM,MissingSource.TARGET_HTTP,MissingSource.ANCHOR_VALIDATION));
        boolean sitemapSelected=p.expectedSectionUrlHashes()!=null;
        f.put("M-29",finding(available(sitemapSelected,complete),observation(sitemapSelected,complete,Reason.HTML_SITEMAP_DECLARATIONS_OBSERVED,unavailable),MissingSource.NAVIGATION_PATH,MissingSource.SECTION_INVENTORY,MissingSource.TARGET_HTTP,MissingSource.EDITOR_REVIEW));
        boolean pathSelected=p.path()!=null,pathAvailable=complete&&path.pathChars()>0;
        f.put("M-32",finding(available(pathSelected,pathAvailable),observation(pathSelected,pathAvailable,path.repeatedOverPolicy()||path.longerThanPolicy()?Reason.URL_PATH_LEXICAL_CANDIDATE:Reason.URL_PATH_LEXICAL_OBSERVED,complete?Reason.UNSUPPORTED_MEDIA:unavailable),MissingSource.TEMPLATE_INVENTORY,MissingSource.LANGUAGE_CONTEXT,MissingSource.EDITOR_REVIEW));
        f.put("M-39",finding(available(p.genericAnchorTextHashes()!=null,complete),observation(p.genericAnchorTextHashes()!=null,complete,Reason.ANCHOR_DECLARATIONS_OBSERVED,unavailable),MissingSource.RENDERED_DOM,MissingSource.ACCESSIBLE_NAME,MissingSource.TARGET_CONTENT,MissingSource.EDITOR_REVIEW));
        f.put("M-40",finding(available(p.expectedItems()!=null,complete),observation(p.expectedItems()!=null,complete,Reason.BREADCRUMB_DECLARATIONS_OBSERVED,unavailable),MissingSource.RENDERED_NAVIGATION,MissingSource.TARGET_HTTP,MissingSource.TEMPLATE_INVENTORY,MissingSource.SCHEMA_VALIDATOR));
        f.put("M-42",finding(available(p.image()!=null,complete),observation(p.image()!=null,complete,images.repeatCandidates()>0||images.listCandidates()>0?Reason.IMAGE_ATTRIBUTE_LEXICAL_CANDIDATE:Reason.IMAGE_ATTRIBUTE_LEXICAL_OBSERVED,unavailable),MissingSource.RENDERED_DOM,MissingSource.IMAGE_APPLICABILITY,MissingSource.LANGUAGE_CONTEXT,MissingSource.EDITOR_REVIEW));
        f.put("M-43",finding(available(p.hidden(),complete),observation(p.hidden(),complete,Reason.HIDDEN_DECLARATIONS_OBSERVED,unavailable),MissingSource.COMPUTED_STYLE,MissingSource.RENDERED_DOM,MissingSource.INTERACTION_STATES,MissingSource.EDITOR_REVIEW));
        f.put("M-45",finding(available(p.registeredExternalTargets()!=null,complete),observation(p.registeredExternalTargets()!=null,complete,external.mismatchingRel()>0?Reason.EXTERNAL_REL_DECLARATION_CANDIDATE:Reason.EXTERNAL_LINK_DECLARATIONS_OBSERVED,unavailable),MissingSource.PLACEMENT_REGISTRY,MissingSource.TARGET_HTTP,MissingSource.RENDERED_DOM,MissingSource.EDITOR_REVIEW));
        f.put("M-49",finding(available(p.expectedAlternates()!=null,complete),observation(p.expectedAlternates()!=null,complete,Reason.HREFLANG_DECLARATIONS_OBSERVED,unavailable),MissingSource.RECIPROCAL_ALTERNATES,MissingSource.SITEMAP_XML,MissingSource.TARGET_HTTP,MissingSource.LANGUAGE_CONTENT,MissingSource.INDEXABILITY));
        f.put("M-67",finding(available(p.snippet()!=null,complete),observation(p.snippet()!=null,complete,snippet.policyMismatchCandidate()?Reason.SNIPPET_RESTRICTION_CANDIDATE:Reason.SNIPPET_DECLARATIONS_OBSERVED,unavailable),MissingSource.RENDERED_DOM,MissingSource.BLOCK_APPLICABILITY,MissingSource.CRAWLER_ACCESS,MissingSource.AGENT_READINESS));
        f.put("M-71",finding(available(p.expectedSignals()!=null,robotComplete),observation(p.expectedSignals()!=null,robotComplete,content.mismatchingExpected()>0||content.conflictingExpected()>0?Reason.CONTENT_SIGNAL_DECLARATION_CANDIDATE:Reason.CONTENT_SIGNAL_DECLARATIONS_OBSERVED,unavailable),MissingSource.AGENT_READINESS,MissingSource.CDN_POLICY,MissingSource.ENFORCEMENT_EVIDENCE,MissingSource.PATH_POLICY));
        return new Result(REVISION,state,sha(body),relative,sitemap,path,anchors,breadcrumbs,images,hidden,external,hreflang,snippet,content,f,false);
    }
}

