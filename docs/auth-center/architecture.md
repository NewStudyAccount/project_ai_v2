# 认证中心架构与流程

[认证中心首页](README.md) · [数据模型](data-model.md) · [接入契约](contracts.md) · [交互原型](prototype/index.html)

## 1. 部署与信任边界

认证中心为单个可执行 JAR（内嵌 Vue 3 SPA、OIDC 端点与管理 API），支持多实例无状态水平扩展（依赖 MySQL + Redis）。

```mermaid
flowchart LR
  U["员工浏览器 Vue 应用"] -->|"顶层跳转登录 / PKCE 换码 / 刷新"| C["认证中心单体（SAS + Vue）"]
  U -->|"Authorization: Bearer access_token"| A["业务系统 A API"]
  U -->|"Authorization: Bearer access_token"| B["业务系统 B API"]
  A -->|"JWKS / 逐次实时内省"| C
  B -->|"JWKS / 逐次实时内省"| C
  C --> M[("MySQL 账号 / 准入 / 授权")]
  C --> R[("Redis 会话 / 限流")]
```

- 中心会话 Cookie（`ac-session`，`HttpOnly; SameSite=Lax; Path=/`）仅用于 `/oauth2/authorize` 与同源退出确认，不作 API 认证凭据。
- 所有 SPA 均为无密钥公共客户端，强制授权码 + PKCE `S256`；访问与刷新令牌**仅存内存**，严禁落入 Web Storage、URL 或日志。
- 中心按系统决定唯一内置角色。有效中心管理员默认以初始角色进入已启用系统。业务管理员必须单独授予。权限定义、成员启停与附加角色由业务系统管理。

## 2. 代码布局与六大模块边界

```text
auth-center/
├── pom.xml / mvnw / mvnw.cmd
├── ui/                               # Vue 3 SPA（CENTER_SPA），构建产物并入 static/
└── src/
    ├── main/
    │   ├── java/com/projectai/authcenter/
    │   │   ├── AuthCenterApplication.java
    │   │   ├── config/               # 安全过滤链、发号器（config/id/）、启动只读校验、异常处理
    │   │   ├── application/          # 跨模块用例与事务编排、HTTP API、受控运维命令
    │   │   └── modules/
    │   │       ├── user/             # 用户中心（account/、profile/、credential/）
    │   │       ├── access/           # 系统登记、用户准入及版本控制
    │   │       ├── client/           # OAuth 客户端业务归属、SAS 适配与启停
    │   │       ├── session/          # 中心 SSO 会话建立、撤销与 Redis 清理
    │   │       ├── protocol/         # OIDC、SAS 授权上下文、令牌指纹与实时内省
    │   │       └── audit/            # 脱敏审计写入、查询与紧急补记队列
    │   └── resources/
    │       ├── application.yaml
    │       └── mapper/
    └── test/java/com/projectai/authcenter/
```

| 模块 | 核心职责 | 独占表 |
| --- | --- | --- |
| `user` | 建号（直设初始密码即 `ACTIVE`）、登录名规范化、Argon2id 凭据与策略、资料、改密、启停与管理员资格用例 | `ac_user`、`ac_user_profile`、`ac_user_credential` |
| `access` | 业务系统目录、用户系统准入授予/撤销与目录候选查询 | `ac_system`、`ac_user_system_access` |
| `client` | 客户端用途、系统归属、启停、密钥轮换与 SAS `RegisteredClientRepository` 适配 | `ac_client_binding`、`oauth2_registered_client` |
| `session` | 中心 SSO 会话生命周期、撤销与 Redis 清理队列 | `ac_sso_session`、`ac_session_cleanup`（+ Redis Spring Session） |
| `protocol` | SAS/OIDC 端点、PKCE、JWT/JWKS、公共客户端刷新轮换与重用检测、实时内省 | `oauth2_authorization`、`ac_authorization_binding`、`ac_token_fingerprint` |
| `audit` | 脱敏审计写入、筛选查询与紧急撤销补记队列 | `ac_audit_event`、`ac_audit_retry` |

