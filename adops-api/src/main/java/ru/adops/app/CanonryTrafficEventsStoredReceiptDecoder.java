package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.CanonryTrafficEventsStoredEvaluator.*;

/** Decode exact SQL-authoritative V18 envelope. Actor/key-bound proof is independently validated by SQL. */
final class CanonryTrafficEventsStoredReceiptDecoder {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","populationCoverageKnown","authorizesMetricPass","receiptSummary");
    private static final Set<String> SUMMARY=Set.of("receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","sourceIdSha256","windowStart","windowEnd","counts");
    private static final Set<String> COUNTS=Set.of("nativeEventRowsCount","retainedCount","omittedUnknownBotCount","omittedUnknownVerificationCount","omittedClaimedUnverifiedCount","omittedNoneligibleCount","omittedUnsupportedPathCount","omittedIncompleteManifestCount","omittedLimitCount");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private CanonryTrafficEventsStoredReceiptDecoder(){}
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
            var s=snapshot(raw.get("source"));var r=CanonryTrafficEventsReportParser.decodeReceipt(raw.get("receipt"));
            var p=raw.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static void validate(Context c,Snapshot s,CanonryTrafficEventsReportParser.Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null)throw invalid();validateSnapshot(s);
            var verified=CanonryTrafficEventsReportParser.decodeReceipt(JSON.valueToTree(r));if(!verified.equals(r))throw invalid();
            if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
                !c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||!c.catalogVersionId().equals(r.catalogVersionId())||
                !c.expectedOriginSha256().equals(r.expectedOriginSha256())||!s.normalizedSha256().equals(r.normalizedSha256())||
                !canonical(CanonryTrafficEventsReportParser.summary(r)).equals(canonical(s.receiptSummary()))||!r.receiptId().equals(p.previewId())||
                s.importId().equals(p.previewId())||!s.importedAt().equals(p.importCreatedAt())||!sha(p.previewHash())||!sha(p.requestSha256()))throw invalid();
            Instant observed=nativeTime(r.windowStart()),end=nativeTime(r.windowEnd()),parsed=time(r.parsedAt()),preview=time(p.previewCreatedAt()),expiry=time(p.previewExpiresAt()),imported=time(p.importCreatedAt());
            if(!nativeTime(s.observationAt()).equals(observed)||!end.isAfter(observed)||java.time.Duration.between(observed,end).getSeconds()>604800||
                end.isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                imported.isAfter(c.planAt())||!expiry.equals(preview.plusSeconds(900))||!(observed.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
            for(var row:r.rows()){
                Instant at=nativeTime(row.tsHour());
                if(at.isBefore(observed)||!at.isBefore(end)||at.isAfter(preview)||
                    "FRESH".equals(s.freshness())&&at.isBefore(c.threshold()))throw invalid();
            }
        }catch(RuntimeException e){throw invalid();}
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!CanonryTrafficEventsReportParser.SOURCE_VERSION.equals(s.sourceVersion())||
                !CanonryTrafficEventsReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!CanonryTrafficEventsReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||
                !CanonryTrafficEventsReportParser.SOURCE_TRUST.equals(s.sourceTrust())||s.populationCoverageKnown()||s.authorizesMetricPass())throw invalid();
            JsonNode r=s.receiptSummary();shape(r,SUMMARY);UUID w=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!CanonryTrafficEventsReportParser.CATALOG.equals(text(r,"catalogVersionId"))||!SOURCE.equals(text(r,"source"))||
                !s.sourceVersion().equals(text(r,"sourceVersion"))||!s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !CanonryTrafficEventsReportParser.ADAPTER_REVISION.equals(text(r,"adapterRevision"))||!"v7.200.0".equals(text(r,"nativeRelease"))||
                bool(r,"authorizesMetricPass")||bool(r,"populationCoverageKnown"))throw invalid();
            String origin=hash(r,"expectedOriginSha256",true),binding=hash(r,"bindingSha256",false),declaration=hash(r,"declarationSha256",false);
            hash(r,"normalizedSha256",false);hash(r,"fileSha256",true);integer(r,"fileBytes",CanonryTrafficEventsReportParser.MIN_FILE_BYTES,CanonryTrafficEventsReportParser.MAX_FILE_BYTES);
            Instant imported=time(s.importedAt()),observation=nativeTime(s.observationAt()),parsed=time(text(r,"parsedAt")),start=nativeTime(text(r,"windowStart")),end=nativeTime(text(r,"windowEnd"));
            if(!observation.equals(start)||!end.isAfter(start)||java.time.Duration.between(start,end).getSeconds()>604800||end.isAfter(imported)||parsed.isAfter(imported))throw invalid();
            String nativeSha=hash(r,"nativeFileSha256",true),sourceIdSha=hash(r,"sourceIdSha256",true);
            int nativeBytes=integer(r,"nativeFileBytes",1,CanonryTrafficEventsReportParser.MAX_NATIVE_BYTES);
            var counts=r.get("counts");shape(counts,COUNTS);
            int total=integer(counts,"nativeEventRowsCount",0,2000),retained=integer(counts,"retainedCount",0,100),
                unknownBot=integer(counts,"omittedUnknownBotCount",0,2000),unknownVerification=integer(counts,"omittedUnknownVerificationCount",0,2000),
                claimed=integer(counts,"omittedClaimedUnverifiedCount",0,2000),noneligible=integer(counts,"omittedNoneligibleCount",0,2000),
                unsupported=integer(counts,"omittedUnsupportedPathCount",0,2000),incomplete=integer(counts,"omittedIncompleteManifestCount",0,2000),
                limit=integer(counts,"omittedLimitCount",0,2000);
            if(total!=retained+unknownBot+unknownVerification+claimed+noneligible+unsupported+incomplete+limit||limit>0&&retained!=100)throw invalid();
            String expectedBinding=CanonryTrafficEventsReportParser.digest("canonry-traffic-events-binding-v1",w.toString(),project.toString(),cfg.toString(),text(r,"catalogVersionId"),origin,SOURCE,s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),text(r,"adapterRevision"));
            String expectedDeclaration=CanonryTrafficEventsReportParser.digest("canonry-traffic-events-declaration-v1","1","1","1","1","v7.200.0",nativeSha,Integer.toString(nativeBytes),text(r,"adapterRevision"),sourceIdSha,text(r,"windowStart"),text(r,"windowEnd"));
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
