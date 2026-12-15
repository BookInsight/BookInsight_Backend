package com.bookinsight.analyses.intake;

import com.bookinsight.analyses.recommendation.RecommendationSearch;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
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

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Receipt(String analysisId, String status, String statusUrl, Instant expiresAt, String analysisToken) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Status(String analysisId, String status, Instant expiresAt, Candidates candidates, List<String> selectedIsbns,
                  Object scope, Map<String, Result> results, Result report, JsonNode error) {
    }

    record Candidates(RecommendationSearch search, List<Candidate> books) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Candidate(String isbn13, String title, String publisher, String subject, Integer publicationYear,
                     List<String> sources, int candidateRank, double similarity, String recommendationReason, String coverUrl) {
        static Candidate from(AnalysisJobMapper.CandidateRow row) {
            List<String> sources = row.sourceCodes() == null ? List.of() : List.of(row.sourceCodes().split(","));
            return new Candidate(row.isbn13(), row.title(), row.publisher(), row.subject(), row.publicationYear(),
                    sources, row.candidateRank(), row.similarity(), row.recommendationReason(), row.coverUrl());
        }
    }

    record Result(String status, Object data, List<Object> issues) {
    }

    record ErrorResponse(ErrorDetail error) {
    }

    record ErrorDetail(String code, String message, @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, String> fields) {
    }

    AnalysisIntakeController(AnalysisIntakeService intake) {
        this.intake = intake;
    }

    @PostMapping({"", "/"})
    ResponseEntity<?> submit(@RequestBody JsonNode body) throws JsonProcessingException {
        var validation = AnalysisInput.validate(body);
        if (!validation.errors().isEmpty()) {
            return invalidInput(validation.errors());
        }
        var job = intake.accept(validation.payload());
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
            return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(NO_STORE)
                    .body(new ErrorResponse(new ErrorDetail("analysis_not_found", "조회할 수 있는 분석 작업이 없습니다.", null)));
        }
        Candidates candidates = job.search() == null ? null : new Candidates(job.search(),
                job.candidates().stream().map(Candidate::from).toList());
        return ResponseEntity.ok().cacheControl(NO_STORE).body(new Status(job.id(), job.status(),
                job.expiresAt(), candidates, List.of(), null, RESULTS, PENDING, job.error()));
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
