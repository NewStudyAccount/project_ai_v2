# 业务系统接入认证中心指南

[认证中心首页](README.md) · [接入契约 v1](contracts.md) · [OpenAPI 契约](contracts/openapi.yaml) · [架构与交互流程](DESIGN.md)

本文面向业务系统研发与管理员，说明如何在**统一认证中心管理后台**完成一套业务系统的完整登记、启停与授权配置，以及业务前端（Vue 3 SPA）和业务后端（网关 + 主业务服务）如何对接统一登录、JWT 验签、敏感操作实时内省和用户目录。

---

## 一、接入前规划（参数命名清单）

每个业务系统在认证中心对应 **1 个系统记录 + 1 个公共浏览器客户端（SPA）+ 至少 1 个机密资源服务器客户端**。开始配置前，先确定以下参数（以 `scaffold-app` 本地联调为例）：

| 配置项 | 命名与格式规则 | 本地样例（`scaffold-app`） | 说明 |
| --- | --- | --- | --- |
| 发行方 `issuer` | 认证中心固定 HTTPS 地址 | `https://localhost:8443` | 生产为正式域名，如 `https://auth.example.com` |
| 系统标识 `systemKey` | 小写英文、数字、单连字符，不可为 `auth-center`，创建后不可改 | `scaffold-app` | 决定 API 受众与默认 scope |
| 系统名称 `name` | 1–100 字符 | `通用业务工作台` | 展示在员工工作台 `/home` |
| 系统入口 `entryUrl` | 已核验归属的 HTTPS 地址，不含 `*` 或片段 | `https://localhost:5174/` | 员工在工作台点击跳转的目标地址 |
| 浏览器应用 ID（`SYSTEM_SPA`） | 全局唯一，建议 `<systemKey>-web` | `scaffold-app-web` | 公共客户端，**无密钥**，强制 PKCE `S256` |
| 精确回调 `redirectUris` | 1–10 个 HTTPS 地址，禁 `?`、`#`、`*`、`,` 与用户信息 | `https://localhost:5174/oauth/callback` | 必须与前端换码参数逐字一致 |
| 资源服务器 ID（`RESOURCE_SERVER`） | 全局唯一，建议 `<systemKey>-introspection` | `scaffold-app-introspection` | 机密客户端，仅服务端使用（内省与可选目录） |
| API 受众 `aud` | 固定为 `<systemKey>-api`（由中心自动签发） | `scaffold-app-api` | 业务后端验签 JWT 时强制校验 |
| 申请范围 `scope` | 必含 `openid profile <systemKey>.api`，可选 `directory.read` | `openid profile scaffold-app.api directory.read` | 需要查中心用户目录时才加 `directory.read` |

---

## 二、在认证中心后台配置系统（5 步顺序）

认证中心对启用顺序有强一致性保护：**必须先启用 1 个浏览器应用（SPA）和至少 1 个资源服务器，才能启用系统**。请严格按以下顺序操作：

### 步骤 1：登录认证中心管理后台

1. 使用中心管理员账号登录认证中心（本地默认 `https://localhost:8443/login`，预置测试账号见 [init.sql](backend/init.sql)）。
2. 顶栏点击 **管理后台** 进入管理区。

### 步骤 2：登记接入系统

1. 左侧导航进入 **接入系统**（`/admin/systems`），点击右上角 **登记系统**（打开右侧抽屉）。
2. 填写：
   - **系统标识**：如 `scaffold-app`（创建后不可修改）；
   - **系统名称**：如 `通用业务工作台`；
   - **入口地址**：如 `https://localhost:5174/`（必须为 HTTPS）。
3. 点击 **保存**。系统创建后默认为 **已停用（`DISABLED`）**，此时员工不可登录，可安心继续配置客户端。

### 步骤 3：登记并启用浏览器应用（`SYSTEM_SPA`）

