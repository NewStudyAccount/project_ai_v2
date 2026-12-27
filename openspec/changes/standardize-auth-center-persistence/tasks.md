# Tasks

## 1. 新库结构与安装

- [x] 1.1 在仓库根目录复查 `openspec list --json`、`openspec list --specs` 和 `openspec validate standardize-auth-center-persistence --type change --strict`。对照 [add-auth-center](../add-auth-center/tasks.md) 标出旧迁移验收与新库验收的差异，确认无重复或冲突改动。
- [x] 1.2 按[逐表方案](../../../docs/auth-center/DATABASE_REDESIGN.md)在 `docs/auth-center/backend/` 编写全量 `schema.sql` 和 `init.sql`，同步数据模型和启动说明。在隔离空库核查 17 张表、单列主键、唯一约束、反查索引、零物理外键及仅两行初值。
- [x] 1.3 移除 Flyway 构建依赖、运行配置和测试开关。让旧 V1～V3 退出运行资源，替换 MigrationTest、AuditTransactionTest 和 CenterIntegrationTest 的迁移调用，核查依赖树与测试类路径无 Flyway。
- [x] 1.4 增加只读启动检查和新库安装测试。验证重复初始化不重置保护行及发号状态，缺少单例或约束时拒绝启动且无自动 DDL。

## 2. 发号组件

- [x] 2.1 在 `config/id/` 实现 DateTimeIdGenerator、IdWindow 和批量参数检查。用 IdWindowTest 逐项验证[算法用例](../../../DATABASE_STANDARD.md#两套工程共用的测试向量)、非法日期及批量上下限。
- [x] 2.2 实现专用连接池、IdSequenceStore 和 MySqlDateTimeIdGenerator。用 MySqlDateTimeIdGeneratorTest 在隔离 MySQL 上通过两个连接池验证竞争、锁等待跨秒、批量连续、回滚不复用和重启续号。
- [x] 2.3 接入超时、中断、回拨、状态损坏、提交不明及告警处理。在故障测试中确认不返回未确认 ID、不重放业务或递归写审计。记录等待预算、吞吐与故障处置。

## 3. 身份、授权与审计持久化

- [x] 3.1 更新 Accounts、AccountMapper、Access 和管理员保护逻辑。用账号创建、资料、凭据、激活与准入测试核对逐行主键、用户唯一性和最后管理员保护。
- [x] 3.2 适配 Clients、SpaOrigins 与注册库。验证内部注册号、绑定行号和外部 client_id 的区分，覆盖回调、客户端唯一、密钥轮换和 PKCE。
- [x] 3.3 改造 Sessions、LiveGrants、Authorizations 和 Revocations。测试会话、授权与绑定、双指纹独立取号，复核刷新重用、并发撤销和失败无部分签发。
- [x] 3.4 改造 Events、AuditEvent、AuditTrail、AuditMapper 与 EmergencyRevocation。验证常规审计失败回滚、拒绝事件独立提交、补记保留事件号且仅入账一次。
- [x] 3.5 对照 20 条引用清单落实锁序、状态和删除检查，补充 Retention 并发回收测试。逐项记录允许为空的分支、孤儿检测、异常回滚和未完成待办保护结果。

## 4. 契约与工程验证

- [x] 4.1 同步 [OpenAPI](../../../docs/auth-center/contracts/openapi.yaml) 和 [v1 契约](../../../docs/auth-center/contracts.md)，更新管理与目录输入、DTO 和序列化测试。核实嵌套、批量 ID 逐位一致，拒绝数字 ID，版本字段及协议凭据保持原语义。
- [x] 4.2 核查中心 UI 的 api.ts、用户、准入、设备及审计页面。用两个相邻 ID 执行选择、提交和重查测试，在 `auth-center/ui/` 运行 `npm.cmd run type-check`、`npm.cmd test`、`npm.cmd run build` 并复核浏览器操作。
- [x] 4.3 在 `auth-center/` 执行 `.\mvnw.cmd clean verify`、`.\mvnw.cmd dependency:tree`，检查 JAR 无 Flyway 和旧迁移资源。显式启用隔离 MySQL、Redis 与中心集成测试，按[验收记录](../../../docs/auth-center/ACCEPTANCE.md)区分通过、跳过和阻塞。

## 5. 真实跨系统联调

- [x] 5.1 在目标联调环境按[重建顺序](design.md)完成空库安装、旧会话隔离、中心客户端登记、管理员引导和激活，检查旧令牌过期后访问被拒绝，记录脱敏结果。
- [x] 5.2 为 scaffold-app 重新登记系统、SPA、内省客户端和账号准入，与[实例变更](../standardize-scaffold-app-persistence/tasks.md)共同验证真实登录、目录、内省、撤销、重新登录不重复建档。核查双方验收记录、`git status --short` 和 `git diff --check`。
