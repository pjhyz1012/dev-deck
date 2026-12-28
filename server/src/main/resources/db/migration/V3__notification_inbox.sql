CREATE TABLE notification_inbox (
    owner_id VARCHAR(64) PRIMARY KEY,
    payload MEDIUMTEXT NOT NULL
);