1. 左侧导航进入 **客户端**（`/admin/clients`），点击右上角 **登记客户端**。
2. 填写：
   - **客户端 ID**：如 `scaffold-app-web`；
   - **所属系统**：选择上一步创建的系统；
   - **用途**：选择 **浏览器应用**；
   - **回调地址**：每行填写一个精确 HTTPS 回调，如 `https://localhost:5174/oauth/callback`；
   - **允许读取用户目录**：若业务系统需要调用中心 `/api/v1/directory/users` 同步或检索员工，勾选此项（会自动在申请范围中加入 `directory.read`）。
3. 点击 **保存**（新客户端默认为停用状态）。
4. 在客户端列表中找到刚创建的 `scaffold-app-web`，点击操作列的 **启用** 并确认。

> 每个业务系统只能登记 **1 个** `SYSTEM_SPA`，前端不会也没有客户端密钥。

### 步骤 4：登记并启用资源服务器（`RESOURCE_SERVER`）

1. 在 **客户端** 页面再次点击 **登记客户端**。
2. 填写：
   - **客户端 ID**：如 `scaffold-app-introspection`；
   - **所属系统**：选择同一业务系统；
   - **用途**：选择 **资源服务器**；
   - **允许读取用户目录**：若需要用户目录能力，须与步骤 3 一同勾选（SPA 的 `directory.read` 与资源服务器目录开关**两者同时开启**才能访问目录）。
3. 点击 **保存**。
4. **立即保存一次性密钥**：创建成功后，页面顶部蓝色安全区会一次性展示 **资源服务器密钥**，请立即点击 **复制** 并填入业务后端私有配置（如 `app.introspection-secret`）。关闭安全区或离开页面后无法再次查看；若不慎丢失，只能使用「轮换密钥」重新生成。
5. 在客户端列表中点击该资源服务器的 **启用** 并确认。

### 步骤 5：启用系统并分配员工准入

1. 回到左侧 **接入系统**，找到目标系统，点击 **启用** 并确认。
2. 左侧进入 **员工账号**（`/admin/users`）：
   - **新建员工并直接授权**：点击 **新建账号** → 填写登录名、展示名 → 选择「一键生成」或「手动输入」初始密码 → 在抽屉下方勾选目标系统作为初始准入 → 保存后账号即 `ACTIVE` 可直接登录（生成模式下复制顶部一次性初始密码交付员工）。
   - **为已有员工分配准入**：点击该员工行的 **准入**（打开右侧抽屉）→ 点击目标系统右侧的 **授予准入**。

> **权限边界提示**：认证中心的「系统准入」只控制该员工能否登录进入该业务系统，**不授予任何业务角色、菜单或数据权限**。**中心管理员默认拥有所有已启用业务系统的准入资格**（无需手动分配即可进入），但与普通员工一样，具体业务角色和数据权限仍须由业务系统在本地按 `(iss, sub)` 独立分配。

---

## 三、业务前端（Vue 3 SPA）接入要点

1. **公开配置**（前端环境变量/配置文件仅放公开值，严禁出现任何客户端密钥）：
   - `issuer`：`https://localhost:8443`（协议端点可通过 `GET <issuer>/.well-known/openid-configuration` 发现）
   - `clientId`：`scaffold-app-web`
   - `redirectUri`：`https://localhost:5174/oauth/callback`
   - `scope`：`openid profile scaffold-app.api`（开启目录时追加 `directory.read`）
2. **发起登录（授权码 + PKCE `S256`）**：
   - 生成随机 `state`、`nonce` 与 43–128 位 RFC 7636 `code_verifier`，计算 `code_challenge = BASE64URL(SHA256(code_verifier))`；
   - 将 `{ state, nonce, code_verifier, returnTo }` 按标签页暂存 `sessionStorage`（5 分钟内单次消费）；
   - 顶层跳转至 `GET <issuer>/oauth2/authorize?response_type=code&client_id=...&redirect_uri=...&scope=...&state=...&nonce=...&code_challenge=...&code_challenge_method=S256`。
