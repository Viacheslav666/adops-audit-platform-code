package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.Test;
import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.audit.LiveV2PolicyCompiler.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveV5PolicyTest{
    private static final String URL="https://example.com/",ALIAS="https://example.com/index.php",ROBOTS="https://example.com/robots.txt";
    private static final String A="a".repeat(64),B="b".repeat(64);
    private final ObjectMapper json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    private final LiveV5Policy compiler=new LiveV5Policy(json);
    private Input input(List<PolicyInput> prior){var selected=new HashSet<>(LiveV5Policy.STRUCTURE);selected.addAll(List.of("M-04","M-15","M-36"));
        return new Input(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),UUID.randomUUID(),CatalogSnapshot.BASELINE,Set.of(URL,ALIAS,ROBOTS),selected,prior);}
    @Test void fourFamiliesShareExactRootsAndAllStructureVariants()throws Exception{
        var i=input(List.of(new PolicyInput("M-04",null,null,List.of(new Pair(ALIAS,URL)),null,null,null,null,null,null)));
        var s=json.readTree("[{\"ruleId\":\"M-15\",\"targets\":[{\"url\":\"https://example.com/\",\"maxCommentBytes\":0,\"maxCommentBasisPoints\":0}]}]");
        var c=json.readTree("[{\"ruleId\":\"M-36\",\"targets\":[{\"url\":\"https://example.com/\"}]}]");
        var t=json.readTree("""
            [{"ruleId":"M-22","targets":[{"url":"https://example.com/","expectedRelativeHrefTargets":{"%s":"%s"}}]},
             {"ruleId":"M-29","targets":[{"url":"https://example.com/","expectedSectionUrlHashes":["%s"]}]},
             {"ruleId":"M-32","targets":[{"url":"https://example.com/","maxPathTokenOccurrences":2,"maxPathChars":100,"excludedTokenHashes":[]}]},
             {"ruleId":"M-39","targets":[{"url":"https://example.com/","genericAnchorTextHashes":[]}]},
             {"ruleId":"M-40","targets":[{"url":"https://example.com/","expectedItems":[{"position":1,"itemSha256":"%s","nameSha256":"%s"}]}]},
             {"ruleId":"M-42","targets":[{"url":"https://example.com/","maxTokenOccurrences":2,"maxCommaPhrases":1,"excludedImageSrcHashes":[]}]},
             {"ruleId":"M-43","targets":[{"url":"https://example.com/"}]},
             {"ruleId":"M-45","targets":[{"url":"https://example.com/","registeredExternalTargets":{"%s":["ugc","nofollow"]}}]},
             {"ruleId":"M-49","targets":[{"url":"https://example.com/","expectedAlternates":{"en-US":"%s"}}]},
             {"ruleId":"M-67","targets":[{"url":"https://example.com/","requireIndexableDeclaration":true,"requireSnippetAllowed":true,"minSnippetChars":0,"prohibitDataNosnippet":true}]},
             {"ruleId":"M-71","targets":[{"url":"https://example.com/robots.txt","expectedSignals":{"googlebot":{"search":"YES","ai-input":"NO"}}}]}]
            """.formatted(A,B,B,A,B,A,B));
        var f=compiler.freeze(i,s,c,t);
        assertEquals(3,f.roots().size());assertEquals(3,f.roots().get(1).maxRedirects());assertEquals(List.of(URL,ALIAS),f.roots().get(1).allowedUrls());
        assertEquals(f.rules(),compiler.restore(i,f.rules(),f.roots()).rules());
        assertEquals(Set.of(java.net.URI.create(ROBOTS)),LiveV5Policy.guardFor(f,UUID.randomUUID(),"b".repeat(64),3,1000,1000).targets());
        var only=compiler.freeze(input(List.of()),json.readTree("[]"),json.readTree("[]"),t);assertEquals(2,only.roots().size());assertTrue(only.roots().stream().allMatch(x->x.maxRedirects()==0));
        assertEquals(35,LiveV5Policy.SUPPORTED.size());
    }
    @Test void strictStructureVariantsRejectBadPositionsHashUnknownWrongPathOrUa()throws Exception{
        var i=input(List.of());var empty=json.readTree("[]");
        for(String invalid:List.of(
            "[{\"ruleId\":\"M-43\",\"targets\":[{\"url\":\"https://outside.invalid/\"}]}]",
            "[{\"ruleId\":\"M-43\",\"targets\":[{\"url\":\"https://example.com/\",\"extra\":1}]}]",
            "[{\"ruleId\":\"M-22\",\"targets\":[{\"url\":\"https://example.com/\",\"expectedRelativeHrefTargets\":{\"raw\":\""+A+"\"}}]}]",
            "[{\"ruleId\":\"M-40\",\"targets\":[{\"url\":\"https://example.com/\",\"expectedItems\":[{\"position\":2,\"itemSha256\":\""+A+"\",\"nameSha256\":\""+B+"\"}]}]}]",
            "[{\"ruleId\":\"M-71\",\"targets\":[{\"url\":\"https://example.com/\",\"expectedSignals\":{\"googlebot\":{\"search\":\"YES\"}}}]}]",
            "[{\"ruleId\":\"M-71\",\"targets\":[{\"url\":\"https://example.com/robots.txt\",\"expectedSignals\":{\"google.bot\":{\"search\":\"YES\"}}}]}]",
            "[{\"ruleId\":\"M-49\",\"targets\":[{\"url\":\"https://example.com/\",\"expectedAlternates\":{\"en-us\":\""+A+"\"}}]}]"))
            assertThrows(IllegalArgumentException.class,()->compiler.freeze(i,empty,empty,json.readTree(invalid)));
    }
}
