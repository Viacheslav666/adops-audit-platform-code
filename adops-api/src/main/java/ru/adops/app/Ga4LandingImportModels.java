package ru.adops.app;

import ru.adops.app.connector.ga4.Ga4LandingCsvParser;
import java.time.*;
import java.util.*;

final class Ga4LandingImportModels {
    private Ga4LandingImportModels(){}
    /** Public redacted normalized receipt; no uploaded bytes, raw landing path, property identifier or header names. */
    record Receipt(Ga4LandingCsvParser.SourceTrust sourceTrust,String normalizerRevision,String propertyIdSha256,String propertyTimezone,
        String originSha256,String expectedOrigin,String attribution,LocalDate startDate,LocalDate endDate,String sessionSource,String sessionMedium,
        boolean confirmSingleWebHostname,boolean confirmOnlyDeclaredFilters,Ga4LandingCsvParser.QualityDeclaration thresholding,
        Ga4LandingCsvParser.QualityDeclaration sampling,Ga4LandingCsvParser.CsvLocale locale,Ga4LandingCsvParser.Delimiter delimiter,
        Ga4LandingCsvParser.Mapping columnMap,int rowCount,Ga4LandingCsvParser.Coverage coverage,String rawFileSha256,int rawFileBytes,
        boolean populationCoverageKnown,boolean authorizesMetricPass,List<Ga4LandingCsvParser.Row> rows){
        Receipt{rows=List.copyOf(rows);}
    }
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,Instant expiresAt,Receipt result){}
    record Import(UUID importId,UUID previewId,UUID projectId,UUID configVersionId,Instant createdAt,String status,Receipt result){}
    static Receipt toView(Ga4LandingCsvParser.Receipt receipt,String origin){
        var m=receipt.declared();return new Receipt(receipt.sourceTrust(),receipt.revision(),m.propertyIdSha256(),m.propertyTimezone(),m.originSha256(),
            origin,"PROPERTY_DECLARED_SINGLE_HOST",m.startDate(),m.endDate(),m.sessionSource(),m.sessionMedium(),m.confirmSingleWebHostname(),m.confirmOnlyDeclaredFilters(),
            m.thresholding(),m.sampling(),m.locale(),m.delimiter(),m.mapping(),receipt.returnedRows(),receipt.coverage(),
            receipt.rawFileSha256(),receipt.rawFileBytes(),false,false,receipt.rows());
    }
}
