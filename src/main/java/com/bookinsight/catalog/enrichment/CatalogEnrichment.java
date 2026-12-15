package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.persistence.CatalogBookMapper;
import com.bookinsight.catalog.persistence.CatalogMetadataMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("catalog-enrich")
class CatalogEnrichment {
    private final CatalogMetadataMapper data;
    private final CatalogBookMapper catalog;
    private final ObjectMapper json;

    CatalogEnrichment(CatalogMetadataMapper data, CatalogBookMapper catalog, ObjectMapper json) {
        this.data = data;
        this.catalog = catalog;
        this.json = json;
    }

    @Transactional(rollbackFor = JsonProcessingException.class)
    public void save(NaruClient.Observation observation) throws JsonProcessingException {
        String isbn = observation.isbn13();
        Long id = data.lockBook(isbn);
        if (id == null) {
            throw new IllegalArgumentException("ISBN is missing from the catalog: " + isbn);
        }
        var latest = data.latestSource(id, NaruClient.SOURCE);
        if (latest != null && latest.isAfter(observation.collectedAt())) {
            return;
        }
        String keywords = observation.keywords().isEmpty() ? null : json.writeValueAsString(observation.keywords());
        data.updateContent(id, observation.description(), keywords);
        for (var loan : observation.loans().entrySet()) {
            data.saveLoan(id, NaruClient.SOURCE, loan.getKey().atDay(1), loan.getValue(), observation.collectedAt());
        }
        catalog.upsertSource(isbn, NaruClient.SOURCE, isbn, json.writeValueAsString(observation),
                observation.collectedAt());
    }
}
