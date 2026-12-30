CREATE TABLE diagnostic_catalog (
    origin VARCHAR(16) NOT NULL,
    report_id VARCHAR(36) NOT NULL,
    owner_id VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    headline VARCHAR(512) NOT NULL,
    detail VARCHAR(512) NOT NULL,
    attention BOOLEAN NOT NULL,
    search_text TEXT NOT NULL,
    signals TEXT NOT NULL,
    build_id VARCHAR(36) UNIQUE,
    review_id VARCHAR(36) UNIQUE,
    trace_id VARCHAR(36) UNIQUE,
    PRIMARY KEY (origin, report_id),
    FOREIGN KEY (build_id) REFERENCES diagnostic_report(id) ON DELETE CASCADE,
    FOREIGN KEY (review_id) REFERENCES code_review(id) ON DELETE CASCADE,
    FOREIGN KEY (trace_id) REFERENCES trace_report(id) ON DELETE CASCADE
);
CREATE INDEX catalog_history ON diagnostic_catalog(owner_id,created_at);

-- Keep the operator's notes independently of the report lifecycle.
CREATE TABLE diagnostic_case (
    owner_id VARCHAR(64) NOT NULL,
    origin VARCHAR(16) NOT NULL,
    report_id VARCHAR(36) NOT NULL,
    revision VARCHAR(36) NOT NULL,
    saved_at BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    cause TEXT NOT NULL,
    solution TEXT NOT NULL,
    verification TEXT NOT NULL,
    signals TEXT NOT NULL,
    PRIMARY KEY (owner_id,origin,report_id)
);
CREATE INDEX case_history ON diagnostic_case(owner_id,saved_at);
