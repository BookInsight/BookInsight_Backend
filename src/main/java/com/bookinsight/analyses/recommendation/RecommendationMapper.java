package com.bookinsight.analyses.recommendation;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.session.ResultHandler;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface RecommendationMapper {
    record Job(String id, String inputPayload, int attemptCount) {
    }

    record Match(long bookId, double similarity, int rank, String reason) {
    }

    record VectorRow(long bookId, Integer publicationYear, String embeddingJson, String title,
                     String subject, String keywordsJson) {
    }

    Job lockNext(LocalDateTime now);

    void start(@Param("id") String id, @Param("now") LocalDateTime now, @Param("lease") LocalDateTime lease);

    int renew(@Param("id") String id, @Param("attempt") int attempt, @Param("now") LocalDateTime now,
              @Param("lease") LocalDateTime lease);

    int finish(@Param("id") String id, @Param("attempt") int attempt, @Param("now") LocalDateTime now,
               @Param("status") String status, @Param("search") String search, @Param("error") String error);

    void failAbandoned(@Param("id") String id, @Param("now") LocalDateTime now, @Param("error") String error);

    void insertMatches(@Param("id") String id, @Param("matches") List<Match> matches);

    void readVectors(@Param("model") String model, ResultHandler<VectorRow> handler);
}
