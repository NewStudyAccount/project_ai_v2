# 统一认证与授权全链路流程说明

本文基于当前代码实现梳理从浏览器登录、OIDC/PKCE 换码、业务接口鉴权、令牌刷新、退出撤权到跨系统角色协作的完整流程。

相关文档：[认证中心说明](auth-center/README.md) · [认证中心契约](auth-center/contracts.md) · [认证中心数据模型](auth-center/data-model.md) · [脚手架数据库安装](scaffold-app/DATABASE.md)

---

## 1. 整体架构与职责边界

```mermaid
flowchart LR
  U["浏览器（中心 SPA / 业务 SPA）"] -->|"HTTP：登录 / OIDC PKCE / 刷新 / 退出"| AC["认证中心 auth-center（:8443）"]
  U -->|"HTTP：Authorization: Bearer access_token"| GW["业务网关 scaffold-app-gateway（:18100）"]
  GW -->|"透传 Bearer + IP 限流"| SV["业务主服务 scaffold-app-server（:18101）"]
  SV -->|"JWKS 拉取公钥 / 逐次实时内省 / 角色与目录协作"| AC
  AC --> M1[("MySQL auth_center（15 表）")]
  AC --> R1[("Redis（SSO 会话 / 授权流程 / 限流）")]
  SV --> M2[("MySQL scaffold_app（12 表）")]
```

| 角色 | 职责 | 关键边界 |
| --- | --- | --- |
| **认证中心（`auth-center`）** | 统一账号与凭据（Argon2id）、SSO 会话、OIDC/OAuth 2.0 端点、系统准入与内置角色（`DEFAULT`/`ADMIN`）分配 | 单体应用，不接 Nacos；中心会话 Cookie `ac-session`（`HttpOnly; SameSite=Lax`）仅用于 `/oauth2/authorize` 与同源退出，不作为 API 认证凭据 |
| **前端 SPA（中心 / 业务）** | 公共客户端（无密钥），强制授权码 + PKCE `S256` | `access_token` 与 `refresh_token` **仅存内存**，严禁写入 `localStorage` / `sessionStorage` / Cookie；`sessionStorage` 仅暂存 5 分钟一次性 `state`/`nonce`/`code_verifier` |
| **业务网关（`gateway`）** | 路由转发、CORS、按 IP 限流 | 原样透传 `Authorization: Bearer`，不做登录态解析，不注入角色头 |
| **业务主服务（`server`）** | 本地 JWT 验签 + 逐次向中心内省 + 按 `(iss, sub)` 建档 + 本地权限与数据范围计算 | `ADMIN` 动态拥有本系统全部有效权限，`DEFAULT` 拥有受保护基础权限及可追加规则；本地 `sys_member_role` 仅存附加角色 |

---

## 2. 完整登录与业务访问流程

### 2.1 端到端时序图（以业务系统 `scaffold-app` 为例）

```mermaid
sequenceDiagram
  actor B as 浏览器（业务 SPA :5174）
  participant AC as 认证中心（:8443）
  participant R as Redis
  participant DB1 as MySQL auth_center
  participant GW as 业务网关（:18100）
  participant SV as 业务主服务（:18101）
  participant DB2 as MySQL scaffold_app

  Note over B,AC: 阶段一：OIDC 发现与 PKCE 发起授权
  B->>AC: GET /.well-known/openid-configuration
  AC-->>B: 返回 authorize / token / jwks / userinfo / revoke 端点
  B->>B: 生成 state、nonce、code_verifier、S256 challenge（暂存 sessionStorage）
  B->>AC: 顶层跳转 GET /oauth2/authorize?client_id=...&redirect_uri=...&code_challenge=...

  Note over B,DB1: 阶段二：检查 SSO 会话并完成统一登录
  AC->>R: 读取 ac-session 对应 Spring Session
  alt 尚未建立有效 SSO 会话
    AC->>R: 保存一次性授权流程（flowId，5 分钟有效）
    AC-->>B: 302 Redirect /login?flowId=...
    B->>AC: POST /login（username、password、flowId、CSRF）
    AC->>DB1: 校验账号 ACTIVE + Argon2id 密码，写 ac_sso_session 与 LOGIN 审计
    AC->>R: 更换 sessionId，写 Spring Session 与会话索引键
    AC-->>B: 303 Redirect /oauth2/authorize?flowId=...
  end

  Note over B,DB1: 阶段三：核验准入并发放授权码
  AC->>R: 消费一次性 flowId
  AC->>DB1: 核验用户 ACTIVE、系统 ENABLED、客户端 ENABLED、有效角色非空
  AC->>DB1: 写 oauth2_authorization（仅存 code SHA-256 指纹）与 ac_authorization_binding
  AC-->>B: 302 Redirect http://localhost:5174/oauth/callback?code=...&state=...

  Note over B,AC: 阶段四：回调清参、PKCE 换码与本地校验
  B->>B: 校验并删除 sessionStorage 临时事务，history.replaceState 清除地址栏参数
  B->>AC: POST /oauth2/token（grant_type=authorization_code、code、code_verifier）
  AC->>DB1: 校验 PKCE、标记授权码已消费，签发 RS256 access_token/id_token 与不透明 refresh_token（存指纹）
  AC-->>B: 返回 access_token（10 分钟）、refresh_token、id_token
  B->>AC: GET /oauth2/jwks 校验 id_token 签名与 nonce；GET /userinfo 读取显示名
  B->>B: 仅在内存保存令牌对

  Note over B,DB2: 阶段五：访问业务 API（本地验签 + 逐次实时内省）
  B->>GW: GET /api/scaffold-app/v1/...（Authorization: Bearer access_token）
  GW->>SV: 透传 Bearer 令牌
  SV->>SV: AccessTokens 校验 RS256 签名（缓存 JWKS 300s，新 kid 即时刷新）、iss/aud/client_id/exp
  SV->>AC: POST /oauth2/introspect（Basic 资源服务器凭据 + 完整 JWT）
  AC->>DB1: 核验令牌指纹、用户/系统/客户端/准入版本与会话存活
  AC-->>SV: { active: true, sub, iss, aud, scope, system_role, access_version, ... }
  SV->>DB2: 按 (iss, sub) 幂等建档/查本地启用状态与附加角色，合并计算权限与数据范围
  SV-->>B: 200 业务响应
```

