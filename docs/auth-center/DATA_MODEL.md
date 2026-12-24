# 认证中心数据模型

[认证中心说明](README.md) · [单体应用结构](APP_STRUCTURE.md) · [架构流程](DESIGN.md) · [接口契约](contracts.md)

本文定义认证中心单体应用的逻辑数据模型。数据库以 MySQL 8 为权威数据源；Spring Authorization Server（SAS）的注册客户端和授权记录由 SAS 持久化实现维护。`ac_*` 表保存账号、系统准入、SSO 会话关联、令牌指纹和审计等业务状态。所有时间按 UTC 保存，行更新时间使用微秒精度。

认证中心是一个 Spring Boot 应用。浏览器中的 Vue SPA 是 OAuth 公共客户端，使用授权码 + PKCE 获取 access token 和 refresh token；业务 API 本地验证 JWT access token，敏感操作再请求中心内省。SAS 公共客户端 refresh token 扩展的持久化必须支持轮换、客户端绑定和重用检测。

## 数据边界

| 数据 | 权威位置 | 说明 |
| --- | --- | --- |
| 账号、资料、凭据、激活与重置 | `ac_user`、`ac_user_profile`、`ac_user_credential`、`ac_activation_code` | `user_id` 同时作为稳定 OIDC `sub` |
| 用户对系统的准入 | `ac_user_system_access` | 撤销保留记录并递增版本，不物理删除 |
| 系统和 OAuth 客户端业务归属 | `ac_system`、`ac_client_binding` | 客户端协议参数由 SAS `RegisteredClientRepository` 持久化 |
| 授权码、PKCE、授权范围、OIDC 与 SAS 授权元数据 | SAS `oauth2_authorization` | 使用项目实现的 `OAuth2AuthorizationService` 持久化适配 |
| JWT 访问令牌的内省与刷新令牌的轮换 | `ac_token_fingerprint` | 按完整令牌的 SHA-256 指纹定位授权链和状态，普通业务请求不查询此表 |
| 中心登录会话与授权关联 | `ac_sso_session`、`ac_authorization_binding` | Spring Session 的登录上下文放 Redis；MySQL 记录可撤销的逻辑关联 |
| 事件审计 | `ac_audit_event` | 记录操作结果和关联标识，不记录密码、code 或 token |

SAS `oauth2_registered_client` 保存 `RegisteredClient` 的授权类型、客户端认证方式、回调 URI、scope、PKCE 要求和 token settings。公共 SPA 客户端认证方式为 `none` 且没有 secret；服务端资源服务器 introspection 客户端使用独立的 confidential client ID，secret 只以编码哈希保存在 SAS 注册记录中。通过 `ac_client_binding.registered_client_id` 关联到业务系统和客户端用途。

项目实现的 SAS 持久化适配不得把授权码、access token 或 refresh token 明文写入数据库。授权码和 refresh token 使用高熵随机值，access token 使用签名 JWT。指纹对收到的原始值计算，JWT 使用完整紧凑序列化字符串，不重新编码。SAS `OAuth2AuthorizationService` 按请求 token 计算指纹并恢复必要的授权上下文。授权上下文按下文的项目适配结构保存。该适配需要单独覆盖发行、内省、轮换、重用、撤销和服务重启后的恢复。

## MySQL 8 数据字典

采用 InnoDB。下表中 `?` 表示允许 NULL 且默认 NULL，其他字段非空，未指定默认值时由应用显式填写。`PK` 为主键，`UQ` 为唯一键。`ID` 为 `VARCHAR(64)`，`SAS_ID` 为 `VARCHAR(100)`，`FP` 为 `BINARY(32)`，`T` 为 UTC `DATETIME(6)`，`V` 为 `INT UNSIGNED DEFAULT 1`，`B` 为仅允许 0 或 1 的 `TINYINT UNSIGNED`。时间对展开为 `created_at T, updated_at T`。ID、指纹、规范化登录名和系统标识精确匹配，协议 ID 区分大小写，展示文本使用 utf8mb4。所有 ID 对外按字符串传输。

