package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import ru.adops.app.connector.browser.BrowserComparisonReportParser.Binding;
import java.util.*;
import static ru.adops.app.BrowserComparisonUploadBody.*;
import static ru.adops.app.BrowserComparisonImportRepository.*;
import static ru.adops.app.BrowserComparisonProblem.Code.*;

/** Owner-declared offline normalized report import; never initiates capture or provider traffic. */
@Service
final class BrowserComparisonImportService {
    private final BrowserComparisonImportRepository repo;
    BrowserComparisonImportService(BrowserComparisonImportRepository repo){this.repo=repo;}

    Preview preview(UUID ws,UUID p,String actor,HttpServletRequest request){
        // Scoped OWNER gate and DB time precede reading any raw bytes.
        ProjectConfig cfg=repo.currentForPreview(ws,p,actor);
        ObjectNode input=(ObjectNode)read(request,MAX_REQUEST_BYTES);
        byte[] raw=null;
        try{
            exact(input,INVALID_BROWSER_COMPARISON_REQUEST,"configVersionId","catalogVersionId","fileBase64",
                "confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials",
                "confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit");
            UUID expected=uuid(input,"configVersionId",INVALID_BROWSER_COMPARISON_REQUEST);
            String catalog=text(input,"catalogVersionId",64,INVALID_BROWSER_COMPARISON_REQUEST);
            if(!CATALOG.equals(catalog))throw invalid();
            if(!cfg.id().equals(expected))throw new BrowserComparisonProblem(BROWSER_COMPARISON_PREVIEW_STALE);
            for(String flag:List.of("confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials",
                "confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit"))
                if(!confirmed(input,flag))throw invalid();
            JsonNode encoded=input.remove("fileBase64");
            if(encoded==null||!encoded.isTextual())throw invalid();
            input.removeAll();
            raw=BrowserComparisonReportParser.decodeFile(encoded.textValue());
            Binding binding=new Binding(ws,p,expected,catalog,cfg.origin());
            var receipt=BrowserComparisonReportParser.parse(binding,UUID.randomUUID(),cfg.parsedAt(),raw);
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
        if(key==null||!key.matches("[A-Za-z0-9._:-]{16,128}"))throw new BrowserComparisonProblem(INVALID_IDEMPOTENCY_KEY);
        ObjectNode input=(ObjectNode)read(request,MAX_CONFIRM_BYTES);
        try{
            exact(input,INVALID_BROWSER_COMPARISON_CONFIRMATION,"previewId","previewHash","confirmExistingReport");
            String hash=text(input,"previewHash",64,INVALID_BROWSER_COMPARISON_CONFIRMATION);
            if(!hash.matches("[a-f0-9]{64}")||!confirmed(input,"confirmExistingReport"))
                throw new BrowserComparisonProblem(INVALID_BROWSER_COMPARISON_CONFIRMATION);
            return repo.confirm(ws,p,actor,uuid(input,"previewId",INVALID_BROWSER_COMPARISON_CONFIRMATION),hash,key);
        }finally{input.removeAll();}
    }
    Preview getPreview(UUID ws,UUID p,String actor,UUID preview){return repo.getPreview(ws,p,actor,preview);}
    Import get(UUID ws,UUID p,String actor,UUID id){return repo.getImport(ws,p,actor,id);}
    ScopeModels.Items<ImportSummary> history(UUID ws,UUID p,String actor){
        History h=repo.listImports(ws,p,actor);
        return new ScopeModels.Items<>(h.items(),h.total());
    }
    private static void exact(JsonNode n,BrowserComparisonProblem.Code code,String... fields){
        if(n==null||!n.isObject()||n.size()!=fields.length||!Arrays.stream(fields).allMatch(n::has))throw new BrowserComparisonProblem(code);
    }
    private static String text(JsonNode n,String key,int max,BrowserComparisonProblem.Code code){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw new BrowserComparisonProblem(code);
        return v.textValue();
    }
    private static boolean confirmed(JsonNode n,String key){
        JsonNode v=n.get(key);return v!=null&&v.isBoolean()&&v.booleanValue();
    }
    private static UUID uuid(JsonNode n,String key,BrowserComparisonProblem.Code code){
        String s=text(n,key,36,code);try{UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException();return u;}
        catch(IllegalArgumentException ex){throw new BrowserComparisonProblem(code);}
    }
}
