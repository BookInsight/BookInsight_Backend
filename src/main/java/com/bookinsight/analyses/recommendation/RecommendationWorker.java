package com.bookinsight.analyses.recommendation;

import com.bookinsight.catalog.embedding.GmsEmbeddingClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
@ConditionalOnProperty(prefix = "bookscope.recommendation", name = "enabled", havingValue = "true")
@Import({RecommendationJobStore.class, RecommendationCatalog.class})
class RecommendationWorker {
    private static final Logger LOG = LoggerFactory.getLogger(RecommendationWorker.class);
    private final RecommendationJobStore jobs;
    private final RecommendationCatalog catalog;
    private final GmsEmbeddingClient embeddings;
    private final ObjectMapper json;
    private final String key;
    private final double minimumSimilarity;
    private final int maxCandidates;

    RecommendationWorker(RecommendationJobStore jobs, RecommendationCatalog catalog, GmsEmbeddingClient embeddings,
                         ObjectMapper json, @Value("${GMS_API_KEY:}") String key,
                         @Value("${bookscope.recommendation.minimum-similarity}") double minimumSimilarity,
                         @Value("${bookscope.recommendation.max-candidates}") int maxCandidates) {
        if (key.isBlank()) {
            throw new IllegalArgumentException("Set GMS_API_KEY to start the recommendation worker");
        }
        if (!Double.isFinite(minimumSimilarity) || minimumSimilarity < -1 || minimumSimilarity > 1 || maxCandidates < 1) {
            throw new IllegalArgumentException("The recommendation threshold must be in [-1, 1] and the limit must be positive");
        }
        this.jobs = jobs;
        this.catalog = catalog;
        this.embeddings = embeddings;
        this.json = json;
        this.key = key;
        this.minimumSimilarity = minimumSimilarity;
        this.maxCandidates = maxCandidates;
        LOG.info("Recommendation worker enabled");
    }

    @Scheduled(fixedDelayString = "${bookscope.recommendation.poll-interval}")
    void processNext() throws JsonProcessingException {
        var claim = jobs.claimNext();
        if (claim == null) {
            return;
        }
        var books = catalog.snapshot();
        if (books.vectors().isEmpty()) {
            jobs.fail(claim, new RecommendationJobStore.Failure("catalog_unavailable", "검색할 도서 카탈로그가 준비되지 않았습니다."));
            return;
        }
        if (!jobs.renew(claim)) {
            return;
        }
        JsonNode payload = json.readTree(claim.inputPayload());
        String queryText = RecommendationQueryText.from(payload);
        boolean plan = RecommendationQueryText.isPlan(payload);
        JsonNode queryEmbedding;
        try {
            queryEmbedding = embeddings.embedOne(key, queryText);
        } catch (IOException e) {
            LOG.warn("Embedding request did not complete for analysis {} (attempt {})", claim.id(), claim.attempt());
            jobs.retry(claim);
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        var matches = catalog.rank(books, queryEmbedding, plan ? RecommendationQueryText.keywords(payload) : null,
                minimumSimilarity, maxCandidates);
        var search = new RecommendationSearch(GmsEmbeddingClient.MODEL, "cosine", minimumSimilarity, maxCandidates,
                books.vectors().size(), books.publicationYearFrom(), books.publicationYearTo(), plan);
        jobs.complete(claim, search, matches);
    }
}
