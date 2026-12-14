package kr.bookscope.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:auth;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "bookscope.search.catalog-file=src/test/resources/books/search-catalog.json",
        "bookscope.search.catalog-captured-at=2026-12-11T01:59:05Z"
})
class AuthHttpTest {
    private static final String PASSWORD = "a long passphrase for this test";
    private static final ComparisonMock COMPARISON_MOCK = new ComparisonMock();

    @DynamicPropertySource
    static void comparisonMock(DynamicPropertyRegistry registry) {
        registry.add("bookscope.comparison.url", COMPARISON_MOCK::url);
        registry.add("bookscope.comparison.key", () -> "local-mock");
    }

    @AfterAll
    static void stopComparisonMock() {
        COMPARISON_MOCK.server.stop(0);
    }

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    @Autowired
    MemberMapper members;

    @Autowired
    PasswordEncoder passwords;

    @Autowired
    JdbcTemplate database;

    @Test
    void createsAccountRotatesSessionAndTokenOnLoginAndInvalidatesOnLogout() throws Exception {
        try (var browser = new Browser(); var otherBrowser = new Browser()) {
            var credentials = credentials("Author@example.com", PASSWORD);
            assertThat(browser.get("me").statusCode()).isEqualTo(401);
            assertThat(otherBrowser.post("signup", credentials, null).statusCode()).isEqualTo(403);

            var csrfResponse = browser.get("csrf");
            assertThat(csrfResponse.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(csrfResponse.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("HttpOnly", "SameSite=Lax");
            assertThat(json.readTree(csrfResponse.body()).get("headerName").asText()).isEqualTo("X-CSRF-TOKEN");
            var anonymousToken = token(csrfResponse);
            assertThat(browser.post("signup", credentials, "invalid").statusCode()).isEqualTo(403);

            var signup = browser.post("signup", credentials, anonymousToken);
            assertThat(signup.statusCode()).isEqualTo(201);
            var publicMember = json.readTree(signup.body());
            assertThat(publicMember.get("email").asText()).isEqualTo("author@example.com");
            assertThat(publicMember.has("password")).isFalse();
            assertThat(publicMember.has("passwordHash")).isFalse();
            assertThat(passwords.matches(PASSWORD, members.findByEmail("author@example.com").passwordHash())).isTrue();
            assertThat(browser.get("me").statusCode()).isEqualTo(401);
            assertThat(browser.post("login", credentials("author@example.com", "incorrect"), anonymousToken)
                    .statusCode()).isEqualTo(401);

            var anonymousSession = browser.sessionId();
            assertThat(browser.post("login", credentials, anonymousToken).statusCode()).isEqualTo(200);
            assertThat(browser.sessionId()).isNotEqualTo(anonymousSession);
            assertThat(json.readTree(browser.get("me").body())).isEqualTo(publicMember);
            assertThat(otherBrowser.get("me").statusCode()).isEqualTo(401);
            assertThat(browser.post("logout", null, anonymousToken).statusCode()).isEqualTo(403);

            var authenticatedToken = token(browser.get("csrf"));
            assertThat(browser.post("logout", null, authenticatedToken).statusCode()).isEqualTo(204);
            assertThat(browser.get("me").statusCode()).isEqualTo(401);
            var newToken = token(browser.get("csrf"));
            assertThat(browser.post("login", credentials, authenticatedToken).statusCode()).isEqualTo(403);
            assertThat(browser.post("login", credentials, newToken).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void rejectsInvalidInputAndDuplicateNormalizedEmail() throws Exception {
        try (var browser = new Browser()) {
            var token = token(browser.get("csrf"));
            var invalid = browser.post("signup", credentials("invalid", "short"), token);
            assertThat(invalid.statusCode()).isEqualTo(400);
            assertThat(json.readTree(invalid.body()).get("fieldErrors")).hasSize(2);
            assertThat(browser.post("signup", credentials("same@example.com", PASSWORD), token).statusCode())
                    .isEqualTo(201);
            assertThat(browser.post("signup", credentials("SAME@example.com", PASSWORD), token).statusCode())
                    .isEqualTo(409);
            assertThat(browser.post("logout", null, token).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void createsListsEditsAndDeletesOnlyTheSignedInMembersProposals() throws Exception {
        try (var author = new Browser(); var reader = new Browser(); var guest = new Browser()) {
            var authorToken = author.registerAndLogin("planner@example.com");
            var readerToken = reader.registerAndLogin("reader@example.com");
            assertThat(guest.api("GET", "/proposals", null, null).statusCode()).isEqualTo(401);
            assertThat(author.api("POST", "/proposals", Map.of("topicSummary", "제목 없이 저장"), null).statusCode())
                    .isEqualTo(403);

            for (var invalid : new Map<?, ?>[] {
                    Map.of(), Map.of("topicSummary", "\u00a0　"), Map.of("topicSummary", 123),
                    Map.of("topicSummary", "요약", "memberId", 999)
            }) {
                assertThat(author.api("POST", "/proposals", invalid, authorToken).statusCode()).isEqualTo(400);
            }

            var draft = author.api("POST", "/proposals", Map.of("topicSummary", "제목 없이 저장"), authorToken);
            assertThat(draft.statusCode()).isEqualTo(201);
            assertThat(json.readTree(draft.body()).get("workingTitle").isNull()).isTrue();

            var created = author.api("POST", "/proposals",
                    Map.of("topicSummary", "마을 기록의 의미와 보존 방법", "workingTitle", "기록의 발견",
                            "genre", "인문", "sampleText", "첫 문단"), authorToken);
            assertThat(created.statusCode()).isEqualTo(201);
            var original = json.readTree(created.body());
            String path = "/proposals/" + original.get("proposalId").asLong();
            assertThat(created.headers().firstValue("Location")).contains("/api" + path);
            assertThat(original.has("memberId")).isFalse();
            assertThat(Instant.parse(original.get("createdAt").asText())).isNotNull();

            var page = json.readTree(author.api("GET", "/proposals?size=1", null, null).body());
            assertThat(page.get("totalElements").asLong()).isEqualTo(2);
            assertThat(page.get("items").get(0).get("proposalId")).isEqualTo(original.get("proposalId"));
            assertThat(json.readTree(author.api("GET", "/proposals?page=1&size=1", null, null).body())
                    .get("items").size()).isEqualTo(1);
            assertThat(author.api("GET", "/proposals?size=101", null, null).statusCode()).isEqualTo(400);
            assertThat(json.readTree(reader.api("GET", "/proposals", null, null).body())
                    .get("totalElements").asLong()).isZero();
            assertThat(json.readTree(author.api("GET", path, null, null).body())).isEqualTo(original);

            assertThat(reader.api("GET", path, null, null).statusCode()).isEqualTo(404);
            assertThat(reader.api("PATCH", path, Map.of("workingTitle", "타인의 수정"), readerToken).statusCode())
                    .isEqualTo(404);
            assertThat(reader.api("DELETE", path, null, readerToken).statusCode()).isEqualTo(404);
            assertThat(author.api("PATCH", path, Map.of(), authorToken).statusCode()).isEqualTo(400);

            var changes = new HashMap<String, String>();
            changes.put("topicSummary", null);
            assertThat(author.api("PATCH", path, changes, authorToken).statusCode()).isEqualTo(400);
            changes.clear();
            changes.put("workingTitle", null);
            changes.put("genre", "실용서");
            var edited = author.api("PATCH", path, changes, authorToken);
            assertThat(edited.statusCode()).isEqualTo(200);
            var updated = json.readTree(edited.body());
            assertThat(updated.get("workingTitle").isNull()).isTrue();
            assertThat(updated.get("genre").asText()).isEqualTo("실용서");
            assertThat(updated.get("topicSummary")).isEqualTo(original.get("topicSummary"));
            assertThat(updated.get("sampleText")).isEqualTo(original.get("sampleText"));
            assertThat(updated.get("createdAt")).isEqualTo(original.get("createdAt"));
            assertThat(Instant.parse(updated.get("updatedAt").asText()))
                    .isAfter(Instant.parse(original.get("updatedAt").asText()));

            assertThat(author.api("DELETE", path, null, null).statusCode()).isEqualTo(403);
            assertThat(author.api("DELETE", path, null, authorToken).statusCode()).isEqualTo(204);
            assertThat(author.api("GET", path, null, null).statusCode()).isEqualTo(404);
            assertThat(json.readTree(author.api("GET", "/proposals", null, null).body())
                    .get("totalElements").asLong()).isEqualTo(1);
        }
    }

    @Test
    void searchesStoredBooksAndProtectsOriginalEvidenceSnapshots() throws Exception {
        try (var author = new Browser(); var other = new Browser()) {
            var token = author.registerAndLogin("searcher@example.com");
            var otherToken = other.registerAndLogin("non-owner@example.com");
            var input = Map.of("topicSummary", "달빛 기록소에서 오래된 증언과 사건을 추적한다.", "sampleText", "비건 요리");
            var proposal = author.api("POST", "/proposals", input, token);
            assertThat(proposal.statusCode()).isEqualTo(201);
            long proposalId = json.readTree(proposal.body()).get("proposalId").asLong();
            String path = "/proposals/" + proposalId + "/search-runs";
            assertThat(author.api("POST", path, null, null).statusCode()).isEqualTo(403);
            assertThat(other.api("POST", path, null, otherToken).statusCode()).isEqualTo(404);
            var response = author.api("POST", path, null, token);
            assertThat(response.statusCode()).isEqualTo(201);
            var run = json.readTree(response.body());
            assertThat(run.path("status").asText()).isEqualTo("SUCCEEDED");
            assertThat(run.path("inputSnapshot").path("sampleText").asText()).isEqualTo("비건 요리");
            assertThat(run.path("results").size()).isEqualTo(1);
            var result = run.path("results").get(0);
            var evidence = result.path("evidence");
            assertThat(evidence.path("title").asText()).isEqualTo("달빛 기록소");
            assertThat(evidence.path("toc").asText()).isEqualTo("1. 오래된 기록\n2. 숨겨진 증언");
            assertThat(evidence.path("tocSource").path("provider").asText()).isEqualTo("국립중앙도서관");
            assertThat(evidence.path("tocSource").path("retrievedAt").asText()).isEqualTo("2026-12-11T02:00:00Z");
            assertThat(evidence.path("descriptionSource").path("retrievedAt").asText())
                    .isEqualTo("2026-12-11T01:59:05Z");
            long runId = run.path("searchRunId").asLong();
            String runPath = "/search-runs/" + runId;
            assertThat(response.headers().firstValue("Location")).contains("/api" + runPath);
            String evidencePath = runPath + "/results/" + result.path("searchResultId").asLong();

            assertThat(other.api("GET", runPath, null, null).statusCode()).isEqualTo(404);
            assertThat(other.api("GET", evidencePath, null, null).statusCode()).isEqualTo(404);
            assertThat(author.api("PATCH", "/proposals/" + proposalId, Map.of("topicSummary", "비건 요리"), token)
                    .statusCode()).isEqualTo(200);
            assertThat(json.readTree(author.api("GET", runPath, null, null).body())).isEqualTo(run);
            assertThat(json.readTree(author.api("GET", evidencePath, null, null).body())).isEqualTo(evidence);

            var nextRun = json.readTree(author.api("POST", path, null, token).body());
            var nextEvidence = nextRun.path("results").get(0).path("evidence");
            assertThat(nextEvidence.path("title").asText()).isEqualTo("조용한 식탁");
            assertThat(nextEvidence.path("descriptionSource").path("provider").asText()).isEqualTo("도서관 정보나루");
            assertThat(nextEvidence.path("toc").isNull()).isTrue();
            assertThat(author.api("DELETE", "/proposals/" + proposalId, null, token).statusCode()).isEqualTo(204);
            assertThat(author.api("GET", runPath, null, null).statusCode()).isEqualTo(404);
            assertThat(author.api("GET", evidencePath, null, null).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void prefersNationalLibraryDescriptionAndKeepsMetadataOnlyBooksOutsideSearch() throws Exception {
        try (var browser = new Browser()) {
            String token = browser.registerAndLogin("national-catalog@example.com");
            long proposalId = json.readTree(browser.api("POST", "/proposals",
                    Map.of("topicSummary", "극지 빙상과 빙하 지질학"), token).body()).path("proposalId").asLong();
            String proposalPath = "/proposals/" + proposalId;
            var run = json.readTree(browser.api("POST", proposalPath + "/search-runs", null, token).body());
            var evidence = run.path("results").get(0).path("evidence");
            assertThat(evidence.path("title").asText()).isEqualTo("빙하 지질학");
            assertThat(evidence.path("description").asText()).isEqualTo("극지 빙상과 빙하 지질학을 다룬다.");
            assertThat(evidence.path("descriptionSource").path("provider").asText()).isEqualTo("국립중앙도서관");

            assertThat(database.queryForObject(
                    "SELECT authors FROM books WHERE isbn13 = '9780000000026'", String.class)).isEqualTo("김식탁");
            assertThat(database.queryForObject(
                    "SELECT COUNT(*) FROM books WHERE isbn13 = '9780000000057'", Integer.class)).isEqualTo(1);
            assertThat(browser.api("PATCH", proposalPath, Map.of("topicSummary", "해저 화산"), token).statusCode())
                    .isEqualTo(200);
            var metadataOnly = json.readTree(browser.api("POST", proposalPath + "/search-runs", null, token).body());
            assertThat(metadataOnly.path("results").isEmpty()).isTrue();
        }
    }

    @Test
    void listsOnlyTheOwnedProposalsRunsInLatestFirstOrderAndKeepsFailedRuns() throws Exception {
        try (var author = new Browser(); var other = new Browser(); var guest = new Browser()) {
            String token = author.registerAndLogin("history@example.com");
            other.registerAndLogin("elsewhere@example.com");
            var payload = Map.of("topicSummary", "달빛 기록소의 숨겨진 증언", "workingTitle", "실행 기록");
            var proposal = author.api("POST", "/proposals", payload, token);
            String proposalPath = "/proposals/" + json.readTree(proposal.body()).path("proposalId").asLong();
            String historyPath = proposalPath + "/search-runs";
            assertThat(json.readTree(author.api("GET", historyPath, null, null).body()).path("totalElements").asLong())
                    .isZero();
            assertThat(guest.api("GET", historyPath, null, null).statusCode()).isEqualTo(401);
            assertThat(other.api("GET", historyPath, null, null).statusCode()).isEqualTo(404);
            assertThat(author.api("GET", historyPath + "?size=0", null, null).statusCode()).isEqualTo(400);
            assertThat(author.api("GET", historyPath + "?page=a", null, null).statusCode()).isEqualTo(400);

            JsonNode first = json.readTree(author.api("POST", historyPath, null, token).body());
            JsonNode second = json.readTree(author.api("POST", historyPath, null, token).body());
            long secondId = second.path("searchRunId").asLong();
            database.update("""
                    INSERT INTO search_runs (proposal_id, input_snapshot_json, query_text, embedding_model,
                        vector_dimension, retrieval_config_json, status, error_code, executed_at, completed_at)
                    SELECT proposal_id, input_snapshot_json, query_text, embedding_model,
                        vector_dimension, retrieval_config_json, 'FAILED', 'SEARCH_TIMEOUT', executed_at, completed_at
                    FROM search_runs WHERE search_run_id = ?
                    """, secondId);

            var page = json.readTree(author.api("GET", historyPath + "?size=2", null, null).body());
            assertThat(page.path("totalElements").asLong()).isEqualTo(3);
            assertThat(page.path("page").asInt()).isZero();
            assertThat(page.path("size").asInt()).isEqualTo(2);
            var failed = page.path("items").get(0);
            assertThat(failed.path("status").asText()).isEqualTo("FAILED");
            assertThat(failed.path("createdAt")).isEqualTo(second.path("createdAt"));
            assertThat(failed.path("comparisonIds").isEmpty()).isTrue();
            assertThat(failed.has("inputSnapshot")).isFalse();
            assertThat(page.path("items").get(1).path("searchRunId").asLong()).isEqualTo(secondId);
            var next = json.readTree(author.api("GET", historyPath + "?page=1&size=2", null, null).body());
            assertThat(next.path("items").get(0).path("searchRunId")).isEqualTo(first.path("searchRunId"));

            var failedPath = "/search-runs/" + failed.path("searchRunId").asLong();
            var failure = json.readTree(author.api("GET", failedPath, null, null).body());
            assertThat(failure.path("error").path("code").asText()).isEqualTo("SEARCH_TIMEOUT");
            assertThat(failure.path("inputSnapshot").path("workingTitle").asText()).isEqualTo("실행 기록");

            assertThat(author.api("DELETE", proposalPath, null, token).statusCode()).isEqualTo(204);
            assertThat(author.api("GET", historyPath, null, null).statusCode()).isEqualTo(404);
            assertThat(author.api("GET", failedPath, null, null).statusCode()).isEqualTo(404);

            var another = json.readTree(author.api("POST", "/proposals", payload, token).body());
            var path = "/proposals/" + another.path("proposalId").asLong() + "/search-runs";
            assertThat(json.readTree(author.api("POST", path, null, token).body()).path("results").isEmpty()).isFalse();
        }
    }

    @Test
    void comparesOnlyTheSelectedResultsWithOriginalInputAndVerifiedEvidence() throws Exception {
        try (var author = new Browser(); var other = new Browser()) {
            String token = author.registerAndLogin("compare-author@example.com");
            String otherToken = other.registerAndLogin("compare-other@example.com");
            String summary = "달빛 기록소 증언 비건 요리";
            var input = Map.of("topicSummary", summary, "sampleText", "전송하지 않을 원고");
            var proposal = json.readTree(author.api("POST", "/proposals", input, token).body());
            String proposalPath = "/proposals/" + proposal.path("proposalId").asLong();
            var run = json.readTree(author.api("POST", proposalPath + "/search-runs", null, token).body());
            var newer = json.readTree(author.api("POST", proposalPath + "/search-runs", null, token).body());
            var selected = StreamSupport.stream(run.path("results").spliterator(), false)
                    .map(book -> book.path("searchResultId").asLong())
                    .limit(2)
                    .toList();
            assertThat(selected).hasSize(2);
            long unrelated = newer.path("results").get(0).path("searchResultId").asLong();
            String runPath = "/search-runs/" + run.path("searchRunId").asLong();
            String comparePath = runPath + "/comparisons";
            int callsBefore = COMPARISON_MOCK.requests.size();

            assertThat(other.api("POST", comparePath, Map.of("selectedResultIds", selected), otherToken).statusCode())
                    .isEqualTo(404);
            assertThat(author.api("POST", comparePath, Map.of("selectedResultIds", selected), null).statusCode())
                    .isEqualTo(403);
            assertThat(author.api("POST", comparePath, Map.of("selectedResultIds", List.of(unrelated)), token)
                    .statusCode()).isEqualTo(400);
            assertThat(author.api("POST", comparePath, Map.of("selectedResultIds", List.of(selected.get(0), selected.get(0))), token)
                    .statusCode()).isEqualTo(400);
            assertThat(COMPARISON_MOCK.requests).hasSize(callsBefore);

            assertThat(author.api("PATCH", proposalPath, Map.of("topicSummary", "수정한 새 기획안"), token).statusCode())
                    .isEqualTo(200);
            var response = author.api("POST", comparePath, Map.of("selectedResultIds", selected), token);
            assertThat(response.statusCode()).isEqualTo(201);
            var comparison = json.readTree(response.body());
            assertThat(comparison.path("model").asText()).isEqualTo("gpt-6-luna");
            assertThat(comparison.path("report").path("bookComparisons").size()).isEqualTo(2);
            assertThat(comparison.path("inputSnapshot").path("topicSummary").asText()).isEqualTo(summary);
            assertThat(comparison.path("inputSnapshot").path("sampleText").asText()).isEqualTo("전송하지 않을 원고");
            var context = COMPARISON_MOCK.requests.get(callsBefore);
            assertThat(context.path("proposal").path("topicSummary").asText()).isEqualTo(summary);
            assertThat(context.path("proposal").path("sampleText").isNull()).isTrue();
            assertThat(context.path("books").size()).isEqualTo(2);
            long comparisonId = comparison.path("comparisonId").asLong();
            String comparisonPath = "/comparisons/" + comparisonId;
            assertThat(response.headers().firstValue("Location")).contains("/api" + comparisonPath);
            assertThat(json.readTree(author.api("GET", comparisonPath, null, null).body())).isEqualTo(comparison);
            assertThat(other.api("GET", comparisonPath, null, null).statusCode()).isEqualTo(404);
            var history = json.readTree(author.api("GET", proposalPath + "/search-runs", null, null).body());
            assertThat(history.path("items").get(1).path("comparisonIds").get(0).asLong()).isEqualTo(comparisonId);
            assertThat(COMPARISON_MOCK.requests).hasSize(callsBefore + 1);

            COMPARISON_MOCK.invalidQuote.set(true);
            var failed = author.api("POST", comparePath, Map.of("selectedResultIds", selected), token);
            assertThat(failed.statusCode()).isEqualTo(503);
            var error = json.readTree(failed.body());
            assertThat(error.path("code").asText()).isEqualTo("COMPARISON_INVALID_REPORT");
            var recorded = json.readTree(author.api("GET", "/comparisons/" + error.path("runId").asLong(), null, null).body());
            assertThat(recorded.path("status").asText()).isEqualTo("FAILED");
            assertThat(recorded.path("report").isNull()).isTrue();
            assertThat(COMPARISON_MOCK.requests).hasSize(callsBefore + 2);

            assertThat(author.api("DELETE", proposalPath, null, token).statusCode()).isEqualTo(204);
            assertThat(author.api("GET", comparisonPath, null, null).statusCode()).isEqualTo(404);
        }
    }

    private static class ComparisonMock {
        final HttpServer server;
        final List<JsonNode> requests = new CopyOnWriteArrayList<>();
        final AtomicBoolean invalidQuote = new AtomicBoolean();

        ComparisonMock() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
            var mapper = new ObjectMapper();
            server.createContext("/chat", exchange -> {
                var request = mapper.readTree(exchange.getRequestBody());
                String input = request.path("input").asText();
                int instructionEnd = input.indexOf('\n');
                if (instructionEnd < 0 || !input.substring(0, instructionEnd).contains("JSON")) {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                    return;
                }
                var context = mapper.readTree(input.substring(instructionEnd + 1));
                requests.add(context);
                var comparisons = mapper.createArrayNode();
                boolean fabricated = invalidQuote.getAndSet(false);
                for (var book : context.path("books")) {
                    long id = book.path("searchResultId").asLong();
                    var item = comparisons.addObject().put("searchResultId", id)
                            .putArray("items").addObject().put("axis", "주제와 접근");
                    item.putArray("proposalEvidence").addObject().put("sourceField", "topicSummary")
                            .put("quote", context.at("/proposal/topicSummary").asText());
                    var finding = item.putArray("overlaps").addObject().put("point", "소재를 함께 살펴볼 수 있습니다.");
                    finding.putArray("evidence").addObject().put("searchResultId", id).put("sourceField", "description")
                            .put("quote", fabricated ? "원문에 없는 인용" : book.at("/evidence/description").asText());
                    item.putArray("confirmedDifferences");
                    item.putArray("differentiationSuggestions").add("접근 범위를 구체화해 보세요.");
                    item.putArray("reviewQuestions").add("예상 독자는 누구인가요?");
                    item.putArray("insufficientEvidence");
                }
                String report = mapper.createObjectNode().set("bookComparisons", comparisons).toString();
                byte[] response = mapper.writeValueAsString(Map.of("status", "completed", "output", List.of(
                        Map.of("type", "message", "role", "assistant", "content",
                                List.of(Map.of("type", "output_text", "text", report))))))
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                try (var output = exchange.getResponseBody()) {
                    output.write(response);
                }
            });
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/chat";
        }
    }

    private Map<String, String> credentials(String email, String password) {
        return Map.of("email", email, "password", password);
    }

    private String token(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        return body.get("token").asText();
    }

    private class Browser implements AutoCloseable {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) throws Exception {
            return api("GET", "/auth/" + path, null, null);
        }

        HttpResponse<String> post(String path, Map<String, String> payload, String token) throws Exception {
            return api("POST", "/auth/" + path, payload, token);
        }

        String registerAndLogin(String email) throws Exception {
            var payload = credentials(email, PASSWORD);
            String signupToken = token(get("csrf"));
            assertThat(post("signup", payload, signupToken).statusCode()).isEqualTo(201);
            assertThat(post("login", payload, signupToken).statusCode()).isEqualTo(200);
            return token(get("csrf"));
        }

        HttpResponse<String> api(String method, String path, Object payload, String token) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path));
            if (payload != null) {
                request.header("Content-Type", "application/json");
            }
            if (token != null) {
                request.header("X-CSRF-TOKEN", token);
            }
            var body = payload == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload));
            return client.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
        }

        String sessionId() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> cookie.getName().equals("JSESSIONID"))
                    .findFirst().orElseThrow().getValue();
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