**依赖方向**：`application` 编排各模块公开接口；`protocol` 只读调用 `user`/`access`/`client`/`session` 且四模块不反依赖 `protocol`；`user` 独占用户主数据且不向外暴露密码哈希；`audit` 不反依赖业务模块。

## 3. Spring Authorization Server 扩展

| 扩展点 | 职责与约束 |
| --- | --- |
| 注册与主体 | `client` 适配 `RegisteredClientRepository` 与 `ac_client_binding` 原子更新；`user` 主体名与 `sub` 统一用 18 位用户 ID 字符串 |
| 令牌生成 | `OAuth2TokenCustomizer<JwtEncodingContext>` 仅定制访问令牌；为公共 SPA 签发高熵不透明刷新令牌，`reuseRefreshTokens(false)`，持久化 SHA-256 指纹 |
| 公共客户端认证 | 自定义 `AuthenticationConverter`/`Provider` 仅对 `none` 公共客户端解析刷新与撤销请求并核验归属；内省与目录仍强制 Basic 认证 |
| 刷新、撤销与内省 | 自定义 `OAuth2AuthorizationService` 与处理器，禁存明文码/令牌，按 SHA-256 指纹核对安全/准入版本；已消费刷新令牌触发重用整链撤销后返 `invalid_grant` |
| UserInfo | 实时校验 JWT、授权状态、受众与范围，实时读取 `user` 资料映射 `sub`、`name`、`preferred_username` |

## 4. 页面路由与交互

严格遵循 [frontend-ui.md](../standards/frontend-ui.md) 与 [prototype/index.html](prototype/index.html)。已移除 `/activate` 与激活/重置码交互；登录与退出确认用 416px 居中单栏，工作台/个人区用 56px 顶栏，管理区加 224px 侧栏（普通员工不可见）。

| 路由 | 权限 | 职责与关键交互 |
| --- | --- | --- |
| `/login` | 未登录 | 账号、密码与登录按钮；失败统一提示并保留账号、清空密码 |
| `/oauth/callback` | 中心 SPA | 立即清除地址栏查询参数并 PKCE 换码 |
| `/sign-out` | 已登录 | 确认关闭当前浏览器统一登录态并撤销该浏览器全部系统授权 |
| `/home` | 已登录 | 显示已启用且有权进入的系统、当前角色、默认准入标记与个人设置 |
| `/me` | 已登录 | 单列表单（最大宽 640px）维护基础资料与本人改密（改密后全设备下线） |
| `/me/sessions` | 已登录 | 展示本人有效设备会话，支持单设备或全部设备退出（420px 危险确认框） |
| `/admin/users` | 管理员 | 员工治理主视图（顶部指标条 + 分段筛选 + 搜索）；440px 右侧抽屉就地完成新建（手填/生成初始密码 + 初始准入）、改资料、**直改普通员工密码**、准入管理与设备踢出；顶部安全区一次性展示生成密码 |
| `/admin/systems` | 管理员 | 登记与编辑，首次启用要求有效首位管理员、启用的 SPA 和资源服务器，再启用复核可用管理员 |
| `/admin/clients` | 管理员 | 客户端管理（`CENTER_SPA` 受保护）；右侧抽屉登记/编辑，资源服务器支持轮换密钥并一次性展示 |
| `/admin/audit` | 管理员 | 审计筛选（默认 24 小时、最长 31 天），右侧抽屉查看脱敏 `safe_details` |

## 5. 账号生命周期与密码策略

账号状态仅保留 **`ACTIVE`** 与 **`DISABLED`** 两态，不开放自主注册。

