package com.bookinsight.analyses.intake;

import com.bookinsight.analyses.recommendation.RecommendationSearch;
import com.bookinsight.catalog.enrichment.ReportCatalogRefresh;
import com.bookinsight.catalog.model.Isbn;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/v1/analyses")
class AnalysisIntakeController {
    private static final CacheControl NO_STORE = CacheControl.noStore();
    private static final Result PENDING = new Result("pending", null, List.of());
    private static final Map<String, Result> RESULTS = Map.of(
            "publication", PENDING, "reader_interest", PENDING, "competitors", PENDING,
            "content", PENDING, "comparison", PENDING, "price", PENDING);

    private final AnalysisIntakeService intake;
    private final ReportCatalogRefresh catalog;

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Receipt(String analysisId, String status, String statusUrl, Instant expiresAt, String analysisToken) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record SelectionReceipt(String analysisId, String status, String statusUrl) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Status(String analysisId, String status, Instant expiresAt, Candidates candidates, List<String> selectedIsbns,
                  Object scope, Map<String, Result> results, Result report, JsonNode error) {
    }

    record Candidates(RecommendationSearch search, List<Candidate> books) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Candidate(String isbn13, String title, String publisher, String subject, Integer publicationYear,
                     List<String> sources, int candidateRank, double similarity, String recommendationReason,
                     String coverUrl, String description) {
        static Candidate from(AnalysisJobMapper.CandidateRow row) {
            List<String> sources = row.sourceCodes() == null ? List.of() : List.of(row.sourceCodes().split(","));
            return new Candidate(row.isbn13(), row.title(), row.publisher(), row.subject(), row.publicationYear(),
                    sources, row.candidateRank(), row.similarity(), row.recommendationReason(),
                    row.coverUrl(), row.description());
        }
    }

    record Result(String status, Object data, List<Object> issues) {
    }

    record ErrorResponse(ErrorDetail error) {
    }

    record ErrorDetail(String code, String message, @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, String> fields) {
    }

    AnalysisIntakeController(AnalysisIntakeService intake, ReportCatalogRefresh catalog) {
        this.intake = intake;
        this.catalog = catalog;
    }

    @PostMapping({"", "/"})
    ResponseEntity<?> submit(@RequestBody JsonNode body) throws JsonProcessingException {
        var validation = AnalysisInput.validate(body);
        if (!validation.errors().isEmpty()) {
            return invalidInput(validation.errors());
        }
        var job = intake.accept(validation.payload());
        if (job == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(NO_STORE)
                    .body(new ErrorResponse(new ErrorDetail("analysis_queue_full",
                            "분석 요청이 많아 잠시 후 다시 시도해주세요.", null)));
        }
        String statusUrl = "/api/v1/analyses/" + job.id() + "/";
        return ResponseEntity.accepted().location(URI.create(statusUrl)).cacheControl(NO_STORE)
                .body(new Receipt(job.id().toString(), "queued", statusUrl, job.expiresAt(), job.token()));
    }

