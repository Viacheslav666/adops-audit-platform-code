package ru.adops.app;

import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

/** Setup-only API DTOs. None can express live execution or submit ownership proof. */
final class ScopeModels {
    private ScopeModels(){}
    record Items<T>(List<T> items,int total){Items(List<T> items){this(List.copyOf(items),items.size());}}
    record CreateClaim(String host){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected claim field");}
    }
    record Claim(UUID claimId,String host,String method,String challengeName,String challengeValue,
                 String status,Instant createdAt,Instant expiresAt,UUID proofId,boolean productionEligible){}
    record TargetInput(String url,UUID claimId){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected target field");}
    }
    record CreateScope(List<TargetInput> targets){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected scope field");}
    }
    record Target(String url,UUID claimId,UUID proofId){}
    record Limits(int maxRequests,int maxDnsQueries,int maxBodyBytes,int maxHeaderBytes,int maxRedirects,
                  int maxConcurrency,int totalTimeoutMs){}
    record Scope(UUID scopeVersionId,int version,String canonicalPolicyRevision,String scopeSha256,
                 String quotaPolicyRevision,Limits limits,List<Target> targets,Instant createdAt,boolean productionEligible){}
    record Readiness(boolean eligible,String proofMode,UUID scopeVersionId,String quotaPolicyRevision,List<String> blockers){}
}
