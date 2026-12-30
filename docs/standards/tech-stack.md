# 技术栈与固定版本

本文件是仓库唯一的技术选型与固定版本基准；各系统文档不重复复制版本表。本地中间件实测版本与连接信息见 [local-env.md](local-env.md)。

## 1. 运行与构建工具链

| 工具 | 固定版本 | 约束说明 |
| --- | --- | --- |
| Eclipse Temurin JDK | `21.0.13.1+2` | Maven 编译目标 `21` |
| Apache Maven / Wrapper | `3.9.16` / `3.3.4` | 工程提交 Wrapper 时按此版本固定 |
| Node.js / npm | `22.24.0` / `10.9.9` | 通过 `.nvmrc`、`engines` 与 `packageManager` 约束 |
| OpenSpec CLI | `2.3.0` | `@fission-ai/openspec`，仅仓库级开发工具 |
| OpenAPI | `3.1.1` | 契约入口 `openapi.yaml` 的 `openapi` 字段 |

## 2. 统一认证中心后端（`auth-center/`，单体）

独立单体 Spring Boot 应用，内置托管 `ui/` 静态资源；**不导入 Spring Cloud BOM、不接入 Nacos、不建网关、不引入 Flyway**。

| 类别 | Maven 坐标 | 版本管理 | 说明 |
| --- | --- | --- | --- |
| 父工程 | `org.springframework.boot:spring-boot-starter-parent` | `3.5.16` | 统一管理 Boot 依赖版本 |
| Web / 校验 / 安全 | `spring-boot-starter-web`、`spring-boot-starter-validation`、`spring-boot-starter-security` | Boot BOM | MVC、参数校验与安全 |
| 授权服务器 | `spring-boot-starter-oauth2-authorization-server` | Boot BOM（SAS `1.5.8`） | OIDC 与令牌签发/管理 |
| 密码编码 | `org.bouncycastle:bcprov-jdk18on` | `1.87`（显式固定） | 支持 Argon2id |
| 会话与限流 | `spring-boot-starter-data-redis`、`org.springframework.session:spring-session-data-redis` | Boot BOM | **必选**，保存登录会话与限流计数 |
| 持久层 | `com.baomidou:mybatis-plus-spring-boot3-starter` | `3.5.19`（显式固定） | 配合 `com.mysql:mysql-connector-j`（Boot BOM） |
| 测试 | `spring-boot-starter-test`、`org.springframework.security:spring-security-test` | Boot BOM | `test` 作用域 |

## 3. 业务系统后端（`systems/<系统标识>/backend/`，微服务）

Maven 聚合父工程由网关、主服务、通用技术组件与业务模块组成。网关和主服务分别注册 Nacos，组件与业务模块由主服务装配。**不引入 Flyway、Spring Authorization Server 与 Spring Session**。本节按模块后缀列示依赖，实际目录和 `artifactId` 均带系统标识前缀，详见[后端开发规范](backend-architecture.md)。

### 3.1 父 POM 基准与 BOM

| 类别 | Maven 坐标 | 固定版本 |
| --- | --- | --- |
| 父工程 | `org.springframework.boot:spring-boot-starter-parent` | `3.5.16` |
| Spring Cloud BOM | `org.springframework.cloud:spring-cloud-dependencies` | `2025.0.3` |
| Spring Cloud Alibaba BOM | `com.alibaba.cloud:spring-cloud-alibaba-dependencies` | `2025.0.0.0` |

### 3.2 专属网关（`gateway`）

采用 WebFlux/Netty，**严禁引入 `spring-boot-starter-web`**，不依赖业务模块。

| 类别 | Maven 坐标 | 版本管理 |
| --- | --- | --- |
| 网关与负载均衡 | `spring-cloud-starter-gateway-server-webflux`、`spring-cloud-starter-loadbalancer` | Cloud BOM |
| 注册与配置中心 | `spring-cloud-starter-alibaba-nacos-discovery`、`spring-cloud-starter-alibaba-nacos-config` | Alibaba BOM |
| 响应式限流 | `spring-boot-starter-data-redis-reactive` | Boot BOM |
| 测试 | `spring-boot-starter-test` | Boot BOM |

### 3.3 主业务服务依赖（由 `common-*` 封装、`module-*-biz` 引用、`server` 聚合启动）

`server` 仅聚合各 `module-*-biz` 与 Nacos/环境配置。`module-*-api` 仅允许依赖 `common-core` 等纯基础模型。下表基础依赖按职责归口封装在对应 `common-*` 模块中。

