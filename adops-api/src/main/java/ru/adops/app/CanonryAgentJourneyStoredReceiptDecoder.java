package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.canonry.CanonryAgentJourneyReportParser;
import java.time.Instant;
import java.util.*;
import static ru.adops.app.CanonryAgentJourneyStoredEvaluator.*;

/** Decode exact SQL-authoritative V23 envelope. Actor/key-bound proof is independently validated by SQL. */
final class CanonryAgentJourneyStoredReceiptDecoder {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision","normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","populationCoverageKnown","authorizesMetricPass","receiptSummary");
    private static final Set<String> SUMMARY=Set.of("receiptId","workspaceId","projectId","configVersionId","catalogVersionId","expectedOriginSha256","source","sourceVersion","normalizerRevision","bindingRevision","sourceTrust","authorizesMetricPass","populationCoverageKnown","parsedAt","fileSha256","fileBytes","bindingSha256","declarationSha256","normalizedSha256","nativeRelease","nativeFileSha256","nativeFileBytes","adapterRevision","windowStart","declaredSourceSha256","reportedAgentId","reportedSourceType","windowEnd","reportedCorrelationBasis","reportedCorrelation","reportedStartedAt","reportedEndedAt","reportedEventCount","reportedErrorCount");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private CanonryAgentJourneyStoredReceiptDecoder(){}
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
            var s=snapshot(raw.get("source"));var r=CanonryAgentJourneyReportParser.decodeReceipt(raw.get("receipt"));
            var p=raw.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static void validate(Context c,Snapshot s,CanonryAgentJourneyReportParser.Receipt r,Proof p){
        try{
            if(c==null||s==null||r==null||p==null)throw invalid();validateSnapshot(s);
            var verified=CanonryAgentJourneyReportParser.decodeReceipt(JSON.valueToTree(r));if(!verified.equals(r))throw invalid();
            if(!c.workspaceId().equals(r.workspaceId())||!c.projectId().equals(r.projectId())||!c.configVersionId().equals(r.configVersionId())||
                !c.importId().equals(s.importId())||!c.configVersionId().equals(s.configVersionId())||!c.catalogVersionId().equals(r.catalogVersionId())||
                !CanonryAgentJourneyReportParser.shaUtf8(c.expectedOrigin()).equals(r.expectedOriginSha256())||!s.normalizedSha256().equals(r.normalizedSha256())||
                !canonical(CanonryAgentJourneyReportParser.summary(r)).equals(canonical(s.receiptSummary()))||!r.receiptId().equals(p.previewId())||
                s.importId().equals(p.previewId())||!s.importedAt().equals(p.importCreatedAt())||!sha(p.previewHash())||!sha(p.requestSha256()))throw invalid();
            CanonryAgentJourneyReportParser.verifyOrigin(r,c.expectedOrigin());
            Instant observed=nativeTime(r.windowStart()),parsed=time(r.parsedAt()),preview=time(p.previewCreatedAt()),expiry=time(p.previewExpiresAt()),imported=time(p.importCreatedAt());
            if(!nativeTime(s.observationAt()).equals(observed)||nativeTime(r.windowEnd()).isAfter(preview)||parsed.isAfter(preview)||preview.isAfter(imported)||!imported.isBefore(expiry)||
                imported.isAfter(c.planAt())||!expiry.equals(preview.plusSeconds(900))||!(observed.isBefore(c.threshold())?"STALE":"FRESH").equals(s.freshness()))throw invalid();
        }catch(RuntimeException e){throw invalid();}
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!CanonryAgentJourneyReportParser.SOURCE_VERSION.equals(s.sourceVersion())||
                !CanonryAgentJourneyReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!CanonryAgentJourneyReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||
                !CanonryAgentJourneyReportParser.SOURCE_TRUST.equals(s.sourceTrust())||s.populationCoverageKnown()||s.authorizesMetricPass())throw invalid();
            JsonNode r=s.receiptSummary();shape(r,SUMMARY);UUID w=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!CanonryAgentJourneyReportParser.CATALOG.equals(text(r,"catalogVersionId"))||!SOURCE.equals(text(r,"source"))||
                !s.sourceVersion().equals(text(r,"sourceVersion"))||!s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !CanonryAgentJourneyReportParser.ADAPTER_REVISION.equals(text(r,"adapterRevision"))||!"v7.200.0".equals(text(r,"nativeRelease"))||
                bool(r,"authorizesMetricPass")||bool(r,"populationCoverageKnown"))throw invalid();
            String origin=hash(r,"expectedOriginSha256",true),binding=hash(r,"bindingSha256",false),declaration=hash(r,"declarationSha256",false);
            hash(r,"normalizedSha256",false);hash(r,"fileSha256",true);integer(r,"fileBytes",CanonryAgentJourneyReportParser.MIN_FILE_BYTES,CanonryAgentJourneyReportParser.MAX_FILE_BYTES);
            Instant imported=time(s.importedAt()),observation=nativeTime(s.observationAt()),parsed=time(text(r,"parsedAt")),anchor=nativeTime(text(r,"windowStart"));
            if(!observation.equals(anchor)||anchor.isAfter(imported)||parsed.isAfter(imported))throw invalid();
            String nativeSha=hash(r,"nativeFileSha256",true);
            int nativeBytes=integer(r,"nativeFileBytes",1,CanonryAgentJourneyReportParser.MAX_NATIVE_BYTES);
            String declared=hash(r,"declaredSourceSha256",true),agent=one(r,"reportedAgentId","openai-chatgpt-user"),sourceType=one(r,"reportedSourceType","generic-log"),
                basis=one(r,"reportedCorrelationBasis","ip-ua"),correlation=one(r,"reportedCorrelation","inferred");
            Instant end=nativeTime(text(r,"windowEnd")),first=nativeTime(text(r,"reportedStartedAt")),last=nativeTime(text(r,"reportedEndedAt"));
            int count=integer(r,"reportedEventCount",1,100),errors=integer(r,"reportedErrorCount",0,count);
            if(!end.isAfter(anchor)||end.isAfter(imported)||java.time.Duration.between(anchor,end).compareTo(java.time.Duration.ofDays(7))>0||
                first.isBefore(anchor)||last.isAfter(end)||last.isBefore(first)||((count==1)!=first.equals(last)))throw invalid();
            String expectedBinding=CanonryAgentJourneyReportParser.digest(CanonryAgentJourneyReportParser.BINDING_REVISION,w.toString(),project.toString(),cfg.toString(),text(r,"catalogVersionId"),origin,SOURCE,s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),text(r,"adapterRevision"));
            String expectedDeclaration=CanonryAgentJourneyReportParser.digest("canonry-agent-journey-declaration-v1","1","1","1","1",text(r,"nativeRelease"),nativeSha,Integer.toString(nativeBytes),text(r,"adapterRevision"),declared,agent,sourceType,text(r,"windowStart"),text(r,"windowEnd"),basis,correlation,text(r,"reportedStartedAt"),text(r,"reportedEndedAt"),Integer.toString(count),Integer.toString(errors));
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
