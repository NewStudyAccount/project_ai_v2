package com.projectai.authcenter;

import java.time.Duration;

import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.modules.client.SpaOrigins;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.ClassUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "auth-center.environment=test", "auth-center.issuer=http://auth.example.test",
        "spring.datasource.url=jdbc:mysql://mysql.example.test:3306/auth_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8",
        "spring.datasource.username=test", "spring.datasource.password=",
        "spring.data.redis.host=redis.example.test", "spring.data.redis.port=6379",
        "spring.data.redis.username=", "spring.data.redis.password=",
        "AUTH_JWKS_FILE=", "AUTH_SIGNING_KID=", "AUTH_PASSWORD_BLOCKLIST=",
        "spring.sql.init.mode=never"
})
@AutoConfigureMockMvc
class AuthCenterApplicationTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.projectai.authcenter.config.DatabaseGuard guard;
    @MockitoBean
    private SpaOrigins origins;

    @Test
    void httpDiscovery(@org.springframework.boot.test.web.server.LocalServerPort int port) throws Exception {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                "http://127.0.0.1:" + port + "/.well-known/openid-configuration")).build();
        try (var client = java.net.http.HttpClient.newHttpClient()) {
            var response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("http://auth.example.test/oauth2/jwks",
                    "http://auth.example.test/oauth2/token").doesNotContain("https://");
        }
        for (String bad : java.util.List.of("https://auth.test", "http://user@auth.test",
                "http://auth.test:0", "http://auth.test:65536", "http://auth.test?q", "http://auth.test#x")) {
            assertThat(new CenterProperties("test", java.net.URI.create(bad), Duration.ofHours(1),
                    Duration.ofMinutes(1)).isValidIssuer()).as(bad).isFalse();
        }
    }

    @Test
    void unauthenticatedClientsReceiveEndpointSpecificErrors(@Autowired MockMvc mvc) throws Exception {
        var unauthenticated = mvc.perform(get("/api/v1/me").header("Cookie", "ac-session=ignored"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty()).andReturn().getResponse();
        org.assertj.core.api.Assertions.assertThat(unauthenticated.getContentAsString())
                .contains(unauthenticated.getHeader("X-Request-Id"));
        mvc.perform(get("/api/v1/directory/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
        mvc.perform(post("/oauth2/introspect"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("invalid_client"))
                .andExpect(jsonPath("$.code").doesNotExist());
        mvc.perform(get("/userinfo"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("invalid_token"));
    }

    @Test
    void onlyRegisteredOriginsCanPreflightBrowserProtocolRequests(@Autowired MockMvc mvc) throws Exception {
        String origin = "http://spa.example.test";
        when(origins.isRegistered(origin)).thenReturn(true);
        mvc.perform(options("/oauth2/token").header("Origin", origin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type,authorization"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Access-Control-Allow-Origin", origin))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        for (String path : new String[] {"/api/v1/admin/users", "/api/v1/directory/users",
                "/oauth2/introspect", "/api/v1/csrf", "/login", "/oauth2/authorize"}) {
            mvc.perform(options(path).header("Origin", origin).header("Access-Control-Request-Method", "POST"))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        }
        mvc.perform(options("/oauth2/token").header("Origin", origin)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Content-Type, X-Extra"))
                .andExpect(status().isForbidden());
        mvc.perform(options("/oauth2/token").header("Origin", origin + ".invalid")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/oauth2/revoke").header("Origin", origin).header("Cookie", "test=1"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loadsSingleApplicationWithoutDiscovery(@Autowired ApplicationContext context,
                                               @Autowired CenterProperties properties) {
        assertThat(properties.namespace("session")).isEqualTo("test:auth-center:session");
        assertThat(properties.flowLifetime()).isEqualTo(Duration.ofMinutes(5));
        assertThat(properties.sessionLifetime()).isEqualTo(Duration.ofHours(8));
        assertThat(context.getBeansOfType(RedisSessionRepository.class)).hasSize(1);
        assertThat(context.getBeansOfType(RedisConnectionFactory.class)).hasSize(1);
        assertThat(ClassUtils.isPresent("com.alibaba.nacos.api.NacosFactory", context.getClassLoader())).isFalse();
        assertThat(ClassUtils.isPresent("org.springframework.cloud.client.discovery.DiscoveryClient",
                context.getClassLoader())).isFalse();
    }

    @Test
    void unregisteredEndpointsAreClosed(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/unmatched")).andExpect(status().isForbidden());
        mvc.perform(get("/activate")).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/activate")).andExpect(status().isForbidden());
    }
}
