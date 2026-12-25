package ru.adops.app;

import ru.adops.app.connector.gsc.GscPageCsvParser;
import ru.adops.app.connector.gsc.SearchConsoleConnector;
import java.time.*;
import java.util.*;

final class GscPageImportModels {
    private GscPageImportModels(){}
    /** Public redacted normalized receipt; no uploaded bytes, raw URL, property, headers or file name. */
    record Receipt(GscPageCsvParser.SourceTrust sourceTrust,String normalizerRevision,SearchConsoleConnector.PropertyKind propertyKind,
        String propertySha256,String expectedDomain,SearchConsoleConnector.SearchType searchType,SearchConsoleConnector.Scope scope,
        LocalDate startDate,LocalDate endDate,String timezone,String country,SearchConsoleConnector.Device device,String pageEqualsSha256,
        boolean ownerDeclaredFinal,GscPageCsvParser.CsvLocale locale,GscPageCsvParser.Delimiter delimiter,GscPageCsvParser.Decimal decimalSeparator,
        GscPageCsvParser.CtrFormat ctrFormat,GscPageCsvParser.Mapping columnMap,int rowCount,GscPageCsvParser.Coverage coverage,
        String rawFileSha256,int rawFileBytes,boolean populationCoverageKnown,boolean authorizesMetricPass,List<GscPageCsvParser.Row> rows){
        Receipt{rows=List.copyOf(rows);}
    }
    record Preview(UUID previewId,String previewHash,UUID projectId,UUID configVersionId,Instant createdAt,Instant expiresAt,Receipt result){}
    record Import(UUID importId,UUID previewId,UUID projectId,UUID configVersionId,Instant createdAt,String status,Receipt result){}
    static Receipt toView(GscPageCsvParser.Receipt receipt,String domain){
        var m=receipt.declared();return new Receipt(receipt.sourceTrust(),receipt.revision(),m.propertyKind(),m.sitePropertySha256(),domain,
            m.searchType(),m.scope(),m.startDate(),m.endDate(),m.timezone(),m.countryEquals(),m.deviceEquals(),m.pageEqualsSha256(),
            Boolean.TRUE.equals(m.ownerDeclaredFinal()),m.locale(),m.delimiter(),m.decimal(),m.ctrFormat(),m.mapping(),receipt.returnedRows(),receipt.coverage(),
            receipt.rawFileSha256(),receipt.rawFileBytes(),false,false,receipt.rows());
    }
}
