package com.bookinsight.catalog;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface CatalogDataMapper {
    record BookText(long id, String isbn13, String title, String subject, String description, String contentHash) {
    }

    List<String> findIsbnsToEnrich(@Param("source") String source, @Param("since") LocalDateTime since,
                                   @Param("limit") int limit);

    List<String> findIsbnsMissingCovers(@Param("bookIds") List<Long> bookIds, @Param("since") LocalDateTime since);

    Long lockBook(String isbn13);

    LocalDateTime latestSource(@Param("id") long id, @Param("source") String source);

    void updateContent(@Param("id") long id, @Param("description") String description,
                       @Param("keywords") String keywords);

    void saveLoan(@Param("id") long id, @Param("source") String source, @Param("month") LocalDate month,
                  @Param("count") long count, @Param("observedAt") LocalDateTime observedAt);

    List<BookText> findBookTexts(String model);

    BookText lockBookText(long id);

    void saveEmbedding(@Param("id") long id, @Param("model") String model, @Param("hash") String hash,
                       @Param("embedding") String embedding, @Param("updatedAt") LocalDateTime updatedAt);

    void savePrice(@Param("id") long id, @Param("source") String source, @Param("url") String url,
                   @Param("amount") BigDecimal amount, @Param("observedAt") LocalDateTime observedAt);
}
