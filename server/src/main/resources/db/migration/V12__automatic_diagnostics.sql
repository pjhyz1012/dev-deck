CREATE TABLE diagnostic_watch (
    project_id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    watch_id VARCHAR(36) NOT NULL,
    connection_id VARCHAR(64) NOT NULL,
    job_path VARCHAR(255) NOT NULL,
    include_unstable BOOLEAN NOT NULL,
    state_json TEXT NOT NULL,
    state_version BIGINT NOT NULL,
    FOREIGN KEY (project_id) REFERENCES deck_project(id) ON DELETE CASCADE
);
CREATE INDEX diagnostic_watch_owner ON diagnostic_watch(owner_id);
ALTER TABLE diagnostic_report ADD COLUMN automatic BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE diagnostic_report ADD COLUMN connection_id VARCHAR(64);
CREATE INDEX diagnostic_category ON diagnostic_report(owner_id,category,created_at);
