package com.projectai.authcenter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "AC_TEST_MYSQL_URL", matches = "jdbc:mysql://.+")
class MigrationTest {
    @Test
    void installEmptyDatabaseAndEnforceConstraints() throws Exception {
        var source = IsolatedDatabase.install("AC_TEST_MYSQL_URL");
        var jdbc = new JdbcTemplate(source);
        var guard = new com.projectai.authcenter.config.DatabaseGuard(jdbc);
        guard.afterPropertiesSet();
        long first = jdbc.queryForObject("SELECT last_id FROM id_sequence", Long.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_user WHERE login_normalized='admin' AND status='ACTIVE' AND is_admin=1", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_client_binding WHERE client_purpose='CENTER_SPA' AND status='ENABLED'", Integer.class)).isOne();
        // 全新安装脚本在非空库写入前拒绝。
        assertThatThrownBy(() -> IsolatedDatabase.runInit(source)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT last_id FROM id_sequence", Long.class)).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_user", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(SECOND,UTC_TIMESTAMP(),NOW())", Integer.class)).isZero();

        var userSql = """
                INSERT INTO ac_user(id,user_id,login_normalized,status,created_at,updated_at)
                VALUES (?,?,?,'ACTIVE','2026-01-01 00:00:00.123456',UTC_TIMESTAMP(6))
                """;
        long user = 202612270905030042L;
        jdbc.update(userSql, user, Long.toString(user), "sample");
        assertThat(jdbc.queryForObject("SELECT MICROSECOND(created_at) FROM ac_user WHERE user_id=?",
                Integer.class, Long.toString(user))).isEqualTo(123456);
        assertThatThrownBy(() -> jdbc.update(userSql, user + 1, Long.toString(user), "another"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics WHERE table_schema=DATABASE()
                AND table_name='ac_user_system_access' AND index_name='ix_access_directory' ORDER BY seq_in_index
                """, String.class)).containsExactly("system_id", "granted", "user_id");
        // 人工注入一条孤儿，仅验证隔离库的只读巡检能够发现异常。
        jdbc.update("""
                INSERT INTO ac_user_profile(id,user_id,display_name,created_at,updated_at)
                VALUES (?,?, 'orphan', UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """, user + 4, Long.toString(user + 5));
        var report = java.nio.file.Files.readString(java.nio.file.Path.of("../docs/auth-center/backend/check-references.sql"));
        var rows = jdbc.queryForList(report);
        assertThat(rows).hasSize(17);
        assertThat(rows.stream().mapToLong(row -> ((Number) row.get("missing_count")).longValue()).sum()).isOne();

        // 停用全部管理员导致启动校验失败
        jdbc.update("UPDATE ac_user SET status='DISABLED' WHERE is_admin=1");
        assertThatThrownBy(guard::afterPropertiesSet).hasMessageContaining("管理员");
        jdbc.update("UPDATE ac_user SET status='ACTIVE' WHERE is_admin=1");
        guard.afterPropertiesSet();

        jdbc.execute("ALTER TABLE ac_user DROP INDEX login_normalized");
        assertThatThrownBy(guard::afterPropertiesSet).hasMessageContaining("唯一约束");
    }
}
