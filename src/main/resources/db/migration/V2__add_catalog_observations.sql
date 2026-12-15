CREATE TABLE monthly_loan_stat (
    book_id BIGINT NOT NULL,
    source VARCHAR(32) NOT NULL,
    loan_month DATE NOT NULL,
    loan_count BIGINT NOT NULL,
    collected_at DATETIME(6) NOT NULL,
    PRIMARY KEY (book_id, source, loan_month),
    FOREIGN KEY (book_id) REFERENCES book(id),
    CHECK (DAYOFMONTH(loan_month) = 1),
    CHECK (loan_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE book_price (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    book_id BIGINT NOT NULL,
    source VARCHAR(32) NOT NULL,
    source_url VARCHAR(2048) NOT NULL,
    currency CHAR(3) NOT NULL,
    amount DECIMAL(12, 2) NOT NULL,
    observed_at DATETIME(6) NOT NULL,
    UNIQUE (book_id, source, currency, observed_at),
    FOREIGN KEY (book_id) REFERENCES book(id),
    CHECK (amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE book_embedding (
    book_id BIGINT NOT NULL,
    model VARCHAR(80) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    embedding_json JSON NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (book_id, model),
    FOREIGN KEY (book_id) REFERENCES book(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
