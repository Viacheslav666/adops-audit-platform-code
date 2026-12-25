package ru.adops.app;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.PlanOnlyModels.*;

class PlanOnlyValidationTest {
    @Test void configValidatedLocallyWithoutNetwork() {
        var config=new Config("HTTPS://EXAMPLE.COM","CY","en","DESKTOP","UTC",100,4);
        assertEquals("https://example.com/",PlanOnlyValidation.config(config).siteUrl());
        for(String url:List.of("file:///etc/passwd","http://127.0.0.1/","http://example.local/","https://user@example.com/","https://example.com:444/"))
            assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.config(new Config(url,"CY","en","DESKTOP","UTC",100,4)));
        assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.config(new Config("https://example.com","ZZ","en","DESKTOP","UTC",100,4)));
        assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.config(new Config("https://example.com","CY","en","DESKTOP","wrong",100,4)));
    }
    @Test void keysAndRuleSelection() {
        assertEquals(List.of("A","B"),PlanOnlyValidation.ids(List.of("B","A")));
        assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.ids(List.of("A","A")));
        assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.ids(List.of()));
        assertThrows(PlanOnlyProblem.class,()->PlanOnlyValidation.key("small"));
        assertEquals("unique-key-123456",PlanOnlyValidation.key("unique-key-123456"));
    }
}
