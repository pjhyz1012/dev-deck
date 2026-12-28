CREATE TABLE report_schedule (
    owner_id VARCHAR(64) PRIMARY KEY,
    revision BIGINT NOT NULL,
    settings TEXT NOT NULL
);

CREATE TABLE work_report (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    run_key VARCHAR(80) NOT NULL,
    generated_at BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    body TEXT NOT NULL,
    UNIQUE (owner_id,run_key)
);
CREATE INDEX report_by_owner ON work_report(owner_id,generated_at);
