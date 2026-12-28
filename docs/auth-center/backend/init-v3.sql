-- 统一认证中心，15 张表。此脚本不创建业务系统，不自动授予业务管理员。
-- OpenSpec assign-system-roles-on-access 全新安装基线，须配套新版程序。仅用于 MySQL 8.4 专属空库。
-- 预先选择正确数据库，停写并用同一连接按顺序执行，禁止忽略错误。DDL 自动提交。
-- 出错立即停止，回滚未提交事务并核对已建对象。不得在半成品或已有数据的库中续跑。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- 非空、未选库或选中系统库时，让标量子查询返回两行并报错（1242），阻止首条 DDL。
SET @empty_database_required = (
    SELECT 1
    UNION ALL
    SELECT 0 WHERE DATABASE() IS NULL
        OR LOWER(DATABASE()) IN ('mysql','sys','performance_schema','information_schema')
        OR EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE())
);

-- 沿用本地开发中心 SPA 和测试管理员哈希。非本地环境必须预先在同一连接显式设置
-- @init_admin_password_hash（受控生成）、@init_center_redirect_uri、@init_center_client_id。
SET @init_admin_login = COALESCE(NULLIF(LOWER(TRIM(@init_admin_login)), ''), 'admin');
SET @init_admin_display_name = COALESCE(NULLIF(TRIM(@init_admin_display_name), ''), '中心管理员');
SET @init_admin_password_hash = COALESCE(
    NULLIF(TRIM(@init_admin_password_hash), ''),
    '{argon2id-v1}$argon2id$v=19$m=65536,t=3,p=1$9lls7iLG0zMFlgRlVg+WCg$IFwK7MGVvCqcUM6ZCAQAmVcpSTo8lXYtUEn/EZGflYw'
);
SET @init_center_client_id = COALESCE(NULLIF(TRIM(@init_center_client_id), ''), 'center-web');
SET @init_center_redirect_uri = COALESCE(NULLIF(TRIM(@init_center_redirect_uri), ''), 'http://localhost:8443/oauth/callback');
-- 格式不匹配时在建表前以 1242 中止。部署前另行确认实际回调已登记且来源精确匹配。
SET @check_settings = (
    SELECT 1 UNION ALL SELECT 0
    WHERE @init_admin_password_hash NOT LIKE '{argon2id-v1}$argon2id$%'
       OR @init_center_redirect_uri NOT LIKE 'http://%/oauth/callback'
       OR LOCATE('*', @init_center_redirect_uri) > 0 OR LOCATE('#', @init_center_redirect_uri) > 0
);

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

-- 在本库取得发号器单例并独立提交 6 个种子主键。首行占用 UTC 当秒序号 0000。
START TRANSACTION;
SET @seed = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
INSERT INTO id_sequence (id, singleton, last_id) VALUES (@seed, 1, @seed);
SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton = 1 FOR UPDATE;
SET @base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
SET @first = IF(@last BETWEEN @base AND @base + 9993, @last + 1, IF(@base > @last, @base, NULL));
-- 时钟回拨、号段耗尽时由 last_id 非空约束拒绝。
UPDATE id_sequence SET last_id = @first + 5 WHERE singleton = 1 AND last_id = @last;
SET @first = IF(EXISTS (SELECT 1 FROM id_sequence WHERE singleton = 1 AND last_id = @first + 5), @first, NULL);
COMMIT;

START TRANSACTION;
SET @now = UTC_TIMESTAMP(6);
-- 偏移 0–5 分别为账号、资料、密码凭据、中心 SPA、客户端绑定和初始化审计。
INSERT INTO ac_user (id, user_id, login_normalized, status, is_admin, row_version, security_version, created_at, updated_at)
SELECT @first, CAST(@first AS CHAR), @init_admin_login, 'ACTIVE', 1, 1, 1, @now, @now;

INSERT INTO ac_user_profile (id, user_id, display_name, avatar_url, email, phone, created_at, updated_at)
SELECT @first + 1, CAST(@first AS CHAR), @init_admin_display_name, NULL, NULL, NULL, @now, @now;

INSERT INTO ac_user_credential (id, user_id, credential_type, password_hash, changed_at)
SELECT @first + 2, CAST(@first AS CHAR), 'PASSWORD', @init_admin_password_hash, @now;

INSERT INTO oauth2_registered_client (
    id, registered_client_id, client_id, client_id_issued_at, client_secret, client_secret_expires_at,
    client_name, client_authentication_methods, authorization_grant_types, redirect_uris,
    post_logout_redirect_uris, scopes, client_settings, token_settings
)
SELECT
    @first + 3,
    CAST(@first + 3 AS CHAR),
    @init_center_client_id,
    @now,
    NULL,
    NULL,
    @init_center_client_id,
    'none',
    'authorization_code,refresh_token',
    @init_center_redirect_uri,
    NULL,
    'openid,profile,center.api,center.admin',
    '{"@class":"java.util.Collections$UnmodifiableMap","settings.client.require-proof-key":true,"settings.client.require-authorization-consent":false}',
    '{"@class":"java.util.Collections$UnmodifiableMap","settings.token.reuse-refresh-tokens":false,"settings.token.x509-certificate-bound-access-tokens":false,"settings.token.id-token-signature-algorithm":["org.springframework.security.oauth2.jose.jws.SignatureAlgorithm","RS256"],"settings.token.access-token-time-to-live":["java.time.Duration",600.000000000],"settings.token.access-token-format":{"@class":"org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat","value":"self-contained"},"settings.token.refresh-token-time-to-live":["java.time.Duration",28800.000000000],"settings.token.authorization-code-time-to-live":["java.time.Duration",600.000000000],"settings.token.device-code-time-to-live":["java.time.Duration",300.000000000]}';

INSERT INTO ac_client_binding (
    id, registered_client_id, system_id, client_purpose, status, directory_enabled,
    row_version, security_version, created_at, updated_at
)
SELECT @first + 4, CAST(@first + 3 AS CHAR), NULL, 'CENTER_SPA', 'ENABLED', 0, 1, 1, @now, @now;

INSERT INTO ac_audit_event (
    id, event_id, occurred_at, actor_user_id, actor_type, actor_ref, action,
    target_type, target_id, result, trace_id, safe_details
)
SELECT
    @first + 5,
    CAST(@first + 5 AS CHAR),
    @now,
    NULL,
    'SYSTEM',
    'init-v3.sql',
    'ADMIN_PREPROVISION',
    'USER',
    CAST(@first AS CHAR),
    'SUCCESS',
    CAST(@first + 5 AS CHAR),
    JSON_OBJECT('centerClientId', @init_center_client_id, 'mode', 'DATABASE_SEED');

COMMIT;
