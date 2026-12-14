CREATE TABLE proposals (
    proposal_id BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id BIGINT NOT NULL,
    topic_summary TEXT NOT NULL,
    working_title VARCHAR(255),
    genre VARCHAR(100),
    target_readers TEXT,
    intent TEXT,
    outline MEDIUMTEXT,
    sample_text MEDIUMTEXT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_proposals_member FOREIGN KEY (member_id) REFERENCES members (member_id)
        ON DELETE RESTRICT
);

CREATE INDEX ix_proposals_member_updated ON proposals (member_id, updated_at, proposal_id);