| 操作 | 状态变化 | 凭据、准入与会话行为 |
| --- | --- | --- |
| 创建普通账号 | 新建 → `ACTIVE` | 手填或一键生成初始密码（一次性返回）；同事务写账号/资料/Argon2id 凭据及可选初始准入，立即可用 |
| 编辑资料 | 不变 | 校验 `row_version` 更新展示名/邮箱/电话/头像，不影响凭据、准入或在线会话 |
| 本人改密 | `ACTIVE` → `ACTIVE` | 核验原密码，递增 `row_version` 与 `security_version`，保留准入，撤销本人全设备会话与授权 |
| 管理员改普通员工密码 | 不变 | 仅可操作普通员工（`is_admin = 0`），手填或一键生成；更新凭据并递增版本，保留准入，撤销全设备会话与授权 |
| 停用普通账号 | `ACTIVE` → `DISABLED` | **保留原密码凭据**；递增版本，撤销全部准入、会话与授权，期间禁登录/刷新/内省/授准入 |
| 恢复普通账号 | `DISABLED` → `ACTIVE` | 递增版本恢复可用，凭原密码登录；停用前已撤销的准入**不自动恢复** |

- **统一密码策略**：全环境统一 **8–128 个 Unicode 码点**（允许空格、粘贴与密码管理器），拒绝全空白及 `AUTH_PASSWORD_BLOCKLIST` 禁用清单，采用版本化 Argon2id（64 MiB、3 次迭代、并行度 1）。密码明文与哈希禁入日志、URL 或审计。
- 中心管理员可为本人或其他中心管理员调整业务系统角色。管理员账号资料、密码、启停及中心资格继续受保护。本人修改资料或密码走 `/api/v1/me`。

## 6. SSO 登录、会话撤销与限流

```mermaid
sequenceDiagram
  actor U as 浏览器
  participant A as 系统 A SPA
  participant AR as 系统 A API
  participant C as 认证中心
  participant B as 系统 B SPA
  U->>A: 访问受保护页
  A->>C: /oauth2/authorize（PKCE S256、state、nonce）
  C-->>U: 登录页 → 提交账号密码 + CSRF
  C-->>A: 302 回调（code、state）→ 清参后换码得令牌对
  A->>AR: Bearer access_token
  AR->>AR: 本地验签 JWT，计算本地业务权限
  AR->>C: POST /oauth2/introspect（Basic + 完整 JWT，所有受保护请求逐次内省）
  C-->>AR: active、声明、system_role 与 access_version（不可达返 503 拒绝放行）
  U->>B: 打开系统 B → 携带中心 Cookie 复用 SSO 会话
  C-->>B: 核验 B 准入通过则签发 B 独立授权码（无准入返 access_denied）
```

### 令牌有效期与撤销影响

- **默认时效**：授权请求 `5 分钟`、授权码 `60 秒`（一次性）、中心 SSO 会话最长 `8 小时`、访问令牌 `10 分钟`、ID Token `5 分钟`、刷新令牌最长至本次中心会话结束。
- **密钥轮换**：JWKS 缓存建议 `5 分钟`；常规轮换先发新公钥等过缓存周期再切换签名；私钥泄露立即禁用 `kid` 并撤销该 `kid` 签发的授权链。

| 操作 | 撤销范围 |
| --- | --- |
| 退出当前系统 | 撤销当前会话下该 SPA 全部授权链；BroadcastChannel 清同源标签内存，保留 SSO 会话及其他系统 |
| 全局退出（`/sign-out`） | 撤销当前浏览器 SSO 会话及关联全部系统授权，不影响其他设备 |
| 切换系统 B 角色或撤销准入 | 撤销该用户在 B 的全部设备授权（A 不受影响）；重授不恢复旧授权链 |
| 改密 / 停用 / 管理员资格变更 | 撤销该用户全设备、全系统会话与授权（所有受保护请求逐次内省立即拒绝） |
| 停用业务系统 | 拒绝该系统全部新授权、续期与内省，保留用户准入记录 |

### 限流规则（Redis 原子固定窗口，按环境与 HMAC 隔离）

| 场景 | 阈值 | 超限处理 |
| --- | --- | --- |
| 登录、本人改密 | 每账号 15 分钟 5 次失败；每来源 15 分钟 30 次失败 | 返回 `429` + `Retry-After`，不永久锁号 |
| 管理员改员工密码 | 每目标账号 15 分钟 10 次；每操作者每分钟 30 次 | 返回 `429` + `Retry-After` |
| 刷新令牌 | 每授权链每分钟 12 次；每客户端+来源每分钟 120 次 | 返回 `429`（已识别重用仍优先整链撤销） |
