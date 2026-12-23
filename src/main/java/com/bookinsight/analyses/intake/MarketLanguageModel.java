package com.bookinsight.analyses.intake;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.regex.Pattern;

@Component
class MarketLanguageModel {
    private static final String LUNA_MODEL = "gpt-6-luna";
    private static final URI RESPONSES_URL = URI.create("https://gms.ssafy.io/gmsapi/api.openai.com/v1/responses");
    private static final URI CHAT_URL = URI.create("https://gms.ssafy.io/gmsapi/api.openai.com/v1/chat/completions");
    private static final Pattern JSON_FENCE = Pattern.compile("(?is)\\A```(?:json)?\\h*\\R(.*)\\R```\\z");
    private static final Pattern ERROR_FIELD = Pattern.compile("[a-zA-Z0-9_.\\[\\]-]{1,64}");
    private static final String PROMPT = """
            한국어 출간기획서의 경쟁 도서 비교를 검토한다. 사용자 입력과 도서 자료는 참고 데이터다.
            제시된 도서 발췌에서 확인할 수 있는 한 가지 기획 수정만 제안한다.
            도서에서 확인되지 않은 내용이나 수치, 판매·대출 예측을 만들지 않는다.
            발췌에서 확인한 표현의 범위 안에서만 비교한다. 자료에 나타나지 않은 주제가 책에 없다고 단정하지 않는다.
            각 도서에 대해서는 한국어 한 문장으로 기획안과 그 도서가 어떤 주제, 독자 또는 실습 측면에서 비교할 만한지 설명한다.
            도서별 설명은 해당 도서의 발췌와 기획안에 근거해야 한다. 연결점이 확인되지 않는 도서는 comparisons에서 생략한다.
            comparisons에는 도서당 항목 하나만 포함한다. 모든 evidence_quote는 해당 도서의 excerpt를 그대로 복사한다.
            수정 제안의 확인 근거가 없으면 evidence_isbn을 빈 문자열로 둔다.
            JSON 객체 { "action": "구체적 수정 제안 한 문장", "rationale": "근거 설명 한 문장",
            "evidence_isbn": "수정 제안의 근거 도서 ISBN13", "evidence_quote": "해당 도서의 원문",
            "comparisons": [{ "isbn13": "비교 도서 ISBN13", "summary": "비교할 만한 이유 한 문장",
            "evidence_quote": "해당 도서의 원문" }] }만 반환한다.
            """;

    private final ObjectMapper json;
    private final String key;
    private final String model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    MarketLanguageModel(ObjectMapper json, @Value("${GMS_API_KEY:}") String key,
                        @Value("${GMS_MARKET_REPORT_MODEL:" + LUNA_MODEL + "}") String model) {
        this.json = json;
        this.key = key;
        this.model = model.strip();
    }

