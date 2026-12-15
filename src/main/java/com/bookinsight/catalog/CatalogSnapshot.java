package com.bookinsight.catalog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

record CatalogSnapshot(Instant collectedAt, int fromYear, int toYear, List<String> queries,
                       Map<String, Integer> rejected, List<Book> books) {
    record Book(String isbn13, String title, String authors, String publisher, int publicationYear,
                String subject, String classification, String sourceRecordKey, List<String> matchedQueries) {
    }
}
