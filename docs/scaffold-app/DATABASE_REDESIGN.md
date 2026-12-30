# scaffold-app 数据库改造设计

[实例说明](README.md) · [现有数据库](DATABASE.md) · [通用模型](../scaffold/DATABASE.md) · [数据库四铁律](../../AGENTS.md)

**实施进度见[变更任务](../../openspec/changes/standardize-scaffold-app-persistence/tasks.md)与[验收记录](ACCEPTANCE.md)。** 本次允许清空 `scaffold_app` 专属库，使用新编写的全量建表和初始化 SQL 从空库安装。无需迁移成员、角色、授权、菜单和审计数据。沿用 [scaffold-app 工程](../../systems/scaffold-app/) 的网关、主服务和本地 RBAC 边界，网关不取号、不访问业务库。当前实例未引入 Flyway，[现有建表脚本](backend/schema.sql)没有物理外键，两项均纳入回归检查。

## 1. 通用设计与实例的分工

| 目录 | 文档职责 | 本次改造的落点 |
| --- | --- | --- |
| [scaffold](../scaffold/README.md) | 通用八表、五页、RBAC 规则、交互原型和逻辑契约 | 继续独立保留，建表草案仅供设计参考 |
| [scaffold-app](README.md) | 已登记的独立系统，包含具体认证参数、Nacos 服务、库名、OpenAPI、SQL 和验收记录 | 在本实例落实发号、新建全量 SQL、调整服务并验收 |

两个目录的合并方案另行确定。本次实例库仅执行 `docs/scaffold-app/backend/` 下的新脚本，禁止混用通用草案或旧版脚本。

## 2. 八张核心表与发号状态

八张核心表均用 `id BIGINT UNSIGNED NOT NULL PRIMARY KEY`，独立取号。另增一张 `id_sequence` 基础设施表，由主服务持久化层独占。RBAC 仍维护七张表，审计模块维护一张表。两个模块通过同一个发号入口申请 ID，禁止直接操作发号表。

| 表 | 当前主键 | 目标约束与改动 |
| --- | --- | --- |
| `sys_policy` | 固定 `id=1` | 使用 `singleton TINYINT NOT NULL UNIQUE CHECK (singleton=1)` 定位单例。两个版本初值为 1，引导时间为空 |
| `sys_member` | `IdWorker` 生成的 `id` | 保留 `UNIQUE(issuer, subject)`。首登和预添加按同一身份判重，重新读取并校验归属 |
| `sys_role` | 内置 1 或 `IdWorker` | 保留 `UNIQUE(code)`、类型和固定角色保护。用 `code='ADMIN'` 定位管理员角色 |
| `sys_member_role` | 成员和角色联合主键 | 新增 `id`，保留 `UNIQUE(member_id, role_id)` 和反查索引，未变化的绑定不重新取号 |
| `sys_permission` | `code` | 新增 `id`，`code` 保持原大小写语义及非空唯一。菜单与授权仍引用权限码 |
| `sys_role_rule` | 角色、权限和范围联合主键 | 新增 `id`，保留 `UNIQUE(role_id, permission_code, scope_type, scope_target)`、无参数空串和权限、范围反查索引 |
| `sys_menu` | 内置 1～12 或 `IdWorker` | 保留路由及按钮权限码唯一、父节点索引和类型检查。父目录引用新 ID，按钮继续按 `owner_route_key` 归属页面 |
| `sys_audit` | `IdWorker` 生成的 `id` | 成功、拒绝、失败审计都取号，保留请求、操作者、目标及时间索引。追踪号独立生成 |

## 3. ID 生成器与代码改造

### 3.1 DateTimeIdGenerator 在主服务内的实现

在 `systems/scaffold-app/backend/scaffold-app-common/scaffold-app-common-mybatis/src/main/java/com/projectai/scaffoldapp/common/mybatis/id/` 实现统一发号器。`gateway` 不引入发号器。RBAC 和审计模块通过构造器注入主服务同一个 `DateTimeIdGenerator`，后续业务模块也走该入口。每个主服务实例都连接 `scaffold_app` 的同一写主库，禁止调用认证中心取号。

