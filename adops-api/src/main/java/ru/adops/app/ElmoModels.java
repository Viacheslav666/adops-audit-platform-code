package ru.adops.app;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import ru.adops.app.connector.elmo.ElmoConnector.*;
import java.time.Instant;
import java.util.*;

final class ElmoModels {
    private ElmoModels(){}
    record Connection(boolean available,UUID connectorId,String sourceVersion,String providerOrganizationId,String providerBrandId,UUID providerPromptId,String expectedDomain,UUID configVersionId,String bindingRevision,List<String> blockers){}
    record Create(UUID connectorId,UUID providerRunId,Boolean confirmReadExisting,UUID configVersionId,String providerOrganizationId,String providerBrandId,UUID providerPromptId,String expectedDomain,String bindingRevision){
        @JsonAnySetter void unknown(String field,JsonNode ignored){throw new IllegalArgumentException("Unexpected Elmo field");}
    }
    record Import(UUID importId,UUID projectId,UUID connectorId,UUID configVersionId,String providerOrganizationId,String providerBrandId,UUID providerPromptId,String expectedDomain,UUID providerRunId,
                  String sourceVersion,String bindingRevision,String status,Instant createdAt,Instant startedAt,Instant finishedAt,String reason,boolean authorizesMetricPass,Receipt result){}
    record Receipt(Observation observation,List<SourceEvidence> sources,String normalizerRevision,boolean historicalBrandDomainVerified,boolean sampleCoverageKnown,String language){}
}