### 2.2 认证中心自身管理台登录差异

访问认证中心自身管理台（`http://localhost:8443/home`）走完全相同的 OIDC + PKCE 流程，仅客户端与受众不同：
- 客户端为预置的 `CENTER_SPA`（`client_id = center-web`，`redirect_uri = http://localhost:8443/oauth/callback`）。
- `scope` 为 `openid profile center.api center.admin`。
- 管理台 API（`/api/v1/me`、`/api/v1/admin/**`）全部无状态校验 `Authorization: Bearer`，不信任浏览器 Cookie。

### 2.3 跨系统单点登录（SSO）

员工已登录系统 A 后打开系统 B：
1. 系统 B SPA 发起 `GET /oauth2/authorize` 顶层跳转至认证中心。
2. 浏览器自动携带中心域名的 `ac-session` Cookie。
3. 认证中心查到当前 SSO 会话有效且该员工对系统 B 拥有有效角色（显式授权或中心管理员隐式 `DEFAULT`），**跳过 `/login` 登录页**，直接签发授权码 302 回调系统 B。

---

## 3. 令牌刷新、轮换与重用保护

- **访问令牌（JWT）**：有效期最短 10 分钟（受 SSO 会话剩余时间上限约束），签名算法 `RS256`，头部 `typ = at+jwt`。
- **刷新令牌（不透明随机串）**：仅存 SHA-256 指纹到 `ac_token_fingerprint`，严格一次性消费（`reuseRefreshTokens = false`），前端并发请求通过共享 Promise **串行刷新**。
- **重用检测与紧急撤销**：若已消费（`state = USED`）的刷新令牌被再次提交至 `POST /oauth2/token`，认证中心在独立事务中**立即撤销整条授权链**（所有关联的访问令牌与刷新令牌指纹置 `REVOKED`）并记录 `REFRESH_REUSE` 审计，返回 `400 invalid_grant`。

---

## 4. 退出与实时撤权机制

| 场景 | 触发端点 / 动作 | 生效范围与结果 |
| --- | --- | --- |
| **单系统退出** | SPA 调 `POST /oauth2/revoke`（传 `client_id` + 当前 `refresh_token`），并通过 `BroadcastChannel` 通知同源标签页清内存 | 撤销当前 SSO 会话下该 SPA 的全部授权链；**保留中心 SSO 会话及其他系统登录态** |
| **全局退出** | 顶层跳转 `http://localhost:8443/sign-out` → `POST /api/v1/logout`（携带 CSRF） | 撤销当前浏览器 `ac_sso_session`、清理 Redis 会话索引、撤销该会话下全部系统授权链 |
| **中心变更角色 / 撤权** | 管理员在 `/admin/users` 调整某用户某系统角色或撤销准入 | 递增 `ac_user_system_access.row_version`，撤销该用户该系统全部授权链（含未换码的授权码）；旧令牌在下次内省立即返 `active: false`（401） |
| **停用账号 / 改密 / 踢出设备** | 账号管理或 `/me/sessions` | 递增 `ac_user.security_version` 或撤销目标 `ac_sso_session`，清理 Redis 会话（失败入 `ac_session_cleanup` 指数退避重试），全设备/目标设备即时失效 |

---

## 5. 系统内置角色与管理员可用性协作

### 5.1 有效角色判定规则（认证中心权威）

| 账号 / 系统状态 | `ac_user_system_access` 显式记录 | 最终生效角色 |
| --- | --- | --- |
| 账号停用或系统停用 | 任意 | 拒绝访问 |
| 普通员工（`is_admin = 0`） | 无（或 `granted = 0`） | 拒绝访问 |
| 中心管理员（`is_admin = 1`） | 无（或 `granted = 0`） | 隐式 `DEFAULT`（默认准入） |
| 任意有效账号 | `granted = 1, role_code = DEFAULT / ADMIN` | 对应系统按显式角色生效 |

