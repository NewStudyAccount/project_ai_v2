-- 统一认证中心表结构，15 张表（零物理外键，禁 Flyway，仅用于 MySQL 8.4 专属空库）。
-- OpenSpec assign-system-roles-on-access 全新安装基线，须配套新版程序。
-- 预先选择正确数据库（USE <db>），停写并按顺序执行；建表完成后执行 init-v3.sql 写入初始数据。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

CREATE TABLE id_sequence (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    singleton TINYINT NOT NULL UNIQUE CHECK (singleton = 1),
    last_id BIGINT UNSIGNED NOT NULL,
    CHECK (last_id >= id AND last_id BETWEEN 100000000000000000 AND 999999999999999999)
) ENGINE=InnoDB;

-- 时间统一写入 UTC。协议标识和指纹按精确值匹配，业务撤销不级联删除历史。
CREATE TABLE ac_user (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL UNIQUE,
    login_normalized VARCHAR(64) NOT NULL UNIQUE,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    is_admin TINYINT UNSIGNED NOT NULL DEFAULT 0 CHECK (is_admin IN (0, 1)),
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    security_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CHECK (login_normalized = LOWER(TRIM(login_normalized))),
    INDEX ix_user_status (status, user_id),
    INDEX ix_user_admin (is_admin, status, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_user_profile (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL,
    avatar_url VARCHAR(512),
    email VARCHAR(254),
    phone VARCHAR(32),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_user_credential (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL UNIQUE,
    credential_type VARCHAR(16) NOT NULL DEFAULT 'PASSWORD',
    password_hash VARCHAR(255) NOT NULL,
    changed_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_system (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    system_id VARCHAR(64) NOT NULL UNIQUE,
    system_key VARCHAR(64) NOT NULL UNIQUE CHECK (system_key <> 'auth-center'),
    name VARCHAR(100) NOT NULL,
    entry_url VARCHAR(512) NOT NULL,
    status VARCHAR(8) NOT NULL DEFAULT 'DISABLED' CHECK (status IN ('ENABLED', 'DISABLED')),
    first_enabled_at DATETIME(6) NULL COMMENT '首次启用并授予管理员的时间，停用后保留',
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    security_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_user_system_access (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    system_id VARCHAR(64) NOT NULL,
    granted TINYINT UNSIGNED NOT NULL DEFAULT 0 CHECK (granted IN (0, 1)),
    role_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '该系统显式内置角色，未显式授予时为空',
    local_blocked TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '成员停用保护标记，仅用于管理员可用性判定',
    member_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '目标系统最后确认的成员状态版本',
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    changed_by VARCHAR(64) NOT NULL,
    changed_at DATETIME(6) NOT NULL,
    CHECK (local_blocked IN (0, 1)),
    CHECK ((granted = 0 AND role_code IS NULL) OR
           (granted = 1 AND role_code IS NOT NULL AND
            ((role_code = 'ADMIN' AND OCTET_LENGTH(role_code) = 5) OR
             (role_code = 'DEFAULT' AND OCTET_LENGTH(role_code) = 7)))),
    UNIQUE (user_id, system_id),
    INDEX ix_system_admin (system_id, role_code, local_blocked, user_id),
    INDEX ix_access_directory (system_id, granted, user_id),
    INDEX ix_ac_user_system_access_changed_by (changed_by)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE oauth2_registered_client (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    registered_client_id VARCHAR(100) NOT NULL UNIQUE,
    client_id VARCHAR(100) NOT NULL UNIQUE,
    client_id_issued_at DATETIME(6) NOT NULL,
    client_secret VARCHAR(200),
    client_secret_expires_at DATETIME(6),
    client_name VARCHAR(200) NOT NULL,
    client_authentication_methods VARCHAR(1000) NOT NULL,
    authorization_grant_types VARCHAR(1000) NOT NULL,
    redirect_uris TEXT,
    post_logout_redirect_uris VARCHAR(1000),
    scopes VARCHAR(1000) NOT NULL,
    client_settings VARCHAR(2000) NOT NULL,
    token_settings VARCHAR(2000) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_client_binding (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    registered_client_id VARCHAR(100) NOT NULL UNIQUE,
    system_id VARCHAR(64),
    client_purpose VARCHAR(16) NOT NULL,
    status VARCHAR(8) NOT NULL DEFAULT 'DISABLED' CHECK (status IN ('ENABLED', 'DISABLED')),
    directory_enabled TINYINT UNSIGNED NOT NULL DEFAULT 0 CHECK (directory_enabled IN (0, 1)),
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    security_version INT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    spa_system_id VARCHAR(64) GENERATED ALWAYS AS (IF(client_purpose = 'SYSTEM_SPA', system_id, NULL)) STORED,
    UNIQUE (spa_system_id),
    CHECK ((client_purpose = 'CENTER_SPA' AND system_id IS NULL)
        OR (client_purpose IN ('SYSTEM_SPA', 'RESOURCE_SERVER') AND system_id IS NOT NULL)),
    CHECK (directory_enabled = 0 OR client_purpose = 'RESOURCE_SERVER'),
    INDEX ix_client_purpose (system_id, client_purpose, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_sso_session (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    sso_session_id VARCHAR(64) NOT NULL UNIQUE,
    session_id_fingerprint BINARY(32) NOT NULL UNIQUE,
    user_id VARCHAR(64) NOT NULL,
    user_security_version INT UNSIGNED NOT NULL,
    device_label VARCHAR(100) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    last_seen_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6),
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    INDEX ix_session_user (user_id, revoked_at, expires_at),
    INDEX ix_session_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_session_cleanup (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    sso_session_id VARCHAR(64) NOT NULL UNIQUE,
    attempts INT UNSIGNED NOT NULL DEFAULT 0,
    next_retry_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    INDEX ix_cleanup_retry (next_retry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- SAS 使用自定义授权存储；仅保存必要上下文及授权码指纹。
CREATE TABLE oauth2_authorization (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    authorization_id VARCHAR(100) NOT NULL UNIQUE,
    registered_client_id VARCHAR(100) NOT NULL,
    principal_name VARCHAR(64) NOT NULL,
    grant_type VARCHAR(32) NOT NULL,
    authorized_scopes JSON NOT NULL,
    attributes JSON NOT NULL,
    code_fingerprint BINARY(32) UNIQUE,
    code_issued_at DATETIME(6),
    code_expires_at DATETIME(6),
    code_consumed_at DATETIME(6),
    id_token_claims JSON,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    INDEX ix_code_expiry (code_expires_at),
    INDEX ix_oauth2_authorization_registered_client_id (registered_client_id),
    INDEX ix_oauth2_authorization_principal_name (principal_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_authorization_binding (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    authorization_id VARCHAR(100) NOT NULL UNIQUE,
    sso_session_id VARCHAR(64) NOT NULL,
    registered_client_id VARCHAR(100) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    system_id VARCHAR(64),
    user_security_version INT UNSIGNED NOT NULL,
    client_security_version INT UNSIGNED NOT NULL,
    system_security_version INT UNSIGNED,
    access_version INT UNSIGNED,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6),
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    CHECK ((system_id IS NULL AND system_security_version IS NULL AND access_version IS NULL)
        OR (system_id IS NOT NULL AND system_security_version IS NOT NULL AND access_version IS NOT NULL)),
    INDEX ix_auth_session (sso_session_id, registered_client_id, revoked_at),
    INDEX ix_auth_user (user_id, system_id, revoked_at),
    INDEX ix_auth_expiry (expires_at),
    INDEX ix_ac_authorization_binding_registered_client_id (registered_client_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_token_fingerprint (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    token_fingerprint BINARY(32) NOT NULL UNIQUE,
    authorization_id VARCHAR(100) NOT NULL,
    token_type VARCHAR(8) NOT NULL,
    generation INT UNSIGNED NOT NULL DEFAULT 0,
    state VARCHAR(8) NOT NULL DEFAULT 'ACTIVE' CHECK (state IN ('ACTIVE', 'USED', 'REVOKED')),
    signing_kid VARCHAR(128),
    issued_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    consumed_at DATETIME(6),
    revoked_at DATETIME(6),
    CHECK ((token_type = 'ACCESS' AND generation = 0 AND signing_kid IS NOT NULL AND state <> 'USED')
        OR (token_type = 'REFRESH' AND generation > 0 AND signing_kid IS NULL)),
    INDEX ix_token_chain (authorization_id, token_type, generation),
    INDEX ix_token_key (signing_kid, expires_at),
    INDEX ix_token_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE ac_audit_event (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    event_id VARCHAR(64) NOT NULL UNIQUE,
    occurred_at DATETIME(6) NOT NULL,
    actor_user_id VARCHAR(64),
    actor_type VARCHAR(16) NOT NULL CHECK (actor_type IN ('USER', 'CLIENT', 'OPERATOR', 'SYSTEM', 'ANONYMOUS')),
    actor_ref VARCHAR(100),
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(32),
    target_id VARCHAR(100),
    result VARCHAR(8) NOT NULL CHECK (result IN ('SUCCESS', 'DENIED', 'FAILURE')),
    trace_id VARCHAR(64) NOT NULL,
    safe_details JSON,
    INDEX ix_audit_time (occurred_at, event_id),
    INDEX ix_audit_target (target_type, target_id, occurred_at),
    INDEX ix_audit_actor (actor_user_id, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- 紧急撤销时独立于主审计表的持久化补记队列。只保存已脱敏字段。
CREATE TABLE ac_audit_retry LIKE ac_audit_event;
