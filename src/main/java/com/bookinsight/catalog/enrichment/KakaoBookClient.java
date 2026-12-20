package com.bookinsight.catalog.enrichment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;

@Component
class KakaoBookClient {
    static final String SOURCE = "KAKAO_BOOK";

    record Observation(String isbn13, LocalDateTime collectedAt, String description, BigDecimal price,
                       String sourceUrl, String detailUrl) {
    }

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    KakaoBookClient(ObjectMapper json) {
        this.json = json;
    }

    Observation fetch(String key, String isbn) throws IOException, InterruptedException {
        String endpoint = "https://dapi.kakao.com/v3/search/book?target=isbn&query=" + isbn;
        var request = HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(12))
                .header("Authorization", "KakaoAK " + key).GET().build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (reply.statusCode() != 200) {
            throw new IOException("Kakao book search HTTP " + reply.statusCode());
        }
        return parse(isbn, endpoint, json.readTree(reply.body()));
    }

    static Observation parse(String isbn, String endpoint, JsonNode reply) throws IOException {
        var observedAt = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (reply == null || !reply.path("documents").isArray()) {
            throw new IOException("Kakao book search returned invalid documents");
        }
        for (JsonNode document : reply.path("documents")) {
            if (Arrays.stream(document.path("isbn").asText().split("\\s+")).noneMatch(isbn::equals)) {
                continue;
            }
            String contents = document.path("contents").asText("").strip();
            int price = document.path("price").asInt(-1);
            return new Observation(isbn, observedAt, contents.isEmpty() ? null : contents,
                    price > 0 ? BigDecimal.valueOf(price) : null, endpoint, detailUrl(document.path("url").asText("")));
        }
        return new Observation(isbn, observedAt, null, null, endpoint, null);
    }

    static String detailUrl(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            var url = URI.create(value);
            if (!"https".equalsIgnoreCase(url.getScheme()) || !"search.daum.net".equalsIgnoreCase(url.getHost())
                    || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)
                    || !"/search".equals(url.getRawPath()) || url.getRawQuery() == null) {
                return null;
            }
            var parameters = Arrays.asList(url.getRawQuery().split("&"));
            return parameters.contains("w=bookpage") && parameters.stream().anyMatch(item -> item.matches("bookId=[0-9]+"))
                    ? url.toASCIIString() : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
