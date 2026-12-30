package com.projectai.scaffoldapp.common.mybatis.id;

import com.projectai.scaffoldapp.common.core.id.IdGenerationException;
import java.time.LocalDateTime;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class IdWindowTest {
    @Test
    void sharedTestVectorsAndDateBoundaries() {
        var t = LocalDateTime.of(2026, 12, 27, 9, 5, 3);
        assertThat(IdWindow.first(202612270905030000L, t, 1)).hasValue(202612270905030001L);
        assertThat(IdWindow.first(202612270905039997L, t, 2)).hasValue(202612270905039998L);
        assertThat(IdWindow.first(202612270905039998L, t, 2)).isEmpty();
        assertThat(IdWindow.first(202612270905039998L, t.plusSeconds(1), 2)).hasValue(202612270905040000L);
        assertThat(IdWindow.first(202612270905039999L, t, 1)).isEmpty();
        assertThat(IdWindow.first(202612312359599999L, LocalDateTime.of(2027, 1, 1, 0, 0, 0), 10_000))
                .hasValue(202701010000000000L);
        assertThat(IdWindow.first(202612270905030042L, t.minusSeconds(1), 1)).isEmpty();

        assertThatThrownBy(() -> IdWindow.first(202612270905030000L, t, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IdWindow.first(202612270905030000L, t, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IdWindow.first(202612270905030000L, t, 10_001)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IdWindow.first(202602300905030000L, t, 1)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> IdWindow.first(202613010905030000L, t, 1)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> IdWindow.first(99_999_999_999_999_999L, t, 1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> IdWindow.first(202612270905030000L, LocalDateTime.of(999, 12, 31, 23, 59, 59), 1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void handlesBudgetTimeoutLockGuardCommitFailureAndInterrupt() {
        var now = new AtomicLong(0L);
        var attempts = new AtomicInteger(0);
        // 超过等待预算后失败，不返回未确认 ID
        var timeoutGen = new MySqlDateTimeIdGenerator(
                count -> { attempts.incrementAndGet(); return OptionalLong.empty(); },
                50_000_000L,
                now::get,
                ms -> now.addAndGet(ms * 1_000_000L),
                () -> false);
        assertThatThrownBy(() -> timeoutGen.nextIds(2)).isInstanceOf(IdGenerationException.class);
        assertThat(attempts.get()).isGreaterThan(1);
        assertThat(timeoutGen.allocatedCount()).isZero();
        assertThat(timeoutGen.failureCount()).isOne();

        // 持有业务行锁期间遇到号段不足立即中止，不跨秒等待
        var lockAttempts = new AtomicInteger(0);
        var inTxGen = new MySqlDateTimeIdGenerator(
                count -> { lockAttempts.incrementAndGet(); return OptionalLong.empty(); },
                MySqlDateTimeIdGenerator.DEFAULT_BUDGET_NANOS,
                System::nanoTime,
                ms -> fail("不应在业务事务持锁时睡眠等待"),
                () -> true);
        assertThatThrownBy(() -> inTxGen.nextIds(2)).isInstanceOf(IdGenerationException.class);
        assertThat(lockAttempts.get()).isOne();

        // 提交异常/结果不明
        var failGen = new MySqlDateTimeIdGenerator(
                count -> { throw new IllegalStateException("commit unknown"); },
                MySqlDateTimeIdGenerator.DEFAULT_BUDGET_NANOS,
                System::nanoTime,
                ms -> {},
                () -> false);
        assertThatThrownBy(failGen::nextId).isInstanceOf(IdGenerationException.class);
        assertThat(failGen.allocatedCount()).isZero();

        // 退避期间线程中断恢复中断标志
        var interruptedGen = new MySqlDateTimeIdGenerator(
                count -> OptionalLong.empty(),
                MySqlDateTimeIdGenerator.DEFAULT_BUDGET_NANOS,
                System::nanoTime,
                ms -> {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted");
                },
                () -> false);
        try {
            assertThatThrownBy(interruptedGen::nextId).isInstanceOf(IdGenerationException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
