# 业务系统微服务架构与后端模块结构规范

[项目结构](PROJECT_STRUCTURE.md) · [技术栈与固定版本](TECH_STACK.md) · [AI 开发规范](AGENTS.md) · [认证中心接入契约](docs/auth-center/contracts.md) · [业务系统清单](systems/README.md)

本规范适用于仓库内**除统一认证中心（`auth-center/`）以外的所有业务系统 Java 后端**（位于 `systems/<系统标识>/backend/`）。统一认证中心作为前后端一体的单体应用独立部署，遵循[认证中心单体应用结构](docs/auth-center/APP_STRUCTURE.md)，不接入 Nacos 或微服务网关。

## 1. 总体微服务拓扑与演进策略

为兼顾**各业务系统自治、标准微服务架构**与**单机部署的资源控制**，每个业务系统的后端统一采用**“系统专属网关服务 + 系统主业务服务（内部严格模块隔离）”**架构：

```text
浏览器 / 业务前端 SPA（Nginx 托管静态资源）
   ├── OIDC 登录 / 授权 / 个人会话 ──────────────────▶ auth-center（独立单体，不接 Nacos）
   └── 本系统 API（/api/<system>/**）
        └──▶ systems/<system>/backend/gateway（本系统网关微服务，Nacos: <system>-gateway）
               └── lb://<system>-server
                    └──▶ systems/<system>/backend/server（本系统主业务微服务，Nacos: <system>-server）
                           ├── modules/<module-a>（独占表、无外键、门面接口）
                           ├── modules/<module-b>（同进程严格模块隔离）
                           └── ...（未来按需直接拆为 backend/ 下独立微服务子模块）
```

1. **每套业务系统标配双服务（`gateway/` + `server/`）**：不设跨系统共用的总网关，每个业务系统在自己的 `systems/<系统标识>/backend/` 下独立维护**专属网关服务**与**主业务服务**，实现业务系统间路由、限流、发布与故障完全隔离。
2. **同系统内采用模块隔离、不拆微服务**：单机部署下，同一业务系统内的多个业务领域全部运行在 `server/` 主业务服务中，通过严格的**模块隔离**（独立包边界、独占数据表、无物理外键、跨模块仅经 `facade/` 或公开 `service` DTO 协作）避免过度拆微服务带来的资源与事务开销。
3. **平滑拆分就绪**：未来当系统内某个业务模块（例如内容模块中的搜索或评论）需要独立扩缩容时，只需在 `systems/<系统标识>/backend/` 下新增一个兄弟微服务子模块（例如 `search/`），注册到 Nacos，再将**本系统 `gateway/`** 的对应路由规则切至新服务即可，其他业务系统零受影响。

## 2. 明确剔除的设计项

| 剔除项 | 原因与替代做法 |
| --- | --- |
| **数据库物理外键（`FOREIGN KEY`）** | 严禁在业务库建立物理外键。外键会阻断跨模块/跨服务拆分并引发跨表锁竞争；所有引用完整性、归属校验、启用状态校验、树形防环与删前零引用检查一律在业务服务事务与固定锁序内完成 |
| **Flyway 自动数据库迁移组件** | 业务后端严禁引入 `flyway-core`/`flyway-mysql`，服务启动时不自动执行 DDL；建表与变更 SQL 统一维护在 `docs/<系统标识>/backend/` 受控 SQL 脚本，由开发/运维在目标库显式执行 |
| **跨系统共用的单一总网关** | 避免不同业务系统的路由变更、限流策略和重启互相牵连。改为每套业务系统独立维护 `backend/gateway/` |
| **同系统内过度拆分微小微服务** | 单机部署下同系统拆成多个业务 JVM 会成倍放大内存消耗与分布式事务复杂度。统一采用 `server/` 内严格模块隔离，留好拆分边界 |
| **按技术类型平铺的旧三层目录**（`controller/`、`service/`、`repository/`、`model/`） | 跨业务耦合严重且无法按模块拆分。统一改为纵向业务模块 `modules/<module>/` 内聚 |
| **空转发层与强制 `Service/ServiceImpl` 套壳** | 无多实现场景直接写具体服务类；简单读写允许本模块服务直调本模块 `Mapper`，避免为仪式感强建贫血 `domain/`、仓储接口或五层对象转换 |
| **过时的 `bootstrap.yaml`** | Spring Boot 3 + Spring Cloud 2025 统一在 `application.yaml` 中使用 `spring.config.import` 接入 Nacos |
| **网关层替代业务鉴权 / 透传明文用户头** | 严禁网关验完签后只透传明文 `X-User-Id` 而让下游免验签（防内网绕过伪造身份）。`gateway/` 原样透传 `Authorization: Bearer <jwt>`，`server/` 作为独立 OAuth2 Resource Server 独立验签、校验受众与本地权限，并按契约执行敏感操作实时内省 |
| **认证中心专属组件** | 业务网关与主业务服务均不引入 Spring Authorization Server、Spring Session，不维护浏览器登录会话，不自建员工账号密码表 |

