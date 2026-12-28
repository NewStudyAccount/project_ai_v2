# Tasks

## 1. 后端聚合父工程与工具链骨架

- [x] 1.1 更新 `systems/scaffold-app/backend/pom.xml`，注册 `common`、`module`、`server`、`gateway` 四个顶层聚合模块，并在 `<dependencyManagement>` 中统一锁定全部内部子模块坐标与 MyBatis-Plus `3.5.19`（保持 Boot `3.5.16`、Cloud `2025.0.3`、Alibaba `2025.0.0.0` 不变，不引入 Flyway），通过 `mvn help:effective-pom` 验证依赖管理解析无误
- [x] 1.2 在 `systems/scaffold-app/backend/` 补齐 Maven Wrapper（`.mvn/wrapper/maven-wrapper.properties`、`mvnw`、`mvnw.cmd`，固定 Maven `3.9.16` 与 Wrapper `3.3.4`），运行 `.\mvnw.cmd -v` 验证版本配置正确（离线受限时记录实际执行环境）

## 2. 拆分 `common/` 通用技术组件模块

- [x] 2.1 建立 `common/pom.xml` 与 `common/common-core` 模块：迁移 `Problem`、`DateTimeIdGenerator`、`IdGenerationException`，新增不可变纯值对象 `TokenClaims`，补充 `common-core` 单元测试验证校验方法与 `TokenClaims` 不变性，并通过 `dependency:tree` 验证 `common-core` 零 Spring/Web/Security/MyBatis 依赖
- [x] 2.2 建立 `common/common-web` 模块：迁移 `HttpErrors`（剥离 Security 与持久层直接引用，暴露 `send` 与 `response` 复用方法）、`Pages` 及从原 `DatabaseConfig` 抽出的 `WebConfig`（Jackson 严格字符串 ID 反序列化），补充单元/切片测试验证统一错误体 `{ code, message, traceId }`、`Cache-Control: no-store` 与数字类型 JSON ID 拒绝（400），并通过 `dependency:tree` 验证不依赖 Spring Security 与 MyBatis
- [x] 2.3 建立 `common/common-security` 模块：迁移 `AccessTokens`、`Center`（适配 `TokenClaims`）、`PublishedEndpoints`、`SecurityConfig`（在安全入口与过滤阶段捕获 `AuthenticationServiceException` 返回 503）及 `TokenClaimsAdapter`；将 `AccessTokensTest` 与 `CenterTest` 迁入本模块并运行 `mvn -pl common/common-security test` 验证全部通过
- [x] 2.4 建立 `common/common-mybatis` 模块：迁移 `MybatisConfig`（MyBatis-Plus 分页插件）、`id/` 下发号器实现（`IdGeneratorConfiguration`、`IdSequenceStore`、`IdWindow`、`MySqlDateTimeIdGenerator`），新增 `SchemaRequirement` SPI 并改造 `DatabaseGuard`（仅内置零物理外键与 `id_sequence` 校验，业务表通过 `List<SchemaRequirement>` 扩展），新增高优先级 `PersistenceErrors` 映射 `DuplicateKeyException`→409 与 `DataAccessException`/`TransactionException`→503；迁移 `IdWindowTest`、`MySqlDateTimeIdGeneratorTest` 并补充 `DatabaseGuard` SPI 与 `PersistenceErrors` 单元测试，运行 `mvn -pl common/common-mybatis test` 验证通过

## 3. 拆分 `module/` 业务契约与实现模块

- [x] 3.1 建立 `module/pom.xml`、`module/module-system/pom.xml` 与 `module/module-system/module-system-api`：迁移 `Access`、`Actor`（改用 `TokenClaims`）、`DisplayNames`、`Extension`、`Guard`、`ResourceAccess` 至 `com.projectai.scaffoldapp.module.system.api`，运行 `mvn -pl module/module-system/module-system-api test-compile dependency:tree` 验证仅依赖 `common-core` 且零重依赖
- [x] 3.2 建立 `module/module-audit/pom.xml` 与 `module/module-audit/module-audit-api`：迁移 `Audit` 接口及 `Audit.Event` 至 `com.projectai.scaffoldapp.module.audit.api`，运行 `mvn -pl module/module-audit/module-audit-api test-compile dependency:tree` 验证仅依赖 `common-core` 且不依赖 `module-system-api`
- [x] 3.3 建立 `module/module-system/module-system-biz`：按 `controller/`（`MemberController`、`RoleController`、`MenuController`）、`service/`（`Catalog`、`Changes`、`Grants`、`Members`、`Menus`、`Roles`、`RoutePolicy`、`SystemSchemaRequirement`）与 `dal/`（`MemberMapper`）迁移全部 RBAC 实现并切换为新包路径；迁移 `CatalogTest` 与 `ChangesTest` 至本模块并运行 `mvn -pl module/module-system/module-system-biz test` 验证全部通过，核对 POM 不依赖 `module-audit-biz`
- [x] 3.4 建立 `module/module-audit/module-audit-biz`：按 `controller/`（`AuditController`）、`service/`（`AuditSchemaRequirement`）与 `dal/`（`AuditStore`）迁移全部审计实现并切换为新包路径；补充审计存储与控制器单元测试并运行 `mvn -pl module/module-audit/module-audit-biz test` 验证全部通过，核对 POM 不依赖 `module-system-biz`

