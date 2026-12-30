package com.projectai.scaffoldapp.module.system.service;

import com.projectai.scaffoldapp.common.mybatis.guard.SchemaRequirement;
import java.util.List;
import com.projectai.scaffoldapp.module.system.dal.DictionaryStore;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

@Component
public class SystemSchemaRequirement implements SchemaRequirement {
    private static final Map<String, List<List<String>>> UNIQUE = Map.of(
            "sys_dict_type", List.of(List.of("dict_code"), List.of("live_name")),
            "sys_dict_item", List.of(List.of("dict_id","item_value"), List.of("dict_id","parent_scope","live_label")),
            "sys_dict_binding", List.of(List.of("module_code","resource_code","field_code")),
            "sys_policy", List.of(List.of("singleton")),
            "sys_member", List.of(List.of("issuer", "subject")),
            "sys_role", List.of(List.of("code")),
            "sys_member_role", List.of(List.of("member_id", "role_id")),
            "sys_permission", List.of(List.of("code")),
            "sys_role_rule", List.of(List.of("role_id", "permission_code", "scope_type", "scope_target")),
            "sys_menu", List.of(List.of("route_key"), List.of("permission_code")));

    @Override public Set<String> requiredTables() { return UNIQUE.keySet(); }

    @Override public Map<String, List<List<String>>> requiredUniqueConstraints() { return UNIQUE; }

    @Override
    public void verifyInvariants(JdbcTemplate db) {
        DictionaryCatalog.verify(new DictionaryStore(db));
        Integer policyRows = db.queryForObject("SELECT COUNT(*) FROM sys_policy WHERE singleton = 1", Integer.class);
        if (policyRows == null || policyRows != 1) {
            throw new IllegalStateException("缺少策略单例");
        }

        if (db.queryForObject("""
                SELECT COUNT(*) FROM sys_role WHERE code IN ('ADMIN','DEFAULT')
                  AND role_type='SYSTEM' AND enabled=1 AND module_code='sys'
                """,Integer.class)!=2 || db.queryForObject("""
                SELECT COUNT(*) FROM sys_role_rule g JOIN sys_role r ON r.id=g.role_id
                JOIN sys_permission p ON p.code=g.permission_code AND p.lifecycle='ACTIVE'
                WHERE r.code='DEFAULT' AND g.permission_code IN ('sys.home.read','sys.profile.read')
                  AND g.scope_type='ALL' AND g.scope_target=''
                """,Integer.class)!=2) throw new IllegalStateException("内置角色或基础权限缺失");
        if (db.queryForObject("""
                SELECT COUNT(*) FROM sys_role r WHERE
                 (r.code='ADMIN' AND EXISTS (SELECT 1 FROM sys_role_rule g WHERE g.role_id=r.id))
                 OR (r.role_type='SYSTEM' AND EXISTS (SELECT 1 FROM sys_member_role b WHERE b.role_id=r.id))
                """,Integer.class)!=0) throw new IllegalStateException("禁止复制中心内置授权");
        db.queryForList("SELECT pending_enabled FROM sys_member WHERE 1=0");
    }
}
