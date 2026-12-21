package com.bookinsight.catalog.enrichment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CatalogMaintenance.Settings.class)
class CatalogMaintenanceScheduling {
    @Bean
    @Profile("catalog-maintenance")
    ApplicationRunner catalogMaintenanceCommand(CatalogMaintenance maintenance, Environment env) {
        return args -> maintenance.run(env.getProperty("catalog.dry-run", Boolean.class, false));
    }

    @Bean(defaultCandidate = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnProperty(name = "bookscope.catalog.maintenance.enabled", havingValue = "true")
    ThreadPoolTaskScheduler catalogMaintenanceScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("catalog-maintenance-");
        return scheduler;
    }
}

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "bookscope.catalog.maintenance.enabled", havingValue = "true")
class CatalogMaintenanceTask {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogMaintenanceTask.class);
    private final CatalogMaintenance maintenance;

    CatalogMaintenanceTask(CatalogMaintenance maintenance) {
        this.maintenance = maintenance;
    }

    @Scheduled(cron = "${bookscope.catalog.maintenance.cron}", zone = "Asia/Seoul",
            scheduler = "catalogMaintenanceScheduler")
    void run() {
        try {
            maintenance.run(false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            LOG.warn("Catalog maintenance did not finish ({})", e.getClass().getSimpleName());
        }
    }
}
