# 认证中心数据模型

[认证中心首页](README.md) · [架构与流程](architecture.md) · [接入契约](contracts.md) · [表结构 SQL](backend/schema-v3.sql) · [初始化 SQL](backend/init-v3.sql)

认证中心共 **15 张表**（14 张业务/协议表 + `id_sequence`），全部采用单列 18 位 `id BIGINT UNSIGNED` 主键（下文省略该公共列），零物理外键、禁用 Flyway，所有时间统一 UTC `DATETIME(6)`。业务键、指纹与标识精确匹配（`utf8mb4_0900_bin`），对外 ID 全程按字符串传输。

## 1. MySQL 8 数据字典

下表约定：`?` 表示可 NULL，其余非空；`UQ` 为唯一键；`ID`=`VARCHAR(64)`、`SAS_ID`=`VARCHAR(100)`、`FP`=`BINARY(32)`、`T`=`DATETIME(6)`、`V`=`INT UNSIGNED DEFAULT 1`、`B`=`TINYINT UNSIGNED (0/1)`；时间对=`created_at T, updated_at T`。

### 用户中心

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_user` | `user_id ID UQ, login_normalized VARCHAR(64) UQ, status VARCHAR(16) DEFAULT 'ACTIVE', is_admin B DEFAULT 0, row_version V, security_version V`，时间对 | `status` 仅 `ACTIVE`/`DISABLED`；登录名创建后不可改。索引 `(status, user_id)`、`(is_admin, status, user_id)` |
| `ac_user_profile` | `user_id ID UQ, display_name VARCHAR(100), avatar_url VARCHAR(512)?, email VARCHAR(254)?, phone VARCHAR(32)?`，时间对 | 与 `ac_user` 1:1，建号同事务创建；联系方式仅展示，不用于登录或 OIDC 声明 |
| `ac_user_credential` | `user_id ID UQ, credential_type VARCHAR(16) DEFAULT 'PASSWORD', password_hash VARCHAR(255), changed_at T` | 与 `ac_user` 1:1，存 Argon2id 哈希；**停用保留此行**，改密原地更新 |

> 资料编辑仅递增 `row_version`；改密、启停与管理员资格变更同时递增 `row_version` 与 `security_version`。对外 `User.version` 仅返回 `row_version`。

### 系统、客户端与准入

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_system` | `system_id ID UQ, system_key VARCHAR(64) UQ, name VARCHAR(100), entry_url VARCHAR(512), status VARCHAR(8) DEFAULT 'DISABLED', first_enabled_at T?, row_version V, security_version V`，时间对 | `system_key` 不可改、禁 `auth-center`；状态 `ENABLED`/`DISABLED`。首次启用与分配首位管理员原子提交，停用不清空首次时间 |
| `ac_client_binding` | `registered_client_id SAS_ID UQ, system_id ID?, client_purpose VARCHAR(16), status VARCHAR(8) DEFAULT 'DISABLED', directory_enabled B DEFAULT 0, row_version V, security_version V`，时间对 | 逻辑引用 `oauth2_registered_client`；生成列 `spa_system_id` 限制每系统至多 1 个 `SYSTEM_SPA`；仅 `CENTER_SPA` 的 `system_id` 为空；仅 `RESOURCE_SERVER` 可开 `directory_enabled` |
| `ac_user_system_access` | `user_id ID, system_id ID, granted B, role_code VARCHAR(16)?, row_version INT UNSIGNED DEFAULT 0, local_blocked B DEFAULT 0, member_version BIGINT UNSIGNED DEFAULT 0, changed_by ID, changed_at T` | 唯一键 `(user_id, system_id)`；索引 `ix_system_admin (system_id, role_code, local_blocked, user_id)`。授权必须指定 `DEFAULT` 或 `ADMIN`，撤销清空角色并递增版本。仅记录本地状态时准入版本从 0 开始。撤销和重授均保留本地停用标记及独立的状态版本 |
| `oauth2_registered_client` | `registered_client_id SAS_ID UQ, client_id VARCHAR(100) UQ, client_name VARCHAR(200), client_id_issued_at T, client_secret VARCHAR(200)?, client_secret_expires_at T?, client_authentication_methods/authorization_grant_types/scopes VARCHAR(1000), redirect_uris TEXT?, post_logout_redirect_uris VARCHAR(1000)?, client_settings/token_settings VARCHAR(2000)` | 兼容 SAS 1.5.8；公共 SPA 用 `none` + `authorization_code,refresh_token`，资源服务器用 `client_secret_basic` + `urn:auth-center:resource-only`；回调最多 10 条、单条 ≤ 512 字符 |

