# Proposal

## Why

认证中心只记录能否进入系统，员工获准后仍可能没有任何可用功能。脚手架又把管理员限制在固定管理权限中，新增业务功能后还需补授权，导致中心授权、业务菜单与服务端实际权限不一致。

## What Changes

- 按[已确认的联动原型](../../../docs/auth-center/prototype/system-roles.html)，建号或调整系统授权时为每个目标系统选择一个内置角色，默认 `DEFAULT`，显式确认后可授予 `ADMIN`。中心管理员默认进入启用系统时仅有初始角色。
- **BREAKING** 首次启用系统时指定首位管理员，中心独占内置角色的人员分配权。取消脚手架按配置引导、本地直接分配或恢复管理员的途径。跨系统保护最后一名可用管理员。
- 脚手架预置两个受保护角色。初始角色至少可访问首页和个人信息，可追加可分配权限。系统管理员动态拥有本系统全部有效功能与全部数据。保留本地成员启停及额外角色。
- **BREAKING** 调整系统授权、内省、目录、成员和角色契约。角色变化使该人该系统旧授权链失效。所有受保护请求实时核验，收紧原普通读请求的离线放行规则。
- **BREAKING** 两套系统分别在各自专属空库按 `schema-v3.sql`（表结构）+ `init-v3.sql`（发号器与初始数据）全新安装。无增量脚本、旧数据导入、历史账号或绑定迁移，不改写历史 SQL。

## Capabilities

### New Capabilities

- `auth-center/system-role-assignment` — 按系统分配内置角色，管理启用、撤权、实时核验、目录与可用管理员保护。
- `scaffold-app/builtin-role-authorization` — 解析目标系统角色、管理初始角色、动态计算管理员权限并独立校验本地状态。

### Modified Capabilities

当前正式规格清单为空。两项能力补充在途的中心准入和通用脚手架规则，重叠范围与归档顺序见[设计](design.md)。

## Impact

- 认证中心单体、管理 SPA、资源服务器调用方及[中心契约](../../../docs/auth-center/contracts.md)需要同步调整。脚手架主服务、公共安全模块、系统及字典管理、前端和[实例契约](../../../docs/scaffold-app/contracts/README.md)同步切换。网关继续透传令牌。
- 全新安装附件为认证中心（[schema-v3.sql](../../../docs/auth-center/backend/schema-v3.sql)、[init-v3.sql](../../../docs/auth-center/backend/init-v3.sql)）和脚手架（[schema-v3.sql](../../../docs/scaffold-app/backend/schema-v3.sql)、[init-v3.sql](../../../docs/scaffold-app/backend/init-v3.sql)）。需配套新版应用，不与现行版本混用。
- 范围不含生产代登录、页面清库、示例申请单、导出示例数据、跨库读写、统一托管自定义角色或新增基础设施。沿用[认证中心架构](../../../docs/auth-center/architecture.md)及[业务后端边界](../../../docs/standards/backend-architecture.md)。
