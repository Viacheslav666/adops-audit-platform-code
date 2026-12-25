package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.serp.SerpAdvancedReportParser;
import java.time.*;
import java.util.*;
import static ru.adops.app.SerpAdvancedStoredEvaluator.*;

/** Decode exact SQL-authoritative V14 envelope. Hidden actor/key/consent proof remains independently SQL validated. */
final class SerpAdvancedStoredReceiptDecoder {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","declaredProjectHostSha256","receipt");
    private static final Set<String> SUMMARY=Set.of("receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeApiVersion","nativeFileSha256","nativeFileBytes","adapterRevision","querySha256","searchDomainSha256","locationCode","languageCode","device","os","observedAt","spellState","correctionType","correctedQuerySha256","nativeItemsState","nativeItemsCount","typeSummary","counts");
    private static final Set<String> COUNTS=Set.of("retainedItems","otherTopItems","organicItems","featuredSnippetItems","paaItems","aioItems","paaQuestions","paaAnswers","aioElements","aioReferences","usableUrls","unavailableUrls","unsupportedUrls");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private SerpAdvancedStoredReceiptDecoder(){}
    static Snapshot snapshot(JsonNode n){
        try{
            shape(n,SNAPSHOT);
            var s=new Snapshot(text(n,"source"),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion"),text(n,"normalizerRevision"),
                text(n,"bindingRevision"),text(n,"normalizedSha256"),text(n,"importedAt"),text(n,"observationAt"),text(n,"ageBasis"),text(n,"freshness"),
                text(n,"sourceTrust"),text(n,"declaredProjectHostSha256"),n.get("receipt"));
            validateSnapshot(s);return s;
        }catch(RuntimeException e){throw invalid();}
    }
    static Verified decode(Context context,JsonNode raw){
        try{
            if(context==null)throw invalid();shape(raw,ENVELOPE);
            var s=snapshot(raw.get("source"));var r=SerpAdvancedReportParser.decodeReceipt(raw.get("receipt"));
            var p=raw.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static void validate(Context c,Snapshot s,SerpAdvancedReportParser.Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null)throw invalid();validateSnapshot(s);
            var verified=SerpAdvancedReportParser.decodeReceipt(JSON.valueToTree(r));if(!verified.equals(r))throw invalid();
            if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
                !c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||!c.catalogVersionId().equals(r.catalogVersionId())||
                !c.expectedOriginSha256().equals(r.expectedOriginSha256())||!c.declaredProjectHostSha256().equals(s.declaredProjectHostSha256())||
                !s.normalizedSha256().equals(r.normalizedSha256())||!SerpAdvancedReportParser.summary(r).equals(s.receipt())||!r.receiptId().equals(p.previewId())||
                s.importId().equals(p.previewId())||!s.importedAt().equals(p.importCreatedAt())||!sha(p.previewHash())||!sha(p.requestSha256()))throw invalid();
            Instant observed=seconds(r.observedAt()),parsed=time(r.parsedAt()),preview=time(p.previewCreatedAt()),expiry=time(p.previewExpiresAt()),imported=time(p.importCreatedAt());
            if(!time(s.observationAt()).equals(observed)||observed.isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                imported.isAfter(c.planAt())||!expiry.equals(preview.plusSeconds(900))||!(observed.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
        }catch(RuntimeException e){throw invalid();}
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!SerpAdvancedReportParser.SOURCE_VERSION.equals(s.sourceVersion())||
                !SerpAdvancedReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!SerpAdvancedReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||!SerpAdvancedReportParser.SOURCE_TRUST.equals(s.sourceTrust())||
                !nonemptySha(s.declaredProjectHostSha256()))throw invalid();
            JsonNode r=s.receipt();shape(r,SUMMARY);UUID w=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!SerpAdvancedReportParser.CATALOG.equals(text(r,"catalogVersionId"))||!SOURCE.equals(text(r,"source"))||
                !s.sourceVersion().equals(text(r,"sourceVersion"))||!s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !SerpAdvancedReportParser.ADAPTER_REVISION.equals(text(r,"adapterRevision"))||bool(r,"authorizesMetricPass")||bool(r,"populationCoverageKnown"))throw invalid();
            String origin=hash(r,"expectedOriginSha256",false,true),binding=hash(r,"bindingSha256",false,false),declaration=hash(r,"declarationSha256",false,false);
            hash(r,"normalizedSha256",false,false);hash(r,"fileSha256",false,true);integer(r,"fileBytes",1,SerpAdvancedReportParser.MAX_FILE_BYTES);
            Instant imported=time(s.importedAt()),observation=time(s.observationAt()),parsed=time(text(r,"parsedAt")),observed=seconds(text(r,"observedAt"));
            if(!observation.equals(observed)||observation.isAfter(imported)||parsed.isAfter(imported))throw invalid();
            String nativeVersion=text(r,"nativeApiVersion"),nativeSha=hash(r,"nativeFileSha256",false,true),query=hash(r,"querySha256",false,true),domain=hash(r,"searchDomainSha256",false,true),
                language=text(r,"languageCode"),device=one(r,"device","DESKTOP","MOBILE"),os=one(r,"os","WINDOWS","MACOS","ANDROID","IOS"),
                spell=one(r,"spellState","NONE_REPORTED","CORRECTION_REPORTED"),correction=nullableText(r,"correctionType"),corrected=hash(r,"correctedQuerySha256",true,true),
                nativeState=one(r,"nativeItemsState","NOT_AVAILABLE","ARRAY_RETAINED");
            int nativeBytes=integer(r,"nativeFileBytes",1,SerpAdvancedReportParser.MAX_NATIVE_BYTES),loc=integer(r,"locationCode",1,Integer.MAX_VALUE),nativeCount=integer(r,"nativeItemsCount",0,500);
            if(nativeVersion.length()>32||!nativeVersion.matches("[0-9]+(?:\\.[0-9]+){1,3}")||language.length()>22||!language.matches("[a-z]{2,3}(?:-[a-z0-9]{2,8}){0,2}")||
                "DESKTOP".equals(device)!=Set.of("WINDOWS","MACOS").contains(os)||
                ("NONE_REPORTED".equals(spell)?correction!=null||corrected!=null:correction==null||corrected==null||!Set.of("DID_YOU_MEAN","SHOWING_RESULTS_FOR","NO_RESULTS_FOUND_FOR","INCLUDING_RESULTS_FOR").contains(correction)))throw invalid();
            JsonNode count=r.get("counts");shape(count,COUNTS);
            int retained=integer(count,"retainedItems",0,100),other=integer(count,"otherTopItems",0,500),organic=integer(count,"organicItems",0,100),featured=integer(count,"featuredSnippetItems",0,100),
                paa=integer(count,"paaItems",0,100),aio=integer(count,"aioItems",0,100),questions=integer(count,"paaQuestions",0,3000),answers=integer(count,"paaAnswers",0,60000),
                elements=integer(count,"aioElements",0,3000),references=integer(count,"aioReferences",0,155000),usable=integer(count,"usableUrls",0,215100),unavailable=integer(count,"unavailableUrls",0,215100),unsupported=integer(count,"unsupportedUrls",0,215100);
            if(retained+other!=nativeCount||organic+featured+paa+aio!=retained||"NOT_AVAILABLE".equals(nativeState)&&nativeCount!=0||
                questions>30*paa||answers>20*questions||elements>30*aio||references>50*(aio+elements)||usable+unavailable+unsupported!=organic+featured+answers+references)throw invalid();
            JsonNode types=r.get("typeSummary");if(types==null||!types.isArray()||types.size()!=4)throw invalid();String[] labels={"ORGANIC","FEATURED_SNIPPET","PEOPLE_ALSO_ASK","AI_OVERVIEW"};int[] sizes={organic,featured,paa,aio};
            for(int i=0;i<4;i++){var type=types.get(i);shape(type,Set.of("type","listed"));if(!labels[i].equals(text(type,"type"))||!bool(type,"listed")&&sizes[i]!=0)throw invalid();}
            String expectedBinding=SerpAdvancedReportParser.digest("serp-advanced-binding-v1",w.toString(),project.toString(),cfg.toString(),text(r,"catalogVersionId"),origin,SOURCE,s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),text(r,"adapterRevision"));
            String expectedDeclaration=SerpAdvancedReportParser.digest("serp-advanced-declaration-v1","1","1","1","1",nativeVersion,nativeSha,Integer.toString(nativeBytes),text(r,"adapterRevision"),query,domain,Integer.toString(loc),language,device,os,text(r,"observedAt"),spell,correction,corrected,nativeState,Integer.toString(nativeCount));
            if(!binding.equals(expectedBinding)||!declaration.equals(expectedDeclaration))throw invalid();
            // The complete normalized digest and all exact derived counts require the mandatory full source loader.
        }catch(RuntimeException e){throw invalid();}
    }
    private static void shape(JsonNode n,Set<String> keys){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw invalid();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty())throw invalid();return v.textValue();}
    private static String nullableText(JsonNode n,String k){var v=n.get(k);if(v==null)throw invalid();return v.isNull()?null:text(n,k);}
    private static String one(JsonNode n,String k,String... values){String v=text(n,k);if(!Arrays.asList(values).contains(v))throw invalid();return v;}
    private static String hash(JsonNode n,String k,boolean nullable,boolean nonempty){String v=nullable?nullableText(n,k):text(n,k);if(v!=null&&(nonempty?!nonemptySha(v):!sha(v)))throw invalid();return v;}
    private static UUID uuid(JsonNode n,String k){String v=text(n,k);UUID u=UUID.fromString(v);if(!u.toString().equals(v))throw invalid();return u;}
    private static int integer(JsonNode n,String k,int min,int max){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw invalid();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();}
}
