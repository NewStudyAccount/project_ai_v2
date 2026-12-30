-- blog-app 初始化种子数据。仅初始化定义，首位管理员由认证中心启用系统时选择。
-- 须在 schema.sql 建表完成后，以同一连接在空表状态下按顺序执行，遇错即停并回滚未提交事务。
SET NAMES utf8mb4;
SET time_zone = '+00:00';

-- 在本库取得发号器单例并独立提交 87 个种子主键（0–71 基础底座 + 72–86 博客模块）。
START TRANSACTION;
SET @seed = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
INSERT INTO id_sequence (id, singleton, last_id) VALUES (@seed, 1, @seed);
SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton = 1 FOR UPDATE;
SET @base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
SET @first = IF(@last BETWEEN @base AND @base + 9912, @last + 1, IF(@base > @last, @base, NULL));
-- 时钟回拨、号段耗尽时由 last_id 非空约束拒绝。
UPDATE id_sequence SET last_id = @first + 86 WHERE singleton = 1 AND last_id = @last;
SET @first = IF(EXISTS (SELECT 1 FROM id_sequence WHERE singleton = 1 AND last_id = @first + 86), @first, NULL);
COMMIT;

START TRANSACTION;
SET @now = UTC_TIMESTAMP(6);
-- 0–2 策略和两个受保护的内置角色。
INSERT INTO sys_policy (id, singleton, updated_at) VALUES (@first, 1, @now);
INSERT INTO sys_role (id, code, name, module_code, role_type, created_at, updated_at) VALUES
    (@first + 1, 'ADMIN', '系统管理员', 'sys', 'SYSTEM', @now, @now),
    (@first + 2, 'DEFAULT', '初始角色', 'sys', 'SYSTEM', @now, @now);

-- 3–17 系统管理页面与操作权限。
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

-- 18–19 初始角色的两项基础功能。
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

-- 29–35 系统管理按钮节点。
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

-- 59–64 对象存储权限。
INSERT INTO sys_permission (id, code, name, module_code, resource_code, action_code) VALUES
    (@first + 59, 'oss.file.read', '文件管理', 'oss', 'file', 'read'),
    (@first + 60, 'oss.file.upload', '上传文件', 'oss', 'file', 'upload'),
    (@first + 61, 'oss.file.delete', '删除文件', 'oss', 'file', 'delete'),
    (@first + 62, 'oss.file.reference', '查看文件引用', 'oss', 'file', 'reference'),
    (@first + 63, 'oss.storage.read', '存储配置', 'oss', 'storage', 'read'),
    (@first + 64, 'oss.storage.write', '维护存储配置', 'oss', 'storage', 'write');

-- 65–71 对象存储目录、页面和按钮。
INSERT INTO sys_menu (id, parent_id, module_code, name, node_type, route_key, sort_no) VALUES
    (@first + 65, NULL, 'oss', '对象存储', 'DIRECTORY', NULL, 40),
    (@first + 66, @first + 65, 'oss', '文件管理', 'PAGE', 'ossFile', 10),
    (@first + 67, @first + 65, 'oss', '存储配置', 'PAGE', 'ossStorage', 20);

INSERT INTO sys_menu (id, module_code, name, node_type, owner_route_key, permission_code, sort_no, visible) VALUES
    (@first + 68, 'oss', '上传文件', 'BUTTON', 'ossFile', 'oss.file.upload', 10, 0),
    (@first + 69, 'oss', '删除文件', 'BUTTON', 'ossFile', 'oss.file.delete', 20, 0),
    (@first + 70, 'oss', '查看文件引用', 'BUTTON', 'ossFile', 'oss.file.reference', 30, 0),
    (@first + 71, 'oss', '维护存储配置', 'BUTTON', 'ossStorage', 'oss.storage.write', 10, 0);

-- 72–78 博客业务权限。
INSERT INTO sys_permission (id, code, name, module_code, resource_code, action_code, sensitivity) VALUES
    (@first + 72, 'blog.post.read', '查看文章', 'blog', 'post', 'read', 'NORMAL'),
    (@first + 73, 'blog.post.write', '编辑文章', 'blog', 'post', 'write', 'SENSITIVE'),
    (@first + 74, 'blog.post.publish', '发布与下架文章', 'blog', 'post', 'publish', 'SENSITIVE'),
    (@first + 75, 'blog.category.read', '查看分类', 'blog', 'category', 'read', 'NORMAL'),
    (@first + 76, 'blog.category.write', '维护分类', 'blog', 'category', 'write', 'SENSITIVE'),
    (@first + 77, 'blog.tag.read', '查看标签', 'blog', 'tag', 'read', 'NORMAL'),
    (@first + 78, 'blog.tag.write', '维护标签', 'blog', 'tag', 'write', 'SENSITIVE');

-- 79–86 博客内容管理目录、页面与按钮节点。
INSERT INTO sys_menu (id, parent_id, module_code, name, node_type, route_key, sort_no) VALUES
    (@first + 79, NULL, 'blog', '博客内容管理', 'DIRECTORY', NULL, 25),
    (@first + 80, @first + 79, 'blog', '文章管理', 'PAGE', 'blogPost', 10),
    (@first + 81, @first + 79, 'blog', '分类管理', 'PAGE', 'blogCategory', 20),
    (@first + 82, @first + 79, 'blog', '标签管理', 'PAGE', 'blogTag', 30);

INSERT INTO sys_menu (id, module_code, name, node_type, owner_route_key, permission_code, sort_no, visible) VALUES
    (@first + 83, 'blog', '编辑文章', 'BUTTON', 'blogPost', 'blog.post.write', 10, 0),
    (@first + 84, 'blog', '发布与下架文章', 'BUTTON', 'blogPost', 'blog.post.publish', 20, 0),
    (@first + 85, 'blog', '维护分类', 'BUTTON', 'blogCategory', 'blog.category.write', 10, 0),
    (@first + 86, 'blog', '维护标签', 'BUTTON', 'blogTag', 'blog.tag.write', 10, 0);

COMMIT;
