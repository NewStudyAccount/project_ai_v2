package com.projectai.scaffoldapp.platform.persistence.id;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.OptionalLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public final class IdSequenceStore implements AutoCloseable {
    private final HikariDataSource pool;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public IdSequenceStore(String url, String username, String password) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("scaffold-id-sequence");
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password == null ? "" : password);
        config.setMaximumPoolSize(3);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(600);
        config.setConnectionInitSql("SET SESSION innodb_lock_wait_timeout = 1");
        config.addDataSourceProperty("socketTimeout", "2000");
        this.pool = new HikariDataSource(config);
        this.jdbc = new JdbcTemplate(this.pool);
        this.jdbc.setQueryTimeout(2);
        this.tx = new TransactionTemplate(new JdbcTransactionManager(this.pool));
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.tx.setTimeout(2);
    }

    OptionalLong tryReserve(int count) {
        return Objects.requireNonNull(tx.execute(status -> {
            long last = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT last_id FROM id_sequence WHERE singleton = 1 FOR UPDATE",
                    Long.class));
            LocalDateTime now = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT UTC_TIMESTAMP(6)",
                    LocalDateTime.class));
            OptionalLong first = IdWindow.first(last, now, count);
            if (first.isEmpty()) {
                return OptionalLong.empty();
            }
            long end = first.getAsLong() + count - 1L;
            int changed = jdbc.update(
                    "UPDATE id_sequence SET last_id = ? WHERE singleton = 1 AND last_id = ?",
                    end, last);
            if (changed != 1) {
                throw new IllegalStateException("Invalid sequence update");
            }
            return first;
        }));
    }

    @Override
    public void close() {
        pool.close();
    }
}
