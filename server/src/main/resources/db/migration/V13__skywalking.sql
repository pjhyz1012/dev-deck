CREATE TABLE trace_source (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    project_id VARCHAR(36) NOT NULL,
    revision VARCHAR(36) NOT NULL,
    environment_name VARCHAR(48) NOT NULL,
    query_url VARCHAR(512) NOT NULL,
    service_list TEXT NOT NULL,
    encrypted_token TEXT,
    UNIQUE (project_id,environment_name),
    FOREIGN KEY (project_id) REFERENCES deck_project(id) ON DELETE CASCADE
);
CREATE TABLE trace_report (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    trace_id VARCHAR(128) NOT NULL,
    source_name VARCHAR(160) NOT NULL,
    imported BOOLEAN NOT NULL,
    elapsed BIGINT NOT NULL,
    error_count INT NOT NULL,
    summary_json MEDIUMTEXT NOT NULL
);
CREATE INDEX trace_history ON trace_report(owner_id,created_at);
