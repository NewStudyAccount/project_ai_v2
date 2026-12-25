package com.projectai.authcenter.config;

import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {
    @Bean
    @Order(1)
    SecurityFilterChain browser(HttpSecurity http, HttpErrors errors) throws Exception {
        return http.securityMatcher("/", "/assets/**", "/login", "/activate", "/api/v1/csrf",
                        "/api/v1/activate", "/api/v1/logout")
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/activate")
                        .csrfTokenRequestHandler(new BrowserCsrfHandler()))
                .exceptionHandling(exceptions -> exceptions
                        .accessDeniedHandler((req, res, cause) ->
                                errors.business(req, res, 403, "ACCESS_DENIED", "请求校验失败，请刷新后重试。"))
                        .authenticationEntryPoint((req, res, cause) ->
                                errors.business(req, res, 403, "ACCESS_DENIED", "无权访问。")))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/", "/assets/**", "/login", "/activate", "/api/v1/csrf")
                        .permitAll().anyRequest().denyAll())
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain serverOnly(HttpSecurity http, HttpErrors errors) throws Exception {
        return stateless(http.securityMatcher("/api/v1/directory/**", "/oauth2/introspect"))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((req, res, cause) -> {
                    res.setHeader("WWW-Authenticate", "Basic realm=\"auth-center\"");
                    if (req.getRequestURI().endsWith("/oauth2/introspect")) errors.protocol(res, 401, "invalid_client");
                    else errors.business(req, res, 401, "AUTHENTICATION_FAILED", "客户端认证失败。");
                })).build();
    }

    @Bean
    @Order(3)
    SecurityFilterChain centerApi(HttpSecurity http, HttpErrors errors) throws Exception {
        return stateless(http.securityMatcher("/api/v1/me", "/api/v1/me/**", "/api/v1/admin/**"))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((req, res, cause) -> {
                    res.setHeader("WWW-Authenticate", "Bearer");
                    errors.business(req, res, 401, "INVALID_TOKEN", "请重新登录。");
                })).build();
    }

    @Bean
    @Order(4)
    SecurityFilterChain protocol(HttpSecurity http, HttpErrors errors) throws Exception {
        return stateless(http.securityMatcher("/.well-known/openid-configuration", "/oauth2/**", "/userinfo"))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((req, res, cause) -> {
                    if (req.getRequestURI().endsWith("/userinfo")) {
                        res.setHeader("WWW-Authenticate", "Bearer");
                        errors.protocol(res, 401, "invalid_token");
                    } else {
                        errors.protocol(res, 403, "access_denied");
                    }
                })).build();
    }

    // 受保护的入口在接入对应认证提供方及实时校验前保持关闭。Cookie 不能授权无状态 API。
    private HttpSecurity stateless(HttpSecurity http) throws Exception {
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(requests -> requests.anyRequest().denyAll());
    }

    private static final class BrowserCsrfHandler implements CsrfTokenRequestHandler {
        private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> token) {
            delegate.handle(request, response, token);
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
            if (request.getRequestURI().endsWith("/login")) {
                String[] values = request.getParameterValues(token.getParameterName());
                if (values == null || values.length != 1 || request.getHeader(token.getHeaderName()) != null
                        || request.getQueryString() != null) return null;
            } else if (request.getRequestURI().endsWith("/api/v1/logout")
                    && request.getHeader(token.getHeaderName()) == null) {
                return null;
            }
            return delegate.resolveCsrfTokenValue(request, token);
        }
    }

    // 只让显式匹配的协议和业务安全链对外提供能力，未登记路径默认拒绝。
    @Bean
    @Order(Ordered.LOWEST_PRECEDENCE)
    SecurityFilterChain unmatchedRequests(HttpSecurity http) throws Exception {
        return http.logout(logout -> logout.disable())
                .authorizeHttpRequests(requests -> requests.anyRequest().denyAll())
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .build();
    }
}
