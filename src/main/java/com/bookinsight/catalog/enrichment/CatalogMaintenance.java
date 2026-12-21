package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.embedding.CatalogEmbeddingBatch;
import com.bookinsight.catalog.persistence.CatalogMaintenanceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.UUID;

@Service
class CatalogMaintenance {
    private static final Logger LOG = LoggerFactory.getLogger(CatalogMaintenance.class);
    private static final int LEASE_MINUTES = 3;

    @ConfigurationProperties("bookscope.catalog.maintenance")
    record Settings(int loanLimit, int tocLimit, boolean autoEmbedEnabled, int embedLimit) {
        Settings {
            if (loanLimit < 0 || tocLimit < 0 || embedLimit < 1) {
                throw new IllegalArgumentException("Catalog loan and TOC limits must be nonnegative and embed limit positive");
            }
        }
    }

    private enum Source {
        LOANS(NaruClient.SOURCE, false),
        TOC(IsbnBibliographyClient.SOURCE, true);

        final String code;
        final boolean missingTocOnly;

        Source(String code, boolean missingTocOnly) {
            this.code = code;
            this.missingTocOnly = missingTocOnly;
        }
    }

    private final CatalogMaintenanceMapper data;
    private final ReportCatalogRefresh refresh;
    private final CatalogEmbeddingBatch embeddings;
    private final Settings settings;
    private final Environment env;

    CatalogMaintenance(CatalogMaintenanceMapper data, ReportCatalogRefresh refresh, CatalogEmbeddingBatch embeddings,
                       Settings settings, Environment env) {
        this.data = data;
        this.refresh = refresh;
        this.embeddings = embeddings;
        this.settings = settings;
        this.env = env;
    }

    void run(boolean dryRun) throws IOException, InterruptedException {
        if (dryRun) {
            LOG.info("Catalog maintenance dry run: loans={}, toc={}",
                    eligible(Source.LOANS, settings.loanLimit()), eligible(Source.TOC, settings.tocLimit()));
            if (settings.autoEmbedEnabled()) {
                LOG.info("Catalog maintenance dry run: embeddings={}",
                        embeddings.run("", settings.embedLimit(), 16, true, () -> false).selected());
            }
            return;
        }
        var now = utcNow();
        String token = UUID.randomUUID().toString();
        if (data.acquire(token, now, now.plusMinutes(LEASE_MINUTES)) != 1) {
            LOG.info("Catalog maintenance is already running");
            return;
        }
        try {
            collect(token, Source.LOANS, settings.loanLimit(), refresh.loansConfigured());
            collect(token, Source.TOC, settings.tocLimit(), refresh.tocConfigured());
            if (settings.autoEmbedEnabled() && renew(token)) {
                String key = env.getProperty("GMS_API_KEY", "");
                if (key.isBlank()) {
                    LOG.info("Catalog maintenance skipped embeddings because GMS_API_KEY is missing");
                } else {
                    var result = embeddings.run(key, settings.embedLimit(), 16, false, () -> renew(token));
                    LOG.info("Catalog maintenance embeddings: selected={}, saved={}, calls={}",
                            result.selected(), result.saved(), result.calls());
                }
            }
        } finally {
            data.release(token);
        }
    }

    private int eligible(Source source, int limit) {
        return limit == 0 ? 0 : data.due(source.code, utcNow(), limit, source.missingTocOnly).size();
    }

    private void collect(String token, Source source, int limit, boolean configured) throws InterruptedException {
        if (limit == 0) {
            return;
        }
        if (!configured) {
            LOG.info("Catalog maintenance skipped {} because its key is missing", source.code);
            return;
        }
        var outcomes = new EnumMap<ReportCatalogRefresh.Outcome, Integer>(ReportCatalogRefresh.Outcome.class);
        for (var book : data.due(source.code, utcNow(), limit, source.missingTocOnly)) {
            if (!renew(token)) {
                break;
            }
            var outcome = source == Source.LOANS ? refresh.refreshLoans(book.id(), book.isbn13())
                    : refresh.refreshToc(book.id(), book.isbn13());
            var now = utcNow();
            var next = switch (outcome) {
                case REFRESHED -> now.plusDays(7);
                case NO_DATA -> now.plusDays(source == Source.TOC ? 30 : 7);
                case RECENT -> now.plusDays(1);
                case FAILED, NO_KEY -> now.plusHours(1);
            };
            data.record(book.id(), source.code, now, next, outcome.name(), token);
            outcomes.merge(outcome, 1, Integer::sum);
        }
        LOG.info("Catalog maintenance {}: {}", source.code, outcomes);
    }

    private boolean renew(String token) {
        var now = utcNow();
        return data.renew(token, now, now.plusMinutes(LEASE_MINUTES)) == 1;
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
