ALTER TABLE analysis_job
    MODIFY status VARCHAR(24) NOT NULL,
    ADD COLUMN candidate_search_json JSON;

CREATE TABLE analysis_book (
    analysis_id CHAR(36) NOT NULL,
    book_id BIGINT NOT NULL,
    candidate_rank INT NOT NULL,
    similarity DOUBLE NOT NULL,
    recommendation_reason TEXT,
    is_selected BOOLEAN NOT NULL DEFAULT FALSE,
    is_competitor BOOLEAN NOT NULL DEFAULT FALSE,
    selection_reason TEXT,
    PRIMARY KEY (analysis_id, book_id),
    UNIQUE (analysis_id, candidate_rank),
    FOREIGN KEY (analysis_id) REFERENCES analysis_job(id) ON DELETE CASCADE,
    FOREIGN KEY (book_id) REFERENCES book(id),
    CHECK (candidate_rank > 0),
    CHECK (similarity BETWEEN -1 AND 1),
    CHECK (is_competitor = FALSE OR is_selected = TRUE)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
