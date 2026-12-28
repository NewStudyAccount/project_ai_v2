-- 统一认证中心初始化种子数据。此脚本不创建业务系统，不自动授予业务管理员。
-- 须在 schema-v3.sql 建表完成后，以同一连接在空表状态下按顺序执行，遇错即停并回滚未提交事务。
-- 沿用本地开发中心 SPA 和测试管理员哈希。非本地环境必须预先在同一连接显式设置
-- @init_admin_password_hash（受控生成）、@init_center_redirect_uri、@init_center_client_id。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

SET @init_admin_login = COALESCE(NULLIF(LOWER(TRIM(@init_admin_login)), ''), 'admin');
SET @init_admin_display_name = COALESCE(NULLIF(TRIM(@init_admin_display_name), ''), '中心管理员');
SET @init_admin_password_hash = COALESCE(
    NULLIF(TRIM(@init_admin_password_hash), ''),
    '{argon2id-v1}$argon2id$v=19$m=65536,t=3,p=1$9lls7iLG0zMFlgRlVg+WCg$IFwK7MGVvCqcUM6ZCAQAmVcpSTo8lXYtUEn/EZGflYw'
);
SET @init_center_client_id = COALESCE(NULLIF(TRIM(@init_center_client_id), ''), 'center-web');
SET @init_center_redirect_uri = COALESCE(NULLIF(TRIM(@init_center_redirect_uri), ''), 'http://localhost:8443/oauth/callback');

-- 格式不匹配时在写入前以 1242 中止。部署前另行确认实际回调已登记且来源精确匹配。
SET @check_settings = (
    SELECT 1 FROM DUAL
    UNION ALL
    SELECT 0 FROM DUAL
    WHERE @init_admin_password_hash NOT LIKE '{argon2id-v1}$argon2id$%'
       OR @init_center_redirect_uri NOT LIKE 'http://%/oauth/callback'
       OR LOCATE('*', @init_center_redirect_uri) > 0 OR LOCATE('#', @init_center_redirect_uri) > 0
);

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
