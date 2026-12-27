# 认证中心数据模型

[认证中心说明](README.md) · [单体应用结构](APP_STRUCTURE.md) · [架构流程](DESIGN.md) · [接口契约](contracts.md)

> 全部 **15 张表**统一使用独立的 `id BIGINT UNSIGNED` 单列主键，下文省略此公共列。业务键与引用字段沿用字符串，原联合键保留唯一约束。见[全量 DDL](backend/schema.sql)、[初始化 SQL](backend/init.sql)和[数据库改造设计](DATABASE_REDESIGN.md)。

`id_sequence` 的唯一单例维护同库已提交末号，所有实例按[统一规范](../../DATABASE_STANDARD.md)分配 18 位主键。数据库零物理外键、禁用 Flyway，业务事务按固定锁序校验逻辑引用，清理前重查反向索引。

本文定义认证中心单体应用的逻辑数据模型。MySQL 8 为权威数据源；Spring Authorization Server（SAS）的注册客户端与授权记录由项目持久化适配器维护，`ac_*` 表保存账号、准入、SSO 会话关联、令牌指纹与审计状态。所有时间统一按 UTC 保存，行更新时间使用微秒精度（`DATETIME(6)`）。

## 数据边界

| 数据 | 权威位置 | 说明 |
| --- | --- | --- |
| 账号、资料、密码凭据 | `ac_user`、`ac_user_profile`、`ac_user_credential` | `user_id` 同时作为稳定 OIDC `sub`；三表始终一对一（停用保留凭据） |
| 用户对系统的准入 | `ac_user_system_access` | 撤销保留记录并递增版本，不物理删除 |
| 系统和 OAuth 客户端业务归属 | `ac_system`、`ac_client_binding` | 客户端协议参数由 SAS `RegisteredClientRepository` 本地适配器持久化 |
| 授权码、PKCE、授权范围、OIDC 与 SAS 上下文 | `oauth2_authorization` | 使用项目实现的 `OAuth2AuthorizationService` 持久化适配，不存明文令牌 |
| JWT 访问令牌内省与刷新令牌轮换 | `ac_token_fingerprint` | 按完整令牌的 SHA-256 指纹定位授权链和状态，普通业务请求不查此表 |
| 中心登录会话与授权关联 | `ac_sso_session`、`ac_authorization_binding` | Spring Session 登录上下文放 Redis；MySQL 记录可撤销的逻辑关联 |
| 事件审计与紧急补记 | `ac_audit_event`、`ac_audit_retry` | 记录脱敏操作结果与追踪号，不记录密码、密钥、code 或 token |

本版已彻底移除 `ac_activation_code`（一次性激活/重置码表）与 `ac_admin_guard`（旧多阶段引导/恢复保护表）。首位中心管理员与中心 SPA 客户端通过 `init.sql` 或外部受控初始化脚本直接预置为可用态，最后一位有效中心管理员保护由服务层在 `ac_user` 管理员索引上加锁校验。

## MySQL 8 数据字典

采用 InnoDB。下表中 `?` 表示允许 NULL 且默认 NULL，其余字段非空。`UQ` 为唯一键；`ID` 为 `VARCHAR(64)`，`SAS_ID` 为 `VARCHAR(100)`，`FP` 为 `BINARY(32)`，`T` 为 UTC `DATETIME(6)`，`V` 为 `INT UNSIGNED DEFAULT 1`，`B` 为仅允许 0 或 1 的 `TINYINT UNSIGNED`。时间对展开为 `created_at T, updated_at T`。ID、指纹、规范化登录名和系统标识精确匹配（`utf8mb4_0900_bin`），对外所有 ID 一律按字符串传输。

