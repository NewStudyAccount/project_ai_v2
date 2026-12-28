package com.projectai.scaffoldapp.common.mybatis.id;

import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import com.projectai.scaffoldapp.common.core.id.DateTimeIdGenerator;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MySqlDateTimeIdGenerator implements DateTimeIdGenerator {
    private static final Logger log = LoggerFactory.getLogger(MySqlDateTimeIdGenerator.class);
    static final long DEFAULT_BUDGET_NANOS = Duration.ofSeconds(2).toNanos();
    private static final long INITIAL_BACKOFF_MILLIS = 10L;
    private static final long MAX_BACKOFF_MILLIS = 100L;

    private final IntFunction<OptionalLong> reserver;
    private final long budgetNanos;
    private final LongSupplier clock;
    private final LongConsumer sleeper;
    private final BooleanSupplier holdsBusinessLock;

    private final AtomicLong requestedTotal = new AtomicLong();
    private final AtomicLong allocatedTotal = new AtomicLong();
    private final AtomicLong retryTotal = new AtomicLong();
    private final AtomicLong failureTotal = new AtomicLong();

    public MySqlDateTimeIdGenerator(IdSequenceStore store) {
        this(store::tryReserve, DEFAULT_BUDGET_NANOS, System::nanoTime, MySqlDateTimeIdGenerator::sleepMillis,
                TransactionSynchronizationManager::isActualTransactionActive);
    }

    MySqlDateTimeIdGenerator(IntFunction<OptionalLong> reserver, long budgetNanos, LongSupplier clock,
                             LongConsumer sleeper, BooleanSupplier holdsBusinessLock) {
        this.reserver = reserver;
        this.budgetNanos = budgetNanos;
        this.clock = clock;
        this.sleeper = sleeper;
        this.holdsBusinessLock = holdsBusinessLock;
    }

    @Override
    public long[] nextIds(int count) {
        if (count < 1 || count > 10_000) {
            throw new IllegalArgumentException("count");
        }
        requestedTotal.addAndGet(count);
        long start = clock.getAsLong();
        long deadline = start + budgetNanos;
        long backoff = INITIAL_BACKOFF_MILLIS;

        while (true) {
            OptionalLong first;
            try {
                first = reserver.apply(count);
            } catch (RuntimeException ex) {
                failureTotal.incrementAndGet();
                log.error("主键发号失败，count={}，异常类型={}", count, ex.getClass().getSimpleName());
                throw new IdGenerationException("主键发号依赖不可用", ex);
            }
            if (first.isPresent()) {
                long head = first.getAsLong();
                long[] ids = new long[count];
                for (int i = 0; i < count; i++) {
                    ids[i] = head + i;
                }
                allocatedTotal.addAndGet(count);
                return ids;
            }
            if (holdsBusinessLock.getAsBoolean()) {
                failureTotal.incrementAndGet();
                log.error("业务事务持有行锁期间无可用号段，立即中止发号，count={}", count);
                throw new IdGenerationException("当前秒号段不足或时钟异常");
            }
            long remainingNanos = deadline - clock.getAsLong();
            if (remainingNanos <= 0L) {
                failureTotal.incrementAndGet();
                log.error("主键发号超出等待预算，count={}，耗时毫秒={}", count, (clock.getAsLong() - start) / 1_000_000L);
                throw new IdGenerationException("主键发号等待超时");
            }
            retryTotal.incrementAndGet();
            long waitMillis = Math.min(backoff, Math.max(1L, remainingNanos / 1_000_000L));
            try {
                sleeper.accept(waitMillis);
            } catch (RuntimeException ex) {
                failureTotal.incrementAndGet();
                log.error("主键发号退避被中断，count={}", count);
                throw new IdGenerationException("主键发号被中断", ex);
            }
            backoff = Math.min(MAX_BACKOFF_MILLIS, backoff * 2L);
        }
    }

    private static void sleepMillis(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", ex);
        }
    }

    public long requestedCount() { return requestedTotal.get(); }
    public long allocatedCount() { return allocatedTotal.get(); }
    public long retryCount() { return retryTotal.get(); }
    public long failureCount() { return failureTotal.get(); }
}
