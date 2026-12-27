package com.projectai.authcenter.application;

import java.util.List;

import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.Problem;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
public class RateLimits {
    public enum Scene { LOGIN, PASSWORD, ADMIN_PASSWORD, REFRESH }
    public enum Mode { CHECK, FAILURE, TAKE }

    // 两个计数维度在一次脚本中检查。拒绝的改密、刷新不消耗另一维额度，失败计数不延长窗口。
    private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>("""
            local wait = 0
            for i = 1, 2 do
                local count = tonumber(redis.call('GET', KEYS[i]) or '0')
                if count >= tonumber(ARGV[i]) then
                    local ttl = redis.call('PTTL', KEYS[i])
                    if ttl < 0 then return -1 end
                    wait = math.max(wait, math.max(1, math.ceil(ttl / 1000)))
                end
            end
            if wait == 0 and ARGV[5] ~= 'CHECK' then
                for i = 1, 2 do
                    if redis.call('INCR', KEYS[i]) == 1 then redis.call('EXPIRE', KEYS[i], ARGV[i+2]) end
                end
            end
            return wait
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Fingerprints fingerprints;
    private final String prefix;

    public RateLimits(StringRedisTemplate redis, CenterProperties properties, Fingerprints fingerprints) {
        this.redis = redis;
        this.fingerprints = fingerprints;
        this.prefix = properties.namespace("limit") + ":";
    }

    public void apply(Scene scene, String subject, String source, Mode mode) {
        boolean refresh = scene == Scene.REFRESH;
        boolean adminPwd = scene == Scene.ADMIN_PASSWORD;
        if ((mode == Mode.TAKE) != (refresh || adminPwd)) throw new IllegalArgumentException("计数模式不符");
        String purpose = scene.name().toLowerCase(java.util.Locale.ROOT);
        String subjectLimit = refresh ? "12" : adminPwd ? "10" : "5";
        String sourceLimit = refresh ? "120" : "30";
        String subjectWindow = refresh ? "60" : "900";
        String sourceWindow = (refresh || adminPwd) ? "60" : "900";
        Long seconds = redis.execute(LIMIT, List.of(key(purpose + "-subject", subject), key(purpose + "-source", source)),
                subjectLimit, sourceLimit, subjectWindow, sourceWindow, mode.name());
        if (seconds == null || seconds < 0) throw Problem.unavailable();
        if (seconds > 0) throw new Problem(429, "RATE_LIMITED", seconds);
    }

    private String key(String purpose, String value) {
        return prefix + purpose + ":" + fingerprints.tag(purpose, value);
    }
}
