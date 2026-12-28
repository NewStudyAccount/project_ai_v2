# 认证中心接入契约与指南 v1

[认证中心首页](README.md) · [架构与流程](architecture.md) · [OpenAPI 3.1.1](contracts/openapi.yaml) · [交互原型](prototype/index.html)

本文面向业务系统研发与管理员，涵盖认证中心后台接入配置、OIDC/OAuth 2.0 协议契约、前后端接入要点、管理 API 摘要及常见排查。完整中心接口定义以 [openapi.yaml](contracts/openapi.yaml) 为准。

## 1. 业务系统接入配置（后台 5 步）

每套业务系统对应 **1 个系统记录 + 1 个公共浏览器客户端（`SYSTEM_SPA`）+ 至少 1 个机密资源服务器（`RESOURCE_SERVER`）**。

### 参数规划样例

| 参数 | 规则 | 样例（`scaffold-app`） |
| --- | --- | --- |
| `issuer` | 认证中心固定 HTTP 地址 | `http://localhost:8443` |
| `systemKey` | 小写英文/数字/单连字符，创建后不可改，禁 `auth-center` | `scaffold-app` |
| `entryUrl` | 核验归属的 HTTP 入口地址 | `http://localhost:5174/` |
| `SYSTEM_SPA` `client_id` | 全局唯一，公共客户端（`none`、无密钥、强制 PKCE `S256`） | `scaffold-app-web` |
| `redirectUris` | 1–10 条精确 HTTP 回调（单条 ≤ 512 字符，禁 `?`、`#`、`*`、`,`） | `http://localhost:5174/oauth/callback` |
| `RESOURCE_SERVER` `client_id` | 全局唯一，机密客户端（`client_secret_basic`），仅服务端使用 | `scaffold-app-introspection` |
| API 受众 `aud` / `scope` | `aud` 固定 `<systemKey>-api`；`scope` 含 `openid profile <systemKey>.api`（可选 `directory.read`） | `scaffold-app-api` / `openid profile scaffold-app.api` |

### 后台配置顺序（强一致约束）

1. **登录管理后台**：使用管理员账号登录（本地预置账号见 [init-v3.sql](backend/init-v3.sql)）。
2. **登记系统（`/admin/systems`）**：创建业务系统，默认 `DISABLED`。
3. **登记并启用 `SYSTEM_SPA`（`/admin/clients`）**：填客户端 ID、所属系统、用途选浏览器应用、填精确回调（如需目录能力则勾选），保存后**启用**。每系统至多 1 个 `SYSTEM_SPA`。
4. **登记并启用 `RESOURCE_SERVER`（`/admin/clients`）**：用途选资源服务器（需目录时须与 SPA 同时勾选）。保存后**立即复制顶部一次性明文密钥**写入业务后端私有配置，随后**启用**。
5. 在已启用 1 个 SPA 与至少 1 个资源服务器后，首次启用系统同时提交 `firstAdminId`（活动用户的 18 位字符串 ID），同事务授予 ADMIN。已初始化系统禁止重复指定，再启用前至少保留一位可用管理员。随后在员工账号页按系统授予角色。

> **日常变更与无中断密钥轮换**：修改 SPA 回调/范围会自动撤销该 SPA 既有授权；启用中的系统禁停唯一 SPA 或最后 1 个资源服务器；无中断换密需先新增并启用第二个 `RESOURCE_SERVER` → 切换业务后端配置验证 → 停用旧客户端（直接「轮换密钥」会立即失效旧密钥）。

## 2. OIDC / OAuth 2.0 协议端点与前端接入

| 端点 | 用途与关键参数 |
| --- | --- |
| `GET /.well-known/openid-configuration` | 发现协议端点、发行方与 JWKS 地址 |
| `GET /oauth2/jwks` | 读取签名公钥集合 |
| `GET /oauth2/authorize` | 浏览器顶层跳转；必填 `response_type=code`、`client_id`、`redirect_uri`、`scope`、`state`、`nonce`、`code_challenge`、`code_challenge_method=S256` → 302 返 `code`、`state` |
| `POST /oauth2/token` | 换码（`grant_type=authorization_code` + `client_id`/`code`/`redirect_uri`/`code_verifier`）或刷新（`grant_type=refresh_token` + `client_id`/`refresh_token`）→ 200 JSON（`Cache-Control: no-store`） |
| `POST /oauth2/introspect` | 仅 `RESOURCE_SERVER`（Basic 认证）提交完整 JWT 实时复核 |
| `POST /oauth2/revoke` | SPA 提交 `client_id` 与当前刷新令牌，撤销当前会话下该 SPA 全部授权链 |
| `GET/POST /userinfo` | Bearer 访问令牌读取 `sub`（含 `profile` 时返 `name`、`preferred_username`） |

