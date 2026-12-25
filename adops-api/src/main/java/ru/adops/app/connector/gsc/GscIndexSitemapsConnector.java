package ru.adops.app.connector.gsc;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.LongSupplier;

/** Pure Search Console indexed-version/sitemap metadata fixture adapter only; no OAuth, HTTP or authority to dispatch. */
public final class GscIndexSitemapsConnector {
    public static final String REVISION="gsc-index-sitemaps-v1",OAUTH_SCOPE="https://www.googleapis.com/auth/webmasters.readonly";
    public static final int MAX_APPROVED=100,MAX_INSPECTIONS=20,MAX_DETAILS=5,MAX_CALLS=28,MAX_BYTES=1_048_576,MAX_TOTAL_BYTES=4_194_304,MAX_REPORTED=1000,MAX_RETAINED=100;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10),TOTAL_TIMEOUT=Duration.ofSeconds(120);
    private static final String WEBMASTERS="https://www.googleapis.com/webmasters/v3/sites/",INSPECTION="https://searchconsole.googleapis.com/v1/urlInspection/index:inspect";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
        .maxNestingDepth(32).maxStringLength(4096).maxNameLength(256).maxNumberLength(64).maxDocumentLength(MAX_BYTES).maxTokenCount(50_000).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public enum Mode{FIXTURE_ONLY}
    public enum PropertyType{DOMAIN,URL_PREFIX}
    public enum PermissionLevel{SITE_OWNER,SITE_FULL_USER,SITE_RESTRICTED_USER}
    public enum Endpoint{PROPERTY,INSPECT,SITEMAPS_LIST,SITEMAP_GET,PROPERTY_RECHECK}
    public enum Method{GET,POST}
    public enum Reason{SCOPE_MISMATCH,PROPERTY_MISMATCH,PERMISSION_DENIED,PERMISSION_CHANGED,AUTH_OR_QUOTA_DENIED,QUOTA,REDIRECT_DENIED,PROVIDER_ERROR,UNKNOWN_OUTCOME,INVALID_RESPONSE,LIMIT}
    public enum ProviderVerdict{VERDICT_UNSPECIFIED,PASS,PARTIAL,FAIL,NEUTRAL}
    public enum RobotsTxtState{ROBOTS_TXT_STATE_UNSPECIFIED,ALLOWED,DISALLOWED}
    public enum IndexingState{INDEXING_STATE_UNSPECIFIED,INDEXING_ALLOWED,BLOCKED_BY_META_TAG,BLOCKED_BY_HTTP_HEADER,BLOCKED_BY_ROBOTS_TXT}
    public enum PageFetchState{PAGE_FETCH_STATE_UNSPECIFIED,SUCCESSFUL,SOFT_404,BLOCKED_ROBOTS_TXT,NOT_FOUND,ACCESS_DENIED,SERVER_ERROR,REDIRECT_ERROR,ACCESS_FORBIDDEN,BLOCKED_4XX,INTERNAL_CRAWL_ERROR,INVALID_URL}
    public enum CrawledAs{CRAWLING_USER_AGENT_UNSPECIFIED,DESKTOP,MOBILE}
    public enum SitemapType{ATOM_FEED,NOT_SITEMAP,PATTERN_SITEMAP,RSS_FEED,SITEMAP,URL_LIST}
    public enum ContentType{ANDROID_APP,IMAGE,IOS_APP,MOBILE,NEWS,PATTERN,VIDEO,WEB}
    public record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,UUID scopeVersionId,String expectedDomain,String propertyId,
        List<String> approvedUrls,List<String> inspectionUrls,boolean includeSitemapList,List<String> sitemapDetailUrls){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(configVersionId);Objects.requireNonNull(scopeVersionId);
            if(!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Expected exact canonical hostname");
            propertyType(propertyId,expectedDomain);approvedUrls=inventory(approvedUrls,MAX_APPROVED,expectedDomain,propertyId);
            inspectionUrls=inventory(inspectionUrls,MAX_INSPECTIONS,expectedDomain,propertyId);sitemapDetailUrls=inventory(sitemapDetailUrls,MAX_DETAILS,expectedDomain,propertyId);
            if(!approvedUrls.containsAll(inspectionUrls)||!approvedUrls.containsAll(sitemapDetailUrls)||
                inspectionUrls.isEmpty()&&!includeSitemapList&&sitemapDetailUrls.isEmpty())throw new IllegalArgumentException("Selected exact inventory required");
        }
        @Override public String toString(){return "GscIndexSitemapsBinding[redacted]";}
    }
    public record Request(Endpoint endpoint,Method method,URI uri,byte[] body,int maxResponseBytes,Duration timeout){
        public Request{
            Objects.requireNonNull(endpoint);Objects.requireNonNull(method);Objects.requireNonNull(uri);
            if(body==null||body.length>MAX_BYTES||maxResponseBytes<1||maxResponseBytes>MAX_BYTES||timeout==null||timeout.isNegative()||timeout.isZero()||timeout.compareTo(READ_TIMEOUT)>0)
                throw new IllegalArgumentException("Invalid bounded request");
            validateRequestShape(endpoint,method,uri,body);body=body.clone();
        }
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "GscIndexSitemapsRequest[redacted]";}
    }
    public record Response(int status,String contentType,byte[] body,Instant receivedAt){
        public Response{if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.LIMIT);body=body.clone();if(receivedAt==null)throw new Failure(Reason.INVALID_RESPONSE);receivedAt=micros(receivedAt);}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "GscIndexSitemapsResponse[status="+status+"]";}
    }
    /** Injected only by trusted synthetic fixture code. No connection or token capability exists here. */
    @FunctionalInterface public interface ReadOnlyTransport{Response exchange(Request request);}
    public record AttemptEvidence(int position,Endpoint endpoint,String requestSha256,Integer status,String rawResponseSha256,Integer rawResponseBytes,Instant fetchedAt){}
    public record Diagnostic(Reason reason,List<AttemptEvidence> attemptedReads){
        public Diagnostic{attemptedReads=List.copyOf(attemptedReads);}
    }
    public static final class Failure extends RuntimeException{
        private final Diagnostic diagnostic;
        public Failure(Reason reason){this(new Diagnostic(reason,List.of()));}
        private Failure(Diagnostic diagnostic){super(diagnostic.reason().name(),null,false,false);this.diagnostic=diagnostic;}
        public Reason reason(){return diagnostic.reason();}public Diagnostic diagnostic(){return diagnostic;}
    }
    public record EnumValue<E extends Enum<E>>(E known,String unknownSha256){
        public EnumValue{if(known!=null&&unknownSha256!=null||unknownSha256!=null&&!unknownSha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid enum evidence");}
    }
    public record UrlRef(String urlSha256,Boolean sameDomain){}
    public record CanonicalRef(String urlSha256,Boolean sameDomain,Boolean sameApprovedUrl,Boolean equalInspectedUrl){}
    public record UrlList(boolean present,Integer reportedCount,List<UrlRef> retained,Integer omittedCount,boolean exhaustive){
        public UrlList{retained=List.copyOf(retained);if(exhaustive)throw new IllegalArgumentException("Provider lists not exhaustive");}
    }
    public record InspectionRow(int ordinal,String inspectionUrlSha256,int sourceOrdinal,boolean inspectionResultPresent,boolean indexStatusPresent,
        EnumValue<ProviderVerdict> providerVerdict,String coverageStateSha256,EnumValue<RobotsTxtState> robotsTxtState,EnumValue<IndexingState> indexingState,
        EnumValue<PageFetchState> pageFetchState,Instant lastCrawlTime,CanonicalRef googleCanonical,CanonicalRef userCanonical,EnumValue<CrawledAs> crawledAs,
        UrlList sitemaps,UrlList referrers,boolean richResultsPresent,EnumValue<ProviderVerdict> richResultsProviderVerdict){}
    public record SitemapContent(EnumValue<ContentType> type,String submitted){}
    public record SitemapRow(int ordinal,String pathSha256,int sourceOrdinal,Boolean sameDomain,boolean exactApprovedUrl,Instant lastSubmitted,Instant lastDownloaded,
        Boolean isPending,Boolean isSitemapsIndex,EnumValue<SitemapType> type,String errors,String warnings,boolean contentsPresent,List<SitemapContent> contents){
        public SitemapRow{contents=List.copyOf(contents);}
    }
    public record ListReceipt(int sourceOrdinal,boolean present,Integer reportedCount,Integer retainedCount,Integer omittedUnapprovedCount,Integer omittedLocalCapCount,
        List<SitemapRow> rows,boolean contentCoverageKnown){
        public ListReceipt{rows=List.copyOf(rows);if(contentCoverageKnown)throw new IllegalArgumentException("No sitemap population coverage");}
    }
    public record SourceEvidence(int position,Endpoint endpoint,String requestSha256,String rawResponseSha256,int status,int rawResponseBytes,Instant fetchedAt){}
    public record Receipt(Mode mode,String normalizerRevision,boolean productionEligible,boolean authorizesMetricPass,
        UUID workspaceId,UUID projectId,UUID configVersionId,UUID scopeVersionId,PropertyType propertyType,String propertySha256,
        String approvedInventorySha256,String selectionSha256,PermissionLevel permissionLevel,Instant startedAt,Instant finishedAt,List<InspectionRow> inspectionRows,
        ListReceipt sitemapList,List<SitemapRow> sitemapDetails,List<SourceEvidence> sources){
        public Receipt{
            if(mode!=Mode.FIXTURE_ONLY||!REVISION.equals(normalizerRevision)||productionEligible||authorizesMetricPass)throw new IllegalArgumentException("Fixture only");
            inspectionRows=List.copyOf(inspectionRows);sitemapDetails=List.copyOf(sitemapDetails);sources=List.copyOf(sources);
        }
    }
    private final Binding binding;private final ReadOnlyTransport transport;private final Clock wall;private final LongSupplier nanos;
    public GscIndexSitemapsConnector(Binding binding,ReadOnlyTransport transport,Clock wall){this(binding,transport,wall,System::nanoTime);}
    /** Explicit monotonic fixture seam; does not add transport capability. */
    public GscIndexSitemapsConnector(Binding binding,ReadOnlyTransport transport,Clock wall,LongSupplier nanos){
        this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.wall=Objects.requireNonNull(wall);this.nanos=Objects.requireNonNull(nanos);
    }
    public Receipt importExisting(){
        Session s=new Session();
        try{
            PermissionLevel permission=property(s.exchange(Endpoint.PROPERTY,null).json());
            List<InspectionRow> inspections=new ArrayList<>();
            for(String url:binding.inspectionUrls()){Read read=s.exchange(Endpoint.INSPECT,url);inspections.add(inspection(read,url,inspections.size()+1));}
            ListReceipt list=binding.includeSitemapList()?sitemapList(s.exchange(Endpoint.SITEMAPS_LIST,null)):null;
            List<SitemapRow> details=new ArrayList<>();
            for(String url:binding.sitemapDetailUrls()){
                Read read=s.exchange(Endpoint.SITEMAP_GET,url);String returned=requiredString(read.json(),"path");
                if(!url.equals(returned))fail(Reason.PROPERTY_MISMATCH);
                requireSitemapPath(returned);
                details.add(sitemapRow(read,read.json(),returned,details.size()+1,""));
            }
            if(property(s.exchange(Endpoint.PROPERTY_RECHECK,null).json())!=permission)fail(Reason.PERMISSION_CHANGED);
            s.checkOverall();Instant finished=micros(wall.instant());if(finished.isBefore(s.startedAt)||!s.sources.isEmpty()&&finished.isBefore(s.sources.getLast().fetchedAt()))invalid();
            return new Receipt(Mode.FIXTURE_ONLY,REVISION,false,false,binding.workspaceId(),binding.projectId(),binding.configVersionId(),binding.scopeVersionId(),
                propertyType(binding.propertyId(),binding.expectedDomain()),sha(binding.propertyId()),inventoryDigest(binding.approvedUrls()),selectionDigest(binding),permission,
                s.startedAt,finished,inspections,list,details,s.sources);
        }catch(Failure e){throw new Failure(new Diagnostic(e.reason(),s.attempts));}
        catch(RuntimeException unexpected){throw new Failure(new Diagnostic(Reason.INVALID_RESPONSE,s.attempts));}
    }
    private PermissionLevel property(JsonNode n){
        if(!binding.propertyId().equals(requiredString(n,"siteUrl"))||n.hasNonNull("platformProperty"))fail(Reason.PROPERTY_MISMATCH);
        String raw=optionalString(n,"permissionLevel");
        if(raw==null)fail(Reason.PERMISSION_DENIED);
        return switch(raw){case "siteOwner"->PermissionLevel.SITE_OWNER;case "siteFullUser"->PermissionLevel.SITE_FULL_USER;
            case "siteRestrictedUser"->PermissionLevel.SITE_RESTRICTED_USER;default->throw new Failure(Reason.PERMISSION_DENIED);};
    }
    private InspectionRow inspection(Read read,String requested,int ordinal){
        JsonNode result=requiredObject(read.json(),"inspectionResult"),status=optionalObject(result,"indexStatusResult"),rich=optionalObject(result,"richResultsResult");
        return new InspectionRow(ordinal,sha(requested),read.sourceOrdinal(),true,status!=null,
            status==null?null:enumValue(status,"verdict",ProviderVerdict.class),status==null?null:optionalHash(status,"coverageState"),
            status==null?null:enumValue(status,"robotsTxtState",RobotsTxtState.class),status==null?null:enumValue(status,"indexingState",IndexingState.class),
            status==null?null:enumValue(status,"pageFetchState",PageFetchState.class),status==null?null:timestamp(status,"lastCrawlTime",read.fetchedAt()),
            status==null?null:canonical(status,"googleCanonical",requested),status==null?null:canonical(status,"userCanonical",requested),
            status==null?null:enumValue(status,"crawledAs",CrawledAs.class),status==null?null:links(status,"sitemap"),status==null?null:links(status,"referringUrls"),
            rich!=null,rich==null?null:enumValue(rich,"verdict",ProviderVerdict.class));
    }
    private CanonicalRef canonical(JsonNode n,String key,String requested){
        String raw=optionalString(n,key);if(raw==null)return null;Boolean same=sameDomain(raw);
        return new CanonicalRef(sha(raw),same,same==null?null:binding.approvedUrls().contains(raw),same==null?null:raw.equals(requested));
    }
    private UrlList links(JsonNode n,String key){
        JsonNode values=n.get(key);if(values==null||values.isNull())return new UrlList(false,null,List.of(),null,false);
        if(!values.isArray()||values.size()>MAX_REPORTED)invalid();
        List<UrlRef> retained=new ArrayList<>();int i=0;
        for(JsonNode row:values){String raw=string(row);if(i++<MAX_RETAINED)retained.add(new UrlRef(sha(raw),sameDomain(raw)));}
        return new UrlList(true,values.size(),retained,values.size()-retained.size(),false);
    }
    private ListReceipt sitemapList(Read read){
        JsonNode rows=read.json().get("sitemap");
        if(rows==null||rows.isNull())return new ListReceipt(read.sourceOrdinal(),false,null,null,null,null,List.of(),false);
        if(!rows.isArray()||rows.size()>MAX_REPORTED)invalid();var retained=new ArrayList<SitemapRow>();var seen=new HashSet<String>();
        int unapproved=0,local=0,i=0;
        for(JsonNode row:rows){if(!row.isObject())invalid();String path=requiredString(row,"path");requireSitemapPath(path);if(!seen.add(path))invalid();
            String prefix="/sitemap/"+i++;
            if(!binding.approvedUrls().contains(path)){unapproved++;continue;}
            if(retained.size()>=MAX_RETAINED){local++;continue;}
            retained.add(sitemapRow(read,row,path,i,prefix));
        }
        return new ListReceipt(read.sourceOrdinal(),true,rows.size(),retained.size(),unapproved,local,retained,false);
    }
    private SitemapRow sitemapRow(Read read,JsonNode n,String path,int ordinal,String prefix){
        JsonNode values=n.get("contents");boolean present=values!=null&&!values.isNull();var contents=new ArrayList<SitemapContent>();
        if(present){if(!values.isArray()||values.size()>32)invalid();var categories=new HashSet<String>();int i=0;
            for(JsonNode v:values){if(!v.isObject())invalid();String raw=optionalString(v,"type");if(!categories.add(raw))invalid();
                contents.add(new SitemapContent(sitemapContentType(raw),decimal(v,"submitted",read.invalidDecimalPaths(),prefix+"/contents/"+i++)));
            }
        }
        return new SitemapRow(ordinal,sha(path),read.sourceOrdinal(),sameDomain(path),binding.approvedUrls().contains(path),timestamp(n,"lastSubmitted",read.fetchedAt()),
            timestamp(n,"lastDownloaded",read.fetchedAt()),optionalBool(n,"isPending"),optionalBool(n,"isSitemapsIndex"),sitemapType(optionalString(n,"type")),
            decimal(n,"errors",read.invalidDecimalPaths(),prefix),decimal(n,"warnings",read.invalidDecimalPaths(),prefix),present,contents);
    }
    private static EnumValue<SitemapType> sitemapType(String raw){
        SitemapType known=raw==null?null:switch(raw){case "atomFeed"->SitemapType.ATOM_FEED;case "notSitemap"->SitemapType.NOT_SITEMAP;
            case "patternSitemap"->SitemapType.PATTERN_SITEMAP;case "rssFeed"->SitemapType.RSS_FEED;case "sitemap"->SitemapType.SITEMAP;case "urlList"->SitemapType.URL_LIST;default->null;};
        return new EnumValue<>(known,known==null&&raw!=null?sha(raw):null);
    }
    private static EnumValue<ContentType> sitemapContentType(String raw){
        ContentType known=raw==null?null:switch(raw){case "androidApp"->ContentType.ANDROID_APP;case "image"->ContentType.IMAGE;case "iosApp"->ContentType.IOS_APP;
            case "mobile"->ContentType.MOBILE;case "news"->ContentType.NEWS;case "pattern"->ContentType.PATTERN;case "video"->ContentType.VIDEO;case "web"->ContentType.WEB;default->null;};
        return new EnumValue<>(known,known==null&&raw!=null?sha(raw):null);
    }

    private record Read(JsonNode json,int sourceOrdinal,Instant fetchedAt,Set<String> invalidDecimalPaths){}
    private final class Session{
        final Instant startedAt=micros(wall.instant());final long started=nanos.getAsLong();int bytes;
        final List<AttemptEvidence> attempts=new ArrayList<>();final List<SourceEvidence> sources=new ArrayList<>();
        long remaining(long since,Duration budget){
            long elapsed=nanos.getAsLong()-since;if(elapsed<0||elapsed>=budget.toNanos())fail(Reason.UNKNOWN_OUTCOME);return budget.toNanos()-elapsed;
        }
        void checkOverall(){remaining(started,TOTAL_TIMEOUT);}
        Read exchange(Endpoint endpoint,String selectedUrl){
            long left=remaining(started,TOTAL_TIMEOUT);if(attempts.size()>=MAX_CALLS)fail(Reason.LIMIT);
            int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<=0)fail(Reason.LIMIT);
            Request drafted=plan(endpoint,selectedUrl,cap,READ_TIMEOUT);
            String digest=requestDigest(drafted);int position=attempts.size()+1;int slot=attempts.size();
            long before=nanos.getAsLong(),elapsed=before-started;if(elapsed<0||elapsed>=TOTAL_TIMEOUT.toNanos())fail(Reason.UNKNOWN_OUTCOME);
            Duration timeout=Duration.ofNanos(Math.min(READ_TIMEOUT.toNanos(),TOTAL_TIMEOUT.toNanos()-elapsed));
            Request q=new Request(drafted.endpoint(),drafted.method(),drafted.uri(),drafted.body(),cap,timeout);
            attempts.add(new AttemptEvidence(position,endpoint,digest,null,null,null,null));
            Response received;
            try{received=transport.exchange(q);}catch(Failure e){throw e;}catch(RuntimeException e){fail(Reason.UNKNOWN_OUTCOME);return null;}
            if(received==null)fail(Reason.UNKNOWN_OUTCOME);
            byte[] raw=received.body();String rawDigest=sha(raw);Instant at=received.receivedAt();int status=received.status();
            boolean statusValid=status>=100&&status<=599;
            boolean timeValid=at!=null&&!at.isBefore(startedAt)&&!at.isAfter(micros(wall.instant()))&&(sources.isEmpty()||!at.isBefore(sources.getLast().fetchedAt()));
            attempts.set(slot,new AttemptEvidence(position,endpoint,digest,statusValid?status:null,rawDigest,raw.length,timeValid?at:null));
            remaining(before,timeout);checkOverall();
            if(!statusValid||!timeValid)invalid();
            if(raw.length>cap)fail(Reason.LIMIT);bytes+=raw.length;
            if(status==401||status==403)fail(Reason.AUTH_OR_QUOTA_DENIED);
            if(status==429)fail(Reason.QUOTA);
            if(status>=300&&status<400)fail(Reason.REDIRECT_DENIED);
            if(status!=200)fail(Reason.PROVIDER_ERROR);
            if(received.contentType()==null||received.contentType().length()>128||!received.contentType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?"))invalid();
            Parsed parsed=parse(raw,endpoint);remaining(before,timeout);checkOverall();
            sources.add(new SourceEvidence(position,endpoint,digest,rawDigest,status,raw.length,at));
            return new Read(parsed.json(),position,at,parsed.invalidDecimalPaths());
        }
    }
    private static void validateRequestShape(Endpoint e,Method method,URI uri,byte[] body){
        if(!"https".equals(uri.getScheme())||uri.getRawUserInfo()!=null||uri.getPort()!=-1||uri.getRawQuery()!=null||uri.getRawFragment()!=null||!uri.toASCIIString().equals(uri.toString()))
            throw new IllegalArgumentException("Invalid fixed API URI");
        if(e==Endpoint.INSPECT){
            if(method!=Method.POST||!INSPECTION.equals(uri.toASCIIString())||body.length==0)throw new IllegalArgumentException("Invalid indexed inspection request");return;
        }
        if(method!=Method.GET||body.length!=0||!"www.googleapis.com".equals(uri.getRawAuthority()))throw new IllegalArgumentException("Invalid read request");
        String segment="(?:[A-Za-z0-9._~-]|%[0-9A-F]{2})+";
        String base="/webmasters/v3/sites/"+segment;
        String pattern=switch(e){case PROPERTY,PROPERTY_RECHECK->base;case SITEMAPS_LIST->base+"/sitemaps";case SITEMAP_GET->base+"/sitemaps/"+segment;default->throw new IllegalArgumentException("Invalid endpoint");};
        if(!uri.getRawPath().matches(pattern))throw new IllegalArgumentException("Invalid encoded API path");
    }
    private Request plan(Endpoint endpoint,String selectedUrl,int cap,Duration budget){
        String property=encode(binding.propertyId());URI uri;Method method=Method.GET;byte[] body=new byte[0];
        switch(endpoint){
            case PROPERTY,PROPERTY_RECHECK->{if(selectedUrl!=null)invalid();uri=URI.create(WEBMASTERS+property);}
            case SITEMAPS_LIST->{if(selectedUrl!=null||!binding.includeSitemapList())invalid();uri=URI.create(WEBMASTERS+property+"/sitemaps");}
            case SITEMAP_GET->{if(!binding.sitemapDetailUrls().contains(selectedUrl))fail(Reason.SCOPE_MISMATCH);uri=URI.create(WEBMASTERS+property+"/sitemaps/"+encode(selectedUrl));}
            case INSPECT->{
                if(!binding.inspectionUrls().contains(selectedUrl))fail(Reason.SCOPE_MISMATCH);uri=URI.create(INSPECTION);method=Method.POST;
                var object=JSON.createObjectNode();object.put("inspectionUrl",selectedUrl);object.put("siteUrl",binding.propertyId());object.put("languageCode","en-US");
                try{body=JSON.writeValueAsBytes(object);}catch(Exception e){invalid();}
            }
            default->throw new Failure(Reason.INVALID_RESPONSE);
        }
        return new Request(endpoint,method,uri,body,cap,budget);
    }
    public static String requestDigest(Request q){
        Objects.requireNonNull(q);return sha(q.method().name()+"\n"+q.uri().toASCIIString()+"\n"+sha(q.body()));
    }
    private record Parsed(JsonNode json,Set<String> invalidDecimalPaths){}
    private static Parsed parse(byte[] raw,Endpoint endpoint){
        if(raw.length==0)invalid();
        try{
            String source=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            if(source.startsWith("\uFEFF"))invalid();JsonNode n=JSON.readTree(source);if(n==null||!n.isObject()||n.has("error"))invalid();validateUnicode(n);
            Set<String> invalidPaths=new HashSet<>();
            // Jackson's tree normalizes integer -0. Inspect the original lexical token at its bounded source offset
            // only for recognized long-count fields. Unknown fields and deprecated contents.indexed are not interpreted.
            if(endpoint==Endpoint.SITEMAP_GET||endpoint==Endpoint.SITEMAPS_LIST)try(JsonParser parser=JSON.getFactory().createParser(source)){
                for(JsonToken token;(token=parser.nextToken())!=null;){
                    if(!token.isNumeric())continue;
                    String path=parser.getParsingContext().pathAsPointer().toString();
                    boolean countPath=endpoint==Endpoint.SITEMAP_GET?path.matches("/(?:errors|warnings|contents/[0-9]+/submitted)"):
                        path.matches("/sitemap/[0-9]+/(?:errors|warnings|contents/[0-9]+/submitted)");
                    if(!countPath)continue;
                    long start=parser.currentTokenLocation().getCharOffset();
                    if(start<0||start>=source.length())invalid();
                    int end=(int)start;while(end<source.length()&&"0123456789eE+.-".indexOf(source.charAt(end))>=0)end++;
                    String lexeme=source.substring((int)start,end);
                    if(token!=JsonToken.VALUE_NUMBER_INT||!lexeme.matches("0|[1-9][0-9]{0,18}"))invalidPaths.add(path);
                }
            }
            return new Parsed(n,Set.copyOf(invalidPaths));
        }catch(Failure e){throw e;}catch(Exception e){invalid();return null;}
    }
    private static void validateUnicode(JsonNode n){
        if(n.isTextual())validUnicode(n.textValue());
        else if(n.isArray())for(JsonNode x:n)validateUnicode(x);
        else if(n.isObject()){var fields=n.fields();while(fields.hasNext()){var field=fields.next();validUnicode(field.getKey());validateUnicode(field.getValue());}}
    }
    private static void validUnicode(String s){
        for(int i=0;i<s.length();i++)if(Character.isSurrogate(s.charAt(i))){
            if(!Character.isHighSurrogate(s.charAt(i))||i+1>=s.length()||!Character.isLowSurrogate(s.charAt(i+1)))invalid();i++;
        }
    }
    private static String decimal(JsonNode n,String key,Set<String> invalidPaths,String prefix){
        JsonNode v=n.get(key);if(v==null||v.isNull())return null;
        if(invalidPaths.contains(prefix+"/"+key))invalid();
        if(v.isTextual()){
            String raw=v.textValue();if(!raw.matches("0|[1-9][0-9]{0,18}"))invalid();
            try{return Long.toString(Long.parseLong(raw));}catch(NumberFormatException e){invalid();return null;}
        }
        if(!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<0)invalid();return Long.toString(v.longValue());
    }
    private static Instant timestamp(JsonNode n,String key,Instant receipt){
        String raw=optionalString(n,key);if(raw==null)return null;
        if(!raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-5][0-9](?:\\.[0-9]{1,9})?(?:Z|[+-][0-9]{2}:[0-9]{2})")||raw.startsWith("0000")||raw.endsWith("-00:00"))invalid();
        try{Instant at=OffsetDateTime.parse(raw).toInstant();if(at.isAfter(receipt))invalid();return at;}
        catch(Failure e){throw e;}catch(RuntimeException e){invalid();return null;}
    }
    private static JsonNode requiredObject(JsonNode n,String key){JsonNode v=n.get(key);if(v==null||!v.isObject())invalid();return v;}
    private static JsonNode optionalObject(JsonNode n,String key){JsonNode v=n.get(key);if(v==null||v.isNull())return null;if(!v.isObject())invalid();return v;}
    private static String string(JsonNode n){if(n==null||!n.isTextual()||n.textValue().length()>4096)invalid();return n.textValue();}
    private static String optionalString(JsonNode n,String key){JsonNode v=n.get(key);return v==null||v.isNull()?null:string(v);}
    private static String requiredString(JsonNode n,String key){String v=optionalString(n,key);if(v==null||v.isEmpty())invalid();return v;}
    private static String optionalHash(JsonNode n,String key){String v=optionalString(n,key);return v==null?null:sha(v);}
    private static Boolean optionalBool(JsonNode n,String key){JsonNode v=n.get(key);if(v==null||v.isNull())return null;if(!v.isBoolean())invalid();return v.booleanValue();}
    private static <E extends Enum<E>> EnumValue<E> enumValue(JsonNode n,String key,Class<E> type){
        String raw=optionalString(n,key);if(raw==null)return new EnumValue<>(null,null);
        for(E v:type.getEnumConstants())if(v.name().equals(raw))return new EnumValue<>(v,null);
        return new EnumValue<>(null,sha(raw));
    }
    private static List<String> inventory(List<String> supplied,int cap,String host,String property){
        if(supplied==null||supplied.size()>cap)throw new IllegalArgumentException("Invalid approved list");
        var sorted=new TreeSet<String>();
        for(String url:supplied){
            if(url==null||url.length()>4096||!url.equals(ScopeValidator.canonicalUrl(url,host))||!inProperty(property,url)||!sorted.add(url))
                throw new IllegalArgumentException("Expected distinct canonical URLs in exact property");
        }
        return List.copyOf(sorted);
    }
    private static PropertyType propertyType(String property,String host){
        if(property==null||property.length()>4096)throw new IllegalArgumentException("Invalid property");
        if(property.equals("sc-domain:"+host))return PropertyType.DOMAIN;
        if(!property.endsWith("/")||!property.equals(ScopeValidator.canonicalUrl(property,host)))throw new IllegalArgumentException("Expected exact canonical URL prefix");
        return PropertyType.URL_PREFIX;
    }
    private static boolean inProperty(String property,String raw){
        URI u=URI.create(raw);if(property.startsWith("sc-domain:"))return property.substring("sc-domain:".length()).equals(u.getHost());
        URI prefix=URI.create(property);return prefix.getHost().equals(u.getHost())&&prefix.getScheme().equals(u.getScheme())&&prefix.getPort()==u.getPort()&&u.getRawPath().startsWith(prefix.getRawPath());
    }
    private static URI absoluteHttp(String raw){
        if(raw==null||raw.isEmpty()||raw.length()>4096||raw.contains("\\")||raw.codePoints().anyMatch(c->Character.isISOControl(c)||Character.isWhitespace(c)))return null;
        try{
            URI u=URI.create(raw);if(u.isOpaque()||u.getScheme()==null||!Set.of("http","https").contains(u.getScheme().toLowerCase(Locale.ROOT))||u.getHost()==null||
                u.getRawUserInfo()!=null||u.getPort()==0||u.getPort()>65535||!u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))return null;
            return u;
        }catch(RuntimeException e){return null;}
    }
    private Boolean sameDomain(String raw){
        URI u=absoluteHttp(raw);if(u==null||!Set.of("http","https").contains(u.getScheme()))return null;
        String host=u.getHost();
        if(!host.matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+")||host.length()>253||host.matches("[0-9.]+"))return null;
        for(String label:host.split("\\.")){
            if(label.length()>63)return null;
            if(label.startsWith("xn--"))try{String unicode=java.net.IDN.toUnicode(label,java.net.IDN.USE_STD3_ASCII_RULES);
                if(unicode.equalsIgnoreCase(label)||!java.net.IDN.toASCII(unicode,java.net.IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT).equals(label))return null;
            }catch(RuntimeException malformed){return null;}
        }
        return binding.expectedDomain().equals(host);
    }
    private static void requireSitemapPath(String raw){if(absoluteHttp(raw)==null)invalid();}
    private static String inventoryDigest(List<String> urls){
        var records=new ArrayList<String>();records.add(REVISION+":inventory");records.add(Integer.toString(urls.size()));records.addAll(urls);return recordsDigest(records);
    }
    private static String selectionDigest(Binding b){
        var records=new ArrayList<String>();records.add(REVISION+":selection");records.add("inspect");records.add(Integer.toString(b.inspectionUrls().size()));records.addAll(b.inspectionUrls());
        records.add("list");records.add(Boolean.toString(b.includeSitemapList()));records.add("detail");records.add(Integer.toString(b.sitemapDetailUrls().size()));records.addAll(b.sitemapDetailUrls());return recordsDigest(records);
    }
    private static String recordsDigest(List<String> records){
        MessageDigest d=digest();for(String r:records){byte[] bytes=r.getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(bytes.length).array());d.update(bytes);}
        return HexFormat.of().formatHex(d.digest());
    }
    private static String encode(String raw){
        StringBuilder out=new StringBuilder();for(byte b:raw.getBytes(StandardCharsets.UTF_8)){int c=b&255;
            if(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='-'||c=='.'||c=='_'||c=='~')out.append((char)c);
            else out.append('%').append("0123456789ABCDEF".charAt(c>>>4)).append("0123456789ABCDEF".charAt(c&15));}
        return out.toString();
    }
    private static Instant micros(Instant at){return at.truncatedTo(ChronoUnit.MICROS);}
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}}
    public static String sha(String raw){return sha(raw.getBytes(StandardCharsets.UTF_8));}
    public static String sha(byte[] raw){return HexFormat.of().formatHex(digest().digest(raw));}
    private static void invalid(){fail(Reason.INVALID_RESPONSE);}private static void fail(Reason r){throw new Failure(r);}
}

