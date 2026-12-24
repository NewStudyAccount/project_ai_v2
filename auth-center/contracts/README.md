# 认证中心接入契约 v1

[设计首页](../README.md) · [登录流程](../DESIGN.md) · [中心管理和页面接口 OpenAPI](openapi/openapi.yaml) · [联调清单](../ACCEPTANCE.md)

## 注册业务系统

一个环境一个客户端，首期仅支持有 Java 后端的内部 Web 系统。以下为示例地址。将实际配置名和接入状态记录在业务系统说明中。密钥由运维通过安全渠道注入。

| 配置 | 示例与限制 |
| --- | --- |
| 发行方 `issuer` | `https://auth.example.com`，客户端按配置发现元数据并严格校验 |
| 系统标识 / 客户端标识 | `system-a` / `system-a-web`，由中心登记并绑定 |
| 回调地址 | `https://a.example.com/login/oauth2/code/center`，由业务后端处理，精确登记 |
| 系统入口 | `https://a.example.com/`，员工工作台仅展示获准系统的已登记地址 |
| 客户端认证 | `client_secret_basic`，仅在服务端使用，认证失败拒绝请求 |
| 授权类型 | `authorization_code`、`refresh_token`，授权请求使用 `response_type=code` 和 PKCE `S256` |
| 作用域 | `openid`，业务授权在本地获取。身份主键为 `(iss, sub)` |
| Spring 客户端注册名 | `center`，登录入口为本站 `/oauth2/authorization/center` |

## 认证协议

协议端点按 [Spring Authorization Server 配置](https://docs.spring.io/spring-authorization-server/reference/configuration-model.html)实现，以下为约定地址。部署后按发行方发现文档核对。管理 API 使用单独的 OpenAPI 契约。

| 端点 | 调用方和行为 |
| --- | --- |
| `GET /.well-known/openid-configuration` | 业务后端发现协议端点、发行方和公钥地址 |
| `GET /oauth2/jwks` | 业务后端读取签名公钥，配置可信算法列表 |
| `GET /oauth2/authorize` | 浏览器顶层跳转。校验客户端、回调、准入和 PKCE，返回一次性授权码及原始 state |
| `POST /oauth2/token` | 业务后端用 code、redirect_uri、code_verifier 换码，或使用刷新令牌续期 |
| `POST /oauth2/introspect` | 业务后端验证本客户端的访问令牌。只接受已认证客户端，拒绝跨客户端查询 |
| `POST /oauth2/revoke` | 业务后端退出时撤销授权。中心扩展为同步撤销同一授权的访问令牌与刷新令牌 |

- 在 Spring Security 机密客户端中[显式启用 PKCE](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/client/authorization-grants.html)。业务后端保存并核对一次性 `state`、`nonce` 和 PKCE verifier。ID Token 需验证签名、发行方、受众、有效期及 nonce。首期单一受众，禁用隐式流程、密码授权与动态注册。
- 访问令牌为引用令牌。内省成功时返回 `active=true`、`sub`、`client_id`、`scope`、`exp`。`exp` 为 Unix 秒。业务后端必须比对当前本地会话的主体和客户端。过期、撤销、错误客户端归属统一返回 `{"active":false}`。客户端认证失败返回 401，按服务配置故障处理，不能让用户反复登录。
- 状态校验、授权与会话关联、刷新复用检测和级联撤销均为项目扩展。服务端令牌调用使用表单编码，客户端凭据通过认证头发送。标准错误沿用协议定义，禁止以普通 JSON 包装替换授权回调。
- 本地退出由各业务后端处理。跨系统退出使用顶层导航到中心 `GET /sign-out` 展示确认页，用户在中心同源提交 `POST /api/v1/logout`。GET 不改变任何会话状态。

## 中心页面与管理接口

[OpenAPI 3.1.1](openapi/openapi.yaml) 描述中心自身网页的会话、账号和准入接口。版本号为设计草案，未部署。业务系统使用上面的协议端点，不调用管理接口完成 SSO。

1. 中心 Vue 与中心后端同源。先取 `GET /api/v1/csrf`，JSON 写请求携带 `X-CSRF-TOKEN`，登录表单使用隐藏字段 `_csrf`。登录或退出后重新获取。浏览器登录使用标准表单导航并以 303 返回中心保存的授权请求或工作台。登录失败时表单页面展示统一错误，JSON 客户端按契约处理错误体。
2. 用户前往 `GET /api/v1/me` 获取身份和允许进入的系统。展示列表不能代替服务端准入校验。管理员经 `/api/v1/admin/` 管理普通账号、发码、停用与准入。名单采用游标分页。写操作检查最新版本和目标状态，禁止借由这些接口修改管理员凭据、账号状态或管理标志。
3. 业务回调、当前业务用户、业务菜单、本地退出等接口归各系统的 `contracts/`。中心不提供通用业务权限同步接口。
4. 页面接口统一使用 `Cache-Control: no-store`。错误体包含 `code`、`message` 和 `traceId`。401 表示缺少有效会话，403 表示无权或 CSRF 校验失败，409 表示状态冲突，429 需等待，503 允许用户稍后重试。
