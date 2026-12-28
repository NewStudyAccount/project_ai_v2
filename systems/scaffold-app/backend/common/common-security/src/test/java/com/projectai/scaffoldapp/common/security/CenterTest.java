package com.projectai.scaffoldapp.common.security;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.security.oauth2.jwt.Jwt;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static org.assertj.core.api.Assertions.*;

class CenterTest {
    @Test void batchesAndErrors() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var calls=new AtomicInteger();
        var code=new AtomicReference<>("AUTHENTICATION_FAILED");
        server.createContext("/api/v1/directory/users/batch",exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).startsWith("Basic ");
            assertThat(exchange.getRequestHeaders().getFirst("X-User-Access-Token")).isEqualTo("access");
            int i=calls.incrementAndGet();
            var input=new com.fasterxml.jackson.databind.ObjectMapper().readTree(exchange.getRequestBody());
            assertThat(input.get("userIds").size()).isEqualTo(i==1?100:1);
            String response=switch (i) {
                case 1 -> """
                    [{"id":"22","displayName":"B"},{"id":"1","displayName":"A"}]
                    """;
                case 2 -> "[]";
                default -> "{\"code\":\""+code.get()+"\"}";
            };
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(i>2?401:200,response.length());
            exchange.getResponseBody().write(response.getBytes());
            exchange.close();
        });
        server.start();
        try {
            var center=new Center("http://127.0.0.1:"+server.getAddress().getPort(),"test","test",true);
            var jwt=TokenClaimsAdapter.from(Jwt.withTokenValue("access").header("typ","at+jwt")
                    .audience(List.of("api")).claim("scope","directory.read").build());
            var names=center.names(jwt,IntStream.rangeClosed(1,101).mapToObj(String::valueOf).toList());
            assertThat(names).containsExactlyInAnyOrderEntriesOf(Map.of("1","A","22","B"));
            assertThat(calls.get()).isEqualTo(2);
            assertThatThrownBy(() -> center.names(jwt,List.of("1"))).isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(503));
            code.set("INVALID_TOKEN");
            assertThatThrownBy(() -> center.names(jwt,List.of("1"))).isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(401));
        } finally { server.stop(0); }
    }
}
