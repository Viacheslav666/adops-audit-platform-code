package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;

final class LiveModels {
    private LiveModels(){}
    record Capability(boolean dnsVerificationAvailable,boolean liveHttpAvailable,List<String> blockers,List<String> supportedRuleIds,List<String> v2SupportedRuleIds,List<String> v3SupportedRuleIds,boolean v3LiveHttpAvailable,List<String> v4SupportedRuleIds,boolean v4LiveHttpAvailable,List<String> v5SupportedRuleIds,boolean v5LiveHttpAvailable,List<String> v6SupportedRuleIds,boolean v6LiveHttpAvailable){
        Capability(boolean dns,boolean live,List<String> blockers,List<String> supported,List<String> v2,List<String> v3,boolean v3Available,List<String> v4,boolean v4Available,List<String> v5,boolean v5Available){this(dns,live,blockers,supported,v2,v3,v3Available,v4,v4Available,v5,v5Available,List.of(),false);}
        Capability(boolean dns,boolean live,List<String> blockers,List<String> supported,List<String> v2,List<String> v3,boolean v3Available,List<String> v4,boolean v4Available){this(dns,live,blockers,supported,v2,v3,v3Available,v4,v4Available,List.of(),false);}
        Capability(boolean dns,boolean live,List<String> blockers,List<String> supported,List<String> v2,List<String> v3,boolean v3Available){this(dns,live,blockers,supported,v2,v3,v3Available,List.of(),false);}
        Capability(boolean dns,boolean live,List<String> blockers,List<String> supported,List<String> v2){this(dns,live,blockers,supported,v2,List.of(),false);}
    }
    record ControlledProof(UUID attemptId,Instant observedAt,Instant validUntil,String source,String receiptSha256,String status,boolean productionEligible){}
    record PreviewRequest(String missingUrl,Boolean confirmKnownMissing){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected preview field");}
    }
    record Proof(UUID claimId,UUID attemptId,Instant validUntil,String receiptSha256){}
    record Preview(UUID previewId,String previewSha256,UUID draftId,UUID scopeVersionId,String scopeSha256,UUID configVersionId,
        String catalogVersionId,List<String> ruleIds,List<String> supportedRuleIds,List<String> unsupportedRuleIds,List<String> targets,
        String missingUrl,List<Proof> proofs,ScopeModels.Limits limits,int expectedMaxRequests,int expectedMaxDnsQueries,
        Instant expiresAt,boolean eligible,List<String> blockers,long estimatedMaxCost,String currency){}
    record V2PreviewRequest(JsonNode policies){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected v2 preview field");}
    }
    record V3PreviewRequest(JsonNode policies,JsonNode staticPolicies){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected v3 preview field");}
    }
    record V4PreviewRequest(JsonNode policies,JsonNode staticPolicies,JsonNode contentPolicies){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected v4 preview field");}
    }
    record V5PreviewRequest(JsonNode policies,JsonNode staticPolicies,JsonNode contentPolicies,JsonNode structurePolicies){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected v5 preview field");}
    }
    record V6PreviewRequest(JsonNode policies,JsonNode staticPolicies,JsonNode contentPolicies,JsonNode structurePolicies,JsonNode aiRobotsPolicy){}
    record V2Preview(UUID previewId,String previewSha256,UUID draftId,UUID scopeVersionId,String scopeSha256,UUID configVersionId,
        String catalogVersionId,List<String> ruleIds,List<String> supportedRuleIds,List<String> unsupportedRuleIds,List<String> targets,
        String missingUrl,List<Proof> proofs,ScopeModels.Limits limits,int expectedMaxRequests,int expectedMaxDnsQueries,
        Instant expiresAt,boolean eligible,List<String> blockers,long estimatedMaxCost,String currency,String quotaRevision,
        JsonNode rulePolicy,JsonNode acquisitionRoots){}
    record Approve(UUID previewId,String previewSha256){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected consent field");}
    }
    record Consent(UUID consentId,String consentSha256,UUID previewId,Instant expiresAt,String status){}
    record Launch(UUID consentId,String consentSha256){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected live launch field");}
    }
    record Run(UUID runId,UUID projectId,String status,Instant createdAt,UUID configVersionId,String catalogVersionId,int selected,
        Map<String,Integer> executionCounts,Map<String,Integer> verdictCounts,String executionMode,int informative,
        PlanOnlyModels.Coverage coverage,Double quality,UUID consentId,UUID previewId,UUID scopeVersionId,
        List<String> supportedRuleIds,List<String> unsupportedRuleIds,String quotaRevision){}
    record RuleState(String ruleId,String status,String verdict,String reason,Boolean complete,List<String> reasonCodes,List<String> evidenceIds,List<String> missingSources){}
    record StaticFacts(int rootOrdinal,int hopIndex,UUID walkId,UUID dialIntentId,String targetUrl,String bodySha256,int bodyBytes,int status,boolean tlsVerified,boolean bodyComplete,ru.adops.domain.audit.StaticHtmlEvidence.Result facts){}
    record ContentFacts(int rootOrdinal,int hopIndex,UUID walkId,UUID dialIntentId,String targetUrl,String bodySha256,int bodyBytes,int status,boolean tlsVerified,boolean bodyComplete,ru.adops.domain.audit.StaticContentEvidence.Result facts){}
    record StructureFacts(int rootOrdinal,int hopIndex,UUID walkId,UUID dialIntentId,String targetUrl,String bodySha256,int bodyBytes,int status,boolean tlsVerified,boolean bodyComplete,ru.adops.domain.audit.StaticStructureEvidence.Result facts){}
    record AiRobotsFacts(int rootOrdinal,int hopIndex,UUID walkId,UUID dialIntentId,String targetSha256,String bodySha256,int bodyBytes,int status,
        boolean tlsVerified,boolean bodyComplete,String policySha256,String ownerDecisionVersion,Instant ownerDeclaredAt,String ownerPolicyTrust,boolean authorizesMetricPass,JsonNode facts){}
    record Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision,
                    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<String> ruleIds,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) StaticFacts staticFacts,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) ContentFacts contentFacts,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) StructureFacts structureFacts,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) AiRobotsFacts aiRobotsFacts){
        Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision,List<String> ruleIds,StaticFacts staticFacts,ContentFacts contentFacts,StructureFacts structureFacts){this(evidenceId,ruleId,source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision,ruleIds,staticFacts,contentFacts,structureFacts,null);}
        Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision,List<String> ruleIds,StaticFacts staticFacts,ContentFacts contentFacts){this(evidenceId,ruleId,source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision,ruleIds,staticFacts,contentFacts,null);}
        Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision,List<String> ruleIds,StaticFacts staticFacts){this(evidenceId,ruleId,source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision,ruleIds,staticFacts,null);}
        Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision,List<String> ruleIds){this(evidenceId,ruleId,source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision,ruleIds,null);}
        Evidence(UUID evidenceId,String ruleId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision){this(evidenceId,ruleId,source,observedAt,fetchedAt,artifactSha256,artifactType,artifactBytes,normalizerRevision,null,null);}
    }
}
