package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.browser.BrowserComparisonReportParser;
import java.time.*;
import java.util.*;
import static ru.adops.app.BrowserComparisonStoredEvaluator.*;

/** Decode exact SQL-authoritative V042 envelope. SQL verifies the hidden actor/key-bound proof digests. */
final class BrowserComparisonStoredReceiptDecoder {
    private static final Set<String> ENVELOPE=Set.of("source","receipt","proof");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision",
        "normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","receipt");
    private static final Set<String> PROOF=Set.of("previewId","previewCreatedAt","previewExpiresAt","previewHash","importCreatedAt","requestSha256");
    private static final Set<String> SUMMARY=Set.of("workspaceId","projectId","configVersionId","catalogVersionId","receiptId","sourceTrust","normalizerRevision","bindingRevision","expectedOriginSha256","bindingSha256","rawFileSha256","rawFileBytes","declarationSha256","normalizedSha256","parsedAt","confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials","confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit","capturedStartAt","capturedEndAt","browserFamily","browserVersion","runSha256","releaseSha256","locale","region","contextSha256","groupsReturned","capturedProfiles","notCapturedProfiles","failedProfiles","navigationErrorProfiles","timeoutProfiles","blockedProfiles","redirectedProfiles","pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible","mobileWidthMeasuredProfiles","titleMeasuredProfiles","mainTextMeasuredProfiles","h1MeasuredProfiles","canonicalMeasuredProfiles","populationCoverageKnown","authorizesMetricPass","historicalReleaseVerified","captureProvenanceVerified");
    private static final List<String> CONFIRM=List.of("confirmExistingOwnerReport","confirmPublicNonSensitiveTargetsAndNoCredentials",
        "confirmNoLiveCollectionRequested","confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit");
    private static final List<String> FALSE_FLAGS=List.of("populationCoverageKnown","authorizesMetricPass","historicalReleaseVerified","captureProvenanceVerified");
    private BrowserComparisonStoredReceiptDecoder(){}
    static Snapshot snapshot(JsonNode n){
        try{
            shape(n,SNAPSHOT);
            var s=new Snapshot(text(n,"source"),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion"),text(n,"normalizerRevision"),
                text(n,"bindingRevision"),text(n,"normalizedSha256"),text(n,"importedAt"),text(n,"observationAt"),text(n,"ageBasis"),
                text(n,"freshness"),text(n,"sourceTrust"),n.get("receipt"));
            validateSnapshot(s);return s;
        }catch(RuntimeException e){throw invalid();}
    }
    static Verified decode(Context context,JsonNode n){
        try{
            if(context==null)throw invalid();shape(n,ENVELOPE);
            var s=snapshot(n.get("source"));
            var r=BrowserComparisonReportParser.decodeReceipt(n.get("receipt"));
            var p=n.get("proof");shape(p,PROOF);
            var proof=new Proof(uuid(p,"previewId"),text(p,"previewCreatedAt"),text(p,"previewExpiresAt"),text(p,"previewHash"),
                text(p,"importCreatedAt"),text(p,"requestSha256"));
            return new Verified(context,s,r,proof);
        }catch(RuntimeException e){throw invalid();}
    }
    static Verified decodeV12(Context context,JsonNode n){
        var verified=decode(context,n);validateSnapshotV12(verified.snapshot());return verified;
    }
    static void validateSnapshotV12(Snapshot s){
        validateSnapshot(s);requiredSha(s.receipt(),"expectedOriginSha256",true);
    }
    static void validateSnapshot(Snapshot s){
        try{
            if(s==null||!SOURCE.equals(s.source())||s.importId()==null||s.configVersionId()==null||!SOURCE_VERSION.equals(s.sourceVersion())||
                !BrowserComparisonReportParser.NORMALIZER_REVISION.equals(s.normalizerRevision())||!BrowserComparisonReportParser.BINDING_REVISION.equals(s.bindingRevision())||
                !sha(s.normalizedSha256())||!AGE_BASIS.equals(s.ageBasis())||!Set.of("FRESH","STALE").contains(s.freshness())||
                !BrowserComparisonReportParser.SOURCE_TRUST.equals(s.sourceTrust()))throw invalid();
            JsonNode r=s.receipt();shape(r,SUMMARY);
            UUID ws=uuid(r,"workspaceId"),project=uuid(r,"projectId"),cfg=uuid(r,"configVersionId"),receiptId=uuid(r,"receiptId");
            if(!s.configVersionId().equals(cfg)||s.importId().equals(receiptId)||!BrowserComparisonReportParser.CATALOG.equals(text(r,"catalogVersionId"))||
                !s.sourceTrust().equals(text(r,"sourceTrust"))||!s.normalizerRevision().equals(text(r,"normalizerRevision"))||
                !s.bindingRevision().equals(text(r,"bindingRevision"))||!s.normalizedSha256().equals(text(r,"normalizedSha256"))||
                !s.observationAt().equals(text(r,"capturedEndAt"))||!"CHROMIUM".equals(text(r,"browserFamily")))throw invalid();
            String origin=requiredSha(r,"expectedOriginSha256",true),binding=requiredSha(r,"bindingSha256",false),
                declaration=requiredSha(r,"declarationSha256",false);
            requiredSha(r,"normalizedSha256",false);requiredSha(r,"rawFileSha256",true);
            integer(r,"rawFileBytes",1,BrowserComparisonReportParser.MAX_FILE_BYTES);
            for(String key:CONFIRM)if(!bool(r,key))throw invalid();for(String key:FALSE_FLAGS)if(bool(r,key))throw invalid();
            Instant imported=time(s.importedAt()),observation=time(s.observationAt()),parsed=time(text(r,"parsedAt")),
                start=time(text(r,"capturedStartAt")),end=time(text(r,"capturedEndAt"));
            if(!observation.equals(end)||start.isAfter(end)||end.isAfter(imported)||parsed.isAfter(imported)||
                Duration.between(start,end).compareTo(Duration.ofHours(24))>0)throw invalid();
            String version=nullableText(r,"browserVersion"),run=requiredSha(r,"runSha256",false),release=nullableSha(r,"releaseSha256"),
                locale=nullableText(r,"locale"),region=nullableText(r,"region"),context=nullableSha(r,"contextSha256");
            if(version!=null&&(version.length()>64||!version.matches("[0-9]+(?:\\.[0-9]+)*"))||
                locale!=null&&!locale.matches("[a-z]{2}(?:-[A-Z]{2})?")||region!=null&&!BrowserComparisonReportParser.regions().contains(region))throw invalid();
            int groups=integer(r,"groupsReturned",1,50),captured=integer(r,"capturedProfiles",1,200),notCaptured=integer(r,"notCapturedProfiles",0,200),
                failed=integer(r,"failedProfiles",0,200),nav=integer(r,"navigationErrorProfiles",0,200),timeout=integer(r,"timeoutProfiles",0,200),
                blocked=integer(r,"blockedProfiles",0,200),redirected=integer(r,"redirectedProfiles",0,200);
            if(captured+notCaptured+failed!=groups*4||failed!=nav+timeout+blocked+redirected)throw invalid();
            for(String key:List.of("pairDesktopMobile360Eligible","pairDesktopMobile390Eligible","pairDesktopJsToggleEligible")){
                int pair=integer(r,key,0,Math.min(groups,captured/2));if(pair>0&&(version==null||release==null||locale==null||region==null||context==null))throw invalid();
            }
            integer(r,"mobileWidthMeasuredProfiles",0,Math.min(groups*2,captured));
            for(String key:List.of("titleMeasuredProfiles","mainTextMeasuredProfiles","h1MeasuredProfiles","canonicalMeasuredProfiles"))integer(r,key,0,captured);
            String expectedBinding=BrowserComparisonReportParser.digest("browser-comparison-binding-v1",ws.toString(),project.toString(),cfg.toString(),
                text(r,"catalogVersionId"),origin,s.bindingRevision(),s.normalizerRevision(),s.sourceTrust());
            String expectedDeclaration=BrowserComparisonReportParser.digest("browser-comparison-declaration-v1",binding,"true","true","true","true",
                text(r,"capturedStartAt"),text(r,"capturedEndAt"),text(r,"browserFamily"),version,run,release,locale,region,context);
            if(!binding.equals(expectedBinding)||!declaration.equals(expectedDeclaration))throw invalid();
            // The complete normalized digest and all exact derived counts/flags require the full groups.
            // These are independently verified by the mandatory full loader decoder before evaluation or history projection.
        }catch(RuntimeException e){throw invalid();}
    }
    private static void shape(JsonNode n,Set<String> keys){if(n==null||!n.isObject()||n.size()!=keys.size()||keys.stream().anyMatch(k->!n.has(k)))throw invalid();}
    private static String text(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isTextual()||v.textValue().isEmpty())throw invalid();return v.textValue();}
    private static String nullableText(JsonNode n,String k){var v=n.get(k);if(v==null)throw invalid();return v.isNull()?null:text(n,k);}
    private static String requiredSha(JsonNode n,String k,boolean nonempty){String v=text(n,k);if(nonempty?!nonemptySha(v):!sha(v))throw invalid();return v;}
    private static String nullableSha(JsonNode n,String k){String v=nullableText(n,k);if(v!=null&&!sha(v))throw invalid();return v;}
    private static UUID uuid(JsonNode n,String k){String v=text(n,k);UUID u=UUID.fromString(v);if(!u.toString().equals(v))throw invalid();return u;}
    private static int integer(JsonNode n,String k,int min,int max){var v=n.get(k);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<min||v.intValue()>max)throw invalid();return v.intValue();}
    private static boolean bool(JsonNode n,String k){var v=n.get(k);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();}
}