### 用户中心

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_user` | `user_id ID UQ, login_normalized VARCHAR(64) UQ, status VARCHAR(16) DEFAULT 'ACTIVE', is_admin B DEFAULT 0, row_version V, security_version V`，时间对 | `status` 仅允许 `ACTIVE` / `DISABLED`；`login_normalized = LOWER(TRIM(login_normalized))`。索引 `ix_user_status (status, user_id)`、`ix_user_admin (is_admin, status, user_id)` |
| `ac_user_profile` | `user_id ID UQ, display_name VARCHAR(100), avatar_url VARCHAR(512)?, email VARCHAR(254)?, phone VARCHAR(32)?`，时间对 | 与 `ac_user` 一对一，建号同事务创建。头像仅接受获准 HTTPS 来源；联系方式仅作未验证展示资料，不用于登录、目录或 OIDC 声明 |
| `ac_user_credential` | `user_id ID UQ, credential_type VARCHAR(16) DEFAULT 'PASSWORD', password_hash VARCHAR(255), changed_at T` | 与 `ac_user` 一对一，建号同事务写入 Argon2id 哈希。**停用账号保留此行**；本人改密或管理员改密原地更新 `password_hash` 与 `changed_at`，审计不记录明文或哈希 |

- 登录名创建后不可改，创建时 `row_version` 与 `security_version` 均为 1。
- 资料编辑仅递增 `row_version`，不改变 `security_version` 或在线会话。
- 本人改密、管理员改密、停用、恢复与管理员资格变更同时递增 `row_version` 与 `security_version`。对外 `User.version` 返回 `row_version`，不暴露 `security_version`。

### 系统、注册与准入

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_system` | `system_id ID UQ, system_key VARCHAR(64) UQ, name VARCHAR(100), entry_url VARCHAR(512), status VARCHAR(8) DEFAULT 'DISABLED', row_version V, security_version V`，时间对 | `system_key` 不可改，禁止 `auth-center`。状态 `ENABLED` / `DISABLED`。入口为审核过的 HTTPS 地址 |
| `ac_client_binding` | `registered_client_id SAS_ID UQ, system_id ID?, client_purpose VARCHAR(16), status VARCHAR(8) DEFAULT 'DISABLED', directory_enabled B DEFAULT 0, row_version V, security_version V`，时间对 | 逻辑引用 `oauth2_registered_client.registered_client_id`。生成列 `spa_system_id` 约束每个业务系统至多 1 个 `SYSTEM_SPA`。仅 `CENTER_SPA` 的 `system_id` 为空，仅 `RESOURCE_SERVER` 可开启 `directory_enabled`。索引 `(system_id, client_purpose, status)` |
| `ac_user_system_access` | `user_id ID, system_id ID, granted B DEFAULT 0, row_version V, changed_by ID, changed_at T` | `UQ(user_id, system_id)`，索引 `ix_access_directory (system_id, granted, user_id)`、`ix_ac_user_system_access_changed_by (changed_by)`。无记录表示未授予且版本为 0，首次授予插入版本 1，撤销保留行并递增版本 |

`oauth2_registered_client` 保持与 SAS 1.5.8 兼容的结构，扩展外部 `client_id` 唯一键和回调长度：

| 字段 | 类型与约束 |
| --- | --- |
| `registered_client_id`, `client_id`, `client_name` | `SAS_ID UQ`、`VARCHAR(100) UQ`、`VARCHAR(200)`。API 路径参数用内部 `registered_client_id`，协议端点用外部 `client_id` |
| `client_id_issued_at`, `client_secret`, `client_secret_expires_at` | `T`、`VARCHAR(200)?`（仅存编码哈希）、`T?` |
| `client_authentication_methods`, `authorization_grant_types`, `scopes` | 各 `VARCHAR(1000)`。公共 SPA 为 `none` + `authorization_code,refresh_token`；资源服务器为 `client_secret_basic` + 专用标记 `urn:auth-center:resource-only`，令牌端点拒绝其所有 grant |
| `redirect_uris`, `post_logout_redirect_uris` | `TEXT?`、`VARCHAR(1000)?`。最多 10 个精确 HTTPS 回调，单个最长 512 字符 |
| `client_settings`, `token_settings` | 各 `VARCHAR(2000)`，由服务端固定策略生成 |

