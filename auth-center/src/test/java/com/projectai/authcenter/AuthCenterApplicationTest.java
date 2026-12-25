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

@SpringBootTest(properties = {
        "AUTH_ENVIRONMENT=test", "AUTH_ISSUER=https://auth.example.test",
        "AUTH_MYSQL_HOST=mysql.example.test", "AUTH_MYSQL_PORT=3306", "AUTH_MYSQL_DATABASE=auth_test",
        "AUTH_MYSQL_USER=test", "AUTH_MYSQL_PASSWORD=",
        "AUTH_REDIS_HOST=redis.example.test", "AUTH_REDIS_PORT=6379",
        "spring.flyway.enabled=false", "spring.sql.init.mode=never"
})
@AutoConfigureMockMvc
class AuthCenterApplicationTest {
    @MockitoBean
    private SpaOrigins origins;

    @Test
    void unauthenticatedClientsReceiveEndpointSpecificErrors(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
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
        String origin = "https://spa.example.test";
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
    }
}
