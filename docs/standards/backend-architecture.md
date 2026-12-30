# 后端开发规范

本规范约定业务系统 Java 后端的工程结构、模块依赖、接口与数据边界、配置和交付方式。适用于 `systems/<系统标识>/backend/` 下的独立 Maven 工程。统一认证中心沿用[单体架构](../auth-center/architecture.md)，不接入 Nacos，不建网关。

[工程目录](#工程目录) · [代码组织](#代码组织) · [模块协作](#模块协作) · [请求处理](#请求处理) · [数据与事务](#数据与事务) · [配置与启动](#配置与启动) · [开发与交付](#开发与交付)

## 工程目录

每套业务系统独立维护后端父工程、数据库、缓存和配置。源码与文档按[项目结构](project-structure.md)分开存放。各系统在 `docs/<系统标识>/backend/README.md` 记录实际模块、表归属、服务名、端口、配置项和启动命令。依赖和工具链版本统一见[技术栈](tech-stack.md)。

### 命名规则

**每一级 Maven 子模块的目录名都与自身的 `artifactId` 完全一致，包含完整系统标识。** 最外层目录固定为 `backend/`。系统标识使用小写英文和连字符，保留在 Maven 坐标、服务名和 API 路径中。Java 包名去掉连字符。

以下用系统标识 `order-management` 和业务域 `refund` 演示名称转换。

| 对象 | 格式 | 示例 |
| --- | --- | --- |
| 聚合父工程 | `com.projectai:<系统标识>` | `com.projectai:order-management` |
| 网关、主服务 | `<系统标识>-gateway`、`<系统标识>-server` | `order-management-gateway`、`order-management-server` |
| 技术组件 | `<系统标识>-common-<能力>` | `order-management-common-web` |
| 业务域聚合模块 | `<系统标识>-module-<业务域>` | `order-management-module-refund` |
| 业务契约、实现 | 业务域模块名追加 `-api`、`-biz` | `order-management-module-refund-api`、`order-management-module-refund-biz` |
| Java 根包 | `com.projectai.<系统包名>` | `com.projectai.ordermanagement` |
| 主服务启动类 | `<系统名>ServerApplication` | `OrderManagementServerApplication` |
| HTTP 接口前缀 | `/api/<系统标识>/` | `/api/order-management/` |

### 通用目录模板

下图用 `<id>` 表示保留连字符的系统标识，`<domain>` 表示业务域。`<根包路径>` 为 Java 根包按点号分段后的目录，例如 `com/projectai/ordermanagement`。各模块按职责创建，只为实际使用的能力建立目录。

```text
systems/<id>/backend/
├── pom.xml                                 聚合父 POM
├── .mvn/wrapper/                           使用 Maven Wrapper 时保留
├── mvnw
├── mvnw.cmd
├── <id>-gateway/
│   ├── pom.xml
│   └── src/main/
│       ├── java/<根包路径>/gateway/
│       │   └── GatewayApplication.java
│       └── resources/application.yaml
├── <id>-server/
│   ├── pom.xml
│   └── src/main/
│       ├── java/<根包路径>/<系统名>ServerApplication.java
│       └── resources/application.yaml
├── <id>-common/
│   ├── pom.xml
│   ├── <id>-common-core/
│   ├── <id>-common-web/
│   ├── <id>-common-security/
│   ├── <id>-common-mybatis/
│   └── <id>-common-<能力>/                 其他按需复用的技术组件
└── <id>-module/
    ├── pom.xml
    └── <id>-module-<domain>/               每个业务域独立聚合
        ├── pom.xml
        ├── <id>-module-<domain>-api/
        │   ├── pom.xml
        │   └── src/main/java/<根包路径>/module/<域包名>/api/
        └── <id>-module-<domain>-biz/
            ├── pom.xml
            └── src/main/
                ├── java/<根包路径>/module/<域包名>/
                │   ├── controller/         HTTP 接口
                │   ├── service/            业务规则、事务与契约实现
                │   └── dal/                本域数据访问
                └── resources/              按需存放 Mapper XML 等资源
```

技术组件各有独立的 `pom.xml`，源码位于 `src/main/java/<根包路径>/common/<能力包名>/`。已有测试和测试资源随所属模块放在 `src/test/java/` 和 `src/test/resources/`。构建输出 `target/` 不入库。

### Maven 聚合与版本管理

- 根 POM 继承 Spring Boot 父工程，引入 Spring Cloud 与 Spring Cloud Alibaba BOM。通过 `dependencyManagement` 管理内部模块及未由 BOM 管理的依赖版本，内部模块使用 `${project.version}`。禁止隐式升级。
- 根工程、技术组件聚合模块、业务模块聚合模块和每个业务域聚合模块均用 `pom` 打包。聚合层在 `<modules>` 下列出直属子目录，不通过公共 `<dependencies>` 向所有子模块注入运行依赖。
- 子 POM 的 `<parent>` 对应上一级父工程。各叶子模块在自己的 `<dependencies>` 中声明直接依赖。`<modules>` 决定 Maven 构建哪些子项目，`<dependencies>` 决定代码可使用哪些模块。

例如，退款域聚合 POM 所在目录为 `order-management-module/order-management-module-refund/`，其中的子模块声明如下。

```xml
<modules>
    <module>order-management-module-refund-api</module>
    <module>order-management-module-refund-biz</module>
</modules>
```

## 代码组织

### 运行单元

默认只启动网关与主服务两个进程。两者分别注册到 Nacos。技术组件和业务模块由主服务装配，不单独注册。确需独立部署某个业务域时，沿既有契约拆分服务，调整调用方式和网关路由。

```text
前端 ── 登录与授权 ──────────▶ 统一认证中心
  └── /api/<id>/** ─────────▶ <id>-gateway
                                 └── lb://<id>-server
                                          ├── <id>-module-<domain>-biz
                                          └── <id>-common-<能力>
```

| 位置 | 负责内容 | 边界 |
| --- | --- | --- |
| `<id>-gateway` | WebFlux / Netty 网关、服务发现、路由、限流及追踪 | 无状态，不连接业务数据库，不依赖业务模块，不引入 `spring-boot-starter-web` |
| `<id>-server` | Servlet MVC 主服务启动、配置装配、组件与 Mapper 扫描 | 唯一同时引入各业务 `-biz` 的模块。生产源码仅保留启动类和主配置，禁止编写业务逻辑、Controller 和 Mapper |
| `<id>-common` | 聚合本系统跨域复用的技术组件 | 不持有业务表和业务规则，不反向依赖业务模块或主服务 |
| `<id>-module` | 按业务域聚合契约和实现 | 业务域按职责和数据归属划分，一个域可以包含多个页面和功能 |

### 技术组件

下表使用模块后缀表示职责，实际模块名均以 `<id>-` 开头。

| 模块后缀 | 职责 |
| --- | --- |
| `common-core` | 纯 Java 基础模型、通用异常、不可变身份声明和发号接口 |
| `common-web` | MVC 参数校验、异常映射、请求追踪、分页与排序校验、ID 字符串转换 |
| `common-security` | 无状态资源服务器、JWT 验签、实时内省、认证中心客户端和身份上下文 |
| `common-mybatis` | MyBatis-Plus 分页插件、持久化配置、发号实现及 `id_sequence` 访问 |
| `common-redis`（按需） | Redis 访问封装、键前缀、有效期和失效策略 |
| 其他技术组件（按需） | 可复用的技术客户端和协议适配。业务授权、业务数据与生命周期规则保留在所属业务域 |

### 业务域分层

每个业务域拆成独立的 `-api` 和 `-biz` 两个 Maven 模块。`-api` 对外提供跨域协作所需的 Java 契约。浏览器访问的 HTTP 接口由 `-biz` 的 Controller 提供，外部契约统一维护在 `docs/<提供方>/contracts/`。

| 需求 | 放置位置 | 职责与命名 |
| --- | --- | --- |
| 跨模块调用 | `-api` 的 `api/` | 对外接口、SPI、不可变 DTO、枚举、错误码、领域事件。按能力命名，按需细分功能包 |
| 提供 HTTP 入口 | `-biz` 的 `controller/` | `<资源名>Controller` 处理请求绑定、校验和响应转换，不直接返回持久化实体 |
| 实现业务用例 | `-biz` 的 `service/` | 按业务动作或能力组织服务，处理授权、业务校验、事务、并发与协作。单一实现直接使用具体类，无需增加仅做转发的 `ServiceImpl` |
| 实现对外契约 | `-biz` 内的服务类或 `api/` 适配类 | 在实现模块完成接口实现与装配，调用方仅依赖契约 |
| 读写数据 | `-biz` 的 `dal/` | 归集本域 Entity、Mapper、Store 与查询逻辑。使用 XML 时将映射资源放在该模块的资源目录 |

例如，退款请求由 `RefundController` 接收，退款服务负责业务校验和事务，`RefundMapper` 访问退款表。其他业务域需要读取退款结果时，依赖退款域 `-api` 提供的查询接口。仅供退款页面使用的请求对象留在退款域实现模块。

## 模块协作

### 编译期依赖

下表约束系统内部的直接依赖。依赖图必须无环。

| 调用方 | 可依赖 | 禁止依赖 |
| --- | --- | --- |
| 网关 | 网关技术栈及自身配置 | 主服务与业务模块 |
| 主服务 | 本系统启用的业务 `-biz` 和启动配置 | 网关 |
| 技术组件 | 必要的底层技术组件 | 业务模块、主服务 |
| 业务 `-api` | `common-core` 等纯基础模块 | 其他业务 `-api`、任何 `-biz`、Spring Web、MyBatis 等实现依赖 |
| 业务 `-biz` | 本域和其他域的 `-api`、必要的技术组件 | 其他域的 `-biz`、主服务 |

### 运行期协作

- 上层业务通过下层公开契约调用基础能力。检查实际 Bean 注入方向，避免两个实现类通过彼此的接口形成循环依赖。
- 反向同步校验使用 SPI。例如基础域删除资源前需要检查业务引用，可在自身 `-api` 定义 `ReferenceChecker`，消费域在自己的 `-biz` 注册实现，基础域通过 `List<ReferenceChecker>` 逐项核查。
- 对无需同步返回结果的联动，可在发布方 `-api` 定义领域事件，由消费方 `-biz` 监听。跨系统调用遵循提供方契约，禁止直接访问其他系统的私有表、缓存和配置。

## 请求处理

应用页面、接口、登录回调和服务间 Web 调用统一使用 HTTP，精确校验来源、发行方和回调地址。适用范围与部署边界见[应用通信协议](tech-stack.md#6-应用通信协议)。

### 网关转发

- 保留 `/api/<id>/**` 完整路径并转发至 `lb://<id>-server`。原样透传 `Authorization: Bearer <jwt>`，禁止以明文用户头替代令牌或下游验签。
- 使用 Reactive Redis 限流，键格式为 `<env>:<id>:gw:rate:<route>:<key>`。超限返回 `429` 和 `Retry-After`，上游超时或不可用返回 `503`。
- SSE 和文件流关闭响应缓冲，设置 `X-Accel-Buffering: no` 和 `Cache-Control: no-cache`。统一生成或透传 `X-Request-Id`，访问日志不记录 `Authorization`、`Cookie` 等敏感凭据。

### 主服务鉴权

按[认证中心接入契约](../auth-center/contracts.md)和[认证全链路](../authentication-flow.md)处理所有受保护操作。前端权限仅控制展示，主服务逐次独立完成以下校验。

1. 本地验证 JWT 签名、`typ=at+jwt`、`alg=RS256`、`iss`、`aud`（`<id>-api`）、`client_id` 及 `scope`（含 `<id>.api`）。按 UTC 零容差校验 `nbf <= now < exp`。遇未知 `kid` 时受限刷新一次 JWKS，刷新依赖故障返回 `503`。
2. 验签通过后，以资源服务器身份逐次调用 `POST /oauth2/introspect`，核对令牌活性、声明一致性、系统角色和准入版本。普通查询与敏感操作均适用。禁止缓存内省结果或使用旧角色降级放行。
3. 根据本系统成员状态、操作权限与数据范围授权。无效或失活令牌返回 `401`，本地禁用或权限不足返回 `403`，认证中心超时、服务凭据错误或响应不一致返回 `503` 并禁止写入。

### HTTP 契约与错误处理

- 接口方法、路径、参数、状态码和数据类型与提供方 OpenAPI 一致。分页设置上限，动态排序字段使用白名单。受保护响应设置 `Cache-Control: no-store`。
- 统一错误体包含 `code`、`message` 和 `traceId`，追踪号沿用 `X-Request-Id`。捕获底层存储或协议异常时，服务端日志保留异常堆栈和根因，HTTP 响应只返回脱敏信息。
- 18 位 ID 在 OpenAPI 和 JSON 中使用字符串，拒绝数字类型的 JSON ID。前端、URL 参数和跨服务传递过程中保持完整值。

## 数据与事务

### 表归属与变更

每张业务表归属唯一业务域，由其 `-biz` 模块的 `dal/` 访问。其他域通过公开契约获取所需数据，禁止跨模块直接读写表或执行 SQL `JOIN`。技术表由对应技术组件维护。

| 文件 | 维护内容 |
| --- | --- |
| `docs/<id>/backend/schema.sql` | 纯建表结构与索引 |
| `docs/<id>/backend/init.sql` | 纯初始数据 |
| `docs/<id>/backend/README.md` | 表归属、初始化顺序和系统专有约束 |
| `docs/<id>/contracts/openapi.yaml` | 对外 HTTP 契约 |

正式上线前直接维护上述 SQL 文件，不叠加版本副本。上线后冻结已执行的历史 SQL。全仓禁用 Flyway 和物理外键。SQL 使用清晰的常规写法，不用非常规标量子查询防误跑。`ascii_bin` 列与 `utf8mb4` 字面量的条件回退放在 Java 层处理，避免在 `COALESCE` 或 `IF` 中混用。

### 主键与并发

- 自建表使用 `BIGINT UNSIGNED` 的 18 位时间序列主键，由同库 `id_sequence` 分配。前 14 位为 UTC `yyyyMMddHHmmss`，后 4 位为序列号。禁止自增和 UUID。
- 数据库使用 `utf8mb4`，时间按 UTC `DATETIME(6)` 存储。跨表写入遵循固定加锁顺序，同类记录按 `id` 升序加锁。
- 服务层界定事务范围，写入失败按事务回滚。删除前核实引用，仍有引用或发生并发冲突时返回 `409`。

## 配置与启动

| 配置项 | 约定 |
| --- | --- |
| 服务名 | `<id>-server` 和 `<id>-gateway` 分别注册到 Nacos |
| 环境隔离 | 按命名空间区分环境，同系统两服务共用专属 Group。系统标识转大写、连字符替换为下划线后追加 `_GROUP`，如 `ORDER_MANAGEMENT_GROUP` |
| 配置文件 | 分别使用 `<id>-server.yaml`、`<id>-gateway.yaml` 作为 Data ID。在各自的 `application.yaml` 中用 `spring.config.import=optional:nacos:<data-id>` 导入，禁用 `bootstrap.yaml` |
| Redis | 键前缀为 `<env>:<id>:<purpose>:<key>`，明确 TTL、失效时机和依赖故障时的处理方式。无 ACL 用户名时省略 `username` |

本地按[虚拟机环境](local-env.md)配置连接地址与本地凭据，不使用环境变量占位符。支持 IDE 直接运行 `main()`，不强制依赖仓库外手工创建的密钥或字典文件。非本地环境的敏感凭据通过外部注入，生产密钥不入库。

本地启动顺序为基础组件（MySQL、Redis、Nacos）→ 统一认证中心 → `<id>-server` → `<id>-gateway` → 前端。具体连接信息和各服务所需配置以所属系统的说明为准。

## 开发与交付

### 新增或迁移模块

1. 先确定现有业务域能否承载功能。新增独立系统时按[业务系统清单](../../systems/README.md)登记。日常功能放在所属系统内，按[仓库开发规范](../../AGENTS.md)确认范围。
2. 新增业务域时，在 `<id>-module` 的 POM 登记业务域聚合目录，由业务域 POM 聚合 `-api` 和 `-biz`。在根 POM 管理版本，在主服务 POM 引入对应 `-biz`。新增技术组件则由 `<id>-common` 聚合，使用方按需声明依赖。
3. 同步契约、表归属和初始化数据。核对 Java 根包、组件扫描、Mapper 扫描、模块依赖方向和跨域调用，确保启动时无 Bean 环。
4. 仅迁移模块目录时，保持 Maven 坐标、Java 包名、服务名和接口路径稳定。逐层核对聚合路径、父 POM 相对路径、构建命令、启动路径与文档引用。

### 验证范围

在 `systems/<id>/backend/` 聚合根目录执行 Maven 命令。优先使用工程自带的 Wrapper，无 Wrapper 时使用 `mvn`。以下 Windows 命令以退款模块为例，`-pl :<artifactId>` 按完整模块名选择项目，`-am` 同时构建所需上游模块。

```powershell
.\mvnw.cmd -q -pl :order-management-module-refund-biz -am test-compile
```

- 仅改文档、配置或 SQL 时做静态核对。源码改动默认执行受影响模块的定向编译和静态检查。交付前检查 `git status --short` 与 `git diff --check`。
- 仅在用户明确要求时执行指定测试、启动服务、连接数据库或运行 `mvn verify` 等完整验证。完整验收按授权范围覆盖网关转发、限流、流式响应、追踪与脱敏，鉴权失败和依赖故障禁写，模块隔离、启动装配、事务回滚、并发冲突与删前引用拦截。
