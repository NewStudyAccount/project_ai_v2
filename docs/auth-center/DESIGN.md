# 认证架构与交互流程

[认证中心说明](README.md) · [交互原型](prototype/index.html) · [接入契约](contracts.md) · [存储设计](DATA_MODEL.md) · [验收清单](ACCEPTANCE.md)

## 1. 部署与信任边界

认证中心采用 Spring Authorization Server 与 Spring Security 提供 OIDC，是一个 Spring Boot 单体应用，包含 Vue 3 页面资源、授权端点和管理 API；不拆分前后端服务，也不采用微服务架构。浏览器中的 Vue 应用是 OAuth 公共客户端，通过授权码 + PKCE `S256` 获取令牌；浏览器用 `access_token` 调用认证中心或业务系统 API，并通过 `refresh_token` 续期。认证中心可运行多个相同的单体实例以满足可用性。

单体内部明确划分 `user`（用户中心）、`access`、`client`、`session`、`protocol` 和 `audit` 六大业务模块。用户中心独占统一账号、密码凭据和基础资料数据；其他模块经应用服务接口使用身份能力，不直接访问用户表。模块职责和数据所有权见[单体应用结构](APP_STRUCTURE.md)与[数据模型](DATA_MODEL.md)。

```mermaid
flowchart LR
  U["员工浏览器中的 Vue 应用"] -->|"顶层跳转与登录"| C["认证中心 Spring Authorization Server + Vue"]
  U -->|"Authorization: Bearer access_token"| A["系统 A API 本地验签"]
  U -->|"Authorization: Bearer access_token"| B["系统 B API 本地验签"]
  U -->|"code + PKCE 换取 access_token / refresh_token"| C
  U -->|"refresh_token 轮换"| C
  A -->|"获取 JWKS，敏感操作追加内省"| C
  B -->|"获取 JWKS，敏感操作追加内省"| C
  C --> M[("MySQL 账号、准入、授权")]
  C --> R[("Redis 中心会话、限流")]
```

- 认证中心登录页使用中心自身的安全 Cookie（`__Host-ac`）维持授权服务器 SSO 登录态，仅用于 `/oauth2/authorize` 与同源退出确认，不作为中心管理 API 或业务 API 的认证凭据。所有登录、回调和 API 地址使用 HTTPS。
- 授权码通过浏览器返回对应的 Vue 公共客户端。前端以 `code`、精确 `redirect_uri` 和 PKCE `code_verifier` 换取 `access_token` 与 `refresh_token`。客户端 ID 可公开，任何客户端密钥都不得放入前端。
- SPA 仅在内存保存令牌对，使用 `Authorization: Bearer` 发送访问令牌；禁止写入 `localStorage`、`sessionStorage`、URL、日志或埋点。页面重载后通过授权码流程复用中心 SSO 登录态。
- 每套业务 SPA 独立登记客户端及回调，持有本系统独立令牌对。中心在签发、刷新和内省时实时核对系统准入；业务 API 自行验证 JWT 并执行本地权限和数据范围检查。

## 2. 账号生命周期

首期由管理员开通普通员工账号，不提供自主注册。**本版彻底移除「待激活（`PENDING`）」「一次性激活码」「密码重置码」与 `/activate` 流程**，账号状态收敛为 **`ACTIVE`（正常）** 与 **`DISABLED`（已停用）** 两态。所有状态与凭据变更均由服务端核对原状态和乐观锁版本，在同一 MySQL 事务内完成账号、凭据、准入、会话、授权和审计的必要变更，事务提交后清理 Redis。

| 操作 | 允许的状态变化 | 凭据、准入与会话处理 |
| --- | --- | --- |
| 创建普通账号 | 新建 → `ACTIVE` | 管理员选择「手动输入初始密码」或「服务端一键生成强密码（响应一次性明文展示）」；同事务写入账号、资料与 Argon2id 凭据，可选同步授予初始系统准入；创建即 `ACTIVE` 可直接登录 |
| 编辑资料 | `ACTIVE` / `DISABLED`（不变） | 校验 `row_version` 更新展示名、邮箱、电话、头像 URL；不改变密码凭据、管理员资格、准入或在线会话 |
| 本人修改密码 | `ACTIVE` → `ACTIVE` | 核验当前密码，更新凭据，递增 `row_version` 与 `security_version`，保留系统准入，强制撤销本人全部设备会话和授权，须重新登录 |
| 管理员修改普通员工密码 | `ACTIVE` 或 `DISABLED`（状态不变） | 仅中心管理员可对普通员工执行（无重置码流程），支持「手动输入」或「服务端一键生成（一次性明文展示）」。更新凭据，递增 `row_version` 与 `security_version`，保留系统准入，强制撤销该员工全部设备会话和授权 |
| 停用普通账号 | `ACTIVE` → `DISABLED` | **保留密码凭据**；递增 `row_version` 与 `security_version`，撤销全部系统准入、设备会话和授权；期间禁止登录、刷新、内省及授予新准入 |
| 恢复普通账号 | `DISABLED` → `ACTIVE` | 递增 `row_version` 与 `security_version`；直接恢复为 `ACTIVE` 状态，员工可凭原密码登录；停用前已撤销的系统准入**不自动恢复**，由管理员按需重新分配 |

