CREATE TABLE book (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    isbn13 CHAR(13) NOT NULL UNIQUE,
    title VARCHAR(255) NOT NULL,
    authors VARCHAR(512),
    publisher VARCHAR(255),
    publication_year SMALLINT,
    publication_month TINYINT,
    publication_date DATE,
    subject VARCHAR(255),
    description TEXT,
    keywords_json JSON,
    toc_text TEXT,
    CONSTRAINT book_publication_month CHECK (
        publication_month IS NULL OR (publication_year IS NOT NULL AND publication_month BETWEEN 1 AND 12)
    ),
    CONSTRAINT book_publication_date CHECK (
        publication_date IS NULL OR (publication_year IS NOT NULL AND publication_month IS NOT NULL
            AND YEAR(publication_date) = publication_year AND MONTH(publication_date) = publication_month)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE book_source_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    book_id BIGINT NOT NULL,
    source VARCHAR(32) NOT NULL,
    source_record_key VARCHAR(128) NOT NULL,
    fields_json JSON NOT NULL,
    collected_at DATETIME(6) NOT NULL,
    UNIQUE (book_id, source, source_record_key),
    CONSTRAINT book_source_record_book_fk FOREIGN KEY (book_id) REFERENCES book(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
