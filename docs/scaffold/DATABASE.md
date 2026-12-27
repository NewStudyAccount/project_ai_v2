# 系统权限数据模型

[设计导航](README.md) · [建表草案](backend/schema.sql) · [授权规则](RBAC.md)

> **复用规则**　下文及建表草案保留改造前基线。新系统按[数据库规范](../../DATABASE_STANDARD.md)为八张核心表各设 18 位单列主键，原联合键、权限码和单例标记保留唯一约束。按角色码 `ADMIN` 和策略标记 `singleton=1` 定位内置数据。每库另设一张发号状态表。逐表差异与空库初始化流程见[实例改造设计](../scaffold-app/DATABASE_REDESIGN.md)。

MySQL 8.4，InnoDB，UTC 时间。共 **8 张核心表**。应用分配正整数 ID，对外按字符串传输。无物理外键，服务端在事务内校验引用、归属和删除条件。

## 逻辑关系

```mermaid
erDiagram
    sys_member ||--o{ sys_member_role : member_id
    sys_role ||--o{ sys_member_role : role_id
    sys_role ||--o{ sys_role_rule : role_id
    sys_permission ||--o{ sys_role_rule : permission_code
    sys_menu o|--o{ sys_menu : parent_id
    sys_permission o|--o| sys_menu : permission_code
    sys_member o|--o{ sys_audit : actor_id
    sys_policy ||..o{ sys_audit : policy_changes
```

虚线表示策略变更产生审计。目录和页面按上级目录组成导航树，按钮按所属页面的稳定路由标识挂接。仅按钮节点引用权限码。角色通过权限码授权，无角色与菜单的关联表。

| 表 | 独占模块 | 职责与约束 |
| --- | --- | --- |
| `sys_member` | rbac | `(issuer, subject)` 唯一。仅存身份映射、启停、行版本与时间，状态变更人和原因查审计。禁用代替物理删除 |
| `sys_role` | rbac | 代码唯一、类型不可改。角色属性或规则变化递增本行版本。系统管理员角色固定启用 |
| `sys_member_role` | rbac | 成员与角色联合主键，保留授予人、时间和原因。未变化的绑定不重写 |
| `sys_permission` | rbac | 权限码唯一。保存来源 `origin`、名称、模块、资源、动作、风险等级及 ACTIVE 或 DISABLED 状态 |
| `sys_role_rule` | rbac | 只存已授予的权限和实际范围。角色、权限、范围类型与目标联合唯一。无参数时目标为空串 |
| `sys_menu` | rbac | 目录、页面和按钮共用一张表。页面路由唯一，按钮权限码唯一，禁止环和悬空父目录 |
| `sys_policy` | rbac | 单例行 `id=1`，记录一次性引导时间、全局授权刷新版本和独立的菜单树版本 |
| `sys_audit` | audit | 按请求、操作者、模块和目标追溯结果与变化。系统任务记录来源，变更前后差异使用代码与 ID |

## 菜单与权限存储

| `node_type` | 层级与定位 | 其他字段 |
| --- | --- | --- |
| `DIRECTORY` | `parent_id` 为空或指向目录。两个路由字段及权限码为空 | 名称、图标、排序、显隐 |
| `PAGE` | `parent_id` 为空或指向目录。`route_key` 唯一，页面查询码由注册清单解析 | 名称、图标、排序、显隐 |
| `BUTTON` | 服务端把所属页面 ID 解析成 `owner_route_key`。`permission_code` 唯一引用 `sys_permission.code`。`parent_id` 和 `route_key` 为空 | 名称、排序。图标为空，`visible=0` 表示不进导航，不代表禁用权限 |

- 导航查询只读取目录和页面，同级按 `sort_no, id` 排序。管理树和角色树按 `owner_route_key` 追加按钮，同页按 `sort_no, permission_code` 排序。页面导航删除后仍能通过注册路由找到按钮。路由标识不得重新用于其他页面。
- 新建按钮时，权限码的三段分别落入 `module_code`、`resource_code`、`action_code`。全新权限写入 `origin=MENU`、`lifecycle=ACTIVE`，风险默认 `SENSITIVE`。按钮名称作为新权限初始名称。权限定义、按钮节点、版本递增和成功审计同事务提交，任何一步失败均回滚。
- 恢复已有 `CODE` 操作时仅新增按钮节点。删除时保留 `CODE` 权限及固定授权。无角色或接口依赖的 `MENU` 权限随按钮一并删除，保留历史审计。引用校验和并发控制见[后端说明](backend/README.md#菜单与授权处理)。

## 初始化与同步

1. 建表草案适用于新系统。通过受控 SQL 初始化策略单例、[11 个系统权限点](RBAC.md#权限目录与角色分配)、内置 ADMIN、对应规则及系统管理目录、[5 个页面](frontend/README.md)、6 个管理员专用按钮节点。预置权限来源均为 `CODE`。两个版本初始为 1，引导时间为空。初始不绑定自然人，重复初始化不得重置已生效配置。
2. 受控 SQL 只同步 `CODE` 权限，保留 `MENU` 来源的自定义权限和人工调整的菜单。代码后续接入已存在的自定义码时复用原记录，禁止同码覆盖。应用启动只校验。管理端读取目录时合并代码声明的范围选项，不单独保存范围定义。无范围选择的操作统一写入 `ALL` 和空目标。
3. 管理员调整成员角色或角色规则时，在同一事务中检查目标、更新关系和相应行版本、写入审计。删除角色前检查绑定和规则。移除菜单目录前须移走或删除子节点。删除范围目标前按 `(scope_type, scope_target)` 检查授权引用，新增绑定与删除检查采用一致锁序。
4. 业务模块停用后隐藏其菜单并拒绝相关操作。彻底移除前先处理模块菜单、角色、成员绑定和规则引用，保留历史审计。权限码不复用于其他含义。
