package com.projectai.scaffoldapp.common.security;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.util.*;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.security.oauth2.jwt.*;
import com.projectai.scaffoldapp.common.core.exception.Problem;
import static org.assertj.core.api.Assertions.*;

class AccessTokensTest {
    RSAKey key;
    HttpServer server;
    AccessTokens decoder;
    String origin;

    @BeforeEach void start() throws Exception {
        key=new RSAKeyGenerator(2048).keyID("a").generate();
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/keys",e -> {
            byte[] data=new JWKSet(key.toPublicJWK()).toString().getBytes();
            e.sendResponseHeaders(200,data.length);
            e.getResponseBody().write(data);
            e.close();
        });
        server.start();
        origin="http://127.0.0.1:"+server.getAddress().getPort();
        decoder=new AccessTokens(origin,"api","spa",origin+"/keys");
    }
    @AfterEach void stop(){ server.stop(0); }

    String token(String type,String aud,String client,int exp) throws Exception {
        Instant now=Instant.now();
        var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("a").type(new JOSEObjectType(type)).build(),
            new JWTClaimsSet.Builder().issuer(origin).subject("1").jwtID("id").audience(aud)
              .claim("client_id",client).claim("scope","a b").issueTime(Date.from(now.minusSeconds(5)))
              .expirationTime(Date.from(now.plusSeconds(exp))).build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }
    @Test void validateClaimsAndCenter() throws Exception {
        var jwt=TokenClaimsAdapter.from(decoder.decode(token("at+jwt","api","spa",300)));
        for (var invalid:List.of(token("JWT","api","spa",300),token("at+jwt","other","spa",300),
                token("at+jwt","api","wrong",300),token("at+jwt","api","spa",0),token("at+jwt","api","spa",600)))
            assertThatThrownBy(() -> decoder.decode(invalid)).isInstanceOf(BadJwtException.class);
        var json=new ObjectMapper();
        var active=json.createObjectNode().put("active",true).put("iss",origin).put("sub","1")
            .put("client_id","spa").put("jti","id").put("scope","b a").put("exp",jwt.expiresAt().getEpochSecond());
        active.putArray("aud").add("api");
        Center.verify(jwt,active);
        assertThatThrownBy(() -> Center.verify(jwt,active.put("sub","2"))).isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(503));
        assertThatThrownBy(() -> Center.verify(jwt,json.createObjectNode().put("active",false)))
            .isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(401));
        assertThatThrownBy(() -> new Center(origin,"app","test",false).active(jwt))
            .isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(503));
        assertThatThrownBy(() -> new Center(origin,"app","",false).active(jwt))
            .isInstanceOfSatisfying(Problem.class,p -> assertThat(p.status).isEqualTo(503));
        assertThatThrownBy(() -> Center.factory("/nonexistent/truststore.p12","bad","PKCS12"))
            .isInstanceOf(IllegalStateException.class);
    }
}
