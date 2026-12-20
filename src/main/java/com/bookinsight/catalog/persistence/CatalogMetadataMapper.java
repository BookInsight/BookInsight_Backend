package com.bookinsight.catalog.persistence;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CatalogMetadataMapper {
    record KakaoDetail(String url, LocalDateTime collectedAt) {
    }

    List<String> findIsbnsToEnrich(@Param("source") String source, @Param("since") LocalDateTime since,
                                   @Param("limit") int limit);

    Long lockBook(String isbn13);

    LocalDateTime latestSource(@Param("id") long id, @Param("source") String source);
    KakaoDetail kakaoDetail(@Param("id") long id);

    void updateContent(@Param("id") long id, @Param("description") String description,
                       @Param("keywords") String keywords);

    void fillDescription(@Param("id") long id, @Param("description") String description);

    void fillToc(@Param("id") long id, @Param("toc") String toc);

    void saveLoan(@Param("id") long id, @Param("source") String source, @Param("month") LocalDate month,
                  @Param("count") long count, @Param("observedAt") LocalDateTime observedAt);

    void savePrice(@Param("id") long id, @Param("source") String source, @Param("url") String url,
                   @Param("amount") BigDecimal amount, @Param("observedAt") LocalDateTime observedAt);
}
