package kr.bookscope.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;
import kr.bookscope.search.SearchData.DocumentSource;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.SourceRef;

@Service
class CatalogImport {
    private static final String NARU = "도서관 정보나루";
    private static final String NATIONAL = "국립중앙도서관";
    private final CatalogMapper catalog;
    private final ObjectMapper json;
    private final SearchJson payloads;
    private final SearchSettings settings;

    CatalogImport(CatalogMapper catalog, ObjectMapper json, SearchJson payloads, SearchSettings settings) {
        this.catalog = catalog;
        this.json = json;
        this.payloads = payloads;
        this.settings = settings;
    }

    @Transactional
    public int load(String file, Instant capturedAt) throws IOException {
        Map<String, CatalogBook> naruBooks = new LinkedHashMap<>();
        Map<String, CatalogBook> nationalBooks = new LinkedHashMap<>();
        Map<String, CatalogContents> contents = new HashMap<>();
        try (InputStream input = Files.newInputStream(Path.of(file))) {
            JsonNode responses = json.readTree(input);
            if (responses == null || !responses.isArray()) {
                throw new IllegalArgumentException("도서 입수 파일은 API 응답의 JSON 배열이어야 합니다.");
            }
            for (JsonNode response : responses) {
                if (response.path("status").asInt() != 200) continue;
                switch (response.path("request").asText()) {
                    case "Naru detail" -> collectNaruBooks(response, naruBooks, capturedAt(response, capturedAt));
                    case "NL ISBN bibliographic" ->
                            collectNationalBooks(response, nationalBooks, contents, capturedAt(response, capturedAt));
                    default -> { }
                }
            }
        }
        Map<String, CatalogBook> books = new LinkedHashMap<>(naruBooks);
        books.putAll(nationalBooks);
        if (books.isEmpty()) throw new IllegalArgumentException("적재할 ISBN 도서가 없습니다.");
        books.values().forEach(book -> save(book, descriptionFor(nationalBooks.get(book.isbn()), naruBooks.get(book.isbn())),
                contents.get(book.isbn())));
        return books.size();
    }

    private static Instant capturedAt(JsonNode response, Instant fallback) {
        String value = response.path("capturedAt").asText();
        if (!value.isBlank()) return Instant.parse(value);
        if (fallback != null) return fallback;
        throw new IllegalArgumentException("도서 자료에 수집 시각을 지정하세요.");
    }

    private static void collectNaruBooks(JsonNode response, Map<String, CatalogBook> books, Instant capturedAt) {
        for (JsonNode detail : response.at("/body/response/detail")) {
            JsonNode book = detail.path("book");
            String isbn = book.path("isbn13").asText();
            String title = book.path("bookname").asText();
            String description = book.path("description").asText();
            if (validIsbn(isbn) && !title.isBlank() && !description.isBlank()) {
                var candidate = new CatalogBook(isbn, title, book.path("authors").asText(),
                        book.path("publisher").asText(), book.path("publication_date").asText(),
                        book.path("class_no").asText(), book.path("bookImageURL").asText(), description, capturedAt);
                books.merge(isbn, candidate, (old, next) -> next.capturedAt().isBefore(old.capturedAt()) ? old : next);
            }
        }
    }

    private static void collectNationalBooks(JsonNode response, Map<String, CatalogBook> books,
            Map<String, CatalogContents> contents, Instant capturedAt) {
        for (JsonNode record : response.at("/body/docs")) {
            String isbn = record.path("EA_ISBN").asText();
            if (!validIsbn(isbn)) continue;
            String title = record.path("TITLE").asText();
            if (!title.isBlank()) {
                String publicationDate = record.path("REAL_PUBLISH_DATE").asText();
                String classCode = record.path("KDC").asText();
                var candidate = new CatalogBook(isbn, title, record.path("AUTHOR").asText(),
                        record.path("PUBLISHER").asText(),
                        publicationDate.isBlank() ? record.path("PUBLISH_PREDATE").asText() : publicationDate,
                        classCode.isBlank() ? record.path("DDC").asText() : classCode,
                        record.path("TITLE_URL").asText(), record.path("BOOK_INTRODUCTION").asText(), capturedAt);
                books.merge(isbn, candidate, (old, next) -> next.capturedAt().isBefore(old.capturedAt()) ? old : next);
            }
            String toc = record.path("BOOK_TB_CNT").asText();
            if (!toc.isBlank()) {
                contents.merge(isbn, new CatalogContents(toc, capturedAt),
                        (old, next) -> next.capturedAt().isBefore(old.capturedAt()) ? old : next);
            }
        }
    }

