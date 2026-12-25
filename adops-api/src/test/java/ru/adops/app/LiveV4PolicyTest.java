package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveV4PolicyTest{
    private static final String URL="https://example.com/",ALIAS="https://example.com/index.php",LLMS="https://example.com/llms.txt";
    private final ObjectMapper json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private final LiveV4Policy compiler=new LiveV4Policy(json);
    private Input input(List<PolicyInput> prior){return new Input(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),UUID.randomUUID(),CatalogSnapshot.BASELINE,
        Set.of(URL,ALIAS,LLMS),Set.of("M-04","M-15","M-30","M-36","M-48b","M-72","M-73","X-02"),prior);}
    @Test void threeFamiliesShareExactRootsAndPreserveRedirectScope()throws Exception{
        var i=input(List.of(new PolicyInput("M-04",null,null,List.of(new Pair(ALIAS,URL)),null,null,null,null,null,null)));
        var s=json.readTree("[{\"ruleId\":\"M-15\",\"targets\":[{\"url\":\"https://example.com/\",\"maxCommentBytes\":0,\"maxCommentBasisPoints\":0}]}]");
        var c=json.readTree("""
            [{"ruleId":"M-36","targets":[{"url":"https://example.com/index.php"},{"url":"https://example.com/"}]},
             {"ruleId":"M-73","targets":[{"url":"https://example.com/llms.txt","llmsRequired":true}]},
             {"ruleId":"X-02","targets":[{"url":"https://example.com/","allowedOrigins":["https://cdn.example.com/"]}]}]
            """);
        var f=compiler.freeze(i,s,c);
        assertEquals(3,f.roots().size());assertEquals(3,f.roots().get(1).maxRedirects());assertEquals(List.of(URL,ALIAS),f.roots().get(1).allowedUrls());
        assertFalse(f.roots().stream().anyMatch(x->x.rootUrl().contains("cdn.example.com")));
        assertEquals(f.rules(),compiler.restore(i,f.rules(),f.roots()).rules());
        assertEquals(Set.of(java.net.URI.create(LLMS)),LiveV4Policy.guardFor(f,UUID.randomUUID(),"b".repeat(64),3,1000,1000).targets());
        var only=compiler.freeze(input(List.of()),json.readTree("[]"),c);assertEquals(3,only.roots().size());assertTrue(only.roots().stream().allMatch(x->x.maxRedirects()==0));
    }
    @Test void strictVariantsNoUnknownPrivateOriginsOrWrongTemplate()throws Exception{
        var i=input(List.of());var empty=json.readTree("[]");
        for(String invalid:List.of(
            "[{\"ruleId\":\"M-36\",\"targets\":[{\"url\":\"https://outside.invalid/\"}]}]",
            "[{\"ruleId\":\"M-36\",\"targets\":[{\"url\":\"https://example.com/\",\"extra\":1}]}]",
            "[{\"ruleId\":\"M-48b\",\"targets\":[{\"url\":\"https://example.com/\",\"expectedType\":\"Event\",\"requiredProperties\":[\"HEADLINE\"]}]}]",
            "[{\"ruleId\":\"M-73\",\"targets\":[{\"url\":\"https://example.com/\",\"llmsRequired\":true}]}]",
            "[{\"ruleId\":\"X-02\",\"targets\":[{\"url\":\"https://example.com/\",\"allowedOrigins\":[\"http://192.168.1.1/\"]}]}]"))
            assertThrows(IllegalArgumentException.class,()->compiler.freeze(i,empty,json.readTree(invalid)));
    }
}