### 用户中心

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_user` | `user_id ID PK, login_normalized VARCHAR(64) UQ, status VARCHAR(16) DEFAULT 'PENDING', pending_purpose VARCHAR(8)?, is_admin B DEFAULT 0, row_version V, security_version V`，时间对 | `PENDING` 必填 `ACTIVATE` 或 `RESET`，`ACTIVE`、`DISABLED` 的待办为空。索引 `(status,user_id)` |
| `ac_user_profile` | `user_id ID PK, display_name VARCHAR(100), avatar_url VARCHAR(512)?, email VARCHAR(254)?, phone VARCHAR(32)?`，时间对 | 与账号一对一，同事务创建。头像仅接受获准 HTTPS 来源。联系方式仅作未验证资料，不用于登录、找回、目录或 OIDC 声明 |
| `ac_user_credential` | `user_id ID PK, credential_type VARCHAR(16) DEFAULT 'PASSWORD', password_hash VARCHAR(255), changed_at T` | 首期仅密码，只有 `ACTIVE` 用户持有一行。密码重置发起和停用删除当前凭据，审计不保留哈希 |
| `ac_activation_code` | `activation_id ID PK, user_id ID, purpose VARCHAR(8), code_fingerprint FP UQ, state VARCHAR(16) DEFAULT 'ISSUED', expires_at T, consumed_at T?, invalidated_at T?, issued_by ID?, created_at T, active_slot TINYINT`（可空生成列） | `UQ(user_id,active_slot)`，索引 `(state,expires_at)`。运维发码允许 `issued_by` 为空，运维身份记入审计 |

资料、凭据和一次性码的 `user_id` 均关联 `ac_user.user_id`。登录名创建后不可改。账号创建时两个版本为 1。本人和管理员的资料写入共用 `ac_user.row_version`，每次成功编辑、发码、激活、改密、启停或变更管理员资格递增一次。发起重置并发码算一次。首次激活、完成重置、改密、发起重置、启停和管理员资格变更同时递增 `security_version`。单纯补发和资料更新不改变安全版本。读取 `User.version` 返回最新行版本，不暴露安全版本。

### 系统、注册与准入

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_system` | `system_id ID PK, system_key VARCHAR(64) UQ, name VARCHAR(100), entry_url VARCHAR(512), status VARCHAR(8) DEFAULT 'DISABLED', row_version V, security_version V`，时间对 | `system_key` 不可改，保留 `auth-center`。状态 `ENABLED/DISABLED`。入口为审核过的 HTTPS 地址 |
| `ac_client_binding` | `registered_client_id SAS_ID PK, system_id ID?, client_purpose VARCHAR(16), status VARCHAR(8) DEFAULT 'DISABLED', directory_enabled B DEFAULT 0, row_version V, security_version V`，时间对 | 主键引用 SAS 注册表 `id`。索引 `(system_id,client_purpose,status)`。仅 `CENTER_SPA` 的系统为空。`SYSTEM_SPA` 和 `RESOURCE_SERVER` 必须绑定系统，只有后者可开目录。状态枚举与系统相同，客户端独立启停 |
| `ac_user_system_access` | `user_id ID, system_id ID, granted B DEFAULT 0, row_version V, changed_by ID, changed_at T` | `PK(user_id,system_id)`，分别引用用户和系统，索引 `(system_id,granted,user_id)`。无记录表示未授予且版本为 0，首次授予插入版本 1，撤销保留行 |

