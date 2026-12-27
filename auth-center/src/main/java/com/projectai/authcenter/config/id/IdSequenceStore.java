package com.projectai.authcenter.config.id;

import com.zaxxer.hikari.HikariDataSource;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.OptionalLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 发号池与业务池隔离。只在独立事务提交后才向调用方交付区间。 */
final class IdSequenceStore implements AutoCloseable {
    private final HikariDataSource pool = new HikariDataSource();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    IdSequenceStore(String url, String user, String password) {
        pool.setJdbcUrl(url);
        pool.setUsername(user);
        pool.setPassword(password);
        pool.setMaximumPoolSize(3);
        pool.setMinimumIdle(0);
        pool.setConnectionTimeout(600);
        pool.setValidationTimeout(300);
        pool.setInitializationFailTimeout(-1);
        pool.setConnectionInitSql("SET SESSION innodb_lock_wait_timeout=1");
        pool.addDataSourceProperty("connectTimeout", "600");
        pool.addDataSourceProperty("socketTimeout", "1500");
        jdbc = new JdbcTemplate(pool);
        tx = new TransactionTemplate(new JdbcTransactionManager(pool));
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(2);
    }

    OptionalLong reserve(int count) {
        return Objects.requireNonNull(tx.execute(status -> {
            long last = jdbc.queryForObject(
                    "SELECT last_id FROM id_sequence WHERE singleton=1 FOR UPDATE", Long.class);
            // 获锁后单独读时钟，不能使用开始等待时的语句时间。
            var now = jdbc.queryForObject("SELECT UTC_TIMESTAMP(6)", LocalDateTime.class);
            var first = IdWindow.first(last, now, count);
            if (first.isEmpty()) return first;
            long end = first.getAsLong() + count - 1;
            if (jdbc.update("UPDATE id_sequence SET last_id=? WHERE singleton=1 AND last_id=?", end, last) != 1)
                throw new IllegalStateException("发号状态更新失败");
            return first;
        }));
    }

    @Override public void close() { pool.close(); }
}
