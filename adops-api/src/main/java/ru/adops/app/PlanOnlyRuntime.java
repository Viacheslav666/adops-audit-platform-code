package ru.adops.app;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.UUID;

@Configuration
@EnableScheduling
class PlanOnlyRuntime {
    private static final Logger log=LoggerFactory.getLogger(PlanOnlyRuntime.class);
    private final PlanOnlyService service;
    private final PlanOnlyQueue queue;
    private final FixtureWorker worker;
    private final String username;
    private final String role;
    private final boolean enabled;
    private final AdopsRuntimeMode mode;
    private final org.springframework.beans.factory.ObjectProvider<StagingReadiness> readiness;
    private volatile java.util.List<UUID> polled=java.util.List.of();
    private final java.util.concurrent.atomic.AtomicInteger cursor=new java.util.concurrent.atomic.AtomicInteger();
    PlanOnlyRuntime(PlanOnlyService service,PlanOnlyQueue queue,FixtureWorker worker,
        @Value("${ADOPS_DEV_USERNAME:}") String username,@Value("${ADOPS_DEV_ROLE:OWNER}") String role,
        @Value("${ADOPS_PLAN_WORKER_ENABLED:true}") boolean enabled,AdopsRuntimeMode mode,org.springframework.beans.factory.ObjectProvider<StagingReadiness> readiness) {
        this.service=service;this.queue=queue;this.worker=worker;this.username=username;this.role=role;this.enabled=mode.staging()?mode.planWorkerEnabled():enabled;this.mode=mode;this.readiness=readiness;
    }
    @Bean ApplicationRunner seedS1a() {
        return args -> {if(mode.staging()){readiness.getObject().requireVerified();polled=mode.workspaces();return;}service.seed(username,role);if(role.equals("OWNER"))polled=java.util.List.of(PlanOnlyService.workspaceFor(username));};
    }
    @Scheduled(fixedDelayString="${ADOPS_PLAN_WORKER_DELAY_MS:200}")
    public void tick() {
        var current=polled;if(!enabled||current.isEmpty())return;
        UUID ws=current.get(Math.floorMod(cursor.getAndIncrement(),current.size()));
        try {
            // Fixed internal no-network action; never invokes an adapter, scanner, model, or provider.
            if(mode.staging())queue.claimPlanOnly(ws).ifPresent(queue::skipUnsupported);
            else queue.claim(ws).ifPresent(worker::process);
        } catch (RuntimeException e) {
            log.warn("Offline queue temporarily unavailable ({})",e.getClass().getSimpleName());
        }
    }
}


