package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.canonry.CanonryConnector.*;
import java.time.Instant;
import java.util.*;

final class CanonryModels {
    private CanonryModels(){}
    record Connection(boolean available,UUID connectorId,String sourceVersion,String providerProjectId,String providerProjectName,String expectedDomain,UUID configVersionId,String bindingRevision,List<String> blockers){}
    record Create(UUID connectorId,String providerRunId,Boolean confirmReadExisting,UUID configVersionId,String providerProjectId,String providerProjectName,String expectedDomain,String bindingRevision){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected Canonry field");}
    }
    record Import(UUID importId,UUID projectId,UUID connectorId,UUID configVersionId,String providerProjectId,String providerProjectName,String expectedDomain,String providerRunId,
                  String sourceVersion,String bindingRevision,String status,Instant createdAt,Instant startedAt,Instant finishedAt,String reason,boolean authorizesMetricPass,Receipt result){}
    record Receipt(Instant fetchedAt,RunStatus runStatus,Score score,Crawl crawl,ListCoverage pageCoverage,List<Page> pages,
                   ListCoverage issueListCoverage,IssueCoverage issueCoverage,List<Issue> issues,List<SourceEvidence> sources,String normalizerRevision){}
}
