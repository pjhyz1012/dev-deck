CREATE TABLE jenkins_settings (
  owner_id VARCHAR(64) PRIMARY KEY,
  revision VARCHAR(36) NOT NULL,
  base_url VARCHAR(512) NOT NULL,
  username VARCHAR(128) NOT NULL,
  encrypted_token TEXT NOT NULL
);
CREATE TABLE jenkins_grant (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  connection_id VARCHAR(64) NOT NULL,
  job_path VARCHAR(255) NOT NULL,
  granted_at BIGINT NOT NULL
);
CREATE TABLE jenkins_run (
  request_id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  connection_id VARCHAR(64) NOT NULL,
  job_path VARCHAR(255) NOT NULL,
  created_at BIGINT NOT NULL,
  state VARCHAR(24) NOT NULL,
  queue_id BIGINT NOT NULL DEFAULT 0,
  build_no INT NOT NULL DEFAULT 0
);
CREATE INDEX jenkins_run_history ON jenkins_run(owner_id,created_at);
