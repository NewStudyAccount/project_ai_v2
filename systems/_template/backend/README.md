# Java 后端设计模板

[系统说明](../README.md) · [业务后端统一模块结构](../../../BACKEND_STRUCTURE.md) · [项目结构](../../../PROJECT_STRUCTURE.md) · [固定版本](../../../TECH_STACK.md) · [接口契约](../contracts/README.md)

本系统的 Java 后端（`systems/<系统标识>/backend/`）采用 Maven 聚合父工程，标配**本系统专属网关服务（`gateway/`）+ 主业务服务（`server/`）**两个微服务，均注册到 Nacos；主业务服务内采用严格模块隔离而不拆分为多个微服务，便于单机部署及日后直接拆分。目录树、`platform/` 横向底座、模块边界、无物理外键事务原则、Resource Server / 敏感操作内省及测试基线统一遵循[业务系统微服务架构与后端模块结构规范](../../../BACKEND_STRUCTURE.md)，本文件仅登记**当前系统特有的双服务配置、模块划分与数据归属**（复制到 `docs/<系统标识>/backend/README.md` 后填写并移除占位提示）。

## 1. 本系统模块与表归属

| 模块（`modules/<module>`） | 核心职责 | 独占维护的 MySQL 表（禁建物理外键） | 对其他模块提供的服务 |
| --- | --- | --- | --- |
| `<module-a>` | 填写该业务模块职责 | `<sys>_<table_a>` | 填写 `facade/` 或公开服务方法（仅传 ID 与不可变 DTO） |
| `<module-b>` | 填写该业务模块职责 | `<sys>_<table_b>` | 填写 `facade/` 或公开服务方法（仅传 ID 与不可变 DTO） |

- **根包路径**：`com.projectai.<system>`（如 `com.projectai.ordermanagement`）
- **模块隔离与未来拆分**：严禁跨模块 SQL `JOIN` 或注入他模块 `Mapper`，非强一致联动走领域事件，配套 `ArchitectureTest` 守卫边界
- **跨模块事务固定加锁顺序**：`<table_1>` → `<table_2>` → `<table_3>`（同类多行按主键 `id` 升序）
- **按需启用项**：按实际需要勾选 `platform/cache/`（Redis）、`platform/storage/`（对象存储）、`modules/<m>/facade/`、`modules/<m>/domain/` 与 `resources/mapper/<m>/`

## 2. 环境、网关路由、Nacos 与中间件登记

| 配置项 | 拟用值 / 约定 | 说明 |
| --- | --- | --- |
| 网关服务（`backend/gateway/`） | Nacos 服务名 `<system>-gateway`，Group `<SYS>_GROUP`，Data ID `<system>-gateway.yaml` | 转发 `/api/<system>/**` → `lb://<system>-server`；如有 SSE/文件流端点另注无缓冲透传 |
| 主业务服务（`backend/server/`） | Nacos 服务名 `<system>-server`，Group `<SYS>_GROUP`，Data ID `<system>-server.yaml` | 仅存非秘密配置，按环境隔离命名空间 |
| MySQL 逻辑库与 SQL 脚本 | `<system>` · `docs/<system>/backend/schema.sql` | 不引入 Flyway，严禁物理外键，由人工/运维在目标库显式执行 |
| Redis 键前缀（如启用） | `<env>:<system>:<purpose>:<key>` | 写明各键 TTL、主动失效时机与不可用降级行为 |
| 敏感凭据环境变量 | `DB_*`、`REDIS_*`、`<SYS>_INTROSPECTION_SECRET` | 由运行环境注入，严禁进入源码或 Nacos 明文 |

## 3. 系统级特殊约束与本地验证

- 记录本系统特有的并发防重、缓存失效、对象存储鉴权、定时任务或外部系统调用约束。
- 在 `systems/<系统标识>/backend/` 执行 `.\mvnw.cmd -v`、`.\mvnw.cmd dependency:tree` 与 `.\mvnw.cmd verify`，确认普通操作本地验签、敏感操作实时内省（含中心故障返回 503）及无外键删前引用检查测试通过。
