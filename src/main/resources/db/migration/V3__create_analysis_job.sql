CREATE TABLE analysis_job (
    id CHAR(36) NOT NULL PRIMARY KEY,
    access_token_digest BINARY(32) NOT NULL,
    input_payload JSON NOT NULL,
    scope_json JSON,
    error_json JSON,
    status VARCHAR(16) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    lease_until DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    started_at DATETIME(6),
    finished_at DATETIME(6),
    expires_at DATETIME(6) NOT NULL,
    INDEX analysis_job_queue (status, created_at, id),
    INDEX analysis_job_lease (status, lease_until),
    INDEX analysis_job_expiry (expires_at),
    CHECK (expires_at > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