### 管理员预置与保护规则

- **无应用层引导流程**：首位中心管理员与中心自身 SPA（`center-web`）完全通过 `init.sql` 或外部受控初始化脚本在空库预置，应用层不保留 `ops:bootstrap`、`ops:reissue` 或多阶段引导锁屏。应用启动只读校验库内存在至少一位 `ACTIVE` 中心管理员及已启用的 `CENTER_SPA`。
- **管理员保护与默认系统准入**：日常管理接口仅允许操作普通员工账号（`is_admin = 0`），管理员不能通过普通管理接口修改自身或其它管理员的状态、密码或资料（本人资料和本人改密统一走 `/api/v1/me`）。**中心管理员默认可进入所有已启用的业务系统**（`/api/v1/me` 工作台展示全部已启用系统，授权与内省自动放行，但业务系统内的角色与数据权限仍由业务系统本地分配）。授予、撤销中心管理员资格须通过受控运维命令（`ops:grant` / `ops:remove`）双人核验，并强制保留最后一位 `ACTIVE` 中心管理员；资格变更立即撤销目标账号全部会话和授权。
- **统一密码策略**：全环境统一要求 **8 至 128 个 Unicode 码点**（不再区分本地 6 字符或标准 15 字符），允许粘贴、空格和密码管理器，拒绝全空白以及 `AUTH_PASSWORD_BLOCKLIST` 收录的常见/已泄露密码，不截断输入。密码采用版本化 Argon2id 编码。登录失败返回统一提示「登录失败，请检查账号和密码」，按账号及来源分别限流，避免永久锁死账号。密码明文与哈希禁止写入日志、链接或审计详情。

## 3. 首次登录与跨系统访问

```mermaid
sequenceDiagram
  actor U as 员工浏览器
  participant A as 系统 A Vue
  participant AR as 系统 A API
  participant C as 认证中心
  participant B as 系统 B Vue
  participant BR as 系统 B API
  U->>A: 访问受保护页面
  A->>A: 保存本站目标路径并创建 state、nonce、PKCE verifier
  U->>C: 授权码流程，携带 PKCE、state、nonce
  C-->>U: 显示中心登录页
  U->>C: 提交账号、密码和 CSRF 令牌
  C-->>U: 身份通过后 303 返回保存的授权请求
  U->>C: 恢复原授权上下文
  C->>C: 校验会话并检查 A 的准入
  C-->>U: 302 到 A 的已登记回调
  U->>A: code、state
  A->>C: 提交授权码换码表单（含 client_id 和 code_verifier）
  C-->>A: access_token、refresh_token、ID Token
  A->>AR: Authorization: Bearer access_token
  AR->>AR: 本地验证 JWT，核对 A 的受众、作用域与业务权限
  opt 敏感操作
    AR->>C: 用 A 的服务端凭据内省同一枚 JWT
    C-->>AR: 返回有效状态和授权信息，无法确认时拒绝执行
  end
  AR-->>A: 全部检查通过才执行业务并返回结果，否则返回错误
  U->>B: 打开系统 B
  B->>B: 创建独立 state、nonce、PKCE verifier
  U->>C: 携带中心自己的登录 Cookie
  C->>C: 复用中心会话，单独检查 B 准入
  alt 允许进入 B
    C-->>U: 302 到 B 的回调
    U->>B: B 自己的 code、state
    B->>C: B 公共客户端独立换码
    C-->>B: B 的 access_token、refresh_token、ID Token
    B->>BR: Authorization: Bearer access_token
    BR->>BR: 普通查询仅做 JWT 本地校验和 B 的业务授权
    BR-->>B: 返回获准查看的数据
  else 没有 B 的准入
    C-->>U: 对有效回调返回 access_denied
    U->>B: 展示未获准入，不循环跳转
  end
```

各标签页独立保存一次性授权事务，按 `state` 匹配本站、回调和原始相对路径。中心登录页使用独立的短期 `flowId` 绑定当前浏览器和保存的授权请求，多标签页不共用可覆盖的返回地址。登录成功后轮换会话 ID，保留同浏览器其他未完成的授权请求。`code` 仅短暂出现在精确登记的回调 URL，回调页先取参并清除地址栏查询参数，再换码。响应头使用 `Referrer-Policy: no-referrer` 和 `Cache-Control: no-store`。

## 4. 会话与撤销

下列数值为服务端强制执行的设计初值：

| 对象 | 初值 | 规则 |
| --- | --- | --- |
| 授权请求 / 授权码 | 5 分钟 / 60 秒 | 绑定客户端与浏览器请求，授权码一次性消费 |
| 中心会话 | 最长 8 小时 | 每次登录生成独立逻辑会话，同一浏览器的系统共享该次登录 |
| 访问令牌 / ID Token | 10 分钟 / 5 分钟 | 均为签名 JWT。API 只接受访问令牌，ID Token 仅供客户端验证登录结果 |
| 刷新令牌 | 最长至本次中心会话结束 | 为公共客户端启用轮换和重用检测；每个系统的授权链相互独立 |