## 4. 收敛 `server/` 装配层、复核 `gateway/` 与升级架构测试

- [x] 4.1 清理 `systems/scaffold-app/backend/server/` 中已迁出的 `platform/` 与 `modules/` 源码，将启动类规范为 `com.projectai.scaffoldapp.ScaffoldAppServerApplication`（显式添加 `@MapperScan("com.projectai.scaffoldapp.module.*.dal")`），精简 `server/pom.xml` 仅聚合 `module-system-biz`、`module-audit-biz` 与 Nacos 依赖，验证 `server/src/main/java` 仅含唯一启动类
- [x] 4.2 清理 `server/src/main/resources/application.yaml` 中指向个人临时目录的 `app.trust-store` 与明文 `app.introspection-secret`（改为空值与明确提示位，保持直连 `192.168.99.100` 与 `spring.config.import=optional:nacos:...`，确认无 `bootstrap.yaml`），核对 `gateway/src/main/resources/application.yaml` 与 `gateway/pom.xml` 保持无状态 WebFlux 边界，运行 `mvn -pl gateway test` 验证网关测试通过
- [x] 4.3 升级 `server/src/test/java/com/projectai/scaffoldapp/ArchitectureTest.java`，覆盖全子模块 `pom.xml` 依赖矩阵（DAG、`-api` 零重依赖、`-biz` 隔离、`common/*` 不反依 `module/*`、`common-web` 无 Security、`gateway` 无 Servlet/JDBC/`module/*`、`server` 无业务类）以及全模块字节码表归属与禁 `IdWorker` 检查，运行 `mvn -pl server -Dtest=ArchitectureTest test` 验证通过
- [x] 4.4 适配 `server/src/test/java/com/projectai/scaffoldapp/ManagementIntegrationTest.java` 的包导入路径并核对 `init.sql` 相对路径，在虚拟机独立测试库（`SCAFFOLD_TEST_DB`）运行全装配集成测试验证无 Bean 循环依赖、SPI 守护与全部管理接口零回归（如测试库暂不可用则记录阻塞项）

## 5. 前端工具链基线与实例文档同步

- [x] 5.1 在 `systems/scaffold-app/frontend/` 补齐 `.nvmrc`（`22.24.0`）与 `.npmrc`（`save-exact=true`），核对 `package.json`、`package-lock.json` 与 `src/assets/theme.css` 符合基线，执行 `npm run type-check`、`npm test`、`npm run build` 验证前端零回归
- [x] 5.2 同步更新 `docs/scaffold-app/backend/README.md` 与核对 `docs/scaffold-app/README.md`、`docs/scaffold-app/frontend/README.md`，准确记录改造后的四层多模块结构、`common/*` 与 `module/*` 职责、发号器归属模块及实际可执行的验证与启动命令，检查无过期旧包路径引用

## 6. 全量交付验证

- [x] 6.1 在 `systems/scaffold-app/backend/` 执行完整 `.\mvnw.cmd verify`（或等版本 Maven `verify`）及 `dependency:tree` 复核全模块编译、打包与测试通过，核对无浮动版本、无 Flyway、无空模块
- [x] 6.2 在仓库根目录执行 `git status --short` 与 `git diff --check`，确认仅改动 `systems/scaffold-app/` 与 `docs/scaffold-app/`，无格式错误、无敏感凭据或构建产物泄露，并按实际联调状态记录跨系统联调（`auth-center` + `gateway` + `server` + `frontend`）结果

## Workflow follow-up

- 待所有任务完成、全量验证通过且用户确认后，执行 `openspec archive restructure-scaffold-app-project` 同步正式规格并归档变更。
- 归档后在仓库根目录执行 `openspec validate --all --strict` 与 `openspec validate --archived --strict` 完成最终校验。
