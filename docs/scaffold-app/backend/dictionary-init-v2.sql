-- 完成基础安装与 dictionary-schema.sql 后停写，在同一连接执行。遇错立即停止并回滚未提交事务。
-- 1. 检查目标及内置授权，使用 NOT NULL 约束主动中止冲突。保留用户调整的菜单名称、排序与显隐。
START TRANSACTION;
SET @last = NULL;
SELECT last_id INTO @last FROM id_sequence WHERE singleton=1 FOR UPDATE;
SET @admin = (SELECT id FROM sys_role WHERE code='ADMIN' AND enabled=1 AND role_type='SYSTEM' AND module_code='sys');
SET @dir = (SELECT parent_id FROM sys_menu WHERE route_key='member' AND node_type='PAGE');
SET @base_ok = @last IS NOT NULL AND @admin IS NOT NULL
    AND EXISTS (SELECT 1 FROM sys_policy WHERE singleton=1)
    AND EXISTS (SELECT 1 FROM sys_menu WHERE route_key='member' AND node_type='PAGE')
    AND (@dir IS NULL OR EXISTS (SELECT 1 FROM sys_menu WHERE id=@dir AND node_type='DIRECTORY'))
    AND NOT EXISTS (SELECT 1 FROM information_schema.table_constraints WHERE table_schema=DATABASE() AND constraint_type='FOREIGN KEY')
    AND (SELECT COUNT(*) FROM sys_role_rule WHERE role_id=@admin AND scope_type='ALL' AND scope_target=''
        AND permission_code IN ('sys.member.read','sys.role.read','sys.permission.read','sys.menu.read','sys.audit.read',
            'sys.member.add','sys.member.status','sys.member.grant','sys.role.write','sys.role.grant','sys.menu.write'))=11;
SET @dict_new = NOT EXISTS (SELECT 1 FROM sys_dict_type)
    AND NOT EXISTS (SELECT 1 FROM sys_dict_item)
    AND NOT EXISTS (SELECT 1 FROM sys_dict_binding)
    AND NOT EXISTS (SELECT 1 FROM sys_permission WHERE code IN ('sys.dictionary.read','sys.dictionary.write'))
    AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_key='dictionary' OR owner_route_key='dictionary'
        OR permission_code IN ('sys.dictionary.read','sys.dictionary.write'))
    AND NOT EXISTS (SELECT 1 FROM sys_role_rule WHERE permission_code IN ('sys.dictionary.read','sys.dictionary.write'))
    AND (SELECT COUNT(*) FROM sys_role_rule WHERE role_id=@admin)=11;
SET @dict_done = (SELECT COUNT(*) FROM sys_dict_type WHERE origin='SYSTEM')=5
    AND (SELECT COUNT(*) FROM sys_dict_type t JOIN (
        SELECT 0 AS pos, 'system.member_status' AS code, '成员状态' AS name
        UNION ALL
        SELECT 1, 'system.role_type', '角色类型'
        UNION ALL
        SELECT 2, 'system.sensitivity', '权限风险等级'
        UNION ALL
        SELECT 3, 'system.node_type', '菜单节点类型'
        UNION ALL
        SELECT 4, 'system.audit_outcome', '审计结果'
    ) e ON t.dict_code=e.code AND t.name=e.name
        WHERE t.origin='SYSTEM' AND t.structure_type='FLAT' AND t.enabled=1 AND t.retired_at IS NULL AND t.default_item_id IS NULL)=5
    AND (SELECT COUNT(*) FROM sys_dict_item i JOIN sys_dict_type t ON i.dict_id=t.id WHERE t.origin='SYSTEM')=13
    AND (SELECT COUNT(*) FROM (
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
    ) e JOIN (
        SELECT 0 AS pos, 'system.member_status' AS code, '成员状态' AS name
        UNION ALL
        SELECT 1, 'system.role_type', '角色类型'
        UNION ALL
        SELECT 2, 'system.sensitivity', '权限风险等级'
        UNION ALL
        SELECT 3, 'system.node_type', '菜单节点类型'
        UNION ALL
        SELECT 4, 'system.audit_outcome', '审计结果'
    ) k ON e.owner_pos=k.pos JOIN sys_dict_type t ON t.dict_code=k.code
      JOIN sys_dict_item i ON i.dict_id=t.id AND i.item_value=e.val AND i.label=e.label AND i.color=e.color
        WHERE i.parent_id IS NULL AND i.retired_at IS NULL AND i.enabled=1 AND i.sort_no=e.sort_no)=13
    AND (SELECT COUNT(*) FROM (
        SELECT 18 AS pos, 0 AS owner_pos, 'member' AS resource_code, 'enabled' AS field_code
        UNION ALL
        SELECT 19, 1, 'role', 'roleType'
        UNION ALL
        SELECT 20, 2, 'permission', 'sensitivity'
        UNION ALL
        SELECT 21, 3, 'menu', 'nodeType'
        UNION ALL
        SELECT 22, 4, 'audit', 'outcome'
    ) e JOIN (
        SELECT 0 AS pos, 'system.member_status' AS code, '成员状态' AS name
        UNION ALL
        SELECT 1, 'system.role_type', '角色类型'
        UNION ALL
        SELECT 2, 'system.sensitivity', '权限风险等级'
        UNION ALL
        SELECT 3, 'system.node_type', '菜单节点类型'
        UNION ALL
        SELECT 4, 'system.audit_outcome', '审计结果'
    ) k ON e.owner_pos=k.pos JOIN sys_dict_type t ON t.dict_code=k.code
      JOIN sys_dict_binding b ON b.dict_id=t.id AND b.module_code='sys' AND b.resource_code=e.resource_code AND b.field_code=e.field_code)=5
    AND (SELECT COUNT(*) FROM sys_permission WHERE code IN ('sys.dictionary.read','sys.dictionary.write')
        AND code=CONCAT('sys.dictionary.',action_code) AND origin='CODE' AND module_code='sys'
        AND resource_code='dictionary' AND lifecycle='ACTIVE' AND sensitivity='SENSITIVE')=2
    AND (SELECT COUNT(*) FROM sys_role_rule WHERE role_id=@admin)=13
    AND (SELECT COUNT(*) FROM sys_role_rule WHERE role_id=@admin AND scope_type='ALL' AND scope_target=''
        AND permission_code IN ('sys.dictionary.read','sys.dictionary.write'))=2
    AND EXISTS (SELECT 1 FROM sys_menu WHERE route_key='dictionary' AND node_type='PAGE' AND module_code='sys')
    AND EXISTS (SELECT 1 FROM sys_menu WHERE owner_route_key='dictionary' AND permission_code='sys.dictionary.write' AND module_code='sys');

