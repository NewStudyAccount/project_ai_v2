package com.projectai.scaffoldapp.platform.persistence.id;

public interface DateTimeIdGenerator {
    long[] nextIds(int count);

    default long nextId() {
        return nextIds(1)[0];
    }

    default String nextIdStr() {
        return Long.toString(nextId());
    }
}
