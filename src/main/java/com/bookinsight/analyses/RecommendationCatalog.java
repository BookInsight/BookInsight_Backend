package com.bookinsight.analyses;

import com.bookinsight.catalog.GmsEmbeddingClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.List;

@Component
@Profile("recommendation-worker")
class RecommendationCatalog {
    private static final Duration REFRESH_INTERVAL = Duration.ofMinutes(5);

    record Vector(long bookId, double[] unit) {
    }

    record Snapshot(List<Vector> vectors, Integer publicationYearFrom, Integer publicationYearTo) {
    }

    private record Score(long bookId, double similarity) {
    }

    private final RecommendationMapper mapper;
    private final ObjectMapper json;
    private Snapshot snapshot;
    private Instant refreshAt = Instant.EPOCH;

    RecommendationCatalog(RecommendationMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    Snapshot snapshot() {
        if (snapshot != null && Instant.now().isBefore(refreshAt)) {
            return snapshot;
        }
        List<Vector> vectors = new ArrayList<>();
        IntSummaryStatistics years = new IntSummaryStatistics();
        mapper.readVectors(GmsEmbeddingClient.MODEL, result -> {
            RecommendationMapper.VectorRow row = result.getResultObject();
            try {
                double[] unit = normalize(json.readTree(row.embeddingJson()));
                if (unit != null) {
                    vectors.add(new Vector(row.bookId(), unit));
                    if (row.publicationYear() != null) {
                        years.accept(row.publicationYear());
                    }
                }
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Unable to read a stored book vector", e);
            }
        });
        if (vectors.isEmpty()) {
            return new Snapshot(List.of(), null, null);
        }
        snapshot = new Snapshot(List.copyOf(vectors), years.getCount() == 0 ? null : years.getMin(),
                years.getCount() == 0 ? null : years.getMax());
        refreshAt = Instant.now().plus(REFRESH_INTERVAL);
        return snapshot;
    }

    List<RecommendationMapper.Match> rank(Snapshot catalog, JsonNode query, double minimum, int limit) {
        double[] unit = normalize(query);
        if (unit == null) {
            throw new IllegalArgumentException("Invalid query embedding");
        }
        List<Score> ranked = catalog.vectors().stream()
                .map(vector -> new Score(vector.bookId(), cosine(unit, vector.unit())))
                .filter(score -> score.similarity() >= minimum)
                .sorted(Comparator.comparingDouble(Score::similarity).reversed().thenComparingLong(Score::bookId))
                .limit(limit).toList();
        List<RecommendationMapper.Match> matches = new ArrayList<>(ranked.size());
        for (int i = 0; i < ranked.size(); i++) {
            Score score = ranked.get(i);
            matches.add(new RecommendationMapper.Match(score.bookId(), score.similarity(), i + 1));
        }
        return matches;
    }

    private static double[] normalize(JsonNode vector) {
        if (!vector.isArray() || vector.size() != GmsEmbeddingClient.DIMENSIONS) {
            return null;
        }
        double[] values = new double[GmsEmbeddingClient.DIMENSIONS];
        double squaredNorm = 0;
        int i = 0;
        for (JsonNode entry : vector) {
            if (!entry.isNumber() || !Double.isFinite(entry.doubleValue())) {
                return null;
            }
            double value = entry.doubleValue();
            values[i++] = value;
            squaredNorm += value * value;
        }
        if (squaredNorm == 0 || !Double.isFinite(squaredNorm)) {
            return null;
        }
        double norm = Math.sqrt(squaredNorm);
        for (i = 0; i < values.length; i++) {
            values[i] /= norm;
        }
        return values;
    }

    private static double cosine(double[] left, double[] right) {
        double sum = 0;
        for (int i = 0; i < left.length; i++) {
            sum += left[i] * right[i];
        }
        return Math.clamp(sum, -1, 1);
    }
}
