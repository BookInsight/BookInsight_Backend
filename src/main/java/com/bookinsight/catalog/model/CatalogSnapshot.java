package com.bookinsight.catalog.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record CatalogSnapshot(Instant collectedAt, int fromYear, int toYear, List<String> queries,
                       Map<String, Integer> rejected, List<Book> books) {
    public record Book(String isbn13, String title, String authors, String publisher, int publicationYear,
                String subject, String classification, String sourceRecordKey, List<String> matchedQueries) {
    }
}
