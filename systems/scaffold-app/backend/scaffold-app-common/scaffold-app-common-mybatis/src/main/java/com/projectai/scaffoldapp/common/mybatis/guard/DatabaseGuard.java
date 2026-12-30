package com.projectai.scaffoldapp.common.mybatis.guard;

import java.util.List;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DatabaseGuard implements InitializingBean {
    private final JdbcTemplate db;
    private final List<SchemaRequirement> requirements;

    public DatabaseGuard(JdbcTemplate db, List<SchemaRequirement> requirements) {
        this.db = db;
        this.requirements = List.copyOf(requirements);
    }

    @Override
    public void afterPropertiesSet() {
        verify();
    }

    public void verify() {
        Integer fkCount = db.queryForObject(
                "SELECT COUNT(*) FROM information_schema.table_constraints WHERE table_schema = DATABASE() AND constraint_type = 'FOREIGN KEY'",
                Integer.class);
        if (fkCount == null || fkCount != 0) {
            throw new IllegalStateException("检测到物理外键，拒绝启动");
        }
        var tables = db.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class);
        requireTable(tables, "id_sequence");
        requireUnique("id_sequence", List.of("singleton"));
        var seqRows = db.queryForList("SELECT id, last_id FROM id_sequence WHERE singleton = 1");
        if (seqRows.size() != 1) {
            throw new IllegalStateException("缺少发号状态单例");
        }
        long seqId = ((Number) seqRows.getFirst().get("id")).longValue();
        long lastId = ((Number) seqRows.getFirst().get("last_id")).longValue();
        if (lastId < seqId || lastId < 100_000_000_000_000_000L || lastId > 999_999_999_999_999_999L) {
            throw new IllegalStateException("发号状态异常");
        }

        for (var requirement : requirements) {
            for (var table : requirement.requiredTables()) {
                requireTable(tables, table);
            }
            requirement.requiredUniqueConstraints().forEach((table, constraints) ->
                    constraints.forEach(columns -> requireUnique(table, columns)));
            requirement.verifyInvariants(db);
        }
    }

    private void requireTable(List<String> tables, String table) {
        if (!tables.contains(table)) {
            throw new IllegalStateException("缺失必要表 " + table + "，拒绝启动");
        }
        var pkCols = db.queryForList("""
                SELECT column_name FROM information_schema.key_column_usage
                WHERE table_schema = DATABASE() AND table_name = ? AND constraint_name = 'PRIMARY'
                ORDER BY ordinal_position
                """, String.class, table);
        if (!List.of("id").equals(pkCols)) {
            throw new IllegalStateException("表 " + table + " 必须具备单列主键 id");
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
