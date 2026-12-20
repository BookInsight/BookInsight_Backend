package com.bookinsight.catalog.enrichment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Component
class IsbnBibliographyClient {
    static final String SOURCE = "NLK_ISBN";
    private static final String ENDPOINT = "https://www.nl.go.kr/seoji/SearchApi.do";

    record Observation(String isbn13, LocalDateTime collectedAt, boolean found, String tableOfContents,
                       String description, String sourceUrl) {
    }

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    IsbnBibliographyClient(ObjectMapper json) {
        this.json = json;
    }

    Observation fetch(String key, String isbn) throws IOException, InterruptedException {
        var uri = UriComponentsBuilder.fromUriString(ENDPOINT)
                .queryParam("cert_key", "{key}").queryParam("isbn", isbn)
                .queryParam("result_style", "json").queryParam("page_no", 1).queryParam("page_size", 10)
                .encode().buildAndExpand(key).toUri();
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET().build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (reply.statusCode() != 200) {
            throw new IOException("National Library ISBN search returned HTTP " + reply.statusCode());
        }
        return parse(isbn, json.readTree(reply.body()));
    }

    static Observation parse(String isbn, JsonNode result) throws IOException {
        var observedAt = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        String sourceUrl = ENDPOINT + "?isbn=" + isbn;
        if (result == null || !result.path("docs").isArray()
                || !result.path("TOTAL_COUNT").asText().matches("[0-9]+")) {
            throw new IOException("National Library ISBN search returned an unexpected response");
        }
        var documents = result.path("docs");
        boolean found = false;
        String toc = null;
        String description = null;
        for (JsonNode document : documents) {
            if (!isbn.equals(document.path("EA_ISBN").asText().strip())) {
                continue;
            }
            found = true;
            if (toc == null) {
                toc = text(document.path("BOOK_TB_CNT"));
            }
            if (description == null) {
                description = text(document.path("BOOK_INTRODUCTION"));
            }
        }
        if (!found && (!documents.isEmpty() || !result.path("TOTAL_COUNT").asText().equals("0"))) {
            throw new IOException("National Library ISBN search returned a mismatched ISBN");
        }
        return new Observation(isbn, observedAt, found, toc, description, sourceUrl);
    }

    private static String text(JsonNode value) {
        if (!value.isTextual() || value.asText().isBlank()) {
            return null;
        }
        String text = value.asText().strip();
        // A MySQL TEXT value holds 65,535 bytes, including four-byte UTF-8 characters.
        int end = text.offsetByCodePoints(0, Math.min(16_000, text.codePointCount(0, text.length())));
        return text.substring(0, end);
    }
}