3. **回调换码（`/oauth/callback`）**：
   - 先读取 URL 中的 `code`、`state`（或 `error`），**立即调用 `history.replaceState` 清除地址栏查询参数**；
   - 校验 `state` 后，向 `POST <issuer>/oauth2/token` 发送表单（`application/x-www-form-urlencoded`，**不带 Cookie、不带客户端密钥**）：`grant_type=authorization_code`、`client_id`、`code`、`redirect_uri`、`code_verifier`；
   - 校验返回的 `id_token` 签名、受众与 `nonce`，将 `access_token` 与 `refresh_token` **仅保存在内存**（禁止写入 `localStorage`/`sessionStorage`）。
4. **调用 API 与无感续期**：
   - 业务请求统一携带 `Authorization: Bearer <access_token>`；
   - 令牌即将过期时串行调用 `POST <issuer>/oauth2/token`（`grant_type=refresh_token`、`client_id`、`refresh_token`）并原子替换内存令牌对；刷新失败或超时时丢弃旧令牌重新走授权码流程，**禁止重发已用过的旧 `refresh_token`**（会触发重用检测导致整链撤销）。
5. **退出登录**：
   - **退出当前系统**：暂停刷新 → 调用 `POST <issuer>/oauth2/revoke`（表单提交 `client_id` 与当前 `refresh_token`）→ 清空内存令牌并通过 `BroadcastChannel` 通知同源其他标签页清空内存；
   - **退出当前浏览器所有系统**：顶层导航至 `<issuer>/sign-out`，由用户在中心确认全局退出。

---

## 四、业务后端接入要点

遵循仓库架构规范，业务系统的专属网关 `gateway/` 原样透传 `Authorization: Bearer` 令牌且不替代验签；主业务服务 `server/` 独立执行验签、实时内省与本地 RBAC 授权。

### 1. 服务端配置项

| 配置项 | 示例值 | 说明 |
| --- | --- | --- |
| `issuer` | `https://localhost:8443` | 与 JWT `iss` 精确匹配 |
| `jwks-uri` | `https://localhost:8443/oauth2/jwks` | 固定配置可信公钥地址，缓存建议 5 分钟，拒绝按令牌自报地址拉取 |
| `audience` | `scaffold-app-api` | 必须包含在 JWT `aud` 数组中 |
| `allowed-client-ids` | `scaffold-app-web` | 校验 JWT `client_id` 属于本系统已登记的 SPA |
| `introspection-uri` | `https://localhost:8443/oauth2/introspect` | 敏感操作实时复核端点 |
| `introspection-client-id` | `scaffold-app-introspection` | 步骤 4 登记的资源服务器 ID |
| `introspection-secret` | `<步骤 4 一次性密钥>` | **仅存于服务端私有配置/密钥库，禁止提交或暴露给前端** |

### 2. 普通接口与敏感接口校验分层

| 接口级别 | 校验步骤 | 认证中心不可达时 |
| --- | --- | --- |
| **普通接口**（如非敏感查询） | 1. 校验 JWT 头部 `typ=at+jwt`、`alg=RS256` 及 JWKS 签名；<br>2. 校验 `iss`、`aud`（含 `<systemKey>-api`）、`client_id`、`scope`（含 `<systemKey>.api`）、`exp`（到达即拒，无宽限）；<br>3. 按 `(iss, sub)` 查询本地用户并检查本地业务角色与数据权限 | 若本地已有有效 JWKS 缓存且全部校验通过，允许继续处理 |
| **敏感接口**（审批、写操作、权限变更、敏感导出及未分类接口） | 在完成上述全部本地验签后，逐次向 `POST <issuer>/oauth2/introspect` 发起 HTTPS 表单请求（`Authorization: Basic <base64(id:secret)>`，`token=<完整JWT>`）：<br>• 返回 `active=true` 且 `iss`/`sub`/`aud`/`client_id`/`jti`/`scope`/`exp` 与 JWT 完全一致 → 继续执行本地授权；<br>• 返回 `{"active":false}` → 返回 **401**；<br>• 认证失败/超时/非预期响应 → 返回 **503** | **禁止降级**为仅本地验签，必须返回 **503** 并拒绝执行 |

