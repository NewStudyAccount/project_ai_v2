# Design

## Context

改造动机见 [proposal.md](proposal.md)。当前 `systems/scaffold-app/backend/` 仅包含 `gateway/` 与 `server/` 两个模块，主服务的平台代码（`platform/{authclient,persistence,security,web}`）与业务代码（`modules/{rbac,audit}`）全部堆积在 `server/` 内，存在四类具体的结构性耦合：

1. `server/` 既做启动入口又包含全部 Controller、Service、Mapper 与配置，无法满足[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)“极简装配”要求。
2. `modules/rbac/facade/Actor` 直接引用 `org.springframework.security.oauth2.jwt.Jwt`；`modules/audit/api/AuditApi` 既充当 Controller 又跨模块引用 `modules/rbac/facade/*`（`Actor`、`Guard`、`DisplayNames`）；`modules/rbac/service/*` 引用 `modules/audit/facade/Audit`。
3. `platform/web/HttpErrors` 直接依赖 `AuthenticationServiceException`（Spring Security）、`DataAccessException`/`DuplicateKeyException`（Spring JDBC/DAO）与 `IdGenerationException`；`platform/persistence/DatabaseConfig` 混入 Jackson 严格字符串 ID 配置；`platform/persistence/DatabaseGuard` 硬编码校验了全部 9 张表（含 RBAC 与审计业务表）。
4. `systems/scaffold-app/backend/` 缺少 Maven Wrapper，`systems/scaffold-app/frontend/` 缺少 `.nvmrc` 与 `.npmrc`，`server/src/main/resources/application.yaml` 残留指向个人临时目录的 `app.trust-store` 与明文内省密钥。

本次设计严格遵守[项目结构](../../../docs/standards/project-structure.md)、[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)、[技术栈与固定版本](../../../docs/standards/tech-stack.md)及[本地虚拟机环境](../../../docs/standards/local-env.md)，同时确保[管理 API 契约](../../../docs/scaffold-app/contracts/README.md)与[数据库现状](../../../docs/scaffold-app/DATABASE.md)零变更、零行为回归。

## Goals / Non-Goals

**Goals:**
- 建立 `gateway/` + `server/` + `common/` + `module/` 标准 Maven 聚合结构与严格无环的模块依赖图（DAG）。
- 实现 `module-system-api` 与 `module-audit-api` 绝对纯净（仅依赖 `common-core`，零 Spring Web / Security / MyBatis 依赖）。
- 消除 `common/` 对业务表的硬编码依赖及 `common-web` 对 Security / 持久层的反向依赖。
- 保证 Spring 全装配启动无 Bean 循环依赖，所有单元、架构与集成测试可分层执行并全部通过。
- 补齐符合固定版本基线的后端 Maven Wrapper 与前端 `.nvmrc` / `.npmrc`，清理不合规本地配置并同步实例文档。

**Non-Goals:**
- 不变更对外 HTTP 路径、请求/响应体、错误码、ETag 与 18 位字符串 ID 规则。
- 不变更 MySQL 表结构、`schema.sql`、`init.sql` 或 18 位主键发号算法。
- 不创建当前未使用的空模块（例如 `common-redis`、`module-oss`）。
- 不引入无多实现需求的 `Service/ServiceImpl` 空转发层。
- 不新增运行时第三方依赖，不调整前端 UI 视觉样式与业务页面组件（继续遵循 `docs/standards/frontend-ui.md`，仅补齐工具链文件并执行回归验证）。

## Decisions

### Decision 1: 后端 Maven 多模块拓扑与坐标划分

将 `systems/scaffold-app/backend/` 拆分为如下聚合拓扑（`groupId` 保持 `com.projectai`，根包保持 `com.projectai.scaffoldapp`）：

