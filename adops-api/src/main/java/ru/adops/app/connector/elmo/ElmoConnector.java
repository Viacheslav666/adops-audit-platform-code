package ru.adops.app.connector.elmo;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import ru.adops.domain.scope.ScopeValidator;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/** Version-pinned stored run only. Does not generate answers or request model providers. */
public final class ElmoConnector {
    public static final String VERSION="v0.8.2",REVISION="elmo-run-v2-relative-sha";
    public static final int MAX_BYTES=1_048_576,MAX_TOTAL_BYTES=4*MAX_BYTES,MAX_CITATIONS=1000,MAX_QUERIES=500,MAX_COMPETITORS=500;
    public static final Duration READ_TIMEOUT=Duration.ofSeconds(10),TOTAL_TIMEOUT=Duration.ofSeconds(40);
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(24).maxStringLength(524288).maxNameLength(4096).maxNumberLength(32).maxDocumentLength(MAX_BYTES).maxTokenCount(100_000).build()).enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public enum Endpoint{ME,BRAND,RUN,BRAND_RECHECK}
    public enum Reason{SCOPE_MISMATCH,SOURCE_UNAVAILABLE,AUTH_DENIED,NOT_FOUND,RATE_LIMITED,REDIRECT_DENIED,HTTP_ERROR,BODY_LIMIT,INVALID_RESPONSE,DEADLINE_EXCEEDED,BRAND_CHANGED}
    public record Binding(UUID workspaceId,UUID projectId,UUID connectorId,URI origin,String credentialRef,String sourceVersion,
                          String providerOrganizationId,String providerBrandId,UUID providerPromptId,String expectedDomain){
        public Binding{
            Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(providerPromptId);validateOrigin(origin);identifier(credentialRef);identifier(providerOrganizationId);identifier(providerBrandId);
            if(!VERSION.equals(sourceVersion)||!ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain))throw new IllegalArgumentException("Invalid binding");
        }
        @Override public String toString(){return "ElmoBinding[redacted]";}
    }
    public record Request(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,UUID providerRunId){
        public Request{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(connectorId);Objects.requireNonNull(runId);Objects.requireNonNull(providerRunId);}
    }
    public record Get(UUID workspaceId,UUID projectId,UUID connectorId,URI uri,String credentialRef,Endpoint endpoint,Duration timeout,int maxBytes){
        @Override public String toString(){return "ElmoGet[redacted]";}
    }
    @FunctionalInterface public interface ReadOnlyTransport{Reply get(Get request);}
    public record Reply(int status,String mediaType,String contentEncoding,byte[] body,Instant fetchedAt){
        public Reply{if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);body=body.clone();Objects.requireNonNull(fetchedAt);}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "ElmoReply[status="+status+"]";}
    }
    public static final class Failure extends RuntimeException{private final Reason reason;public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}public Reason reason(){return reason;}}
    public enum Sentiment{POSITIVE,NEUTRAL,NEGATIVE,MIXED}
    public enum AnswerState{TEXT_RETAINED,NO_EXTRACTED_TEXT}
    public enum JudgeState{RETAINED_EXPERIMENTAL,UNAVAILABLE_LEGACY}
    public record Assessment(boolean mentioned,double probability,Sentiment sentiment,Integer position,Integer mentionCount){}
    public record CompetitorAssessment(String nameSha256,Assessment assessment){}
    public record Citation(String urlSha256,String domainSha256,boolean sameDomain,int citationIndex,boolean titlePresent){}
    public record SourceEvidence(Endpoint endpoint,String requestSha256,String rawResponseSha256,int rawResponseBytes,Instant fetchedAt){}
    public record Observation(UUID providerRunId,Instant observedAt,long ageSeconds,String model,String modelSha256,String provider,String providerSha256,boolean webSearchEnabled,String country,
                              boolean brandMentioned,List<String> competitorsMentionedSha256,JudgeState judgeState,Assessment brandAssessment,List<CompetitorAssessment> competitorAssessments,
                              AnswerState answerState,String answerSha256,Integer answerChars,List<String> webQueriesSha256,List<Citation> citations){
        public Observation{competitorsMentionedSha256=List.copyOf(competitorsMentionedSha256);competitorAssessments=List.copyOf(competitorAssessments);webQueriesSha256=List.copyOf(webQueriesSha256);citations=List.copyOf(citations);}
        public boolean sampleCoverageKnown(){return false;}public boolean historicalBrandDomainVerified(){return false;}public String language(){return null;}
    }
    public record Receipt(UUID workspaceId,UUID projectId,UUID connectorId,UUID runId,String sourceVersion,String revision,String providerOrganizationId,String providerBrandId,UUID providerPromptId,Observation observation,List<SourceEvidence> sources){
        public Receipt{sources=List.copyOf(sources);} public boolean authorizesMetricPass(){return false;}
    }
    record Brand(Instant createdAt,Instant updatedAt,List<String> domainHashes){}
    private final Binding binding;private final ReadOnlyTransport transport;private final Clock clock;
    public ElmoConnector(Binding binding,ReadOnlyTransport transport,Clock clock){this.binding=Objects.requireNonNull(binding);this.transport=Objects.requireNonNull(transport);this.clock=Objects.requireNonNull(clock);}
    public Receipt importExisting(Request request){
        Objects.requireNonNull(request);if(!binding.workspaceId().equals(request.workspaceId())||!binding.projectId().equals(request.projectId())||!binding.connectorId().equals(request.connectorId()))fail(Reason.SCOPE_MISMATCH);
        var session=new Session(request);identity(session.read(Endpoint.ME));Brand first=brand(session.read(Endpoint.BRAND));var observed=observation(session.read(Endpoint.RUN),request,session.sources.getLast().fetchedAt());
        if(!first.equals(brand(session.read(Endpoint.BRAND_RECHECK))))fail(Reason.BRAND_CHANGED);
        return new Receipt(binding.workspaceId(),binding.projectId(),binding.connectorId(),request.runId(),VERSION,REVISION,binding.providerOrganizationId(),binding.providerBrandId(),binding.providerPromptId(),observed,session.sources);
    }
    public static URI exactUri(Binding b,UUID runId,Endpoint endpoint){
        return b.origin().resolve(switch(endpoint){case ME->"/api/v1/me";case BRAND,BRAND_RECHECK->"/api/v1/brands/"+b.providerBrandId();case RUN->"/api/v1/prompts/"+b.providerPromptId()+"/runs/"+Objects.requireNonNull(runId);});
    }
    void identity(JsonNode n){
        if(!"organization".equals(text(n,"keyType",32))||!binding.providerOrganizationId().equals(nullableText(n,"organizationId",128)))fail(Reason.AUTH_DENIED);
        var scopes=array(n,"scopes",2);if(scopes.size()!=1||!"read".equals(asText(scopes.get(0),16)))fail(Reason.AUTH_DENIED);
        var ids=field(n,"brandIds");if(!ids.isNull()){
            if(!ids.isArray()||ids.size()>1000)invalid();boolean found=false;Set<String> seen=new HashSet<>();
            for(var id:ids){String v=asText(id,128);if(!seen.add(v))invalid();if(binding.providerBrandId().equals(v))found=true;}
            if(!found)fail(Reason.AUTH_DENIED);
        }
        String expiry=nullableText(n,"expiresAt",64);if(expiry!=null){try{if(!Instant.parse(expiry).isAfter(clock.instant()))fail(Reason.AUTH_DENIED);}catch(Failure e){throw e;}catch(RuntimeException e){invalid();}}
    }
    Brand brand(JsonNode n){
        if(!binding.providerBrandId().equals(text(n,"id",128))||!binding.providerOrganizationId().equals(text(n,"organizationId",128)))fail(Reason.SCOPE_MISMATCH);
        List<String> domains=new ArrayList<>();var all=array(n,"domains",100);if(all.isEmpty()||!binding.expectedDomain().equals(asText(all.get(0),253)))fail(Reason.SCOPE_MISMATCH);
        Set<String> unique=new HashSet<>();for(var d:all){String domain=asText(d,253);if(!unique.add(domain))invalid();domains.add(sha(domain));}
        Instant created=time(n,"createdAt"),updated=time(n,"updatedAt");if(updated.isBefore(created)||updated.isAfter(clock.instant()))invalid();
        return new Brand(created,updated,List.copyOf(domains));
    }
    Observation observation(JsonNode n,Request request,Instant fetched){
        if(!request.providerRunId().toString().equals(text(n,"id",36))||!binding.providerPromptId().toString().equals(text(n,"promptId",36))||!binding.providerBrandId().equals(text(n,"brandId",128)))fail(Reason.SCOPE_MISMATCH);
        Instant observed=time(n,"createdAt");if(observed.isAfter(fetched))invalid();
        String model=text(n,"model",256),provider=nullableText(n,"provider",256),country=nullableText(n,"country",16);if(country!=null&&!country.matches("[A-Z]{2}"))invalid();
        String answer=nullableText(object(n,"answer"),"text",524288);boolean brandMentioned=bool(n,"brandMentioned");
        List<String> competitors=hashes(array(n,"competitorsMentioned",MAX_COMPETITORS),4096),queries=hashes(array(n,"webQueries",MAX_QUERIES),16384);
        var assessments=field(n,"assessments");Assessment brandAssessment=null;List<CompetitorAssessment> competitorAssessments=new ArrayList<>();
        if(!assessments.isNull()){
            if(!assessments.isObject())invalid();var a=field(assessments,"brand");if(!a.isNull())brandAssessment=assessment(a);
            var cm=object(assessments,"competitors");if(cm.size()>MAX_COMPETITORS)invalid();
            cm.fields().forEachRemaining(e->{if(e.getKey().isBlank()||e.getKey().length()>4096)invalid();competitorAssessments.add(new CompetitorAssessment(sha(e.getKey()),assessment(e.getValue())));});
            competitorAssessments.sort(Comparator.comparing(CompetitorAssessment::nameSha256));
        }
        int count=count(n,"citationCount",MAX_CITATIONS);var rows=array(n,"citations",MAX_CITATIONS);if(rows.size()!=count)invalid();
        List<Citation> citations=new ArrayList<>();int prior=-1;
        for(var row:rows){String url=text(row,"url",16384),domain=text(row,"domain",4096);int index=count(row,"citationIndex",1_000_000);if(index<prior)invalid();prior=index;
            String title=nullableText(row,"title",16384);citations.add(new Citation(sha(url),sha(domain),sameDomain(url),index,title!=null&&!title.isBlank()));}
        return new Observation(request.providerRunId(),observed,Duration.between(observed,fetched).getSeconds(),knownModel(model),sha(model),knownProvider(provider),provider==null?null:sha(provider),bool(n,"webSearchEnabled"),country,brandMentioned,competitors,assessments.isNull()?JudgeState.UNAVAILABLE_LEGACY:JudgeState.RETAINED_EXPERIMENTAL,brandAssessment,competitorAssessments,
            answer==null?AnswerState.NO_EXTRACTED_TEXT:AnswerState.TEXT_RETAINED,answer==null?null:sha(answer),answer==null?null:answer.length(),queries,citations);
    }
    private static Assessment assessment(JsonNode n){
        var probability=field(n,"probability");if(!probability.isNumber()||probability.doubleValue()<0||probability.doubleValue()>1||!Double.isFinite(probability.doubleValue()))invalid();
        String sentiment=nullableText(n,"sentiment",16);Sentiment s=null;if(sentiment!=null)try{s=Sentiment.valueOf(sentiment.toUpperCase(Locale.ROOT));}catch(Exception e){invalid();}
        // Reason free text and experimental probability distribution intentionally not retained.
        nullableText(n,"reason",4096);var probabilities=field(n,"sentimentProbabilities");if(!probabilities.isNull()&&!probabilities.isObject())invalid();
        return new Assessment(bool(n,"mentioned"),probability.doubleValue(),s,positiveNullable(n,"position"),positiveNullable(n,"mentionCount"));
    }
    private boolean sameDomain(String url){try{URI u=URI.create(url);return binding.expectedDomain().equalsIgnoreCase(u.getHost())&&u.getRawUserInfo()==null&&("https".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==443)||"http".equals(u.getScheme())&&(u.getPort()==-1||u.getPort()==80));}catch(RuntimeException e){return false;}}
    private final class Session{
        final Request request;final long started=System.nanoTime();int bytes;final List<SourceEvidence> sources=new ArrayList<>();
        Session(Request request){this.request=request;}
        JsonNode read(Endpoint endpoint){
            long left=TOTAL_TIMEOUT.toNanos()-(System.nanoTime()-started);if(left<=0)fail(Reason.DEADLINE_EXCEEDED);
            int cap=Math.min(MAX_BYTES,MAX_TOTAL_BYTES-bytes);if(cap<1)fail(Reason.BODY_LIMIT);Duration timeout=Duration.ofNanos(Math.min(left,READ_TIMEOUT.toNanos()));
            URI uri=exactUri(binding,request.providerRunId(),endpoint);long before=System.nanoTime();Instant began=clock.instant();Reply reply;
            try{reply=transport.get(new Get(binding.workspaceId(),binding.projectId(),binding.connectorId(),uri,binding.credentialRef(),endpoint,timeout,cap));}catch(Failure e){throw e;}catch(RuntimeException e){throw new Failure(Reason.SOURCE_UNAVAILABLE);}
            if(System.nanoTime()-before>=timeout.toNanos()||System.nanoTime()-started>=TOTAL_TIMEOUT.toNanos())fail(Reason.DEADLINE_EXCEEDED);if(reply==null)fail(Reason.SOURCE_UNAVAILABLE);
            switch(reply.status()){case 200->{}case 401,403->fail(Reason.AUTH_DENIED);case 404->fail(Reason.NOT_FOUND);case 429->fail(Reason.RATE_LIMITED);default->fail(reply.status()>=300&&reply.status()<400?Reason.REDIRECT_DENIED:Reason.HTTP_ERROR);}
            if(reply.mediaType()==null||!reply.mediaType().matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?")||reply.contentEncoding()!=null&&!reply.contentEncoding().equalsIgnoreCase("identity"))invalid();
            byte[] raw=reply.body();if(raw.length>cap)fail(Reason.BODY_LIMIT);bytes+=raw.length;if(reply.fetchedAt().isBefore(began)||reply.fetchedAt().isAfter(clock.instant()))invalid();
            try{var n=JSON.readTree(raw);if(n==null||!n.isObject())invalid();sources.add(new SourceEvidence(endpoint,requestSha256(uri),sha(raw),raw.length,reply.fetchedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS)));return n;}catch(Failure e){throw e;}catch(Exception e){invalid();return null;}
        }
    }
    private static final Set<String> MODELS=Set.of("chatgpt","claude","google-ai-mode","google-ai-overview","gemini","copilot","bing-ai-mode","perplexity","grok","mistral","deepseek","kimi","qwen","glm","meta");
    private static final Set<String> PROVIDERS=Set.of("searchapi","olostep","brightdata","oxylabs","cloro","openai-api","anthropic-api","mistral-api","gemini-api","zai-api","dataforseo","openrouter","stub");
    private static String knownModel(String value){return value!=null&&MODELS.contains(value)?value:null;}
    private static String knownProvider(String value){return value!=null&&PROVIDERS.contains(value)?value:null;}
    private static List<String> hashes(JsonNode array,int cap){var out=new ArrayList<String>();for(var v:array)out.add(sha(asText(v,cap)));return out;}
    private static JsonNode field(JsonNode n,String k){if(n==null||!n.isObject()||!n.has(k))invalid();return n.get(k);}
    private static JsonNode object(JsonNode n,String k){var v=field(n,k);if(!v.isObject())invalid();return v;}
    private static JsonNode array(JsonNode n,String k,int cap){var v=field(n,k);if(!v.isArray()||v.size()>cap)invalid();return v;}
    private static String asText(JsonNode v,int cap){if(!v.isTextual()||v.textValue().length()>cap)invalid();return v.textValue();}
    private static String text(JsonNode n,String k,int cap){String t=asText(field(n,k),cap);if(t.isBlank())invalid();return t;}
    private static String nullableText(JsonNode n,String k,int cap){var v=field(n,k);return v.isNull()?null:asText(v,cap);}
    private static boolean bool(JsonNode n,String k){var v=field(n,k);if(!v.isBoolean())invalid();return v.booleanValue();}
    private static int count(JsonNode n,String k,int cap){var v=field(n,k);if(!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<0||v.intValue()>cap)invalid();return v.intValue();}
    private static Integer positiveNullable(JsonNode n,String k){var v=field(n,k);if(v.isNull())return null;int i=count(n,k,Integer.MAX_VALUE);if(i==0)invalid();return i;}
    private static Instant time(JsonNode n,String k){try{return Instant.parse(text(n,k,64));}catch(RuntimeException e){invalid();return null;}}
    public static String requestSha256(URI uri){if(uri==null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)throw new IllegalArgumentException("Invalid route");return sha("GET "+uri.getRawPath());}
    private static String sha(String v){return sha(v.getBytes(StandardCharsets.UTF_8));}
    private static String sha(byte[] v){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void identifier(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid identifier");}
    private static void validateOrigin(URI u){if(u==null||!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||!("".equals(u.getRawPath())||"/".equals(u.getRawPath()))||u.getHost()==null||u.getHost().length()>253||!u.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")||u.getPort()==0||u.getPort()>65535||!u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))throw new IllegalArgumentException("Invalid origin");}
    private static void invalid(){fail(Reason.INVALID_RESPONSE);}
    private static void fail(Reason r){throw new Failure(r);}
}
