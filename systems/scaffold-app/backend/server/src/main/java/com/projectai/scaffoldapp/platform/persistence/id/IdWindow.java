package com.projectai.scaffoldapp.platform.persistence.id;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.OptionalLong;

final class IdWindow {
    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    private IdWindow() {}

    static OptionalLong first(long lastId, LocalDateTime utc, int count) {
        if (count < 1 || count > 10_000) {
            throw new IllegalArgumentException("count");
        }
        if (lastId < 100_000_000_000_000_000L || lastId > 999_999_999_999_999_999L
                || utc == null || utc.getYear() < 1000 || utc.getYear() > 9999) {
            throw new IllegalStateException("Invalid ID state");
        }
        long previous = lastId / 10_000L;
        LocalDateTime.parse(Long.toString(previous), FORMAT);
        long current = Long.parseLong(FORMAT.format(utc));
        if (current < previous) {
            return OptionalLong.empty();
        }
        long start = current == previous ? lastId % 10_000L + 1 : 0;
        if (start + count > 10_000) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(current * 10_000L + start);
    }
}
