package ru.adops.app;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class PlanOnlyModels {
    private PlanOnlyModels() {}
    record Items<T>(List<T> items, int total) { Items(List<T> items) { this(items,items.size()); } }
    record Workspace(UUID id, String name, String role) {}
    record Config(String siteUrl,String market,String language,String device,String timezone,Integer maxPages,Integer maxDepth) {}
    record CreateProject(String name,Config config) {}
    record ChangeConfig(UUID expectedVersionId,Config config) {}
    record Project(UUID id,UUID workspaceId,String name,Instant createdAt,UUID configVersionId,int configVersion,Config config) {}
    record CreatePlan(UUID configVersionId,List<String> ruleIds,String executionMode,String fixtureId) {
        CreatePlan(UUID configVersionId,List<String> ruleIds){this(configVersionId,ruleIds,null,null);}
    }
    record Fixture(String id,String revision,String sha256,String label) {}
    record FixtureSummary(String id,String revision,String sha256,String label,List<String> supportedRuleIds) {}
    record Versions(UUID configVersionId,String catalogVersionId) {}
    record Scope(String siteUrl,int maxPages,int maxDepth,String market,String language,String device) {}
    record Plan(UUID planId,String planHash,Versions versions,Instant expiresAt,int selected,Scope expectedScope,
                int reuse,List<String> missingSources,int newJobs,long estimatedMaxCost,String currency,String moneyUnit,
                List<String> actionsNeedingApproval,String executionMode,Fixture fixture,List<String> supportedRuleIds,List<String> unsupportedRuleIds) {}
    record Launch(UUID planId,String planHash) {}
    record Coverage(int numerator,int denominator,Double value) {}
    record Run(UUID runId,UUID projectId,String status,Instant createdAt,UUID configVersionId,String catalogVersionId,
               int selected,Map<String,Integer> executionCounts,Map<String,Integer> verdictCounts,String executionMode,
               int informative,Coverage coverage,Double quality,Fixture fixture,List<String> supportedRuleIds,List<String> unsupportedRuleIds) {}
    record RuleState(String ruleId,String status,String verdict,String reason,Boolean complete,List<String> reasonCodes,List<String> evidenceIds,List<String> missingSources) {}
    record EvidenceState(UUID evidenceId,String ruleId,UUID probeId,String source,Instant observedAt,Instant fetchedAt,String artifactSha256,String artifactType,long artifactBytes,String normalizerRevision) {}
}
