CREATE TABLE comparison_runs (
    comparison_run_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    search_run_id BIGINT NOT NULL,
    input_snapshot_json JSON NOT NULL,
    llm_model VARCHAR(100) NOT NULL,
    prompt_version VARCHAR(50) NOT NULL,
    generation_config_json JSON NOT NULL,
    report_schema_version VARCHAR(50) NOT NULL,
    report_json JSON,
    status VARCHAR(20) NOT NULL,
    error_code VARCHAR(100),
    executed_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_comparison_search FOREIGN KEY (search_run_id) REFERENCES search_runs (search_run_id) ON DELETE CASCADE
);

CREATE INDEX ix_comparisons_search_time ON comparison_runs (search_run_id, executed_at, comparison_run_id);

CREATE TABLE comparison_sources (
    comparison_run_id BIGINT NOT NULL,
    search_result_id BIGINT NOT NULL,
    selection_order INT NOT NULL,
    context_snapshot_json JSON NOT NULL,
    PRIMARY KEY (comparison_run_id, search_result_id),
    CONSTRAINT fk_comparison_source_run FOREIGN KEY (comparison_run_id)
        REFERENCES comparison_runs (comparison_run_id) ON DELETE CASCADE,
    CONSTRAINT fk_comparison_source_result FOREIGN KEY (search_result_id)
        REFERENCES search_results (search_result_id) ON DELETE CASCADE
);
