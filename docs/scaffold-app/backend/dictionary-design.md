# scaffold-app 数据字典设计

[交互原型](../prototype/dictionary.html) · [全新安装](../DATABASE.md) · [管理 API](../contracts/README.md) · [模块边界](../../standards/backend-architecture.md)

**安装状态**　原型已确认。字典 3 张表结构已并入 [schema.sql](schema.sql)、内置种子已并入 [init.sql](init.sql)，与其余 9 张表一并在 `scaffold_app` 空库全新安装，只服务本系统。

## 1. 先接入哪些地方

管理端在 [display.ts](../../../systems/scaffold-app/frontend/src/utils/system/display.ts) 维护字段名称和状态文案，在 [dictionary.ts](../../../systems/scaffold-app/frontend/src/utils/system/dictionary.ts) 处理选项排序、层级和可选状态。[SystemList.vue](../../../systems/scaffold-app/frontend/src/views/system/components/SystemList.vue) 和 [MenuForm.vue](../../../systems/scaffold-app/frontend/src/views/system/menu/MenuForm.vue) 通过[字典状态模块](../../../systems/scaffold-app/frontend/src/stores/system/dictionary.ts)读取共享选项，由[字典客户端](../../../systems/scaffold-app/frontend/src/api/system/dictionary.ts)批量请求并校验响应。第一批按下表统一展示和筛选。**内置选项由程序定义，管理员只读**，业务逻辑和后端校验继续使用原字段。

| 现有页面 | 原字段与返回属性 | 内置字典编码 | 选项与用途 |
| --- | --- | --- | --- |
| 成员管理 | `sys_member.enabled` → `enabled` | `system.member_status` | `true` 启用、`false` 停用。用于状态筛选和列表标签，接口仍传布尔值 |
| 角色管理 | `sys_role.role_type` → `roleType` | `system.role_type` | `SYSTEM` 系统角色、`MODULE` 模块角色、`CUSTOM` 自定义角色。用于列表和详情 |
| 权限目录 | `sys_permission.sensitivity` → `sensitivity` | `system.sensitivity` | `NORMAL` 普通、`SENSITIVE` 敏感。用于风险展示，内省策略由后端决定 |
| 菜单管理 | `sys_menu.node_type` → `nodeType` | `system.node_type` | `DIRECTORY` 目录、`PAGE` 页面、`BUTTON` 按钮。用于树标签和新增表单，表单分支仍由程序控制 |
| 操作审计 | `sys_audit.outcome` → `outcome` | `system.audit_outcome` | `SUCCESS` 成功、`DENIED` 已拒绝、`FAILED` 失败。用于结果筛选和详情 |

查标签时同时传入字典编码和原值。布尔值只在查找时转成小写字符串。不能按全局单词替换任意文本，例如角色名称恰好为 `NORMAL` 时保留原名。角色、成员、菜单本身有独立身份和权限规则，继续从各自模块查询。

**业务字典**用于后续模块中可由管理员调整的有限选项，如工单来源、优先级、三级服务分类。它们是原型示例，当前没有工单或回访模块，不写入初始化数据。字段接入后，管理员可增改选项，无须逐页改代码。创建字典本身不会自动创建业务字段或菜单。

以将来接入的工单优先级为例，字段绑定 `ticket.priority`，业务记录只保存 `HIGH`。新建表单列出可选项，筛选提交 `HIGH`，列表和详情显示「高」。改名为「较高」后旧记录也显示新标签。停用后新单不能再选该值，旧单仍显示「较高 · 已停用」，历史筛选仍能查到。若某种凭证必须保留当时文案，由凭证所属模块在签发时另存快照。

## 2. 表与归属

建议由现有 `module-system-biz` 独占三张新表，复用系统管理的权限、事务和审计能力。其他模块通过 `module-system-api` 使用字典，禁止跨模块查表。所有连线都表示逻辑关系。

```mermaid
erDiagram
    sys_dict_type ||--o{ sys_dict_item : dict_id
    sys_dict_type ||--o{ sys_dict_binding : dict_id
    sys_dict_item o|--o{ sys_dict_item : parent_id
    sys_dict_type o|--o| sys_dict_item : default_item_id
    sys_dict_type ||..o{ sys_audit : target_id
```

| 表 | 一行代表什么 | 主要查询 |
| --- | --- | --- |
| `sys_dict_type` | 一套选项，含编码、名称、结构、来源、启停、默认项和版本 | 按编码批量读取、字典列表、写入时锁定整套选项 |
| `sys_dict_item` | 一个稳定值及其显示标签、颜色、排序和上级 | 按值回显、按父节点取子项、校验树和同级名称 |
| `sys_dict_binding` | 一个模块的一个逻辑字段使用哪套字典 | 由字段找到字典、反查哪些模块需要检查引用 |
| 已有 `sys_audit` | 一次保存、批量导入或处置的审计事件 | 按字典 ID 查变更历史，复用现有 `ix_object` 索引 |

