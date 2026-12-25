package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.LighthouseDeliveryStoredEvaluator.*;

/** Decode exact SQL-authoritative V16 envelope. Actor/key-bound proof is independently validated by SQL. */
final class LighthouseDeliveryStoredReceiptDecoder {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","populationCoverageKnown","authorizesMetricPass","receiptSummary");
    private static final Set<String> SUMMARY=Set.of("receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeVersion","nativeFileSha256","nativeFileBytes","adapterRevision","pageUrlSha256","observedAt","formFactor","configuredViewport","audits");
    private static final Set<String> AUDIT=Set.of("auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private LighthouseDeliveryStoredReceiptDecoder(){}
    static Snapshot snapshot(JsonNode n){
        try{
            shape(n,SNAPSHOT);
            var s=new Snapshot(text(n,"source"),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion"),text(n,"normalizerRevision"),
                text(n,"bindingRevision"),text(n,"normalizedSha256"),text(n,"importedAt"),text(n,"observationAt"),text(n,"ageBasis"),text(n,"freshness"),
                text(n,"sourceTrust"),bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"),n.get("receiptSummary"));
            validateSnapshot(s);return s;
        }catch(RuntimeException e){throw invalid();}
    }
    static Verified decode(Context context,JsonNode raw){
        try{
            if(context==null)throw invalid();shape(raw,ENVELOPE);
            var s=snapshot(raw.get("source"));var r=LighthouseDeliveryReportParser.decodeReceipt(raw.get("receipt"));
            var p=raw.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static void validate(Context c,Snapshot s,LighthouseDeliveryReportParser.Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null)throw invalid();validateSnapshot(s);
            var verified=LighthouseDeliveryReportParser.decodeReceipt(JSON.valueToTree(r));if(!verified.equals(r))throw invalid();
            if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
                !c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||!c.catalogVersionId().equals(r.catalogVersionId())||
                !c.expectedOriginSha256().equals(r.expectedOriginSha256())||!s.normalizedSha256().equals(r.normalizedSha256())||
                !LighthouseDeliveryReportParser.summary(r).equals(s.receiptSummary())||!r.receiptId().equals(p.previewId())||
                s.importId().equals(p.previewId())||!s.importedAt().equals(p.importCreatedAt())||!sha(p.previewHash())||!sha(p.requestSha256()))throw invalid();
            Instant observed=time(r.observedAt()),parsed=time(r.parsedAt()),preview=time(p.previewCreatedAt()),expiry=time(p.previewExpiresAt()),imported=time(p.importCreatedAt());
            if(!time(s.observationAt()).equals(observed)||observed.isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                imported.isAfter(c.planAt())||!expiry.equals(preview.plusSeconds(900))||!(observed.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
        }catch(RuntimeException e){throw invalid();}
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!LighthouseDeliveryReportParser.SOURCE_VERSION.equals(s.sourceVersion())||
                !LighthouseDeliveryReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!LighthouseDeliveryReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||
                !LighthouseDeliveryReportParser.SOURCE_TRUST.equals(s.sourceTrust())||s.populationCoverageKnown()||s.authorizesMetricPass())throw invalid();
            JsonNode r=s.receiptSummary();shape(r,SUMMARY);UUID w=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!LighthouseDeliveryReportParser.CATALOG.equals(text(r,"catalogVersionId"))||!SOURCE.equals(text(r,"source"))||
                !s.sourceVersion().equals(text(r,"sourceVersion"))||!s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !LighthouseDeliveryReportParser.ADAPTER_REVISION.equals(text(r,"adapterRevision"))||!"12.8.2".equals(text(r,"nativeVersion"))||
                bool(r,"authorizesMetricPass")||bool(r,"populationCoverageKnown"))throw invalid();
            String origin=hash(r,"expectedOriginSha256",true),binding=hash(r,"bindingSha256",false),declaration=hash(r,"declarationSha256",false);
            hash(r,"normalizedSha256",false);hash(r,"fileSha256",true);integer(r,"fileBytes",1,LighthouseDeliveryReportParser.MAX_FILE_BYTES);
            Instant imported=time(s.importedAt()),observation=time(s.observationAt()),parsed=time(text(r,"parsedAt")),observed=time(text(r,"observedAt"));
            if(!observation.equals(observed)||observation.isAfter(imported)||parsed.isAfter(imported))throw invalid();
            String nativeSha=hash(r,"nativeFileSha256",true),page=hash(r,"pageUrlSha256",true),form=one(r,"formFactor","DESKTOP","MOBILE");
            int nativeBytes=integer(r,"nativeFileBytes",1,LighthouseDeliveryReportParser.MAX_NATIVE_BYTES);
            var viewport=r.get("configuredViewport");shape(viewport,Set.of("width","height","dprMilli"));
            int width=integer(viewport,"width",1,10000),height=integer(viewport,"height",1,10000),dpr=integer(viewport,"dprMilli",1,10000);
            var audits=r.get("audits");if(audits==null||!audits.isArray()||audits.size()!=2)throw invalid();
            for(int i=0;i<2;i++){
                var a=audits.get(i);shape(a,AUDIT);
                if(!(i==0?"TEXT_COMPRESSION":"CACHE_TTL").equals(text(a,"auditKind")))throw invalid();
                String state=one(a,"state","MEASURED","MISSING","UNAVAILABLE");
                if(!"MEASURED".equals(state)){
                    for(String k:List.of("reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount"))if(!a.get(k).isNull())throw invalid();
                }else{
                    int reported=integer(a,"reportedItemCount",0,500),retained=integer(a,"retainedItemCount",0,100),
                        zero=integer(a,"omittedZeroCount",0,500),unsupported=integer(a,"omittedUnsupportedCount",0,500),limit=integer(a,"omittedLimitCount",0,500);
                    if(reported!=retained+zero+unsupported+limit||limit>0&&retained!=100)throw invalid();
                }
            }
            String expectedBinding=LighthouseDeliveryReportParser.digest("lighthouse-delivery-binding-v1",w.toString(),project.toString(),cfg.toString(),text(r,"catalogVersionId"),origin,SOURCE,s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),text(r,"adapterRevision"));
            String expectedDeclaration=LighthouseDeliveryReportParser.digest("lighthouse-delivery-declaration-v1","1","1","1","1","12.8.2",nativeSha,Integer.toString(nativeBytes),text(r,"adapterRevision"),page,text(r,"observedAt"),form,"1",Integer.toString(width),Integer.toString(height),Integer.toString(dpr));
            if(!binding.equals(expectedBinding)||!declaration.equals(expectedDeclaration))throw invalid();
            // The complete normalized digest, canonical masked file and exact rows require the mandatory full loader.
        }catch(RuntimeException e){throw invalid();}
    }
    private static void shape(JsonNode n,Set<String> keys){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw invalid();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty())throw invalid();return v.textValue();}
    private static String one(JsonNode n,String k,String... values){String v=text(n,k);if(!Arrays.asList(values).contains(v))throw invalid();return v;}
    private static String hash(JsonNode n,String k,boolean nonempty){String v=text(n,k);if(nonempty?!nonemptySha(v):!sha(v))throw invalid();return v;}
    private static UUID uuid(JsonNode n,String k){String v=text(n,k);UUID u=UUID.fromString(v);if(!u.toString().equals(v))throw invalid();return u;}
    private static int integer(JsonNode n,String k,int min,int max){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw invalid();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();}
}
