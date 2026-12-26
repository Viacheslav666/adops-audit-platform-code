package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.har.HarVideoResponseReportParser;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.HarVideoResponseStoredEvaluator.*;

/** Decode exact SQL-authoritative V21 envelope. Actor/key-bound proof is independently validated by SQL. */
final class HarVideoResponseStoredReceiptDecoder {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","populationCoverageKnown","authorizesMetricPass","receiptSummary");
    private static final Set<String> SUMMARY=Set.of("receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeHarVersion","nativeFileSha256","nativeFileBytes","adapterRevision","creatorProduct","pageUrlSha256","pageStartedAt","documentOrdinal","documentStartedAt","approvedInventoryFileSha256","approvedInventoryFileBytes","counts");
    private static final Set<String> COUNTS=Set.of("nativeEntriesCount","approvedMediaCount","retainedCount","omittedUnknownCount","omittedUnsupportedCount","omittedUnselectedCount","omittedNoneligibleCount","omittedLimitCount");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private HarVideoResponseStoredReceiptDecoder(){}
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
            var s=snapshot(raw.get("source"));var r=HarVideoResponseReportParser.decodeReceipt(raw.get("receipt"));
            var p=raw.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static void validate(Context c,Snapshot s,HarVideoResponseReportParser.Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null)throw invalid();validateSnapshot(s);
            var verified=HarVideoResponseReportParser.decodeReceipt(JSON.valueToTree(r));if(!verified.equals(r))throw invalid();
            if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
                !c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||!c.catalogVersionId().equals(r.catalogVersionId())||
                !c.expectedOriginSha256().equals(r.expectedOriginSha256())||!s.normalizedSha256().equals(r.normalizedSha256())||
                !canonical(HarVideoResponseReportParser.summary(r)).equals(canonical(s.receiptSummary()))||!r.receiptId().equals(p.previewId())||
                s.importId().equals(p.previewId())||!s.importedAt().equals(p.importCreatedAt())||!sha(p.previewHash())||!sha(p.requestSha256()))throw invalid();
            Instant doc=nativeTime(r.documentStartedAt()),page=nativeTime(r.pageStartedAt()),observed=doc.isBefore(page)?doc:page,parsed=time(r.parsedAt()),preview=time(p.previewCreatedAt()),expiry=time(p.previewExpiresAt()),imported=time(p.importCreatedAt());
            if(!nativeTime(s.observationAt()).equals(observed)||doc.isAfter(preview)||page.isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                imported.isAfter(c.planAt())||!expiry.equals(preview.plusSeconds(900))||!(observed.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
            for(var row:r.rows()){
                Instant at=nativeTime(row.startedAt());
                if(at.isBefore(doc)||at.isAfter(doc.plusSeconds(3600))||at.isAfter(preview)||
                    "FRESH".equals(s.freshness())&&at.isBefore(c.threshold()))throw invalid();
            }
        }catch(RuntimeException e){throw invalid();}
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!HarVideoResponseReportParser.SOURCE_VERSION.equals(s.sourceVersion())||
                !HarVideoResponseReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!HarVideoResponseReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||
                !HarVideoResponseReportParser.SOURCE_TRUST.equals(s.sourceTrust())||s.populationCoverageKnown()||s.authorizesMetricPass())throw invalid();
            JsonNode r=s.receiptSummary();shape(r,SUMMARY);UUID w=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!HarVideoResponseReportParser.CATALOG.equals(text(r,"catalogVersionId"))||!SOURCE.equals(text(r,"source"))||
                !s.sourceVersion().equals(text(r,"sourceVersion"))||!s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !HarVideoResponseReportParser.ADAPTER_REVISION.equals(text(r,"adapterRevision"))||!"1.2".equals(text(r,"nativeHarVersion"))||!"WEBINSPECTOR_WEBKIT_537_36".equals(text(r,"creatorProduct"))||
                bool(r,"authorizesMetricPass")||bool(r,"populationCoverageKnown"))throw invalid();
            String origin=hash(r,"expectedOriginSha256",true),binding=hash(r,"bindingSha256",false),declaration=hash(r,"declarationSha256",false);
            hash(r,"normalizedSha256",false);hash(r,"fileSha256",true);integer(r,"fileBytes",HarVideoResponseReportParser.MIN_FILE_BYTES,HarVideoResponseReportParser.MAX_FILE_BYTES);
            Instant imported=time(s.importedAt()),observation=nativeTime(s.observationAt()),parsed=time(text(r,"parsedAt")),anchor=nativeTime(text(r,"documentStartedAt")),pageAt=nativeTime(text(r,"pageStartedAt"));
            if(!observation.equals(anchor.isBefore(pageAt)?anchor:pageAt)||anchor.isAfter(imported)||pageAt.isAfter(imported)||parsed.isAfter(imported)||
                pageAt.isBefore(anchor.minusSeconds(3600))||pageAt.isAfter(anchor.plusSeconds(3600)))throw invalid();
            String nativeSha=hash(r,"nativeFileSha256",true),page=hash(r,"pageUrlSha256",true);
            int nativeBytes=integer(r,"nativeFileBytes",1,HarVideoResponseReportParser.MAX_NATIVE_BYTES);
            String manifestSha=hash(r,"approvedInventoryFileSha256",true);int manifestBytes=integer(r,"approvedInventoryFileBytes",1,65536);
            var counts=r.get("counts");shape(counts,COUNTS);
            int approved=integer(counts,"approvedMediaCount",1,100),total=integer(counts,"nativeEntriesCount",1,2000),retained=integer(counts,"retainedCount",0,100),
                unknown=integer(counts,"omittedUnknownCount",0,2000),unsupported=integer(counts,"omittedUnsupportedCount",0,2000),
                unselected=integer(counts,"omittedUnselectedCount",0,2000),noneligible=integer(counts,"omittedNoneligibleCount",0,2000),limit=integer(counts,"omittedLimitCount",0,2000);
            int ordinal=integer(r,"documentOrdinal",1,total);
            if(total!=1+retained+unknown+unsupported+unselected+noneligible+limit||limit>0&&retained!=100)throw invalid();
            String expectedBinding=HarVideoResponseReportParser.digest("har-video-response-binding-v1",w.toString(),project.toString(),cfg.toString(),text(r,"catalogVersionId"),origin,SOURCE,s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),text(r,"adapterRevision"));
            String expectedDeclaration=HarVideoResponseReportParser.digest("har-video-response-declaration-v1","1","1","1","1","1.2",nativeSha,Integer.toString(nativeBytes),text(r,"adapterRevision"),text(r,"creatorProduct"),page,text(r,"pageStartedAt"),Integer.toString(ordinal),text(r,"documentStartedAt"),manifestSha,Integer.toString(manifestBytes));
            if(!binding.equals(expectedBinding)||!declaration.equals(expectedDeclaration))throw invalid();
            // The complete normalized digest, canonical masked file and exact rows require the mandatory full loader.
        }catch(RuntimeException e){throw invalid();}
    }
    private static JsonNode canonical(JsonNode n){try{return JSON.readTree(JSON.writeValueAsBytes(n));}catch(java.io.IOException e){throw invalid();}}
    private static void shape(JsonNode n,Set<String> keys){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw invalid();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty())throw invalid();return v.textValue();}
    private static String one(JsonNode n,String k,String... values){String v=text(n,k);if(!Arrays.asList(values).contains(v))throw invalid();return v;}
    private static String hash(JsonNode n,String k,boolean nonempty){String v=text(n,k);if(nonempty?!nonemptySha(v):!sha(v))throw invalid();return v;}
    private static UUID uuid(JsonNode n,String k){String v=text(n,k);UUID u=UUID.fromString(v);if(!u.toString().equals(v))throw invalid();return u;}
    private static int integer(JsonNode n,String k,int min,int max){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw invalid();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();}
}