默认项保存在字典头，每套字典只有一个可空指针。切换默认只改一行。名称和标签允许在退役后重新使用，**字典编码及同字典内的值永久保留**。停用可恢复，删除则将记录退役，保留原行并从普通查询排除。

## 3. MySQL 表结构草案

以下 DDL 用于说明。完整安装依次使用 [schema.sql](schema.sql) 与 [init.sql](init.sql)。

### 3.1 字典定义

```sql
CREATE TABLE sys_dict_type (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    dict_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(32) COLLATE utf8mb4_bin NOT NULL,
    origin ENUM('SYSTEM','BUSINESS') NOT NULL,
    structure_type ENUM('FLAT','TREE') NOT NULL,
    description VARCHAR(160) NULL,
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    default_item_id BIGINT UNSIGNED NULL COMMENT '同一字典的末级选项',
    row_version BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '包含字典项和绑定的整体版本',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    retired_at DATETIME(6) NULL,
    live_name VARCHAR(32) COLLATE utf8mb4_bin
        GENERATED ALWAYS AS (IF(retired_at IS NULL, name, NULL)) STORED,
    UNIQUE KEY uq_dict_code (dict_code),
    UNIQUE KEY uq_dict_live_name (live_name),
    KEY ix_dict_list (retired_at, origin, id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (CHAR_LENGTH(TRIM(name)) > 0 AND CHAR_LENGTH(dict_code) > 0),
    CHECK (enabled IN (0,1) AND row_version >= 1),
    CHECK (retired_at IS NULL OR (enabled = 0 AND default_item_id IS NULL)),
    CHECK (origin <> 'SYSTEM' OR (enabled = 1 AND retired_at IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据字典定义';
```

- 编码、来源、结构在创建后锁定。编码最多 64 位，逐段以小写字母开头，段内允许小写字母、数字、下划线，段间用点分隔。保留 `system` 和 `system.*`。名称去首尾空白后全系统唯一，停用仍占用名称。
- 内置字典及其选项从发布时的程序定义通过受控脚本同步，启动校验与程序声明一致。禁止通过管理端更改内置数据。复制时生成新的业务编码、字典 ID 和项 ID，重新映射父项与默认项，排除退役项，不复制绑定、引用或历史。

### 3.2 字典项

```sql
CREATE TABLE sys_dict_item (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    dict_id BIGINT UNSIGNED NOT NULL,
    parent_id BIGINT UNSIGNED NULL COMMENT '顶层为空，父项须在同一字典内',
    item_value VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    label VARCHAR(32) COLLATE utf8mb4_bin NOT NULL,
    color ENUM('red','amber','blue','green','violet','gray') NOT NULL DEFAULT 'blue',
    sort_no SMALLINT UNSIGNED NOT NULL DEFAULT 0,
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    remark VARCHAR(160) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    retired_at DATETIME(6) NULL,
    parent_scope BIGINT UNSIGNED
        GENERATED ALWAYS AS (COALESCE(parent_id, 0)) STORED,
    live_label VARCHAR(32) COLLATE utf8mb4_bin
        GENERATED ALWAYS AS (IF(retired_at IS NULL, label, NULL)) STORED,
    UNIQUE KEY uq_dict_value (dict_id, item_value),
    UNIQUE KEY uq_dict_sibling_label (dict_id, parent_scope, live_label),
    KEY ix_dict_children (dict_id, retired_at, parent_id, sort_no, item_value),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (parent_id IS NULL OR (parent_id <> id AND parent_id > 0)),
    CHECK (CHAR_LENGTH(TRIM(label)) > 0 AND CHAR_LENGTH(item_value) > 0),
    CHECK (sort_no <= 9999 AND enabled IN (0,1)),
    CHECK (retired_at IS NULL OR enabled = 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据字典项';
```

- `item_value` 固定为字符串，区分大小写，保留前导零。`"01"` 和 `"1"` 是两个值。首位为英文字母或数字，其余可含点、下划线和短横线。新业务字段也应使用相同的字符串比较规则并按查询需要建索引。
- `parent_scope` 仅用于唯一索引，把顶层的空父项归入同一组，避免多个 `NULL` 绕过顶层重名校验。0 不作为真实 ID 写入或返回。停用项仍参与同级标签唯一校验。标签去首尾空白，按二进制排序规则比较。同级按 `sort_no, item_value` 升序。
- 可选条件为字典、当前项及全部祖先均未退役且已启用，且没有未退役的子项。停用的子项也占用树位置。平级结构只允许顶层。树最多三级，移动前校验整个子树深度、同字典、无环和同级标签。
- 给末级选项新增或移入子项前，检查它没有业务引用且不是默认项。停用节点不改下级自身的启停标记，若默认项位于受影响子树内则清除默认。整套字典停用时保留默认指针，重新启用前复核。删除项要求无引用、无未退役子项且非默认。