## 3. 业务系统后端标准工程结构

每个业务系统在 `systems/<系统标识>/backend/` 下采用 **Maven 聚合父工程**（共用一份 `mvnw` Wrapper 与固定 BOM 依赖管理），下辖 `gateway/`（本系统网关服务）与 `server/`（本系统主业务服务）两个独立构建、独立启动的微服务子模块。默认根包 `com.projectai.<system>`（`<system>` 为系统标识小写去连字符，如 `ordermanagement`）：

```text
systems/<系统标识>/backend/
├── pom.xml                                      # 聚合父 POM：继承 Boot 3.5.16，导入 Cloud & Alibaba BOM
├── mvnw
├── mvnw.cmd
├── .mvn/wrapper/maven-wrapper.properties
├── gateway/                                     # 本系统专属网关微服务（Nacos: <system>-gateway）
│   ├── pom.xml                                  # Spring Cloud Gateway WebFlux + LoadBalancer + Nacos + Reactive Redis
│   └── src/
│       ├── main/
│       │   ├── java/com/projectai/<system>/gateway/
│       │   │   ├── <System>GatewayApplication.java
│       │   │   ├── config/                      # CORS、限流 KeyResolver、安全响应头与路由配置
│       │   │   ├── filter/                      # traceId 生成/透传、敏感头脱敏日志、SSE/流式透传
│       │   │   └── error/                       # 网关级统一 JSON 异常映射（404/429/502/503/504）
│       │   └── resources/
│       │       └── application.yaml             # 默认非敏感配置 + spring.config.import 接入 Nacos
│       └── test/
│           └── java/com/projectai/<system>/gateway/
└── server/                                      # 本系统主业务微服务（Nacos: <system>-server）
    ├── pom.xml                                  # Spring Boot Web + Security Resource Server + MyBatis-Plus + Nacos（不含 Flyway）
    └── src/
        ├── main/
        │   ├── java/com/projectai/<system>/
        │   │   ├── <System>ServerApplication.java
        │   │   ├── platform/                    # 本服务横向技术底座（不含具体业务规则）
        │   │   │   ├── security/                # Resource Server JWT 零容差校验、敏感操作内省拦截、身份上下文
        │   │   │   ├── authclient/              # 调用认证中心（内省、目录、准入核验）的统一客户端
        │   │   │   ├── web/                     # 统一异常映射、ErrorResponse、traceId 透传、分页与排序白名单
        │   │   │   ├── persistence/             # MyBatis-Plus 分页、有序 ID 分配、大整数字符串序列化
        │   │   │   ├── cache/                   # Redis 键前缀构造、缓存/限流/PubSub 封装（按需）
        │   │   │   └── storage/                 # 私有对象存储与受控读取适配器（按需）
        │   │   └── modules/                     # 纵向业务模块（同进程严格隔离，面向未来直接拆分）
        │   │       └── <module>/                # 全小写模块名，例如 article、review、member
        │   │           ├── api/                 # Controller、入参校验与响应映射
        │   │           │   └── dto/             # Request / Response DTO（禁直接暴露持久化 Entity）
        │   │           ├── facade/              # （跨模块协作时）对外暴露的纯 DTO/ID 接口与事件定义
        │   │           ├── service/             # 应用服务：本地权限与数据范围校验、用例编排、事务与锁序
        │   │           ├── domain/              # （按需）复杂状态机、值对象与纯业务规则（无框架/DB 依赖）
        │   │           └── persistence/         # MyBatis-Plus Mapper 与表映射 Entity（仅本模块可见）
        │   └── resources/
        │       ├── application.yaml             # 默认非敏感配置 + spring.config.import 接入 Nacos
        │       └── mapper/<module>/             # （按需）复杂查询自定义 MyBatis XML
        └── test/
            ├── java/com/projectai/<system>/
            │   ├── ArchitectureTest.java        # 模块隔离边界守卫测试（禁止跨模块访问 persistence）
            │   ├── platform/                    # JWT 零容差校验、敏感操作内省 503、统一错误体测试
            │   └── modules/<module>/            # 规则单测、接口越权测试、事务回滚与删前引用测试
            └── resources/
                └── application-test.yaml
```

