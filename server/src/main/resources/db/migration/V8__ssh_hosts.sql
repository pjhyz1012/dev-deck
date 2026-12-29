CREATE TABLE ssh_host (
  owner_id VARCHAR(64) NOT NULL,
  id VARCHAR(36) NOT NULL,
  revision VARCHAR(36) NOT NULL,
  label VARCHAR(80) NOT NULL,
  group_name VARCHAR(48) NOT NULL,
  hostname VARCHAR(253) NOT NULL,
  ssh_port INT NOT NULL,
  login_name VARCHAR(64) NOT NULL,
  fingerprint VARCHAR(50) NOT NULL,
  PRIMARY KEY (owner_id,id),
  UNIQUE (owner_id,label)
);
