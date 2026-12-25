package ru.adops.app;

import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.gsc.GscOAuthSafety.Envelope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Exact internal fixture persistence contracts. No raw target or secret in public DTOs. */
final class GscReadModels {
    private GscReadModels(){}
    record Current(UUID configVersionId,UUID scopeVersionId,String scopeSha256,String expectedDomain,List<String> scopeUrls,boolean eligible,Grant grant){
        Current{scopeUrls=List.copyOf(scopeUrls);}
        @Override public String toString(){return "GscReadCurrent[redacted]";}
    }
    record Grant(UUID id,long generation,String owner,UUID configVersionId,UUID scopeVersionId,String propertySha256,String descriptorSha256,String permissionLevel,Instant verifiedAt,Instant effectiveExpiresAt,String status){}
    record FrozenPlan(UUID workspaceId,UUID projectId,UUID configVersionId,UUID scopeVersionId,String scopeSha256,Grant grant,String propertyType,String readBindingRevision,String clientIdSha256,String approvedInventorySha256,String selectionSha256,JsonNode inspectionTargets,JsonNode sitemapDetailTargets,boolean includeSitemapList,JsonNode requests){
        FrozenPlan {inspectionTargets=inspectionTargets.deepCopy();sitemapDetailTargets=sitemapDetailTargets.deepCopy();requests=requests.deepCopy();}
        @Override public JsonNode inspectionTargets(){return inspectionTargets.deepCopy();}
        @Override public JsonNode sitemapDetailTargets(){return sitemapDetailTargets.deepCopy();}
        @Override public JsonNode requests(){return requests.deepCopy();}
        @Override public String toString(){return "GscReadFrozenPlan[redacted]";}
    }
    record WorkerBinding(UUID workspaceId,UUID projectId,String readBindingRevision,String grantBindingRevision,String propertySha256,String clientIdSha256){}
    record Claim(UUID workspaceId,UUID projectId,UUID jobId,UUID leaseId,Instant startedAt,Instant deadline,FrozenPlan plan,List<String> scopeUrls,String keyId,long secretVersion){
        Claim{scopeUrls=List.copyOf(scopeUrls);}
        @Override public String toString(){return "GscReadClaim[redacted]";}
    }
    record Intent(UUID id,int position){}
    record RefreshSecret(String keyId,long version,Envelope envelope){
        @Override public String toString(){return "GscRefreshSecret[redacted]";}
    }
    record RefreshCompletion(Integer status,Integer responseBytes,Instant fetchedAt,String outcome,Long beforeVersion,Long afterVersion,Envelope rotated,Instant refreshValidUntil){
        @Override public String toString(){return "GscRefreshCompletion[redacted]";}
    }
    record ReadCompletion(Integer status,Integer bytes,String responseSha256,Instant fetchedAt,String outcome,String propertyPermission){}
}
