package com.projectai.authcenter;

import java.time.Instant;
import java.util.UUID;

import com.projectai.authcenter.modules.audit.AuditEvent;
import com.projectai.authcenter.modules.audit.AuditTrail;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "AC_TEST_AUDIT_URL", matches = "jdbc:mysql://.+")
@SpringBootTest(properties = {
        "AUTH_ENVIRONMENT=test", "AUTH_ISSUER=https://auth.example.test",
        "spring.datasource.url=${AC_TEST_AUDIT_URL}", "spring.datasource.username=${AC_TEST_MYSQL_USER}",
        "spring.datasource.password=${AC_TEST_MYSQL_PASSWORD:}", "AUTH_REDIS_HOST=redis.example.test",
        "AUTH_REDIS_PORT=6379", "spring.flyway.enabled=false", "spring.sql.init.mode=never"
})
class AuditTransactionTest {
    @Test
    void auditFollowsWriteButRejectionsSurviveRollback(@Autowired AuditTrail trail,
            @Autowired TransactionTemplate tx, @Autowired JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).matches("ac_it_[a-z0-9_]+");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
                """, Integer.class)).isZero();
        Flyway.configure().dataSource(jdbc.getDataSource()).cleanDisabled(true).load().migrate();

        AuditEvent success = event(AuditEvent.Result.SUCCESS);
        assertThatThrownBy(() -> trail.recordSuccess(success)).isInstanceOf(IllegalTransactionStateException.class);
        tx.executeWithoutResult(status -> trail.recordSuccess(success));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO ac_user(user_id,login_normalized,pending_purpose,created_at,updated_at)
                    VALUES ('sample', 'sample', 'ACTIVATE', NOW(6), NOW(6))
                    """);
            trail.recordSuccess(success);
        })).isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_user", Integer.class)).isZero();
        AuditEvent denied = event(AuditEvent.Result.DENIED);
        tx.executeWithoutResult(status -> {
            trail.recordFailure(denied);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT result FROM ac_audit_event WHERE trace_id=?",
                String.class, denied.traceId())).isEqualTo("DENIED");
        assertThatThrownBy(() -> new AuditEvent(UUID.randomUUID().toString(), Instant.now(),
                AuditEvent.Actor.CLIENT, null, "unmasked", AuditEvent.Action.LOGIN, AuditEvent.Target.USER,
                null, AuditEvent.Result.FAILURE, denied.traceId())).isInstanceOf(IllegalArgumentException.class);
    }

    private AuditEvent event(AuditEvent.Result result) {
        return new AuditEvent(UUID.randomUUID().toString(), Instant.now(), AuditEvent.Actor.SYSTEM,
                null, null, AuditEvent.Action.USER_CREATE, AuditEvent.Target.USER, "sample", result,
                UUID.randomUUID().toString());
    }
}
