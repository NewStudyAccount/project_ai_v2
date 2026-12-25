package com.projectai.authcenter;

import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.projectai.authcenter.application.FixedWindowCounter;
import com.projectai.authcenter.modules.protocol.AuthorizationFlowStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "AC_TEST_REDIS_PORT", matches = "[0-9]+")
@SpringBootTest(properties = {
        "AUTH_ISSUER=https://auth.example.test", "spring.flyway.enabled=false", "spring.sql.init.mode=never",
        "AUTH_MYSQL_HOST=mysql.example.test", "AUTH_MYSQL_PORT=3306", "AUTH_MYSQL_DATABASE=auth_test",
        "AUTH_MYSQL_USER=test", "AUTH_MYSQL_PASSWORD=",
        "AUTH_REDIS_HOST=${AC_TEST_REDIS_HOST}", "AUTH_REDIS_PORT=${AC_TEST_REDIS_PORT}",
        "AUTH_REDIS_USER=${AC_TEST_REDIS_USER:}", "AUTH_REDIS_PASSWORD=${AC_TEST_REDIS_PASSWORD:}"
})
@AutoConfigureMockMvc
class RedisStorageTest {
    private static final String ENV = "it-" + UUID.randomUUID().toString().substring(0, 12);
    private static final String PREFIX = ENV + ":auth-center:";

    @Test
    void csrfRequiresSecureSessionAndMissingTokenFails(@Autowired MockMvc mvc) throws Exception {
        var result = mvc.perform(get("/api/v1/csrf").secure(true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        String cookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(cookie).startsWith("__Host-ac=").contains("Path=/", "Secure", "HttpOnly", "SameSite=Lax")
                .doesNotContain("Domain=", "Max-Age=");
        for (String path : new String[] {"/login", "/api/v1/logout"}) {
            mvc.perform(post(path).secure(true))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        registry.add("AUTH_ENVIRONMENT", () -> ENV);
    }

    @Test
    void sessionUsesEnvironmentAndExpires(@Autowired RedisSessionRepository sessions,
                                          @Autowired StringRedisTemplate redis) {
        checkSession(sessions, redis);
    }

    private <S extends Session> void checkSession(SessionRepository<S> sessions, StringRedisTemplate redis) {
        S session = sessions.createSession();
        String key = PREFIX + "session:sessions:" + session.getId();
        try {
            sessions.save(session);
            assertThat(redis.getExpire(key)).isBetween(28790L, 28800L);
            assertThat(sessions.findById(session.getId())).isNotNull();
        } finally {
            sessions.deleteById(session.getId());
        }
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    void browserBindingAndSingleConsumption(@Autowired AuthorizationFlowStore flows,
                                             @Autowired StringRedisTemplate redis) {
        byte[] browser = new byte[32];
        byte[] other = new byte[32];
        other[0] = 1;
        var request = new AuthorizationFlowStore.Request("test", "https://app.example.test/cb",
                "openid profile", "sample-state", "sample-nonce", "x".repeat(43));
        UUID first = flows.save(browser, request);
        UUID second = flows.save(browser, request);
        assertThat(redis.getExpire(PREFIX + "flow:" + HexFormat.of().formatHex(browser) + ":" + first))
                .isBetween(290L, 300L);
        assertThat(flows.consume(other, first)).isEmpty();
        assertThat(flows.consume(browser, first)).contains(request);
        assertThat(flows.consume(browser, first)).isEmpty();
        assertThat(flows.consume(browser, second)).contains(request);
    }

    @Test
    void expiryIsFixedAtFirstIncrement(@Autowired FixedWindowCounter counters,
                                        @Autowired StringRedisTemplate redis) {
        byte[] fingerprint = new byte[32];
        String key = PREFIX + "limit:login-account:" + HexFormat.of().formatHex(fingerprint);
        assertThat(counters.increment("login-account", fingerprint, Duration.ofSeconds(2))).isOne();
        assertThat(counters.increment("login-account", fingerprint, Duration.ofMinutes(15))).isEqualTo(2);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 2000L);
        await().atMost(Duration.ofSeconds(5)).until(() -> !redis.hasKey(key));
    }
}
