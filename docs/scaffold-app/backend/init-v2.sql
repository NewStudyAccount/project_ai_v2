-- 停写后，在 schema.sql 已完成的库中以同一连接顺序执行，遇错中止并回滚未提交事务。
-- 首次安装仅提交了发号状态时可重试，已预留号码不回收。
-- 重复执行先检查完整性：完整库保持现状，部分缺失时以约束错误中止，禁止重置授权或发号状态。

-- 1. 首次空库独立提交发号状态行（当秒 0000）
START TRANSACTION;
SET @empty_all = NOT EXISTS (SELECT 1 FROM id_sequence)
    AND NOT EXISTS (SELECT 1 FROM sys_policy)
    AND NOT EXISTS (SELECT 1 FROM sys_role)
    AND NOT EXISTS (SELECT 1 FROM sys_permission)
    AND NOT EXISTS (SELECT 1 FROM sys_role_rule)
    AND NOT EXISTS (SELECT 1 FROM sys_menu)
    AND NOT EXISTS (SELECT 1 FROM sys_member);
SET @seed = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
INSERT INTO id_sequence (id, singleton, last_id)
SELECT @seed, 1, @seed
WHERE @empty_all;
COMMIT;

-- 2. 独立短事务校验完整性并为首次安装预留 36 个连续号码（偏移 0~35）
START TRANSACTION;
SET @fresh = NOT EXISTS (SELECT 1 FROM sys_policy)
    AND NOT EXISTS (SELECT 1 FROM sys_role)
    AND NOT EXISTS (SELECT 1 FROM sys_permission)
    AND NOT EXISTS (SELECT 1 FROM sys_role_rule)
    AND NOT EXISTS (SELECT 1 FROM sys_menu)
    AND NOT EXISTS (SELECT 1 FROM sys_member);
SET @complete = EXISTS (SELECT 1 FROM id_sequence WHERE singleton = 1)
    AND EXISTS (SELECT 1 FROM sys_policy WHERE singleton = 1)
    AND EXISTS (SELECT 1 FROM sys_role WHERE code = 'ADMIN' AND role_type = 'SYSTEM' AND enabled = 1 AND module_code = 'sys')
    AND (SELECT COUNT(*) FROM sys_role r
         JOIN sys_role_rule rr ON rr.role_id = r.id
         WHERE r.code = 'ADMIN' AND rr.scope_type = 'ALL' AND rr.scope_target = ''
           AND rr.permission_code IN (
               'sys.member.read', 'sys.role.read', 'sys.permission.read', 'sys.menu.read', 'sys.audit.read',
               'sys.member.add', 'sys.member.status', 'sys.member.grant',
               'sys.role.write', 'sys.role.grant', 'sys.menu.write'
           )) = 11;
-- 既非全空首次安装又非完整已初始化状态时，触发 NOT NULL 约束中止脚本
INSERT INTO sys_policy (id, singleton, updated_at)
SELECT NULL, 1, UTC_TIMESTAMP(6)
WHERE NOT @fresh AND NOT @complete;

SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton = 1 FOR UPDATE;
SET @base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6), '%Y%m%d%H%i%s') AS UNSIGNED) * 10000;
SET @first = IF(@base > @last, @base, IF(@last + 36 <= @base + 9999, @last + 1, NULL));
SET @end = IF(@first IS NOT NULL, @first + 35, NULL);
-- 回拨、耗尽或缺失状态时以 NOT NULL 约束中止安装，禁止绕回或使用未来时间
UPDATE id_sequence SET last_id = @end WHERE singleton = 1 AND last_id = @last AND @fresh;
-- 在释放行锁前核对末号。客户端可能在两条语句间执行其他 SQL，改变上一条语句的影响行数。
SET @base_id = IF(@fresh AND EXISTS (
    SELECT 1 FROM id_sequence WHERE singleton = 1 AND last_id = CAST(@end AS UNSIGNED)
), @first, NULL);
COMMIT;

-- 3. 同事务写入 36 行业务种子（任一失败整体回滚，不回收已预留号码）
START TRANSACTION;
SET @now = UTC_TIMESTAMP(6);

-- 偏移 0：策略单例
INSERT INTO sys_policy (id, singleton, updated_at)
SELECT @base_id, 1, @now WHERE @fresh;

-- 偏移 1：内置 ADMIN 角色
INSERT INTO sys_role (id, code, name, module_code, role_type, created_at, updated_at)
SELECT @base_id + 1, 'ADMIN', '系统管理员', 'sys', 'SYSTEM', @now, @now WHERE @fresh;

