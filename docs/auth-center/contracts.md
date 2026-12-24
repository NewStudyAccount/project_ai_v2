# 认证中心接入契约 v1

[设计首页](README.md) · [登录流程](DESIGN.md) · [中心管理和页面接口 OpenAPI](contracts/openapi.yaml) · [联调清单](ACCEPTANCE.md)

## 注册业务系统

每套 Vue 应用注册一个 OAuth 公共客户端。认证中心的 Vue 管理界面也按公共客户端处理。客户端 ID 和回调地址可公开，不配置或下发客户端密钥。以下为业务系统示例地址。将实际配置名和接入状态记录在 `docs/<系统标识>/` 中。

| 配置 | 示例与限制 |
| --- | --- |
| 发行方 `issuer` | `https://auth.example.com`，客户端按配置发现元数据并严格校验 |
| 系统标识 / 客户端标识 | `system-a` / `system-a-web`，由中心登记并绑定 |
| API 受众 / 内省客户端 | `system-a-api` / `system-a-introspection`。业务后端使用独立机密客户端，凭据只保存在服务端 |
| 接口分类 | 在业务契约按方法和路径列出普通与敏感操作、所需 scope 和业务权限，未分类的受保护操作默认按敏感处理 |
| 回调地址 | `https://a.example.com/oauth/callback`，由 Vue 应用处理，精确登记 |
| 系统入口 | `https://a.example.com/`，员工工作台仅展示获准系统的已登记地址 |
| 客户端认证 | `none`，公共客户端；授权码流程强制 PKCE `S256` |
| 授权类型 | `authorization_code`、`refresh_token`，授权请求使用 `response_type=code` 和 PKCE `S256` |
| 作用域 | 业务 SPA 使用 `openid profile` 和 `<system_key>.api`，需要目录时另申请 `directory.read`。中心 SPA 使用 `openid profile center.api`，管理员操作另需 `center.admin`。业务角色和数据范围仍在本地判断，身份主键为 `(iss, sub)` |
| 客户端类型 | Vue 浏览器应用，不保存客户端密钥 |

### 登记、交付和变更

1. 管理员通过中心管理 API 创建停用的系统。`systemKey` 为不可改的小写英文标识，允许数字和单个连字符分隔，不得占用 `auth-center`。入口 URL 与回调须由管理员核验归属，使用 HTTPS，禁止用户信息、片段、通配符或开放重定向。回调另禁止查询参数和未编码的逗号。每个 SPA 登记 1 至 10 个回调，每个最多 512 字符。
2. 为同一系统创建唯一的业务 SPA 和至少一个资源服务器，对应类型为 `SYSTEM_SPA` 和 `RESOURCE_SERVER`。前者登记精确回调和本系统的 scope（必选 `openid`、`profile`、`<system_key>.api`，仅可加选 `directory.read`），后者只登记内省及可选的目录能力，禁止登录、换码及刷新。两类客户端 ID 全局唯一。`CENTER_SPA` 仅通过运维引导及受审计的配置命令维护，使用中心同源 `/oauth/callback`。
3. 将一次性生成的机密客户端密钥交付后端密钥库，配置 issuer、可信 JWKS、API 受众、SPA ID 白名单和内省凭据。SPA 只接收公开配置。先启用客户端，确保至少一对可用后再启用系统。系统停用期间允许配置，不能授权或访问目录。启用中的系统禁止停用唯一的 SPA 或最后一个资源服务器。要停用 SPA 先停用系统，要替换资源服务器先启用替代客户端。
4. 登记操作的敏感级别和本地权限，为联调账号分配准入，按[验收清单](ACCEPTANCE.md)核验两个系统隔离、续期、退出、撤销和异常。记录负责人、环境、回调、客户端标识、密钥引用名及联调结果，不记录密钥值。
5. 变更回调或范围时重新核验归属，撤销该 SPA 现有授权。密钥轮换只适用于资源服务器。提交后旧密钥立即失效，只有本次响应返回新密钥。先准备后端更新窗口，切换后验证内省和目录；需无中断时先启用另一机密客户端、切换并验证，再停用旧客户端。密钥响应丢失须重新轮换。

## 认证协议

