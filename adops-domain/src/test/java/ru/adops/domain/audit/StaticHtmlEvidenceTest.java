package ru.adops.domain.audit;
import org.junit.jupiter.api.Test;
class StaticHtmlEvidenceTest {
    @Test void hsts(){StaticHtmlEvidenceFixture.hsts();}
    @Test void bytesAndIcons(){StaticHtmlEvidenceFixture.bytesAndIcons();}
    @Test void comments(){StaticHtmlEvidenceFixture.comments();}
    @Test void encoding(){StaticHtmlEvidenceFixture.encoding();}
    @Test void keywords(){StaticHtmlEvidenceFixture.keywords();}
    @Test void schema(){StaticHtmlEvidenceFixture.schema();}
    @Test void parserCaps(){StaticHtmlEvidenceFixture.parserCaps();}
}
