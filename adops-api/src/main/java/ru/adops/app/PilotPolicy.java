package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.io.*;
import java.time.*;
import java.util.*;

/** Immutable administrator policy loaded from a bounded, local read-only file before startup. */
final class PilotPolicy {
    static final String REVISION="pilot-v1";
    static final int MAX_BYTES=65_536;
    record Entry(UUID workspaceId,UUID projectId,Set<String> ownerPrincipals,Map<PilotAuthorization.Feature,String> features){
        Entry{ownerPrincipals=Set.copyOf(ownerPrincipals);features=Map.copyOf(features);}
    }
    private final Instant expiresAt;private final List<Entry> entries;private final String file,sha;
    private PilotPolicy(Instant expiresAt,List<Entry> entries,String file,String sha){this.expiresAt=expiresAt;this.entries=List.copyOf(entries);this.file=file;this.sha=sha;}
    static PilotPolicy load(String file,List<UUID> allowed,Instant now){
        byte[] raw=readOnlyFile(file,MAX_BYTES);
        try{
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            var mapper=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(256).maxNestingDepth(8).maxNumberLength(8).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            JsonNode root=mapper.readTree(text);exact(root,"revision","expiresAt","entries");if(!REVISION.equals(str(root,"revision")))throw invalid();
            String until=str(root,"expiresAt");if(!until.endsWith("Z"))throw invalid();Instant expiry=Instant.parse(until);
            if(!expiry.isAfter(now)||expiry.isAfter(now.plus(Duration.ofDays(30))))throw invalid();
            JsonNode nodes=root.get("entries");if(!nodes.isArray()||nodes.isEmpty()||nodes.size()>20)throw invalid();
            List<Entry> entries=new ArrayList<>();Set<String> pairs=new HashSet<>();
            for(JsonNode n:nodes){exact(n,"workspaceId","projectId","ownerPrincipals","features");UUID ws=uuid(n,"workspaceId"),p=uuid(n,"projectId");
                if(!allowed.contains(ws)||!pairs.add(ws+":"+p))throw invalid();
                var owners=n.get("ownerPrincipals");if(!owners.isArray()||owners.isEmpty()||owners.size()>10)throw invalid();var principals=new HashSet<String>();
                for(JsonNode actor:owners)if(!actor.isTextual()||!actor.textValue().matches("oidc:[a-f0-9]{64}")||!principals.add(actor.textValue()))throw invalid();
                var f=n.get("features");if(!f.isObject()||f.isEmpty()||f.size()>PilotAuthorization.Feature.values().length)throw invalid();
                var features=new EnumMap<PilotAuthorization.Feature,String>(PilotAuthorization.Feature.class);
                f.fields().forEachRemaining(e->{if(!e.getValue().isTextual()||!e.getValue().textValue().matches("[a-f0-9]{64}"))throw invalid();
                    features.put(PilotAuthorization.Feature.valueOf(e.getKey()),e.getValue().textValue());});
                entries.add(new Entry(ws,p,principals,features));
            }
            return new PilotPolicy(expiry,entries,file,FixtureRegistry.sha(raw));
        }catch(Exception e){throw invalid();}
        finally{Arrays.fill(raw,(byte)0);}
    }
    static byte[] readOnlyFile(String file,int max){
        try{
            Path p=Path.of(file);if(!p.isAbsolute()||!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isWritable(p)||Files.size(p)>max)throw invalid();
            try(InputStream in=Files.newInputStream(p,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){byte[] b=in.readNBytes(max+1);if(b.length==0||b.length>max)throw invalid();return b;}
        }catch(IOException|RuntimeException e){throw invalid();}
    }
    private static void exact(JsonNode n,String... fields){if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::hasNonNull))throw invalid();}
    private static String str(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isBlank())throw invalid();return v.textValue();}
    private static UUID uuid(JsonNode n,String k){String s=str(n,k);UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw invalid();return u;}
    private static IllegalStateException invalid(){return new IllegalStateException("Invalid administrator pilot policy");}
    boolean stillSame(){
        byte[] raw=null;try{raw=readOnlyFile(file,MAX_BYTES);return sha.equals(FixtureRegistry.sha(raw));}catch(RuntimeException denied){return false;}finally{if(raw!=null)Arrays.fill(raw,(byte)0);}
    }
    boolean unexpired(Instant at){return expiresAt.isAfter(at);}
    List<Entry> entries(){return entries;}
    Optional<Entry> entry(UUID ws,UUID p){return entries.stream().filter(e->e.workspaceId().equals(ws)&&e.projectId().equals(p)).findFirst();}
    boolean matches(UUID ws,UUID p,String actor,PilotAuthorization.Feature feature,String digest,Instant at){
        return unexpired(at)&&entry(ws,p).filter(e->e.ownerPrincipals().contains(actor)&&Objects.equals(e.features().get(feature),digest)&&digest!=null).isPresent();
    }
}