> 协议端点沿用标准 OAuth/OIDC 错误格式（`invalid_request`、`invalid_grant`、`invalid_scope`、`access_denied`、`invalid_client`），按已启用 SPA 精确来源开放 CORS（`Vary: Origin`，禁跨域 Cookie）。

两端使用受控 HTTP 链路，本机浏览器统一使用 localhost。仅在核对固定发行方后对协议请求设置 `oauth4webapi.allowInsecureRequests`，精确核对返回端点，保留验签。HTTP 不适合公网明文认证，参见[应用通信协议](../standards/tech-stack.md#6-应用通信协议)。

### 业务前端（Vue 3 SPA）接入步骤

1. **仅配公开参数**：配置 `issuer`、`clientId`、`redirectUri`、`scope`，严禁任何密钥进入前端。
2. **发起登录**：按标签页在 `sessionStorage` 暂存 `{ state, nonce, code_verifier, returnTo }`（5 分钟单次消费），顶层跳转 `/oauth2/authorize`。
3. **回调换码**：`/oauth/callback` 先读参并立即 `history.replaceState` 清理地址栏 → 验 `state` → 表单换码 → 验 `id_token` 签名/受众/`nonce` → 将 `access_token`、`refresh_token` **仅存内存**。
4. **调接口与串行刷新**：请求头带 `Authorization: Bearer <access_token>`；临期串行刷新并原子替换令牌对，失败直接重新授权，**严禁并发重发已消费的旧刷新令牌**。
5. **退出**：单系统退出先停刷新 → 调 `/oauth2/revoke` → 清内存并经 `BroadcastChannel` 同步同源标签页；全局退出顶层跳转 `<issuer>/sign-out`。

## 3. 业务后端接入：JWT 验签、实时内省与用户目录

网关 `gateway/` 原样透传 `Authorization: Bearer` 令牌；主业务服务（`common-security`）配置 `issuer`、`jwks-uri`、`audience`（`<systemKey>-api`）、`allowed-client-ids`、`introspection-uri`、`introspection-client-id` 与私有 `introspection-secret`，并严格分层校验：

| 接口级别 | 服务端校验 | 认证中心不可达时 |
| --- | --- | --- |
| 所有受保护操作（含本人、普通读、字典与管理） | 校验 JWT 的 `typ=at+jwt`、`alg=RS256`、JWKS 签名与声明。以资源服务器 Basic 调 `POST /oauth2/introspect`，核对 `active=true` 及 `iss/sub/aud/client_id/jti/scope/exp` 与原 JWT 一致。`system_role` 必须为 DEFAULT 或 ADMIN，`access_version` 为非负整数 | 无效令牌 401，本地禁用或权限不足 403，中心超时、服务凭据错误或响应不一致 503。不得依赖旧角色放行 |

### 系统角色与状态协作

- 建号可传 `initialGrants`，例如 `[{"systemKey":"scaffold-app","role":"DEFAULT"}]`。同一系统只能出现一次，整批与建号同事务。授权矩阵返回 `granted/role/implicit/version`。普通员工没有授权时不可进入。中心管理员未显式授予时使用隐式 DEFAULT，取消 ADMIN 覆盖时选择 DEFAULT。运维改变中心资格不清除已有显式授权。
- `PUT /api/v1/admin/users/{userId}/access/{systemKey}` 接受 `{"version":0,"role":"ADMIN"}` 等请求。角色必填，普通账号撤销传 JSON null，拒绝旧布尔字段、业务角色或数字 ID。先比较关系版本，再判断是否无变化。实际切换或撤销使该员工该系统的授权码、访问令牌和刷新链失效。停用账号撤销全部显式关系，恢复后重新分配。
- 以下两个 POST 均须本站资源服务器 Basic 和 `X-User-Access-Token` 中的本站 ADMIN 原始访问令牌。只用于已知主体，独立于人员目录开关。禁止从浏览器直调。`/api/v1/directory/users/roles` 接收 `userIds`（1–100 个唯一 ID），返回本站 `userId/role/version/blocked/memberVersion`，无准入的角色为空。`/api/v1/directory/users/availability` 接收 `userId/enabled/memberVersion`，只协调可用性。版本为十进制字符串，相同版本同目标幂等，反向或过期请求返回冲突。
- 最后一名可用管理员不得被降级、撤销、停用或排除，冲突返回 409。先补授另一名可用账号。响应丢失时用角色状态查询核对同一版本，禁止自动重放业务写入。

### 可选：双凭据业务用户目录

默认关闭，须同时为 SPA 开启 `directory.read` 且为 `RESOURCE_SERVER` 开启目录开关；严禁对浏览器开放 CORS。业务后端在本地鉴权后同时携带 `Authorization: Basic <resource_server>` 与 `X-User-Access-Token: <原始 JWT（无 Bearer 前缀）>` 调用：

- `GET /api/v1/directory/users?limit=20&cursor=...`（分页列表）
- `GET /api/v1/directory/users/{userId}`（单查，不可见/不存在统一 `404`）
- `POST /api/v1/directory/users/batch`（`{"userIds":[...]}`，最多 100 个去重 18 位字符串 ID，忽略不可见项）

仅返回本系统已获准且 ACTIVE 的员工（含默认准入的中心管理员）的 `id`（18 位字符串）与 `displayName`。

## 4. 中心接口摘要、18 位 ID 与业务错误码

- **鉴权**：`/api/v1/me/**` 校验中心 SPA、`auth-center-api`、`center.api` 与进程内实时授权；`/api/v1/admin/**` 另须 `center.admin` 与当前管理员资格；表单登录与 `/api/v1/logout` 使用同源 CSRF。
- **核心管理端点**（详见 [openapi.yaml](contracts/openapi.yaml)）：
  - `GET/POST /api/v1/admin/users`（筛选分页 + 建号直设/生成初始密码与初始准入）
  - `PUT /api/v1/admin/users/{userId}/password`（管理员直改普通员工密码 `MANUAL`/`GENERATED`）
  - `PUT /api/v1/admin/users/{userId}/status`（`ACTIVE`/`DISABLED` 切换）
  - 账号、系统、客户端和准入变更使用对应版本。冲突后读取最新状态并重新确认。
- **18 位 ID 与响应头**：全部内部 ID 按 `RecordId`（`^[1-9][0-9]{17}$`）以 JSON 字符串传输，拒绝无引号数字（返 400）；受保护响应均附 `Cache-Control: no-store`，时间统一 UTC RFC 3339。

| HTTP | 业务 `code`（统一体 `{ code, message, traceId }`） | 客户端处理 |
| --- | --- | --- |
| `400` | `INVALID_REQUEST`、`PASSWORD_REJECTED` | 修正入参或按 8–128 字符策略调整密码 |
| `401` | `AUTHENTICATION_FAILED`、`INVALID_TOKEN` | 凭据错误重试；令牌失效清内存重授权 |
| `403` | `ACCESS_DENIED` | 提示无权或来源非法，禁循环登录 |
| `404` | `NOT_FOUND` | 提示资源不可用 |
| `409` | `VERSION_CONFLICT`、`STATE_CONFLICT`、`LAST_SYSTEM_ADMIN`、`DUPLICATE_KEY` | 刷新最新数据、保护最后管理员或修正冲突 |
| `429` | `RATE_LIMITED` | 按 `Retry-After` 等待 |
| `500` / `503` | `INTERNAL_ERROR` / `DEPENDENCY_UNAVAILABLE` | 展示 `traceId` 与稍后重试 |

## 5. 常见联调排查

| 现象 | 常见原因 | 处理 |
| --- | --- | --- |
| 启用系统报 `409 STATE_CONFLICT` | 未先启用 1 个 SPA 与至少 1 个资源服务器 | 先启用对应两类客户端再启用系统 |
| 跳转授权直接 `400` | 客户端未启用、`redirect_uri` 未逐字一致或缺少 `S256` | 核对客户端状态与回调协议/端口/尾斜杠 |
| 回调返回 `access_denied` | 员工无该系统准入或系统已停用 | 在 `/admin/users` 授准入并确认系统启用 |
| 换码/刷新报 `invalid_grant` | 码超时（60s）/重用、PKCE 不匹配或并发重发旧刷新令牌 | 确认回调清参且只换码一次，刷新严格串行 |
| 敏感接口/目录返 `503` | 中心不可达、发行方或公钥地址不匹配或资源服务器密钥错误 | 检查网络、HTTP 地址 与密钥配置 |
| 目录查询返 `403` | 未同时开启 SPA 与资源服务器目录开关，或令牌缺 `directory.read` | 检查两边开关并重新登录获取新令牌 |
