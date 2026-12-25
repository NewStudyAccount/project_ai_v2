package com.projectai.authcenter;

import com.projectai.authcenter.modules.client.SpaOrigins;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "AC_TEST_MYSQL_URL", matches = "jdbc:mysql://.+")
class MigrationTest {
    @Test
    void migrateEmptyDatabaseAndEnforceConstraints() {
        var source = new DriverManagerDataSource(System.getenv("AC_TEST_MYSQL_URL"),
                System.getenv("AC_TEST_MYSQL_USER"), System.getenv("AC_TEST_MYSQL_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).matches("ac_it_[a-z0-9_]+");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
                """, Integer.class)).isZero();
        var flyway = Flyway.configure().dataSource(source).cleanDisabled(true).load();
        assertThat(flyway.migrate().migrationsExecuted).isPositive();
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(SECOND, UTC_TIMESTAMP(), NOW())",
                Integer.class)).isZero();
        jdbc.update("""
                INSERT INTO ac_user(user_id, login_normalized, pending_purpose, created_at, updated_at)
                VALUES ('u', 'sample', 'ACTIVATE', '2026-01-01 00:00:00.123456', NOW(6))
                """);
        assertThat(jdbc.queryForObject("SELECT MICROSECOND(created_at) FROM ac_user", Integer.class))
                .isEqualTo(123456);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO ac_user_profile(user_id, display_name, created_at, updated_at)
                VALUES ('missing', 'test', NOW(6), NOW(6))
                """)).isInstanceOf(DataIntegrityViolationException.class);
        String issue = """
                INSERT INTO ac_activation_code(activation_id, user_id, purpose, code_fingerprint, expires_at, created_at)
                VALUES (?, 'u', 'ACTIVATE', ?, NOW(6) + INTERVAL 15 MINUTE, NOW(6))
                """;
        jdbc.update(issue, "a", new byte[] {1});
        assertThatThrownBy(() -> jdbc.update(issue, "b", new byte[] {2}))
                .isInstanceOf(DuplicateKeyException.class);
        jdbc.update("UPDATE ac_activation_code SET state='INVALIDATED', invalidated_at=NOW(6) WHERE activation_id='a'");
        jdbc.update(issue, "b", new byte[] {2});

        jdbc.update("""
                INSERT INTO ac_system(system_id, system_key, name, entry_url, created_at, updated_at)
                VALUES ('s', 'sample', 'Sample', 'https://app.example.test', NOW(6), NOW(6))
                """);
        for (String id : new String[] {"first", "second"}) {
            jdbc.update("""
                    INSERT INTO oauth2_registered_client(id, client_id, client_name, client_id_issued_at,
                        client_authentication_methods, authorization_grant_types, scopes, client_settings, token_settings)
                    VALUES (?, ?, ?, NOW(6), 'none', 'authorization_code', 'openid', '{}', '{}')
                    """, id, id, id);
        }
        String bind = """
                INSERT INTO ac_client_binding(registered_client_id, system_id, client_purpose, created_at, updated_at)
                VALUES (?, 's', 'SYSTEM_SPA', NOW(6), NOW(6))
                """;
        jdbc.update(bind, "first");
        assertThatThrownBy(() -> jdbc.update(bind, "second")).isInstanceOf(DuplicateKeyException.class);
        var origins = new SpaOrigins(JdbcClient.create(source));
        jdbc.update("UPDATE oauth2_registered_client SET redirect_uris=? WHERE id='first'",
                "https://app.example.test/cb,https://second.example.test:9443/callback");
        assertThat(origins.isRegistered("https://app.example.test")).isFalse();
        jdbc.update("UPDATE ac_client_binding SET status='ENABLED' WHERE registered_client_id='first'");
        assertThat(origins.isRegistered("https://app.example.test")).isTrue();
        assertThat(origins.isRegistered("https://second.example.test:9443")).isTrue();
        assertThat(origins.isRegistered("https://second.example.test")).isFalse();
        assertThat(origins.isRegistered("https://app.example.test.invalid")).isFalse();
        assertThat(origins.isRegistered("https://app.example.test/cb")).isFalse();
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema=DATABASE() AND table_name='ac_user_system_access'
                AND index_name='ix_access_directory' ORDER BY seq_in_index
                """, String.class)).containsExactly("system_id", "granted", "user_id");
    }
}
