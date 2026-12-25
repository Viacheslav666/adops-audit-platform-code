package ru.adops.domain.audit;

import org.junit.jupiter.api.Test;

class StaticStructureEvidenceTest {
    @Test void relative(){StaticStructureEvidenceFixture.relative();}
    @Test void sitemap(){StaticStructureEvidenceFixture.sitemap();}
    @Test void path(){StaticStructureEvidenceFixture.path();}
    @Test void anchors(){StaticStructureEvidenceFixture.anchors();}
    @Test void breadcrumbs(){StaticStructureEvidenceFixture.breadcrumbs();}
    @Test void images(){StaticStructureEvidenceFixture.images();}
    @Test void hidden(){StaticStructureEvidenceFixture.hidden();}
    @Test void external(){StaticStructureEvidenceFixture.external();}
    @Test void hreflang(){StaticStructureEvidenceFixture.hreflang();}
    @Test void snippet(){StaticStructureEvidenceFixture.snippet();}
    @Test void signals(){StaticStructureEvidenceFixture.signals();}
    @Test void limits(){StaticStructureEvidenceFixture.limits();}
}
