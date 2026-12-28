-- 仅在完成基础安装的实例库显式执行一次。DDL 失败时停止并核对已建对象。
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
