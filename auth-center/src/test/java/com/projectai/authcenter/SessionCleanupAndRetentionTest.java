package com.projectai.authcenter;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.projectai.authcenter.application.Retention;
import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.modules.audit.AuditSearch;
import com.projectai.authcenter.modules.protocol.Authorizations;
import com.projectai.authcenter.modules.session.Sessions;
import com.projectai.authcenter.modules.user.Accounts;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionCleanupAndRetentionTest {
    private static final CenterProperties PROPS = new CenterProperties(
            "test", URI.create("https://auth.example.test"), Duration.ofHours(8), Duration.ofMinutes(5));

    @Test
    @SuppressWarnings("unchecked")
    void sessionCleanupBackoffAlertAndConvergence() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        RedisSessionRepository repo = mock(RedisSessionRepository.class);
        when(redis.opsForValue()).thenReturn(values);

        Sessions sessions = new Sessions(db, redis, repo, PROPS, mock(com.projectai.authcenter.config.id.DateTimeIdGenerator.class),
                mock(com.projectai.authcenter.modules.user.Accounts.class));
        byte[] fp = Fingerprints.digest("cookie-1");
        Instant future = Instant.now().plusSeconds(3600);

        Logger logger = (Logger) LoggerFactory.getLogger(Sessions.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            // 验证 0..7 次连续失败时的指数退避（10s..600s 上限）与第 5 次触发告警
            int[] expectedDelays = {10, 20, 40, 80, 160, 320, 600, 600};
            when(values.get("test:auth-center:session:index:s-1"))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            for (int attempt = 0; attempt < expectedDelays.length; attempt++) {
                int current = attempt;
                when(db.query(contains("FROM ac_session_cleanup"), any(RowMapper.class))).thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(1);
                    var rs = mock(java.sql.ResultSet.class);
                    when(rs.getString(1)).thenReturn("s-1");
                    when(rs.getInt(2)).thenReturn(current);
                    when(rs.getTimestamp(3)).thenReturn(java.sql.Timestamp.from(future));
                    when(rs.getBytes(4)).thenReturn(fp);
                    return List.of(mapper.mapRow(rs, 0));
                });
                sessions.clean();
                verify(db).update(contains("SET attempts=attempts+1"),
                        eq(expectedDelays[attempt]), eq("s-1"), eq(attempt));
                long alerts = appender.list.stream()
                        .filter(e -> e.getLevel() == Level.ERROR && e.getFormattedMessage().contains("会话清理连续失败"))
                        .count();
                assertThat(alerts).isEqualTo(attempt < 4 ? 0 : attempt - 3);
            }
        } finally {
            logger.detachAppender(appender);
        }

        // Redis 恢复后正常删除会话和索引并移除待办任务
        doReturn("cookie-1").when(values).get("test:auth-center:session:index:s-1");
        when(db.query(contains("FROM ac_session_cleanup"), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            var rs = mock(java.sql.ResultSet.class);
            when(rs.getString(1)).thenReturn("s-1");
            when(rs.getInt(2)).thenReturn(5);
            when(rs.getTimestamp(3)).thenReturn(java.sql.Timestamp.from(future));
            when(rs.getBytes(4)).thenReturn(fp);
            return List.of(mapper.mapRow(rs, 0));
        });
        sessions.clean();
        verify(repo).deleteById("cookie-1");
        verify(redis).delete("test:auth-center:session:index:s-1");
        verify(db).update(contains("DELETE FROM ac_session_cleanup"), eq("s-1"));

        // 超过绝对期限时跳过 Redis 直接删除待办收敛
        Instant past = Instant.now().minusSeconds(60);
        when(db.query(contains("FROM ac_session_cleanup"), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            var rs = mock(java.sql.ResultSet.class);
            when(rs.getString(1)).thenReturn("s-expired");
            when(rs.getInt(2)).thenReturn(3);
            when(rs.getTimestamp(3)).thenReturn(java.sql.Timestamp.from(past));
            when(rs.getBytes(4)).thenReturn(fp);
            return List.of(mapper.mapRow(rs, 0));
        });
        sessions.clean();
        verify(redis, never()).delete("test:auth-center:session:index:s-expired");
        verify(db).update(contains("DELETE FROM ac_session_cleanup"), eq("s-expired"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void retentionResumesAfterInterruptionAndConverges() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any(TransactionCallback.class))).thenAnswer(inv -> {
            TransactionCallback<Object> callback = inv.getArgument(0);
            TransactionStatus status = new SimpleTransactionStatus();
            return callback.doInTransaction(status);
        });
        Authorizations grants = mock(Authorizations.class);
        Sessions sessions = mock(Sessions.class);
        AuditSearch audit = mock(AuditSearch.class);

        AtomicInteger remaining = new AtomicInteger(1200);
        AtomicInteger calls = new AtomicInteger();
        when(grants.purge()).thenReturn(0);
        when(sessions.purge()).thenReturn(0);
        when(audit.purge()).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("simulated crash");
            int take = Math.min(500, remaining.get());
            remaining.addAndGet(-take);
            return take;
        });

        Retention retention = new Retention(tx, grants, sessions, audit);
        assertThatThrownBy(retention::daily).isInstanceOf(IllegalStateException.class);
        // 第一批已提交（删了 500 条），第二批模拟崩溃中断，剩余 700 条
        assertThat(remaining.get()).isEqualTo(700);

        // 重启后继续清理：500 -> 200 -> 0 收敛
        retention.daily();
        assertThat(remaining.get()).isZero();
        verify(tx, times(5)).execute(any(TransactionCallback.class));
        ArgumentCaptor<TransactionCallback<Integer>> captor = ArgumentCaptor.forClass(TransactionCallback.class);
        verify(tx, times(5)).execute(captor.capture());
    }
}
