package com.bookinsight.analyses;

import com.bookinsight.catalog.CandidateCoverEnrichment;
import com.bookinsight.catalog.GmsEmbeddingClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Profile("recommendation-worker")
class RecommendationWorker {
    private static final Logger LOG = LoggerFactory.getLogger(RecommendationWorker.class);
    private static final int MAX_INPUT_BYTES = 7500;

    private final RecommendationJobStore jobs;
    private final RecommendationCatalog catalogue;
    private final CandidateCoverEnrichment covers;
    private final GmsEmbeddingClient embeddings;
    private final ObjectMapper json;
    private final String key;
    private final double minimum;
    private final int limit;

    RecommendationWorker(RecommendationJobStore jobs, RecommendationCatalog catalogue, CandidateCoverEnrichment covers,
                         GmsEmbeddingClient embeddings,
                         ObjectMapper json, @Value("${GMS_API_KEY:}") String key,
                         @Value("${bookscope.recommendation.minimum-similarity}") double minimum,
                         @Value("${bookscope.recommendation.max-candidates}") int limit) {
        if (key.isBlank()) {
            throw new IllegalArgumentException("Set GMS_API_KEY to start the recommendation worker");
        }
        if (!Double.isFinite(minimum) || minimum < -1 || minimum > 1 || limit < 1) {
            throw new IllegalArgumentException("The recommendation threshold must be in [-1, 1] and the limit must be positive");
        }
        this.jobs = jobs;
        this.catalogue = catalogue;
        this.covers = covers;
        this.embeddings = embeddings;
        this.json = json;
        this.key = key;
        this.minimum = minimum;
        this.limit = limit;
    }

    @Scheduled(fixedDelayString = "${bookscope.recommendation.poll-interval}")
    void processNext() throws JsonProcessingException {
        var claim = jobs.claimNext();
        if (claim == null) {
            return;
        }
        var catalog = catalogue.snapshot();
        if (catalog.vectors().isEmpty()) {
            jobs.fail(claim, new RecommendationJobStore.Failure("catalog_unavailable", "검색할 도서 카탈로그가 준비되지 않았습니다."));
            return;
        }
        if (!jobs.renew(claim)) {
            return;
        }
        String text = queryText(json.readTree(claim.inputPayload()));
        JsonNode query;
        try {
            query = embeddings.embedOne(key, text);
        } catch (IOException e) {
            LOG.warn("Embedding request did not complete for analysis {} (attempt {})", claim.id(), claim.attempt());
            jobs.retry(claim);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        var matches = catalogue.rank(catalog, query, minimum, limit);
        try {
            covers.fillMissing(matches.stream().map(RecommendationMapper.Match::bookId).toList());
        } catch (DataAccessException e) {
            LOG.warn("Could not store candidate covers for analysis {}", claim.id());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        var search = new RecommendationSearch(GmsEmbeddingClient.MODEL, "cosine", minimum, limit,
                catalog.vectors().size(), catalog.publicationYearFrom(), catalog.publicationYearTo());
        jobs.complete(claim, search, matches);
    }

    static String queryText(JsonNode payload) {
        List<String> common = List.of(
                section("제목", payload.path("title"), 250), section("분류", payload.path("category"), 150),
                section("독자", payload.path("target"), 350), section("출판 목적", payload.path("purpose"), 400));
        String contents;
        if ("manuscript".equals(payload.path("input_mode").asText())) {
            StringBuilder excerpts = new StringBuilder();
            for (JsonNode excerpt : payload.path("excerpts")) {
                excerpts.append(clip(excerpt.asText(), 1000)).append('\n');
                if (excerpts.length() >= 1000) {
                    break;
                }
            }
            contents = section("원고 요약", payload.path("manuscript_summary"), 1800)
                    + "확인한 발췌: " + clip(excerpts.toString(), 1000);
        } else {
            contents = section("도서 내용 요약", payload.path("summary"), 1800)
                    + section("예상 목차", payload.path("toc"), 650)
                    + section("기획 차별점", payload.path("difference"), 450);
        }
        String text = String.join("", common) + contents;
        while (text.getBytes(StandardCharsets.UTF_8).length > MAX_INPUT_BYTES) {
            int codePoints = text.codePointCount(0, text.length());
            text = clip(text, codePoints - Math.min(128, codePoints));
        }
        return text.strip();
    }

    private static String section(String label, JsonNode value, int limit) {
        String text = value.asText("").strip();
        return text.isEmpty() ? "" : label + ": " + clip(text, limit) + "\n";
    }

    private static String clip(String text, int limit) {
        int points = Math.min(limit, text.codePointCount(0, text.length()));
        return text.substring(0, text.offsetByCodePoints(0, points));
    }
}
