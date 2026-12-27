package com.projectai.scaffoldapp.platform.security;

import com.projectai.scaffoldapp.platform.authclient.Center;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import java.time.*;
import java.util.*;

@Component
public class AccessTokens implements JwtDecoder {
    private final String issuer, audience, spa, jwks;
    private final RestClient http;
    private JWKSet keys;
    private Instant fetched = Instant.EPOCH;
    private Instant nextMiss = Instant.EPOCH;

    public AccessTokens(String issuer,String audience,String spa,String jwks) {
        this(issuer,audience,spa,jwks,"","","PKCS12");
    }

    @Autowired
    public AccessTokens(@Value("${app.issuer}") String issuer,@Value("${app.audience}") String audience,
                        @Value("${app.spa}") String spa,@Value("${app.jwks}") String jwks,
                        @Value("${app.trust-store:}") String trustStore,
                        @Value("${app.trust-store-password:}") String trustStorePassword,
                        @Value("${app.trust-store-type:PKCS12}") String trustStoreType) {
        this.issuer=issuer;
        this.audience=audience;
        this.spa=spa;
        this.jwks=jwks;
        this.http=RestClient.builder().requestFactory(Center.factory(trustStore,trustStorePassword,trustStoreType)).build();
    }

    private synchronized RSAKey key(String kid,Instant now) {
        boolean expired=keys==null || !now.isBefore(fetched.plusSeconds(300));
        boolean miss=!expired && keys.getKeyByKeyId(kid)==null;
        if (expired || (miss && !now.isBefore(nextMiss))) {
            if (miss) nextMiss=now.plusSeconds(5);
            try {
                keys=JWKSet.parse(http.get().uri(jwks).retrieve().body(String.class));
                fetched=now;
            } catch (Exception e) { throw new JwtException("JWKS unavailable"); }
        }
        if (keys.getKeyByKeyId(kid) instanceof RSAKey rsa && !rsa.isPrivate()
            && (rsa.getKeyUse()==null || KeyUse.SIGNATURE.equals(rsa.getKeyUse()))) return rsa;
        throw new BadJwtException("Unknown key");
    }

    @Override public Jwt decode(String raw) {
        try {
            var parsed = SignedJWT.parse(raw);
            var h=parsed.getHeader();
            if (!"RS256".equals(h.getAlgorithm().getName()) || !"at+jwt".equals(String.valueOf(h.getType()))
                || h.getKeyID()==null || h.getKeyID().isBlank()) throw new BadJwtException("Invalid header");
            var verifier = NimbusJwtDecoder.withPublicKey(key(h.getKeyID(),Instant.now()).toRSAPublicKey())
                .validateType(false).build();
            verifier.setJwtValidator(j -> OAuth2TokenValidatorResult.success());
            var jwt = verifier.decode(raw);
            var now=Instant.now();
            var claims=parsed.getJWTClaimsSet();
            for (var n : List.of("sub","iss","jti","client_id","scope"))
                if (!(claims.getClaim(n) instanceof String s) || s.isBlank()) throw new BadJwtException("Missing claim");
            if (!issuer.equals(claims.getIssuer()) || !spa.equals(jwt.getClaimAsString("client_id"))
                || !jwt.getAudience().contains(audience) || jwt.getIssuedAt().isAfter(now)
                || !jwt.getExpiresAt().isAfter(now) || jwt.getExpiresAt().isAfter(jwt.getIssuedAt().plusSeconds(600))
                || jwt.getNotBefore()!=null && jwt.getNotBefore().isAfter(now))
                throw new BadJwtException("Invalid access token");
            return jwt;
        } catch (JwtException e) { throw e; }
        catch (Exception e) { throw new BadJwtException("Invalid access token"); }
    }
}