```text
systems/scaffold-app/backend/
├── pom.xml                                  # scaffold-app (pom) - Boot 3.5.16 + Cloud/Alibaba BOM + 内部子模块 dependencyManagement
├── mvnw / mvnw.cmd / .mvn/wrapper/          # Maven 3.9.16 / Wrapper 3.3.4
├── gateway/                                 # scaffold-app-gateway (WebFlux 独立启动，不依赖 common/* 与 module/*)
├── server/                                  # scaffold-app-server (极简启动装配层，仅聚合 module-*-biz 与 Nacos 配置)
├── common/                                  # scaffold-app-common (pom)
│   ├── common-core/                         # scaffold-app-common-core (纯 Java 基础模型、异常、发号抽象、TokenClaims)
│   ├── common-web/                          # scaffold-app-common-web (MVC 统一异常/traceId、Pages、严格字符串 ID JSON 配置)
│   ├── common-security/                     # scaffold-app-common-security (JWT 验签、Center 客户端与内省、SecurityConfig)
│   └── common-mybatis/                      # scaffold-app-common-mybatis (MP 分页、MySQL 发号池实现、SPI 数据库守护、持久层异常映射)
└── module/                                  # scaffold-app-module (pom)
    ├── module-system/                       # scaffold-app-module-system (pom)
    │   ├── module-system-api/               # scaffold-app-module-system-api (仅依赖 common-core)
    │   └── module-system-biz/               # scaffold-app-module-system-biz (controller/service/dal，独占 7 张 RBAC 表)
    └── module-audit/                        # scaffold-app-module-audit (pom)
        ├── module-audit-api/                # scaffold-app-module-audit-api (仅依赖 common-core)
        └── module-audit-biz/                # scaffold-app-module-audit-biz (controller/service/dal，独占 sys_audit 表)
```

**理由与备选方案：**
- 选择将原 `modules/rbac` 命名为 `module-system`、原 `modules/audit` 命名为 `module-audit`，完全对齐[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)与[通用脚手架后端设计](../../../docs/scaffold/backend/README.md)中的标准模块名。
- 考虑过将 `audit` 合并入 `module-system` 以减少模块数，但放弃该方案：两者已有清晰的表归属边界（7 张 RBAC 表 vs `sys_audit`）且需要验证多个 `module-*-biz` 并存时的跨模块 `-api` 隔离与无环装配能力。
- 主服务当前不直接访问 Redis（仅网关做响应式限流），按“按需创建、不留空模块”原则暂不建立 `common-redis`。

### Decision 2: 现有源码与测试迁移映射

| 原路径（`com.projectai.scaffoldapp.*`） | 目标模块 | 新包路径与类名（`com.projectai.scaffoldapp.*`） |
| --- | --- | --- |
| `ServerApplication` | `server` | `ScaffoldAppServerApplication`（保留启动类，加 `@MapperScan("com.projectai.scaffoldapp.module.*.dal")`） |
| `platform.web.Problem` | `common-core` | `common.core.exception.Problem` |
| `platform.persistence.id.DateTimeIdGenerator` | `common-core` | `common.core.id.DateTimeIdGenerator` |
| `platform.persistence.id.IdGenerationException` | `common-core` | `common.core.id.IdGenerationException` |
| （新增纯值对象） | `common-core` | `common.core.security.TokenClaims` |
| `platform.web.HttpErrors`、`Pages` | `common-web` | `common.web.HttpErrors`、`common.web.Pages` |
| `platform.persistence.DatabaseConfig`（Jackson 严格字符串部分） | `common-web` | `common.web.WebConfig` |
| `platform.authclient.Center` | `common-security` | `common.security.Center` |
| `platform.security.{AccessTokens,PublishedEndpoints,SecurityConfig}` | `common-security` | `common.security.{AccessTokens,PublishedEndpoints,SecurityConfig}` + `TokenClaimsAdapter` |
| `platform.persistence.DatabaseConfig`（MP 分页部分） | `common-mybatis` | `common.mybatis.MybatisConfig` |
| `platform.persistence.DatabaseGuard` | `common-mybatis` | `common.mybatis.guard.{DatabaseGuard,SchemaRequirement}` |
| `platform.persistence.id.{IdGeneratorConfiguration,IdSequenceStore,IdWindow,MySqlDateTimeIdGenerator}` | `common-mybatis` | `common.mybatis.id.*` |
| `modules.rbac.facade.{Access,Actor,DisplayNames,Extension,Guard,ResourceAccess}` | `module-system-api` | `module.system.api.*` |
| `modules.rbac.api.{MemberApi,RoleApi,MenuApi}` | `module-system-biz` | `module.system.controller.{MemberController,RoleController,MenuController}` |
| `modules.rbac.service.{Catalog,Changes,Grants,Members,Menus,Roles,RoutePolicy}` | `module-system-biz` | `module.system.service.*` + `SystemSchemaRequirement` |
| `modules.rbac.persistence.MemberMapper` | `module-system-biz` | `module.system.dal.MemberMapper` |
| `modules.audit.facade.Audit` | `module-audit-api` | `module.audit.api.Audit` |
| `modules.audit.api.AuditApi` | `module-audit-biz` | `module.audit.controller.AuditController` |
| `modules.audit.persistence.AuditStore` | `module-audit-biz` | `module.audit.dal.AuditStore` |
| （新增审计表约束声明） | `module-audit-biz` | `module.audit.service.AuditSchemaRequirement` |

