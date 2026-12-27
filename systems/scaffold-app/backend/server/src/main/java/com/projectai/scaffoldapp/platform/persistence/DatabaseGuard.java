package com.projectai.scaffoldapp.platform.persistence;

import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DatabaseGuard implements InitializingBean {
    private static final Set<String> REQUIRED_TABLES = Set.of(
            "id_sequence", "sys_policy", "sys_member", "sys_role",
            "sys_member_role", "sys_permission", "sys_role_rule", "sys_menu", "sys_audit");

    private final JdbcTemplate db;

    public DatabaseGuard(JdbcTemplate db) {
        this.db = db;
    }

    @Override
    public void afterPropertiesSet() {
        verify();
    }

    public void verify() {
        var tables = db.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class);
        if (!tables.containsAll(REQUIRED_TABLES)) {
            throw new IllegalStateException("缺失必要表结构，拒绝启动");
        }
        Integer fkCount = db.queryForObject(
                "SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema = DATABASE() AND constraint_type = 'FOREIGN KEY'",
                Integer.class);
        if (fkCount == null || fkCount != 0) {
            throw new IllegalStateException("检测到物理外键，拒绝启动");
        }
        for (String table : REQUIRED_TABLES) {
            var pkCols = db.queryForList("""
                    SELECT column_name FROM information_schema.key_column_usage
                    WHERE table_schema = DATABASE() AND table_name = ? AND constraint_name = 'PRIMARY'
                    ORDER BY ordinal_position
                    """, String.class, table);
            if (!List.of("id").equals(pkCols)) {
                throw new IllegalStateException("表 " + table + " 必须具备单列主键 id");
            }
        }
        requireUnique("id_sequence", List.of("singleton"));
        requireUnique("sys_policy", List.of("singleton"));
        requireUnique("sys_member", List.of("issuer", "subject"));
        requireUnique("sys_role", List.of("code"));
        requireUnique("sys_member_role", List.of("member_id", "role_id"));
        requireUnique("sys_permission", List.of("code"));
        requireUnique("sys_role_rule", List.of("role_id", "permission_code", "scope_type", "scope_target"));
        requireUnique("sys_menu", List.of("route_key"));
        requireUnique("sys_menu", List.of("permission_code"));

        var seqRows = db.queryForList("SELECT id, last_id FROM id_sequence WHERE singleton = 1");
        if (seqRows.size() != 1) {
            throw new IllegalStateException("缺少发号状态单例");
        }
        long seqId = ((Number) seqRows.getFirst().get("id")).longValue();
        long lastId = ((Number) seqRows.getFirst().get("last_id")).longValue();
        if (lastId < seqId || lastId < 100_000_000_000_000_000L || lastId > 999_999_999_999_999_999L) {
            throw new IllegalStateException("发号状态异常");
        }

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

    private void requireUnique(String table, List<String> expectedColumns) {
        var indexes = db.queryForList("""
                SELECT index_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = ? AND non_unique = 0 AND index_name <> 'PRIMARY'
                GROUP BY index_name
                """, String.class, table);
        for (String index : indexes) {
            var cols = db.queryForList("""
                    SELECT column_name FROM information_schema.statistics
                    WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?
                    ORDER BY seq_in_index
                    """, String.class, table, index);
            if (expectedColumns.equals(cols)) {
                return;
            }
        }
        throw new IllegalStateException("表 " + table + " 缺少必要唯一约束 " + expectedColumns);
    }
}
