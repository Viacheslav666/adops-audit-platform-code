package ru.adops.domain;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class CatalogSnapshotTest {
    static CatalogRule row(String id,CatalogRule.Mode mode) {
        return new CatalogRule(id,"section","title","level","cadence","source",mode,CatalogRule.Readiness.UNIMPLEMENTED,"","","","","","example");
    }
    @Test void baselineCountsAndDuplicateAreValidated() {
        var rows=new ArrayList<CatalogRule>();
        int i=0;
        for(var mode: CatalogRule.Mode.values()) {
            int n=switch(mode) {case AUTO->55;case PARTIAL->112;case MANUAL->1;case UNCLASSIFIED->16;};
            for(int j=0;j<n;j++) rows.add(row("M-"+ ++i,mode));
        }
        assertEquals(184,new CatalogSnapshot(CatalogSnapshot.BASELINE,rows).rules().size());
        rows.set(1,rows.getFirst());
        assertThrows(IllegalArgumentException.class,()->new CatalogSnapshot(CatalogSnapshot.BASELINE,rows));
    }
    @Test void rejectsInvalidMetadata() {
        assertThrows(IllegalArgumentException.class, () -> row("invalid",CatalogRule.Mode.AUTO));
        assertThrows(IllegalArgumentException.class, () -> new CatalogRule("M-01","section","title",null,"cadence","source",CatalogRule.Mode.AUTO,CatalogRule.Readiness.UNIMPLEMENTED,"","","","","","example"));
    }
    @Test void rejectsEmptyCatalog() {
        assertThrows(IllegalArgumentException.class,()->new CatalogSnapshot(CatalogSnapshot.BASELINE,List.of()));
    }
}
