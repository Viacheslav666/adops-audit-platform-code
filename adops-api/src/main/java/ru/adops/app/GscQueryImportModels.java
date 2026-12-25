package ru.adops.app;

import ru.adops.app.connector.gsc.GscQueryCsvParser;
import ru.adops.app.connector.gsc.SearchConsoleConnector;
import java.time.*;
import java.util.*;

final class GscQueryImportModels {
    private GscQueryImportModels(){}
    /** Public redacted normalized receipt; no uploaded bytes, raw query, property, headers or file name. */
    record Receipt(GscQueryCsvParser.SourceTrust sourceTrust,String normalizerRevision,SearchConsoleConnector.PropertyKind propertyKind,
        String propertySha256,String expectedDomain,SearchConsoleConnector.SearchType searchType,SearchConsoleConnector.Scope scope,
        LocalDate startDate,LocalDate endDate,String timezone,String country,SearchConsoleConnector.Device device,String attribution,
        boolean ownerDeclaredFinal,GscQueryCsvParser.CsvLocale locale,GscQueryCsvParser.Delimiter delimiter,GscQueryCsvParser.Decimal decimalSeparator,
        GscQueryCsvParser.CtrFormat ctrFormat,GscQueryCsvParser.Mapping columnMap,int rowCount,GscQueryCsvParser.Coverage coverage,
        String rawFileSha256,int rawFileBytes,boolean populationCoverageKnown,boolean authorizesMetricPass,List<GscQueryCsvParser.Row> rows){
        Receipt{rows=List.copyOf(rows);}
    }
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,Instant expiresAt,Receipt result){}
    record Import(UUID importId,UUID previewId,UUID projectId,UUID configVersionId,Instant createdAt,String status,Receipt result){}
    static Receipt toView(GscQueryCsvParser.Receipt receipt,String domain){
        var m=receipt.declared();return new Receipt(receipt.sourceTrust(),receipt.revision(),m.propertyKind(),m.sitePropertySha256(),domain,
            m.searchType(),m.scope(),m.startDate(),m.endDate(),m.timezone(),m.countryEquals(),m.deviceEquals(),"PROPERTY_LEVEL_ONLY",
            Boolean.TRUE.equals(m.ownerDeclaredFinal()),m.locale(),m.delimiter(),m.decimal(),m.ctrFormat(),m.mapping(),receipt.returnedRows(),receipt.coverage(),
            receipt.rawFileSha256(),receipt.rawFileBytes(),false,false,receipt.rows());
    }
}