| 归属模块 | Maven 坐标 | 版本管理 | 说明 |
| --- | --- | --- | --- |
| `server` | `spring-cloud-starter-alibaba-nacos-discovery`、`spring-cloud-starter-alibaba-nacos-config` | Alibaba BOM | 服务注册与集中配置 |
| `common-web` | `spring-boot-starter-web`、`spring-boot-starter-validation` | Boot BOM | MVC、入参校验、统一异常与 ID 字符串序列化 |
| `common-security` | `spring-boot-starter-security`、`spring-boot-starter-oauth2-resource-server` | Boot BOM | JWT 本地验签与敏感操作内省 |
| `common-mybatis` | `com.baomidou:mybatis-plus-spring-boot3-starter`、`com.baomidou:mybatis-plus-jsqlparser` | `3.5.19`（显式固定） | 含分页插件，配 `mysql-connector-j`（Boot BOM） |
| `common-redis`（按需） | `spring-boot-starter-data-redis` | Boot BOM | 按需启用 |
| `common-oss`（scaffold-app） | `software.amazon.awssdk:s3`、`software.amazon.awssdk:apache5-client` | `2.46.17`（显式固定） | S3 同步访问与受限 DNS 解析，Apache HttpClient 5 由 Boot BOM 管理 |
| 测试（各模块） | `spring-boot-starter-test`、`org.springframework.security:spring-security-test` | Boot BOM | `test` 作用域 |

## 4. Vue 前端（认证中心与业务系统共用）

请求层使用原生 Fetch API，认证使用 OIDC 授权码 + PKCE（`oauth4webapi`）。项目级 `.npmrc` 启用 `save-exact=true` 并提交 `package-lock.json`。

| npm 包名 | 固定版本 | 类型 | 用途 |
| --- | --- | --- | --- |
| `vue` | `3.5.48` | 运行 | 框架核心 |
| `oauth4webapi` | `3.8.9` | 运行 | 浏览器 OIDC / PKCE 客户端 |
| `vue-router` | `5.7.6` | 按需运行 | 多页路由 |
| `element-plus` | `2.14.10` | 按需运行 | 桌面端通用组件库 |
| `md-editor-v3` | `7.2.0` | 按需运行 | Markdown 编辑、预览与目录大纲组件（`blog-app`） |
| `pinia` / `@vue/devtools-api` | `4.1.1` / `8.2.1` | 按需运行 | 跨页共享状态（不存令牌） |
| `typescript` | `5.9.3` | 开发 | 严格类型检查 |
| `vite` / `@vitejs/plugin-vue` | `8.4.6` / `6.1.2` | 开发 | 构建与 SFC 编译 |
| `vue-tsc` | `3.4.4` | 开发 | 模板与 TS 类型检查 |
| `@types/node` | `22.20.8` | 开发 | 构建工具 Node 类型声明 |
| `vitest` / `@vue/test-utils` / `jsdom` | `5.1.2` / `2.6.0` / `31.3.0` | 开发 | 单测与组件测试环境 |

## 5. 版本管理规则

- **严禁隐式升级**：禁止浮动版本、`latest`、`SNAPSHOT`；未被 BOM 管理的依赖须显式写明版本号。
- **同步变更**：升级版本前核对 Boot/Cloud/Alibaba 适配矩阵及 npm `engines`/`peerDependencies`，同步更新本表、构建文件与锁文件，并通过依赖树与构建验证。
- **维护提示**：Spring Boot `3.5.16` 与 Spring Cloud `2025.0.3` 均为对应开源分支末版，后续上线前需评估安全补丁或升级策略。

## 6. 应用通信协议

- **统一使用 HTTP**。认证中心和所有业务系统的 Web 入口、静态资源、API、登录与回调、服务间 Web 请求都使用 HTTP。前端开发服务器、网关、后端和代理不得启用 HTTPS、自动升级协议或要求配置 TLS 证书及信任库。
- **配置与契约同步**。发行方、发现元数据、JWKS 地址、回调登记、允许来源、OpenAPI、初始化指引与正向测试使用一致的 HTTP 地址。协议、主机、端口及回调路径按契约精确匹配。禁止通配来源、跳过验签或关闭身份校验。JWT 签名密钥与 TLS 证书分开管理。
- **限制暴露范围**。HTTP 明文传输。开发环境优先绑定本机回环地址，禁止将明文登录、令牌和内省接口暴露到不受信任的网络。跨主机部署须另行保障链路机密性和完整性。HTTP 发行方不满足 [OIDC Discovery 的 HTTPS 要求](https://openid.net/specs/openid-connect-discovery-1_0.html#ProviderMetadata)，不得宣称符合该要求。
- **边界**。此规则约束项目应用运行时。依赖下载、外部文档链接、XML 命名空间和中间件自身的连接协议不在此范围内。历史 SQL 和验收记录保留原样，存量数据通过显式迁移处理。