| 新增类型 | 实施要求 |
| --- | --- |
| `DateTimeIdGenerator` | 提供 `long nextId()`、`String nextIdStr()` 和 `long[] nextIds(int count)`。库内用数值，API 用字符串。同一 ID 只申请一次 |
| `IdGeneratorConfiguration` | 从主服务数据库配置派生专用小连接池，封装专用 JDBC 与独立事务，随主服务关闭。不得改变 `Changes` 和 `AuditStore` 的业务事务管理器 |
| `IdSequenceStore` | 一次申请只锁 `id_sequence` 单例，使用 `SELECT ... FOR UPDATE` 读出 `last_id`，在同一连接另查 `UTC_TIMESTAMP(6)`，按旧末号条件更新并校验影响行数 |
| `IdWindow`、`MySqlDateTimeIdGenerator` | 按 UTC 秒计算可用连续区间，独立提交末号后才返回结果。发号事务不访问 `sys_policy`、角色或审计表，跨模块共用一个序列 |
| `IdGenerationException` | 在 `HttpErrors` 中按 `503 DEPENDENCY_UNAVAILABLE` 处理，避免映射为业务重复或版本冲突。发号失败不得触发再次依赖发号器的失败审计循环 |

每次取号计算 `base = UTC年月日时分秒 × 10000`。新秒首号为 `base`，同秒首号为 `last_id + 1`，末号为 `first + count - 1`。时钟回拨或末号超过 `base + 9999` 时不写状态，释放锁后按共用预算退避。已持有授权行锁时立即失败回滚，不跨秒等待。更新、删除和幂等命中的原行不用新号，相关新增审计行仍须取号。

### 3.2 全量初始化与基础改造

1. **全量脚本**　在 `docs/scaffold-app/backend/` 编写新版 `schema.sql` 和 `init.sql`。前者一次性创建全部九张表、唯一约束、检查约束和索引，后者初始化发号状态及业务种子。独占建库时先建发号行，再按[数据库四铁律](../../AGENTS.md)独立预留 36 个号，供 1 行策略、1 个 ADMIN、11 项权限、11 条规则和 12 个菜单节点使用。通过本批次的 ADMIN ID 和目录 ID 填写关联，禁止写死主键或依赖插入顺序猜测。业务种子同事务提交，两个版本初值为 1，引导时间为空，无自然人绑定。重跑先检查单例和完整性，已初始化则保持现状，部分缺失时停止并核查，禁止重建授权。
2. **新增记录**　替换 `Members`、`Roles`、`Menus`、`AuditStore` 四处 `IdWorker.getId()`。补齐成员角色授予、角色复制及授权规则、动态按钮权限的 INSERT 主键。成员建档只把同一 `(issuer, subject)` 的冲突当作并发重复，主键冲突必须告警并回滚。更新行不改主键。禁止把中心 `sub` 解析成本地数字主键。
3. **管理员保护**　`Members`、`Changes`、`RoutePolicy` 取消 `role_id=1`、角色 `id=1`、`grant(...,1,...)` 和 `containsKey(1L)`。通过唯一角色码获取实际 ID，锁后复核系统类型、启用状态和固定权限，缺失或不符时拒绝管理写入。覆盖首登引导、失管恢复、自撤权、最后管理员校验与启动检查。同步修订[恢复手册](backend/README.md)和测试中的固定值。
4. **策略与接口**　`Changes`、`Members`、`Menus`、`RoutePolicy` 统一按 `singleton=1` 读写策略，检查条件更新影响行数。保留 ETag、版本冲突及提交后刷新语义。[OpenAPI](contracts/openapi.yaml) 中本地主键按 18 位字符串校验，逻辑码、中心用户 ID、版本、复合审计目标沿用原类型与规则。前端路由、选择器、树节点、请求体和响应均禁止转成 JavaScript 数字。

**初始化的号码分配**　`init.sql` 先独立提交发号行，随后按统一算法另开短事务预留 36 个号。用 `first` 表示预留区间首号。令 `last_id = first + 35` 并提交后，再写以下业务行。任一业务行失败时整批种子回滚，不能回收号码。以下偏移量仅用于同一批次的 SQL，运行代码按唯一业务键查询。

