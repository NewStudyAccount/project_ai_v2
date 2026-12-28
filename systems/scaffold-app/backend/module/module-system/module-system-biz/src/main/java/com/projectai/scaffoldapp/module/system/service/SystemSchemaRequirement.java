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

        Integer adminRows = db.queryForObject(
                "SELECT COUNT(*) FROM sys_role WHERE code = 'ADMIN' AND role_type = 'SYSTEM' AND enabled = 1 AND module_code = 'sys'",
                Integer.class);
        if (adminRows == null || adminRows != 1) {
            throw new IllegalStateException("内置 ADMIN 角色定义异常");
        }
    }
}
