package kr.bookscope.search;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import kr.bookscope.auth.MemberService;
import kr.bookscope.search.ComparisonData.BookContext;
import kr.bookscope.search.ComparisonData.Comparison;
import kr.bookscope.search.ComparisonData.Context;
import kr.bookscope.search.ComparisonData.Report;
import kr.bookscope.search.ComparisonGenerator.Failure;
import kr.bookscope.search.SearchData.Evidence;
import kr.bookscope.search.SearchData.InputSnapshot;
import kr.bookscope.search.SearchData.SearchResult;
import kr.bookscope.web.ApiError;

@RestController
class ComparisonController {
    private final MemberService members;
    private final SearchStore search;
    private final ComparisonStore comparisons;
    private final ComparisonGenerator generator;

    ComparisonController(MemberService members, SearchStore search, ComparisonStore comparisons,
            ComparisonGenerator generator) {
        this.members = members;
        this.search = search;
        this.comparisons = comparisons;
        this.generator = generator;
    }

    @PostMapping("/api/search-runs/{searchRunId}/comparisons")
    ResponseEntity<?> create(Authentication member, @PathVariable long searchRunId, @RequestBody JsonNode body) {
        long memberId = members.publicMember(member.getName()).memberId();
        var run = search.get(memberId, searchRunId);
        var available = run.results().stream().collect(Collectors.toMap(SearchResult::searchResultId, Function.identity()));
        var selected = selectedIds(body, available);
        var context = new Context(comparisonInput(run.inputSnapshot()), selected.stream()
                .map(id -> new BookContext(id, comparisonEvidence(available.get(id).evidence())))
                .toList());
        var started = LocalDateTime.now(ZoneOffset.UTC);
        Report report;
        try {
            report = generator.generate(context);
        } catch (Failure failure) {
            ApiError error = ComparisonStore.error(failure.code());
            var saved = comparisons.save(memberId, run, context, started, null, error);
            var status = "COMPARISON_TIMEOUT".equals(error.code()) ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.SERVICE_UNAVAILABLE;
            return ResponseEntity.status(status).body(Map.of("code", error.code(), "message", error.message(),
                    "runId", saved.comparisonId()));
        }
        var saved = comparisons.save(memberId, run, context, started, report, null);
        return ResponseEntity.created(URI.create("/api/comparisons/" + saved.comparisonId())).body(saved);
    }

    @GetMapping("/api/comparisons/{comparisonId}")
    Comparison comparison(Authentication member, @PathVariable long comparisonId) {
        return comparisons.get(members.publicMember(member.getName()).memberId(), comparisonId);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiError> comparisonError(ResponseStatusException failure) {
        var status = failure.getStatusCode();
        String code = status == HttpStatus.NOT_FOUND ? "NOT_FOUND" : "VALIDATION_ERROR";
        return ResponseEntity.status(status).body(new ApiError(code, failure.getReason()));
    }

    private static LinkedHashSet<Long> selectedIds(JsonNode body, Map<Long, SearchResult> available) {
        JsonNode values = body.path("selectedResultIds");
        if (!body.isObject() || body.size() != 1 || !values.isArray() || values.isEmpty()) {
            throw invalidSelection();
        }
        var selected = new LinkedHashSet<Long>();
        for (JsonNode value : values) {
            if (!value.isIntegralNumber() || !value.canConvertToLong()
                    || !available.containsKey(value.asLong()) || !selected.add(value.asLong())) {
                throw invalidSelection();
            }
        }
        return selected;
    }

    private static ResponseStatusException invalidSelection() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "이 검색 결과에서 비교할 도서를 한 권 이상 선택해 주세요.");
    }

    private static InputSnapshot comparisonInput(InputSnapshot input) {
        return new InputSnapshot(clip(input.topicSummary(), 3800), input.workingTitle(), input.genre(),
                clip(input.targetReaders(), 900), clip(input.intent(), 900), clip(input.outline(), 1800), null);
    }

    private static Evidence comparisonEvidence(Evidence evidence) {
        return new Evidence(evidence.bookId(), evidence.title(), clip(evidence.description(), 1600),
                clip(evidence.toc(), 2000), evidence.descriptionSource(), evidence.tocSource());
    }

    private static String clip(String value, int limit) {
        if (value == null || value.codePointCount(0, value.length()) <= limit) return value;
        return value.substring(0, value.offsetByCodePoints(0, limit));
    }
}
