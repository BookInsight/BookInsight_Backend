package com.bookinsight.analyses;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

@Mapper
interface AnalysisJobMapper {
    record Status(String status, LocalDateTime expiresAt, byte[] tokenDigest, String searchJson, String errorJson) {
    }

    void insertQueued(@Param("id") String id, @Param("tokenDigest") byte[] tokenDigest,
                      @Param("payload") String payload, @Param("now") LocalDateTime now,
                      @Param("expiresAt") LocalDateTime expiresAt);

    Status findActive(@Param("id") String id, @Param("now") LocalDateTime now);

    int deleteExpired(LocalDateTime now);
}
