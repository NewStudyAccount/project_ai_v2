# 认证中心接入契约 v1

[设计首页](README.md) · [交互原型](prototype/index.html) · [登录流程](DESIGN.md) · [中心管理和页面接口 OpenAPI](contracts/openapi.yaml) · [联调清单](ACCEPTANCE.md)

> **兼容与变更说明**：对外 OAuth 2.0 / OIDC 协议端点、JWT 声明、敏感操作实时内省、UserInfo 与双凭据业务用户目录契约保持完全兼容（`scaffold-app` 等业务系统无需调整协议接入代码）。中心页面与管理接口已全面移除激活（`/api/v1/activate`、`/activation-codes`）与密码重置码流程，统一全环境密码策略为 **8 至 128 个字符**，新增「建号直设初始密码」与「管理员直接修改普通员工密码」接口。

## 注册业务系统

每套 Vue 应用注册一个 OAuth 公共客户端（无密钥）。认证中心自身 Vue 界面（`CENTER_SPA`）通过 `init.sql` 或外部受控初始化脚本预置。业务系统实际配置名和接入状态记录在 `docs/<系统标识>/`。

| 配置 | 示例与限制 |
| --- | --- |
| 发行方 `issuer` | `https://auth.example.com`，客户端按配置发现元数据并严格校验 |
| 系统标识 / 客户端标识 | `system-a` / `system-a-web`，由中心登记并绑定 |
| API 受众 / 内省客户端 | `system-a-api` / `system-a-introspection`。业务后端使用独立机密客户端，凭据只保存在服务端 |
| 接口分类 | 在业务契约按方法和路径列出普通与敏感操作、所需 scope 和业务权限，未分类的受保护操作默认按敏感处理 |
| 回调地址 | `https://a.example.com/oauth/callback`，由 Vue 应用处理，精确登记 |
| 系统入口 | `https://a.example.com/`，员工工作台仅展示获准且启用系统的已登记地址 |
| 客户端认证 | `none`，公共客户端；授权码流程强制 PKCE `S256` |
| 授权类型 | `authorization_code`、`refresh_token`，授权请求使用 `response_type=code` 和 PKCE `S256` |
| 作用域 | 业务 SPA 使用 `openid profile` 和 `<system_key>.api`，需要目录时另申请 `directory.read`。中心 SPA 使用 `openid profile center.api`，管理员操作另需 `center.admin`。业务角色和数据范围仍在本地判断，身份主键为 `(iss, sub)` |

### 登记、交付和变更

1. 管理员通过管理后台创建停用状态的业务系统。`systemKey` 为不可改的小写英文标识，允许数字和单个连字符分隔，不得占用 `auth-center`。入口 URL 与回调须核验归属并使用 HTTPS，禁止用户信息、片段、通配符或开放重定向；回调另禁止查询参数与未编码逗号。每个 SPA 登记 1 至 10 个回调，每个最多 512 字符。
2. 为同一系统创建唯一的 `SYSTEM_SPA` 与至少一个 `RESOURCE_SERVER`。两类客户端 ID 全局唯一。`CENTER_SPA` 由 `init.sql` 或外部受控脚本预置，使用中心同源 `/oauth/callback`，管理 API 不允许修改或停用。
3. 将一次性生成的资源服务器密钥交付后端密钥库；先启用客户端，确保至少一对可用后再启用系统。启用中的系统禁止停用唯一 SPA 或最后一个资源服务器。
4. 变更 SPA 回调或范围时撤销该 SPA 现有授权。资源服务器密钥轮换提交后旧密钥立即失效，仅本次响应返回新密钥；无中断切换需先启用另一机密客户端并验证后再停用旧客户端。

## 认证协议（对外保持兼容）

