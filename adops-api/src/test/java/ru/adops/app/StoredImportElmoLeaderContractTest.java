package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static ru.adops.app.ElmoLeaderStoredEvaluatorTest.*;
import static ru.adops.app.StoredImportRepository.*;
import static ru.adops.app.ElmoLeaderStoredEvaluator.*;

class StoredImportElmoLeaderContractTest {
    private static ObjectNode request(){
        var n=J.createObjectNode();n.put("configVersionId",CONFIG.toString());n.put("catalogVersionId","2026-12-23-v1");n.putArray("ruleIds").add(RULE);
        n.putArray("sourceImports").addObject().put("source",SOURCE).put("importId",IMPORT.toString());
        n.put("maxAgeDays",1);n.putArray("importantUrlSha256");var policy=n.putObject("elmoLeaderPolicy");policy.put("ruleId",RULE);policy.putArray("leaderNameSha256").add(B).add(A);return n;
    }
    @Test void ownerPreviewParsesOnlyExactPolicyAndReturnsFrozenCanonicalOrder() throws Exception {
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        var selected=List.of(new SourceSelection(SOURCE,IMPORT));
        var stored=plan(List.of(RULE),List.of(snapshot(false)),policy(),StoredImportEvaluator.REVISION_V10);
        when(repo.createPlan(WS,PROJECT,"owner",CONFIG,"2026-12-23-v1",List.of(RULE),selected,1,List.of(),List.of(),List.of(),null,policy())).thenReturn(stored);
        var returned=service.create(WS,PROJECT,"owner",request());
        assertEquals(policy(),returned.elmoLeaderPolicy());assertEquals(StoredImportEvaluator.REVISION_V10,returned.evaluatorRevision());
        var json=new ObjectMapper().findAndRegisterModules();assertEquals(2,json.valueToTree(returned).get("elmoLeaderPolicy").size());
        var missing=request();missing.remove("elmoLeaderPolicy");assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",missing));
        var nullPolicy=request();nullPolicy.putNull("elmoLeaderPolicy");assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",nullPolicy));
        var duplicate=request();((ObjectNode)duplicate.get("elmoLeaderPolicy")).putArray("leaderNameSha256").add(A).add(A);assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",duplicate));
        var wrongRule=request();wrongRule.putArray("ruleIds").add("M-V3");assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",wrongRule));
        var empty=request();empty.putArray("sourceImports");assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",empty));
        var wrongSource=request();wrongSource.putArray("sourceImports").addObject().put("source",Ga4AiReferralStoredEvaluator.SOURCE).put("importId",IMPORT.toString());assertThrows(RuntimeException.class,()->service.create(WS,PROJECT,"owner",wrongSource));
        verify(repo,times(1)).createPlan(WS,PROJECT,"owner",CONFIG,"2026-12-23-v1",List.of(RULE),selected,1,List.of(),List.of(),List.of(),null,policy());
        verifyNoMoreInteractions(repo);
    }
    @Test void historicF17PolicyOmittedAndRecordedRevisionNotReinterpreted(){
        var repo=mock(StoredImportRepository.class);var service=new StoredImportService(repo);
        var historical=plan(List.of(RULE),List.of(snapshot(false)),null,StoredImportEvaluator.REVISION_V4);
        when(repo.getPlan(WS,PROJECT,"viewer",historical.planId())).thenReturn(historical);
        var result=service.getPlan(WS,PROJECT,"viewer",historical.planId());
        var json=new ObjectMapper().findAndRegisterModules();assertFalse(json.valueToTree(result).has("elmoLeaderPolicy"));
    }
}
