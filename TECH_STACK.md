# 技术栈、组件与固定版本

[项目结构](PROJECT_STRUCTURE.md) · [统一认证中心](auth-center/README.md) · [认证配置与实现要求](auth-center/TECH_STACK.md) · [业务系统清单](systems/README.md)

已确定后端采用 Java 21、Spring Boot 3、Spring Cloud、Spring Cloud Alibaba、Nacos、Spring Security、MyBatis-Plus、MySQL 8 和 Redis，前端采用 Vue。下表固定初始化使用的具体版本。仓库目前处于规范阶段，尚未创建应用工程或部署基础服务。

统一登录采用 OpenID Connect 1.0（OIDC）和 OAuth 2.0 授权码流程。认证中心用 Spring Authorization Server 签发令牌并管理系统准入，各业务系统用 Spring Security OAuth2 Client 接入，独立维护角色、菜单、操作与数据权限。

本表适用于认证中心和所有业务系统。下文 `backend/`、`frontend/`、`contracts/` 均相对于各自的系统根目录，即 `auth-center/` 或 `systems/<系统标识>/`。各系统独立维护工程配置、锁文件和接口版本。升级公共基线时逐个核对受影响的系统，在各系统目录执行验证。

## 1. 运行与构建环境

| 技术 | 固定版本 | 约束位置 |
| --- | --- | --- |
| [Eclipse Temurin JDK](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13.1%2B2) | `21.0.13.1+2` | 开发与 CI 固定相同发行版及构建号，Maven 编译目标为 `21` |
| [Apache Maven](https://maven.apache.org/download.cgi) | `3.9.16` | `backend/.mvn/wrapper/maven-wrapper.properties` 的 `distributionUrl` |
| [Maven Wrapper](https://repo.maven.apache.org/maven2/org/apache/maven/wrapper/maven-wrapper/3.3.4/) | `3.3.4` | 随项目提交 Wrapper 脚本和配置 |
| [Node.js](https://nodejs.org/en/download/archive/v22.24.0) | `22.24.0` | `frontend/.nvmrc` 与 `package.json` 的 `engines.node` |
| npm | `10.9.9` | `package.json` 中设置 `"packageManager": "npm@10.9.9"`，CI 校验实际版本 |
| [OpenAPI](https://spec.openapis.org/oas/v3.1.1.html) | `3.1.1` | `contracts/openapi/openapi.yaml` 的 `openapi` 字段 |

## 2. Java 后端

### 2.1 框架与依赖管理

各系统的 `backend/pom.xml` 继承下表的 Spring Boot 父工程，设置 `java.version` 为 `21`。在 `dependencyManagement` 中依次导入 Spring Cloud 和 Spring Cloud Alibaba 的 BOM，均使用 `type=pom`、`scope=import`。BOM 只管理版本，实际用到的 Starter 在 `dependencies` 中声明。

| 技术 | 固定版本 | Maven 坐标 |
| --- | --- | --- |
| Spring Boot | `3.5.16` | `org.springframework.boot:spring-boot-starter-parent` |
| Spring Cloud | `2025.0.3` | `org.springframework.cloud:spring-cloud-dependencies` |
| Spring Cloud Alibaba | `2025.0.0.0` | `com.alibaba.cloud:spring-cloud-alibaba-dependencies` |
| MyBatis-Plus | `3.5.19` | `com.baomidou:mybatis-plus-spring-boot3-starter`，显式固定版本 |

[Spring Cloud Alibaba 官方版本表](https://sca.aliyun.com/docs/2025.x/overview/version-explain/)将 Boot 3.5.x、Cloud 2025.0.x 和 Alibaba 2025.0.x 列为适配系列。官方表中 Alibaba 2025.0.0.0 的参考组合为 Boot 3.5.0 和 Cloud 2025.0.0。本项目选用同系列较新的补丁，初始化后须验证实际解析结果和服务联调。

> **维护风险**　[Spring Boot 3.5.16](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) 和 [Spring Cloud 2025.0.3](https://spring.io/blog/2026/06/11/spring-cloud-2025-0-3-aka-northfields-has-been-released/) 均为所在分支的最后一个开源发行版。项目保留 Spring Boot 3.x 约束。上线前评估漏洞修复来源、商业支持或后续迁移计划。

### 2.2 基础服务与客户端

服务端版本在部署配置中固定，客户端版本由各系统 Maven 工程管理。两者分别核对，尤其注意 MySQL Server 与 Connector/J 的版本号不同。

| 基础服务 | 服务端固定版本 | 应用侧组件及固定版本 | 职责 |
| --- | --- | --- | --- |
| [Nacos](https://github.com/alibaba/nacos/releases/tag/3.3.1) | `3.3.1` | `com.alibaba.nacos:nacos-client` 版本 `3.0.3` | 服务注册、发现和集中配置 |
| [MySQL](https://dev.mysql.com/doc/relnotes/mysql/8.4/en/news-8-4-13-1.html) | `8.4.13.1` | `com.mysql:mysql-connector-j` 版本 `9.7.0` | 关系型业务数据及事务 |
| [Redis](https://github.com/redis/redis/releases/tag/8.12.2) | `8.12.2` | Spring Data Redis `3.5.13`、Lettuce `6.6.0.RELEASE` | 缓存和有明确有效期的临时状态 |

- **Nacos**　使用 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-discovery` 和 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-config`，均由 [Alibaba BOM](https://repo.maven.apache.org/maven2/com/alibaba/cloud/spring-cloud-alibaba-dependencies/2025.0.0.0/spring-cloud-alibaba-dependencies-2025.0.0.0.pom) 固定为 `2025.0.0.0`。客户端随 BOM。依据[服务端兼容说明](https://www.nacos.io/docs/latest/manual/admin/upgrading/)，3.x 服务端兼容 3.x 客户端。按环境划分命名空间，各系统使用唯一服务名，显式记录 Group 和 Data ID，按[接入指南](https://sca.aliyun.com/docs/2025.x/user-guide/nacos/quick-start/)配置加载。
- **MyBatis-Plus**　按[官方安装说明](https://baomidou.com/getting-started/install/)使用 Boot 3 专用 Starter，避免重复引入其他 MyBatis Starter。启用[分页插件](https://baomidou.com/plugins/pagination/)时添加 `com.baomidou:mybatis-plus-jsqlparser` 版本 `3.5.19`。各系统分别维护自己的表和迁移。
- **Redis**　通过 `spring-boot-starter-data-redis` 接入。键名按 `<环境>:<系统标识>:<用途>:<业务键>` 区分，记录过期时间、失效策略和服务不可用时的处理方式。会话存储与撤销依据见[认证数据模型](auth-center/backend/DATA_MODEL.md)。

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
| `org.flywaydb:flyway-core`、`org.flywaydb:flyway-mysql` | `11.7.2` | 采用 Flyway 管理 MySQL 迁移时一同引入 |

### 2.4 统一认证与业务系统接入

本节是认证相关依赖的版本来源。先引入第 2.3 节的 Web、Security 和 Redis Starter，再按应用角色选择下表中的直接依赖。除 Bouncy Castle 外，版本随 Spring Boot 父工程及其导入的 [Spring Session BOM](https://repo.maven.apache.org/maven2/org/springframework/session/spring-session-bom/3.5.7/spring-session-bom-3.5.7.pom) 管理。

| 应用范围 | Maven 坐标 | 固定版本 | 引入方式及用途 |
| --- | --- | --- | --- |
| 认证中心 | `org.springframework.boot:spring-boot-starter-oauth2-authorization-server` | `3.5.16` | 直接声明，提供授权服务器 |
| 认证中心 | `org.springframework.security:spring-security-oauth2-authorization-server` | `1.5.8` | 由[授权服务器 Starter](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-oauth2-authorization-server/3.5.16/spring-boot-starter-oauth2-authorization-server-3.5.16.pom)引入，启用 OIDC 和令牌管理 |
| 认证中心 | `org.bouncycastle:bcprov-jdk18on` | `1.87` | 直接声明并显式固定，支持 Spring Security 的 Argon2id 密码编码 |
| 业务后端 | `org.springframework.boot:spring-boot-starter-oauth2-client` | `3.5.16` | 直接声明，接入统一登录 |
| 业务后端 | `org.springframework.security:spring-security-oauth2-client` | `6.5.11` | 由[客户端 Starter](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-oauth2-client/3.5.16/spring-boot-starter-oauth2-client-3.5.16.pom)引入，处理回调、换码和续期 |
| 两类后端 | `org.springframework.security:spring-security-oauth2-jose` | `6.5.11` | 随对应 Starter 引入，用于 ID Token 签发或验证 |
| 两类后端 | `org.springframework.session:spring-session-data-redis` | `3.5.7` | 直接声明，各系统独立保存浏览器会话 |

| 设计项 | 首期约定 |
| --- | --- |
| 登录与客户端 | 内部员工账号密码登录。每套业务系统的 Java 后端兼任浏览器服务端代理（BFF），以机密客户端身份使用授权码和 PKCE `S256` |
| 令牌 | ID Token 用于验证登录身份。访问令牌采用不透明引用格式，每次受保护请求执行令牌内省。刷新令牌由服务端轮换 |
| 会话与撤销 | Spring Session 与 Redis 保存各站点会话。MySQL 保存准入、授权及撤销状态。业务系统通过认证协议校验身份 |
| 权限 | 中心判断账号状态和系统准入。业务后端按 `(iss, sub)` 定位用户，再校验本地业务权限 |

实现时对照[认证配置与实现要求](auth-center/TECH_STACK.md)、[协议契约](auth-center/contracts/README.md)和[会话规则](auth-center/DESIGN.md)。修改版本只更新本表及已初始化工程的构建配置，避免在业务系统模板中复制版本号。

### 2.5 首次联调

1. 在对应后端查看 `.\mvnw.cmd help:effective-pom` 和 `.\mvnw.cmd dependency:tree`，核对三份 BOM、Security、MyBatis-Plus、Nacos 客户端及数据驱动版本。按第 2.4 节分别核对授权服务器、OAuth2 客户端及 Spring Session 的最终解析版本。
2. 验证 Nacos 配置读取、注册与发现，确保不同系统和环境不会读取对方的私有配置。
3. 用 MySQL 验证 Mapper 查询、分页及事务回滚，用 Redis 验证缓存命中、过期和异常处理。
4. 依据[首期联调清单](auth-center/ACCEPTANCE.md)验证中心登录、业务系统身份校验、权限拒绝和跨系统访问隔离。

## 3. Vue 前端

表中名称对应 npm 包名。请求层使用浏览器内置 Fetch API。开发工具放入 `devDependencies`，运行时依赖放入 `dependencies`。

认证中心和业务前端都由同站点的 Java 后端管理会话。认证中心使用 Vue Router 组织登录、激活、工作台和管理员页面。业务前端通过顶层导航发起登录，按本站接口读取当前用户与菜单。首期无需引入浏览器端 OIDC SDK，禁止将令牌或客户端密钥放入 Pinia、浏览器存储或 `VITE_` 环境变量。

| npm 包名 | 固定版本 | 用途 | 依赖类型 |
| --- | --- | --- | --- |
| `vue` | `3.5.48` | 页面和组件 | 运行 |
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
