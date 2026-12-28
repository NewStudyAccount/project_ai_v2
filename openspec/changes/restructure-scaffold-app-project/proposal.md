# Proposal

## Why

当前 `systems/scaffold-app/backend/` 仍采用早期的 `gateway/` + `server/` 双模块结构，所有平台技术组件（Web、安全、认证中心客户端、MyBatis-Plus 与 18 位发号器）和业务域实现（`modules/rbac`、`modules/audit`）全部堆积在 `server/` 内，仅依赖单模块内的包路径与测试做软性约束，与仓库最新[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)和[通用脚手架后端设计](../../../docs/scaffold/backend/README.md)存在多处结构性偏差：`server/` 未收敛为纯启动装配层；通用底座与业务表名耦合（`DatabaseGuard` 硬编码全部 `sys_*` 业务表）；业务契约 `Actor` 直接耦合 `org.springframework.security.oauth2.jwt.Jwt` 且未按 `-api` / `-biz` 物理隔离；同时 `systems/scaffold-app/` 缺失 Maven Wrapper、`frontend/.nvmrc` 与 `frontend/.npmrc`，`server` 本地配置存在指向个人临时目录的证书路径。作为仓库首个标准业务系统实例，需立即将 `scaffold-app` 工程结构对齐至权威规范，为后续业务模块扩展和独立微服务拆分建立真实可验证的样板。

## What Changes

- **BREAKING（仅限内部工程坐标与源码包路径）**：将 `systems/scaffold-app/backend/` 从双模块（`gateway/` + `server/`）改造为符合[业务系统后端架构规范](../../../docs/standards/backend-architecture.md)的四层多模块 Maven 聚合拓扑：`gateway/` + `server/` + `common/` + `module/`。
- 建立 `common/` 通用技术聚合模块，按职责拆分为 `common-core`、`common-web`、`common-security`、`common-mybatis` 四个纯技术子模块（不建空 `common-redis`）；将 `DatabaseGuard` 改造为基于 SPI（`SchemaRequirement`）的可扩展结构守护，彻底清除 `common/` 对具体业务表的硬编码依赖；剥离 `common-web` 对 Spring Security 与持久层的反向耦合。
- 建立 `module/` 业务聚合模块，按微服务物理隔离原则将原 `modules/rbac` 与 `modules/audit` 改造为 `module-system`（`module-system-api` + `module-system-biz`）与 `module-audit`（`module-audit-api` + `module-audit-biz`）：
  - `*-api` 仅依赖 `common-core`，零 Spring Web / Spring Security / MyBatis 依赖，且 `*-api` 之间互不依赖；通过 `common-core` 不可变令牌声明对象解耦 `Actor` 与 `Jwt`。
  - `*-biz` 统一采用 `controller/`、`service/`、`dal/` 标准分层，严禁依赖其他模块的 `*-biz` 或跨模块访问独占表。
- 收敛 `server/` 为极简启动装配层，仅保留启动类（`ScaffoldAppServerApplication`）、`application.yaml` 与全装配集成/架构测试；将原有单元测试下沉至对应 `common/*` 与 `module/*-biz` 子模块，并升级架构测试以同时校验多模块 POM 依赖与字节码边界。
- 保持 `gateway/` WebFlux 无状态边界不变，补充其与 `module/*`、Servlet、JDBC 隔离的自动化校验。
- 补齐工程工具链与配置基线：在 `systems/scaffold-app/backend/` 补齐符合[技术栈与固定版本](../../../docs/standards/tech-stack.md)的 Maven Wrapper（Maven `3.9.16` / Wrapper `3.3.4`）；在 `systems/scaffold-app/frontend/` 补齐 `.nvmrc`（`22.24.0`）与 `.npmrc`（`save-exact=true`）；清理 `server/src/main/resources/application.yaml` 中指向临时目录的硬编码证书路径并规范本地配置提示位（不入库生产或个人凭据）。
- 同步更新 `docs/scaffold-app/backend/README.md` 与相关实例文档中的模块拓扑、包路径、发号器归属及本地构建启动命令。

### 目标与非目标

- **目标**：在不改变任何外部接口行为、权限规则与数据库结构的前提下，使 `systems/scaffold-app/` 的目录布局、Maven 多模块物理边界、无循环依赖架构、工具链配置与实例文档 100% 对齐仓库权威规范，并通过全量构建与测试验证。
- **非目标**：
  - 不修改[管理 API 契约](../../../docs/scaffold-app/contracts/openapi.yaml)中的路径、请求/响应结构、错误码或 18 位字符串 ID 协议；
  - 不修改[数据库设计与受控 SQL](../../../docs/scaffold-app/DATABASE.md)（`schema.sql`、`init.sql`）、发号算法及业务权限模型；
  - 不改动 `auth-center/`、认证中心契约或仓库级 `docs/standards/*`、`docs/scaffold/*` 规范；
  - 不重做前端页面 UI 视觉、交互流程或拆分前端业务组件逻辑（不触发原型优先流程）。

## Capabilities

### New Capabilities

- `scaffold-app/backend-module-architecture`：`scaffold-app` 后端 `gateway/` + `server/` + `common/` + `module/` 四层多模块拓扑、纯契约 `-api` 与实现 `-biz` 物理隔离、无编译环与无 Bean 环协作、SPI 扩展守护及自动化架构边界校验。
- `scaffold-app/project-toolchain-and-layout`：`scaffold-app` 工程目录边界、固定版本构建与运行时工具链入口（Maven Wrapper、`.nvmrc`、`.npmrc`）、本地配置安全基线及实例文档一致性。

### Modified Capabilities

## Impact

- **受影响系统与目录**：仅限 `systems/scaffold-app/backend/`、`systems/scaffold-app/frontend/`（仅工程工具链配置文件，不改业务源码）及 `docs/scaffold-app/`。严格遵循系统隔离，不触及 `auth-center/` 或其他系统。
- **调用方兼容性**：
  - 对外浏览器调用方（`systems/scaffold-app/frontend/`）与[认证中心 v1 契约](../../../docs/auth-center/contracts.md)零破坏：HTTP 路径 `/api/scaffold-app/v1/system/**`、鉴权头、响应字段、ETag 与错误体保持完全一致。
  - 内部扩展调用方（未来接入 `scaffold-app` 的新业务模块）须改用新的 Maven 坐标（`scaffold-app-module-system-api`、`scaffold-app-module-audit-api`、`scaffold-app-common-*`）与包路径（`com.projectai.scaffoldapp.common.*`、`com.projectai.scaffoldapp.module.*`），并遵循 `Actor` 使用纯令牌声明对象的签名变更。
- **与在途 OpenSpec 变更的关系**：
  - 现行正式规格库（`openspec/specs/`）为空。
  - 在途变更 [add-scaffold](../add-scaffold/proposal.md) 维护通用脚手架规格（`scaffold/*`），[standardize-scaffold-app-persistence](../standardize-scaffold-app-persistence/proposal.md) 已完成 `scaffold-app` 18 位主键与数据库完整性改造（`scaffold-app/record-identifiers`、`scaffold-app/database-integrity`）。本提案在既有持久化实现基础上完成工程多模块结构改造，复用既有的 18 位发号与库表不变式，不重复定义或覆盖上述能力。