### 会话、授权、审计与发号

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_sso_session` | `sso_session_id ID UQ, session_id_fingerprint FP UQ, user_id ID, user_security_version V, device_label VARCHAR(100), created_at T, last_seen_at T, expires_at T, revoked_at T?, row_version V` | 逻辑 ID 与 Cookie 分离；索引 `(user_id, revoked_at, expires_at)`、`(expires_at)` |
| `ac_session_cleanup` | `sso_session_id ID UQ, attempts INT UNSIGNED DEFAULT 0, next_retry_at T, created_at T` | 索引 `(next_retry_at)`，每会话至多 1 条清理待办 |
| `oauth2_authorization` | `authorization_id SAS_ID UQ, registered_client_id SAS_ID, principal_name ID, grant_type VARCHAR(32), authorized_scopes/attributes JSON, code_fingerprint FP? UQ, code_issued_at/expires_at/consumed_at T?, id_token_claims JSON?`，时间对 | 仅存授权码指纹与必要 OIDC 上下文，禁存明文令牌；索引 `(code_expires_at)`、`(registered_client_id)`、`(principal_name)` |
| `ac_authorization_binding` | `authorization_id SAS_ID UQ, sso_session_id ID, registered_client_id SAS_ID, user_id ID, system_id ID?, user_security_version V, client_security_version V, system_security_version INT UNSIGNED?, access_version INT UNSIGNED?, created_at T, expires_at T, revoked_at T?, row_version V` | 业务 SPA 必填系统与准入版本快照，`CENTER_SPA` 三列为空；索引 `(sso_session_id, registered_client_id, revoked_at)`、`(user_id, system_id, revoked_at)`、`(expires_at)`、`(registered_client_id)` |
| `ac_token_fingerprint` | `token_fingerprint FP UQ, authorization_id SAS_ID, token_type VARCHAR(8), generation INT UNSIGNED DEFAULT 0, state VARCHAR(8) DEFAULT 'ACTIVE', signing_kid VARCHAR(128)?, issued_at T, expires_at T, consumed_at T?, revoked_at T?` | `ACCESS` 必填 `signing_kid` 且代数为 0、`state!=USED`；`REFRESH` 代数从 1 递增；索引 `(authorization_id, token_type, generation)`、`(signing_kid, expires_at)`、`(expires_at)` |
| `ac_audit_event` / `ac_audit_retry` | `event_id ID UQ, occurred_at T, actor_user_id ID?, actor_type VARCHAR(16), actor_ref VARCHAR(100)?, action VARCHAR(64), target_type VARCHAR(32), target_id VARCHAR(100)?, result VARCHAR(8), trace_id ID, safe_details JSON?` | `ac_audit_retry` 与主表同结构，豁免常规清理；索引 `(occurred_at, event_id)`、`(target_type, target_id, occurred_at)`、`(actor_user_id, occurred_at)` |
| `id_sequence` | `singleton TINYINT UQ CHECK(singleton=1), last_id BIGINT UNSIGNED` | 单例发号表，由 `config/id/` 独立 3 连接池独占更新 |

## 2. 逻辑关系图（无物理外键）

```mermaid
erDiagram
  AC_USER ||--|| AC_USER_PROFILE : has
  AC_USER ||--|| AC_USER_CREDENTIAL : authenticates
  AC_USER ||--o{ AC_USER_SYSTEM_ACCESS : has
  AC_SYSTEM ||--o{ AC_USER_SYSTEM_ACCESS : grants
  AC_SYSTEM |o--o{ AC_CLIENT_BINDING : owns
  OAUTH2_REGISTERED_CLIENT ||--|| AC_CLIENT_BINDING : binds
  OAUTH2_REGISTERED_CLIENT ||--o{ OAUTH2_AUTHORIZATION : grants
  OAUTH2_AUTHORIZATION ||--|| AC_AUTHORIZATION_BINDING : extends
  AC_SSO_SESSION ||--o| AC_SESSION_CLEANUP : queues
  AC_USER ||--o{ AC_SSO_SESSION : signs_in
  AC_SSO_SESSION ||--o{ AC_AUTHORIZATION_BINDING : groups
  AC_USER ||--o{ AC_AUTHORIZATION_BINDING : authorizes
  AC_CLIENT_BINDING ||--o{ AC_AUTHORIZATION_BINDING : issues
  AC_AUTHORIZATION_BINDING ||--o{ AC_TOKEN_FINGERPRINT : tracks
```

## 3. 事务锁序与核心流转

- **跨模块固定锁序**：**用户 → 系统 → 客户端 → 准入 → 会话 → 授权 → 令牌**（同类按业务唯一键升序），锁后重读状态与版本；管理员资格变更锁定全部 `is_admin = 1` 行确保至少留 1 位 `ACTIVE` 管理员。
- **换码**：锁授权码指纹 → 核有效期/单次消费/客户端/回调/PKCE/准入 → 同事务消费码并写入访问/刷新令牌指纹。
- **刷新轮换与重用撤销**：按刷新指纹锁授权并核全量安全/准入版本；新令牌到期不超授权链 `expires_at`；旧刷新指纹条件更新 `ACTIVE → USED` 并写下一代指纹。若收到已为 `USED` 的刷新令牌，立即撤销整条 `ac_authorization_binding` 与全部 `ACTIVE` 指纹，提交撤销与审计（失败走 `ac_audit_retry`）后再返 `invalid_grant`。
- 每次内省均验证本站 `RESOURCE_SERVER` 凭据、完整 JWT 指纹、系统归属、绑定、会话、用户状态和版本。有效响应附带实时角色与准入版本。
- 授权变更先锁用户、系统及关系，涉及多个系统按系统 ID 排序。减少 ADMIN 时在系统锁内复核仍有活动、显式 ADMIN 且未被本地排除的账号。未建档者可首登，计入可用人数。任一系统无法满足即整体回滚。中心管理员资格独立维护。

## 4. Redis 命名空间与定时回收

| 命名空间 | 用途 | 规则 |
| --- | --- | --- |
| `<环境>:auth-center:session` | Spring Session SSO 上下文与逻辑会话索引 | 空闲 8h 且不超 `ac_sso_session.expires_at` |
| `<环境>:auth-center:flow` | `flowId` 对应待授权请求 | 绑定浏览器、最长 5 分钟、单次消费、禁存 verifier |
| `<环境>:auth-center:limit` | 登录、改密、刷新限流计数 | 固定窗口原子计数，不存明文凭据 |

每日 `02:15 UTC` 分批（每批最多 500 条）按依赖顺序清理：访问令牌与授权码指纹（过期 24h 后）→ 刷新令牌指纹（整链截止 24h 后）→ 已结束授权绑定与 SAS 授权（整链截止 30d 且无残留指纹）→ 已结束会话（截止 30d 且无待办与关联授权）→ 审计事件（180d 后）；`ac_audit_retry` 豁免。
