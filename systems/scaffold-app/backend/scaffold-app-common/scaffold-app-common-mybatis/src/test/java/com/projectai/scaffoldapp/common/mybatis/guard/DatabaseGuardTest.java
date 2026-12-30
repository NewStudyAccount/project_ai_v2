package com.projectai.scaffoldapp.common.mybatis.guard;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseGuardTest {
    @Test void verifiesModuleTablesIndexesAndInvariantsBeforeStartup() {
        var db = mock(JdbcTemplate.class);
        var requirement = mock(SchemaRequirement.class);
        when(requirement.requiredTables()).thenReturn(Set.of("example"));
        when(requirement.requiredUniqueConstraints()).thenReturn(Map.of("example", List.of(List.of("a", "b"))));
        var guard = new DatabaseGuard(db, List.of(requirement));
        when(db.queryForObject(contains("FOREIGN KEY"), eq(Integer.class))).thenReturn(1, 0);
        assertThatThrownBy(guard::afterPropertiesSet).hasMessageContaining("物理外键");
        when(db.queryForList(contains("information_schema.tables"), eq(String.class)))
                .thenReturn(List.of("id_sequence")).thenReturn(List.of("id_sequence", "example"));
        when(db.queryForList(contains("key_column_usage"), eq(String.class), anyString())).thenReturn(List.of("id"));
        when(db.queryForList(contains("SELECT index_name"), eq(String.class), anyString())).thenReturn(List.of("uk"));
        when(db.queryForList(contains("seq_in_index"), eq(String.class), eq("id_sequence"), eq("uk")))
                .thenReturn(List.of("singleton"));
        when(db.queryForList(contains("FROM id_sequence"))).thenReturn(List.of(Map.of(
                "id", 202612270905030042L, "last_id", 202612270905030043L)));
        assertThatThrownBy(guard::verify).hasMessageContaining("缺失必要表 example");
        when(db.queryForList(contains("key_column_usage"), eq(String.class), eq("example")))
                .thenReturn(List.of("id", "extra")).thenReturn(List.of("id"));
        assertThatThrownBy(guard::verify).hasMessageContaining("单列主键");
        when(db.queryForList(contains("seq_in_index"), eq(String.class), eq("example"), eq("uk")))
                .thenReturn(List.of("b", "a")).thenReturn(List.of("a", "b"));
        assertThatThrownBy(guard::verify).hasMessageContaining("缺少必要唯一约束");
        verify(requirement, never()).verifyInvariants(db);
        guard.afterPropertiesSet();
        verify(requirement).verifyInvariants(db);
    }
}