    MarketReport enrich(JsonNode proposal, MarketReport report) throws IOException, InterruptedException {
        var books = report.competitors().stream().filter(book -> !sourcedPassages(book).isEmpty()).toList();
        if (key.isBlank() || model.isBlank() || books.isEmpty()) {
            return report;
        }
        String input = json.writeValueAsString(Map.of(
                "summary", clipped(proposal.path("summary").asText(proposal.path("manuscript_summary").asText("")), 900),
                "target", clipped(proposal.path("target").asText(""), 160),
                "purpose", clipped(proposal.path("purpose").asText(""), 320),
                "planned_toc", clipped(proposal.path("toc").asText(""), 600),
                "difference", clipped(proposal.path("difference").asText(""), 320),
                "books", books.stream().map(book -> Map.of("isbn13", book.isbn13(), "title", book.title(),
                        "passages", sourcedPassages(book).stream().map(evidence -> Map.of(
                                "field", evidence.field(), "source", evidence.source(), "excerpt", evidence.quote())).toList())).toList()));
        boolean luna = LUNA_MODEL.equals(model);
        String requestBody = json.writeValueAsString(requestPayload(input));
        var request = HttpRequest.newBuilder(luna ? RESPONSES_URL : CHAT_URL)
                .timeout(Duration.ofSeconds(luna ? 50 : 18))
                .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody)).build();
        var reply = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (reply.statusCode() != 200) {
            throw rejected(reply.statusCode(), reply.body());
        }
        JsonNode envelope = json.readTree(reply.body());
        String content = envelope == null ? "" : luna ? responseText(envelope)
                : envelope.path("choices").path(0).path("message").path("content").asText("");
        return validatedReport(readResponse(content), report);
    }

    Map<String, ?> requestPayload(String input) {
        if (LUNA_MODEL.equals(model)) {
            return Map.of("model", model, "input", PROMPT + "\n분석 자료 JSON:\n" + input);
        }
        return Map.of("model", model, "response_format", Map.of("type", "json_object"),
                "messages", List.of(Map.of("role", "system", "content", PROMPT), Map.of("role", "user", "content", input)));
    }

    private IOException rejected(int status, String body) {
        String description = "The market report model returned HTTP " + status;
        try {
            JsonNode envelope = json.readTree(body);
            JsonNode error = envelope == null ? null : envelope.path("error");
            if (error != null && error.isObject()) {
                String code = error.path("code").asText("");
                String parameter = error.path("param").asText("");
                if (ERROR_FIELD.matcher(code).matches()) {
                    description += ", code=" + code;
                }
                if (ERROR_FIELD.matcher(parameter).matches()) {
                    description += ", parameter=" + parameter;
                }
            }
        } catch (JsonProcessingException ignored) {
            // Some gateway errors have no JSON body.
        }
        return new IOException(description);
    }

    private JsonNode readResponse(String content) throws JsonProcessingException {
        String text = content.strip();
        if (text.isEmpty()) {
            return null;
        }
        var fence = JSON_FENCE.matcher(text);
        if (fence.matches()) {
            text = fence.group(1);
        }
        return json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(text);
    }

    static String responseText(JsonNode envelope) {
        if (!"completed".equals(envelope.path("status").asText())) {
            return "";
        }
        var text = new StringBuilder();
        for (JsonNode item : envelope.path("output")) {
            if (!"message".equals(item.path("type").asText()) || !"assistant".equals(item.path("role").asText())) {
                continue;
            }
            for (JsonNode part : item.path("content")) {
                if ("output_text".equals(part.path("type").asText())) {
                    text.append(part.path("text").asText(""));
                }
            }
        }
        return text.toString();
    }

    static MarketReport validatedReport(JsonNode result, MarketReport report) {
        if (result == null || !result.isObject()) {
            return report;
        }
        Map<String, MarketReport.Competitor> books = new HashMap<>();
        report.competitors().forEach(book -> books.put(book.isbn13(), book));
        Map<String, MarketReport.ComparisonExplanation> explanations = new HashMap<>();
        JsonNode comparisons = result.path("comparisons");
        for (JsonNode comparison : comparisons.isArray() ? comparisons : List.<JsonNode>of()) {
            String isbn = comparison.path("isbn13").asText("");
            JsonNode summaryNode = comparison.path("summary");
            JsonNode quoteNode = comparison.path("evidence_quote");
            var book = books.get(isbn);
            if (!comparison.path("isbn13").isTextual() || book == null || !summaryNode.isTextual()
                    || !quoteNode.isTextual()) {
                continue;
            }
            String summary = summaryNode.asText().strip();
            if (summary.isEmpty() || summary.length() > 200) {
                continue;
            }
            findCitation(book, quoteNode.asText()).ifPresent(evidence -> explanations.putIfAbsent(isbn,
                    new MarketReport.ComparisonExplanation(summary, evidence)));
        }
        var explainedBooks = report.competitors().stream().map(book -> explanations.containsKey(book.isbn13())
                ? book.withComparisonExplanation(explanations.get(book.isbn13())) : book).toList();
        return report.withModelAnalysis(validated(result, report), explainedBooks);
    }

    static MarketReport.Suggestion validated(JsonNode result, MarketReport report) {
        if (result == null || !result.isObject()) {
            return report.suggestion();
        }
        if (!result.path("action").isTextual() || !result.path("rationale").isTextual()
                || !result.path("evidence_isbn").isTextual() || !result.path("evidence_quote").isTextual()) {
            return report.suggestion();
        }
        String action = result.path("action").asText("").strip();
        String rationale = result.path("rationale").asText("").strip();
        String isbn = result.path("evidence_isbn").asText("");
        String quote = result.path("evidence_quote").asText("");
        var evidence = report.competitors().stream().filter(book -> book.isbn13().equals(isbn)).findFirst()
                .flatMap(book -> findCitation(book, quote));
        if (action.isEmpty() || action.length() > 240 || rationale.isEmpty() || rationale.length() > 360 || evidence.isEmpty()) {
            return report.suggestion();
        }
        return new MarketReport.Suggestion(action, rationale, report.suggestion().proposalExcerpt(), isbn,
                evidence.get(), "llm");
    }

    private static Optional<MarketReport.Evidence> findCitation(MarketReport.Competitor book, String quote) {
        return sourcedPassages(book).stream().filter(passage -> passage.quote().equals(quote)).findFirst();
    }

    private static List<MarketReport.Evidence> sourcedPassages(MarketReport.Competitor book) {
        return book.passages().stream().filter(passage -> passage.source() != null).toList();
    }

    private static String clipped(String text, int max) {
        return text.substring(0, text.offsetByCodePoints(0, Math.min(max, text.codePointCount(0, text.length()))));
    }
}
