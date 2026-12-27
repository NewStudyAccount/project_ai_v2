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
import com.projectai.authcenter.application.RateLimits;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.ClientAddress;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.modules.protocol.AuthorizationFlowStore;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisUnavailableTest {
    @Test
    void resolvesTrustedHopsFromRightOnly() {
        var address = new ClientAddress("192.0.2.0/24");
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.8");
        request.addHeader("X-Forwarded-For", "198.51.100.7, 203.0.113.5, 192.0.2.3");
        org.assertj.core.api.Assertions.assertThat(address.resolve(request)).isEqualTo("203.0.113.8");
        request.setRemoteAddr("192.0.2.8");
        org.assertj.core.api.Assertions.assertThat(address.resolve(request)).isEqualTo("203.0.113.5");
        request.addHeader("X-Forwarded-For", "invalid");
        assertThatThrownBy(() -> address.resolve(request)).isInstanceOf(Problem.class);
    }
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
                var limits = new RateLimits(redis, properties,
                        new Fingerprints(java.util.Base64.getEncoder().encodeToString(new byte[32])));
                assertThatThrownBy(() -> limits.apply(RateLimits.Scene.LOGIN, "subject", "address",
                        RateLimits.Mode.CHECK)).isInstanceOf(RedisConnectionFailureException.class);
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
