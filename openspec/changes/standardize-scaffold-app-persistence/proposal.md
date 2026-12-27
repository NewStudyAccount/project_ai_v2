# Proposal

## Why

scaffold-app 的成员、角色、菜单和审计仍使用默认雪花 ID，策略和管理员角色又依赖固定值 1。直接换号会使引导、失管恢复、最后管理员保护和授权操作定位错误，18 位 ID 经浏览器数字转换还可能指向其他记录。

## What Changes

- **BREAKING** 按[实例改造设计](../../../docs/scaffold-app/DATABASE_REDESIGN.md)从空库重建八张核心表和一张发号表，不保留旧成员、角色、授权、菜单和审计，重新执行一次性管理员引导。
- 在主服务内按[统一数据库规范](../../../DATABASE_STANDARD.md)为 RBAC、审计和初始化脚本统一分配 18 位主键，移除四处 `IdWorker` 和内置主键常量，保留自然键和联合唯一约束。
- 通过角色码 `ADMIN` 和策略单例标志定位内置数据。保留零物理外键、无 Flyway、无启动迁移，验证并发授权及删除的一致性。
- **BREAKING** 本地主键和对应引用在管理 API 中收紧为 18 位字符串。前端选择、批量授权、树节点和审计详情全程保留精度，中心主体与版本字段按各自契约处理。

## Capabilities

### New Capabilities

- `scaffold-app/record-identifiers`：实例内跨模块发号、失败处理和管理端 ID 往返。
- `scaffold-app/database-integrity`：实例初始化、内置对象定位、授权与审计事务完整性。

### Modified Capabilities

## Impact

- 改动范围为 `systems/scaffold-app/backend/server/`、实例前端、测试、[管理 API](../../../docs/scaffold-app/contracts/README.md) 和受控 SQL。网关不访问数据库，保持服务拓扑和技术版本。
- [add-scaffold](../add-scaffold/proposal.md) 下的 `scaffold/*` 是在途通用规格。现行规格库为空，本变更只为已登记实例新增能力，不合并两个设计目录，不改通用原型或业务权限模型。
- [认证中心改造](../standardize-auth-center-persistence/proposal.md) 独立进行。真实联调依赖中心按 [v1 契约](../../../docs/auth-center/contracts.md) 完成登记和准入，实例不读取中心私有数据。
