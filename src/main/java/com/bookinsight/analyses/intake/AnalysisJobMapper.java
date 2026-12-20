package com.bookinsight.analyses.intake;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
interface AnalysisJobMapper {
    record Status(String status, LocalDateTime expiresAt, byte[] tokenDigest, String searchJson, String errorJson,
                  String marketReportJson) {
    }

    record CandidateRow(String isbn13, String title, String publisher, String subject, Integer publicationYear,
                        int candidateRank, double similarity, String recommendationReason, String sourceCodes,
                        String coverUrl, String description) {
    }

    int lockQueueAdmission();

    int countPending(LocalDateTime now);

    void insertQueued(@Param("id") String id, @Param("tokenDigest") byte[] tokenDigest,
                      @Param("payload") String payload, @Param("now") LocalDateTime now,
                      @Param("expiresAt") LocalDateTime expiresAt);

    Status findActive(@Param("id") String id, @Param("now") LocalDateTime now, @Param("lock") boolean lock);

    List<CandidateRow> findCandidates(@Param("id") String id);
    Long findCandidateBookId(@Param("id") String id, @Param("isbn") String isbn);

    int deleteExpired(LocalDateTime now);
}
