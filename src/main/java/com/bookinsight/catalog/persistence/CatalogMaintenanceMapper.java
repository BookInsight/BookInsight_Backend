package com.bookinsight.catalog.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface CatalogMaintenanceMapper {
    record Book(long id, String isbn13) {
    }

    int acquire(@Param("token") String token, @Param("now") LocalDateTime now, @Param("until") LocalDateTime until);

    int renew(@Param("token") String token, @Param("now") LocalDateTime now, @Param("until") LocalDateTime until);

    void release(@Param("token") String token);

    List<Book> due(@Param("source") String source, @Param("now") LocalDateTime now,
                   @Param("limit") int limit, @Param("missingTocOnly") boolean missingTocOnly);

    void record(@Param("id") long id, @Param("source") String source, @Param("now") LocalDateTime now,
                @Param("next") LocalDateTime next, @Param("outcome") String outcome,
                @Param("token") String token);
}
