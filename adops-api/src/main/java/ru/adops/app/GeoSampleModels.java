package ru.adops.app;

import java.time.*;
import java.util.*;
import static ru.adops.app.ElmoLocalGeoSample.*;

/** Request-only values and server-admin binding. No provider credential or transport capability. */
final class GeoSampleModels {
    private GeoSampleModels(){}
    static boolean sha(String x){return x!=null&&x.matches("[0-9a-f]{64}");}
    record CurrentBinding(UUID connectorId,String bindingRevision,String providerOrganizationId,String providerBrandId,UUID providerPromptId,String expectedDomain){
        CurrentBinding{
            if(connectorId==null||!sha(bindingRevision)||providerOrganizationId==null||!providerOrganizationId.matches("[A-Za-z0-9_-]{1,128}")
                ||providerBrandId==null||!providerBrandId.matches("[A-Za-z0-9_-]{1,128}")||providerPromptId==null||expectedDomain==null)
                throw new IllegalArgumentException("Invalid stored GEO binding");
        }
        @Override public String toString(){return "CurrentGeoBinding[redacted]";}
    }
    private static final Comparator<CellKey> ORDER=Comparator.comparing(CellKey::model).thenComparing(CellKey::provider)
        .thenComparing(CellKey::country,Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(CellKey::webSearchEnabled);
    record Selection(UUID configVersionId,UUID connectorId,String bindingRevision,Instant windowStart,Instant windowEnd,Declarations declarations,List<CellPlan> cells){
        Selection {
            if(configVersionId==null||connectorId==null||!sha(bindingRevision)||windowStart==null||windowEnd==null
                ||!windowEnd.isAfter(windowStart)||Duration.between(windowStart,windowEnd).compareTo(Duration.ofDays(90))>0
                ||declarations==null||cells==null||cells.isEmpty()||cells.size()>MAX_CELLS)
                throw new IllegalArgumentException("Invalid stored GEO selection");
            int expected=0;var selected=new HashSet<UUID>();var ordered=new TreeMap<CellKey,CellPlan>(ORDER);
            for(CellPlan cell:cells){
                if(cell==null||ordered.put(cell.key(),cell)!=null)throw new IllegalArgumentException("Duplicate GEO cell");
                expected+=cell.expectedCount();
                for(UUID source:cell.selectedImportIds())if(!selected.add(source))throw new IllegalArgumentException("Duplicate GEO source");
            }
            if(expected>MAX_SELECTED||selected.isEmpty()||selected.size()>MAX_SELECTED)throw new IllegalArgumentException("Invalid stored GEO count");
            cells=List.copyOf(ordered.values());
        }
    }
}
