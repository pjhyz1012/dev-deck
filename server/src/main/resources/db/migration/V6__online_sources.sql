CREATE TABLE ops_source (
  owner_id VARCHAR(64) NOT NULL,
  source_id VARCHAR(40) NOT NULL,
  revision VARCHAR(36) NOT NULL,
  metadata_json TEXT NOT NULL,
  encrypted_password TEXT NOT NULL,
  PRIMARY KEY (owner_id, source_id)
);
