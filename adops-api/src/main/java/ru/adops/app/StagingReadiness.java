package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Mandatory synchronous dependency of staging security/issuer discovery and worker. Never expose a role-unsafe API. */
@Component
@Profile("staging")
final class StagingReadiness {
    private final boolean verified;
    StagingReadiness(StagingDatabaseRoleGuard guard,CatalogStore store,ObjectMapper json,
        @Value("${adops.catalog.path:catalog/rules.json}") String file){
        try{
            guard.verify();
            var baseline=CatalogBootstrap.baseline(json,file);
            store.verifyBaseline(baseline.snapshot(),baseline.sha256());
            verified=true;
        }catch(Exception unsafe){throw new IllegalStateException("Staging database role, schema or baseline verification failed");}
    }
    void requireVerified(){if(!verified)throw new IllegalStateException("Staging startup verification incomplete");}
}
