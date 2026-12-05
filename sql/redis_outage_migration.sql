-- Run before deploying the Redis outage fallback. No stock balance or existing order is rewritten.
CREATE TABLE IF NOT EXISTS admin_session (
    token_hash CHAR(64) NOT NULL COMMENT 'SHA-256 of the opaque session token',
    user_id BIGINT NOT NULL,
    expires_at DATETIME(3) NOT NULL,
    revoked TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (token_hash),
    KEY idx_admin_session_expiry (expires_at),
    KEY idx_admin_session_user (user_id)
) ENGINE=InnoDB COMMENT='Durable console sessions for Redis outages';
