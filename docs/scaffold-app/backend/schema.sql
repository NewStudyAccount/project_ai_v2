-- scaffold-app 初始结构，MySQL 8.4，UTC。每个系统独立初始化，无物理外键，无 Flyway。
-- 共 8 张核心业务表 + 1 张本库持久化基础设施发号表 id_sequence（合计 9 张表）。
-- 所有表均使用单列 BIGINT UNSIGNED 18 位主键（UTC yyyyMMddHHmmss + 0000~9999）。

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
    bootstrapped_at DATETIME(6) NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='策略失效通知与一次性引导';

CREATE TABLE sys_member (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    issuer VARCHAR(512) COLLATE utf8mb4_bin NOT NULL,
    subject VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    row_version BIGINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '本地状态和成员角色集合版本',
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_identity (issuer, subject),
    KEY ix_enabled (enabled, id),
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
    CHECK (code <> 'ADMIN' OR (role_type = 'SYSTEM' AND enabled = 1 AND module_code = 'sys'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统角色和扩展角色';

CREATE TABLE sys_member_role (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    member_id BIGINT UNSIGNED NOT NULL,
    role_id BIGINT UNSIGNED NOT NULL,
    granted_by BIGINT UNSIGNED NULL COMMENT '引导或运维恢复时由审计记录操作者来源',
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
    actor_source ENUM('MEMBER','BOOTSTRAP','OPERATOR','SYSTEM') NOT NULL,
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