    private static CatalogDescription descriptionFor(CatalogBook national, CatalogBook naru) {
        if (national != null && !national.description().isBlank()) {
            return new CatalogDescription(national.description(), NATIONAL, "isbn", national.capturedAt());
        }
        return naru == null ? null : new CatalogDescription(naru.description(), NARU, "srchDtlList", naru.capturedAt());
    }

    private void save(CatalogBook book, CatalogDescription description, CatalogContents contents) {
        LocalDateTime at = LocalDateTime.ofInstant(book.capturedAt(), ZoneOffset.UTC);
        Long bookId = catalog.bookId(book.isbn());
        if (bookId == null) {
            catalog.insertBook(book, at);
            bookId = catalog.bookId(book.isbn());
        } else {
            catalog.updateBook(book, at);
        }
        String toc = contents == null ? null : contents.text();
        LocalDateTime tocAt = contents == null ? null : LocalDateTime.ofInstant(contents.capturedAt(), ZoneOffset.UTC);
        Long tocId = contents == null ? null : saveSource(bookId, NATIONAL, "isbn", book.isbn(), null, toc, tocAt);
        if (description == null) return;

        LocalDateTime descriptionAt = LocalDateTime.ofInstant(description.capturedAt(), ZoneOffset.UTC);
        long descriptionId = saveSource(bookId, description.provider(), description.apiName(), book.isbn(),
                description.text(), null, descriptionAt);
        SourceRef descriptionSource = new SourceRef(description.provider(), "description", description.capturedAt(), book.isbn());
        SourceRef tocSource = contents == null ? null : new SourceRef(NATIONAL, "toc", contents.capturedAt(), book.isbn());
        Evidence evidence = new Evidence(bookId, book.title(), displayText(description.text()),
                toc == null ? null : displayText(toc), descriptionSource, tocSource);
        String source = payloads.write(new DocumentSource(evidence, descriptionId, tocId));
        String text = Retrieval.normalize(String.join("\n", book.title(), description.text(), toc == null ? "" : toc));
        String hash = sha256(text + "\n" + source);
        String chromaId = book.isbn() + "-" + hash;
        if (catalog.documentId(settings.collection(), chromaId) == null) {
            LocalDateTime documentAt = at.isAfter(descriptionAt) ? at : descriptionAt;
            if (tocAt != null && tocAt.isAfter(documentAt)) documentAt = tocAt;
            catalog.insertDocument(bookId, text, source, hash, SearchSettings.PREPROCESS_VERSION,
                    settings.model(), settings.dimensions(), settings.collection(), chromaId,
                    settings.semantic() ? "PENDING" : "INDEXED", settings.semantic() ? null : documentAt, documentAt);
        }
    }

    private long saveSource(long bookId, String provider, String api, String isbn, String description, String toc,
            LocalDateTime at) {
        String hashInput = description == null ? toc : provider.equals(NATIONAL) ? "description\n" + description : description;
        String hash = sha256(hashInput);
        Long sourceId = catalog.sourceId(bookId, provider, hash, at);
        if (sourceId != null) return sourceId;
        catalog.insertSource(bookId, provider, api, isbn, description, toc, hash, at);
        return catalog.sourceId(bookId, provider, hash, at);
    }

    private static String displayText(String text) {
        return HtmlUtils.htmlUnescape(text.replaceAll("(?i)<br\\s*/?>|</p>", "\n")
                .replaceAll("(?i)<p(?:\\s[^>]*)?>", ""));
    }

    private static boolean validIsbn(String value) {
        if (!value.matches("[0-9]{13}")) return false;
        int sum = 0;
        for (int i = 0; i < value.length(); i++) sum += (value.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        return sum % 10 == 0;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    record CatalogBook(String isbn, String title, String authors, String publisher, String publicationDate,
            String classCode, String coverUrl, String description, Instant capturedAt) {}

    private record CatalogContents(String text, Instant capturedAt) {}

    private record CatalogDescription(String text, String provider, String apiName, Instant capturedAt) {}
}
