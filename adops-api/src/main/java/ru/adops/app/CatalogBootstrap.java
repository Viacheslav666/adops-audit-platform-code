package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.beans.factory.annotation.Value;
import ru.adops.domain.CatalogSnapshot;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

@Configuration
class CatalogBootstrap {
    record Baseline(CatalogSnapshot snapshot,String sha256){}
    static Baseline baseline(ObjectMapper json,String file)throws Exception{
        Path path=Path.of(file);
        if(!Files.isRegularFile(path)||Files.size(path)>5_000_000L)throw new IllegalStateException("Catalog file absent or oversized");
        byte[] raw=Files.readAllBytes(path);
        CatalogSnapshot snapshot=json.readerFor(CatalogSnapshot.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(raw);
        return new Baseline(snapshot,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)));
    }
    @Bean @Order(Ordered.HIGHEST_PRECEDENCE+10) ApplicationRunner importCatalog(CatalogStore store,ObjectMapper json,AdopsRuntimeMode mode,
        @Value("${adops.catalog.path:catalog/rules.json}") String file){
        return args->{if(mode.staging())return;var b=baseline(json,file);
            store.importBaseline(b.snapshot(),b.sha256());
        };
    }
}
