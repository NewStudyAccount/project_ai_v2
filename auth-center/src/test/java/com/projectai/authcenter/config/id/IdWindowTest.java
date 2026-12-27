package com.projectai.authcenter.config.id;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class IdWindowTest {
    private static final LocalDateTime NOW = LocalDateTime.parse("2026-12-27T09:05:03.999999");
    private static final long BASE = 202612270905030000L;

    @Test void sameSecondAndRollover() {
        assertThat(IdWindow.first(BASE, NOW, 1)).hasValue(BASE+1);
        assertThat(IdWindow.first(BASE+9997, NOW, 2)).hasValue(BASE+9998);
        assertThat(IdWindow.first(BASE+9998, NOW, 2)).isEmpty();
        assertThat(IdWindow.first(BASE+9999, NOW, 1)).isEmpty();
        assertThat(IdWindow.first(BASE+42, NOW.minusSeconds(1), 1)).isEmpty();
        assertThat(IdWindow.first(202612312359599999L, LocalDateTime.parse("2027-01-01T00:00:00"), 10000))
                .hasValue(202701010000000000L);
        assertThatThrownBy(() -> IdWindow.first(202602300905030000L,NOW,1)).isInstanceOf(DateTimeParseException.class);
        assertThatThrownBy(() -> IdWindow.first(0,NOW,1)).isInstanceOf(IllegalStateException.class);
    }

    @Test void badArgumentsAndInterruptedCallsNeverAcquireConnections() {
        var store = mock(IdSequenceStore.class);
        var ids = new MySqlDateTimeIdGenerator(store);
        for (int n : new int[]{0,10001})
            assertThatThrownBy(() -> ids.nextIds(n)).isInstanceOf(IllegalArgumentException.class);
        Thread.currentThread().interrupt();
        try { assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class); }
        finally { assertThat(Thread.interrupted()).isTrue(); }
        verifyNoInteractions(store);
    }

    @Test void noRetryOfUnknownCommitOrInsideBusinessTransaction() {
        var store = mock(IdSequenceStore.class);
        var ids = new MySqlDateTimeIdGenerator(store);
        when(store.reserve(1)).thenThrow(new IllegalStateException("unknown commit")).thenReturn(OptionalLong.empty());
        assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThatThrownBy(ids::nextId).isInstanceOf(IdGenerationException.class); }
        finally { TransactionSynchronizationManager.clear(); }
        verify(store,times(2)).reserve(1);
    }
}
