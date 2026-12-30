-- blog-app 表结构：15 张基础底座表 + 4 张博客业务表（共 19 张表，零物理外键，禁 Flyway，仅用于 MySQL 8.0+ 专属空库 blog_app）。
-- 预先选择正确数据库（USE blog_app），停写并按顺序执行；建表完成后执行 init.sql 写入初始数据。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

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

CREATE TABLE oss_storage (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    name VARCHAR(36) NOT NULL,
    endpoint VARCHAR(512) NOT NULL COMMENT 'S3 服务地址，不含凭据',
    bucket VARCHAR(63) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    region VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    address_style ENUM('PATH','VIRTUAL_HOST') NOT NULL,
    public_url VARCHAR(512) NOT NULL COMMENT '含必要桶路径，不带末尾斜线',
    credentials_ciphertext VARBINARY(4096) NOT NULL COMMENT '成对凭据的密文封装，含密钥版本',
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    default_slot TINYINT UNSIGNED NULL COMMENT '默认存储取 1，其余为 NULL',
    version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_oss_storage_name (name),
    UNIQUE KEY uq_oss_storage_default (default_slot),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (enabled IN (0,1) AND version > 0),
    CHECK (default_slot IS NULL OR (default_slot = 1 AND enabled = 1)),
    CHECK (CHAR_LENGTH(TRIM(name)) > 0 AND OCTET_LENGTH(credentials_ciphertext) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='S3 兼容存储配置';

CREATE TABLE oss_file (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    storage_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 oss_storage.id，上传时确定',
    object_key VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    extension VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_type VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    file_size BIGINT UNSIGNED NOT NULL COMMENT '字节',
    sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '上传完成后保存小写十六进制摘要',
    uploader_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    status ENUM('UPLOADING','TEMPORARY','ACTIVE','FAILED','DELETING','DELETED') NOT NULL,
    expire_at DATETIME(6) NULL COMMENT '临时文件到期时间',
    version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    deleted_at DATETIME(6) NULL,
    UNIQUE KEY uq_oss_file_object (storage_id, object_key),
    KEY ix_oss_file_storage (storage_id, status, id),
    KEY ix_oss_file_owner (uploader_id, id),
    KEY ix_oss_file_expire (status, expire_at, id),
    KEY ix_oss_file_recovery (status, updated_at, id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (storage_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (uploader_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (file_size BETWEEN 1 AND 52428800 AND version > 0),
    CHECK (status NOT IN ('ACTIVE','TEMPORARY') OR sha256 IS NOT NULL),
    CHECK ((status = 'TEMPORARY') = (expire_at IS NOT NULL)),
    CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文件元数据，删除后保留历史';

CREATE TABLE oss_file_reference (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    file_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 oss_file.id',
    module_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    business_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    business_id BIGINT UNSIGNED NOT NULL,
    field_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_oss_reference (file_id, module_code, business_type, business_id, field_code),
    KEY ix_oss_reference_owner (module_code, business_type, business_id, field_code, file_id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (file_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (business_id BETWEEN 100000000000000000 AND 999999999999999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='业务字段与文件的有效引用';

-- ==================== 博客业务表（4 张，归属 blog-app-module-blog-biz 独占） ====================

CREATE TABLE blog_category (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    parent_id BIGINT UNSIGNED NULL COMMENT '上级分类 ID，顶级为空',
    code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(40) NOT NULL,
    description VARCHAR(200) NULL,
    sort_no INT NOT NULL DEFAULT 0,
    enabled TINYINT UNSIGNED NOT NULL DEFAULT 1,
    version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_blog_category_code (code),
    KEY ix_blog_category_parent (parent_id, sort_no, id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (parent_id IS NULL OR (parent_id <> id AND parent_id BETWEEN 100000000000000000 AND 999999999999999999)),
    CHECK (CHAR_LENGTH(TRIM(name)) > 0 AND CHAR_LENGTH(code) > 0),
    CHECK (enabled IN (0,1) AND version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客多级树形分类';

CREATE TABLE blog_tag (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(32) NOT NULL,
    color ENUM('primary','info','success','warning','neutral') NOT NULL DEFAULT 'primary',
    version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_blog_tag_code (code),
    UNIQUE KEY uq_blog_tag_name (name),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (CHAR_LENGTH(TRIM(name)) > 0 AND CHAR_LENGTH(code) > 0 AND version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客标签词库';

CREATE TABLE blog_post (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    title VARCHAR(120) NOT NULL,
    summary VARCHAR(300) NOT NULL DEFAULT '',
    content_md MEDIUMTEXT NOT NULL,
    category_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_category.id',
    cover_file_id BIGINT UNSIGNED NULL COMMENT '逻辑引用 oss_file.id',
    status ENUM('DRAFT','PUBLISHED','OFFLINE') NOT NULL DEFAULT 'DRAFT',
    pinned TINYINT UNSIGNED NOT NULL DEFAULT 0,
    author_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 sys_member.id',
    published_at DATETIME(6) NULL,
    version BIGINT UNSIGNED NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY ix_blog_post_list (pinned, updated_at, id),
    KEY ix_blog_post_status (status, pinned, updated_at, id),
    KEY ix_blog_post_category (category_id, status, id),
    KEY ix_blog_post_author (author_id, id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (category_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (cover_file_id IS NULL OR cover_file_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (author_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (CHAR_LENGTH(TRIM(title)) > 0 AND pinned IN (0,1) AND version >= 1),
    CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='博客文章主表';

CREATE TABLE blog_post_tag (
    id BIGINT UNSIGNED NOT NULL PRIMARY KEY,
    post_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_post.id',
    tag_id BIGINT UNSIGNED NOT NULL COMMENT '逻辑引用 blog_tag.id',
    created_at DATETIME(6) NOT NULL,
    UNIQUE KEY uq_blog_post_tag (post_id, tag_id),
    KEY ix_blog_tag_post (tag_id, post_id),
    CHECK (id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (post_id BETWEEN 100000000000000000 AND 999999999999999999),
    CHECK (tag_id BETWEEN 100000000000000000 AND 999999999999999999)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章与标签多对多关联';