-- 2. 独立提交 29 个号码，回拨或当秒不足时中止。完整重跑不取号。
SET @second_base = CAST(DATE_FORMAT(UTC_TIMESTAMP(6),'%Y%m%d%H%i%s') AS UNSIGNED)*10000;
SET @first = IF(@last<@second_base,@second_base,IF(@last+29<=@second_base+9999,@last+1,NULL));
SET @end = @first + 28;
UPDATE id_sequence SET last_id=@end WHERE singleton=1 AND last_id=@last AND @dict_new AND @base_ok;
-- 在释放行锁前核对末号，避免客户端插入其他语句后误判为无需安装。
SET @install = @base_ok AND @dict_new AND EXISTS (
    SELECT 1 FROM id_sequence WHERE singleton=1 AND last_id=CAST(@end AS UNSIGNED)
);
-- 仅允许成功预留或完整重跑。基础安装缺失、字典冲突或预留失败时中止。
INSERT INTO sys_policy (id,singleton,updated_at)
SELECT NULL,1,UTC_TIMESTAMP(6) WHERE NOT (@install OR (@base_ok AND @dict_done));
COMMIT;

-- 3. 字典、授权、菜单一起提交。偏移 0–4 定义，5–17 选项，18–22 绑定。
START TRANSACTION;
SET @now = UTC_TIMESTAMP(6);
INSERT INTO sys_dict_type (id,dict_code,name,origin,structure_type,created_at,updated_at)
SELECT @first+pos,code,name,'SYSTEM','FLAT',@now,@now FROM (
        SELECT 0 AS pos, 'system.member_status' AS code, '成员状态' AS name
        UNION ALL
        SELECT 1, 'system.role_type', '角色类型'
        UNION ALL
        SELECT 2, 'system.sensitivity', '权限风险等级'
        UNION ALL
        SELECT 3, 'system.node_type', '菜单节点类型'
        UNION ALL
        SELECT 4, 'system.audit_outcome', '审计结果'
) seed WHERE @install;

INSERT INTO sys_dict_item (id,dict_id,item_value,label,color,sort_no,created_at,updated_at)
SELECT @first+pos,@first+owner_pos,val,label,color,sort_no,@now,@now FROM (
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
) seed WHERE @install;

INSERT INTO sys_dict_binding (id,dict_id,module_code,resource_code,field_code,created_at)
SELECT @first+pos,@first+owner_pos,'sys',resource_code,field_code,@now FROM (
        SELECT 18 AS pos, 0 AS owner_pos, 'member' AS resource_code, 'enabled' AS field_code
        UNION ALL
        SELECT 19, 1, 'role', 'roleType'
        UNION ALL
        SELECT 20, 2, 'permission', 'sensitivity'
        UNION ALL
        SELECT 21, 3, 'menu', 'nodeType'
        UNION ALL
        SELECT 22, 4, 'audit', 'outcome'
) seed WHERE @install;

INSERT INTO sys_permission (id,code,name,module_code,resource_code,action_code)
SELECT @first+23,'sys.dictionary.read','数据字典','sys','dictionary','read' WHERE @install
UNION ALL SELECT @first+24,'sys.dictionary.write','维护字典','sys','dictionary','write' WHERE @install;
INSERT INTO sys_role_rule (id,role_id,permission_code,scope_type,scope_target)
SELECT @first+25,@admin,'sys.dictionary.read','ALL','' WHERE @install
UNION ALL SELECT @first+26,@admin,'sys.dictionary.write','ALL','' WHERE @install;
INSERT INTO sys_menu (id,parent_id,module_code,name,node_type,route_key,sort_no,icon)
SELECT @first+27,@dir,'sys','数据字典','PAGE','dictionary',60,'dictionary' WHERE @install;
INSERT INTO sys_menu (id,module_code,name,node_type,owner_route_key,permission_code,sort_no,visible)
SELECT @first+28,'sys','维护字典','BUTTON','dictionary','sys.dictionary.write',70,0 WHERE @install;
UPDATE sys_policy SET policy_version=policy_version+1,menu_version=menu_version+1,updated_at=@now WHERE singleton=1 AND @install;
COMMIT;
