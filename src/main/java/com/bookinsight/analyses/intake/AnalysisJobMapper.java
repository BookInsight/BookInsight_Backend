package com.bookinsight.analyses.intake;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface AnalysisJobMapper {
    record Status(String status, LocalDateTime expiresAt, byte[] tokenDigest, String searchJson, String errorJson) {
    }

    record CandidateRow(String isbn13, String title, String publisher, String subject, Integer publicationYear,
                        int candidateRank, double similarity, String recommendationReason, String sourceCodes, String coverUrl) {
    }

    void insertQueued(@Param("id") String id, @Param("tokenDigest") byte[] tokenDigest,
                      @Param("payload") String payload, @Param("now") LocalDateTime now,
                      @Param("expiresAt") LocalDateTime expiresAt);

    Status findActive(@Param("id") String id, @Param("now") LocalDateTime now);

    List<CandidateRow> findCandidates(@Param("id") String id);

    int deleteExpired(LocalDateTime now);
}
