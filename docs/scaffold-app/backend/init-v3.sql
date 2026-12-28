-- scaffold-app，9 张基础表和 3 张字典表。仅初始化定义，首位管理员由认证中心启用系统时选择。
-- OpenSpec assign-system-roles-on-access 全新安装基线，须配套新版程序。仅用于 MySQL 8.4 专属空库。
-- 预先选择正确数据库，停写并用同一连接按顺序执行，禁止忽略错误。DDL 自动提交。
-- 出错立即停止，回滚未提交事务并核对已建对象。不得在半成品或已有数据的库中续跑。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- 非空、未选库或选中系统库时，让标量子查询返回两行并报错（1242），阻止首条 DDL。
SET @empty_database_required = (
    SELECT 1
    UNION ALL
    SELECT 0 WHERE DATABASE() IS NULL
        OR LOWER(DATABASE()) IN ('mysql','sys','performance_schema','information_schema')
        OR EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE())
);

CREATE TABLE id_sequence (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    singleton TINYINT NOT NULL UNIQUE CHECK (singleton = 1),
    last_id BIGINT UNSIGNED NOT NULL,
    CHECK (last_id >= id AND last_id BETWEEN 100000000000000000 AND 999999999999999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本库统一 18 位主键发号状态';

CREATE TABLE sys_policy (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    singleton TINYINT NOT NULL UNIQUE CHECK (singleton = 1),
    menu_version BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '菜单树编辑版本',
    policy_version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='授权策略与菜单版本';

CREATE TABLE sys_member (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    issuer VARCHAR(512) COLLATE utf8mb4_bin NOT NULL,
    subject VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    row_version BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '本地状态和成员角色集合版本',
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    pending_enabled TINYINT UNSIGNED NULL COMMENT '成员启停与中心协调的目标状态，空表示已完成',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_identity (issuer, subject),
    KEY ix_enabled (enabled, id),
    CHECK (pending_enabled IS NULL OR pending_enabled IN (0,1)),
    CHECK (enabled IN (0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本地成员身份映射';

CREATE TABLE sys_role (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    code VARCHAR(64) COLLATE utf8mb4_bin NOT NULL UNIQUE,
    name VARCHAR(80) NOT NULL,
    description VARCHAR(255) NULL,
    module_code VARCHAR(64) NOT NULL COMMENT '角色声明来源，系统自定义角色归 sys',
    role_type ENUM('SYSTEM','MODULE','CUSTOM') NOT NULL,
    row_version BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '角色属性与规则版本',
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CHECK (enabled IN (0,1)),
    CHECK (code NOT IN ('ADMIN','DEFAULT') OR (role_type = 'SYSTEM' AND enabled = 1 AND module_code = 'sys'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统角色和扩展角色';

CREATE TABLE sys_member_role (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    member_id BIGINT UNSIGNED NOT NULL,
    role_id BIGINT UNSIGNED NOT NULL,
    granted_by BIGINT UNSIGNED NOT NULL COMMENT '仅记录本地额外角色的授权人',
    granted_at DATETIME(6) NOT NULL,
    grant_reason VARCHAR(500) NOT NULL,
    CHECK (CHAR_LENGTH(TRIM(grant_reason)) > 0),
    UNIQUE KEY uq_member_role (member_id, role_id),
    KEY ix_role_member (role_id, member_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='成员角色分配';

CREATE TABLE sys_permission (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    code VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    origin ENUM('CODE','MENU') NOT NULL DEFAULT 'CODE' COMMENT '代码登记或新增按钮时创建',
    module_code VARCHAR(64) NOT NULL,
    name VARCHAR(100) NOT NULL,
    resource_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    action_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sensitivity ENUM('NORMAL','SENSITIVE') NOT NULL DEFAULT 'SENSITIVE',
    lifecycle ENUM('ACTIVE','DISABLED') NOT NULL DEFAULT 'ACTIVE',
    KEY ix_permission_module (module_code, lifecycle)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限目录，代码同步或新增按钮时写入';

CREATE TABLE sys_role_rule (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    role_id BIGINT UNSIGNED NOT NULL,
    permission_code VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scope_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scope_target VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '' COMMENT '无参数时统一为空串',
    UNIQUE KEY uq_role_rule (role_id, permission_code, scope_type, scope_target),
    KEY ix_rule_permission (permission_code, scope_type, role_id),
    KEY ix_rule_target (scope_type, scope_target, role_id),
    CHECK (scope_type NOT IN ('SELF','ALL') OR scope_target = '')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色实际获授的权限与数据范围';

CREATE TABLE sys_menu (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    parent_id BIGINT UNSIGNED NULL COMMENT '目录和页面的上级目录，顶层为空',
    module_code VARCHAR(64) NOT NULL,
    name VARCHAR(80) NOT NULL,
    node_type ENUM('DIRECTORY','PAGE','BUTTON') NOT NULL,
    route_key VARCHAR(120) COLLATE utf8mb4_bin NULL UNIQUE COMMENT '仅页面填写，标识已注册路由',
    owner_route_key VARCHAR(120) COLLATE utf8mb4_bin NULL COMMENT '仅按钮填写，所属页面的稳定路由标识',
    permission_code VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NULL UNIQUE COMMENT '仅按钮填写，逻辑引用权限目录',
    icon VARCHAR(64) NULL,
    sort_no INT NOT NULL DEFAULT 0,
    visible TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '仅控制导航，按钮固定为 0',
    KEY ix_menu_parent (parent_id, sort_no, id),
    KEY ix_menu_buttons (owner_route_key, sort_no, permission_code),
    CHECK (parent_id IS NULL OR parent_id <> id),
    CHECK (visible IN (0,1)),
    CHECK (
        (node_type = 'DIRECTORY' AND route_key IS NULL AND owner_route_key IS NULL AND permission_code IS NULL)
        OR (node_type = 'PAGE' AND route_key IS NOT NULL AND owner_route_key IS NULL AND permission_code IS NULL)
        OR (node_type = 'BUTTON' AND parent_id IS NULL AND route_key IS NULL AND owner_route_key IS NOT NULL
            AND permission_code IS NOT NULL AND icon IS NULL AND visible = 0)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='目录、页面与按钮节点';

CREATE TABLE sys_audit (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    actor_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 sys_member.id，系统任务可为空',
    actor_source ENUM('MEMBER','OPERATOR','SYSTEM') NOT NULL,
    policy_version BIGINT UNSIGNED NULL,
    target_type VARCHAR(48) NOT NULL,
    target_id VARCHAR(160) NOT NULL,
    action_code VARCHAR(64) NOT NULL,
    request_id VARCHAR(100) NOT NULL,
    outcome ENUM('SUCCESS','DENIED','FAILED') NOT NULL,
    module_code VARCHAR(64) NOT NULL,
    reason VARCHAR(500) NULL,
    detail JSON NULL COMMENT '变更前后摘要、原因和结果，排除敏感原文与凭据',
    created_at DATETIME(6) NOT NULL,
    KEY ix_history (action_code, created_at, id),
    KEY ix_request (request_id),
    KEY ix_module (module_code, created_at, id),
    KEY ix_object (target_type, target_id, created_at, id),
    KEY ix_actor (actor_id, created_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作审计';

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

-- 在本库取得发号器单例并独立提交 59 个种子主键。首行占用 UTC 当秒序号 0000。
START TRANSACTION;
SET @seed = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
INSERT INTO id_sequence (id, singleton, last_id) VALUES (@seed, 1, @seed);
SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton = 1 FOR UPDATE;
SET @base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
SET @first = IF(@last BETWEEN @base AND @base + 9940, @last + 1, IF(@base > @last, @base, NULL));
-- 时钟回拨、号段耗尽时由 last_id 非空约束拒绝。
UPDATE id_sequence SET last_id = @first + 58 WHERE singleton = 1 AND last_id = @last;
SET @first = IF(EXISTS (SELECT 1 FROM id_sequence WHERE singleton = 1 AND last_id = @first + 58), @first, NULL);
COMMIT;

START TRANSACTION;
SET @now = UTC_TIMESTAMP(6);
-- 0–2 策略和两个受保护的内置角色。
INSERT INTO sys_policy (id, singleton, updated_at) VALUES (@first, 1, @now);
INSERT INTO sys_role (id, code, name, module_code, role_type, created_at, updated_at) VALUES
    (@first + 1, 'ADMIN', '系统管理员', 'sys', 'SYSTEM', @now, @now),
    (@first + 2, 'DEFAULT', '初始角色', 'sys', 'SYSTEM', @now, @now);

-- 3–17 页面与操作权限。管理员由主服务动态计算，不维护固定规则。
INSERT INTO sys_permission (id, code, name, module_code, resource_code, action_code) VALUES
    (@first + 3, 'sys.home.read', '首页', 'sys', 'home', 'read'),
    (@first + 4, 'sys.profile.read', '个人信息', 'sys', 'profile', 'read'),
    (@first + 5, 'sys.member.read', '成员管理', 'sys', 'member', 'read'),
    (@first + 6, 'sys.role.read', '角色管理', 'sys', 'role', 'read'),
    (@first + 7, 'sys.permission.read', '权限目录', 'sys', 'permission', 'read'),
    (@first + 8, 'sys.menu.read', '菜单管理', 'sys', 'menu', 'read'),
    (@first + 9, 'sys.audit.read', '操作审计', 'sys', 'audit', 'read'),
    (@first + 10, 'sys.dictionary.read', '数据字典', 'sys', 'dictionary', 'read'),
    (@first + 11, 'sys.member.add', '添加成员', 'sys', 'member', 'add'),
    (@first + 12, 'sys.member.status', '启停成员', 'sys', 'member', 'status'),
    (@first + 13, 'sys.member.grant', '分配角色', 'sys', 'member', 'grant'),
    (@first + 14, 'sys.role.write', '维护角色', 'sys', 'role', 'write'),
    (@first + 15, 'sys.role.grant', '配置角色权限', 'sys', 'role', 'grant'),
    (@first + 16, 'sys.menu.write', '维护菜单', 'sys', 'menu', 'write'),
    (@first + 17, 'sys.dictionary.write', '维护字典', 'sys', 'dictionary', 'write');

-- 18–19 初始角色的两项基础功能，个人信息的主体固定为当前用户。
INSERT INTO sys_role_rule (id, role_id, permission_code, scope_type, scope_target) VALUES
    (@first + 18, @first + 2, 'sys.home.read', 'ALL', ''),
    (@first + 19, @first + 2, 'sys.profile.read', 'ALL', '');

-- 20–28 首页、个人信息及系统管理导航。
INSERT INTO sys_menu (id, parent_id, module_code, name, node_type, route_key, sort_no) VALUES
    (@first + 20, NULL, 'sys', '系统管理', 'DIRECTORY', NULL, 30),
    (@first + 21, NULL, 'sys', '首页', 'PAGE', 'home', 10),
    (@first + 22, NULL, 'sys', '个人信息', 'PAGE', 'profile', 20),
    (@first + 23, @first + 20, 'sys', '成员管理', 'PAGE', 'member', 10),
    (@first + 24, @first + 20, 'sys', '角色管理', 'PAGE', 'role', 20),
    (@first + 25, @first + 20, 'sys', '权限目录', 'PAGE', 'permission', 30),
    (@first + 26, @first + 20, 'sys', '菜单管理', 'PAGE', 'menu', 40),
    (@first + 27, @first + 20, 'sys', '操作审计', 'PAGE', 'audit', 50),
    (@first + 28, @first + 20, 'sys', '数据字典', 'PAGE', 'dictionary', 60);

-- 29–35 管理员专用操作，按钮节点只控制展示。
INSERT INTO sys_menu (id, module_code, name, node_type, owner_route_key, permission_code, sort_no, visible) VALUES
    (@first + 29, 'sys', '添加成员', 'BUTTON', 'member', 'sys.member.add', 10, 0),
    (@first + 30, 'sys', '启停成员', 'BUTTON', 'member', 'sys.member.status', 20, 0),
    (@first + 31, 'sys', '分配角色', 'BUTTON', 'member', 'sys.member.grant', 30, 0),
    (@first + 32, 'sys', '维护角色', 'BUTTON', 'role', 'sys.role.write', 40, 0),
    (@first + 33, 'sys', '配置角色权限', 'BUTTON', 'role', 'sys.role.grant', 50, 0),
    (@first + 34, 'sys', '维护菜单', 'BUTTON', 'menu', 'sys.menu.write', 60, 0),
    (@first + 35, 'sys', '维护字典', 'BUTTON', 'dictionary', 'sys.dictionary.write', 70, 0);

-- 36–58 内置字典，5 套定义、13 项和 5 个字段绑定。
SET @dict = @first + 36;
INSERT INTO sys_dict_type (id,dict_code,name,origin,structure_type,created_at,updated_at)
SELECT @dict+pos,code,name,'SYSTEM','FLAT',@now,@now FROM (
        SELECT 0 AS pos, 'system.member_status' AS code, '成员状态' AS name
        UNION ALL
        SELECT 1, 'system.role_type', '角色类型'
        UNION ALL
        SELECT 2, 'system.sensitivity', '权限风险等级'
        UNION ALL
        SELECT 3, 'system.node_type', '菜单节点类型'
        UNION ALL
        SELECT 4, 'system.audit_outcome', '审计结果'
) seed;

INSERT INTO sys_dict_item (id,dict_id,item_value,label,color,sort_no,created_at,updated_at)
SELECT @dict+pos,@dict+owner_pos,val,label,color,sort_no,@now,@now FROM (
        SELECT 5 AS pos, 0 AS owner_pos, 'true' AS val, '启用' AS label, 'green' AS color, 10 AS sort_no
        UNION ALL
        SELECT 6, 0, 'false', '停用', 'gray', 20
        UNION ALL
        SELECT 7, 1, 'SYSTEM', '系统角色', 'violet', 10
        UNION ALL
        SELECT 8, 1, 'CUSTOM', '自定义角色', 'blue', 20
        UNION ALL
        SELECT 9, 1, 'MODULE', '模块角色', 'green', 30
        UNION ALL
        SELECT 10, 2, 'NORMAL', '普通', 'blue', 10
        UNION ALL
        SELECT 11, 2, 'SENSITIVE', '敏感', 'amber', 20
        UNION ALL
        SELECT 12, 3, 'DIRECTORY', '目录', 'gray', 10
        UNION ALL
        SELECT 13, 3, 'PAGE', '页面', 'blue', 20
        UNION ALL
        SELECT 14, 3, 'BUTTON', '按钮', 'violet', 30
        UNION ALL
        SELECT 15, 4, 'SUCCESS', '成功', 'green', 10
        UNION ALL
        SELECT 16, 4, 'DENIED', '已拒绝', 'amber', 20
        UNION ALL
        SELECT 17, 4, 'FAILED', '失败', 'red', 30
) seed;

INSERT INTO sys_dict_binding (id,dict_id,module_code,resource_code,field_code,created_at)
SELECT @dict+pos,@dict+owner_pos,'sys',resource_code,field_code,@now FROM (
        SELECT 18 AS pos, 0 AS owner_pos, 'member' AS resource_code, 'enabled' AS field_code
        UNION ALL
        SELECT 19, 1, 'role', 'roleType'
        UNION ALL
        SELECT 20, 2, 'permission', 'sensitivity'
        UNION ALL
        SELECT 21, 3, 'menu', 'nodeType'
        UNION ALL
        SELECT 22, 4, 'audit', 'outcome'
) seed;

COMMIT;
