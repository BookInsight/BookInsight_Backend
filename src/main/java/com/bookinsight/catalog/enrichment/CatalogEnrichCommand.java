package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.model.Isbn;
import com.bookinsight.catalog.persistence.CatalogMetadataMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;

@Component
@Profile("catalog-enrich")
class CatalogEnrichCommand implements ApplicationRunner {
    private final Environment env;
    private final CatalogMetadataMapper data;
    private final NaruClient client;
    private final CatalogEnrichment store;

    CatalogEnrichCommand(Environment env, CatalogMetadataMapper data, NaruClient client, CatalogEnrichment store) {
        this.env = env;
        this.data = data;
        this.client = client;
        this.store = store;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        int limit = env.getProperty("catalog.limit", Integer.class, 100);
        int refreshDays = env.getProperty("catalog.refresh-days", Integer.class, 30);
        int concurrency = env.getProperty("catalog.naru-concurrency", Integer.class, 4);
        String key = env.getProperty("DATA4LIBRARY_API_KEY", "");
        if (limit < 1 || refreshDays < 0 || concurrency < 1 || concurrency > 8 || key.isBlank()) {
            throw new IllegalArgumentException("Set DATA4LIBRARY_API_KEY and valid catalog batch options");
        }
        List<String> isbns = selectIsbns(limit, refreshDays);
        int saved = 0;
        int failed = 0;
        try (var pool = Executors.newFixedThreadPool(concurrency)) {
            for (int start = 0; start < isbns.size(); start += concurrency) {
                List<Callable<NaruClient.Observation>> tasks = new ArrayList<>();
                List<String> batchIsbns = isbns.subList(start, Math.min(start + concurrency, isbns.size()));
                for (String isbn : batchIsbns) {
                    tasks.add(() -> client.fetch(key, isbn));
                }
                int successes = 0;
                var batch = pool.invokeAll(tasks);
                for (int i = 0; i < batch.size(); i++) {
                    try {
                        store.save(batch.get(i).get());
                        saved++;
                        successes++;
                    } catch (ExecutionException e) {
                        failed++;
                        System.err.printf("Naru ISBN %s: %s%n", batchIsbns.get(i), e.getCause().getMessage());
                    }
                }
                if (successes == 0) {
                    throw new IllegalStateException("All requests in an Information Naru batch failed; completed=" + saved);
                }
            }
        }
        System.out.printf("Naru enrichment: selected=%d, saved=%d, failed=%d%n", isbns.size(), saved, failed);
        if (failed > 0) {
            throw new IllegalStateException("Some Information Naru requests failed and can be retried");
        }
    }

    private List<String> selectIsbns(int limit, int refreshDays) {
        String requestedIsbns = env.getProperty("catalog.isbns", "");
        if (requestedIsbns.isBlank()) {
            LocalDateTime refreshBefore = LocalDateTime.now(ZoneOffset.UTC).minusDays(refreshDays);
            return data.findIsbnsToEnrich(NaruClient.SOURCE, refreshBefore, limit);
        }
        List<String> isbns = Arrays.stream(requestedIsbns.split(",", -1))
                .map(String::strip).map(Isbn::singleEdition).distinct().toList();
        if (isbns.stream().anyMatch(isbn -> isbn == null) || isbns.size() > limit) {
            throw new IllegalArgumentException("Provide valid ISBNs within the catalog batch limit");
        }
        return isbns;
    }
}