测试同步下沉：
- `IdWindowTest`、`MySqlDateTimeIdGeneratorTest` → `common-mybatis/src/test`
- `AccessTokensTest`、`CenterTest` → `common-security/src/test`
- `CatalogTest`、`ChangesTest` → `module-system-biz/src/test`
- 新增 `common-web` 单元/切片测试与 `module-audit-biz` 测试
- `ArchitectureTest` 与 `ManagementIntegrationTest` 保留在 `server/src/test` 验证全局装配与架构约束

### Decision 3: `module-system-api` 纯净性与 `TokenClaims` 解耦

原 `Actor` 记录类持有 `org.springframework.security.oauth2.jwt.Jwt`，若直接迁入 `module-system-api` 将迫使所有业务 `-api` 模块传递依赖 Spring Security JOSE。

**方案：**
- 在 `common-core` 定义纯 Java 不可变记录 `TokenClaims(String tokenValue, String issuer, String subject, String jti, String clientId, Set<String> audience, Set<String> scopes, Instant expiresAt)`。
- `module-system-api` 中的 `Actor` 改为 `record Actor(TokenClaims token, Access.Identity identity, String trace)`，彻底摆脱任何 Spring/Security/Web 依赖。
- 在 `common-security` 提供 `TokenClaimsAdapter.from(Jwt)`，并让 `Center` 对外方法接收 `TokenClaims`（内省与目录调用只需 `tokenValue`、`issuer`、`subject`、`jti`、`clientId`、`audience`、`scopes`、`expiresAt`）。
- 这样 `module-system-api` 与 `module-audit-api` 的唯一编译依赖均为 `common-core`。

### Decision 4: `module-system` 与 `module-audit` 双向交互的无环保证

两个业务模块存在业务协作：RBAC 管理写入需要记录审计，审计查询需要解析操作人显示名并受 `@Guard("sys.audit.read")` 保护。

- **Maven 编译期 DAG**：
  - `module-system-api` → `common-core`
  - `module-audit-api` → `common-core`
  - `module-system-biz` → `module-system-api`、`module-audit-api`、`common-{core,web,security,mybatis}`
  - `module-audit-biz` → `module-audit-api`、`module-system-api`、`common-{core,web,mybatis}`
  - `server` → `module-system-biz`、`module-audit-biz`
  - 严格满足：`*-api` 之间零互依，`*-biz` 之间零互依，编译顺序确定且无环。
