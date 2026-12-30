package com.projectai.scaffoldapp.gateway;

import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
@Order(-100)
final class GatewayBoundary implements WebFilter {
    private static final String TRACE = "X-Request-Id";
    private static final RedisScript<Long> COUNT = RedisScript.of("""
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('EXPIRE', KEYS[1], 60) end
        return count
        """, Long.class);
    private final ReactiveStringRedisTemplate redis;
    private final String environment;
    private final String origin;
    private final int limit;

    GatewayBoundary(ReactiveStringRedisTemplate redis, @Value("${app.environment}") String environment,
                    @Value("${app.allowed-origin}") String origin, @Value("${app.requests-per-minute}") int limit) {
        this.redis = redis;
        this.environment = environment;
        var uri = java.net.URI.create(origin);
        if (!"http".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || !origin.equals("http://" + uri.getRawAuthority())) {
            throw new IllegalArgumentException("app.allowed-origin 必须为固定 HTTP 来源");
        }
        this.origin = origin;
        this.limit = limit;
    }

    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        var headers = exchange.getResponse().getHeaders();
        var supplied = request.getHeaders().getFirst(TRACE);
        var id = supplied != null && supplied.matches("[a-zA-Z0-9._-]{1,100}") ? supplied : UUID.randomUUID().toString();
        headers.set(TRACE, id);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "no-referrer");
        headers.setCacheControl("no-store");
        if (request.getHeaders().getOrigin() != null) {
            if (!List.of(origin).equals(request.getHeaders().get(HttpHeaders.ORIGIN))) return error(exchange,403,"ACCESS_DENIED",id);
            headers.setAccessControlAllowOrigin(origin);
            headers.setVary(List.of("Origin"));
            headers.setAccessControlExposeHeaders(List.of("ETag",TRACE,"Retry-After","X-Policy-Version"));
            if (request.getMethod() == HttpMethod.OPTIONS) {
                headers.setAccessControlAllowMethods(List.of(HttpMethod.GET,HttpMethod.POST,HttpMethod.PATCH,HttpMethod.PUT,HttpMethod.DELETE));
                headers.setAccessControlAllowHeaders(List.of("Authorization","Content-Type","If-Match",TRACE));
                return exchange.getResponse().setComplete();
            }
        }
        if (!request.getPath().value().startsWith("/api/scaffold-app/")) return error(exchange,404,"NOT_FOUND",id);
        if (request.getMethod()==HttpMethod.POST && request.getPath().value().equals("/api/scaffold-app/v1/oss/files")
                && request.getHeaders().getContentLength()>51L*1024*1024)
            return error(exchange,413,"FILE_TOO_LARGE",id);
        String ip = request.getRemoteAddress() == null ? "unknown" : request.getRemoteAddress().getAddress().getHostAddress();
        String key = environment + ":scaffold-app:gw:rate:system:" + ip;
        var forwarded = exchange.mutate().request(r -> r.headers(h -> {
            h.set(TRACE,id);
            h.remove("X-User-Id");
            h.remove("X-User-Access-Token");
            h.remove("Cookie");
        })).build();
        return redis.execute(COUNT,List.of(key)).single().flatMap(count -> {
            if (count > limit) {
                headers.set("Retry-After","60");
                return error(exchange,429,"RATE_LIMITED",id);
            }
            return chain.filter(forwarded);
        }).onErrorResume(e -> exchange.getResponse().isCommitted() ? Mono.error(e) :
            error(exchange,503,"DEPENDENCY_UNAVAILABLE",id));
    }

    private Mono<Void> error(ServerWebExchange exchange, int status, String code, String id) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(status));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String json = """
            {"code":"%s","message":"%s","traceId":"%s"}
            """.formatted(code,code,id);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8))));
    }
}
