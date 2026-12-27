package com.projectai.authcenter.config.id;

import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

final class MySqlDateTimeIdGenerator implements DateTimeIdGenerator {
    private static final Logger LOG = LoggerFactory.getLogger(MySqlDateTimeIdGenerator.class);
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(2);
    private final IdSequenceStore store;

    MySqlDateTimeIdGenerator(IdSequenceStore store) { this.store = store; }

    @Override public long[] nextIds(int count) {
        if (count < 1 || count > 10_000) throw new IllegalArgumentException("count");
        long start = System.nanoTime();
        int delay = 10;
        boolean inTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        while (true) {
            checkBudget(start);
            OptionalLong first;
            try {
                first = store.reserve(count);
            } catch (RuntimeException failure) {
                throw unavailable("发号事务失败", failure);
            }
            checkBudget(start);
            if (first.isPresent()) {
                LOG.debug("发号数量 {}，耗时 {} 微秒", count, (System.nanoTime() - start) / 1000);
                return LongStream.range(first.getAsLong(), first.getAsLong() + count).toArray();
            }
            // 业务事务可能已经持有行锁，不能在锁内跨秒等待。
            if (inTransaction) throw unavailable("事务内无可用号段", null);
            try {
                TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(delay),
                        TIMEOUT - (System.nanoTime() - start)));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw unavailable("发号等待中断", ex);
            }
            delay = Math.min(100, delay * 2);
        }
    }

    private static void checkBudget(long start) {
        if (Thread.currentThread().isInterrupted()) throw unavailable("发号中断", null);
        if (System.nanoTime() - start >= TIMEOUT) throw unavailable("发号超时", null);
    }

    private static IdGenerationException unavailable(String reason, Throwable cause) {
        LOG.error("{}，异常类型 {}", reason, cause == null ? "-" : cause.getClass().getSimpleName());
        return new IdGenerationException(reason, cause);
    }
}