> **18 位用户 ID 精度提醒**：JWT `sub` 与目录 `id` 均为 18 位十进制字符串（超出 JS 安全整数上限）。业务系统 OpenAPI/JSON 与前端 TypeScript 全程按 `string` 传输和存储展示，禁止转换为 JS `Number`。

### 3. 可选：调用业务用户目录

业务后端在完成本系统的敏感校验与人员查询权限检查后，可调用以下只读接口（仅返回本系统已获准且 `ACTIVE` 的员工 `id` 与 `displayName`）：

- `GET <issuer>/api/v1/directory/users?limit=20&cursor=...`（分页列表）
- `GET <issuer>/api/v1/directory/users/{userId}`（单查，不可见或不存在统一 404）
- `POST <issuer>/api/v1/directory/users/batch`（请求体 `{"userIds":["202612270609180003", ...]}`，最多 100 个去重 18 位字符串 ID）

上述接口**必须同时携带两个请求头**（严禁向浏览器开放 CORS）：
1. `Authorization: Basic <base64(introspection_client_id:introspection_secret)>`
2. `X-User-Access-Token: <本次请求用户的原始 JWT（不加 Bearer 前缀）>`

---

## 五、日常变更与无中断密钥轮换

- **修改 SPA 回调或范围**：在「客户端」抽屉编辑 `SYSTEM_SPA` 并保存后，认证中心会自动递增客户端安全版本并**撤销该 SPA 的全部既有授权**，在线员工刷新或执行敏感操作时须重新走授权码流程。
- **资源服务器无中断轮换密钥**：
  1. 在「客户端」为同一系统新增第二个 `RESOURCE_SERVER` 客户端，复制新密钥并启用；
  2. 将业务后端配置切换为新客户端 ID 与新密钥，验证内省与目录正常；
  3. 回到认证中心停用旧的 `RESOURCE_SERVER` 客户端。
  > 若直接对现有客户端点击「轮换密钥」，旧密钥在事务提交瞬间即失效，适用于允许短暂停机窗口的切换。
- **停用顺序约束**：
  - 启用中的系统不允许停用唯一 `SYSTEM_SPA` 或最后一个 `RESOURCE_SERVER`；
  - 若需停用唯一 SPA，先停用系统再停用 SPA；若需替换最后一个资源服务器，先启用替代资源服务器再停用旧客户端。

---

## 六、联调自检与常见排查

| 现象 / 报错 | 常见原因 | 排查与处理 |
| --- | --- | --- |
| 启用系统提示冲突（`409 STATE_CONFLICT`） | 系统下尚未同时启用 1 个 `SYSTEM_SPA` 和至少 1 个 `RESOURCE_SERVER` | 先在「客户端」启用对应 SPA 与资源服务器，再启用系统 |
| 授权跳转中心直接报错 `400` | `client_id` 未启用、`redirect_uri` 与登记值不完全一致（含末尾斜杠/端口/协议）、或未带 `S256` | 核对客户端状态为 `ENABLED`，回调地址逐字一致 |
| 回调返回 `error=access_denied` | 登录员工未获准进入该系统，或系统已停用 | 在「员工账号 → 准入」授予该系统，并确认系统已启用 |
| 换码或刷新返回 `invalid_grant` | 授权码超时（60s）/重复消费、PKCE `code_verifier` 不匹配、或重复提交已消费的旧 `refresh_token` | 检查前端回调是否清参且仅换码一次；刷新须串行不可并发重发旧令牌 |
| 敏感接口或目录返回 `503` | 业务后端无法连通中心、JVM 未信任本地自签名证书、或资源服务器 Basic 密钥错误（中心返回 401 被业务后端映射为 503） | 检查网络、本地 JDK truststore 证书及资源服务器密钥配置 |
| 目录查询返回 `403` | 未同时为 SPA 勾选 `directory.read` 和为资源服务器开启目录，或用户 JWT 缺少 `directory.read` scope | 在「客户端」检查两边目录开关并让用户重新授权获取含 `directory.read` 的新令牌 |
