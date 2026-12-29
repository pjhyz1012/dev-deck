-- 仅首次建库时由 DBA 执行。请先把下方两处 192.0.2.10 替换为 MySQL 看到的应用来源 IP。
-- MySQL 8.0.18+ 会返回一次性显示的随机密码。请妥善保存到应用 .env 的 DB_PASSWORD。
CREATE DATABASE devdeck CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'devdeck_app'@'192.0.2.10' IDENTIFIED BY RANDOM PASSWORD REQUIRE SSL;
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
    ON devdeck.* TO 'devdeck_app'@'192.0.2.10';
