package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import java.time.*;
import java.util.*;
import static ru.adops.app.connector.ga4.Ga4AiReferralCsvParser.*;
import static ru.adops.app.Ga4AiReferralStoredEvaluator.*;

/** Closed new-only stored source/receipt decoder. No coerced or caller-projected JSON, no raw property/rows. */
final class Ga4AiReferralStoredReceiptDecoder {
    private static final Set<String> RECEIPT=Set.of("workspaceId","projectId","configVersionId","catalogVersionId","receiptId",
        "sourceTrust","normalizerRevision","bindingRevision","hostListRevision","expectedOriginSha256","propertyIdSha256","propertyTimezone",
        "currentStartDate","currentEndDate","priorStartDate","priorEndDate","declaredExportedAt","currentEndExclusiveAt","sourceSelection",
        "thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount","confirmSingleWebHostname","confirmSamePropertySessionScopeAndFilters",
        "confirmLandingPathWithoutQueryAndNoSensitiveData","confirmExistingExportNoJoinedRows","parsedAt","rawFileSha256","rawFileBytes","declarationSha256",
        "normalizedSha256","returnedRows","knownReferralPathRows","knownReferralNoPathRows","knownNonReferralRows","unrecognizedSourceRows",
        "coverage","populationCoverageKnown","authorizesMetricPass","rows");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision",
        "bindingRevision","hostListRevision","normalizedSha256","declarationSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust",
        "receiptId","expectedOriginSha256","propertyIdSha256","propertyTimezone","currentStartDate","currentEndDate","priorStartDate","priorEndDate",
        "declaredExportedAt","parsedAt","sourceSelection","thresholding","sampling","dataLossFromOtherRow","declaredProviderRowCount","rawFileSha256",
        "rawFileBytes","returnedRows","knownReferralPathRows","knownReferralNoPathRows","knownNonReferralRows","unrecognizedSourceRows","coverage",
        "populationCoverageKnown","authorizesMetricPass");
    private static final Set<String> ROW=Set.of("ordinal","date","classification","sourceHost","landingKind","landingPathSha256","sessionsState","reportedSessions");
    private static final Set<String> CONFIRMATION=Set.of("importId","previewHash","confirmOwnerUpload","previewCreatedAt","previewExpiresAt","importedAt");
    private static final String TIME="[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,6})?Z";

    static Verified decode(Context context,JsonNode projection){
        exact(projection,Set.of("source","receipt","confirmation"));
        JsonNode c=projection.get("confirmation");exact(c,CONFIRMATION);
        Receipt r=receipt(projection.get("receipt"));
        Confirmed proof=new Confirmed(uuid(c,"importId"),text(c,"previewHash",64),bool(c,"confirmOwnerUpload"),instant(c,"previewCreatedAt"),
            instant(c,"previewExpiresAt"),instant(c,"importedAt"),r);
        return verify(context,snapshot(projection.get("source")),proof);
    }
    static Snapshot snapshot(JsonNode n){
        exact(n,SNAPSHOT);
        Snapshot s=new Snapshot(text(n,"source",64),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion",64),
            text(n,"normalizerRevision",64),text(n,"bindingRevision",64),text(n,"hostListRevision",64),text(n,"normalizedSha256",64),
            text(n,"declarationSha256",64),instant(n,"importedAt"),instant(n,"observationAt"),text(n,"ageBasis",64),
            text(n,"freshness",32),enumeration(n,"sourceTrust",SourceTrust.class),uuid(n,"receiptId"),text(n,"expectedOriginSha256",64),
            text(n,"propertyIdSha256",64),text(n,"propertyTimezone",128),date(n,"currentStartDate"),date(n,"currentEndDate"),date(n,"priorStartDate"),
            date(n,"priorEndDate"),instant(n,"declaredExportedAt"),instant(n,"parsedAt"),enumeration(n,"sourceSelection",SourceSelection.class),
            enumeration(n,"thresholding",QualityDeclaration.class),enumeration(n,"sampling",QualityDeclaration.class),
            enumeration(n,"dataLossFromOtherRow",QualityDeclaration.class),nullableLong(n,"declaredProviderRowCount"),
            text(n,"rawFileSha256",64),integer(n,"rawFileBytes"),integer(n,"returnedRows"),integer(n,"knownReferralPathRows"),
            integer(n,"knownReferralNoPathRows"),integer(n,"knownNonReferralRows"),integer(n,"unrecognizedSourceRows"),enumeration(n,"coverage",Coverage.class),
            bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"));
        validateSnapshot(s);return s;
    }
    /** Wire-only receipt construction; caller must use decode/context proof for semantic verification. */
    private static Receipt receipt(JsonNode n){
        exact(n,RECEIPT);
        JsonNode array=n.get("rows");if(!array.isArray()||array.size()>MAX_ROWS)throw invalid();
        List<Row> rows=new ArrayList<>(array.size());
        for(JsonNode row:array){
            exact(row,ROW);
            rows.add(new Row(integer(row,"ordinal"),date(row,"date"),enumeration(row,"classification",Classification.class),
                nullableText(row,"sourceHost",253),nullableEnum(row,"landingKind",LandingKind.class),nullableText(row,"landingPathSha256",64),
                enumeration(row,"sessionsState",SessionsState.class),nullableLong(row,"reportedSessions")));
        }
        try{
            return new Receipt(uuid(n,"workspaceId"),uuid(n,"projectId"),uuid(n,"configVersionId"),text(n,"catalogVersionId",128),
                uuid(n,"receiptId"),enumeration(n,"sourceTrust",SourceTrust.class),text(n,"normalizerRevision",64),text(n,"bindingRevision",64),
                text(n,"hostListRevision",64),text(n,"expectedOriginSha256",64),text(n,"propertyIdSha256",64),text(n,"propertyTimezone",128),
                date(n,"currentStartDate"),date(n,"currentEndDate"),date(n,"priorStartDate"),date(n,"priorEndDate"),
                instant(n,"declaredExportedAt"),instant(n,"currentEndExclusiveAt"),enumeration(n,"sourceSelection",SourceSelection.class),
                enumeration(n,"thresholding",QualityDeclaration.class),enumeration(n,"sampling",QualityDeclaration.class),
                enumeration(n,"dataLossFromOtherRow",QualityDeclaration.class),nullableLong(n,"declaredProviderRowCount"),
                bool(n,"confirmSingleWebHostname"),bool(n,"confirmSamePropertySessionScopeAndFilters"),bool(n,"confirmLandingPathWithoutQueryAndNoSensitiveData"),
                bool(n,"confirmExistingExportNoJoinedRows"),instant(n,"parsedAt"),text(n,"rawFileSha256",64),integer(n,"rawFileBytes"),
                text(n,"declarationSha256",64),text(n,"normalizedSha256",64),integer(n,"returnedRows"),integer(n,"knownReferralPathRows"),
                integer(n,"knownReferralNoPathRows"),integer(n,"knownNonReferralRows"),integer(n,"unrecognizedSourceRows"),
                enumeration(n,"coverage",Coverage.class),bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"),rows);
        }catch(RuntimeException e){throw invalid();}
    }
    private static void exact(JsonNode n,Set<String> keys){
        if(n==null||!n.isObject()||n.size()!=keys.size()||!keys.stream().allMatch(n::has))throw invalid();
    }
    private static String text(JsonNode n,String key,int max){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw invalid();return v.textValue();
    }
    private static String nullableText(JsonNode n,String key,int max){
        JsonNode v=n.get(key);if(v==null)throw invalid();return v.isNull()?null:text(n,key,max);
    }
    private static boolean bool(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();
    }
    private static int integer(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();
    }
    private static Long nullableLong(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null)throw invalid();if(v.isNull())return null;
        if(!v.isIntegralNumber()||!v.canConvertToLong()||v.longValue()<0||v.longValue()>MAX_INTEGER)throw invalid();return v.longValue();
    }
    private static UUID uuid(JsonNode n,String key){
        try{String s=text(n,key,36);UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw invalid();return u;}
        catch(RuntimeException e){throw invalid();}
    }
    private static Instant instant(JsonNode n,String key){
        try{
            String s=text(n,key,64);if(!s.matches(TIME))throw invalid();
            LocalDateTime t=LocalDateTime.parse(s.substring(0,s.length()-1));
            if(t.getYear()<1970||t.getYear()>9999)throw invalid();return t.toInstant(ZoneOffset.UTC);
        }catch(RuntimeException e){throw invalid();}
    }
    private static LocalDate date(JsonNode n,String key){
        try{String s=text(n,key,10);if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw invalid();
            LocalDate d=LocalDate.parse(s);if(d.getYear()<1970||d.getYear()>9999)throw invalid();return d;
        }catch(RuntimeException e){throw invalid();}
    }
    private static <T extends Enum<T>> T enumeration(JsonNode n,String key,Class<T> cls){
        try{return Enum.valueOf(cls,text(n,key,64));}catch(RuntimeException e){throw invalid();}
    }
    private static <T extends Enum<T>> T nullableEnum(JsonNode n,String key,Class<T> cls){
        JsonNode v=n.get(key);if(v==null)throw invalid();return v.isNull()?null:enumeration(n,key,cls);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored GA4 AI referral projection");}
}
