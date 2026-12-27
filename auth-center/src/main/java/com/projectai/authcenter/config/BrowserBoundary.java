package com.projectai.authcenter.config;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.projectai.authcenter.modules.client.SpaOrigins;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class BrowserBoundary extends OncePerRequestFilter {
    private static final Map<String, List<String>> METHODS = Map.of(
            "/.well-known/openid-configuration", List.of("GET"),
            "/oauth2/jwks", List.of("GET"),
            "/oauth2/token", List.of("POST"),
            "/oauth2/revoke", List.of("POST"),
            "/userinfo", List.of("GET", "POST"));
    private final SpaOrigins origins;
    private final String centerOrigin;
    private final HttpErrors errors;

    BrowserBoundary(SpaOrigins origins, CenterProperties properties, HttpErrors errors) {
        this.origins = origins;
        this.centerOrigin = "https://" + properties.issuer().getRawAuthority();
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.addHeader("Vary", "Origin");
        try {
            if (allow(request, response, path)) chain.doFilter(request, response);
        } catch (ServletException | RuntimeException ex) {
            if (response.isCommitted()) throw ex;
            Throwable root = ex instanceof ServletException ? ex.getCause() : ex;
            if (root instanceof Problem problem) {
                response.resetBuffer();
                if (problem.status==401) response.setHeader("WWW-Authenticate",
                        problem.code.equals("AUTHENTICATION_FAILED") ? "Basic realm=\"auth-center\"" : "Bearer");
                if (problem.retryAfter > 0) response.setHeader("Retry-After", Long.toString(problem.retryAfter));
                if (protocol(path)) errors.protocol(response, problem.status, switch (problem.code) {
                    case "RATE_LIMITED", "DEPENDENCY_UNAVAILABLE" -> "temporarily_unavailable";
                    case "AUTHENTICATION_FAILED" -> "invalid_client";
                    default -> problem.code.toLowerCase(java.util.Locale.ROOT);
                });
                else errors.business(request, response, problem.status, problem.code, problem.hint());
                return;
            }
            if (!dependencyFailure(ex) && !(root instanceof org.springframework.dao.DataAccessException)) throw ex;
            response.resetBuffer();
            if (protocol(path)) errors.protocol(response, 503, "temporarily_unavailable");
            else errors.business(request, response, 503, "DEPENDENCY_UNAVAILABLE", "服务暂不可用，请稍后重试。");
            logger.warn("认证存储暂不可用，追踪号 " + errors.traceId(request));
        }
    }

    private boolean allow(HttpServletRequest request, HttpServletResponse response, String path) throws IOException {
        String origin = request.getHeader("Origin");
        if (origin == null) return true;
        if (Collections.list(request.getHeaders("Origin")).size() != 1) return reject(request, response, path);
        if (centerOrigin.equals(origin)) return true;

        boolean preflight = CorsUtils.isPreFlightRequest(request);
        List<String> methods = METHODS.get(path);
        String method = preflight ? request.getHeader("Access-Control-Request-Method") : request.getMethod();
        if (methods == null || !methods.contains(method) || request.getHeader("Cookie") != null
                || !origins.isRegistered(origin)) return reject(request, response, path);

        if (preflight) {
            response.addHeader("Vary", "Access-Control-Request-Method");
            response.addHeader("Vary", "Access-Control-Request-Headers");
            for (String header : Collections.list(request.getHeaders("Access-Control-Request-Headers"))) {
                // 逐项检查，禁止部分匹配时放行其余请求头。
                for (String name : header.split(",")) {
                    if (!"Content-Type".equalsIgnoreCase(name.trim())
                            && !"Authorization".equalsIgnoreCase(name.trim())) return reject(request, response, path);
                }
            }
            response.setHeader("Access-Control-Allow-Methods", String.join(", ", methods));
            response.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
            response.setStatus(204);
        }
        response.setHeader("Access-Control-Allow-Origin", origin);
        return !preflight;
    }

    private boolean reject(HttpServletRequest request, HttpServletResponse response, String path) throws IOException {
        if (protocol(path)) errors.protocol(response, 403, "access_denied");
        else errors.business(request, response, 403, "ACCESS_DENIED", "请求来源不合法。");
        return false;
    }

    private boolean protocol(String path) {
        return path.startsWith("/oauth2/") || path.startsWith("/.well-known/") || path.equals("/userinfo");
    }

    private boolean dependencyFailure(Throwable cause) {
        while (cause != null) {
            if (cause instanceof DataAccessResourceFailureException || cause instanceof QueryTimeoutException
                    || cause instanceof org.springframework.transaction.CannotCreateTransactionException
                    || cause instanceof org.springframework.data.redis.RedisSystemException) return true;
            cause = cause.getCause();
        }
        return false;
    }
}
