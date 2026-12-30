package com.projectai.scaffoldapp.common.core.security;

import java.time.Instant;
import java.util.Set;

public record TokenClaims(String tokenValue, String issuer, String subject, String jti, String clientId,
                          Set<String> audience, Set<String> scopes, Instant expiresAt) {
    public TokenClaims {
        audience = Set.copyOf(audience);
        scopes = Set.copyOf(scopes);
    }

    @Override
    public String toString() {
        return "TokenClaims[redacted]";
    }
}
