package com.projectai.scaffoldapp.gateway;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GatewayBoundaryTest {
    @Test void forwardOrReject() {
        var redis = mock(ReactiveStringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class),anyList())).thenReturn(Flux.just(1L),Flux.just(2L),Flux.just(1L));
        var filter = new GatewayBoundary(redis,"local","https://localhost:5174",1);
        var request = MockServerHttpRequest.get("/api/scaffold-app/v1/system/me")
            .header("X-Request-Id","trace").header("X-User-Id","forged").header("Authorization","Bearer test").build();
        filter.filter(MockServerWebExchange.from(request), e -> {
            var h = e.getRequest().getHeaders();
            assertThat(h.getFirst("Authorization")).isEqualTo("Bearer test");
            assertThat(h.getFirst("X-Request-Id")).isEqualTo("trace");
            assertThat(h.containsKey("X-User-Id")).isFalse();
            assertThat(e.getRequest().getPath()).isEqualTo(request.getPath());
            return Mono.empty();
        }).block();
        var busy = MockServerWebExchange.from(request);
        filter.filter(busy, e -> {throw new AssertionError();}).block();
        assertThat(busy.getResponse().getStatusCode().value()).isEqualTo(429);
        assertThat(busy.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("60");
        var down = MockServerWebExchange.from(request);
        filter.filter(down, e -> Mono.error(new IllegalStateException("private"))).block();
        assertThat(down.getResponse().getStatusCode().value()).isEqualTo(503);
        assertThat(down.getResponse().getBodyAsString().block()).contains("trace").doesNotContain("private","Bearer");
        verify(redis,times(3)).execute(any(RedisScript.class),eq(List.of("local:scaffold-app:gw:rate:system:unknown")));
    }
}
