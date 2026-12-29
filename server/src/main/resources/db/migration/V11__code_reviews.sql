CREATE TABLE code_review (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    source_json TEXT NOT NULL,
    report_json MEDIUMTEXT NOT NULL,
    completed_json TEXT NOT NULL,
    version_no INT NOT NULL
);
CREATE INDEX code_review_history ON code_review(owner_id,created_at);
