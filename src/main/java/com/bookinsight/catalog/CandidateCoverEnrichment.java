package com.bookinsight.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
@Profile("recommendation-worker")
public class CandidateCoverEnrichment {
    private static final Logger LOG = LoggerFactory.getLogger(CandidateCoverEnrichment.class);
    private static final String SOURCE = "DATA4LIBRARY_COVER";

    private final CatalogDataMapper data;
    private final CatalogMapper catalog;
    private final NaruClient naru;
    private final ObjectMapper json;
    private final String key;

    CandidateCoverEnrichment(CatalogDataMapper data, CatalogMapper catalog, NaruClient naru, ObjectMapper json,
                             @Value("${DATA4LIBRARY_API_KEY:}") String key) {
        this.data = data;
        this.catalog = catalog;
        this.naru = naru;
        this.json = json;
        this.key = key;
    }

    public void fillMissing(List<Long> bookIds) throws InterruptedException {
        if (key.isBlank() || bookIds.isEmpty()) {
            return;
        }
        var isbns = data.findIsbnsMissingCovers(bookIds, LocalDateTime.now(ZoneOffset.UTC).minusDays(7));
        if (isbns.isEmpty()) {
            return;
        }

        List<Callable<String>> requests = isbns.stream()
                .<Callable<String>>map(isbn -> () -> naru.fetchCover(key, isbn)).toList();
        int unavailable = 0;
        try (var pool = Executors.newFixedThreadPool(6)) {
            var results = pool.invokeAll(requests, 6, TimeUnit.SECONDS);
            for (int i = 0; i < results.size(); i++) {
                var result = results.get(i);
                if (result.isCancelled()) {
                    unavailable++;
                    continue;
                }
                try {
                    String isbn = isbns.get(i);
                    String fields = json.createObjectNode().put("coverUrl", result.get()).toString();
                    catalog.upsertSource(isbn, SOURCE, isbn, fields, LocalDateTime.now(ZoneOffset.UTC));
                } catch (ExecutionException e) {
                    unavailable++;
                }
            }
        }
        if (unavailable > 0) {
            LOG.warn("Could not look up covers for {} recommendation candidates", unavailable);
        }
    }
}
