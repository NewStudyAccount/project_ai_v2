package com.projectai.authcenter;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projectai.authcenter.application.FixedWindowCounter;
import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.modules.protocol.AuthorizationFlowStore;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisUnavailableTest {
    @Test
    void connectionFailureDoesNotMeanExpiredFlowOrZeroAttempts() throws IOException {
        var properties = new CenterProperties("test", URI.create("https://auth.example.test"),
                Duration.ofHours(8), Duration.ofMinutes(5));
        // 只占用一个本机测试端口，不监听。避免误连到任何已有 Redis 实例。
        try (Socket reserved = new Socket()) {
            InetAddress loopback = InetAddress.getLoopbackAddress();
            reserved.bind(new InetSocketAddress(loopback, 0));
            var factory = new LettuceConnectionFactory(loopback.getHostAddress(), reserved.getLocalPort());
            try {
                factory.afterPropertiesSet();
                var redis = new StringRedisTemplate(factory);
                var flows = new AuthorizationFlowStore(redis, new ObjectMapper(), properties);
                var counters = new FixedWindowCounter(redis, properties);
                assertThatThrownBy(() -> flows.consume(new byte[32], UUID.randomUUID()))
                        .isInstanceOf(RedisConnectionFailureException.class);
                assertThatThrownBy(() -> counters.increment("login-account", new byte[32], Duration.ofMinutes(15)))
                        .isInstanceOf(RedisConnectionFailureException.class);
            } finally {
                factory.destroy();
            }
        }
    }
}
