# Spec Delta

## Purpose

定义 `systems/scaffold-app/backend/` 的多模块 Maven 拓扑、纯契约与实现物理隔离、编译期与运行期无循环依赖约束、可扩展启动守护及外部行为零回归边界，确保该实例严格对齐[业务系统后端架构规范](../../../../../../docs/standards/backend-architecture.md)并支持后续按微服务拆分。

## ADDED Requirements

### Requirement: 后端四层多模块拓扑与职责收敛
`systems/scaffold-app/backend/` MUST 采用聚合父工程组织 `gateway/`、`server/`、`common/` 与 `module/` 四个顶层目录，各子模块职责边界清晰且不保留空模块或空目录。

#### Scenario: 聚合构建覆盖全部标准分层
- **WHEN** 在 `systems/scaffold-app/backend/` 解析聚合父 POM 并执行全量构建与测试
- **THEN** 聚合模块按依赖顺序包含 `common`（`common-core`、`common-web`、`common-security`、`common-mybatis`）、`module`（`module-system` 与 `module-audit`，均拆为 `-api` 与 `-biz`）、`server` 与 `gateway`，且不存在空置模块

#### Scenario: 启动装配层严格极简
- **WHEN** 检查 `server/` 主源码目录与编译产物
- **THEN** `server/` 仅保留唯一应用启动类与主配置文件，不直接定义任何 REST Controller、业务 Service、持久化 Mapper 或通用工具类

### Requirement: 模块依赖单向无环与纯契约隔离
业务模块与通用模块之间的依赖关系 MUST 构成严格有向无环图，`*-api` 契约模块与 `common/` 通用模块均不得出现反向耦合或重依赖泄露。

#### Scenario: 纯契约模块零重依赖
- **WHEN** 检查 `module-system-api` 与 `module-audit-api` 的 POM 依赖树和编译产物
- **THEN** 二者仅允许依赖 `common-core`，互不依赖其他 `*-api` 或任何 `*-biz`，且不引入 Spring Web、Spring Security、MyBatis-Plus 或 JDBC 依赖

#### Scenario: 实现模块物理隔离与无 Bean 环启动
- **WHEN** 检查 `module-system-biz` 与 `module-audit-biz` 的依赖声明并启动主服务装配上下文
- **THEN** 每个 `*-biz` 仅依赖自身及他模块的 `*-api` 与所需 `common/*`，绝不依赖他模块的 `*-biz`；Spring 容器完成装配启动且不发生 Bean 循环依赖

#### Scenario: 网关与通用层反向隔离
- **WHEN** 检查 `gateway/` 与 `common/*` 的依赖树和字节码引用
- **THEN** `gateway/` 不依赖 `spring-boot-starter-web`、`module/*` 或数据库驱动；`common/*` 不反向依赖 `module/*` 或 `server/`，且 `common-web` 不强依赖 Spring Security

### Requirement: 业务表归属隔离与 SPI 扩展启动守护
每张业务表 MUST 仅由唯一业务 `*-biz` 模块独占访问；通用数据库启动守护 MUST 通过扩展点收集各业务模块表约束，不得在 `common/` 中硬编码具体业务表名。

#### Scenario: 跨模块表访问与默认发号拦截
- **WHEN** 运行自动化架构校验扫描全部模块编译产物
- **THEN** `module-system-biz` 仅访问七张 RBAC 表且不访问 `sys_audit`；`module-audit-biz` 仅访问 `sys_audit` 且不访问任何 RBAC 表；任何业务模块均不直接操作 `id_sequence` 且全仓不引用 MyBatis-Plus 默认 `IdWorker`

#### Scenario: 通过扩展点执行启动库表校验
- **WHEN** 主服务启动执行数据库完整性守护检查
- **THEN** `common-mybatis` 校验全库零物理外键与 `id_sequence` 单例状态，并自动调用 `module-system-biz` 与 `module-audit-biz` 注册的库表约束扩展点完成各自独占表的存在性、单列主键 `id`、唯一约束及初始化不变式校验

#### Scenario: 缺失扩展表或存在物理外键时拒绝启动
- **WHEN** 目标逻辑库缺少任一已注册业务模块声明的表、唯一约束或存在任意物理外键
- **THEN** 启动守护抛出启动失败异常并中止主服务启动

### Requirement: 结构改造后外部行为零回归
多模块拆分完成后，网关转发、令牌本地验签与实时内省、18 位字符串 ID 往返、并发控制与操作审计 MUST 保持与[管理 API 契约](../../../../../../docs/scaffold-app/contracts/README.md)完全兼容。

#### Scenario: 全装配集成回归通过
- **WHEN** 启动全装配集成测试覆盖管理员引导、成员/角色/权限/菜单管理、操作审计、版本并发冲突（412/428）、删除引用冲突（409）与 18 位数字 JSON ID 拒绝（400）
- **THEN** 所有现有接口路径、响应结构、错误体 `{ code, message, traceId }`、`Cache-Control: no-store`、`X-Request-Id` 与 `X-Policy-Version` 行为全部通过验证

#### Scenario: 网关独立验证通过
- **WHEN** 独立运行 `gateway/` 边界与运行时测试
- **THEN** 网关继续保持路径透传、Bearer 透传与敏感头剥离、60 秒固定窗口限流（429 + `Retry-After`）、异常与上游故障返回 503 且日志不泄露敏感凭据
