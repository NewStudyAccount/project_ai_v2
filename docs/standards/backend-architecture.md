# 业务系统后端架构规范

适用于仓库内**除 `auth-center/` 以外的所有业务系统 Java 后端**（`systems/<系统标识>/backend/`）。统一认证中心遵循 [docs/auth-center/architecture.md](../auth-center/architecture.md)；依赖版本以 [tech-stack.md](tech-stack.md) 为准。

## 1. 总体拓扑

每套业务系统通过 Maven 多模块拆分为 **网关（`gateway/`）+ 启动装配层（`server/`）+ 通用组件（`common/`）+ 业务模块（`module/`）**。日常以 `gateway` + `server` 双进程运行；后续某业务模块需要独立扩缩容时，可直接脱离 `server` 独立部署并调整 `gateway` 路由。

```text
前端 SPA
 ├── OIDC 登录 / 授权 ──▶ auth-center（独立单体，不接 Nacos）
 └── /api/<system>/** ──▶ gateway（Nacos: <system>-gateway）
                            └── lb://<system>-server ──▶ server（Nacos: <system>-server，仅装配启动）
                                                           ├── common/*（技术组件封装）
                                                           └── module/*（各业务域模块）
```

## 2. 标准工程结构

采用 Maven 聚合父工程，默认根包 `com.projectai.<system>`（`<system>` 为系统标识小写去连字符）。按需创建具体子模块，不留空模块或空目录。

下文用 `gateway/`、`common-core/` 等简称表示模块。以 `scaffold-app` 为例，`backend/` 下各级模块目录与 Maven `artifactId` 同名，均保留系统标识及其连字符，如 `scaffold-app-gateway/` 和 `scaffold-app-common/scaffold-app-common-core/`。Java 包名仍使用去掉连字符的系统标识。

```text
systems/<系统标识>/backend/
├── pom.xml                                # 聚合父 POM（Boot 父工程 + Cloud / Alibaba BOM）
├── gateway/                               # 本系统专属网关服务（WebFlux，独立启动）
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/projectai/<system>/gateway/
│       └── resources/application.yaml
├── server/                                # 主业务服务启动入口（Servlet MVC，唯一聚合各 *-biz）
│   ├── pom.xml                            # 引入本系统所需的 module-*-biz 与启动配置依赖
│   └── src/main/
│       ├── java/com/projectai/<system>/<System>ServerApplication.java   # 仅含启动类
│       └── resources/application.yaml     # 服务主配置
├── common/                                # 通用技术组件聚合目录（不含具体业务规则）
│   ├── pom.xml
│   ├── common-core/                       # 基础模型、通用异常、18 位 ID 生成器
│   ├── common-web/                        # 全局异常处理、ErrorResponse、traceId、分页白名单、ID 字符串序列化
│   ├── common-security/                   # JWT 验签、敏感操作内省、认证中心客户端、身份上下文
│   ├── common-mybatis/                    # MyBatis-Plus 分页与持久化基础配置
│   ├── common-redis/                      # Redis 封装与键前缀规范（按需）
│   └── ...                                # 其他技术组件按需扩展
└── module/                                # 业务模块聚合目录（按微服务边界统一拆 -api 与 -biz）
    ├── pom.xml
    ├── module-system/                     # 示例：系统管理 / RBAC 模块
    │   ├── pom.xml
    │   ├── module-system-api/             # 纯契约：对外 Api 接口、SPI 扩展点、DTO、枚举、错误码、领域事件
    │   └── module-system-biz/             # 纯实现：controller/、service/、api/（实现类）、dal/（Entity/Mapper/XML）
    ├── module-oss/                        # 示例：对象存储 / 文件模块（按需）
    │   ├── pom.xml
    │   ├── module-oss-api/
    │   └── module-oss-biz/
    └── ...                                # 其他业务模块统一按 module-<name>-api + module-<name>-biz 扩展
```

## 3. 专属网关（`gateway/`）职责

- **路由与发现**：注册 Nacos（`<system>-gateway`），转发 `/api/<system>/**` 至 `lb://<system>-server`；拆出独立微服务时只改网关路由。
- **鉴权透传**：原样透传 `Authorization: Bearer <jwt>`，**严禁剥离令牌并改传明文用户头让下游免验签**，不替代主服务验签与内省。
- **限流与容错**：基于 Reactive Redis 限流（键前缀 `<env>:<system>:gw:rate:<route>:<key>`），超限返 `429` + `Retry-After`；上游超时或不可用返 `503`。
- **流式与追踪**：SSE 与文件流路由关闭响应缓冲（`X-Accel-Buffering: no`、`Cache-Control: no-cache`）；统一生成/透传 `X-Request-Id`，访问日志严禁输出 `Authorization`、`Cookie` 等敏感凭据。
- **无状态**：不直连 MySQL，不依赖 `module/*`，不包含业务逻辑。

## 4. 模块依赖边界与防循环设计