### 3.3 字段绑定

```sql
CREATE TABLE sys_dict_binding (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    dict_id BIGINT UNSIGNED NOT NULL,
    module_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    resource_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    field_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_dict_field (module_code, resource_code, field_code),
    KEY ix_dict_binding (dict_id, id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (CHAR_LENGTH(TRIM(module_code)) > 0 AND CHAR_LENGTH(TRIM(resource_code)) > 0
           AND CHAR_LENGTH(TRIM(field_code)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模块逻辑字段与字典的绑定';
```

绑定由模块接入时登记，标识是稳定的逻辑名称，不接受前端传入表名、列名或 SQL。一个逻辑字段只绑定一套字典。字段在多个界面使用时，页面与控件用途由模块声明，页面改名不改绑定。解除绑定须停写并确认该字段已无引用或已完成迁移，在同一事务删除绑定并记审计。模块暂时停用仍保留绑定。

例如一个优先级字段在新建、列表、详情三个位置使用，数据库中是 **1 条字段绑定**，原型「引用关系」展示 **3 个使用位置**。若两条记录保存了 `HIGH`，该项引用数是 **2**。同一业务记录多个字段命中同一值时按模块、资源和记录 ID 去重，字典总引用按记录再次去重。内置项按原型只展示使用位置，不统计记录数。

## 4. 写入、引用和审计

1. **权限与读取**　读取字典管理页须有相应查看权限。写入须由后端独立核验中心分配的本站有效 ADMIN、操作权限与实时内省。业务表单按其自身页面权限读取已绑定的必要选项，不能借此枚举其他字典、引用明细或审计。普通用户无须字典管理权。
2. **事务与版本**　创建字典从版本 1 开始。修改字典、字典项、默认值或绑定时锁定字典头，核对 `If-Match`，同一事务只递增一次 `row_version`。缺版本返回 428，旧版本返回 412。沿用现有 RBAC 锁序，完成必要的授权复核后依次锁字典头、项、绑定和消费模块的业务行，同表按 ID 升序。多字典操作先锁齐全部字典头。字典版本独立于菜单和授权版本。
3. **防止并发悬空**　消费模块在新增或改选时须在业务事务内先对字典头加共享锁并重新验证可选性，再写业务行。删除、停用、改变层级及解绑先对同一字典头加排他锁。通过 `module-system-api` 定义的引用检查扩展点，由各消费模块在本事务内按最新已提交数据检查自己的表。禁止跨模块联表。存在引用时禁止删除或把叶子改成父项，返回 409。已登记模块的检查器缺失、超时或失败时中止受保护写入并返回 503，不能按零引用处理。展示的引用数只供参考。
4. **历史值与删除**　修改其他业务字段时可以保留原先的停用值，禁止新增或改选该值。未知值按原字符串显示并标记未匹配。退役整套字典前确认无未退役项、无字段绑定且无默认项。编码和值不回收。原型中的引用数、页面名称和历史日志不写入字典表。
5. **变更记录**　复用 `module-audit-api` 写入审计，以 `target_type='dictionary'`、`target_id=字典 ID 字符串` 统一定位。沿用 `module_code='sys'`，`policy_version` 保留授权版本语义。字典版本、编码、受影响项 ID 和脱敏前后差异写入 `detail`。保存原因必填，按原型限 200 字。成功审计与业务同事务，拒绝及失败独立记录，发号故障禁止递归审计。变更历史经审计模块授权查询。现有 `Changes.write` 会增加授权版本，实施时需将字典内容写入与授权变更区分。
6. **批量导入**　JSON 数组按原型每批最多 100 项，单字典最多 500 个未退役项。先按稳定值解析整批父子关系，再校验重复、退役值、深度、引用与容量。只追加，整批原子提交，任一失败全部回滚。导出保留父项值、排序、颜色、启停和备注，不带 ID、默认项、绑定及引用数。

## 5. 落地检查

- 字典与系统管理共用本站全新安装脚本和授权结果。初始角色可获查看权，不可获得字典维护权。
- 扩展系统模块的 `SchemaRequirement`、表归属测试和隔离库重建流程。校验主键、唯一索引、内置值集合、无孤儿项、无跨字典父项、默认项归属和零物理外键。审计模块继续独占 `sys_audit`。
- 验收至少覆盖根节点重名、同值跨字典、退役值复用、同名不同父级、字符串前导零、越级和成环、停用历史回显、默认项替换、两人同时提交、删除与首次引用并发、引用检查不可用、批量失败回滚和审计失败回滚。