### 业务请求校验分层

| 请求类型 | 服务端处理 | 认证中心不可达时 |
| --- | --- | --- |
| 普通操作，如查看本人非敏感列表 | 使用可信 JWKS 公钥本地验证 JWT，核对 scope、角色及数据范围 | 有可用可信公钥且全部本地检查通过时继续处理 |
| 敏感操作，如审批、变更权限、导出敏感资料 | 完成上述检查后，在写入或返回敏感数据前用同一枚 JWT 调用 `POST /oauth2/introspect` | 无法确认授权时返回 503，禁止执行操作或返回敏感数据 |

未分类的受保护业务操作默认按敏感处理。浏览器不能指定或降低级别。中心受保护 API 在进程内直接复用同一实时状态检查服务。

### 续期和撤销影响范围

中心提交撤销后，相关刷新请求和敏感操作在下一次实时检查时立即拒绝；普通业务 API 的旧 JWT 最多延续至 `exp`（不超过 10 分钟）。访问令牌临近过期时，前端串行提交刷新令牌并原子替换内存令牌对；检测到旧刷新令牌重用时，立即撤销整条授权链并要求重新走授权码流程。

| 操作 | 影响范围 | 处理结果 |
| --- | --- | --- |
| 退出当前系统 | 当前中心会话下该 SPA 的全部授权链 | 前端暂停刷新、提交最新刷新令牌撤销并清空内存令牌；同源标签页经 BroadcastChannel 同步清空；保留中心 SSO 会话及其他系统 |
| 退出当前浏览器所有系统 | 当前中心会话及全部关联授权 | 跳转中心 `/sign-out` 确认页，提交受 CSRF 保护的 `POST /api/v1/logout`，其他设备会话不受影响 |
| 撤销系统 B 准入 | 该用户在 B 的全部设备 | 撤销 B 的授权链，A 不受影响；重新授予准入不恢复旧授权链 |
| 本人改密、管理员改密、停用账号 | 该用户全部设备、全部系统 | 撤销全部中心会话与授权链，拒绝续期，旧令牌内省返回 `active=false`（停用同时撤销全部准入并保留原密码凭据） |
| 停用接入系统 | 该系统全部用户 | 拒绝新授权、续期和内省，保留用户准入记录 |

## 5. 异常、限流与审计保障

- **错误语义**：缺失/无效 Bearer 令牌返回 401；有效身份但无权限返回 403 并停止循环登录；依赖不可用返回 503 且敏感操作不降级为本地验签。
- **签名密钥轮换**：公钥缓存初值 5 分钟。常规轮换先发布新公钥、等待至少一个缓存周期再切换签名；私钥泄露时立即禁用 `kid`、清空资源服务器缓存并撤销该 `kid` 签发的授权链。
- **中心 Cookie**：`__Host-ac` 设置 `Secure`、`HttpOnly`、`SameSite=Lax`、`Path=/`，不设 Domain，服务端强制 8 小时绝对上限。登录与退出使用同源 CSRF 校验。

### 限流与审计

按环境隔离，使用 Redis 原子固定窗口计数（来源使用可信代理解析地址，账号/令牌键用服务端 `AUTH_HMAC_KEY` 做 HMAC，未知账号一视同仁）。

| 场景 | 限制 | 超限处理 |
| --- | --- | --- |
| 登录、本人改密 | 每场景每账号 15 分钟 5 次失败，每来源 15 分钟 30 次失败 | 返回 429 与 `Retry-After`，不永久锁号 |
| 管理员修改员工密码 | 每目标账号每 15 分钟 10 次，每操作者每分钟 30 次 | 返回 429 与 `Retry-After`，拒绝本次修改 |
| 刷新令牌 | 每授权链每分钟 12 次，每客户端与来源组合每分钟 120 次 | 返回 429，不签发新令牌；已识别重用仍须优先撤销 |

Redis 不可用时受限流保护的请求返回 503。登录、建号、资料变更、本人改密、管理员改密、停用/恢复、准入、会话、系统与客户端变更、密钥轮换、刷新与重用撤销均写入脱敏审计。常规成功变更与审计同事务，失败/拒绝独立提交；紧急撤销与重用撤销审计写失败时通过 `ac_audit_retry` 保证撤销提交与异步补记。

## 设计依据

协议遵循 [OpenID Connect Core](https://openid.net/specs/openid-connect-core-1_0.html)、[OAuth 2.0 安全实践（RFC 9700）](https://www.rfc-editor.org/rfc/rfc9700.html)、[JWT 访问令牌规范（RFC 9068）](https://www.rfc-editor.org/rfc/rfc9068.html) 和 [RFC 7662](https://www.rfc-editor.org/rfc/rfc7662.html)。密码与会话管理参考 [NIST SP 800-63B](https://pages.nist.gov/800-63-4/sp800-63b.html) 与 [OWASP 会话管理](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html)。