- **Spring 运行期 Bean DAG**：
  - `AuditController`（`module-audit-biz`）→ `DisplayNames`（由 `Members` 在 `module-system-biz` 实现）→ `Audit`（由 `AuditStore` 在 `module-audit-biz` 实现）→ `JdbcTemplate` / `ObjectMapper` / `DateTimeIdGenerator`。
  - `RoutePolicy`（`module-system-biz`）→ `Audit`（`AuditStore`）、`Members`、`Grants`、`Catalog`、`ObjectProvider<RequestMappingHandlerMapping>`（延迟获取，不形成构造环）。
  - Bean 依赖图单向终结于基础组件，零循环依赖，无需 `@Lazy` 补丁。

### Decision 5: `common-web` 职责纯粹化与分模块异常处理

为避免 `common-web` 引入 `spring-boot-starter-security` 或 `spring-jdbc`：
- `common-web` 提供 `HttpErrors`（`OncePerRequestFilter` + `@RestControllerAdvice`，最低兜底优先级，处理 `Problem`、`IdGenerationException` 及 Spring MVC 400/404 异常，暴露 `send(req, res, status)` 与 `response(req, Problem)` 供复用）、`Pages` 以及 `WebConfig`（承载原 `DatabaseConfig` 的 `strictStringIdentifiers` Jackson 配置）。
- `common-security` 在 `SecurityFilterChain` 的 `AuthenticationEntryPoint` 与高优先级安全异常过滤逻辑中捕获 `AuthenticationServiceException`，调用 `HttpErrors.send(req, res, 503)`。
- `common-mybatis` 提供高优先级 `@RestControllerAdvice`（`@Order(Ordered.HIGHEST_PRECEDENCE + 50)`，`PersistenceErrors`），专门捕获 `DuplicateKeyException`（映射为 409）与 `DataAccessException` / `TransactionException`（映射为 503），委托 `HttpErrors.response(req, problem)` 输出完全一致的 `{ traceId, code, message }` 错误体。

### Decision 6: 基于 SPI 的 `DatabaseGuard` 去业务化

按[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)第 4.1 与 4.2 节，`common/` 不得包含具体业务表名与业务规则：
- 在 `common-mybatis` 定义 `SchemaRequirement` SPI 接口：
  - `Set<String> requiredTables()`（声明本模块独占表，均须满足存在且具备单列主键 `id`）
  - `Map<String, List<List<String>>> requiredUniqueConstraints()`（声明各表必选非主键唯一约束列序）
  - `default void verifyInvariants(JdbcTemplate db) {}`（模块自定义初始化不变式检查）
- `DatabaseGuard` 注入 `JdbcTemplate` 与 `List<SchemaRequirement>`：先校验全库零物理外键与 `id_sequence` 单例/主键/唯一约束/末号合法性，再遍历全部 `SchemaRequirement` 逐一验证表存在性、单列主键 `id`、唯一约束及自定义不变式。
- `module-system-biz` 提供 `SystemSchemaRequirement`（7 张 RBAC 表约束、`sys_policy` 单例及 `ADMIN` 角色检查）；`module-audit-biz` 提供 `AuditSchemaRequirement`（`sys_audit` 表与主键 `id`）。新增未来业务模块时只需实现该 SPI，无需修改 `common-mybatis`。

### Decision 7: 架构测试升级与工具链/配置基线

- **架构测试（`server/src/test/.../ArchitectureTest`）**：
  - 同时解析聚合父 POM 及全部子模块 `pom.xml`，断言依赖矩阵满足 DAG 与隔离铁律（`server` 不含业务类、`gateway` 不含 Servlet/JDBC/`module/*`、`common/*` 不依赖 `module/*` 或 `server`、`common-web` 不依赖 Security、`*-api` 仅依赖 `common-core`、`*-biz` 不依赖他模块 `*-biz`）。
  - 扫描所有 `common/*` 与 `module/*` 编译产物字节码，延续并强化既有的防 `IdWorker`、防跨模块表访问、防业务模块直连 `id_sequence` 断言。
