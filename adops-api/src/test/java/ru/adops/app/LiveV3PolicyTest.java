package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveV3PolicyTest {
    private static final String URL="https://example.com/",ALIAS="https://example.com/index.php";
    private final ObjectMapper json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private final LiveV3Policy compiler=new LiveV3Policy(json);
    private Input input(List<PolicyInput> prior){return new Input(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),UUID.randomUUID(),CatalogSnapshot.BASELINE,
        Set.of(URL,ALIAS),Set.of("X-01","M-37","M-04"),prior);}
    @Test void staticOnlyAndSharedExactRootNoExtraAcquisition()throws Exception{
        var i=input(List.of(new PolicyInput("M-04",null,null,List.of(new Pair(ALIAS,URL)),null,null,null,null,null,null)));
        var p=json.readTree("""
            [{"ruleId":"M-37","targets":[{"url":"https://example.com/index.php","prohibitKeywordLists":true}]},
             {"ruleId":"X-01","targets":[{"url":"https://example.com/","requireIncludeSubdomains":true,"minHstsSeconds":31536000}]}]
            """);
        var f=compiler.freeze(i,p);assertEquals(2,f.roots().size());assertEquals(0,f.roots().getFirst().maxRedirects());assertEquals(3,f.roots().getLast().maxRedirects());
        assertEquals(f.rules(),compiler.restore(i,f.rules(),f.roots()).rules());
        var guard=LiveV3Policy.guardFor(f,UUID.randomUUID(),"b".repeat(64),1,1000,1000);assertEquals(Set.of(java.net.URI.create(URL)),guard.targets());
        var only=compiler.freeze(input(List.of()),p);assertEquals(2,only.roots().size());assertTrue(only.roots().stream().allMatch(x->x.maxRedirects()==0));
    }
    @Test void strictStaticVariantAndScopeReject()throws Exception{
        var i=input(List.of());
        for(String invalid:List.of(
            "[{\"ruleId\":\"X-01\",\"targets\":[{\"url\":\"https://other.invalid/\",\"minHstsSeconds\":1,\"requireIncludeSubdomains\":true}]}]",
            "[{\"ruleId\":\"X-01\",\"targets\":[{\"url\":\"https://example.com/\",\"minHstsSeconds\":0,\"requireIncludeSubdomains\":true}]}]",
            "[{\"ruleId\":\"M-37\",\"targets\":[{\"url\":\"https://example.com/\",\"prohibitKeywordLists\":false}]}]",
            "[{\"ruleId\":\"M-37\",\"targets\":[{\"url\":\"https://example.com/\",\"prohibitKeywordLists\":true,\"extra\":1}]}]",
            "[{\"ruleId\":\"M-37\",\"targets\":[{\"url\":\"https://example.com/\",\"prohibitKeywordLists\":true},{\"url\":\"https://example.com/\",\"prohibitKeywordLists\":true}]}]"))
            assertThrows(IllegalArgumentException.class,()->compiler.freeze(i,json.readTree(invalid)));
    }
}
