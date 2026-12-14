package kr.bookscope.search;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import kr.bookscope.search.SearchData.Document;

@Mapper
interface CatalogMapper {
    @Select("SELECT book_id FROM books WHERE isbn13 = #{isbn}")
    Long bookId(String isbn);

    @Insert("""
            INSERT INTO books (isbn13, title, authors, publisher, publication_date_raw, class_code, cover_url, created_at, updated_at)
            VALUES (#{book.isbn}, #{book.title}, #{book.authors}, #{book.publisher}, #{book.publicationDate},
                    #{book.classCode}, #{book.coverUrl}, #{at}, #{at})
            """)
    void insertBook(@Param("book") CatalogImport.CatalogBook book, @Param("at") LocalDateTime at);

    @Update("""
            UPDATE books SET title = #{book.title}, authors = #{book.authors}, publisher = #{book.publisher},
                publication_date_raw = #{book.publicationDate}, class_code = #{book.classCode},
                cover_url = #{book.coverUrl}, updated_at = #{at}
            WHERE isbn13 = #{book.isbn} AND updated_at <= #{at}
            """)
    void updateBook(@Param("book") CatalogImport.CatalogBook book, @Param("at") LocalDateTime at);

    @Select("""
            SELECT source_id FROM book_sources
            WHERE book_id = #{bookId} AND provider = #{provider} AND content_hash = #{hash} AND fetched_at = #{at}
            """)
    Long sourceId(@Param("bookId") long bookId, @Param("provider") String provider, @Param("hash") String hash,
            @Param("at") LocalDateTime at);

    @Insert("""
            INSERT INTO book_sources (book_id, provider, api_name, source_record_key, description, toc, content_hash, fetched_at)
            VALUES (#{bookId}, #{provider}, #{api}, #{isbn}, #{description}, #{toc}, #{hash}, #{at})
            """)
    void insertSource(@Param("bookId") long bookId, @Param("provider") String provider, @Param("api") String api,
            @Param("isbn") String isbn, @Param("description") String description, @Param("toc") String toc,
            @Param("hash") String hash, @Param("at") LocalDateTime at);

    @Select("""
            SELECT document_id FROM book_search_documents
            WHERE chroma_collection = #{collection} AND chroma_id = #{chromaId}
            """)
    Long documentId(@Param("collection") String collection, @Param("chromaId") String chromaId);

    @Insert("""
            INSERT INTO book_search_documents (book_id, search_text, source_refs_json, content_hash, preprocess_version,
                embedding_model, vector_dimension, chroma_collection, chroma_id, index_status, indexed_at, created_at)
            VALUES (#{bookId}, #{text}, #{source}, #{hash}, #{version}, #{model}, #{dimensions},
                #{collection}, #{chromaId}, #{status}, #{indexedAt}, #{at})
            """)
    void insertDocument(@Param("bookId") long bookId, @Param("text") String text, @Param("source") String source,
            @Param("hash") String hash, @Param("version") String version, @Param("model") String model,
            @Param("dimensions") int dimensions, @Param("collection") String collection, @Param("chromaId") String chromaId,
            @Param("status") String status, @Param("indexedAt") LocalDateTime indexedAt, @Param("at") LocalDateTime at);

    @Select("""
            SELECT document_id, book_id, search_text, source_refs_json, chroma_id, index_status
            FROM book_search_documents WHERE chroma_collection = #{collection} AND index_status = #{status}
            ORDER BY created_at DESC, document_id DESC
            """)
    List<Document> documents(@Param("collection") String collection, @Param("status") String status);

    @Update("""
            UPDATE book_search_documents SET index_status = 'INDEXED', indexed_at = #{at}
            WHERE document_id = #{documentId} AND index_status = 'PENDING'
            """)
    void markIndexed(@Param("documentId") long documentId, @Param("at") LocalDateTime at);
}
