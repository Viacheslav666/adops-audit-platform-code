package ru.adops.app;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.adops.domain.CatalogSnapshot;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Bounded, synchronous, offline evaluation over immutable stored import receipts. */
@Repository
class StoredImportRepository {
    static final Set<String> SUPPORTED_V1=Set.of("M-05","M-06","M-33","M-34","M-35","M-41","M-77","A-16","N-47","M-V2");
    static final Set<String> SUPPORTED_V2=Set.of("M-05","M-06","M-33","M-34","M-35","M-41","M-77","A-16","N-47","M-V2","M-X7");
    static final Set<String> SUPPORTED_V3=Set.of("M-05","M-06","M-33","M-34","M-35","M-41","M-77","A-16","N-47","M-V2","M-X7","N-07","N-11");
    static final Set<String> SUPPORTED=Set.of("M-05","M-06","M-33","M-34","M-35","M-41","M-77","A-16","N-47","M-V2","M-X7","N-07","N-11","M-12","M-16","M-X2","F-03","M-V3","M-V4","N-36","N-40","N-42","A-10","S-09");
    static final Set<String> SUPPORTED_V5,SUPPORTED_V6,SUPPORTED_V7,SUPPORTED_V8,SUPPORTED_V9,SUPPORTED_V10,SUPPORTED_V11,SUPPORTED_V12,SUPPORTED_V13,SUPPORTED_V14,SUPPORTED_V15,SUPPORTED_V16,SUPPORTED_V17,SUPPORTED_V18,SUPPORTED_V19,SUPPORTED_V20,SUPPORTED_V21,SUPPORTED_V22;
    static {var all=new HashSet<>(SUPPORTED);all.addAll(CanonryGraphEvaluator.SUPPORTED);SUPPORTED_V5=Set.copyOf(all);all.addAll(CanonryWitnessEvaluator.SUPPORTED);SUPPORTED_V6=Set.copyOf(all);all.addAll(GscJointStoredEvaluator.SUPPORTED);SUPPORTED_V7=Set.copyOf(all);all.addAll(LighthouseStoredEvaluator.SUPPORTED);SUPPORTED_V8=Set.copyOf(all);all.add(Ga4AiReferralStoredEvaluator.SUPPORTED_RULE);SUPPORTED_V9=Set.copyOf(all);all.add(ElmoLeaderStoredEvaluator.RULE);SUPPORTED_V10=Set.copyOf(all);all.addAll(BrowserComparisonStoredEvaluator.SUPPORTED);SUPPORTED_V11=Set.copyOf(all);all.addAll(BrowserComparisonStoredEvaluator.SUPPORTED_V12);SUPPORTED_V12=Set.copyOf(all);all.addAll(CanonryPageFindingStoredEvaluator.SUPPORTED);SUPPORTED_V13=Set.copyOf(all);all.addAll(SerpAdvancedStoredEvaluator.SUPPORTED);SUPPORTED_V14=Set.copyOf(all);all.addAll(SerpAdvancedStoredEvaluator.SUPPORTED_V15);SUPPORTED_V15=Set.copyOf(all);all.addAll(LighthouseDeliveryStoredEvaluator.SUPPORTED);SUPPORTED_V16=Set.copyOf(all);all.addAll(HarImageResponseStoredEvaluator.SUPPORTED);SUPPORTED_V17=Set.copyOf(all);all.addAll(CanonryTrafficEventsStoredEvaluator.SUPPORTED);SUPPORTED_V18=Set.copyOf(all);all.addAll(ElmoAgentReadinessStoredEvaluator.SUPPORTED);SUPPORTED_V19=Set.copyOf(all);all.addAll(ElmoArticlePassagesStoredEvaluator.SUPPORTED);SUPPORTED_V20=Set.copyOf(all);all.addAll(HarVideoResponseStoredEvaluator.SUPPORTED);SUPPORTED_V21=Set.copyOf(all);all.addAll(ElmoAuditManifestStoredEvaluator.SUPPORTED);SUPPORTED_V22=Set.copyOf(all);}
    static final Set<String> LEGACY_SOURCES=Set.of("CRAWLSEO","CANONRY","OPENSEO","ELMO","GSC_PAGE_CSV","GSC_QUERY_CSV","GA4_LANDING_CURRENT_CSV","GA4_LANDING_BASELINE_CSV","CANONRY_GRAPH",GscJointStoredEvaluator.SOURCE,LighthouseStoredEvaluator.SOURCE,Ga4AiReferralStoredEvaluator.SOURCE);
    static final Set<String> SOURCES,SOURCES_V17,SOURCES_V18,SOURCES_V19,SOURCES_V20,SOURCES_V21;
    static{var set=new HashSet<>(LEGACY_SOURCES);set.add(BrowserComparisonStoredEvaluator.SOURCE);set.add(SerpAdvancedStoredEvaluator.SOURCE);set.add(LighthouseDeliveryStoredEvaluator.SOURCE);set.add(HarImageResponseStoredEvaluator.SOURCE);SOURCES_V17=Set.copyOf(set);set.add(CanonryTrafficEventsStoredEvaluator.SOURCE);SOURCES_V18=Set.copyOf(set);set.add(ElmoAgentReadinessStoredEvaluator.SOURCE);SOURCES_V19=Set.copyOf(set);set.add(ElmoArticlePassagesStoredEvaluator.SOURCE);SOURCES_V20=Set.copyOf(set);set.add(HarVideoResponseStoredEvaluator.SOURCE);SOURCES_V21=Set.copyOf(set);set.add(ElmoAuditManifestStoredEvaluator.SOURCE);SOURCES=Set.copyOf(set);}
    record SourceSelection(String source,UUID importId){}
    record SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,@JsonInclude(JsonInclude.Include.NON_NULL) String sourceTimeZone,@JsonInclude(JsonInclude.Include.NON_NULL) String grain,@JsonInclude(JsonInclude.Include.NON_NULL) String dataStateDeclared,@JsonInclude(JsonInclude.Include.NON_NULL) String csvFormatRevision,@JsonInclude(JsonInclude.Include.NON_NULL) Boolean reportedCtrConsistencyVerified,@JsonInclude(JsonInclude.Include.NON_NULL) Boolean populationCoverageKnown,@JsonInclude(JsonInclude.Include.NON_NULL) Boolean authorizesMetricPass,@com.fasterxml.jackson.annotation.JsonIgnore LighthouseStoredEvaluator.Snapshot lighthouse,@com.fasterxml.jackson.annotation.JsonIgnore Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,@com.fasterxml.jackson.annotation.JsonIgnore BrowserComparisonStoredEvaluator.Snapshot browserComparison,@com.fasterxml.jackson.annotation.JsonIgnore SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,@com.fasterxml.jackson.annotation.JsonIgnore LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,@com.fasterxml.jackson.annotation.JsonIgnore HarImageResponseStoredEvaluator.Snapshot harImageResponse,@com.fasterxml.jackson.annotation.JsonIgnore CanonryTrafficEventsStoredEvaluator.Snapshot canonryTrafficEvents,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAgentReadinessStoredEvaluator.Snapshot elmoAgentReadiness,@com.fasterxml.jackson.annotation.JsonIgnore ElmoArticlePassagesStoredEvaluator.Snapshot elmoArticlePassages,@com.fasterxml.jackson.annotation.JsonIgnore HarVideoResponseStoredEvaluator.Snapshot harVideoResponse,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAuditManifestStoredEvaluator.Snapshot elmoAuditManifest){
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,HarImageResponseStoredEvaluator.Snapshot harImageResponse,CanonryTrafficEventsStoredEvaluator.Snapshot canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Snapshot elmoAgentReadiness,ElmoArticlePassagesStoredEvaluator.Snapshot elmoArticlePassages,HarVideoResponseStoredEvaluator.Snapshot harVideoResponse){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,elmoArticlePassages,harVideoResponse,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,HarImageResponseStoredEvaluator.Snapshot harImageResponse,CanonryTrafficEventsStoredEvaluator.Snapshot canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Snapshot elmoAgentReadiness,ElmoArticlePassagesStoredEvaluator.Snapshot elmoArticlePassages){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,elmoArticlePassages,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,HarImageResponseStoredEvaluator.Snapshot harImageResponse,CanonryTrafficEventsStoredEvaluator.Snapshot canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Snapshot elmoAgentReadiness){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,HarImageResponseStoredEvaluator.Snapshot harImageResponse,CanonryTrafficEventsStoredEvaluator.Snapshot canonryTrafficEvents){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery,HarImageResponseStoredEvaluator.Snapshot harImageResponse){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,harImageResponse,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced,LighthouseDeliveryStoredEvaluator.Snapshot lighthouseDelivery){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,lighthouseDelivery,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison,SerpAdvancedStoredEvaluator.Snapshot serpAdvanced){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,serpAdvanced,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral,BrowserComparisonStoredEvaluator.Snapshot browserComparison){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,browserComparison,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse,Ga4AiReferralStoredEvaluator.Snapshot ga4AiReferral){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,ga4AiReferral,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass,LighthouseStoredEvaluator.Snapshot lighthouse){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,lighthouse,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling,String sourceTimeZone,String grain,String dataStateDeclared,String csvFormatRevision,Boolean reportedCtrConsistencyVerified,Boolean populationCoverageKnown,Boolean authorizesMetricPass){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,sourceTimeZone,grain,dataStateDeclared,csvFormatRevision,reportedCtrConsistencyVerified,populationCoverageKnown,authorizesMetricPass,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal,String propertyKind,String country,String device,String attribution,String propertyIdSha256,String originSha256,String expectedOrigin,String propertyTimezone,String sessionSource,String sessionMedium,Boolean confirmSingleWebHostname,Boolean confirmOnlyDeclaredFilters,String thresholding,String sampling){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,propertyKind,country,device,attribution,propertyIdSha256,originSha256,expectedOrigin,propertyTimezone,sessionSource,sessionMedium,confirmSingleWebHostname,confirmOnlyDeclaredFilters,thresholding,sampling,null,null,null,null,null,null,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness,String sourceTrust,String propertySha256,String expectedDomain,String searchType,String scope,LocalDate startDate,LocalDate endDate,Boolean ownerDeclaredFinal){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,sourceTrust,propertySha256,expectedDomain,searchType,scope,startDate,endDate,ownerDeclaredFinal,null,null,null,null,null,null,null,null,null,null,null,null,null,null);}
        SourceSnapshot(String source,UUID importId,UUID configVersionId,String sourceVersion,String normalizerRevision,String bindingRevision,String normalizedSha256,Instant importedAt,Instant observationAt,String ageBasis,String freshness){this(source,importId,configVersionId,sourceVersion,normalizerRevision,bindingRevision,normalizedSha256,importedAt,observationAt,ageBasis,freshness,null,null,null,null,null,null,null,null);}
    }
    record SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,@JsonInclude(JsonInclude.Include.NON_NULL) GscJointStoredEvaluator.Verified joint,@com.fasterxml.jackson.annotation.JsonIgnore LighthouseStoredEvaluator.Verified lighthouse,@com.fasterxml.jackson.annotation.JsonIgnore Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,@com.fasterxml.jackson.annotation.JsonIgnore BrowserComparisonStoredEvaluator.Verified browserComparison,@com.fasterxml.jackson.annotation.JsonIgnore CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,@com.fasterxml.jackson.annotation.JsonIgnore SerpAdvancedStoredEvaluator.Verified serpAdvanced,@com.fasterxml.jackson.annotation.JsonIgnore LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,@com.fasterxml.jackson.annotation.JsonIgnore HarImageResponseStoredEvaluator.Verified harImageResponse,@com.fasterxml.jackson.annotation.JsonIgnore CanonryTrafficEventsStoredEvaluator.Verified canonryTrafficEvents,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAgentReadinessStoredEvaluator.Verified elmoAgentReadiness,@com.fasterxml.jackson.annotation.JsonIgnore ElmoArticlePassagesStoredEvaluator.Verified elmoArticlePassages,@com.fasterxml.jackson.annotation.JsonIgnore HarVideoResponseStoredEvaluator.Verified harVideoResponse,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAuditManifestStoredEvaluator.Verified elmoAuditManifest){
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,HarImageResponseStoredEvaluator.Verified harImageResponse,CanonryTrafficEventsStoredEvaluator.Verified canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Verified elmoAgentReadiness,ElmoArticlePassagesStoredEvaluator.Verified elmoArticlePassages,HarVideoResponseStoredEvaluator.Verified harVideoResponse){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,elmoArticlePassages,harVideoResponse,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,HarImageResponseStoredEvaluator.Verified harImageResponse,CanonryTrafficEventsStoredEvaluator.Verified canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Verified elmoAgentReadiness,ElmoArticlePassagesStoredEvaluator.Verified elmoArticlePassages){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,elmoArticlePassages,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,HarImageResponseStoredEvaluator.Verified harImageResponse,CanonryTrafficEventsStoredEvaluator.Verified canonryTrafficEvents,ElmoAgentReadinessStoredEvaluator.Verified elmoAgentReadiness){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,elmoAgentReadiness,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,HarImageResponseStoredEvaluator.Verified harImageResponse,CanonryTrafficEventsStoredEvaluator.Verified canonryTrafficEvents){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,harImageResponse,canonryTrafficEvents,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery,HarImageResponseStoredEvaluator.Verified harImageResponse){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,harImageResponse,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced,LighthouseDeliveryStoredEvaluator.Verified lighthouseDelivery){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,lighthouseDelivery,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding,SerpAdvancedStoredEvaluator.Verified serpAdvanced){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,serpAdvanced,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison,CanonryPageFindingStoredEvaluator.Verified canonryPageFinding){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,canonryPageFinding,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral,BrowserComparisonStoredEvaluator.Verified browserComparison){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,browserComparison,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse,Ga4AiReferralStoredEvaluator.Verified ga4AiReferral){this(source,receipt,workspaceId,joint,lighthouse,ga4AiReferral,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint,LighthouseStoredEvaluator.Verified lighthouse){this(source,receipt,workspaceId,joint,lighthouse,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId,GscJointStoredEvaluator.Verified joint){this(source,receipt,workspaceId,joint,null);}
        SourceData(SourceSnapshot source,JsonNode receipt,UUID workspaceId){this(source,receipt,workspaceId,null);}
        SourceData(SourceSnapshot source,JsonNode receipt){this(source,receipt,null);}
    }
    record Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds,String evaluatorRevision,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies,@JsonInclude(JsonInclude.Include.NON_NULL) List<GscJointStoredEvaluator.Policy> jointPolicies,@JsonInclude(JsonInclude.Include.NON_NULL) ElmoLeaderStoredEvaluator.Policy elmoLeaderPolicy){
        Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds,String evaluatorRevision,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies,@JsonInclude(JsonInclude.Include.NON_NULL) List<GscJointStoredEvaluator.Policy> jointPolicies){this(planId,projectId,configVersionId,catalogVersionId,planHash,createdAt,expiresAt,ruleIds,sources,maxAgeDays,importantUrlSha256,supportedRuleIds,unsupportedRuleIds,evaluatorRevision,graphPolicies,witnessPolicies,jointPolicies,null);}
        Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds,String evaluatorRevision,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies){this(planId,projectId,configVersionId,catalogVersionId,planHash,createdAt,expiresAt,ruleIds,sources,maxAgeDays,importantUrlSha256,supportedRuleIds,unsupportedRuleIds,evaluatorRevision,graphPolicies,witnessPolicies,null);}
        Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds,String evaluatorRevision,List<CanonryGraphEvaluator.Policy> graphPolicies){this(planId,projectId,configVersionId,catalogVersionId,planHash,createdAt,expiresAt,ruleIds,sources,maxAgeDays,importantUrlSha256,supportedRuleIds,unsupportedRuleIds,evaluatorRevision,graphPolicies,List.of());}
        Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds,String evaluatorRevision){this(planId,projectId,configVersionId,catalogVersionId,planHash,createdAt,expiresAt,ruleIds,sources,maxAgeDays,importantUrlSha256,supportedRuleIds,unsupportedRuleIds,evaluatorRevision,List.of());}
        Plan(UUID planId,UUID projectId,UUID configVersionId,String catalogVersionId,String planHash,Instant createdAt,Instant expiresAt,List<String> ruleIds,List<SourceSnapshot> sources,int maxAgeDays,List<String> importantUrlSha256,List<String> supportedRuleIds,List<String> unsupportedRuleIds){this(planId,projectId,configVersionId,catalogVersionId,planHash,createdAt,expiresAt,ruleIds,sources,maxAgeDays,importantUrlSha256,supportedRuleIds,unsupportedRuleIds,"stored-import-evaluator-v1");}
        Plan{ruleIds=List.copyOf(ruleIds);sources=List.copyOf(sources);importantUrlSha256=List.copyOf(importantUrlSha256);supportedRuleIds=List.copyOf(supportedRuleIds);unsupportedRuleIds=List.copyOf(unsupportedRuleIds);graphPolicies=List.copyOf(graphPolicies);witnessPolicies=List.copyOf(witnessPolicies);if(jointPolicies!=null)jointPolicies=List.copyOf(jointPolicies);}
    }
    record EvidenceRef(String source,UUID importId,String kind,Integer ordinal){}
    record Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<CanonryWitnessEvaluator.Group> witnessGroups,@JsonInclude(JsonInclude.Include.NON_NULL) List<GscJointStoredEvaluator.Group> jointWitnessGroups,@com.fasterxml.jackson.annotation.JsonIgnore BrowserComparisonStoredEvaluator.Outcome browserOutcome,@com.fasterxml.jackson.annotation.JsonIgnore CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,@com.fasterxml.jackson.annotation.JsonIgnore SerpAdvancedStoredEvaluator.Outcome serpOutcome,@com.fasterxml.jackson.annotation.JsonIgnore LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,@com.fasterxml.jackson.annotation.JsonIgnore HarImageResponseStoredEvaluator.Outcome harOutcome,@com.fasterxml.jackson.annotation.JsonIgnore CanonryTrafficEventsStoredEvaluator.Outcome trafficOutcome,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAgentReadinessStoredEvaluator.Outcome readinessOutcome,@com.fasterxml.jackson.annotation.JsonIgnore ElmoArticlePassagesStoredEvaluator.Outcome passagesOutcome,@com.fasterxml.jackson.annotation.JsonIgnore HarVideoResponseStoredEvaluator.Outcome videoOutcome,@com.fasterxml.jackson.annotation.JsonIgnore ElmoAuditManifestStoredEvaluator.Outcome manifestOutcome){
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,HarImageResponseStoredEvaluator.Outcome harOutcome,CanonryTrafficEventsStoredEvaluator.Outcome trafficOutcome,ElmoAgentReadinessStoredEvaluator.Outcome readinessOutcome,ElmoArticlePassagesStoredEvaluator.Outcome passagesOutcome,HarVideoResponseStoredEvaluator.Outcome videoOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,harOutcome,trafficOutcome,readinessOutcome,passagesOutcome,videoOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,HarImageResponseStoredEvaluator.Outcome harOutcome,CanonryTrafficEventsStoredEvaluator.Outcome trafficOutcome,ElmoAgentReadinessStoredEvaluator.Outcome readinessOutcome,ElmoArticlePassagesStoredEvaluator.Outcome passagesOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,harOutcome,trafficOutcome,readinessOutcome,passagesOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,HarImageResponseStoredEvaluator.Outcome harOutcome,CanonryTrafficEventsStoredEvaluator.Outcome trafficOutcome,ElmoAgentReadinessStoredEvaluator.Outcome readinessOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,harOutcome,trafficOutcome,readinessOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,HarImageResponseStoredEvaluator.Outcome harOutcome,CanonryTrafficEventsStoredEvaluator.Outcome trafficOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,harOutcome,trafficOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome,HarImageResponseStoredEvaluator.Outcome harOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,harOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome,LighthouseDeliveryStoredEvaluator.Outcome deliveryOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,deliveryOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome,SerpAdvancedStoredEvaluator.Outcome serpOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,serpOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome,CanonryPageFindingStoredEvaluator.Outcome canonryOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,canonryOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups,BrowserComparisonStoredEvaluator.Outcome browserOutcome){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,browserOutcome,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,List<CanonryWitnessEvaluator.Group> witnessGroups,List<GscJointStoredEvaluator.Group> jointWitnessGroups){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,jointWitnessGroups,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount,@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<CanonryWitnessEvaluator.Group> witnessGroups){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,null);}
        Outcome(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<EvidenceRef> evidence,int matchedEvidenceCount,int omittedEvidenceCount){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidence,matchedEvidenceCount,omittedEvidenceCount,null);}
        Outcome{reasonCodes=List.copyOf(reasonCodes);missingSources=List.copyOf(missingSources);evidence=List.copyOf(evidence);if(witnessGroups!=null)witnessGroups=List.copyOf(witnessGroups);if(jointWitnessGroups!=null)jointWitnessGroups=List.copyOf(jointWitnessGroups);}
    }
    record RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) JsonNode witnessGroups,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean authorizesMetricPass,@JsonInclude(JsonInclude.Include.NON_NULL) JsonNode jointWitnessGroups,@JsonInclude(JsonInclude.Include.NON_NULL) List<BrowserComparisonStoredEvaluator.PublicGroup> browserWitnessGroups,@JsonInclude(JsonInclude.Include.NON_NULL) List<CanonryPageFindingStoredEvaluator.PublicGroup> canonryIssueWitnessGroups,@JsonInclude(JsonInclude.Include.NON_NULL) List<SerpAdvancedStoredEvaluator.PublicGroup> serpWitnessGroups){
        RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount, JsonNode witnessGroups, Boolean authorizesMetricPass,JsonNode jointWitnessGroups,List<BrowserComparisonStoredEvaluator.PublicGroup> browserWitnessGroups,List<CanonryPageFindingStoredEvaluator.PublicGroup> canonryIssueWitnessGroups){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidenceIds,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,authorizesMetricPass,jointWitnessGroups,browserWitnessGroups,canonryIssueWitnessGroups,null);}
        RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount,JsonNode witnessGroups,Boolean authorizesMetricPass,JsonNode jointWitnessGroups,List<BrowserComparisonStoredEvaluator.PublicGroup> browserWitnessGroups){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidenceIds,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,authorizesMetricPass,jointWitnessGroups,browserWitnessGroups,null);}
        RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount,JsonNode witnessGroups,Boolean authorizesMetricPass,JsonNode jointWitnessGroups){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidenceIds,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,authorizesMetricPass,jointWitnessGroups,null);}
        RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) JsonNode witnessGroups,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean authorizesMetricPass){this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidenceIds,matchedEvidenceCount,omittedEvidenceCount,witnessGroups,authorizesMetricPass,null);}
        RuleView(String ruleId,String status,String verdict,boolean complete,List<String> reasonCodes,List<String> missingSources,List<UUID> evidenceIds,int matchedEvidenceCount,int omittedEvidenceCount){
            this(ruleId,status,verdict,complete,reasonCodes,missingSources,evidenceIds,matchedEvidenceCount,omittedEvidenceCount,null,null);}
    }
    record Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,@JsonInclude(JsonInclude.Include.NON_NULL) JsonNode jointRow,@JsonInclude(JsonInclude.Include.NON_NULL) LighthouseStoredEvaluator.Resource lighthouseResource,@JsonInclude(JsonInclude.Include.NON_NULL) LighthouseStoredEvaluator.AuditMeta lighthouseAudit,@JsonInclude(JsonInclude.Include.NON_NULL) Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,@JsonInclude(JsonInclude.Include.NON_NULL) BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,@JsonInclude(JsonInclude.Include.NON_NULL) SerpAdvancedStoredEvaluator.SerpRow serpRow,@JsonInclude(JsonInclude.Include.NON_NULL) LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row canonryTrafficRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Row elmoAgentReadinessRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Row elmoArticlePassageRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.har.HarVideoResponseReportParser.Row harVideoResponseRow,@JsonInclude(JsonInclude.Include.NON_NULL) ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.Check elmoAuditManifestRow){
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow,ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row canonryTrafficRow,ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Row elmoAgentReadinessRow,ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Row elmoArticlePassageRow,ru.adops.app.connector.har.HarVideoResponseReportParser.Row harVideoResponseRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,harImageResponseRow,canonryTrafficRow,elmoAgentReadinessRow,elmoArticlePassageRow,harVideoResponseRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow,ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row canonryTrafficRow,ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Row elmoAgentReadinessRow,ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.Row elmoArticlePassageRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,harImageResponseRow,canonryTrafficRow,elmoAgentReadinessRow,elmoArticlePassageRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow,ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row canonryTrafficRow,ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.Row elmoAgentReadinessRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,harImageResponseRow,canonryTrafficRow,elmoAgentReadinessRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow,ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.Row canonryTrafficRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,harImageResponseRow,canonryTrafficRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow,ru.adops.app.connector.har.HarImageResponseReportParser.Row harImageResponseRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,harImageResponseRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow,LighthouseDeliveryStoredEvaluator.DeliveryRow lighthouseDeliveryRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,lighthouseDeliveryRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile,SerpAdvancedStoredEvaluator.SerpRow serpRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,serpRow,null);}
        Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow,BrowserComparisonStoredEvaluator.BrowserProfile browserProfile){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,browserProfile,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit,Ga4AiReferralStoredEvaluator.EvidenceRow ga4AiReferralRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,ga4AiReferralRow,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow,LighthouseStoredEvaluator.Resource lighthouseResource,LighthouseStoredEvaluator.AuditMeta lighthouseAudit){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,lighthouseResource,lighthouseAudit,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow,JsonNode jointRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,jointRow,null,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow,JsonNode graphRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,graphRow,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,null,null);}Evidence(UUID evidenceId,String source,UUID importId,String normalizedSha256,String kind,Integer ordinal,JsonNode analyticsRow){this(evidenceId,source,importId,normalizedSha256,kind,ordinal,analyticsRow,null);}}
    record Run(UUID runId,UUID projectId,UUID planId,UUID configVersionId,String catalogVersionId,String status,Instant createdAt,Instant finishedAt,int selected,Map<String,Integer> executionCounts,Map<String,Integer> verdictCounts,String evaluatorRevision){
        Run(UUID runId,UUID projectId,UUID planId,UUID configVersionId,String catalogVersionId,String status,Instant createdAt,Instant finishedAt,int selected,Map<String,Integer> executionCounts,Map<String,Integer> verdictCounts){this(runId,projectId,planId,configVersionId,catalogVersionId,status,createdAt,finishedAt,selected,executionCounts,verdictCounts,"stored-import-evaluator-v1");}
    }
    record History(List<Run> items,int total){}
    @FunctionalInterface interface Evaluator {List<Outcome> evaluate(Plan plan,List<SourceData> sources);}
    static final class Problem extends RuntimeException{private final int status;private final String code;Problem(int status,String code){super(code);this.status=status;this.code=code;}int status(){return status;}String code(){return code;}}
    private static final String PLAN_COLS="id,project_id,config_version_id,catalog_version,plan_hash,created_at,expires_at,rule_ids::text,sources::text,max_age_days,important_url_sha256::text,evaluator_revision,coalesce(to_jsonb(s6_stored_plan)->'graph_policies','[]'::jsonb)::text,(to_jsonb(s6_stored_plan)->'joint_policies')::text,(to_jsonb(s6_stored_plan)->'elmo_leader_policy')::text";
    private final JdbcTemplate db;private final ObjectMapper json,jointJson;private final TransactionTemplate tx;
    StoredImportRepository(JdbcTemplate db,ObjectMapper json,PlatformTransactionManager manager){this.db=db;this.json=json;this.jointJson=json.copy().findAndRegisterModules().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).setSerializationInclusion(JsonInclude.Include.ALWAYS);tx=new TransactionTemplate(manager);tx.setTimeout(15);}

    Plan createPlan(UUID ws,UUID p,String actor,UUID config,String catalog,List<String> rules,List<SourceSelection> selections,int maxAgeDays,List<String> hashes){return createPlan(ws,p,actor,config,catalog,rules,selections,maxAgeDays,hashes,List.of());}
    Plan createPlan(UUID ws,UUID p,String actor,UUID config,String catalog,List<String> rules,List<SourceSelection> selections,int maxAgeDays,List<String> hashes,List<CanonryGraphEvaluator.Policy> graphPolicies){return createPlan(ws,p,actor,config,catalog,rules,selections,maxAgeDays,hashes,graphPolicies,List.of());}
    Plan createPlan(UUID ws,UUID p,String actor,UUID config,String catalog,List<String> rules,List<SourceSelection> selections,int maxAgeDays,List<String> hashes,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies){return createPlan(ws,p,actor,config,catalog,rules,selections,maxAgeDays,hashes,graphPolicies,witnessPolicies,null);}
    Plan createPlan(UUID ws,UUID p,String actor,UUID config,String catalog,List<String> rules,List<SourceSelection> selections,int maxAgeDays,List<String> hashes,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies,List<GscJointStoredEvaluator.Policy> jointPolicies){return createPlan(ws,p,actor,config,catalog,rules,selections,maxAgeDays,hashes,graphPolicies,witnessPolicies,jointPolicies,null);}
    Plan createPlan(UUID ws,UUID p,String actor,UUID config,String catalog,List<String> rules,List<SourceSelection> selections,int maxAgeDays,List<String> hashes,List<CanonryGraphEvaluator.Policy> graphPolicies,List<CanonryWitnessEvaluator.Policy> witnessPolicies,List<GscJointStoredEvaluator.Policy> jointPolicies,ElmoLeaderStoredEvaluator.Policy elmoLeaderPolicy){
        String currentBrowserRevision=StoredImportEvaluator.currentBrowserRevision(rules);
        String currentSerpRevision=StoredImportEvaluator.currentSerpRevision(rules);
        boolean v11=currentBrowserRevision!=null,v13=StoredImportEvaluator.currentCanonryFamily(rules),v14=currentSerpRevision!=null,v16=StoredImportEvaluator.currentDeliveryFamily(rules),v17=StoredImportEvaluator.currentHarFamily(rules),v18=StoredImportEvaluator.currentTrafficFamily(rules),v19=StoredImportEvaluator.currentReadinessFamily(rules),v20=StoredImportEvaluator.currentPassagesFamily(rules),v21=StoredImportEvaluator.currentVideoFamily(rules),v22=StoredImportEvaluator.currentManifestFamily(rules);
        String recordedRevision=v22?StoredImportEvaluator.REVISION_V22:v21?StoredImportEvaluator.REVISION_V21:v20?StoredImportEvaluator.REVISION_V20:v19?StoredImportEvaluator.REVISION_V19:v18?StoredImportEvaluator.REVISION_V18:v17?StoredImportEvaluator.REVISION_V17:v16?StoredImportEvaluator.REVISION_V16:v14?currentSerpRevision:v13?StoredImportEvaluator.REVISION_V13:currentBrowserRevision;
        boolean v10=rules!=null&&rules.contains(ElmoLeaderStoredEvaluator.RULE);
        if(v10!=(elmoLeaderPolicy!=null))throw problem(400,"INVALID_STORED_PLAN");
        boolean v9=rules!=null&&rules.contains(Ga4AiReferralStoredEvaluator.SUPPORTED_RULE);
        boolean v8=rules!=null&&rules.stream().anyMatch(x->x!=null&&LighthouseStoredEvaluator.SUPPORTED.contains(x));
        boolean v7=rules!=null&&rules.stream().anyMatch(x->x!=null&&GscJointStoredEvaluator.SUPPORTED.contains(x));
        if(config==null||!CatalogSnapshot.BASELINE.equals(catalog)||rules==null||rules.isEmpty()||rules.size()>184||rules.stream().anyMatch(x->x==null||!x.matches("[A-Za-z0-9_-]{1,64}"))||new HashSet<>(rules).size()!=rules.size()||
            selections==null||selections.isEmpty()||selections.size()>(v22?21:v21?20:v20?19:v19?18:v18?17:v17?16:v16?15:v14?14:v13||v11?13:v9?12:v8?11:v7?10:9)||selections.stream().anyMatch(x->x==null||!SOURCES.contains(x.source())||x.importId()==null)||selections.stream().map(SourceSelection::source).distinct().count()!=selections.size()||
            maxAgeDays<1||maxAgeDays>90||hashes==null||hashes.size()>100||hashes.stream().anyMatch(x->x==null||!x.matches("[0-9a-f]{64}"))||new HashSet<>(hashes).size()!=hashes.size())throw problem(400,"INVALID_STORED_PLAN");
        if(!v22&&selections.stream().anyMatch(x->ElmoAuditManifestStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v21&&selections.stream().anyMatch(x->HarVideoResponseStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v20&&selections.stream().anyMatch(x->ElmoArticlePassagesStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v19&&selections.stream().anyMatch(x->ElmoAgentReadinessStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v18&&selections.stream().anyMatch(x->CanonryTrafficEventsStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v17&&selections.stream().anyMatch(x->HarImageResponseStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v16&&selections.stream().anyMatch(x->LighthouseDeliveryStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v14&&selections.stream().anyMatch(x->SerpAdvancedStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v11&&selections.stream().anyMatch(x->BrowserComparisonStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v8&&selections.stream().anyMatch(x->LighthouseStoredEvaluator.SOURCE.equals(x.source())))throw problem(400,"INVALID_STORED_PLAN");
        if(!v9&&selections.stream().anyMatch(x->Ga4AiReferralStoredEvaluator.SOURCE.equals(x.source()))||v9&&selections.stream().map(SourceSelection::importId).distinct().count()!=selections.size())throw problem(400,"INVALID_STORED_PLAN");
        if(v22&&!StoredImportEvaluator.manifestSelectionsAllowed(rules,selections)||!v22&&(v21&&!StoredImportEvaluator.videoSelectionsAllowed(rules,selections)||!v21&&(v20&&!StoredImportEvaluator.passagesSelectionsAllowed(rules,selections)||!v20&&(v19&&!StoredImportEvaluator.readinessSelectionsAllowed(rules,selections)||!v19&&(v18&&!StoredImportEvaluator.trafficSelectionsAllowed(rules,selections)||!v18&&(v17&&!StoredImportEvaluator.harSelectionsAllowed(rules,selections)||!v17&&(v16&&!StoredImportEvaluator.deliverySelectionsAllowed(rules,selections)||!v16&&(v14&&!StoredImportEvaluator.serpSelectionsAllowed(currentSerpRevision,rules,selections)||!v14&&(v13&&!StoredImportEvaluator.canonrySelectionsAllowed(rules,selections)||!v13&&(v11&&!StoredImportEvaluator.browserSelectionsAllowed(currentBrowserRevision,rules,selections)||!v11&&(v10&&!StoredImportEvaluator.v10SelectionsAllowed(rules,selections)||v9&&!StoredImportEvaluator.v9SelectionsAllowed(rules,selections))))))))))))throw problem(400,"INVALID_STORED_PLAN");
        if(!v7&&(jointPolicies!=null||selections.stream().anyMatch(x->GscJointStoredEvaluator.SOURCE.equals(x.source()))))throw problem(400,"INVALID_JOINT_POLICY");
        List<GscJointStoredEvaluator.Policy> joint;
        try{joint=v7?GscJointStoredEvaluator.canonicalPolicies(rules,jointPolicies==null?List.of():jointPolicies,null):List.of();}
        catch(IllegalArgumentException ex){throw problem(400,"INVALID_JOINT_POLICY");}
        if(graphPolicies==null||graphPolicies.size()>3||graphPolicies.stream().anyMatch(x->x==null||!rules.contains(x.ruleId()))||graphPolicies.stream().map(CanonryGraphEvaluator.Policy::ruleId).distinct().count()!=graphPolicies.size())throw problem(400,"INVALID_GRAPH_POLICY");
        boolean v6=rules.stream().anyMatch(CanonryWitnessEvaluator.SUPPORTED::contains);
        if(witnessPolicies==null||witnessPolicies.size()>2||witnessPolicies.stream().anyMatch(x->x==null||!rules.contains(x.ruleId()))||witnessPolicies.stream().map(CanonryWitnessEvaluator.Policy::ruleId).distinct().count()!=witnessPolicies.size()||!v6&&!witnessPolicies.isEmpty())throw problem(400,"INVALID_GRAPH_POLICY");
        boolean v5=rules.stream().anyMatch(CanonryGraphEvaluator.SUPPORTED::contains)||selections.stream().anyMatch(x->"CANONRY_GRAPH".equals(x.source()));
        if(!v5&&!v6&&(!graphPolicies.isEmpty()||selections.stream().filter(x->!GscJointStoredEvaluator.SOURCE.equals(x.source())&&!LighthouseStoredEvaluator.SOURCE.equals(x.source())&&!Ga4AiReferralStoredEvaluator.SOURCE.equals(x.source())&&!BrowserComparisonStoredEvaluator.SOURCE.equals(x.source())&&!SerpAdvancedStoredEvaluator.SOURCE.equals(x.source())&&!LighthouseDeliveryStoredEvaluator.SOURCE.equals(x.source())&&!HarImageResponseStoredEvaluator.SOURCE.equals(x.source())&&!CanonryTrafficEventsStoredEvaluator.SOURCE.equals(x.source())&&!ElmoAgentReadinessStoredEvaluator.SOURCE.equals(x.source())&&!ElmoArticlePassagesStoredEvaluator.SOURCE.equals(x.source())&&!HarVideoResponseStoredEvaluator.SOURCE.equals(x.source())&&!ElmoAuditManifestStoredEvaluator.SOURCE.equals(x.source())).count()>8))throw problem(400,"INVALID_GRAPH_POLICY");
        List<Map<String,Object>> graphRows=graphPolicies.stream().sorted(Comparator.comparing(CanonryGraphEvaluator.Policy::ruleId)).<Map<String,Object>>map(x->switch(x.ruleId()){
            case "M-31"->Map.of("ruleId",x.ruleId(),"targets",x.targets());
            case "M-38"->Map.of("ruleId",x.ruleId(),"importantTargetUrlSha256",x.importantTargetUrlSha256());
            case "M-46"->Map.of("ruleId",x.ruleId(),"pairs",x.pairs());
            default->throw problem(400,"INVALID_GRAPH_POLICY");
        }).toList();
        List<Map<String,Object>> allGraphRows;
        if(v6){
            var merged=new ArrayList<Map<String,Object>>(graphRows);
            for(var x:witnessPolicies)merged.add(switch(x.ruleId()){
                case "N-17"->Map.of("ruleId",x.ruleId(),"ownTargetUrlSha256",x.ownTargetUrlSha256());
                case "F-07"->Map.of("ruleId",x.ruleId(),"pairs",x.pairs());
                default->throw problem(400,"INVALID_GRAPH_POLICY");
            });
            allGraphRows=merged.stream().sorted(Comparator.comparing(x->(String)x.get("ruleId"))).toList();
        }else allGraphRows=graphRows;
        var ga4Ids=selections.stream().filter(x->x.source().equals("GA4_LANDING_CURRENT_CSV")||x.source().equals("GA4_LANDING_BASELINE_CSV")).map(SourceSelection::importId).toList();if(new HashSet<>(ga4Ids).size()!=ga4Ids.size())throw problem(400,"INVALID_STORED_PLAN");
        return in(ws,()->{
            lock(ws,p,actor);if(!Objects.equals(config,current(ws,p)))throw problem(409,"CONFIG_STALE");
            if(count("SELECT count(*)::int FROM s6_stored_plan WHERE workspace_id=? AND project_id=?",ws,p)>=1000)throw problem(409,"STORED_PLAN_LIMIT");
            if(!db.queryForList("SELECT rule_id FROM catalog_rule WHERE version=?",String.class,catalog).containsAll(rules))throw problem(400,"INVALID_RULES");
            // Precheck selected sources against DB independently of Java; SQL insert trigger repeats.
            Instant at=now();GscJointStoredEvaluator.Verified chosen=null;
            for(SourceSelection s:selections)try{
                SourceData data=v10&&ElmoLeaderStoredEvaluator.SOURCE.equals(s.source())?elmoSourceData(ws,p,config,s.importId(),at,maxAgeDays,true):sourceData(ws,p,config,catalog,s.source(),s.importId(),at,maxAgeDays,true,v22&&ElmoAuditManifestStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V22:v21&&HarVideoResponseStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V21:(v20)&&ElmoArticlePassagesStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V20:(v22||v21||v20||v19)&&ElmoAgentReadinessStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V19:(v22||v21||v20||v19)&&CanonryTrafficEventsStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V18:(v22||v21||v20||v19||v18||v17||v16||v14)&&v13&&"CANONRY".equals(s.source())?StoredImportEvaluator.REVISION_V13:(v22||v21||v20||v19||v18||v17||v16)&&SerpAdvancedStoredEvaluator.SOURCE.equals(s.source())?currentSerpRevision:(v22||v21||v20||v19||v18||v17)&&LighthouseDeliveryStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V16:(v22||v21||v20||v19||v18)&&HarImageResponseStoredEvaluator.SOURCE.equals(s.source())?StoredImportEvaluator.REVISION_V17:recordedRevision,currentBrowserRevision);
                if(GscJointStoredEvaluator.SOURCE.equals(s.source()))chosen=data.joint();
            }catch(org.springframework.dao.DataAccessException e){var mapped=v22||v21||v20||v19||v18||v17||v16||v14||v13||v11?typedSourceSqlProblem(e):null;if(mapped!=null)throw mapped;throw problem(409,"SOURCE_IMPORT_UNAVAILABLE");}
            try{
            if(v22||v21||v20||v19||v18||v17||v16||v14||v13||v11||v10){
                if(v7)try{GscJointStoredEvaluator.canonicalPolicies(rules,joint,chosen);}catch(IllegalArgumentException e){throw problem(400,"INVALID_JOINT_POLICY");}
                Plan created=db.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,joint_policies,elmo_leader_policy,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::jsonb,?::jsonb,?::jsonb,?::jsonb,clock_timestamp(),?) RETURNING "+PLAN_COLS,this::plan,ws,p,UUID.randomUUID(),config,catalog,actor,encode(rules),encode(selections),maxAgeDays,encode(hashes),encode(allGraphRows),v7?encode(jointPolicyRows(joint)):null,v10?encode(elmoLeaderPolicy):null,"0".repeat(64));
                if(v22||v21||v20||v19||v18||v17||v16||v14||v13||v11)validateExtendedPlan(ws,p,created,true);
                return created;
            }
            if(v7){
                try{GscJointStoredEvaluator.canonicalPolicies(rules,joint,chosen);}catch(IllegalArgumentException e){throw problem(400,"INVALID_JOINT_POLICY");}
                return db.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,joint_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::jsonb,?::jsonb,?::jsonb,clock_timestamp(),?) RETURNING "+PLAN_COLS,this::plan,ws,p,UUID.randomUUID(),config,catalog,actor,encode(rules),encode(selections),maxAgeDays,encode(hashes),encode(allGraphRows),encode(jointPolicyRows(joint)),"0".repeat(64));
            }
            if(v5||v6)return db.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,graph_policies,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::jsonb,?::jsonb,clock_timestamp(),?) RETURNING "+PLAN_COLS,this::plan,ws,p,UUID.randomUUID(),config,catalog,actor,encode(rules),encode(selections),maxAgeDays,encode(hashes),encode(allGraphRows),"0".repeat(64));
            return db.queryForObject("INSERT INTO s6_stored_plan(workspace_id,project_id,id,config_version_id,catalog_version,created_by,rule_ids,sources,max_age_days,important_url_sha256,expires_at,plan_hash) VALUES(?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::jsonb,clock_timestamp(),?) RETURNING "+PLAN_COLS,this::plan,ws,p,UUID.randomUUID(),config,catalog,actor,encode(rules),encode(selections),maxAgeDays,encode(hashes),"0".repeat(64));
            }catch(org.springframework.dao.DataAccessException e){
                if(v8||v9||v10||v11||v13||v14||v16||v17||v22||v21||v20||v19||v18){var mapped=typedSourceSqlProblem(e);if(mapped!=null)throw mapped;}
                throw e;
            }
        });
    }
    Run launch(UUID ws,UUID p,String actor,UUID planId,String planHash,String key,Evaluator evaluator){
        if(planId==null||planHash==null||!planHash.matches("[0-9a-f]{64}")||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}")||evaluator==null)throw problem(400,"INVALID_STORED_RUN");
        try{return in(ws,()->{
            lock(ws,p,actor);
            var prior=db.query("SELECT id,plan_id,plan_hash FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND created_by=? AND idem_key=?",(r,n)->new Prior(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3)),ws,p,actor,key);
            if(!prior.isEmpty()){Prior r=prior.getFirst();if(!r.planId().equals(planId)||!r.hash().equals(planHash))throw problem(409,"IDEMPOTENCY_CONFLICT");return validatedRun(ws,p,r.id());}
            Plan plan=findPlan(ws,p,planId);
            String owner=db.queryForObject("SELECT created_by FROM s6_stored_plan WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,planId);
            if(!actor.equals(owner)||!planHash.equals(plan.planHash()))throw problem(409,"STORED_PLAN_MISMATCH");
            if(!plan.expiresAt().isAfter(now())||!plan.configVersionId().equals(current(ws,p))||!CatalogSnapshot.BASELINE.equals(plan.catalogVersionId()))throw problem(409,"STORED_PLAN_STALE");
            if(count("SELECT count(*)::int FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND plan_id=?",ws,p,planId)>0)throw problem(409,"STORED_PLAN_ALREADY_USED");
            if(StoredImportEvaluator.extendedRevision(plan.evaluatorRevision()))validateExtendedPlan(ws,p,plan,true);
            var data=new ArrayList<SourceData>();
            for(var s:plan.sources()){
                var row=planSourceData(ws,p,plan,s,true);
                if(!row.source().equals(s))throw Ga4AiReferralStoredEvaluator.SOURCE.equals(s.source())||BrowserComparisonStoredEvaluator.SOURCE.equals(s.source())||SerpAdvancedStoredEvaluator.SOURCE.equals(s.source())||LighthouseDeliveryStoredEvaluator.SOURCE.equals(s.source())||HarImageResponseStoredEvaluator.SOURCE.equals(s.source())||CanonryTrafficEventsStoredEvaluator.SOURCE.equals(s.source())||StoredImportEvaluator.elmoLeaderRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&ElmoLeaderStoredEvaluator.SOURCE.equals(s.source())?problem(500,"INVALID_STORED_SOURCE"):problem(409,"STORED_SOURCE_MISMATCH");data.add(row);
            }
            List<Outcome> outcomes;
            try{outcomes=Objects.requireNonNull(evaluator.evaluate(plan,List.copyOf(data)));}catch(IllegalArgumentException invalid){if(StoredImportEvaluator.extendedRevision(plan.evaluatorRevision()))throw problem(500,"INVALID_STORED_SOURCE");throw invalid;}
            if(outcomes.size()!=plan.ruleIds().size()||!new HashSet<>(outcomes.stream().map(Outcome::ruleId).toList()).equals(new HashSet<>(plan.ruleIds())))throw problem(500,"INVALID_EVALUATOR_RESULT");
            if(StoredImportEvaluator.elmoLeaderRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())){
                var expected=ElmoLeaderStoredEvaluator.evaluate(plan,data.stream().filter(d->ElmoLeaderStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null));
                if(!outcomes.contains(expected)||outcomes.stream().flatMap(o->o.evidence().stream()).filter(ref->!BrowserComparisonStoredEvaluator.SOURCE.equals(ref.source())&&!SerpAdvancedStoredEvaluator.SOURCE.equals(ref.source())&&!LighthouseDeliveryStoredEvaluator.SOURCE.equals(ref.source())&&!HarImageResponseStoredEvaluator.SOURCE.equals(ref.source())&&!CanonryTrafficEventsStoredEvaluator.SOURCE.equals(ref.source())&&(!(StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision()))||!ElmoAgentReadinessStoredEvaluator.SOURCE.equals(ref.source())&&!ElmoArticlePassagesStoredEvaluator.SOURCE.equals(ref.source())&&!HarVideoResponseStoredEvaluator.SOURCE.equals(ref.source())&&!ElmoAuditManifestStoredEvaluator.SOURCE.equals(ref.source()))).distinct().count()>(StoredImportEvaluator.ga4Revision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())?3600:3500))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
            }
            boolean extended=StoredImportEvaluator.extendedRevision(plan.evaluatorRevision());
            if(extended){
                try{StoredImportEvaluator.validateV11Partition(plan,outcomes);}catch(IllegalArgumentException invalid){throw problem(500,"INVALID_EVALUATOR_EVIDENCE");}
                var selected=data.stream().filter(d->BrowserComparisonStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                String browserRevision=StoredImportEvaluator.effectiveBrowserRevision(plan.evaluatorRevision(),plan.ruleIds());
                var canonry=data.stream().filter(d->"CANONRY".equals(d.source().source())).findFirst().orElse(null);
                var serp=data.stream().filter(d->SerpAdvancedStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var delivery=data.stream().filter(d->LighthouseDeliveryStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var har=data.stream().filter(d->HarImageResponseStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var manifest=data.stream().filter(d->ElmoAuditManifestStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var video=data.stream().filter(d->HarVideoResponseStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var passages=data.stream().filter(d->ElmoArticlePassagesStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var readiness=data.stream().filter(d->ElmoAgentReadinessStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                var traffic=data.stream().filter(d->CanonryTrafficEventsStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                for(var o:outcomes){
                    if(StoredImportEvaluator.manifestRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.manifestOutcome(o.ruleId(),manifest==null?null:manifest.elmoAuditManifest())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.videoRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.videoOutcome(o.ruleId(),video==null?null:video.harVideoResponse())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.passagesRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.passagesOutcome(o.ruleId(),passages==null?null:passages.elmoArticlePassages())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.readinessRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.readinessOutcome(o.ruleId(),readiness==null?null:readiness.elmoAgentReadiness())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.trafficRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.trafficOutcome(o.ruleId(),traffic==null?null:traffic.canonryTrafficEvents())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.harRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.harOutcome(o.ruleId(),har==null?null:har.harImageResponse())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.deliveryRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.deliveryOutcome(o.ruleId(),delivery==null?null:delivery.lighthouseDelivery())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.serpRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.serpOutcome(plan.evaluatorRevision(),o.ruleId(),serp==null?null:serp.serpAdvanced())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.browserRule(browserRevision,o.ruleId())&&!o.equals(StoredImportEvaluator.browserOutcome(browserRevision,o.ruleId(),selected==null?null:selected.browserComparison())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                    if(StoredImportEvaluator.canonryRule(plan.evaluatorRevision(),o.ruleId())&&!o.equals(StoredImportEvaluator.canonryOutcome(o.ruleId(),canonry==null?null:canonry.canonryPageFinding())))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                }
            }
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO s6_stored_run(workspace_id,project_id,id,plan_id,created_by,plan_hash,idem_key,request_sha256,finished_at) VALUES(?,?,?,?,?,?,?,?,clock_timestamp())",ws,p,id,planId,actor,planHash,key,"0".repeat(64));
            var evidence=new LinkedHashMap<EvidenceRef,UUID>();
            for(var o:outcomes){
                if(o.evidence().size()>100||new HashSet<>(o.evidence()).size()!=o.evidence().size()||o.evidence().stream().anyMatch(ref->
                    ElmoAuditManifestStoredEvaluator.SOURCE.equals(ref.source())!=ElmoAuditManifestStoredEvaluator.KIND.equals(ref.kind())||
                    HarVideoResponseStoredEvaluator.SOURCE.equals(ref.source())!=HarVideoResponseStoredEvaluator.KIND.equals(ref.kind())||
                    ElmoArticlePassagesStoredEvaluator.SOURCE.equals(ref.source())!=ElmoArticlePassagesStoredEvaluator.KIND.equals(ref.kind())||
                    ElmoAgentReadinessStoredEvaluator.SOURCE.equals(ref.source())!=ElmoAgentReadinessStoredEvaluator.KIND.equals(ref.kind())||
                    CanonryTrafficEventsStoredEvaluator.SOURCE.equals(ref.source())!=CanonryTrafficEventsStoredEvaluator.KIND.equals(ref.kind())||
                    ElmoAuditManifestStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.manifestRule(plan.evaluatorRevision(),o.ruleId())||
                    HarVideoResponseStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.videoRule(plan.evaluatorRevision(),o.ruleId())||
                    ElmoArticlePassagesStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.passagesRule(plan.evaluatorRevision(),o.ruleId())||
                    ElmoAgentReadinessStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.readinessRule(plan.evaluatorRevision(),o.ruleId())||
                    CanonryTrafficEventsStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.trafficRule(plan.evaluatorRevision(),o.ruleId())||
                    HarImageResponseStoredEvaluator.SOURCE.equals(ref.source())!=HarImageResponseStoredEvaluator.KIND.equals(ref.kind())||
                    HarImageResponseStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.harRule(plan.evaluatorRevision(),o.ruleId())||
                    LighthouseDeliveryStoredEvaluator.SOURCE.equals(ref.source())!=LighthouseDeliveryStoredEvaluator.KIND.equals(ref.kind())||
                    LighthouseDeliveryStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.deliveryRule(plan.evaluatorRevision(),o.ruleId())||
                    SerpAdvancedStoredEvaluator.SOURCE.equals(ref.source())!=SerpAdvancedStoredEvaluator.KIND.equals(ref.kind())||
                    SerpAdvancedStoredEvaluator.SOURCE.equals(ref.source())&&!StoredImportEvaluator.serpRule(plan.evaluatorRevision(),o.ruleId())||
                    BrowserComparisonStoredEvaluator.SOURCE.equals(ref.source())!=BrowserComparisonStoredEvaluator.KIND.equals(ref.kind())||
                    BrowserComparisonStoredEvaluator.SOURCE.equals(ref.source())&&(!extended||!StoredImportEvaluator.browserRuleForPlan(plan.evaluatorRevision(),plan.ruleIds(),o.ruleId()))||
                    Ga4AiReferralStoredEvaluator.SOURCE.equals(ref.source())!=Ga4AiReferralStoredEvaluator.KIND.equals(ref.kind())||
                    Ga4AiReferralStoredEvaluator.SOURCE.equals(ref.source())&&(!StoredImportEvaluator.ga4Revision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())||!Ga4AiReferralStoredEvaluator.SUPPORTED_RULE.equals(o.ruleId()))))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                var ids=new ArrayList<UUID>();
                for(var ref:o.evidence()){
                    UUID eid=evidence.get(ref);
                    if(eid==null){
                        var src=boundSnapshot(plan,ref.source(),ref.importId(),"UNBOUND_EVALUATOR_EVIDENCE");
                        eid=UUID.randomUUID();
                        db.update("INSERT INTO s6_stored_evidence(workspace_id,project_id,run_id,id,source,import_id,normalized_sha256,kind,ordinal) VALUES(?,?,?,?,?,?,?,?,?)",ws,p,id,eid,ref.source(),ref.importId(),src.normalizedSha256(),ref.kind(),ref.ordinal());evidence.put(ref,eid);
                    }
                    ids.add(eid);
                }
                if((!extended||!StoredImportEvaluator.browserRuleForPlan(plan.evaluatorRevision(),plan.ruleIds(),o.ruleId()))&&o.browserOutcome()!=null||!StoredImportEvaluator.canonryRule(plan.evaluatorRevision(),o.ruleId())&&o.canonryOutcome()!=null||!StoredImportEvaluator.serpRule(plan.evaluatorRevision(),o.ruleId())&&o.serpOutcome()!=null||!StoredImportEvaluator.deliveryRule(plan.evaluatorRevision(),o.ruleId())&&o.deliveryOutcome()!=null||!StoredImportEvaluator.harRule(plan.evaluatorRevision(),o.ruleId())&&o.harOutcome()!=null||!StoredImportEvaluator.trafficRule(plan.evaluatorRevision(),o.ruleId())&&o.trafficOutcome()!=null||!StoredImportEvaluator.readinessRule(plan.evaluatorRevision(),o.ruleId())&&o.readinessOutcome()!=null||!StoredImportEvaluator.passagesRule(plan.evaluatorRevision(),o.ruleId())&&o.passagesOutcome()!=null||!StoredImportEvaluator.videoRule(plan.evaluatorRevision(),o.ruleId())&&o.videoOutcome()!=null||!StoredImportEvaluator.manifestRule(plan.evaluatorRevision(),o.ruleId())&&o.manifestOutcome()!=null)throw problem(500,"INVALID_EVALUATOR_WITNESS");
                boolean jointRule=StoredImportEvaluator.jointRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&GscJointStoredEvaluator.SUPPORTED.contains(o.ruleId());
                boolean witness=StoredImportEvaluator.REVISION_V6.equals(StoredImportEvaluator.graphRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources()))&&CanonryWitnessEvaluator.SUPPORTED.contains(o.ruleId());
                if(StoredImportEvaluator.lighthouseRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&LighthouseStoredEvaluator.SUPPORTED.contains(o.ruleId())&&
                    (o.complete()||!o.status().equals("COMPLETED")||!Set.of("PARTIAL","NO_DATA").contains(o.verdict())||o.omittedEvidenceCount()!=0||o.matchedEvidenceCount()!=o.evidence().size()||
                     o.evidence().stream().anyMatch(ref->!LighthouseStoredEvaluator.SOURCE.equals(ref.source()))))throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                if(StoredImportEvaluator.ga4Revision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&Ga4AiReferralStoredEvaluator.SUPPORTED_RULE.equals(o.ruleId())){
                    var selected=data.stream().filter(d->Ga4AiReferralStoredEvaluator.SOURCE.equals(d.source().source())).findFirst().orElse(null);
                    var expected=Ga4AiReferralStoredEvaluator.evaluate(o.ruleId(),selected==null?null:selected.ga4AiReferral());
                    var expectedRefs=expected.evidence().stream().map(ref->new EvidenceRef(Ga4AiReferralStoredEvaluator.SOURCE,selected.source().importId(),ref.kind(),ref.ordinal())).toList();
                    if(o.complete()||!o.status().equals("COMPLETED")||o.witnessGroups()!=null||o.jointWitnessGroups()!=null||!o.verdict().equals(expected.verdict())||
                        !o.reasonCodes().equals(expected.reasonCodes())||!o.missingSources().equals(expected.missingSources())||!o.evidence().equals(expectedRefs)||
                        o.matchedEvidenceCount()!=expected.matchedEvidenceCount()||o.omittedEvidenceCount()!=expected.omittedEvidenceCount())throw problem(500,"INVALID_EVALUATOR_EVIDENCE");
                }
                if(StoredImportEvaluator.serpGroupRule(plan.evaluatorRevision(),o.ruleId())){
                    if(o.serpOutcome()==null||o.witnessGroups()!=null||o.jointWitnessGroups()!=null||o.browserOutcome()!=null||o.canonryOutcome()!=null)throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    var publicGroups=SerpAdvancedStoredEvaluator.projectGroups(o.serpOutcome(),ordinal->{
                        var matches=o.evidence().stream().filter(e->SerpAdvancedStoredEvaluator.SOURCE.equals(e.source())&&SerpAdvancedStoredEvaluator.KIND.equals(e.kind())&&Objects.equals(ordinal,e.ordinal())).toList();
                        if(matches.size()!=1)throw problem(500,"INVALID_EVALUATOR_WITNESS");return evidence.get(matches.getFirst());
                    });
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,serp_witness_groups) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?::jsonb)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount(),encode(publicGroups));
                }else if(StoredImportEvaluator.canonryRule(plan.evaluatorRevision(),o.ruleId())){
                    if(o.canonryOutcome()==null||o.witnessGroups()!=null||o.jointWitnessGroups()!=null||o.browserOutcome()!=null)throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    var publicGroups=CanonryPageFindingStoredEvaluator.projectGroups(o.canonryOutcome(),ref->{
                        var matches=o.evidence().stream().filter(e->"CANONRY".equals(e.source())&&ref.kind().equals(e.kind())&&Objects.equals(ref.ordinal(),e.ordinal())).toList();
                        if(matches.size()!=1)throw problem(500,"INVALID_EVALUATOR_WITNESS");return evidence.get(matches.getFirst());
                    });
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,canonry_issue_witness_groups) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?::jsonb)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount(),encode(publicGroups));
                }else if(extended&&StoredImportEvaluator.browserRuleForPlan(plan.evaluatorRevision(),plan.ruleIds(),o.ruleId())){
                    if(o.browserOutcome()==null||o.witnessGroups()!=null||o.jointWitnessGroups()!=null)throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    var publicGroups=BrowserComparisonStoredEvaluator.projectGroups(o.browserOutcome(),ordinal->{
                        var matches=o.evidence().stream().filter(ref->Objects.equals(ref.ordinal(),ordinal)).toList();
                        if(matches.size()!=1)throw problem(500,"INVALID_EVALUATOR_WITNESS");return evidence.get(matches.getFirst());
                    });
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,browser_witness_groups) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?::jsonb)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount(),encode(publicGroups));
                }else if(jointRule){
                    if(o.jointWitnessGroups()==null||o.witnessGroups()!=null||o.complete()||!o.status().equals("COMPLETED")||!Set.of("PARTIAL","NO_DATA").contains(o.verdict())||o.omittedEvidenceCount()!=0||o.matchedEvidenceCount()!=o.evidence().size())throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,joint_witness_groups) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?::jsonb)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount(),encode(o.jointWitnessGroups()));
                }else if(witness){
                    if(o.witnessGroups()==null||o.jointWitnessGroups()!=null||o.complete()||!Set.of("PARTIAL","NO_DATA").contains(o.verdict())||o.omittedEvidenceCount()!=0||o.matchedEvidenceCount()!=o.evidence().size())throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count,witness_groups) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?,?::jsonb)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount(),encode(o.witnessGroups()));
                }else{
                    if(o.witnessGroups()!=null||o.jointWitnessGroups()!=null||StoredImportEvaluator.manifestRule(plan.evaluatorRevision(),o.ruleId())&&o.manifestOutcome()==null||StoredImportEvaluator.videoRule(plan.evaluatorRevision(),o.ruleId())&&o.videoOutcome()==null||StoredImportEvaluator.passagesRule(plan.evaluatorRevision(),o.ruleId())&&o.passagesOutcome()==null||StoredImportEvaluator.readinessRule(plan.evaluatorRevision(),o.ruleId())&&o.readinessOutcome()==null||StoredImportEvaluator.trafficRule(plan.evaluatorRevision(),o.ruleId())&&o.trafficOutcome()==null||StoredImportEvaluator.harRule(plan.evaluatorRevision(),o.ruleId())&&o.harOutcome()==null||StoredImportEvaluator.deliveryRule(plan.evaluatorRevision(),o.ruleId())&&o.deliveryOutcome()==null||StoredImportEvaluator.serpPositionRule(plan.evaluatorRevision(),o.ruleId())&&(o.serpOutcome()==null||!o.serpOutcome().groups().isEmpty()))throw problem(500,"INVALID_EVALUATOR_WITNESS");
                    db.update("INSERT INTO s6_stored_rule_result(workspace_id,project_id,run_id,rule_id,catalog_version,status,verdict,complete,reason_codes,missing_sources,evidence_ids,matched_evidence_count,omitted_evidence_count) VALUES(?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?)",ws,p,id,o.ruleId(),plan.catalogVersionId(),o.status(),o.verdict(),o.complete(),encode(o.reasonCodes()),encode(o.missingSources()),encode(ids),o.matchedEvidenceCount(),o.omittedEvidenceCount());
                }
            }
            return validatedRun(ws,p,id);
        });}catch(RuntimeException ex){var mapped=typedSourceSqlProblem(ex);if(mapped!=null)throw mapped;throw ex;}
    }
    private record Prior(UUID id,UUID planId,String hash){}
    Plan getPlan(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);Plan plan=findPlan(ws,p,id);
        if(StoredImportEvaluator.extendedRevision(plan.evaluatorRevision()))validateExtendedPlan(ws,p,plan,false);
        if(StoredImportEvaluator.extendedRevision(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V10.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V8.equals(plan.evaluatorRevision())||StoredImportEvaluator.ga4Revision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources()))for(var src:plan.sources())if(LighthouseStoredEvaluator.SOURCE.equals(src.source())||Ga4AiReferralStoredEvaluator.SOURCE.equals(src.source())||StoredImportEvaluator.elmoLeaderRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&ElmoLeaderStoredEvaluator.SOURCE.equals(src.source())){
            var data=planSourceData(ws,p,plan,src,false);
            if(StoredImportEvaluator.elmoLeaderRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&ElmoLeaderStoredEvaluator.SOURCE.equals(src.source()))ElmoLeaderStoredEvaluator.eligible(plan,data);
            if(!src.equals(data.source())||LighthouseStoredEvaluator.SOURCE.equals(src.source())&&data.lighthouse()==null||Ga4AiReferralStoredEvaluator.SOURCE.equals(src.source())&&data.ga4AiReferral()==null)throw problem(500,"INVALID_STORED_SOURCE");
        }
        return plan;});}
    Run getRun(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);return validatedRun(ws,p,id);});}
    History listRuns(UUID ws,UUID p,String actor){return in(ws,()->{member(ws,p,actor,false);int total=count("SELECT count(*)::int FROM s6_stored_run WHERE workspace_id=? AND project_id=?",ws,p);return new History(db.queryForList("SELECT id FROM s6_stored_run WHERE workspace_id=? AND project_id=? ORDER BY created_at DESC,id LIMIT 100",UUID.class,ws,p).stream().map(id->run(ws,p,id)).toList(),total);});}
    List<RuleView> rules(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);assertRun(ws,p,id);var state=extendedRead(ws,p,id);return state==null?rules(ws,p,id):state.rules();});}
    List<Evidence> evidence(UUID ws,UUID p,String actor,UUID id){return in(ws,()->{member(ws,p,actor,false);assertRun(ws,p,id);var state=extendedRead(ws,p,id);return projectEvidence(ws,p,id,state);});}
    private List<Evidence> rawEvidence(UUID ws,UUID p,UUID id){return db.query("SELECT id,source,import_id,normalized_sha256,kind,ordinal FROM s6_stored_evidence WHERE workspace_id=? AND project_id=? AND run_id=? ORDER BY source,kind,ordinal,id",(r,n)->new Evidence(r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getString(4),r.getString(5),r.getObject(6,Integer.class)),ws,p,id);}
    private List<Evidence> projectEvidence(UUID ws,UUID p,UUID id,ExtendedRead state){
        var rows=state==null?rawEvidence(ws,p,id):state.evidence();
        String revision=db.queryForObject("SELECT p.evaluator_revision FROM s6_stored_run r JOIN s6_stored_plan p ON (r.workspace_id,r.project_id,r.plan_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",String.class,ws,p,id);
        boolean extended=StoredImportEvaluator.extendedRevision(revision),v22=StoredImportEvaluator.REVISION_V22.equals(revision),v21=StoredImportEvaluator.REVISION_V21.equals(revision)||v22&&StoredImportEvaluator.currentVideoFamily(state.plan().ruleIds()),v20=StoredImportEvaluator.REVISION_V20.equals(revision)||(v22||v21)&&StoredImportEvaluator.currentPassagesFamily(state.plan().ruleIds()),v19=StoredImportEvaluator.REVISION_V19.equals(revision)||(v22||v21||v20)&&StoredImportEvaluator.currentReadinessFamily(state.plan().ruleIds()),v18=StoredImportEvaluator.REVISION_V18.equals(revision)||(v22||v21||v20||v19)&&StoredImportEvaluator.currentTrafficFamily(state.plan().ruleIds()),v17=StoredImportEvaluator.REVISION_V17.equals(revision)||(v22||v21||v20||v19||v18)&&StoredImportEvaluator.currentHarFamily(state.plan().ruleIds()),v16=StoredImportEvaluator.REVISION_V16.equals(revision)||(v22||v21||v20||v19||v18||v17)&&StoredImportEvaluator.currentDeliveryFamily(state.plan().ruleIds()),v14=StoredImportEvaluator.serpRevision(revision)||(v22||v21||v20||v19||v18||v17||v16)&&StoredImportEvaluator.currentSerpRevision(state.plan().ruleIds())!=null;
        boolean v11=extended&&StoredImportEvaluator.effectiveBrowserRevision(revision,state.plan().ruleIds())!=null;
        boolean v10=StoredImportEvaluator.REVISION_V10.equals(revision)||extended&&StoredImportEvaluator.elmoLeaderRevision(revision,state.plan().ruleIds(),state.plan().sources());
        Plan v10Plan=extended?state.plan():v10?findPlan(ws,p,db.queryForObject("SELECT plan_id FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND id=?",UUID.class,ws,p,id)):null;
        boolean v9=StoredImportEvaluator.REVISION_V9.equals(revision)||(v10||extended)&&StoredImportEvaluator.ga4Revision(revision,v10Plan.ruleIds(),v10Plan.sources());
        if(rows.stream().filter(r->!BrowserComparisonStoredEvaluator.SOURCE.equals(r.source())&&!SerpAdvancedStoredEvaluator.SOURCE.equals(r.source())&&!LighthouseDeliveryStoredEvaluator.SOURCE.equals(r.source())&&!HarImageResponseStoredEvaluator.SOURCE.equals(r.source())&&!CanonryTrafficEventsStoredEvaluator.SOURCE.equals(r.source())&&!ElmoAgentReadinessStoredEvaluator.SOURCE.equals(r.source())&&!ElmoArticlePassagesStoredEvaluator.SOURCE.equals(r.source())&&!HarVideoResponseStoredEvaluator.SOURCE.equals(r.source())&&!ElmoAuditManifestStoredEvaluator.SOURCE.equals(r.source())).count()>(v9?3600:3500)||rows.stream().anyMatch(r->ElmoAuditManifestStoredEvaluator.SOURCE.equals(r.source())!=ElmoAuditManifestStoredEvaluator.KIND.equals(r.kind())||!v22&&ElmoAuditManifestStoredEvaluator.SOURCE.equals(r.source())||HarVideoResponseStoredEvaluator.SOURCE.equals(r.source())!=HarVideoResponseStoredEvaluator.KIND.equals(r.kind())||!v21&&HarVideoResponseStoredEvaluator.SOURCE.equals(r.source())||ElmoArticlePassagesStoredEvaluator.SOURCE.equals(r.source())!=ElmoArticlePassagesStoredEvaluator.KIND.equals(r.kind())||!v20&&ElmoArticlePassagesStoredEvaluator.SOURCE.equals(r.source())||ElmoAgentReadinessStoredEvaluator.SOURCE.equals(r.source())!=ElmoAgentReadinessStoredEvaluator.KIND.equals(r.kind())||!v19&&ElmoAgentReadinessStoredEvaluator.SOURCE.equals(r.source())||CanonryTrafficEventsStoredEvaluator.SOURCE.equals(r.source())!=CanonryTrafficEventsStoredEvaluator.KIND.equals(r.kind())||!v18&&CanonryTrafficEventsStoredEvaluator.SOURCE.equals(r.source())||HarImageResponseStoredEvaluator.SOURCE.equals(r.source())!=HarImageResponseStoredEvaluator.KIND.equals(r.kind())||!v17&&HarImageResponseStoredEvaluator.SOURCE.equals(r.source())||LighthouseDeliveryStoredEvaluator.SOURCE.equals(r.source())!=LighthouseDeliveryStoredEvaluator.KIND.equals(r.kind())||!v16&&LighthouseDeliveryStoredEvaluator.SOURCE.equals(r.source())||SerpAdvancedStoredEvaluator.SOURCE.equals(r.source())!=SerpAdvancedStoredEvaluator.KIND.equals(r.kind())||!v14&&SerpAdvancedStoredEvaluator.SOURCE.equals(r.source())||BrowserComparisonStoredEvaluator.SOURCE.equals(r.source())!=BrowserComparisonStoredEvaluator.KIND.equals(r.kind())||!v11&&BrowserComparisonStoredEvaluator.SOURCE.equals(r.source())||LighthouseStoredEvaluator.SOURCE.equals(r.source())!=
            (LighthouseStoredEvaluator.RESOURCE_KIND.equals(r.kind())||LighthouseStoredEvaluator.AUDIT_KIND.equals(r.kind()))||
            Ga4AiReferralStoredEvaluator.SOURCE.equals(r.source())!=Ga4AiReferralStoredEvaluator.KIND.equals(r.kind())||
            !v9&&Ga4AiReferralStoredEvaluator.SOURCE.equals(r.source())))throw problem(500,"INVALID_STORED_SOURCE");
        if(!v22&&!v21&&!v20&&!v19&&!v18&&!v17&&!v16&&!v14&&!v11&&!v9&&!v10&&rows.stream().noneMatch(r->r.kind().equals("QUERY")||r.kind().equals("LANDING")||r.source().equals("CANONRY_GRAPH")||GscJointStoredEvaluator.SOURCE.equals(r.source())||LighthouseStoredEvaluator.SOURCE.equals(r.source())))return rows;
        Plan plan=extended?state.plan():findPlan(ws,p,db.queryForObject("SELECT plan_id FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND id=?",UUID.class,ws,p,id));
        if(v10&&!extended)validateElmoHistory(ws,p,id,plan,rows);
        var analytics=new HashMap<String,JsonNode>();var projected=new ArrayList<Evidence>();GscJointStoredEvaluator.Verified joint=null;LighthouseStoredEvaluator.Verified lighthouse=null;Ga4AiReferralStoredEvaluator.Verified ga4=null;
        if(v9){
            // Revalidate the exact historical receipt even if its rule has no positive evidence.
            var selected=plan.sources().stream().filter(src->Ga4AiReferralStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
            if(selected!=null){
                var data=sourceData(ws,p,plan.configVersionId(),plan.catalogVersionId(),selected.source(),selected.importId(),plan.createdAt(),plan.maxAgeDays(),false);
                if(!data.source().equals(selected)||data.ga4AiReferral()==null)throw problem(500,"INVALID_STORED_SOURCE");
                ga4=data.ga4AiReferral();
            }
            var expected=Ga4AiReferralStoredEvaluator.evaluate(Ga4AiReferralStoredEvaluator.SUPPORTED_RULE,ga4).evidence().stream().map(Ga4AiReferralStoredEvaluator.Ref::ordinal).toList();
            var actual=rows.stream().filter(row->Ga4AiReferralStoredEvaluator.SOURCE.equals(row.source())).map(Evidence::ordinal).toList();
            if(!actual.equals(expected))throw problem(500,"INVALID_STORED_SOURCE");
        }
        for(var row:rows){
            if(ElmoAuditManifestStoredEvaluator.SOURCE.equals(row.source())){
                if(!v22||state.manifest()==null||row.ordinal()==null||!ElmoAuditManifestStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=ElmoAuditManifestStoredEvaluator.evidence(state.manifest(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(HarVideoResponseStoredEvaluator.SOURCE.equals(row.source())){
                if(!v21||state.video()==null||row.ordinal()==null||!HarVideoResponseStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=HarVideoResponseStoredEvaluator.evidence(state.video(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(ElmoArticlePassagesStoredEvaluator.SOURCE.equals(row.source())){
                if(!v20||state.passages()==null||row.ordinal()==null||!ElmoArticlePassagesStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=ElmoArticlePassagesStoredEvaluator.evidence(state.passages(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(ElmoAgentReadinessStoredEvaluator.SOURCE.equals(row.source())){
                if(!v19||state.readiness()==null||row.ordinal()==null||!ElmoAgentReadinessStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=ElmoAgentReadinessStoredEvaluator.evidence(state.readiness(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(CanonryTrafficEventsStoredEvaluator.SOURCE.equals(row.source())){
                if(!v18||state.traffic()==null||row.ordinal()==null||!CanonryTrafficEventsStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=CanonryTrafficEventsStoredEvaluator.evidence(state.traffic(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(HarImageResponseStoredEvaluator.SOURCE.equals(row.source())){
                if(!v17||state.har()==null||row.ordinal()==null||!HarImageResponseStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=HarImageResponseStoredEvaluator.evidence(state.har(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(LighthouseDeliveryStoredEvaluator.SOURCE.equals(row.source())){
                if(!v16||state.delivery()==null||row.ordinal()==null||!LighthouseDeliveryStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=LighthouseDeliveryStoredEvaluator.evidence(state.delivery(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(SerpAdvancedStoredEvaluator.SOURCE.equals(row.source())){
                if(!v14||state.serp()==null||row.ordinal()==null||!SerpAdvancedStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=SerpAdvancedStoredEvaluator.evidence(state.serp(),row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(BrowserComparisonStoredEvaluator.SOURCE.equals(row.source())){
                if(!v11||state.browser()==null||row.ordinal()==null||!BrowserComparisonStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!row.normalizedSha256().equals(ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                BrowserComparisonStoredEvaluator.BrowserProfile profile;
                try{profile=BrowserComparisonStoredEvaluator.evidence(state.browser(),row.ordinal());}catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,null,profile));
                continue;
            }
            if(Ga4AiReferralStoredEvaluator.SOURCE.equals(row.source())){
                if(!v9||ga4==null||row.ordinal()==null||row.ordinal()<1||!Ga4AiReferralStoredEvaluator.KIND.equals(row.kind()))throw problem(500,"INVALID_STORED_SOURCE");
                var snapshot=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!ga4AiReferralSnapshot(ga4.snapshot()).equals(snapshot)||!row.normalizedSha256().equals(snapshot.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var item=Ga4AiReferralStoredEvaluator.evidence(ga4,row.ordinal());
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),snapshot.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,null,null,item));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(LighthouseStoredEvaluator.SOURCE.equals(row.source())){
                if(!StoredImportEvaluator.lighthouseRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())||row.ordinal()==null)throw problem(500,"INVALID_STORED_SOURCE");
                var snapshot=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(lighthouse==null){
                    var data=sourceData(ws,p,plan.configVersionId(),plan.catalogVersionId(),row.source(),row.importId(),plan.createdAt(),plan.maxAgeDays(),false);
                    if(!data.source().equals(snapshot)||data.lighthouse()==null)throw problem(500,"INVALID_STORED_SOURCE");
                    lighthouse=data.lighthouse();
                }
                if(!lighthouseSnapshot(lighthouse.snapshot()).equals(snapshot)||!row.normalizedSha256().equals(snapshot.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");
                try{
                    var resource=LighthouseStoredEvaluator.RESOURCE_KIND.equals(row.kind())?LighthouseStoredEvaluator.resourceEvidence(lighthouse,row.ordinal()):null;
                    var audit=LighthouseStoredEvaluator.AUDIT_KIND.equals(row.kind())?LighthouseStoredEvaluator.auditEvidence(lighthouse,row.ordinal()):null;
                    if((resource==null)==(audit==null))throw new IllegalArgumentException();
                    projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),snapshot.normalizedSha256(),row.kind(),row.ordinal(),null,null,null,resource,audit));
                }catch(IllegalArgumentException invalid){throw problem(500,"INVALID_STORED_SOURCE");}
                continue;
            }
            if(GscJointStoredEvaluator.SOURCE.equals(row.source())){
                if(!StoredImportEvaluator.jointRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())||!GscJointStoredEvaluator.KIND.equals(row.kind())||row.ordinal()==null||row.ordinal()<1)throw problem(500,"INVALID_STORED_SOURCE");
                var snapshot=plan.sources().stream().filter(x->x.source().equals(row.source())&&x.importId().equals(row.importId())).findFirst().orElseThrow(()->problem(500,"INVALID_STORED_SOURCE"));
                if(joint==null){
                    var data=sourceData(ws,p,plan.configVersionId(),plan.catalogVersionId(),row.source(),row.importId(),plan.createdAt(),plan.maxAgeDays(),false);
                    if(!data.source().equals(snapshot)||data.joint()==null)throw problem(500,"INVALID_STORED_SOURCE");
                    joint=data.joint();
                }
                if(!joint.snapshot().importId().equals(row.importId())||!row.normalizedSha256().equals(snapshot.normalizedSha256())||row.ordinal()>joint.receipt().rows().size())throw problem(500,"INVALID_STORED_SOURCE");
                var normalized=joint.receipt().rows().get(row.ordinal()-1);
                if(normalized.ordinal()!=row.ordinal())throw problem(500,"INVALID_STORED_SOURCE");
                projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),null,null,jointJson.valueToTree(normalized)));
                continue;
            }
            if(!row.kind().equals("QUERY")&&!row.kind().equals("LANDING")&&!row.source().equals("CANONRY_GRAPH")){projected.add(row);continue;}
            JsonNode receipt=analytics.computeIfAbsent(row.source(),k->{var snapshot=plan.sources().stream().filter(x->x.source().equals(k)&&x.importId().equals(row.importId())).findFirst().orElseThrow(()->problem(500,"INVALID_STORED_SOURCE"));var source=sourceData(ws,p,plan.configVersionId(),k,row.importId(),plan.createdAt(),plan.maxAgeDays());if(!source.source().equals(snapshot)||!row.normalizedSha256().equals(snapshot.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");return source.receipt();});
            boolean graph=row.source().equals("CANONRY_GRAPH");JsonNode normalized=receipt.path(graph?(row.kind().equals("EDGE")?"edges":"pages"):"rows").path(row.ordinal()-1);if(!normalized.isObject()||normalized.path("ordinal").asInt()!=row.ordinal())throw problem(500,"INVALID_STORED_SOURCE");
            projected.add(new Evidence(row.evidenceId(),row.source(),row.importId(),row.normalizedSha256(),row.kind(),row.ordinal(),graph?null:normalized.deepCopy(),graph?normalized.deepCopy():null));
        }return List.copyOf(projected);}
    private List<RuleView> rules(UUID ws,UUID p,UUID id){
        String revision=db.queryForObject("SELECT p.evaluator_revision FROM s6_stored_run r JOIN s6_stored_plan p ON (r.workspace_id,r.project_id,r.plan_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",String.class,ws,p,id);
        List<String> selected=(StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision)||StoredImportEvaluator.REVISION_V20.equals(revision)||StoredImportEvaluator.REVISION_V19.equals(revision)||StoredImportEvaluator.REVISION_V18.equals(revision)||StoredImportEvaluator.REVISION_V13.equals(revision)||StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision)||StoredImportEvaluator.serpRevision(revision))?decode(db.queryForObject("SELECT p.rule_ids::text FROM s6_stored_run r JOIN s6_stored_plan p ON (r.workspace_id,r.project_id,r.plan_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",String.class,ws,p,id),new TypeReference<List<String>>(){}):List.of();
        String browserRevision=StoredImportEvaluator.effectiveBrowserRevision(revision,selected);
        return db.query("SELECT rule_id,status,verdict,complete,reason_codes::text,missing_sources::text,evidence_ids::text,matched_evidence_count,omitted_evidence_count,(to_jsonb(s6_stored_rule_result)->'witness_groups')::text,(to_jsonb(s6_stored_rule_result)->'joint_witness_groups')::text,(to_jsonb(s6_stored_rule_result)->'browser_witness_groups')::text,(to_jsonb(s6_stored_rule_result)->'canonry_issue_witness_groups')::text,(to_jsonb(s6_stored_rule_result)->'serp_witness_groups')::text FROM s6_stored_rule_result WHERE workspace_id=? AND project_id=? AND run_id=? ORDER BY rule_id",(r,n)->{
        JsonNode graph=witnessGroups(r.getString(10)),joint=witnessGroups(r.getString(11)),browser=witnessGroups(r.getString(12)),canonry=witnessGroups(r.getString(13)),serp=witnessGroups(r.getString(14));
        boolean browserRule=StoredImportEvaluator.browserRule(browserRevision,r.getString(1)),canonryRule=StoredImportEvaluator.canonryRule(revision,r.getString(1)),serpRule=StoredImportEvaluator.serpGroupRule(revision,r.getString(1)),positionRule=StoredImportEvaluator.serpPositionRule(revision,r.getString(1)),deliveryRule=StoredImportEvaluator.deliveryRule(revision,r.getString(1)),harRule=StoredImportEvaluator.harRule(revision,r.getString(1)),trafficRule=StoredImportEvaluator.trafficRule(revision,r.getString(1)),readinessRule=StoredImportEvaluator.readinessRule(revision,r.getString(1)),passagesRule=StoredImportEvaluator.passagesRule(revision,r.getString(1)),videoRule=StoredImportEvaluator.videoRule(revision,r.getString(1)),manifestRule=StoredImportEvaluator.manifestRule(revision,r.getString(1));
         if(manifestRule&&(r.getInt(8)!=("PARTIAL".equals(r.getString(3))?39:0)||r.getInt(9)!=0))throw problem(500,"INVALID_STORED_RESULT");
         if((manifestRule||videoRule||passagesRule||readinessRule||trafficRule||harRule)&&(serp!=null||graph!=null||joint!=null||browser!=null||canonry!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))||r.getInt(8)>100||r.getInt(9)!=0))throw problem(500,"INVALID_STORED_RESULT");
        if(deliveryRule&&(serp!=null||graph!=null||joint!=null||browser!=null||canonry!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))||r.getInt(8)>200||r.getInt(9)>100))throw problem(500,"INVALID_STORED_RESULT");
        if(positionRule&&(serp!=null||graph!=null||joint!=null||browser!=null||canonry!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))||r.getInt(8)>100||r.getInt(9)!=0))throw problem(500,"INVALID_STORED_RESULT");
        if(serpRule!=(serp!=null)||serpRule&&(graph!=null||joint!=null||browser!=null||canonry!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))))throw problem(500,"INVALID_STORED_RESULT");
        List<SerpAdvancedStoredEvaluator.PublicGroup> serpGroups=null;
        if(serpRule)try{serpGroups=SerpAdvancedStoredEvaluator.parsePublicGroups(serp,r.getString(1));}
        catch(RuntimeException invalid){throw problem(500,"INVALID_STORED_RESULT");}
        if(canonryRule!=(canonry!=null)||canonryRule&&(graph!=null||joint!=null||browser!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))))throw problem(500,"INVALID_STORED_RESULT");
        List<CanonryPageFindingStoredEvaluator.PublicGroup> canonryGroups=null;
        if(canonryRule)try{canonryGroups=CanonryPageFindingStoredEvaluator.parsePublicGroups(canonry,r.getString(1));}
        catch(RuntimeException invalid){throw problem(500,"INVALID_STORED_RESULT");}
        if(browserRule!=(browser!=null)||browserRule&&(graph!=null||joint!=null||r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))))throw problem(500,"INVALID_STORED_RESULT");
        List<BrowserComparisonStoredEvaluator.PublicGroup> groups=null;
        if(browserRule)try{groups=BrowserComparisonStoredEvaluator.parsePublicGroups(browser);
            boolean crossPage=StoredImportEvaluator.REVISION_V12.equals(browserRevision)&&"M-23".equals(r.getString(1));
            if(groups.stream().anyMatch(g->crossPage!=(g instanceof BrowserComparisonStoredEvaluator.CrossPageMainTextEqualView))||crossPage&&(groups.size()>49||r.getInt(8)>50||r.getInt(9)!=0))throw problem(500,"INVALID_STORED_RESULT");
        }catch(RuntimeException invalid){throw problem(500,"INVALID_STORED_RESULT");}
        boolean lighthouse=(StoredImportEvaluator.REVISION_V8.equals(revision)||StoredImportEvaluator.REVISION_V9.equals(revision)||StoredImportEvaluator.REVISION_V10.equals(revision)||StoredImportEvaluator.extendedRevision(revision))&&LighthouseStoredEvaluator.SUPPORTED.contains(r.getString(1));
        boolean ga4=(StoredImportEvaluator.REVISION_V9.equals(revision)||StoredImportEvaluator.REVISION_V10.equals(revision)||StoredImportEvaluator.extendedRevision(revision))&&Ga4AiReferralStoredEvaluator.SUPPORTED_RULE.equals(r.getString(1));
        if(graph!=null&&joint!=null||(lighthouse||ga4)&&(graph!=null||joint!=null))throw problem(500,"STORED_DECODING_ERROR");
        if(ga4&&(r.getBoolean(4)||!"COMPLETED".equals(r.getString(2))||!Set.of("PARTIAL","NO_DATA").contains(r.getString(3))))throw problem(500,"INVALID_STORED_SOURCE");
        return new RuleView(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4),decode(r.getString(5),new TypeReference<List<String>>(){}),decode(r.getString(6),new TypeReference<List<String>>(){}),decode(r.getString(7),new TypeReference<List<UUID>>(){}),r.getInt(8),r.getInt(9),graph,graph!=null||joint!=null||lighthouse||ga4||browserRule||canonryRule||serpRule||positionRule||deliveryRule||harRule||trafficRule||readinessRule||passagesRule||videoRule||manifestRule?Boolean.FALSE:null,joint,groups,canonryGroups,serpGroups);
    },ws,p,id);}
    private record ExtendedRead(Plan plan,List<RuleView> rules,List<Evidence> evidence,BrowserComparisonStoredEvaluator.Verified browser,SerpAdvancedStoredEvaluator.Verified serp,LighthouseDeliveryStoredEvaluator.Verified delivery,HarImageResponseStoredEvaluator.Verified har,CanonryTrafficEventsStoredEvaluator.Verified traffic,ElmoAgentReadinessStoredEvaluator.Verified readiness,ElmoArticlePassagesStoredEvaluator.Verified passages,HarVideoResponseStoredEvaluator.Verified video,ElmoAuditManifestStoredEvaluator.Verified manifest){}
    private BrowserComparisonStoredEvaluator.Verified validateExtendedPlan(UUID ws,UUID p,Plan plan,boolean strict){
        try{
            if(!Boolean.TRUE.equals(db.queryForObject("SELECT s6m_plan_proof(p) FROM s6_stored_plan p WHERE p.workspace_id=? AND p.project_id=? AND p.id=?",Boolean.class,ws,p,plan.planId())))throw problem(500,"INVALID_STORED_SOURCE");
            if(StoredImportEvaluator.REVISION_V13.equals(plan.evaluatorRevision())||(((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V18.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V17.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V16.equals(plan.evaluatorRevision())||StoredImportEvaluator.serpRevision(plan.evaluatorRevision()))&&StoredImportEvaluator.currentCanonryFamily(plan.ruleIds()))loadCanonrySnapshot(ws,p,plan,strict);
            if(((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V18.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V17.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V16.equals(plan.evaluatorRevision())||StoredImportEvaluator.serpRevision(plan.evaluatorRevision()))loadSerpSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V16.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V17.equals(plan.evaluatorRevision())||((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V18.equals(plan.evaluatorRevision()))loadDeliverySnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V17.equals(plan.evaluatorRevision())||((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V18.equals(plan.evaluatorRevision()))loadHarSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision()))loadManifestSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())&&StoredImportEvaluator.currentVideoFamily(plan.ruleIds()))loadVideoSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision())||(StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))&&StoredImportEvaluator.currentPassagesFamily(plan.ruleIds()))loadPassagesSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision())||((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))&&StoredImportEvaluator.currentReadinessFamily(plan.ruleIds()))loadReadinessSnapshot(ws,p,plan,strict);
            if(StoredImportEvaluator.REVISION_V18.equals(plan.evaluatorRevision())||(((StoredImportEvaluator.REVISION_V22.equals(plan.evaluatorRevision())||StoredImportEvaluator.REVISION_V21.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V20.equals(plan.evaluatorRevision()))||StoredImportEvaluator.REVISION_V19.equals(plan.evaluatorRevision()))&&StoredImportEvaluator.currentTrafficFamily(plan.ruleIds()))loadTrafficSnapshot(ws,p,plan,strict);
            return loadBrowserSnapshot(ws,p,plan,strict);
        }catch(org.springframework.dao.DataAccessException e){
            var mapped=typedSourceSqlProblem(e);if(mapped!=null&&strict)throw mapped;throw problem(500,"INVALID_STORED_SOURCE");
        }
    }
    private BrowserComparisonStoredEvaluator.Verified loadBrowserSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->BrowserComparisonStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.browserComparison()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data.browserComparison();
    }
    private SourceData loadCanonrySnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->"CANONRY".equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.canonryPageFinding()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadSerpSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->SerpAdvancedStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.serpAdvanced()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadManifestSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->ElmoAuditManifestStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.elmoAuditManifest()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadVideoSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->HarVideoResponseStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.harVideoResponse()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadPassagesSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->ElmoArticlePassagesStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.elmoArticlePassages()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadReadinessSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->ElmoAgentReadinessStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.elmoAgentReadiness()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadTrafficSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->CanonryTrafficEventsStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.canonryTrafficEvents()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadHarSnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->HarImageResponseStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.harImageResponse()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private SourceData loadDeliverySnapshot(UUID ws,UUID p,Plan plan,boolean strict){
        var selected=plan.sources().stream().filter(src->LighthouseDeliveryStoredEvaluator.SOURCE.equals(src.source())).findFirst().orElse(null);
        if(selected==null)return null;
        var data=planSourceData(ws,p,plan,selected,strict);
        if(data.lighthouseDelivery()==null||!data.source().equals(selected))throw problem(500,"INVALID_STORED_SOURCE");
        return data;
    }
    private Run validatedRun(UUID ws,UUID p,UUID id){
        var run=run(ws,p,id);if(StoredImportEvaluator.extendedRevision(run.evaluatorRevision()))extendedRead(ws,p,id);
        return run;
    }
    /** Dedicated read-only validation. Neither run proof nor raw readers call public endpoint methods. */
    private ExtendedRead extendedRead(UUID ws,UUID p,UUID id){
        String revision=db.queryForObject("SELECT p.evaluator_revision FROM s6_stored_run r JOIN s6_stored_plan p ON (r.workspace_id,r.project_id,r.plan_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",String.class,ws,p,id);
        if(!StoredImportEvaluator.extendedRevision(revision))return null;
        try{
            if(!Boolean.TRUE.equals(db.queryForObject("SELECT s6m_run_proof(?,?,?)",Boolean.class,ws,p,id)))throw problem(500,"INVALID_STORED_RESULT");
            Plan plan=findPlan(ws,p,db.queryForObject("SELECT plan_id FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND id=?",UUID.class,ws,p,id));
            var selected=plan.sources().stream().filter(x->BrowserComparisonStoredEvaluator.SOURCE.equals(x.source())).findFirst().orElse(null);
            var browser=loadBrowserSnapshot(ws,p,plan,false);
            var canonry=(StoredImportEvaluator.REVISION_V13.equals(revision)||(((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))||StoredImportEvaluator.REVISION_V19.equals(revision)||StoredImportEvaluator.REVISION_V18.equals(revision)||StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision)||StoredImportEvaluator.serpRevision(revision))&&StoredImportEvaluator.currentCanonryFamily(plan.ruleIds()))?loadCanonrySnapshot(ws,p,plan,false):null;
            var serp=(((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))||StoredImportEvaluator.REVISION_V19.equals(revision)||StoredImportEvaluator.REVISION_V18.equals(revision)||StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision)||StoredImportEvaluator.serpRevision(revision))?loadSerpSnapshot(ws,p,plan,false):null;
            var delivery=(((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))||StoredImportEvaluator.REVISION_V19.equals(revision)||StoredImportEvaluator.REVISION_V18.equals(revision)||StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision))?loadDeliverySnapshot(ws,p,plan,false):null;
            var har=(((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))||StoredImportEvaluator.REVISION_V19.equals(revision)||StoredImportEvaluator.REVISION_V18.equals(revision)||StoredImportEvaluator.REVISION_V17.equals(revision))?loadHarSnapshot(ws,p,plan,false):null;
            var traffic=(StoredImportEvaluator.REVISION_V18.equals(revision)||(((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))||StoredImportEvaluator.REVISION_V19.equals(revision))&&StoredImportEvaluator.currentTrafficFamily(plan.ruleIds()))?loadTrafficSnapshot(ws,p,plan,false):null;
            var readiness=(StoredImportEvaluator.REVISION_V19.equals(revision)||((StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))||StoredImportEvaluator.REVISION_V20.equals(revision))&&StoredImportEvaluator.currentReadinessFamily(plan.ruleIds()))?loadReadinessSnapshot(ws,p,plan,false):null;
            var manifest=StoredImportEvaluator.REVISION_V22.equals(revision)?loadManifestSnapshot(ws,p,plan,false):null;
            var video=StoredImportEvaluator.REVISION_V21.equals(revision)||StoredImportEvaluator.REVISION_V22.equals(revision)&&StoredImportEvaluator.currentVideoFamily(plan.ruleIds())?loadVideoSnapshot(ws,p,plan,false):null;
            var passages=StoredImportEvaluator.REVISION_V20.equals(revision)||(StoredImportEvaluator.REVISION_V22.equals(revision)||StoredImportEvaluator.REVISION_V21.equals(revision))&&StoredImportEvaluator.currentPassagesFamily(plan.ruleIds())?loadPassagesSnapshot(ws,p,plan,false):null;
            var inputs=new ArrayList<SourceData>();
            for(var source:plan.sources()){
                var data=source.equals(selected)?new SourceData(selected,null,ws,null,null,null,browser):canonry!=null&&source.equals(canonry.source())?canonry:serp!=null&&source.equals(serp.source())?serp:delivery!=null&&source.equals(delivery.source())?delivery:har!=null&&source.equals(har.source())?har:traffic!=null&&source.equals(traffic.source())?traffic:readiness!=null&&source.equals(readiness.source())?readiness:manifest!=null&&source.equals(manifest.source())?manifest:video!=null&&source.equals(video.source())?video:passages!=null&&source.equals(passages.source())?passages:planSourceData(ws,p,plan,source,false);
                if(!data.source().equals(source))throw problem(500,"INVALID_STORED_SOURCE");inputs.add(data);
            }
            // Recompute only recorded V11 with exactly frozen receipts and residual revision. Never re-evaluate older runs.
            var expected=new StoredImportEvaluator().evaluate(plan,List.copyOf(inputs));
            var rows=rawEvidence(ws,p,id);var views=rules(ws,p,id);
            var byRef=new HashMap<EvidenceRef,UUID>();var byId=new HashMap<UUID,Evidence>();
            for(var row:rows){
                var src=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");
                if(!Objects.equals(row.normalizedSha256(),src.normalizedSha256())||byId.put(row.evidenceId(),row)!=null||
                    byRef.put(new EvidenceRef(row.source(),row.importId(),row.kind(),row.ordinal()),row.evidenceId())!=null)throw problem(500,"INVALID_STORED_RESULT");
            }
            var expectedRefs=new HashSet<EvidenceRef>();var expectedRules=new HashMap<String,Outcome>();
            for(var outcome:expected){if(expectedRules.put(outcome.ruleId(),outcome)!=null)throw problem(500,"INVALID_STORED_RESULT");expectedRefs.addAll(outcome.evidence());}
            if(!expectedRefs.equals(byRef.keySet())||views.size()!=plan.ruleIds().size()||expectedRules.size()!=plan.ruleIds().size())throw problem(500,"INVALID_STORED_RESULT");
            var used=new HashSet<UUID>();var seenRules=new HashSet<String>();
            for(var view:views){
                var outcome=expectedRules.get(view.ruleId());
                if(outcome==null||!seenRules.add(view.ruleId())||new HashSet<>(view.evidenceIds()).size()!=view.evidenceIds().size())throw problem(500,"INVALID_STORED_RESULT");
                var links=outcome.evidence().stream().map(byRef::get).toList();
                if(links.contains(null)||!links.equals(view.evidenceIds())||!view.status().equals(outcome.status())||!view.verdict().equals(outcome.verdict())||
                    view.complete()!=outcome.complete()||!view.reasonCodes().equals(outcome.reasonCodes())||!view.missingSources().equals(outcome.missingSources())||
                    view.matchedEvidenceCount()!=outcome.matchedEvidenceCount()||view.omittedEvidenceCount()!=outcome.omittedEvidenceCount()||
                    !Objects.equals(view.witnessGroups(),encodedTree(outcome.witnessGroups()))||!Objects.equals(view.jointWitnessGroups(),encodedTree(outcome.jointWitnessGroups())))throw problem(500,"INVALID_STORED_RESULT");
                used.addAll(view.evidenceIds());
                if(outcome.browserOutcome()!=null){
                    var groups=BrowserComparisonStoredEvaluator.projectGroups(outcome.browserOutcome(),ord->byRef.get(new EvidenceRef(BrowserComparisonStoredEvaluator.SOURCE,selected.importId(),BrowserComparisonStoredEvaluator.KIND,ord)));
                    if(!Boolean.FALSE.equals(view.authorizesMetricPass())||!groups.equals(view.browserWitnessGroups()))throw problem(500,"INVALID_STORED_RESULT");
                }else if(view.browserWitnessGroups()!=null||view.evidenceIds().stream().anyMatch(e->BrowserComparisonStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(outcome.canonryOutcome()!=null){
                    var groups=CanonryPageFindingStoredEvaluator.projectGroups(outcome.canonryOutcome(),ref->byRef.get(new EvidenceRef("CANONRY",canonry.source().importId(),ref.kind(),ref.ordinal())));
                    if(!Boolean.FALSE.equals(view.authorizesMetricPass())||!groups.equals(view.canonryIssueWitnessGroups()))throw problem(500,"INVALID_STORED_RESULT");
                }else if(view.canonryIssueWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.serpPositionRule(revision,view.ruleId())){
                    if(outcome.serpOutcome()==null||!outcome.serpOutcome().groups().isEmpty()||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.serpOutcome()!=null){
                    var groups=SerpAdvancedStoredEvaluator.projectGroups(outcome.serpOutcome(),ord->byRef.get(new EvidenceRef(SerpAdvancedStoredEvaluator.SOURCE,serp.source().importId(),SerpAdvancedStoredEvaluator.KIND,ord)));
                    if(!Boolean.FALSE.equals(view.authorizesMetricPass())||!groups.equals(view.serpWitnessGroups()))throw problem(500,"INVALID_STORED_RESULT");
                }else if(view.serpWitnessGroups()!=null||view.evidenceIds().stream().anyMatch(e->SerpAdvancedStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.deliveryRule(revision,view.ruleId())){
                    if(outcome.deliveryOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.deliveryOutcome()!=null||view.evidenceIds().stream().anyMatch(e->LighthouseDeliveryStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.harRule(revision,view.ruleId())){
                    if(outcome.harOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.harOutcome()!=null||view.evidenceIds().stream().anyMatch(e->HarImageResponseStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.manifestRule(revision,view.ruleId())){
                    if(outcome.manifestOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.manifestOutcome()!=null||view.evidenceIds().stream().anyMatch(e->ElmoAuditManifestStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.videoRule(revision,view.ruleId())){
                    if(outcome.videoOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.videoOutcome()!=null||view.evidenceIds().stream().anyMatch(e->HarVideoResponseStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.passagesRule(revision,view.ruleId())){
                    if(outcome.passagesOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.passagesOutcome()!=null||view.evidenceIds().stream().anyMatch(e->ElmoArticlePassagesStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.readinessRule(revision,view.ruleId())){
                    if(outcome.readinessOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.readinessOutcome()!=null||view.evidenceIds().stream().anyMatch(e->ElmoAgentReadinessStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
                if(StoredImportEvaluator.trafficRule(revision,view.ruleId())){
                    if(outcome.trafficOutcome()==null||!Boolean.FALSE.equals(view.authorizesMetricPass())||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.browserWitnessGroups()!=null||view.canonryIssueWitnessGroups()!=null||view.serpWitnessGroups()!=null)throw problem(500,"INVALID_STORED_RESULT");
                }else if(outcome.trafficOutcome()!=null||view.evidenceIds().stream().anyMatch(e->CanonryTrafficEventsStoredEvaluator.SOURCE.equals(byId.get(e).source())))throw problem(500,"INVALID_STORED_RESULT");
            }
            if(!used.equals(byId.keySet())||!seenRules.equals(new HashSet<>(plan.ruleIds())))throw problem(500,"INVALID_STORED_RESULT");
            StoredImportEvaluator.validateV11Partition(plan,expected);
            return new ExtendedRead(plan,List.copyOf(views),List.copyOf(rows),browser,serp==null?null:serp.serpAdvanced(),delivery==null?null:delivery.lighthouseDelivery(),har==null?null:har.harImageResponse(),traffic==null?null:traffic.canonryTrafficEvents(),readiness==null?null:readiness.elmoAgentReadiness(),passages==null?null:passages.elmoArticlePassages(),video==null?null:video.harVideoResponse(),manifest==null?null:manifest.elmoAuditManifest());
        }catch(org.springframework.dao.DataAccessException e){var mapped=typedSourceSqlProblem(e);if(mapped!=null&&mapped.status()==500)throw mapped;throw problem(500,"INVALID_STORED_RESULT");}
        catch(IllegalArgumentException ex){throw problem(500,"INVALID_STORED_SOURCE");}
    }
    private JsonNode encodedTree(Object value){if(value==null)return null;try{return json.readTree(encode(value));}catch(Exception e){throw problem(500,"INVALID_STORED_RESULT");}}
    private Run run(UUID ws,UUID p,UUID id){
        var rows=db.query("SELECT r.id,r.project_id,r.plan_id,p.config_version_id,p.catalog_version,r.status,r.created_at,r.finished_at,jsonb_array_length(p.rule_ids),p.evaluator_revision FROM s6_stored_run r JOIN s6_stored_plan p ON (r.workspace_id,r.project_id,r.plan_id)=(p.workspace_id,p.project_id,p.id) WHERE r.workspace_id=? AND r.project_id=? AND r.id=?",(r,n)->new BaseRun(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getString(5),r.getString(6),instant(r,7),instant(r,8),r.getInt(9),r.getString(10)),ws,p,id);
        if(rows.isEmpty())throw problem(404,"STORED_RUN_NOT_FOUND");var r=rows.getFirst();
        Map<String,Integer> exec=new LinkedHashMap<>(),verdict=new LinkedHashMap<>();for(String s:List.of("QUEUED","RUNNING","COMPLETED","SKIPPED","ERROR","CANCELLED"))exec.put(s,0);for(String s:List.of("PASS","FAIL","PARTIAL","NO_DATA","NOT_APPLICABLE","MANUAL_REVIEW"))verdict.put(s,0);
        db.query("SELECT status,verdict,count(*)::int AS n FROM s6_stored_rule_result WHERE workspace_id=? AND project_id=? AND run_id=? GROUP BY status,verdict",rs->{exec.merge(rs.getString(1),rs.getInt(3),Integer::sum);verdict.merge(rs.getString(2),rs.getInt(3),Integer::sum);},ws,p,id);
        return new Run(r.id(),r.projectId(),r.planId(),r.configId(),r.catalog(),r.status(),r.created(),r.finished(),r.selected(),Map.copyOf(exec),Map.copyOf(verdict),r.evaluatorRevision());
    }
    private record BaseRun(UUID id,UUID projectId,UUID planId,UUID configId,String catalog,String status,Instant created,Instant finished,int selected,String evaluatorRevision){}
    private Plan findPlan(UUID ws,UUID p,UUID id){var rows=db.query("SELECT "+PLAN_COLS+" FROM s6_stored_plan WHERE workspace_id=? AND project_id=? AND id=?",this::plan,ws,p,id);if(rows.isEmpty())throw problem(404,"STORED_PLAN_NOT_FOUND");return rows.getFirst();}
    private Plan plan(ResultSet r,int n)throws SQLException{
        try{return decodePlan(r,n);}catch(IllegalArgumentException invalid){if(StoredImportEvaluator.extendedRevision(r.getString(12)))throw problem(500,"INVALID_STORED_SOURCE");throw invalid;}
    }
    private Plan decodePlan(ResultSet r,int n)throws SQLException{
        List<String> rules=decode(r.getString(8),new TypeReference<List<String>>(){});String revision=r.getString(12);List<SourceSnapshot> src=decodeSources(r.getString(9),revision,rules);Set<String> supported=switch(revision){case "stored-import-evaluator-v22"->StoredImportEvaluator.manifestPlanSupported(rules,src);case "stored-import-evaluator-v21"->StoredImportEvaluator.videoPlanSupported(rules,src);case "stored-import-evaluator-v20"->StoredImportEvaluator.passagesPlanSupported(rules,src);case "stored-import-evaluator-v19"->StoredImportEvaluator.readinessPlanSupported(rules,src);case "stored-import-evaluator-v18"->StoredImportEvaluator.trafficPlanSupported(rules,src);case "stored-import-evaluator-v17"->StoredImportEvaluator.harPlanSupported(rules,src);case "stored-import-evaluator-v16"->StoredImportEvaluator.deliveryPlanSupported(rules,src);case "stored-import-evaluator-v15","stored-import-evaluator-v14"->StoredImportEvaluator.serpPlanSupported(revision,rules,src);case "stored-import-evaluator-v13"->StoredImportEvaluator.canonryPlanSupported(rules,src);case "stored-import-evaluator-v12","stored-import-evaluator-v11"->StoredImportEvaluator.browserPlanSupported(revision,rules,src);case "stored-import-evaluator-v10"->StoredImportEvaluator.v10PlanSupported(rules,src);case "stored-import-evaluator-v9"->StoredImportEvaluator.v9PlanSupported(rules,src);case "stored-import-evaluator-v8"->StoredImportEvaluator.v8PlanSupported(rules,src);case "stored-import-evaluator-v7"->StoredImportEvaluator.v7PlanSupported(rules,src);case "stored-import-evaluator-v6"->StoredImportEvaluator.v6PlanSupported(rules,src);case "stored-import-evaluator-v5"->SUPPORTED_V5;case "stored-import-evaluator-v4"->SUPPORTED;case "stored-import-evaluator-v3"->SUPPORTED_V3;case "stored-import-evaluator-v2"->SUPPORTED_V2;case "stored-import-evaluator-v1"->SUPPORTED_V1;default->throw problem(500,"INVALID_STORED_REVISION");};List<CanonryGraphEvaluator.Policy> previous;List<CanonryWitnessEvaluator.Policy> witnesses;
        if(StoredImportEvaluator.REVISION_V6.equals(StoredImportEvaluator.graphRevision(revision,rules,src))){
            try{
                var old=new ArrayList<CanonryGraphEvaluator.Policy>();var added=new ArrayList<CanonryWitnessEvaluator.Policy>();var rows=json.readTree(r.getString(13));
                if(!rows.isArray())throw new IllegalArgumentException();
                for(JsonNode row:rows){String id=row.path("ruleId").asText();if(CanonryWitnessEvaluator.SUPPORTED.contains(id))added.add(json.treeToValue(row,CanonryWitnessEvaluator.Policy.class));else old.add(json.treeToValue(row,CanonryGraphEvaluator.Policy.class));}
                previous=List.copyOf(old);witnesses=List.copyOf(added);
            }catch(Exception invalid){throw problem(500,"STORED_DECODING_ERROR");}
        }else{previous=decode(r.getString(13),new TypeReference<List<CanonryGraphEvaluator.Policy>>(){});witnesses=List.of();}
        List<GscJointStoredEvaluator.Policy> joint=null;
        if(StoredImportEvaluator.jointRevision(revision,rules,src)){
            try{
                JsonNode sourceRows=jointJson.readTree(r.getString(9));
                if(!sourceRows.isArray()||sourceRows.size()!=src.size())throw new IllegalArgumentException();
                for(int i=0;i<src.size();i++)if(GscJointStoredEvaluator.SOURCE.equals(src.get(i).source())&&
                    !jointSnapshot(GscJointReceiptDecoder.snapshot(sourceRows.get(i))).equals(src.get(i)))throw new IllegalArgumentException();
                JsonNode rows=jointJson.readTree(r.getString(14));
                joint=StoredImportService.parseJointPoliciesArray(rows,rules);
                if(!rows.equals(jointJson.valueToTree(jointPolicyRows(joint))))throw new IllegalArgumentException();
            }catch(Exception invalid){throw problem(500,"STORED_DECODING_ERROR");}
        }else if(r.getString(14)!=null&&!"null".equals(r.getString(14)))throw problem(500,"STORED_DECODING_ERROR");
        ElmoLeaderStoredEvaluator.Policy leader=null;
        String leaderRaw=r.getString(15);try{if(StoredImportEvaluator.elmoLeaderRevision(revision,rules,src)){leader=ElmoLeaderStoredEvaluator.policy(json.readTree(leaderRaw),true);}else if(leaderRaw!=null&&!"null".equals(leaderRaw))throw new IllegalArgumentException();}catch(Exception e){throw problem(500,"STORED_DECODING_ERROR");}
        return new Plan(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getString(4),r.getString(5),instant(r,6),instant(r,7),rules,src,r.getInt(10),decode(r.getString(11),new TypeReference<List<String>>(){}),rules.stream().filter(supported::contains).toList(),rules.stream().filter(x->!supported.contains(x)).toList(),revision,previous,witnesses,joint,leader);
    }
    private List<SourceSnapshot> decodeSources(String raw,String revision,List<String> rules){
        boolean v13=StoredImportEvaluator.REVISION_V13.equals(revision),v22=StoredImportEvaluator.REVISION_V22.equals(revision),v21=StoredImportEvaluator.REVISION_V21.equals(revision)||v22&&StoredImportEvaluator.currentVideoFamily(rules),v20=StoredImportEvaluator.REVISION_V20.equals(revision)||(v22||v21)&&StoredImportEvaluator.currentPassagesFamily(rules),v19=StoredImportEvaluator.REVISION_V19.equals(revision)||(v22||v21||v20)&&StoredImportEvaluator.currentReadinessFamily(rules),v18=StoredImportEvaluator.REVISION_V18.equals(revision)||(v22||v21||v20||v19)&&StoredImportEvaluator.currentTrafficFamily(rules),v17=StoredImportEvaluator.REVISION_V17.equals(revision)||(v22||v21||v20||v19||v18)&&StoredImportEvaluator.currentHarFamily(rules),v16=StoredImportEvaluator.REVISION_V16.equals(revision)||(v22||v21||v20||v19||v18||v17)&&StoredImportEvaluator.currentDeliveryFamily(rules),v14=StoredImportEvaluator.serpRevision(revision)||(v22||v21||v20||v19||v18||v17||v16)&&StoredImportEvaluator.currentSerpRevision(rules)!=null;
        String browserRevision=StoredImportEvaluator.effectiveBrowserRevision(revision,rules);
        boolean v11=browserRevision!=null;
        boolean v10=StoredImportEvaluator.REVISION_V10.equals(revision);
        boolean v9=StoredImportEvaluator.REVISION_V9.equals(revision)||v10||v11||v13||v14||v16||v17||v18||v19||v20||v21||v22;
        if(!StoredImportEvaluator.REVISION_V8.equals(revision)&&!v9){
            List<SourceSnapshot> rows=decode(raw,new TypeReference<List<SourceSnapshot>>(){});
            if(rows.stream().anyMatch(x->LighthouseStoredEvaluator.SOURCE.equals(x.source())||Ga4AiReferralStoredEvaluator.SOURCE.equals(x.source())||BrowserComparisonStoredEvaluator.SOURCE.equals(x.source())||SerpAdvancedStoredEvaluator.SOURCE.equals(x.source())||LighthouseDeliveryStoredEvaluator.SOURCE.equals(x.source())||HarImageResponseStoredEvaluator.SOURCE.equals(x.source())||CanonryTrafficEventsStoredEvaluator.SOURCE.equals(x.source())||ElmoAgentReadinessStoredEvaluator.SOURCE.equals(x.source())||ElmoArticlePassagesStoredEvaluator.SOURCE.equals(x.source())||HarVideoResponseStoredEvaluator.SOURCE.equals(x.source())||ElmoAuditManifestStoredEvaluator.SOURCE.equals(x.source())))throw problem(500,"INVALID_STORED_SOURCE");
            return rows;
        }
        try{
            JsonNode rows=jointJson.readTree(raw);
            if(!rows.isArray()||rows.isEmpty()||rows.size()>(v22?21:v21?20:v20?19:v19?18:v18?17:v17?16:v16?15:v14?14:v11||v13?13:v9?12:11))throw new IllegalArgumentException();
            var out=new ArrayList<SourceSnapshot>();var names=new HashSet<String>();var ids=new HashSet<UUID>();
            for(JsonNode row:rows){
                String name=row.path("source").asText();
                if(!v22&&ElmoAuditManifestStoredEvaluator.SOURCE.equals(name)||!v21&&HarVideoResponseStoredEvaluator.SOURCE.equals(name)||!v20&&ElmoArticlePassagesStoredEvaluator.SOURCE.equals(name)||!v19&&ElmoAgentReadinessStoredEvaluator.SOURCE.equals(name)||!v18&&CanonryTrafficEventsStoredEvaluator.SOURCE.equals(name)||!v17&&HarImageResponseStoredEvaluator.SOURCE.equals(name)||!v16&&LighthouseDeliveryStoredEvaluator.SOURCE.equals(name)||!v14&&SerpAdvancedStoredEvaluator.SOURCE.equals(name)||!v9&&Ga4AiReferralStoredEvaluator.SOURCE.equals(name)||!v11&&BrowserComparisonStoredEvaluator.SOURCE.equals(name))throw new IllegalArgumentException();
                SourceSnapshot source=ElmoAuditManifestStoredEvaluator.SOURCE.equals(name)?elmoAuditManifestSnapshot(ElmoAuditManifestStoredReceiptDecoder.snapshot(row)):HarVideoResponseStoredEvaluator.SOURCE.equals(name)?harVideoResponseSnapshot(HarVideoResponseStoredReceiptDecoder.snapshot(row)):ElmoArticlePassagesStoredEvaluator.SOURCE.equals(name)?elmoArticlePassagesSnapshot(ElmoArticlePassagesStoredReceiptDecoder.snapshot(row)):ElmoAgentReadinessStoredEvaluator.SOURCE.equals(name)?elmoAgentReadinessSnapshot(ElmoAgentReadinessStoredReceiptDecoder.snapshot(row)):CanonryTrafficEventsStoredEvaluator.SOURCE.equals(name)?canonryTrafficEventsSnapshot(CanonryTrafficEventsStoredReceiptDecoder.snapshot(row)):HarImageResponseStoredEvaluator.SOURCE.equals(name)?harImageResponseSnapshot(HarImageResponseStoredReceiptDecoder.snapshot(row)):LighthouseDeliveryStoredEvaluator.SOURCE.equals(name)?lighthouseDeliverySnapshot(LighthouseDeliveryStoredReceiptDecoder.snapshot(row)):SerpAdvancedStoredEvaluator.SOURCE.equals(name)?serpAdvancedSnapshot(SerpAdvancedStoredReceiptDecoder.snapshot(row)):BrowserComparisonStoredEvaluator.SOURCE.equals(name)?browserComparisonSnapshot(BrowserComparisonStoredReceiptDecoder.snapshot(row)):Ga4AiReferralStoredEvaluator.SOURCE.equals(name)?ga4AiReferralSnapshot(Ga4AiReferralStoredReceiptDecoder.snapshot(row)):
                    LighthouseStoredEvaluator.SOURCE.equals(name)?lighthouseSnapshot(LighthouseStoredReceiptDecoder.snapshot(row)):json.treeToValue(row,SourceSnapshot.class);
                if(!names.add(source.source())||(v22||v21||v20||v19||v18||v17||v16||v14||v13||v11||v9&&!v10)&&!ids.add(source.importId()))throw new IllegalArgumentException();
                if(StoredImportEvaluator.REVISION_V12.equals(browserRevision)&&source.browserComparison()!=null)BrowserComparisonStoredReceiptDecoder.validateSnapshotV12(source.browserComparison());
                out.add(source);
            }
            return List.copyOf(out);
        }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
    }
    private static SourceSnapshot boundSnapshot(Plan plan,String source,UUID importId,String error){
        var matches=plan.sources().stream().filter(x->x.source().equals(source)&&x.importId().equals(importId)).toList();
        if(matches.size()!=1)throw problem(500,error);
        return matches.getFirst();
    }
    private static Problem typedSourceSqlProblem(RuntimeException e){
        for(Throwable t=e;t!=null;t=t.getCause())if(t instanceof SQLException sql){
            if("P0002".equals(sql.getSQLState())&&sql.getMessage()!=null&&sql.getMessage().contains("SOURCE_IMPORT_UNAVAILABLE"))return problem(409,"SOURCE_IMPORT_UNAVAILABLE");
            if("XX000".equals(sql.getSQLState())&&sql.getMessage()!=null&&sql.getMessage().contains("INVALID_STORED_SOURCE"))return problem(500,"INVALID_STORED_SOURCE");
            if("XX000".equals(sql.getSQLState())&&sql.getMessage()!=null&&sql.getMessage().contains("INVALID_STORED_RESULT"))return problem(500,"INVALID_STORED_RESULT");
        }
        return null;
    }
    /** New-only frozen source snapshot. Keep the wide legacy record on old paths only. */
    static SourceSnapshot lighthouseSnapshot(LighthouseStoredEvaluator.Snapshot s){
        LighthouseStoredEvaluator.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),s.importedAt(),s.observationAt(),s.ageBasis(),s.freshness(),s.sourceTrust(),null,s.expectedDomain(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),s);
    }
    static SourceSnapshot ga4AiReferralSnapshot(Ga4AiReferralStoredEvaluator.Snapshot s){
        Ga4AiReferralStoredEvaluator.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),s.importedAt(),s.observationAt(),s.ageBasis(),s.freshness(),s.sourceTrust().name(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,s);
    }
    static SourceSnapshot canonryFindingSnapshot(CanonryPageFindingStoredEvaluator.Snapshot s){
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),s.importedAt(),s.observationAt(),s.ageBasis(),s.freshness());
    }
    static SourceSnapshot browserComparisonSnapshot(BrowserComparisonStoredEvaluator.Snapshot s){
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot serpAdvancedSnapshot(SerpAdvancedStoredEvaluator.Snapshot s){
        SerpAdvancedStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot lighthouseDeliverySnapshot(LighthouseDeliveryStoredEvaluator.Snapshot s){
        LighthouseDeliveryStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,s);
    }
    static SourceSnapshot harImageResponseSnapshot(HarImageResponseStoredEvaluator.Snapshot s){
        HarImageResponseStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,s);
    }
    static SourceSnapshot elmoAuditManifestSnapshot(ElmoAuditManifestStoredEvaluator.Snapshot s){
        ElmoAuditManifestStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot harVideoResponseSnapshot(HarVideoResponseStoredEvaluator.Snapshot s){
        HarVideoResponseStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot elmoArticlePassagesSnapshot(ElmoArticlePassagesStoredEvaluator.Snapshot s){
        ElmoArticlePassagesStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot elmoAgentReadinessSnapshot(ElmoAgentReadinessStoredEvaluator.Snapshot s){
        ElmoAgentReadinessStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,null,null,s);
    }
    static SourceSnapshot canonryTrafficEventsSnapshot(CanonryTrafficEventsStoredEvaluator.Snapshot s){
        CanonryTrafficEventsStoredReceiptDecoder.validateSnapshot(s);
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),Instant.parse(s.importedAt()),Instant.parse(s.observationAt()),s.ageBasis(),s.freshness(),s.sourceTrust(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,null,s.populationCoverageKnown(),s.authorizesMetricPass(),null,null,null,null,null,null,s);
    }
    static Object snapshotProjection(SourceSnapshot source){
        if(ElmoAuditManifestStoredEvaluator.SOURCE.equals(source.source())){
            if(source.elmoAuditManifest()==null||!elmoAuditManifestSnapshot(source.elmoAuditManifest()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.elmoAuditManifest();
        }
        if(source.elmoAuditManifest()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(HarVideoResponseStoredEvaluator.SOURCE.equals(source.source())){
            if(source.harVideoResponse()==null||!harVideoResponseSnapshot(source.harVideoResponse()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.harVideoResponse();
        }
        if(source.harVideoResponse()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(ElmoArticlePassagesStoredEvaluator.SOURCE.equals(source.source())){
            if(source.elmoArticlePassages()==null||!elmoArticlePassagesSnapshot(source.elmoArticlePassages()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.elmoArticlePassages();
        }
        if(source.elmoArticlePassages()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(ElmoAgentReadinessStoredEvaluator.SOURCE.equals(source.source())){
            if(source.elmoAgentReadiness()==null||!elmoAgentReadinessSnapshot(source.elmoAgentReadiness()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.elmoAgentReadiness();
        }
        if(source.elmoAgentReadiness()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(CanonryTrafficEventsStoredEvaluator.SOURCE.equals(source.source())){
            if(source.canonryTrafficEvents()==null||!canonryTrafficEventsSnapshot(source.canonryTrafficEvents()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.canonryTrafficEvents();
        }
        if(source.canonryTrafficEvents()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(HarImageResponseStoredEvaluator.SOURCE.equals(source.source())){
            if(source.harImageResponse()==null||!harImageResponseSnapshot(source.harImageResponse()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.harImageResponse();
        }
        if(source.harImageResponse()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(LighthouseDeliveryStoredEvaluator.SOURCE.equals(source.source())){
            if(source.lighthouseDelivery()==null||!lighthouseDeliverySnapshot(source.lighthouseDelivery()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.lighthouseDelivery();
        }
        if(source.lighthouseDelivery()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(SerpAdvancedStoredEvaluator.SOURCE.equals(source.source())){
            if(source.serpAdvanced()==null||!serpAdvancedSnapshot(source.serpAdvanced()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.serpAdvanced();
        }
        if(source.serpAdvanced()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(BrowserComparisonStoredEvaluator.SOURCE.equals(source.source())){
            if(source.browserComparison()==null||!browserComparisonSnapshot(source.browserComparison()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.browserComparison();
        }
        if(source.browserComparison()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(Ga4AiReferralStoredEvaluator.SOURCE.equals(source.source())){
            if(source.ga4AiReferral()==null||!ga4AiReferralSnapshot(source.ga4AiReferral()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.ga4AiReferral();
        }
        if(source.ga4AiReferral()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        if(LighthouseStoredEvaluator.SOURCE.equals(source.source())){
            if(source.lighthouse()==null||!lighthouseSnapshot(source.lighthouse()).equals(source))throw problem(500,"INVALID_STORED_SOURCE");
            return source.lighthouse();
        }
        if(source.lighthouse()!=null)throw problem(500,"INVALID_STORED_SOURCE");
        return source;
    }
    private SourceData sourceData(UUID ws,UUID p,UUID cfg,String catalog,String src,UUID id,Instant at,int age,boolean strictCurrent){return sourceData(ws,p,cfg,catalog,src,id,at,age,strictCurrent,null);}
    private SourceData sourceData(UUID ws,UUID p,UUID cfg,String catalog,String src,UUID id,Instant at,int age,boolean strictCurrent,String recordedRevision){return sourceData(ws,p,cfg,catalog,src,id,at,age,strictCurrent,recordedRevision,recordedRevision);}
    private SourceData sourceData(UUID ws,UUID p,UUID cfg,String catalog,String src,UUID id,Instant at,int age,boolean strictCurrent,String recordedRevision,String browserRevision){
        if(ElmoAuditManifestStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V22.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6y_elmo_audit_manifest_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.expectedOrigin(site);
                var context=new ElmoAuditManifestStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,origin);
                var verified=ElmoAuditManifestStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                ru.adops.app.connector.elmo.ElmoAuditManifestReportParser.verifyOrigin(verified.receipt(),origin);
                return new SourceData(elmoAuditManifestSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(HarVideoResponseStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V21.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6x_har_video_response_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.har.HarVideoResponseReportParser.expectedOrigin(site);
                var context=new HarVideoResponseStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,ru.adops.app.connector.har.HarVideoResponseReportParser.shaUtf8(origin));
                var verified=HarVideoResponseStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                if(!ru.adops.app.connector.har.HarVideoResponseReportParser.shaUtf8(origin).equals(verified.receipt().expectedOriginSha256()))throw new IllegalArgumentException();
                return new SourceData(harVideoResponseSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(ElmoArticlePassagesStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V20.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6w_elmo_article_passages_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.expectedOrigin(site);
                var context=new ElmoArticlePassagesStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,origin);
                var verified=ElmoArticlePassagesStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                ru.adops.app.connector.elmo.ElmoArticlePassagesReportParser.verifyOrigin(verified.receipt(),origin);
                return new SourceData(elmoArticlePassagesSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(ElmoAgentReadinessStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V19.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6v_elmo_agent_readiness_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.expectedOrigin(site);
                var context=new ElmoAgentReadinessStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,origin);
                var verified=ElmoAgentReadinessStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                ru.adops.app.connector.elmo.ElmoAgentReadinessReportParser.verifyOrigin(verified.receipt(),origin);
                return new SourceData(elmoAgentReadinessSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(CanonryTrafficEventsStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V18.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6t_canonry_traffic_events_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.expectedOrigin(site);
                String originSha=ru.adops.app.connector.canonry.CanonryTrafficEventsReportParser.shaUtf8(origin);
                var context=new CanonryTrafficEventsStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,originSha);
                var verified=CanonryTrafficEventsStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(canonryTrafficEventsSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(HarImageResponseStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V17.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6s_har_image_response_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.har.HarImageResponseReportParser.expectedOrigin(site);
                String originSha=ru.adops.app.connector.har.HarImageResponseReportParser.shaUtf8(origin);
                var context=new HarImageResponseStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,originSha);
                var verified=HarImageResponseStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(harImageResponseSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(LighthouseDeliveryStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.REVISION_V16.equals(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6r_lighthouse_delivery_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.expectedOrigin(site);
                String originSha=ru.adops.app.connector.lighthouse.LighthouseDeliveryReportParser.shaUtf8(origin);
                var context=new LighthouseDeliveryStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,originSha);
                var verified=LighthouseDeliveryStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(lighthouseDeliverySnapshot(verified.snapshot()),null,ws,null,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(SerpAdvancedStoredEvaluator.SOURCE.equals(src)){
            if(!StoredImportEvaluator.serpRevision(recordedRevision))throw problem(500,"INVALID_STORED_SOURCE");
            try{
                String data=db.queryForObject("SELECT s6p_serp_advanced_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.serp.SerpAdvancedReportParser.expectedOrigin(site);
                String originSha=ru.adops.app.connector.serp.SerpAdvancedReportParser.shaUtf8(origin),hostSha=ru.adops.app.connector.serp.SerpAdvancedReportParser.shaUtf8(origin.substring("https://".length()));
                var context=new SerpAdvancedStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,originSha,hostSha);
                var verified=SerpAdvancedStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(serpAdvancedSnapshot(verified.snapshot()),null,ws,null,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if("CANONRY".equals(src)&&StoredImportEvaluator.REVISION_V13.equals(recordedRevision)){
            try{
                String data=db.queryForObject("SELECT s6o_canonry_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String domain=db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                var context=new CanonryPageFindingStoredEvaluator.Context(ws,p,cfg,id,at,age,domain);
                var normalized=jointJson.readTree(data);var verified=CanonryPageFindingStoredReceiptDecoder.decode(context,normalized);
                return new SourceData(canonryFindingSnapshot(verified.snapshot()),normalized.get("receipt").deepCopy(),ws,null,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(BrowserComparisonStoredEvaluator.SOURCE.equals(src)){
            try{
                String data=db.queryForObject("SELECT s6m_browser_comparison_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,catalog,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String site=db.queryForObject("SELECT payload->>'siteUrl' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                String origin=ru.adops.app.connector.browser.BrowserComparisonReportParser.expectedOrigin(site);
                String originSha=ru.adops.app.connector.browser.BrowserComparisonReportParser.shaUtf8(origin);
                var context=new BrowserComparisonStoredEvaluator.Context(ws,p,cfg,catalog,id,at,age,originSha);
                var normalized=jointJson.readTree(data);
                var verified=StoredImportEvaluator.REVISION_V12.equals(browserRevision)?BrowserComparisonStoredReceiptDecoder.decodeV12(context,normalized):BrowserComparisonStoredReceiptDecoder.decode(context,normalized);
                return new SourceData(browserComparisonSnapshot(verified.snapshot()),null,ws,null,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(Ga4AiReferralStoredEvaluator.SOURCE.equals(src)){
            try{
                String data=db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,src,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String origin=db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                var context=new Ga4AiReferralStoredEvaluator.Context(ws,p,cfg,catalog,origin,at,age,id);
                var verified=Ga4AiReferralStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(ga4AiReferralSnapshot(verified.snapshot()),null,ws,null,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(LighthouseStoredEvaluator.SOURCE.equals(src)){
            try{
                String data=db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,src,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
                String domain=db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
                var context=new LighthouseStoredEvaluator.Context(ws,p,cfg,catalog,domain,at,age,id);
                var verified=LighthouseStoredReceiptDecoder.decode(context,jointJson.readTree(data));
                return new SourceData(lighthouseSnapshot(verified.snapshot()),null,ws,null,verified);
            }catch(org.springframework.dao.DataAccessException e){
                var mapped=typedSourceSqlProblem(e);throw strictCurrent&&mapped!=null?mapped:problem(500,"INVALID_STORED_SOURCE");
            }catch(Exception invalid){throw problem(500,"INVALID_STORED_SOURCE");}
        }
        if(!GscJointStoredEvaluator.SOURCE.equals(src))return sourceData(ws,p,cfg,src,id,at,age);
        String data=db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,src,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strictCurrent);
        String domain=db.queryForObject("SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE workspace_id=? AND project_id=? AND id=?",String.class,ws,p,cfg);
        try{
            var context=new GscJointStoredEvaluator.Context(ws,p,cfg,catalog,domain,at,age,id);
            var verified=GscJointReceiptDecoder.decode(context,jointJson.readTree(data));
            return new SourceData(jointSnapshot(verified.snapshot()),null,ws,verified);
        }catch(Exception e){throw problem(500,"INVALID_STORED_SOURCE");}
    }
    static SourceSnapshot jointSnapshot(GscJointStoredEvaluator.Snapshot s){
        return new SourceSnapshot(s.source(),s.importId(),s.configVersionId(),s.sourceVersion(),s.normalizerRevision(),s.bindingRevision(),s.normalizedSha256(),s.importedAt(),s.observationAt(),s.ageBasis(),s.freshness(),s.sourceTrust(),s.propertySha256(),s.expectedDomain(),s.searchType(),s.scope(),s.startDate(),s.endDate(),s.ownerDeclaredFinal(),s.propertyKind(),s.country(),s.device(),
            null,null,null,null,null,null,null,null,s.confirmOnlyDeclaredFilters(),null,null,s.sourceTimeZone(),s.grain(),s.dataStateDeclared(),s.csvFormatRevision(),s.reportedCtrConsistencyVerified(),s.populationCoverageKnown(),s.authorizesMetricPass());
    }
    static List<Map<String,Object>> jointPolicyRows(List<GscJointStoredEvaluator.Policy> policies){
        return policies.stream().<Map<String,Object>>map(p->"N-05".equals(p.ruleId())?Map.of("ruleId",p.ruleId(),"mappings",p.mappings()):Map.of("ruleId",p.ruleId(),"pairs",p.pairs())).toList();
    }

    private SourceData elmoSourceData(UUID ws,UUID p,UUID cfg,UUID id,Instant at,int age,boolean strict){
        try{
            String raw=db.queryForObject("SELECT s6l_elmo_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age,strict);
            var j=json.readTree(raw);
            if(!j.isObject()||j.size()!=2||!j.hasNonNull("source")||!j.hasNonNull("receipt"))throw new IllegalArgumentException();
            return new SourceData(json.treeToValue(j.get("source"),SourceSnapshot.class),j.get("receipt"),ws);
        }catch(org.springframework.dao.DataAccessException e){var mapped=typedSourceSqlProblem(e);if(strict&&mapped!=null)throw mapped;throw problem(500,"INVALID_STORED_SOURCE");}catch(Exception e){throw problem(500,"INVALID_STORED_SOURCE");}
    }
    private SourceData planSourceData(UUID ws,UUID p,Plan plan,SourceSnapshot src,boolean strict){
        if(StoredImportEvaluator.elmoLeaderRevision(plan.evaluatorRevision(),plan.ruleIds(),plan.sources())&&ElmoLeaderStoredEvaluator.SOURCE.equals(src.source()))return elmoSourceData(ws,p,plan.configVersionId(),src.importId(),plan.createdAt(),plan.maxAgeDays(),strict);
        String revision=plan.evaluatorRevision();
        List<String> effectiveRules=plan.ruleIds();List<SourceSnapshot> effectiveSources=plan.sources();
        if(StoredImportEvaluator.REVISION_V22.equals(revision)&&!ElmoAuditManifestStoredEvaluator.SOURCE.equals(src.source())){
            revision=StoredImportEvaluator.manifestPriorRevision(effectiveRules,effectiveSources);
            effectiveRules=StoredImportEvaluator.manifestLegacyRules(effectiveRules);effectiveSources=StoredImportEvaluator.manifestLegacySources(effectiveSources);
        }
        if(StoredImportEvaluator.REVISION_V21.equals(revision)&&!HarVideoResponseStoredEvaluator.SOURCE.equals(src.source())){
            revision=StoredImportEvaluator.videoPriorRevision(effectiveRules,effectiveSources);
            effectiveRules=StoredImportEvaluator.videoLegacyRules(effectiveRules);effectiveSources=StoredImportEvaluator.videoLegacySources(effectiveSources);
        }
        if(StoredImportEvaluator.REVISION_V20.equals(revision)&&!ElmoArticlePassagesStoredEvaluator.SOURCE.equals(src.source())){
            revision=StoredImportEvaluator.passagesPriorRevision(effectiveRules,effectiveSources);
            effectiveRules=StoredImportEvaluator.passagesLegacyRules(effectiveRules);effectiveSources=StoredImportEvaluator.passagesLegacySources(effectiveSources);
        }
        if(StoredImportEvaluator.REVISION_V19.equals(revision)&&!ElmoAgentReadinessStoredEvaluator.SOURCE.equals(src.source())){
            revision=StoredImportEvaluator.readinessPriorRevision(effectiveRules,effectiveSources);
            effectiveRules=StoredImportEvaluator.readinessLegacyRules(effectiveRules);effectiveSources=StoredImportEvaluator.readinessLegacySources(effectiveSources);
        }
        if(StoredImportEvaluator.REVISION_V18.equals(revision)&&!CanonryTrafficEventsStoredEvaluator.SOURCE.equals(src.source()))revision=StoredImportEvaluator.trafficPriorRevision(effectiveRules,effectiveSources);
        if("CANONRY".equals(src.source())&&(StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision)||StoredImportEvaluator.serpRevision(revision))&&StoredImportEvaluator.currentCanonryFamily(plan.ruleIds()))revision=StoredImportEvaluator.REVISION_V13;
        if(SerpAdvancedStoredEvaluator.SOURCE.equals(src.source())&&(StoredImportEvaluator.REVISION_V17.equals(revision)||StoredImportEvaluator.REVISION_V16.equals(revision)))revision=StoredImportEvaluator.currentSerpRevision(plan.ruleIds());
        if(LighthouseDeliveryStoredEvaluator.SOURCE.equals(src.source())&&StoredImportEvaluator.REVISION_V17.equals(revision))revision=StoredImportEvaluator.REVISION_V16;
        return sourceData(ws,p,plan.configVersionId(),plan.catalogVersionId(),src.source(),src.importId(),plan.createdAt(),plan.maxAgeDays(),strict,revision,StoredImportEvaluator.effectiveBrowserRevision(plan.evaluatorRevision(),plan.ruleIds()));
    }
    private void validateElmoHistory(UUID ws,UUID p,UUID runId,Plan plan,List<Evidence> rows){
        var source=plan.sources().stream().filter(s->ElmoLeaderStoredEvaluator.SOURCE.equals(s.source())).findFirst().orElse(null);
        var data=source==null?null:planSourceData(ws,p,plan,source,false);
        if(data!=null&&!data.source().equals(source))throw problem(500,"INVALID_STORED_SOURCE");
        var expected=ElmoLeaderStoredEvaluator.evaluate(plan,data);
        var allRules=rules(ws,p,runId);
        var allIds=rows.stream().map(Evidence::evidenceId).collect(java.util.stream.Collectors.toSet());
        var used=allRules.stream().flatMap(v->v.evidenceIds().stream()).collect(java.util.stream.Collectors.toSet());
        if(allIds.size()!=rows.size()||!allIds.equals(used)||allRules.size()!=plan.ruleIds().size()||!allRules.stream().map(RuleView::ruleId).collect(java.util.stream.Collectors.toSet()).equals(new HashSet<>(plan.ruleIds()))||allRules.stream().anyMatch(v->new HashSet<>(v.evidenceIds()).size()!=v.evidenceIds().size()))throw problem(500,"INVALID_STORED_SOURCE");
        for(var row:rows){var ss=boundSnapshot(plan,row.source(),row.importId(),"INVALID_STORED_SOURCE");if(!Objects.equals(row.normalizedSha256(),ss.normalizedSha256()))throw problem(500,"INVALID_STORED_SOURCE");}
        var view=allRules.stream().filter(v->ElmoLeaderStoredEvaluator.RULE.equals(v.ruleId())).findFirst().orElseThrow(()->problem(500,"INVALID_STORED_SOURCE"));
        var resultIds=new ArrayList<UUID>();
        for(var ref:expected.evidence())resultIds.add(rows.stream().filter(e->ref.source().equals(e.source())&&ref.importId().equals(e.importId())&&ref.kind().equals(e.kind())&&Objects.equals(ref.ordinal(),e.ordinal())&&source.normalizedSha256().equals(e.normalizedSha256())).findFirst().orElseThrow(()->problem(500,"INVALID_STORED_SOURCE")).evidenceId());
        if(!view.status().equals(expected.status())||!view.verdict().equals(expected.verdict())||view.complete()||!view.reasonCodes().equals(expected.reasonCodes())||!view.missingSources().equals(expected.missingSources())||
            !view.evidenceIds().equals(resultIds)||view.matchedEvidenceCount()!=expected.matchedEvidenceCount()||view.omittedEvidenceCount()!=0||view.witnessGroups()!=null||view.jointWitnessGroups()!=null||view.authorizesMetricPass()!=null)throw problem(500,"INVALID_STORED_SOURCE");
    }
    private SourceData sourceData(UUID ws,UUID p,UUID cfg,String src,UUID id,Instant at,int age){
        String data=db.queryForObject("SELECT s6_source_data(?,?,?,?,?,?,?)::text",String.class,ws,p,cfg,src,id,OffsetDateTime.ofInstant(at,ZoneOffset.UTC),age);
        try{JsonNode j=json.readTree(data);return new SourceData(json.treeToValue(j.get("source"),SourceSnapshot.class),j.get("receipt"),ws);}catch(Exception e){throw problem(500,"INVALID_STORED_SOURCE");}
    }
    private void assertRun(UUID ws,UUID p,UUID id){if(count("SELECT count(*)::int FROM s6_stored_run WHERE workspace_id=? AND project_id=? AND id=?",ws,p,id)!=1)throw problem(404,"STORED_RUN_NOT_FOUND");}
    private UUID current(UUID ws,UUID p){return db.queryForObject("SELECT current_config_id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,ws,p);}
    private void lock(UUID ws,UUID p,String actor){member(ws,p,actor,true);db.queryForObject("SELECT s2_lock_project(?,?,?,true)",Object.class,ws,p,actor);}
    private void member(UUID ws,UUID p,String actor,boolean owner){
        if(actor==null||count("SELECT count(*)::int FROM s1_member WHERE workspace_id=? AND principal=?"+(owner?" AND role='OWNER'":""),ws,actor)!=1)throw problem(403,"WORKSPACE_ACCESS_DENIED");
        if(count("SELECT count(*)::int FROM s1_project WHERE workspace_id=? AND id=?",ws,p)!=1)throw problem(404,"PROJECT_NOT_FOUND");
    }
    private <T>T in(UUID ws,Supplier<T> action){Objects.requireNonNull(ws);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Stored evaluation requires its own transaction");return tx.execute(s->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,ws.toString());return action.get();});}
    private int count(String sql,Object... args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private Instant now(){return db.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();}
    private static Instant instant(ResultSet r,int i)throws SQLException{return r.getObject(i,OffsetDateTime.class).toInstant();}
    private JsonNode witnessGroups(String x){if(x==null||"null".equals(x))return null;try{var n=json.readTree(x);if(!n.isArray())throw new IllegalArgumentException();return n;}catch(Exception invalid){throw problem(500,"STORED_DECODING_ERROR");}}
    private String encode(Object x){try{return json.writeValueAsString(x);}catch(Exception e){throw problem(500,"STORED_ENCODING_ERROR");}}
    private <T>T decode(String x,TypeReference<T> t){try{return json.readValue(x,t);}catch(Exception e){throw problem(500,"STORED_DECODING_ERROR");}}
    private static Problem problem(int status,String code){return new Problem(status,code);}
}
