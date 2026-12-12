CREATE TABLE users (
 id CHAR(36) PRIMARY KEY,
 name VARCHAR(100) NOT NULL,
 normalized_name VARCHAR(100) COLLATE utf8mb4_bin NOT NULL UNIQUE,
 created_at VARCHAR(30) NOT NULL DEFAULT (CONCAT(LEFT(DATE_FORMAT(UTC_TIMESTAMP(3),'%Y-%m-%dT%H:%i:%s.%f'),23),'Z'))
);
DELETE FROM app_setting WHERE `key` IN ('pin_hash','pin_failed_count','pin_locked_until');
