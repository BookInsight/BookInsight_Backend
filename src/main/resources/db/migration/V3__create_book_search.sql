CREATE TABLE books (
    book_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    isbn13 VARCHAR(13) NOT NULL UNIQUE,
    title VARCHAR(500) NOT NULL,
    authors TEXT,
    publisher VARCHAR(255),
    publication_date_raw VARCHAR(50),
    class_code VARCHAR(50),
    cover_url TEXT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL
);

CREATE TABLE book_sources (
    source_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    book_id BIGINT NOT NULL,
    provider VARCHAR(100) NOT NULL,
    api_name VARCHAR(100) NOT NULL,
    source_record_key VARCHAR(255) NOT NULL,
    description MEDIUMTEXT,
    toc MEDIUMTEXT,
    content_hash CHAR(64) NOT NULL,
    fetched_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_book_source_book FOREIGN KEY (book_id) REFERENCES books (book_id),
    UNIQUE (book_id, provider, fetched_at, content_hash)
);

CREATE TABLE book_search_documents (
    document_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    book_id BIGINT NOT NULL,
    search_text MEDIUMTEXT NOT NULL,
    source_refs_json JSON NOT NULL,
    content_hash CHAR(64) NOT NULL,
    preprocess_version VARCHAR(50) NOT NULL,
    embedding_model VARCHAR(100) NOT NULL,
    vector_dimension INT NOT NULL,
    chroma_collection VARCHAR(100) NOT NULL,
    chroma_id VARCHAR(100) NOT NULL,
    index_status VARCHAR(20) NOT NULL,
    indexed_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_document_book FOREIGN KEY (book_id) REFERENCES books (book_id),
    UNIQUE (chroma_collection, chroma_id),
    UNIQUE (book_id, content_hash, preprocess_version, embedding_model, vector_dimension)
);

CREATE INDEX ix_documents_collection_status ON book_search_documents (chroma_collection, index_status);

CREATE TABLE search_runs (
    search_run_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    proposal_id BIGINT NOT NULL,
    input_snapshot_json JSON NOT NULL,
    query_text MEDIUMTEXT NOT NULL,
    embedding_model VARCHAR(100) NOT NULL,
    vector_dimension INT NOT NULL,
    retrieval_config_json JSON NOT NULL,
    status VARCHAR(20) NOT NULL,
    error_code VARCHAR(100),
    executed_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_search_proposal FOREIGN KEY (proposal_id) REFERENCES proposals (proposal_id) ON DELETE CASCADE
);

CREATE INDEX ix_search_proposal_time ON search_runs (proposal_id, executed_at, search_run_id);

CREATE TABLE search_results (
    search_result_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    search_run_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    result_rank INT NOT NULL,
    distance_value DOUBLE NOT NULL,
    metric VARCHAR(30) NOT NULL,
    evidence_snapshot_json JSON NOT NULL,
    CONSTRAINT fk_result_run FOREIGN KEY (search_run_id) REFERENCES search_runs (search_run_id) ON DELETE CASCADE,
    CONSTRAINT fk_result_document FOREIGN KEY (document_id) REFERENCES book_search_documents (document_id),
    UNIQUE (search_run_id, result_rank),
    UNIQUE (search_run_id, document_id)
);