- **工具链与配置**：
  - 后端通过标准 Maven Wrapper `3.3.4` 锁定 Maven `3.9.16`（不引入额外运行时依赖）。
  - 前端补充 `.nvmrc`（`22.24.0`）和 `.npmrc`（`save-exact=true`），不改 `package.json` 依赖清单。
  - `server/src/main/resources/application.yaml` 保持直连 `192.168.99.100` 的 MySQL 与 Nacos 配置，移除指向个人脑目录的 `app.trust-store` 绝对路径与明文 `app.introspection-secret`（改为空字符串配明确提示注释，符合 `AGENTS.md` 安全规范与 `Center.active` 缺密钥返 503 的既有安全策略）。

## Risks / Trade-offs

- **[Risk] 组件扫描或 MyBatis Mapper 扫描路径在拆包后遗漏，导致启动找不到 Bean 或 Mapper** → **Mitigation**: `ScaffoldAppServerApplication` 放在根包 `com.projectai.scaffoldapp` 下确保默认扫描全部 `common.*` 与 `module.*`，并显式配置 `@MapperScan("com.projectai.scaffoldapp.module.*.dal")`；通过 `ManagementIntegrationTest` 启动完整 Spring Context 验证全部 Bean 注入与 Mapper 绑定。
- **[Risk] 异常处理器拆分至 `common-web` 与 `common-mybatis` 后，优先级不当导致 `DuplicateKeyException` 被兜底为 503 而非 409** → **Mitigation**: `PersistenceErrors` 显式标注高于 `HttpErrors` 的 `@Order`，并在 `common-mybatis` 与 `server` 集成测试中覆盖 `DuplicateKeyException → 409`、`IdGenerationException → 503` 与 `AuthenticationServiceException → 503`。
- **[Risk] `ManagementIntegrationTest` 执行依赖虚拟机 MySQL 的独立临时库（`SCAFFOLD_TEST_DB`）且引用 `../../../../docs/scaffold-app/backend/init.sql`** → **Mitigation**: 保持 `server/` 相对仓库根目录层级不变（`systems/scaffold-app/backend/server`），核对 `init.sql` 路径解析并在验证阶段使用独立测试库执行全套集成测试；如外部数据库不可达则如实记录未验证范围。
- **[Risk] 宿主机默认 Maven/Node 版本与基线存在差异，Maven Wrapper 首次拉取可能受网络影响** → **Mitigation**: 实施时先确认 Wrapper 属性配置与本地执行可用性，如离线环境无法下载则如实汇报并改用兼容 Maven 工具链验证依赖树与编译测试。
- **[Risk] 仓库中存在已完待归档的在途变更 `standardize-scaffold-app-persistence`** → **Mitigation**: 保持原有 18 位发号逻辑与表结构校验语义原封不动迁移，不改动其验收标准；实施本变更前确认 `git status` 现场整洁，待全部验证通过后独立归档。

## Migration Plan

1. **前置确认**：确认 `git status --short` 无未处理冲突；按 `openspec validate restructure-scaffold-app-project --type change --strict` 通过严格校验。
2. **自底向上重构构建**：先更新根 `pom.xml` 并建立 `common/*` 四个子模块 → 再建立 `module/module-system` 与 `module/module-audit` 的 `-api` / `-biz` → 再收敛 `server/` 启动类、配置与架构/集成测试 → 最后复核 `gateway/`、补齐后端 Maven Wrapper 与前端 `.nvmrc`/`.npmrc` 并更新 `docs/scaffold-app/`。
3. **分层验证**：
   - 后端在 `systems/scaffold-app/backend/` 执行全量构建、依赖树检查与测试（`verify` 及集成测试）。
   - 前端在 `systems/scaffold-app/frontend/` 执行 `npm run type-check`、`npm test`、`npm run build` 确认零回归。
4. **回滚策略**：本次改造不涉及数据库结构变更、不改历史 SQL、不改对外接口契约；若实施过程或联调验证出现不可接受回归，可直接通过版本控制回退 `systems/scaffold-app/` 与 `docs/scaffold-app/` 的文件改动即可完全恢复原双模块状态，无数据清理或迁移恢复成本。