-- 偏移 2~12：11 个 CODE 权限
INSERT INTO sys_permission (id, code, name, module_code, resource_code, action_code)
SELECT @base_id + 2, 'sys.member.read', '成员管理', 'sys', 'member', 'read' WHERE @fresh
UNION ALL
SELECT @base_id + 3, 'sys.role.read', '角色管理', 'sys', 'role', 'read' WHERE @fresh
UNION ALL
SELECT @base_id + 4, 'sys.permission.read', '权限目录', 'sys', 'permission', 'read' WHERE @fresh
UNION ALL
SELECT @base_id + 5, 'sys.menu.read', '菜单管理', 'sys', 'menu', 'read' WHERE @fresh
UNION ALL
SELECT @base_id + 6, 'sys.audit.read', '操作审计', 'sys', 'audit', 'read' WHERE @fresh
UNION ALL
SELECT @base_id + 7, 'sys.member.add', '添加成员', 'sys', 'member', 'add' WHERE @fresh
UNION ALL
SELECT @base_id + 8, 'sys.member.status', '启停成员', 'sys', 'member', 'status' WHERE @fresh
UNION ALL
SELECT @base_id + 9, 'sys.member.grant', '分配角色', 'sys', 'member', 'grant' WHERE @fresh
UNION ALL
SELECT @base_id + 10, 'sys.role.write', '维护角色', 'sys', 'role', 'write' WHERE @fresh
UNION ALL
SELECT @base_id + 11, 'sys.role.grant', '配置角色权限', 'sys', 'role', 'grant' WHERE @fresh
UNION ALL
SELECT @base_id + 12, 'sys.menu.write', '维护菜单', 'sys', 'menu', 'write' WHERE @fresh;

-- 偏移 13~23：11 条 ADMIN 固定授权规则
INSERT INTO sys_role_rule (id, role_id, permission_code, scope_type, scope_target)
SELECT @base_id + 13, @base_id + 1, 'sys.member.read', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 14, @base_id + 1, 'sys.role.read', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 15, @base_id + 1, 'sys.permission.read', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 16, @base_id + 1, 'sys.menu.read', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 17, @base_id + 1, 'sys.audit.read', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 18, @base_id + 1, 'sys.member.add', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 19, @base_id + 1, 'sys.member.status', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 20, @base_id + 1, 'sys.member.grant', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 21, @base_id + 1, 'sys.role.write', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 22, @base_id + 1, 'sys.role.grant', 'ALL', '' WHERE @fresh
UNION ALL
SELECT @base_id + 23, @base_id + 1, 'sys.menu.write', 'ALL', '' WHERE @fresh;

-- 偏移 24~29：1 个目录 + 5 个页面
INSERT INTO sys_menu (id, parent_id, module_code, name, node_type, route_key, sort_no)
SELECT @base_id + 24, NULL, 'sys', '系统管理', 'DIRECTORY', NULL, 10 WHERE @fresh
UNION ALL
SELECT @base_id + 25, @base_id + 24, 'sys', '成员管理', 'PAGE', 'member', 10 WHERE @fresh
UNION ALL
SELECT @base_id + 26, @base_id + 24, 'sys', '角色管理', 'PAGE', 'role', 20 WHERE @fresh
UNION ALL
SELECT @base_id + 27, @base_id + 24, 'sys', '权限目录', 'PAGE', 'permission', 30 WHERE @fresh
UNION ALL
SELECT @base_id + 28, @base_id + 24, 'sys', '菜单管理', 'PAGE', 'menu', 40 WHERE @fresh
UNION ALL
SELECT @base_id + 29, @base_id + 24, 'sys', '操作审计', 'PAGE', 'audit', 50 WHERE @fresh;

-- 偏移 30~35：6 个专用按钮
INSERT INTO sys_menu (id, module_code, name, node_type, owner_route_key, permission_code, sort_no, visible)
SELECT @base_id + 30, 'sys', '添加成员', 'BUTTON', 'member', 'sys.member.add', 10, 0 WHERE @fresh
UNION ALL
SELECT @base_id + 31, 'sys', '启停成员', 'BUTTON', 'member', 'sys.member.status', 20, 0 WHERE @fresh
UNION ALL
SELECT @base_id + 32, 'sys', '分配角色', 'BUTTON', 'member', 'sys.member.grant', 30, 0 WHERE @fresh
UNION ALL
SELECT @base_id + 33, 'sys', '维护角色', 'BUTTON', 'role', 'sys.role.write', 40, 0 WHERE @fresh
UNION ALL
SELECT @base_id + 34, 'sys', '配置角色权限', 'BUTTON', 'role', 'sys.role.grant', 50, 0 WHERE @fresh
UNION ALL
SELECT @base_id + 35, 'sys', '维护菜单', 'BUTTON', 'menu', 'sys.menu.write', 60, 0 WHERE @fresh;

COMMIT;
