-- Disposable CI database, separate from the DevDeck workspace.
CREATE DATABASE ops_sample;
CREATE TABLE ops_sample.orders (id BIGINT PRIMARY KEY, title VARCHAR(60), total DECIMAL(10,2));
CREATE TABLE ops_sample.orders_next (id BIGINT PRIMARY KEY, title VARCHAR(60), total DECIMAL(14,2), state_code INT, INDEX ix_state(state_code));
INSERT INTO ops_sample.orders VALUES (1,'sample-order',12.34);
CREATE USER 'fixture_reader'@'%' IDENTIFIED BY 'ops-fixture-read-2026' REQUIRE SSL;
GRANT SELECT ON ops_sample.* TO 'fixture_reader'@'%';
