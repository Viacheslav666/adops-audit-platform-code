package ru.adops.app.connector.browser;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.format.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Offline owner-declared typed metrics only. No acquisition, browser, DNS, raw document or credential access. */
public final class BrowserComparisonReportParser {
    public static final String CATALOG="2026-12-23-v1", SOURCE_TRUST="OWNER_UPLOADED_UNVERIFIED",
        BINDING_REVISION="browser-comparison-owner-v1", NORMALIZER_REVISION="browser-comparison-normalized-v1",
        SCHEMA="browser-comparison-file-v1", SOURCE_KIND="BROWSER_COMPARISON_REPORT",
        EMPTY_SHA="e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    public static final int MAX_FILE_BYTES=524288, MAX_BASE64_CHARS=699052, MAX_GROUPS=50;
    private static final String INVALID_REPORT="BROWSER_COMPARISON_INVALID_REPORT", INVALID_METADATA="BROWSER_COMPARISON_INVALID_METADATA",
        INVALID_TARGET="BROWSER_COMPARISON_INVALID_TARGET", INVALID_TIMESTAMP="BROWSER_COMPARISON_INVALID_TIMESTAMP",
        INVALID_PROFILE="BROWSER_COMPARISON_INVALID_PROFILE", INVALID_MEASUREMENT="BROWSER_COMPARISON_INVALID_MEASUREMENT",
        INVALID_RECEIPT="INVALID_BROWSER_COMPARISON_RECEIPT";
    private static final String ISO_REGISTRY="AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW";
    private static final Set<String> REGIONS=Set.of(ISO_REGISTRY.split(" "));
    public static Set<String> regions(){return REGIONS;}
    private static final List<String> PROFILES=List.of("DESKTOP_JS_ON","MOBILE_360_JS_ON","MOBILE_390_JS_ON","DESKTOP_JS_OFF");
    private static final Set<String> STATES=Set.of("NOT_CAPTURED","NAVIGATION_ERROR","TIMEOUT","BLOCKED","REDIRECTED","CAPTURED");
    private static final Set<String> DENIED_SEGMENTS=Set.of("admin","administrator","account","accounts","login","signin","sign-in","logout","checkout","cart","payment","billing","profile","auth","oauth","api","private","internal","dashboard","user","users","reset","token","password");
    private static final Set<String> ROOT=Set.of("schema","capturedStartAt","capturedEndAt","browserFamily","browserVersion","runSha256","releaseSha256","locale","region","contextSha256","groups");
    private static final Set<String> RAW_GROUP=Set.of("targetUrl","mainSelectorSha256","profiles");
    private static final Set<String> RAW_PROFILE=Set.of("profile","state","capturedAt","finalUrl","httpStatus","userAgentSha256","documentClientWidthCssPx","documentScrollWidthCssPx","title","mainText","h1Count","canonical");
    private static final Set<String> TEXT=Set.of("state","codePointCount","sha256"), CANONICAL=Set.of("state","hrefSha256");
    private static final Set<String> RECEIPT=Set.of("workspaceId","projectId","configVersionId","catalogVersionId","receiptId","sourceTrust","normalizerRevision","bindingRevision","expectedOriginSha256","bindingSha256","rawFileSha256","rawFileBytes","declarationSha256","normalizedSha256","parsedAt","confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials","confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit","capturedStartAt","capturedEndAt","browserFamily","browserVersion","runSha256","releaseSha256","locale","region","contextSha256","groupsReturned","capturedProfiles","notCapturedProfiles","failedProfiles","navigationErrorProfiles","timeoutProfiles","blockedProfiles","redirectedProfiles","pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible","mobileWidthMeasuredProfiles","titleMeasuredProfiles","mainTextMeasuredProfiles","h1MeasuredProfiles","canonicalMeasuredProfiles","populationCoverageKnown","authorizesMetricPass","historicalReleaseVerified","captureProvenanceVerified","groups");
    private static final DateTimeFormatter OUT=new DateTimeFormatterBuilder().appendInstant(6).toFormatter(Locale.ROOT);
    private static final Instant MIN=Instant.parse("1970-01-01T00:00:00Z"), MAX=Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxNameLength(64).maxStringLength(2048).maxNumberLength(12).maxTokenCount(50000).maxDocumentLength(MAX_FILE_BYTES).build())
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES).disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private BrowserComparisonReportParser(){}
    public static final class Problem extends IllegalArgumentException {
        private final String code;private final Integer groupOrdinal,profileOrdinal;
        public Problem(String code,Integer groupOrdinal,Integer profileOrdinal){super(code);this.code=code;this.groupOrdinal=groupOrdinal;this.profileOrdinal=profileOrdinal;}
        public String code(){return code;}public Integer groupOrdinal(){return groupOrdinal;}public Integer profileOrdinal(){return profileOrdinal;}
    }
    private static Problem problem(String code,Integer g,Integer p){return new Problem(code,g,p);}
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,String expectedOrigin) {
        public Binding{
            if(workspaceId==null||projectId==null||configVersionId==null||!CATALOG.equals(catalogVersionId)||expectedOrigin==null)throw problem(INVALID_METADATA,null,null);
            try{if(!expectedOrigin.equals(BrowserComparisonReportParser.expectedOrigin(expectedOrigin+"/")))throw new IllegalArgumentException();}catch(RuntimeException e){throw problem(INVALID_METADATA,null,null);}
        }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TextMeasurement(String state,Integer codePointCount,String sha256){}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CanonicalMeasurement(String state,String hrefSha256){}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Profile(int profileOrdinal,String profile,String state,String capturedAt,Boolean finalMatchesTarget,Integer httpStatus,String userAgentSha256,
                          Integer documentClientWidthCssPx,Integer documentScrollWidthCssPx,TextMeasurement title,TextMeasurement mainText,Integer h1Count,CanonicalMeasurement canonical){}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Group(int groupOrdinal,String pageUrlSha256,String mainSelectorSha256,boolean pairDesktopMobile360Eligible,boolean pairDesktopMobile390Eligible,
                        boolean pairDesktopJsToggleEligible,List<Profile> profiles){public Group{profiles=List.copyOf(profiles);}}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Receipt(UUID workspaceId,
        UUID projectId,
        UUID configVersionId,
        String catalogVersionId,
        UUID receiptId,
        String sourceTrust,
        String normalizerRevision,
        String bindingRevision,
        String expectedOriginSha256,
        String bindingSha256,
        String rawFileSha256,
        int rawFileBytes,
        String declarationSha256,
        String normalizedSha256,
        String parsedAt,
        boolean confirmExistingOwnerReport,
        boolean confirmPublicNonSensitiveTargetsAndNoCredentials,
        boolean confirmNoLiveCollectionRequested,
        boolean confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit,
        String capturedStartAt,
        String capturedEndAt,
        String browserFamily,
        String browserVersion,
        String runSha256,
        String releaseSha256,
        String locale,
        String region,
        String contextSha256,
        int groupsReturned,
        int capturedProfiles,
        int notCapturedProfiles,
        int failedProfiles,
        int navigationErrorProfiles,
        int timeoutProfiles,
        int blockedProfiles,
        int redirectedProfiles,
        int pairDesktopMobile360Eligible,
        int pairDesktopMobile390Eligible,
        int pairDesktopJsToggleEligible,
        int mobileWidthMeasuredProfiles,
        int titleMeasuredProfiles,
        int mainTextMeasuredProfiles,
        int h1MeasuredProfiles,
        int canonicalMeasuredProfiles,
        boolean populationCoverageKnown,
        boolean authorizesMetricPass,
        boolean historicalReleaseVerified,
        boolean captureProvenanceVerified,
        List<Group> groups){public Receipt{groups=List.copyOf(groups);}}
    private record Counts(int groupsReturned, int capturedProfiles, int notCapturedProfiles, int failedProfiles, int navigationErrorProfiles, int timeoutProfiles, int blockedProfiles, int redirectedProfiles, int pairDesktopMobile360Eligible, int pairDesktopMobile390Eligible, int pairDesktopJsToggleEligible, int mobileWidthMeasuredProfiles, int titleMeasuredProfiles, int mainTextMeasuredProfiles, int h1MeasuredProfiles, int canonicalMeasuredProfiles){}

    /** Config may have a path or standard HTTPS port; only exact canonical host origin is derived. */
    public static String expectedOrigin(String configuredSiteUrl){
        try {
            var uri=URI.create(configuredSiteUrl);
            if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getPort()!=-1&&uri.getPort()!=443)throw new IllegalArgumentException();
            var host=ScopeValidator.canonicalClaimHost(uri.getHost());
            var canonical=ScopeValidator.canonicalUrl(configuredSiteUrl,host);
            if(!canonical.startsWith("https://"+host+"/"))throw new IllegalArgumentException();
            return "https://"+host;
        }catch(RuntimeException e){throw problem(INVALID_TARGET,null,null);}
    }
    private static String target(String raw,String origin,Integer g,Integer p){
        try{
            if(raw==null||raw.length()>2048||raw.indexOf(';')>=0||raw.indexOf('%')>=0||raw.indexOf('\\')>=0||!raw.startsWith(origin+"/"))throw new IllegalArgumentException();
            String host=URI.create(origin).getHost();
            if(!raw.equals(ScopeValidator.canonicalUrl(raw,host)))throw new IllegalArgumentException();
            var uri=URI.create(raw);if(!"https".equals(uri.getScheme())||uri.getPort()!=-1)throw new IllegalArgumentException();
            for(String segment:uri.getRawPath().split("/",-1))if(DENIED_SEGMENTS.contains(segment.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException();
            return raw;
        }catch(RuntimeException e){throw problem(INVALID_TARGET,g,p);}
    }
    public static byte[] decodeFile(String value){
        if(value==null)throw problem("BROWSER_COMPARISON_INVALID_BASE64",null,null);
        int n=value.length();if(n>MAX_BASE64_CHARS)throw problem("BROWSER_COMPARISON_FILE_LIMIT",null,null);
        if(n==0||n%4!=0)throw problem("BROWSER_COMPARISON_INVALID_BASE64",null,null);
        int padding=value.endsWith("==")?2:value.endsWith("=")?1:0;
        int data=n-padding;
        for(int i=0;i<data;i++)if(sextet(value.charAt(i))<0)throw problem("BROWSER_COMPARISON_INVALID_BASE64",null,null);
        if(data==0||padding!=0&&(sextet(value.charAt(data-1))&(padding==2?15:3))!=0)throw problem("BROWSER_COMPARISON_INVALID_BASE64",null,null);
        int size=n/4*3-padding;if(size>MAX_FILE_BYTES)throw problem("BROWSER_COMPARISON_FILE_LIMIT",null,null);
        try{return Base64.getDecoder().decode(value);}catch(IllegalArgumentException ex){throw problem("BROWSER_COMPARISON_INVALID_BASE64",null,null);}
    }
    private static int sextet(char c){return c>='A'&&c<='Z'?c-'A':c>='a'&&c<='z'?c-'a'+26:c>='0'&&c<='9'?c-'0'+52:c=='+'?62:c=='/'?63:-1;}
    private static JsonNode read(byte[] raw){
        if(raw==null||raw.length==0)throw problem(INVALID_REPORT,null,null);if(raw.length>MAX_FILE_BYTES)throw problem("BROWSER_COMPARISON_FILE_LIMIT",null,null);
        if(raw.length>=3&&(raw[0]&255)==239&&(raw[1]&255)==187&&(raw[2]&255)==191)throw problem("BROWSER_COMPARISON_INVALID_ENCODING",null,null);
        char[] chars=new char[raw.length];
        try{
            var decoder=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            CharBuffer cb=CharBuffer.wrap(chars);var result=decoder.decode(ByteBuffer.wrap(raw),cb,true);
            if(!result.isUnderflow()||!decoder.flush(cb).isUnderflow())throw problem("BROWSER_COMPARISON_INVALID_ENCODING",null,null);
            try(JsonParser parser=JSON.getFactory().createParser(chars,0,cb.position())){
                JsonNode n=JSON.readTree(parser);if(n==null||!n.isObject())throw problem(INVALID_REPORT,null,null);unicode(n);return n;
            }catch(java.io.IOException e){throw problem(INVALID_REPORT,null,null);}
        }finally{Arrays.fill(chars,'\0');}
    }
    private static void unicode(JsonNode n){
        if(n.isTextual())validString(n.textValue());
        else if(n.isObject()){var it=n.fields();while(it.hasNext()){var field=it.next();validString(field.getKey());unicode(field.getValue());}}
        else if(n.isArray())for(var x:n)unicode(x);
    }
    private static void validString(String s){
        for(int i=0;i<s.length();i++){char c=s.charAt(i);
            if(Character.isISOControl(c))throw problem("BROWSER_COMPARISON_INVALID_ENCODING",null,null);
            if(Character.isHighSurrogate(c)){if(++i>=s.length()||!Character.isLowSurrogate(s.charAt(i)))throw problem("BROWSER_COMPARISON_INVALID_ENCODING",null,null);}
            else if(Character.isLowSurrogate(c))throw problem("BROWSER_COMPARISON_INVALID_ENCODING",null,null);
        }
    }
    public static Receipt parse(Binding b,UUID receiptId,Instant parsedAt,byte[] raw){
        if(b==null||receiptId==null||parsedAt==null)throw problem(INVALID_METADATA,null,null);
        String parsed=timestamp(parsedAt);var n=read(raw);shape(n,ROOT,INVALID_REPORT,null,null);
        if(!SCHEMA.equals(text(n,"schema",64,INVALID_REPORT,null,null))||!"CHROMIUM".equals(text(n,"browserFamily",16,INVALID_METADATA,null,null)))throw problem(INVALID_REPORT,null,null);
        String start=timestamp(inputTime(n,"capturedStartAt",null,null)),end=timestamp(inputTime(n,"capturedEndAt",null,null));
        String version=nullableText(n,"browserVersion",64,INVALID_METADATA,null,null),run=sha(n,"runSha256",false,false,INVALID_METADATA,null,null),
            release=sha(n,"releaseSha256",true,false,INVALID_METADATA,null,null),locale=nullableText(n,"locale",5,INVALID_METADATA,null,null),
            region=nullableText(n,"region",2,INVALID_METADATA,null,null),context=sha(n,"contextSha256",true,false,INVALID_METADATA,null,null);
        validateMetadata(version,run,release,locale,region,context);boolean comparable=version!=null&&release!=null&&locale!=null&&region!=null&&context!=null;
        var rows=n.get("groups");if(!rows.isArray()||rows.isEmpty())throw problem(INVALID_REPORT,null,null);
        if(rows.size()>MAX_GROUPS)throw problem("BROWSER_COMPARISON_GROUP_LIMIT",null,null);
        var groups=new ArrayList<Group>();var seen=new HashSet<String>();
        for(int g=1;g<=rows.size();g++){
            var row=rows.get(g-1);shape(row,RAW_GROUP,INVALID_REPORT,g,null);
            String rawTarget=target(text(row,"targetUrl",2048,INVALID_TARGET,g,null),b.expectedOrigin(),g,null);
            String page=shaUtf8(rawTarget);if(!seen.add(page))throw problem("BROWSER_COMPARISON_DUPLICATE_TARGET",g,null);
            String selector=sha(row,"mainSelectorSha256",false,true,INVALID_MEASUREMENT,g,null);
            var profiles=row.get("profiles");if(!profiles.isArray()||profiles.size()!=4)throw problem(INVALID_PROFILE,g,null);
            var list=new ArrayList<Profile>();var seenProfiles=new HashSet<String>();
            for(int p=1;p<=4;p++){
                var pr=profiles.get(p-1);shape(pr,RAW_PROFILE,INVALID_PROFILE,g,p);
                String label=text(pr,"profile",32,INVALID_PROFILE,g,p);
                if(!seenProfiles.add(label))throw problem("BROWSER_COMPARISON_DUPLICATE_PROFILE",g,p);
                if(!PROFILES.get(p-1).equals(label))throw problem(INVALID_PROFILE,g,p);
                String state=text(pr,"state",32,INVALID_PROFILE,g,p);if(!STATES.contains(state))throw problem(INVALID_PROFILE,g,p);
                String time=pr.get("capturedAt").isNull()?null:timestamp(inputTime(pr,"capturedAt",g,p));
                Integer status=number(pr,"httpStatus",true,100,599,INVALID_PROFILE,g,p);
                String ua=sha(pr,"userAgentSha256",true,true,INVALID_PROFILE,g,p);
                Integer client=number(pr,"documentClientWidthCssPx",true,1,10000000,INVALID_MEASUREMENT,g,p);
                Integer scroll=number(pr,"documentScrollWidthCssPx",true,1,10000000,INVALID_MEASUREMENT,g,p);
                Integer h1=number(pr,"h1Count",true,0,10000,INVALID_MEASUREMENT,g,p);
                TextMeasurement title=rawText(pr.get("title"),g,p),main=rawText(pr.get("mainText"),g,p);
                CanonicalMeasurement canonical=rawCanonical(pr.get("canonical"),g,p);
                String finalRaw=nullableText(pr,"finalUrl",2048,INVALID_TARGET,g,p);boolean captured="CAPTURED".equals(state);
                if(captured){if(finalRaw==null||!target(finalRaw,b.expectedOrigin(),g,p).equals(rawTarget))throw problem(INVALID_TARGET,g,p);}
                else if(finalRaw!=null)throw problem(INVALID_PROFILE,g,p);
                var profile=new Profile(p,label,state,time,captured?Boolean.TRUE:null,status,ua,client,scroll,title,main,h1,canonical);
                validateProfile(profile,g,p);list.add(profile);
            }
            groups.add(new Group(g,page,selector,pair(list,0,1,comparable,false),pair(list,0,2,comparable,false),pair(list,0,3,comparable,true),list));
        }
        var counts=counts(groups);
        validateTimes(start,end,parsed,groups);if(counts.capturedProfiles()==0)throw problem(INVALID_REPORT,null,null);
        String originHash=shaUtf8(b.expectedOrigin());String binding=digest("browser-comparison-binding-v1",b.workspaceId().toString(),b.projectId().toString(),b.configVersionId().toString(),b.catalogVersionId(),originHash,BINDING_REVISION,NORMALIZER_REVISION,SOURCE_TRUST);
        String declaration=digest("browser-comparison-declaration-v1",binding,"true","true","true","true",start,end,"CHROMIUM",version,run,release,locale,region,context);
        var r=new Receipt(b.workspaceId(),b.projectId(),b.configVersionId(),b.catalogVersionId(),receiptId,SOURCE_TRUST,NORMALIZER_REVISION,BINDING_REVISION,originHash,binding,
            shaBytes(raw),raw.length,declaration,"0".repeat(64),parsed,true,true,true,true,start,end,"CHROMIUM",version,run,release,locale,region,context,counts.groupsReturned(), counts.capturedProfiles(), counts.notCapturedProfiles(), counts.failedProfiles(), counts.navigationErrorProfiles(), counts.timeoutProfiles(), counts.blockedProfiles(), counts.redirectedProfiles(), counts.pairDesktopMobile360Eligible(), counts.pairDesktopMobile390Eligible(), counts.pairDesktopJsToggleEligible(), counts.mobileWidthMeasuredProfiles(), counts.titleMeasuredProfiles(), counts.mainTextMeasuredProfiles(), counts.h1MeasuredProfiles(), counts.canonicalMeasuredProfiles(),false,false,false,false,groups);
        return withHash(r,normalizedHash(r));
    }
    private static void validateMetadata(String version,String run,String release,String locale,String region,String context){
        if(version!=null&&(version.length()>64||!version.matches("[0-9]+(?:\\.[0-9]+)*"))||!isSha(run)||release!=null&&!isSha(release)||locale!=null&&!locale.matches("[a-z]{2}(?:-[A-Z]{2})?")||region!=null&&!REGIONS.contains(region)||context!=null&&!isSha(context))
            throw problem(INVALID_METADATA,null,null);
    }
    private static TextMeasurement rawText(JsonNode n,int g,int p){
        if(n.isNull())return null;shape(n,TEXT,INVALID_MEASUREMENT,g,p);
        var t=new TextMeasurement(text(n,"state",32,INVALID_MEASUREMENT,g,p),number(n,"codePointCount",true,0,1000000,INVALID_MEASUREMENT,g,p),sha(n,"sha256",true,false,INVALID_MEASUREMENT,g,p));validateText(t,g,p);return t;
    }
    private static CanonicalMeasurement rawCanonical(JsonNode n,int g,int p){
        if(n.isNull())return null;shape(n,CANONICAL,INVALID_MEASUREMENT,g,p);
        var c=new CanonicalMeasurement(text(n,"state",32,INVALID_MEASUREMENT,g,p),sha(n,"hrefSha256",true,true,INVALID_MEASUREMENT,g,p));validateCanonical(c,g,p);return c;
    }
    private static void validateText(TextMeasurement t,int g,int p){
        if(t==null)return;var state=t.state();Integer count=t.codePointCount();String hash=t.sha256();
        if("NOT_MEASURED".equals(state)){if(count==null&&hash==null)return;}
        else if("MEASURED_EMPTY".equals(state)){if(Integer.valueOf(0).equals(count)&&EMPTY_SHA.equals(hash))return;}
        else if("MEASURED_NONEMPTY".equals(state)){if(count!=null&&count>=1&&count<=1000000&&isSha(hash)&&!EMPTY_SHA.equals(hash))return;}
        throw problem(INVALID_MEASUREMENT,g,p);
    }
    private static void validateCanonical(CanonicalMeasurement c,int g,int p){
        if(c==null)return;
        if("SINGLE".equals(c.state())){if(isSha(c.hrefSha256())&&!EMPTY_SHA.equals(c.hrefSha256()))return;}
        else if(Set.of("NOT_MEASURED","ABSENT","MULTIPLE").contains(c.state())&&c.hrefSha256()==null)return;
        throw problem(INVALID_MEASUREMENT,g,p);
    }
    private static void validateProfile(Profile x,int g,int p){
        if(x==null||x.profileOrdinal()!=p||!PROFILES.get(p-1).equals(x.profile())||!STATES.contains(x.state()))throw problem(INVALID_PROFILE,g,p);
        boolean captured="CAPTURED".equals(x.state()),not="NOT_CAPTURED".equals(x.state());Integer status=x.httpStatus(),client=x.documentClientWidthCssPx(),scroll=x.documentScrollWidthCssPx();
        if(not!=(x.capturedAt()==null)||status!=null&&(status<100||status>599)||not&&status!=null)throw problem(INVALID_PROFILE,g,p);
        if(x.capturedAt()!=null)canonicalTime(x.capturedAt());
        if(captured){
            if(!Boolean.TRUE.equals(x.finalMatchesTarget())||!Integer.valueOf(200).equals(status)||!isSha(x.userAgentSha256())||EMPTY_SHA.equals(x.userAgentSha256())||x.title()==null||x.mainText()==null||x.canonical()==null)throw problem(INVALID_PROFILE,g,p);
            if((client==null)!=(scroll==null)||client!=null&&(client<1||client>10000000||scroll<client||scroll>10000000)||x.h1Count()!=null&&(x.h1Count()<0||x.h1Count()>10000))throw problem(INVALID_MEASUREMENT,g,p);
            validateText(x.title(),g,p);validateText(x.mainText(),g,p);validateCanonical(x.canonical(),g,p);
        }else if(x.finalMatchesTarget()!=null||x.userAgentSha256()!=null||client!=null||scroll!=null||x.title()!=null||x.mainText()!=null||x.h1Count()!=null||x.canonical()!=null)throw problem(INVALID_PROFILE,g,p);
    }
    private static boolean pair(List<Profile> list,int a,int b,boolean comparable,boolean equalUa){
        if(!comparable)return false;var x=list.get(a);var y=list.get(b);
        return "CAPTURED".equals(x.state())&&"CAPTURED".equals(y.state())&&(!equalUa||x.userAgentSha256().equals(y.userAgentSha256()))&&
            Duration.between(Instant.parse(x.capturedAt()),Instant.parse(y.capturedAt())).abs().compareTo(Duration.ofMinutes(10))<=0;
    }
    private static Counts counts(List<Group> rows){
        int captured=0,not=0,nav=0,timeout=0,blocked=0,redirected=0,p360=0,p390=0,js=0,width=0,title=0,main=0,h1=0,canonical=0;
        for(var g:rows){
            if(g.pairDesktopMobile360Eligible())p360++;if(g.pairDesktopMobile390Eligible())p390++;if(g.pairDesktopJsToggleEligible())js++;
            for(var p:g.profiles())switch(p.state()){
                case "NOT_CAPTURED" -> not++;case "NAVIGATION_ERROR" -> nav++;case "TIMEOUT" -> timeout++;case "BLOCKED" -> blocked++;case "REDIRECTED" -> redirected++;
                case "CAPTURED" -> {captured++;if((p.profileOrdinal()==2||p.profileOrdinal()==3)&&p.documentClientWidthCssPx()!=null)width++;
                    if(!"NOT_MEASURED".equals(p.title().state()))title++;if(!"NOT_MEASURED".equals(p.mainText().state()))main++;if(p.h1Count()!=null)h1++;
                    if(!"NOT_MEASURED".equals(p.canonical().state()))canonical++;}
                default -> throw problem(INVALID_PROFILE,g.groupOrdinal(),p.profileOrdinal());
            }
        }
        return new Counts(rows.size(),captured,not,nav+timeout+blocked+redirected,nav,timeout,blocked,redirected,p360,p390,js,width,title,main,h1,canonical);
    }
    private static void validateTimes(String start,String end,String parsed,List<Group> groups){
        Instant a=canonicalTime(start),b=canonicalTime(end),min=null,max=null;
        canonicalTime(parsed); // preview wrapper + DB compare both end and parsedAt against authoritative createdAt
        if(a.isAfter(b)||Duration.between(a,b).compareTo(Duration.ofHours(24))>0)throw problem(INVALID_TIMESTAMP,null,null);
        for(var g:groups)for(var p:g.profiles())if(p.capturedAt()!=null){var t=canonicalTime(p.capturedAt());if(min==null||t.isBefore(min))min=t;if(max==null||t.isAfter(max))max=t;}
        if(!a.equals(min)||!b.equals(max))throw problem(INVALID_TIMESTAMP,null,null);
    }
    private static Instant inputTime(JsonNode n,String k,Integer g,Integer p){
        try{return parseTime(text(n,k,32,INVALID_TIMESTAMP,g,p));}catch(RuntimeException e){throw problem(INVALID_TIMESTAMP,g,p);}
    }
    private static Instant parseTime(String value){
        if(value==null||!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,6})?Z"))throw problem(INVALID_TIMESTAMP,null,null);
        try{var t=OffsetDateTime.parse(value,DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();if(t.isBefore(MIN)||t.isAfter(MAX))throw new DateTimeException("time");return t;}catch(DateTimeException e){throw problem(INVALID_TIMESTAMP,null,null);}
    }
    private static Instant canonicalTime(String value){var t=parseTime(value);if(!timestamp(t).equals(value))throw problem(INVALID_TIMESTAMP,null,null);return t;}
    public static String timestamp(Instant value){if(value==null||value.isBefore(MIN)||value.isAfter(MAX)||!value.equals(value.truncatedTo(ChronoUnit.MICROS)))throw problem(INVALID_TIMESTAMP,null,null);return OUT.format(value);}
    private static void shape(JsonNode n,Set<String> keys,String code,Integer g,Integer p){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw problem(code,g,p);}
    private static String nullableText(JsonNode n,String k,int max,String code,Integer g,Integer p){var v=n.get(k);if(v==null)throw problem(code,g,p);if(v.isNull())return null;return text(n,k,max,code,g,p);}
    private static String text(JsonNode n,String k,int max,String code,Integer g,Integer p){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty()||v.textValue().length()>max)throw problem(code,g,p);return v.textValue();}
    private static Integer number(JsonNode n,String k,boolean nullable,int min,int max,String code,Integer g,Integer p){var v=n.get(k);if(v==null)throw problem(code,g,p);if(nullable&&v.isNull())return null;if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw problem(code,g,p);return v.intValue();}
    private static String sha(JsonNode n,String k,boolean nullable,boolean nonempty,String code,Integer g,Integer p){var v=nullable?nullableText(n,k,64,code,g,p):text(n,k,64,code,g,p);if(v!=null&&(!isSha(v)||nonempty&&EMPTY_SHA.equals(v)))throw problem(code,g,p);return v;}
    private static boolean isSha(String v){return v!=null&&v.matches("[0-9a-f]{64}");}
    public static String shaUtf8(String v){return shaBytes(v.getBytes(StandardCharsets.UTF_8));}
    public static String shaBytes(byte[] v){return HexFormat.of().formatHex(newDigest().digest(v));}
    private static MessageDigest newDigest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA256 unavailable",e);}}
    private static String token(Object x){return x==null?null:x.toString();}
    public static String digest(String... fields){return digest(Arrays.asList(fields));}
    private static String digest(List<String> fields){
        MessageDigest d=newDigest();for(String field:fields){byte[] data=field==null?null:field.getBytes(StandardCharsets.UTF_8);int len=data==null?-1:data.length;
            d.update(ByteBuffer.allocate(4).putInt(len).array());if(data!=null)d.update(data);}
        return HexFormat.of().formatHex(d.digest());
    }
    public static String bindingHash(Receipt r){return digest("browser-comparison-binding-v1",token(r.workspaceId()),token(r.projectId()),token(r.configVersionId()),r.catalogVersionId(),r.expectedOriginSha256(),r.bindingRevision(),r.normalizerRevision(),r.sourceTrust());}
    public static String declarationHash(Receipt r){return digest("browser-comparison-declaration-v1",r.bindingSha256(),token(r.confirmExistingOwnerReport()),token(r.confirmPublicNonSensitiveTargetsAndNoCredentials()),token(r.confirmNoLiveCollectionRequested()),token(r.confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit()),r.capturedStartAt(),r.capturedEndAt(),r.browserFamily(),r.browserVersion(),r.runSha256(),r.releaseSha256(),r.locale(),r.region(),r.contextSha256());}
    public static String normalizedHash(Receipt r){
        var fields=new ArrayList<String>(Arrays.asList("browser-comparison-normalized-receipt-v1",token(r.workspaceId()), token(r.projectId()), token(r.configVersionId()), token(r.catalogVersionId()), token(r.receiptId()), token(r.sourceTrust()), token(r.normalizerRevision()), token(r.bindingRevision()), token(r.expectedOriginSha256()), token(r.bindingSha256()), token(r.rawFileSha256()), token(r.rawFileBytes()), token(r.declarationSha256()), token(r.parsedAt()), token(r.confirmExistingOwnerReport()), token(r.confirmPublicNonSensitiveTargetsAndNoCredentials()), token(r.confirmNoLiveCollectionRequested()), token(r.confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit()), token(r.capturedStartAt()), token(r.capturedEndAt()), token(r.browserFamily()), token(r.browserVersion()), token(r.runSha256()), token(r.releaseSha256()), token(r.locale()), token(r.region()), token(r.contextSha256()), token(r.groupsReturned()), token(r.capturedProfiles()), token(r.notCapturedProfiles()), token(r.failedProfiles()), token(r.navigationErrorProfiles()), token(r.timeoutProfiles()), token(r.blockedProfiles()), token(r.redirectedProfiles()), token(r.pairDesktopMobile360Eligible()), token(r.pairDesktopMobile390Eligible()), token(r.pairDesktopJsToggleEligible()), token(r.mobileWidthMeasuredProfiles()), token(r.titleMeasuredProfiles()), token(r.mainTextMeasuredProfiles()), token(r.h1MeasuredProfiles()), token(r.canonicalMeasuredProfiles()), token(r.populationCoverageKnown()), token(r.authorizesMetricPass()), token(r.historicalReleaseVerified()), token(r.captureProvenanceVerified())));
        fields.add(token(r.groups().size()));
        for(var g:r.groups()){
            Collections.addAll(fields,token(g.groupOrdinal()),g.pageUrlSha256(),g.mainSelectorSha256(),token(g.pairDesktopMobile360Eligible()),token(g.pairDesktopMobile390Eligible()),token(g.pairDesktopJsToggleEligible()),token(g.profiles().size()));
            for(var p:g.profiles()){
                Collections.addAll(fields,token(p.profileOrdinal()),p.profile(),p.state(),p.capturedAt(),token(p.finalMatchesTarget()),token(p.httpStatus()),p.userAgentSha256(),token(p.documentClientWidthCssPx()),token(p.documentScrollWidthCssPx()));
                textTokens(fields,p.title());textTokens(fields,p.mainText());fields.add(token(p.h1Count()));
                if(p.canonical()==null)fields.add(null);else Collections.addAll(fields,"PRESENT",p.canonical().state(),p.canonical().hrefSha256());
            }
        }
        return digest(fields);
    }
    private static void textTokens(List<String> fields,TextMeasurement t){if(t==null)fields.add(null);else Collections.addAll(fields,"PRESENT",t.state(),token(t.codePointCount()),t.sha256());}
    private static Receipt withHash(Receipt r,String hash){return new Receipt(r.workspaceId(), r.projectId(), r.configVersionId(), r.catalogVersionId(), r.receiptId(), r.sourceTrust(), r.normalizerRevision(), r.bindingRevision(), r.expectedOriginSha256(), r.bindingSha256(), r.rawFileSha256(), r.rawFileBytes(), r.declarationSha256(), hash, r.parsedAt(), r.confirmExistingOwnerReport(), r.confirmPublicNonSensitiveTargetsAndNoCredentials(), r.confirmNoLiveCollectionRequested(), r.confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit(), r.capturedStartAt(), r.capturedEndAt(), r.browserFamily(), r.browserVersion(), r.runSha256(), r.releaseSha256(), r.locale(), r.region(), r.contextSha256(), r.groupsReturned(), r.capturedProfiles(), r.notCapturedProfiles(), r.failedProfiles(), r.navigationErrorProfiles(), r.timeoutProfiles(), r.blockedProfiles(), r.redirectedProfiles(), r.pairDesktopMobile360Eligible(), r.pairDesktopMobile390Eligible(), r.pairDesktopJsToggleEligible(), r.mobileWidthMeasuredProfiles(), r.titleMeasuredProfiles(), r.mainTextMeasuredProfiles(), r.h1MeasuredProfiles(), r.canonicalMeasuredProfiles(), r.populationCoverageKnown(), r.authorizesMetricPass(), r.historicalReleaseVerified(), r.captureProvenanceVerified(), r.groups());}
    public static String previewHash(Receipt r,String actor,Instant createdAt,Instant expiresAt){return digest("browser-comparison-preview-v1",token(r.workspaceId()),token(r.projectId()),token(r.configVersionId()),r.catalogVersionId(),actor,token(r.receiptId()),timestamp(createdAt),timestamp(expiresAt),r.normalizedSha256());}
    public static String confirmHash(UUID ws,UUID p,String actor,String key,UUID previewId,String previewHash){return digest("browser-comparison-confirm-v1",token(ws),token(p),actor,key,token(previewId),previewHash,"true");}
    /** Decode only the frozen normalized DB receipt, with exact DTO shape and independently checked digest/counts. */
    public static Receipt decodeReceipt(JsonNode raw){
        try{
            shape(raw,RECEIPT,INVALID_RECEIPT,null,null);
            var r=JSON.treeToValue(raw,Receipt.class);if(!JSON.valueToTree(r).equals(raw))throw new IllegalArgumentException();
            if(r.workspaceId()==null||r.projectId()==null||r.configVersionId()==null||r.receiptId()==null||!CATALOG.equals(r.catalogVersionId())||
               !SOURCE_TRUST.equals(r.sourceTrust())||!NORMALIZER_REVISION.equals(r.normalizerRevision())||!BINDING_REVISION.equals(r.bindingRevision())||
               !isSha(r.expectedOriginSha256())||!isSha(r.bindingSha256())||!isSha(r.rawFileSha256())||EMPTY_SHA.equals(r.rawFileSha256())||!isSha(r.declarationSha256())||!isSha(r.normalizedSha256())||
               r.rawFileBytes()<1||r.rawFileBytes()>MAX_FILE_BYTES||!r.confirmExistingOwnerReport()||!r.confirmPublicNonSensitiveTargetsAndNoCredentials()||
               !r.confirmNoLiveCollectionRequested()||!r.confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit()||!"CHROMIUM".equals(r.browserFamily())||
               r.populationCoverageKnown()||r.authorizesMetricPass()||r.historicalReleaseVerified()||r.captureProvenanceVerified()||
               r.groups().isEmpty()||r.groups().size()>MAX_GROUPS)throw new IllegalArgumentException();
            validateMetadata(r.browserVersion(),r.runSha256(),r.releaseSha256(),r.locale(),r.region(),r.contextSha256());
            boolean comparable=r.browserVersion()!=null&&r.releaseSha256()!=null&&r.locale()!=null&&r.region()!=null&&r.contextSha256()!=null;
            var seen=new HashSet<String>();for(int i=0;i<r.groups().size();i++){
                var g=r.groups().get(i);if(g.groupOrdinal()!=i+1||!isSha(g.pageUrlSha256())||EMPTY_SHA.equals(g.pageUrlSha256())||!seen.add(g.pageUrlSha256())||!isSha(g.mainSelectorSha256())||EMPTY_SHA.equals(g.mainSelectorSha256())||g.profiles().size()!=4)throw new IllegalArgumentException();
                for(int p=1;p<=4;p++)validateProfile(g.profiles().get(p-1),i+1,p);
                if(g.pairDesktopMobile360Eligible()!=pair(g.profiles(),0,1,comparable,false)||g.pairDesktopMobile390Eligible()!=pair(g.profiles(),0,2,comparable,false)||g.pairDesktopJsToggleEligible()!=pair(g.profiles(),0,3,comparable,true))throw new IllegalArgumentException();
            }
            validateTimes(r.capturedStartAt(),r.capturedEndAt(),r.parsedAt(),r.groups());var counts=counts(r.groups());
            if(counts.capturedProfiles()==0||r.groupsReturned()!=counts.groupsReturned()||
            r.capturedProfiles()!=counts.capturedProfiles()||
            r.notCapturedProfiles()!=counts.notCapturedProfiles()||
            r.failedProfiles()!=counts.failedProfiles()||
            r.navigationErrorProfiles()!=counts.navigationErrorProfiles()||
            r.timeoutProfiles()!=counts.timeoutProfiles()||
            r.blockedProfiles()!=counts.blockedProfiles()||
            r.redirectedProfiles()!=counts.redirectedProfiles()||
            r.pairDesktopMobile360Eligible()!=counts.pairDesktopMobile360Eligible()||
            r.pairDesktopMobile390Eligible()!=counts.pairDesktopMobile390Eligible()||
            r.pairDesktopJsToggleEligible()!=counts.pairDesktopJsToggleEligible()||
            r.mobileWidthMeasuredProfiles()!=counts.mobileWidthMeasuredProfiles()||
            r.titleMeasuredProfiles()!=counts.titleMeasuredProfiles()||
            r.mainTextMeasuredProfiles()!=counts.mainTextMeasuredProfiles()||
            r.h1MeasuredProfiles()!=counts.h1MeasuredProfiles()||
            r.canonicalMeasuredProfiles()!=counts.canonicalMeasuredProfiles()||
                !bindingHash(r).equals(r.bindingSha256())||!declarationHash(r).equals(r.declarationSha256())||!normalizedHash(r).equals(r.normalizedSha256()))throw new IllegalArgumentException();
            return r;
        }catch(Exception e){throw problem(INVALID_RECEIPT,null,null);}
    }
    public static ObjectNode summary(Receipt r){ObjectNode n=JSON.valueToTree(r);n.remove("groups");return n;}
}
