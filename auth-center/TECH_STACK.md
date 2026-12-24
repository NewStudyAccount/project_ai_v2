# 统一认证技术栈与配置

[全项目固定版本](../TECH_STACK.md) · [架构与会话规则](DESIGN.md) · [接入契约](contracts/README.md) · [验收清单](ACCEPTANCE.md)

本页说明认证中心和业务系统各自如何使用技术栈。所有 Maven 坐标与固定版本见根目录版本表第 2.4 节。下列配置是设计示例，工程初始化后再写入各系统配置文件。

## 1. 按应用分工

| 应用 | 主要组件 | 应用需要实现的行为 |
| --- | --- | --- |
| 认证中心后端 | Spring Authorization Server、Spring Security、MyBatis-Plus | 账号激活、登录、系统准入、授权发放、内省、撤销与审计 |
| 认证中心前端 | Vue、TypeScript、Vue Router、原生表单与 Fetch | 登录、一次性激活、工作台、账号及准入管理 |
| 业务系统后端 | Spring Security OAuth2 Client、Spring Session | 发起 OIDC 登录、验证身份、管理本站会话、调用中心内省、执行本地授权 |
| 业务系统前端 | Vue、TypeScript、Fetch | 跳转本站登录入口，展示本站菜单，区分未登录、无权限和服务故障 |

第一方 Web 应用采用同源部署。中心与业务系统分别使用自己的站点、Cookie、客户端配置和 Redis 命名空间。Nacos 管理服务发现和环境配置，OIDC 发行方固定为外部 HTTPS 地址。配置中只保留密钥引用，敏感值由部署环境注入。

## 2. 认证中心后端

以下片段用于 `auth-center/backend/src/main/resources/application.yaml`。`AUTH_ISSUER` 由各接入系统共同使用，例如 `https://auth.example.com`。`APP_ENV` 表示部署环境。

```yaml
spring:
  application:
    name: auth-center
  security:
    oauth2:
      authorizationserver:
        issuer: "${AUTH_ISSUER}"
  session:
    redis:
      namespace: "${APP_ENV}:auth-center:session"
```

- 在 [Spring Authorization Server 配置](https://docs.spring.io/spring-authorization-server/reference/configuration-model.html)中启用 OIDC，分别处理协议端点和中心页面。自定义 `AuthorizationServerSettings` 时保持发行方和上述配置一致。
- 每个环境为每个业务系统登记一个机密客户端，精确登记回调地址。启用 `authorization_code` 和 `refresh_token`，要求 PKCE `S256`。设置引用访问令牌和刷新令牌轮换。有效期以[会话规则](DESIGN.md)为准。
- 账号密码使用 Spring Security `PasswordEncoder` 和 Argon2id。签名密钥由中心统一管理，所有实例共享可信密钥来源。客户端密钥与用于签发 ID Token 的密钥分开管理。
- 使用 MyBatis-Plus 维护[数据模型](backend/DATA_MODEL.md)中的账号、准入和授权状态。接入框架存储扩展后，仍需实现准入版本校验、令牌归属检查、旧刷新令牌复用识别和级联撤销。
- 中心页面登录通过表单提交 `_csrf`，JSON 写请求携带 `X-CSRF-TOKEN`。页面调用以[中心 OpenAPI](contracts/openapi/openapi.yaml)为准。

## 3. 业务系统后端

以下片段用于 `systems/<系统标识>/backend/src/main/resources/application.yaml`。`SYSTEM_KEY` 为已登记的系统标识。`AUTH_REDIRECT_URI` 是该环境完整的 HTTPS 回调地址，示例为 `https://a.example.com/login/oauth2/code/center`。

```yaml
spring:
  application:
    name: "${SYSTEM_KEY}"
  security:
    oauth2:
      client:
        provider:
          center:
            issuer-uri: "${AUTH_ISSUER}"
        registration:
          center:
            provider: center
            client-id: "${AUTH_CLIENT_ID}"
            client-secret: "${AUTH_CLIENT_SECRET}"
            client-authentication-method: client_secret_basic
            authorization-grant-type: authorization_code
            redirect-uri: "${AUTH_REDIRECT_URI}"
            scope: [openid]
  session:
    timeout: 30m
    redis:
      namespace: "${APP_ENV}:${SYSTEM_KEY}:session"
```

`center` 是各系统本地的注册名。各系统使用独立的 `AUTH_CLIENT_ID` 和 `AUTH_CLIENT_SECRET`。模板中 `30m` 表示业务会话的闲置超时，中心会话的绝对上限由后端独立校验。

1. 使用 [Spring Security OAuth2 Login](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/login/core.html) 处理本站 `/oauth2/authorization/center` 和 `/login/oauth2/code/center`。机密客户端通过[授权请求定制器](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/client/authorization-grants.html)显式启用 `withPkce()`。仅配置 YAML 无法完成该步骤。
2. 业务后端保存令牌、管理刷新并串行处理同一授权的并发续期。每次受保护业务请求单独调用 `/oauth2/introspect`。OAuth2 Login 完成登录后，仍需实现该检查。前端仅携带本站会话 Cookie，写操作使用本站 CSRF 防护。
3. 内省无效时清理本地会话。内省服务故障时返回 503。校验成功后绑定本地用户并检查操作权限、数据范围。接入中心不自动授予业务角色。
4. 本地退出调用中心撤销接口，并销毁本站会话。统一退出由浏览器导航至中心确认页。具体流程见[接入契约](contracts/README.md)。

## 4. 初始化后如何核验

分别在认证中心和目标业务系统的 `backend/` 执行以下命令，检查最终依赖树及选中的版本。配置键参考 [Spring Boot 3.5 配置索引](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html)。

```powershell
.\mvnw.cmd dependency:tree "-Dincludes=org.springframework.security:*,org.springframework.session:*,org.springframework.data:spring-data-redis,org.bouncycastle:*"
.\mvnw.cmd verify
```

- 对照根版本表检查各应用的直接依赖及最终解析的传递依赖。中心与业务系统分别核对授权服务器和客户端依赖。
- 核对发行方发现文档、回调地址、签名公钥、Redis 命名空间及会话隔离。先验证配置，再用两套客户端执行[跨系统验收](ACCEPTANCE.md)。
- 在各自 `frontend/` 运行 `npm ci`、`npm run type-check`、`npm run test`、`npm run build`。浏览器验证登录跳转、授权拒绝、会话超时和退出。
