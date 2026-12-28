package com.projectai.scaffoldapp.gateway;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.cloud.nacos.discovery.enabled=false","spring.cloud.nacos.config.enabled=false",
    "spring.cloud.nacos.config.import-check.enabled=false","spring.cloud.service-registry.auto-registration.enabled=false",
    "server.address=127.0.0.1"
})
class GatewayRuntimeTest {
    private static HttpServer upstream;
    @LocalServerPort int port;
    @MockitoBean ReactiveStringRedisTemplate redis;

    @DynamicPropertySource static void target(DynamicPropertyRegistry registry) throws Exception {
        upstream=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        upstream.createContext("/api/scaffold-app/v1/system/me",exchange -> {
            var headers=exchange.getRequestHeaders();
            boolean ok="Bearer test".equals(headers.getFirst("Authorization"))
                && "trace".equals(headers.getFirst("X-Request-Id")) && !headers.containsKey("Cookie") && !headers.containsKey("X-User-Id");
            byte[] reply=exchange.getRequestURI().toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(ok?200:400,reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        upstream.start();
        registry.add("spring.cloud.discovery.client.simple.instances.scaffold-app-server[0].uri",
            () -> "http://127.0.0.1:"+upstream.getAddress().getPort());
    }

    @AfterAll static void stop() { upstream.stop(0); }

    @Test void forwardWithServiceDiscoveryAndHandleUnavailable() {
        var client=WebTestClient.bindToServer().baseUrl("http://127.0.0.1:"+port).build();
        String path="/api/scaffold-app/v1/system/me";
        when(redis.execute(any(RedisScript.class),anyList())).thenReturn(Flux.just(1L),Flux.just(121L),Flux.just(2L));
        client.get().uri(path).header("Authorization","Bearer test").header("X-Request-Id","trace")
            .header("Origin","http://localhost:5174").header("Cookie","ac-session=test")
            .header("X-User-Id","ignored").exchange().expectStatus().isOk()
            .expectHeader().valueEquals("X-Request-Id","trace").expectBody(String.class).isEqualTo(path);
        client.get().uri(path).exchange().expectStatus().isEqualTo(429).expectHeader().exists("Retry-After");
        client.get().uri("/api/other/v1/system/me").exchange().expectStatus().isNotFound();
        client.get().uri(path).header("Origin","http://other.invalid").exchange().expectStatus().isForbidden();
        client.get().uri(path).header("Origin","https://localhost:5174").exchange().expectStatus().isForbidden();
        client.get().uri(path).header("Origin","http://localhost:5175").exchange().expectStatus().isForbidden();
        upstream.stop(0);
        client.get().uri(path).exchange().expectStatus().isEqualTo(503);
    }
}