所有业务模块统一按 `module-<name>-api`（纯契约）+ `module-<name>-biz`（纯实现）物理隔离，同时杜绝 **Maven 编译期循环依赖** 与 **Spring 启动期 Bean 循环依赖**，并确保未来可直接拆分为独立微服务。

### 4.1 编译期依赖铁律

依赖方向：`server` → `module-*-biz` → `module-*-api` / `common/*`（严格有向无环）。

- **`server/` 极简装配**：唯一同时引入各 `module-*-biz` 的模块，仅含启动类与 `application.yaml`，**禁止编写业务逻辑、Controller 或 Mapper**。
- **`common/` 纯技术化**：仅封装跨模块复用的技术组件，**禁止反向依赖 `module/*` 或 `server/`**，不含具体业务表与业务规则。
- **`*-biz` 物理隔离**：只能依赖自身与他模块的 `*-api` 及 `common/*`，**严禁依赖任何其他模块的 `*-biz`**；每张业务表归属唯一 `*-biz` 的 `dal/`，禁止跨模块 SQL `JOIN`。
- **`*-api` 绝对纯净**：仅包含对外接口、SPI 回调接口、不可变 DTO、枚举、错误码与领域事件，只允许依赖 `common-core` 等纯基础模块，**严禁 `*-api` 之间互相依赖**，严禁引入 Spring Web / MyBatis 等重依赖。

### 4.2 运行期协作与防 Bean 环

- **分层单向调用**：区分基础能力域（如 `module-system`、`module-oss`、`module-audit`）与上层业务域，默认仅允许上层调用下层，基础域不反向强依赖上层业务域。
- **反向同步校验走 SPI 扩展点**：如基础域删前需校验各业务模块是否存在引用，由基础域在自身 `*-api` 定义校验接口（如 `ReferenceChecker`），各业务域在自己的 `*-biz` 实现并注册为 Bean，基础域仅注入 `List<SPI>`，实现零反向依赖且新增模块无需修改基础域代码。
- **弱耦合联动走领域事件**：事件类定义在发布方 `*-api`，消费方在 `*-biz` 监听（未来拆独立微服务时直接切换为 MQ），避免平级业务域互相注入编排。
- **拒绝过度套壳**：`*-biz` 内部无多实现场景直接写具体 Service 类，不强建无意义的 `Service/ServiceImpl` 空转发层；Controller 禁直接暴露 `dal/` 持久化 Entity。

## 5. `common/` 核心组件约定

- **`common-core`**：18 位 `BIGINT UNSIGNED` 主键由本系统 `id_sequence` 分配，提供统一发号抽象与基础异常定义。
- **`common-security`**：
  - 无状态 OAuth2 Resource Server，严格校验 `typ=at+jwt`、`alg=RS256`、`iss`、`aud`（`<system>-api`）、`client_id`、`scope`（`<system>.api`）及零容差 UTC `nbf <= now < exp`；JWKS 遇未知 `kid` 受限刷新一次，失败返 `503`。
  - **默认敏感原则**：敏感或未分级受保护接口在本地验签后逐次调用认证中心 `POST /oauth2/introspect`（禁缓存、禁降级）；失活返 `401`，中心故障或超时返 `503` 且禁止写入。
- **`common-web`**：统一错误体 `{ "code", "message", "traceId" }`（继承 `X-Request-Id`）；受保护响应加 `Cache-Control: no-store`；分页限上限、动态排序走白名单；18 位 ID 对外 JSON 序列化为字符串且拒绝数字类型 JSON ID。
- **`common-mybatis`**：启用 MyBatis-Plus 分页插件，全库 UTC `DATETIME(6)` + `utf8mb4`；跨表写按固定表序加锁（同类按 `id` 升序），删前核查零引用（有引用返 `409`）。
- **`common-redis`（按需）**：Redis 键前缀统一 `<env>:<system>:<purpose>:<key>`，显式定义 TTL、失效时机与降级策略。

## 6. 配置、启动顺序与验收

- **配置与 Nacos**：`gateway/` 与 `server/` 共用 `<SYS>_GROUP` 并按命名空间隔离环境；`application.yaml` 通过 `spring.config.import=optional:nacos:<data-id>` 加载配置（禁用 `bootstrap.yaml`）。本地开发按 [local-env.md](local-env.md) 直填地址与凭据，不走环境变量占位符；非本地环境敏感凭据通过外部注入、不入库。
- **本地启动顺序**：基础组件（MySQL / Redis / Nacos）→ `auth-center` → `backend/server` → `backend/gateway` → `frontend`。
- **构建与验证**：在 `systems/<系统标识>/backend/` 执行 `mvn verify`（有 Wrapper 时用 `.\mvnw.cmd verify`），至少覆盖：
  1. 网关路由转发、限流 `429`、上游异常 `503`、`X-Request-Id` 透传与敏感头脱敏；
  2. JWT 本地验签 `401`、敏感接口内省失活 `401` 与中心故障 `503` 禁写；
  3. `-api / -biz` 编译隔离与无 Bean 循环启动、事务回滚、并发冲突 `409` 及删前 SPI 引用拦截。