协议端点按 [Spring Authorization Server 配置](https://docs.spring.io/spring-authorization-server/reference/configuration-model.html)实现，以下为约定地址。部署后按发行方发现文档核对。管理 API 使用单独的 OpenAPI 契约。

| 端点 | 调用方和行为 |
| --- | --- |
| `GET /.well-known/openid-configuration` | Vue 应用与 API 服务发现协议端点、发行方和公钥地址 |
| `GET /oauth2/jwks` | API 服务读取签名公钥，配置可信算法列表 |
| `GET /oauth2/authorize` | 浏览器顶层跳转。校验客户端、回调、准入和 PKCE，返回一次性授权码及原始 state |
| `POST /oauth2/token` | Vue 应用用 code、redirect_uri、code_verifier 换取 access token 和 refresh token；刷新时提交 refresh token |
| `POST /oauth2/introspect` | 敏感操作在 JWT 本地验证通过后，由业务后端追加实时检查，仅接受已认证的资源服务器 |
| `POST /oauth2/revoke` | SPA 提交 `client_id` 和当前 refresh token。中心核实绑定并撤销本次中心会话下该 SPA 的所有授权链，已签发 JWT 的本地验签结果不随之改变 |
| `GET /userinfo`、`POST /userinfo` | OIDC 客户端使用 access token 获取本次授权允许披露的标准用户声明；响应 `sub` 必须与 ID Token 的 `sub` 完全一致 |

- Vue 应用是公共客户端，使用授权码 + PKCE `S256`，生成随机 verifier，中心按 S256 验证。SPA 核对一次性 `state` 和 `nonce`。ID Token 由 OIDC 客户端验证签名、发行方、受众、有效期及 nonce。禁用隐式流程、密码授权和动态注册。
- [Spring Authorization Server 的 SPA 指南](https://docs.spring.io/spring-authorization-server/reference/guides/how-to-pkce.html)说明其默认不会向公共客户端签发 refresh token。本项目明确采用 SAS，并扩展令牌端点为 PKCE 公共客户端签发 refresh token。刷新请求必须带 `client_id`，服务端校验 refresh token 对应的注册客户端与该 ID 一致；不得要求或接受前端客户端密钥。公共客户端 refresh token 按[安全最佳实践](https://www.rfc-editor.org/rfc/rfc9700.html)轮换，检测旧令牌重用后撤销整条授权链，并检查用户、系统准入和绝对有效期。
- 业务系统通过 OIDC `profile` scope 和 `/userinfo` 获取最小必要的身份资料，身份主键为 `(iss, sub)`。首期标准声明映射为 `sub`、`name`（中心 `displayName`）和 `preferred_username`（中心规范化登录名）；登录名只用于展示/识别，不可替代 `sub`。不得把密码、管理员标记或其他系统的准入清单放入 UserInfo。UserInfo 只返回本次授权获准的声明。
- 状态校验、授权关联、公共客户端 refresh token 轮换/重用检测和级联撤销均为项目扩展。SPA 换码、刷新、撤销均使用表单编码且不带客户端密钥。标准错误沿用协议定义，禁止以普通 JSON 包装替换授权回调。
- API 请求使用 `Authorization: Bearer <access_token>`。前端将令牌保存在内存，不写入 Web Storage。跨系统退出使用顶层导航到中心 `GET /sign-out` 展示确认页，用户在中心同源提交 `POST /api/v1/logout`；GET 不改变任何授权状态。

### 请求字段与响应

以下授权请求使用查询参数，换码、刷新、撤销和内省使用 HTTPS 表单 POST。表中除标为可选的字段外均必填。拒绝重复参数。公共客户端的 `client_id` 用于标识和绑定，不能充当密钥。

| 请求 | 参数 | 成功结果 |
| --- | --- | --- |
| 授权 | `response_type=code`, `client_id`, `redirect_uri`, `scope`, `state`, `nonce`, `code_challenge`, `code_challenge_method=S256` | 302 返回登记回调，查询参数包含 `code` 和原 `state` |
| 换码 | `grant_type=authorization_code`, `client_id`, `code`, 原 `redirect_uri`, `code_verifier` | 200 返回令牌对和 `id_token` |
| 刷新 | `grant_type=refresh_token`, `client_id`, `refresh_token`，可选 `scope`，首期仅允许与原范围相同 | 200 返回新令牌对，若返回新 ID Token 也须按 OIDC 校验 |
| 撤销 | `client_id`, `token`（当前刷新令牌），可选 `token_type_hint=refresh_token` | 200 空响应。未知、已消费或已撤销令牌同样返回 200，不泄露状态。归属不符不得撤销，返回 400 `invalid_request` |
| UserInfo | GET 或 POST 均使用 `Authorization: Bearer`，不在 URL 或表单放令牌 | 200 JSON，`sub` 必返，获准 `profile` 后返回 `name` 和 `preferred_username` |

令牌响应为 JSON，包含 `access_token`、`refresh_token`、`token_type`、`expires_in`、`scope` 及上述 OIDC 字段。响应头包含 `Cache-Control: no-store` 和 `Pragma: no-cache`。刷新发生网络超时或响应丢失时丢弃旧令牌对，按[异常流程](DESIGN.md)重新授权。旧刷新令牌再次提交至刷新端点触发整链撤销，撤销端点重复提交则幂等处理。

授权请求的客户端或回调不可信时在中心直接拒绝，其他授权错误仅向已核验的回调返回 `error` 和原 `state`。OAuth 端点按标准使用 `error` 和可选的安全 `error_description`。缺参用 `invalid_request`，授权码失效、PKCE 失败、刷新失效或重用用 `invalid_grant`，范围错误用 `invalid_scope`，准入拒绝用 `access_denied`。机密客户端认证失败返回 401 `invalid_client`。UserInfo 按 Bearer 规则返回 401 或 403 和 `WWW-Authenticate`。协议错误不套用业务错误体。

### 浏览器边界

- 每次授权创建独立的 `state`、`nonce` 和随机 verifier（43–128 个 RFC 7636 允许的字符）。按标签页暂存在 sessionStorage 中，5 分钟内一次性取出，成功或失败均清除。仅授权码允许短暂出现在回调 URL，收到后立即清理地址栏。令牌始终只存内存。
- 发现文档、JWKS、令牌、撤销及 UserInfo 按已启用 SPA 的精确来源允许 CORS，限定上述方法及 OPTIONS、`Content-Type` 和 `Authorization`，响应 `Vary: Origin`，禁止跨域 Cookie。换码、刷新及撤销时核对来源与对应客户端，UserInfo 按令牌的客户端检查来源。授权端点只接受顶层导航流程。
- 中心页面和管理接口仅同源，表单登录提交 `_csrf`，恢复授权还须带 `flowId`。退出使用 `X-CSRF-TOKEN`，登录轮换会话后重新获取 CSRF 令牌。内省和目录仅服务端调用，禁止浏览器跨域访问。日志、代理和链路跟踪须过滤凭据请求头、查询参数及敏感表单。

## JWT 访问令牌与本地校验

换码和续期均签发短期签名 JWT 作为 `access_token`，`token_type` 为 `Bearer`，`expires_in` 为实际剩余秒数。SPA 据此安排续期。高熵随机串 `refresh_token` 仅提交给中心的令牌或撤销端点。业务 API 拒绝 ID Token 和 refresh token。

| 字段 | 首期签发与校验约定 |
| --- | --- |
| 头部 `typ`、`alg`、`kid` | 仅接受 `typ=at+jwt` 和 `alg=RS256`。从配置的可信发行方 JWKS 按 `kid` 选择签名公钥 |
| `iss`、`sub`、`jti` | 精确匹配登记的 HTTPS 发行方，主体为稳定用户 ID，每次签发生成唯一的令牌 ID，均为非空字符串 |
| `aud`、`client_id` | `aud` 为字符串数组，只包含本次目标 API 和按需授予的 UserInfo 受众。业务受众为 `<system_key>-api`，中心 API 为保留值 `auth-center-api`。要求包含本 API 受众且 `client_id` 是获准调用它的 SPA 标识 |
| `scope` | 空格分隔的获准范围字符串。业务 API 要求对应系统的 API scope，另按操作检查权限。令牌中不放业务角色、个人资料或管理员标记 |
| `iat`、`exp`、可选 `nbf` | UTC Unix 秒。检查签发时间、有效起点与截止时间，限制寿命不超过[会话规则](DESIGN.md)规定的上限。各节点同步时钟，首期到达 `exp` 即拒绝，不另加过期宽限 |

资源服务器先验证令牌类型、签名和必填声明，再按 `(iss, sub)` 判断本地权限和数据范围。普通请求到此即可执行。校验失败不得转交内省尝试放行。公钥可缓存，遇到未知 `kid` 时受限地刷新可信 JWKS 一次。成功刷新后仍无匹配密钥则返回 401，缺少可用公钥且刷新失败则返回 503。拒绝从令牌指定的任意地址加载密钥。

申请并获准 `openid` 时，中心在 `aud` 中加入发现文档的 `userinfo_endpoint`。UserInfo 验证 JWT 签名及声明，核对自身受众、相应 scope 和实时授权状态。该受众不授予中心管理权限。ID Token 的受众是 SPA 客户端，与 API 访问令牌分开校验。

## 敏感操作内省

业务后端在执行敏感操作前通过 HTTPS 调用 `POST /oauth2/introspect`，用 `client_secret_basic` 认证本系统的资源服务器。请求为 `application/x-www-form-urlencoded`，必填 `token` 为本次已验签的完整 JWT，可选 `token_type_hint=access_token`。每次敏感请求独立查询，禁止缓存结果或退回仅验签。

中心验证令牌、指纹、调用方与受众的绑定，并检查当前会话、授权链、用户、系统、签发客户端及准入状态。响应为 JSON，使用 `Cache-Control: no-store`。以下字段是本项目对 [RFC 7662](https://www.rfc-editor.org/rfc/rfc7662.html) 的接入约定。

| 检查结果 | 业务 API 行为 |
| --- | --- |
| 200 且 `active=true` | 将 `iss`、`sub`、`aud`、`client_id`、`jti`、`scope`、`exp` 与同一 JWT 比对，类型同上，受众和范围按集合比对。一致且本地授权通过才执行 |
| 200 且仅返回 `{"active":false}` | 令牌过期、撤销或不属于调用系统，业务 API 返回 401，不披露主体资料 |
| 内省客户端认证失败（中心返回 401）、超时、非预期响应或字段缺失及不一致 | 业务 API 返回 503，记录脱敏故障，禁止业务写入或返回敏感信息。前端保留重试入口，不触发重新登录 |

业务 API 对缺失或无效的 JWT 返回 401，对有效身份但 scope、业务权限或数据范围不足返回 403。任何失败均不自动重放写操作。

## 中心页面与管理接口

[OpenAPI 3.1.1](contracts/openapi.yaml) 描述用户生命周期和认证中心管理 API。版本号为设计草案，未部署。首期不开放用户自主注册，管理员创建待激活账号；业务系统使用上面的 OIDC 协议端点和 UserInfo，不调用管理接口完成 SSO。

- `/api/v1/me` 及其子路径和 `/api/v1/admin/**` 校验中心 SPA、中心 API 受众、`center.api` 及实时状态。管理接口还需 `center.admin` 和当前管理员资格。只给当前管理员签发管理范围，普通用户请求时移除该范围并在令牌响应中给出实际范围。权限变更时撤销旧会话。
- `GET /api/v1/me` 返回本人资料和已获准且启用的系统。本人和管理员编辑资料均须传最新 `version`，仅可写展示名、允许来源的 HTTPS 头像 URL、邮箱和电话。省略表示保留，允许清空的字段用 null。联系方式仅作资料。客户端提交前去除登录名和展示名首尾空白。创建时登录名须符合 OpenAPI 格式，服务端再规范化存储。展示名由服务端再次去除首尾空白，展示名不可为空。本人改密须验证原密码。管理员不得代设密码。
- 管理员可查看用户列表及详情，只能对普通账号执行资料修改、发码、启停、准入变更及管理端会话操作。新建账号无密码，`pendingPurpose` 区分首次激活和密码重置，按[账号生命周期](DESIGN.md)发码。恢复停用账号后须重新分配准入。禁止通过普通管理接口向本人提权。
- 会话列表只返回有效逻辑会话及脱敏设备信息。本人可按逻辑 ID 退出指定设备或全部设备，管理员可强制撤销普通账号会话。撤销当前会话后页面清空内存令牌，中心通过过期的 `Set-Cookie` 清除对应 Cookie，远端浏览器下次中心交互清理失效 Cookie。跨用户请求返回 404。授权范围内重复撤销已关闭会话返回 204。退出当前浏览器的同源确认接口另按 Cookie 与 CSRF 校验。
- 审计按时间、操作者、动作和结果过滤。默认结束时间为当前 UTC 时间，默认开始时间为结束前 24 小时。后续游标固定初次时间区间。范围必须大于 0 且不超过 31 天。只返回脱敏摘要，禁止公开原始载荷。

### 业务系统用户目录

默认关闭。业务后端先完成本系统的敏感操作校验及人员查询权限判断，然后调用 `/api/v1/directory/users` 下的查询接口。中心要求同一次请求同时具备以下凭据。

1. `Authorization: Basic` 使用已开启目录能力的 `RESOURCE_SERVER` 服务端凭据，确定系统范围。
2. `X-User-Access-Token` 携带本次用户的原始 JWT。中心实时复核用户、会话、准入、SPA 归属、API 受众、本系统 API scope 和 `directory.read`，不得跨系统代查。该头与 Basic 头全部脱敏。上游调用超时或机密凭据失效按依赖故障处理。

列表仅显示本系统已获准的 `ACTIVE` 用户，按稳定 ID 升序分页。单查不可见和不存在统一 404，批量查询只返回可见条目，最多 100 个不同 ID。仅返回 `id` 和 `displayName`。调用方不可指定系统、查询其他系统或获取密码、联系方式和管理员标识。业务历史记录按需保存操作当时的展示名快照。用户停用或撤销准入后不再通过目录返回，历史记录没有快照时用“不可用用户”展示。

目录客户端 Basic 认证失败时中心返回 401 `AUTHENTICATION_FAILED`，业务后端映射为 503，禁止触发用户重新登录。用户 JWT 失效返回 401 `INVALID_TOKEN`，未开目录或 scope 不足返回 403。中心拒绝目录请求时不得向调用方披露不可见人员。

### 通用写入与错误

所有页面、管理和目录响应使用 `Cache-Control: no-store`。JSON 时间为 UTC RFC 3339，ID 为字符串，版本为非负整数。分页首请求省略 `cursor`，`limit` 默认 20、范围 1–100。游标不可篡改，绑定调用者、系统、排序及过滤条件，末页省略 `nextCursor`。用户准入矩阵按系统标识排序，按首期登记系统全量返回。

系统与客户端路径中的 `id` 是内部 ID，用户准入路径使用 `systemKey`。新建按规范化登录名、系统标识或客户端 ID 判重，冲突 409。资料、状态、准入、发码、客户端配置及密钥轮换按各自最新版本条件更新。先检查版本，对相同状态或相同准入的有效请求幂等返回 204，无变化不递增。首次准入创建使用版本 0。版本冲突重新读取，不自动重放。会话撤销按范围幂等，改密和激活分别靠原凭据和一次性码进行并发保护。发码或轮换丢失响应时重新读取对象版本，由操作者确认后再发起新操作。

| HTTP | 业务 `code` | 客户端处理 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST`、`INVALID_CODE`、`PASSWORD_REJECTED` | 修正输入，验证码或密码校验失败使用统一提示，避免暴露账号状态 |
| 401 | `AUTHENTICATION_FAILED`、`INVALID_TOKEN` | 登录凭据错误时提示重试，访问令牌失效时清空令牌并重新授权 |
| 403 | `ACCESS_DENIED` | 提示无权或请求来源不合法，禁止循环登录 |
| 404 | `NOT_FOUND` | 提示资源不可用 |
| 409 | `VERSION_CONFLICT`、`STATE_CONFLICT`、`DUPLICATE_KEY` | 刷新数据或修正重复标识 |
| 429 | `RATE_LIMITED` | 按 `Retry-After` 等待 |
| 500 / 503 | `INTERNAL_ERROR` / `DEPENDENCY_UNAVAILABLE` | 展示追踪号及稍后重试入口 |

业务错误 JSON 统一包含 `code`、`message`、`traceId`。登录表单导航可返回对应 HTML 错误页。OAuth/OIDC 错误和 204 空响应不使用该结构。
