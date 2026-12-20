-- Serialize the capacity check and insert across API processes.
CREATE TABLE analysis_queue_admission (
    id TINYINT NOT NULL PRIMARY KEY,
    CHECK (id = 1)
) ENGINE=InnoDB;

INSERT INTO analysis_queue_admission (id) VALUES (1);
