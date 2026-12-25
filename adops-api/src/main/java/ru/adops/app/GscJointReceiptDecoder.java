package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.gsc.GscQueryPageDayCsvParser.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static ru.adops.app.GscJointStoredEvaluator.*;

/** Strict typed boundary for the exact internal V035 joint SQL projection. No generic JSON coercion. */
final class GscJointReceiptDecoder {
    private static final Set<String> RECEIPT=Set.of("revision","sourceVersion","sourceTrust","workspaceId","projectId","configVersionId",
        "catalogVersionId","expectedDomain","propertyKind","sitePropertySha256","dateStart","dateEnd","sourceTimeZone","searchType","scope",
        "dataStateDeclared","country","device","grain","confirmOnlyDeclaredFilters","csvFormatRevision","reportedCtrConsistencyVerified",
        "coverage","populationCoverageKnown","authorizesMetricPass","rawFileSha256","rawFileBytes","rowCount","retainedRowCount","rows","normalizedSha256");
    private static final Set<String> ROW=Set.of("ordinal","date","querySha256","urlSha256","country","device","clicks","impressions","ctr","position","zeroEncoded");
    private static final Set<String> SNAPSHOT=Set.of("source","importId","configVersionId","sourceVersion","normalizerRevision","bindingRevision",
        "normalizedSha256","importedAt","observationAt","ageBasis","freshness","sourceTrust","propertySha256","expectedDomain","propertyKind",
        "searchType","scope","startDate","endDate","country","device","ownerDeclaredFinal","sourceTimeZone","grain","dataStateDeclared",
        "confirmOnlyDeclaredFilters","csvFormatRevision","reportedCtrConsistencyVerified","populationCoverageKnown","authorizesMetricPass");