### 5.2 业务系统与认证中心的三个服务端协作接口

业务主服务使用 **双凭据** 调用认证中心（`Authorization: Basic <资源服务器 clientId:secret>` + `X-User-Access-Token: <操作者当前 JWT>`）：

1. **实时角色查询**（`POST /api/v1/directory/users/roles`）：业务管理员查看成员列表/详情时批量获取已知 `userIds` 在本系统的实时有效角色、准入版本与 `local_blocked` 状态。
2. **成员启停协调与最后一名管理员保护**（`POST /api/v1/directory/users/availability`）：
   - 业务端停用任意成员前，先落本地 `pending_enabled = 0`（保持本地仍启用），再请求中心写 `local_blocked = 1`；中心按系统加锁校验停用后仍至少有 1 名可用 `ADMIN`（否则返 `409 LAST_SYSTEM_ADMIN`），确认后本地再提交停用并清除 `pending_enabled`。
   - 重新启用时先提交本地启用，再通知中心解除 `local_blocked = 0` 并清除 `pending_enabled`。
3. **可选人员目录**（`GET /api/v1/directory/users`、`POST /api/v1/directory/users/batch`）：仅当资源服务器与 SPA 均开启 `directory_enabled` / `directory.read` 时可用，用于成员姓名回显与待首登人员发现。

---

## 6. 关键端点、存储与本地联调速查

### 6.1 核心 HTTP 端点

| 端点 | 方法 | 认证方式 | 用途 |
| --- | --- | --- | --- |
| `/.well-known/openid-configuration` | GET | 公开 | OIDC 元数据发现 |
| `/oauth2/jwks` | GET | 公开 | 当前签名公钥集合（RS256） |
| `/oauth2/authorize` | GET | 浏览器 `ac-session` Cookie | 授权入口 / SSO 复用 / 签发授权码 |
| `/login` | POST | 表单 + CSRF | 统一账号密码登录，建立 SSO 会话 |
| `/oauth2/token` | POST | 公共客户端 `client_id` + PKCE / 刷新令牌 | 授权码换令牌对 / 刷新令牌轮换 |
| `/oauth2/introspect` | POST | `RESOURCE_SERVER` Basic | 业务后端逐次实时内省访问令牌 |
| `/oauth2/revoke` | POST | 公共客户端 `client_id` + 刷新令牌 | 单系统退出撤销授权链 |
| `/userinfo` | GET/POST | Bearer 访问令牌 | 读取当前用户 `sub`、`name`、`preferred_username` |
| `/api/v1/logout` | POST | `ac-session` Cookie + CSRF | 当前浏览器全局退出 |
| `/api/v1/directory/users/roles` | POST | Basic + `X-User-Access-Token`（本站 `ADMIN`） | 批量查询成员在本站实时角色 |
| `/api/v1/directory/users/availability` | POST | Basic + `X-User-Access-Token`（本站 `ADMIN`） | 同步成员启停保护标记与最后一人裁决 |

### 6.2 存储与关键配置要点

- **认证中心 MySQL（`auth_center`，15 张表）**：按 [schema.sql](auth-center/backend/schema.sql) → [init.sql](auth-center/backend/init.sql) 在空库顺序安装。核心认证表：`ac_user` / `ac_user_credential`、`ac_system`、`ac_user_system_access`、`oauth2_registered_client` / `ac_client_binding`、`ac_sso_session` / `ac_session_cleanup`、`oauth2_authorization` / `ac_authorization_binding` / `ac_token_fingerprint`。
- **认证中心 Redis**：
  - Spring Session 命名空间：`<environment>:auth-center:session`
  - 会话反查索引：`<environment>:auth-center:session:index:<ssoSessionId>`
  - 一次性授权流程：`<environment>:auth-center:flow:<flowId>`
  - 限流计数：`<environment>:auth-center:rate:...`
- **本地联调注意**：
  1. 浏览器统一用 **`http://localhost:8443`**（认证中心）和 **`http://localhost:5174`**（业务前端），不要混用 `127.0.0.1`（精确回调 URI 与 Web Crypto 均依赖 `localhost`）。
  2. 本地开发无需外部 `jwks.json` / `blocklist.txt`：`auth-center` 启动自动在内存生成带唯一启动后缀 `kid` 的 RSA 密钥（重启后下游 `AccessTokens` 看到新 `kid` 自动刷新 JWKS，只需浏览器重新登录即可）并使用内置默认弱口令清单。
  3. 认证中心建库后，按[接入配置 5 步](auth-center/contracts.md#1-业务系统接入配置后台-5-步)登记 `scaffold-app` 的系统、`SYSTEM_SPA`、`RESOURCE_SERVER`。按[主服务部署说明](scaffold-app/backend/introspection-rotation.md)将资源服务器客户端 ID 和一次性密钥一起发布到 Nacos，本地 `application.yaml` 不保留内省凭据。
