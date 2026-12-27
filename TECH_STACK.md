# 技术栈、组件与固定版本

[项目结构](PROJECT_STRUCTURE.md) · [统一认证中心](docs/auth-center/README.md) · [认证契约](docs/auth-center/contracts.md) · [业务系统清单](systems/README.md)

业务后端采用微服务架构，每个业务系统在 `systems/<系统标识>/backend/` 下均由**本系统专属网关服务（`gateway/`）+ 主业务服务（`server/`）**组成，技术栈为 Java 21、Spring Boot 3、Spring Cloud（含 Gateway 与 LoadBalancer）、Spring Cloud Alibaba、Nacos、Spring Security、MyBatis-Plus、MySQL 8 和 Redis。同一业务系统主服务内采用严格模块隔离而不拆分为多个微服务，便于单机部署及日后平滑拆分。统一认证中心采用 Java 21、Spring Boot 3、Spring Security、Spring Authorization Server、MyBatis-Plus、MySQL 和 Redis；认证中心是前后端一体的单体应用，不拆微服务，不接入 Spring Cloud、Nacos 或业务网关。下表固定初始化使用的具体版本。

统一登录采用 OpenID Connect 1.0（OIDC）和 OAuth 2.0 授权码 + PKCE。认证中心用 Spring Authorization Server 签发令牌并管理系统准入；各业务 Vue 应用作为公共客户端，业务 API 用 Spring Security Resource Server 验证 access token，并独立维护角色、菜单、操作与数据权限。

Java 与 Vue 的版本基线适用于认证中心和业务系统；Spring Cloud、Spring Cloud Alibaba、Nacos 及业务资源服务器依赖仅适用于业务系统。业务系统使用 `backend/`、`frontend/` 源码目录；认证中心在根目录维护一个 Maven 应用，Vue 源码放在 `auth-center/ui/`，构建输出并入同一 JAR。系统接口定义位于 `docs/<系统标识>/contracts/`。各系统独立维护工程配置、锁文件和接口版本。

## 1. 运行与构建环境

