# Proposal

## Why

现有认证中心同时维护「待激活（`PENDING`）」「一次性激活码」「密码重置码」「应用层管理员引导（`ops:bootstrap`/`ops:reissue`）」以及本地 8443 专用短密码/固定码等临时分叉策略，导致账号状态机、表结构、运维入口和前端页面过度复杂且存在多处历史残留；同时管理端页面缺少搜索、状态筛选、汇总指标与右侧抽屉交互，新建、编辑、准入和设备管理均需平铺或跳转子页。经交互原型体验确认，决定彻底删除激活与密码重置码体系，改为更简洁直接的两态账号模型、数据库预置初始化、管理员直接改密能力与统一抽屉式管理界面。

## What Changes

- **BREAKING** 移除账号激活与密码重置码全套能力：删除 `/activate` 页面、`POST /api/v1/activate`、`POST /api/v1/admin/users/{userId}/activation-codes`、错误码 `INVALID_CODE`、`ac_activation_code` 表、`ac_user.pending_purpose` 字段与 `PENDING` 状态。
- **BREAKING** 移除应用层首位管理员引导命令（`ops:bootstrap`、`ops:reissue`）与 `ac_admin_guard` 多阶段保护表及 `LocalDevelopmentAdmin` 自动创建逻辑；首位 `ACTIVE` 中心管理员与 `CENTER_SPA` 完全通过 `init.sql` 或外部受控脚本预置，应用启动只读校验 15 表、零外键、`id_sequence`、至少 1 位 `ACTIVE` 管理员与已启用 `CENTER_SPA`。
- **BREAKING** 统一全环境密码策略为 **8 至 128 个 Unicode 码点**（拒绝全空白及禁用密码清单），移除 `local-short-passwords`、`employee-activation-code`、`initialize-development-admin` 等本地临时分叉配置。
- 重构普通账号生命周期：
  - `POST /api/v1/admin/users` 创建账号即 `ACTIVE`，支持 `passwordMode` 为 `MANUAL`（手填初始密码）或 `GENERATED`（服务端生成强密码并在 201 响应一次性返回 `initialPassword`），支持可选 `initialSystemKeys` 同事务授予初始系统准入；
  - 新增 `PUT /api/v1/admin/users/{userId}/password`，允许中心管理员直接为普通员工设置新密码（手填或一键生成一次性展示），立即递增安全版本并强制撤销该员工全部设备会话与授权，保留既有准入；
  - `PUT /api/v1/admin/users/{userId}/status` 仅接受 `ACTIVE` / `DISABLED`：停用时**保留密码凭据**并撤销全部准入与会话，恢复后直接可用原密码登录且不自动恢复历史准入；
  - 保留 `/api/v1/me/password` 本人验证原密码改密。
- 升级管理查询与前端 UI：为员工、系统、客户端、审计列表增加筛选与搜索参数（员工列表返回状态概览 `summary` 与单行准入/设备计数，审计返回脱敏 `safeDetails`），按已确认原型 [docs/auth-center/prototype/index.html](../../../docs/auth-center/prototype/index.html) 与 [FRONTEND_DESIGN.md](../../../FRONTEND_DESIGN.md) 重构 Vue 3 管理端与员工端页面（440px 右侧抽屉、420px 危险确认框、完整 18 位字符串 ID 精度保障）。
- 保持对外 OAuth 2.0 / OIDC、PKCE `S256`、JWT、刷新令牌轮换、敏感操作实时内省、UserInfo 与双凭据业务用户目录契约与 `scaffold-app` 完全兼容。

## Capabilities

### New Capabilities

- `auth-center/account-lifecycle-and-ui`：定义重设计后的两态账号生命周期、数据库预置初始化、统一密码策略、管理员直改普通员工密码、15 表零外键持久化校验及认证中心前端抽屉式交互界面。

### Modified Capabilities

无已归档正式规格。本变更替代在途 `simplify-local-password-recovery` 的账号与密码策略设计，并同步更新 [docs/auth-center/](../../../docs/auth-center/README.md) 全套正式设计文档与 [openapi.yaml](../../../docs/auth-center/contracts/openapi.yaml)。

## Impact

- 影响范围限于 `auth-center/`（后端 Java、MyBatis/JDBC、测试、Vue 3 `ui/`）及 `docs/auth-center/`；不改动 `systems/scaffold-app/` 业务协议代码。
- 数据库须按新版 [schema.sql](../../../docs/auth-center/backend/schema.sql)（15 表）与 [init.sql](../../../docs/auth-center/backend/init.sql) 空库重建或隔离库验证，不兼容旧版 17 表结构。