### 会话、授权与审计

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_sso_session` | `sso_session_id ID UQ, session_id_fingerprint FP UQ, user_id ID, user_security_version V, device_label VARCHAR(100), created_at T, last_seen_at T, expires_at T, revoked_at T?, row_version V` | 逻辑 ID 与浏览器 Cookie 分离。索引 `(user_id, revoked_at, expires_at)`、`(expires_at)` |
| `ac_session_cleanup` | `sso_session_id ID UQ, attempts INT UNSIGNED DEFAULT 0, next_retry_at T, created_at T` | 索引 `(next_retry_at)`，同一会话至多一条待办 |
| `oauth2_authorization` | `authorization_id SAS_ID UQ, registered_client_id SAS_ID, principal_name ID, grant_type VARCHAR(32), authorized_scopes JSON, attributes JSON, code_fingerprint FP? UQ, code_issued_at T?, code_expires_at T?, code_consumed_at T?, id_token_claims JSON?`，时间对 | 项目定制 SAS 授权存储，仅存授权码指纹与必要 OIDC 上下文，禁存明文令牌。索引 `(code_expires_at)`、`(registered_client_id)`、`(principal_name)` |
| `ac_authorization_binding` | `authorization_id SAS_ID UQ, sso_session_id ID, registered_client_id SAS_ID, user_id ID, system_id ID?, user_security_version V, client_security_version V, system_security_version INT UNSIGNED?, access_version INT UNSIGNED?, created_at T, expires_at T, revoked_at T?, row_version V` | 记录授权建立时的安全版本与准入版本快照；业务 SPA 必填 `system_id`、`system_security_version` 与 `access_version`，`CENTER_SPA` 三列为空。索引 `(sso_session_id, registered_client_id, revoked_at)`、`(user_id, system_id, revoked_at)`、`(expires_at)`、`(registered_client_id)` |
| `ac_token_fingerprint` | `token_fingerprint FP UQ, authorization_id SAS_ID, token_type VARCHAR(8), generation INT UNSIGNED DEFAULT 0, state VARCHAR(8) DEFAULT 'ACTIVE', signing_kid VARCHAR(128)?, issued_at T, expires_at T, consumed_at T?, revoked_at T?` | `ACCESS` 必填 `signing_kid` 且代数为 0、状态非 `USED`；`REFRESH` 无签名键且代数从 1 递增。索引 `(authorization_id, token_type, generation)`、`(signing_kid, expires_at)`、`(expires_at)` |
| `ac_audit_event` | `event_id ID UQ, occurred_at T, actor_user_id ID?, actor_type VARCHAR(16), actor_ref VARCHAR(100)?, action VARCHAR(64), target_type VARCHAR(32), target_id VARCHAR(100)?, result VARCHAR(8), trace_id ID, safe_details JSON?` | `actor_type` 为 `USER/CLIENT/OPERATOR/SYSTEM/ANONYMOUS`，`result` 为 `SUCCESS/DENIED/FAILURE`。索引 `(occurred_at, event_id)`、`(target_type, target_id, occurred_at)`、`(actor_user_id, occurred_at)` |
| `ac_audit_retry` | 结构与 `ac_audit_event` 相同（`LIKE ac_audit_event`） | 保存紧急撤销待补记事件，豁免常规过期清理 |

### 实体关系图（逻辑引用，无物理外键）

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

## 模块数据所有权与事务锁序

- 每组表由单一模块独占写入：`user`（`ac_user`、`ac_user_profile`、`ac_user_credential`）、`access`（`ac_system`、`ac_user_system_access`）、`client`（`ac_client_binding`、`oauth2_registered_client`）、`session`（`ac_sso_session`、`ac_session_cleanup`）、`protocol`（`oauth2_authorization`、`ac_authorization_binding`、`ac_token_fingerprint`）、`audit`（`ac_audit_event`、`ac_audit_retry`）。
- 跨模块写入与撤销遵守固定锁序：**用户 → 系统 → 客户端 → 准入 → 会话 → 授权 → 令牌**，同类行按业务唯一键升序加锁，锁后重读状态与版本。
- 管理员资格变更锁定全部 `is_admin = 1` 的用户行（经 `ix_user_admin`）及目标用户行，确保事务提交后仍至少存在 1 位 `ACTIVE` 管理员。

## JWT 内省、刷新轮换与撤销事务

1. **换码**：按授权码指纹锁定记录，复核有效期、单次消费、客户端、回调、PKCE `S256` 与实时准入；同事务消费授权码并插入访问/刷新令牌指纹后返回令牌对。
2. **刷新轮换**：按刷新令牌指纹定位授权并按固定锁序复核客户端、用户状态（`ACTIVE`）、会话、安全版本、系统状态与准入。新令牌到期时间不得晚于授权链 `expires_at`。将旧刷新令牌从 `ACTIVE` 条件更新为 `USED`，插入下一代指纹并更新 SAS 授权后提交；旧访问令牌指纹保留至自然过期以便内省精确追踪。
3. **重用撤销**：收到状态已为 `USED` 的刷新令牌时，立即撤销整条 `ac_authorization_binding` 并将该授权下全部 `ACTIVE` 令牌指纹标为 `REVOKED`，提交撤销与审计（失败走 `ac_audit_retry`）后再返回 `invalid_grant`。
4. **敏感内省**：认证 `RESOURCE_SERVER` 客户端并校验 JWT 签名与声明后，按完整 JWT 原值的 SHA-256 指纹查询 `ac_token_fingerprint`（`ACCESS` / `ACTIVE` / 未过期），逐项核对调用方系统归属、授权绑定、会话、用户状态及全部安全/准入版本快照。
5. **状态与凭据变更撤销**：本人改密、管理员改密、停用账号、系统/SPA 停用、撤销准入、退出设备或全局退出，在同一 MySQL 事务内完成业务更新、会话/授权撤销、令牌标 `REVOKED` 及清理任务入队。

## Redis 与数据清理

| 命名空间 | 内容 | 规则 |
| --- | --- | --- |
| `<环境>:auth-center:session` | Spring Session 的认证中心 SSO 上下文及逻辑会话索引 | 仅保存中心登录态；TTL 不超过 `ac_sso_session.expires_at` |
| `<环境>:auth-center:flow` | `flowId` 对应的待授权请求 | 绑定发起浏览器，最多 5 分钟，单次消费，禁存 verifier |
| `<环境>:auth-center:limit` | 登录、本人改密、管理员改密与刷新限流计数 | 固定窗口原子计数，不存明文凭据 |

- **双存储一致性**：登录时 MySQL 写入逻辑会话与 Redis 创建上下文均成功才放行；后续 SSO 复用、换码、刷新、内省与中心 API 检查均以 MySQL 为权威并核对 Redis 索引存在（明确缺失关闭逻辑会话，Redis 故障返回 503 且不误撤销）。
- **定时分批回收**：每日 `02:15 UTC` 分批（每批最多 500 条）清理：访问令牌与授权码指纹（过期 24h 后）→ 刷新令牌指纹（整链截止 24h 后）→ 已结束授权绑定与 SAS 授权（整链截止 30d 且无残留指纹）→ 已结束会话（截止 30d 且无待办清理与关联授权）→ 审计事件（180d 后）。