| 相对首号的偏移 | 记录 | 关联规则 |
| --- | --- | --- |
| 0 | 策略单例 | `singleton=1`，保留策略版本和菜单版本初值 |
| 1 | ADMIN 角色 | 保存分配结果为本批次的管理员角色 ID |
| 2～12 | 11 个 CODE 权限 | 按明确的权限码清单分配 |
| 13～23 | 11 条授权规则 | 引用本批次 ADMIN 的 ID 和各权限码 |
| 24～35 | 1 个目录、5 个页面、6 个按钮 | 页面引用偏移 24 的目录，按钮使用实际页面路由和权限码 |

### 3.3 逐条接入写入路径

当前 [业务模块](../../systems/scaffold-app/backend/scaffold-app-module/) 的写入以 `JdbcTemplate` 为主。各条 INSERT 显式传入主键。将 `MemberMapper.Member` 的 `@TableId` 标为 `IdType.INPUT`，防止今后通过 `BaseMapper` 新增时绕回默认算法。不要依赖 MyBatis-Plus 自动填充 JDBC 参数。

| 写入路径 | 取号时机与处理 |
| --- | --- |
| `Members.enroll`、`Members.grant` | 建档前取一个成员号，同身份竞争成功后以实际查询到的成员 ID 为准。引导、恢复、成员授权新增的每条绑定独立取号。取消不区分冲突来源的 `ON DUPLICATE KEY UPDATE id=id`，按身份唯一键复核 |
| `Roles` 新增、复制与 `replace` | 新角色独立取号。按实际待插入规则行数申请区间，每条规则单独绑定 ID。规则为空跳过发号。更新已有角色时不替换角色 ID |
| `Menus.save`、`Menus.button` | 仅新增节点时取菜单 ID。新增按钮若同时写入 MENU 权限，再取一个权限 ID。已有 CODE 权限复用原记录。管理树引用 `parent_id`，按钮归属继续使用路由键 |
| `Changes.write`、`AuditStore.append` | 审计模块在 `append` 内取审计号。成功审计保持 `MANDATORY`，拒绝和失败审计保持 `REQUIRES_NEW`。发号状态独立提交。审计写失败需按既有事务约定处理，禁止把审计号当请求追踪号 |

以下为 `Roles.replace` 的拟改写入片段，仅展示一批 1～10000 行的插入。完成原有权限、范围和版本校验后，在同一业务事务中写规则。超过单秒容量的批量任务在取得业务锁之前分批预留，禁止拆成多次业务提交。

```java
if (!wanted.isEmpty()) {
    long[] keys = ids.nextIds(wanted.size());
    int index = 0;
    for (Rule rule : wanted) {
        db.update("""
            INSERT INTO sys_role_rule
                (id, role_id, permission_code, scope_type, scope_target)
            VALUES (?, ?, ?, ?, ?)
            """, keys[index++], id, rule.permissionCode(),
            rule.scopeType(), rule.scopeTarget());
    }
}
```

### 3.4 接口与前端

为本地 ID 增加独立校验入口，按 18 位十进制字符串检查后再转 `long`。现有 `Problem.number` 同时服务版本号等字段，不得统一收紧为 18 位。请求体在反序列化时检查字符串类型，禁止先把 JSON 数字自动转成字符串。列表、树、批量角色 ID、审计详情及冲突响应均按字符串输出。

检查 [系统管理类型](../../systems/scaffold-app/frontend/src/types/system/)、[响应标识校验](../../systems/scaffold-app/frontend/src/api/client.ts)、[工作区状态](../../systems/scaffold-app/frontend/src/stores/workspace.ts)、[成员编辑](../../systems/scaffold-app/frontend/src/views/system/member/MemberEditor.vue)、[菜单表单](../../systems/scaffold-app/frontend/src/views/system/menu/MenuForm.vue)和[角色授权树](../../systems/scaffold-app/frontend/src/views/system/role/GrantTree.vue)。路由、表单、勾选集合与树节点键全程使用字符串。角色码、权限码、版本、中心返回的 `sub` 均按各自契约处理。

