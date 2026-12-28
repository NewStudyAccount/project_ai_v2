-- 停写后在已建表的空库或仅有发号器的库中，以同一连接顺序执行，遇错中止并回滚未提交事务。重复执行不覆盖运行期账号、客户端与发号状态。
-- 默认内置本地开发测试管理员（admin / Admin@123456，Argon2id 哈希）与本地回调（http://localhost:8443/oauth/callback），开箱即用。
-- 非本地/生产部署执行前 MUST 在同一连接通过会话变量覆盖为受控生成的密码哈希与实际发行方回调，禁止在生产使用默认测试口令：
--   SET @init_admin_login = 'admin';
--   SET @init_admin_display_name = '系统管理员';
--   SET @init_admin_password_hash = '{argon2id-v1}$argon2id$v=19$m=65536,t=3,p=1$...';
--   SET @init_center_client_id = 'center-web';
--   SET @init_center_redirect_uri = 'http://auth.example.com/oauth/callback';

SET @init_admin_login = COALESCE(NULLIF(LOWER(TRIM(@init_admin_login)), ''), 'admin');
SET @init_admin_display_name = COALESCE(NULLIF(TRIM(@init_admin_display_name), ''), '系统管理员');
-- 本地默认测试口令 Admin@123456 对应的 {argon2id-v1} 哈希；若显式传入非法格式（非 {argon2id-v1}$argon2id$...）将在下方显式报错中止。
SET @init_admin_password_hash = COALESCE(
    NULLIF(TRIM(@init_admin_password_hash), ''),
    '{argon2id-v1}$argon2id$v=19$m=65536,t=3,p=1$9lls7iLG0zMFlgRlVg+WCg$IFwK7MGVvCqcUM6ZCAQAmVcpSTo8lXYtUEn/EZGflYw'
);
SET @init_center_client_id = COALESCE(NULLIF(TRIM(@init_center_client_id), ''), 'center-web');
SET @init_center_redirect_uri = COALESCE(NULLIF(TRIM(@init_center_redirect_uri), ''), 'http://localhost:8443/oauth/callback');
SET @now = UTC_TIMESTAMP(6);

-- 1. 初始化发号器单例（已有数据时跳过）
START TRANSACTION;
SET @seed = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
INSERT INTO id_sequence (id, singleton, last_id)
SELECT @seed, 1, @seed
WHERE NOT EXISTS (SELECT 1 FROM id_sequence)
  AND NOT EXISTS (SELECT 1 FROM ac_user)
  AND NOT EXISTS (SELECT 1 FROM ac_client_binding);
COMMIT;

-- 2. 仅在尚未预置账号与客户端时预留 6 个连续 18 位主键：
--    +0 ac_user / +1 ac_user_profile / +2 ac_user_credential / +3 oauth2_registered_client / +4 ac_client_binding / +5 ac_audit_event
--    若传入非法密码哈希格式，或发生时钟回拨/当秒号段耗尽，@target_last 为 NULL，通过 NOT NULL 约束显式报错中止（绝不静默跳过）。
START TRANSACTION;
SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton = 1 FOR UPDATE;
SET @fresh = (SELECT COUNT(*) = 0 FROM ac_user)
  AND NOT EXISTS (SELECT 1 FROM ac_user_profile)
  AND NOT EXISTS (SELECT 1 FROM ac_user_credential)
  AND NOT EXISTS (SELECT 1 FROM oauth2_registered_client)
  AND NOT EXISTS (SELECT 1 FROM ac_client_binding);
SET @complete = @last IS NOT NULL
  AND EXISTS (SELECT 1 FROM ac_user u
              JOIN ac_user_profile p USING (user_id)
              JOIN ac_user_credential c USING (user_id)
              WHERE u.is_admin = 1 AND u.status = 'ACTIVE' AND c.credential_type = 'PASSWORD')
  AND EXISTS (SELECT 1 FROM ac_client_binding b
              JOIN oauth2_registered_client r USING (registered_client_id)
              WHERE b.client_purpose = 'CENTER_SPA' AND b.status = 'ENABLED');
-- 部分初始化的库不自动补写，触发约束错误，避免覆盖运行期数据。
INSERT INTO id_sequence (id, singleton, last_id)
SELECT NULL, 1, NULL WHERE NOT @fresh AND NOT @complete;
SET @valid_hash = (@init_admin_password_hash LIKE '{argon2id-v1}$argon2id$%');
SET @base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
SET @first = IF(@base > @last, @base, IF(@last + 6 <= @base + 9999, @last + 1, NULL));
SET @target_last = IF(@valid_hash AND @first IS NOT NULL, @first + 5, NULL);
UPDATE id_sequence
SET last_id = @target_last
WHERE singleton = 1 AND last_id = @last AND @fresh;
-- 持锁核对发号器实际末号，客户端插入其他查询也不会改变判断。
SET @reserved = @fresh AND @target_last IS NOT NULL
    AND EXISTS (SELECT 1 FROM id_sequence WHERE singleton = 1 AND last_id = @target_last);
COMMIT;

-- 3. 原子写入预置中心管理员（ACTIVE）与中心自身 SPA（CENTER_SPA）
START TRANSACTION;

INSERT INTO ac_user (id, user_id, login_normalized, status, is_admin, row_version, security_version, created_at, updated_at)
SELECT @first, CAST(@first AS CHAR), @init_admin_login, 'ACTIVE', 1, 1, 1, @now, @now
WHERE @reserved = 1;

INSERT INTO ac_user_profile (id, user_id, display_name, avatar_url, email, phone, created_at, updated_at)
SELECT @first + 1, CAST(@first AS CHAR), @init_admin_display_name, NULL, NULL, NULL, @now, @now
WHERE @reserved = 1;

INSERT INTO ac_user_credential (id, user_id, credential_type, password_hash, changed_at)
SELECT @first + 2, CAST(@first AS CHAR), 'PASSWORD', @init_admin_password_hash, @now
WHERE @reserved = 1;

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
    '{"@class":"java.util.Collections$UnmodifiableMap","settings.token.reuse-refresh-tokens":false,"settings.token.x509-certificate-bound-access-tokens":false,"settings.token.id-token-signature-algorithm":["org.springframework.security.oauth2.jose.jws.SignatureAlgorithm","RS256"],"settings.token.access-token-time-to-live":["java.time.Duration",600.000000000],"settings.token.access-token-format":{"@class":"org.springframework.security.oauth2.server.authorization.settings.OAuth2TokenFormat","value":"self-contained"},"settings.token.refresh-token-time-to-live":["java.time.Duration",28800.000000000],"settings.token.authorization-code-time-to-live":["java.time.Duration",600.000000000],"settings.token.device-code-time-to-live":["java.time.Duration",300.000000000]}'
WHERE @reserved = 1;

INSERT INTO ac_client_binding (
    id, registered_client_id, system_id, client_purpose, status, directory_enabled,
    row_version, security_version, created_at, updated_at
)
SELECT @first + 4, CAST(@first + 3 AS CHAR), NULL, 'CENTER_SPA', 'ENABLED', 0, 1, 1, @now, @now
WHERE @reserved = 1;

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
    'init-v2.sql',
    'ADMIN_PREPROVISION',
    'USER',
    CAST(@first AS CHAR),
    'SUCCESS',
    CAST(@first + 5 AS CHAR),
    JSON_OBJECT('username', @init_admin_login, 'centerClientId', @init_center_client_id, 'mode', 'DATABASE_SEED')
WHERE @reserved = 1;

COMMIT;
