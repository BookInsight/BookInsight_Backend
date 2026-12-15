package com.bookinsight.catalog.persistence;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CatalogEmbeddingMapper {
    record BookText(long id, String isbn13, String title, String subject, String description, String contentHash) {
    }

    List<BookText> findBookTexts(@Param("model") String model);

    BookText lockBookText(@Param("id") long id);

    void saveEmbedding(@Param("id") long id, @Param("model") String model, @Param("hash") String hash,
                       @Param("embedding") String embedding, @Param("updatedAt") LocalDateTime updatedAt);
}