## 4. 无外键并发校验

沿用成员 → 角色 → 权限 → 菜单 → 成员角色 → 角色规则 → 策略的锁序，同类按新主键升序。需锁定多个角色时先收集 ADMIN 与业务角色 ID，一次按序锁定并复核，避免假设 ADMIN 的 ID 最小。新建时尚无行可锁的业务键由唯一约束防重。成功审计通过审计门面在同一事务写入，失败时业务回滚。拒绝、失败审计沿用独立事务。

- 分配角色时检查成员状态、角色来源、启用状态和行版本。删除角色前反查绑定及规则。管理员减员、恢复和引导必须互斥，锁后再检查剩余有效管理员和授权版本。
- 权限分配与按钮删除锁同一权限记录，按来源保护 CODE 和 MENU 定义。删除前反查规则与菜单，范围目标按 `(scope_type, scope_target)` 检查。新增范围引用和目标删除通过所属模块门面协调。
- 菜单移动锁定受影响节点及祖先，重读后拒绝悬空父节点、自指与环。目录删除检查子项。按钮归属按注册路由检查，页面从导航移除后仍保留注册路由语义。

## 5. 空库重建与首次引导

1. **准备空库**　关闭实例入口、主服务和后台写入。核对目标环境和专属库 `scaffold_app` 后清空旧结构及数据，或直接选用新空库。移除失管恢复配置 `app.recovery.*` 和旧引导配置，禁止预先绑定自然人。
2. **显式建库**　仅在空库执行新版 `schema.sql`，然后执行新版 `init.sql`。首次引导前应有 1 行发号状态和 36 行业务种子，成员、成员角色及审计表均为空。首次建库失败时停止启动，修正脚本后从空库重试。
3. **完成中心登记**　按[认证中心接入契约与指南](../auth-center/contracts.md)完成系统、客户端、账号和准入配置。主服务配置新签发的内省凭据，并将指定账号的新 `sub` 以字符串写入 `app.bootstrap-subject`。中心管理员身份不自动授予本地 ADMIN。
4. **引导首位管理员**　依次启动主服务、网关与前端。指定账号真实登录并通过内省后，核对本地成员、ADMIN 绑定、引导时间和成功审计。移除 `app.bootstrap-subject` 并重启，验证重复登录不会重复授权。其他成员和自定义角色通过管理功能按需创建。

## 6. 实施验收

- 先落地发号器、`IdWindowTest` 和 `MySqlDateTimeIdGeneratorTest`，运行共用测试向量。核实种子预留区间无重叠，应用第一次取号大于种子末号，重启或重复执行初始化脚本不得重发。
- 两个主服务实例并发建档、创建角色、分配权限和记录审计，检查九张表主键跨表唯一。模拟发号超时、审计失败及规则批量写入中途失败，断言无部分授权、无错误版本递增、无重复发号，数据库故障不会回退到 `IdWorker`。
- 结构检查应为八张核心表加一张发号表。验证 1 行发号状态、36 行业务种子、重复初始化、无物理外键、无 Flyway、无启动 DDL。验证跨表并发、序列耗尽、回拨与恢复。
- 在 `systems/scaffold-app/backend/` 执行 `./mvnw.cmd verify` 和 `./mvnw.cmd dependency:tree`，显式运行隔离 MySQL 的 `ManagementIntegrationTest`。使用非 1 的管理员角色 ID 覆盖引导、恢复、互撤、角色复制、按钮删除与授权竞争、审计失败回滚。
- 在 `systems/scaffold-app/frontend/` 执行 `npm.cmd run type-check`、`npm.cmd test` 和 `npm.cmd run build`，按[数据库四铁律](../../AGENTS.md)验证两个相邻的 18 位 ID 在列表、角色选择、菜单树、批量授权请求和落库后逐位一致，拒绝数字类型的 JSON ID。用新建账号验证真实登录、目录、内省及本地权限。