> `platform/` 下标注“按需”的子包以及 `modules/<module>/facade/`、`domain/`、`resources/mapper/<module>/` 仅在实际需要时创建，不留空目录。未来若从 `server/` 拆出独立业务微服务，直接作为 `systems/<系统标识>/backend/` 下的新子模块并入父 `pom.xml` 管理。

## 4. 专属网关服务（`backend/gateway/`）职责规范

网关采用 **Spring Cloud Gateway Server WebFlux（Netty 响应式）** + **Spring Cloud LoadBalancer** + **Nacos Discovery/Config** + **Reactive Redis**（**严禁在 `gateway/pom.xml` 引入 `spring-boot-starter-web` Servlet 依赖**，以免与 WebFlux 冲突）。

| 能力 | 规范要求 |
| --- | --- |
| **服务发现与动态路由** | Nacos 服务名 `<system>-gateway`，与主服务共用本系统 Group（如 `ORDER_MANAGEMENT_GROUP`），Data ID `<system>-gateway.yaml`。将 `/api/<system>/**` 经 `lb://<system>-server` 转发至主业务服务；未来拆出独立模块微服务后仅改本系统网关动态路由即可 |
| **鉴权透传与纵深防御** | 原样透传 `Authorization` 头，**绝不剥离或替换为不受信任的自定义用户头**，也不替代主服务的敏感操作实时内省；网关负责统一 CORS、安全响应头与基础防滥用 |
| **限流与超时保护** | 基于 Reactive Redis 实现按 IP / 路由的分布式限流（键前缀 `<env>:<system>:gw:rate:<route>:<key>`），超限返回 `429 RATE_LIMITED` 与 `Retry-After`；配置合理连接与响应超时，上游不可用时映射为 `503 DEPENDENCY_UNAVAILABLE` |
| **SSE 与文件流透传** | 对 SSE 端点（如 `/api/<system>/v1/<module>/notices/stream`）和受控文件流下载路由显式关闭响应缓冲与超时截断（附加 `X-Accel-Buffering: no`、`Cache-Control: no-cache`） |
| **追踪与脱敏** | 入口统一生成或透传 `X-Request-Id`（`traceId`）写入响应头与日志；访问日志严禁记录 `Authorization`、`Cookie`、`X-User-Access-Token` 及查询参数中的敏感凭据 |
| **无业务状态** | 网关不直连业务 MySQL 数据库、不包含具体业务领域逻辑 |

## 5. 主业务服务（`backend/server/`）模块隔离与拆分铁律

为了让主业务服务在单机部署时以单进程高效运行，同时具备**随时将任意模块直接拆分为独立微服务**的能力，`server/` 内部必须遵守以下 5 条硬边界：

```text
api ──▶ service ──▶ domain（按需）
           │
           ├──▶ 本模块 persistence（独占表，严禁跨模块访问）
           ├──▶ 其他模块 facade / 公开 service（仅传 ID 与不可变 DTO）
           └──▶ 进程内领域事件（拆分后直接切为 MQ）
所有业务模块 ──▶ platform（单向依赖）
```

| 规则 | 具体约束 | 对未来拆分的价值 |
| --- | --- | --- |
| **表归属唯一且无外键** | 每张业务表由且仅由一个模块的 `persistence/` 独占写入，严禁建物理外键，严禁跨模块 SQL `JOIN` 或注入他模块 `Mapper` | 拆出独立微服务时可直接按表清单独立分库，无外键与跨表 SQL 羁绊 |
| **跨模块仅走门面契约** | 模块 A 调用模块 B 必须经模块 B 暴露的 `facade/`（或公开 `service`），参数与返回值只用基础 ID 与不可变 DTO，不传递持久化 `Entity` | 拆分时只需将 `facade` 的本地实现替换为 HTTP/RPC 客户端，上层业务代码零重写 |
| **弱耦合走领域事件** | 搜索索引刷新、通知发送、热点统计等非强一致联动优先发布模块事件（首期用进程内事件总线），核心强一致操作才纳入同一本地事务 | 拆分后仅需将事件总线切换为消息队列，无需重构业务编排 |
| **固定锁序与删前核查** | 各系统在 `docs/<系统标识>/DATABASE.md` 登记表级固定加锁顺序（同类按 `id` 升序）；删前通过目标模块门面或反向索引完成零引用核查，有引用返回 `409` | 无物理外键下保障并发安全与数据一致性，避免死锁 |
| **架构测试守卫边界** | 在 `ArchitectureTest` 中断言依赖方向（禁止 `modules.A` 引用 `modules.B.persistence`、禁止 `platform` 引用 `modules`） | 防止长期迭代中模块边界腐化 |

