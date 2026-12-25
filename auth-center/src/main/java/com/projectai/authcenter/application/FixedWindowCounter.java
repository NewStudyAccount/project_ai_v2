package com.projectai.authcenter.application;

import java.time.Duration;
import java.util.HexFormat;
import java.util.List;

import com.projectai.authcenter.config.CenterProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

@Component
public class FixedWindowCounter {
    // 在首次写入时设置过期时间，后续失败不延长窗口。
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String prefix;

    public FixedWindowCounter(StringRedisTemplate redis, CenterProperties properties) {
        this.redis = redis;
        this.prefix = properties.namespace("limit") + ":";
    }

    public long increment(String dimension, byte[] subjectHmac, Duration window) {
        Assert.isTrue(dimension != null && dimension.matches("[a-z][a-z0-9-]{0,63}"), "计数维度无效");
        Assert.isTrue(subjectHmac != null && subjectHmac.length == 32, "计数对象须使用 HMAC 指纹");
        Assert.isTrue(window != null && window.toMillis() > 0, "窗口必须大于零");
        String key = prefix + dimension + ":" + HexFormat.of().formatHex(subjectHmac);
        Long count = redis.execute(INCREMENT, List.of(key), Long.toString(window.toMillis()));
        if (count == null) throw new IllegalStateException("未取得窗口计数");
        return count;
    }
}
