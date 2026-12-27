# Proposal

## Why

统一认证中心负责登录与系统准入，各业务系统仍需独立判断成员能做什么、可以处理哪些数据。当前[通用脚手架](../../../docs/scaffold/README.md)已有交互原型和设计，但缺少可独立验收的授权基线，后续模块容易重复建设成员管理，或把菜单可见性误用为访问权限。

## What Changes

- 在实际业务系统内提供一套无需附加业务模块即可使用的管理系统，包含一个 Vue 应用、专属网关、主服务和 [8 张核心表](../../../docs/scaffold/DATABASE.md)。
- 接入[认证中心 v1](../../../docs/auth-center/contracts.md)，支持首登建档、可选目录预添加、本地启停、一次性管理员引导、防止移除最后一名管理员和受控恢复。
- 按[简单管理模式](../../../docs/scaffold/RBAC.md)预置 5 项查询权和 6 项管理员专用操作。支持自定义角色、按操作限定数据范围、追溯授权来源，以及管理员为自己分配普通业务角色。
- 在[五个管理页面](../../../docs/scaffold/frontend/README.md)完成成员与角色维护、权限目录查询、菜单配置和操作审计。新增按钮可同步创建权限，须经过显式授权和业务代码接入才能执行操作。
- 为后续模块提供[接入契约](../../../docs/scaffold/contracts/README.md)，统一接口登记、范围检查、引用保护、版本冲突处理与撤权刷新。
- 首期不含账号注册、密码维护、内容业务、对象存储、消息中心、运营统计、代码生成器或跨系统共享的权限服务。

## Capabilities

### New Capabilities

- `scaffold/system-runtime`：独立运行、网关转发、系统隔离和初始化。
- `scaffold/identity-access`：统一登录、请求核验、成员建档和目录资料。
- `scaffold/role-management`：管理员引导与保护、角色生命周期、成员分配和有效权限。
- `scaffold/menu-permissions`：权限目录、菜单树、按钮生命周期和角色授权树。
- `scaffold/resource-authorization`：模块登记、接口授权、数据范围和业务约束。
- `scaffold/change-audit`：管理写入前置条件、并发一致性、策略失效与审计追溯。
- `scaffold/admin-workspace`：管理端导航、交互、会话切换和异常恢复。

### Modified Capabilities

无。当前没有已归档规格，本变更仅新增脚手架能力。

## Impact

- `scaffold` 是通用设计和规格的命名空间。按[系统清单](../../../systems/README.md)选定实际标识后，工程落在 `systems/<system>/`，实际配置与契约归入 `docs/<system>/`。本提案不分配端口、逻辑库或客户端。
- 本系统 SPA 使用 `/api/<system>/v1/system` 下的管理接口，后续模块调用本系统公开门面。运行依赖为认证中心、MySQL、Redis 和 Nacos，遵循[后端设计](../../../docs/scaffold/backend/README.md)。
- 复用在途 `add-auth-center` 的公开协议与可选目录，不要求 `add-system-access-check` 的离线核验能力。[在途 Blog 提案](../add-blog/proposal.md)仍按独立系统设计，后续接入时另行协调系统归属。本次不修改这些变更、现有调用方或中心契约，无存量数据迁移及不兼容变更。