    /** Caller must parse SQL JSON using exact BigDecimal floating nodes, never lossy binary floating coercion. */
    static Verified decode(Context context,JsonNode projection){
        exact(projection,Set.of("source","receipt","confirmation"));
        JsonNode confirmation=projection.get("confirmation");
        exact(confirmation,Set.of("importId","previewHash","confirmOwnerUpload","previewCreatedAt","importedAt"));
        Receipt r=receipt(projection.get("receipt"));
        Confirmed confirmed=new Confirmed(uuid(confirmation,"importId"),text(confirmation,"previewHash",64),bool(confirmation,"confirmOwnerUpload"),
            instant(confirmation,"previewCreatedAt"),instant(confirmation,"importedAt"),r);
        return verify(context,snapshot(projection.get("source")),confirmed);
    }
    static Snapshot snapshot(JsonNode n){
        exact(n,SNAPSHOT);
        return new Snapshot(text(n,"source",32),uuid(n,"importId"),uuid(n,"configVersionId"),text(n,"sourceVersion",64),
            text(n,"normalizerRevision",64),text(n,"bindingRevision",64),text(n,"normalizedSha256",64),
            instant(n,"importedAt"),instant(n,"observationAt"),text(n,"ageBasis",64),text(n,"freshness",32),text(n,"sourceTrust",64),
            text(n,"propertySha256",64),text(n,"expectedDomain",253),text(n,"propertyKind",32),text(n,"searchType",16),text(n,"scope",16),
            date(n,"startDate"),date(n,"endDate"),text(n,"country",3),text(n,"device",16),bool(n,"ownerDeclaredFinal"),text(n,"sourceTimeZone",64),
            text(n,"grain",64),text(n,"dataStateDeclared",16),bool(n,"confirmOnlyDeclaredFilters"),text(n,"csvFormatRevision",64),
            bool(n,"reportedCtrConsistencyVerified"),bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"));
    }
    static Receipt receipt(JsonNode n){
        exact(n,RECEIPT);
        JsonNode list=n.get("rows");if(!list.isArray()||list.size()>1000)throw invalid();
        var rows=new ArrayList<Row>(list.size());
        for(JsonNode row:list){
            exact(row,ROW);JsonNode zero=row.get("zeroEncoded");if(!zero.isArray()||zero.size()>4)throw invalid();
            var markers=new ArrayList<Metric>(zero.size());
            for(JsonNode item:zero){
                if(!item.isTextual())throw invalid();try{markers.add(Metric.valueOf(item.textValue()));}catch(RuntimeException e){throw invalid();}
            }
            rows.add(new Row(integer(row,"ordinal"),date(row,"date"),text(row,"querySha256",64),text(row,"urlSha256",64),
                text(row,"country",3),enumeration(row,"device",Device.class),number(row,"clicks"),number(row,"impressions"),
                decimal(row,"ctr"),decimal(row,"position"),markers));
        }
        try{
            return new Receipt(text(n,"revision",64),text(n,"sourceVersion",64),text(n,"sourceTrust",64),
                uuid(n,"workspaceId"),uuid(n,"projectId"),uuid(n,"configVersionId"),text(n,"catalogVersionId",128),
                text(n,"expectedDomain",253),enumeration(n,"propertyKind",PropertyKind.class),text(n,"sitePropertySha256",64),
                date(n,"dateStart"),date(n,"dateEnd"),text(n,"sourceTimeZone",64),text(n,"searchType",16),text(n,"scope",16),
                text(n,"dataStateDeclared",16),text(n,"country",3),enumeration(n,"device",Device.class),text(n,"grain",64),
                bool(n,"confirmOnlyDeclaredFilters"),text(n,"csvFormatRevision",64),bool(n,"reportedCtrConsistencyVerified"),text(n,"coverage",64),
                bool(n,"populationCoverageKnown"),bool(n,"authorizesMetricPass"),text(n,"rawFileSha256",64),integer(n,"rawFileBytes"),
                integer(n,"rowCount"),integer(n,"retainedRowCount"),rows,text(n,"normalizedSha256",64));
        }catch(RuntimeException e){throw invalid();}
    }
    private static void exact(JsonNode n,Set<String> fields){
        if(n==null||!n.isObject()||n.size()!=fields.size()||!fields.stream().allMatch(n::has))throw invalid();
    }
    private static String text(JsonNode n,String key,int max){
        JsonNode v=n.get(key);if(v==null||!v.isTextual()||v.textValue().isBlank()||v.textValue().length()>max)throw invalid();
        return v.textValue();
    }
    private static boolean bool(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isBoolean())throw invalid();return v.booleanValue();
    }
    private static int integer(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null||!v.isIntegralNumber()||!v.canConvertToInt())throw invalid();return v.intValue();
    }
    private static Long number(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null)throw invalid();if(v.isNull())return null;
        if(!v.isIntegralNumber()||!v.canConvertToLong())throw invalid();return v.longValue();
    }
    private static BigDecimal decimal(JsonNode n,String key){
        JsonNode v=n.get(key);if(v==null)throw invalid();if(v.isNull())return null;
        // Exact SQL JSONB number path only. Never accept FloatNode/DoubleNode or textual values.
        if(!v.isIntegralNumber()&&!v.isBigDecimal())throw invalid();
        BigDecimal value=v.decimalValue();
        if(value.precision()>16||value.scale()>8||value.scale() < -6)throw invalid();
        return value;
    }
    private static UUID uuid(JsonNode n,String key){
        try{String s=text(n,key,36);UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw invalid();return u;}
        catch(RuntimeException e){throw invalid();}
    }
    private static LocalDate date(JsonNode n,String key){
        try{String s=text(n,key,10);if(!s.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))throw invalid();LocalDate d=LocalDate.parse(s);if(d.getYear()<1)throw invalid();return d;}
        catch(RuntimeException e){throw invalid();}
    }
    private static Instant instant(JsonNode n,String key){
        // PostgreSQL may serialize timestamps in an explicit offset; normalize only the time representation.
        try{return OffsetDateTime.parse(text(n,key,64)).toInstant();}catch(RuntimeException e){throw invalid();}
    }
    private static <T extends Enum<T>> T enumeration(JsonNode n,String key,Class<T> cls){
        try{return Enum.valueOf(cls,text(n,key,32));}catch(RuntimeException e){throw invalid();}
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid stored joint GSC projection");}
}
