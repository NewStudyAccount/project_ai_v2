package com.projectai.authcenter;

import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.projectai.authcenter.application.FixedWindowCounter;
import com.projectai.authcenter.application.RateLimits;
import com.projectai.authcenter.config.ClientAddress;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.config.Fingerprints;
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
        "auth-center.issuer=http://auth.example.test",
        "spring.sql.init.mode=never",
        "spring.datasource.url=jdbc:mysql://mysql.example.test:3306/auth_test",
        "spring.datasource.username=test", "spring.datasource.password=",
        "spring.data.redis.host=${AC_TEST_REDIS_HOST}", "spring.data.redis.port=${AC_TEST_REDIS_PORT}",
        "spring.data.redis.username=${AC_TEST_REDIS_USER:}", "spring.data.redis.password=${AC_TEST_REDIS_PASSWORD:}",
        "AUTH_JWKS_FILE=", "AUTH_SIGNING_KID=", "AUTH_PASSWORD_BLOCKLIST="
})
@AutoConfigureMockMvc
class RedisStorageTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.projectai.authcenter.config.DatabaseGuard guard;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.projectai.authcenter.modules.user.Accounts users;
    private static final String ENV = "it-" + UUID.randomUUID().toString().substring(0, 12);
    private static final String PREFIX = ENV + ":auth-center:";

    @Test
    void csrfRequiresHttpSessionAndMissingTokenFails(@Autowired MockMvc mvc) throws Exception {
        var result = mvc.perform(get("/api/v1/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        String cookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(cookie).startsWith("ac-session=").contains("Path=/", "HttpOnly", "SameSite=Lax")
                .doesNotContain("Secure", "Domain=", "Max-Age=");
        for (String path : new String[] {"/login", "/api/v1/logout"}) {
            mvc.perform(post(path))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        registry.add("auth-center.environment", () -> ENV);
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        registry.add("AUTH_HMAC_KEY", () -> java.util.Base64.getEncoder().encodeToString(key));
    }

    @Test
    void eachSceneHasIndependentLimits(@Autowired RateLimits limits, @Autowired Fingerprints tags,
            @Autowired StringRedisTemplate redis) {
        for (var scene : RateLimits.Scene.values()) {
            var mode = switch (scene) {
                case LOGIN, PASSWORD -> RateLimits.Mode.FAILURE;
                default -> RateLimits.Mode.TAKE;
            };
            int subject = scene == RateLimits.Scene.REFRESH ? 12 : scene == RateLimits.Scene.ADMIN_PASSWORD ? 10 : 5;
            int source = scene == RateLimits.Scene.REFRESH ? 120 : 30;
            int ttl = scene == RateLimits.Scene.REFRESH ? 60 : 900;
            for (int i = 0; i < subject; i++) limits.apply(scene, "account", "first", mode);
            var next = mode == RateLimits.Mode.FAILURE ? RateLimits.Mode.CHECK : mode;
            assertLimit(() -> limits.apply(scene, "account", "second", next), ttl);
            for (int i = 0; i < source; i++) limits.apply(scene, "other" + i, "second", mode);
            assertLimit(() -> limits.apply(scene, "extra", "second", next),
                    mode == RateLimits.Mode.TAKE ? 60 : 900);
            String purpose = scene.name().toLowerCase(java.util.Locale.ROOT) + "-subject";
            String key = PREFIX + "limit:" + purpose + ":" + tags.tag(purpose, "account");
            redis.expire(key, Duration.ofMillis(20));
            await().atMost(Duration.ofSeconds(2)).until(() -> !redis.hasKey(key));
            limits.apply(scene, "account", "first", next);
        }
    }

    private void assertLimit(Runnable action, int ttl) {
        var problem = org.junit.jupiter.api.Assertions.assertThrows(Problem.class, action::run);
        assertThat(problem.status).isEqualTo(429);
        assertThat(problem.retryAfter).isBetween(ttl - 3L, (long) ttl);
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
            // Spring Session 用绝对时间过期。以 Redis 的时间读取剩余 TTL，避免跨主机时差。
            assertThat(session.getMaxInactiveInterval()).isEqualTo(Duration.ofHours(8));
            try (var connection = redis.getConnectionFactory().getConnection()) {
                long serverNow = connection.serverCommands().time(TimeUnit.SECONDS);
                long expires = session.getLastAccessedTime().plus(Duration.ofHours(8)).getEpochSecond();
                assertThat(serverNow + redis.getExpire(key)).isBetween(expires - 2, expires + 1);
            }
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
        var request = new AuthorizationFlowStore.Request("test", "http://app.example.test/cb",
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
