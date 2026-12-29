CREATE TABLE model_settings (
  owner_id VARCHAR(64) PRIMARY KEY,
  revision VARCHAR(36) NOT NULL,
  base_url VARCHAR(512) NOT NULL,
  model_name VARCHAR(128) NOT NULL,
  encrypted_key TEXT NOT NULL
);
CREATE TABLE diagnostic_report (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  created_at BIGINT NOT NULL,
  job_path VARCHAR(255) NOT NULL,
  build_no INT NOT NULL,
  category VARCHAR(64) NOT NULL,
  report_json MEDIUMTEXT NOT NULL,
  ai_text MEDIUMTEXT,
  model_name VARCHAR(128)
);
CREATE INDEX diagnostic_history ON diagnostic_report(owner_id,created_at);