## 6. 主业务服务横向底座（`server/.../platform/`）必选能力

1. **身份校验与敏感操作内省（`platform/security/` + `platform/authclient/`）**
   - 配置 Spring Security OAuth2 Resource Server（`SessionCreationPolicy.STATELESS`），仅接受网关透传的 `Authorization: Bearer <jwt>`。
   - 严格校验 `typ=at+jwt`、`alg=RS256`、`iss`、`aud`（含 `<系统标识>-api`）、`client_id`（登记 SPA 白名单）、`scope`（含 `<系统标识>.api`）及零容差 UTC `nbf <= now < exp`。JWKS 遇未知 `kid` 受限刷新一次，无可用公钥且刷新失败返回 `503`。
   - **默认敏感原则**：按本系统契约区分普通与敏感操作；敏感或未分级受保护接口在本地验签通过后逐次调用认证中心 `POST /oauth2/introspect` 实时校验（禁止缓存或降级）；失活返 `401`，中心故障/超时/凭据失效返 `503` 且禁止写入。
   - 认证中心内省、目录与准入核验统一经 `platform/authclient/` 调用，敏感请求头全链路脱敏。
2. **统一 Web 契约（`platform/web/`）**
   - 全局异常映射为 `{ "code", "message", "traceId" }`（与网关、认证中心错误体完全一致），继承网关透传的 `X-Request-Id`；受保护响应附带 `Cache-Control: no-store`；分页限上限、动态排序走白名单。
3. **持久化与受控 SQL（`platform/persistence/`）**
   - MyBatis-Plus 启用分页插件（`mybatis-plus-jsqlparser`），全库 UTC `DATETIME(6)` + `utf8mb4`；`BIGINT UNSIGNED` 主键对外序列化为字符串；不引入 Flyway，建表与初始化 SQL 统一维护在 `docs/<系统标识>/backend/` 下受控 SQL 文件，严禁物理外键。
4. **缓存与分布式协同（`platform/cache/`，按需）**
   - Redis 键前缀统一 `<环境>:<系统标识>:<用途>:<业务键>`，显式定义 TTL、主动失效与降级策略。

## 7. 配置、Nacos、启动顺序与共享演进

- **Nacos 接入**：本系统的 `gateway/` 与 `server/` 均通过 `spring-cloud-starter-alibaba-nacos-discovery` 和 `spring-cloud-starter-alibaba-nacos-config` 接入 Nacos，共用本系统 Group，按环境隔离命名空间；各自 `application.yaml` 仅放非敏感默认值并通过 `spring.config.import=optional:nacos:<data-id>` 加载集中配置；所有数据库、Redis、对象存储与内省密钥仅通过运行环境变量注入。
- **本机虚拟机环境与启动顺序**：本地联调统一指向虚拟机 `192.168.99.100`（见[本地开发与联调环境](AGENTS.md#本地开发与联调环境)），单系统启动顺序为：基础组件（MySQL/Redis/Nacos）→ 认证中心 `auth-center` → 主业务服务 `backend/server` → 本系统网关 `backend/gateway` → 前端 SPA。
- **仓库级共享库时机**：首个业务系统先在各自 `gateway/` 与 `server/platform/` 内迭代验证；当第二套业务系统立项且需要复用通用网关过滤器、JWT 校验器、内省拦截与错误体时，再提取到仓库根目录 `shared/` 作为独立版本共享模块。

## 8. 构建与验收要求

在 `systems/<系统标识>/backend/` 根目录通过聚合父工程一键构建并校验两个微服务（Windows PowerShell 使用 `.\mvnw.cmd`，其他平台使用 `./mvnw`）：

```powershell
.\mvnw.cmd -v
.\mvnw.cmd dependency:tree
.\mvnw.cmd verify
```

至少覆盖以下验证项：
1. **本系统网关专项（`gateway/`）**：Nacos 路由转发至 `lb://<system>-server`、限流返回 `429`、上游超时/不可用返回 `503`、`X-Request-Id` 透传、SSE 不缓冲透传、敏感请求头不进日志。
2. **认证与敏感操作（`server/`）**：有效 JWT 本地通过普通接口、过期/错受众/错类型 JWT 返回 `401`、敏感接口内省失活返回 `401`、内省异常返回 `503` 且拒绝写入。
3. **模块隔离与无外键事务（`server/`）**：`ArchitectureTest` 跨模块依赖守卫通过、复杂状态机边界、并发冲突 `409`、删前逻辑引用拦截、事务回滚及受控 SQL 空库执行核验。
