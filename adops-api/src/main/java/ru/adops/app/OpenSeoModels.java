package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.openseo.OpenSeoConnector.*;
import java.time.Instant;
import java.util.*;

final class OpenSeoModels {
    private OpenSeoModels(){}
    record Connection(boolean available,UUID connectorId,String sourceVersion,String providerProjectId,String expectedDomain,UUID configVersionId,String bindingRevision,List<String> blockers){}
    record Create(UUID connectorId,String providerAuditId,Boolean confirmReadExisting,UUID configVersionId,String providerProjectId,String expectedDomain,String bindingRevision){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected OpenSeo field");}
    }
    record Import(UUID importId,UUID projectId,UUID connectorId,UUID configVersionId,String providerProjectId,String expectedDomain,String providerAuditId,
                  String sourceVersion,String bindingRevision,String status,Instant createdAt,Instant startedAt,Instant finishedAt,String reason,boolean authorizesMetricPass,Receipt result){}
    record Receipt(Metadata metadata,AuditCoverage auditCoverage,Set<String> crawlStopTypes,ListCoverage pagesCoverage,List<Page> pages,ListCoverage issuesCoverage,List<IssueSummary> summary,List<Issue> issues,List<SourceEvidence> sources,String normalizerRevision){}
}
