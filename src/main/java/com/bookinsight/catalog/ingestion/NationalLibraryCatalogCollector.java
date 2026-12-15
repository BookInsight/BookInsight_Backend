package com.bookinsight.catalog.ingestion;

import com.bookinsight.catalog.model.CatalogSnapshot;
import com.bookinsight.catalog.model.Isbn;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@Profile("catalog-collect")
class NationalLibraryCatalogCollector {
    private static final String SEARCH_URL = "https://www.nl.go.kr/NL/search/openApi/search.do";
    private static final int PAGE_SIZE = 50;
    private static final int SEARCH_LIMIT = 500;

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    NationalLibraryCatalogCollector(ObjectMapper json) {
        this.json = json;
    }

    CatalogSnapshot collect(String key, List<String> queries, int fromYear, int toYear, int maxPages)
            throws IOException, InterruptedException {
        Map<String, CatalogSnapshot.Book> books = new LinkedHashMap<>();
        Map<String, Integer> rejected = new LinkedHashMap<>();
        for (String query : queries) {
            for (int page = 1; page <= maxPages; page++) {
                JsonNode response = search(key, query, page);
                for (JsonNode row : response.path("result")) {
                    addBook(row, query, fromYear, toYear, books, rejected);
                }
                int total = response.path("total").asInt();
                if (page * PAGE_SIZE >= Math.min(total, SEARCH_LIMIT)) {
                    break;
                }
            }
        }
        return new CatalogSnapshot(Instant.now(), fromYear, toYear, queries, rejected,
                List.copyOf(books.values()));
    }

    private JsonNode search(String key, String query, int page) throws IOException, InterruptedException {
        var uri = UriComponentsBuilder.fromUriString(SEARCH_URL)
                .queryParam("key", "{key}").queryParam("kwd", "{query}")
                .queryParam("srchTarget", "title").queryParam("apiType", "json")
                .queryParam("category", "{category}").queryParam("systemType", "{systemType}")
                .queryParam("sort", "ipub_year").queryParam("order", "desc")
                .queryParam("pageSize", PAGE_SIZE).queryParam("pageNum", page)
                .encode().buildAndExpand(key, query, "도서", "오프라인자료").toUri();
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("NLK request failed for %s, page %d (%s)"
                    .formatted(query, page, e.getClass().getSimpleName()));
        }
        if (response.statusCode() != 200) {
            throw new IOException("NLK returned HTTP " + response.statusCode());
        }
        JsonNode data;
        try {
            data = json.readTree(response.body());
        } catch (IOException e) {
            throw new IOException("NLK returned malformed JSON");
        }
        int total = data == null ? -1 : data.path("total").asInt(-1);
        if (total < 0 || (total > 0 && !data.path("result").isArray())) {
            throw new IOException("NLK returned an unexpected response for %s, page %d".formatted(query, page));
        }
        return data;
    }

    private void addBook(JsonNode row, String query, int fromYear, int toYear,
                         Map<String, CatalogSnapshot.Book> books, Map<String, Integer> rejected) {
        String isbn = Isbn.singleEdition(row.path("isbn").asText());
        String title = clean(row, "titleInfo");
        String classification = clean(row, "classNo");
        String yearText = row.path("pubYearInfo").asText().strip();
        int year = yearText.matches("[0-9]{4}") ? Integer.parseInt(yearText) : 0;
        if (isbn == null || title == null || title.length() > 255) {
            rejected.merge("invalid_isbn_or_title", 1, Integer::sum);
        } else if (year < fromYear || year > toYear) {
            rejected.merge("outside_year_range", 1, Integer::sum);
        } else if (classification == null || !classification.matches("00[45](?:\\.[0-9]+)?")) {
            rejected.merge("outside_computing_classification", 1, Integer::sum);
        } else if (books.containsKey(isbn)) {
            CatalogSnapshot.Book book = books.get(isbn);
            if (!book.matchedQueries().contains(query)) {
                book.matchedQueries().add(query);
            }
            rejected.merge("duplicate_isbn", 1, Integer::sum);
        } else {
            String sourceKey = clean(row, "controlNo");
            books.put(isbn, new CatalogSnapshot.Book(isbn, title, clean(row, "authorInfo"),
                    clean(row, "pubInfo"), year, "IT·컴퓨터", classification,
                    sourceKey == null ? isbn : sourceKey, new ArrayList<>(List.of(query))));
        }
    }

    private String clean(JsonNode row, String field) {
        String value = HtmlUtils.htmlUnescape(row.path(field).asText().replaceAll("<[^>]+>", "")).strip();
        return value.isEmpty() ? null : value;
    }
}
