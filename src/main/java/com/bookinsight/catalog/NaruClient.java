package com.bookinsight.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Component
class NaruClient {
    static final String SOURCE = "DATA4LIBRARY";
    private static final Pattern MONTH = Pattern.compile("([0-9]{4})(?:년\\s*|-)([0-9]{2})월?");
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    record Observation(String isbn13, LocalDateTime collectedAt, boolean found, String description, String coverUrl,
                       List<String> keywords, Map<YearMonth, Long> loans, JsonNode loanGroups) {
    }

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    NaruClient(ObjectMapper json) {
        this.json = json;
    }

    Observation fetch(String key, String isbn) throws InterruptedException, IOException {
        var response = request("usageAnalysisList", key, isbn, Duration.ofSeconds(20));
        var book = response.path("book");
        Instant now = Instant.now();
        var collectedAt = LocalDateTime.ofInstant(now, ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        if (book.isObject() && !book.isEmpty() && !isbn.equals(book.path("isbn13").asText())) {
            throw new IOException("Information Naru returned a mismatched ISBN");
        }
        boolean found = book.isObject() && !book.isEmpty();
        if (!found && !response.has("request")) {
            throw new IOException("Information Naru response has no book or request metadata");
        }
        if (!found) {
            return new Observation(isbn, collectedAt, false, null, null, List.of(), Map.of(), null);
        }
        LinkedHashSet<String> keywords = new LinkedHashSet<>();
        for (JsonNode item : response.path("keywords")) {
            String word = item.path("keyword").path("word").asText().strip();
            if (!word.isEmpty()) {
                keywords.add(word);
            }
        }
        String description = book.path("description").asText().strip();
        var groups = response.path("loanGrps");
        return new Observation(isbn, collectedAt, found, description.isEmpty() ? null : description,
                coverUrl(book.path("bookImageURL").asText().strip()), List.copyOf(keywords),
                completedLoans(response.path("loanHistory"), YearMonth.from(now.atZone(KOREA))),
                groups.isArray() && !groups.isEmpty() ? groups : null);
    }

    String fetchCover(String key, String isbn) throws InterruptedException, IOException {
        var response = request("srchDtlList", key, isbn, Duration.ofSeconds(3));
        var detail = response.path("detail");
        if (!detail.isArray()) {
            throw new IOException("Information Naru returned an invalid book detail response");
        }
        for (JsonNode entry : detail) {
            JsonNode book = entry.path("book");
            if (isbn.equals(book.path("isbn13").asText())) {
                return coverUrl(book.path("bookImageURL").asText().strip());
            }
        }
        if (!detail.isEmpty()) {
            throw new IOException("Information Naru returned a mismatched ISBN");
        }
        return null;
    }

    private JsonNode request(String endpoint, String key, String isbn, Duration timeout)
            throws InterruptedException, IOException {
        var uri = UriComponentsBuilder.fromUriString("https://www.data4library.kr/api/").path(endpoint)
                .queryParam("authKey", "{key}").queryParam("isbn13", isbn).queryParam("format", "json")
                .encode().buildAndExpand(key).toUri();
        var request = HttpRequest.newBuilder(uri).timeout(timeout).GET().build();
        HttpResponse<String> reply;
        try {
            reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("Information Naru connection failed (" + e.getClass().getSimpleName() + ")");
        }
        if (reply.statusCode() == 429) {
            throw new IOException("Information Naru request limit reached");
        }
        if (reply.statusCode() != 200) {
            throw new IOException("Information Naru HTTP " + reply.statusCode());
        }
        JsonNode data;
        try {
            data = json.readTree(reply.body());
        } catch (IOException e) {
            throw new IOException("Information Naru returned invalid JSON");
        }
        if (data == null || !data.path("response").isObject()) {
            throw new IOException("Information Naru returned an unexpected response");
        }
        var response = data.path("response");
        if (response.hasNonNull("error")) {
            String error = response.path("error").asText();
            if (error.contains("500건") && error.contains("IP 등록")) {
                throw new IOException("Information Naru daily limit reached for this IP (500 requests)");
            }
            throw new IOException("Information Naru returned an API error");
        }
        return response;
    }

    private static String coverUrl(String value) {
        try {
            URI url = URI.create(value);
            if (url.getHost() == null || url.getUserInfo() != null) {
                return null;
            }
            if ("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme())) {
                return "https" + value.substring(value.indexOf(':'));
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private Map<YearMonth, Long> completedLoans(JsonNode history, YearMonth current) throws IOException {
        Map<YearMonth, Long> result = new LinkedHashMap<>();
        for (JsonNode item : history) {
            JsonNode loan = item.path("loan");
            var match = MONTH.matcher(loan.path("month").asText().strip());
            if (!match.matches()) {
                throw new IOException("Information Naru returned an invalid loan month");
            }
            int month = Integer.parseInt(match.group(2));
            if (month < 1 || month > 12) {
                throw new IOException("Information Naru returned an invalid loan month");
            }
            YearMonth observed = YearMonth.of(Integer.parseInt(match.group(1)), month);
            if (!observed.isBefore(current)) {
                continue;
            }
            String rawCount = loan.path("loanCnt").asText();
            if (!rawCount.matches("[0-9]+")) {
                continue;
            }
            long count;
            try {
                count = Long.parseLong(rawCount);
            } catch (NumberFormatException e) {
                throw new IOException("Information Naru returned a loan count outside the supported range");
            }
            Long old = result.putIfAbsent(observed, count);
            if (old != null && old != count) {
                throw new IOException("Information Naru returned conflicting counts for one month");
            }
        }
        return result;
    }
}
