package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import java.time.*;
import java.util.*;
import static ru.adops.app.connector.lighthouse.LighthouseNativeReportParser.*;
import static ru.adops.app.LighthouseStoredEvaluator.*;

/** Strict exact V8-only SQL projection decoder; never coerce legacy, extra/raw or caller-projected JSON into evidence. */
final class LighthouseStoredReceiptDecoder {
    private static final Set<String> RECEIPT=Set.of("normalizerRevision","sourceVersion","sourceTrust","workspaceId","projectId","configVersionId",
        "catalogVersionId","expectedDomain","declaredOrigin","pageUrlSha256","observedAt","rawFileSha256","rawFileBytes","formFactor",
        "configuredViewport","populationCoverageKnown","authorizesMetricPass","audits","normalizedSha256");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision",
        "normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","expectedDomain","declaredOrigin","pageUrlSha256",
        "rawFileSha256","rawFileBytes","formFactor","configuredViewport","lighthouseAudits","populationCoverageKnown","authorizesMetricPass");
    private static final Set<String> AUDIT=Set.of("auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount","items");
    private static final Set<String> META=Set.of("auditKind","state","reportedItemCount","retainedItemCount","omittedZeroCount","omittedUnsupportedCount","omittedLimitCount");
    private static final Set<String> ITEM=Set.of("ordinal","resourceUrlSha256","totalBytes","wastedBytes");
    private static final Set<String> VIEWPORT=Set.of("width","height","dprMilli");
    private static final Set<String> CONFIRMATION=Set.of("importId","previewHash","confirmOwnerUpload","confirmExistingOwnerReport","previewCreatedAt","previewExpiresAt","importedAt");
    private static final String TIME="[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](?:\\.[0-9]{1,6})?Z";

    static Verified decode(Context context,JsonNode projection){
        exact(projection,Set.of("source","receipt","confirmation"));
        JsonNode confirmation=projection.get("confirmation");exact(confirmation,CONFIRMATION);
        Receipt r=receipt(projection.get("receipt"));
        Confirmed proof=new Confirmed(uuid(confirmation,"importId"),text(confirmation,"previewHash",64),bool(confirmation,"confirmOwnerUpload"),
            bool(confirmation,"confirmExistingOwnerReport"),instant(confirmation,"previewCreatedAt"),instant(confirmation,"previewExpiresAt"),
            instant(confirmation,"importedAt"),r);
        return verify(context,snapshot(projection.get("source")),proof);
    }
    static Snapshot snapshot(JsonNode n){
        exact(n,SNAPSHOT);
        JsonNode list=n.get("lighthouseAudits");if(!list.isArray()||list.size()!=3)throw invalid();
        var meta=new ArrayList<AuditMeta>(3);
        for(JsonNode a:list)meta.add(auditMeta(a,META));
        Snapshot snapshot=new Snapshot(text(n,"source",32),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion",64),text(n,"normalizerRevision",64),
            text(n,"bindingRevision",64),text(n,"normalizedSha256",64),instant(n,"importedAt"),instant(n,"observationAt"),
            text(n,"ageBasis",64),text(n,"freshness",32),text(n,"sourceTrust",64),text(n,"expectedDomain",253),enumeration(n,"declaredOrigin",DeclaredOrigin.class),
            text(n,"pageUrlSha256",64),text(n,"rawFileSha256",64),integer(n,"rawFileBytes"),text(n,"formFactor",16),viewport(n.get("configuredViewport")),
            meta,bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"));
        validateSnapshot(snapshot);return snapshot;
    }
    static Receipt receipt(JsonNode n){
        exact(n,RECEIPT);
        JsonNode list=n.get("audits");if(!list.isArray()||list.size()!=3)throw invalid();
        var audits=new ArrayList<AuditSummary>(3);
        try{
            for(JsonNode a:list){
                AuditMeta meta=auditMeta(a,AUDIT);
                JsonNode rows=a.get("items");if(!rows.isArray()||rows.size()>MAX_RETAINED_ITEMS)throw invalid();
                var items=new ArrayList<Item>(rows.size());
                for(JsonNode row:rows){
                    exact(row,ITEM);
                    items.add(new Item(integer(row,"ordinal"),text(row,"resourceUrlSha256",64),integer(row,"totalBytes"),integer(row,"wastedBytes")));
                }
                audits.add(new AuditSummary(meta.auditKind(),meta.state(),meta.reportedItemCount(),meta.retainedItemCount(),meta.omittedZeroCount(),
                    meta.omittedUnsupportedCount(),meta.omittedLimitCount(),items));
            }
            return new Receipt(text(n,"normalizerRevision",64),text(n,"sourceVersion",64),text(n,"sourceTrust",64),uuid(n,"workspaceId"),uuid(n,"projectId"),
                uuid(n,"configVersionId"),text(n,"catalogVersionId",128),text(n,"expectedDomain",253),enumeration(n,"declaredOrigin",DeclaredOrigin.class),
                text(n,"pageUrlSha256",64),instant(n,"observedAt"),text(n,"rawFileSha256",64),integer(n,"rawFileBytes"),text(n,"formFactor",16),
                viewport(n.get("configuredViewport")),bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"),audits,text(n,"normalizedSha256",64));
        }catch(RuntimeException e){throw invalid();}
    }
    private static AuditMeta auditMeta(JsonNode n,Set<String> fields){
        exact(n,fields);
        return new AuditMeta(enumeration(n,"auditKind",AuditKind.class),enumeration(n,"state",State.class),
            nullableInt(n,"reportedItemCount"),nullableInt(n,"retainedItemCount"),nullableInt(n,"omittedZeroCount"),
            nullableInt(n,"omittedUnsupportedCount"),nullableInt(n,"omittedLimitCount"));
    }
    private static ConfiguredViewport viewport(JsonNode n){
        exact(n,VIEWPORT);
        try{return new ConfiguredViewport(integer(n,"width"),integer(n,"height"),integer(n,"dprMilli"));}
        catch(RuntimeException e){throw invalid();}
    }
    private static void exact(JsonNode n,Set<String> keys){
        if(n==null||!n.isObject()||n.size()!=keys.size()||!keys.stream().allMatch(n::has))throw invalid();
    }
    private static String text(JsonNode n,String key,int max){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw invalid();return v.textValue();
    }
    private static boolean bool(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();
    }
    private static int integer(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();
    }
    private static Integer nullableInt(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null)throw invalid();if(v.isNull())return null;return integer(n,key);
    }
    private static UUID uuid(JsonNode n,String key){
        try{String s=text(n,key,36);UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw invalid();return u;}
        catch(RuntimeException e){throw invalid();}
    }
    private static Instant instant(JsonNode n,String key){
        try{
            String s=text(n,key,64);if(!s.matches(TIME))throw invalid();
            LocalDateTime time=LocalDateTime.parse(s.substring(0,s.length()-1));
            if(time.getYear()<1970||time.getYear()>9999)throw invalid();
            return time.toInstant(ZoneOffset.UTC);
        }catch(RuntimeException e){throw invalid();}
    }
    private static <T extends Enum<T>> T enumeration(JsonNode n,String key,Class<T> cls){
        try{return Enum.valueOf(cls,text(n,key,64));}catch(RuntimeException e){throw invalid();}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored Lighthouse projection");}
}
