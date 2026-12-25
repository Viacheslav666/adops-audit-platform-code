package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Binding;
import java.util.*;
import static ru.adops.app.CanonryTrafficEventsUploadBody.*;
import static ru.adops.app.CanonryTrafficEventsImportRepository.*;
import static ru.adops.app.CanonryTrafficEventsProblem.Code.*;

/** Owner-declared offline normalized report import; never initiates capture or provider traffic. */
@Service
final class CanonryTrafficEventsImportService {
    private final CanonryTrafficEventsImportRepository repo;
    CanonryTrafficEventsImportService(CanonryTrafficEventsImportRepository repo){this.repo=repo;}

    Preview preview(UUID ws,UUID p,String actor,HttpServletRequest request){
        // Scoped OWNER gate and DB time precede reading any raw bytes.
        ProjectConfig cfg=repo.currentForPreview(ws,p,actor);
        ObjectNode input=(ObjectNode)read(request,MAX_REQUEST_BYTES);
        byte[] raw=null;
        try{
            exact(input,INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT,"configVersionId","catalogVersionId","fileBase64",
                "alreadyHeldNativeReport","authorizedProjectScope",
                "noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage");
            UUID expected=uuid(input,"configVersionId",INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT);
            String catalog=text(input,"catalogVersionId",64,INVALID_CANONRY_TRAFFIC_EVENTS_FORMAT);
            if(!CATALOG.equals(catalog))throw new CanonryTrafficEventsProblem(INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE);
            if(!cfg.id().equals(expected))throw new CanonryTrafficEventsProblem(CANONRY_TRAFFIC_EVENTS_CONFIG_STALE);
            for(String flag:List.of("alreadyHeldNativeReport","authorizedProjectScope",
                "noPersonalSecretsOrRestrictedData","acknowledgeUnverifiedAndNoCoverage"))
                if(!confirmed(input,flag))throw new CanonryTrafficEventsProblem(INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION);
            JsonNode encoded=input.remove("fileBase64");
            if(encoded==null||!encoded.isTextual())throw invalid();
            input.removeAll();
            raw=CanonryTrafficEventsReportParser.decodeFile(encoded.textValue());
            Binding binding=new Binding(ws,p,expected,catalog,cfg.origin());
            var receipt=CanonryTrafficEventsReportParser.parse(binding,UUID.randomUUID(),cfg.parsedAt(),raw);
            Arrays.fill(raw,(byte)0);raw=null;
            return repo.preview(ws,p,actor,expected,cfg.origin(),receipt);
        }finally{
            input.removeAll();
            if(raw!=null)Arrays.fill(raw,(byte)0);
        }
    }
    Import confirm(UUID ws,UUID p,String actor,String key,HttpServletRequest request){
        // No current config gate: exact same-key replay can remain valid after change/expiry.
        repo.authorizeOwner(ws,p,actor);
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw new CanonryTrafficEventsProblem(INVALID_CANONRY_TRAFFIC_EVENTS_HEADERS);
        ObjectNode input=(ObjectNode)read(request,MAX_CONFIRM_BYTES);
        try{
            exact(input,INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION,"previewId","previewHash","confirmImport");
            String hash=text(input,"previewHash",64,INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION);
            if(!hash.matches("[a-f0-9]{64}")||!confirmed(input,"confirmImport"))
                throw new CanonryTrafficEventsProblem(INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION);
            return repo.confirm(ws,p,actor,uuid(input,"previewId",INVALID_CANONRY_TRAFFIC_EVENTS_CONFIRMATION),hash,key);
        }finally{input.removeAll();}
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID preview){return repo.getPreview(ws,p,actor,preview);}
    Import get(UUID ws,UUID p,String actor,UUID id){return repo.getImport(ws,p,actor,id);}
    ScopeModels.Items<ImportSummary> history(UUID ws,UUID p,String actor){
        History h=repo.listImports(ws,p,actor);
        return new ScopeModels.Items<>(h.items(),h.total());
    }
    private static void exact(JsonNode n,CanonryTrafficEventsProblem.Code code,String... fields){
        if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::has))throw new CanonryTrafficEventsProblem(code);
    }
    private static String text(JsonNode n,String key,int max,CanonryTrafficEventsProblem.Code code){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw new CanonryTrafficEventsProblem(code);
        return v.textValue();
    }
    private static boolean confirmed(JsonNode n,String key){
        JsonNode v=n.get(key);return v!=null&&v.isBoolean()&&v.booleanValue();
    }
    private static UUID uuid(JsonNode n,String key,CanonryTrafficEventsProblem.Code code){
        String s=text(n,key,36,code);try{UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw new CanonryTrafficEventsProblem(code);}
    }
}
