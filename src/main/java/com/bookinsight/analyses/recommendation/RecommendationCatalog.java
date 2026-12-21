package com.bookinsight.analyses.recommendation;

import com.bookinsight.catalog.embedding.GmsEmbeddingClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.List;

class RecommendationCatalog {
    private static final Duration REFRESH_INTERVAL = Duration.ofMinutes(5);

    record Vector(long bookId, double[] unitVector, RecommendationKeywords.Book keywords) {
    }

    record Snapshot(List<Vector> vectors, Integer publicationYearFrom, Integer publicationYearTo) {
    }

    private record Score(Vector book, double similarity, double orderScore, RecommendationKeywords.Match keywords,
                         boolean admittedByKeywords) {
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
        Snapshot fresh = loadSnapshot();
        if (!fresh.vectors().isEmpty()) {
            snapshot = fresh;
            refreshAt = Instant.now().plus(REFRESH_INTERVAL);
        }
        return fresh;
    }

    private Snapshot loadSnapshot() {
        List<Vector> vectors = new ArrayList<>();
        IntSummaryStatistics years = new IntSummaryStatistics();
        mapper.readVectors(GmsEmbeddingClient.MODEL, result -> {
            RecommendationMapper.VectorRow row = result.getResultObject();
            double[] unitVector = readBookVector(row);
            if (unitVector == null) {
                return;
            }
            vectors.add(new Vector(row.bookId(), unitVector, RecommendationKeywords.book(row.title(), row.subject(),
                    readKeywords(row.keywordsJson()))));
            if (row.publicationYear() != null) {
                years.accept(row.publicationYear());
            }
        });
        if (years.getCount() == 0) {
            return new Snapshot(List.copyOf(vectors), null, null);
        }
        return new Snapshot(List.copyOf(vectors), years.getMin(), years.getMax());
    }

    private double[] readBookVector(RecommendationMapper.VectorRow row) {
        try {
            return normalize(json.readTree(row.embeddingJson()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to read a stored book vector", e);
        }
    }

    private JsonNode readKeywords(String keywordsJson) {
        if (keywordsJson == null) {
            return null;
        }
        try {
            return json.readTree(keywordsJson);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    List<RecommendationMapper.Match> rank(Snapshot catalog, JsonNode queryEmbedding, RecommendationKeywords.Query queryKeywords,
                                          double minimumSimilarity, int maxCandidates) {
        double[] queryUnitVector = normalize(queryEmbedding);
        if (queryUnitVector == null) {
            throw new IllegalArgumentException("Invalid query embedding");
        }
        List<Score> ranked = catalog.vectors().stream()
                .map(book -> score(book, queryUnitVector, queryKeywords, minimumSimilarity))
                .filter(score -> score.similarity() >= minimumSimilarity || score.admittedByKeywords())
                .sorted(Comparator.comparingDouble(Score::orderScore).reversed()
                        .thenComparing(Comparator.comparingDouble(Score::similarity).reversed())
                        .thenComparingLong(score -> score.book().bookId()))
                .limit(maxCandidates).toList();
        List<RecommendationMapper.Match> matches = new ArrayList<>(ranked.size());
        for (int i = 0; i < ranked.size(); i++) {
            Score score = ranked.get(i);
            String reason = score.keywords() == null ? "원고와 도서의 임베딩 유사도로 찾았습니다."
                    : score.keywords().reason();
            matches.add(new RecommendationMapper.Match(score.book().bookId(), score.similarity(), i + 1, reason));
        }
        return matches;
    }

    private static Score score(Vector book, double[] queryVector, RecommendationKeywords.Query query,
                               double minimumSimilarity) {
        double similarity = cosine(queryVector, book.unitVector());
        if (query == null) {
            return new Score(book, similarity, similarity, null, false);
        }
        RecommendationKeywords.Match keywords = RecommendationKeywords.match(query, book.keywords());
        return new Score(book, similarity, similarity + keywords.bonus(), keywords,
                similarity < minimumSimilarity && keywords.strong());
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
        // 두 벡터의 길이를 1로 맞췄으므로 내적만으로 코사인 유사도를 구할 수 있다.
        double sum = 0;
        for (int i = 0; i < left.length; i++) {
            sum += left[i] * right[i];
        }
        return Math.clamp(sum, -1, 1);
    }
}