| 端点 | 调用方和行为 |
| --- | --- |
| `GET /.well-known/openid-configuration` | Vue 应用与 API 服务发现协议端点、发行方和公钥地址 |
| `GET /oauth2/jwks` | API 服务读取签名公钥，配置可信算法列表 |
| `GET /oauth2/authorize` | 浏览器顶层跳转。校验客户端、回调、准入和 PKCE `S256`，返回一次性授权码及原 `state` |
| `POST /oauth2/token` | Vue 应用用 `code`、`redirect_uri`、`code_verifier` 换取 `access_token`、`refresh_token` 与 `id_token`；刷新时提交 `client_id` 和 `refresh_token` |
| `POST /oauth2/introspect` | 敏感操作在 JWT 本地验证通过后由业务后端追加实时检查，仅接受已认证的 `RESOURCE_SERVER` |
| `POST /oauth2/revoke` | SPA 提交 `client_id` 与当前刷新令牌，撤销当前中心会话下该 SPA 的全部授权链 |
| `GET /userinfo`、`POST /userinfo` | 使用 `Authorization: Bearer` 获取本次授权允许披露的 `sub`、`name`、`preferred_username` |

- Vue 应用是公共客户端，强制授权码 + PKCE `S256`，刷新令牌采用轮换 + 旧令牌重用整链撤销，禁用隐式流程、密码授权与动态注册。
- 前端令牌仅保存在内存，禁止落入 `localStorage`、`sessionStorage`、URL 或日志。发现、JWKS、令牌、撤销与 UserInfo 按已启用 SPA 的精确来源开放 CORS（`Vary: Origin`，禁跨域 Cookie）。
- 中心页面与管理接口仅同源；表单登录提交 `_csrf`（恢复授权另带 `flowId`），全局退出由 `/sign-out` 页面同源提交 `POST /api/v1/logout` 并携带 `X-CSRF-TOKEN`。

### 请求字段与协议错误

| 请求 | 必填参数 | 成功结果 |
| --- | --- | --- |
| 授权 | `response_type=code`, `client_id`, `redirect_uri`, `scope`, `state`, `nonce`, `code_challenge`, `code_challenge_method=S256` | 302 返回已登记回调，带 `code` 与原 `state` |
| 换码 | `grant_type=authorization_code`, `client_id`, `code`, `redirect_uri`, `code_verifier` | 200 JSON 令牌对与 `id_token`（`Cache-Control: no-store`） |
| 刷新 | `grant_type=refresh_token`, `client_id`, `refresh_token`（可选相同 `scope`） | 200 返回新令牌对 |
| 撤销 | `client_id`, `token`（可选 `token_type_hint=refresh_token`） | 200 空响应（归属不符返回 400 `invalid_request`） |
| UserInfo | `Authorization: Bearer <access_token>` | 200 JSON（`sub` 必返，含 `profile` 时返 `name`、`preferred_username`） |

协议端点沿用标准 OAuth/OIDC 错误格式（`invalid_request`、`invalid_grant`、`invalid_scope`、`access_denied`、`invalid_client`），不套用业务 JSON 错误体。

## JWT 访问令牌与敏感操作内省

- **JWT 声明**：头部仅接受 `typ=at+jwt` 与 `alg=RS256`，按 `kid` 从可信 JWKS 验签；校验 `iss`、`sub`（18 位字符串）、`jti`、`aud`（`<system_key>-api` 或 `auth-center-api`，含 `openid` 时加 `userinfo_endpoint`）、`client_id`、`scope`、`iat`/`exp`（到达 `exp` 即拒绝，无宽限）。令牌中不放业务角色、个人资料或管理员标记。
- **敏感操作内省**：业务后端通过 `client_secret_basic` 调用 `POST /oauth2/introspect`（传完整 JWT），`active=true` 时核对 `iss`、`sub`、`aud`、`client_id`、`jti`、`scope`、`exp` 一致后才执行；`active=false` 返回 401；内省认证失败、超时或字段不一致返回 503，禁止降级为仅本地验签。

## 中心页面与管理接口

完整路径、请求体和响应体以 [OpenAPI 3.1.1](contracts/openapi.yaml) 为准。

