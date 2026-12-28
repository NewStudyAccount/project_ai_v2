package com.projectai.scaffoldapp.common.security;

import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import java.util.Set;
import org.springframework.security.oauth2.jwt.Jwt;

public final class TokenClaimsAdapter {
    private TokenClaimsAdapter() {}

    public static TokenClaims from(Jwt jwt) {
        return new TokenClaims(jwt.getTokenValue(), jwt.getClaimAsString("iss"), jwt.getSubject(), jwt.getId(),
                jwt.getClaimAsString("client_id"), Set.copyOf(jwt.getAudience()),
                Center.scopes(jwt.getClaimAsString("scope")), jwt.getExpiresAt());
    }
}