| 技术 | 固定版本 | 约束位置 |
| --- | --- | --- |
| [Eclipse Temurin JDK](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13.1%2B2) | `21.0.13.1+2` | 开发与 CI 固定相同发行版及构建号，Maven 编译目标为 `21` |
| [Apache Maven](https://maven.apache.org/download.cgi) | `3.9.16` | 各 Maven 工程 `.mvn/wrapper/maven-wrapper.properties` 的 `distributionUrl` |
| [Maven Wrapper](https://repo.maven.apache.org/maven2/org/apache/maven/wrapper/maven-wrapper/3.3.4/) | `3.3.4` | 随项目提交 Wrapper 脚本和配置 |
| [Node.js](https://nodejs.org/en/download/archive/v22.24.0) | `22.24.0` | 中心 `ui/` 或业务 `frontend/` 下的 `.nvmrc` 与 `package.json` 的 `engines.node` |
| npm | `10.9.9` | `package.json` 中设置 `"packageManager": "npm@10.9.9"`，CI 校验实际版本 |
| OpenSpec CLI（`@fission-ai/openspec`） | `2.3.0` | 仓库级开发工具，用 `openspec --version` 核对。使用[本地配置](openspec/config.yaml)和 [AGENTS.md](AGENTS.md) 中的流程，不加入应用运行时依赖 |
| [OpenAPI](https://spec.openapis.org/oas/v3.1.1.html) | `3.1.1` | `docs/<系统标识>/contracts/openapi.yaml` 的 `openapi` 字段 |

## 2. Java 后端

### 2.1 框架与依赖管理

认证中心的 `auth-center/pom.xml` 和业务系统的 `backend/pom.xml` 继承下表的 Spring Boot 父工程并设置 `java.version` 为 `21`。业务系统后端在 `dependencyManagement` 中导入 Spring Cloud 和 Spring Cloud Alibaba BOM，均使用 `type=pom`、`scope=import`。认证中心只使用 Spring Boot 依赖管理，不导入 Spring Cloud BOM。BOM 只管理版本，实际用到的 Starter 在 `dependencies` 中声明。

| 技术 | 固定版本 | Maven 坐标 |
| --- | --- | --- |
| Spring Boot | `3.5.16` | `org.springframework.boot:spring-boot-starter-parent` |
| Spring Cloud | `2025.0.3` | `org.springframework.cloud:spring-cloud-dependencies` |
| Spring Cloud Alibaba | `2025.0.0.0` | `com.alibaba.cloud:spring-cloud-alibaba-dependencies` |
| MyBatis-Plus | `3.5.19` | `com.baomidou:mybatis-plus-spring-boot3-starter`，显式固定版本 |

[Spring Cloud Alibaba 官方版本表](https://sca.aliyun.com/docs/2025.x/overview/version-explain/)将 Boot 3.5.x、Cloud 2025.0.x 和 Alibaba 2025.0.x 列为适配系列。官方表中 Alibaba 2025.0.0.0 的参考组合为 Boot 3.5.0 和 Cloud 2025.0.0。本项目选用同系列较新的补丁，初始化后须验证实际解析结果和服务联调。

> **维护风险**　[Spring Boot 3.5.16](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) 和 [Spring Cloud 2025.0.3](https://spring.io/blog/2026/06/11/spring-cloud-2025-0-3-aka-northfields-has-been-released/) 均为所在分支的最后一个开源发行版。项目保留 Spring Boot 3.x 约束。上线前评估漏洞修复来源、商业支持或后续迁移计划。

### 2.2 基础服务与客户端

本地开发时，所有系统使用的基础组件均部署在用户本机的虚拟机上。虚拟机地址和联调前的检查要求见[本地开发与联调环境](AGENTS.md#本地开发与联调环境)。下表为项目选定版本，实际安装版本待虚拟机启动后核对。

服务端版本在部署配置中固定，客户端版本由各系统 Maven 工程管理。两者分别核对，尤其注意 MySQL Server 与 Connector/J 的版本号不同。

| 基础服务 | 服务端固定版本 | 应用侧组件及固定版本 | 职责 |
| --- | --- | --- | --- |
| [Nacos](https://github.com/alibaba/nacos/releases/tag/3.3.1) | `3.3.1` | `com.alibaba.nacos:nacos-client` 版本 `3.0.3` | 服务注册、发现和集中配置 |
| [MySQL](https://dev.mysql.com/doc/relnotes/mysql/8.4/en/news-8-4-13-1.html) | `8.4.13.1` | `com.mysql:mysql-connector-j` 版本 `9.7.0` | 关系型业务数据及事务 |
| [Redis](https://github.com/redis/redis/releases/tag/8.12.2) | `8.12.2` | Spring Data Redis `3.5.13`、Lettuce `6.6.0.RELEASE` | 缓存和有明确有效期的临时状态 |

- **Nacos**　各业务系统的 `backend/gateway/` 与 `backend/server/` 使用 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-discovery` 和 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-config`，均由 [Alibaba BOM](https://repo.maven.apache.org/maven2/com/alibaba/cloud/spring-cloud-alibaba-dependencies/2025.0.0.0/spring-cloud-alibaba-dependencies-2025.0.0.0.pom) 固定为 `2025.0.0.0`。认证中心使用 Spring Boot 外部化配置，不接入 Nacos。各系统按环境划分命名空间，网关与主服务分别使用唯一服务名（`<system>-gateway`、`<system>-server`），显式记录 Group 和 Data ID。
- **Spring Cloud Gateway（各业务系统 `backend/gateway/` 专用）**　每个业务系统的专属网关服务使用 `org.springframework.cloud:spring-cloud-starter-gateway-server-webflux`、`org.springframework.cloud:spring-cloud-starter-loadbalancer`（配合 `lb://` 服务发现路由，版本均由 Spring Cloud `2025.0.3` BOM 管理）及 `org.springframework.boot:spring-boot-starter-data-redis-reactive`（响应式限流，由 Spring Boot `3.5.16` BOM 管理）。**网关采用 WebFlux/Netty，严禁引入 `spring-boot-starter-web`（Servlet）**；主业务服务 `backend/server/` 使用 Servlet MVC（`spring-boot-starter-web`）。
- **MyBatis-Plus**　按[官方安装说明](https://baomidou.com/getting-started/install/)使用 Boot 3 专用 Starter，避免重复引入其他 MyBatis Starter。启用[分页插件](https://baomidou.com/plugins/pagination/)时添加 `com.baomidou:mybatis-plus-jsqlparser` 版本 `3.5.19`。各系统分别维护自己的表和迁移。
- **Redis**　通过 `spring-boot-starter-data-redis` 接入。键名按 `<环境>:<系统标识>:<用途>:<业务键>` 区分，记录过期时间、失效策略和服务不可用时的处理方式。会话存储与撤销依据见[认证数据模型](docs/auth-center/DATA_MODEL.md)。

### 2.3 Spring Boot 管理的组件

以下版本来自 [Spring Boot BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/3.5.16/spring-boot-dependencies-3.5.16.pom) 和 [Spring Data BOM](https://repo.maven.apache.org/maven2/org/springframework/data/spring-data-bom/2025.0.13/spring-data-bom-2025.0.13.pom)。使用父工程管理的版本，避免逐项覆盖。

| 组件或 Maven artifactId | 固定版本 | 用途 |
| --- | --- | --- |
| `spring-boot-maven-plugin` | `3.5.16` | 应用打包 |
| `spring-boot-starter-web`、`spring-boot-starter-validation` | `3.5.16` | MVC 与入参校验 |
| `spring-boot-starter-security` / Spring Security | `3.5.16` / `6.5.11` | 统一认证中心和各业务后端的身份校验、访问控制 |
| `spring-boot-starter-data-redis` | `3.5.16` | Redis 客户端自动配置 |
| Spring Framework / Tomcat Embedded | `6.2.19` / `10.1.55` | MVC、事务与内嵌容器 |
| Jackson / Hibernate Validator | `2.21.4` / `8.0.3.Final` | JSON 处理与参数校验 |
| SLF4J / Logback | `2.0.18` / `1.5.34` | 日志接口与实现 |
| `spring-boot-starter-test` / `spring-security-test` | `3.5.16` / `6.5.11` | 应用测试和授权测试，限定 `test` 作用域 |
| JUnit Jupiter / Mockito | `5.12.2` / `5.17.0` | 单元测试与依赖替身 |

### 2.4 统一认证与业务系统接入

本节是认证相关依赖的版本来源。先引入第 2.3 节的 Web、Security 和 Redis Starter，再按应用角色选择下表中的直接依赖。认证中心单体应用只使用 Spring Boot 依赖管理；认证中心必须使用 Redis。Spring Session 保存浏览器登录上下文，限流使用独立命名空间。MySQL 保存逻辑会话及授权，故障处理见[数据模型](docs/auth-center/DATA_MODEL.md)。

| 应用范围 | Maven 坐标 | 固定版本 | 引入方式及用途 |
| --- | --- | --- | --- |
| 认证中心 | `org.springframework.boot:spring-boot-starter-oauth2-authorization-server` | `3.5.16` | 直接声明，提供授权服务器 |
| 认证中心 | `org.springframework.security:spring-security-oauth2-authorization-server` | `1.5.8` | 由[授权服务器 Starter](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-oauth2-authorization-server/3.5.16/spring-boot-starter-oauth2-authorization-server-3.5.16.pom)引入，启用 OIDC 和令牌管理 |
| 认证中心 | `org.bouncycastle:bcprov-jdk18on` | `1.87` | 直接声明并显式固定，支持 Spring Security 的 Argon2id 密码编码 |
| 业务后端 | `org.springframework.boot:spring-boot-starter-oauth2-resource-server` | `3.5.16` | 直接声明，本地验证 JWT access token，敏感操作另行调用内省端点 |
| 认证中心 | `org.springframework.session:spring-session-data-redis` | `3.5.7` | 必须引入，跨实例共享中心登录上下文 |
| 认证中心与业务后端 | `org.springframework.security:spring-security-oauth2-jose` | `6.5.11` | 随对应 Starter 引入，支持 ID Token 签发或资源令牌验证 |

| 设计项 | 首期约定 |
| --- | --- |
| 登录与客户端 | 内部员工账号密码登录。Vue 是公共客户端，使用授权码 + PKCE `S256`；业务 API 作为资源服务器 |
| 令牌 | SAS 签发短期 JWT access token。业务 API 本地验签，敏感操作额外实时内省。认证中心通过 SAS 扩展统一签发、轮换和撤销公共客户端的 refresh token |
| 部署与会话 | 认证中心是单体 Spring Boot 应用，内置提供 Vue 构建资源。中心 SSO Cookie 与 API Bearer token 分工；业务 API 不维护浏览器会话 |
| 权限 | 中心判断账号状态和系统准入。业务后端按 `(iss, sub)` 定位用户，再校验本地业务权限 |

实现时对照本文件的统一版本和依赖约束、[协议契约](docs/auth-center/contracts.md)及[会话规则](docs/auth-center/DESIGN.md)。本文件是仓库唯一的技术栈与固定版本来源；系统文档只记录系统特有的使用方式和配置，不复制版本表。

认证中心在 [SAS 令牌配置](https://docs.spring.io/spring-authorization-server/reference/core-model-components.html)中指定 `OAuth2TokenFormat.SELF_CONTAINED`，通过 `OAuth2TokenCustomizer<JwtEncodingContext>` 仅定制 access token 的头部和声明。换码与刷新使用相同的签发规则。ID Token 保留独立的 OIDC 受众及用途。

业务后端按 [Spring Security JWT 资源服务器](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html)配置 `JwtDecoder` 和访问令牌校验器。显式覆盖默认的 60 秒时间容差，保留签名、类型、发行方和受众校验，统一以 UTC 检查 `nbf ≤ now < exp`（`nbf` 存在时才校验）。到达 `exp` 时即拒绝，中心也执行相同边界。敏感操作由后端在本地校验通过后调用内省端点，按[接入契约](docs/auth-center/contracts.md)处理结果。普通操作只依赖本地验签与业务授权，撤销窗口见[会话规则](docs/auth-center/DESIGN.md)。

认证中心和业务系统均遵循[数据库规范](DATABASE_STANDARD.md)，禁用 Flyway 和物理外键。认证中心现有依赖与迁移脚本的退出步骤见[数据库改造设计](docs/auth-center/DATABASE_REDESIGN.md)。

### 2.5 首次联调

1. 在认证中心核对 Spring Boot、Authorization Server 和 Session 依赖；在业务后端查看 `mvnw help:effective-pom` 与 `mvnw dependency:tree`，核对 Spring Cloud、Alibaba BOM、Resource Server、MyBatis-Plus 及 Nacos 客户端版本。
2. 验证业务系统的 Nacos 配置读取、注册与发现，确保不同系统和环境不会读取对方的私有配置。认证中心核对 Spring Boot 外部化配置，不依赖 Nacos。
3. 用 MySQL 验证 Mapper 查询、分页及事务回滚，用 Redis 验证缓存命中、过期和异常处理。
4. 依据[首期联调清单](docs/auth-center/ACCEPTANCE.md)验证中心登录、业务系统身份校验、权限拒绝和跨系统访问隔离。

## 3. Vue 前端

表中名称对应 npm 包名。请求层使用浏览器内置 Fetch API。开发工具放入 `devDependencies`，运行时依赖放入 `dependencies`。

认证中心 Vue 资源由认证中心 Spring Boot 单体应用提供。认证中心前端和业务前端均使用授权码 + PKCE，按 OAuth 令牌调用 API。令牌不写入 Pinia、Web Storage 或 `VITE_` 环境变量，客户端密钥不得进入前端构建产物。

中心选用 [oauth4webapi](https://github.com/panva/oauth4webapi) 对接浏览器 Fetch 和 Web Crypto。协议层由库处理，中心前端负责按标签页隔离事务、校验 state 和 nonce、显式调用 `validateApplicationLevelSignature` 验证 ID Token 签名、管理内存令牌和串行续期。前端维护者跟踪安全公告，升级时同步锁文件并回归错误回调、签名、密钥轮换与续期并发。

| npm 包名 | 固定版本 | 用途 | 依赖类型 |
| --- | --- | --- | --- |
| `vue` | `3.5.48` | 页面和组件 | 运行 |
| `oauth4webapi` | `3.8.9` | 认证中心浏览器 OIDC 客户端，授权码和 PKCE | 运行 |
| `typescript` | `5.9.3` | 类型系统，开启严格检查 | 开发 |
| `vite` | `8.4.6` | 本地开发和生产构建 | 开发 |
| `@vitejs/plugin-vue` | `6.1.2` | Vue 单文件组件编译 | 开发 |
| `vue-tsc` | `3.4.4` | Vue 模板与 TypeScript 类型检查 | 开发 |
| `@types/node` | `22.20.8` | 构建工具的 Node.js 类型声明 | 开发 |
| `vitest` | `5.1.2` | 单元测试 | 开发 |
| `@vue/test-utils` | `2.6.0` | 挂载组件和模拟交互 | 开发 |
| `jsdom` | `31.3.0` | 组件测试的 DOM 环境 | 开发 |
| `vue-router` | `5.7.6` | 出现多页面导航时启用 | 按需运行 |
| `pinia` | `4.1.1` | 出现跨页面共享状态时启用 | 按需运行 |
| `@vue/devtools-api` | `8.2.1` | 配套 Pinia 的同级依赖 | 随 Pinia 启用 |
| `element-plus` | `2.14.10` | 需要桌面端通用表单、表格等组件时启用 | 按需运行 |

版本可用 `npm view <包名>@<版本> version engines peerDependencies` 核查。工具兼容性参考 [Vite 环境要求](https://vite.dev/guide/) 和 [jsdom 包元数据](https://registry.npmjs.org/jsdom/31.3.0)。该版本 jsdom 在 Node.js 22 系列中要求至少 `22.22.2`，仅检查主版本不足以判断兼容性。

## 4. 如何执行版本约束

1. **初始化**　对照上表检查 `java -version`、`node -v` 和 `npm -v`。生成 Wrapper 后在后端检查 `.\mvnw.cmd -v`。CI 同样比对具体版本。
2. **添加依赖**　Maven 未被 BOM 管理的组件显式指定版本。前端在项目级 `.npmrc` 配置 `save-exact=true`，直接依赖写精确版本，提交 `package-lock.json`。持续集成使用 `npm ci`。
3. **变更版本**　禁止浮动版本、`latest`、`SNAPSHOT` 和自动跨版本升级。按需求或修复原因调整版本，核对 [Spring Boot 3.5 环境要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)、Cloud 与 Alibaba 适配系列、BOM、npm 的 `engines` 与 `peerDependencies`，同步修改本表、构建配置与锁文件。
4. **验收**　后端运行 `.\mvnw.cmd dependency:tree` 和 `.\mvnw.cmd verify`。前端运行 `npm ls --depth=0`、类型检查、测试和构建。涉及 HTTP 行为时再做联调，记录实际结果。