- **鉴权**：`/api/v1/me/**` 与 `/api/v1/admin/**` 校验中心 SPA、受众 `auth-center-api`、`center.api` 及进程内实时授权；管理接口另须 `center.admin` 与当前管理员资格。
- **账号管理**：
  - `GET /api/v1/admin/users` 支持按关键词 `q`（展示名/登录名/18 位 ID）、状态 `status`（`ACTIVE`/`DISABLED`）、账号类型 `isAdmin` 筛选，返回游标分页列表与状态汇总计数 `summary`。
  - `POST /api/v1/admin/users` 创建普通员工即 `ACTIVE`。`passwordMode=MANUAL` 时提交 `password`（8–128 字符且通过禁用清单校验）；`passwordMode=GENERATED` 时由服务端生成强密码并在 201 响应的 `initialPassword` 中一次性返回。可选传 `initialSystemKeys` 同事务授予初始系统准入。
  - `PUT /api/v1/admin/users/{userId}/password` 允许管理员直接为普通员工设置新密码（`MANUAL` 或 `GENERATED`），同事务更新凭据、递增版本、强制撤销其全部设备会话与授权，保留准入；仅 `GENERATED` 模式在 200 响应中一次性返回 `generatedPassword`。
  - `PUT /api/v1/admin/users/{userId}/status` 在 `ACTIVE` 与 `DISABLED` 之间切换。停用保留密码凭据并撤销全部准入、会话与授权；恢复直接变回 `ACTIVE`，可用原密码登录，历史准入不自动恢复。
  - 管理员对自身资料与密码的修改均走 `/api/v1/me` 与 `/api/v1/me/password`，普通管理接口拒绝目标为管理员的写操作。
- **系统、客户端与审计检索**：系统与客户端列表支持按关键词、状态（及用途/所属系统）筛选；审计查询默认最近 24 小时、最长 31 天，支持按 `q`、`actorUserId`、`action`、`result` 筛选并返回脱敏 `safeDetails`。

### 业务系统用户目录（对外保持兼容）

默认关闭。业务后端完成本地权限检查后携带双重凭据调用 `/api/v1/directory/users`（列表、单查、批量最多 100 个 ID）：
1. `Authorization: Basic`（已启用目录能力的 `RESOURCE_SERVER` 凭据）；
2. `X-User-Access-Token`（本次用户原始 JWT，须具本系统 API scope 与 `directory.read`）。

仅返回本系统已获准的 `ACTIVE` 用户的 `id`（18 位字符串）与 `displayName`，单查不可见/不存在统一 404，批量忽略不可见项。

### 通用写入、18 位 ID 与错误码

- 中心生成的全部内部 ID（用户、系统、客户端内部 ID、逻辑会话、审计事件）按 OpenAPI `RecordId`（`^[1-9][0-9]{17}$`）以 JSON 字符串传输，拒绝无引号数字或长度不符（返回 400）。
- 所有响应均带 `Cache-Control: no-store`，时间统一 UTC RFC 3339。写操作按 `version` 乐观并发控制，相同目标状态幂等返回 204 不递增版本。

| HTTP | 业务 `code` | 客户端处理 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST`、`PASSWORD_REJECTED` | 修正输入或按统一密码策略调整密码 |
| 401 | `AUTHENTICATION_FAILED`、`INVALID_TOKEN` | 凭据错误提示重试；令牌失效清空内存令牌并重新授权 |
| 403 | `ACCESS_DENIED` | 提示无权或来源不合法，禁止循环登录 |
| 404 | `NOT_FOUND` | 提示资源不可用 |
| 409 | `VERSION_CONFLICT`、`STATE_CONFLICT`、`DUPLICATE_KEY` | 刷新最新数据或修正重复标识 |
| 429 | `RATE_LIMITED` | 按 `Retry-After` 等待 |
| 500 / 503 | `INTERNAL_ERROR` / `DEPENDENCY_UNAVAILABLE` | 展示 `traceId` 与稍后重试入口 |

业务错误 JSON 统一包含 `code`、`message`、`traceId`。
