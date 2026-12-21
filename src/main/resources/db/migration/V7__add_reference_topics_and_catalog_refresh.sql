CREATE VIEW book_market_topic AS
SELECT b.id AS book_id, 'SQL_DATA_ANALYSIS' AS topic
FROM book b
WHERE REGEXP_LIKE(LOWER(b.title), '(^|[^[:alnum:]_])sql([^[:alnum:]_]|$)|mysql|postgresql|데이터[[:space:]]*분석')
   OR EXISTS (
       SELECT 1 FROM book_source_record s WHERE s.book_id = b.id AND s.source = 'NLK_HOLDINGS'
         AND JSON_OVERLAPS(JSON_EXTRACT(s.fields_json, '$.matchedQueries'), JSON_ARRAY('SQL', '데이터 분석'))
   )
UNION ALL
SELECT b.id AS book_id, 'GENERATIVE_AI' AS topic
FROM book b
WHERE REGEXP_LIKE(LOWER(b.title), 'chat[[:space:]]*gpt|챗[[:space:]]*gpt|생성형[[:space:]]*(ai|인공지능)')
   OR EXISTS (
       SELECT 1 FROM book_source_record s WHERE s.book_id = b.id AND s.source = 'NLK_HOLDINGS'
         AND JSON_OVERLAPS(JSON_EXTRACT(s.fields_json, '$.matchedQueries'),
                           JSON_ARRAY('ChatGPT', '챗GPT', '생성형 AI', '프롬프트'))
   );

CREATE TABLE catalog_refresh_state (
    book_id BIGINT NOT NULL,
    source VARCHAR(32) NOT NULL,
    last_attempt_at DATETIME(6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    PRIMARY KEY (book_id, source),
    FOREIGN KEY (book_id) REFERENCES book(id) ON DELETE CASCADE,
    INDEX catalog_refresh_due (source, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE catalog_maintenance_lease (
    id TINYINT NOT NULL PRIMARY KEY,
    lease_token CHAR(36),
    lease_until DATETIME(6),
    CHECK (id = 1)
) ENGINE=InnoDB;

INSERT INTO catalog_maintenance_lease (id) VALUES (1);
