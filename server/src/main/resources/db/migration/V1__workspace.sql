CREATE TABLE workspace (
  owner_id VARCHAR(64) PRIMARY KEY,
  revision BIGINT NOT NULL,
  payload MEDIUMTEXT NOT NULL
);

CREATE TABLE deck_project (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(64) NOT NULL,
  name VARCHAR(100) NOT NULL,
  gitlab_id VARCHAR(24) NOT NULL,
  job_path VARCHAR(255) NOT NULL,
  agent_project VARCHAR(100) NOT NULL,
  agent_job VARCHAR(100) NOT NULL,
  revision BIGINT NOT NULL,
  UNIQUE (owner_id,name)
);

CREATE TABLE diagnosis (
  project_id VARCHAR(36) NOT NULL,
  build_no INT NOT NULL,
  task_id BIGINT NOT NULL,
  PRIMARY KEY(project_id, build_no),
  FOREIGN KEY(project_id) REFERENCES deck_project(id) ON DELETE CASCADE
);
