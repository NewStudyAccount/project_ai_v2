package com.projectai.authcenter;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.projectai.authcenter.modules.audit.AuditEvent;
import com.projectai.authcenter.modules.audit.AuditTrail;
import com.projectai.authcenter.modules.audit.EmergencyRevocation;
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
        "auth-center.environment=test", "auth-center.issuer=http://auth.example.test",
        "AUTH_JWKS_FILE=", "AUTH_SIGNING_KID=", "AUTH_PASSWORD_BLOCKLIST=",
        "spring.datasource.url=${AC_TEST_AUDIT_URL}", "spring.datasource.username=${AC_TEST_MYSQL_USER}",
        "spring.datasource.password=${AC_TEST_MYSQL_PASSWORD:}", "spring.data.redis.host=redis.example.test",
        "spring.data.redis.port=6379", "spring.sql.init.mode=never"
})
class AuditTransactionTest {
    @Autowired com.projectai.authcenter.config.id.DateTimeIdGenerator generator;
    @org.springframework.test.context.DynamicPropertySource
    static void install(org.springframework.test.context.DynamicPropertyRegistry properties) {
        IsolatedDatabase.install("AC_TEST_AUDIT_URL");
    }

    @Test
    void auditFollowsWriteButRejectionsSurviveRollback(@Autowired AuditTrail trail,
            @Autowired TransactionTemplate tx, @Autowired JdbcTemplate jdbc,
            @Autowired EmergencyRevocation revocations) {
        int initialUsers = jdbc.queryForObject("SELECT COUNT(*) FROM ac_user", Integer.class);
        AuditEvent success = event(AuditEvent.Result.SUCCESS);
        assertThatThrownBy(() -> trail.recordSuccess(success)).isInstanceOf(IllegalTransactionStateException.class);
        tx.executeWithoutResult(status -> trail.recordSuccess(success));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            long user = generator.nextId();
            jdbc.update("""
                    INSERT INTO ac_user(id,user_id,login_normalized,status,created_at,updated_at)
                    VALUES (?, ?, 'sample', 'ACTIVE', NOW(6), NOW(6))
                    """, user, Long.toString(user));
            trail.recordSuccess(success);
        })).isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_user", Integer.class)).isEqualTo(initialUsers);
        AuditEvent denied = event(AuditEvent.Result.DENIED);
        tx.executeWithoutResult(status -> {
            trail.recordFailure(denied);
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT result FROM ac_audit_event WHERE trace_id=?",
                String.class, denied.traceId())).isEqualTo("DENIED");
        assertThatThrownBy(() -> new AuditEvent(generator.nextIdStr(), Instant.now(),
                AuditEvent.Actor.CLIENT, null, "unmasked", AuditEvent.Action.LOGIN, AuditEvent.Target.USER,
                null, AuditEvent.Result.FAILURE, denied.traceId())).isInstanceOf(IllegalArgumentException.class);

        jdbc.execute("CREATE TABLE test_revocation(id INT PRIMARY KEY, active BOOLEAN)");
        jdbc.update("INSERT INTO test_revocation VALUES (1, TRUE)");
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        String trace = UUID.randomUUID().toString();
        jdbc.execute("RENAME TABLE ac_audit_event TO offline_events");
        try {
            revocations.execute(() -> {
                attempts.incrementAndGet();
                assertThat(jdbc.update("UPDATE test_revocation SET active=FALSE WHERE id=1 AND active")).isOne();
                return new AuditEvent(generator.nextIdStr(), Instant.now(), AuditEvent.Actor.SYSTEM,
                        null, null, AuditEvent.Action.REFRESH_REUSE, AuditEvent.Target.AUTHORIZATION, "sample",
                        AuditEvent.Result.SUCCESS, trace);
            });
            assertThat(attempts).hasValue(2);
            assertThat(jdbc.queryForObject("SELECT active FROM test_revocation", Boolean.class)).isFalse();
            revocations.retry();
            assertThat(jdbc.queryForObject("SELECT trace_id FROM ac_audit_retry", String.class)).isEqualTo(trace);
        } finally {
            jdbc.execute("RENAME TABLE offline_events TO ac_audit_event");
        }
        revocations.retry();
        revocations.retry();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_audit_retry", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ac_audit_event WHERE trace_id=?", Integer.class,
                trace)).isOne();
    }

    private AuditEvent event(AuditEvent.Result result) {
        return new AuditEvent(generator.nextIdStr(), Instant.now(), AuditEvent.Actor.SYSTEM,
                null, null, AuditEvent.Action.USER_CREATE, AuditEvent.Target.USER, "sample", result,
                UUID.randomUUID().toString(), Map.of("initialStatus", "ACTIVE"));
    }
}
