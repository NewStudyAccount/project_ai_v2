# Proposal

## Why

scaffold-app 的成员、角色、权限、菜单、审计页面分别维护显示文案和可选值，相同的原值可能出现在不同字段中，按全局单词替换会误改业务文本。随着系统管理模块完成拆分，需要为后续业务提供可复用的选项查询、写入校验和引用保护，同时保证现有系统枚举仍由程序控制。

## What Changes

- 按已确认的[交互原型](../../../docs/scaffold-app/prototype/dictionary.html)新增第六个管理页「数据字典」。支持内置字典只读、业务字典维护、复制、三级分类、默认项、启停、退役、JSON 导入导出、引用关系、使用预览和变更记录。
- 按[表结构设计](../../../docs/scaffold-app/backend/dictionary-design.md)追加定义、选项和字段绑定三张表，复用同库发号器与操作审计。独立控制字典版本，在业务写入和删除之间建立一致的引用校验。
- 扩展本地 RBAC、菜单和管理员固定授权，区分字典维护、管理查询与按业务页面权限消费选项。新增管理及批量查询契约，提供模块内可复用的查询、回显、校验和引用检查能力。
- 提供前后端缓存及失效机制，封装 Vue 下拉、单选、多选、标签和级联组件。接入现有五页的五套内置字典，保持字段类型、原值与后端判断规则。
- 非目标包括搭建跨系统字典中心、开放动态 SQL、改造认证中心或网关、创建工单等示例业务。原型中的角色切换、数据重置、模拟引用和本地存储仅供体验。

## Capabilities

### New Capabilities

- `scaffold-app/dictionary-management`：管理字典、维护层级与生命周期、控制操作权限、导入导出、记录变更及升级安装。
- `scaffold-app/dictionary-consumption`：按逻辑字段授权查询和复用选项、保护业务引用、校验写入、更新缓存及接入现有五页。

### Modified Capabilities

## Impact

- 目标为 `systems/scaffold-app/` 和 `docs/scaffold-app/`。主要涉及 `module-system-api/biz`、审计模块公开能力、主服务装配测试和现有 Vue 工程。调用方为本站 SPA 和本系统已登记模块。遵循[后端边界](../../../docs/standards/backend-architecture.md)和[管理 API](../../../docs/scaffold-app/contracts/README.md)，不新增运行时依赖。
- **BREAKING（部署顺序）**：新服务要求字典表和配套权限数据就绪。现有服务会严格核对 ADMIN 固定规则，新增授权后旧版可能无法重启。须协调停写、增量安装、服务切换与回退。对原五页 HTTP 调用方保持兼容。
- 正式规格库当前为空。基于在途的 `restructure-scaffold-app-project` 多模块布局和 `standardize-scaffold-app-persistence` 九表基线扩展，保留 `add-scaffold` 的通用五页基线。实例升级后变为十二表、六页，实施及同步规格时须处理旧表归属和种子数量断言，避免覆盖其他在途变更。
