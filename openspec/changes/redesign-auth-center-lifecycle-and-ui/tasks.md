# Tasks

## 1. 数据库守护、密码策略与用户中心重构

- [x] 1.1 更新 `DatabaseGuard` 为 15 表与零外键只读校验，增加 `id_sequence` 单例、至少 1 位 `ACTIVE` 中心管理员与已启用 `CENTER_SPA` 的启动检查；验证 `MigrationTest` 与 `AuthCenterApplicationTest` 覆盖 15 表安装和缺失前置条件拒绝启动。
- [x] 1.2 移除 `AccountPolicy`、`LocalDevelopmentAdmin`、`LocalDevelopmentCredential`、`AccountPage` 的旧本地策略注入与 `application.yaml` 中旧分叉配置；在 `Passwords` 中统一 8–128 Unicode 码点校验并提供 `generate()` 强密码生成，补充 `Passwords` 边界单元测试（7/8/128/129 码点、非 BMP、全空白、禁用清单、随机生成合法性）。
- [x] 1.3 重构 `Accounts` 与 `AccountMapper`：移除 `pendingPurpose`、`ac_activation_code`、`ac_admin_guard`、`issue`/`activate`/`bootstrap`/`reissue`；实现 `create` 直设 `ACTIVE` 与凭据、新增管理员直接设密 `setPassword`、`status` 停用保留凭据/恢复直转 `ACTIVE`、条件筛选分页与统计计数，以及 `ops:grant`/`ops:remove` 锁定管理员行保护最后一位 `ACTIVE` 管理员。

## 2. 管理接口、限流、审计与安全配置更新

- [x] 2.1 移除 `SecurityConfiguration`、`EntryController`、`BrowserLogin`、`AccountApi`、`AccountChanges`、`Retention`、`Problem`、`Operations`、`OperatorCommand` 中的 `/activate`、`/api/v1/activate`、`activation-codes`、`INVALID_CODE`、`ops:bootstrap`/`ops:reissue`；更新 `RateLimits` 移除 `ACTIVATE`/`ISSUE` 并新增 `ADMIN_PASSWORD` 限流维度。
- [x] 2.2 更新 `AccountApi` 与 `AccountChanges`：实现 `GET /api/v1/admin/users`（支持 `q`/`status`/`isAdmin` 与 `summary` + 单行计数）、`POST /api/v1/admin/users`（`passwordMode` + 可选 `initialSystemKeys` + 一次性 `initialPassword`）、`PUT /api/v1/admin/users/{userId}/password`（手填/生成 + 强制下线 + 限流）、`PUT /api/v1/admin/users/{userId}/status`（`ACTIVE`/`DISABLED`）。
- [x] 2.3 扩展 `RegistrationApi`、`Access`、`Clients`、`AuditApi`、`AuditEvent`、`AuditMapper`、`AuditSearch`：支持系统/客户端/审计的检索与状态/用途筛选、新增 `ADMIN_PASSWORD_SET` / `ADMIN_PREPROVISION` 审计动作并读写脱敏 `safe_details` 列（供详情抽屉使用）。

## 3. 后端测试更新与隔离验证

- [x] 3.1 更新 `IsolatedDatabase` 及全部后端单元与集成测试（`MigrationTest`、`AuthCenterApplicationTest`、`AuditTransactionTest`、`SessionCleanupAndRetentionTest`、`CenterIntegrationTest` 等），删除废弃的激活/本地开发策略旧测试并新增两态生命周期、管理员改密强制下线、停用保留凭据恢复登录与检索筛选测试。
- [x] 3.2 在 `auth-center/` 运行 `.\mvnw.cmd clean verify`，并在本地 VM 隔离 `ac_it_` 空库与独立 Redis 前缀上运行完整集成测试与 17 项 `check-references.sql` 巡检。

## 4. 认证中心前端重设计实现

- [x] 4.1 移除 `ActivationPage.vue`、`accountPolicy.ts` 与 `/activate` 路由，更新 `api.ts`、`features/account/api.ts` 与 `main.ts`，对接新版 `User`/`AdminUser`/`UserSummary`/`UserCreated`/`AdminPasswordSetResult` 及检索筛选参数，保留严格 18 位字符串 ID 边界校验。
- [x] 4.2 依据 [FRONTEND_DESIGN.md](../../../FRONTEND_DESIGN.md) 与已确认原型更新 `assets/theme.css`、`assets/workspace.css`，新增通用右侧抽屉（440px）与升级版确认弹窗（420px，危险操作默认聚焦取消、Esc 关闭还原焦点）。
- [x] 4.3 重构 `LoginPage.vue`、`ExitPage.vue`、`Workspace.vue`、`PersonalPage.vue`、`DevicesPage.vue`、`UsersPage.vue`、`IntegrationsPage.vue`、`AuditPage.vue`（实现 KPI 概览条、状态分段计数、搜索筛选、右侧抽屉新建/编辑/管理员改密/准入/设备/审计详情、一次性明文安全展示区与复制）。
- [x] 4.4 更新并补充前端单元测试（覆盖 8–128 密码校验、移除激活入口、新建/改密/停用恢复/筛选、相邻 18 位 ID 精度），在 `auth-center/ui/` 执行 `npm.cmd run type-check`、`npm.cmd test`、`npm.cmd run build`。

## 5. 单体打包与端到端核验

- [x] 5.1 先构建前端再执行 `.\mvnw.cmd clean verify` 打包单一可执行 JAR，确认产物含最新静态资源且无 Flyway 依赖。
- [x] 5.2 按实际执行结果更新 [docs/auth-center/ACCEPTANCE.md](../../../docs/auth-center/ACCEPTANCE.md)，记录通过项、隔离测试结果与跨系统回归边界。
