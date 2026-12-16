-- Separate credentials from historical operators; balances and customers remain shared.
CREATE TABLE auth_bootstrap (id INT PRIMARY KEY, initialized BOOLEAN NOT NULL DEFAULT FALSE);
INSERT INTO auth_bootstrap(id) VALUES (1);
CREATE TABLE auth_account (
 id CHAR(36) PRIMARY KEY,
 operator_id CHAR(36) NOT NULL UNIQUE,
 username VARCHAR(64) COLLATE utf8mb4_bin NOT NULL UNIQUE,
 password_hash VARCHAR(255) NOT NULL,
 role VARCHAR(16) NOT NULL,
 permissions VARCHAR(255) NOT NULL,
 active BOOLEAN NOT NULL DEFAULT TRUE,
 must_change BOOLEAN NOT NULL DEFAULT TRUE,
 recovery_needed BOOLEAN NOT NULL DEFAULT TRUE,
 FOREIGN KEY (operator_id) REFERENCES users(id)
);
CREATE TABLE auth_session (
 token_hash CHAR(64) PRIMARY KEY,
 account_id CHAR(36) NOT NULL,
 expires_at BIGINT NOT NULL,
 FOREIGN KEY(account_id) REFERENCES auth_account(id),
 INDEX session_expiry(expires_at)
);
CREATE TABLE auth_recovery (
 code_hash CHAR(64) PRIMARY KEY,
 account_id CHAR(36) NOT NULL,
 FOREIGN KEY(account_id) REFERENCES auth_account(id)
);
CREATE TABLE auth_attempt (
 bucket_key CHAR(64) PRIMARY KEY,
 expires_at BIGINT NOT NULL,
 attempts INT NOT NULL
);