`oauth2_registered_client` 参考 [SAS 注册表定义](https://github.com/spring-projects/spring-authorization-server/blob/1.5.8/oauth2-authorization-server/src/main/resources/org/springframework/security/oauth2/server/authorization/client/oauth2-registered-client-schema.sql)，项目在 MySQL 上增加外部客户端 ID 唯一键并扩展回调长度。所有时间映射为 UTC。注册字段如下。

| 字段 | 类型与约束 |
| --- | --- |
| `id`, `client_id`, `client_name` | `SAS_ID PK`, `VARCHAR(100) UQ`, `VARCHAR(200)`。中心生成的内部 ID 使用 `ID` 长度，API 的客户端路径参数传内部 ID，协议参数传外部 ID。名称默认取外部 ID |
| `client_id_issued_at`, `client_secret`, `client_secret_expires_at` | `T`（登记时间）、`VARCHAR(200)?`（只存编码哈希）、`T?`（首期为空，按轮换失效） |
| `client_authentication_methods`, `authorization_grant_types`, `scopes` | 各 `VARCHAR(1000)`，按 SAS 集合映射。资源服务器在 SAS 登记 `client_secret_basic`，用项目专用 `urn:auth-center:resource-only` 标明其用途，不注册相应令牌授权处理器。仅获准内省和可选目录调用，令牌端点拒绝其所有 grant |
| `redirect_uris`, `post_logout_redirect_uris` | `TEXT?`、`VARCHAR(1000)?`。最多 10 个回调，各 512 字符，禁止逗号分隔符进入单个地址。退出使用中心确认页，不登记退出回调 |
| `client_settings`, `token_settings` | 各 `VARCHAR(2000)`。固定策略由服务端生成，禁止客户端直写。序列化超长拒绝，不能截断 |

回调、scope、认证方式、grant、凭据哈希与 token settings 只存 SAS 注册库。客户端用途、所属系统和外部 ID 不可改。公共客户端无 secret，机密客户端只接受后端 Basic 认证。首期不开放机器授权。客户端配置和绑定在同一事务更新。受信任来源由登记的回调 URI 精确提取。

系统、客户端编辑与状态变化分别递增自身 `row_version`。启停系统、启停 SPA 或修改其回调和范围时递增对应安全版本并撤销相关授权。系统停用保留准入，重新启用须重新授权。资源服务器凭据轮换、配置变更与启停只更新本客户端行版本、安全版本和相应权限，立即拒绝旧凭据或旧权限，不撤销用户授权。每个系统首期仅登记一个业务 SPA，可登记多个资源服务器供轮换。业务绑定增加可空生成列 `spa_system_id ID?`，仅 `SYSTEM_SPA` 行取 `system_id`，其他为 NULL，唯一约束 `UQ(spa_system_id)`。联调前至少启用一对业务 SPA 和资源服务器。

### 会话、授权与审计

| 表 | 字段 | 约束与索引 |
| --- | --- | --- |
| `ac_sso_session` | `sso_session_id ID PK, session_id_fingerprint FP UQ, user_id ID, user_security_version V, device_label VARCHAR(100), created_at T, last_seen_at T, expires_at T, revoked_at T?, row_version V` | `user_id` 引用账号。逻辑 ID 与浏览器 Cookie 分离。索引 `(user_id,revoked_at,expires_at)`、`(expires_at)`。设备名由服务端归纳，最近活动指最近中心交互 |
| `ac_session_cleanup` | `sso_session_id ID PK, attempts INT UNSIGNED DEFAULT 0, next_retry_at T, created_at T` | 引用会话，索引 `(next_retry_at)`，同一会话只排队一次 |
| `ac_authorization_binding` | `authorization_id SAS_ID PK, sso_session_id ID, registered_client_id SAS_ID, user_id ID, system_id ID?, user_security_version V, client_security_version V, system_security_version INT UNSIGNED?, access_version INT UNSIGNED?, created_at T, expires_at T, revoked_at T?, row_version V` | 主键引用 SAS 授权 `id`。关联逻辑会话、客户端绑定和用户。业务 SPA 引用 `(user_id,system_id)` 准入，中心 SPA 的系统及两项系统相关版本为空。索引 `(sso_session_id,registered_client_id,revoked_at)`、`(user_id,system_id,revoked_at)`、`(expires_at)` |
| `ac_token_fingerprint` | `token_fingerprint FP PK, authorization_id SAS_ID, token_type VARCHAR(8), generation INT UNSIGNED DEFAULT 0, state VARCHAR(8) DEFAULT 'ACTIVE', signing_kid VARCHAR(128)?, issued_at T, expires_at T, consumed_at T?, revoked_at T?` | 引用授权绑定。`ACCESS` 必填 `signing_kid` 且代数为 0。`REFRESH` 无签名键，代数从 1 递增。`ACTIVE/USED/REVOKED` 中只有刷新令牌可为 `USED`。索引 `(authorization_id,token_type,generation)`、`(signing_kid,expires_at)`、`(expires_at)` |
| `ac_audit_event` | `event_id ID PK, occurred_at T, actor_user_id ID?, actor_type VARCHAR(16), actor_ref VARCHAR(100)?, action VARCHAR(64), target_type VARCHAR(32), target_id VARCHAR(100)?, result VARCHAR(8), trace_id ID, safe_details JSON?` | `USER/CLIENT/OPERATOR/SYSTEM/ANONYMOUS`。结果 `SUCCESS/DENIED/FAILURE`。按主体类型保留脱敏引用，无到业务对象的删除级联。索引 `(occurred_at,event_id)`、`(target_type,target_id,occurred_at)`、`(actor_user_id,occurred_at)` |

### SAS 授权持久化

`oauth2_authorization` 使用项目适配表，不直接套用默认 JDBC 明文令牌列。字段为 `id SAS_ID PK, registered_client_id SAS_ID, principal_name ID, grant_type VARCHAR(32), authorized_scopes JSON, attributes JSON, code_fingerprint FP? UQ, code_issued_at T?, code_expires_at T?, code_consumed_at T?, id_token_claims JSON?` 和时间对。按 `registered_client_id` 引用 SAS 注册记录，`principal_name` 保存稳定用户 ID。索引 `(code_expires_at)`。授权上下文只保留允许的主体标识、请求元数据、回调 URI、PKCE challenge、方法和必要 OIDC 声明，不能序列化密码、完整请求、原始令牌或 Cookie。

签发授权码时已建立授权与版本快照。换码按指纹查找并锁定，核对有效期、单次使用、客户端、精确回调、S256 和当前准入，条件消费授权码和写入令牌对同事务提交。`findByToken` 以当前提交的原值构造临时令牌对象，按对应记录还原状态、签发时间和范围。JWT 声明来自本次验签结果。`findById` 仅用于元数据流程，不尝试从指纹还原原值。历史 JWT 的内省、UserInfo 和重用检测使用按指纹查询的专用处理器，不能由 SAS 的单个当前令牌覆盖历史记录。重启后以数据库记录为准，不依赖先前进程的内存。

### 模块数据所有权

认证中心部署为一个单体，但每组表由一个业务模块独占写入：`user` 模块独占账号、资料、凭据、一次性码四表；`access` 模块拥有 `ac_system`、`ac_user_system_access`；`client` 模块拥有 `ac_client_binding` 和 SAS 注册客户端业务编排；`session` 模块拥有 `ac_sso_session` 和 `ac_session_cleanup`；`protocol` 模块拥有 SAS 授权持久化、`ac_authorization_binding`、`ac_token_fingerprint`；`audit` 模块拥有 `ac_audit_event`。其他模块不得绕过所属模块直接写表或复用其 Mapper/持久化实体。

协议登录需要的用户校验由 `user` 模块提供应用服务查询；授权流程通过 `access`、`client` 模块提供的应用服务检查准入和客户端状态。模块共享同一个数据库和进程，不表示可以共享表写入职责。用户主数据只由 `user` 模块维护，未来拆分时使用稳定 `user_id`/OIDC `sub` 和明确的服务契约衔接，不让业务系统或其他认证模块依赖用户表结构。

```mermaid
erDiagram
  AC_USER ||--|| AC_USER_PROFILE : has
  AC_USER ||--o| AC_USER_CREDENTIAL : authenticates
  AC_USER ||--o{ AC_ACTIVATION_CODE : receives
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

## 字段规则与索引

- `user_id`、`system_id`、SAS client ID 和 authorization ID 使用不可复用的字符串。业务 ID 按字符串传输；不向前端暴露数据库自增键。
- 账号名先 trim、再用 `Locale.ROOT` 规范化为小写；允许 ASCII 英文字母、数字、点、短横线和下划线，长度 3–64。`login_normalized` 唯一，显示名不承担登录唯一性。
- 密码只保存 Spring Security `PasswordEncoder` 输出。停用用户不能登录、刷新或通过内省。用户本人修改密码或管理员重置密码均递增 `security_version` 并撤销该用户全部授权。普通资料更新使用 `row_version` 乐观并发控制，不改变安全版本。
- `ac_activation_code` 的 `purpose` 为 `ACTIVATE` 或 `RESET`，`state` 为 `ISSUED`、`CONSUMED` 或 `INVALIDATED`。`active_slot` 为存储生成列：`state='ISSUED'` 时为 `1`，其他状态为 `NULL`；唯一键 `(user_id, active_slot)` 限制每个账号最多一条待用记录。签发新 code 的事务先失效旧行。code 使用 CSPRNG 生成至少 256 bit 随机值，过期由 `expires_at` 判定，消费用条件更新保证只成功一次。
- `ac_client_binding.registered_client_id` 唯一且对应 SAS 注册客户端。SPA 注册项必须配置 `clientAuthenticationMethod=none`、`authorization_code` 与 `refresh_token` grant、PKCE S256、明确的 HTTPS 回调和允许 scope。API introspection 身份不得与 SPA client ID 共用。
- `ac_user_system_access` 保留撤销后的行。更改准入时递增 `row_version`；禁用/恢复系统时递增 `ac_system.security_version`；启停客户端时递增 `ac_client_binding.security_version`。
- `ac_authorization_binding` 在授权建立时记录 `user_security_version`、`system_security_version`、`client_security_version` 和 `access_version` 快照。授权码兑换、refresh、introspection 均对照实时行检查；任一版本变化或主体状态不允许即拒绝。
- 外键限制删除，业务操作只停用或撤销，保留期满后按依赖顺序清理。`ac_authorization_binding` 的 `system_id` 仅在业务系统授权时有值；其 `access_version` 对应当前 `ac_user_system_access.row_version`。中心管理授权没有系统准入快照。
- `ac_authorization_binding.expires_at` 取关联会话的绝对截止时间，不因 refresh 延长；每个 token 自己的 `expires_at` 不得超过该截止时间。每条 SPA 授权只允许一个当前 `ACTIVE` refresh token，由事务锁和条件更新保证，历史 generation 继续保留作重用检测。
- 会话及授权撤销使用条件更新，首次撤销写入 `revoked_at` 并递增行版本，重复撤销不再递增。
- 所有 `*_at` 使用 UTC `DATETIME(6)`。高并发写入使用条件更新或行锁；用户与授权变更中的读改写放同一事务，不依赖 Redis 里的状态快照作最终授权判断。

## JWT 内省与授权状态

- 签发时按已登记的 SPA 和所属系统确定 `aud`，保留 `auth-center` 系统标识供中心使用。按[接入契约](contracts.md)生成唯一 `jti`。中心将完整 JWT 的指纹作为内省查找键，`jti` 用于比对令牌身份，无需另建 JWT 明文表。
- 内省先认证 `RESOURCE_SERVER` 客户端。校验签名及声明后，按指纹查找未过期的 `ACCESS` 记录，要求状态为 `ACTIVE`。调用方必须启用，所属系统与 JWT 受众、授权绑定和签发客户端所属系统必须一致。
- 通过授权绑定复核会话、授权有效期和撤销状态，以及用户、客户端、系统与准入的当前状态和版本。全部满足时才返回 `active=true` 及该枚 JWT 的声明。中心 API 和 UserInfo 在进程内复用授权状态检查，按各自受众和调用上下文校验。
- 普通业务 API 不查询中心授权记录。令牌指纹标为 `REVOKED` 后，已签发 JWT 的签名仍可通过本地校验，撤销窗口见[会话与撤销](DESIGN.md)。

## Refresh token 与撤销事务

1. 授权码兑换事务复核已建立的授权绑定，签发 JWT access token 并通过项目扩展签发 refresh token。两条指纹记录与授权码消费在同一事务中写入，提交后才返回令牌对。
2. refresh 请求必须提供 `client_id` 和 refresh token。服务端先按指纹定位授权，再验证该 token 属于该 public client、授权未撤销、用户有效、中心 SSO 会话仍有效、客户端启用且版本匹配。业务 SPA 还须检查系统启用及用户准入。新 access/refresh token 的过期时间均不得晚于授权链 `expires_at`。当前刷新令牌在本次会话绝对期限到期，为高熵随机值，每次轮换重新生成。
3. 发码、换码、轮换和撤销按用户、系统、客户端、准入、会话、授权、令牌的固定顺序锁定涉及的行，同类按 ID 排序。先查指纹只用于定位，取得锁后重读并复核状态、版本和截止时间。已消费的刷新令牌转第 4 步。将旧 refresh token 从 `ACTIVE` 条件更新为 `USED`，插入下一代指纹，更新 SAS 授权及新 access token 指纹后提交。新 JWT 使用新的 `jti`。正常轮换保留旧 JWT 的指纹至过期，内省按具体令牌查询，不能只认最近一次签发的 JWT。任何步骤失败整体回滚；相同 refresh token 的并发刷新最多一个成功。
4. 已标记 `USED` 的 refresh token 再次出现时，按重用处理：撤销对应 `ac_authorization_binding`，将该授权全部 `ACTIVE` token 标为 `REVOKED`，更新 SAS 授权状态并写审计。撤销事务先提交，再返回 `invalid_grant`，不得让异常处理回滚撤销。其他授权链不受影响。
5. 用户停用、改密或重置密码、系统或 SPA 停用、撤销准入和全局退出时，在同一 MySQL 事务中更新相应状态、撤销受影响的授权链并将关联的活动令牌标为 `REVOKED`。事务提交后拒绝相关续期，后续内省返回 `active=false`。

6. 单系统退出按当前刷新令牌指纹锁定其所属授权，校验提交的 SPA 后，撤销同一会话、同一客户端的全部授权链，含已发码待兑换的记录。撤销期间锁定会话，使同会话的签发、换码和撤销串行。已撤销或已消费的旧刷新令牌在撤销端点不产生新副作用，避免迟到请求误撤新授权。用户全部设备退出按用户撤销所有会话，单设备退出仅关闭指定逻辑会话。

## Redis

| 命名空间 | 内容 | 规则 |
| --- | --- | --- |
| `<环境>:auth-center:session` | Spring Session 的认证中心 SSO 上下文及会话索引 | 只保存中心登录态；按 `ac_sso_session.expires_at` 限制生命周期 |
| `<环境>:auth-center:flow` | `flowId` 对应的待授权请求 | 绑定发起浏览器，最多 5 分钟，仅可恢复一次，禁止存储 verifier |
| `<环境>:auth-center:limit` | 登录、激活、改密、发码及刷新计数 | 维度、窗口和 TTL 见[限流与审计](DESIGN.md)，不存明文凭据 |

Spring Session 实际记录放 Redis；MySQL 的 `ac_sso_session` 与 `ac_authorization_binding` 用于授权关联和可靠撤销。SPA 的 `state`、`nonce`、PKCE verifier 按单次授权请求短期保存在浏览器会话上下文，不能写入 token 表。业务系统不维护浏览器认证 session。

### 会话一致性和清理

1. 登录时生成独立的随机逻辑会话 ID，轮换 Cookie 并将其会话标识的指纹写入 MySQL。在 Redis 创建 Spring Session 及按逻辑会话 ID 查询的索引，TTL 不超过 MySQL 绝对截止时间。两端都成功才完成登录，任一失败则拒绝并清理孤立记录。Redis 的会话索引只用于定位和删除，不向 API 暴露实际会话标识。
2. SSO 复用、换码、刷新、内省和中心实时检查都要确认 MySQL 逻辑会话未撤销、版本匹配且未到期，并通过索引确认 Redis 上下文存在且属于同一用户和会话。明确缺失或到期即关闭逻辑会话和关联授权，要求重新登录。连接故障或超时返回 503，不误判为已退出。恢复后再次核对两端，禁止从旧缓存重建已撤销会话。
3. 手动退出、改密等需要撤销会话的操作先在 MySQL 同事务写入撤销、相关授权和清理任务。提交后立即按索引删除 Redis 会话，成功即删除任务，已不存在视为成功。失败按 10 秒起指数退避、最长 10 分钟重试，连续 5 次告警，直到成功或确认超过绝对期限。允许只凭 MySQL 撤销记录直接拒绝。单系统退出只撤销授权链，保留 SSO 会话。
4. 每日按到期索引分批处理，每批最多 500 条。访问令牌指纹和授权码指纹过期 24 小时后清理。所有刷新令牌指纹保留到整链截止后 24 小时。所有一次性码记录保留至自身截止后 24 小时。已结束的授权和会话保留至各自截止后 30 天，先清令牌、授权绑定、SAS 授权，再清无待办的会话。审计独立保留 180 天，按发生时间清理。以上为首期容量规划初值，调整前核对审计保留要求。

## 凭据与资料边界

- Vue 客户端 secret：公共客户端没有 secret。
- 资源服务器密钥仅在创建或轮换成功时向管理员展示一次。中心只持久化编码哈希，业务后端从服务端密钥库注入，禁止前端保存。
- 密码、激活码、授权码、access token、refresh token、完整 Cookie 和 PKCE verifier 不得进入审计、日志或数据库明文字段。仅授权码允许短暂出现在登记的回调 URL，处理规则见[登录流程](DESIGN.md)。
- 业务角色、菜单、组织结构和数据范围：归各业务系统保存，认证中心只保存“用户是否获准进入系统”。
