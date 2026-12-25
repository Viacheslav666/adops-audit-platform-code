package ru.adops.app;

import ru.adops.app.connector.canonry.CanonryGraphConnector.*;
import java.time.Instant;
import java.util.*;

final class CanonryGraphModels {
    private CanonryGraphModels(){}
    record Connection(boolean available,UUID connectorId,String sourceVersion,String providerProjectId,String providerProjectName,String expectedDomain,String providerSiteKey,UUID configVersionId,String bindingRevision,List<String> blockers){}
    record Create(UUID connectorId,String providerRunId,boolean confirmReadExisting,UUID configVersionId,String providerProjectId,String providerProjectName,String expectedDomain,String providerSiteKey,String bindingRevision){}
    record Import(UUID importId,UUID projectId,UUID connectorId,UUID configVersionId,String providerProjectId,String providerProjectName,String expectedDomain,String providerSiteKey,String providerRunId,
                  String sourceVersion,String bindingRevision,String status,Instant createdAt,Instant startedAt,Instant finishedAt,String reason,boolean authorizesMetricPass,Receipt result){}
    record Receipt(long providerConfigRevision,RunStatus runStatus,Instant fetchedAt,Instant observedAt,ObservationBasis observationBasis,
                   Crawl crawl,ListCoverage pagesCoverage,List<Page> pages,ListCoverage edgesCoverage,TemplateDetection templateDetection,List<Edge> edges,
                   List<SourceEvidence> sources,String normalizerRevision,String normalizedSha256){}
}
