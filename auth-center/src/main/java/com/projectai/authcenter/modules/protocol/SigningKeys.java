package com.projectai.authcenter.modules.protocol;

import java.time.Instant;
import java.util.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import com.projectai.authcenter.config.CenterProperties;
import com.projectai.authcenter.config.Problem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.authorization.oidc.OidcProviderConfiguration;
import org.springframework.stereotype.Service;

@Service
public class SigningKeys {
    private final String issuer;
    private final JWKSet keys;
    private final String active;
    private final NimbusJwtEncoder encoder;

    public SigningKeys(CenterProperties props,@Value("${AUTH_JWKS_FILE:}") String file,
                       @Value("${AUTH_SIGNING_KID:}") String active) throws Exception {
        this.issuer=props.issuer().toString();
        if (file.isBlank()) {
            // 每次内存生成新密钥必须使用唯一 kid，避免下游 JWKS 按旧 kid 命中过期公钥缓存。
            this.active = active.isBlank() ? "" : active + "-" + UUID.randomUUID().toString().substring(0, 8);
            keys = this.active.isBlank() ? new JWKSet() : new JWKSet(new RSAKeyGenerator(2048)
                    .keyID(this.active)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .generate());
        } else {
            this.active = active;
            keys = JWKSet.load(CenterProperties.runtimeFile(file).toFile());
        }
        Set<String> kids=new HashSet<>();
        for (var key:keys.getKeys()) {
            if (!(key instanceof RSAKey rsa) || rsa.size()<2048 || key.getKeyID()==null ||
                    !key.getKeyID().matches("[A-Za-z0-9_-]{1,128}") || !kids.add(key.getKeyID())
                    || key.isPrivate()!=this.active.equals(key.getKeyID())) {
                throw new IllegalArgumentException("签名密钥配置无效");
            }
        }
        if (!file.isBlank() && !kids.contains(this.active)) throw new IllegalArgumentException("缺少活动签名密钥");
        encoder=new NimbusJwtEncoder((selector,ctx)->selector.select(keys));
    }

    public String issuer() { return issuer; }
    public String kid() { return active; }
    public Map<String,Object> publicKeys() {
        if (keys.isEmpty()) throw Problem.unavailable();
        return keys.toPublicJWKSet().toJSONObject();
    }

    public Map<String,Object> discovery() {
        return OidcProviderConfiguration.builder().issuer(issuer).authorizationEndpoint(issuer+"/oauth2/authorize")
                .tokenEndpoint(issuer+"/oauth2/token").userInfoEndpoint(issuer+"/userinfo")
                .jwkSetUrl(issuer+"/oauth2/jwks").tokenRevocationEndpoint(issuer+"/oauth2/revoke")
                .tokenIntrospectionEndpoint(issuer+"/oauth2/introspect").subjectType("public")
                .responseType("code").grantType("authorization_code").grantType("refresh_token")
                .codeChallengeMethod("S256").tokenEndpointAuthenticationMethod("none")
                .tokenIntrospectionEndpointAuthenticationMethod("client_secret_basic")
                .scope("openid").scope("profile").idTokenSigningAlgorithm("RS256").build().getClaims();
    }

    public String sign(String sub, List<String> audience, Instant now, Instant end,
                       String client,String scope,String nonce) {
        if (keys.isEmpty()) throw Problem.unavailable();
        boolean access=scope!=null;
        var claims=JwtClaimsSet.builder().issuer(issuer).subject(sub).audience(audience).issuedAt(now)
                .expiresAt(end).id(UUID.randomUUID().toString());
        if (access) claims.claim("client_id",client).claim("scope",scope);
        else claims.claim("nonce",nonce);
        var header=JwsHeader.with(SignatureAlgorithm.RS256).type(access?"at+jwt":"JWT").keyId(active).build();
        return encoder.encode(JwtEncoderParameters.from(header,claims.build())).getTokenValue();
    }

    public com.nimbusds.jwt.JWTClaimsSet verify(String raw,Instant now) {
        try {
            var token=SignedJWT.parse(raw);
            var h=token.getHeader();
            if (!JWSAlgorithm.RS256.equals(h.getAlgorithm()) || !new JOSEObjectType("at+jwt").equals(h.getType())
                    || h.getKeyID()==null || !(keys.getKeyByKeyId(h.getKeyID()) instanceof RSAKey key)
                    || !token.verify(new RSASSAVerifier(key))) throw Problem.invalidToken();
            var c=token.getJWTClaimsSet();
            if (!issuer.equals(c.getIssuer()) || c.getSubject()==null || c.getJWTID()==null || c.getAudience().isEmpty()
                    || c.getStringClaim("client_id")==null || c.getStringClaim("scope")==null
                    || c.getIssueTime()==null || c.getExpirationTime()==null || c.getIssueTime().toInstant().isAfter(now)
                    || c.getNotBeforeTime()!=null && c.getNotBeforeTime().toInstant().isAfter(now)
                    || !now.isBefore(c.getExpirationTime().toInstant())
                    || c.getExpirationTime().toInstant().isAfter(c.getIssueTime().toInstant().plusSeconds(600)))
                throw Problem.invalidToken();
            return c;
        } catch (java.text.ParseException | JOSEException | IllegalArgumentException e) {
            throw Problem.invalidToken();
        }
    }
}
