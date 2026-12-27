# Tasks

## 1. 实例建库和初始化

- [x] 1.1 在仓库根目录复查 `openspec list --json`、`openspec list --specs` 和 `openspec validate standardize-scaffold-app-persistence --type change --strict`。对照[通用运行规格](../add-scaffold/specs/scaffold/system-runtime/spec.md)确认八张核心表与新增基础设施表分开计数。
- [x] 1.2 在 `docs/scaffold-app/backend/` 编写新版全量建表和初始化脚本，同步[实例数据模型](../../../docs/scaffold-app/DATABASE.md)。在隔离空库核对九张表、单列主键、原业务唯一约束、反向索引、零物理外键。
- [x] 1.3 按[初始化分配表](../../../docs/scaffold-app/DATABASE_REDESIGN.md)预留 36 个号，验证一个发号行、36 行种子、空成员和绑定、完整菜单及规则引用。测试种子失败整体回滚、重跑保留人工变更和异常结构拒绝启动。

## 2. 主服务发号组件

- [x] 2.1 在 `server` 的 `platform/persistence/id/` 实现 DateTimeIdGenerator 和 IdWindow。用 IdWindowTest 执行[共用向量](../../../DATABASE_STANDARD.md#两套工程共用的测试向量)及非法日期、0 和 10001 批量参数测试。
- [x] 2.2 配置专用连接池、IdSequenceStore 及 MySqlDateTimeIdGenerator。用两个连接池显式执行隔离 MySQL 的 MySqlDateTimeIdGeneratorTest，检查首号大于种子末号、跨表无重号、批量连续、回滚和重启不复用。
- [x] 2.3 实现等待上限、回拨、缺行、锁超时和提交失败处理，补充 HttpErrors 与运行手册。用故障测试验证依赖异常时无部分授权、无自动重放或审计递归。记录性能和恢复结果。

## 3. RBAC 与审计写入

- [x] 3.1 更新 MemberMapper、Members.enroll 和 grant。通过首登与预添加竞争、身份唯一冲突和主键冲突测试验证本地 ID 与中心主体分离，未变更的绑定不换号。
- [x] 3.2 改造 Members、Changes、RoutePolicy、Menus 中管理员和策略的定位及锁序，更新[引导和恢复手册](../../../docs/scaffold-app/backend/README.md)。用非 1 的主键验证引导、自撤、互撤、最后管理员保护及恢复版本冲突。
- [x] 3.3 改造 Roles 的新建、复制、批量授权和范围引用校验。验证空规则、并发删除、非法目标、批次中断与版本冲突均无部分提交。
- [x] 3.4 改造 Menus 新增目录、页面、按钮和权限取号，验证 CODE 复用、MENU 新增、父级防环、权限分配与删除竞争，核查失败时的菜单及策略版本。
- [x] 3.5 改造 AuditStore 和 Changes 的成功、拒绝与失败审计。验证审计行独立取号、成功审计失败时业务回滚、失败记录独立提交，检查四处默认发号调用均已移除。

## 4. 契约与工程验证

- [x] 4.1 更新[管理契约](../../../docs/scaffold-app/contracts/README.md)和 [OpenAPI](../../../docs/scaffold-app/contracts/openapi.yaml)，增加本地 ID 专用校验与响应映射。以批量请求、树、冲突和审计响应验证精度与非法输入，版本号、权限码及中心主体保持原规则。
- [x] 4.2 核查 model.ts、workspace.ts、Editor、MenuForm 和 GrantTree。用相邻 ID 覆盖路由、选中、批量提交与重查，在 `systems/scaffold-app/frontend/` 运行 `npm.cmd run type-check`、`npm.cmd test`、`npm.cmd run build` 并验证浏览器交互。
- [x] 4.3 在 `systems/scaffold-app/backend/` 运行 `.\mvnw.cmd verify` 和 `.\mvnw.cmd dependency:tree`，显式启用隔离 MySQL 的 ManagementIntegrationTest。检查主服务和网关无 Flyway、网关不取号、模块隔离和无启动 DDL，更新[验收记录](../../../docs/scaffold-app/ACCEPTANCE.md)。

## 5. 真实跨系统联调

- [x] 5.1 在[中心变更](../standardize-auth-center-persistence/tasks.md)完成新登记和准入后，核对实例空库状态，移除旧恢复配置，配置新内省凭据和引导主体。验证真实登录生成唯一 ADMIN 绑定，移除引导配置后再次登录不会重复授权。
- [x] 5.2 以管理员和普通成员联调目录、内省、准入撤销、角色及菜单权限，检查脱敏审计能精确追溯所选对象。记录实际结果与未验证项，执行 `git status --short` 和 `git diff --check`。
