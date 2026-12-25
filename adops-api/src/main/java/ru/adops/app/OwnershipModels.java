package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public DTOs intentionally omit raw TXT, source inputs, proof setters and dispatch authorization. */
final class OwnershipModels {
    private OwnershipModels(){}
    record EmptyRequest(){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected verification field");}
    }
    record AttemptView(UUID attemptId,UUID claimId,String source,String question,Instant requestedAt,Instant deadlineAt,
                       String status,String decision,Instant observedAt,String responseSha256,boolean productionEligible){}
    record CreateDraft(UUID scopeVersionId,UUID configVersionId,List<String> ruleIds){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected draft field");}
    }
    record DraftView(UUID draftId,UUID scopeVersionId,String scopeSha256,UUID configVersionId,String catalogVersionId,
                     List<String> ruleIds,String mode,String status,String draftSha256,Instant createdAt,Instant expiresAt,
                     ScopeModels.Limits limits,long estimatedMaxCost,String currency,boolean productionEligible){}
}
