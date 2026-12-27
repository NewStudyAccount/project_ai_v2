package com.projectai.authcenter.config;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestTrace extends OncePerRequestFilter {
    public static String current() {
        String trace = MDC.get("traceId");
        return trace == null ? UUID.randomUUID().toString() : trace;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String trace = UUID.randomUUID().toString();
        response.setHeader("X-Request-Id", trace);
        try (var ignored = MDC.putCloseable("traceId", trace)) {
            chain.doFilter(request, response);
        }
    }
}
