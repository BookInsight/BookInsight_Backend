package com.bookinsight.catalog.ingestion;

import com.bookinsight.catalog.model.CatalogSnapshot;
import com.bookinsight.catalog.model.Isbn;
import com.bookinsight.catalog.persistence.CatalogBookMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@Profile("catalog-import")
class CatalogImportService {
    private static final String SOURCE = "NLK_HOLDINGS";

    private final CatalogBookMapper mapper;
    private final ObjectMapper json;

    CatalogImportService(CatalogBookMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(rollbackFor = JsonProcessingException.class)
    public long importCatalog(CatalogSnapshot snapshot) throws JsonProcessingException {
        if (snapshot == null || snapshot.collectedAt() == null || snapshot.books() == null
                || snapshot.books().isEmpty() || snapshot.fromYear() < 1000
                || snapshot.fromYear() > snapshot.toYear() || snapshot.toYear() > 9999) {
            throw new IllegalArgumentException("Provide a catalog snapshot with books and a valid collection range");
        }
        Set<String> seen = new HashSet<>();
        for (CatalogSnapshot.Book book : snapshot.books()) {
            validate(book, snapshot, seen);
        }
        LocalDateTime collectedAt = LocalDateTime.ofInstant(snapshot.collectedAt(), ZoneOffset.UTC)
                .truncatedTo(ChronoUnit.MICROS);
        List<CatalogSnapshot.Book> ordered = snapshot.books().stream()
                .sorted(Comparator.comparing(CatalogSnapshot.Book::isbn13)).toList();
        for (CatalogSnapshot.Book book : ordered) {
            mapper.ensureBook(book);
            mapper.updateBibliography(book, SOURCE, collectedAt);
            mapper.upsertSource(book.isbn13(), SOURCE, book.sourceRecordKey(), json.writeValueAsString(book),
                    collectedAt);
        }
        return mapper.countBooks();
    }

    private void validate(CatalogSnapshot.Book book, CatalogSnapshot snapshot, Set<String> seen) {
        if (book == null || !Isbn.isValid(book.isbn13()) || !seen.add(book.isbn13())
                || blankOrLong(book.title(), 255) || blankOrLong(book.sourceRecordKey(), 128)
                || tooLong(book.authors(), 512) || tooLong(book.publisher(), 255)
                || blankOrLong(book.subject(), 255) || book.classification() == null
                || !book.classification().matches("00[45](?:\\.[0-9]+)?")
                || book.publicationYear() < snapshot.fromYear() || book.publicationYear() > snapshot.toYear()) {
            throw new IllegalArgumentException("Invalid or duplicate catalog ISBN: "
                    + (book == null ? "null" : book.isbn13()));
        }
    }

    private boolean blankOrLong(String text, int limit) {
        return text == null || text.isBlank() || tooLong(text, limit);
    }

    private boolean tooLong(String text, int limit) {
        return text != null && text.codePointCount(0, text.length()) > limit;
    }
}
