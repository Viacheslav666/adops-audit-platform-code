package ru.adops.app.connector.gsc;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Official Search Console API typed fixture adapter. No concrete OAuth provider, HTTP, inspection or sitemap mutations. */
public final class SearchConsoleConnector {
    public static final String VERSION="webmasters-v3",REVISION="gsc-analytics-v1",OAUTH_SCOPE="https://www.googleapis.com/auth/webmasters.readonly";
    public static final URI API=URI.create("https://www.googleapis.com");
    public static final ZoneId PACIFIC=ZoneId.of("America/Los_Angeles");
    public static final int MAX_DAYS=31,ROW_LIMIT=1000,MAX_BATCHES=3,MAX_BYTES=1_048_576,MAX_TOTAL_BYTES=4*MAX_BYTES,MAX_CALLS=5;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10),TOTAL_TIMEOUT=Duration.ofSeconds(50);
    private static final LocalDate AI_START=LocalDate.of(2026,5,18);
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(20).maxStringLength(8192).maxNameLength(256).maxNumberLength(64).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public enum PropertyKind{URL_PREFIX,DOMAIN}
    public enum Permission{SITE_OWNER,SITE_FULL_USER}
    public enum Endpoint{PROPERTY,QUERY,PROPERTY_RECHECK}
    public enum Method{GET,POST}
    public enum SearchType {WEB("web"),IMAGE("image"),VIDEO("video"),NEWS("news"),DISCOVER("discover"),GOOGLE_NEWS("googleNews"),WEB_MULTIMODAL("webMultimodal");
        private final String wire;SearchType(String w){wire=w;}public String wire(){return wire;}}
    public enum Scope{OVERALL("overall"),GENERATIVE_AI("generativeAi");private final String wire;Scope(String w){wire=w;}public String wire(){return wire;}}
    public enum Dimension{DATE,PAGE,QUERY,COUNTRY,DEVICE;String wire(){return name().toLowerCase(Locale.ROOT);}}
    public enum Device{DESKTOP,MOBILE,TABLET}
    public enum DataState{FINAL,ALL;String wire(){return name().toLowerCase(Locale.ROOT);}}
    public enum Aggregation{AUTO,BY_PAGE,BY_PROPERTY}
    public enum Coverage{NO_ROWS,TOP_ROWS_EXHAUSTED_COVERAGE_UNKNOWN,LOCAL_CAP_REACHED}
    public enum Freshness{FINALIZED_REQUESTED,PRELIMINARY_FROM_DATE,RECENT_DATA_COMPLETENESS_UNKNOWN}
    public enum Reason{SCOPE_MISMATCH,SOURCE_UNAVAILABLE,AUTH_DENIED,NOT_FOUND,RATE_LIMITED,REDIRECT_DENIED,HTTP_ERROR,BODY_LIMIT,INVALID_RESPONSE,DEADLINE_EXCEEDED,INCONSISTENT_PAGINATION,PROPERTY_CHANGED,INVALID_QUERY}
    public static final class Failure extends RuntimeException{private final Reason reason;public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}public Reason reason(){return reason;}}
    /** Trusted server binding (not a public request). Approved URLs are exact owner scope inventory; property identity frozen separately. */
    public record Binding(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,String sourceVersion,String siteProperty,String expectedDomain,Set<String> approvedPageUrls){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);identifier(credentialRef);
            if(!VERSION.equals(sourceVersion)||!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid binding");
            propertyKind(siteProperty,expectedDomain);if(approvedPageUrls==null||approvedPageUrls.size()>100)throw new IllegalArgumentException("Invalid approved URL set");
            approvedPageUrls=Set.copyOf(approvedPageUrls);
            for(String u:approvedPageUrls)if(!u.equals(ScopeValidator.canonicalUrl(u,expectedDomain))||u.length()>4096||!inProperty(siteProperty,u))throw new IllegalArgumentException("Invalid approved page");
        }
        public PropertyKind kind(){return propertyKind(siteProperty,expectedDomain);}
        @Override public String toString(){return "GscBinding[redacted]";}
    }
    public record Query(LocalDate startDate,LocalDate endDate,SearchType searchType,Scope scope,List<Dimension> dimensions,DataState dataState,String pageEquals,String countryEquals,Device deviceEquals){
        public Query{
            Objects.requireNonNull(startDate);Objects.requireNonNull(endDate);Objects.requireNonNull(searchType);Objects.requireNonNull(scope);Objects.requireNonNull(dataState);dimensions=List.copyOf(dimensions);
            if(endDate.isBefore(startDate)||ChronoUnit.DAYS.between(startDate,endDate)>=MAX_DAYS||dimensions.size()>4||new HashSet<>(dimensions).size()!=dimensions.size())throw new IllegalArgumentException("Invalid dates/dimensions");
            if(scope==Scope.GENERATIVE_AI&&(!(searchType==SearchType.WEB||searchType==SearchType.WEB_MULTIMODAL||searchType==SearchType.DISCOVER)||startDate.isBefore(AI_START)||dimensions.contains(Dimension.QUERY)))throw new IllegalArgumentException("Unsupported generative AI query");
            if((searchType==SearchType.DISCOVER||searchType==SearchType.GOOGLE_NEWS||searchType==SearchType.WEB_MULTIMODAL)&&dimensions.contains(Dimension.QUERY))throw new IllegalArgumentException("Unsupported query dimension");
            if(dimensions.contains(Dimension.QUERY)&&(dimensions.contains(Dimension.PAGE)||pageEquals!=null))throw new IllegalArgumentException("Combined page/query load excluded");
            if(dataState==DataState.ALL&&!dimensions.contains(Dimension.DATE))throw new IllegalArgumentException("Recent data requires date grouping");
            if(countryEquals!=null&&!countryEquals.matches("[A-Z]{3}"))throw new IllegalArgumentException("Expected 3-letter country");
        }
        @Override public String toString(){return "GscQuery[redacted]";}
        boolean positionAvailable(){return scope!=Scope.GENERATIVE_AI&&searchType!=SearchType.DISCOVER&&searchType!=SearchType.GOOGLE_NEWS;}
    }
    public record Request(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,Query query){
        public Request{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(runId);Objects.requireNonNull(query);}
    }
    /** Narrow call only. Request bytes generated from immutable binding/query, no user supplied method/header/body. */
    public record Call(UUID workspaceId,UUID projectId,UUID connectorId,String credentialRef,String requiredOAuthScope,Endpoint endpoint,Method method,URI uri,int ordinal,Integer startRow,byte[] requestBytes,Duration timeout,int maxBytes){
        public Call{requestBytes=requestBytes.clone();}
        @Override public byte[] requestBytes(){return requestBytes.clone();}
        @Override public String toString(){return "GscCall[redacted]";}
    }
    /** Trusted fixture seam only in this milestone. Real OAuth credential resolution and durable quota required before future dispatch. */
    @FunctionalInterface public interface ReadOnlyTransport{Reply call(Call request);}
    public record Reply(int status,String mediaType,String contentEncoding,byte[] body,Instant fetchedAt){
        public Reply{if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);body=body.clone();Objects.requireNonNull(fetchedAt);}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "GscReply[status="+status+"]";}
    }
    /** PAGE/QUERY values are SHA only; DATE/COUNTRY/DEVICE values are bounded typed representations. */
    public record Key(Dimension dimension,String value,String valueSha256){}
    public record Row(List<Key> keys,double clicks,double impressions,double ctr,Double position){
        public Row{keys=List.copyOf(keys);}
    }
    public record QueryReceipt(LocalDate startDate,LocalDate endDate,String timezone,SearchType searchType,Scope scope,List<Dimension> dimensions,DataState dataState,String pageEqualsSha256,String countryEquals,Device deviceEquals){
        public QueryReceipt{dimensions=List.copyOf(dimensions);}
    }
    public record SourceEvidence(Endpoint endpoint,Method method,int ordinal,Integer startRow,String requestSha256,String rawResponseSha256,int rawResponseBytes,Instant fetchedAt){}
    public record Receipt(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String sourceVersion,String revision,PropertyKind propertyKind,String sitePropertySha256,Permission permission,
                          QueryReceipt query,Aggregation aggregation,Coverage coverage,Freshness freshness,LocalDate firstIncompleteDate,int returnedRows,List<LocalDate> observedDates,List<Row> rows,List<SourceEvidence> sources){
        public Receipt{observedDates=List.copyOf(observedDates);rows=List.copyOf(rows);sources=List.copyOf(sources);}
        public boolean authorizesMetricPass(){return false;}public boolean populationCoverageKnown(){return false;}
    }
    private final Binding binding;private final ReadOnlyTransport transport;private final Clock clock;
    public SearchConsoleConnector(Binding binding,ReadOnlyTransport transport,Clock clock){this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.clock=Objects.requireNonNull(clock);}
    public Receipt importExisting(Request request){
        Objects.requireNonNull(request);if(!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||!binding.connectorId().equals(request.connectorId()))fail(Reason.SCOPE_MISMATCH);
        Query q=request.query();validate(q);var session=new Session(request);Permission permission=property(session.read(Endpoint.PROPERTY,null));
        List<Row> rows=new ArrayList<>();Set<List<Key>> unique=new HashSet<>();SortedSet<LocalDate> dates=new TreeSet<>();Aggregation aggregation=null;LocalDate incomplete=null;boolean metadataSeen=false;Coverage coverage=Coverage.LOCAL_CAP_REACHED;
        for(int batch=0;batch<MAX_BATCHES;batch++){
            var n=session.read(Endpoint.QUERY,batch*ROW_LIMIT);
            var found=n.get("rows");if(found==null)found=JSON.createArrayNode();if(!found.isArray()||found.size()>ROW_LIMIT)invalid();
            var a=aggregation(n,found.size(),q);if(aggregation!=null&&a!=null&&aggregation!=a)fail(Reason.INCONSISTENT_PAGINATION);if(a!=null)aggregation=a;
            LocalDate current=metadata(n,q);if(metadataSeen&&!Objects.equals(incomplete,current))fail(Reason.INCONSISTENT_PAGINATION);incomplete=current;metadataSeen=true;
            for(var item:found){var row=row(item,q,dates);if(!unique.add(row.keys()))fail(Reason.INCONSISTENT_PAGINATION);rows.add(row);}
            if(found.size()<ROW_LIMIT){coverage=rows.isEmpty()?Coverage.NO_ROWS:Coverage.TOP_ROWS_EXHAUSTED_COVERAGE_UNKNOWN;break;}
        }
        if(permission!=property(session.read(Endpoint.PROPERTY_RECHECK,null)))fail(Reason.PROPERTY_CHANGED);
        Freshness freshness=q.dataState()==DataState.FINAL?Freshness.FINALIZED_REQUESTED:incomplete!=null?Freshness.PRELIMINARY_FROM_DATE:Freshness.RECENT_DATA_COMPLETENESS_UNKNOWN;
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,REVISION,binding.kind(),sha(binding.siteProperty()),permission,
            new QueryReceipt(q.startDate(),q.endDate(),PACIFIC.getId(),q.searchType(),q.scope(),q.dimensions(),q.dataState(),q.pageEquals()==null?null:sha(q.pageEquals()),q.countryEquals(),q.deviceEquals()),aggregation,coverage,freshness,incomplete,rows.size(),List.copyOf(dates),rows,session.sources);
    }
    private void validate(Query q){
        LocalDate today=LocalDate.now(clock.withZone(PACIFIC));if(q.endDate().isAfter(today)||q.startDate().isBefore(today.minusMonths(16)))fail(Reason.INVALID_QUERY);
        if(q.pageEquals()!=null&&!binding.approvedPageUrls().contains(q.pageEquals()))fail(Reason.SCOPE_MISMATCH);
        // Domain property can include subdomains/protocol variants not approved in AdOps. Exact page only in this version.
        if(binding.kind()==PropertyKind.DOMAIN&&q.pageEquals()==null)fail(Reason.SCOPE_MISMATCH);
    }
    private Permission property(JsonNode n){
        if(!binding.siteProperty().equals(text(n,"siteUrl",4096))||n.hasNonNull("platformProperty"))fail(Reason.SCOPE_MISMATCH);
        return switch(text(n,"permissionLevel",32)){case "siteOwner"->Permission.SITE_OWNER;case "siteFullUser"->Permission.SITE_FULL_USER;default->throw new Failure(Reason.AUTH_DENIED);};
    }
    private static Aggregation aggregation(JsonNode n,int size,Query q){
        var a=n.get("responseAggregationType");if(a==null){if(size==0)return null;invalid();}
        var agg=switch(asText(a,16)){case "auto"->Aggregation.AUTO;case "byPage"->Aggregation.BY_PAGE;case "byProperty"->Aggregation.BY_PROPERTY;default->throw new Failure(Reason.INVALID_RESPONSE);};
        if(agg==Aggregation.BY_PROPERTY&&(q.pageEquals()!=null||q.dimensions().contains(Dimension.PAGE)||q.searchType()==SearchType.DISCOVER||q.searchType()==SearchType.GOOGLE_NEWS))invalid();return agg;
    }
    private static LocalDate metadata(JsonNode n,Query q){
        var m=n.get("metadata");if(m==null||m.isNull())return null;if(!m.isObject()||m.has("first_incomplete_hour"))invalid();
        var d=m.get("first_incomplete_date");if(d==null)return null;if(q.dataState()!=DataState.ALL||!q.dimensions().contains(Dimension.DATE))invalid();
        LocalDate first=parseDate(asText(d,10));if(first.isBefore(q.startDate())||first.isAfter(q.endDate()))invalid();return first;
    }
    private Row row(JsonNode n,Query q,Set<LocalDate> dates){
        if(!n.isObject())invalid();var keys=n.get("keys");if(keys==null&&q.dimensions().isEmpty())keys=JSON.createArrayNode();if(keys==null||!keys.isArray()||keys.size()!=q.dimensions().size())invalid();
        var norm=new ArrayList<Key>();for(int i=0;i<keys.size();i++){String v=asText(keys.get(i),8192);Dimension d=q.dimensions().get(i);String val=null,digest=null;
            switch(d){
                case DATE->{LocalDate date=parseDate(v);if(date.isBefore(q.startDate())||date.isAfter(q.endDate()))invalid();dates.add(date);val=date.toString();}
                case COUNTRY->{if(!v.matches("[A-Za-z]{3}"))invalid();val=v.toUpperCase(Locale.ROOT);if(q.countryEquals()!=null&&!q.countryEquals().equals(val))invalid();}
                case DEVICE->{try{val=Device.valueOf(v.toUpperCase(Locale.ROOT)).name();}catch(RuntimeException e){invalid();}if(q.deviceEquals()!=null&&!q.deviceEquals().name().equals(val))invalid();}
                case PAGE->{if(!inProperty(binding.siteProperty(),v)||q.pageEquals()!=null&&!q.pageEquals().equals(v))fail(Reason.SCOPE_MISMATCH);digest=sha(v);}
                case QUERY->{if(v.isBlank())invalid();digest=sha(v);}
            }
            norm.add(new Key(d,val,digest));
        }
        double clicks=number(n,"clicks"),impressions=number(n,"impressions"),ctr=number(n,"ctr");if(clicks>impressions||ctr>1||clicks>9_007_199_254_740_991L||impressions>9_007_199_254_740_991L)invalid();
        Double position=null;if(q.positionAvailable()){position=number(n,"position");if(impressions>0&&position<1)invalid();}else if(n.hasNonNull("position"))invalid();
        return new Row(norm,clicks,impressions,ctr,position);
    }
    public static URI exactUri(Binding b,Endpoint endpoint){
        return URI.create(API.toASCIIString()+"/webmasters/v3/sites/"+encodeSegment(b.siteProperty())+(endpoint==Endpoint.QUERY?"/searchAnalytics/query":""));
    }
    public static byte[] canonicalRequest(Query q,int startRow){
        if(startRow<0||startRow%ROW_LIMIT!=0||startRow>=MAX_BATCHES*ROW_LIMIT)throw new IllegalArgumentException("Invalid offset");
        Map<String,Object> obj=new LinkedHashMap<>();
        obj.put("startDate",q.startDate().toString());obj.put("endDate",q.endDate().toString());obj.put("dimensions",q.dimensions().stream().map(Dimension::wire).toList());
        obj.put("type",q.searchType().wire());obj.put("scope",q.scope().wire());obj.put("dataState",q.dataState().wire());
        List<Map<String,String>> filters=new ArrayList<>();if(q.pageEquals()!=null)filters.add(filter("page",q.pageEquals()));if(q.countryEquals()!=null)filters.add(filter("country",q.countryEquals()));if(q.deviceEquals()!=null)filters.add(filter("device",q.deviceEquals().name()));
        if(!filters.isEmpty()){Map<String,Object> group=new LinkedHashMap<>();group.put("groupType","and");group.put("filters",filters);obj.put("dimensionFilterGroups",List.of(group));}
        obj.put("aggregationType","auto");obj.put("rowLimit",ROW_LIMIT);obj.put("startRow",startRow);
        try{return JSON.writeValueAsBytes(obj);}catch(Exception e){throw new IllegalStateException("Serialization unavailable");}
    }
    private static Map<String,String> filter(String dimension,String expression){var result=new LinkedHashMap<String,String>();result.put("dimension",dimension);result.put("operator","equals");result.put("expression",expression);return result;}
    private final class Session{
        final Request request;final long started=System.nanoTime();int bytes,ordinal;final List<SourceEvidence> sources=new ArrayList<>();Session(Request r){request=r;}
        JsonNode read(Endpoint endpoint,Integer offset){
            long left=TOTAL_TIMEOUT.toNanos()-(System.nanoTime()-started);if(left<=0)fail(Reason.DEADLINE_EXCEEDED);int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<1)fail(Reason.BODY_LIMIT);
            if(++ordinal>MAX_CALLS)fail(Reason.BODY_LIMIT);Duration timeout=Duration.ofNanos(Math.min(left,READ_TIMEOUT.toNanos()));URI uri=exactUri(binding,endpoint);Method method=endpoint==Endpoint.QUERY?Method.POST:Method.GET;byte[] body=endpoint==Endpoint.QUERY?canonicalRequest(request.query(),offset):new byte[0];
            long before=System.nanoTime();Instant began=clock.instant();Reply reply;
            try{reply=transport.call(new Call(binding.workspaceId(),binding.projectId(),binding.connectorId(),binding.credentialRef(),OAUTH_SCOPE,endpoint,method,uri,ordinal,offset,body,timeout,cap));}catch(Failure e){throw e;}catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
            if(System.nanoTime()-before>=timeout.toNanos()||System.nanoTime()-started>=TOTAL_TIMEOUT.toNanos())fail(Reason.DEADLINE_EXCEEDED);if(reply==null)fail(Reason.SOURCE_UNAVAILABLE);
            switch(reply.status()){case 200->{}case 401,403->fail(Reason.AUTH_DENIED);case 404->fail(Reason.NOT_FOUND);case 429->fail(Reason.RATE_LIMITED);default->fail(reply.status()>=300&&reply.status()<400?Reason.REDIRECT_DENIED:Reason.HTTP_ERROR);}
            if(reply.mediaType()==null||!reply.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||reply.contentEncoding()!=null&&!reply.contentEncoding().equalsIgnoreCase("identity"))invalid();
            byte[] raw=reply.body();if(raw.length>cap)fail(Reason.BODY_LIMIT);bytes+=raw.length;if(reply.fetchedAt().isBefore(began)||reply.fetchedAt().isAfter(clock.instant()))invalid();
            try{var n=JSON.readTree(raw);if(n==null||!n.isObject()||n.has("error"))invalid();sources.add(new SourceEvidence(endpoint,method,ordinal,offset,requestSha(method,uri,body),sha(raw),raw.length,reply.fetchedAt()));return n;}catch(Failure e){throw e;}catch(Exception e){invalid();return null;}
        }
    }
    public static String requestSha(Method method,URI uri,byte[] body){return sha(method.name()+" "+uri.toASCIIString()+"\n"+sha(body));}
    private static PropertyKind propertyKind(String site,String host){
        if(site==null||site.length()>4096)throw new IllegalArgumentException("Invalid property");
        if(site.equals("sc-domain:"+host))return PropertyKind.DOMAIN;
        if(!site.endsWith("/")||!site.equals(ScopeValidator.canonicalUrl(site,host)))throw new IllegalArgumentException("Exact canonical URL prefix required");
        return PropertyKind.URL_PREFIX;
    }
    private static boolean inProperty(String property,String url){
        try{URI u=URI.create(url);if(u.getRawUserInfo()!=null||u.getHost()==null||u.getRawFragment()!=null||!("https".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==443)||"http".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==80)))return false;
            if(property.startsWith("sc-domain:"))return property.substring(10).equals(u.getHost());URI p=URI.create(property);
            return p.getHost().equals(u.getHost())&&p.getScheme().equals(u.getScheme())&&p.getPort()==u.getPort()&&u.getRawPath()!=null&&u.getRawPath().startsWith(p.getRawPath())&&u.normalize().getRawPath().equals(u.getRawPath());
        }catch(RuntimeException e){return false;}
    }
    private static String encodeSegment(String value){StringBuilder b=new StringBuilder();for(byte x:value.getBytes(StandardCharsets.UTF_8)){int c=x&255;if(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='-'||c=='.'||c=='_'||c=='~')b.append((char)c);else b.append('%').append("0123456789ABCDEF".charAt(c>>>4)).append("0123456789ABCDEF".charAt(c&15));}return b.toString();}
    private static LocalDate parseDate(String v){try{if(!v.matches("\\d{4}-\\d{2}-\\d{2}"))invalid();return LocalDate.parse(v);}catch(RuntimeException e){invalid();return null;}}
    private static double number(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isNumber()||!Double.isFinite(v.doubleValue())||v.doubleValue()<0)invalid();return v.doubleValue();}
    private static String text(JsonNode n,String k,int max){var v=n.get(k);if(v==null)invalid();return asText(v,max);}
    private static String asText(JsonNode v,int max){if(v==null||!v.isTextual()||v.textValue().length()>max)invalid();return v.textValue();}
    private static String sha(String v){return sha(v.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void identifier(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid credential reference");}
    private static void fail(Reason r){throw new Failure(r);}private static void invalid(){fail(Reason.INVALID_RESPONSE);}
}
