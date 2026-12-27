# auth-center/account-lifecycle-and-ui Specification

## Purpose

规范认证中心移除激活与密码重置码体系后的两态账号生命周期、数据库预置初始化与启动校验、统一密码策略、管理员直接修改普通员工密码、管理端检索接口及遵循 FRONTEND_DESIGN.md 的抽屉式交互界面。

## ADDED Requirements

### Requirement: 账号两态模型与激活重置移除
系统 SHALL 仅支持 `ACTIVE` 与 `DISABLED` 两种账号状态，并彻底移除激活页、激活接口、发码接口、一次性激活/重置码表及 `INVALID_CODE` 错误分支。

#### Scenario: 访问已移除的激活路径或接口
- **WHEN** 客户端访问 `GET /activate`、`POST /api/v1/activate` 或 `POST /api/v1/admin/users/{userId}/activation-codes`
- **THEN** 服务端 MUST 拒绝该请求，且登录页不得展示激活账号或密码重置入口

#### Scenario: 管理员停用与恢复普通员工账号
- **WHEN** 中心管理员对普通员工提交 `PUT /api/v1/admin/users/{userId}/status` 设置为 `DISABLED`
- **THEN** 系统 SHALL 保留该账号的 `ac_user_credential` 密码凭据，递增 `row_version` 与 `security_version`，撤销其全部系统准入、设备会话与授权，并在停用期间拒绝登录、续期、内省及授予新准入
- **WHEN** 中心管理员随后将其状态恢复为 `ACTIVE`
- **THEN** 系统 SHALL 直接恢复为 `ACTIVE` 使其可凭原密码登录，且 MUST NOT 自动恢复停用前已撤销的系统准入

### Requirement: 建号直设初始密码与管理员直接改密
系统 SHALL 允许中心管理员在创建普通员工时直接设定初始密码（立即 `ACTIVE`）并可选授予初始系统准入，且允许中心管理员在后台直接修改普通员工密码。

#### Scenario: 创建普通员工（手填或一键生成初始密码）
- **WHEN** 中心管理员调用 `POST /api/v1/admin/users` 并指定 `passwordMode=GENERATED`（或 `MANUAL` 附合法 `password`）及可选 `initialSystemKeys`
- **THEN** 系统 SHALL 在同一事务内写入 `ACTIVE` 账号、资料、Argon2id 凭据、初始系统准入与审计事件；仅 `GENERATED` 模式在 `201` 响应一次性返回 `initialPassword`，新账号可直接登录；重复登录名返回 `409 DUPLICATE_KEY`

#### Scenario: 管理员直接修改普通员工密码
- **WHEN** 中心管理员调用 `PUT /api/v1/admin/users/{userId}/password`（含乐观锁 `version`、`passwordMode` 及手动模式时的 `newPassword`）
- **THEN** 系统 SHALL 校验版本与统一密码策略，更新凭据、递增 `row_version` 与 `security_version`、保留既有准入、强制撤销该员工全部设备会话与授权并写入审计事件；仅 `GENERATED` 模式在 `200` 响应一次性返回 `generatedPassword`；超限触发 `429 RATE_LIMITED`

#### Scenario: 管理员尝试操作管理员账号
- **WHEN** 中心管理员通过普通管理接口尝试修改自身或其他中心管理员的资料、密码、状态或设备会话
- **THEN** 系统 MUST 返回 `403 ACCESS_DENIED`，本人资料与改密只能通过 `/api/v1/me` 与 `/api/v1/me/password` 完成

### Requirement: 统一密码策略与数据库预置初始化
系统 SHALL 在全部运行环境强制统一的 8 至 128 码点密码策略，并彻底移除应用层管理员引导命令，改由 `init.sql` 或外部受控脚本预置首位 `ACTIVE` 中心管理员与 `CENTER_SPA`。

#### Scenario: 密码长度与禁用清单校验
- **WHEN** 建号、管理员改密或本人改密提交长度小于 8 或大于 128 个 Unicode 码点、全空白或命中 `AUTH_PASSWORD_BLOCKLIST` 的密码
- **THEN** 系统 MUST 返回 `400 PASSWORD_REJECTED` 且不更新任何凭据或会话

#### Scenario: 启动只读校验 15 表与预置状态
- **WHEN** 认证中心启动执行 `DatabaseGuard` 只读检查
- **THEN** 系统 SHALL 校验 15 张表、主键与唯一约束、零物理外键、`id_sequence` 单例、至少 1 位 `ACTIVE` 中心管理员及已启用的 `CENTER_SPA` 客户端；任一条件不满足 MUST 拒绝启动，且 `Operations.supports` MUST NOT 接受 `bootstrap` 或 `reissue`

#### Scenario: 运维变更管理员资格保留最后一位管理员
- **WHEN** 运维通过受控命令 `ops:remove` 撤销唯一 `ACTIVE` 中心管理员资格
- **THEN** 系统 MUST 在锁保护下拒绝该操作并返回状态冲突，确保至少保留一位 `ACTIVE` 中心管理员

### Requirement: 管理端检索筛选与抽屉式前端交互
认证中心管理 API 与 Vue 3 前端 SHALL 按 [openapi.yaml](../../../../docs/auth-center/contracts/openapi.yaml) 与 [prototype/index.html](../../../../docs/auth-center/prototype/index.html) 提供检索筛选、概览计数、右侧抽屉操作与 18 位字符串 ID 完整精度保障。

#### Scenario: 员工与接入资源检索筛选
- **WHEN** 管理员在员工账号、接入系统、客户端或审计记录页输入关键词、状态或类型筛选条件
- **THEN** 对应管理列表 API SHALL 按过滤条件返回稳定游标分页结果；员工列表返回 `summary` 与每行 `grantedSystemCount`/`activeSessionCount`；审计列表返回脱敏 `safeDetails` 供详情抽屉查看，所有 18 位 ID 保持 JSON 字符串并在前端边界校验拒绝数字 ID

#### Scenario: 右侧抽屉与危险确认交互合规
- **WHEN** 管理员在管理端执行新建账号、编辑资料、修改员工密码、调整系统准入、踢出设备、登记/编辑系统与客户端或查看审计详情
- **THEN** 界面 SHALL 使用符合 `FRONTEND_DESIGN.md` 的 440px 右侧抽屉就地完成，一次性初始密码或密钥仅展示在顶部专用安全区且不写入 Web Storage，危险确认弹窗（420px）初始焦点落在取消按钮且支持 Esc 关闭并还原焦点