    @GetMapping({"/{id}", "/{id}/"})
    ResponseEntity<?> status(@PathVariable String id,
                             @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization)
            throws JsonProcessingException {
        var job = intake.find(id, authorization);
        if (job == null) {
            return notFound();
        }
        Candidates candidates = job.search() == null ? null : new Candidates(job.search(),
                job.candidates().stream().map(Candidate::from).toList());
        MarketReport report = job.marketReport();
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new Status(job.id(), job.status(),
                job.expiresAt(), candidates, job.selectedIsbns(), report == null ? null : report.scope(),
                report == null ? RESULTS : completedResults(report), report == null ? PENDING
                        : new Result(report.isPartial() ? "partial" : "completed", report, List.of()), job.error()));
    }

    @GetMapping("/{id}/books/{isbn}/detail-link")
    ResponseEntity<?> bookDetailLink(@PathVariable String id, @PathVariable String isbn,
                                     @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization)
            throws InterruptedException {
        Long bookId = Isbn.isValid(isbn) ? intake.findCandidateBookId(id, authorization, isbn) : null;
        if (bookId == null) {
            return notFound();
        }
        try {
            String url = catalog.kakaoDetailUrl(bookId, isbn);
            return url == null ? ResponseEntity.noContent().cacheControl(NO_STORE).build()
                    : ResponseEntity.ok().cacheControl(NO_STORE).body(Map.of("url", url));
        } catch (IOException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).cacheControl(NO_STORE)
                    .body(new ErrorResponse(new ErrorDetail("book_detail_unavailable",
                            "도서 상세정보를 불러오지 못했습니다. 잠시 후 다시 시도해주세요.", null)));
        }
    }

    @PutMapping({"/{id}/selection", "/{id}/selection/"})
    ResponseEntity<?> select(@PathVariable String id, @RequestBody JsonNode body,
                             @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        JsonNode values = body.path("selected_isbns");
        var isbns = new LinkedHashSet<String>();
        if (body.size() != 1 || !values.isArray() || values.isEmpty()) {
            return invalidInput(Map.of("selected_isbns", "비교할 도서를 한 권 이상 선택해주세요."));
        }
        for (JsonNode value : values) {
            if (!value.isTextual() || !Isbn.isValid(value.textValue()) || !isbns.add(value.textValue())) {
                return invalidInput(Map.of("selected_isbns", "유효한 도서 ISBN을 중복 없이 보내주세요."));
            }
        }
        var result = intake.select(id, authorization, List.copyOf(isbns));
        if (result.issue() != null) {
            return switch (result.issue()) {
                case NOT_FOUND -> notFound();
                case INVALID_BOOKS -> invalidInput(Map.of("selected_isbns", "이 분석의 후보에 포함된 도서만 선택할 수 있습니다."));
                case NOT_READY -> conflict("selection_not_ready", "후보 도서가 준비된 뒤 분석할 수 있습니다.");
                case SELECTION_CHANGED -> conflict("selection_already_confirmed", "선택이 확정됐습니다. 다른 도서를 분석하려면 새 기획안을 접수해주세요.");
            };
        }
        boolean pending = "analysis_queued".equals(result.status()) || "analyzing".equals(result.status());
        return ResponseEntity.status(pending ? HttpStatus.ACCEPTED : HttpStatus.OK).cacheControl(NO_STORE)
                .body(new SelectionReceipt(id, result.status(), "/api/v1/analyses/" + id + "/"));
    }

    private static Map<String, Result> completedResults(MarketReport report) {
        int selectedCount = report.scope().selectedBookCount();
        var competitors = new Result("completed", Map.of("books", report.competitors()), List.of());
        return Map.of("publication", observationResult(report.scope().knownPublicationYears(), selectedCount, report.scope()),
                "reader_interest", new Result("insufficient_data".equals(report.demand().assessment())
                        ? "insufficient_data" : "completed", report.demand(), List.of()),
                "competitors", competitors,
                "content", observationResult(report.competitorsWithEvidence(), report.competitors().size(), competitors.data()),
                "comparison", competitors,
                "price", observationResult(report.prices().includedBookCount(), selectedCount, report.prices()));
    }

    private static Result observationResult(long observed, int total, Object data) {
        String status = observed == 0 ? "insufficient_data" : observed < total ? "partial" : "completed";
        return new Result(status, data, List.of());
    }

    private ResponseEntity<ErrorResponse> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(NO_STORE)
                .body(new ErrorResponse(new ErrorDetail("analysis_not_found", "조회할 수 있는 분석 작업이 없습니다.", null)));
    }

    private ResponseEntity<ErrorResponse> conflict(String code, String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(NO_STORE)
                .body(new ErrorResponse(new ErrorDetail(code, message, null)));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ErrorResponse> malformedInput() {
        return invalidInput(Map.of("body", "요청 본문을 JSON 형식으로 보내주세요."));
    }

    private ResponseEntity<ErrorResponse> invalidInput(Map<String, String> fields) {
        return ResponseEntity.badRequest().cacheControl(NO_STORE)
                .body(new ErrorResponse(new ErrorDetail("invalid_input", "입력 조건을 확인해주세요.", fields)));
    }
}
