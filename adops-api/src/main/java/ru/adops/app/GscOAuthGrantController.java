package ru.adops.app;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import jakarta.servlet.http.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.*;

/** Only masked fixture grant metadata is JSON. Browser OAuth navigation uses a native CSRF form. */
@RestController
final class GscOAuthGrantController {
    private static final String W="X-Workspace-Id";
    private static final int MAX_DISCONNECT_BYTES=1024;
    private static final ObjectMapper STRICT_JSON=new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(128).maxNameLength(64).maxNumberLength(8).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final GscOAuthGrantService service;
    GscOAuthGrantController(GscOAuthGrantService s){service=s;}
    @GetMapping("/api/v1/projects/{id}/gsc-connection")
    ResponseEntity<GscOAuthGrantService.Connection> connection(@RequestHeader(name=W,required=false) String workspace,
        @PathVariable UUID id,Authentication auth){
        return ResponseEntity.ok().headers(headers()).body(service.connection(uuid(workspace),id,auth));
    }
    @PostMapping(value="/api/v1/projects/{id}/gsc-grants/authorize",consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Void> authorize(@PathVariable UUID id,Authentication auth,HttpServletRequest request){
        if(request.getQueryString()!=null||request.getContentLengthLong()<1||request.getContentLengthLong()>8192)throw invalid();
        var fields=request.getParameterMap();
        exact(fields,Set.of("workspaceId","configVersionId","scopeVersionId","propertySha256","bindingRevision","confirmReadOnlyGrant","_csrf"));
        if(!"true".equals(one(fields,"confirmReadOnlyGrant",5)))throw invalid();
        URI destination=service.authorize(uuid(one(fields,"workspaceId",36)),id,auth,request.getSession(false),
            uuid(one(fields,"configVersionId",36)),uuid(one(fields,"scopeVersionId",36)),sha(one(fields,"propertySha256",64)),sha(one(fields,"bindingRevision",64)));
        return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(headers()).location(destination).build();
    }
    @GetMapping("/oauth/gsc/callback")
    ResponseEntity<Void> callback(Authentication auth,HttpServletRequest request){
        String marker="failed";
        try{
            if(request.getQueryString()==null||request.getQueryString().length()>8192)throw invalid();
            var fields=request.getParameterMap();
            if(!Set.of("state","code","error","scope","authuser","prompt").containsAll(fields.keySet())||
                !fields.containsKey("state")||fields.containsKey("code")==fields.containsKey("error"))throw invalid();
            for(String key:fields.keySet())one(fields,key,key.equals("code")?4096:key.equals("scope")?256:128);
            String state=one(fields,"state",43);
            if(!state.matches("[A-Za-z0-9_-]{43}"))throw invalid();
            if(fields.containsKey("scope")&&!ru.adops.app.connector.gsc.GscOAuthSafety.SCOPE.equals(one(fields,"scope",256)))throw invalid();
            marker=service.callback(auth,request.getSession(false),state,fields.containsKey("code")?one(fields,"code",4096):null,fields.containsKey("error"));
        }catch(RuntimeException denied){/* no query/exception detail exposed; fail closed */}
        // Only fixed inert markers, never provider-controlled values in Location.
        String location=switch(marker){case "connected"->"/?gsc=connected";case "denied"->"/?gsc=denied";default->"/?gsc=failed";};
        return ResponseEntity.status(HttpStatus.SEE_OTHER).headers(headers()).location(URI.create(location)).build();
    }
    @PostMapping(value="/api/v1/projects/{id}/gsc-grants/{grantId}/disconnect",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<GscOAuthGrantService.Connection> disconnect(@RequestHeader(name=W,required=false) String workspace,@PathVariable UUID id,
        @PathVariable UUID grantId,Authentication auth,HttpServletRequest request){
        UUID ws=uuid(workspace);service.requireDisconnectOwner(ws,id,auth);
        requireConfirmation(request);
        return ResponseEntity.ok().headers(headers()).body(service.disconnect(ws,id,grantId,auth));
    }
    private static void requireConfirmation(HttpServletRequest request){
        if(request.getQueryString()!=null||request.getContentLengthLong()>MAX_DISCONNECT_BYTES)throw invalid();
        try{
            byte[] raw=request.getInputStream().readNBytes(MAX_DISCONNECT_BYTES+1);
            if(raw.length==0||raw.length>MAX_DISCONNECT_BYTES)throw invalid();
            String utf8=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            if(utf8.startsWith("\uFEFF"))throw invalid();
            JsonNode body=STRICT_JSON.readTree(utf8);
            if(body==null||!body.isObject()||body.size()!=1||!body.path("confirmLocalDisconnect").isBoolean()||!body.path("confirmLocalDisconnect").booleanValue())throw invalid();
        }catch(IOException e){throw invalid();}
    }
    private static HttpHeaders headers(){var h=new HttpHeaders();h.setCacheControl("no-store");h.set("Referrer-Policy","no-referrer");return h;}
    private static void exact(Map<String,String[]> fields,Set<String> keys){if(!keys.equals(fields.keySet()))throw invalid();for(String key:keys)one(fields,key,4096);}
    private static String one(Map<String,String[]> fields,String key,int max){
        String[] values=fields.get(key);
        if(values==null||values.length!=1||values[0]==null||values[0].isBlank()||values[0].length()>max||values[0].chars().anyMatch(Character::isISOControl))throw invalid();
        return values[0];
    }
    private static UUID uuid(String s){try{UUID id=UUID.fromString(s);if(!id.toString().equals(s))throw invalid();return id;}catch(RuntimeException denied){throw invalid();}}
    private static String sha(String s){if(s==null||!s.matches("[0-9a-f]{64}"))throw invalid();return s;}
    private static PlanOnlyProblem invalid(){return PlanOnlyProblem.bad("INVALID_GSC_GRANT_REQUEST","Exact fixture grant confirmation required");}
}
