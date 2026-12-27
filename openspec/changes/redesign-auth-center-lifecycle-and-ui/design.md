# Design

## Context

本次改造依据用户确认的交互原型 [docs/auth-center/prototype/index.html](../../../docs/auth-center/prototype/index.html) 以及已同步更新的正式设计文档（[DESIGN.md](../../../docs/auth-center/DESIGN.md)、[APP_STRUCTURE.md](../../../docs/auth-center/APP_STRUCTURE.md)、[DATA_MODEL.md](../../../docs/auth-center/DATA_MODEL.md)、[contracts.md](../../../docs/auth-center/contracts.md)、[openapi.yaml](../../../docs/auth-center/contracts/openapi.yaml)）。认证中心保持 Java 21 + Spring Boot 3 + Spring Authorization Server + MyBatis-Plus + Redis 单体形态与内嵌 Vue 3 SPA，对外 OIDC/PKCE/JWT/内省/用户目录协议与 `scaffold-app` 完全兼容。

## Goals / Non-Goals

- **Goals**
  - 彻底移除 `ac_activation_code`、`ac_admin_guard`、`/activate`、发码接口、`ops:bootstrap`/`ops:reissue` 与 `LocalDevelopmentAdmin`/`LocalDevelopmentPolicy` 本地临时分叉逻辑。
  - 落地 15 张表、零物理外键、17 项逻辑引用的启动校验（`DatabaseGuard`）与 `init.sql` 预置首位 `ACTIVE` 管理员 + `CENTER_SPA` 方案。
  - 实现新建即 `ACTIVE`（手填/一键生成初始密码 + 可选初始准入）、管理员直接为普通员工改密（手填/一键生成 + 强制撤销全部会话 + 限流审计）、停用保留凭据/恢复不自动恢复准入、全环境统一 8–128 码点密码策略。
  - 补齐员工/系统/客户端/审计的检索筛选、`summary` 概览计数与审计 `safeDetails` 返回，按 `FRONTEND_DESIGN.md` 与已确认原型全面重构 `auth-center/ui/`。
- **Non-Goals**
  - 不开放员工自主注册、不引入 MFA 或外部邮件/短信找回密码。
  - 不修改 OAuth2/OIDC 协议端点语义、JWT 声明格式、内省契约与双凭据业务目录契约。
  - 不编写旧 17 表向新 15 表的存量迁移脚本（继续遵循空库重建原则）。

## Decisions

1. **数据库与启动守护**：`DatabaseGuard` 校验集合由 17 表收敛为 15 表（移除 `ac_activation_code` 与 `ac_admin_guard`），同时只读检查 `id_sequence` 单例、至少存在 1 位 `ACTIVE` 中心管理员（`SELECT COUNT(*) FROM ac_user WHERE is_admin=1 AND status='ACTIVE' >= 1`）以及至少存在 1 条已启用的 `CENTER_SPA` 绑定；移除运行期 `requireInitialized()` / `managementAllowed()` 对 `ac_admin_guard` 的依赖，改由 `DatabaseGuard` 在启动期保证就绪，并在 `ops:grant`/`ops:remove` 中锁定全部 `is_admin=1` 行（经 `ix_user_admin`）确保保留最后一位 `ACTIVE` 管理员。
2. **统一密码策略与生成**：移除 `AccountPolicy`、`LocalDevelopmentAdmin`、`LocalDevelopmentCredential` 及 `AccountPage` 的 `<meta name="password-minimum">` / `employee-code-mode` 注入；`Passwords` 固定最小长度 `8`、最大长度 `128` Unicode 码点，提供 `generate()` 方法使用 `SecureRandom` 生成 14 位包含大小写字母、数字与符号且不在禁用清单内的强密码。
3. **建号与管理员改密接口**：
   - `POST /api/v1/admin/users` 接受 `username`、`displayName`、`passwordMode`（`MANUAL`|`GENERATED`）、手动时 `password` 及可选 `initialSystemKeys`；一次分配 `ac_user`/`ac_user_profile`/`ac_user_credential`（及可选准入）主键并同事务提交，返回 `UserCreated(user, initialPassword)`（`MANUAL` 模式 `initialPassword` 为 `null` 且不序列化）。
   - `PUT /api/v1/admin/users/{userId}/password` 仅限中心管理员操作普通员工，新增 `RateLimits.Scene.ADMIN_PASSWORD`（每目标账号 15 分钟 10 次，每操作者 1 分钟 30 次，`Mode.TAKE`），同事务校验乐观锁版本、更新 `ac_user_credential`、递增 `row_version` 与 `security_version`、调用 `invalidate(userId)` 撤销全部会话和授权、写入 `ADMIN_PASSWORD_SET` 审计，返回 `AdminPasswordSetResult(version, generatedPassword)`。
4. **停用保留凭据**：`Accounts.status()` 仅接受 `ACTIVE`/`DISABLED`；停用不再执行 `db.clear(id)` 删除 `ac_user_credential`，仅递增 `security_version`、在编排层撤销全部准入与会话；恢复直接置回 `ACTIVE` 并递增 `security_version`，原有 `ac_user_credential` 立即恢复登录能力。
5. **审计 `safeDetails` 扩展**：`AuditEvent` 增加可选脱敏 `Map<String, Object> safeDetails`（或受控脱敏 JSON 文本），仅允许预定义白名单标量键（禁止任何密码、密钥或令牌），`AuditMapper`/`AuditSearch`/`AuditTrail` 读写 `safe_details` 列供详情抽屉展示。
6. **前端抽屉化重构**：采用纯 Vue 3 `<script setup lang="ts">` + 集中于 `src/assets/` 的 `--ui-*` 变量，不引入重型额外依赖；封装通用右侧抽屉（440px）与确认弹窗（420px），重构 `LoginPage.vue`、`Workspace.vue`、`UsersPage.vue`、`IntegrationsPage.vue`、`AuditPage.vue`、`PersonalPage.vue`、`DevicesPage.vue`、`ExitPage.vue`，删除 `ActivationPage.vue`、`accountPolicy.ts` 与相关测试，补充新版表单、18 位 ID 与抽屉交互单元测试；保留 `/admin/users/:id/access` 与 `/admin/users/:id/sessions` 兼容路由（或复用抽屉/页面组件）。

## Risks / Trade-offs

- **存量本地库兼容性**：本地 VM 的 `auth_center_v2` 仍是旧 17 表结构。按既定空库全量安装策略，隔离测试使用全新 `ac_it_` 空库，本地开发联调若需切换至新版须在停写后按新版 `schema.sql` + `init.sql` 重建或使用新库（本任务不擅自清空用户既有共享库）。
- **在途变更冲突**：仓库存在未归档的 `simplify-local-password-recovery`，本变更不删除该目录文件，交付时明确标注其已被本变更取代。

## Migration Plan

1. 后端按「数据库守护与发号校验 → 密码策略与用户中心模块 → 编排层/API/限流/审计/运维命令 → 后端单测与隔离存储测试」顺序改造；
2. 前端按「API 类型与校验 → 通用抽屉/确认弹窗与样式 → 各业务页面重构 → 前端类型检查、单测与生产构建」顺序改造；
3. 打包单一可执行 JAR，执行全部后端/前端检查与可用环境的隔离存储测试，并核对 `openspec validate --strict`。
