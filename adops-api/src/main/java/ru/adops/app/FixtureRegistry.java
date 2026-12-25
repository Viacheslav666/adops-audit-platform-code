package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.PlanOnlyModels.*;

/** Single server-owned immutable synthetic manifest. No user paths, URLs or content accepted. */
@Component
final class FixtureRegistry {
    private static final String RESOURCE="/fixtures/synthetic-mixed-v1.json";
    private static final String EXPECTED="8540a85ee39792b436934c528780eefca6b193db109cfcdde47e1679c6ada4c6";
    private final boolean enabled;
    private final Set<UUID> workspaces;
    private final JsonNode manifest;
    private final Fixture descriptor;
    private final List<String> rules;
    /** Independent, pinned representation of the embedded JSON input, not application JSON settings. */
    private static final ObjectMapper CASE_JSON=JsonMapper.builder().disable(SerializationFeature.INDENT_OUTPUT).build();
    static final String NORMALIZER_REVISION="fixture-case-json-v1";
    @Autowired FixtureRegistry(ObjectMapper json,Environment env){
        this(json,devEnabled(env),workspaceIds(env.getProperty("ADOPS_FIXTURE_WORKSPACE_IDS","")));
    }
    FixtureRegistry(ObjectMapper json,boolean enabled,Set<UUID> workspaces){
        this.enabled=enabled;this.workspaces=Set.copyOf(workspaces);Objects.requireNonNull(json);
        try(var in=FixtureRegistry.class.getResourceAsStream(RESOURCE)){
            if(in==null)throw new IllegalStateException("Fixture manifest absent");
            byte[] bytes=in.readNBytes(65537);
            if(bytes.length>65536||!EXPECTED.equals(sha(bytes)))throw new IllegalStateException("Fixture manifest digest invalid");
            manifest=CASE_JSON.readTree(bytes);
            descriptor=new Fixture(text(manifest,"id"),text(manifest,"revision"),EXPECTED,text(manifest,"label"));
            var ids=new ArrayList<String>();manifest.get("cases").fieldNames().forEachRemaining(ids::add);
            if(!ids.equals(List.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28")))throw new IllegalStateException("Unexpected fixture cases");
            if(!ru.adops.domain.http.FixtureHttpEvaluator.REVISION.equals(text(manifest,"httpEvaluatorRevision"))||
               !ru.adops.domain.indexing.IndexingEvidence.REVISION.equals(text(manifest,"indexingEvaluatorRevision")))
                throw new IllegalStateException("Fixture evaluator mismatch");
            rules=List.copyOf(ids);
        }catch(Exception e){throw new IllegalStateException("Fixture manifest initialization failed",e);}
    }
    private static boolean devEnabled(Environment env){
        boolean on=env.getProperty("ADOPS_FIXTURE_ENABLED",Boolean.class,false);
        if(on&&(env.getActiveProfiles().length==0||Arrays.stream(env.getActiveProfiles()).anyMatch(p->!p.equals("dev")&&!p.equals("test"))))
            throw new IllegalStateException("Fixture mode is dev/test only");
        return on;
    }
    private static Set<UUID> workspaceIds(String raw){
        if(raw.isBlank())return Set.of();
        var out=new HashSet<UUID>();for(String id:raw.split(",",-1)){
            String s=id.strip();UUID u=UUID.fromString(s);
            if(!u.toString().equalsIgnoreCase(s)||!out.add(u))throw new IllegalArgumentException("Invalid fixture workspace allowlist");
        }return Set.copyOf(out);
    }
    boolean enabled(UUID ws){return enabled&&workspaces.contains(ws);}
    Items<FixtureSummary> list(UUID ws,boolean owner){
        return new Items<>(owner&&enabled(ws)?List.of(new FixtureSummary(descriptor.id(),descriptor.revision(),descriptor.sha256(),descriptor.label(),rules)):List.of());
    }
    Fixture resolve(UUID ws,String id){
        if(!enabled(ws))throw new PlanOnlyProblem(HttpStatus.FORBIDDEN,"FIXTURE_DISABLED","Offline fixtures disabled");
        if(!descriptor.id().equals(id))throw new PlanOnlyProblem(HttpStatus.NOT_FOUND,"FIXTURE_NOT_FOUND","Offline fixture not found");
        return descriptor;
    }
    boolean matches(Fixture f){return descriptor.equals(f);}
    List<String> supported(){return rules;}
    JsonNode caseData(String id){return manifest.get("cases").get(id)==null?null:manifest.get("cases").get(id).deepCopy();}
    Instant observed(){return Instant.parse(text(manifest,"observedAt"));}
    /**
     * Canonical synthetic fixture-case JSON v1: recursively lexicographic keys, original array order,
     * integers/string/boolean/null only, compact UTF-8. Both artifact and normalized synthetic
     * observation are these exact bytes, not a purported acquired HTTP body.
     */
    byte[] artifact(JsonNode data){try{return CASE_JSON.writeValueAsBytes(canonical(data));}catch(Exception e){throw new IllegalStateException("Fixture encoding failed",e);}}
    private static JsonNode canonical(JsonNode n){
        if(n.isObject()){
            var out=JsonNodeFactory.instance.objectNode();var keys=new TreeSet<String>();n.fieldNames().forEachRemaining(keys::add);
            for(String key:keys)out.set(key,canonical(n.get(key)));return out;
        }
        if(n.isArray()){
            var out=JsonNodeFactory.instance.arrayNode();n.forEach(v->out.add(canonical(v)));return out;
        }
        if(n.isTextual()||n.isIntegralNumber()||n.isBoolean()||n.isNull())return n.deepCopy();
        throw new IllegalArgumentException("Invalid fixture-case JSON type");
    }
    static String sha(byte[] data){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}catch(Exception e){throw new IllegalStateException(e);}}
    static String text(JsonNode data,String field){var n=data.get(field);if(n==null||!n.isTextual())throw new IllegalArgumentException("Invalid fixture field");return n.textValue();}
}
