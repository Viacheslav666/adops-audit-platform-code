package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;
import java.time.Instant;
import java.util.*;

final class CrawlSeoModels {
    private CrawlSeoModels(){}
    record Connection(boolean available,UUID connectorId,String sourceVersion,String siteId,String expectedDomain,UUID configVersionId,String bindingRevision,List<String> blockers){}
    record Create(UUID connectorId,String crawlId,Boolean confirmReadExisting,UUID configVersionId,String siteId,String expectedDomain,String bindingRevision){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected CrawlSEO field");}
    }
    record Import(UUID importId,UUID projectId,UUID connectorId,UUID configVersionId,String siteId,String expectedDomain,String crawlId,
                  String sourceVersion,String bindingRevision,String status,Instant createdAt,Instant startedAt,Instant finishedAt,String reason,boolean authorizesMetricPass,Receipt result){}
    record Receipt(Instant fetchedAt,Instant crawlStartedAt,Instant crawlFinishedAt,long pagesFound,long providerIssuesFound,Integer healthScore,
                   long visibleTotal,Map<Severity,Long> bySeverity,long noindexPages,NoindexWarning noindexWarning,int requestedLimit,
                   Coverage coverage,List<Issue> issues,String rawResponseSha256,int rawResponseBytes,String normalizerRevision){}
}
