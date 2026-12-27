# Proposal

## Why

认证中心当前混用 UUID、联合主键和指纹主键，启动与测试依赖 Flyway，三份建表脚本还包含 20 条物理外键。统一 18 位主键需要同时解决多实例并发、协议身份稳定性和浏览器精度问题，并将引用检查落实到认证事务中。

## What Changes

- **BREAKING** 按[数据库改造设计](../../../docs/auth-center/DATABASE_REDESIGN.md)从空库重建 16 张应用表及 1 张发号表。原账号、准入、会话、授权和审计均不迁移，必须重新引导并登记客户端。
- 移除 Flyway 依赖、配置、启动和测试调用，使用显式执行的全量建表和初始化脚本。保留唯一约束、索引和检查约束，用应用事务接管物理外键校验。
- 按[统一数据库规范](../../../DATABASE_STANDARD.md)为单体所有写入分配 UTC 秒加四位序列的十进制主键。所有实例共享本库发号状态，发号失败时中止相关写入。
- **BREAKING** 中心生成的记录 ID 以 18 位字符串收发，拒绝数字类型的 JSON ID。调整 SAS 持久化、管理端、审计与目录调用，保留协议凭据、外部客户端标识及版本字段各自的语义。

## Capabilities

### New Capabilities

- `auth-center/record-identifiers`：中心记录的唯一分配、精度保护及协议标识边界。
- `auth-center/database-integrity`：空库安装、引用一致性、授权清理与审计持久化。

### Modified Capabilities

## Impact

- 影响 `auth-center/` 的单体、Vue 管理端、测试和 [v1 契约](../../../docs/auth-center/contracts.md) 的 [OpenAPI](../../../docs/auth-center/contracts/openapi.yaml)。沿用现有 MySQL、Redis 与 Spring 组件。
- [scaffold-app](../../../docs/scaffold-app/README.md) 等调用方须使用新登记的凭据及主体重新接入。实例工程改动由[独立变更](../standardize-scaffold-app-persistence/proposal.md)负责。
- 现行规格库为空。[add-auth-center](../add-auth-center/proposal.md) 仍在实施，本提案补充数据持久化约束，不改其任务记录，不扩展登录协议、准入规则或页面功能。
