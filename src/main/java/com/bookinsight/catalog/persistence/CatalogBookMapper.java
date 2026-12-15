package com.bookinsight.catalog.persistence;

import com.bookinsight.catalog.model.CatalogSnapshot;
import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CatalogBookMapper {
    void ensureBook(CatalogSnapshot.Book book);

    void updateBibliography(@Param("book") CatalogSnapshot.Book book,
                            @Param("source") String source, @Param("collectedAt") LocalDateTime collectedAt);

    void upsertSource(@Param("isbn13") String isbn13, @Param("source") String source,
                      @Param("sourceKey") String sourceKey, @Param("fieldsJson") String fieldsJson,
                      @Param("collectedAt") LocalDateTime collectedAt);

    long countBooks();
}
