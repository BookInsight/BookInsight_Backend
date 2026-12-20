package com.bookinsight.catalog.enrichment;

import com.bookinsight.catalog.persistence.CatalogBookMapper;
import com.bookinsight.catalog.persistence.CatalogMetadataMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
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

    @Transactional(rollbackFor = JsonProcessingException.class)
    public void save(KakaoBookClient.Observation observation) throws JsonProcessingException {
        String isbn = observation.isbn13();
        Long id = data.lockBook(isbn);
        if (id == null) {
            return;
        }
        var latest = data.latestSource(id, KakaoBookClient.SOURCE);
        if (latest != null && latest.isAfter(observation.collectedAt())) {
            return;
        }
        if (observation.description() != null) {
            data.fillDescription(id, observation.description());
        }
        if (observation.price() != null) {
            data.savePrice(id, KakaoBookClient.SOURCE, observation.sourceUrl(), observation.price(), observation.collectedAt());
        }
        catalog.upsertSource(isbn, KakaoBookClient.SOURCE, isbn, json.writeValueAsString(observation), observation.collectedAt());
    }

    @Transactional(rollbackFor = JsonProcessingException.class)
    public void save(IsbnBibliographyClient.Observation observation) throws JsonProcessingException {
        String isbn = observation.isbn13();
        Long id = data.lockBook(isbn);
        if (id == null) {
            return;
        }
        var latest = data.latestSource(id, IsbnBibliographyClient.SOURCE);
        if (latest != null && latest.isAfter(observation.collectedAt())) {
            return;
        }
        if (observation.tableOfContents() != null) {
            data.fillToc(id, observation.tableOfContents());
        }
        if (observation.description() != null) {
            data.fillDescription(id, observation.description());
        }
        catalog.upsertSource(isbn, IsbnBibliographyClient.SOURCE, isbn,
                json.writeValueAsString(observation), observation.collectedAt());
    }
}
